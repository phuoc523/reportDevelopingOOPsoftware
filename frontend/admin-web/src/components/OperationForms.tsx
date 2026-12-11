import { useEffect, useState } from 'react'
import type { FormEvent } from 'react'
import { ApiError } from '../api/client'
import { backend } from '../api/scentStation'
import type { Account, Bottle, BottleInstallation, InventoryBatch, Location, Machine, MaintenanceHistory, MaintenanceTicket, Principal, Product, Slot } from '../api/types'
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
  bottleId?: number
  machineId?: number
  slotId?: number
  oldBottleId?: number
  productId?: number
  oldQuantity?: number
}

function localTodayIso(): string {
  // Dùng ngày UTC để luôn <= LocalDate.now() của container Docker (UTC), tránh lỗi @PastOrPresent sau 00:00 giờ VN.
  return new Date().toISOString().slice(0, 10)
}

function generateBatchCode(productId?: string): string {
  const now = new Date()
  const pad = (n: number) => String(n).padStart(2, '0')
  const stamp = `${now.getFullYear()}${pad(now.getMonth() + 1)}${pad(now.getDate())}-${pad(now.getHours())}${pad(now.getMinutes())}${pad(now.getSeconds())}`
  return productId ? `BATCH-SP${productId}-${stamp}` : `BATCH-${stamp}`
}

