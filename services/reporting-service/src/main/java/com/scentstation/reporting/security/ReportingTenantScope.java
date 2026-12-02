package com.scentstation.reporting.security;

import com.scentstation.reporting.dto.integration.IdentityActor;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** Resolves tenant filters from the verified Identity actor; request parameters are never trusted. */
public final class ReportingTenantScope {
    private ReportingTenantScope() {}

    public static String resolve(Long requestedTenantId) {
        IdentityActor actor = ReportingPermissions.current();
        if (actor.roles().contains("PLATFORM_SUPER_ADMIN")) {
            return requestedTenantId == null ? null : requestedTenantId.toString();
        }
        if (actor.tenantId() == null) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Account has no tenant scope");
        }
        if (requestedTenantId != null && !requestedTenantId.equals(actor.tenantId())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Cannot access another tenant");
        }
        return actor.tenantId().toString();
    }

    /**
     * Resolves the tenant and verifies an optional transaction machine filter.
     * Transaction rows do not carry a location id, so a location-restricted actor
     * must also have (and select) an assigned machine to avoid tenant-wide leakage.
     */
    public static String resolve(Long requestedTenantId, String requestedMachineId) {
        String tenantId = resolve(requestedTenantId);
        IdentityActor actor = ReportingPermissions.current();
        if (actor.roles().contains("PLATFORM_SUPER_ADMIN")) {
            return tenantId;
        }

        if (!actor.machineIds().isEmpty()) {
            long machineId = parseRequiredMachineId(requestedMachineId);
            if (!actor.machineIds().contains(machineId)) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Cannot access another machine");
            }
        } else if (!actor.locationIds().isEmpty()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "A machine assignment is required for transaction reports scoped by location");
        }
        return tenantId;
    }

    public static void verify(String transactionTenantId) {
        IdentityActor actor = ReportingPermissions.current();
        if (actor.roles().contains("PLATFORM_SUPER_ADMIN")) return;
        if (actor.tenantId() == null || transactionTenantId == null
                || !actor.tenantId().toString().equals(transactionTenantId)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Transaction not found");
        }
    }

    public static void verify(String transactionTenantId, String transactionMachineId) {
        verify(transactionTenantId);
        IdentityActor actor = ReportingPermissions.current();
        if (actor.roles().contains("PLATFORM_SUPER_ADMIN") || actor.machineIds().isEmpty()) return;
        if (transactionMachineId == null || actor.machineIds().stream()
                .noneMatch(id -> id.toString().equals(transactionMachineId))) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Transaction not found");
        }
    }

    private static long parseRequiredMachineId(String requestedMachineId) {
        if (requestedMachineId == null || requestedMachineId.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "machineId is required for an account restricted to assigned machines");
        }
        try {
            return Long.parseLong(requestedMachineId.trim());
        } catch (NumberFormatException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "machineId must be numeric");
        }
    }
}
