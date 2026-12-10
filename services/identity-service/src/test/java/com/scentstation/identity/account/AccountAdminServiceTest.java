package com.scentstation.identity.account;

import com.scentstation.identity.account.AccountRequests.*;
import com.scentstation.identity.audit.AuditService;
import com.scentstation.identity.entity.Role;
import com.scentstation.identity.entity.User;
import com.scentstation.identity.rbac.AccessPolicy;
import com.scentstation.identity.rbac.AccountPrincipal;
import com.scentstation.identity.rbac.Permission;
import com.scentstation.identity.repository.UserRepository;
import com.scentstation.identity.tenant.TenantService;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AccountAdminServiceTest {
    @Mock UserRepository users;
    @Mock PasswordEncoder encoder;
    @Mock TenantService tenants;
    @Mock AccessPolicy access;
    @Mock AuditService audit;
    @InjectMocks AccountAdminService service;

    private User technician(long tenantId) {
        User user = new User("tech", "tech@example.org", "hash", "Tech", Role.TECHNICIAN);
        user.setTenantId(tenantId);
        ReflectionTestUtils.setField(user, "id", 15L);
        return user;
    }

    private void brandAdmin() {
        when(access.has(Permission.BRAND_USER_MANAGE)).thenReturn(true);
        when(access.current()).thenReturn(new AccountPrincipal(1L, "brand", 1L,
            Set.of(Role.BRAND_ADMIN), Set.of(), Set.of(), Set.of()));
    }

    private void platformAdmin() {
        when(access.platform()).thenReturn(true);
        when(access.current()).thenReturn(new AccountPrincipal(1L, "platform", null,
            Set.of(Role.PLATFORM_SUPER_ADMIN), Set.of(), Set.of(), Set.of()));
    }

    @Test void brandAdminCannotGrantHighRiskAction() {
        brandAdmin();
        User user = technician(1L);
        when(users.findByIdForUpdate(15L)).thenReturn(Optional.of(user));
        assertThrows(ResponseStatusException.class, () -> service.grants(15L,
            new Grants(Set.of(Permission.REFUND_APPROVE)), false));
        assertTrue(user.getPermissionGrants().isEmpty());
        verifyNoInteractions(audit);
    }

    @Test void brandAdminCannotAssignPlatformRole() {
        brandAdmin();
        User user = technician(1L);
        when(users.findByIdForUpdate(15L)).thenReturn(Optional.of(user));
        assertThrows(ResponseStatusException.class, () -> service.roles(15L,
            new Roles(Set.of(Role.PLATFORM_SUPER_ADMIN)), false));
        assertEquals(Set.of(Role.TECHNICIAN), user.getRoles());
        verifyNoInteractions(audit);
    }

    @Test void brandAdminCannotChangeAnotherTenantsScope() {
        brandAdmin();
        User user = technician(2L);
        when(users.findByIdForUpdate(15L)).thenReturn(Optional.of(user));
        assertThrows(ResponseStatusException.class, () -> service.scopes(15L,
            new Scopes(Set.of(42L), Set.of(99L)), false));
        verifyNoInteractions(audit);
    }

    @Test void platformAdminMayExplicitlyGrantDiagnosticSpray() {
        platformAdmin();
        User user = technician(1L);
        when(users.findByIdForUpdate(15L)).thenReturn(Optional.of(user));
        var result = service.grants(15L, new Grants(Set.of(Permission.DIAGNOSTIC_SPRAY)), true);
        assertEquals(Set.of(Permission.DIAGNOSTIC_SPRAY), result.explicitGrants());
        verify(audit).record(eq(1L), eq(1L), eq("GRANTS_CHANGED"), eq("USER"),
            eq("15"), anyString(), anyString());
    }

    @Test void brandAdminMayGrantCompatibleDiagnosticSprayToTechnician() {
        brandAdmin();
        User user = technician(1L);
        when(users.findByIdForUpdate(15L)).thenReturn(Optional.of(user));
        var result = service.grants(15L, new Grants(Set.of(Permission.DIAGNOSTIC_SPRAY)), false);
        assertEquals(Set.of(Permission.DIAGNOSTIC_SPRAY), result.explicitGrants());
    }

    @Test void changingRoleRevokesIncompatibleGrantAndDoesNotRestoreIt() {
        brandAdmin();
        User user = technician(1L);
        user.setPermissionGrants(Set.of(Permission.DIAGNOSTIC_SPRAY));
        when(users.findByIdForUpdate(15L)).thenReturn(Optional.of(user));
        long version = user.getTokenVersion();
        var changed = service.roles(15L, new Roles(Set.of(Role.INVENTORY_STAFF)), false);
        assertTrue(changed.explicitGrants().isEmpty());
        assertTrue(user.getTokenVersion() > version);
        var restoredRole = service.roles(15L, new Roles(Set.of(Role.TECHNICIAN)), false);
        assertTrue(restoredRole.explicitGrants().isEmpty());
        verify(audit).record(eq(1L), eq(1L), eq("GRANTS_CHANGED"), eq("USER"),
            eq("15"), anyString(), anyString());
    }

    @Test void roleChangeRetainsCompatibleDelegation() {
        brandAdmin();
        User user = technician(1L);
        user.setPermissionGrants(Set.of(Permission.DIAGNOSTIC_SPRAY));
        when(users.findByIdForUpdate(15L)).thenReturn(Optional.of(user));
        var changed = service.roles(15L, new Roles(Set.of(Role.TECHNICIAN, Role.INVENTORY_STAFF)), false);
        assertEquals(Set.of(Permission.DIAGNOSTIC_SPRAY), changed.explicitGrants());
    }

    @Test void unchangedAccountUpdatesDoNotAuditOrRevokeSessions() {
        brandAdmin();
        User user = technician(1L);
        user.setPermissionGrants(Set.of(Permission.DIAGNOSTIC_SPRAY));
        user.setLocationIds(Set.of(42L));
        user.setMachineIds(Set.of(99L));
        when(users.findByIdForUpdate(15L)).thenReturn(Optional.of(user));
        long version = user.getTokenVersion();

        service.updateProfile(15L, new Profile(" TECH@example.org ", " Tech ", "tech"), false);
        service.roles(15L, new Roles(Set.of(Role.TECHNICIAN)), false);
        service.grants(15L, new Grants(Set.of(Permission.DIAGNOSTIC_SPRAY)), false);
        service.status(15L, new Status(true, false), false);
        service.scopes(15L, new Scopes(Set.of(42L), Set.of(99L)), false);

        assertEquals(version, user.getTokenVersion());
        verifyNoInteractions(audit);
    }

    @Test void repeatedScopeUpdatesAuditOnceAndRevokeOnlyForActualChange() {
        brandAdmin();
        User user = technician(1L);
        when(users.findByIdForUpdate(15L)).thenReturn(Optional.of(user));
        long version = user.getTokenVersion();
        var requested = new Scopes(Set.of(42L), Set.of());

        service.scopes(15L, requested, false);
        assertEquals(version + 1, user.getTokenVersion());
        service.scopes(15L, requested, false);

        assertEquals(Set.of(42L), user.getLocationIds());
        assertEquals(Set.of(), user.getMachineIds());
        assertEquals(version + 1, user.getTokenVersion());
        verify(audit).record(eq(1L), eq(1L), eq("SCOPES_CHANGED"), eq("USER"),
            eq("15"), isNull(), eq("updated"));
    }

    @Test void repeatedRoleAndGrantUpdatesDoNotDuplicateAudit() {
        brandAdmin();
        User user = technician(1L);
        user.setPermissionGrants(Set.of(Permission.DIAGNOSTIC_SPRAY));
        when(users.findByIdForUpdate(15L)).thenReturn(Optional.of(user));
        var requested = new Roles(Set.of(Role.INVENTORY_STAFF));
        service.roles(15L, requested, false);
        long version = user.getTokenVersion();
        service.roles(15L, requested, false);
        service.grants(15L, new Grants(Set.of()), false);

        assertEquals(version, user.getTokenVersion());
        verify(audit).record(eq(1L), eq(1L), eq("ROLES_CHANGED"), eq("USER"),
            eq("15"), anyString(), anyString());
        verify(audit).record(eq(1L), eq(1L), eq("GRANTS_CHANGED"), eq("USER"),
            eq("15"), anyString(), anyString());
        verifyNoMoreInteractions(audit);
    }

    @Test void lockingUserRevokesExistingTokenVersion() {
        brandAdmin();
        User user = technician(1L);
        when(users.findByIdForUpdate(15L)).thenReturn(Optional.of(user));
        long tokenVersion = user.getTokenVersion();
        service.status(15L, new Status(true, true), false);
        assertTrue(user.isLocked());
        assertTrue(user.getTokenVersion() > tokenVersion);
    }
}
