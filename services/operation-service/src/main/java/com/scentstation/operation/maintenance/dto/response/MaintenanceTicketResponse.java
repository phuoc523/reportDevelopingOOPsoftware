package com.scentstation.operation.maintenance.dto.response;

import com.scentstation.operation.maintenance.enums.MaintenancePriority;
import com.scentstation.operation.maintenance.enums.MaintenanceStatus;
import lombok.Builder;
import lombok.Getter;

import java.time.LocalDateTime;

@Getter
@Builder
public class MaintenanceTicketResponse {

    private Long id;
    private Long tenantId;
    private Long machineId;
    private Long slotId;
    private String sourceAlertId;
    private String title;
    private String description;
    private String category;
    private MaintenancePriority priority;
    private MaintenanceStatus status;
    private Long reportedByActorId;
    private Long assignedToActorId;
    private LocalDateTime acknowledgedAt;
    private boolean approved;
    private Long approvedByActorId;
    private LocalDateTime approvedAt;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
    private LocalDateTime closedAt;
}
