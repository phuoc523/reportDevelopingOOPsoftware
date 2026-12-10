package com.scentstation.operation.inventory.service;

import com.scentstation.operation.inventory.dto.request.AdjustInventoryRequest;
import com.scentstation.operation.inventory.dto.response.InventoryAdjustmentResponse;
import com.scentstation.operation.inventory.entity.Bottle;
import com.scentstation.operation.inventory.entity.BottleInstallation;
import com.scentstation.operation.inventory.entity.BottleMovement;
import com.scentstation.operation.inventory.enums.BottleMovementType;
import com.scentstation.operation.inventory.enums.BottleStatus;
import com.scentstation.operation.inventory.exception.BottleNotFoundException;
import com.scentstation.operation.inventory.repository.BottleInstallationRepository;
import com.scentstation.operation.inventory.repository.BottleMovementRepository;
import com.scentstation.operation.inventory.repository.BottleRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

@Service
@RequiredArgsConstructor
public class InventoryAdjustmentService {

    private final BottleRepository bottleRepository;
    private final BottleInstallationRepository installationRepository;
    private final BottleMovementRepository movementRepository;

    // Điều chỉnh tồn kho và ghi trực tiếp vào sổ cái bottle_movements (type = ADJUSTMENT).
    @Transactional
    public InventoryAdjustmentResponse adjust(AdjustInventoryRequest request) {
        Bottle bottle = getBottle(request.getTenantId(), request.getBottleId());

        BigDecimal quantityBefore = bottle.getCurrentQuantity();
        BigDecimal quantityAfter = request.getNewQuantity();

        Optional<BottleInstallation> activeInstallation =
                installationRepository.findByTenantIdAndBottleIdAndActiveTrue(
                        request.getTenantId(),
                        request.getBottleId()
                );

        bottle.setCurrentQuantity(quantityAfter);
        updateBottleStatus(bottle, activeInstallation.isPresent());
        bottleRepository.save(bottle);

        BottleMovement saved = saveMovement(request, quantityBefore, quantityAfter, activeInstallation);

        return toResponse(saved, bottle);
    }

    // Trả lịch sử điều chỉnh của bottle từ bảng bottle_movements.
    @Transactional(readOnly = true)
    public List<InventoryAdjustmentResponse> getBottleAdjustmentHistory(Long tenantId, Long bottleId) {
        getBottle(tenantId, bottleId);

        return movementRepository
                .findAllByTenantIdAndBottleIdAndMovementTypeOrderByCreatedAtDesc(
                        tenantId,
                        bottleId,
                        BottleMovementType.ADJUSTMENT
                )
                .stream()
                .map(this::toHistoryResponse)
                .toList();
    }

    private InventoryAdjustmentResponse toHistoryResponse(BottleMovement movement) {
        BigDecimal difference = movement.getQuantityAfter().subtract(movement.getQuantityBefore());

        return InventoryAdjustmentResponse.builder()
                .id(movement.getId())
                .tenantId(movement.getTenantId())
                .bottleId(movement.getBottleId())
                .quantityBefore(movement.getQuantityBefore())
                .quantityAfter(movement.getQuantityAfter())
                .difference(difference)
                .actorId(movement.getActorId())
                .reason(movement.getReason())
                .createdAt(movement.getCreatedAt())
                .build();
    }

    private Bottle getBottle(Long tenantId, Long bottleId) {
        return bottleRepository
                .findByIdAndTenantId(bottleId, tenantId)
                .orElseThrow(() -> new BottleNotFoundException(bottleId, tenantId));
    }

    private void updateBottleStatus(Bottle bottle, boolean installed) {
        if (bottle.getStatus() == BottleStatus.DAMAGED
                || bottle.getStatus() == BottleStatus.EXPIRED) {
            return;
        }
        if (bottle.getCurrentQuantity().compareTo(BigDecimal.ZERO) == 0) {
            bottle.setStatus(BottleStatus.EMPTY);
            return;
        }
        bottle.setStatus(installed ? BottleStatus.INSTALLED : BottleStatus.AVAILABLE);
    }

    private BottleMovement saveMovement(
            AdjustInventoryRequest request,
            BigDecimal quantityBefore,
            BigDecimal quantityAfter,
            Optional<BottleInstallation> activeInstallation
    ) {
        Long machineId = activeInstallation.map(BottleInstallation::getMachineId).orElse(null);
        Long slotId = activeInstallation.map(BottleInstallation::getSlotId).orElse(null);

        BottleMovement movement = BottleMovement.builder()
                .tenantId(request.getTenantId())
                .bottleId(request.getBottleId())
                .movementType(BottleMovementType.ADJUSTMENT)
                .machineId(machineId)
                .slotId(slotId)
                .quantityBefore(quantityBefore)
                .quantityAfter(quantityAfter)
                .actorId(request.getActorId())
                .reason(request.getReason())
                .build();

        return movementRepository.save(movement);
    }

    private InventoryAdjustmentResponse toResponse(BottleMovement movement, Bottle bottle) {
        BigDecimal difference = movement.getQuantityAfter().subtract(movement.getQuantityBefore());

        return InventoryAdjustmentResponse.builder()
                .id(movement.getId())
                .tenantId(movement.getTenantId())
                .bottleId(movement.getBottleId())
                .quantityBefore(movement.getQuantityBefore())
                .quantityAfter(movement.getQuantityAfter())
                .difference(difference)
                .actorId(movement.getActorId())
                .reason(movement.getReason())
                .bottleStatus(bottle.getStatus())
                .createdAt(movement.getCreatedAt())
                .build();
    }
}
