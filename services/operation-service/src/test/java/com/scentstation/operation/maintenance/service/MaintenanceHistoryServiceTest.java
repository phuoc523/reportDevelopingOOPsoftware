package com.scentstation.operation.maintenance.service;

import com.scentstation.operation.maintenance.entity.*;
import com.scentstation.operation.maintenance.enums.*;
import com.scentstation.operation.maintenance.exception.MaintenanceNotFoundException;
import com.scentstation.operation.maintenance.mapper.*;
import com.scentstation.operation.maintenance.repository.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class MaintenanceHistoryServiceTest {

    private MaintenanceTicketRepository ticketRepository;
    private MaintenanceChecklistRepository checklistRepository;
    private MaintenanceRepairLogRepository repairRepository;
    private PostMaintenanceTestRepository postTestRepository;
    private MaintenanceHistoryService service;

    @BeforeEach
    void setUp() {
        ticketRepository = mock(MaintenanceTicketRepository.class);
        checklistRepository = mock(MaintenanceChecklistRepository.class);
        repairRepository = mock(MaintenanceRepairLogRepository.class);
        postTestRepository = mock(PostMaintenanceTestRepository.class);
        service = new MaintenanceHistoryService(
                ticketRepository,
                checklistRepository,
                repairRepository,
                postTestRepository,
                new MaintenanceTicketMapper(),
                new MaintenanceChecklistMapper(),
                new MaintenanceRepairLogMapper(),
                new PostMaintenanceTestMapper()
        );
    }

    @Test
    void shouldAggregateTicketHistorySections() {
        MaintenanceTicket ticket = MaintenanceTicket.builder()
                .id(10L).tenantId(1L).machineId(100L).sourceAlertId("ALERT-1")
                .title("Pump").description("Desc").category("PUMP_FAILURE")
                .priority(MaintenancePriority.HIGH).status(MaintenanceStatus.OPEN)
                .reportedByActorId(1L).build();
        when(ticketRepository.findByIdAndTenantId(10L, 1L)).thenReturn(Optional.of(ticket));
        when(checklistRepository.findAllByTenantIdAndTicketIdOrderByIdAsc(1L, 10L))
                .thenReturn(List.of(MaintenanceChecklistItem.builder()
                        .id(2L).tenantId(1L).ticketId(10L)
                        .itemName("Check pump").required(true).completed(true).build()));
        when(repairRepository.findAllByTenantIdAndTicketIdOrderByCreatedAtAscIdAsc(1L, 10L))
                .thenReturn(List.of(MaintenanceRepairLog.builder()
                        .id(3L).tenantId(1L).ticketId(10L).diagnosedByActorId(7L)
                        .diagnosticResult("Seal damaged").correctiveAction("Replace seal")
                        .repairResult(MaintenanceRepairResult.SUCCESS).build()));
        when(postTestRepository.findAllByTenantIdAndTicketIdOrderByRequestedAtAscIdAsc(1L, 10L))
                .thenReturn(List.of(PostMaintenanceTest.builder()
                        .id(4L).tenantId(1L).ticketId(10L).machineId(100L)
                        .requestedByActorId(7L).status(PostMaintenanceTestStatus.PASSED)
                        .externalTestId("EXT-1").build()));

        var response = service.getTicketHistory(1L, 10L);

        assertEquals(10L, response.getTicket().getId());
        assertEquals("Check pump", response.getChecklist().get(0).getItemName());
        assertEquals("Seal damaged", response.getRepairLogs().get(0).getDiagnosticResult());
        assertEquals(PostMaintenanceTestStatus.PASSED, response.getPostMaintenanceTests().get(0).getStatus());
        assertEquals("ALERT-1", response.getAlertLink().getSourceAlertId());
    }

    @Test
    void shouldRejectCrossTenantTicketHistory() {
        when(ticketRepository.findByIdAndTenantId(10L, 2L)).thenReturn(Optional.empty());
        assertThrows(MaintenanceNotFoundException.class, () -> service.getTicketHistory(2L, 10L));
        verifyNoInteractions(checklistRepository, repairRepository, postTestRepository);
    }
}
