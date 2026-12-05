package com.scentstation.identity.audit;

import com.scentstation.identity.dto.SearchPage;
import java.util.List;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/audit")
// TV1 [P1-09] Association/DI với AuditService; điểm vào tra cứu nhật ký Identity.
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
