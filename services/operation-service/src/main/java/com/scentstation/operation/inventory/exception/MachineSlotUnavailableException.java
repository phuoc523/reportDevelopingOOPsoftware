package com.scentstation.operation.inventory.exception;

public class MachineSlotUnavailableException
        extends RuntimeException {

    public MachineSlotUnavailableException(
            Long machineId,
            Long slotId
    ) {
        super(
                "Machine "
                        + machineId
                        + " slot "
                        + slotId
                        + " is unavailable"
        );
    }
}
