package com.scentstation.controller;

import com.scentstation.dto.request.AlertActionRequest;
import com.scentstation.dto.request.LowStockAlertRequest;
import com.scentstation.dto.response.MachineAlertResponse;
import com.scentstation.entity.MachineAlertSeverity;
import com.scentstation.entity.MachineAlertStatus;
import com.scentstation.service.InternalServiceKeyVerifier;
import com.scentstation.service.MachineAlertService;
import com.scentstation.security.MachineAuthorization;
import com.scentstation.security.MachineCurrentActorContext;
import com.scentstation.entity.MachineAlert;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/alerts")
public class MachineAlertController {
    private final MachineAlertService alerts;
    private final InternalServiceKeyVerifier serviceKeyVerifier;
    private final MachineCurrentActorContext actors;
    private final MachineAuthorization authorization;

    public MachineAlertController(MachineAlertService alerts,
                                  InternalServiceKeyVerifier serviceKeyVerifier,
                                  MachineCurrentActorContext actors,
                                  MachineAuthorization authorization) {
        this.alerts = alerts;
        this.serviceKeyVerifier = serviceKeyVerifier;
        this.actors = actors;
        this.authorization = authorization;
    }

    @GetMapping
    public List<MachineAlertResponse> list(
            @RequestParam String tenantId,
            @RequestParam(required = false) MachineAlertStatus status,
            @RequestParam(required = false) MachineAlertSeverity severity) {
        var actor = authorization.require(actors.principal(), MachineAuthorization.ALERT_READ);
        String normalizedTenantId = authorization.requireTenant(actor, tenantId);
        return alerts.list(normalizedTenantId, status, severity).stream()
            .filter(alert -> {
                try {
                    authorization.requireAlert(actor, alert, MachineAuthorization.ALERT_READ);
                    return isVisibleForRole(actor, alert);
                } catch (org.springframework.web.server.ResponseStatusException exception) {
                    return false;
                }
            })
            .map(MachineAlertResponse::new).toList();
    }

    private boolean isVisibleForRole(com.scentstation.integration.identity.dto.IdentityPrincipal actor,
                                     MachineAlert alert) {
        if (actor.roles().contains("PLATFORM_SUPER_ADMIN")
                || actor.roles().contains("BRAND_ADMIN")
                || actor.roles().contains("OPERATIONS_MANAGER")) {
            return true;
        }
        String alertType = alert.getType() == null ? "" : alert.getType().name();
        boolean isInventoryAlert = "LOW_STOCK".equals(alertType) || "SLOT_EMPTY".equals(alertType);
        if (actor.roles().contains("TECHNICIAN") && actor.roles().contains("INVENTORY_STAFF")) {
            return true;
        }
        if (actor.roles().contains("TECHNICIAN")) {
            return !isInventoryAlert;
        }
        if (actor.roles().contains("INVENTORY_STAFF")) {
            return isInventoryAlert;
        }
        return true;
    }

    @GetMapping("/{alertId}")
    public MachineAlertResponse get(@PathVariable Long alertId, @RequestParam String tenantId) {
        var actor = authorization.require(actors.principal(), MachineAuthorization.ALERT_READ);
        String normalizedTenantId = authorization.requireTenant(actor, tenantId);
        MachineAlert alert = alerts.get(alertId, normalizedTenantId);
        authorization.requireAlert(actor, alert, MachineAuthorization.ALERT_READ);
        return new MachineAlertResponse(alert);
    }

    @PostMapping("/{alertId}/acknowledge")
    public MachineAlertResponse acknowledge(@PathVariable Long alertId,
            @RequestParam String tenantId, @Valid @RequestBody AlertActionRequest request) {
        var actor = actors.principal();
        String normalizedTenantId = authorization.requireTenant(actor, tenantId);
        MachineAlert alert = alerts.get(alertId, normalizedTenantId);
        requireAlertAction(actor, alert, true);
        return new MachineAlertResponse(alerts.acknowledge(alertId, normalizedTenantId, actor.id().toString()));
    }

