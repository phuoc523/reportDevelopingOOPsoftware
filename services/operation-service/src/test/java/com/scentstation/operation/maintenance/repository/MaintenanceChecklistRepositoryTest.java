package com.scentstation.operation.maintenance.repository;

import com.scentstation.operation.maintenance.entity.MaintenanceChecklistItem;
import com.scentstation.operation.maintenance.entity.MaintenanceTicket;
import com.scentstation.operation.maintenance.enums.MaintenancePriority;
import com.scentstation.operation.maintenance.enums.MaintenanceStatus;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

@DataJpaTest
class MaintenanceChecklistRepositoryTest {

    @Autowired
    private MaintenanceChecklistRepository maintenanceChecklistRepository;

    @Autowired
    private MaintenanceTicketRepository maintenanceTicketRepository;

    @Test
    void shouldReturnChecklistOnlyInsideTenantAndTicket() {
        MaintenanceTicket t1 = saveTicket(1L);
        MaintenanceTicket t2 = saveTicket(2L);
        MaintenanceTicket t3 = saveTicket(1L);

        maintenanceChecklistRepository.save(createItem(1L, t1.getId(), "Check pump", true, false));
        maintenanceChecklistRepository.save(createItem(2L, t2.getId(), "Other tenant", true, false));
        maintenanceChecklistRepository.save(createItem(1L, t3.getId(), "Other ticket", true, false));

        List<MaintenanceChecklistItem> items =
                maintenanceChecklistRepository.findAllByTenantIdAndTicketIdOrderByIdAsc(1L, t1.getId());
        assertEquals(1, items.size());
        assertEquals("Check pump", items.getFirst().getItemName());
    }

    @Test
    void shouldDetectIncompleteRequiredChecklist() {
        MaintenanceTicket ticket = saveTicket(1L);
        maintenanceChecklistRepository.save(createItem(1L, ticket.getId(), "Check pump", true, false));
        assertTrue(maintenanceChecklistRepository
                .existsByTenantIdAndTicketIdAndRequiredTrueAndCompletedFalse(1L, ticket.getId()));
    }

    @Test
    void shouldNotReportIncompleteWhenRequiredChecklistCompleted() {
        MaintenanceTicket ticket = saveTicket(1L);
        maintenanceChecklistRepository.save(createItem(1L, ticket.getId(), "Check pump", true, true));
        assertFalse(maintenanceChecklistRepository
                .existsByTenantIdAndTicketIdAndRequiredTrueAndCompletedFalse(1L, ticket.getId()));
    }

    private MaintenanceTicket saveTicket(Long tenantId) {
        return maintenanceTicketRepository.saveAndFlush(MaintenanceTicket.builder()
                .tenantId(tenantId).machineId(10L).title("T").description("D").category("TEST")
                .priority(MaintenancePriority.MEDIUM).status(MaintenanceStatus.OPEN)
                .reportedByActorId(1L).build());
    }

    private MaintenanceChecklistItem createItem(Long tenantId, Long ticketId, String name, boolean required, boolean completed) {
        return MaintenanceChecklistItem.builder()
                .tenantId(tenantId).ticketId(ticketId).itemName(name)
                .required(required).completed(completed).build();
    }
}
