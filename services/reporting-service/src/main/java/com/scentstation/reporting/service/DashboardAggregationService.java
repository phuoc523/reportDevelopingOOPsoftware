package com.scentstation.reporting.service;

import com.scentstation.reporting.client.MachineSnapshotClient;
import com.scentstation.reporting.client.OperationInventoryClient;
import com.scentstation.reporting.client.UpstreamUnavailableException;
import com.scentstation.reporting.dto.DashboardResponse;
import com.scentstation.reporting.dto.DashboardResponse.AlertStatusSummary;
import com.scentstation.reporting.dto.DashboardResponse.InventoryStatusSummary;
import com.scentstation.reporting.dto.DashboardResponse.MachineLocationSummary;
import com.scentstation.reporting.dto.DashboardResponse.MachineStatusSummary;
import com.scentstation.reporting.dto.OperationReportResponse;
import com.scentstation.reporting.dto.TransactionSummaryResponse;
import com.scentstation.reporting.dto.integration.BottleSnapshot;
import com.scentstation.reporting.dto.integration.LocationSnapshot;
import com.scentstation.reporting.dto.integration.MachineAlertSnapshot;
import com.scentstation.reporting.dto.integration.MachineSnapshot;
import com.scentstation.reporting.enumtype.ReportPeriod;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

@Service
public class DashboardAggregationService {

    private final TransactionReportService transactionReportService;
    private final MachineSnapshotClient machineSnapshotClient;
    private final OperationInventoryClient operationInventoryClient;
    private final OperationReportService operationReportService;

    public DashboardAggregationService(
            TransactionReportService transactionReportService,
            MachineSnapshotClient machineSnapshotClient,
            OperationInventoryClient operationInventoryClient,
            OperationReportService operationReportService) {
        this.transactionReportService = transactionReportService;
        this.machineSnapshotClient = machineSnapshotClient;
        this.operationInventoryClient = operationInventoryClient;
        this.operationReportService = operationReportService;
    }

    public DashboardResponse getDashboard(String tenantId, ReportPeriod period) {
        return getDashboard(tenantId, period, true);
    }

    public DashboardResponse getDashboard(String tenantId, ReportPeriod period, boolean includePlatformTransactions) {
        return getDashboard(tenantId, period, includePlatformTransactions, null, null);
    }

    public DashboardResponse getDashboard(String tenantId, ReportPeriod period,
            boolean includePlatformTransactions, LocalDate startDate, LocalDate endDate) {
        String normalizedTenant = tenantId == null ? null : tenantId.trim();
        boolean hasTenant = normalizedTenant != null && !normalizedTenant.isBlank();

        TransactionSummaryResponse transactions = resolveTransactionSummary(
                normalizedTenant, period, startDate, endDate, includePlatformTransactions, hasTenant);
        Map<String, String> upstream = new LinkedHashMap<>();
        upstream.put("order-service", transactions == null ? "skipped-missing-tenant" : "local-copy");

        if (!hasTenant) {
            markTenantSourcesSkipped(upstream);
            return new DashboardResponse(transactions, emptyMachines(), emptyAlerts(), emptyInventory(), upstream, List.of(), null);
        }

        List<MachineSnapshot> machineSnapshots = fetchList(upstream, "machine-service",
                () -> machineSnapshotClient.listMachines(normalizedTenant));
        List<LocationSnapshot> locations = fetchList(upstream, "machine-locations",
                () -> machineSnapshotClient.listLocations(normalizedTenant));
        List<MachineAlertSnapshot> alertSnapshots = fetchList(upstream, "machine-alerts",
                () -> machineSnapshotClient.listAlerts(normalizedTenant));

        MachineStatusSummary machines = "ok".equals(upstream.get("machine-service"))
                ? summarizeMachines(machineSnapshots) : emptyMachines();
        AlertStatusSummary alerts = "ok".equals(upstream.get("machine-alerts"))
                ? summarizeAlerts(alertSnapshots) : emptyAlerts();

        InventoryStatusSummary inventory = emptyInventory();
        OperationReportResponse operations = null;
        Long operationTenantId = parseOperationTenantId(normalizedTenant, upstream);
        if (operationTenantId != null) {
            List<BottleSnapshot> bottles = fetchList(upstream, "operation-service",
                    () -> operationInventoryClient.listBottles(operationTenantId));
            if ("ok".equals(upstream.get("operation-service"))) {
                inventory = summarizeInventory(bottles);
            }
            operations = operationReportService.getSummary(operationTenantId, period);
            if (operations != null) {
                upstream.putAll(operations.upstream());
            }
        }

        List<MachineLocationSummary> distribution = "ok".equals(upstream.get("machine-service"))
                ? summarizeLocations(machineSnapshots, locations) : List.of();
        return new DashboardResponse(transactions, machines, alerts, inventory, upstream, distribution, operations);
    }

