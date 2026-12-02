package com.scentstation.reporting.service;

import com.scentstation.reporting.client.MachineSnapshotClient;
import com.scentstation.reporting.client.OperationInventoryClient;
import com.scentstation.reporting.client.UpstreamUnavailableException;
import com.scentstation.reporting.dto.OperationalReportResponse;
import com.scentstation.reporting.dto.OperationalReportResponse.*;
import com.scentstation.reporting.dto.integration.*;
import com.scentstation.reporting.repository.TransactionRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.*;
import java.util.*;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;

@Service
public class OperationalAnalyticsService {

    private static final BigDecimal DEFAULT_REFILL_THRESHOLD = new BigDecimal("10");
    private static final BigDecimal ABNORMAL_ADJUSTMENT_DROP = new BigDecimal("20");
    private static final Set<String> ACTIVE_MAINTENANCE =
            Set.of("OPEN", "ASSIGNED", "IN_PROGRESS", "WAITING_FOR_PARTS", "READY_FOR_TEST");
    private static final Set<String> CONSUMPTION_MOVEMENTS =
            Set.of("CUSTOMER_CONSUMPTION", "DIAGNOSTIC_CONSUMPTION");
    private static final Set<String> PLACEMENT_MOVEMENTS = Set.of("INSTALL", "REPLACE");

    private final MachineSnapshotClient machines;
    private final OperationInventoryClient operations;
    private final ZoneId sourceZone;
    private final Clock clock;
    private final TransactionRepository transactions;

    @Autowired
    public OperationalAnalyticsService(
            MachineSnapshotClient machines,
            OperationInventoryClient operations,
            TransactionRepository transactions,
            @Value("${integration.operation.zone-id:UTC}") String sourceZone,
            @Value("${reporting.zone-id:Asia/Ho_Chi_Minh}") String reportZone) {
        this(machines, operations, transactions, ZoneId.of(sourceZone), Clock.system(ZoneId.of(reportZone)));
    }

    OperationalAnalyticsService(
            MachineSnapshotClient machines,
            OperationInventoryClient operations,
            TransactionRepository transactions,
            ZoneId sourceZone,
            Clock clock) {
        this.machines = machines;
        this.operations = operations;
        this.sourceZone = sourceZone;
        this.clock = clock;
        this.transactions = transactions;
    }

    public OperationalReportResponse report(
            String tenantId, LocalDate start, LocalDate end,
            Long machineId, String locationId, Long productId, BigDecimal refillThreshold) {
        return report(tenantId, start, end, machineId, locationId, productId, refillThreshold, Set.of(), Set.of());
    }

    public OperationalReportResponse report(
            String tenantId, LocalDate start, LocalDate end,
            Long machineId, String locationId, Long productId, BigDecimal refillThreshold,
            Set<Long> allowedMachineIds, Set<Long> allowedLocationIds) {
        return report(tenantId, start, end, machineId, locationId, productId, refillThreshold,
                allowedMachineIds, allowedLocationIds, Set.of());
    }

