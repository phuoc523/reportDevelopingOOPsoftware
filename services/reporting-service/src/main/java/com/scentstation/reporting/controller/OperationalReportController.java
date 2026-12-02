package com.scentstation.reporting.controller;

import com.scentstation.reporting.dto.OperationalReportResponse;
import com.scentstation.reporting.service.OperationalAnalyticsService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;

@RestController
@RequestMapping("/api/reporting")
public class OperationalReportController {

    private final OperationalAnalyticsService service;
    private final Clock clock;

    public OperationalReportController(
            OperationalAnalyticsService service,
            @Value("${reporting.zone-id:Asia/Ho_Chi_Minh}") String zone) {
        this.service = service;
        this.clock = Clock.system(ZoneId.of(zone));
    }

    @GetMapping("/operations")
    public OperationalReportResponse operations(
            @RequestParam(required = false) String tenantId,
            @RequestParam(defaultValue = "month") String period,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate startDate,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate endDate,
            @RequestParam(required = false) Long machineId,
            @RequestParam(required = false) List<Long> machineIds,
            @RequestParam(required = false) String locationId,
            @RequestParam(required = false) Long productId,
            @RequestParam(required = false) BigDecimal refillThreshold) {
        var scope = ReportingRequestSupport.resolveOperationalScope(tenantId, machineId, locationId);
        var selectedMachines = ReportingRequestSupport.resolveSelectedMachineIds(machineIds);
        var range = ReportingRequestSupport.resolveDateRange(period, startDate, endDate, clock);
        try {
            return service.report(
                    scope.tenantId(), range.start(), range.end(),
                    machineId, locationId, productId, refillThreshold,
                    scope.allowedMachineIds(), scope.allowedLocationIds(), selectedMachines
            );
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, ex.getMessage());
        }
    }
}
