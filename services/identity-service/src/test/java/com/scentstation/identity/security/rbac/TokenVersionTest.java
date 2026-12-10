package com.scentstation.identity.security.rbac;

import com.scentstation.identity.entity.Role;
import com.scentstation.identity.entity.User;
import java.util.Set;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class TokenVersionTest {
    @Test void disablingAccountRevokesPreviousJwtVersion() {
        User u = new User("staff", "staff@example.com", "hash", "Staff", null);
        long oldVersion = u.getTokenVersion();
        u.setActive(false);
        assertTrue(u.getTokenVersion() > oldVersion);
    }
    @Test void tenantChangeRevokesOldToken() {
        User user = new User("tech", "tech@example.com", "hash", "Tech", Role.TECHNICIAN);
        user.setTenantId(1L);
        long oldVersion = user.getTokenVersion();

        user.setTenantId(2L);

        assertTrue(user.getTokenVersion() > oldVersion);
    }

    @Test void accountRolesCannotBeChangedThroughGetter() {
        User user = new User("tech", "tech@example.com", "hash", "Tech", Role.TECHNICIAN);

        assertThrows(UnsupportedOperationException.class,
            () -> user.getRoles().add(Role.PLATFORM_SUPER_ADMIN));
        assertEquals(Set.of(Role.TECHNICIAN), user.getRoles());
    }

    @Test void roleChangeRevokesOldToken() {
        User u = new User("tech", "tech@example.com", "hash", "Tech", Role.TECHNICIAN);
        long oldVersion = u.getTokenVersion();
        u.setRoles(Set.of(Role.INVENTORY_STAFF));
        assertTrue(u.getTokenVersion() > oldVersion);
    }
}
