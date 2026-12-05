package com.scentstation.reporting.service;

import com.scentstation.reporting.client.MachineSnapshotClient;
import com.scentstation.reporting.dto.integration.IdentityActor;
import com.scentstation.reporting.dto.integration.MachineSnapshot;
import com.scentstation.reporting.security.ReportingPermissions;
import com.scentstation.reporting.security.ReportingTenantScope;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/** Resolves location and multi-machine filters against authoritative Machine Service data. */
@Service
public class ReportingMachineScopeService {
    private static final int MAX_MACHINE_FILTERS = 100;

    private final MachineSnapshotClient machines;

    public ReportingMachineScopeService(MachineSnapshotClient machines) {
        this.machines = machines;
    }

    public FinancialScope resolve(Long requestedTenantId, String legacyMachineId,
                                  Collection<String> requestedMachineIds, String locationId) {
        String tenantId = ReportingTenantScope.resolve(requestedTenantId);
        List<String> requested = normalize(legacyMachineId, requestedMachineIds);
        boolean filtered = !requested.isEmpty() || hasText(locationId);

        if (tenantId == null) {
            if (filtered) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "tenantId is required when filtering by location or machines");
            }
            return new FinancialScope(null, List.of());
        }

        IdentityActor actor = ReportingPermissions.current();
        boolean platform = ReportingPermissions.has(actor, ReportingPermissions.PLATFORM);
        if (!filtered && platformOrUnrestricted(platform, actor)) {
            return new FinancialScope(tenantId, List.of());
        }
        List<MachineSnapshot> tenantMachines = machines.listMachines(tenantId);
        List<MachineSnapshot> permitted = tenantMachines.stream()
                .filter(machine -> platform || permittedForActor(machine, actor))
                .toList();

        if (hasText(locationId)) {
            String cleanLocation = locationId.trim();
            permitted = permitted.stream()
                    .filter(machine -> cleanLocation.equals(machine.locationId()))
                    .toList();
            if (permitted.isEmpty()) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND,
                        "No accessible machines were found at the requested location");
            }
        }

        Set<String> permittedIds = permitted.stream()
                .map(machine -> machine.id().toString())
                .collect(java.util.stream.Collectors.toCollection(LinkedHashSet::new));
        if (!requested.isEmpty()) {
            if (!permittedIds.containsAll(requested)) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                        "One or more machines are outside the accessible reporting scope");
            }
            if (hasText(locationId)) {
                permittedIds.retainAll(requested);
                if (permittedIds.size() != requested.size()) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                            "Every selected machine must belong to the requested location");
                }
            } else {
                permittedIds = new LinkedHashSet<>(requested);
            }
        } else if (!hasText(locationId) && platformOrUnrestricted(platform, actor)) {
            return new FinancialScope(tenantId, List.of());
        }

        return new FinancialScope(tenantId, List.copyOf(permittedIds));
    }

    private boolean permittedForActor(MachineSnapshot machine, IdentityActor actor) {
        if (!actor.machineIds().isEmpty() && !actor.machineIds().contains(machine.id())) return false;
        if (!actor.locationIds().isEmpty()) {
            try {
                return machine.locationId() != null
                        && actor.locationIds().contains(Long.parseLong(machine.locationId()));
            } catch (NumberFormatException ignored) {
                return false;
            }
        }
        return true;
    }

    private boolean platformOrUnrestricted(boolean platform, IdentityActor actor) {
        return platform || (actor.machineIds().isEmpty() && actor.locationIds().isEmpty());
    }

    private List<String> normalize(String legacyMachineId, Collection<String> machineIds) {
        LinkedHashSet<String> result = new LinkedHashSet<>();
        if (hasText(legacyMachineId)) result.add(requireNumeric(legacyMachineId));
        if (machineIds != null) {
            machineIds.stream().filter(this::hasText).map(this::requireNumeric).forEach(result::add);
        }
        if (result.size() > MAX_MACHINE_FILTERS) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "At most " + MAX_MACHINE_FILTERS + " machines may be selected");
        }
        return List.copyOf(result);
    }

    private String requireNumeric(String value) {
        String clean = value.trim();
        try {
            if (Long.parseLong(clean) <= 0) throw new NumberFormatException();
            return clean;
        } catch (NumberFormatException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "machineIds must be positive numbers");
        }
    }

    private boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    public record FinancialScope(String tenantId, List<String> machineIds) {
        public String singleMachineId() {
            return machineIds.size() == 1 ? machineIds.getFirst() : null;
        }
    }
}
