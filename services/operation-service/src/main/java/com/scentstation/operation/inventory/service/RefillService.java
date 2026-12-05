package com.scentstation.operation.inventory.service;

import com.scentstation.operation.inventory.entity.InventoryAuditEvent;
import com.scentstation.operation.inventory.enums.InventoryAuditAction;
import com.scentstation.operation.inventory.service.InventoryAuditService;
import com.scentstation.operation.inventory.entity.Bottle;
import com.scentstation.operation.inventory.enums.BottleStatus;
import com.scentstation.operation.inventory.exception.BottleNotFoundException;
import com.scentstation.operation.inventory.repository.BottleRepository;
import com.scentstation.operation.inventory.repository.BottleInstallationRepository;
import com.scentstation.operation.inventory.entity.BottleInstallation;
import com.scentstation.operation.inventory.entity.BottleMovement;
import com.scentstation.operation.inventory.enums.BottleMovementType;
import com.scentstation.operation.inventory.repository.BottleMovementRepository;
import com.scentstation.operation.inventory.dto.request.RefillBottleRequest;
import com.scentstation.operation.inventory.dto.response.RefillBottleResponse;
import com.scentstation.operation.inventory.event.InventoryRestockedEvent;
import com.scentstation.operation.inventory.exception.BottleNotRefillableException;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

@Service
@RequiredArgsConstructor
public class RefillService {

    private static final BigDecimal DEFAULT_DOSE_ML = new BigDecimal("0.120");
    private static final long LOW_STOCK_SPRAY_THRESHOLD = 5L;

    private final BottleRepository bottleRepository;
    private final BottleInstallationRepository bottleInstallationRepository;
    private final BottleMovementRepository bottleMovementRepository;
    private final InventoryAuditService auditService;
    private final ApplicationEventPublisher events;

    // Nạp thêm dung lượng cho chai, cập nhật trạng thái và ghi lịch sử biến động.
    @Transactional
    public RefillBottleResponse refillBottle(
            RefillBottleRequest request
    ) {
        Bottle bottle = bottleRepository
                .findByIdAndTenantId(
                        request.getBottleId(),
                        request.getTenantId()
                )
                .orElseThrow(() ->
                        new BottleNotFoundException(
                                request.getBottleId(),
                                request.getTenantId()
                        )
                );

        validateRefillable(bottle);

        BigDecimal quantityBefore =
                bottle.getCurrentQuantity();

        BigDecimal quantityAfter =
                quantityBefore.add(
                        request.getRefillQuantity()
                );

        Optional<BottleInstallation> activeInstallation =
                bottleInstallationRepository
                        .findByTenantIdAndBottleIdAndActiveTrue(
                                request.getTenantId(),
                                request.getBottleId()
                        );

        if (activeInstallation.isPresent()) {
            deductFromWarehouseStock(request, bottle, activeInstallation.get());
        }

        bottle.setCurrentQuantity(quantityAfter);

        updateStatusAfterRefill(
                bottle,
                activeInstallation.isPresent()
        );

        bottleRepository.save(bottle);

        saveMovement(
                request,
                bottle,
                quantityBefore,
                quantityAfter,
                activeInstallation.orElse(null)
        );

        auditService.record(
                InventoryAuditEvent.builder()
                        .tenantId(request.getTenantId())
                        .actorId(request.getActorId())
                        .action(InventoryAuditAction.BOTTLE_REFILLED)
                        .entityType("BOTTLE")
                        .entityId(bottle.getId())
                        .machineId(activeInstallation
                                .map(BottleInstallation::getMachineId)
                                .orElse(null))
                        .slotId(activeInstallation
                                .map(BottleInstallation::getSlotId)
                                .orElse(null))
                        .beforeValue(quantityBefore.toPlainString())
                        .afterValue(quantityAfter.toPlainString())
                        .reason(request.getReason())
                        .build()
        );

        if (events != null && activeInstallation.isPresent()) {
            BigDecimal dose = bottle.getCalibratedConsumptionPerSpray();
            if (dose == null || dose.compareTo(BigDecimal.ZERO) <= 0) {
                dose = DEFAULT_DOSE_ML;
            }
            long remainingSprays = quantityAfter.divide(dose, 0, RoundingMode.DOWN).longValue();
            if (remainingSprays > LOW_STOCK_SPRAY_THRESHOLD) {
                BottleInstallation installation = activeInstallation.get();
                events.publishEvent(new InventoryRestockedEvent(
                        request.getTenantId(),
                        installation.getMachineId(),
                        installation.getSlotId(),
                        bottle.getId(),
                        quantityAfter,
                        remainingSprays,
                        "REFILL"
                ));
            }
        }

        return RefillBottleResponse.builder()
                .bottleId(bottle.getId())
                .tenantId(bottle.getTenantId())
                .quantityBefore(quantityBefore)
                .refillQuantity(request.getRefillQuantity())
                .quantityAfter(quantityAfter)
                .status(bottle.getStatus())
                .actorId(request.getActorId())
                .reason(request.getReason())
                .refilledAt(LocalDateTime.now())
                .build();
    }