    public OperationalReportResponse report(
            String tenantId, LocalDate start, LocalDate end,
            Long machineId, String locationId, Long productId, BigDecimal refillThreshold,
            Set<Long> allowedMachineIds, Set<Long> allowedLocationIds, Set<Long> selectedMachineIds) {
        long numericTenant = parseTenant(tenantId);
        BigDecimal threshold = validateAndNormalize(start, end, refillThreshold);
        Set<Long> scopedMachineIds = allowedMachineIds == null ? Set.of() : allowedMachineIds;
        Set<Long> scopedLocationIds = allowedLocationIds == null ? Set.of() : allowedLocationIds;
        Set<Long> selectedMachines = selectedMachineIds == null ? Set.of() : selectedMachineIds;
        boolean actorScoped = !scopedMachineIds.isEmpty() || !scopedLocationIds.isEmpty();
        boolean machineScoped = actorScoped || machineId != null || !blank(locationId) || !selectedMachines.isEmpty();

        UpstreamBundle data = fetchUpstream(tenantId, numericTenant);
        List<MachineSnapshot> machineRows = filterMachines(
                data.machines(), machineId, locationId, scopedMachineIds, scopedLocationIds, selectedMachines);
        Set<Long> allowedMachines = machineRows.stream().map(MachineSnapshot::id).collect(Collectors.toSet());
        Map<Long, MachineSnapshot> machineIndex = indexBy(machineRows, MachineSnapshot::id);

        List<MachineAlertSnapshot> alerts = data.alerts().stream()
                .filter(row -> allowedMachines.contains(row.machineId()))
                .filter(row -> inRange(row.firstSeenAt(), start, end))
                .toList();
        List<DispenseCommandSnapshot> commands = data.commands().stream()
                .filter(row -> allowedMachines.contains(row.machineId()))
                .filter(row -> inRange(row.issuedAt(), start, end))
                .toList();
        List<MaintenanceTicketSnapshot> tickets = data.tickets().stream()
                .filter(row -> row.machineId() != null && allowedMachines.contains(row.machineId()))
                .filter(row -> inRange(row.createdAt(), start, end))
                .toList();

        Map<Long, InventoryMovementSnapshot> latestPlacement = latestPlacements(data.movements());
        Map<Long, BottleSnapshot> allBottleIndex = indexBy(data.bottles(), BottleSnapshot::id);
        List<BottleSnapshot> filteredBottles = filterBottles(
                data.bottles(), productId, machineScoped, latestPlacement, allowedMachines);
        Set<Long> allowedBottles = filteredBottles.stream().map(BottleSnapshot::id).collect(Collectors.toSet());
        List<InventoryMovementSnapshot> movements = data.movements().stream()
                .filter(row -> inRange(row.createdAt(), start, end))
                .filter(row -> row.bottleId() == null || allowedBottles.contains(row.bottleId()))
                .filter(row -> machineId == null || machineId.equals(row.machineId()))
                .filter(row -> !machineScoped || (row.machineId() != null && allowedMachines.contains(row.machineId())))
                .toList();

        List<String> paidOrders = findPaidOrderIds(tenantId, start, end, machineId, productId, machineScoped, allowedMachines);

        return new OperationalReportResponse(
                tenantId, start, end,
                buildMachinePerformance(machineRows, commands, alerts),
                buildSprayPerformance(commands, movements, allBottleIndex, machineIndex, paidOrders),
                buildInventoryPerformance(filteredBottles, movements, latestPlacement, threshold),
                buildIncidentPerformance(alerts, tickets, machineIndex),
                Map.copyOf(data.upstreamStatus()));
    }

    // ── Input & Upstream Loading ──

    private BigDecimal validateAndNormalize(LocalDate start, LocalDate end, BigDecimal refillThreshold) {
        if (start == null || end == null || start.isAfter(end)) {
            throw new IllegalArgumentException("A valid startDate/endDate range is required");
        }
        BigDecimal threshold = refillThreshold == null ? DEFAULT_REFILL_THRESHOLD : refillThreshold;
        if (threshold.signum() < 0) {
            throw new IllegalArgumentException("refillThreshold must not be negative");
        }
        return threshold;
    }

    private UpstreamBundle fetchUpstream(String tenantId, long numericTenant) {
        Map<String, String> status = new LinkedHashMap<>();
        return new UpstreamBundle(
                fetch(status, "machine-service", () -> machines.listMachines(tenantId)),
                fetch(status, "machine-alerts", () -> machines.listAlerts(tenantId)),
                fetch(status, "machine-commands", () -> machines.listDispenseCommands(tenantId)),
                fetch(status, "operation-bottles", () -> operations.listBottles(numericTenant)),
                fetch(status, "operation-movements", () -> operations.listMovements(numericTenant)),
                fetch(status, "operation-maintenance", () -> operations.listMaintenanceTickets(numericTenant)),
                status);
    }

    private List<MachineSnapshot> filterMachines(
            List<MachineSnapshot> rows, Long machineId, String locationId,
            Set<Long> scopedMachineIds, Set<Long> scopedLocationIds, Set<Long> selectedMachineIds) {
        return rows.stream()
                .filter(row -> machineId == null || machineId.equals(row.id()))
                .filter(row -> blank(locationId) || locationId.trim().equals(row.locationId()))
                .filter(row -> scopedMachineIds.isEmpty() || scopedMachineIds.contains(row.id()))
                .filter(row -> scopedLocationIds.isEmpty() || matchesLocation(row.locationId(), scopedLocationIds))
                .filter(row -> selectedMachineIds.isEmpty() || selectedMachineIds.contains(row.id()))
                .toList();
    }

