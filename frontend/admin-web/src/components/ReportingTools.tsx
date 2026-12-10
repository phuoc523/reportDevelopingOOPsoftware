import { useEffect, useState } from 'react'
import type { FormEvent } from 'react'
import { ApiError } from '../api/client'
import { backend } from '../api/scentStation'
import type { Location, RevenueBreakdown, RevenueBreakdownItem } from '../api/types'
import {
  formatCurrency,
  periodRange,
  TRANSACTION_STATUS_LABELS,
} from '../utils/reportingHelpers'
import type { DashboardPeriod } from '../utils/reportingHelpers'

export type TransactionFilters = {
  reference?: string
  orderId?: string
  status?: string
  startDate?: string
  endDate?: string
  machineId?: number
  machineIds?: number[]
  locationId?: string
}

type FilterFormState = {
  reference: string
  orderId: string
  status: string
  startDate: string
  endDate: string
  locationId: string
}

type ExportFormat = 'xlsx' | 'csv'

const EMPTY_FORM: FilterFormState = {
  reference: '',
  orderId: '',
  status: '',
  startDate: '',
  endDate: '',
  locationId: '',
}

const PRESET_OPTIONS: Array<{ period: DashboardPeriod; label: string }> = [
  { period: 'day', label: 'Hôm nay' },
  { period: 'week', label: 'Tuần này' },
  { period: 'month', label: 'Tháng này' },
]

function extractErrorMessage(error: unknown): string {
  if (error instanceof ApiError || error instanceof Error) {
    return error.message
  }
  return 'Không thể hoàn thành yêu cầu.'
}

function buildFilters(state: FilterFormState): TransactionFilters {
  return {
    reference: state.reference.trim() || undefined,
    orderId: state.orderId.trim() || undefined,
    status: state.status || undefined,
    startDate: state.startDate || undefined,
    endDate: state.endDate || undefined,
    locationId: state.locationId || undefined,
  }
}

function BreakdownCard({
  title,
  prefix,
  items,
}: {
  title: string
  prefix: string
  items: RevenueBreakdownItem[]
}) {
  return (
    <article className="metric-card">
      <span>{title}</span>
      {items.length > 0 ? (
        items.map((item) => (
          <small key={item.key}>
            {prefix} #{item.key}: {formatCurrency(item.revenue)} ({item.transactionCount} GD)
          </small>
        ))
      ) : (
        <small>Chưa có dữ liệu</small>
      )}
    </article>
  )
}

