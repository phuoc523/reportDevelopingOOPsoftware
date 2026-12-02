package com.scentstation.reporting.service;

import com.scentstation.reporting.dto.OperationalReportResponse;
import com.scentstation.reporting.dto.RevenueDetailResponse;
import com.scentstation.reporting.dto.TransactionFilterRequest;
import com.scentstation.reporting.dto.TransactionResponse;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.function.Consumer;

@Service
public class ExcelExportService {

    private static final int EXPORT_PAGE_SIZE = 1000;
    private static final String[] TRANSACTION_HEADERS = {
            "ID", "Reference", "Order ID", "Amount", "Currency",
            "Status", "Created At", "Paid At", "Tenant ID", "Machine ID", "Slot ID", "Product ID"
    };
    private static final String[] REVENUE_HEADERS = {"Date", "Successful Transactions", "Revenue"};
    private static final String[] MACHINE_HEADERS = {
            "Machine ID", "Location ID", "Status",
            "Successful Sprays", "Failed Sprays", "Unconfirmed Sprays", "Success Rate (%)", "Alerts"
    };
    private static final String[] INVENTORY_HEADERS = {
            "Bottle ID", "Product ID", "Machine ID", "Slot ID", "Current Quantity", "Status"
    };

    private final TransactionQueryService queryService;
    private final AdvancedReportService reportService;

    public ExcelExportService(TransactionQueryService queryService, AdvancedReportService reportService) {
        this.queryService = queryService;
        this.reportService = reportService;
    }

    public byte[] exportTransactions(TransactionFilterRequest filter) {
        return writeWorkbook("Could not generate transaction Excel file", workbook -> {
            Sheet sheet = createSheetWithHeader(workbook, "Transactions", TRANSACTION_HEADERS);
            int[] rowIndex = {1};
            forEachTransaction(filter, t -> {
                Row row = sheet.createRow(rowIndex[0]++);
                cell(row, 0, str(t.id()));
                cell(row, 1, t.reference());
                cell(row, 2, t.orderId());
                if (t.amount() != null) row.createCell(3).setCellValue(t.amount().doubleValue());
                cell(row, 4, t.currency());
                cell(row, 5, t.status());
                cell(row, 6, str(t.createdAt()));
                cell(row, 7, str(t.paidAt()));
                cell(row, 8, t.tenantId());
                cell(row, 9, t.machineId());
                cell(row, 10, t.slotId());
                cell(row, 11, str(t.productId()));
            });
            style(sheet, TRANSACTION_HEADERS.length);
        });
    }

    public byte[] exportTransactionsCsv(TransactionFilterRequest filter) {
        StringBuilder csv = new StringBuilder();
        appendCsvRow(csv, TRANSACTION_HEADERS);
        forEachTransaction(filter, t -> appendCsvRow(csv,
                str(t.id()), t.reference(), t.orderId(),
                t.amount() == null ? "" : t.amount().toPlainString(),
                t.currency(), t.status(), str(t.createdAt()), str(t.paidAt()),
                t.tenantId(), t.machineId(), t.slotId(), str(t.productId())));
        return csv.toString().getBytes(StandardCharsets.UTF_8);
    }

    public byte[] exportRevenue(LocalDate start, LocalDate end) {
        return exportRevenue(start, end, null, null, null);
    }

    public byte[] exportRevenue(LocalDate start, LocalDate end,
                                String tenantId, String machineId, Long productId) {
        List<RevenueDetailResponse> rows = loadRevenueRows(start, end, tenantId, machineId, productId);
        return revenueWorkbook(rows);
    }

    public byte[] exportRevenueForMachines(LocalDate start, LocalDate end,
                                String tenantId, java.util.List<String> machineIds, Long productId) {
        List<RevenueDetailResponse> rows = reportService.revenueDetailsForMachines(start, end, tenantId, machineIds, productId);
        return revenueWorkbook(rows);
    }

    private byte[] revenueWorkbook(List<RevenueDetailResponse> rows) {
        return writeWorkbook("Could not generate revenue Excel file", workbook -> {
            Sheet sheet = createSheetWithHeader(workbook, "Revenue", REVENUE_HEADERS);
            int index = 1;
            for (RevenueDetailResponse item : rows) {
                Row row = sheet.createRow(index++);
                cell(row, 0, item.date().toString());
                row.createCell(1).setCellValue(item.transactionCount());
                row.createCell(2).setCellValue(item.revenue().doubleValue());
            }
            style(sheet, REVENUE_HEADERS.length);
        });
    }

    public byte[] exportRevenueCsv(LocalDate start, LocalDate end,
                                   String tenantId, String machineId, Long productId) {
        List<RevenueDetailResponse> rows = loadRevenueRows(start, end, tenantId, machineId, productId);
        return revenueCsv(rows);
    }

    public byte[] exportRevenueCsvForMachines(LocalDate start, LocalDate end,
                                   String tenantId, java.util.List<String> machineIds, Long productId) {
        List<RevenueDetailResponse> rows = reportService.revenueDetailsForMachines(start, end, tenantId, machineIds, productId);
        return revenueCsv(rows);
    }

