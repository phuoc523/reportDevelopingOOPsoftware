package com.scentstation.operation.maintenance.dto.request;

import com.scentstation.operation.maintenance.enums.MaintenancePriority;
import jakarta.validation.constraints.NotBlank;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class UpdateMaintenanceTicketRequest {

    @NotBlank
    private String title;

    @NotBlank
    private String description;

    @NotBlank
    private String category;

    private MaintenancePriority priority;
}