    private List<BottleSnapshot> filterBottles(
            List<BottleSnapshot> bottles, Long productId, boolean actorScoped,
            Map<Long, InventoryMovementSnapshot> latestPlacement, Set<Long> allowedMachines) {
        return bottles.stream()
                .filter(row -> productId == null || productId.equals(row.productId()))
                .filter(row -> {
                    if (!actorScoped) return true;
                    InventoryMovementSnapshot placement = latestPlacement.get(row.id());
                    return placement != null && placement.machineId() != null
                            && allowedMachines.contains(placement.machineId());
                })
                .toList();
    }

    private List<String> findPaidOrderIds(
            String tenantId, LocalDate start, LocalDate end, Long machineId, Long productId,
            boolean actorScoped, Set<Long> allowedMachines) {
        LocalDateTime from = start.atStartOfDay();
        LocalDateTime to = end.plusDays(1).atStartOfDay();
        if (machineId != null || !actorScoped) {
            return transactions.findPaidOrderIds(from, to, tenantId,
                    machineId == null ? null : machineId.toString(), productId);
        }
        if (allowedMachines.isEmpty()) return List.of();
        List<String> machineIds = allowedMachines.stream().map(String::valueOf).toList();
        return transactions.findPaidOrderIdsInMachines(from, to, tenantId, machineIds, productId);
    }

    // ── Machine Performance ──

    private MachinePerformance buildMachinePerformance(
            List<MachineSnapshot> rows, List<DispenseCommandSnapshot> commands, List<MachineAlertSnapshot> alerts) {
        Map<String, Long> statuses = countBy(rows, row -> normalize(row.operationalStatus()));
        Map<Long, long[]> commandCounts = new HashMap<>();
        for (DispenseCommandSnapshot command : commands) {
            if (command.machineId() == null) continue;
            long[] counts = commandCounts.computeIfAbsent(command.machineId(), key -> new long[3]);
            if (successful(command)) counts[0]++;
            else if (failed(command)) counts[1]++;
            else counts[2]++;
        }
        Map<Long, Long> alertCounts = alerts.stream()
                .filter(a -> a.machineId() != null)
                .collect(Collectors.groupingBy(MachineAlertSnapshot::machineId, Collectors.counting()));

        List<MachineMetric> details = rows.stream().map(machine -> {
            long[] counts = commandCounts.getOrDefault(machine.id(), new long[3]);
            long total = counts[0] + counts[1] + counts[2];
            long alertCount = alertCounts.getOrDefault(machine.id(), 0L);
            return new MachineMetric(machine.id(), machine.locationId(), normalize(machine.operationalStatus()),
                    counts[0], counts[1], counts[2], rate(counts[0], total), alertCount);
        }).toList();
        return new MachinePerformance(rows.size(), statuses, details);
    }

    // ── Spray Performance ──

    private SprayPerformance buildSprayPerformance(
            List<DispenseCommandSnapshot> commands, List<InventoryMovementSnapshot> movements,
            Map<Long, BottleSnapshot> bottles, Map<Long, MachineSnapshot> machineIndex, List<String> paidOrders) {
        long success = commands.stream().filter(this::successful).count();
        long failed = commands.stream().filter(this::failed).count();
        long unknown = commands.size() - success - failed;
        long diagnostic = commands.stream().filter(this::successful)
                .filter(c -> "DIAGNOSTIC".equals(normalize(c.commandType()))).count();
        long customer = success - diagnostic;

        Map<Long, Long> byMachine = commands.stream().filter(this::successful)
                .collect(Collectors.groupingBy(DispenseCommandSnapshot::machineId, LinkedHashMap::new, Collectors.counting()));
        Map<Long, Long> failedByMachine = commands.stream().filter(this::failed)
                .collect(Collectors.groupingBy(DispenseCommandSnapshot::machineId, LinkedHashMap::new, Collectors.counting()));

        Map<Long, Long> byProduct = countSpraysByProduct(movements, bottles);
        Long mostSelected = byProduct.entrySet().stream()
                .max(Map.Entry.<Long, Long>comparingByValue().thenComparing(Map.Entry.comparingByKey()))
                .map(Map.Entry::getKey).orElse(null);

        Set<String> confirmedOrders = commands.stream()
                .filter(c -> successful(c) || failed(c))
                .map(DispenseCommandSnapshot::orderId).filter(id -> !blank(id))
                .collect(Collectors.toSet());
        List<String> paidWithoutConfirmation = paidOrders.stream().distinct()
                .filter(id -> !confirmedOrders.contains(id)).toList();

        return new SprayPerformance(
                commands.size(), success, failed, unknown, customer, diagnostic,
                rate(success, commands.size()), mostSelected, Map.copyOf(byProduct),
                Map.copyOf(byMachine), Map.copyOf(failedByMachine),
                paidWithoutConfirmation.size(), paidWithoutConfirmation,
                buildSuccessRateByLocation(commands, machineIndex),
                buildDailySprayTrend(commands));
    }

