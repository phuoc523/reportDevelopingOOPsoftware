package com.scentstation.reporting.service;

import com.scentstation.reporting.dto.*;
import com.scentstation.reporting.repository.TransactionRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

@Service
public class AdvancedReportService {
    private final TransactionRepository repository;

    public AdvancedReportService(TransactionRepository repository) {
        this.repository = repository;
    }

    public List<RevenueDetailResponse> revenueDetails(LocalDate start, LocalDate end) {
        validateDates(start, end);
        LocalDateTime from = start.atStartOfDay();
        LocalDateTime to = end.plusDays(1).atStartOfDay();
        return repository.findDailyRevenue(from, to).stream()
                .map(row -> new RevenueDetailResponse(
                        row.getReportDate().toLocalDate(),
                        row.getTransactionCount(),
                        row.getRevenue()))
                .toList();
    }

    public List<RevenueDetailResponse> revenueDetails(LocalDate start, LocalDate end,
            String tenantId, String machineId, Long productId) {
        return revenueDetailsForMachines(start, end, tenantId,
                machineId == null ? List.of() : List.of(machineId), productId);
    }

    public List<RevenueDetailResponse> revenueDetailsForMachines(LocalDate start, LocalDate end,
            String tenantId, List<String> machineIds, Long productId) {
        validateDates(start, end);
        var rows = machineIds == null || machineIds.isEmpty()
                ? repository.findDailyRevenueScoped(start.atStartOfDay(), end.plusDays(1).atStartOfDay(),
                        tenantId, null, productId)
                : repository.findDailyRevenueInMachines(start.atStartOfDay(), end.plusDays(1).atStartOfDay(),
                        tenantId, machineIds, productId);
        return rows.stream()
                .map(row -> new RevenueDetailResponse(row.getReportDate().toLocalDate(),
                        row.getTransactionCount(), row.getRevenue())).toList();
    }

    public RevenueBreakdownResponse revenueBreakdown(LocalDate start, LocalDate end,
            String tenantId, String machineId, Long productId) {
        return revenueBreakdownForMachines(start, end, tenantId,
                machineId == null ? List.of() : List.of(machineId), productId);
    }

    public RevenueBreakdownResponse revenueBreakdownForMachines(LocalDate start, LocalDate end,
            String tenantId, List<String> machineIds, Long productId) {
        validateDates(start, end);
        LocalDateTime from = start.atStartOfDay();
        LocalDateTime to = end.plusDays(1).atStartOfDay();
        boolean grouped = machineIds != null && !machineIds.isEmpty();
        var byTenant = mapDimensions(grouped
                ? repository.findRevenueByTenantInMachines(from, to, tenantId, machineIds, productId)
                : repository.findRevenueByTenant(from, to, tenantId, null, productId));
        var byMachine = mapDimensions(grouped
                ? repository.findRevenueByMachineInMachines(from, to, tenantId, machineIds, productId)
                : repository.findRevenueByMachine(from, to, tenantId, null, productId));
        var byProduct = mapDimensions(grouped
                ? repository.findRevenueByProductInMachines(from, to, tenantId, machineIds, productId)
                : repository.findRevenueByProduct(from, to, tenantId, null, productId));
        long totalPaid = byTenant.stream().mapToLong(RevenueBreakdownResponse.RevenueDimensionItem::transactionCount).sum();
        BigDecimal totalRevenue = byTenant.stream()
                .map(RevenueBreakdownResponse.RevenueDimensionItem::revenue)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        return new RevenueBreakdownResponse(start, end, totalPaid, totalRevenue, byTenant, byMachine, byProduct);
    }

    private List<RevenueBreakdownResponse.RevenueDimensionItem> mapDimensions(
            List<TransactionRepository.RevenueDimensionProjection> rows) {
        if (rows == null) return List.of();
        return rows.stream()
                .map(row -> new RevenueBreakdownResponse.RevenueDimensionItem(
                        row.getDimensionKey(),
                        row.getTransactionCount() == null ? 0L : row.getTransactionCount(),
                        row.getRevenue() == null ? BigDecimal.ZERO : row.getRevenue()))
                .toList();
    }