    // Chặn thao tác nạp lại với chai hỏng hoặc hết hạn.
    private void validateRefillable(
            Bottle bottle
    ) {
        if (bottle.getStatus() == BottleStatus.DAMAGED
                || bottle.getStatus() == BottleStatus.EXPIRED) {

            throw new BottleNotRefillableException(
                    bottle.getId(),
                    bottle.getStatus().name()
            );
        }
    }

    // Khôi phục trạng thái chai dựa trên việc chai có đang được lắp hay không.
    private void updateStatusAfterRefill(
            Bottle bottle,
            boolean installed
    ) {
        if (installed) {
            bottle.setStatus(BottleStatus.INSTALLED);
        } else {
            bottle.setStatus(BottleStatus.AVAILABLE);
        }
    }

    // Ghi nhận biến động tồn kho loại REFILL để phục vụ truy vết.
    private void saveMovement(
            RefillBottleRequest request,
            Bottle bottle,
            BigDecimal quantityBefore,
            BigDecimal quantityAfter,
            BottleInstallation installation
    ) {
        BottleMovement movement =
                BottleMovement.builder()
                        .tenantId(request.getTenantId())
                        .bottleId(bottle.getId())
                        .machineId(installation != null ? installation.getMachineId() : null)
                        .slotId(installation != null ? installation.getSlotId() : null)
                        .movementType(BottleMovementType.REFILL)
                        .quantityBefore(quantityBefore)
                        .quantityAfter(quantityAfter)
                        .actorId(request.getActorId())
                        .reason(request.getReason())
                        .build();

        bottleMovementRepository.save(movement);
    }

    // Trừ hao dung tích tương ứng từ các chai sẵn sàng (AVAILABLE) cùng sản phẩm trong kho (FIFO) và ghi biến động xuất kho.
    private void deductFromWarehouseStock(
            RefillBottleRequest request,
            Bottle targetBottle,
            BottleInstallation installation
    ) {
        BigDecimal needed = request.getRefillQuantity();
        List<Bottle> sourceBottles = bottleRepository
                .findAllByTenantIdAndProductId(request.getTenantId(), targetBottle.getProductId())
                .stream()
                .filter(candidate -> !candidate.getId().equals(targetBottle.getId()))
                .filter(candidate -> candidate.getStatus() == BottleStatus.AVAILABLE)
                .filter(candidate -> candidate.getCurrentQuantity() != null
                        && candidate.getCurrentQuantity().compareTo(BigDecimal.ZERO) > 0)
                .sorted(Comparator.comparing(Bottle::getId))
                .toList();

        BigDecimal availableInWarehouse = sourceBottles.stream()
                .map(Bottle::getCurrentQuantity)
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        if (availableInWarehouse.compareTo(needed) < 0) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Tồn kho sẵn sàng không đủ để xuất nạp cho chai " + targetBottle.getBottleCode()
                            + " (kho hiện có " + availableInWarehouse.stripTrailingZeros().toPlainString()
                            + " ml, cần " + needed.stripTrailingZeros().toPlainString()
                            + " ml). Vui lòng nhập thêm lô hàng trước."
            );
        }

        BigDecimal remaining = needed;
        for (Bottle source : sourceBottles) {
            if (remaining.compareTo(BigDecimal.ZERO) <= 0) {
                break;
            }
            BigDecimal before = source.getCurrentQuantity();
            BigDecimal take = before.min(remaining);
            BigDecimal after = before.subtract(take);

            source.setCurrentQuantity(after);
            if (after.compareTo(BigDecimal.ZERO) <= 0) {
                source.setStatus(BottleStatus.EMPTY);
            }
            bottleRepository.save(source);

            String baseReason = "Xuất kho nạp cho chai " + targetBottle.getBottleCode()
                    + " (-" + take.stripTrailingZeros().toPlainString() + " ml)";
            String fullReason = request.getReason() != null && !request.getReason().isBlank()
                    ? baseReason + ": " + request.getReason().trim()
                    : baseReason;

            bottleMovementRepository.save(
                    BottleMovement.builder()
                            .tenantId(request.getTenantId())
                            .bottleId(source.getId())
                            .machineId(installation.getMachineId())
                            .slotId(installation.getSlotId())
                            .movementType(BottleMovementType.REMOVE)
                            .quantityBefore(before)
                            .quantityAfter(after)
                            .actorId(request.getActorId())
                            .reason(fullReason)
                            .build()
            );

            remaining = remaining.subtract(take);
        }
    }
}
