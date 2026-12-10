package com.scentstation.operation.maintenance.service;

import com.scentstation.operation.maintenance.dto.request.CriticalMaintenanceAlertRequest;
import com.scentstation.operation.maintenance.dto.response.CriticalMaintenanceAlertResponse;
import com.scentstation.operation.maintenance.entity.MaintenanceTicket;
import com.scentstation.operation.maintenance.enums.MaintenancePriority;
import com.scentstation.operation.maintenance.enums.MaintenanceStatus;
import com.scentstation.operation.maintenance.exception.CriticalAlertAlreadyProcessedException;
import com.scentstation.operation.maintenance.repository.MaintenanceTicketRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class CriticalMaintenanceAlertServiceTest {

    @Mock
    private MaintenanceTicketRepository maintenanceTicketRepository;

    @InjectMocks
    private CriticalMaintenanceAlertService criticalMaintenanceAlertService;

    private CriticalMaintenanceAlertRequest request;

    @BeforeEach
    void setUp() {
        request = new CriticalMaintenanceAlertRequest();
        request.setTenantId(1L);
        request.setMachineId(10L);
        request.setSlotId(30L);
        request.setAlertId("ALERT-001");
        request.setAlertType("PUMP_FAILURE");
        request.setMessage("Pump pressure reached critical level");
        request.setOccurredAt(LocalDateTime.now());
    }

    @Test
    void shouldCreateCriticalMaintenanceTicket() {
        when(maintenanceTicketRepository.existsByTenantIdAndSourceAlertId(1L, "ALERT-001"))
                .thenReturn(false);
        when(maintenanceTicketRepository.saveAndFlush(any())).thenAnswer(invocation -> {
            MaintenanceTicket ticket = invocation.getArgument(0);
            ticket.setId(100L);
            return ticket;
        });

        CriticalMaintenanceAlertResponse response =
                criticalMaintenanceAlertService.processCriticalAlert(request);

        assertEquals(100L, response.getTicketId());
        assertEquals(MaintenancePriority.URGENT, response.getPriority());
        assertEquals(MaintenanceStatus.OPEN, response.getStatus());

        ArgumentCaptor<MaintenanceTicket> ticketCaptor = ArgumentCaptor.forClass(MaintenanceTicket.class);
        verify(maintenanceTicketRepository).saveAndFlush(ticketCaptor.capture());
        assertEquals("ALERT-001", ticketCaptor.getValue().getSourceAlertId());
    }

    @Test
    void shouldRejectDuplicateCriticalAlert() {
        when(maintenanceTicketRepository.existsByTenantIdAndSourceAlertId(1L, "ALERT-001"))
                .thenReturn(true);

        assertThrows(CriticalAlertAlreadyProcessedException.class,
                () -> criticalMaintenanceAlertService.processCriticalAlert(request));
        verify(maintenanceTicketRepository, never()).saveAndFlush(any());
    }

    @Test
    void shouldTranslateUniqueViolationToDuplicateAlertException() {
        when(maintenanceTicketRepository.existsByTenantIdAndSourceAlertId(1L, "ALERT-001"))
                .thenReturn(false);
        when(maintenanceTicketRepository.saveAndFlush(any()))
                .thenThrow(new DataIntegrityViolationException("duplicate"));

        assertThrows(CriticalAlertAlreadyProcessedException.class,
                () -> criticalMaintenanceAlertService.processCriticalAlert(request));
    }
}
