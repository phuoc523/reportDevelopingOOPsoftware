package com.scentstation.identity.service;

import com.scentstation.identity.cache.TenantProfileCache;
import com.scentstation.identity.dto.request.UpdateTenantRequest;
import com.scentstation.identity.entity.Tenant;
import com.scentstation.identity.repository.TenantRepository;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.scentstation.identity.service.AuditService;
import com.scentstation.identity.security.rbac.AccountPrincipal;
import com.scentstation.identity.security.rbac.AccessPolicy;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.server.ResponseStatusException;

class TenantProfileInvalidationTest {
    @Test
    void brandProfileUpdateLoadsAssignedTenantOnce() {
        TenantRepository repository = mock(TenantRepository.class);
        AccessPolicy access = mock(AccessPolicy.class);
        Tenant tenant = mock(Tenant.class);
        when(access.current()).thenReturn(
                new AccountPrincipal(8L, "admin", 17L, Set.of(), Set.of(), Set.of(), Set.of()));
        when(repository.findById(17L)).thenReturn(Optional.of(tenant));
        when(tenant.getStatus()).thenReturn(Tenant.Status.ACTIVE);

        TenantService service = new TenantService(repository, access, mock(AuditService.class));
        service.brandUpdate(new UpdateTenantRequest("Updated", null));

        verify(repository).findById(17L);
        verify(tenant).setName("Updated");
    }

    @Test
    void brandProfileUpdateRejectsSuspendedTenantWithoutWriting() {
        TenantRepository repository = mock(TenantRepository.class);
        AccessPolicy access = mock(AccessPolicy.class);
        Tenant tenant = mock(Tenant.class);
        when(access.current()).thenReturn(
                new AccountPrincipal(8L, "admin", 17L, Set.of(), Set.of(), Set.of(), Set.of()));
        when(repository.findById(17L)).thenReturn(Optional.of(tenant));
        when(tenant.getStatus()).thenReturn(Tenant.Status.SUSPENDED);

        TenantService service = new TenantService(repository, access, mock(AuditService.class));
        var error = assertThrows(ResponseStatusException.class,
                () -> service.brandUpdate(new UpdateTenantRequest("Updated", null)));

        assertEquals(HttpStatus.CONFLICT, error.getStatusCode());
        verify(tenant, never()).setName("Updated");
    }

    @Test
    void profileUpdateEvictsTenantProfileAfterCommit() {
        TenantRepository repository = mock(TenantRepository.class);
        AccessPolicy access = mock(AccessPolicy.class);
        AuditService audit = mock(AuditService.class);
        TenantProfileCache cache = mock(TenantProfileCache.class);
        Tenant tenant = mock(Tenant.class);
        AccountPrincipal actor = new AccountPrincipal(8L, "admin", 17L, Set.of(), Set.of(), Set.of(), Set.of());
        when(repository.findById(17L)).thenReturn(Optional.of(tenant));
        when(access.current()).thenReturn(actor);

        TenantService service = new TenantService(repository, access, audit);
        service.setProfileCache(cache);

        TransactionSynchronizationManager.initSynchronization();
        try {
            service.platformUpdate(17L, new UpdateTenantRequest("Updated", null));

            verify(cache, never()).evict(17L);
            TransactionSynchronizationManager.getSynchronizations()
                    .forEach(TransactionSynchronization::afterCommit);
            verify(cache).evict(17L);
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }
}
