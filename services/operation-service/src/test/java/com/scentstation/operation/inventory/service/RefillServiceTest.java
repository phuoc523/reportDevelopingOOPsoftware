package com.scentstation.operation.inventory.service;

import com.scentstation.operation.inventory.entity.Bottle;
import com.scentstation.operation.inventory.service.InventoryAuditService;
import com.scentstation.operation.inventory.enums.BottleStatus;
import com.scentstation.operation.inventory.exception.BottleNotFoundException;
import com.scentstation.operation.inventory.repository.BottleRepository;
import com.scentstation.operation.inventory.entity.BottleInstallation;
import com.scentstation.operation.inventory.repository.BottleInstallationRepository;
import com.scentstation.operation.inventory.entity.BottleMovement;
import com.scentstation.operation.inventory.repository.BottleMovementRepository;
import com.scentstation.operation.inventory.dto.request.RefillBottleRequest;
import com.scentstation.operation.inventory.dto.response.RefillBottleResponse;
import com.scentstation.operation.inventory.exception.BottleNotRefillableException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class RefillServiceTest {

    @Mock
    private InventoryAuditService auditService;

    @Mock
    private BottleRepository bottleRepository;

    @Mock
    private BottleInstallationRepository bottleInstallationRepository;

    @Mock
    private BottleMovementRepository bottleMovementRepository;

    @InjectMocks
    private RefillService refillService;

    private Bottle bottle;

    @BeforeEach
    void setUp() {
        bottle = Bottle.builder()
                .id(10L)
                .tenantId(1L)
                .productId(100L)
                .batchId(5L)
                .bottleCode("BTL-001")
                .initialQuantity(new BigDecimal("100.000"))
                .currentQuantity(new BigDecimal("20.000"))
                .status(BottleStatus.NEARLY_EMPTY)
                .build();
    }

    @Test
    void shouldRefillAvailableBottleSuccessfully() {
        RefillBottleRequest request =
                RefillBottleRequest.builder()
                        .tenantId(1L)
                        .bottleId(10L)
                        .refillQuantity(new BigDecimal("50.000"))
                        .actorId(5L)
                        .reason("Routine refill")
                        .build();

        when(bottleRepository.findByIdAndTenantId(10L, 1L))
                .thenReturn(Optional.of(bottle));

        when(bottleInstallationRepository
                .findByTenantIdAndBottleIdAndActiveTrue(1L, 10L))
                .thenReturn(Optional.empty());

        RefillBottleResponse result =
                refillService.refillBottle(request);

        assertNotNull(result);

        assertEquals(
                0,
                new BigDecimal("20.000")
                        .compareTo(result.getQuantityBefore())
        );

        assertEquals(
                0,
                new BigDecimal("50.000")
                        .compareTo(result.getRefillQuantity())
        );

        assertEquals(
                0,
                new BigDecimal("70.000")
                        .compareTo(result.getQuantityAfter())
        );

        assertEquals(
                BottleStatus.AVAILABLE,
                result.getStatus()
        );

        verify(bottleRepository).save(bottle);

        verify(bottleMovementRepository)
                .save(any(BottleMovement.class));
        verify(auditService).record(any());
    }

    @Test
    void shouldKeepInstalledStatusAfterRefill() {
        bottle.setStatus(BottleStatus.INSTALLED);

        RefillBottleRequest request =
                RefillBottleRequest.builder()
                        .tenantId(1L)
                        .bottleId(10L)
                        .refillQuantity(new BigDecimal("50.000"))
                        .actorId(5L)
                        .build();

        when(bottleRepository.findByIdAndTenantId(10L, 1L))
                .thenReturn(Optional.of(bottle));

        when(bottleInstallationRepository
                .findByTenantIdAndBottleIdAndActiveTrue(1L, 10L))
                .thenReturn(Optional.of(
                        BottleInstallation.builder()
                                .tenantId(1L)
                                .bottleId(10L)
                                .machineId(3L)
                                .slotId(2L)
                                .active(true)
                                .build()
                ));

        Bottle warehouseBottle = Bottle.builder()
                .id(11L)
                .tenantId(1L)
                .productId(100L)
                .batchId(6L)
                .bottleCode("BTL-WH-001")
                .initialQuantity(new BigDecimal("100.000"))
                .currentQuantity(new BigDecimal("100.000"))
                .status(BottleStatus.AVAILABLE)
                .build();
        when(bottleRepository.findAllByTenantIdAndProductId(1L, 100L))
                .thenReturn(java.util.List.of(bottle, warehouseBottle));

        RefillBottleResponse result =
                refillService.refillBottle(request);

        assertEquals(
                BottleStatus.INSTALLED,
                result.getStatus()
        );

        assertEquals(
                BottleStatus.INSTALLED,
                bottle.getStatus()
        );
        assertEquals(0, new BigDecimal("50.000").compareTo(warehouseBottle.getCurrentQuantity()));
        verify(bottleMovementRepository, times(2)).save(any(BottleMovement.class));
    }

    @Test
    void shouldRejectInstalledRefillWhenWarehouseStockInsufficient() {
        bottle.setStatus(BottleStatus.INSTALLED);

        RefillBottleRequest request =
                RefillBottleRequest.builder()
                        .tenantId(1L)
                        .bottleId(10L)
                        .refillQuantity(new BigDecimal("50.000"))
                        .actorId(5L)
                        .reason("Need stock")
                        .build();

        when(bottleRepository.findByIdAndTenantId(10L, 1L))
                .thenReturn(Optional.of(bottle));
        when(bottleInstallationRepository.findByTenantIdAndBottleIdAndActiveTrue(1L, 10L))
                .thenReturn(Optional.of(BottleInstallation.builder()
                        .tenantId(1L).bottleId(10L).machineId(3L).slotId(2L).active(true).build()));
        when(bottleRepository.findAllByTenantIdAndProductId(1L, 100L))
                .thenReturn(java.util.List.of(bottle));

        assertThrows(org.springframework.web.server.ResponseStatusException.class,
                () -> refillService.refillBottle(request));
        verify(bottleMovementRepository, never()).save(any());
    }

    @Test
    void shouldAllowRefillWhenBottleIsEmpty() {
        bottle.setCurrentQuantity(BigDecimal.ZERO);
        bottle.setStatus(BottleStatus.EMPTY);

        RefillBottleRequest request =
                RefillBottleRequest.builder()
                        .tenantId(1L)
                        .bottleId(10L)
                        .refillQuantity(new BigDecimal("100.000"))
                        .actorId(5L)
                        .build();

        when(bottleRepository.findByIdAndTenantId(10L, 1L))
                .thenReturn(Optional.of(bottle));

        when(bottleInstallationRepository
                .findByTenantIdAndBottleIdAndActiveTrue(1L, 10L))
                .thenReturn(Optional.empty());

        RefillBottleResponse result =
                refillService.refillBottle(request);

        assertEquals(
                0,
                new BigDecimal("100.000")
                        .compareTo(result.getQuantityAfter())
        );

        assertEquals(
                BottleStatus.AVAILABLE,
                result.getStatus()
        );
    }

    @Test
    void shouldRejectRefillWhenBottleIsDamaged() {
        bottle.setStatus(BottleStatus.DAMAGED);

        RefillBottleRequest request =
                RefillBottleRequest.builder()
                        .tenantId(1L)
                        .bottleId(10L)
                        .refillQuantity(new BigDecimal("50.000"))
                        .actorId(5L)
                        .build();

        when(bottleRepository.findByIdAndTenantId(10L, 1L))
                .thenReturn(Optional.of(bottle));

        assertThrows(
                BottleNotRefillableException.class,
                () -> refillService.refillBottle(request)
        );

        verify(bottleRepository, never()).save(any());
        verify(bottleMovementRepository, never()).save(any());
    }

    @Test
    void shouldRejectRefillWhenBottleIsExpired() {
        bottle.setStatus(BottleStatus.EXPIRED);

        RefillBottleRequest request =
                RefillBottleRequest.builder()
                        .tenantId(1L)
                        .bottleId(10L)
                        .refillQuantity(new BigDecimal("50.000"))
                        .actorId(5L)
                        .build();

        when(bottleRepository.findByIdAndTenantId(10L, 1L))
                .thenReturn(Optional.of(bottle));

        assertThrows(
                BottleNotRefillableException.class,
                () -> refillService.refillBottle(request)
        );

        verify(bottleRepository, never()).save(any());
    }

    @Test
    void shouldRejectRefillWhenBottleDoesNotExistForTenant() {
        RefillBottleRequest request =
                RefillBottleRequest.builder()
                        .tenantId(1L)
                        .bottleId(999L)
                        .refillQuantity(new BigDecimal("50.000"))
                        .actorId(5L)
                        .build();

        when(bottleRepository.findByIdAndTenantId(
                999L,
                1L
        )).thenReturn(Optional.empty());

        assertThrows(
                BottleNotFoundException.class,
                () -> refillService.refillBottle(request)
        );

        verify(bottleRepository, never()).save(any());
    }
}
