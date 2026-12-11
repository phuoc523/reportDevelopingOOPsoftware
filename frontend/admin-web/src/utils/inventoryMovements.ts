import type { Bottle, InventoryBatch, JsonRecord } from '../api/types'

export type InventoryMovementRow = Record<string, unknown> & {
  kind: 'MOVEMENT'
  id: string | number
  tenantName: string
  productId?: number
  productName: string
  batchCode: string
  movementType: string
  quantityBefore: number
  quantityAfter: number
  updatedAt?: string
}

const round3 = (value: number) => Math.round(value * 1000) / 1000

function timestampOf(value: unknown): number {
  if (typeof value !== 'string' || !value) return 0
  const parsed = Date.parse(value)
  return Number.isNaN(parsed) ? 0 : parsed
}

export function buildInventoryMovementRows(params: {
  tenantName: string
  batches: InventoryBatch[]
  bottles: Bottle[]
  movements: JsonRecord[]
  productName: (productId?: number) => string
}): InventoryMovementRow[] {
  const { tenantName, batches, bottles, movements, productName } = params

  const batchCodeMap = new Map(batches.map((b) => [b.id, b.batchCode]))
  const bottleById = new Map(bottles.map((b) => [b.id, b]))
  const bottlesByBatch = new Map<number, Bottle[]>()
  for (const bottle of bottles) {
    const list = bottlesByBatch.get(bottle.batchId) ?? []
    list.push(bottle)
    bottlesByBatch.set(bottle.batchId, list)
  }

  const batchHasDisposeMovement = new Set<number>()
  for (const item of movements) {
    if (String(item.movementType ?? '').toUpperCase() !== 'DISPOSE') continue
    const bottle = bottleById.get(Number(item.bottleId))
    if (bottle) batchHasDisposeMovement.add(bottle.batchId)
  }

  type CandidateEvent = {
    orderRank: number
    numericId: number
    timestampMs: number
    productId?: number
    bottleId?: number
    movementType: string
    batchDeltaMl?: number
    rawBefore: number
    rawAfter: number
    row: Record<string, unknown>
  }

  const events: CandidateEvent[] = []

  for (const batch of batches) {
    const batchBottles = bottlesByBatch.get(batch.id) ?? []
    const batchVolumeMl = round3(
      batchBottles.reduce((sum, b) => sum + Number(b.initialQuantity ?? 0), 0),
    )
    const receiveTime = batch.createdAt ?? batch.receivedAt ?? batch.updatedAt
    events.push({
      orderRank: 0,
      numericId: batch.id,
      timestampMs: timestampOf(receiveTime),
      productId: batch.productId,
      movementType: 'BATCH_RECEIVE',
      batchDeltaMl: batchVolumeMl,
      rawBefore: 0,
      rawAfter: batchVolumeMl,
      row: {
        kind: 'MOVEMENT',
        id: `batch-receive-${batch.id}`,
        tenantName,
        productId: batch.productId,
        productName: productName(batch.productId),
        batchCode: batch.batchCode,
        movementType: 'BATCH_RECEIVE',
        reason: `Nhập lô ${batch.batchCode} (SL nhận: ${batch.receivedQuantity}${batchVolumeMl > 0 ? ` · +${batchVolumeMl} ml` : ''})`,
        updatedAt: receiveTime,
      },
    })

    if (String(batch.status ?? '').toUpperCase() === 'CANCELLED' && !batchHasDisposeMovement.has(batch.id)) {
      const cancelTime = batch.cancelledAt ?? batch.updatedAt ?? receiveTime
      events.push({
        orderRank: 2,
        numericId: batch.id,
        timestampMs: timestampOf(cancelTime),
        productId: batch.productId,
        movementType: 'BATCH_CANCEL',
        batchDeltaMl: -batchVolumeMl,
        rawBefore: batchVolumeMl,
        rawAfter: 0,
        row: {
          kind: 'MOVEMENT',
          id: `batch-cancel-${batch.id}`,
          tenantName,
          productId: batch.productId,
          productName: productName(batch.productId),
          batchCode: batch.batchCode,
          movementType: 'BATCH_CANCEL',
          reason: `Hủy lô ${batch.batchCode}: ${batch.cancelReason ?? ''}`.trim(),
          updatedAt: cancelTime,
        },
      })
    }
  }

  for (const item of movements) {
    const bottleId = Number(item.bottleId)
    const bottle = bottleById.get(bottleId)
    const productId = bottle?.productId
    const batchCode = bottle ? (batchCodeMap.get(bottle.batchId) ?? `Lô #${bottle.batchId}`) : '—'
    const movementType = String(item.movementType ?? '').toUpperCase()
    const rawBefore = Number(item.quantityBefore ?? 0)
    const rawAfter = Number(item.quantityAfter ?? 0)
    const opTime = String(item.createdAt ?? item.updatedAt ?? '')

    events.push({
      orderRank: 1,
      numericId: Number(item.id ?? 0),
      timestampMs: timestampOf(opTime),
      productId,
      bottleId: Number.isFinite(bottleId) ? bottleId : undefined,
      movementType,
      rawBefore: Number.isFinite(rawBefore) ? rawBefore : 0,
      rawAfter: Number.isFinite(rawAfter) ? rawAfter : 0,
      row: {
        kind: 'MOVEMENT',
        tenantName,
        ...item,
        productId,
        batchCode,
        updatedAt: opTime,
        productName: productName(productId),
      },
    })
  }

  events.sort((a, b) => {
    if (a.timestampMs !== b.timestampMs) return a.timestampMs - b.timestampMs
    if (a.orderRank !== b.orderRank) return a.orderRank - b.orderRank
    return a.numericId - b.numericId
  })

  const warehouseByProduct = new Map<number, number>()
  const onMachineByBottle = new Map<number, boolean>()

  return events.map((event) => {
    const pid = event.productId
    if (pid === undefined) {
      return {
        ...event.row,
        quantityBefore: round3(event.rawBefore),
        quantityAfter: round3(event.rawAfter),
      } as InventoryMovementRow
    }

    const currentWarehouse = warehouseByProduct.get(pid) ?? 0
    let before: number
    let after: number

    switch (event.movementType) {
      case 'BATCH_RECEIVE': {
        const delta = event.batchDeltaMl ?? 0
        before = currentWarehouse
        after = round3(Math.max(0, currentWarehouse + delta))
        warehouseByProduct.set(pid, after)
        break
      }
      case 'BATCH_CANCEL': {
        const delta = event.batchDeltaMl ?? 0
        before = currentWarehouse
        after = round3(Math.max(0, currentWarehouse + delta))
        warehouseByProduct.set(pid, after)
        break
      }
      case 'INSTALL': {
        const qty = event.rawBefore || event.rawAfter
        if (event.bottleId !== undefined) onMachineByBottle.set(event.bottleId, true)
        before = currentWarehouse
        after = round3(Math.max(0, currentWarehouse - qty))
        warehouseByProduct.set(pid, after)
        break
      }
      case 'REMOVE': {
        const rawDelta = round3(event.rawAfter - event.rawBefore)
        if (rawDelta !== 0) {
          // Warehouse bottle deducted for refill (quantityBefore > quantityAfter)
          before = currentWarehouse
          after = round3(Math.max(0, currentWarehouse + rawDelta))
          warehouseByProduct.set(pid, after)
        } else {
          // Bottle removed from machine and returned to warehouse
          const qty = event.rawAfter || event.rawBefore
          if (event.bottleId !== undefined) onMachineByBottle.set(event.bottleId, false)
          before = currentWarehouse
          after = round3(currentWarehouse + qty)
          warehouseByProduct.set(pid, after)
        }
        break
      }
      case 'REPLACE': {
        const qty = event.rawAfter || event.rawBefore
        const wasOnMachine = event.bottleId !== undefined && Boolean(onMachineByBottle.get(event.bottleId))
        if (wasOnMachine) {
          if (event.bottleId !== undefined) onMachineByBottle.set(event.bottleId, false)
          before = currentWarehouse
          after = round3(currentWarehouse + qty)
        } else {
          if (event.bottleId !== undefined) onMachineByBottle.set(event.bottleId, true)
          before = currentWarehouse
          after = round3(Math.max(0, currentWarehouse - qty))
        }
        warehouseByProduct.set(pid, after)
        break
      }
      case 'REFILL': {
        const onMachine = event.bottleId !== undefined && Boolean(onMachineByBottle.get(event.bottleId))
        if (onMachine) {
          // Paired REMOVE movement already updated warehouse balance; show bottle's own before/after
          before = round3(event.rawBefore)
          after = round3(event.rawAfter)
        } else {
          const delta = round3(event.rawAfter - event.rawBefore)
          before = currentWarehouse
          after = round3(Math.max(0, currentWarehouse + delta))
          warehouseByProduct.set(pid, after)
        }
        break
      }
      case 'DISPOSE': {
        const onMachine = event.bottleId !== undefined && Boolean(onMachineByBottle.get(event.bottleId))
        if (onMachine) {
          if (event.bottleId !== undefined) onMachineByBottle.set(event.bottleId, false)
          before = round3(event.rawBefore)
          after = round3(event.rawAfter)
        } else {
          const delta = round3(event.rawAfter - event.rawBefore)
          before = currentWarehouse
          after = round3(Math.max(0, currentWarehouse + delta))
          warehouseByProduct.set(pid, after)
        }
        break
      }
      case 'ADJUSTMENT': {
        const onMachine = event.bottleId !== undefined && Boolean(onMachineByBottle.get(event.bottleId))
        if (onMachine) {
          before = round3(event.rawBefore)
          after = round3(event.rawAfter)
        } else {
          const delta = round3(event.rawAfter - event.rawBefore)
          before = currentWarehouse
          after = round3(Math.max(0, currentWarehouse + delta))
          warehouseByProduct.set(pid, after)
        }
        break
      }
      default: {
        // CUSTOMER_CONSUMPTION / DIAGNOSTIC_CONSUMPTION on machine
        before = round3(event.rawBefore)
        after = round3(event.rawAfter)
        break
      }
    }

    return {
      ...event.row,
      quantityBefore: before,
      quantityAfter: after,
    } as InventoryMovementRow
  })
}
