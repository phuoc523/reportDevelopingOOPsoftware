package com.scentstation.identity.service;

import com.scentstation.identity.entity.AuditEvent;
import com.scentstation.identity.repository.AuditRepository;

import com.scentstation.identity.security.rbac.AccessPolicy;
import com.scentstation.identity.security.rbac.AccountPrincipal;
import com.scentstation.identity.security.rbac.Permission;
import com.scentstation.identity.dto.response.SearchPage;
import java.util.List;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class AuditService {
    private final AuditRepository repository;
    private final AccessPolicy access;

    public AuditService(AuditRepository repository, AccessPolicy access) {
        this.repository = repository;
        this.access = access;
    }

    /** Never pass passwords, tokens or secrets in before/after values. */
    public void record(Long actorId, Long tenantId, String action, String type,
                       String targetId, String before, String after) {
        repository.save(new AuditEvent(actorId, tenantId, action, type, targetId, "SUCCESS", before, after));
    }

    public void authAttempt(Long actorId, Long tenantId, boolean successful) {
        // The user ID is sufficient to correlate a login event.
        repository.save(new AuditEvent(actorId, tenantId, "LOGIN", "USER", actorId == null ? "unknown" : actorId.toString(),
            successful ? "SUCCESS" : "FAILURE", null, null));
    }

    public List<AuditEvent> recent(Long requestedTenantId) {
        Long tenantId = scopedTenant(requestedTenantId);
        var page = PageRequest.of(0, 100, Sort.by(Sort.Direction.DESC, "id"));
        return tenantId == null ? repository.findAll(page).getContent() : repository.findByTenantId(tenantId, page);
    }

    public SearchPage<AuditEvent> search(Long requestedTenantId, AuditSearch filters, int page, int size) {
        Long tenantId = scopedTenant(requestedTenantId);
        return SearchPage.from(repository.findAll(filters.within(tenantId),
            SearchPage.request(page, size, "occurredAt", "id")));
    }

    private Long scopedTenant(Long requestedTenantId) {
        AccountPrincipal a = access.current();
        if (access.platform()) return requestedTenantId;
        if (!access.has(Permission.AUDIT_READ) || a.tenantId() == null)
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Audit access denied");
        if (requestedTenantId != null && !a.tenantId().equals(requestedTenantId))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Cross-tenant access denied");
        return a.tenantId();
    }
}
