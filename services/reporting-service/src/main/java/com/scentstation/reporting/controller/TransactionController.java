package com.scentstation.reporting.controller;

import com.scentstation.reporting.dto.*;
import com.scentstation.reporting.service.TransactionQueryService;
import com.scentstation.reporting.service.ReportingMachineScopeService;
import com.scentstation.reporting.security.ReportingTenantScope;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

@RestController
@RequestMapping("/api/reporting/transactions")
public class TransactionController {
    private final TransactionQueryService queryService;
    private final ReportingMachineScopeService machineScopes;

    public TransactionController(TransactionQueryService queryService,
                                 ReportingMachineScopeService machineScopes) {
        this.queryService = queryService;
        this.machineScopes = machineScopes;
    }

    @GetMapping
    public Page<TransactionResponse> searchTransactions(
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
        @RequestParam(defaultValue = "0") int page,
        @RequestParam(defaultValue = "20") int size,
        @RequestParam(defaultValue = "createdAt") String sortBy,
        @RequestParam(defaultValue = "desc") String direction) {

        if (page < 0 || size < 1 || size > 200) {
        throw new org.springframework.web.server.ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "page must be >= 0 and size must be between 1 and 200");
        }

        if (!java.util.Set.of("id", "createdAt", "paidAt", "amount", "reference", "status")
            .contains(sortBy)) {
        throw new org.springframework.web.server.ResponseStatusException(
                HttpStatus.BAD_REQUEST, "Unsupported sortBy field");
    }

    Sort sort = "asc".equalsIgnoreCase(direction)
            ? Sort.by(sortBy).ascending()
            : Sort.by(sortBy).descending();

    var scope = machineScopes.resolve(tenantId, machineId, machineIds, locationId);
    return queryService.search(
            new TransactionFilterRequest(
                    reference, orderId, status,
                    startDate, endDate, minAmount, maxAmount,
                    scope.tenantId(), scope.singleMachineId(), slotId, productId, scope.machineIds()),
            PageRequest.of(page, size, sort),
            false);
    }

    @GetMapping("/{id}")
    public TransactionResponse getById(@PathVariable Long id) {
        TransactionResponse response = queryService.findById(id);
        verifyAccess(response);
        return response;
    }

    @GetMapping("/reference/{reference}")
    public TransactionResponse getByReference(@PathVariable String reference) {
        TransactionResponse response = queryService.findByReference(reference);
        verifyAccess(response);
        return response;
    }

    private void verifyAccess(TransactionResponse response) {
        ReportingTenantScope.verify(response.tenantId(), response.machineId());
        Long tenantId;
        try {
            tenantId = response.tenantId() == null ? null : Long.valueOf(response.tenantId());
        } catch (NumberFormatException exception) {
            throw new org.springframework.web.server.ResponseStatusException(
                    HttpStatus.FORBIDDEN, "Invalid tenant scope");
        }
        machineScopes.resolve(tenantId, response.machineId(), List.of(), null);
    }
}
