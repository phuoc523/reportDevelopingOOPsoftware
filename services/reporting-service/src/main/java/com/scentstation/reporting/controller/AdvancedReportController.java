package com.scentstation.reporting.controller;

import com.scentstation.reporting.dto.*;
import com.scentstation.reporting.service.AdvancedReportService;
import com.scentstation.reporting.service.TransactionQueryService;
import com.scentstation.reporting.service.ReportingMachineScopeService;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.List;

@RestController
@RequestMapping("/api/reporting")
public class AdvancedReportController {
    private final AdvancedReportService reportService;
    private final TransactionQueryService queryService;
    private final ReportingMachineScopeService machineScopes;

    public AdvancedReportController(AdvancedReportService reportService,
                                    TransactionQueryService queryService,
                                    ReportingMachineScopeService machineScopes) {
        this.reportService = reportService;
        this.queryService = queryService;
        this.machineScopes = machineScopes;
    }

    @GetMapping("/revenue/details")
    public java.util.List<RevenueDetailResponse> revenueDetails(
            @RequestParam LocalDate startDate, @RequestParam LocalDate endDate,
            @RequestParam(required = false) Long tenantId,
            @RequestParam(required = false) String machineId,
            @RequestParam(required = false) List<String> machineIds,
            @RequestParam(required = false) String locationId,
            @RequestParam(required = false) Long productId) {
        var scope = machineScopes.resolve(tenantId, machineId, machineIds, locationId);
        return reportService.revenueDetailsForMachines(startDate, endDate,
                scope.tenantId(), scope.machineIds(), productId);
    }

    @GetMapping("/revenue/breakdown")
    public RevenueBreakdownResponse revenueBreakdown(
            @RequestParam LocalDate startDate, @RequestParam LocalDate endDate,
            @RequestParam(required = false) Long tenantId,
            @RequestParam(required = false) String machineId,
            @RequestParam(required = false) List<String> machineIds,
            @RequestParam(required = false) String locationId,
            @RequestParam(required = false) Long productId) {
        var scope = machineScopes.resolve(tenantId, machineId, machineIds, locationId);
        return reportService.revenueBreakdownForMachines(startDate, endDate,
                scope.tenantId(), scope.machineIds(), productId);
    }

    @GetMapping("/transactions/status-summary")
    public TransactionStatusSummaryResponse statusSummary(
            @RequestParam LocalDate startDate, @RequestParam LocalDate endDate,
            @RequestParam(required = false) Long tenantId,
            @RequestParam(required = false) String machineId,
            @RequestParam(required = false) List<String> machineIds,
            @RequestParam(required = false) String locationId,
            @RequestParam(required = false) Long productId) {
        var scope = machineScopes.resolve(tenantId, machineId, machineIds, locationId);
        return reportService.statusSummaryForMachines(startDate, endDate,
                scope.tenantId(), scope.machineIds(), productId);
    }

    @GetMapping("/refunds/summary")
    public RefundSummaryResponse refundSummary(
            @RequestParam LocalDate startDate, @RequestParam LocalDate endDate,
            @RequestParam(required = false) Long tenantId,
            @RequestParam(required = false) String machineId,
            @RequestParam(required = false) List<String> machineIds,
            @RequestParam(required = false) String locationId,
            @RequestParam(required = false) Long productId) {
        var scope = machineScopes.resolve(tenantId, machineId, machineIds, locationId);
        return reportService.refundSummaryForMachines(startDate, endDate,
                scope.tenantId(), scope.machineIds(), productId);
    }

    @GetMapping("/refunds")
    public Page<TransactionResponse> refunds(
            @RequestParam(required = false) LocalDate startDate,
            @RequestParam(required = false) LocalDate endDate,
            @RequestParam(required = false) Long tenantId,
            @RequestParam(required = false) String machineId,
            @RequestParam(required = false) List<String> machineIds,
            @RequestParam(required = false) String locationId,
            @RequestParam(required = false) Long productId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        if (page < 0 || size < 1) {
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.BAD_REQUEST,
                    "page must be >= 0 and size must be >= 1");
        }
        var scope = machineScopes.resolve(tenantId, machineId, machineIds, locationId);
        return queryService.search(new TransactionFilterRequest(null, null, null,
                        startDate, endDate, null, null, scope.tenantId(),
                        scope.singleMachineId(), null, productId, scope.machineIds()),
                PageRequest.of(page, Math.min(size, 200),
                        Sort.by(Sort.Direction.DESC, "createdAt")), true);
    }
}