    private Map<Long, Long> countSpraysByProduct(
            List<InventoryMovementSnapshot> movements, Map<Long, BottleSnapshot> bottles) {
        Map<Long, Long> byProduct = new LinkedHashMap<>();
        for (InventoryMovementSnapshot movement : movements) {
            if (!"CUSTOMER_CONSUMPTION".equals(movement.movementType())) continue;
            BottleSnapshot bottle = bottles.get(movement.bottleId());
            if (bottle != null) byProduct.merge(bottle.productId(), 1L, Long::sum);
        }
        return byProduct;
    }

    private Map<String, Double> buildSuccessRateByLocation(
            List<DispenseCommandSnapshot> commands, Map<Long, MachineSnapshot> machineIndex) {
        Map<String, List<DispenseCommandSnapshot>> byLocation = new TreeMap<>();
        for (DispenseCommandSnapshot command : commands) {
            byLocation.computeIfAbsent(locationOf(command.machineId(), machineIndex), key -> new ArrayList<>())
                    .add(command);
        }
        Map<String, Double> rates = new LinkedHashMap<>();
        byLocation.forEach((loc, list) -> {
            long ok = list.stream().filter(this::successful).count();
            rates.put(loc, rate(ok, list.size()));
        });
        return Map.copyOf(rates);
    }

    private List<DailySprayMetric> buildDailySprayTrend(List<DispenseCommandSnapshot> commands) {
        Map<LocalDate, List<DispenseCommandSnapshot>> byDate = new TreeMap<>();
        for (DispenseCommandSnapshot command : commands) {
            if (command.issuedAt() == null) continue;
            LocalDate date = command.issuedAt().atZone(clock.getZone()).toLocalDate();
            byDate.computeIfAbsent(date, key -> new ArrayList<>()).add(command);
        }
        return byDate.entrySet().stream().map(entry -> {
            List<DispenseCommandSnapshot> day = entry.getValue();
            long ok = day.stream().filter(this::successful).count();
            long fail = day.stream().filter(this::failed).count();
            return new DailySprayMetric(entry.getKey(), day.size(), ok, fail, day.size() - ok - fail, rate(ok, day.size()));
        }).toList();
    }

    // ── Inventory Performance ──

