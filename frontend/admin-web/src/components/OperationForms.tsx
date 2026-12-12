import { useCallback, useEffect, useState } from 'react'
import type { FormEvent } from 'react'
import { ApiError } from '../api/client'
import { backend } from '../api/scentStation'
import type { Account, Bottle, InventoryBatch, Machine, MaintenanceHistory, MaintenanceTicket, Principal, Product, Slot } from '../api/types'
import { Modal } from './IdentityForms'

const errorText = (error: unknown) => error instanceof ApiError || error instanceof Error ? error.message : 'Không thể hoàn thành yêu cầu.'
const numberOrNull = (value: string) => {
  if (!value.trim()) return null
  const num = Number(value)
  return Number.isInteger(num) && num > 0 ? num : null
}

const MAINTENANCE_CATEGORIES = [
  ['NOZZLE_CLOG', 'Nghẹt / tắc đầu phun'],
  ['PUMP_FAILURE', 'Lỗi bơm / van phun'],
  ['SENSOR_FAULT', 'Lỗi cảm biến'],
  ['LEAKAGE', 'Rò rỉ dung dịch'],
  ['LOW_STOCK', 'Tồn kho thấp / cần thay chai'],
  ['CONNECTIVITY', 'Mất kết nối mạng / MQTT'],
  ['DOOR_OPEN', 'Cửa máy mở / an ninh'],
  ['ROUTINE_MAINTENANCE', 'Bảo trì định kỳ'],
  ['OTHER', 'Khác (tự nhập)'],
] as const

export type InventoryWorkflowPrefill = {
  mode?: 'refill' | 'install' | 'replace'
  machineId?: number
  slotId?: number
  oldBottleId?: number
}

function localTodayIso(): string {
  const now = new Date()
  const pad = (n: number) => String(n).padStart(2, '0')
  return `${now.getFullYear()}-${pad(now.getMonth() + 1)}-${pad(now.getDate())}`
}

function generateBatchCode(productId?: string): string {
  const now = new Date()
  const pad = (n: number) => String(n).padStart(2, '0')
  const stamp = `${now.getFullYear()}${pad(now.getMonth() + 1)}${pad(now.getDate())}-${pad(now.getHours())}${pad(now.getMinutes())}${pad(now.getSeconds())}`
  return productId ? `BATCH-SP${productId}-${stamp}` : `BATCH-${stamp}`
}