    @PostMapping("/{alertId}/assign")
    public MachineAlertResponse assign(@PathVariable Long alertId,
            @RequestParam String tenantId, @Valid @RequestBody AlertActionRequest request) {
        var actor = actors.principal();
        authorization.require(actor, MachineAuthorization.ALERT_MANAGE);
        String normalizedTenantId = authorization.requireTenant(actor, tenantId);
        authorization.requireAlert(actor, alerts.get(alertId, normalizedTenantId), MachineAuthorization.ALERT_MANAGE);
        return new MachineAlertResponse(alerts.assign(alertId, normalizedTenantId, request.getAssigneeId()));
    }

    @PostMapping("/{alertId}/resolve")
    public MachineAlertResponse resolve(@PathVariable Long alertId,
            @RequestParam String tenantId, @Valid @RequestBody AlertActionRequest request) {
        var actor = actors.principal();
        String normalizedTenantId = authorization.requireTenant(actor, tenantId);
        MachineAlert alert = alerts.get(alertId, normalizedTenantId);
        requireAlertAction(actor, alert, true);
        return new MachineAlertResponse(alerts.resolve(alertId, normalizedTenantId,
            actor.id().toString(), request.getNotes()));
    }

    private void requireAlertAction(com.scentstation.integration.identity.dto.IdentityPrincipal actor,
                                    MachineAlert alert, boolean allowTechnician) {
        if (actor.grants().contains(MachineAuthorization.ALERT_MANAGE)) {
            authorization.requireAlert(actor, alert, MachineAuthorization.ALERT_MANAGE);
            return;
        }
        if (allowTechnician && (actor.roles().contains("TECHNICIAN") || actor.roles().contains("INVENTORY_STAFF"))
                && actor.grants().contains(MachineAuthorization.ALERT_READ)) {
            authorization.requireAlert(actor, alert, MachineAuthorization.ALERT_READ);
            String currentAssignee = alert.getAssignedTo();
            boolean assignedToSelf = actor.id() != null && actor.id().toString().equals(currentAssignee);
            if (assignedToSelf) {
                return;
            }
            if (currentAssignee != null && !currentAssignee.isBlank()) {
                throw new org.springframework.web.server.ResponseStatusException(
                    HttpStatus.FORBIDDEN, "Cảnh báo này đang thuộc người khác hoặc cần bấm Nhận xử lý trước.");
            }
            if (actor.roles().contains("TECHNICIAN")) {
                boolean machineIssue = alert.getType() == null || !"LOW_STOCK".equalsIgnoreCase(alert.getType().name());
                if (machineIssue) {
                    return;
                }
            }
            throw new org.springframework.web.server.ResponseStatusException(
                HttpStatus.FORBIDDEN, "Bạn chỉ có thể xử lý cảnh báo đã nhận hoặc thuộc phạm vi được phân công.");
        }
        authorization.require(actor, MachineAuthorization.ALERT_MANAGE);
    }

    @PostMapping("/{alertId}/reopen")
    public MachineAlertResponse reopen(@PathVariable Long alertId,
            @RequestParam String tenantId, @Valid @RequestBody AlertActionRequest request) {
        var actor = actors.principal();
        authorization.require(actor, MachineAuthorization.ALERT_MANAGE);
        String normalizedTenantId = authorization.requireTenant(actor, tenantId);
        authorization.requireAlert(actor, alerts.get(alertId, normalizedTenantId), MachineAuthorization.ALERT_MANAGE);
        return new MachineAlertResponse(alerts.reopen(alertId, normalizedTenantId, request.getNotes()));
    }

    @PostMapping("/integration/low-stock")
    @ResponseStatus(HttpStatus.CREATED)
    public MachineAlertResponse lowStock(
            @RequestHeader(value = "X-Internal-Service-Key", required = false) String serviceKey,
            @Valid @RequestBody LowStockAlertRequest request) {
        serviceKeyVerifier.verify(serviceKey);
        return new MachineAlertResponse(alerts.recordLowStock(request));
    }

    @PostMapping("/integration/low-stock/resolve")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void resolveLowStock(
            @RequestHeader(value = "X-Internal-Service-Key", required = false) String serviceKey,
            @Valid @RequestBody LowStockAlertRequest request) {
        serviceKeyVerifier.verify(serviceKey);
        alerts.resolveLowStock(request);
    }
}
