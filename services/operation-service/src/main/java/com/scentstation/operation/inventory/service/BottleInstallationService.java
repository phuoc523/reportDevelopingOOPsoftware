package com.scentstation.operation.inventory.service;

import com.scentstation.operation.inventory.entity.InventoryAuditEvent;
import com.scentstation.operation.inventory.enums.InventoryAuditAction;
import com.scentstation.operation.inventory.service.InventoryAuditService;
import com.scentstation.operation.inventory.entity.Bottle;
import com.scentstation.operation.inventory.enums.BottleStatus;
import com.scentstation.operation.inventory.exception.BottleNotFoundException;
import com.scentstation.operation.inventory.repository.BottleRepository;
import com.scentstation.operation.inventory.dto.request.InstallBottleRequest;
import com.scentstation.operation.inventory.dto.response.BottleInstallationResponse;
import com.scentstation.operation.inventory.dto.response.SlotStockResponse;
import com.scentstation.operation.inventory.entity.BottleInstallation;
import com.scentstation.operation.inventory.exception.BottleAlreadyInstalledException;
import com.scentstation.operation.inventory.exception.BottleNotInstallableException;
import com.scentstation.operation.inventory.exception.SlotAlreadyOccupiedException;
import com.scentstation.operation.inventory.mapper.BottleInstallationMapper;
import com.scentstation.operation.inventory.repository.BottleInstallationRepository;
import com.scentstation.operation.inventory.integration.MachineSlotClient;
import com.scentstation.operation.inventory.dto.response.MachineSlotInfo;
import com.scentstation.operation.inventory.exception.MachineSlotProductMismatchException;
import com.scentstation.operation.inventory.exception.MachineSlotUnavailableException;
import com.scentstation.operation.inventory.entity.BottleMovement;
import com.scentstation.operation.inventory.enums.BottleMovementType;
import com.scentstation.operation.inventory.repository.BottleMovementRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.scentstation.operation.inventory.dto.request.RemoveBottleRequest;
import com.scentstation.operation.inventory.exception.ActiveInstallationNotFoundException;
import com.scentstation.operation.inventory.dto.request.ReplaceBottleRequest;
import com.scentstation.operation.inventory.event.InventoryRestockedEvent;
import org.springframework.context.ApplicationEventPublisher;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;
@Service
@RequiredArgsConstructor
public class BottleInstallationService {

    private static final BigDecimal DEFAULT_CALIBRATION_ML = new BigDecimal("0.120");
    private static final long LOW_STOCK_SPRAY_THRESHOLD = 5L;

    private final BottleRepository bottleRepository;
    private final BottleInstallationRepository bottleInstallationRepository;
    private final BottleMovementRepository bottleMovementRepository;
    private final BottleInstallationMapper bottleInstallationMapper;
    private final MachineSlotClient machineSlotClient;
    private final InventoryAuditService auditService;
    private final ApplicationEventPublisher events;

    @Transactional(readOnly = true)
    public List<BottleInstallationResponse> getActiveInstallations(Long tenantId, Long machineId) {
        List<BottleInstallation> items = machineId != null
                ? bottleInstallationRepository.findAllByTenantIdAndMachineIdAndActiveTrue(tenantId, machineId)
                : bottleInstallationRepository.findAllByTenantIdAndActiveTrue(tenantId);
        return items.stream().map(bottleInstallationMapper::toResponse).toList();
    }