export function InventoryForm({ tenantId, principal, bottles, initialProductId, close, saved }: { tenantId: number; principal: Principal; batches?: InventoryBatch[]; bottles: Bottle[]; initialProductId?: number; close: () => void; saved: (message?: string) => void }) {
  const canManage = principal.grants.includes('INVENTORY_MANAGE')
  const canNotify = principal.grants.includes('NOTIFICATION_CONFIGURE')
  const mode: 'batch' | 'adjust' = canManage ? 'batch' : 'adjust'
  const [products, setProducts] = useState<Product[]>([])
  const [form, setForm] = useState(() => ({
    productId: initialProductId ? String(initialProductId) : '',
    batchCode: generateBatchCode(initialProductId ? String(initialProductId) : undefined),
    receivedQuantity: '1',
    bottleVolumeMl: '100',
    receivedAt: localTodayIso(),
    expiryDate: '',
    bottleId: '',
    quantity: '',
    reason: '',
  }))
  const [error, setError] = useState(''); const [saving, setSaving] = useState(false)

  useEffect(() => {
    let active = true
    void backend.products(tenantId).then((list) => {
      if (!active) return
      setProducts(list)
    }).catch(() => undefined)
    return () => { active = false }
  }, [tenantId, initialProductId])

  const productNameOf = (productId?: number | string) => {
    const found = products.find((item) => String(item.id) === String(productId))
    return found ? found.name : `Sản phẩm #${productId}`
  }

  const selectedProduct = products.find((item) => String(item.id) === form.productId) ?? null
  const currentProductTotalMl = form.productId
    ? Math.round(bottles
        .filter((b) => String(b.productId) === form.productId && !['DAMAGED', 'EXPIRED'].includes(b.status.toUpperCase()))
        .reduce((sum, b) => sum + Number(b.currentQuantity ?? 0), 0) * 1000) / 1000
    : 0
  const qtyNum = Number(form.receivedQuantity)
  const volNum = Number(form.bottleVolumeMl)
  const totalIncomingMl = Number.isFinite(qtyNum) && qtyNum > 0 && Number.isFinite(volNum) && volNum > 0
    ? Math.round(qtyNum * volNum * 1000) / 1000
    : 0

  function handleSelectProduct(nextProductId: string) {
    setForm((current) => ({
      ...current,
      productId: nextProductId,
      batchCode: generateBatchCode(nextProductId),
      receivedAt: localTodayIso(),
    }))
  }

  async function submit(event: FormEvent) {
    event.preventDefault(); setSaving(true); setError('')
    try {
      let successMessage = 'Đã hoàn thành nghiệp vụ kho.'
      if (mode === 'batch') {
        const autoReceivedAt = localTodayIso()
        const autoBatchCode = form.batchCode.trim() || generateBatchCode(form.productId)
        const receivedQty = Number(form.receivedQuantity)
        const perBottleMl = Number(form.bottleVolumeMl)
        if (!Number.isFinite(perBottleMl) || perBottleMl <= 0) {
          throw new Error('Dung tích mỗi chai (ml) phải lớn hơn 0.')
        }
        const addedVolumeMl = Math.round(receivedQty * perBottleMl * 1000) / 1000

        const createdBatch = await backend.createBatch({
          tenantId,
          productId: Number(form.productId),
          batchCode: autoBatchCode,
          receivedQuantity: receivedQty,
          receivedAt: autoReceivedAt,
          expiryDate: form.expiryDate || null,
        })
        const pName = productNameOf(form.productId)

        const bottleCount = Math.max(1, Math.floor(receivedQty))
        const createdBottles: Bottle[] = []
        for (let idx = 1; idx <= bottleCount; idx++) {
          const suffix = bottleCount > 1 ? `-${String(idx).padStart(2, '0')}` : ''
          const autoBottleCode = `BOT-${createdBatch.batchCode}${suffix}`
          const created = await backend.createBottle({
            tenantId,
            productId: Number(form.productId),
            batchId: createdBatch.id,
            bottleCode: autoBottleCode,
            initialQuantity: perBottleMl,
          })
          createdBottles.push(created)
        }

        successMessage = bottleCount === 1
          ? `Đã nhập lô "${createdBatch.batchCode}" (${pName}), tự tạo chai "${createdBottles[0].bottleCode}" (${perBottleMl} ml).`
          : `Đã nhập lô "${createdBatch.batchCode}" (${pName}), tự tạo ${bottleCount} chai riêng lẻ (${perBottleMl} ml/chai, tổng ${addedVolumeMl} ml).`

        if (canNotify) {
          void backend.createNotification({
            tenantId: String(tenantId),
            title: `Nhập lô hàng mới: ${createdBatch.batchCode}`,
            content: `Đã nhập lô ${createdBatch.batchCode} cho sản phẩm ${pName} (${receivedQty} chai × ${perBottleMl} ml = +${addedVolumeMl} ml).`,
            notificationType: 'INVENTORY_BATCH_RECEIVED',
            priority: 'NORMAL',
            source: 'INVENTORY',
            sourceEventId: `batch-receive-${createdBatch.id}`,
            recipientIds: [String(principal.id)],
          }).catch(() => undefined)
        }
      }
      if (mode === 'adjust') {
        await backend.adjustInventory({ tenantId, bottleId: Number(form.bottleId), newQuantity: Number(form.quantity), actorId: principal.id, reason: form.reason.trim() })
        successMessage = 'Đã điều chỉnh dung tích thực tế trong kho và ghi nhận biến động.'
      }
      saved(successMessage); close()
    } catch (reason) { setError(errorText(reason)) } finally { setSaving(false) }
  }
  return <Modal title="Nhập lô hàng" close={close}><form className="form-grid" onSubmit={submit}>
    {mode === 'batch' && <>
      <label className="full">
        Sản phẩm nước hoa
        {products.length ? (
          <select required value={form.productId} onChange={(event) => handleSelectProduct(event.target.value)}>
            <option value="">— Chọn sản phẩm —</option>
            {products.map((product) => <option key={product.id} value={String(product.id)}>{product.name} (#{product.id})</option>)}
          </select>
        ) : (
          <input required type="number" min="1" placeholder="Nhập mã sản phẩm" value={form.productId} onChange={(event) => handleSelectProduct(event.target.value)} />
        )}
      </label>
      <label>Mã lô hàng (tự động cấp)<input readOnly disabled value={form.batchCode} /></label>
      <label>Ngày nhận (tự động)<input readOnly disabled type="date" value={form.receivedAt} /></label>
      <label>Số lượng chai nhập<input required type="number" min="1" step="1" value={form.receivedQuantity} onChange={(event) => setForm({ ...form, receivedQuantity: event.target.value })} /></label>
      <label>Dung tích mỗi chai (ml)<input required type="number" min="1" step="1" value={form.bottleVolumeMl} onChange={(event) => setForm({ ...form, bottleVolumeMl: event.target.value })} /></label>
      <label className="full">Hạn sử dụng (nhập thủ công)<input type="date" min={form.receivedAt} value={form.expiryDate} onChange={(event) => setForm({ ...form, expiryDate: event.target.value })} /></label>
      {selectedProduct && totalIncomingMl > 0 && (
        <div className="slot-sync-box full">
          <strong>Quy tắc 1 Lô ↔ 1 Chai theo hạn dùng:</strong> Tạo lô <strong>{form.batchCode}</strong> kèm chai riêng <strong>BOT-{form.batchCode}</strong> ({totalIncomingMl} ml). Tổng dung tích kho của sản phẩm sẽ tăng từ <strong>{currentProductTotalMl} ml → {Math.round((currentProductTotalMl + totalIncomingMl) * 1000) / 1000} ml</strong>. Nếu sau này hủy lô này, các lô khác của cùng sản phẩm vẫn an toàn.
        </div>
      )}
    </>}
    {mode === 'adjust' && <>
      <label className="full">Chai nước hoa<select required value={form.bottleId} onChange={(event) => setForm({ ...form, bottleId: event.target.value })}><option value="">— Chọn chai —</option>{bottles.map((bottle) => <option key={bottle.id} value={bottle.id}>{bottle.bottleCode} · {productNameOf(bottle.productId)} · Còn {bottle.currentQuantity} ml</option>)}</select></label>
      <label className="full">Dung tích thực tế (ml)<input required type="number" min="0" step="0.001" value={form.quantity} onChange={(event) => setForm({ ...form, quantity: event.target.value })} /></label>
      <label className="full">Lý do điều chỉnh<textarea required maxLength={500} value={form.reason} onChange={(event) => setForm({ ...form, reason: event.target.value })} /></label>
    </>}
    {error && <div className="error-box full">{error}</div>}<div className="modal-actions full"><button type="button" onClick={close}>Hủy</button><button className="primary" disabled={saving}>{saving ? 'Đang xử lý…' : 'Xác nhận'}</button></div>
  </form></Modal>
}

export function MaintenanceForm({ ticket, prefill, hideSlotSelect = false, tenantId, principal, close, saved }: { ticket?: MaintenanceTicket; prefill?: { machineId?: number; title?: string; description?: string; category?: string; priority?: string }; hideSlotSelect?: boolean; tenantId: number; principal: Principal; close: () => void; saved: () => void }) {
  const initialCategory = ticket?.category ?? prefill?.category ?? 'NOZZLE_CLOG'
  const isPresetCategory = MAINTENANCE_CATEGORIES.some(([code]) => code === initialCategory && code !== 'OTHER')
  const [form, setForm] = useState({
    machineId: String(ticket?.machineId ?? prefill?.machineId ?? ''),
    slotId: ticket?.slotId ? String(ticket.slotId) : '',
    title: ticket?.title ?? prefill?.title ?? '',
    description: ticket?.description ?? prefill?.description ?? '',
    categoryPreset: isPresetCategory ? initialCategory : 'OTHER',
    customCategory: isPresetCategory ? '' : initialCategory,
    priority: ticket?.priority ?? prefill?.priority ?? 'MEDIUM',
  })
  const [machines, setMachines] = useState<Machine[]>([])
  const [slots, setSlots] = useState<Slot[]>([])
  const [loadingOptions, setLoadingOptions] = useState(!ticket)
  const [error, setError] = useState(''); const [saving, setSaving] = useState(false)

  useEffect(() => {
    if (ticket) return
    let active = true
    setLoadingOptions(true)
    void backend.machines(tenantId).catch(() => []).then((machineList) => {
      if (!active) return
      setMachines(machineList)
      setForm((current) => ({
        ...current,
        machineId: current.machineId || (machineList[0] ? String(machineList[0].id) : ''),
      }))
    }).finally(() => { if (active) setLoadingOptions(false) })
    return () => { active = false }
  }, [tenantId, ticket])

  useEffect(() => {
    if (ticket || hideSlotSelect || !form.machineId) { setSlots([]); return }
    let active = true
    void backend.slots(Number(form.machineId)).catch(() => []).then((slotList) => {
      if (active) setSlots(slotList)
    })
    return () => { active = false }
  }, [form.machineId, ticket, hideSlotSelect])

  async function submit(event: FormEvent) {
    event.preventDefault(); setSaving(true); setError('')
    const finalCategory = form.categoryPreset === 'OTHER' ? form.customCategory.trim() : form.categoryPreset
    if (!finalCategory) { setError('Vui lòng chọn hoặc nhập danh mục bảo trì.'); setSaving(false); return }
    const common = { title: form.title.trim(), description: form.description.trim(), category: finalCategory, priority: form.priority }
    try {
      if (ticket) await backend.updateMaintenance(ticket.id, tenantId, common)
      else {
        const selectedMachine = machines.find((m) => String(m.id) === form.machineId)
        const locationId = selectedMachine ? numberOrNull(String(selectedMachine.locationId ?? '')) : null
        await backend.createMaintenance({
          tenantId,
          machineId: Number(form.machineId),
          ...(locationId ? { locationId } : {}),
          slotId: hideSlotSelect ? null : numberOrNull(form.slotId),
          ...common,
          reportedByActorId: principal.id,
        })
      }
      saved(); close()
    } catch (reason) { setError(errorText(reason)) } finally { setSaving(false) }
  }

  return <Modal title={ticket ? `Cập nhật phiếu #${ticket.id}` : 'Tạo phiếu bảo trì'} close={close}><form className="form-grid" onSubmit={submit}>
    {!ticket && (
      <>
        <label className={hideSlotSelect ? 'full' : undefined}>
          Máy Kiosk
          <select required value={form.machineId} disabled={loadingOptions} onChange={(event) => setForm({ ...form, machineId: event.target.value, slotId: '' })}>
            <option value="">{loadingOptions ? 'Đang tải danh sách máy…' : '— Chọn máy Kiosk —'}</option>
            {machines.map((machine) => (
              <option key={machine.id} value={String(machine.id)}>
                #{machine.id} · {machine.name} ({machine.serialNumber})
              </option>
            ))}
          </select>
        </label>
        {!hideSlotSelect && (
          <label>
            Đầu phun liên quan (tùy chọn)
            <select value={form.slotId} disabled={!form.machineId} onChange={(event) => setForm({ ...form, slotId: event.target.value })}>
              <option value="">— Toàn máy / không chỉ định đầu phun —</option>
              {slots.map((slot) => (
                <option key={slot.id} value={String(slot.id)}>
                  Đầu phun #{slot.slotNumber} · {slot.slotCode} {slot.productId ? `(SP #${slot.productId})` : '(Trống)'}
                </option>
              ))}
            </select>
          </label>
        )}
      </>
    )}
    <label className="full">Tiêu đề<input required placeholder="VD: Đầu phun #1 không ra hương / kiểm tra van phun" value={form.title} onChange={(event) => setForm({ ...form, title: event.target.value })} /></label>
    <label className="full">Mô tả chi tiết<textarea required placeholder="Mô tả hiện tượng, mã cảnh báo liên quan và bước cần kiểm tra…" value={form.description} onChange={(event) => setForm({ ...form, description: event.target.value })} /></label>
    <label>
      Danh mục sự cố
      <select value={form.categoryPreset} onChange={(event) => setForm({ ...form, categoryPreset: event.target.value })}>
        {MAINTENANCE_CATEGORIES.map(([code, label]) => <option key={code} value={code}>{label}</option>)}
      </select>
    </label>
    <label>Ưu tiên<select value={form.priority} onChange={(event) => setForm({ ...form, priority: event.target.value })}><option value="LOW">Thấp</option><option value="MEDIUM">Trung bình</option><option value="HIGH">Cao</option><option value="URGENT">Khẩn cấp</option></select></label>
    {form.categoryPreset === 'OTHER' && <label className="full">Nhập tên danh mục<input required value={form.customCategory} onChange={(event) => setForm({ ...form, customCategory: event.target.value })} placeholder="VD: CALIBRATION" /></label>}
    {error && <div className="error-box full">{error}</div>}
    <div className="modal-actions full"><button type="button" onClick={close}>Hủy</button><button className="primary" disabled={saving}>{saving ? 'Đang lưu…' : 'Lưu phiếu'}</button></div>
  </form></Modal>
}

export function InventoryWorkflowForm({ tenantId, principal, bottles, prefill, close, saved }: { tenantId: number; principal: Principal; bottles: Bottle[]; prefill?: InventoryWorkflowPrefill; close: () => void; saved: () => void }) {
  const [mode, setMode] = useState<'refill' | 'install' | 'replace'>(prefill?.mode ?? 'refill')
  const [form, setForm] = useState({
    bottleId: '',
    oldBottleId: prefill?.oldBottleId ? String(prefill.oldBottleId) : '',
    newBottleId: '',
    machineId: prefill?.machineId ? String(prefill.machineId) : '',
    slotId: prefill?.slotId ? String(prefill.slotId) : '',
    quantity: '',
    oldQuantity: '',
    reason: prefill?.mode === 'replace' ? 'Thay chai mới trên đầu phun Kiosk' : '',
  })
  const [machines, setMachines] = useState<Machine[]>([])
  const [slots, setSlots] = useState<Slot[]>([])
  const [products, setProducts] = useState<Product[]>([])
  const [error, setError] = useState(''); const [saving, setSaving] = useState(false)

  useEffect(() => {
    let active = true
    void backend.machines(tenantId).then((list) => { if (active) setMachines(list) }).catch(() => undefined)
    void backend.products(tenantId).then((list) => { if (active) setProducts(list) }).catch(() => undefined)
    return () => { active = false }
  }, [tenantId])

  useEffect(() => {
    if (!form.machineId) { setSlots([]); return }
    let active = true
    void backend.slots(Number(form.machineId)).then((list) => { if (active) setSlots(list) }).catch(() => undefined)
    return () => { active = false }
  }, [form.machineId])

  async function submit(event: FormEvent) {
    event.preventDefault(); setError(''); setSaving(true)
    try {
      if (mode === 'refill') await backend.refillBottle({ tenantId, bottleId: Number(form.bottleId), refillQuantity: Number(form.quantity), actorId: principal.id, reason: form.reason.trim() })
      if (mode === 'install') await backend.installBottle({ tenantId, bottleId: Number(form.bottleId), machineId: Number(form.machineId), slotId: Number(form.slotId), actorId: principal.id, measuredQuantityBefore: Number(form.quantity) })
      if (mode === 'replace') await backend.replaceBottle({ tenantId, oldBottleId: Number(form.oldBottleId), newBottleId: Number(form.newBottleId), actorId: principal.id, reason: form.reason.trim(), oldBottleMeasuredQuantityAfter: Number(form.oldQuantity), newBottleMeasuredQuantityBefore: Number(form.quantity) })
      saved(); close()
    } catch (reason) { setError(errorText(reason)) } finally { setSaving(false) }
  }
  const productNameOf = (productId?: number | string | null) => {
    if (!productId) return 'Chưa gắn SP'
    const found = products.find((p) => String(p.id) === String(productId))
    return found ? found.name : `SP #${productId}`
  }
  const selectedSlot = slots.find((s) => String(s.id) === form.slotId) ?? null
  const selectedOldBottle = bottles.find((b) => String(b.id) === form.oldBottleId) ?? null
  const targetProductId = mode === 'install'
    ? (selectedSlot?.productId ?? null)
    : mode === 'replace'
      ? (selectedOldBottle?.productId ?? null)
      : null
  const matchingAvailableBottles = bottles.filter((bottle) =>
    bottle.status.toUpperCase() === 'AVAILABLE'
    && Number(bottle.currentQuantity ?? 0) > 0
    && (targetProductId == null || String(bottle.productId) === String(targetProductId))
  )
  const bottleOptions = bottles.map((bottle) => <option key={bottle.id} value={bottle.id}>{productNameOf(bottle.productId)} · {bottle.bottleCode} · Còn {bottle.currentQuantity} ml ({bottle.status})</option>)
  const availableBottleOptions = matchingAvailableBottles.map((bottle) => <option key={bottle.id} value={bottle.id}>{productNameOf(bottle.productId)} · {bottle.bottleCode} · Còn {bottle.currentQuantity} ml</option>)
  const selectedRefillBottle = mode === 'refill' ? bottles.find((b) => String(b.id) === form.bottleId) ?? null : null
  const refillWarehouseSources = selectedRefillBottle
    ? bottles.filter((b) => b.id !== selectedRefillBottle.id && b.productId === selectedRefillBottle.productId && b.status.toUpperCase() === 'AVAILABLE' && Number(b.currentQuantity ?? 0) > 0)
    : []
  const refillWarehouseMl = Math.round(refillWarehouseSources.reduce((sum, b) => sum + Number(b.currentQuantity ?? 0), 0) * 1000) / 1000
  return <Modal title="Nạp thêm, lắp hoặc thay chai" close={close}><form className="form-grid" onSubmit={submit}>
    <label className="full">Nghiệp vụ<select value={mode} onChange={(event) => setMode(event.target.value as typeof mode)}><option value="refill">Nạp thêm dung dịch vào chai</option><option value="install">Lắp chai vào máy/đầu phun</option><option value="replace">Thay chai cũ bằng chai mới</option></select></label>
    {mode === 'refill' && <>
      <label className="full">Chai cần nạp thêm<select required value={form.bottleId} onChange={(event) => setForm({ ...form, bottleId: event.target.value })}><option value="">Chọn chai</option>{bottleOptions}</select></label>
      {selectedRefillBottle && ['INSTALLED', 'NEARLY_EMPTY'].includes(selectedRefillBottle.status.toUpperCase()) && (
        <div className="full" style={{ padding: '10px 12px', borderRadius: 8, background: refillWarehouseMl > 0 ? '#f4f8f5' : '#fff5f5', border: `1px solid ${refillWarehouseMl > 0 ? '#cfe3d5' : '#f1c4c4'}`, fontSize: 13 }}>
          Tồn kho sẵn sàng cùng sản phẩm: <strong>{refillWarehouseMl} ml</strong> ({refillWarehouseSources.length} chai). Khi nạp, hệ thống tự động trừ hao lượng tương ứng từ kho và ghi nhận biến động xuất kho.
        </div>
      )}
    </>}
    {mode === 'install' && (
      <>
        <label className="full">Chai sẵn sàng trong kho<select required value={form.bottleId} onChange={(event) => { const b = bottles.find((item) => String(item.id) === event.target.value); setForm({ ...form, bottleId: event.target.value, quantity: b ? String(b.currentQuantity) : form.quantity }) }}><option value="">Chọn chai khả dụng</option>{availableBottleOptions}</select></label>
        <label>Máy Kiosk<select required value={form.machineId} onChange={(event) => setForm({ ...form, machineId: event.target.value, slotId: '' })}><option value="">Chọn máy Kiosk</option>{machines.map((m) => <option key={m.id} value={m.id}>#{m.id} · {m.name}</option>)}</select></label>
        <label>Đầu phun (Slot)<select required value={form.slotId} disabled={!form.machineId} onChange={(event) => setForm({ ...form, slotId: event.target.value })}><option value="">Chọn đầu phun</option>{slots.map((s) => <option key={s.id} value={s.id}>Đầu phun #{s.slotNumber} · {s.slotCode} {s.productId ? `(SP #${s.productId})` : '(Trống)'}</option>)}</select></label>
      </>
    )}
    {mode === 'replace' && (
      <>
        <label>Chai cũ đang lắp<select required value={form.oldBottleId} onChange={(event) => { const b = bottles.find((item) => String(item.id) === event.target.value); setForm({ ...form, oldBottleId: event.target.value, oldQuantity: b ? String(b.currentQuantity) : form.oldQuantity }) }}><option value="">Chọn chai cũ</option>{bottleOptions}</select></label>
        <label>Chai mới trong kho<select required value={form.newBottleId} onChange={(event) => { const b = bottles.find((item) => String(item.id) === event.target.value); setForm({ ...form, newBottleId: event.target.value, quantity: b ? String(b.currentQuantity) : form.quantity }) }}><option value="">Chọn chai mới</option>{availableBottleOptions}</select></label>
        <label>Lượng còn lại chai cũ (ml)<input required min="0" step="0.001" type="number" value={form.oldQuantity} onChange={(event) => setForm({ ...form, oldQuantity: event.target.value })} /></label>
      </>
    )}
    <label>{mode === 'refill' ? 'Lượng nạp thêm (ml)' : 'Lượng đo chai mới trước khi lắp (ml)'}<input required min="0.001" step="0.001" type="number" value={form.quantity} onChange={(event) => setForm({ ...form, quantity: event.target.value })} /></label>
    {mode !== 'install' && <label className="full">Lý do<textarea required maxLength={500} value={form.reason} onChange={(event) => setForm({ ...form, reason: event.target.value })} /></label>}
    {error && <div className="error-box full">{error}</div>}<div className="modal-actions full"><button type="button" onClick={close}>Hủy</button><button className="primary" disabled={saving}>{saving ? 'Đang xử lý…' : 'Xác nhận nghiệp vụ'}</button></div>
  </form></Modal>
}

export type InventoryDisposeTarget =
  | { kind: 'BATCH'; item: InventoryBatch }
  | { kind: 'BOTTLE'; item: Bottle }

export function InventoryDisposeForm({ target, principal, close, saved }: { target: InventoryDisposeTarget; principal: Principal; close: () => void; saved: (message: string) => void }) {
  const isBatch = target.kind === 'BATCH'
  const [targetStatus, setTargetStatus] = useState<'DAMAGED' | 'EXPIRED'>('DAMAGED')
  const [preset, setPreset] = useState('')
  const [reason, setReason] = useState('')
  const [error, setError] = useState('')
  const [saving, setSaving] = useState(false)
  const presets = isBatch
    ? ['Lô hàng bị lỗi chất lượng từ nhà cung cấp', 'Lô hàng bị hư hỏng trong quá trình vận chuyển', 'Lô hàng hết hạn / không đạt tiêu chuẩn bảo quản']
    : ['Chai bị nứt vỡ / hư hỏng', 'Vỏ chai bị trầy xước, móp méo không đạt thẩm mỹ', 'Rò rỉ dung dịch / hỏng đầu vòi', 'Chai đã hết hạn sử dụng']

  async function submit(event: FormEvent) {
    event.preventDefault()
    const finalReason = reason.trim()
    if (!finalReason) { setError('Vui lòng nhập lý do hủy.'); return }
    setSaving(true); setError('')
    try {
      if (isBatch) {
        await backend.disposeBatch(target.item.id, { tenantId: target.item.tenantId, actorId: principal.id, reason: finalReason })
        saved(`Đã hủy lô hàng ${target.item.batchCode} và các chai thuộc lô.`)
      } else {
        await backend.disposeBottle(target.item.id, { tenantId: target.item.tenantId, actorId: principal.id, reason: finalReason, targetStatus })
        saved(`Đã hủy chai nước hoa ${target.item.bottleCode}.`)
      }
      close()
    } catch (err) {
      setError(errorText(err))
    } finally {
      setSaving(false)
    }
  }

  return (
    <Modal title={isBatch ? `Hủy lô hàng ${target.item.batchCode}` : `Hủy / báo hư chai ${target.item.bottleCode}`} close={close}>
      <form className="form-grid" onSubmit={submit}>
        <p className="full" style={{ margin: 0, color: '#6e7872', lineHeight: 1.5 }}>
          {isBatch
            ? 'Hủy lô hàng sẽ chuyển trạng thái lô sang Đã hủy và tự động hủy (đưa tồn về 0 ml) toàn bộ các chai nước hoa còn lại thuộc lô này.'
            : 'Hủy chai nước hoa sẽ đưa dung tích còn lại về 0 ml, tự động tháo khỏi đầu phun (nếu đang lắp) và ghi nhận biến động kho.'}
        </p>
        {!isBatch && (
          <label className="full">
            Phân loại trạng thái sau khi hủy
            <select value={targetStatus} onChange={(event) => setTargetStatus(event.target.value as 'DAMAGED' | 'EXPIRED')}>
              <option value="DAMAGED">Hư hỏng / lỗi vỏ / trầy xước</option>
              <option value="EXPIRED">Hết hạn sử dụng</option>
            </select>
          </label>
        )}
        <label className="full">
          Chọn nhanh lý do phổ biến
          <select value={preset} onChange={(event) => { setPreset(event.target.value); if (event.target.value) setReason(event.target.value) }}>
            <option value="">-- Tự nhập lý do bên dưới --</option>
            {presets.map((text) => <option key={text} value={text}>{text}</option>)}
          </select>
        </label>
        <label className="full">
          Lý do hủy chi tiết
          <textarea required maxLength={500} placeholder="Ví dụ: Vỏ chai trầy xước nặng khi kiểm kho, lô hàng bị lỗi mùi..." value={reason} onChange={(event) => setReason(event.target.value)} />
        </label>
        {error && <div className="error-box full">{error}</div>}
        <div className="modal-actions full">
          <button type="button" onClick={close}>Đóng</button>
          <button className="primary" disabled={saving}>{saving ? 'Đang xử lý…' : isBatch ? 'Xác nhận hủy lô' : 'Xác nhận hủy chai'}</button>
        </div>
      </form>
    </Modal>
  )
}

const CHECKLIST_TEMPLATES: Array<{ label: string; items: Array<{ itemName: string; description: string; required: boolean }> }> = [
  {
    label: 'Bộ chuẩn 3 bước',
    items: [
      { itemName: 'Kiểm tra phần cứng & nguồn', description: 'Kiểm tra nguồn điện, bo ESP32, bơm và dây dẫn', required: true },
      { itemName: 'Vệ sinh đầu phun & đường ống', description: 'Làm sạch cặn tinh dầu tại vòi phun và đường dẫn', required: true },
      { itemName: 'Hiệu chuẩn lưu lượng phun', description: 'Kiểm tra định mức ml/lượt phun đúng cấu hình', required: true },
    ],
  },
  {
    label: 'Nghẹt / không phun',
    items: [
      { itemName: 'Kiểm tra bơm & đường ống', description: 'Kiểm tra áp suất bơm và độ kín ống dẫn dung dịch', required: true },
      { itemName: 'Thông & vệ sinh đầu phun', description: 'Làm sạch cặn tắc tại vòi phun bị lỗi', required: true },
      { itemName: 'Kiểm tra chai & mức dung dịch', description: 'Xác nhận chai lắp chặt và còn đủ nước hoa', required: true },
    ],
  },
  {
    label: 'Mất kết nối ESP32',
    items: [
      { itemName: 'Kiểm tra nguồn & tín hiệu Wi-Fi', description: 'Xác nhận nguồn cấp ổn định và sóng Wi-Fi tại điểm đặt', required: true },
      { itemName: 'Khởi động lại ESP32 & kiểm tra heartbeat', description: 'Xác nhận máy trở lại trạng thái ONLINE trên hệ thống', required: true },
    ],
  },
]

const POST_TEST_STATUS_LABELS: Record<string, string> = {
  REQUESTED: 'Đang chờ kết quả',
  PENDING: 'Đang chờ kết quả',
  IN_PROGRESS: 'Đang kiểm thử',
  PASSED: 'Đạt',
  FAILED: 'Không đạt',
}

const REPAIR_RESULT_LABELS: Record<string, string> = {
  SUCCESS: 'Hoàn thành',
  PARTIAL: 'Hoàn thành một phần',
  FAILED: 'Không thành công',
}

export function MaintenanceWorkflowForm({ ticket, tenantId, principal, close, saved }: { ticket: MaintenanceTicket; tenantId: number; principal: Principal; close: () => void; saved: () => void }) {
  const [history, setHistory] = useState<MaintenanceHistory | null>(null); const [error, setError] = useState(''); const [notice, setNotice] = useState(''); const [busy, setBusy] = useState(false)
  const [technicians, setTechnicians] = useState<Account[]>([])
  const [techPickerOpen, setTechPickerOpen] = useState(false)
  const [techSearch, setTechSearch] = useState('')
  const [techLoading, setTechLoading] = useState(false)
  const [check, setCheck] = useState({ itemName: '', description: '', required: true })
  const [completingItemId, setCompletingItemId] = useState<number | null>(null)
  const [completeNote, setCompleteNote] = useState('')
  const [editingItemId, setEditingItemId] = useState<number | null>(null)
  const [editCheck, setEditCheck] = useState({ itemName: '', description: '', required: true })
  const [deletingItemId, setDeletingItemId] = useState<number | null>(null)
  const [repair, setRepair] = useState({ diagnosticResult: '', correctiveAction: '', replacedPart: '', repairResult: 'SUCCESS' })
  const [completionNote, setCompletionNote] = useState('Đã hoàn thành toàn bộ công việc bảo trì')
  const load = useCallback(async () => { try { setHistory(await backend.maintenanceHistory(ticket.id, tenantId)) } catch (reason) { setError(errorText(reason)) } }, [ticket.id, tenantId])
  const loadTechnicians = useCallback(async () => {
    setTechLoading(true)
    try {
      const list = await backend.technicians()
      setTechnicians(list)
    } catch {
      const isPlatform = principal.roles.includes('PLATFORM_SUPER_ADMIN')
      if (principal.grants.includes('BRAND_USER_MANAGE')) {
        try {
          const fallback = await backend.users(isPlatform, tenantId)
          setTechnicians(fallback.filter((acc) => acc.active && !acc.locked && acc.roles.includes('TECHNICIAN')))
        } catch { /* ignore */ }
      }
    } finally {
      setTechLoading(false)
    }
  }, [principal.roles, principal.grants, tenantId])
  useEffect(() => {
    void load()
    void loadTechnicians()
  }, [load, loadTechnicians])
  async function run(job: () => Promise<unknown>, message: string) { setBusy(true); setError(''); setNotice(''); try { await job(); await load(); setNotice(message); saved() } catch (reason) { setError(errorText(reason)) } finally { setBusy(false) } }
  const isAdmin = principal.roles.includes('PLATFORM_SUPER_ADMIN') || principal.roles.includes('BRAND_ADMIN')
  const isOps = principal.roles.includes('OPERATIONS_MANAGER')
  const isTech = principal.roles.includes('TECHNICIAN')
  const ticketStatus = history?.ticket.status ?? ticket.status
  const ticketClosed = ticketStatus === 'COMPLETED' || ticketStatus === 'CANCELLED'
  const isWaitingOpsClose = ticketStatus === 'READY_FOR_TEST'
  const isReadOnlyReview = ticketClosed || isWaitingOpsClose
  const reportedById = history?.ticket.reportedByActorId ?? ticket.reportedByActorId
  const assignedTechId = history?.ticket.assignedToActorId ?? ticket.assignedToActorId
  const isTechCreated = Boolean(reportedById && assignedTechId && reportedById === assignedTechId)
  const canApprove = isOps && !(history?.ticket.approved ?? ticket.approved) && !isReadOnlyReview
  const canAssign = isOps && !isReadOnlyReview && !isTechCreated
  const canTechAct = isTech && !isReadOnlyReview
  const canAddChecklist = !isReadOnlyReview && (isTech || (isOps && !isTechCreated))
  const canTest = !isReadOnlyReview && isTech
  const approved = history?.ticket.approved ?? ticket.approved ?? false
  const assignedTech = technicians.find((t) => t.id === assignedTechId)
  const filteredTechnicians = technicians.filter((tech) => {
    const q = techSearch.trim().toLowerCase()
    if (!q) return true
    return [tech.fullName, tech.username, tech.email, String(tech.id)].some((v) => String(v ?? '').toLowerCase().includes(q))
  })
  const checklistItems = history?.checklist ?? []
  const completedChecklistCount = checklistItems.filter((item) => item.completed).length
  const incompleteRequiredCount = checklistItems.filter((item) => item.required && !item.completed).length
  const checklistPct = checklistItems.length ? Math.round((completedChecklistCount / checklistItems.length) * 100) : 0
  const postTests = history?.postMaintenanceTests ?? []
  const latestPostTest = postTests.length ? postTests[postTests.length - 1] : null
  const hasPassedPostTest = latestPostTest?.status === 'PASSED'
  const isAcknowledged = Boolean(history?.ticket.acknowledgedAt ?? ticket.acknowledgedAt)
    || ['IN_PROGRESS', 'READY_FOR_TEST', 'COMPLETED', 'CANCELLED'].includes(ticketStatus)

  async function applyChecklistTemplate(template: typeof CHECKLIST_TEMPLATES[number]) {
    await run(async () => {
      for (const item of template.items) {
        await backend.createChecklistItem(ticket.id, tenantId, item.itemName, item.description, item.required)
      }
    }, `Đã áp dụng bộ checklist "${template.label}".`)
  }

  return <><Modal title={`${isAdmin ? 'Theo dõi' : 'Quy trình'} bảo trì #${ticket.id}`} close={close}><div className="workflow-grid">
    <section>
      <h4>Thông tin, phê duyệt & phân công</h4>
      <div className="workflow-item">
        <span><strong>{ticket.title}</strong><small>Máy #{ticket.machineId}{!approved && !isTech ? ' · Chờ chấp nhận' : ''} · Kỹ thuật viên: {assignedTech ? `${assignedTech.fullName} (#${assignedTech.id})` : (assignedTechId ? `#${assignedTechId}` : 'Chưa phân công')}</small></span>
        <div className="actions">
          {approved ? null : canApprove ? <button className="primary" disabled={busy} onClick={() => void run(() => backend.approveMaintenance(ticket.id, tenantId, principal.id, 'Đã chấp nhận phiếu bảo trì'), 'Đã chấp nhận phiếu bảo trì.')}>Chấp nhận phiếu</button> : !isTech ? <span className="badge pending">Chờ chấp nhận</span> : null}
          {canAssign && (assignedTechId ? (
            <span className="badge active">Đã phân công: {assignedTech ? `${assignedTech.fullName || assignedTech.username} (#${assignedTech.id})` : `#${assignedTechId}`}</span>
          ) : (
            <button type="button" className="primary" disabled={busy} onClick={() => { setTechSearch(''); setTechPickerOpen(true); if (!technicians.length) void loadTechnicians() }}>Phân công kỹ thuật viên</button>
          ))}
          {canTechAct && !ticketClosed && !isAcknowledged && (
            <button type="button" className="primary" disabled={busy} onClick={() => void run(() => backend.acknowledgeMaintenance(ticket.id, tenantId, principal.id), 'Đã xác nhận nhận việc.')}>Xác nhận nhận việc</button>
          )}
        </div>
      </div>
    </section>
    <section>
      <div className="checklist-head">
        <h4>Checklist bắt buộc ({completedChecklistCount}/{checklistItems.length} hoàn thành)</h4>
        {checklistItems.length > 0 && <span className="checklist-pct">{checklistPct}%</span>}
      </div>
      {checklistItems.length > 0 && (
        <div className="checklist-progress" aria-hidden="true"><i style={{ width: `${checklistPct}%` }} /></div>
      )}
      {canAddChecklist && (
        <div className="checklist-presets">
          <span>Áp dụng mẫu nhanh:</span>
          {CHECKLIST_TEMPLATES.map((tpl) => (
            <button key={tpl.label} type="button" disabled={busy} onClick={() => void applyChecklistTemplate(tpl)}>＋ {tpl.label}</button>
          ))}
        </div>
      )}
      {checklistItems.length ? checklistItems.map((item) => (
        <div className="checklist-row" key={item.id}>
          <div className="workflow-item">
            <span>
              <strong>{item.completed ? '✓ ' : ''}{item.itemName}</strong>
              <small>{item.description || 'Không có mô tả'}{item.required ? '' : ' · Không bắt buộc'}{item.resultNote ? ` · Kết quả: ${item.resultNote}` : ''}</small>
            </span>
            <div className="actions">
              {item.completed ? (
                <span className="badge success">Đã hoàn thành</span>
              ) : (
                <>
                  {canTechAct && !ticketClosed ? (
                    <button type="button" className="primary" disabled={busy} onClick={() => { setEditingItemId(null); setDeletingItemId(null); setCompletingItemId(item.id); setCompleteNote('Đạt yêu cầu') }}>Hoàn thành</button>
                  ) : (
                    <span className="badge pending">Chưa hoàn thành</span>
                  )}
                  {canAddChecklist && (
                    <>
                      <button type="button" disabled={busy} onClick={() => { setCompletingItemId(null); setDeletingItemId(null); setEditingItemId(item.id); setEditCheck({ itemName: item.itemName, description: item.description ?? '', required: item.required }) }}>Sửa</button>
                      <button type="button" className="danger" disabled={busy} onClick={() => { setCompletingItemId(null); setEditingItemId(null); setDeletingItemId(item.id) }}>Xóa</button>
                    </>
                  )}
                </>
              )}
            </div>
          </div>
          {canTechAct && !ticketClosed && !item.completed && completingItemId === item.id && (
            <div className="checklist-inline-complete">
              <div className="checklist-quick-notes">
                <button type="button" onClick={() => setCompleteNote('Đạt yêu cầu')}>Đạt yêu cầu</button>
                <button type="button" onClick={() => setCompleteNote('Đã vệ sinh / khắc phục xong')}>Đã vệ sinh / khắc phục xong</button>
              </div>
              <div className="inline-form">
                <input autoFocus placeholder="Ghi chú kết quả kiểm tra…" value={completeNote} onChange={(event) => setCompleteNote(event.target.value)} />
                <button type="button" className="primary" disabled={busy || !completeNote.trim()} onClick={() => { const note = completeNote.trim(); setCompletingItemId(null); void run(() => backend.completeChecklistItem(ticket.id, item.id, tenantId, principal.id, note), 'Đã hoàn thành bước checklist.') }}>Lưu</button>
                <button type="button" onClick={() => setCompletingItemId(null)}>Hủy</button>
              </div>
            </div>
          )}
          {canAddChecklist && !item.completed && editingItemId === item.id && (
            <div className="checklist-inline-complete">
              <div className="inline-form">
                <input autoFocus placeholder="Tên bước kiểm tra" value={editCheck.itemName} onChange={(event) => setEditCheck({ ...editCheck, itemName: event.target.value })} />
                <input placeholder="Mô tả (tùy chọn)" value={editCheck.description} onChange={(event) => setEditCheck({ ...editCheck, description: event.target.value })} />
                <label className="check" style={{ whiteSpace: 'nowrap', fontSize: 12 }}>
                  <input type="checkbox" checked={editCheck.required} onChange={(event) => setEditCheck({ ...editCheck, required: event.target.checked })} />
                  Bắt buộc
                </label>
                <button type="button" className="primary" disabled={busy || !editCheck.itemName.trim()} onClick={() => { const name = editCheck.itemName.trim(); const desc = editCheck.description.trim(); const req = editCheck.required; setEditingItemId(null); void run(() => backend.updateChecklistItem(ticket.id, item.id, tenantId, name, desc, req), 'Đã cập nhật bước checklist.') }}>Lưu</button>
                <button type="button" onClick={() => setEditingItemId(null)}>Hủy</button>
              </div>
            </div>
          )}
          {canAddChecklist && !item.completed && deletingItemId === item.id && (
            <div className="checklist-inline-complete">
              <div className="inline-form">
                <span style={{ fontSize: 12.5, color: '#991b1b', flex: 1 }}>Xác nhận xóa bước "{item.itemName}"?</span>
                <button type="button" className="danger" disabled={busy} onClick={() => { setDeletingItemId(null); void run(() => backend.deleteChecklistItem(ticket.id, item.id, tenantId), 'Đã xóa bước checklist.') }}>Xác nhận xóa</button>
                <button type="button" onClick={() => setDeletingItemId(null)}>Hủy</button>
              </div>
            </div>
          )}
        </div>
      )) : <small style={{ color: '#6e7872' }}>Chưa có bước kiểm tra nào. Chọn nhanh bộ mẫu ở trên hoặc tự thêm bước bên dưới.</small>}
      {canAddChecklist && <div className="inline-form"><input placeholder="Tên bước kiểm tra tùy chỉnh" value={check.itemName} onChange={(event) => setCheck({ ...check, itemName: event.target.value })} /><input placeholder="Mô tả (tùy chọn)" value={check.description} onChange={(event) => setCheck({ ...check, description: event.target.value })} /><button type="button" disabled={busy || !check.itemName.trim()} onClick={() => { const name = check.itemName.trim(); const desc = check.description.trim(); setCheck({ itemName: '', description: '', required: true }); void run(() => backend.createChecklistItem(ticket.id, tenantId, name, desc, check.required), 'Đã thêm bước checklist.') }}>＋ Thêm bước</button></div>}
    </section>
    <section>
      <h4>Kiểm thử xịt sau bảo trì</h4>
      {canTest && <button disabled={busy} onClick={() => void run(() => backend.requestPostMaintenanceTest(ticket.id, tenantId, principal.id), 'Đã gửi yêu cầu kiểm thử xịt.')}>Yêu cầu kiểm thử xịt có kiểm soát</button>}
      {history?.postMaintenanceTests.length ? history.postMaintenanceTests.map((test) => <div className="workflow-item" key={test.id}>
        <span><strong>{POST_TEST_STATUS_LABELS[test.status] ?? test.status}</strong><small>{test.externalTestId} · {test.resultMessage || 'Đang chờ kết quả'}</small></span>
        {canTest && test.status !== 'PASSED' && test.status !== 'FAILED' && (
          <div style={{ display: 'flex', gap: 6, flexShrink: 0 }}>
            <button type="button" className="primary" disabled={busy} onClick={() => void run(() => backend.recordPostMaintenanceTestResult({ tenantId, externalTestId: test.externalTestId, status: 'PASSED', resultMessage: 'Kiểm thử sau bảo trì đạt yêu cầu' }), 'Đã xác nhận kiểm thử sau bảo trì ĐẠT.')}>Đạt</button>
            <button type="button" className="danger" disabled={busy} onClick={() => void run(() => backend.recordPostMaintenanceTestResult({ tenantId, externalTestId: test.externalTestId, status: 'FAILED', resultMessage: 'Kiểm thử sau bảo trì chưa đạt' }), 'Đã ghi nhận kiểm thử KHÔNG ĐẠT.')}>Không đạt</button>
          </div>
        )}
      </div>) : <small style={{ color: '#6e7872' }}>Chưa có lần kiểm thử xịt nào.</small>}
    </section>
    <section>
      <h4>Kết quả sửa chữa</h4>
      {canTechAct && !ticketClosed && !isWaitingOpsClose && <div className="compact-form"><textarea placeholder="Kết quả chẩn đoán" value={repair.diagnosticResult} onChange={(event) => setRepair({ ...repair, diagnosticResult: event.target.value })} /><textarea placeholder="Hành động sửa chữa (tùy chọn)" value={repair.correctiveAction} onChange={(event) => setRepair({ ...repair, correctiveAction: event.target.value })} /><input placeholder="Linh kiện thay thế (tùy chọn)" value={repair.replacedPart} onChange={(event) => setRepair({ ...repair, replacedPart: event.target.value })} /><select value={repair.repairResult} onChange={(event) => setRepair({ ...repair, repairResult: event.target.value })}><option value="SUCCESS">Hoàn thành</option><option value="PARTIAL">Hoàn thành một phần</option><option value="FAILED">Không thành công</option></select><button type="button" className="primary" disabled={busy} onClick={() => { if (!hasPassedPostTest) { setNotice(''); setError('Yêu cầu kiểm thử xịt trước khi ghi kết quả'); return } if (!repair.diagnosticResult.trim()) { setNotice(''); setError('Vui lòng nhập kết quả chẩn đoán.'); return } void run(() => backend.createRepairLog(ticket.id, { tenantId, diagnosedByActorId: principal.id, diagnosticResult: repair.diagnosticResult.trim(), correctiveAction: repair.correctiveAction.trim() || 'Không có ghi chú thêm', replacedPart: repair.replacedPart.trim() || null, repairResult: repair.repairResult }), 'Đã ghi kết quả sửa chữa.') }}>Ghi kết quả</button></div>}
      {history?.repairLogs.length ? history.repairLogs.map((log) => <div className="workflow-item" key={log.id}><span><strong>{REPAIR_RESULT_LABELS[log.repairResult] ?? log.repairResult}</strong><small>{log.diagnosticResult}{log.correctiveAction && log.correctiveAction !== 'Không có ghi chú thêm' ? ` · ${log.correctiveAction}` : ''}</small></span></div>) : <small style={{ color: '#6e7872' }}>Chưa có nhật ký sửa chữa.</small>}
    </section>
    {history?.alertLink && <section><h4>Cảnh báo liên kết</h4><p style={{ margin: 0, fontSize: 13 }}>{history.alertLink.alertType} · #{history.alertLink.sourceAlertId} · Máy {history.alertLink.machineId}</p></section>}
    {isTech && !ticketClosed && (
      <section>
        <h4>Hoàn thành phiếu &amp; gửi Quản lý vận hành</h4>
        {isWaitingOpsClose ? (
          <div className="notice">✓ Bạn đã hoàn thành phiếu và gửi báo cáo tới Quản lý vận hành. Đang chờ kiểm tra và đóng phiếu.</div>
        ) : (
          <div style={{ display: 'grid', gap: 10 }}>
            {incompleteRequiredCount > 0 && (
              <div className="error-box" style={{ margin: 0 }}>
                Còn {incompleteRequiredCount} bước kiểm tra bắt buộc chưa hoàn thành. Vui lòng hoàn thành hết trước khi gửi quản lý vận hành.
              </div>
            )}
            <div className="inline-form">
              <input
                placeholder="Ghi chú báo cáo gửi quản lý vận hành (tùy chọn)…"
                value={completionNote}
                onChange={(event) => setCompletionNote(event.target.value)}
              />
              <button
                type="button"
                className="primary"
                disabled={busy || incompleteRequiredCount > 0}
                onClick={() => void run(
                  () => backend.reportMaintenanceComplete(ticket.id, tenantId, principal.id, completionNote.trim() || 'Đã hoàn thành bảo trì'),
                  'Đã hoàn thành phiếu và gửi báo cáo tới Quản lý vận hành để kiểm tra & đóng phiếu.',
                )}
              >
                Hoàn thành phiếu
              </button>
            </div>
          </div>
        )}
      </section>
    )}
    {notice && <div className="notice">✓ {notice}</div>}
    {error && <div className="error-box">{error}</div>}<div className="modal-actions"><button onClick={close}>Đóng</button></div>
  </div></Modal>
  {techPickerOpen && (
    <Modal title="Chọn kỹ thuật viên phân công" close={() => setTechPickerOpen(false)}>
      <div style={{ display: 'grid', gap: 14 }}>
        <label className="search" style={{ width: '100%' }}>
          ⌕
          <input
            autoFocus
            value={techSearch}
            onChange={(event) => setTechSearch(event.target.value)}
            placeholder="Tìm kỹ thuật viên theo tên, tài khoản hoặc email…"
          />
        </label>
        {techLoading ? (
          <div className="empty"><span className="spinner" /> Đang tải danh sách kỹ thuật viên…</div>
        ) : filteredTechnicians.length ? (
          <div className="table-wrap" style={{ border: '1px solid #eeece6', borderRadius: 10 }}>
            <table>
              <thead>
                <tr>
                  <th>ID</th>
                  <th>Họ và tên</th>
                  <th>Tài khoản</th>
                  <th>Email</th>
                  <th>Thao tác</th>
                </tr>
              </thead>
              <tbody>
                {filteredTechnicians.map((tech) => (
                  <tr key={tech.id}>
                    <td>#{tech.id}</td>
                    <td><strong>{tech.fullName || '—'}</strong></td>
                    <td>{tech.username}</td>
                    <td>{tech.email}</td>
                    <td className="actions">
                      <button
                        type="button"
                        className={assignedTechId === tech.id ? '' : 'primary'}
                        disabled={busy}
                        onClick={() => {
                          setTechPickerOpen(false)
                          void run(
                            () => backend.assignMaintenance(ticket.id, tenantId, tech.id, principal.id),
                            `Đã phân công kỹ thuật viên ${tech.fullName || tech.username} (#${tech.id}).`,
                          )
                        }}
                      >
                        {assignedTechId === tech.id ? 'Đang phụ trách' : 'Chọn phân công'}
                      </button>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        ) : (
          <div className="empty">Không tìm thấy kỹ thuật viên phù hợp.</div>
        )}
        <div className="modal-actions">
          <button type="button" onClick={() => setTechPickerOpen(false)}>Đóng</button>
        </div>
      </div>
    </Modal>
  )}</>
}
