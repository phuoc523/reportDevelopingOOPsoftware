package com.scentstation.identity.config;

import com.scentstation.identity.security.jwt.JwtAuthenticationFilter;

import com.scentstation.identity.entity.Role;
import com.scentstation.identity.entity.User;
import com.scentstation.identity.repository.UserRepository;
import com.scentstation.identity.security.jwt.JwtService;
import com.scentstation.identity.entity.Tenant;
import com.scentstation.identity.repository.TenantRepository;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.util.ReflectionTestUtils;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = ProbeController.class)
@AutoConfigureMockMvc
@Import({SecurityConfig.class, JwtAuthenticationFilter.class})
class SecurityAuthorizationTest {
    @Autowired private MockMvc mockMvc;
    @MockBean private JwtService jwtService;
    @MockBean private UserRepository users;
    @MockBean private TenantRepository tenants;

    @BeforeEach
    void setup() {
        token("admin-token", "admin", null);
        token("staff-token", "staff", null);
        token("customer-token", "customer", Role.CUSTOMER);
        token("platform-token", "platform", Role.PLATFORM_SUPER_ADMIN);
        token("brand-token", "brand", Role.BRAND_ADMIN);
        token("operator-token", "operator", Role.OPERATIONS_MANAGER);
        token("suspended-brand-token", "suspended", Role.BRAND_ADMIN);
        var suspended = new User("suspended", "suspended@example.com", "hash", "suspended", Role.BRAND_ADMIN);
        suspended.setTenantId(19L);
        ReflectionTestUtils.setField(suspended, "id", 1L);
        when(users.findByUsername("suspended")).thenReturn(Optional.of(suspended));
        var tenant = new Tenant("blocked", "Blocked Brand");
        tenant.setStatus(Tenant.Status.SUSPENDED);
        when(tenants.findStatusById(19L)).thenReturn(Optional.of(tenant.getStatus()));
        when(jwtService.readSession("invalid-role-token")).thenThrow(new IllegalArgumentException("invalid"));
    }

    void token(String token, String username, Role role) {
        when(jwtService.readSession(token)).thenReturn(new JwtService.Session(username, 1L, 0L));
        User user = new User(username, username + "@example.com", "hash", username, role);
        ReflectionTestUtils.setField(user, "id", 1L);
        when(users.findByUsername(username)).thenReturn(Optional.of(user));
    }

    @Test void legacyAdminCannotAccessAdminEndpoint() throws Exception {
        mockMvc.perform(get("/api/admin/probe").header("Authorization", "Bearer admin-token"))
            .andExpect(status().isForbidden());
    }
    @Test void customerCannotAccessAdminEndpoint() throws Exception {
        mockMvc.perform(get("/api/admin/probe").header("Authorization", "Bearer customer-token"))
            .andExpect(status().isForbidden());
    }
    @Test void legacyStaffCannotAccessStaffEndpoint() throws Exception {
        mockMvc.perform(get("/api/staff/probe").header("Authorization", "Bearer staff-token"))
            .andExpect(status().isForbidden());
    }
    @Test void operationsManagerMayAccessStaffEndpoint() throws Exception {
        mockMvc.perform(get("/api/staff/probe").header("Authorization", "Bearer operator-token"))
            .andExpect(status().isOk());
    }
    @Test void suspendedTenantCannotAccessProtectedEndpoint() throws Exception {
        mockMvc.perform(get("/api/staff/probe").header("Authorization", "Bearer suspended-brand-token"))
            .andExpect(status().isUnauthorized());
    }
    @Test void storedPermissionsDoNotAuthorizeUnassignedAccounts() throws Exception {
        var unassigned = new User("unassigned", "unassigned@example.com", "hash", "Unassigned", null);
        unassigned.setPermissionGrants(java.util.Set.of(com.scentstation.identity.security.rbac.Permission.BRAND_USER_MANAGE));
        ReflectionTestUtils.setField(unassigned, "id", 12L);
        when(jwtService.readSession("unassigned-token")).thenReturn(
            new JwtService.Session("unassigned", 12L, unassigned.getTokenVersion()));
        when(users.findByUsername("unassigned")).thenReturn(Optional.of(unassigned));

        for (String path : java.util.List.of("/api/admin/probe", "/api/staff/probe",
                "/api/customer/probe", "/api/platform/users")) {
            mockMvc.perform(get(path).header("Authorization", "Bearer unassigned-token"))
                .andExpect(status().isForbidden());
        }
    }

