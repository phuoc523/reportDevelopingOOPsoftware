package com.scentstation.operation.maintenance.service;

import com.scentstation.operation.maintenance.dto.request.CriticalMaintenanceAlertRequest;
import com.scentstation.operation.maintenance.dto.response.CriticalMaintenanceAlertResponse;
import com.scentstation.operation.maintenance.entity.MaintenanceTicket;
import com.scentstation.operation.maintenance.enums.MaintenancePriority;
import com.scentstation.operation.maintenance.enums.MaintenanceStatus;
import com.scentstation.operation.maintenance.exception.CriticalAlertAlreadyProcessedException;
import com.scentstation.operation.maintenance.repository.MaintenanceTicketRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class CriticalMaintenanceAlertService {

    private final MaintenanceTicketRepository maintenanceTicketRepository;

    // Tạo maintenance ticket tự động từ critical alert theo cơ chế idempotent trên cột source_alert_id.
    @Transactional
    public CriticalMaintenanceAlertResponse processCriticalAlert(CriticalMaintenanceAlertRequest request) {
        if (maintenanceTicketRepository.existsByTenantIdAndSourceAlertId(
                request.getTenantId(), request.getAlertId())) {
            throw new CriticalAlertAlreadyProcessedException(request.getAlertId());
        }

        MaintenanceTicket ticket = MaintenanceTicket.builder()
                .tenantId(request.getTenantId())
                .machineId(request.getMachineId())
                .slotId(request.getSlotId())
                .sourceAlertId(request.getAlertId())
                .title("Critical alert: " + request.getAlertType())
                .description(request.getMessage())
                .category(request.getAlertType())
                .priority(MaintenancePriority.URGENT)
                .status(MaintenanceStatus.OPEN)
                .reportedByActorId(0L)
                .build();

        MaintenanceTicket savedTicket;
        try {
            savedTicket = maintenanceTicketRepository.saveAndFlush(ticket);
        } catch (DataIntegrityViolationException exception) {
            throw new CriticalAlertAlreadyProcessedException(request.getAlertId());
        }

        return CriticalMaintenanceAlertResponse.builder()
                .alertId(request.getAlertId())
                .ticketId(savedTicket.getId())
                .tenantId(savedTicket.getTenantId())
                .machineId(savedTicket.getMachineId())
                .priority(savedTicket.getPriority())
                .status(savedTicket.getStatus())
                .build();
    }
}
