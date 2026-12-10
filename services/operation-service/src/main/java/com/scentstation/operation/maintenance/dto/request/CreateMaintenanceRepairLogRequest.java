package com.scentstation.operation.maintenance.dto.request;

import com.scentstation.operation.maintenance.enums.MaintenanceRepairResult;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class CreateMaintenanceRepairLogRequest {

    @NotNull
    @Positive
    private Long tenantId;

    @NotNull
    @Positive
    private Long diagnosedByActorId;

    @NotBlank
    private String diagnosticResult;

    @NotBlank
    private String correctiveAction;

    private String replacedPart;

    @NotNull
    private MaintenanceRepairResult repairResult;
}
