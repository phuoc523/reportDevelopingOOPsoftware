import { useState } from 'react'
import type { FormEvent } from 'react'
import { ApiError } from '../api/client'
import { backend } from '../api/scentStation'
import type { Campaign, CampaignInput, Product } from '../api/types'
import { Modal } from './IdentityForms'

const errorText = (error: unknown) => error instanceof ApiError || error instanceof Error
  ? error.message : 'Không thể hoàn thành yêu cầu.'
const localDateTime = (value?: string) => value ? value.slice(0, 16) : ''

export function ProductPriceForm({ product, close, saved }: {
  product: Product; close: () => void; saved: (product: Product) => void
}) {
  const [price, setPrice] = useState(String(product.defaultPrice)); const [error, setError] = useState(''); const [saving, setSaving] = useState(false)
  async function submit(event: FormEvent) {
    event.preventDefault(); setError(''); const value = Number(price)
    if (!Number.isFinite(value) || value < 0) { setError('Giá phải là số không âm.'); return }
    setSaving(true); try { saved(await backend.setProductPrice(product.id, value)); close() }
    catch (reason) { setError(errorText(reason)) } finally { setSaving(false) }
  }
  return <Modal title={`Cập nhật giá: ${product.name}`} close={close}><form className="form-grid" onSubmit={submit}>
    <label className="full">Giá mặc định<input autoFocus required type="number" min="0" step="0.01" value={price} onChange={(event) => setPrice(event.target.value)} /></label>
    {error && <div className="error-box full">{error}</div>}<div className="modal-actions full"><button type="button" onClick={close}>Hủy</button><button className="primary" disabled={saving}>{saving ? 'Đang lưu…' : 'Cập nhật giá'}</button></div>
  </form></Modal>
}

