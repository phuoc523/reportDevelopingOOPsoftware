package com.scentstation.reporting.controller;

import com.scentstation.reporting.dto.OperationalReportResponse;
import com.scentstation.reporting.dto.TransactionFilterRequest;
import com.scentstation.reporting.service.ExcelExportService;
import com.scentstation.reporting.service.OperationalAnalyticsService;
import com.scentstation.reporting.service.ReportingMachineScopeService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Locale;
import java.util.List;

@RestController
@RequestMapping("/api/reporting/export")
public class ExcelExportController {

    private static final MediaType XLSX =
            MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
    private static final MediaType CSV = MediaType.parseMediaType("text/csv; charset=utf-8");

    private final ExcelExportService exportService;
    private final Clock clock;
    private OperationalAnalyticsService operationalAnalyticsService;
    private ReportingMachineScopeService machineScopes;

    @Autowired
    public ExcelExportController(
            ExcelExportService exportService,
            @Value("${reporting.zone-id:Asia/Ho_Chi_Minh}") String zone) {
        this.exportService = exportService;
        this.clock = Clock.system(ZoneId.of(zone));
    }

    public ExcelExportController(ExcelExportService exportService) {
        this(exportService, "Asia/Ho_Chi_Minh");
    }

    @Autowired(required = false)
    public void setOperationalAnalyticsService(OperationalAnalyticsService operationalAnalyticsService) {
        this.operationalAnalyticsService = operationalAnalyticsService;
    }

    @Autowired(required = false)
    public void setReportingMachineScopeService(ReportingMachineScopeService machineScopes) {
        this.machineScopes = machineScopes;
    }

    @GetMapping("/transactions")
    public ResponseEntity<byte[]> exportTransactions(
            @RequestParam(required = false) String reference,
            @RequestParam(required = false) String orderId,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) LocalDate startDate,
            @RequestParam(required = false) LocalDate endDate,
            @RequestParam(required = false) BigDecimal minAmount,
            @RequestParam(required = false) BigDecimal maxAmount,
            @RequestParam(required = false) Long tenantId,
            @RequestParam(required = false) String machineId,
            @RequestParam(required = false) List<String> machineIds,
            @RequestParam(required = false) String locationId,
            @RequestParam(required = false) String slotId,
            @RequestParam(required = false) Long productId,
            @RequestParam(defaultValue = "xlsx") String format) {
        boolean csv = isCsv(format);
        var scope = financialScope(tenantId, machineId, machineIds, locationId);
        TransactionFilterRequest filter = new TransactionFilterRequest(
                reference, orderId, status, startDate, endDate, minAmount, maxAmount,
                scope.tenantId(), scope.singleMachineId(), slotId, productId, scope.machineIds());
        byte[] file = csv
                ? exportService.exportTransactionsCsv(filter)
                : exportService.exportTransactions(filter);
        return attachment(file, csv, "transactions");
    }

    @GetMapping("/revenue")
    public ResponseEntity<byte[]> exportRevenue(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate startDate,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate endDate,
            @RequestParam(required = false) Long tenantId,
            @RequestParam(required = false) String machineId,
            @RequestParam(required = false) List<String> machineIds,
            @RequestParam(required = false) String locationId,
            @RequestParam(required = false) Long productId,
            @RequestParam(defaultValue = "xlsx") String format) {
        boolean csv = isCsv(format);
        var scope = financialScope(tenantId, machineId, machineIds, locationId);
        byte[] file = csv
                ? exportService.exportRevenueCsvForMachines(startDate, endDate, scope.tenantId(), scope.machineIds(), productId)
                : exportService.exportRevenueForMachines(startDate, endDate, scope.tenantId(), scope.machineIds(), productId);
        return attachment(file, csv, "revenue-report");
    }

    @GetMapping("/operations")
    public ResponseEntity<byte[]> exportOperations(
            @RequestParam(required = false) String tenantId,
            @RequestParam(defaultValue = "month") String period,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate startDate,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate endDate,
            @RequestParam(required = false) Long machineId,
            @RequestParam(required = false) List<Long> machineIds,
            @RequestParam(required = false) String locationId,
            @RequestParam(required = false) Long productId,
            @RequestParam(required = false) BigDecimal refillThreshold,
            @RequestParam(defaultValue = "xlsx") String format) {
        if (operationalAnalyticsService == null) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Operational export is unavailable");
        }
        boolean csv = isCsv(format);
        var scope = ReportingRequestSupport.resolveOperationalScope(tenantId, machineId, locationId);
        var selectedMachines = ReportingRequestSupport.resolveSelectedMachineIds(machineIds);
        var range = ReportingRequestSupport.resolveDateRange(period, startDate, endDate, clock);
        OperationalReportResponse report;
        try {
            report = operationalAnalyticsService.report(
                    scope.tenantId(), range.start(), range.end(),
                    machineId, locationId, productId, refillThreshold,
                    scope.allowedMachineIds(), scope.allowedLocationIds(), selectedMachines);
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, ex.getMessage());
        }
        byte[] file = csv
                ? exportService.exportOperationsCsv(report)
                : exportService.exportOperationsExcel(report);
        return attachment(file, csv, "operations-report");
    }

    private ResponseEntity<byte[]> attachment(byte[] file, boolean csv, String baseFilename) {
        String extension = csv ? ".csv" : ".xlsx";
        return ResponseEntity.ok()
                .contentType(csv ? CSV : XLSX)
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=" + baseFilename + extension)
                .body(file);
    }

    private ReportingMachineScopeService.FinancialScope financialScope(
            Long tenantId, String machineId, List<String> machineIds, String locationId) {
        if (machineScopes == null) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "Reporting machine scope resolution is unavailable");
        }
        return machineScopes.resolve(tenantId, machineId, machineIds, locationId);
    }

    private boolean isCsv(String format) {
        String normalized = format == null ? "xlsx" : format.trim().toLowerCase(Locale.ROOT);
        if ("xlsx".equals(normalized)) return false;
        if ("csv".equals(normalized)) return true;
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unsupported export format. Allowed values: xlsx, csv.");
    }
}
