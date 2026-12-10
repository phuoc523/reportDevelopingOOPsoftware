package com.scentstation.operation.maintenance.mapper;

import com.scentstation.operation.maintenance.dto.request.CreateMaintenanceTicketRequest;
import com.scentstation.operation.maintenance.dto.response.MaintenanceTicketResponse;
import com.scentstation.operation.maintenance.entity.MaintenanceTicket;
import com.scentstation.operation.maintenance.enums.MaintenanceStatus;
import org.springframework.stereotype.Component;

@Component
public class MaintenanceTicketMapper {

    // Chuyển request tạo phiếu thành entity Maintenance thuộc Operation Service.
    public MaintenanceTicket toEntity(CreateMaintenanceTicketRequest request) {
        return MaintenanceTicket.builder()
                .tenantId(request.getTenantId())
                .machineId(request.getMachineId())
                .slotId(request.getSlotId())
                .title(request.getTitle())
                .description(request.getDescription())
                .category(request.getCategory())
                .priority(request.getPriority())
                .status(MaintenanceStatus.OPEN)
                .reportedByActorId(request.getReportedByActorId())
                .build();
    }

    // Chuyển Maintenance entity thành response phục vụ API và lịch sử xử lý.
    public MaintenanceTicketResponse toResponse(MaintenanceTicket ticket) {
        return MaintenanceTicketResponse.builder()
                .id(ticket.getId())
                .tenantId(ticket.getTenantId())
                .machineId(ticket.getMachineId())
                .slotId(ticket.getSlotId())
                .sourceAlertId(ticket.getSourceAlertId())
                .title(ticket.getTitle())
                .description(ticket.getDescription())
                .category(ticket.getCategory())
                .priority(ticket.getPriority())
                .status(ticket.getStatus())
                .reportedByActorId(ticket.getReportedByActorId())
                .assignedToActorId(ticket.getAssignedToActorId())
                .acknowledgedAt(ticket.getAcknowledgedAt())
                .approved(ticket.isApproved())
                .approvedByActorId(ticket.getApprovedByActorId())
                .approvedAt(ticket.getApprovedAt())
                .createdAt(ticket.getCreatedAt())
                .updatedAt(ticket.getUpdatedAt())
                .closedAt(ticket.getClosedAt())
                .build();
    }
}