    private byte[] revenueCsv(List<RevenueDetailResponse> rows) {
        StringBuilder csv = new StringBuilder();
        appendCsvRow(csv, REVENUE_HEADERS);
        for (RevenueDetailResponse item : rows) {
            appendCsvRow(csv,
                    item.date().toString(),
                    String.valueOf(item.transactionCount()),
                    item.revenue() == null ? "0" : item.revenue().toPlainString());
        }
        return csv.toString().getBytes(StandardCharsets.UTF_8);
    }

    public byte[] exportOperationsExcel(OperationalReportResponse report) {
        return writeWorkbook("Could not generate operations Excel file", workbook -> {
            writeMachinesSheet(workbook, report);
            writeInventorySheet(workbook, report);
        });
    }

    public byte[] exportOperationsCsv(OperationalReportResponse report) {
        StringBuilder csv = new StringBuilder();
        appendCsvRow(csv, MACHINE_HEADERS);
        if (report.machines() != null && report.machines().details() != null) {
            for (var item : report.machines().details()) {
                appendCsvRow(csv,
                        str(item.machineId()), item.locationId(), item.status(),
                        String.valueOf(item.successfulSprays()),
                        String.valueOf(item.failedSprays()),
                        String.valueOf(item.unconfirmedSprays()),
                        String.valueOf(item.successRate()),
                        String.valueOf(item.alerts()));
            }
        }
        return csv.toString().getBytes(StandardCharsets.UTF_8);
    }

    private void writeMachinesSheet(Workbook workbook, OperationalReportResponse report) {
        Sheet sheet = createSheetWithHeader(workbook, "Machines", MACHINE_HEADERS);
        int rowIndex = 1;
        if (report.machines() != null && report.machines().details() != null) {
            for (var item : report.machines().details()) {
                Row row = sheet.createRow(rowIndex++);
                cell(row, 0, str(item.machineId()));
                cell(row, 1, item.locationId());
                cell(row, 2, item.status());
                row.createCell(3).setCellValue(item.successfulSprays());
                row.createCell(4).setCellValue(item.failedSprays());
                row.createCell(5).setCellValue(item.unconfirmedSprays());
                row.createCell(6).setCellValue(item.successRate());
                row.createCell(7).setCellValue(item.alerts());
            }
        }
        style(sheet, MACHINE_HEADERS.length);
    }

    private void writeInventorySheet(Workbook workbook, OperationalReportResponse report) {
        Sheet sheet = createSheetWithHeader(workbook, "Inventory", INVENTORY_HEADERS);
        int rowIndex = 1;
        if (report.inventory() != null && report.inventory().stockByMachineSlot() != null) {
            for (var item : report.inventory().stockByMachineSlot()) {
                Row row = sheet.createRow(rowIndex++);
                cell(row, 0, str(item.bottleId()));
                cell(row, 1, str(item.productId()));
                cell(row, 2, str(item.machineId()));
                cell(row, 3, str(item.slotId()));
                if (item.currentQuantity() != null) row.createCell(4).setCellValue(item.currentQuantity().doubleValue());
                cell(row, 5, item.status());
            }
        }
        style(sheet, INVENTORY_HEADERS.length);
    }

    private void forEachTransaction(TransactionFilterRequest filter, Consumer<TransactionResponse> consumer) {
        int page = 0;
        Page<TransactionResponse> result;
        do {
            result = queryService.search(
                    filter, PageRequest.of(page++, EXPORT_PAGE_SIZE, Sort.by(Sort.Direction.DESC, "createdAt")), false);
            result.getContent().forEach(consumer);
        } while (result.hasNext());
    }

    private List<RevenueDetailResponse> loadRevenueRows(LocalDate start, LocalDate end,
                                                        String tenantId, String machineId, Long productId) {
        return tenantId == null && machineId == null && productId == null
                ? reportService.revenueDetails(start, end)
                : reportService.revenueDetails(start, end, tenantId, machineId, productId);
    }

    private byte[] writeWorkbook(String errorMessage, Consumer<Workbook> builder) {
        try (Workbook workbook = new XSSFWorkbook();
             ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            builder.accept(workbook);
            workbook.write(output);
            return output.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException(errorMessage, e);
        }
    }

    private Sheet createSheetWithHeader(Workbook workbook, String name, String[] headers) {
        Sheet sheet = workbook.createSheet(name);
        Row header = sheet.createRow(0);
        for (int i = 0; i < headers.length; i++) {
            header.createCell(i).setCellValue(headers[i]);
        }
        return sheet;
    }

    private void cell(Row row, int index, String value) {
        row.createCell(index).setCellValue(value == null ? "" : value);
    }

    private void appendCsvRow(StringBuilder csv, String... values) {
        for (int i = 0; i < values.length; i++) {
            if (i > 0) csv.append(',');
            csv.append(csvCell(values[i]));
        }
        csv.append('\n');
    }

    private String csvCell(String value) {
        if (value == null) return "";
        String escaped = value.replace("\"", "\"\"");
        if (escaped.contains(",") || escaped.contains("\"") || escaped.contains("\n") || escaped.contains("\r")) {
            return "\"" + escaped + "\"";
        }
        return escaped;
    }

    private String str(Object value) {
        return value == null ? "" : value.toString();
    }

    private void style(Sheet sheet, int columns) {
        sheet.createFreezePane(0, 1);
        for (int i = 0; i < columns; i++) sheet.autoSizeColumn(i);
    }
}
