package com.scentstation.operation.inventory.mapper;

import com.scentstation.operation.inventory.dto.request.CreateBottleRequest;
import com.scentstation.operation.inventory.dto.response.BottleResponse;
import com.scentstation.operation.inventory.entity.Bottle;
import com.scentstation.operation.inventory.enums.BottleStatus;
import org.springframework.stereotype.Component;

@Component
public class BottleMapper {

    // Chuyển create request thành bottle entity với trạng thái ban đầu.
    public Bottle toEntity(CreateBottleRequest request) {
        return Bottle.builder()
                .tenantId(request.getTenantId())
                .productId(request.getProductId())
                .batchId(request.getBatchId())
                .bottleCode(request.getBottleCode())
                .initialQuantity(request.getInitialQuantity())
                .currentQuantity(request.getInitialQuantity())
                .status(BottleStatus.AVAILABLE)
                .build();
    }

    // Chuyển bottle entity thành response API.
    public BottleResponse toResponse(Bottle bottle) {
        return BottleResponse.builder()
                .id(bottle.getId())
                .tenantId(bottle.getTenantId())
                .productId(bottle.getProductId())
                .batchId(bottle.getBatchId())
                .bottleCode(bottle.getBottleCode())
                .initialQuantity(bottle.getInitialQuantity())
                .currentQuantity(bottle.getCurrentQuantity())
                .calibratedConsumptionPerSpray(bottle.getCalibratedConsumptionPerSpray())
                .status(bottle.getStatus())
                .createdAt(bottle.getCreatedAt())
                .updatedAt(bottle.getUpdatedAt())
                .build();
    }
}
