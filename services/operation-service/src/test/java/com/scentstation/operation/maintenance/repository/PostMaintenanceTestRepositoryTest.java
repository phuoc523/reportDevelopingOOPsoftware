package com.scentstation.operation.maintenance.repository;

import com.scentstation.operation.maintenance.entity.MaintenanceTicket;
import com.scentstation.operation.maintenance.entity.PostMaintenanceTest;
import com.scentstation.operation.maintenance.enums.MaintenancePriority;
import com.scentstation.operation.maintenance.enums.MaintenanceStatus;
import com.scentstation.operation.maintenance.enums.PostMaintenanceTestStatus;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;

import static org.junit.jupiter.api.Assertions.*;

@DataJpaTest
class PostMaintenanceTestRepositoryTest {

    @Autowired
    private PostMaintenanceTestRepository repository;

    @Autowired
    private MaintenanceTicketRepository ticketRepository;

    @Test
    void shouldKeepQueriesTenantScopedAndFindPassedTest() {
        MaintenanceTicket t1 = saveTicket(1L);
        MaintenanceTicket t2 = saveTicket(2L);

        repository.save(test(1L, t1.getId(), "SHARED", PostMaintenanceTestStatus.PASSED));
        repository.save(test(2L, t2.getId(), "SHARED", PostMaintenanceTestStatus.FAILED));

        assertEquals(1L, repository.findByTenantIdAndExternalTestId(1L, "SHARED").orElseThrow().getTenantId());
        assertTrue(repository.existsByTenantIdAndTicketIdAndStatus(1L, t1.getId(), PostMaintenanceTestStatus.PASSED));
        assertFalse(repository.existsByTenantIdAndTicketIdAndStatus(2L, t2.getId(), PostMaintenanceTestStatus.PASSED));
        assertEquals(1, repository.findAllByTenantIdAndTicketIdOrderByRequestedAtAsc(1L, t1.getId()).size());
    }

    private MaintenanceTicket saveTicket(Long tenantId) {
        return ticketRepository.saveAndFlush(MaintenanceTicket.builder()
                .tenantId(tenantId).machineId(10L).title("T").description("D").category("TEST")
                .priority(MaintenancePriority.MEDIUM).status(MaintenanceStatus.OPEN)
                .reportedByActorId(1L).build());
    }

    private PostMaintenanceTest test(Long tenantId, Long ticketId, String externalTestId, PostMaintenanceTestStatus status) {
        return PostMaintenanceTest.builder()
                .tenantId(tenantId).ticketId(ticketId).machineId(10L)
                .requestedByActorId(5L).externalTestId(externalTestId).status(status).build();
    }
}