    public TransactionStatusSummaryResponse statusSummary(LocalDate start, LocalDate end) {
        validateDates(start, end);
        LocalDateTime from = start.atStartOfDay();
        LocalDateTime to = end.plusDays(1).atStartOfDay();
        long total = repository.countByCreatedAtGreaterThanEqualAndCreatedAtLessThan(from, to);
        long paid = count("PAID", from, to);
        long pending = count("PENDING", from, to);
        long failed = count("FAILED", from, to);
        long expired = count("EXPIRED", from, to);
        long refunded = count("REFUNDED", from, to);
        return new TransactionStatusSummaryResponse(total, paid, pending, failed, expired,
                refunded, rate(paid, total), rate(pending, total), rate(failed, total),
                rate(expired, total), rate(refunded, total), start, end);
    }

    public TransactionStatusSummaryResponse statusSummary(LocalDate start, LocalDate end,
            String tenantId, String machineId, Long productId) {
        return statusSummaryForMachines(start, end, tenantId,
                machineId == null ? List.of() : List.of(machineId), productId);
    }

    public TransactionStatusSummaryResponse statusSummaryForMachines(LocalDate start, LocalDate end,
            String tenantId, List<String> machineIds, Long productId) {
        validateDates(start, end);
        LocalDateTime from = start.atStartOfDay();
        LocalDateTime to = end.plusDays(1).atStartOfDay();
        long total = countScoped(from, to, null, tenantId, machineIds, productId);
        long paid = countScoped(from, to, "PAID", tenantId, machineIds, productId);
        long pending = countScoped(from, to, "PENDING", tenantId, machineIds, productId);
        long failed = countScoped(from, to, "FAILED", tenantId, machineIds, productId);
        long expired = countScoped(from, to, "EXPIRED", tenantId, machineIds, productId);
        long refunded = countScoped(from, to, "REFUNDED", tenantId, machineIds, productId);
        return new TransactionStatusSummaryResponse(total, paid, pending, failed, expired, refunded,
                rate(paid, total), rate(pending, total), rate(failed, total), rate(expired, total),
                rate(refunded, total), start, end);
    }

    public RefundSummaryResponse refundSummary(LocalDate start, LocalDate end) {
        validateDates(start, end);
        LocalDateTime from = start.atStartOfDay();
        LocalDateTime to = end.plusDays(1).atStartOfDay();
        long count = count("REFUNDED", from, to);
        BigDecimal amount = repository.sumRefundAmountBetween(from, to);
        return new RefundSummaryResponse(count, amount, start, end);
    }

    public RefundSummaryResponse refundSummary(LocalDate start, LocalDate end,
            String tenantId, String machineId, Long productId) {
        return refundSummaryForMachines(start, end, tenantId,
                machineId == null ? List.of() : List.of(machineId), productId);
    }

    public RefundSummaryResponse refundSummaryForMachines(LocalDate start, LocalDate end,
            String tenantId, List<String> machineIds, Long productId) {
        validateDates(start, end);
        LocalDateTime from = start.atStartOfDay();
        LocalDateTime to = end.plusDays(1).atStartOfDay();
        long count = countScoped(from, to, "REFUNDED", tenantId, machineIds, productId);
        BigDecimal amount = machineIds == null || machineIds.isEmpty()
                ? repository.sumRefundAmountScoped(from, to, tenantId, null, productId)
                : repository.sumRefundAmountInMachines(from, to, tenantId, machineIds, productId);
        return new RefundSummaryResponse(count, amount, start, end);
    }

    private long countScoped(LocalDateTime from, LocalDateTime to, String status,
                             String tenantId, List<String> machineIds, Long productId) {
        return machineIds == null || machineIds.isEmpty()
                ? repository.countScoped(from, to, status, tenantId, null, productId)
                : repository.countInMachines(from, to, status, tenantId, machineIds, productId);
    }

    private long count(String status, LocalDateTime from, LocalDateTime to) {
        return repository.countByStatusAndCreatedAtGreaterThanEqualAndCreatedAtLessThan(
                status, from, to);
    }

    private double rate(long count, long total) {
        return total == 0 ? 0.0 : Math.round((count * 10000.0) / total) / 100.0;
    }

    private void validateDates(LocalDate start, LocalDate end) {
        if (start == null || end == null)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "startDate and endDate are required");
        if (start.isAfter(end))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "startDate must not be after endDate");
    }
}