    @Transactional(readOnly = true)
    public List<SlotStockResponse> getActiveSlotStock(Long tenantId, Long machineId) {
        List<BottleInstallation> installations =
                bottleInstallationRepository.findAllByTenantIdAndMachineIdAndActiveTrue(tenantId, machineId);
        if (installations.isEmpty()) {
            return List.of();
        }
        List<Long> bottleIds = installations.stream()
                .map(BottleInstallation::getBottleId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        Map<Long, Bottle> bottleById = bottleRepository.findAllById(bottleIds).stream()
                .collect(Collectors.toMap(Bottle::getId, Function.identity(), (a, b) -> a));

        return installations.stream()
                .map(inst -> {
                    Bottle bottle = bottleById.get(inst.getBottleId());
                    if (bottle == null) return null;
                    return SlotStockResponse.builder()
                            .slotId(inst.getSlotId())
                            .bottleId(bottle.getId())
                            .bottleCode(bottle.getBottleCode())
                            .productId(bottle.getProductId())
                            .currentQuantity(bottle.getCurrentQuantity())
                            .initialQuantity(bottle.getInitialQuantity())
                            .calibratedConsumptionPerSpray(bottle.getCalibratedConsumptionPerSpray())
                            .status(bottle.getStatus())
                            .build();
                })
                .filter(Objects::nonNull)
                .toList();
    }

    // Lắp chai vào slot trống, đổi trạng thái chai và ghi lịch sử INSTALL.
    @Transactional
    public BottleInstallationResponse installBottle(
            InstallBottleRequest request
    ) {
        Bottle bottle = getBottle(
                request.getTenantId(),
                request.getBottleId()
        );

        validateBottleStatus(bottle);

        validateBottleNotAlreadyInstalled(
                request.getTenantId(),
                request.getBottleId()
        );

        validateSlotAvailable(
                request.getTenantId(),
                request.getMachineId(),
                request.getSlotId()
        );

        validateMachineSlot(
                bottle,
                request.getTenantId(),
                request.getMachineId(),
                request.getSlotId()
        );

        BottleInstallation installation =
                bottleInstallationMapper.toEntity(request);

        BottleInstallation savedInstallation =
                bottleInstallationRepository.save(installation);

        bottle.setStatus(BottleStatus.INSTALLED);
        if (bottle.getCalibratedConsumptionPerSpray() == null
                || bottle.getCalibratedConsumptionPerSpray().compareTo(BigDecimal.ZERO) <= 0) {
            bottle.setCalibratedConsumptionPerSpray(DEFAULT_CALIBRATION_ML);
        }
        bottleRepository.save(bottle);

        saveMovement(
                request,
                bottle
        );

        recordAudit(
                request.getTenantId(),
                request.getActorId(),
                InventoryAuditAction.BOTTLE_INSTALLED,
                bottle.getId(),
                request.getMachineId(),
                request.getSlotId(),
                null
        );

        publishRestockedIfSafe(request.getTenantId(), request.getMachineId(), request.getSlotId(), bottle, "INSTALL");

        return bottleInstallationMapper.toResponse(
                savedInstallation
        );
    }

    // Tháo chai khỏi máy, đóng bản ghi lắp đặt và ghi lịch sử REMOVE.
    @Transactional
    public BottleInstallationResponse removeBottle(
            RemoveBottleRequest request
    ) {
        Bottle bottle = getBottle(
                request.getTenantId(),
                request.getBottleId()
        );

        BottleInstallation installation =
                bottleInstallationRepository
                        .findByTenantIdAndBottleIdAndActiveTrue(
                                request.getTenantId(),
                                request.getBottleId()
                        )
                        .orElseThrow(() ->
                                new ActiveInstallationNotFoundException(
                                        request.getBottleId(),
                                        request.getTenantId()
                                )
                        );

        installation.setActive(null);
        installation.setRemovedBy(request.getActorId());
        installation.setRemovedAt(LocalDateTime.now());
        installation.setQuantityAfterRemoval(request.getMeasuredQuantityAfter());

        BottleInstallation savedInstallation =
                bottleInstallationRepository.save(installation);

        updateBottleStatusAfterRemoval(bottle);

        bottleRepository.save(bottle);

        saveRemoveMovement(
                request,
                bottle,
                installation
        );

        recordAudit(
                request.getTenantId(),
                request.getActorId(),
                InventoryAuditAction.BOTTLE_REMOVED,
                bottle.getId(),
                installation.getMachineId(),
                installation.getSlotId(),
                request.getReason()
        );

        return bottleInstallationMapper.toResponse(
                savedInstallation
        );
    }

    // Thay chai tại cùng machine/slot và ghi lịch sử cho cả hai chai.
    @Transactional
    public BottleInstallationResponse replaceBottle(
            ReplaceBottleRequest request
    ) {
        Bottle oldBottle = getBottle(
                request.getTenantId(),
                request.getOldBottleId()
        );

        BottleInstallation oldInstallation =
                bottleInstallationRepository
                        .findByTenantIdAndBottleIdAndActiveTrue(
                                request.getTenantId(),
                                request.getOldBottleId()
                        )
                        .orElseThrow(() ->
                                new ActiveInstallationNotFoundException(
                                        request.getOldBottleId(),
                                        request.getTenantId()
                                )
                        );

        Bottle newBottle = getBottle(
                request.getTenantId(),
                request.getNewBottleId()
        );

        validateBottleStatus(newBottle);

        validateBottleNotAlreadyInstalled(
                request.getTenantId(),
                request.getNewBottleId()
        );

        validateMachineSlot(
                newBottle,
                request.getTenantId(),
                oldInstallation.getMachineId(),
                oldInstallation.getSlotId()
        );

        oldInstallation.setActive(null);
        oldInstallation.setRemovedBy(request.getActorId());
        oldInstallation.setRemovedAt(LocalDateTime.now());
        oldInstallation.setQuantityAfterRemoval(
                request.getOldBottleMeasuredQuantityAfter()
        );

        bottleInstallationRepository.saveAndFlush(oldInstallation);

        updateBottleStatusAfterRemoval(oldBottle);
        bottleRepository.save(oldBottle);

        BottleInstallation newInstallation =
                BottleInstallation.builder()
                        .tenantId(request.getTenantId())
                        .bottleId(newBottle.getId())
                        .machineId(oldInstallation.getMachineId())
                        .slotId(oldInstallation.getSlotId())
                        .installedBy(request.getActorId())
                        .quantityBeforeInstallation(
                                request.getNewBottleMeasuredQuantityBefore()
                        )
                        .active(true)
                        .build();

        BottleInstallation savedNewInstallation =
                bottleInstallationRepository.save(newInstallation);

        newBottle.setStatus(BottleStatus.INSTALLED);
        if (newBottle.getCalibratedConsumptionPerSpray() == null
                || newBottle.getCalibratedConsumptionPerSpray().compareTo(BigDecimal.ZERO) <= 0) {
            newBottle.setCalibratedConsumptionPerSpray(DEFAULT_CALIBRATION_ML);
        }
        bottleRepository.save(newBottle);
        publishRestockedIfSafe(request.getTenantId(), oldInstallation.getMachineId(),
                oldInstallation.getSlotId(), newBottle, "REPLACE");

        saveReplaceMovement(
                request,
                oldBottle,
                newBottle,
                oldInstallation
        );

        recordAudit(
                request.getTenantId(),
                request.getActorId(),
                InventoryAuditAction.BOTTLE_REPLACED,
                oldBottle.getId(),
                oldInstallation.getMachineId(),
                oldInstallation.getSlotId(),
                request.getReason()
        );
        recordAudit(
                request.getTenantId(),
                request.getActorId(),
                InventoryAuditAction.BOTTLE_REPLACED,
                newBottle.getId(),
                oldInstallation.getMachineId(),
                oldInstallation.getSlotId(),
                request.getReason()
        );

        return bottleInstallationMapper.toResponse(
                savedNewInstallation
        );
    }

    // Đóng cảnh báo LOW_STOCK tự động bên machine-service nếu chai mới lắp đạt mức dung lượng an toàn.
    private void publishRestockedIfSafe(Long tenantId, Long machineId, Long slotId, Bottle bottle, String action) {
        if (events == null || bottle.getCurrentQuantity() == null) {
            return;
        }
        BigDecimal dose = bottle.getCalibratedConsumptionPerSpray();
        if (dose == null || dose.compareTo(BigDecimal.ZERO) <= 0) {
            dose = DEFAULT_CALIBRATION_ML;
        }
        long remainingSprays = bottle.getCurrentQuantity().divide(dose, 0, RoundingMode.DOWN).longValue();
        if (remainingSprays > LOW_STOCK_SPRAY_THRESHOLD) {
            events.publishEvent(new InventoryRestockedEvent(
                    tenantId, machineId, slotId, bottle.getId(), bottle.getCurrentQuantity(), remainingSprays, action
            ));
        }
    }

    // Lấy chai thuộc tenant hoặc báo lỗi nếu không tồn tại.
    private Bottle getBottle(
            Long tenantId,
            Long bottleId
    ) {
        return bottleRepository
                .findByIdAndTenantId(
                        bottleId,
                        tenantId
                )
                .orElseThrow(() ->
                        new BottleNotFoundException(
                                bottleId,
                                tenantId
                        )
                );
    }

    // Chỉ cho phép lắp chai đang ở trạng thái AVAILABLE.
    private void validateBottleStatus(
            Bottle bottle
    ) {
        if (bottle.getStatus() != BottleStatus.AVAILABLE) {
            throw new BottleNotInstallableException(
                    bottle.getId(),
                    bottle.getStatus().name()
            );
        }
    }

    // Bảo đảm chai chưa có bản ghi lắp đặt đang hoạt động.
    private void validateBottleNotAlreadyInstalled(
            Long tenantId,
            Long bottleId
    ) {
        boolean alreadyInstalled =
                bottleInstallationRepository
                        .existsByTenantIdAndBottleIdAndActiveTrue(
                                tenantId,
                                bottleId
                        );

        if (alreadyInstalled) {
            throw new BottleAlreadyInstalledException(
                    bottleId
            );
        }
    }

    // Bảo đảm slot mục tiêu chưa bị một chai khác chiếm dụng.
    private void validateSlotAvailable(
            Long tenantId,
            Long machineId,
            Long slotId
    ) {
        boolean occupied =
                bottleInstallationRepository
                        .existsByTenantIdAndMachineIdAndSlotIdAndActiveTrue(
                                tenantId,
                                machineId,
                                slotId
                        );

        if (occupied) {
            throw new SlotAlreadyOccupiedException(
                    machineId,
                    slotId
            );
        }
    }

    // Kiểm tra slot khả dụng và tương thích product trước khi thay đổi installation.
    private void validateMachineSlot(
            Bottle bottle,
            Long tenantId,
            Long machineId,
            Long slotId
    ) {
        MachineSlotInfo slot = machineSlotClient.getSlot(
                tenantId,
                machineId,
                slotId
        );

        validateSlotIdentity(slot, tenantId, machineId, slotId);

        if (!slot.isActive() || slot.isMaintenanceMode()) {
            throw new MachineSlotUnavailableException(
                    machineId,
                    slotId
            );
        }

        if (slot.getProductId() != null
                && !slot.getProductId().equals(bottle.getProductId())) {
            throw new MachineSlotProductMismatchException(
                    machineId,
                    slotId,
                    bottle.getProductId(),
                    slot.getProductId()
            );
        }
    }

    // Từ chối snapshot Machine không khớp tenant, machine hoặc slot đã yêu cầu.
    private void validateSlotIdentity(
            MachineSlotInfo slot,
            Long tenantId,
            Long machineId,
            Long slotId
    ) {
        if (slot == null
                || !tenantId.equals(slot.getTenantId())
                || !machineId.equals(slot.getMachineId())
                || !slotId.equals(slot.getSlotId())) {
            throw new MachineSlotUnavailableException(machineId, slotId);
        }
    }

    // Ghi audit nghiệp vụ installation sau khi toàn bộ mutation đã thành công.
    private void recordAudit(
            Long tenantId,
            Long actorId,
            InventoryAuditAction action,
            Long bottleId,
            Long machineId,
            Long slotId,
            String reason
    ) {
        auditService.record(
                InventoryAuditEvent.builder()
                        .tenantId(tenantId)
                        .actorId(actorId)
                        .action(action)
                        .entityType("BOTTLE")
                        .entityId(bottleId)
                        .machineId(machineId)
                        .slotId(slotId)
                        .reason(reason)
                        .build()
        );
    }

    // Ghi lịch sử INSTALL mà không làm thay đổi lượng trong chai.
    private void saveMovement(
            InstallBottleRequest request,
            Bottle bottle
    ) {
        BottleMovement movement =
                BottleMovement.builder()
                        .tenantId(request.getTenantId())
                        .bottleId(bottle.getId())
                        .movementType(BottleMovementType.INSTALL)
                        .machineId(request.getMachineId())
                        .slotId(request.getSlotId())
                        .quantityBefore(bottle.getCurrentQuantity())
                        .quantityAfter(bottle.getCurrentQuantity())
                        .actorId(request.getActorId())
                        .reason("Bottle installed into machine slot")
                        .build();

        bottleMovementRepository.save(movement);
    }
    // Trả chai đã tháo từ INSTALLED về AVAILABLE.
    private void updateBottleStatusAfterRemoval(
            Bottle bottle
    ) {
        if (bottle.getStatus() == BottleStatus.INSTALLED) {
            bottle.setStatus(BottleStatus.AVAILABLE);
        }
    }

    // Ghi lịch sử REMOVE cùng machine, slot và lý do thao tác.
    private void saveRemoveMovement(
            RemoveBottleRequest request,
            Bottle bottle,
            BottleInstallation installation
    ) {
        BottleMovement movement =
                BottleMovement.builder()
                        .tenantId(request.getTenantId())
                        .bottleId(bottle.getId())
                        .movementType(BottleMovementType.REMOVE)
                        .machineId(installation.getMachineId())
                        .slotId(installation.getSlotId())
                        .quantityBefore(bottle.getCurrentQuantity())
                        .quantityAfter(bottle.getCurrentQuantity())
                        .actorId(request.getActorId())
                        .reason(request.getReason())
                        .build();

        bottleMovementRepository.save(movement);
    }

    // Ghi hai lịch sử REPLACE cho chai cũ và chai mới tại cùng vị trí.
    private void saveReplaceMovement(
            ReplaceBottleRequest request,
            Bottle oldBottle,
            Bottle newBottle,
            BottleInstallation oldInstallation
    ) {
        BottleMovement oldBottleMovement =
                BottleMovement.builder()
                        .tenantId(request.getTenantId())
                        .bottleId(oldBottle.getId())
                        .movementType(BottleMovementType.REPLACE)
                        .machineId(oldInstallation.getMachineId())
                        .slotId(oldInstallation.getSlotId())
                        .quantityBefore(oldBottle.getCurrentQuantity())
                        .quantityAfter(oldBottle.getCurrentQuantity())
                        .actorId(request.getActorId())
                        .reason(request.getReason())
                        .build();

        BottleMovement newBottleMovement =
                BottleMovement.builder()
                        .tenantId(request.getTenantId())
                        .bottleId(newBottle.getId())
                        .movementType(BottleMovementType.REPLACE)
                        .machineId(oldInstallation.getMachineId())
                        .slotId(oldInstallation.getSlotId())
                        .quantityBefore(newBottle.getCurrentQuantity())
                        .quantityAfter(newBottle.getCurrentQuantity())
                        .actorId(request.getActorId())
                        .reason(request.getReason())
                        .build();

        bottleMovementRepository.save(oldBottleMovement);
        bottleMovementRepository.save(newBottleMovement);
    }
}
