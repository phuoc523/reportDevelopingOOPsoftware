package com.scentstation.operation.inventory.event;

import java.math.BigDecimal;

public record InventoryRestockedEvent(
        Long tenantId,
        Long machineId,
        Long slotId,
        Long bottleId,
        BigDecimal currentQuantity,
        long estimatedRemainingSprays,
        String action
) {
}
