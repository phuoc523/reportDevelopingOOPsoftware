package com.scentstation.reporting.controller;

import com.scentstation.reporting.dto.DashboardResponse;
import com.scentstation.reporting.enumtype.ReportPeriod;
import com.scentstation.reporting.service.DashboardAggregationService;
import com.scentstation.reporting.service.DashboardRequestRateLimiter;
import com.scentstation.reporting.security.ReportingPermissions;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.Locale;
import java.time.LocalDate;

@RestController
@RequestMapping("/api/reporting")
public class DashboardController {

    private final DashboardAggregationService dashboardAggregationService;
    private DashboardRequestRateLimiter dashboardRequestRateLimiter;

    public DashboardController(DashboardAggregationService dashboardAggregationService) {
        this.dashboardAggregationService = dashboardAggregationService;
    }

    @Autowired(required = false)
    public void setDashboardRequestRateLimiter(DashboardRequestRateLimiter dashboardRequestRateLimiter) {
        this.dashboardRequestRateLimiter = dashboardRequestRateLimiter;
    }

    @GetMapping("/dashboard")
    public DashboardResponse dashboard(
            @RequestParam(required = false) String tenantId,
            @RequestParam(defaultValue = "month") String period,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate startDate,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate endDate) {
        ReportPeriod reportPeriod;
        try {
            reportPeriod = ReportPeriod.valueOf(period.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException exception) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Invalid period. Allowed values: day, week, month, custom.");
        }
        if (reportPeriod == ReportPeriod.CUSTOM
                && (startDate == null || endDate == null || startDate.isAfter(endDate))) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Custom period requires startDate and endDate with startDate <= endDate.");
        }
        var actor = ReportingPermissions.current();
        boolean platform = ReportingPermissions.has(actor, ReportingPermissions.PLATFORM);
        if (!platform) {
            if (actor.tenantId() == null
                    || (tenantId != null && !actor.tenantId().toString().equals(tenantId.trim()))) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Tenant access is not allowed");
            }
            tenantId = actor.tenantId().toString();
        }
        if (dashboardRequestRateLimiter != null) {
            dashboardRequestRateLimiter.check(actor);
        }
        boolean assignedScope = !platform
                && (!actor.machineIds().isEmpty() || !actor.locationIds().isEmpty());
        DashboardResponse dashboard;
        if (assignedScope) {
            dashboard = dashboardAggregationService.getAssignedScopeDashboard(
                    tenantId, reportPeriod, startDate, endDate,
                    actor.machineIds(), actor.locationIds());
        } else {
            dashboard = reportPeriod == ReportPeriod.CUSTOM
                    ? dashboardAggregationService.getDashboard(
                            tenantId, reportPeriod, platform, startDate, endDate)
                    : dashboardAggregationService.getDashboard(tenantId, reportPeriod, platform);
        }
        return dashboard.withAccess(new DashboardResponse.ReportAccess(platform ? "platform" : "tenant",
                tenantId == null ? null : tenantId.trim(),
                ReportingPermissions.has(actor, ReportingPermissions.READ),
                ReportingPermissions.has(actor, ReportingPermissions.EXPORT)));
    }
}
