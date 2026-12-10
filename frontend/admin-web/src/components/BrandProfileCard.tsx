import type { Tenant } from '../api/types'

type BrandProfileCardProps = {
  loading: boolean
  tenant?: Tenant | null
  statusLabel: string
}

export function BrandProfileCard({ loading, tenant, statusLabel }: BrandProfileCardProps) {
  if (loading) return <section className="panel"><div className="empty"><span className="spinner" /> Đang tải hồ sơ thương hiệu…</div></section>
  if (!tenant) return <section className="panel"><div className="empty">Không tìm thấy hồ sơ thương hiệu.</div></section>

  const fields = [
    { label: 'Mã thương hiệu', value: tenant.code },
    { label: 'ID hệ thống', value: '#' + tenant.id },
    { label: 'Email liên hệ', value: tenant.contactEmail || '—' },
    { label: 'Số điện thoại', value: tenant.contactPhone || '—' },
    { label: 'Mô tả thương hiệu', value: tenant.description || 'Chưa cập nhật mô tả.', full: true },
    { label: 'Nội dung hiển thị trên Kiosk', value: tenant.kioskContent || 'Chưa cập nhật nội dung Kiosk.', full: true },
  ]

  return (
    <section className="panel">
      <div className="brand-profile-card">
        <div className="brand-profile-head">
          <div className="brand-profile-identity">
            {tenant.logoUrl
              ? <img className="brand-profile-logo" src={tenant.logoUrl} alt={tenant.name} />
              : <div className="brand-profile-logo">{tenant.name.slice(0, 1).toUpperCase()}</div>}
            <div>
              <h2>{tenant.name}</h2>
              <span className={`badge ${tenant.status.toLowerCase()}`}>{statusLabel}</span>
            </div>
          </div>
        </div>
        <div className="brand-profile-grid">
          {fields.map(field => (
            <div key={field.label} className={`brand-profile-item${field.full ? ' full' : ''}`}>
              <span>{field.label}</span>
              <strong>{field.value}</strong>
            </div>
          ))}
        </div>
      </div>
    </section>
  )
}