    /**
     * Dashboard projection for actors restricted to assigned machines and/or locations.
     * Bottle rows do not contain placement information, therefore tenant-wide inventory
     * and operation summaries are deliberately omitted instead of leaking data.
     */
    public DashboardResponse getAssignedScopeDashboard(
            String tenantId, ReportPeriod period, LocalDate startDate, LocalDate endDate,
            Set<Long> allowedMachineIds, Set<Long> allowedLocationIds) {
        String normalizedTenant = tenantId == null ? "" : tenantId.trim();
        if (normalizedTenant.isBlank()) {
            throw new IllegalArgumentException("tenantId is required");
        }

        Map<String, String> upstream = new LinkedHashMap<>();
        List<MachineSnapshot> allMachines = fetchList(upstream, "machine-service",
                () -> machineSnapshotClient.listMachines(normalizedTenant));
        List<LocationSnapshot> allLocations = fetchList(upstream, "machine-locations",
                () -> machineSnapshotClient.listLocations(normalizedTenant));
        List<MachineAlertSnapshot> allAlerts = fetchList(upstream, "machine-alerts",
                () -> machineSnapshotClient.listAlerts(normalizedTenant));

        List<MachineSnapshot> machines = allMachines.stream()
                .filter(machine -> isAllowed(machine.id(), machine.locationId(),
                        allowedMachineIds, allowedLocationIds))
                .toList();
        Set<Long> visibleMachineIds = machines.stream()
                .map(MachineSnapshot::id).filter(java.util.Objects::nonNull)
                .collect(java.util.stream.Collectors.toUnmodifiableSet());
        List<MachineAlertSnapshot> alerts = allAlerts.stream()
                .filter(alert -> isAllowed(alert.machineId(), alert.locationId(),
                        visibleMachineIds, allowedLocationIds))
                .toList();
        List<LocationSnapshot> locations = allLocations.stream()
                .filter(location -> allowedLocationIds.isEmpty()
                        || parsePositiveLong(location.locationId())
                                .map(allowedLocationIds::contains).orElse(false))
                .toList();

        TransactionSummaryResponse transactions = null;
        if (visibleMachineIds.size() == 1) {
            String machineId = visibleMachineIds.iterator().next().toString();
            transactions = transactionReportService.getSummary(
                    period, startDate, endDate, normalizedTenant, machineId, null);
            upstream.put("order-service", "local-copy-assigned-machine");
        } else {
            upstream.put("order-service", "skipped-assigned-multi-machine-scope");
        }
        markOperationSkipped(upstream, "skipped-assigned-scope-no-placement-link");

        return new DashboardResponse(
                transactions,
                "ok".equals(upstream.get("machine-service")) ? summarizeMachines(machines) : emptyMachines(),
                "ok".equals(upstream.get("machine-alerts")) ? summarizeAlerts(alerts) : emptyAlerts(),
                emptyInventory(),
                upstream,
                "ok".equals(upstream.get("machine-service"))
                        ? summarizeLocations(machines, locations) : List.of(),
                null);
    }

    private TransactionSummaryResponse resolveTransactionSummary(
            String tenantId, ReportPeriod period, LocalDate startDate, LocalDate endDate,
            boolean includePlatformTransactions, boolean hasTenant) {
        if (includePlatformTransactions) {
            return transactionReportService.getSummary(period, startDate, endDate);
        }
        return hasTenant
                ? transactionReportService.getSummary(period, startDate, endDate, tenantId, null, null)
                : null;
    }

    private <T> List<T> fetchList(Map<String, String> upstream, String key, Supplier<List<T>> supplier) {
        try {
            List<T> data = supplier.get();
            upstream.put(key, "ok");
            return data;
        } catch (UpstreamUnavailableException ex) {
            upstream.put(key, "unavailable");
            return List.of();
        }
    }

    private Long parseOperationTenantId(String tenantId, Map<String, String> upstream) {
        try {
            long parsed = Long.parseLong(tenantId);
            if (parsed <= 0) throw new NumberFormatException();
            return parsed;
        } catch (NumberFormatException ex) {
            String reason = tenantId.matches("-?\\d+") ? "skipped-invalid-tenant" : "skipped-non-numeric-tenant";
            markOperationSkipped(upstream, reason);
            return null;
        }
    }

    private void markTenantSourcesSkipped(Map<String, String> upstream) {
        upstream.put("machine-service", "skipped-missing-tenant");
        upstream.put("machine-locations", "skipped-missing-tenant");
        upstream.put("machine-alerts", "skipped-missing-tenant");
        markOperationSkipped(upstream, "skipped-missing-tenant");
    }

    private void markOperationSkipped(Map<String, String> upstream, String reason) {
        for (String key : List.of("operation-service", "operation-batches", "operation-consumption", "operation-maintenance")) {
            upstream.put(key, reason);
        }
        upstream.put("operation-failures", "unsupported-missing-list-api");
    }

