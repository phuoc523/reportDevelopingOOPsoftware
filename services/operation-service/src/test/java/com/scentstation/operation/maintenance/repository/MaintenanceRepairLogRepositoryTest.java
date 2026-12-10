package com.scentstation.operation.maintenance.repository;

import com.scentstation.operation.maintenance.entity.MaintenanceRepairLog;
import com.scentstation.operation.maintenance.entity.MaintenanceTicket;
import com.scentstation.operation.maintenance.enums.MaintenancePriority;
import com.scentstation.operation.maintenance.enums.MaintenanceRepairResult;
import com.scentstation.operation.maintenance.enums.MaintenanceStatus;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

@DataJpaTest
class MaintenanceRepairLogRepositoryTest {

    @Autowired
    private MaintenanceRepairLogRepository maintenanceRepairLogRepository;

    @Autowired
    private MaintenanceTicketRepository maintenanceTicketRepository;

    @Test
    void shouldReturnRepairLogsOnlyInsideTenantAndTicket() {
        MaintenanceTicket t1 = saveTicket(1L);
        MaintenanceTicket t2 = saveTicket(2L);
        MaintenanceTicket t3 = saveTicket(1L);

        maintenanceRepairLogRepository.save(createLog(1L, t1.getId(), "Tenant 1 ticket"));
        maintenanceRepairLogRepository.save(createLog(2L, t2.getId(), "Other tenant"));
        maintenanceRepairLogRepository.save(createLog(1L, t3.getId(), "Other ticket"));

        List<MaintenanceRepairLog> logs =
                maintenanceRepairLogRepository.findAllByTenantIdAndTicketIdOrderByCreatedAtAsc(1L, t1.getId());
        assertEquals(1, logs.size());
        assertEquals("Tenant 1 ticket", logs.getFirst().getDiagnosticResult());
    }

    @Test
    void shouldDetectExistingRepairResult() {
        MaintenanceTicket t1 = saveTicket(1L);
        maintenanceRepairLogRepository.save(createLog(1L, t1.getId(), "Fixed"));
        assertTrue(maintenanceRepairLogRepository.existsByTenantIdAndTicketId(1L, t1.getId()));
        assertFalse(maintenanceRepairLogRepository.existsByTenantIdAndTicketId(2L, t1.getId()));
    }

    private MaintenanceTicket saveTicket(Long tenantId) {
        return maintenanceTicketRepository.saveAndFlush(MaintenanceTicket.builder()
                .tenantId(tenantId).machineId(10L).title("T").description("D").category("TEST")
                .priority(MaintenancePriority.MEDIUM).status(MaintenanceStatus.OPEN)
                .reportedByActorId(1L).build());
    }

    private MaintenanceRepairLog createLog(Long tenantId, Long ticketId, String diagnosis) {
        return MaintenanceRepairLog.builder()
                .tenantId(tenantId).ticketId(ticketId).diagnosedByActorId(100L)
                .diagnosticResult(diagnosis).correctiveAction("Action")
                .repairResult(MaintenanceRepairResult.SUCCESS).build();
    }
}
