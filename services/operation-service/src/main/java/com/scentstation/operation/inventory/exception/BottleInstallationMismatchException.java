package com.scentstation.operation.inventory.exception;

public class BottleInstallationMismatchException extends RuntimeException {

    public BottleInstallationMismatchException(
            Long bottleId,
            Long machineId,
            Long slotId
    ) {
        super(
                "Bottle "
                        + bottleId
                        + " is not actively installed on machine "
                        + machineId
                        + " slot "
                        + slotId
        );
    }
}