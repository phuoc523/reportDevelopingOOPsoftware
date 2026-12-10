package com.scentstation.operation.inventory.integration;

import com.scentstation.operation.inventory.dto.response.MachineSlotInfo;

public interface MachineSlotClient {

    // Lấy snapshot slot từ boundary do machine-service sở hữu.
    MachineSlotInfo getSlot(
            Long tenantId,
            Long machineId,
            Long slotId
    );

    // Tạm tắt hoặc bật lại đầu phun trên machine-service.
    default void setSlotEnabled(Long machineId, Long slotId, boolean enabled) {
    }
}
