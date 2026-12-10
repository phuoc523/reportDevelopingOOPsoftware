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

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class MaintenanceAssignmentIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private MaintenanceTicketRepository maintenanceTicketRepository;

    private MaintenanceTicket ticket;

    @BeforeEach
    void setUp() {
        maintenanceTicketRepository.deleteAll();
        ticket = maintenanceTicketRepository.save(MaintenanceTicket.builder()
                .tenantId(1L)
                .machineId(10L)
                .title("Pump failure")
                .description("Pump cannot spray")
                .category("PUMP_FAILURE")
                .priority(MaintenancePriority.HIGH)
                .status(MaintenanceStatus.OPEN)
                .reportedByActorId(100L)
                .build());
    }

    @Test
    void shouldAssignAndAcknowledgeTechnician() throws Exception {
        String assignBody = """
                {
                  "tenantId": 1,
                  "technicianActorId": 200,
                  "assignedByActorId": 100
                }
                """;

        mockMvc.perform(post("/api/maintenance/tickets/{id}/assignment", ticket.getId())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(assignBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ticketStatus").value("ASSIGNED"));

        String ackBody = """
                {
                  "tenantId": 1,
                  "technicianActorId": 200
                }
                """;

        mockMvc.perform(post("/api/maintenance/tickets/{id}/assignment/acknowledge", ticket.getId())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(ackBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ticketStatus").value("IN_PROGRESS"));

        MaintenanceTicket updated = maintenanceTicketRepository.findById(ticket.getId()).orElseThrow();
        assertEquals(200L, updated.getAssignedToActorId());
        assertEquals(MaintenanceStatus.IN_PROGRESS, updated.getStatus());
        assertNotNull(updated.getAcknowledgedAt());
    }
}
