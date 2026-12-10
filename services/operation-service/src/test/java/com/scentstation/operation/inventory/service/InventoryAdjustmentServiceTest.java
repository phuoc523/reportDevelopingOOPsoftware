package com.scentstation.operation.inventory.service;

import com.scentstation.operation.inventory.dto.request.AdjustInventoryRequest;
import com.scentstation.operation.inventory.entity.Bottle;
import com.scentstation.operation.inventory.entity.BottleInstallation;
import com.scentstation.operation.inventory.entity.BottleMovement;
import com.scentstation.operation.inventory.enums.BottleMovementType;
import com.scentstation.operation.inventory.enums.BottleStatus;
import com.scentstation.operation.inventory.repository.BottleInstallationRepository;
import com.scentstation.operation.inventory.repository.BottleMovementRepository;
import com.scentstation.operation.inventory.repository.BottleRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class InventoryAdjustmentServiceTest {

    @Mock
    private BottleRepository bottleRepository;

    @Mock
    private BottleInstallationRepository installationRepository;

    @Mock
    private BottleMovementRepository movementRepository;

    @InjectMocks
    private InventoryAdjustmentService service;

    private Bottle bottle;

    @BeforeEach
    void setUp() {
        bottle = Bottle.builder()
                .id(10L)
                .tenantId(1L)
                .currentQuantity(new BigDecimal("20.000"))
                .status(BottleStatus.INSTALLED)
                .build();
    }

    @Test
    void shouldAdjustQuantityAndRecordAdjustmentMovement() {
        AdjustInventoryRequest request = AdjustInventoryRequest.builder()
                .tenantId(1L)
                .bottleId(10L)
                .newQuantity(new BigDecimal("17.000"))
                .actorId(25L)
                .reason("Manual stock count")
                .build();

        when(bottleRepository.findByIdAndTenantId(10L, 1L)).thenReturn(Optional.of(bottle));
        when(installationRepository.findByTenantIdAndBottleIdAndActiveTrue(1L, 10L))
                .thenReturn(Optional.of(BottleInstallation.builder()
                        .tenantId(1L).bottleId(10L).machineId(3L).slotId(2L).active(true).build()));
        when(movementRepository.save(any(BottleMovement.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        var response = service.adjust(request);

        assertEquals(0, new BigDecimal("17.000").compareTo(bottle.getCurrentQuantity()));
        assertEquals(0, new BigDecimal("-3.000").compareTo(response.getDifference()));

        ArgumentCaptor<BottleMovement> movementCaptor = ArgumentCaptor.forClass(BottleMovement.class);
        verify(movementRepository).save(movementCaptor.capture());
        BottleMovement movement = movementCaptor.getValue();
        assertEquals(BottleMovementType.ADJUSTMENT, movement.getMovementType());
        assertEquals(3L, movement.getMachineId());
        assertEquals(2L, movement.getSlotId());
        assertEquals(25L, movement.getActorId());
    }

    @Test
    void shouldMarkBottleEmptyWhenAdjustedToZero() {
        AdjustInventoryRequest request = AdjustInventoryRequest.builder()
                .tenantId(1L)
                .bottleId(10L)
                .newQuantity(BigDecimal.ZERO)
                .actorId(25L)
                .reason("Empty bottle")
                .build();

        when(bottleRepository.findByIdAndTenantId(10L, 1L)).thenReturn(Optional.of(bottle));
        when(installationRepository.findByTenantIdAndBottleIdAndActiveTrue(1L, 10L))
                .thenReturn(Optional.empty());
        when(movementRepository.save(any(BottleMovement.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        var response = service.adjust(request);

        assertEquals(BottleStatus.EMPTY, response.getBottleStatus());
    }

    @Test
    void shouldReturnAdjustmentHistoryFromBottleMovements() {
        when(bottleRepository.findByIdAndTenantId(10L, 1L)).thenReturn(Optional.of(bottle));
        when(movementRepository.findAllByTenantIdAndBottleIdAndMovementTypeOrderByCreatedAtDesc(
                1L, 10L, BottleMovementType.ADJUSTMENT))
                .thenReturn(List.of(BottleMovement.builder()
                        .id(5L).tenantId(1L).bottleId(10L)
                        .movementType(BottleMovementType.ADJUSTMENT)
                        .quantityBefore(new BigDecimal("20.000"))
                        .quantityAfter(new BigDecimal("15.000"))
                        .actorId(25L).reason("Audit").build()));

        var history = service.getBottleAdjustmentHistory(1L, 10L);

        assertEquals(1, history.size());
        assertEquals(0, new BigDecimal("-5.000").compareTo(history.getFirst().getDifference()));
    }
}
