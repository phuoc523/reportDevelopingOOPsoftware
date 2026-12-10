package com.scentstation.operation.maintenance.dto.request;

import com.scentstation.operation.maintenance.enums.MaintenancePriority;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class CreateMaintenanceTicketRequest {

    @NotNull
    @Positive
    private Long tenantId;

    @NotNull
    @Positive
    private Long machineId;

    @Positive
    private Long slotId;

    @NotBlank
    private String title;

    @NotBlank
    private String description;

    @NotBlank
    private String category;

    @NotNull
    private MaintenancePriority priority;

    @NotNull
    @Positive
    private Long reportedByActorId;
}
