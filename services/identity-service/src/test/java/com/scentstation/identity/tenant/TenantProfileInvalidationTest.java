package com.scentstation.identity.tenant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.scentstation.identity.audit.AuditService;
import com.scentstation.identity.rbac.AccountPrincipal;
import com.scentstation.identity.rbac.AccessPolicy;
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
        Tenant tenant = new Tenant("demo", "Original");
        when(access.current()).thenReturn(
                new AccountPrincipal(8L, "admin", 17L, Set.of(), Set.of(), Set.of(), Set.of()));
        when(repository.findByIdForUpdate(17L)).thenReturn(Optional.of(tenant));

        TenantService service = new TenantService(repository, access, mock(AuditService.class));
        service.brandUpdate(new UpdateTenantRequest("Updated", null));

        verify(repository).findByIdForUpdate(17L);
        assertEquals("Updated", tenant.getName());
    }

    @Test
    void brandProfileUpdateRejectsSuspendedTenantWithoutWriting() {
        TenantRepository repository = mock(TenantRepository.class);
        AccessPolicy access = mock(AccessPolicy.class);
        Tenant tenant = mock(Tenant.class);
        when(access.current()).thenReturn(
                new AccountPrincipal(8L, "admin", 17L, Set.of(), Set.of(), Set.of(), Set.of()));
        when(repository.findByIdForUpdate(17L)).thenReturn(Optional.of(tenant));
        when(tenant.getStatus()).thenReturn(Tenant.Status.SUSPENDED);

        TenantService service = new TenantService(repository, access, mock(AuditService.class));
        var error = assertThrows(ResponseStatusException.class,
                () -> service.brandUpdate(new UpdateTenantRequest("Updated", null)));

        assertEquals(HttpStatus.CONFLICT, error.getStatusCode());
        verify(tenant, never()).setName("Updated");
    }

    @Test
    void identicalBrandProfileRetriesRecordOnlyActualChange() {
        TenantRepository repository = mock(TenantRepository.class);
        AccessPolicy access = mock(AccessPolicy.class);
        AuditService audit = mock(AuditService.class);
        TenantProfileCache cache = mock(TenantProfileCache.class);
        Tenant tenant = new Tenant("demo", "Original");
        when(repository.findByIdForUpdate(17L)).thenReturn(Optional.of(tenant));
        when(access.current()).thenReturn(new AccountPrincipal(8L, "admin", 17L,
                Set.of(), Set.of(), Set.of(), Set.of()));
        TenantService service = new TenantService(repository, access, audit);
        service.setProfileCache(cache);

        service.brandUpdate(new UpdateTenantRequest("Original", null));
        var update = new UpdateTenantRequest("Updated", new TenantProfile(null, "Description", null, null, null));
        service.brandUpdate(update);
        service.brandUpdate(update);

        assertEquals("Updated", tenant.getName());
        assertEquals("Description", tenant.getDescription());
        verify(audit).record(8L, 17L, "BRAND_PROFILE_UPDATED", "TENANT", "17", null, "profile-changed");
        verify(cache).evict(17L);
    }

    @Test
    void unchangedPlatformProfileDoesNotAuditOrEvict() {
        TenantRepository repository = mock(TenantRepository.class);
        AccessPolicy access = mock(AccessPolicy.class);
        AuditService audit = mock(AuditService.class);
        TenantProfileCache cache = mock(TenantProfileCache.class);
        Tenant tenant = new Tenant("demo", "Original");
        when(repository.findByIdForUpdate(17L)).thenReturn(Optional.of(tenant));
        TenantService service = new TenantService(repository, access, audit);
        service.setProfileCache(cache);
        service.platformUpdate(17L, new UpdateTenantRequest(" Original ", null));
        org.mockito.Mockito.verifyNoInteractions(audit, cache);
    }

    @Test
    void profileUpdateEvictsTenantProfileAfterCommit() {
        TenantRepository repository = mock(TenantRepository.class);
        AccessPolicy access = mock(AccessPolicy.class);
        AuditService audit = mock(AuditService.class);
        TenantProfileCache cache = mock(TenantProfileCache.class);
        Tenant tenant = new Tenant("demo", "Original");
        AccountPrincipal actor = new AccountPrincipal(8L, "admin", 17L, Set.of(), Set.of(), Set.of(), Set.of());
        when(repository.findByIdForUpdate(17L)).thenReturn(Optional.of(tenant));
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
