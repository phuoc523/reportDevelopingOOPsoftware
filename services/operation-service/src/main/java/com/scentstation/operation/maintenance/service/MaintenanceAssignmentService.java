package com.scentstation.operation.maintenance.service;

import com.scentstation.operation.maintenance.dto.request.AssignMaintenanceRequest;
import com.scentstation.operation.maintenance.dto.response.MaintenanceAssignmentResponse;
import com.scentstation.operation.maintenance.entity.MaintenanceTicket;
import com.scentstation.operation.maintenance.enums.MaintenanceAssignmentEventType;
import com.scentstation.operation.maintenance.enums.MaintenanceStatus;
import com.scentstation.operation.maintenance.exception.InvalidMaintenanceTicketException;
import com.scentstation.operation.maintenance.exception.MaintenanceNotFoundException;
import com.scentstation.operation.maintenance.repository.MaintenanceTicketRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

@Service
@RequiredArgsConstructor
public class MaintenanceAssignmentService {

    private final MaintenanceTicketRepository maintenanceTicketRepository;

    // Phân công hoặc phân công lại technician cho maintenance ticket.
    @Transactional
    public MaintenanceAssignmentResponse assignTechnician(Long ticketId, AssignMaintenanceRequest request) {
        MaintenanceTicket ticket = findTicketForTenant(request.getTenantId(), ticketId);
        validateTicketCanBeAssigned(ticket);

        Long previousTechnician = ticket.getAssignedToActorId();
        if (request.getTechnicianActorId().equals(previousTechnician)) {
            throw new InvalidMaintenanceTicketException("Technician is already assigned to this ticket");
        }

        MaintenanceAssignmentEventType eventType = previousTechnician == null
                ? MaintenanceAssignmentEventType.ASSIGNED
                : MaintenanceAssignmentEventType.REASSIGNED;

        ticket.setAssignedToActorId(request.getTechnicianActorId());
        ticket.setAcknowledgedAt(null);
        ticket.setStatus(MaintenanceStatus.ASSIGNED);
        maintenanceTicketRepository.save(ticket);

        return MaintenanceAssignmentResponse.builder()
                .ticketId(ticket.getId())
                .tenantId(ticket.getTenantId())
                .previousTechnicianActorId(previousTechnician)
                .technicianActorId(request.getTechnicianActorId())
                .performedByActorId(request.getAssignedByActorId())
                .eventType(eventType)
                .ticketStatus(ticket.getStatus())
                .eventTime(LocalDateTime.now())
                .build();
    }

    // Ghi nhận technician xác nhận nhận ticket và bắt đầu xử lý.
    @Transactional
    public MaintenanceAssignmentResponse acknowledgeAssignment(
            Long tenantId,
            Long ticketId,
            Long technicianActorId
    ) {
        MaintenanceTicket ticket = findTicketForTenant(tenantId, ticketId);
        validateTechnicianCanAcknowledge(ticket, technicianActorId);

        LocalDateTime now = LocalDateTime.now();
        ticket.setStatus(MaintenanceStatus.IN_PROGRESS);
        ticket.setAcknowledgedAt(now);
        maintenanceTicketRepository.save(ticket);

        return MaintenanceAssignmentResponse.builder()
                .ticketId(ticket.getId())
                .tenantId(ticket.getTenantId())
                .previousTechnicianActorId(ticket.getAssignedToActorId())
                .technicianActorId(technicianActorId)
                .performedByActorId(technicianActorId)
                .eventType(MaintenanceAssignmentEventType.ACKNOWLEDGED)
                .ticketStatus(ticket.getStatus())
                .eventTime(now)
                .build();
    }

    private MaintenanceTicket findTicketForTenant(Long tenantId, Long ticketId) {
        return maintenanceTicketRepository
                .findByIdAndTenantId(ticketId, tenantId)
                .orElseThrow(() -> new MaintenanceNotFoundException(ticketId));
    }

    private void validateTicketCanBeAssigned(MaintenanceTicket ticket) {
        if (ticket.getStatus() == MaintenanceStatus.COMPLETED
                || ticket.getStatus() == MaintenanceStatus.CANCELLED) {
            throw new InvalidMaintenanceTicketException("Completed or cancelled ticket cannot be assigned");
        }
    }

    private void validateTechnicianCanAcknowledge(MaintenanceTicket ticket, Long technicianActorId) {
        if (ticket.getAssignedToActorId() == null
                || !ticket.getAssignedToActorId().equals(technicianActorId)) {
            throw new InvalidMaintenanceTicketException("Technician is not assigned to this ticket");
        }
        if (ticket.getStatus() != MaintenanceStatus.ASSIGNED) {
            throw new InvalidMaintenanceTicketException("Ticket is not waiting for technician acknowledgement");
        }
    }
}
