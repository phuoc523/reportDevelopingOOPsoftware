package com.scentstation.operation.inventory.integration;

import com.scentstation.operation.inventory.dto.request.AdjustInventoryRequest;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ReconciliationAdjustmentIntegrationTest extends InventoryIntegrationTestSupport {

    @Test
    void manualAdjustmentPerformsTheInventoryMutation() {
        var batch = createBatch(TENANT_ID, PRODUCT_ID, "RECON-BATCH");
        var bottle = createBottle(TENANT_ID, PRODUCT_ID, batch.getId(), "RECON-BOTTLE", "20.000");
        stubSlot(TENANT_ID, PRODUCT_ID, true, false);
        install(TENANT_ID, bottle.getId());

        adjustmentService.adjust(AdjustInventoryRequest.builder()
                .tenantId(TENANT_ID)
                .bottleId(bottle.getId())
                .newQuantity(new BigDecimal("14.000"))
                .actorId(ACTOR_ID)
                .reason("Manual stock count")
                .build());

        assertEquals(0, new BigDecimal("14.000").compareTo(
                bottleRepository.findById(bottle.getId()).orElseThrow().getCurrentQuantity()));
        var movement = movementRepository
                .findAllByTenantIdAndBottleIdOrderByCreatedAtDesc(TENANT_ID, bottle.getId()).getFirst();
        assertEquals(ACTOR_ID, movement.getActorId());
        assertEquals("Manual stock count", movement.getReason());
        assertEquals(0, new BigDecimal("20.000").compareTo(movement.getQuantityBefore()));
        assertEquals(0, new BigDecimal("14.000").compareTo(movement.getQuantityAfter()));
    }
}
