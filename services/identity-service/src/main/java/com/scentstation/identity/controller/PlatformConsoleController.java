package com.scentstation.identity.controller;

import com.scentstation.identity.service.ConsoleOverviewService;
import com.scentstation.identity.util.AuditCsvExporter;

import com.scentstation.identity.service.AuditSearch;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/platform/tv1-console")
@PreAuthorize("hasRole('PLATFORM_SUPER_ADMIN')")
public class PlatformConsoleController {
    private final ConsoleOverviewService overview;
    private final AuditCsvExporter exporter;

    public PlatformConsoleController(ConsoleOverviewService overview, AuditCsvExporter exporter) {
        this.overview = overview;
        this.exporter = exporter;
    }

    @GetMapping("/overview")
    public ResponseEntity<ConsoleOverviewService.Overview> overview() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(overview.overview());
    }

    @GetMapping("/policies")
    public ResponseEntity<ConsoleOverviewService.Policies> policies() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(overview.policies());
    }

    @GetMapping(value = "/audit.csv", produces = "text/csv;charset=UTF-8")
    public ResponseEntity<String> auditCsv(@RequestParam(required = false) Long tenantId,
            @ModelAttribute AuditSearch filters, @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "100") int size) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .contentType(MediaType.parseMediaType("text/csv;charset=UTF-8"))
            .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=identity-audit.csv")
            .body(exporter.export(tenantId, filters, page, size));
    }
}
