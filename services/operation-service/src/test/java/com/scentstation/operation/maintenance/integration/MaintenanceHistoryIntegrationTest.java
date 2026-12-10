package com.scentstation.operation.maintenance.integration;

import com.scentstation.operation.maintenance.entity.*;
import com.scentstation.operation.maintenance.enums.*;
import com.scentstation.operation.maintenance.repository.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class MaintenanceHistoryIntegrationTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private MaintenanceTicketRepository ticketRepository;
    @Autowired private MaintenanceChecklistRepository checklistRepository;
    @Autowired private MaintenanceRepairLogRepository repairRepository;
    @Autowired private PostMaintenanceTestRepository postTestRepository;

    @BeforeEach
    void setUp() {
        postTestRepository.deleteAll();
        repairRepository.deleteAll();
        checklistRepository.deleteAll();
        ticketRepository.deleteAll();
    }

    @Test
    void shouldReturnAllPersistedTicketHistory() throws Exception {
        MaintenanceTicket ticket = ticketRepository.saveAndFlush(MaintenanceTicket.builder()
                .tenantId(1L).machineId(100L).sourceAlertId("ALERT-HISTORY")
                .title("Primary").description("Desc").category("PUMP_FAILURE")
                .priority(MaintenancePriority.HIGH).status(MaintenanceStatus.OPEN)
                .reportedByActorId(1L).build());
        checklistRepository.saveAndFlush(MaintenanceChecklistItem.builder()
                .tenantId(1L).ticketId(ticket.getId()).itemName("Check pump")
                .required(true).completed(true).build());
        repairRepository.saveAndFlush(MaintenanceRepairLog.builder()
                .tenantId(1L).ticketId(ticket.getId()).diagnosedByActorId(7L)
                .diagnosticResult("Seal damaged").correctiveAction("Replace seal")
                .repairResult(MaintenanceRepairResult.SUCCESS).build());
        postTestRepository.saveAndFlush(PostMaintenanceTest.builder()
                .tenantId(1L).ticketId(ticket.getId()).machineId(100L)
                .requestedByActorId(7L).status(PostMaintenanceTestStatus.PASSED)
                .externalTestId("EXT-HISTORY").build());

        mockMvc.perform(get("/api/maintenance/tickets/{id}/history", ticket.getId())
                        .param("tenantId", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ticket.id").value(ticket.getId()))
                .andExpect(jsonPath("$.checklist[0].itemName").value("Check pump"))
                .andExpect(jsonPath("$.repairLogs[0].diagnosticResult").value("Seal damaged"))
                .andExpect(jsonPath("$.postMaintenanceTests[0].status").value("PASSED"))
                .andExpect(jsonPath("$.alertLink.sourceAlertId").value("ALERT-HISTORY"));
    }
}
