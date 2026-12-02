
package com.scentstation.reporting.controller;

import com.scentstation.reporting.dto.TransactionSummaryResponse;
import com.scentstation.reporting.enumtype.ReportPeriod;
import com.scentstation.reporting.service.ReportDateRangeValidator;
import com.scentstation.reporting.service.TransactionReportService;
import com.scentstation.reporting.service.ReportingMachineScopeService;
import com.scentstation.reporting.security.ReportingTenantScope;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import java.util.List;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.util.Locale;

@RestController
@RequestMapping("/api/reporting/transactions")
public class TransactionReportController {

    private final TransactionReportService transactionReportService;
    private final ReportDateRangeValidator reportDateRangeValidator;
    private ReportingMachineScopeService machineScopes;

    public TransactionReportController(
            TransactionReportService transactionReportService,
            ReportDateRangeValidator reportDateRangeValidator) {
        this.transactionReportService = transactionReportService;
        this.reportDateRangeValidator = reportDateRangeValidator;
    }

    @Autowired(required = false)
    public void setReportingMachineScopeService(ReportingMachineScopeService machineScopes) {
        this.machineScopes = machineScopes;
    }

    @GetMapping("/summary")
    public TransactionSummaryResponse getSummary(
            @RequestParam(defaultValue = "month") String period,
            @RequestParam(required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
            LocalDate startDate,
            @RequestParam(required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
            LocalDate endDate,
            @RequestParam(required = false) Long tenantId,
            @RequestParam(required = false) String machineId,
            @RequestParam(required = false) List<String> machineIds,
            @RequestParam(required = false) String locationId,
            @RequestParam(required = false) Long productId) {

        ReportPeriod reportPeriod;

        try {
            reportPeriod = ReportPeriod.valueOf(
                    period.trim().toUpperCase(Locale.ROOT)
            );
        } catch (IllegalArgumentException exception) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Invalid period. Allowed values: day, week, month, custom."
            );
        }

        reportDateRangeValidator.validate(
                reportPeriod, startDate, endDate
        );

        if (machineScopes != null) {
            var scope = machineScopes.resolve(tenantId, machineId, machineIds, locationId);
            if (scope.tenantId() == null && scope.machineIds().isEmpty() && productId == null) {
                return transactionReportService.getSummary(reportPeriod, startDate, endDate);
            }
            return transactionReportService.getSummaryForMachines(reportPeriod, startDate, endDate,
                    scope.tenantId(), scope.machineIds(), productId);
        }

        if ((machineIds != null && !machineIds.isEmpty()) || locationId != null) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "Machine scope resolution is unavailable.");
        }
        String scopedTenant = ReportingTenantScope.resolve(tenantId, machineId);
        if (scopedTenant == null && machineId == null && productId == null) {
            return transactionReportService.getSummary(reportPeriod, startDate, endDate);
        }
        return transactionReportService.getSummary(reportPeriod, startDate, endDate,
                scopedTenant, machineId, productId);
    }
}