export function CampaignForm({ campaign, groupCampaigns, tenantId, products, close, saved }: {
  campaign?: Campaign; groupCampaigns?: Campaign[]; tenantId: number; products: Product[]; close: () => void; saved: (campaign?: Campaign, message?: string) => void
}) {
  const existingGroup = groupCampaigns && groupCampaigns.length ? groupCampaigns : (campaign ? [campaign] : [])
  const [form, setForm] = useState<CampaignInput>({
    tenantId, productId: campaign?.productId ?? products[0]?.id ?? 0, name: campaign?.name ?? '',
    discountType: campaign?.discountType === 'FIXED_AMOUNT' ? 'FIXED_AMOUNT' : 'PERCENTAGE',
    discountValue: campaign?.discountValue ?? 0, startAt: localDateTime(campaign?.startAt),
    endAt: localDateTime(campaign?.endAt), active: campaign?.active ?? true,
  })
  const [selectedProductIds, setSelectedProductIds] = useState<number[]>(() =>
    existingGroup.length
      ? Array.from(new Set(existingGroup.map((item) => item.productId)))
      : [],
  )
  const [pickerOpen, setPickerOpen] = useState(false)
  const [pickerQuery, setPickerQuery] = useState('')
  const [error, setError] = useState(''); const [saving, setSaving] = useState(false)

  const selectedProducts = products.filter((product) => selectedProductIds.includes(product.id))
  const filteredProducts = products.filter((product) => {
    const q = pickerQuery.trim().toLowerCase()
    if (!q) return true
    return [product.name, product.fragranceNotes, product.description, String(product.id)]
      .some((v) => String(v ?? '').toLowerCase().includes(q))
  })

  function toggleProduct(productId: number) {
    setSelectedProductIds((current) =>
      current.includes(productId) ? current.filter((id) => id !== productId) : [...current, productId],
    )
  }

  async function submit(event: FormEvent) {
    event.preventDefault(); if (saving) return; setError('')
    const uniqueProductIds = Array.from(new Set(selectedProductIds))
    if (!uniqueProductIds.length) {
      setError('Vui lòng chọn ít nhất 1 sản phẩm áp dụng chiến dịch.'); return
    }
    if (form.discountValue <= 0) { setError('Giá trị giảm phải lớn hơn 0.'); return }
    if (form.discountType === 'PERCENTAGE' && form.discountValue > 100) { setError('Phần trăm giảm không được vượt quá 100.'); return }
    if (new Date(form.endAt) <= new Date(form.startAt)) { setError('Thời gian kết thúc phải sau thời gian bắt đầu.'); return }
    setSaving(true)
    try {
      const basePayload = {
        name: form.name.trim(),
        discountType: form.discountType,
        discountValue: Number(form.discountValue),
        startAt: form.startAt,
        endAt: form.endAt,
        active: form.active,
      }
      if (existingGroup.length) {
        const existingByProduct = new Map<number, Campaign>()
        const duplicatesToDelete: Campaign[] = []
        for (const item of existingGroup) {
          if (existingByProduct.has(item.productId)) {
            duplicatesToDelete.push(item)
          } else {
            existingByProduct.set(item.productId, item)
          }
        }
        const selectedSet = new Set(uniqueProductIds)
        const toDelete = [
          ...duplicatesToDelete,
          ...Array.from(existingByProduct.values()).filter((item) => !selectedSet.has(item.productId)),
        ]
        const toUpdate = uniqueProductIds
          .map((pid) => existingByProduct.get(pid))
          .filter((item): item is Campaign => Boolean(item))
        const toCreate = uniqueProductIds.filter((pid) => !existingByProduct.has(pid))

        const updated = await Promise.all(
          toUpdate.map((item) => backend.updateCampaign(item.id, tenantId, { ...basePayload, productId: item.productId })),
        )
        const created = await Promise.all(
          toCreate.map((productId) => backend.createCampaign({ tenantId, productId, ...basePayload })),
        )
        await Promise.all(toDelete.map((item) => backend.deleteCampaign(item.id, tenantId)))
        saved(updated[0] ?? created[0], `Đã cập nhật chiến dịch cho ${uniqueProductIds.length} sản phẩm.`)
      } else {
        const created = await Promise.all(
          uniqueProductIds.map((productId) =>
            backend.createCampaign({
              tenantId,
              productId,
              ...basePayload,
            }),
          ),
        )
        saved(created[0], `Đã tạo chiến dịch áp dụng cho ${created.length} sản phẩm.`)
      }
      close()
    } catch (reason) { setError(errorText(reason)) } finally { setSaving(false) }
  }
  return <>
    <Modal title={campaign ? `Cập nhật chiến dịch: ${campaign.name}` : 'Tạo chiến dịch'} close={close}><form className="form-grid" onSubmit={submit}>
      <label className="full">Tên chiến dịch<input required value={form.name} onChange={(event) => setForm({ ...form, name: event.target.value })} /></label>
      <div className="full campaign-picker-field">
        <div className="campaign-picker-head">
          <div>
            <strong>Sản phẩm áp dụng ({selectedProductIds.length}/{products.length})</strong>
            <small>Mở danh sách để thêm hoặc bỏ tùy ý các sản phẩm áp dụng chiến dịch</small>
          </div>
          <button type="button" className="campaign-picker-btn primary" onClick={() => { setPickerQuery(''); setPickerOpen(true) }}>
            Chọn sản phẩm áp dụng chiến dịch
          </button>
        </div>
        {selectedProducts.length > 0 ? (
          <div className="campaign-picker-chips">
            {selectedProducts.map((product) => (
              <span key={product.id} className="campaign-picker-chip">
                <span>{product.name}</span>
                <button type="button" aria-label={`Bỏ ${product.name}`} onClick={() => toggleProduct(product.id)}>×</button>
              </span>
            ))}
          </div>
        ) : (
          <span className="campaign-picker-empty">Chưa chọn sản phẩm nào. Hãy nhấn nút "Chọn sản phẩm áp dụng chiến dịch".</span>
        )}
      </div>
      <label>Loại giảm<select value={form.discountType} onChange={(event) => setForm({ ...form, discountType: event.target.value as CampaignInput['discountType'] })}><option value="PERCENTAGE">Phần trăm (%)</option><option value="FIXED_AMOUNT">Số tiền cố định (VND)</option></select></label>
      <label>Giá trị giảm<input required type="number" min="1" step="1" value={form.discountValue} onChange={(event) => setForm({ ...form, discountValue: Number(event.target.value) })} /></label>
      <label className="switch full"><input type="checkbox" checked={form.active} onChange={(event) => setForm({ ...form, active: event.target.checked })} />Đang hoạt động</label>
      <label>Bắt đầu<input required type="datetime-local" value={form.startAt} onChange={(event) => setForm({ ...form, startAt: event.target.value })} /></label>
      <label>Kết thúc<input required type="datetime-local" value={form.endAt} onChange={(event) => setForm({ ...form, endAt: event.target.value })} /></label>
      {error && <div className="error-box full">{error}</div>}<div className="modal-actions full"><button type="button" onClick={close}>Hủy</button><button className="primary" disabled={saving}>{saving ? 'Đang lưu…' : 'Lưu chiến dịch'}</button></div>
    </form></Modal>
    {pickerOpen && (
      <Modal title="Chọn sản phẩm áp dụng chiến dịch" close={() => setPickerOpen(false)}>
        <div className="campaign-picker-body">
          <div className="campaign-picker-toolbar">
            <label className="search">
              ⌕
              <input
                autoFocus
                value={pickerQuery}
                onChange={(event) => setPickerQuery(event.target.value)}
                placeholder="Tìm nước hoa theo tên hoặc nhóm hương…"
              />
            </label>
            <button type="button" onClick={() => setSelectedProductIds(products.map((p) => p.id))}>Chọn tất cả ({products.length})</button>
            <button type="button" onClick={() => setSelectedProductIds([])}>Bỏ chọn hết</button>
          </div>
          <div className="campaign-picker-list">
            {filteredProducts.length ? filteredProducts.map((product) => {
              const picked = selectedProductIds.includes(product.id)
              return (
                <div key={product.id} className={`campaign-picker-row${picked ? ' picked' : ''}`}>
                  <span>
                    <strong>{product.name}</strong>
                    <small>{new Intl.NumberFormat('vi-VN').format(product.defaultPrice)} đ{product.fragranceNotes ? ` · ${product.fragranceNotes}` : ''}</small>
                  </span>
                  <button
                    type="button"
                    className={picked ? 'danger' : 'primary'}
                    onClick={() => toggleProduct(product.id)}
                  >
                    {picked ? 'Bỏ chọn' : '＋ Thêm'}
                  </button>
                </div>
              )
            }) : <div className="empty">Không tìm thấy sản phẩm phù hợp.</div>}
          </div>
          <div className="modal-actions">
            <span className="campaign-picker-count">Đã chọn <strong>{selectedProductIds.length}</strong> sản phẩm</span>
            <button type="button" className="primary" onClick={() => setPickerOpen(false)}>Xong</button>
          </div>
        </div>
      </Modal>
    )}
  </>
}
