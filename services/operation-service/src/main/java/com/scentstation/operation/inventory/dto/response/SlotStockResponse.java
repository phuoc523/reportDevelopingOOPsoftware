package com.scentstation.operation.inventory.dto.response;

import com.scentstation.operation.inventory.enums.BottleStatus;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SlotStockResponse {
    private Long slotId;
    private Long bottleId;
    private String bottleCode;
    private Long productId;
    private BigDecimal currentQuantity;
    private BigDecimal initialQuantity;
    private BigDecimal calibratedConsumptionPerSpray;
    private BottleStatus status;
}
