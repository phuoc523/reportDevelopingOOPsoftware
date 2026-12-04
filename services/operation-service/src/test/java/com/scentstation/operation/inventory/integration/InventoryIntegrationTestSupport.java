package com.scentstation.operation.inventory.integration;

import com.scentstation.operation.inventory.repository.InventoryAdjustmentRepository;
import com.scentstation.operation.inventory.service.InventoryAdjustmentService;
import com.scentstation.operation.inventory.repository.InventoryAuditEventRepository;
import com.scentstation.operation.inventory.dto.request.CreateInventoryBatchRequest;
import com.scentstation.operation.inventory.dto.response.InventoryBatchResponse;
import com.scentstation.operation.inventory.repository.InventoryBatchRepository;
import com.scentstation.operation.inventory.service.InventoryBatchService;
import com.scentstation.operation.inventory.dto.request.CreateBottleRequest;
import com.scentstation.operation.inventory.dto.response.BottleResponse;
import com.scentstation.operation.inventory.repository.BottleRepository;
import com.scentstation.operation.inventory.service.BottleService;
import com.scentstation.operation.inventory.repository.DispenseConsumptionRepository;
import com.scentstation.operation.inventory.service.DispenseConsumptionService;
import com.scentstation.operation.inventory.service.RemainingSprayService;
import com.scentstation.operation.inventory.dto.request.InstallBottleRequest;
import com.scentstation.operation.inventory.repository.BottleInstallationRepository;
import com.scentstation.operation.inventory.service.BottleInstallationService;
import com.scentstation.operation.inventory.integration.MachineSlotClient;
import com.scentstation.operation.inventory.dto.response.MachineSlotInfo;
import com.scentstation.operation.inventory.repository.BottleMovementRepository;
import com.scentstation.operation.inventory.service.BottleMovementService;
import com.scentstation.operation.inventory.repository.SensorReconciliationRepository;
import com.scentstation.operation.inventory.service.SensorReconciliationService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;

import static org.mockito.Mockito.when;

@SpringBootTest
@Transactional
abstract class InventoryIntegrationTestSupport {

    static final Long TENANT_ID = 1L;
    static final Long OTHER_TENANT_ID = 2L;
    static final Long PRODUCT_ID = 101L;
    static final Long MACHINE_ID = 201L;
    static final Long SLOT_ID = 301L;
    static final Long ACTOR_ID = 401L;

    @Autowired InventoryBatchService batchService;
    @Autowired BottleService bottleService;
    @Autowired BottleInstallationService installationService;
    @Autowired DispenseConsumptionService dispenseService;
    @Autowired RemainingSprayService remainingSprayService;
    @Autowired SensorReconciliationService reconciliationService;
    @Autowired InventoryAdjustmentService adjustmentService;
    @Autowired BottleMovementService movementService;

    @Autowired InventoryBatchRepository batchRepository;
    @Autowired BottleRepository bottleRepository;
    @Autowired BottleInstallationRepository installationRepository;
    @Autowired DispenseConsumptionRepository consumptionRepository;
    @Autowired SensorReconciliationRepository reconciliationRepository;
    @Autowired InventoryAdjustmentRepository adjustmentRepository;
    @Autowired BottleMovementRepository movementRepository;
    @Autowired InventoryAuditEventRepository auditRepository;

    @MockBean MachineSlotClient machineSlotClient;

    InventoryBatchResponse createBatch(Long tenantId, Long productId, String code) {
        return batchService.createBatch(CreateInventoryBatchRequest.builder()
                .tenantId(tenantId)
                .productId(productId)
                .batchCode(code)
                .receivedQuantity(10)
                .receivedAt(LocalDate.now())
                .expiryDate(LocalDate.now().plusYears(1))
                .build());
    }

    BottleResponse createBottle(Long tenantId, Long productId, Long batchId,
                                String code, String quantity) {
        return bottleService.createBottle(CreateBottleRequest.builder()
                .tenantId(tenantId)
                .productId(productId)
                .batchId(batchId)
                .bottleCode(code)
                .initialQuantity(new BigDecimal(quantity))
                .build());
    }

    void stubSlot(Long tenantId, Long productId, boolean active, boolean maintenanceMode) {
        when(machineSlotClient.getSlot(tenantId, MACHINE_ID, SLOT_ID))
                .thenReturn(MachineSlotInfo.builder()
                        .tenantId(tenantId)
                        .machineId(MACHINE_ID)
                        .slotId(SLOT_ID)
                        .productId(productId)
                        .active(active)
                        .maintenanceMode(maintenanceMode)
                        .build());
    }

    void install(Long tenantId, Long bottleId) {
        installationService.installBottle(InstallBottleRequest.builder()
                .tenantId(tenantId)
                .bottleId(bottleId)
                .machineId(MACHINE_ID)
                .slotId(SLOT_ID)
                .actorId(ACTOR_ID)
                .measuredQuantityBefore(
                        bottleRepository.findByIdAndTenantId(bottleId, tenantId)
                                .orElseThrow()
                                .getCurrentQuantity()
                )
                .build());
    }
}
