package com.scentstation.controller;

import com.scentstation.dto.request.MachineRequests.UpdateSlotEnabledRequest;
import com.scentstation.dto.response.MachineResponses.MachineAvailabilityResponse;
import com.scentstation.dto.response.MachineResponses.SlotResponse;
import com.scentstation.dto.response.OrderMachineSlotResponse;
import com.scentstation.entity.Machine;
import com.scentstation.exception.InvalidOperationException;
import com.scentstation.service.AvailabilityService;
import com.scentstation.service.InternalServiceKeyVerifier;
import com.scentstation.service.MachineService;
import com.scentstation.service.SlotService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/internal/machines")
public class InternalOrderMachineController {
    private final MachineService machines;
    private final AvailabilityService availability;
    private final InternalServiceKeyVerifier keys;
    private SlotService slots;

    public InternalOrderMachineController(MachineService machines, AvailabilityService availability,
                                          InternalServiceKeyVerifier keys) {
        this.machines = machines;
        this.availability = availability;
        this.keys = keys;
    }

    @Autowired(required = false)
    public void setSlots(SlotService slots) {
        this.slots = slots;
    }

    @GetMapping("/{machineId}/slots/{slotId}")
    public OrderMachineSlotResponse get(@PathVariable Long machineId, @PathVariable Long slotId,
                                        @RequestParam String tenantId,
                                        @RequestHeader(value = "X-Internal-Service-Key", required = false) String key) {
        keys.verify(key);
        Machine machine = machines.requireMachine(machineId);
        if (!machine.getTenantId().equals(tenantId)) {
            throw new InvalidOperationException("Machine does not belong to the authenticated tenant");
        }
        MachineAvailabilityResponse state = availability.getAvailability(machineId);
        SlotResponse slot = state.getSlots().stream().filter(value -> value.getId().equals(slotId))
                .findFirst().orElseThrow(() -> new com.scentstation.exception.ResourceNotFoundException(
                        "Slot not found on machine: " + slotId));
        return new OrderMachineSlotResponse(machineId, machine.getTenantId(), slotId, slot.getProductId(),
                state.isMachineAvailable(), slot.isAvailable(),
                state.isMachineAvailable() ? slot.getAvailabilityReason() : state.getReason());
    }

    @PatchMapping("/{machineId}/slots/{slotId}/enabled")
    public SlotResponse setSlotEnabled(
            @PathVariable Long machineId,
            @PathVariable Long slotId,
            @RequestBody UpdateSlotEnabledRequest request,
            @RequestHeader(value = "X-Internal-Service-Key", required = false) String key) {
        keys.verify(key);
        if (slots == null) {
            throw new InvalidOperationException("SlotService is not configured");
        }
        return slots.setEnabled(machineId, slotId, request, "operation-service");
    }
}
