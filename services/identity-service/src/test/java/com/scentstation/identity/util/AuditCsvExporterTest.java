package com.scentstation.identity.util;

import com.scentstation.identity.entity.AuditEvent;
import com.scentstation.identity.service.AuditSearch;
import com.scentstation.identity.service.AuditService;
import com.scentstation.identity.dto.response.SearchPage;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class AuditCsvExporterTest {
    @Test void escapesQuotesAndSpreadsheetFormulas() {
        assertThat(AuditCsvExporter.cell("a,b\"c")).isEqualTo("\"a,b\"\"c\"");
        assertThat(AuditCsvExporter.cell("  =1+1")).isEqualTo("\"'  =1+1\"");
        assertThat(AuditCsvExporter.cell(null)).isEqualTo("\"\"");
    }

    @Test void exportsOnlySelectedPageAndOmitsPayloads() {
        var service = mock(AuditService.class);
        var filters = new AuditSearch(null, "LOGIN", null, null, null, null, null);
        var event = new AuditEvent(1L, 2L, "LOGIN", "USER", "1", "SUCCESS", "not-exported", "also-not-exported");
        when(service.search(2L, filters, 1, 10)).thenReturn(new SearchPage<>(List.of(event), 1, 10, 11, 2));
        String csv = new AuditCsvExporter(service).export(2L, filters, 1, 10);
        assertThat(csv).contains("occurredAt", "LOGIN", "SUCCESS").doesNotContain("not-exported");
        verify(service).search(2L, filters, 1, 10);
    }
}
