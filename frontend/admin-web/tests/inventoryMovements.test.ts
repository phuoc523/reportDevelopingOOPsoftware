import assert from 'node:assert/strict'
import { describe, it } from 'node:test'
import { buildInventoryMovementRows } from '../src/utils/inventoryMovements.ts'
import type { Bottle, InventoryBatch } from '../src/api/types.ts'

describe('buildInventoryMovementRows real-time running balance', () => {
  it('computes quantityBefore (starting at 0) and quantityAfter across batch receive, install, refill, remove, replace, and dispose', () => {
    const batches: InventoryBatch[] = [
      {
        id: 1, tenantId: 9106, productId: 4, batchCode: 'BATCH-1',
        receivedQuantity: 3, receivedAt: '2026-12-11', expiryDate: '2027-12-11', expired: false, status: 'ACTIVE',
        createdAt: '2026-12-11T06:06:00Z',
      },
      {
        id: 2, tenantId: 9106, productId: 4, batchCode: 'BATCH-2',
        receivedQuantity: 1, receivedAt: '2026-12-11', expiryDate: '2027-12-11', expired: false, status: 'ACTIVE',
        createdAt: '2026-12-11T06:20:00Z',
      },
    ]
    const bottles: Bottle[] = [
      { id: 10, tenantId: 9106, productId: 4, batchId: 1, bottleCode: 'BOT-1-01', initialQuantity: 100, currentQuantity: 70, calibratedConsumptionPerSpray: null, status: 'INSTALLED', updatedAt: '2026-12-11T06:13:00Z' },
      { id: 11, tenantId: 9106, productId: 4, batchId: 1, bottleCode: 'BOT-1-02', initialQuantity: 100, currentQuantity: 70, calibratedConsumptionPerSpray: null, status: 'AVAILABLE', updatedAt: '2026-12-11T06:25:00Z' },
      { id: 12, tenantId: 9106, productId: 4, batchId: 1, bottleCode: 'BOT-1-03', initialQuantity: 100, currentQuantity: 100, calibratedConsumptionPerSpray: null, status: 'AVAILABLE', updatedAt: '2026-12-11T06:30:01Z' },
      { id: 13, tenantId: 9106, productId: 4, batchId: 2, bottleCode: 'BOT-2-01', initialQuantity: 100, currentQuantity: 0, calibratedConsumptionPerSpray: null, status: 'DAMAGED', updatedAt: '2026-12-11T06:35:00Z' },
    ]
    const movements = [
      // Install bottle 10 (100ml) -> warehouse 300 -> 200
      { id: 1, bottleId: 10, movementType: 'INSTALL', quantityBefore: 100, quantityAfter: 100, createdAt: '2026-12-11T06:13:00Z' },
      // Second batch arrives at 06:20 -> warehouse 200 -> 300
      // Refill bottle 10 by taking 30ml from bottle 11 -> warehouse 300 -> 270; bottle 10 70 -> 100
      { id: 2, bottleId: 11, movementType: 'REMOVE', quantityBefore: 100, quantityAfter: 70, createdAt: '2026-12-11T06:25:00Z' },
      { id: 3, bottleId: 10, movementType: 'REFILL', quantityBefore: 70, quantityAfter: 100, createdAt: '2026-12-11T06:25:01Z' },
      // Replace bottle 10 (80ml returned) with bottle 12 (100ml installed) -> warehouse 270 -> 350 -> 250
      { id: 4, bottleId: 10, movementType: 'REPLACE', quantityBefore: 80, quantityAfter: 80, createdAt: '2026-12-11T06:30:00Z' },
      { id: 5, bottleId: 12, movementType: 'REPLACE', quantityBefore: 100, quantityAfter: 100, createdAt: '2026-12-11T06:30:01Z' },
      // Dispose warehouse bottle 13 (100ml -> 0) -> warehouse 250 -> 150
      { id: 6, bottleId: 13, movementType: 'DISPOSE', quantityBefore: 100, quantityAfter: 0, createdAt: '2026-12-11T06:35:00Z' },
    ]

    const rows = buildInventoryMovementRows({
      tenantName: 'Brand',
      batches,
      bottles,
      movements,
      productName: () => 'Santal 33',
    })

    const summary = rows.map((r) => [r.movementType, r.quantityBefore, r.quantityAfter])
    assert.deepEqual(summary, [
      ['BATCH_RECEIVE', 0, 300],
      ['INSTALL', 300, 200],
      ['BATCH_RECEIVE', 200, 300],
      ['REMOVE', 300, 270],
      ['REFILL', 70, 100],
      ['REPLACE', 270, 350],
      ['REPLACE', 350, 250],
      ['DISPOSE', 250, 150],
    ])
  })
})
