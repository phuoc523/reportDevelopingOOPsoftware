package com.scentstation.identity.console;

import com.scentstation.identity.audit.AuditSearch;
import com.scentstation.identity.audit.AuditService;
import com.scentstation.identity.repository.UserRepository;
import com.scentstation.identity.tenant.TenantRepository;
import java.time.Duration;
import java.time.Instant;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/** Read-only platform statistics; never returns credential or token material. */
@Service
// TV1 mở rộng: Association/DI với UserRepository, TenantRepository và AuditService để tổng hợp thông tin Console.
public class ConsoleOverviewService {
    private final UserRepository users;
    private final TenantRepository tenants;
    private final AuditService audit;
    private final boolean cacheEnabled;
    private final Duration cacheTtl;
    private final long jwtExpirationMs;

    public ConsoleOverviewService(UserRepository users, TenantRepository tenants, AuditService audit,
            @Value("${identity.cache.enabled:false}") boolean cacheEnabled,
            @Value("${identity.cache.ttl:60s}") Duration cacheTtl,
            @Value("${security.jwt.expiration-ms:86400000}") long jwtExpirationMs) {
        this.users = users;
        this.tenants = tenants;
        this.audit = audit;
        this.cacheEnabled = cacheEnabled;
        this.cacheTtl = cacheTtl;
        this.jwtExpirationMs = jwtExpirationMs;
    }

    public Overview overview() {
        Instant now = Instant.now();
        Instant from = now.minus(Duration.ofHours(24));
        return new Overview(users.count(), tenants.count(),
            loginCount("SUCCESS", from, now), loginCount("FAILURE", from, now), now);
    }

    private long loginCount(String outcome, Instant from, Instant to) {
        return audit.search(null, new AuditSearch(null, "LOGIN", outcome, null, null, from, to),
            0, 1).totalElements();
    }

    public Policies policies() {
        return new Policies(cacheEnabled, cacheTtl.toSeconds(), jwtExpirationMs,
            "ALL_ACCOUNT_SESSIONS", false, false);
    }

    public record Overview(long accounts, long tenants, long loginSuccess24h,
        long loginFailure24h, Instant measuredAt) {}
    public record Policies(boolean tenantCacheEnabled, long tenantCacheTtlSeconds,
        long jwtExpirationMs, String logoutScope, boolean individualSessionsSupported,
        boolean refreshTokenSupported) {}
}
