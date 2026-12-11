package com.scentstation.identity.controller;

import com.scentstation.identity.entity.AuditEvent;
import com.scentstation.identity.service.AuditSearch;
import com.scentstation.identity.service.AuditService;

import com.scentstation.identity.dto.response.SearchPage;
import java.util.List;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/audit")
public class AuditController {
    private final AuditService audit;
    public AuditController(AuditService audit) { this.audit = audit; }

    @GetMapping("/recent")
    @PreAuthorize("@accessPolicy.has('AUDIT_READ') or @accessPolicy.platform()")
    public List<AuditEvent> recent(@RequestParam(required = false) Long tenantId) {
        return audit.recent(tenantId);
    }

    @GetMapping("/search")
    @PreAuthorize("@accessPolicy.has('AUDIT_READ') or @accessPolicy.platform()")
    public SearchPage<AuditEvent> search(@RequestParam(required = false) Long tenantId,
        @ModelAttribute AuditSearch filters, @RequestParam(defaultValue = "0") int page,
        @RequestParam(defaultValue = "25") int size) {
        return audit.search(tenantId, filters, page, size);
    }
}