    private List<MachineLocationSummary> summarizeLocations(
            List<MachineSnapshot> machines, List<LocationSnapshot> locations) {
        Map<String, LocationSnapshot> metadata = new LinkedHashMap<>();
        Map<String, List<MachineSnapshot>> grouped = new LinkedHashMap<>();
        for (LocationSnapshot location : locations) {
            metadata.put(location.locationId(), location);
            grouped.putIfAbsent(location.locationId(), new ArrayList<>());
        }
        for (MachineSnapshot machine : machines) {
            String locationId = machine.locationId();
            if (locationId != null && locationId.isBlank()) locationId = null;
            grouped.computeIfAbsent(locationId, key -> new ArrayList<>()).add(machine);
        }
        return grouped.entrySet().stream()
                .sorted(Map.Entry.comparingByKey(Comparator.nullsLast(Comparator.naturalOrder())))
                .map(entry -> {
                    LocationSnapshot location = metadata.get(entry.getKey());
                    return new MachineLocationSummary(
                            entry.getKey(),
                            location == null ? null : location.name(),
                            location == null ? null : location.active(),
                            location != null,
                            summarizeMachines(entry.getValue()));
                }).toList();
    }

    private MachineStatusSummary summarizeMachines(List<MachineSnapshot> machines) {
        int online = 0, offline = 0, unstable = 0, disabled = 0, maintenance = 0, error = 0, unknown = 0;
        for (MachineSnapshot machine : machines) {
            switch (normalize(machine.operationalStatus())) {
                case "ONLINE" -> online++;
                case "OFFLINE" -> offline++;
                case "UNSTABLE" -> unstable++;
                case "DISABLED" -> disabled++;
                case "MAINTENANCE" -> maintenance++;
                case "ERROR" -> error++;
                default -> unknown++;
            }
        }
        return new MachineStatusSummary(machines.size(), online, offline, unstable, disabled, maintenance, error, unknown);
    }

    private AlertStatusSummary summarizeAlerts(List<MachineAlertSnapshot> alerts) {
        int open = 0, acknowledged = 0, assigned = 0, escalated = 0, resolved = 0;
        for (MachineAlertSnapshot alert : alerts) {
            switch (normalize(alert.status())) {
                case "OPEN" -> open++;
                case "ACKNOWLEDGED" -> acknowledged++;
                case "ASSIGNED" -> assigned++;
                case "ESCALATED" -> escalated++;
                case "RESOLVED" -> resolved++;
                default -> { }
            }
        }
        return new AlertStatusSummary(alerts.size(), open, acknowledged, assigned, escalated, resolved);
    }

    private InventoryStatusSummary summarizeInventory(List<BottleSnapshot> bottles) {
        int available = 0, installed = 0, nearlyEmpty = 0, empty = 0, damaged = 0, expired = 0;
        for (BottleSnapshot bottle : bottles) {
            switch (normalize(bottle.status())) {
                case "AVAILABLE" -> available++;
                case "INSTALLED" -> installed++;
                case "NEARLY_EMPTY" -> nearlyEmpty++;
                case "EMPTY" -> empty++;
                case "DAMAGED" -> damaged++;
                case "EXPIRED" -> expired++;
                default -> { }
            }
        }
        return new InventoryStatusSummary(bottles.size(), available, installed, nearlyEmpty, empty, damaged, expired);
    }

    private static String normalize(String value) {
        return value == null ? "" : value.trim().toUpperCase(Locale.ROOT);
    }

    private static boolean isAllowed(Long machineId, String locationId,
            Set<Long> allowedMachineIds, Set<Long> allowedLocationIds) {
        if (!allowedMachineIds.isEmpty()
                && (machineId == null || !allowedMachineIds.contains(machineId))) return false;
        return allowedLocationIds.isEmpty() || parsePositiveLong(locationId)
                .map(allowedLocationIds::contains).orElse(false);
    }

    private static java.util.Optional<Long> parsePositiveLong(String value) {
        if (value == null || value.isBlank()) return java.util.Optional.empty();
        try {
            long parsed = Long.parseLong(value.trim());
            return parsed > 0 ? java.util.Optional.of(parsed) : java.util.Optional.empty();
        } catch (NumberFormatException ex) {
            return java.util.Optional.empty();
        }
    }

    private static MachineStatusSummary emptyMachines() {
        return new MachineStatusSummary(0, 0, 0, 0, 0, 0, 0, 0);
    }

    private static AlertStatusSummary emptyAlerts() {
        return new AlertStatusSummary(0, 0, 0, 0, 0, 0);
    }

    private static InventoryStatusSummary emptyInventory() {
        return new InventoryStatusSummary(0, 0, 0, 0, 0, 0, 0);
    }
}