export function ReportingTools({
  filters,
  apply,
  canExport,
  tenantId,
}: {
  filters: TransactionFilters
  apply: (filters: TransactionFilters) => void
  canExport: boolean
  tenantId?: number
}) {
  const [form, setForm] = useState<FilterFormState>({
    reference: filters.reference ?? '',
    orderId: filters.orderId ?? '',
    status: filters.status ?? '',
    startDate: filters.startDate ?? '',
    endDate: filters.endDate ?? '',
    locationId: filters.locationId ?? '',
  })
  const [activePreset, setActivePreset] = useState<DashboardPeriod | null>(null)
  const [locations, setLocations] = useState<Location[]>([])
  const [format, setFormat] = useState<ExportFormat>('xlsx')
  const [breakdown, setBreakdown] = useState<RevenueBreakdown | null>(null)
  const [error, setError] = useState('')
  const [exporting, setExporting] = useState(false)

  useEffect(() => {
    if (!tenantId) {
      setLocations([])
      return
    }
    backend
      .locations(tenantId)
      .then((locationRows) => setLocations(locationRows))
      .catch(() => setLocations([]))
  }, [tenantId])

  function handleSubmit(event: FormEvent) {
    event.preventDefault()
    setError('')
    if (form.startDate && form.endDate && form.startDate > form.endDate) {
      setError('Ngày bắt đầu không được sau ngày kết thúc.')
      return
    }
    apply(buildFilters(form))
  }

  function handleReset() {
    setForm(EMPTY_FORM)
    setActivePreset(null)
    setBreakdown(null)
    setError('')
    apply({})
  }

  function applyPreset(preset: DashboardPeriod) {
    const { startDate, endDate } = periodRange(preset)
    const nextForm: FilterFormState = { ...form, startDate, endDate }
    setForm(nextForm)
    setActivePreset(preset)
    setError('')
    apply(buildFilters(nextForm))
  }

  async function loadBreakdown() {
    setExporting(true)
    setError('')
    try {
      if (!form.startDate || !form.endDate) {
        throw new Error('Xem phân bổ doanh thu yêu cầu ngày bắt đầu và ngày kết thúc.')
      }
      const data = await backend.revenueBreakdown(
        form.startDate,
        form.endDate,
        tenantId,
        undefined,
        form.locationId || undefined,
      )
      setBreakdown(data)
    } catch (reason) {
      setError(extractErrorMessage(reason))
    } finally {
      setExporting(false)
    }
  }

  async function exportFile(kind: 'transactions' | 'revenue') {
    setExporting(true)
    setError('')
    try {
      if (kind === 'transactions') {
        await backend.exportTransactions({ ...buildFilters(form), tenantId }, format)
      } else {
        if (!form.startDate || !form.endDate) {
          throw new Error('Xuất doanh thu yêu cầu ngày bắt đầu và ngày kết thúc.')
        }
        await backend.exportRevenue(
          form.startDate,
          form.endDate,
          tenantId,
          format,
          undefined,
          form.locationId || undefined,
        )
      }
    } catch (reason) {
      setError(extractErrorMessage(reason))
    } finally {
      setExporting(false)
    }
  }

  return (
    <>
      <form className="report-filters panel" onSubmit={handleSubmit}>
        <div className="report-filters-top">
          <div className="report-presets">
            <span>Chọn nhanh kỳ báo cáo:</span>
            {PRESET_OPTIONS.map(({ period, label }) => (
              <button
                key={period}
                type="button"
                className={activePreset === period ? 'active' : ''}
                onClick={() => applyPreset(period)}
              >
                {label}
              </button>
            ))}
          </div>
          {canExport && (
            <label style={{ display: 'inline-flex', alignItems: 'center', gap: 8, margin: 0 }}>
              <span>Định dạng xuất:</span>
              <select
                style={{ height: 34, padding: '0 10px' }}
                value={format}
                onChange={(event) => setFormat(event.target.value as ExportFormat)}
              >
                <option value="xlsx">Excel (.xlsx)</option>
                <option value="csv">CSV (.csv)</option>
              </select>
            </label>
          )}
        </div>

        <label>
          Mã tham chiếu
          <input
            placeholder="VD: PAY-..."
            value={form.reference}
            onChange={(event) => setForm({ ...form, reference: event.target.value })}
          />
        </label>

        <label>
          Mã đơn hàng
          <input
            placeholder="VD: 101"
            value={form.orderId}
            onChange={(event) => setForm({ ...form, orderId: event.target.value })}
          />
        </label>

        <label>
          Trạng thái
          <select
            value={form.status}
            onChange={(event) => setForm({ ...form, status: event.target.value })}
          >
            <option value="">Tất cả trạng thái</option>
            {Object.entries(TRANSACTION_STATUS_LABELS).map(([status, label]) => (
              <option key={status} value={status}>
                {label}
              </option>
            ))}
          </select>
        </label>

        {locations.length > 0 && (
          <label>
            Địa điểm
            <select
              value={form.locationId}
              onChange={(event) => setForm({ ...form, locationId: event.target.value })}
            >
              <option value="">Tất cả địa điểm</option>
              {locations.map((location) => (
                <option key={location.locationId} value={location.locationId}>
                  {location.name}
                </option>
              ))}
            </select>
          </label>
        )}

        <label>
          Từ ngày
          <input
            type="date"
            value={form.startDate}
            onChange={(event) => {
              setActivePreset(null)
              setForm({ ...form, startDate: event.target.value })
            }}
          />
        </label>

        <label>
          Đến ngày
          <input
            type="date"
            value={form.endDate}
            onChange={(event) => {
              setActivePreset(null)
              setForm({ ...form, endDate: event.target.value })
            }}
          />
        </label>

        <div className="report-actions">
          <div className="report-actions-group">
            <button className="primary">Áp dụng lọc</button>
            <button type="button" onClick={handleReset}>
              Xóa lọc
            </button>
          </div>
          <div className="report-actions-group">
            <button type="button" disabled={exporting} onClick={() => void loadBreakdown()}>
              Phân bổ doanh thu
            </button>
            {canExport && (
              <>
                <button
                  type="button"
                  disabled={exporting}
                  onClick={() => void exportFile('transactions')}
                >
                  Xuất giao dịch
                </button>
                <button
                  type="button"
                  disabled={exporting}
                  onClick={() => void exportFile('revenue')}
                >
                  Xuất doanh thu
                </button>
              </>
            )}
          </div>
        </div>

        {error && <div className="error-box full">{error}</div>}
      </form>

      {breakdown && (
        <section className="panel">
          <h3>
            Phân bổ doanh thu ({breakdown.startDate} → {breakdown.endDate}) — Tổng:{' '}
            {formatCurrency(breakdown.totalRevenue)} ({breakdown.totalPaidTransactions} giao dịch PAID)
          </h3>
          <div className="metric-grid">
            <BreakdownCard title="Theo thương hiệu" prefix="Tenant" items={breakdown.byTenant} />
            <BreakdownCard title="Theo máy Kiosk" prefix="Máy" items={breakdown.byMachine} />
            <BreakdownCard title="Theo sản phẩm" prefix="SP" items={breakdown.byProduct} />
          </div>
        </section>
      )}
    </>
  )
}
