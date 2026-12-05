package com.scentstation.identity.audit;

import java.util.List;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

// TV1 [P1-09] Kế thừa interface repository và specification executor cho truy vấn AuditEvent.
public interface AuditRepository extends JpaRepository<AuditEvent, Long>, JpaSpecificationExecutor<AuditEvent> {
    List<AuditEvent> findByTenantId(Long tenantId, Pageable pageable);
}