    private InventoryPerformance buildInventoryPerformance(
            List<BottleSnapshot> bottles, List<InventoryMovementSnapshot> movements,
            Map<Long, InventoryMovementSnapshot> latestPlacement, BigDecimal threshold) {
        BigDecimal totalRemaining = bottles.stream()
                .map(BottleSnapshot::currentQuantity).filter(Objects::nonNull)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        Map<String, Long> statuses = countBy(bottles, row -> normalize(row.status()));
        Map<Long, BigDecimal> remainingByProduct = new LinkedHashMap<>();
        for (BottleSnapshot bottle : bottles) {
            remainingByProduct.merge(bottle.productId(), bottle.currentQuantity(), BigDecimal::add);
        }

        Map<Long, BottleSnapshot> bottleIndex = indexBy(bottles, BottleSnapshot::id);
        Map<Long, BigDecimal> consumedByProduct = new LinkedHashMap<>();
        Map<LocalDate, BigDecimal> dailyConsumption = new TreeMap<>();
        List<InventoryAdjustmentRecord> adjustmentHistory = new ArrayList<>();
        List<AbnormalConsumptionRecord> abnormalConsumptions = new ArrayList<>();
        long refills = 0, replacements = 0, adjustments = 0;

        for (InventoryMovementSnapshot movement : movements) {
            String type = normalize(movement.movementType());
            switch (type) {
                case "REFILL" -> refills++;
                case "REPLACE" -> replacements++;
                case "ADJUSTMENT" -> {
                    adjustments++;
                    recordAdjustment(movement, bottleIndex, adjustmentHistory, abnormalConsumptions);
                }
                default -> { }
            }
            if (CONSUMPTION_MOVEMENTS.contains(type)) {
                recordConsumption(movement, bottleIndex, consumedByProduct, dailyConsumption, abnormalConsumptions);
            }
        }

        List<RefillCandidate> candidates = bottles.stream()
                .filter(b -> b.currentQuantity().compareTo(threshold) <= 0)
                .map(b -> toRefillCandidate(b, latestPlacement.get(b.id()), threshold))
                .toList();
        List<SlotStockItem> stockBySlot = bottles.stream()
                .map(b -> toSlotStockItem(b, latestPlacement.get(b.id())))
                .toList();

        return new InventoryPerformance(
                totalRemaining, statuses, Map.copyOf(remainingByProduct), Map.copyOf(consumedByProduct),
                refills, replacements, adjustments, candidates, stockBySlot,
                Collections.unmodifiableMap(new LinkedHashMap<>(dailyConsumption)),
                List.copyOf(adjustmentHistory), List.copyOf(abnormalConsumptions));
    }

    private void recordAdjustment(
            InventoryMovementSnapshot movement, Map<Long, BottleSnapshot> bottleIndex,
            List<InventoryAdjustmentRecord> history, List<AbnormalConsumptionRecord> abnormals) {
        history.add(new InventoryAdjustmentRecord(
                movement.id(), movement.bottleId(), movement.machineId(), movement.slotId(),
                movement.quantityBefore(), movement.quantityAfter(), movement.difference(),
                movement.actorId(), movement.reason(), movement.createdAt()));
        if (movement.quantityBefore() == null || movement.quantityAfter() == null) return;

        BigDecimal drop = movement.quantityBefore().subtract(movement.quantityAfter());
        if (drop.compareTo(ABNORMAL_ADJUSTMENT_DROP) > 0) {
            BottleSnapshot bottle = bottleIndex.get(movement.bottleId());
            abnormals.add(new AbnormalConsumptionRecord(
                    movement.id(), movement.bottleId(),
                    bottle == null ? null : bottle.productId(),
                    movement.machineId(), drop, ABNORMAL_ADJUSTMENT_DROP,
                    "Large negative inventory adjustment"));
        }
    }

    private void recordConsumption(
            InventoryMovementSnapshot movement, Map<Long, BottleSnapshot> bottleIndex,
            Map<Long, BigDecimal> consumed, Map<LocalDate, BigDecimal> dailyConsumption,
            List<AbnormalConsumptionRecord> abnormals) {
        BottleSnapshot bottle = bottleIndex.get(movement.bottleId());
        if (bottle == null || movement.quantityBefore() == null || movement.quantityAfter() == null) return;

        BigDecimal used = movement.quantityBefore().subtract(movement.quantityAfter());
        consumed.merge(bottle.productId(), used, BigDecimal::add);
        if (movement.createdAt() != null) {
            LocalDate date = movement.createdAt().atZone(sourceZone).withZoneSameInstant(clock.getZone()).toLocalDate();
            dailyConsumption.merge(date, used, BigDecimal::add);
        }
        BigDecimal calibrated = bottle.calibratedConsumptionPerSpray();
        if (calibrated != null && calibrated.signum() > 0
                && used.compareTo(calibrated.multiply(BigDecimal.valueOf(2))) > 0) {
            abnormals.add(new AbnormalConsumptionRecord(
                    movement.id(), movement.bottleId(), bottle.productId(),
                    movement.machineId(), used, calibrated,
                    "Consumption exceeded 2x calibrated amount per spray"));
        }
    }

