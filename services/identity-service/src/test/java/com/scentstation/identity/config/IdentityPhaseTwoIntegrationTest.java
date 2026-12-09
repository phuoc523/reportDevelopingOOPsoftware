package com.scentstation.identity.config;

import com.scentstation.identity.security.jwt.JwtAuthenticationFilter;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.scentstation.identity.service.AccountAdminService;
import com.scentstation.identity.controller.AdminUserController;
import com.scentstation.identity.controller.AuditController;
import com.scentstation.identity.repository.AuditRepository;
import com.scentstation.identity.service.AuditService;
import com.scentstation.identity.controller.AuthController;
import com.scentstation.identity.entity.Role;
import com.scentstation.identity.entity.User;
import com.scentstation.identity.security.rbac.AccessPolicy;
import com.scentstation.identity.repository.UserRepository;
import com.scentstation.identity.service.AuthService;
import com.scentstation.identity.security.jwt.JwtService;
import com.scentstation.identity.security.LoginAttemptSecurity;
import com.scentstation.identity.entity.Tenant;
import com.scentstation.identity.repository.TenantRepository;
import com.scentstation.identity.service.TenantService;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.server.ResponseStatusException;

@WebMvcTest(controllers = {AuthController.class, AdminUserController.class, AuditController.class},
    properties = {"security.jwt.secret=dGVzdC1pZGVudGl0eS1zZXNzaW9uLXNpZ25pbmcta2V5LTIx", "security.jwt.expiration-ms=60000"})
@Import({SecurityConfig.class, JwtAuthenticationFilter.class, JwtService.class, AuthService.class,
    AccessPolicy.class, AccountAdminService.class, AuditService.class})
class IdentityPhaseTwoIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired JwtService jwt;
    @Autowired PasswordEncoder passwords;
    @MockBean UserRepository users;
    @MockBean TenantRepository tenants;
    @MockBean TenantService tenantService;
    @MockBean AuditRepository audit;
    @MockBean LoginAttemptSecurity limiter;

    @Test
    void loginAndPasswordChangeRevokeTheOldJwt() throws Exception {
        User user = user(Role.CUSTOMER, null);
        when(users.findByIdForUpdate(4L)).thenReturn(Optional.of(user));
        mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"alice\",\"password\":\"before-password\"}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.token").isString());
        verify(limiter).reserve(4L, "alice");
        String oldToken = bearer(user);
        mvc.perform(post("/api/auth/change-password").header("Authorization", oldToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"currentPassword\":\"before-password\",\"newPassword\":\"after-password\"}"))
            .andExpect(status().isNoContent());
        mvc.perform(get("/api/auth/me").header("Authorization", oldToken)).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/auth/me").header("Authorization", bearer(user))).andExpect(status().isOk());
    }

    @Test
    void limitedLoginKeepsStatusAndErrorEnvelope() throws Exception {
        doThrow(new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Too many login attempts"))
            .when(limiter).reserve(null, "alice");
        mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .header("X-Request-Id", "f3a2d794-cd14-456e-874d-286d5192cbbe")
                .content("{\"username\":\"alice\",\"password\":\"before-password\"}"))
            .andExpect(status().isTooManyRequests()).andExpect(jsonPath("$.error").value("Too many login attempts"))
            .andExpect(jsonPath("$.code").value("TOO_MANY_REQUESTS")).andExpect(jsonPath("$.requestId").isString());
    }

    @Test
    void logoutRevokesSessionsWithoutChangingThePassword() throws Exception {
        User user = user(Role.CUSTOMER, null);
        when(users.findByIdForUpdate(4L)).thenReturn(Optional.of(user));
        String token = bearer(user);
        mvc.perform(post("/api/auth/logout").header("Authorization", token)).andExpect(status().isNoContent());
        mvc.perform(get("/api/auth/me").header("Authorization", token)).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"alice\",\"password\":\"before-password\"}"))
            .andExpect(status().isOk());
    }

    @Test
    void accountSearchPaginatesAndRejectsCrossTenantAndInvalidPageSize() throws Exception {
        User user = user(Role.BRAND_ADMIN, 7L);
        when(users.findAll(any(Specification.class), any(Pageable.class))).thenAnswer(call ->
            new PageImpl<>(List.of(user), call.getArgument(1), 1));
        mvc.perform(get("/api/brand/users/search").param("q", "alice").param("role", "BRAND_ADMIN")
                .param("size", "5").header("Authorization", bearer(user)))
            .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].username").value("alice"))
            .andExpect(jsonPath("$.size").value(5)).andExpect(jsonPath("$.totalElements").value(1));
        verify(tenantService).requireActive(7L);
        mvc.perform(get("/api/brand/users/search").param("tenantId", "8").header("Authorization", bearer(user)))
            .andExpect(status().isForbidden());
        mvc.perform(get("/api/brand/users/search").param("size", "101").header("Authorization", bearer(user)))
            .andExpect(status().isBadRequest());
    }

    @Test
    void auditSearchChecksScopeAndValidatesDateRange() throws Exception {
        User user = user(Role.BRAND_ADMIN, 7L);
        mvc.perform(get("/api/audit/search").param("tenantId", "8").header("Authorization", bearer(user)))
            .andExpect(status().isForbidden());
        mvc.perform(get("/api/audit/search").param("from", "2026-11-29T00:00:00Z")
                .param("to", "2026-11-28T00:00:00Z").header("Authorization", bearer(user)))
            .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("Expected from before to"));
        verifyNoInteractions(audit);
        when(audit.findAll(any(Specification.class), any(Pageable.class))).thenAnswer(call ->
            new PageImpl<>(List.of(), call.getArgument(1), 0));
        mvc.perform(get("/api/audit/search").param("action", "LOGIN").header("Authorization", bearer(user)))
            .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(0));
    }

    private User user(Role role, Long tenantId) {
        User user = new User("alice", "alice@example.test", passwords.encode("before-password"), "Alice", role);
        ReflectionTestUtils.setField(user, "id", 4L);
        user.setTenantId(tenantId);
        when(users.findByUsername("alice")).thenReturn(Optional.of(user));
        if (tenantId != null) when(tenants.findStatusById(tenantId)).thenReturn(Optional.of(Tenant.Status.ACTIVE));
        return user;
    }

    private String bearer(User user) {
        return "Bearer " + jwt.generateToken(user);
    }
}