    @Test void customerCannotAccessStaffEndpoint() throws Exception {
        mockMvc.perform(get("/api/staff/probe").header("Authorization", "Bearer customer-token"))
            .andExpect(status().isForbidden());
    }
    @Test void customerCanAccessCustomerEndpoint() throws Exception {
        mockMvc.perform(get("/api/customer/probe").header("Authorization", "Bearer customer-token"))
            .andExpect(status().isOk());
    }
    @Test void staffCannotAccessCustomerEndpoint() throws Exception {
        mockMvc.perform(get("/api/customer/probe").header("Authorization", "Bearer staff-token"))
            .andExpect(status().isForbidden());
    }
    @Test void unauthenticatedUserCannotAccessAdminEndpoint() throws Exception {
        mockMvc.perform(get("/api/admin/probe")).andExpect(status().isUnauthorized());
    }
    @Test void invalidTokenIsRejected() throws Exception {
        mockMvc.perform(get("/api/admin/probe").header("Authorization", "Bearer invalid-role-token"))
            .andExpect(status().isUnauthorized());
    }
    @Test void platformCanAccessLegacyAdminEndpoint() throws Exception {
        mockMvc.perform(get("/api/admin/probe").header("Authorization", "Bearer platform-token"))
            .andExpect(status().isOk());
    }
    @Test void brandCanAccessBrandAdminEndpoint() throws Exception {
        mockMvc.perform(get("/api/admin/probe").header("Authorization", "Bearer brand-token"))
            .andExpect(status().isOk());
    }

    @Test void fullSixRoleEndpointMatrixEnforcesSecurityConfig() throws Exception {
        token("tech-token", "tech", Role.TECHNICIAN);
        token("inventory-token", "inventory", Role.INVENTORY_STAFF);

        var matrix = java.util.Map.of(
            "platform-token", java.util.Map.of(
                "/api/platform/probe", 200, "/api/brand/probe", 200,
                "/api/admin/probe", 200, "/api/staff/probe", 200, "/api/customer/probe", 200),
            "brand-token", java.util.Map.of(
                "/api/platform/probe", 403, "/api/brand/probe", 200,
                "/api/admin/probe", 200, "/api/staff/probe", 200, "/api/customer/probe", 403),
            "operator-token", java.util.Map.of(
                "/api/platform/probe", 403, "/api/brand/probe", 200,
                "/api/admin/probe", 403, "/api/staff/probe", 200, "/api/customer/probe", 403),
            "tech-token", java.util.Map.of(
                "/api/platform/probe", 403, "/api/brand/probe", 200,
                "/api/admin/probe", 403, "/api/staff/probe", 200, "/api/customer/probe", 403),
            "inventory-token", java.util.Map.of(
                "/api/platform/probe", 403, "/api/brand/probe", 200,
                "/api/admin/probe", 403, "/api/staff/probe", 200, "/api/customer/probe", 403),
            "customer-token", java.util.Map.of(
                "/api/platform/probe", 403, "/api/brand/probe", 200,
                "/api/admin/probe", 403, "/api/staff/probe", 403, "/api/customer/probe", 200)
        );
        for (var entry : matrix.entrySet()) {
            String bearer = "Bearer " + entry.getKey();
            for (var route : entry.getValue().entrySet()) {
                mockMvc.perform(get(route.getKey()).header("Authorization", bearer))
                    .andExpect(status().is(route.getValue()));
            }
        }
    }
}