    private RefillCandidate toRefillCandidate(
            BottleSnapshot bottle, InventoryMovementSnapshot placement, BigDecimal threshold) {
        return new RefillCandidate(
                bottle.id(), bottle.productId(),
                placement == null ? null : placement.machineId(),
                placement == null ? null : placement.slotId(),
                bottle.currentQuantity(), threshold);
    }

    private SlotStockItem toSlotStockItem(BottleSnapshot bottle, InventoryMovementSnapshot placement) {
        return new SlotStockItem(
                bottle.id(), bottle.productId(),
                placement == null ? null : placement.machineId(),
                placement == null ? null : placement.slotId(),
                bottle.currentQuantity(), normalize(bottle.status()));
    }

    // ── Incident & Maintenance Performance ──

    private IncidentPerformance buildIncidentPerformance(
            List<MachineAlertSnapshot> alerts, List<MaintenanceTicketSnapshot> tickets,
            Map<Long, MachineSnapshot> machineIndex) {
        Map<String, Long> byType = countBy(alerts, row -> normalize(row.type()));
        Map<String, Long> bySeverity = countBy(alerts, row -> normalize(row.severity()));
        Map<String, Long> byStatus = countBy(alerts, row -> normalize(row.status()));
        Map<String, Long> maintenanceByStatus = countBy(tickets, row -> normalize(row.status()));

        double avgAcknowledge = averageHours(alerts.stream()
                .filter(a -> a.firstSeenAt() != null && a.acknowledgedAt() != null)
                .map(a -> Duration.between(a.firstSeenAt(), a.acknowledgedAt())).toList());

        List<MachineAlertSnapshot> resolvedAlerts = alerts.stream()
                .filter(a -> a.firstSeenAt() != null && a.resolvedAt() != null).toList();
        List<Duration> alertDurations = resolvedAlerts.stream()
                .map(a -> Duration.between(a.firstSeenAt(), a.resolvedAt())).toList();

        Map<Long, List<Duration>> durationsByMachine = new TreeMap<>();
        Map<String, List<Duration>> durationsByLocation = new TreeMap<>();
        for (MachineAlertSnapshot alert : resolvedAlerts) {
            Duration duration = Duration.between(alert.firstSeenAt(), alert.resolvedAt());
            if (alert.machineId() != null) {
                durationsByMachine.computeIfAbsent(alert.machineId(), key -> new ArrayList<>()).add(duration);
            }
            durationsByLocation.computeIfAbsent(locationOf(alert.machineId(), machineIndex), key -> new ArrayList<>())
                    .add(duration);
        }

        List<Duration> ticketDurations = tickets.stream()
                .filter(t -> t.createdAt() != null && t.closedAt() != null)
                .map(t -> Duration.between(t.createdAt(), t.closedAt())).toList();
        long overdueTickets = tickets.stream()
                .filter(t -> ACTIVE_MAINTENANCE.contains(normalize(t.status())))
                .filter(t -> t.dueAt() != null && t.dueAt().atZone(sourceZone).toInstant().isBefore(clock.instant()))
                .count();

        List<Long> highFailureMachines = alerts.stream()
                .filter(a -> a.machineId() != null)
                .collect(Collectors.groupingBy(MachineAlertSnapshot::machineId, Collectors.counting()))
                .entrySet().stream()
                .filter(e -> e.getValue() >= 3)
                .sorted(Map.Entry.<Long, Long>comparingByValue().reversed())
                .map(Map.Entry::getKey).toList();

        return new IncidentPerformance(
                byType, bySeverity, byStatus, maintenanceByStatus,
                avgAcknowledge, averageHours(alertDurations), averageHours(ticketDurations),
                round(sumHours(ticketDurations)), highFailureMachines, overdueTickets,
                averageHoursByKey(durationsByMachine), averageHoursByKey(durationsByLocation),
                round(sumHours(alertDurations)));
    }

    // ── Utilities ──

    private Map<Long, InventoryMovementSnapshot> latestPlacements(List<InventoryMovementSnapshot> allMovements) {
        Map<Long, InventoryMovementSnapshot> latest = new HashMap<>();
        for (InventoryMovementSnapshot movement : allMovements) {
            if (movement.bottleId() == null || movement.createdAt() == null) continue;
            if (PLACEMENT_MOVEMENTS.contains(normalize(movement.movementType()))) {
                latest.merge(movement.bottleId(), movement,
                        (a, b) -> a.createdAt().isAfter(b.createdAt()) ? a : b);
            }
        }
        return latest;
    }

