import { useEffect, useState } from 'react'
import type { FormEvent } from 'react'
import { ApiError } from '../api/client'
import { backend } from '../api/scentStation'
import type { Location, RevenueBreakdown } from '../api/types'

export type TransactionFilters = { reference?: string; orderId?: string; status?: string; startDate?: string; endDate?: string; machineId?: number; machineIds?: number[]; locationId?: string }
const errorText = (error: unknown) => error instanceof ApiError || error instanceof Error ? error.message : 'Không thể hoàn thành yêu cầu.'
const money = (value: number) => new Intl.NumberFormat('vi-VN').format(value)
const statusLabels: Record<string, string> = { PENDING: 'Đang chờ', PAID: 'Đã thanh toán', FAILED: 'Thất bại', EXPIRED: 'Hết hạn', REFUNDED: 'Đã hoàn tiền' }

export function ReportingTools({ filters, apply, canExport, tenantId }: { filters: TransactionFilters; apply: (filters: TransactionFilters) => void; canExport: boolean; tenantId?: number }) {
  const [form, setForm] = useState({ reference: filters.reference ?? '', orderId: filters.orderId ?? '', status: filters.status ?? '', startDate: filters.startDate ?? '', endDate: filters.endDate ?? '', locationId: filters.locationId ?? '' })
  const [activePreset, setActivePreset] = useState<'today' | 'week' | 'month' | null>(null)
  const [locations, setLocations] = useState<Location[]>([])
  const [format, setFormat] = useState<'xlsx' | 'csv'>('xlsx')
  const [breakdown, setBreakdown] = useState<RevenueBreakdown | null>(null)
  const [error, setError] = useState(''); const [exporting, setExporting] = useState(false)

  useEffect(() => {
    if (!tenantId) { setLocations([]); return }
    backend.locations(tenantId)
      .then((locationRows) => setLocations(locationRows))
      .catch(() => setLocations([]))
  }, [tenantId])

  const values = (): TransactionFilters => ({ reference: form.reference.trim() || undefined, orderId: form.orderId.trim() || undefined, status: form.status || undefined, startDate: form.startDate || undefined, endDate: form.endDate || undefined, locationId: form.locationId || undefined })

  function submit(event: FormEvent) {
    event.preventDefault(); setError('')
    if (form.startDate && form.endDate && form.startDate > form.endDate) { setError('Ngày bắt đầu không được sau ngày kết thúc.'); return }
    apply(values())
  }

  async function loadBreakdown() {
    setExporting(true); setError('')
    try {
      if (!form.startDate || !form.endDate) throw new Error('Xem phân bổ doanh thu yêu cầu ngày bắt đầu và ngày kết thúc.')
      setBreakdown(await backend.revenueBreakdown(form.startDate, form.endDate, tenantId, undefined, form.locationId || undefined))
    } catch (reason) { setError(errorText(reason)) } finally { setExporting(false) }
  }

  async function exportFile(kind: 'transactions' | 'revenue') {
    setExporting(true); setError('')
    try {
      if (kind === 'transactions') await backend.exportTransactions({ ...values(), tenantId }, format)
      else {
        if (!form.startDate || !form.endDate) throw new Error('Xuất doanh thu yêu cầu ngày bắt đầu và ngày kết thúc.')
        await backend.exportRevenue(form.startDate, form.endDate, tenantId, format, undefined, form.locationId || undefined)
      }
    } catch (reason) { setError(errorText(reason)) } finally { setExporting(false) }
  }

  function applyPreset(preset: 'today' | 'week' | 'month') {
    const now = new Date()
    const y = now.getFullYear(); const m = now.getMonth(); const d = now.getDate()
    const pad = (n: number) => String(n).padStart(2, '0')
    const fmt = (date: Date) => `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())}`
    let startDate: string; let endDate: string
    if (preset === 'today') {
      startDate = fmt(new Date(y, m, d))
      endDate = startDate
    } else if (preset === 'week') {
      const offset = (now.getDay() + 6) % 7
      startDate = fmt(new Date(y, m, d - offset))
      endDate = fmt(new Date(y, m, d - offset + 6))
    } else {
      startDate = fmt(new Date(y, m, 1))
      endDate = fmt(new Date(y, m + 1, 0))
    }
    const next = { ...form, startDate, endDate }
    setForm(next); setActivePreset(preset); setError('')
    apply({ reference: next.reference.trim() || undefined, orderId: next.orderId.trim() || undefined, status: next.status || undefined, startDate, endDate, locationId: next.locationId || undefined })
  }

  return <>
    <form className="report-filters panel" onSubmit={submit}>
      <div className="report-filters-top">
        <div className="report-presets">
          <span>Chọn nhanh kỳ báo cáo:</span>
          <button type="button" className={activePreset === 'today' ? 'active' : ''} onClick={() => applyPreset('today')}>Hôm nay</button>
          <button type="button" className={activePreset === 'week' ? 'active' : ''} onClick={() => applyPreset('week')}>Tuần này</button>
          <button type="button" className={activePreset === 'month' ? 'active' : ''} onClick={() => applyPreset('month')}>Tháng này</button>
        </div>
        {canExport && (
          <label style={{ display: 'inline-flex', alignItems: 'center', gap: 8, margin: 0 }}>
            <span>Định dạng xuất:</span>
            <select style={{ height: 34, padding: '0 10px' }} value={format} onChange={(event) => setFormat(event.target.value as 'xlsx' | 'csv')}>
              <option value="xlsx">Excel (.xlsx)</option>
              <option value="csv">CSV (.csv)</option>
            </select>
          </label>
        )}
      </div>

      <label>Mã tham chiếu<input placeholder="VD: PAY-..." value={form.reference} onChange={(event) => setForm({ ...form, reference: event.target.value })} /></label>
      <label>Mã đơn hàng<input placeholder="VD: 101" value={form.orderId} onChange={(event) => setForm({ ...form, orderId: event.target.value })} /></label>
      <label>Trạng thái<select value={form.status} onChange={(event) => setForm({ ...form, status: event.target.value })}><option value="">Tất cả trạng thái</option>{Object.entries(statusLabels).map(([status, label]) => <option key={status} value={status}>{label}</option>)}</select></label>
      {locations.length > 0 && <label>Địa điểm<select value={form.locationId} onChange={(event) => setForm({ ...form, locationId: event.target.value })}><option value="">Tất cả địa điểm</option>{locations.map((location) => <option key={location.locationId} value={location.locationId}>{location.name}</option>)}</select></label>}

      <label>Từ ngày<input type="date" value={form.startDate} onChange={(event) => { setActivePreset(null); setForm({ ...form, startDate: event.target.value }) }} /></label>
      <label>Đến ngày<input type="date" value={form.endDate} onChange={(event) => { setActivePreset(null); setForm({ ...form, endDate: event.target.value }) }} /></label>

      <div className="report-actions">
        <div className="report-actions-group">
          <button className="primary">Áp dụng lọc</button>
          <button type="button" onClick={() => { setForm({ reference: '', orderId: '', status: '', startDate: '', endDate: '', locationId: '' }); setActivePreset(null); setBreakdown(null); apply({}) }}>Xóa lọc</button>
        </div>
        <div className="report-actions-group">
          <button type="button" disabled={exporting} onClick={() => void loadBreakdown()}>Phân bổ doanh thu</button>
          {canExport && <>
            <button type="button" disabled={exporting} onClick={() => void exportFile('transactions')}>Xuất giao dịch</button>
            <button type="button" disabled={exporting} onClick={() => void exportFile('revenue')}>Xuất doanh thu</button>
          </>}
        </div>
      </div>
      {error && <div className="error-box full">{error}</div>}
    </form>
    {breakdown && <section className="panel">
      <h3>Phân bổ doanh thu ({breakdown.startDate} → {breakdown.endDate}) — Tổng: {money(breakdown.totalRevenue)} ({breakdown.totalPaidTransactions} giao dịch PAID)</h3>
      <div className="metric-grid">
        <article className="metric-card"><span>Theo thương hiệu</span>{breakdown.byTenant.length ? breakdown.byTenant.map((item) => <small key={item.key}>Tenant #{item.key}: {money(item.revenue)} ({item.transactionCount} GD)</small>) : <small>Chưa có dữ liệu</small>}</article>
        <article className="metric-card"><span>Theo máy Kiosk</span>{breakdown.byMachine.length ? breakdown.byMachine.map((item) => <small key={item.key}>Máy #{item.key}: {money(item.revenue)} ({item.transactionCount} GD)</small>) : <small>Chưa có dữ liệu</small>}</article>
        <article className="metric-card"><span>Theo sản phẩm</span>{breakdown.byProduct.length ? breakdown.byProduct.map((item) => <small key={item.key}>SP #{item.key}: {money(item.revenue)} ({item.transactionCount} GD)</small>) : <small>Chưa có dữ liệu</small>}</article>
      </div>
    </section>}
  </>
}
