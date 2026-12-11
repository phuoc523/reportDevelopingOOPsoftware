package com.scentstation.operation.maintenance.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.scentstation.operation.maintenance.integration.PostMaintenanceMachineClient;
import com.scentstation.operation.maintenance.repository.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class MaintenanceWorkflowEndToEndTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private MaintenanceTicketRepository ticketRepository;
    @Autowired private MaintenanceChecklistRepository checklistRepository;
    @Autowired private MaintenanceRepairLogRepository repairRepository;
    @Autowired private PostMaintenanceTestRepository postTestRepository;
    @MockBean private PostMaintenanceMachineClient postMaintenanceMachineClient;

    @BeforeEach
    void setUp() {
        postTestRepository.deleteAll();
        repairRepository.deleteAll();
        checklistRepository.deleteAll();
        ticketRepository.deleteAll();
        when(postMaintenanceMachineClient.requestPostMaintenanceTest(anyLong(), anyLong(), anyLong()))
                .thenReturn("EXT-E2E-1");
    }

    @Test
    void shouldRunCompleteMaintenanceLifecycle() throws Exception {
        String createRes = mockMvc.perform(post("/api/maintenance/tickets")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "tenantId": 1,
                                  "machineId": 100,
                                  "title": "Nozzle clog",
                                  "description": "Slot 1 clogged",
                                  "category": "NOZZLE_CLOG",
                                  "priority": "HIGH",
                                  "reportedByActorId": 10
                                }
                                """))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        long ticketId = objectMapper.readTree(createRes).get("id").asLong();

        mockMvc.perform(post("/api/maintenance/tickets/{id}/assignment", ticketId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"tenantId": 1, "technicianActorId": 20, "assignedByActorId": 10}
                                """))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/maintenance/tickets/{id}/assignment/acknowledge", ticketId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"tenantId": 1, "technicianActorId": 20}
                                """))
                .andExpect(status().isOk());

        String itemRes = mockMvc.perform(post("/api/maintenance/tickets/{id}/checklist", ticketId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"tenantId": 1, "itemName": "Clean nozzle", "description": "Clean", "required": true}
                                """))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        long itemId = objectMapper.readTree(itemRes).get("id").asLong();

        mockMvc.perform(post("/api/maintenance/tickets/{id}/checklist/{itemId}/complete", ticketId, itemId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"tenantId": 1, "completedByActorId": 20, "resultNote": "OK"}
                                """))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/maintenance/tickets/{id}/repair-logs", ticketId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "tenantId": 1,
                                  "diagnosedByActorId": 20,
                                  "diagnosticResult": "Clogged",
                                  "correctiveAction": "Cleaned",
                                  "repairResult": "SUCCESS"
                                }
                                """))
                .andExpect(status().isBadRequest());

        mockMvc.perform(post("/api/maintenance/tickets/{id}/post-tests", ticketId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"tenantId": 1, "requestedByActorId": 20}
                                """))
                .andExpect(status().isCreated());

        mockMvc.perform(post("/api/maintenance/post-tests/results")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"tenantId": 1, "externalTestId": "EXT-E2E-1", "status": "PASSED", "resultMessage": "OK"}
                                """))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/maintenance/tickets/{id}/repair-logs", ticketId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "tenantId": 1,
                                  "diagnosedByActorId": 20,
                                  "diagnosticResult": "Clogged",
                                  "correctiveAction": "Cleaned",
                                  "repairResult": "SUCCESS"
                                }
                                """))
                .andExpect(status().isCreated());

        mockMvc.perform(post("/api/maintenance/tickets/{id}/close", ticketId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"tenantId": 1, "closedByActorId": 20, "closeNote": "Done"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("COMPLETED"));
    }
}