    private <T> List<T> fetch(Map<String, String> status, String key, Supplier<List<T>> source) {
        try {
            List<T> values = source.get();
            status.put(key, "ok");
            return values;
        } catch (UpstreamUnavailableException ex) {
            status.put(key, "unavailable");
            return List.of();
        }
    }

    private <T, K> Map<K, T> indexBy(List<T> items, Function<T, K> keyExtractor) {
        return items.stream().collect(Collectors.toMap(keyExtractor, Function.identity(), (a, b) -> a));
    }

    private <K> Map<K, Double> averageHoursByKey(Map<K, List<Duration>> grouped) {
        Map<K, Double> result = new LinkedHashMap<>();
        grouped.forEach((k, v) -> result.put(k, averageHours(v)));
        return Map.copyOf(result);
    }

    private boolean matchesLocation(String locationId, Set<Long> allowedLocationIds) {
        if (blank(locationId)) return false;
        try {
            return allowedLocationIds.contains(Long.parseLong(locationId.trim()));
        } catch (NumberFormatException ex) {
            return false;
        }
    }

    private String locationOf(Long machineId, Map<Long, MachineSnapshot> machineIndex) {
        if (machineId == null) return "UNASSIGNED";
        MachineSnapshot machine = machineIndex.get(machineId);
        return machine == null || blank(machine.locationId()) ? "UNASSIGNED" : machine.locationId().trim();
    }

    private long parseTenant(String tenantId) {
        try {
            long value = Long.parseLong(tenantId);
            if (value <= 0) throw new NumberFormatException();
            return value;
        } catch (RuntimeException ex) {
            throw new IllegalArgumentException("tenantId must be a positive number");
        }
    }

    private boolean successful(DispenseCommandSnapshot value) {
        return "DISPENSED".equals(normalize(value.status())) && Boolean.TRUE.equals(value.resultSuccess());
    }

    private boolean failed(DispenseCommandSnapshot value) {
        return "FAILED".equals(normalize(value.status())) || Boolean.FALSE.equals(value.resultSuccess());
    }

    private boolean inRange(Instant instant, LocalDate start, LocalDate end) {
        if (instant == null) return false;
        LocalDate date = instant.atZone(clock.getZone()).toLocalDate();
        return !date.isBefore(start) && !date.isAfter(end);
    }

    private boolean inRange(LocalDateTime value, LocalDate start, LocalDate end) {
        if (value == null) return false;
        LocalDate date = value.atZone(sourceZone).withZoneSameInstant(clock.getZone()).toLocalDate();
        return !date.isBefore(start) && !date.isAfter(end);
    }

    private <T> Map<String, Long> countBy(List<T> values, Function<T, String> classifier) {
        return values.stream().collect(Collectors.groupingBy(classifier, LinkedHashMap::new, Collectors.counting()));
    }

    private double rate(long value, long total) {
        return total == 0 ? 0 : round(value * 100.0 / total);
    }

    private double averageHours(List<Duration> values) {
        return values.isEmpty() ? 0 : round(values.stream().mapToLong(Duration::toMinutes).average().orElse(0) / 60.0);
    }

    private double sumHours(List<Duration> values) {
        return values.stream().mapToDouble(d -> Math.max(0, d.toMinutes()) / 60.0).sum();
    }

    private double round(double value) {
        return BigDecimal.valueOf(value).setScale(2, RoundingMode.HALF_UP).doubleValue();
    }

    private String normalize(String value) {
        return value == null ? "UNKNOWN" : value.trim().toUpperCase(Locale.ROOT);
    }

    private boolean blank(String value) {
        return value == null || value.isBlank();
    }

    private record UpstreamBundle(
            List<MachineSnapshot> machines,
            List<MachineAlertSnapshot> alerts,
            List<DispenseCommandSnapshot> commands,
            List<BottleSnapshot> bottles,
            List<InventoryMovementSnapshot> movements,
            List<MaintenanceTicketSnapshot> tickets,
            Map<String, String> upstreamStatus) {}
}
