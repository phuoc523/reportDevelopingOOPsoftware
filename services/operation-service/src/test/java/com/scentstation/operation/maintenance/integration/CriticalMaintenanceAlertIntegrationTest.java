package com.scentstation.operation.maintenance.integration;

import com.scentstation.operation.maintenance.entity.MaintenanceTicket;
import com.scentstation.operation.maintenance.enums.MaintenancePriority;
import com.scentstation.operation.maintenance.enums.MaintenanceStatus;
import com.scentstation.operation.maintenance.repository.MaintenanceTicketRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class CriticalMaintenanceAlertIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private MaintenanceTicketRepository maintenanceTicketRepository;

    @BeforeEach
    void setUp() {
        maintenanceTicketRepository.deleteAll();
    }

    @Test
    void shouldCreateCriticalTicketFromAlertAndRejectDuplicate() throws Exception {
        String body = """
                {
                  "tenantId": 1,
                  "machineId": 10,
                  "slotId": 30,
                  "alertId": "ALERT-001",
                  "alertType": "PUMP_FAILURE",
                  "message": "Critical pump pressure",
                  "occurredAt": "2026-11-03T10:00:00"
                }
                """;

        mockMvc.perform(post("/api/maintenance/alerts/critical")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.priority").value("URGENT"))
                .andExpect(jsonPath("$.status").value("OPEN"));

        List<MaintenanceTicket> tickets = maintenanceTicketRepository.findAllByTenantId(1L);
        assertEquals(1, tickets.size());
        MaintenanceTicket ticket = tickets.getFirst();
        assertEquals("ALERT-001", ticket.getSourceAlertId());
        assertEquals(10L, ticket.getMachineId());
        assertEquals(30L, ticket.getSlotId());
        assertEquals(MaintenancePriority.URGENT, ticket.getPriority());
        assertEquals(MaintenanceStatus.OPEN, ticket.getStatus());

        mockMvc.perform(post("/api/maintenance/alerts/critical")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isConflict());
    }
}
