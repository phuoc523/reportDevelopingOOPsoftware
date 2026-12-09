package com.scentstation.identity.console;

import com.scentstation.identity.controller.PlatformConsoleController;
import com.scentstation.identity.service.ConsoleOverviewService;
import com.scentstation.identity.util.AuditCsvExporter;

import com.scentstation.identity.security.jwt.JwtAuthenticationFilter;
import com.scentstation.identity.config.SecurityConfig;
import com.scentstation.identity.entity.Role;
import com.scentstation.identity.entity.User;
import com.scentstation.identity.repository.UserRepository;
import com.scentstation.identity.security.jwt.JwtService;
import com.scentstation.identity.repository.TenantRepository;
import java.time.Instant;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(controllers = PlatformConsoleController.class)
@Import({SecurityConfig.class, JwtAuthenticationFilter.class})
class PlatformConsoleSecurityTest {
    @Autowired MockMvc mvc;
    @MockBean JwtService jwt;
    @MockBean UserRepository users;
    @MockBean TenantRepository tenants;
    @MockBean ConsoleOverviewService overview;
    @MockBean AuditCsvExporter exporter;

    private String bearer(Role role) {
        var user = new User("console-test", "console@example.test", "hash", "Console", role);
        ReflectionTestUtils.setField(user, "id", 3L);
        when(users.findByUsername("console-test")).thenReturn(Optional.of(user));
        when(jwt.readSession("test-token")).thenReturn(new JwtService.Session("console-test", 3L, 0L));
        return "Bearer test-token";
    }

    @Test void anonymousCannotReadConsole() throws Exception {
        mvc.perform(get("/api/platform/tv1-console/overview")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/platform/tv1-console/audit.csv")).andExpect(status().isUnauthorized());
        verifyNoInteractions(overview, exporter);
    }

    @Test void customerCannotReadConsole() throws Exception {
        String token = bearer(Role.CUSTOMER);
        mvc.perform(get("/api/platform/tv1-console/overview").header("Authorization", token)).andExpect(status().isForbidden());
        mvc.perform(get("/api/platform/tv1-console/audit.csv").header("Authorization", token)).andExpect(status().isForbidden());
        verifyNoInteractions(overview, exporter);
    }

    @Test void platformAdminGetsRealServiceResponse() throws Exception {
        when(overview.overview()).thenReturn(new ConsoleOverviewService.Overview(12, 3, 4, 1, Instant.EPOCH));
        mvc.perform(get("/api/platform/tv1-console/overview").header("Authorization", bearer(Role.PLATFORM_SUPER_ADMIN)))
            .andExpect(status().isOk()).andExpect(jsonPath("$.accounts").value(12))
            .andExpect(header().string("Cache-Control", "no-store"));
    }
}