export function InventoryForm({ tenantId, principal, bottles, initialProductId, close, saved }: { tenantId: number; principal: Principal; batches?: InventoryBatch[]; bottles: Bottle[]; initialProductId?: number; close: () => void; saved: (message?: string) => void }) {
  const canManage = principal.grants.includes('INVENTORY_MANAGE'); const canAdjust = principal.grants.includes('INVENTORY_ADJUST')
  const canNotify = principal.grants.includes('NOTIFICATION_CONFIGURE')
  const [mode, setMode] = useState<'batch' | 'adjust'>(canManage ? 'batch' : 'adjust')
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
  return <Modal title="Nghiệp vụ kho" close={close}><form className="form-grid" onSubmit={submit}><label className="full">Nghiệp vụ<select value={mode} onChange={(event) => setMode(event.target.value as typeof mode)}>{canManage && <option value="batch">Nhập lô hàng</option>}{canAdjust && <option value="adjust">Điều chỉnh dung tích thực tế</option>}</select></label>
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
          <strong>Tự động tạo chai theo lô:</strong> Tạo lô <strong>{form.batchCode}</strong> kèm <strong>{Math.max(1, Math.floor(qtyNum || 1))} chai riêng lẻ</strong> ({volNum} ml/chai, tổng <strong>{totalIncomingMl} ml</strong>). Tổng dung tích kho của sản phẩm sẽ tăng từ <strong>{currentProductTotalMl} ml → {Math.round((currentProductTotalMl + totalIncomingMl) * 1000) / 1000} ml</strong>. Nếu sau này hủy lô này, các lô khác của cùng sản phẩm vẫn an toàn.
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

export function MaintenanceForm({ ticket, prefill, tenantId, principal, close, saved }: { ticket?: MaintenanceTicket; prefill?: { machineId?: number; title?: string; description?: string; category?: string; severity?: string }; tenantId: number; principal: Principal; close: () => void; saved: () => void }) {
  const isOpsManager = principal.roles.includes('OPERATIONS_MANAGER')
  const initialCategory = ticket?.category ?? prefill?.category ?? (isOpsManager ? 'ROUTINE_MAINTENANCE' : 'NOZZLE_CLOG')
  const isPresetCategory = MAINTENANCE_CATEGORIES.some(([code]) => code === initialCategory && code !== 'OTHER')
  const [form, setForm] = useState({
    machineId: String(ticket?.machineId ?? prefill?.machineId ?? ''),
    locationId: String(ticket?.locationId ?? ''),
    slotId: '',
    bottleId: '',
    title: ticket?.title ?? prefill?.title ?? '',
    description: ticket?.description ?? prefill?.description ?? '',
    categoryPreset: isPresetCategory ? initialCategory : 'OTHER',
    customCategory: isPresetCategory ? '' : initialCategory,
    severity: ticket?.severity ?? prefill?.severity ?? 'MODERATE',
    priority: ticket?.priority ?? 'MEDIUM',
    dueAt: ticket?.dueAt ? ticket.dueAt.slice(0, 16) : '',
    critical: ticket?.critical ?? false,
    technicianActorId: '',
  })
  const [machines, setMachines] = useState<Machine[]>([])
  const [locations, setLocations] = useState<Location[]>([])
  const [slots, setSlots] = useState<Slot[]>([])
  const [bottles, setBottles] = useState<Bottle[]>([])
  const [technicians, setTechnicians] = useState<Account[]>([])
  const [installations, setInstallations] = useState<BottleInstallation[]>([])
  const [loadingOptions, setLoadingOptions] = useState(!ticket)
  const [error, setError] = useState(''); const [saving, setSaving] = useState(false)

  useEffect(() => {
    if (ticket) return
    let active = true
    setLoadingOptions(true)
    void Promise.all([
      backend.machines(tenantId).catch(() => []),
      backend.locations(tenantId).catch(() => []),
      backend.bottles(tenantId).catch(() => []),
      isOpsManager ? backend.technicians(tenantId).catch(() => []) : Promise.resolve([]),
    ]).then(([machineList, locationList, bottleList, techList]) => {
      if (!active) return
      setMachines(machineList)
      setLocations(locationList)
      setBottles(bottleList)
      setTechnicians(techList)
      setForm((current) => {
        const pickedMachineId = current.machineId || (machineList[0] ? String(machineList[0].id) : '')
        const pickedMachine = machineList.find((item) => String(item.id) === pickedMachineId)
        const numericLoc = pickedMachine && /^\d+$/.test(pickedMachine.locationId) ? pickedMachine.locationId : current.locationId
        return { ...current, machineId: pickedMachineId, locationId: numericLoc }
      })
    }).finally(() => { if (active) setLoadingOptions(false) })
    return () => { active = false }
  }, [tenantId, ticket])

  useEffect(() => {
    if (ticket || !form.machineId) { setSlots([]); setInstallations([]); return }
    let active = true
    const mid = Number(form.machineId)
    void Promise.all([
      backend.slots(mid).catch(() => []),
      backend.installations(tenantId, mid).catch(() => []),
    ]).then(([slotList, instList]) => {
      if (!active) return
      setSlots(slotList)
      setInstallations(instList)
    })
    return () => { active = false }
  }, [form.machineId, tenantId, ticket])

  function handleMachineChange(nextMachineId: string) {
    const picked = machines.find((item) => String(item.id) === nextMachineId)
    const numericLoc = picked && /^\d+$/.test(picked.locationId) ? picked.locationId : ''
    setForm((current) => ({ ...current, machineId: nextMachineId, locationId: numericLoc, slotId: '', bottleId: '' }))
  }

  function handleSlotChange(nextSlotId: string) {
    const inst = installations.find((item) => String(item.slotId) === nextSlotId)
    setForm((current) => ({ ...current, slotId: nextSlotId, bottleId: inst ? String(inst.bottleId) : current.bottleId }))
  }

  async function submit(event: FormEvent) {
    event.preventDefault(); setSaving(true); setError('')
    const finalCategory = form.categoryPreset === 'OTHER' ? form.customCategory.trim() : form.categoryPreset
    if (!finalCategory) { setError('Vui lòng chọn hoặc nhập danh mục bảo trì.'); setSaving(false); return }
    const common = { title: form.title.trim(), description: form.description.trim(), category: finalCategory, severity: form.severity, priority: form.priority, dueAt: form.dueAt || null }
    try {
      if (ticket) await backend.updateMaintenance(ticket.id, tenantId, common)
      else {
        const created = await backend.createMaintenance({ tenantId, machineId: Number(form.machineId), locationId: numberOrNull(form.locationId), slotId: numberOrNull(form.slotId), bottleId: numberOrNull(form.bottleId), ...common, reportedByActorId: principal.id, critical: form.critical })
        if (isOpsManager && form.technicianActorId) {
          await backend.assignMaintenance(created.id, tenantId, Number(form.technicianActorId), principal.id)
        }
      }
      saved(); close()
    } catch (reason) { setError(errorText(reason)) } finally { setSaving(false) }
  }

  const numericLocations = locations.filter((loc) => /^\d+$/.test(loc.locationId))
  const modalTitle = ticket
    ? `Cập nhật phiếu #${ticket.id}`
    : isOpsManager && !prefill
      ? 'Tạo phiếu bảo trì định kỳ'
      : 'Tạo phiếu bảo trì'
  return <Modal title={modalTitle} close={close}><form className="form-grid" onSubmit={submit}>
    {!ticket && (
      <>
        <label>
          Máy Kiosk
          <select required value={form.machineId} disabled={loadingOptions} onChange={(event) => handleMachineChange(event.target.value)}>
            <option value="">{loadingOptions ? 'Đang tải danh sách máy…' : '— Chọn máy Kiosk —'}</option>
            {machines.map((machine) => (
              <option key={machine.id} value={String(machine.id)}>
                #{machine.id} · {machine.name} ({machine.serialNumber})
              </option>
            ))}
          </select>
        </label>
        <label>
          Địa điểm (tùy chọn)
          <select value={form.locationId} disabled={loadingOptions} onChange={(event) => setForm({ ...form, locationId: event.target.value })}>
            <option value="">— Không chọn / tự động theo máy —</option>
            {numericLocations.map((location) => (
              <option key={location.locationId} value={location.locationId}>
                #{location.locationId} · {location.name}
              </option>
            ))}
          </select>
        </label>
        <label>
          Đầu phun liên quan (tùy chọn)
          <select value={form.slotId} disabled={!form.machineId} onChange={(event) => handleSlotChange(event.target.value)}>
            <option value="">— Toàn máy / không chỉ định đầu phun —</option>
            {slots.map((slot) => (
              <option key={slot.id} value={String(slot.id)}>
                Đầu phun #{slot.slotNumber} · {slot.slotCode} {slot.productId ? `(SP #${slot.productId})` : '(Trống)'}
              </option>
            ))}
          </select>
        </label>
        <label>
          Chai nước hoa liên quan (tùy chọn)
          <select value={form.bottleId} disabled={loadingOptions} onChange={(event) => setForm({ ...form, bottleId: event.target.value })}>
            <option value="">— Không chỉ định chai —</option>
            {bottles.map((bottle) => (
              <option key={bottle.id} value={String(bottle.id)}>
                {bottle.bottleCode} · Còn {bottle.currentQuantity} ml ({bottle.status})
              </option>
            ))}
          </select>
        </label>
        {isOpsManager && (
          <label className="full">
            Phân công kỹ thuật viên
            <select value={form.technicianActorId} disabled={loadingOptions} onChange={(event) => setForm({ ...form, technicianActorId: event.target.value })}>
              <option value="">— Chọn kỹ thuật viên để phân công (hoặc phân công sau) —</option>
              {technicians.map((tech) => (
                <option key={tech.id} value={String(tech.id)}>
                  {tech.fullName} ({tech.username}) · #{tech.id}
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
    {form.categoryPreset === 'OTHER' ? (
      <label>Nhập tên danh mục<input required value={form.customCategory} onChange={(event) => setForm({ ...form, customCategory: event.target.value })} placeholder="VD: CALIBRATION" /></label>
    ) : (
      <label>Hạn xử lý<input type="datetime-local" value={form.dueAt} onChange={(event) => setForm({ ...form, dueAt: event.target.value })} /></label>
    )}
    {form.categoryPreset === 'OTHER' && <label>Hạn xử lý<input type="datetime-local" value={form.dueAt} onChange={(event) => setForm({ ...form, dueAt: event.target.value })} /></label>}
    <label>Mức độ<select value={form.severity} onChange={(event) => setForm({ ...form, severity: event.target.value })}><option value="MINOR">Nhẹ</option><option value="MODERATE">Trung bình</option><option value="MAJOR">Nghiêm trọng</option><option value="CRITICAL">Khẩn cấp</option></select></label>
    <label>Ưu tiên<select value={form.priority} onChange={(event) => setForm({ ...form, priority: event.target.value })}><option value="LOW">Thấp</option><option value="MEDIUM">Trung bình</option><option value="HIGH">Cao</option><option value="URGENT">Khẩn cấp</option></select></label>
    {!ticket && <label className="switch full"><input type="checkbox" checked={form.critical} onChange={(event) => setForm({ ...form, critical: event.target.checked })} />Đánh dấu sự cố khẩn cấp</label>}
    {error && <div className="error-box full">{error}</div>}
    <div className="modal-actions full"><button type="button" onClick={close}>Hủy</button><button className="primary" disabled={saving}>{saving ? 'Đang lưu…' : 'Lưu phiếu'}</button></div>
  </form></Modal>
}

export function InventoryWorkflowForm({ tenantId, principal, bottles, prefill, close, saved }: { tenantId: number; principal: Principal; bottles: Bottle[]; prefill?: InventoryWorkflowPrefill; close: () => void; saved: () => void }) {
  const [mode, setMode] = useState<'refill' | 'install' | 'replace'>(prefill?.mode ?? 'refill')
  const initialOldBottle = prefill?.oldBottleId ? bottles.find((b) => b.id === prefill.oldBottleId) : undefined
  const [form, setForm] = useState({
    bottleId: prefill?.bottleId ? String(prefill.bottleId) : '',
    oldBottleId: prefill?.oldBottleId ? String(prefill.oldBottleId) : '',
    newBottleId: '',
    machineId: prefill?.machineId ? String(prefill.machineId) : '',
    slotId: prefill?.slotId ? String(prefill.slotId) : '',
    quantity: '',
    oldQuantity: prefill?.oldQuantity != null ? String(prefill.oldQuantity) : initialOldBottle ? String(initialOldBottle.currentQuantity) : '',
    reason: prefill?.mode === 'replace' ? 'Thay chai mới trên đầu phun Kiosk' : prefill?.mode === 'refill' ? 'Nạp thêm dung dịch từ chai dự phòng trong kho' : '',
  })
  const [machines, setMachines] = useState<Machine[]>([])
  const [slots, setSlots] = useState<Slot[]>([])
  const [products, setProducts] = useState<Product[]>([])
  const [error, setError] = useState(''); const [saving, setSaving] = useState(false)

  useEffect(() => {
    let active = true
    void Promise.all([
      backend.machines(tenantId).catch(() => []),
      backend.products(tenantId).catch(() => []),
    ]).then(([machineList, productList]) => {
      if (!active) return
      setMachines(machineList)
      setProducts(productList)
    })
    return () => { active = false }
  }, [tenantId])

  const productNameOf = (productId?: number | string) => {
    const found = products.find((item) => String(item.id) === String(productId))
    return found ? found.name : `Sản phẩm #${productId}`
  }

  useEffect(() => {
    if (!form.machineId) { setSlots([]); return }
    let active = true
    void backend.slots(Number(form.machineId)).then((list) => { if (active) setSlots(list) }).catch(() => undefined)
    return () => { active = false }
  }, [form.machineId])

  const selectedSlot = slots.find((s) => String(s.id) === form.slotId) ?? null
  const selectedOldBottle = bottles.find((b) => String(b.id) === form.oldBottleId) ?? null
  const targetProductId = mode === 'install'
    ? (selectedSlot?.productId ?? prefill?.productId ?? null)
    : mode === 'replace'
      ? (selectedOldBottle?.productId ?? prefill?.productId ?? null)
      : null

  const matchingAvailableBottles = bottles.filter((bottle) =>
    bottle.status.toUpperCase() === 'AVAILABLE'
    && Number(bottle.currentQuantity ?? 0) > 0
    && (targetProductId == null || String(bottle.productId) === String(targetProductId))
  )

  useEffect(() => {
    if (mode === 'install') {
      const stillValid = matchingAvailableBottles.some((b) => String(b.id) === form.bottleId)
      if (!stillValid) {
        const first = matchingAvailableBottles[0]
        setForm((prev) => ({
          ...prev,
          bottleId: first ? String(first.id) : '',
          quantity: first ? String(first.currentQuantity) : '',
        }))
      }
    } else if (mode === 'replace') {
      const stillValid = matchingAvailableBottles.some((b) => String(b.id) === form.newBottleId)
      if (!stillValid) {
        const first = matchingAvailableBottles[0]
        setForm((prev) => ({
          ...prev,
          newBottleId: first ? String(first.id) : '',
          quantity: first ? String(first.currentQuantity) : '',
        }))
      }
    }
  }, [mode, targetProductId, bottles.length, form.slotId, form.oldBottleId])

  async function submit(event: FormEvent) {
    event.preventDefault(); setError(''); setSaving(true)
    try {
      if (mode === 'refill') await backend.refillBottle({ tenantId, bottleId: Number(form.bottleId), refillQuantity: Number(form.quantity), actorId: principal.id, reason: form.reason.trim() })
      if (mode === 'install') await backend.installBottle({ tenantId, bottleId: Number(form.bottleId), machineId: Number(form.machineId), slotId: Number(form.slotId), actorId: principal.id, measuredQuantityBefore: Number(form.quantity) })
      if (mode === 'replace') await backend.replaceBottle({ tenantId, oldBottleId: Number(form.oldBottleId), newBottleId: Number(form.newBottleId), actorId: principal.id, reason: form.reason.trim(), oldBottleMeasuredQuantityAfter: Number(form.oldQuantity), newBottleMeasuredQuantityBefore: Number(form.quantity) })
      saved(); close()
    } catch (reason) { setError(errorText(reason)) } finally { setSaving(false) }
  }
  const bottleOptions = bottles.map((bottle) => <option key={bottle.id} value={bottle.id}>{productNameOf(bottle.productId)} · {bottle.bottleCode} · Còn {bottle.currentQuantity} ml ({bottle.status})</option>)
  const availableBottleOptions = matchingAvailableBottles.map((bottle) => <option key={bottle.id} value={bottle.id}>{productNameOf(bottle.productId)} · {bottle.bottleCode} · Còn {bottle.currentQuantity} ml</option>)
  const selectedRefillBottle = mode === 'refill' ? bottles.find((b) => String(b.id) === form.bottleId) ?? null : null
  const refillWarehouseSources = selectedRefillBottle
    ? bottles.filter((b) => b.id !== selectedRefillBottle.id && b.productId === selectedRefillBottle.productId && b.status.toUpperCase() === 'AVAILABLE' && Number(b.currentQuantity ?? 0) > 0)
    : []
  const refillWarehouseMl = Math.round(refillWarehouseSources.reduce((sum, b) => sum + Number(b.currentQuantity ?? 0), 0) * 1000) / 1000
  const modalTitle = prefill?.mode === 'install'
    ? 'Lắp chai vào đầu phun'
    : prefill?.mode === 'replace'
      ? 'Thay chai trên đầu phun'
      : prefill?.mode === 'refill'
        ? 'Nạp thêm dung dịch vào chai'
        : 'Nạp thêm, lắp hoặc thay chai'
  return <Modal title={modalTitle} close={close}><form className="form-grid" onSubmit={submit}>
    {!prefill?.mode && (
      <label className="full">Nghiệp vụ<select value={mode} onChange={(event) => setMode(event.target.value as typeof mode)}><option value="refill">Nạp thêm dung dịch vào chai</option><option value="install">Lắp chai vào máy/đầu phun</option><option value="replace">Thay chai cũ bằng chai mới</option></select></label>
    )}
    {mode === 'refill' && <>
      <label className="full">Chai cần nạp thêm<select required value={form.bottleId} onChange={(event) => setForm({ ...form, bottleId: event.target.value })}><option value="">Chọn chai</option>{bottleOptions}</select></label>
      {selectedRefillBottle && ['INSTALLED', 'NEARLY_EMPTY', 'EMPTY'].includes(selectedRefillBottle.status.toUpperCase()) && (
        <div className="full" style={{ padding: '10px 12px', borderRadius: 8, background: refillWarehouseMl > 0 ? '#f4f8f5' : '#fff5f5', border: `1px solid ${refillWarehouseMl > 0 ? '#cfe3d5' : '#f1c4c4'}`, fontSize: 13 }}>
          Tồn kho sẵn sàng cùng sản phẩm: <strong>{refillWarehouseMl} ml</strong> ({refillWarehouseSources.length} chai). Khi nạp, hệ thống tự động trừ hao lượng tương ứng từ kho và ghi nhận biến động xuất kho.
        </div>
      )}
    </>}
    {mode === 'install' && (
      <>
        <label>Máy Kiosk<select required value={form.machineId} onChange={(event) => setForm({ ...form, machineId: event.target.value, slotId: '' })}><option value="">Chọn máy Kiosk</option>{machines.map((m) => <option key={m.id} value={m.id}>#{m.id} · {m.name}</option>)}</select></label>
        <label>Đầu phun (Slot)<select required value={form.slotId} disabled={!form.machineId} onChange={(event) => setForm({ ...form, slotId: event.target.value })}><option value="">Chọn đầu phun</option>{slots.map((s) => <option key={s.id} value={s.id}>Đầu phun #{s.slotNumber} · {s.slotCode} {s.productId ? `(${productNameOf(s.productId)})` : '(Trống)'}</option>)}</select></label>
        {targetProductId != null && (
          <div className="full" style={{ padding: '10px 12px', borderRadius: 8, background: matchingAvailableBottles.length > 0 ? '#f4f8f5' : '#fff5f5', border: `1px solid ${matchingAvailableBottles.length > 0 ? '#cfe3d5' : '#f1c4c4'}`, fontSize: 13 }}>
            {matchingAvailableBottles.length > 0
              ? <>Đang lọc chai khả dụng khớp sản phẩm <strong>{productNameOf(targetProductId)}</strong> ({matchingAvailableBottles.length} chai sẵn sàng trong kho).</>
              : <>Kho hiện không còn chai khả dụng nào cho sản phẩm <strong>{productNameOf(targetProductId)}</strong>. Vui lòng vào <strong>Kho → Lô hàng</strong> để nhập thêm trước khi lắp.</>}
          </div>
        )}
        <label className="full">Chai sẵn sàng trong kho<select required value={form.bottleId} onChange={(event) => { const b = bottles.find((item) => String(item.id) === event.target.value); setForm({ ...form, bottleId: event.target.value, quantity: b ? String(b.currentQuantity) : form.quantity }) }}><option value="">Chọn chai khả dụng</option>{availableBottleOptions}</select></label>
      </>
    )}
    {mode === 'replace' && (
      <>
        <label>Chai cũ đang lắp<select required value={form.oldBottleId} onChange={(event) => { const b = bottles.find((item) => String(item.id) === event.target.value); setForm({ ...form, oldBottleId: event.target.value, oldQuantity: b ? String(b.currentQuantity) : form.oldQuantity }) }}><option value="">Chọn chai cũ</option>{bottleOptions}</select></label>
        <label>Chai mới trong kho<select required value={form.newBottleId} onChange={(event) => { const b = bottles.find((item) => String(item.id) === event.target.value); setForm({ ...form, newBottleId: event.target.value, quantity: b ? String(b.currentQuantity) : form.quantity }) }}><option value="">Chọn chai mới</option>{availableBottleOptions}</select></label>
        {targetProductId != null && matchingAvailableBottles.length === 0 && (
          <div className="full" style={{ padding: '10px 12px', borderRadius: 8, background: '#fff5f5', border: '1px solid #f1c4c4', fontSize: 13 }}>
            Kho hiện không còn chai khả dụng nào cho sản phẩm <strong>{productNameOf(targetProductId)}</strong>. Vui lòng vào <strong>Kho → Lô hàng</strong> để nhập thêm trước khi thay.
          </div>
        )}
        <label>Lượng còn lại chai cũ (ml)<input required min="0" step="0.001" type="number" value={form.oldQuantity} onChange={(event) => setForm({ ...form, oldQuantity: event.target.value })} /></label>
      </>
    )}
    <label>{mode === 'refill' ? 'Lượng nạp thêm (ml)' : 'Lượng đo chai mới trước khi lắp (ml)'}<input required min="0.001" step="0.001" type="number" value={form.quantity} onChange={(event) => setForm({ ...form, quantity: event.target.value })} /></label>
    {mode !== 'install' && <label className="full">Lý do<textarea required maxLength={500} value={form.reason} onChange={(event) => setForm({ ...form, reason: event.target.value })} /></label>}
    {error && <div className="error-box full">{error}</div>}<div className="modal-actions full"><button type="button" onClick={close}>Hủy</button><button className="primary" disabled={saving || ((mode === 'install' || mode === 'replace') && matchingAvailableBottles.length === 0)}>{saving ? 'Đang xử lý…' : 'Xác nhận nghiệp vụ'}</button></div>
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

export async function resolveLinkedAlertsAfterMaintenance(
  tenantId: number,
  ticket: MaintenanceTicket,
  note: string,
  linkedAlertId?: number | string | null,
): Promise<number> {
  const explicitIds = new Set<number>()
  if (linkedAlertId != null && String(linkedAlertId).trim() !== '') {
    const parsedLinked = Number(linkedAlertId)
    if (Number.isFinite(parsedLinked) && parsedLinked > 0) explicitIds.add(parsedLinked)
  }
  const text = `${ticket.title ?? ''} ${ticket.description ?? ''}`
  for (const match of text.matchAll(/(?:cảnh báo|sự cố máy)\s*#(\d+)/gi)) {
    const parsed = Number(match[1])
    if (Number.isFinite(parsed) && parsed > 0) explicitIds.add(parsed)
  }

  const alerts = await backend.alerts(tenantId).catch(() => [])
  const unresolved = alerts.filter((alert) => String(alert.status ?? '').toUpperCase() !== 'RESOLVED')
  const matched = unresolved.filter((alert) => {
    if (explicitIds.size > 0) return explicitIds.has(Number(alert.id))
    const sameMachine = String(alert.machineId) === String(ticket.machineId)
    const alertType = String(alert.type ?? '').toUpperCase()
    const ticketCat = String(ticket.category ?? '').toUpperCase()
    const ticketTitle = String(ticket.title ?? '').toUpperCase()
    return sameMachine && Boolean(alertType) && (alertType === ticketCat || ticketTitle.includes(alertType))
  })

  if (matched.length === 0) return 0
  let resolvedCount = 0
  await Promise.all(matched.map(async (alert) => {
    try {
      await backend.alertAction(
        tenantId,
        alert.id,
        'resolve',
        `Tự động xác nhận sau khi hoàn thành phiếu bảo trì #${ticket.id}: ${note}`,
      )
      resolvedCount += 1
    } catch {
      // Không làm gián đoạn việc đóng phiếu bảo trì nếu cảnh báo đã đóng trước đó hoặc thiếu quyền
    }
  }))
  return resolvedCount
}

export function MaintenanceWorkflowForm({ ticket, tenantId, principal, close, saved }: { ticket: MaintenanceTicket; tenantId: number; principal: Principal; close: () => void; saved: () => void }) {
  const [history, setHistory] = useState<MaintenanceHistory | null>(null); const [error, setError] = useState(''); const [notice, setNotice] = useState(''); const [busy, setBusy] = useState(false)
  const [technicianId, setTechnicianId] = useState(String(ticket.assignedToActorId ?? ''))
  const [technicians, setTechnicians] = useState<Account[]>([])
  const [check, setCheck] = useState({ itemName: '', description: '', required: true })
  const [closeNote, setCloseNote] = useState('')
  const load = async () => { try { setHistory(await backend.maintenanceHistory(ticket.id, tenantId)) } catch (reason) { setError(errorText(reason)) } }
  useEffect(() => {
    void load()
    const canFetchTechs = principal.roles.includes('OPERATIONS_MANAGER')
      || principal.roles.includes('BRAND_ADMIN')
      || principal.roles.includes('PLATFORM_SUPER_ADMIN')
      || principal.grants.includes('MAINTENANCE_MANAGE')
      || principal.grants.includes('BRAND_USER_MANAGE')
    if (canFetchTechs) {
      void backend.technicians(tenantId)
        .then((list) => setTechnicians(list.filter((acc) => acc.active && !acc.locked && acc.roles.includes('TECHNICIAN'))))
        .catch(() => undefined)
    }
  }, [tenantId])
  async function run(job: () => Promise<unknown>, message: string) { setBusy(true); setError(''); setNotice(''); try { await job(); await load(); setNotice(message); saved() } catch (reason) { setError(errorText(reason)) } finally { setBusy(false) } }
  const isAdmin = principal.roles.includes('PLATFORM_SUPER_ADMIN') || principal.roles.includes('BRAND_ADMIN')
  const isOps = principal.roles.includes('OPERATIONS_MANAGER')
  const isTech = principal.roles.includes('TECHNICIAN')
  const approved = history?.ticket.approved ?? ticket.approved ?? false
  const currentStatus = history?.ticket.status ?? ticket.status
  const isClosed = currentStatus === 'COMPLETED' || currentStatus === 'CANCELLED'
  const createdByCurrentOps = isOps && ticket.reportedByActorId === principal.id
  const effectiveApproved = approved || createdByCurrentOps
  const canApprove = isOps && !effectiveApproved && !isClosed && currentStatus !== 'READY_FOR_TEST'
  const canAssign = isOps && !isClosed && currentStatus !== 'READY_FOR_TEST'
  const canTechAct = isTech && !isClosed
  const canAddChecklist = (isOps || isTech) && !isClosed && currentStatus !== 'READY_FOR_TEST'
  const canTest = isTech && !isClosed && currentStatus !== 'READY_FOR_TEST' && principal.grants.includes('DIAGNOSTIC_SPRAY')
  const assignedId = history?.ticket.assignedToActorId ?? ticket.assignedToActorId
  const assignedTech = assignedId ? technicians.find((tech) => tech.id === assignedId) : undefined
  const assignedLabel = assignedTech ? `${assignedTech.fullName} (${assignedTech.username})` : (assignedId ? `#${assignedId}` : 'Chưa phân công')
  return <Modal title={`${isAdmin || isClosed ? 'Chi tiết' : 'Quy trình'} bảo trì #${ticket.id}`} close={close}><div className="workflow-grid">
    <section>
      <h4>Thông tin phiếu bảo trì</h4>
      <div className="workflow-item">
        <span><strong>{ticket.title}</strong><small>Máy #{ticket.machineId} · Trạng thái duyệt: {effectiveApproved ? 'Đã chấp nhận' : 'Chờ chấp nhận'} · Kỹ thuật viên: {assignedLabel}</small></span>
        {canTechAct && currentStatus === 'ASSIGNED'
          ? <button className="primary" disabled={busy} onClick={() => void run(() => backend.acknowledgeMaintenance(ticket.id, tenantId, principal.id), 'Đã xác nhận nhận việc.')}>Xác nhận nhận việc</button>
          : effectiveApproved
            ? <span className="badge active">Đã chấp nhận</span>
            : canApprove
              ? <button className="primary" disabled={busy} onClick={() => void run(() => backend.approveMaintenance(ticket.id, tenantId, principal.id, 'Đã chấp nhận phiếu bảo trì'), 'Đã chấp nhận phiếu bảo trì.')}>Chấp nhận phiếu</button>
              : <span className="badge pending">Chờ chấp nhận</span>}
      </div>
    </section>
    {canAssign && <section>
      <h4>Phân công kỹ thuật viên</h4>
      <div className="inline-form">
        {technicians.length ? <select value={technicianId} onChange={(event) => setTechnicianId(event.target.value)}><option value="">— Chọn kỹ thuật viên —</option>{technicians.map((tech) => <option key={tech.id} value={String(tech.id)}>{tech.fullName} ({tech.username}) · #{tech.id}</option>)}</select> : <input type="number" min="1" placeholder="Chưa có tài khoản kỹ thuật viên trong thương hiệu" value={technicianId} onChange={(event) => setTechnicianId(event.target.value)} />}
        <button className="primary" disabled={busy || !technicianId} onClick={() => void run(() => backend.assignMaintenance(ticket.id, tenantId, Number(technicianId), principal.id), 'Đã phân công kỹ thuật viên.')}>Phân công</button>
      </div>
    </section>}
    <section>
      <h4>Checklist bắt buộc</h4>
      {history?.checklist.length ? history.checklist.map((item) => <div className="workflow-item" key={item.id}><span><strong>{item.itemName}</strong><small>{item.description || 'Không có mô tả'}</small></span>{item.completed ? <span className="badge success">Đã hoàn thành</span> : canTechAct && currentStatus !== 'READY_FOR_TEST' ? <button disabled={busy} onClick={() => { const note = window.prompt('Kết quả kiểm tra:') ?? ''; if (note.trim()) void run(() => backend.completeChecklistItem(ticket.id, item.id, tenantId, principal.id, note.trim()), 'Đã hoàn thành checklist.') }}>Hoàn thành</button> : <span className="badge pending">Chưa hoàn thành</span>}</div>) : <small style={{ color: '#6e7872' }}>Chưa có bước kiểm tra nào.</small>}
      {canAddChecklist && <div className="inline-form"><input placeholder="Tên bước kiểm tra" value={check.itemName} onChange={(event) => setCheck({ ...check, itemName: event.target.value })} /><input placeholder="Mô tả" value={check.description} onChange={(event) => setCheck({ ...check, description: event.target.value })} /><button disabled={busy || !check.itemName.trim()} onClick={() => void run(() => backend.createChecklistItem(ticket.id, tenantId, check.itemName.trim(), check.description.trim(), check.required), 'Đã thêm bước checklist.')}>Thêm bước</button></div>}
    </section>
    {!isTech && <section>
      <h4>Báo cáo hoàn thành từ kỹ thuật viên</h4>
      {history?.repairLogs.length
        ? history.repairLogs.map((log) => <div className="workflow-item" key={log.id}><span><strong>{log.repairResult === 'SUCCESS' ? 'Đã hoàn thành' : log.repairResult}</strong><small>{log.correctiveAction || log.diagnosticResult}{log.note && log.note !== log.correctiveAction ? ` · ${log.note}` : ''}</small></span></div>)
        : <small style={{ color: '#6e7872' }}>Kỹ thuật viên chưa báo cáo hoàn thành.</small>}
      {(isOps || isAdmin) && currentStatus === 'READY_FOR_TEST' && (
        <div className="inline-form" style={{ marginTop: 8 }}>
          <input placeholder="Ghi chú đóng phiếu (tùy chọn)" value={closeNote} onChange={(event) => setCloseNote(event.target.value)} />
          <button className="primary" disabled={busy} onClick={() => void (async () => {
            setBusy(true); setError(''); setNotice('')
            try {
              const finalCloseNote = closeNote.trim() || 'Đã kiểm tra và đóng phiếu bảo trì'
              await backend.closeMaintenance(ticket.id, tenantId, principal.id, finalCloseNote, true)
              await resolveLinkedAlertsAfterMaintenance(tenantId, ticket, finalCloseNote, history?.alertLink?.sourceAlertId)
              saved()
              close()
            } catch (reason) {
              setError(errorText(reason))
            } finally {
              setBusy(false)
            }
          })()}>Xác nhận & Đóng phiếu</button>
        </div>
      )}
    </section>}
    <section>
      <details open={!isTech || Boolean(history?.postMaintenanceTests.length)}>
        <summary style={{ cursor: 'pointer', fontWeight: 600, marginBottom: 8 }}>Test spray sau bảo trì (tùy chọn)</summary>
        {canTest && <button disabled={busy} onClick={() => void run(() => backend.requestPostMaintenanceTest(ticket.id, tenantId, principal.id), 'Đã gửi yêu cầu test spray.')}>Yêu cầu test spray có kiểm soát</button>}
        {history?.postMaintenanceTests.length ? history.postMaintenanceTests.map((test) => <div className="workflow-item" key={test.id}>
          <span><strong>{test.status}</strong><small>{test.externalTestId} · {test.resultMessage || 'Đang chờ kết quả'}</small></span>
          {canTest && test.status !== 'PASSED' && test.status !== 'FAILED' && (
            <div style={{ display: 'flex', gap: 6, flexShrink: 0 }}>
              <button type="button" className="primary" disabled={busy} onClick={() => void run(() => backend.recordPostMaintenanceTestResult({ tenantId, externalTestId: test.externalTestId, status: 'PASSED', resultMessage: 'Kiểm thử sau bảo trì đạt yêu cầu' }), 'Đã xác nhận kiểm thử sau bảo trì ĐẠT (PASSED).')}>Đạt (PASSED)</button>
              <button type="button" className="danger" disabled={busy} onClick={() => void run(() => backend.recordPostMaintenanceTestResult({ tenantId, externalTestId: test.externalTestId, status: 'FAILED', resultMessage: 'Kiểm thử sau bảo trì chưa đạt' }), 'Đã ghi nhận kiểm thử KHÔNG ĐẠT (FAILED).')}>Không đạt</button>
            </div>
          )}
        </div>) : <small style={{ color: '#6e7872' }}>Chưa có lần test spray nào.</small>}
      </details>
    </section>
    {history?.alertLink && <section><h4>Cảnh báo liên kết</h4><p style={{ margin: 0, fontSize: 13 }}>{history.alertLink.alertType} · #{history.alertLink.sourceAlertId} · Máy {history.alertLink.machineId}</p></section>}
    {notice && <div className="notice">✓ {notice}</div>}
    {error && <div className="error-box">{error}</div>}<div className="modal-actions"><button onClick={close}>Đóng</button></div>
  </div></Modal>
}
