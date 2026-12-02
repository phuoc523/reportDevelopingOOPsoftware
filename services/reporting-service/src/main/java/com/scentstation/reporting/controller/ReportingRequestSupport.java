package com.scentstation.reporting.controller;

import com.scentstation.reporting.enumtype.ReportPeriod;
import com.scentstation.reporting.security.ReportingPermissions;
import com.scentstation.reporting.service.ReportPeriodRange;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.LocalDate;
import java.util.Locale;
import java.util.Set;
import java.util.List;
import java.util.LinkedHashSet;

/**
 * Shared request validation and scope resolution helpers for reporting controllers.
 */
final class ReportingRequestSupport {

    record OperationalScope(String tenantId, Set<Long> allowedMachineIds, Set<Long> allowedLocationIds) {}

    record DateRange(LocalDate start, LocalDate end) {}

    private ReportingRequestSupport() {}

    static OperationalScope resolveOperationalScope(String requestedTenantId, Long machineId, String locationId) {
        var actor = ReportingPermissions.current();
        boolean platform = ReportingPermissions.has(actor, ReportingPermissions.PLATFORM);
        String resolvedTenant = requestedTenantId;

        if (!platform) {
            if (actor.tenantId() == null || (requestedTenantId != null && !requestedTenantId.isBlank()
                    && !actor.tenantId().toString().equals(requestedTenantId.trim()))) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Tenant access is not allowed");
            }
            resolvedTenant = actor.tenantId().toString();
            if (machineId != null && !actor.machineIds().isEmpty() && !actor.machineIds().contains(machineId)) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Machine access is not allowed");
            }
            if (locationId != null && !locationId.isBlank() && !actor.locationIds().isEmpty()) {
                long requestedLocation = parseLocationId(locationId);
                if (!actor.locationIds().contains(requestedLocation)) {
                    throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Location access is not allowed");
                }
            }
        }

        if (resolvedTenant == null || resolvedTenant.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "tenantId is required");
        }
        return new OperationalScope(
                resolvedTenant.trim(),
                platform ? Set.of() : actor.machineIds(),
                platform ? Set.of() : actor.locationIds()
        );
    }

    static DateRange resolveDateRange(String periodValue, LocalDate start, LocalDate end, Clock clock) {
        ReportPeriod period;
        try {
            period = ReportPeriod.valueOf(periodValue.trim().toUpperCase(Locale.ROOT));
        } catch (RuntimeException ex) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Invalid period. Allowed values: day, week, month, custom."
            );
        }

        try {
            ReportPeriodRange range = ReportPeriodRange.resolve(period, start, end, clock);
            return new DateRange(range.start(), range.end());
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, ex.getMessage());
        }
    }

    static Set<Long> resolveSelectedMachineIds(List<Long> machineIds) {
        if (machineIds == null || machineIds.isEmpty()) return Set.of();
        LinkedHashSet<Long> selected = new LinkedHashSet<>(machineIds);
        if (selected.size() > 100 || selected.stream().anyMatch(id -> id == null || id <= 0)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "machineIds must contain at most 100 positive identifiers");
        }
        var actor = ReportingPermissions.current();
        if (!ReportingPermissions.has(actor, ReportingPermissions.PLATFORM)
                && !actor.machineIds().isEmpty() && !actor.machineIds().containsAll(selected)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Machine access is not allowed");
        }
        return Set.copyOf(selected);
    }

    private static long parseLocationId(String locationId) {
        try {
            return Long.parseLong(locationId.trim());
        } catch (NumberFormatException ex) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Location access is not allowed");
        }
    }
}
