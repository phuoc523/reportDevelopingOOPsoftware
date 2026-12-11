import { useCallback, useEffect, useMemo, useRef, useState } from 'react'
import type { FormEvent } from 'react'
import './Admin.css'
import { ApiError, authToken, clearApiCache } from './api/client'
import { backend } from './api/scentStation'
import type { Account, Alert, Bottle, BottleInstallation, Campaign, InventoryBatch, Location, Machine, MaintenanceTicket, PaymentReview, Permission, Principal, Product, PublicTenantSummary, Role, Slot, Tenant } from './api/types'
import { CampaignForm, ProductPriceForm } from './components/CatalogForms'
import { AccountSettingsModal, Modal, TenantForm, UserForm } from './components/IdentityForms'
import { canManageAccount } from './config/rbac'
import { LocationForm, MachineForm, SlotForm } from './components/MachineForms'
import { InventoryDisposeForm, InventoryForm, InventoryWorkflowForm, MaintenanceForm, MaintenanceWorkflowForm, resolveLinkedAlertsAfterMaintenance } from './components/OperationForms'
import type { InventoryDisposeTarget, InventoryWorkflowPrefill } from './components/OperationForms'
import { NotificationCenter } from './components/NotificationCenter'
import { ReportingTools } from './components/ReportingTools'
import type { TransactionFilters } from './components/ReportingTools'
import {
  aggregateOperationalReports,
  periodRange,
  transactionSummaryForTenant,
} from './utils/reportingHelpers'
import type { DashboardPeriod, ReportRow as Row } from './utils/reportingHelpers'

type Page = 'dashboard' | 'tenants' | 'users' | 'products' | 'campaigns' | 'machines' | 'inventory' | 'alerts' | 'maintenance' | 'orders' | 'transactions' | 'audit'
type OrderKind = 'ALL' | 'ORDER' | 'PAYMENT' | 'REVIEW'
type InventoryKind = 'ALL' | 'BATCH' | 'BOTTLE' | 'MOVEMENT'
type NavigationKind = OrderKind | InventoryKind

const pages: Array<{ id: Page; label: string; icon: string; section: 'overview' | 'ops' | 'biz' | 'admin'; permissions?: Permission[] }> = [
  { id: 'dashboard', label: 'Tổng quan', icon: 'space_dashboard', section: 'overview', permissions: ['REPORT_READ', 'PLATFORM_REPORT_READ'] },
  { id: 'machines', label: 'Kiosk', icon: 'smart_toy', section: 'ops', permissions: ['MACHINE_READ'] },
  { id: 'inventory', label: 'Kho', icon: 'inventory_2', section: 'ops', permissions: ['INVENTORY_READ'] },
  { id: 'alerts', label: 'Cảnh báo', icon: 'warning_amber', section: 'ops', permissions: ['ALERT_READ'] },
  { id: 'maintenance', label: 'Bảo trì', icon: 'build', section: 'ops', permissions: ['MAINTENANCE_READ'] },
  { id: 'products', label: 'Sản phẩm', icon: 'spa', section: 'biz', permissions: ['CATALOG_READ'] },
  { id: 'campaigns', label: 'Chiến dịch', icon: 'sell', section: 'biz', permissions: ['CATALOG_READ', 'CAMPAIGN_MANAGE'] },
  { id: 'orders', label: 'Đơn hàng & thanh toán', icon: 'receipt_long', section: 'biz', permissions: ['ORDER_READ'] },
  { id: 'transactions', label: 'Giao dịch & báo cáo', icon: 'bar_chart', section: 'biz', permissions: ['REPORT_READ', 'PLATFORM_REPORT_READ'] },
  { id: 'tenants', label: 'Thương hiệu', icon: 'storefront', section: 'admin', permissions: ['TENANT_MANAGE', 'BRAND_PROFILE_READ'] },
  { id: 'users', label: 'Tài khoản & phân quyền', icon: 'manage_accounts', section: 'admin', permissions: ['BRAND_USER_MANAGE'] },
  { id: 'audit', label: 'Nhật ký hệ thống', icon: 'history', section: 'admin', permissions: ['AUDIT_READ', 'PLATFORM_AUDIT_READ'] },
]

const navSections: Array<{ id: 'overview' | 'ops' | 'biz' | 'admin'; title: string }> = [
  { id: 'overview', title: 'Tổng quan' },
  { id: 'ops', title: 'Vận hành' },
  { id: 'biz', title: 'Kinh doanh' },
  { id: 'admin', title: 'Quản trị' },
]

const orderNavigation: Array<{ kind: OrderKind; label: string }> = [
  { kind: 'ALL', label: 'Tất cả giao dịch' },
  { kind: 'ORDER', label: 'Danh sách đơn hàng' },
  { kind: 'PAYMENT', label: 'Thanh toán' },
  { kind: 'REVIEW', label: 'Cần đối soát' },
]

const inventoryNavigation: Array<{ kind: InventoryKind; label: string }> = [
  { kind: 'ALL', label: 'Tổng quan kho' },
  { kind: 'BATCH', label: 'Lô hàng' },
  { kind: 'BOTTLE', label: 'Chai nước hoa' },
  { kind: 'MOVEMENT', label: 'Biến động kho' },
]

const groupedNavigationPages: Page[] = ['inventory', 'orders']

function AdminNavigation({ menu, page, platform, orderKind, inventoryKind, orderCounts, inventoryCounts, pendingStaffCount, navigate }: {
  menu: typeof pages
  page: Page
  platform: boolean
  orderKind: OrderKind
  inventoryKind: InventoryKind
  orderCounts: { orders: number; payments: number; reviews: number }
  inventoryCounts: { summary: number; batches: number; bottles: number; movements: number }
  pendingStaffCount: number
  navigate: (target: Page, kind?: NavigationKind) => void
}) {
  const [openGroup, setOpenGroup] = useState<Page | null>(groupedNavigationPages.includes(page) ? page : null)
  useEffect(() => { setOpenGroup(groupedNavigationPages.includes(page) ? page : null) }, [page])
  const orderCountFor = (kind: OrderKind) => kind === 'ALL'
    ? orderCounts.orders + orderCounts.payments + orderCounts.reviews
    : kind === 'ORDER' ? orderCounts.orders : kind === 'PAYMENT' ? orderCounts.payments : orderCounts.reviews
  const inventoryCountFor = (kind: InventoryKind) => kind === 'ALL'
    ? inventoryCounts.summary
    : kind === 'BATCH' ? inventoryCounts.batches : kind === 'BOTTLE' ? inventoryCounts.bottles : inventoryCounts.movements

  const groups: Partial<Record<Page, { children: Array<{ kind: NavigationKind; label: string }>; selected: NavigationKind; count: (kind: NavigationKind) => number | null }>> = {
    inventory: { children: inventoryNavigation, selected: inventoryKind, count: (kind) => inventoryCountFor(kind as InventoryKind) },
    orders: { children: orderNavigation, selected: orderKind, count: (kind) => orderCountFor(kind as OrderKind) },
  }

  return <nav className="admin-navigation sidebar__nav" aria-label="Điều hướng quản trị">
    {navSections.map((section) => {
      const sectionItems = menu.filter((item) => item.section === section.id)
      if (!sectionItems.length) return null
      return <div className="nav-section" key={section.id}>
        <div className="nav-section__label">{section.title}</div>
        <div className="nav-list">
          {sectionItems.map((item) => {
            const label = item.id === 'tenants' && !platform ? 'Hồ sơ thương hiệu' : item.label
            const group = groups[item.id]
            if (!group) return <button
              type="button"
              key={item.id}
              className={`nav-item ${page === item.id ? 'active' : ''}`}
              onClick={() => navigate(item.id)}
            ><span className="material-symbols-outlined nav-icon" aria-hidden="true">{item.icon}</span><span className="nav-label">{label}</span>{item.id === 'users' && pendingStaffCount > 0 && <span className="nav-badge">+{pendingStaffCount}</span>}</button>
            const isOpen = openGroup === item.id
            return <div className={`nav-group ${page === item.id ? 'active' : ''}`} key={item.id}>
              <button
                type="button"
                className={`nav-item nav-parent ${page === item.id ? 'active' : ''}`}
                aria-expanded={isOpen}
                aria-controls={`${item.id}-submenu`}
                onClick={() => {
                  if (page === item.id) setOpenGroup((current) => current === item.id ? null : item.id)
                  else {
                    setOpenGroup(item.id)
                    navigate(item.id, 'ALL')
                  }
                }}
              >
                <span className="material-symbols-outlined nav-icon" aria-hidden="true">{item.icon}</span><span className="nav-label">{label}</span><span className="material-symbols-outlined nav-chevron-icon" aria-hidden="true">{isOpen ? 'expand_more' : 'chevron_right'}</span>
              </button>
              {isOpen && <div className="nav-submenu" id={`${item.id}-submenu`}>
                {group.children.map((child) => {
                  const count = group.count(child.kind)
                  return <button
                    type="button"
                    key={child.kind}
                    className={page === item.id && group.selected === child.kind ? 'active' : ''}
                    aria-current={page === item.id && group.selected === child.kind ? 'page' : undefined}
                    onClick={() => navigate(item.id, child.kind)}
                  ><span>{child.label}</span>{count !== null && <small>{count}</small>}</button>
                })}
              </div>}
            </div>
          })}
        </div>
      </div>
    })}
  </nav>
}

const labels: Record<string, string> = {
  id: 'ID', kind: 'Loại dữ liệu', name: 'Tên', code: 'Mã', status: 'Trạng thái', tenantId: 'Mã thương hiệu', tenantName: 'Thương hiệu', productId: 'Mã sản phẩm', productName: 'Sản phẩm', machineId: 'Máy',
  username: 'Tài khoản', fullName: 'Họ tên', email: 'Email', roles: 'Vai trò', active: 'Hoạt động', locked: 'Đã khóa', pendingApproval: 'Chờ duyệt vai trò',
  defaultPrice: 'Phí trải nghiệm', bottleVolumeMl: 'Dung tích chai (ml)', orderType: 'Loại đơn', available: 'Khả dụng', fragranceNotes: 'Nhóm hương', serialNumber: 'Serial', locationId: 'Địa điểm', machineName: 'Kiosk',
  operationalStatus: 'Vận hành', deviceRegistrationStatus: 'Đăng ký thiết bị', slotNumber: 'Đầu phun', slotCode: 'Mã đầu phun', cartridgeId: 'Mã hộp hương', doseMl: 'Lưu lượng (ml/lượt)', installedBottleCode: 'Chai đang lắp', remainingMl: 'Còn lại (ml)', estimatedSprays: 'Lượt xịt ước tính', stockThreshold: 'Ngưỡng tồn', price: 'Giá xịt thử', locationName: 'Địa điểm', imageUrl: 'Hình ảnh',
  summary: 'Nội dung', severity: 'Mức độ', type: 'Loại', title: 'Tiêu đề', priority: 'Ưu tiên', critical: 'Khẩn cấp',
  totalAmount: 'Tổng tiền', currency: 'Tiền tệ', reference: 'Tham chiếu', orderId: 'Đơn hàng', amount: 'Số tiền', items: 'Sản phẩm',
  createdAt: 'Tạo lúc', updatedAt: 'Cập nhật', lastSeenAt: 'Gần nhất', occurredAt: 'Thời gian', action: 'Hành động', outcome: 'Kết quả',
  totalTransactions: 'Tổng giao dịch', successfulTransactions: 'Thành công', pendingTransactions: 'Đang chờ', failedTransactions: 'Thất bại', expiredTransactions: 'Hết hạn', refundedTransactions: 'Đã hoàn tiền',
  total: 'Tổng số', online: 'Trực tuyến', offline: 'Ngoại tuyến', unstable: 'Không ổn định', disabled: 'Đã tắt', maintenance: 'Đang bảo trì', error: 'Lỗi', unknown: 'Không xác định',
  open: 'Đang mở', acknowledged: 'Đã xác nhận', assigned: 'Đã phân công', escalated: 'Đã chuyển cấp', resolved: 'Đã xử lý',
  bottles: 'Tổng số chai', installed: 'Đã lắp', nearlyEmpty: 'Sắp hết', empty: 'Đã hết', damaged: 'Hư hỏng',
  batchCode: 'Mã lô', bottleCode: 'Mã chai',
  initialQuantity: 'Dung tích ban đầu (ml)', currentQuantity: 'Tổng dung tích trong kho (ml)', calibratedConsumptionPerSpray: 'Mỗi lượt xịt (ml)', quantityBefore: 'Dung tích trước (ml)', quantityAfter: 'Dung tích sau (ml)',
  contactPhone: 'Điện thoại', machineCount: 'Số máy', onlineMachineCount: 'Máy online', adminCount: 'Quản trị viên', assignedTo: 'Người xử lý', assignedToActorId: 'Kỹ thuật viên', dispensingStatus: 'Kết quả phun',
  dueAt: 'Hạn xử lý', receivedAt: 'Ngày nhập', expiryDate: 'Hạn sử dụng', slotId: 'Đầu phun (ID)', movementType: 'Loại biến động', reason: 'Lý do', reconciliationFlag: 'Đối soát phun', manualReviewRequired: 'Cần đối soát thủ công', manualReviewReason: 'Lý do đối soát', resolvedAt: 'Xử lý lúc', resolvedBy: 'Người xử lý', paidAt: 'Thanh toán lúc', contactEmail: 'Email liên hệ', approved: 'Duyệt phiếu',
  discountType: 'Loại giảm giá', discountValue: 'Giá trị giảm', startAt: 'Bắt đầu', endAt: 'Kết thúc', actorId: 'Người thực hiện', targetType: 'Loại đối tượng', targetId: 'ID đối tượng', description: 'Mô tả', receivedQuantity: 'Số lượng nhập', cancelReason: 'Lý do hủy', cancelledAt: 'Hủy lúc', bottleId: 'ID chai', batchId: 'ID lô hàng',
  bottleCount: 'Số chai', totalRemainingMl: 'Tổng dung tích trong kho', availableBottles: 'Chai sẵn sàng', installedBottles: 'Chai đã lắp', nearlyEmptyBottles: 'Chai sắp hết', batchCount: 'Số lô hàng', totalInitialMl: 'Tổng dung tích ban đầu', batchProducts: 'Sản phẩm / chai trong lô',
  commandId: 'Mã lệnh phun', expiresAt: 'Hết hạn lúc', customerId: 'Mã khách hàng', paymentMethod: 'Phương thức thanh toán', qrCodeUrl: 'Đường dẫn QR', qrPayload: 'Dữ liệu QR', providerReference: 'Mã đối tác thanh toán', dispensedAt: 'Phun lúc', failureCode: 'Mã lỗi', failureReason: 'Lý do lỗi', resolutionNotes: 'Ghi chú xử lý', acknowledgedAt: 'Xác nhận lúc', acknowledgedBy: 'Người xác nhận', assignedAt: 'Phân công lúc', escalatedAt: 'Chuyển cấp lúc', firstSeenAt: 'Phát hiện lần đầu', reopenCount: 'Số lần mở lại', source: 'Nguồn', dedupeKey: 'Khóa định danh', beforeValue: 'Giá trị trước', afterValue: 'Giá trị sau', referenceId: 'Mã tham chiếu', paymentStatus: 'Trạng thái thanh toán', orderStatus: 'Trạng thái đơn',
}

const titles: Record<Page, [string, string]> = {
  dashboard: ['Tổng quan vận hành', 'Số liệu tổng hợp theo thời gian thực từ các dịch vụ'], tenants: ['Thương hiệu', 'Hồ sơ và trạng thái hoạt động của từng thương hiệu'],
  users: ['Tài khoản & phân quyền', 'Quản lý vai trò, quyền bổ sung và phạm vi vận hành'], products: ['Danh mục sản phẩm', 'Sản phẩm nước hoa theo từng thương hiệu'],
  campaigns: ['Chiến dịch khuyến mãi', 'Mức giảm giá và thời gian áp dụng theo sản phẩm'], machines: ['Kiosk', 'Trạng thái kết nối, địa điểm lắp đặt và quản lý đầu phun'],
  inventory: ['Kho', 'Lô nhập, chai nước hoa và lịch sử biến động kho'], alerts: ['Cảnh báo', 'Theo dõi và xử lý sự cố thiết bị'],
  maintenance: ['Bảo trì', 'Phiếu bảo trì theo phạm vi vận hành'], orders: ['Đơn hàng & thanh toán', 'Theo dõi đơn hàng, giao dịch thanh toán và đối soát'],
  transactions: ['Giao dịch & báo cáo', 'Dữ liệu giao dịch được đồng bộ từ dịch vụ đơn hàng'], audit: ['Nhật ký hệ thống', 'Lịch sử thao tác được backend ghi nhận'],
}

const valueLabels: Record<string, string> = {
  TRIAL: 'Trải nghiệm xịt thử', BOTTLE: 'Đơn chai cũ (ngừng hỗ trợ)',
  ACTIVE: 'Đang hoạt động', SUSPENDED: 'Tạm ngưng', ONLINE: 'Trực tuyến', OFFLINE: 'Ngoại tuyến', UNSTABLE: 'Không ổn định', DISABLED: 'Đã tắt', ERROR: 'Lỗi', MAINTENANCE: 'Đang bảo trì',
  AVAILABLE: 'Sẵn sàng', INSTALLED: 'Đã lắp', NEARLY_EMPTY: 'Sắp hết', EMPTY: 'Đã hết', DAMAGED: 'Hư hỏng', EXPIRED: 'Hết hạn',
  INSTALL: 'Lắp vào máy', REMOVE: 'Tháo khỏi máy', REPLACE: 'Thay chai', REFILL: 'Nạp thêm dung dịch', BATCH_RECEIVE: 'Nhập lô hàng', BATCH_CANCEL: 'Hủy lô hàng', CUSTOMER_CONSUMPTION: 'Khách phun', DIAGNOSTIC_CONSUMPTION: 'Phun kiểm tra', DISPOSE: 'Hủy / thanh lý', ADJUSTMENT: 'Điều chỉnh',
  OPEN: 'Đang mở', ACKNOWLEDGED: 'Đã xác nhận', ASSIGNED: 'Đã phân công', IN_PROGRESS: 'Đang thực hiện', WAITING_FOR_PARTS: 'Chờ linh kiện', READY_FOR_TEST: 'Đã hoàn thành (Chờ đóng phiếu)', ESCALATED: 'Đã chuyển cấp', RESOLVED: 'Đã xử lý',
  PENDING: 'Đang chờ', PAID: 'Đã thanh toán', FAILED: 'Thất bại', CONFIRMED: 'Đã xác nhận', ACCEPTED: 'Đã tiếp nhận lệnh', DISPENSING: 'Đang phun', DISPENSED: 'Đã phun', COMPLETED: 'Hoàn tất', PROCESSING: 'Đang xử lý', SHIPPED: 'Đang giao', DELIVERED: 'Hoàn tất', CANCELLED: 'Đã hủy', REFUNDED: 'Đã hoàn tiền',
  LOW_STOCK: 'Sắp hết nước hoa', MACHINE_OFFLINE: 'Máy mất kết nối', DEVICE: 'Thiết bị', INVENTORY: 'Kho hàng', MONITOR: 'Giám sát', MANUAL: 'Thủ công', QR: 'Thanh toán QR', MOCK_QR: 'QR giả lập',
  LOW: 'Thấp', MEDIUM: 'Trung bình', HIGH: 'Cao', CRITICAL: 'Nghiêm trọng', URGENT: 'Khẩn cấp',
  PLATFORM_SUPER_ADMIN: 'Quản trị nền tảng', BRAND_ADMIN: 'Quản trị thương hiệu', OPERATIONS_MANAGER: 'Quản lý vận hành', TECHNICIAN: 'Kỹ thuật viên', INVENTORY_STAFF: 'Nhân viên kho', CUSTOMER: 'Khách hàng',
  BATCH: 'Lô nhập', MOVEMENT: 'Biến động kho', ORDER: 'Đơn hàng', PAYMENT: 'Thanh toán', REVIEW: 'Đối soát', MACHINE: 'Kiosk', SLOT: 'Đầu phun',
  PERCENTAGE: 'Theo phần trăm', FIXED_AMOUNT: 'Số tiền cố định', SUCCESS: 'Thành công',
  'local-copy': 'Dữ liệu đồng bộ nội bộ', 'live-tenant-payments': 'Thanh toán trực tiếp theo phạm vi', ok: 'Hoạt động', unavailable: 'Không khả dụng',
  'skipped-missing-tenant': 'Bỏ qua: chưa chọn thương hiệu', 'skipped-invalid-tenant': 'Bỏ qua: mã thương hiệu không hợp lệ',
  'skipped-non-numeric-tenant': 'Bỏ qua: mã thương hiệu không phải số',
  'unsupported-missing-list-api': 'Chưa hỗ trợ: thiếu API danh sách',
  'unsupported-tenant-transaction-schema': 'Chưa hỗ trợ giao dịch theo thương hiệu',
}

const can = (principal: Principal, required?: Permission[]) => !required || required.some((permission) => principal.grants.includes(permission))
const errorText = (error: unknown) => error instanceof ApiError || error instanceof Error ? error.message : 'Không thể hoàn thành yêu cầu.'
function display(value: unknown, key = ''): string {
  if (value === null || value === undefined || value === '') return '—'
  if (typeof value === 'boolean') return key === 'approved' ? (value ? 'Đã chấp nhận' : 'Chờ chấp nhận') : (value ? 'Có' : 'Không')
  if (Array.isArray(value)) return value.map((item) => typeof item === 'object' ? JSON.stringify(item) : (valueLabels[String(item)] ?? String(item))).join(', ') || '—'
  if (typeof value === 'object') return JSON.stringify(value)
  if (/price|amount|revenue|quantity/i.test(key) && !Number.isNaN(Number(value))) return new Intl.NumberFormat('vi-VN').format(Number(value))
  if (/At$|time|date/i.test(key) && typeof value === 'string') { const date = new Date(value); if (!Number.isNaN(date.getTime())) return date.toLocaleString('vi-VN') }
  if ((key === 'kind' || key === 'recordType') && value === 'BOTTLE') return 'Chai nước hoa'
  return valueLabels[String(value)] ?? String(value)
}

function Login({ done, sessionNotice }: { done: (principal: Principal) => void; sessionNotice?: string }) {
  const [authMode, setAuthMode] = useState<'login' | 'register'>('login')
  const [registerStep, setRegisterStep] = useState<1 | 2>(1)
  const [fullName, setFullName] = useState(''); const [email, setEmail] = useState('')
  const [username, setUsername] = useState(''); const [password, setPassword] = useState(''); const [confirmPassword, setConfirmPassword] = useState('')
  const [error, setError] = useState(''); const [notice, setNotice] = useState(''); const [loading, setLoading] = useState(false)

  function handleNextStep(event: FormEvent) {
    event.preventDefault(); setError('')
    if (!fullName.trim() || !email.trim()) { setError('Vui lòng nhập đầy đủ họ tên và email.'); return }
    setRegisterStep(2)
  }

  async function submit(event: FormEvent) {
    event.preventDefault(); setError(''); setNotice(''); setLoading(true)
    try {
      if (authMode === 'login') {
        await backend.login(username.trim(), password)
        done(await backend.me())
      } else {
        if (password.length < 4) { setError('Mật khẩu phải có ít nhất 4 ký tự.'); setLoading(false); return }
        if (password !== confirmPassword) { setError('Mật khẩu xác nhận không khớp.'); setLoading(false); return }
        await backend.registerStaffAccount({ username: username.trim(), email: email.trim(), password, fullName: fullName.trim() })
        setNotice('Đăng ký tài khoản nhân viên thành công! Hãy đăng nhập để gửi phiếu yêu cầu thương hiệu và chức vụ cho Quản trị thương hiệu.')
        setPassword(''); setConfirmPassword(''); setRegisterStep(1); setAuthMode('login')
      }
    } catch (reason) {
      if (authMode === 'login') authToken.clear()
      setError(errorText(reason))
    } finally { setLoading(false) }
  }

  return <main className="login-shell"><section className="login-art"><div className="brand-mark">S.</div><p>SCENTSTATION</p><h1>Vận hành mọi điểm chạm hương thơm.</h1><span>Trung tâm quản trị dành cho nhân sự &amp; thương hiệu</span></section><section className="login-panel"><form onSubmit={authMode === 'register' && registerStep === 1 ? handleNextStep : submit} className="login-card"><p className="eyebrow">CỔNG QUẢN TRỊ &amp; NHÂN VIÊN</p><h2>{authMode === 'login' ? 'Đăng nhập' : registerStep === 1 ? 'Đăng ký nhân viên (Bước 1/2)' : 'Tạo tài khoản (Bước 2/2)'}</h2><nav className="order-tabs" style={{ justifyContent: 'flex-start' }}><button type="button" className={authMode === 'login' ? 'active' : ''} onClick={() => { setAuthMode('login'); setError('') }}>Đăng nhập</button><button type="button" className={authMode === 'register' ? 'active' : ''} onClick={() => { setAuthMode('register'); setRegisterStep(1); setError(''); setNotice('') }}>Đăng ký nhân viên</button></nav>{sessionNotice && !error && !notice && <div className="error-box">{sessionNotice}</div>}{notice && <div className="notice">✓ {notice}</div>}{authMode === 'login' ? (<><label>Tên đăng nhập<input autoFocus required value={username} onChange={(event) => setUsername(event.target.value)} autoComplete="username" /></label><label>Mật khẩu<input required type="password" value={password} onChange={(event) => setPassword(event.target.value)} autoComplete="current-password" /></label></>) : registerStep === 1 ? (<><label>Họ và tên<input autoFocus required maxLength={120} placeholder="Nhập họ tên của bạn" value={fullName} onChange={(event) => setFullName(event.target.value)} /></label><label>Email<input required type="email" maxLength={160} placeholder="email@example.com" value={email} onChange={(event) => setEmail(event.target.value)} /></label></>) : (<><small style={{ color: '#6e7872' }}>Thông tin: <strong>{fullName}</strong> ({email})</small><label>Tên đăng nhập<input autoFocus required minLength={3} maxLength={80} value={username} onChange={(event) => setUsername(event.target.value)} autoComplete="username" /></label><label>Mật khẩu (tối thiểu 4 ký tự)<input required type="password" minLength={4} maxLength={72} value={password} onChange={(event) => setPassword(event.target.value)} autoComplete="new-password" /></label><label>Xác nhận mật khẩu<input required type="password" minLength={4} maxLength={72} value={confirmPassword} onChange={(event) => setConfirmPassword(event.target.value)} autoComplete="new-password" /></label></>)}{error && <div className="error-box">{error}</div>}<div style={{ display: 'flex', gap: 10 }}>{authMode === 'register' && registerStep === 2 && <button type="button" style={{ flex: '0 0 auto' }} onClick={() => { setRegisterStep(1); setError('') }}>← Quay lại</button>}<button className="primary" style={{ flex: 1 }} disabled={loading}>{loading ? 'Đang xử lý…' : authMode === 'login' ? 'Đăng nhập' : registerStep === 1 ? 'Tiếp tục →' : 'Hoàn tất đăng ký'}</button></div></form></section></main>
}

function StaffOnboarding({ principal, refreshPrincipal, exit }: { principal: Principal; refreshPrincipal: (next: Principal) => void; exit: () => void }) {
  const [tenants, setTenants] = useState<PublicTenantSummary[]>([])
  const [tenantId, setTenantId] = useState(principal.tenantId ? String(principal.tenantId) : '')
  const [requestedRole, setRequestedRole] = useState<Role>('OPERATIONS_MANAGER')
  const [busy, setBusy] = useState(false); const [error, setError] = useState(''); const [notice, setNotice] = useState('')
  const [showAccountSettings, setShowAccountSettings] = useState(false)
  const isPending = Boolean(principal.tenantId && principal.grants.length === 0)

  useEffect(() => {
    void backend.publicTenants().then((list) => {
      setTenants(list)
      if (!tenantId && list[0]) setTenantId(String(list[0].id))
    }).catch(() => undefined)
  }, [])

  async function submitRequest(event: FormEvent) {
    event.preventDefault(); setError(''); setNotice(''); setBusy(true)
    try {
      const res = await backend.submitStaffRoleRequest({ tenantId: Number(tenantId), requestedRole })
      setNotice(res.message)
      refreshPrincipal(await backend.me())
    } catch (reason) {
      setError(errorText(reason))
    } finally { setBusy(false) }
  }

  async function recheck() {
    setBusy(true); setError('')
    try {
      const latest = await backend.me()
      refreshPrincipal(latest)
      if (!latest.grants.length) setNotice('Phiếu yêu cầu vẫn đang chờ Quản trị thương hiệu phê duyệt.')
    } catch (reason) { setError(errorText(reason)) } finally { setBusy(false) }
  }

  async function logout() { try { await backend.logout() } catch { /* ignore */ } clearApiCache(); authToken.clear(); exit() }

  const brandName = tenants.find((t) => String(t.id) === String(principal.tenantId))?.name ?? (principal.tenantId ? `Thương hiệu #${principal.tenantId}` : '—')
  return (
    <main className="login-shell">
      <section className="login-art">
        <div className="brand-mark">S.</div>
        <p>SCENTSTATION</p>
        <h1>Phiếu yêu cầu gia nhập thương hiệu.</h1>
        <span>Xin chào <strong>{principal.username}</strong> — hoàn tất thông tin làm việc để Quản trị thương hiệu phê duyệt vai trò.</span>
      </section>
      <section className="login-panel">
        <div className="login-card">
          <p className="eyebrow">YÊU CẦU CẤP VAI TRÒ NHÂN VIÊN</p>
          <h2>{isPending ? 'Đang chờ phê duyệt' : 'Gửi phiếu yêu cầu'}</h2>
          {notice && <div className="notice">✓ {notice}</div>}
          {error && <div className="error-box">{error}</div>}
          {isPending ? (
            <>
              <div className="slot-sync-box">
                <p style={{ margin: '0 0 6px' }}><strong>Tài khoản:</strong> {principal.username}</p>
                <p style={{ margin: '0 0 6px' }}><strong>Thương hiệu:</strong> {brandName}</p>
                <p style={{ margin: 0 }}><strong>Chức vụ đề nghị:</strong> {principal.roles.map((r) => valueLabels[r] ?? r).join(', ')}</p>
              </div>
              <p style={{ margin: 0, color: '#6e7872', fontSize: 13 }}>Phiếu yêu cầu đã được gửi tới Quản trị thương hiệu. Sau khi được phê duyệt, bạn có thể vào hệ thống làm việc ngay.</p>
              <div style={{ display: 'flex', gap: 10, flexWrap: 'wrap' }}>
                <button type="button" className="primary" style={{ flex: 1 }} disabled={busy} onClick={() => void recheck()}>{busy ? 'Đang kiểm tra…' : '↻ Kiểm tra trạng thái duyệt'}</button>
                <button type="button" onClick={() => setShowAccountSettings(true)}>⚙ Tài khoản</button>
                <button type="button" onClick={() => void logout()}>Đăng xuất</button>
              </div>
            </>
          ) : (
            <form onSubmit={submitRequest} style={{ display: 'grid', gap: 14 }}>
              <label>
                Tên thương hiệu
                <select required value={tenantId} onChange={(e) => setTenantId(e.target.value)}>
                  <option value="">— Chọn thương hiệu —</option>
                  {tenants.map((t) => <option key={t.id} value={String(t.id)}>{t.name} ({t.code})</option>)}
                </select>
              </label>
              <label>
                Chức vụ / vai trò đề nghị
                <select required value={requestedRole} onChange={(e) => setRequestedRole(e.target.value as Role)}>
                  <option value="OPERATIONS_MANAGER">Quản lý vận hành</option>
                  <option value="TECHNICIAN">Kỹ thuật viên</option>
                  <option value="INVENTORY_STAFF">Nhân viên kho</option>
                </select>
              </label>
              <div style={{ display: 'flex', gap: 10, flexWrap: 'wrap' }}>
                <button className="primary" style={{ flex: 1 }} disabled={busy || !tenantId}>{busy ? 'Đang gửi…' : 'Gửi phiếu yêu cầu'}</button>
                <button type="button" onClick={() => setShowAccountSettings(true)}>⚙ Tài khoản</button>
                <button type="button" onClick={() => void logout()}>Đăng xuất</button>
              </div>
            </form>
          )}
        </div>
      </section>
      {showAccountSettings && <AccountSettingsModal principal={principal} brandCode={tenants.find((t) => String(t.id) === String(principal.tenantId || tenantId))?.code} close={() => setShowAccountSettings(false)} savedUsername={(next, message) => { refreshPrincipal(next); setNotice(message) }} savedPassword={(message) => setNotice(message)} />}
    </main>
  )
}

function Table({ rows, columns, action, onSelect }: { rows: Row[]; columns: string[]; action: (row: Row) => React.ReactNode; onSelect?: (row: Row) => void }) {
  const [pageSize, setPageSize] = useState(10)
  const [currentPage, setCurrentPage] = useState(1)
  const totalPages = Math.max(1, Math.ceil(rows.length / pageSize))
  const safePage = Math.min(currentPage, totalPages)

  useEffect(() => {
    setCurrentPage(1)
  }, [rows.length, columns.join(','), pageSize])

  if (!rows.length) return <div className="empty">Không có dữ liệu phù hợp từ backend.</div>

  const startIndex = (safePage - 1) * pageSize
  const pageRows = rows.slice(startIndex, startIndex + pageSize)
  const renderedActions = pageRows.map(action)
  const hasActions = renderedActions.some(Boolean)

  const pageNumbers: Array<number | 'ellipsis'> = []
  for (let p = 1; p <= totalPages; p += 1) {
    if (p === 1 || p === totalPages || Math.abs(p - safePage) <= 1) {
      pageNumbers.push(p)
    } else if (pageNumbers[pageNumbers.length - 1] !== 'ellipsis') {
      pageNumbers.push('ellipsis')
    }
  }

  return <>
    <div className="table-wrap"><table><thead><tr>{columns.map((column) => <th key={column}>{labels[column] ?? column}</th>)}{hasActions && <th className="actions-head">Thao tác</th>}</tr></thead><tbody>{pageRows.map((row, index) => <tr key={`${String(row.kind ?? 'ROW')}:${String(row.id ?? row.reference ?? row.code ?? 'unknown')}:${startIndex + index}`} className={onSelect ? 'row-clickable' : undefined} onClick={(event) => { if (!onSelect) return; if ((event.target as HTMLElement).closest('button, a, input, select, label')) return; onSelect(row) }}>{columns.map((column) => <td key={column} title={column === 'imageUrl' ? undefined : display(row[column], column)}>{column === 'imageUrl' ? (typeof row[column] === 'string' && row[column].trim() ? <img className="product-thumb" src={String(row[column])} alt="Ảnh sản phẩm" onError={(event) => { event.currentTarget.style.display = 'none' }} /> : <span className="product-thumb product-thumb--placeholder" aria-hidden="true">{String(row.name ?? 'SP').trim().slice(0, 2).toUpperCase()}</span>) : column === 'status' || column.endsWith('Status') ? <span className={`badge ${String(row[column]).toLowerCase()}`}>{display(row[column], column)}</span> : display(row[column], column)}</td>)}{hasActions && <td className="actions"><div className="actions-wrap">{renderedActions[index]}</div></td>}</tr>)}</tbody></table></div>
    <div className="pagination-bar" aria-label="Phân trang dữ liệu">
      <div className="pagination-info">
        <span>Hiển thị <strong>{startIndex + 1}–{Math.min(startIndex + pageSize, rows.length)}</strong> / {rows.length} bản ghi</span>
        <label className="pagination-size">
          <span>Mỗi trang</span>
          <select aria-label="Số dòng mỗi trang" value={pageSize} onChange={(event) => setPageSize(Number(event.target.value))}>
            <option value={10}>10</option>
            <option value={20}>20</option>
            <option value={50}>50</option>
          </select>
        </label>
      </div>
      {totalPages > 1 && (
        <div className="pagination-controls">
          <button type="button" disabled={safePage <= 1} onClick={() => setCurrentPage(safePage - 1)}>← Trước</button>
          {pageNumbers.map((item, idx) => item === 'ellipsis'
            ? <span key={`e-${idx}`} className="pagination-ellipsis">…</span>
            : <button type="button" key={item} className={item === safePage ? 'active' : undefined} aria-current={item === safePage ? 'page' : undefined} onClick={() => setCurrentPage(item)}>{item}</button>)}
          <button type="button" disabled={safePage >= totalPages} onClick={() => setCurrentPage(safePage + 1)}>Sau →</button>
        </div>
      )}
    </div>
  </>
}

function RowDetailDrawer({ row, title, actions, close }: { row: Row; title: string; actions: React.ReactNode; close: () => void }) {
  const entries = Object.entries(row).filter(([key, value]) => {
    if (value === null || value === undefined || value === '') return false
    if (typeof value === 'object' && !Array.isArray(value)) return false
    return key !== 'passwordHash' && key !== 'password' && key !== 'token'
  })
  const heading = String(row.name ?? row.title ?? row.bottleCode ?? row.batchCode ?? row.reference ?? row.username ?? row.code ?? (row.id !== undefined ? `#${row.id}` : title))
  return (
    <div className="detail-drawer-backdrop" onClick={(e) => { if (e.target === e.currentTarget) close() }}>
      <aside className="detail-drawer" role="dialog" aria-modal="true" aria-label={`Chi tiết ${heading}`}>
        <div className="detail-drawer__head">
          <div>
            <p className="eyebrow">{title}</p>
            <h3>{heading}</h3>
          </div>
          <button type="button" className="icon-btn" aria-label="Đóng chi tiết" onClick={close}>
            <span className="material-symbols-outlined" aria-hidden="true">close</span>
          </button>
        </div>
        <div className="detail-drawer__body">
          {typeof row.imageUrl === 'string' && row.imageUrl.trim() && (
            <div className="detail-drawer__media"><img src={row.imageUrl} alt={heading} onError={(event) => { event.currentTarget.parentElement!.style.display = 'none' }} /></div>
          )}
          <dl className="detail-kv">
            {entries.filter(([key]) => key !== 'imageUrl').map(([key, value]) => (
              <div className="detail-kv__row" key={key}>
                <dt>{labels[key] ?? key}</dt>
                <dd>
                  {key === 'status' || key.endsWith('Status')
                    ? <span className={`badge ${String(value).toLowerCase()}`}>{display(value, key)}</span>
                    : display(value, key)}
                </dd>
              </div>
            ))}
          </dl>
        </div>
        <div className="detail-drawer__foot">
          {actions && <div className="actions">{actions}</div>}
          <button type="button" onClick={close}>Đóng</button>
        </div>
      </aside>
    </div>
  )
}

function Dashboard({ data, operational, period, setPeriod, principal, navigate, canNavigate }: { data: Row | null; operational: Row | null; period: DashboardPeriod; setPeriod: (p: DashboardPeriod) => void; principal: Principal; navigate: (page: Page) => void; canNavigate: (page: Page) => boolean }) {
  const roleHint = principal.roles.includes('PLATFORM_SUPER_ADMIN')
    ? 'Góc nhìn Quản trị nền tảng: tổng hợp doanh thu, máy, sự cố và vận hành toàn hệ thống.'
    : principal.roles.includes('BRAND_ADMIN')
      ? 'Góc nhìn Quản trị thương hiệu: doanh thu, máy, tồn kho và hiệu suất vận hành của thương hiệu.'
      : principal.roles.includes('OPERATIONS_MANAGER')
        ? 'Góc nhìn Quản lý vận hành: trạng thái máy Kiosk, tỷ lệ phun, cảnh báo và hiệu quả xử lý sự cố.'
        : principal.roles.includes('INVENTORY_STAFF')
          ? 'Góc nhìn Nhân viên kho: tồn kho chai/lõi, sản phẩm sắp hết, refill và phát hiện tiêu hao bất thường.'
          : principal.roles.includes('TECHNICIAN')
            ? 'Góc nhìn Kỹ thuật viên: phiếu bảo trì, máy được phân công và tình trạng sự cố.'
            : 'Góc nhìn theo phạm vi quyền được phân công.'
  if (!data) return <div className="empty">Không có dữ liệu tổng quan.</div>
  const groupNames: Record<string, string> = { transactions: 'Giao dịch', machines: 'Kiosk', alerts: 'Cảnh báo', inventory: 'Kho' }
  const groupPages: Record<string, Page> = { transactions: 'transactions', machines: 'machines', alerts: 'alerts', inventory: 'inventory' }
  const primaryFields: Record<string, string> = { transactions: 'totalTransactions', machines: 'total', alerts: 'total', inventory: 'bottles' }
  const groups = ['transactions', 'machines', 'alerts', 'inventory'].map((key) => [key, (data[key] ?? {}) as Row] as const)
  const sprays = (operational?.sprays ?? null) as Row | null
  const invPerf = (operational?.inventory ?? null) as Row | null
  const incPerf = (operational?.incidents ?? null) as Row | null
  const unpaidOrders = Array.isArray(sprays?.paidOrderIdsWithoutSprayConfirmation) ? sprays.paidOrderIdsWithoutSprayConfirmation as string[] : []
  const refillCandidates = Array.isArray(invPerf?.refillCandidates) ? invPerf.refillCandidates as Row[] : []
  const abnormalConsumptions = Array.isArray(invPerf?.abnormalConsumptions) ? invPerf.abnormalConsumptions as Row[] : []
  return <>
    <section className="panel toolbar">
      <span>{roleHint}</span>
      <nav className="order-tabs" aria-label="Kỳ báo cáo">
        {([['day', 'Hôm nay'], ['week', 'Tuần này'], ['month', 'Tháng này']] as const).map(([key, label]) => (
          <button type="button" key={key} className={period === key ? 'active' : ''} onClick={() => setPeriod(key)}>{label}</button>
        ))}
      </nav>
    </section>
    <div className="metric-grid">{groups.map(([key, group]) => <button type="button" className="metric-card dashboard-link" key={key} disabled={!canNavigate(groupPages[key])} onClick={() => navigate(groupPages[key])}><span>{groupNames[key]}<i aria-hidden="true">→</i></span><strong>{display(group[primaryFields[key]] ?? 0)}</strong>{Object.entries(group).filter(([name]) => name !== primaryFields[key]).slice(0, 5).map(([name, value]) => <small key={name}>{labels[name] ?? name}: {display(value, name)}</small>)}</button>)}</div>
    {operational && <section className="panel">
      <h3>Phân tích vận hành chi tiết ({String(operational.startDate ?? '')} → {String(operational.endDate ?? '')})</h3>
      <div className="metric-grid">
        {sprays && <article className="metric-card">
          <span>Hiệu suất phun</span>
          <strong>{display(sprays.successRate ?? 0)}%</strong>
          <small>Tổng lượt phun: {display(sprays.total ?? 0)} (Khách: {display(sprays.customerSuccessful ?? 0)} · Chẩn đoán: {display(sprays.diagnosticSuccessful ?? 0)})</small>
          <small>Thất bại: {display(sprays.failed ?? 0)} · Chưa xác nhận: {display(sprays.unconfirmed ?? 0)}</small>
          <small>Đơn PAID chưa xác nhận phun: {display(sprays.paidWithoutSprayConfirmation ?? 0)}{unpaidOrders.length ? ` (${unpaidOrders.slice(0, 5).join(', ')})` : ''}</small>
        </article>}
        {invPerf && <article className="metric-card">
          <span>Kho & Nạp thêm</span>
          <strong>{refillCandidates.length} chai</strong>
          <small>Chai cần nạp thêm / sắp hết: {refillCandidates.length} · Tổng còn lại: {display(invPerf.totalRemaining ?? 0, 'quantity')} ml</small>
          <small>Nạp thêm: {display(invPerf.refills ?? 0)} · Thay chai: {display(invPerf.replacements ?? 0)} · Điều chỉnh: {display(invPerf.adjustments ?? 0)}</small>
          <small>Tiêu hao bất thường: {abnormalConsumptions.length}</small>
        </article>}
        {incPerf && <article className="metric-card">
          <span>Sự cố & Bảo trì</span>
          <strong>{display(incPerf.overdueMaintenanceTickets ?? 0)} phiếu</strong>
          <small>Phiếu bảo trì quá hạn: {display(incPerf.overdueMaintenanceTickets ?? 0)}</small>
          <small>Tiếp nhận TB: {display(incPerf.averageAcknowledgeHours ?? 0)} giờ · Xử lý CB TB: {display(incPerf.averageAlertResolutionHours ?? 0)} giờ</small>
          <small>Downtime bảo trì: {display(incPerf.downtimeHours ?? 0)} giờ · Downtime sự cố: {display(incPerf.alertDowntimeHours ?? 0)} giờ</small>
        </article>}
      </div>
    </section>}
  </>
}

function ProductForm({ tenantId, product, close, saved }: { tenantId: number; product?: Product; close: () => void; saved: () => void }) {
  const [form, setForm] = useState({ name: product?.name ?? '', description: product?.description ?? '', fragranceNotes: product?.fragranceNotes ?? '', imageUrl: product?.imageUrl ?? '', defaultPrice: String(product?.defaultPrice ?? ''), available: product?.available ?? true })
  const [error, setError] = useState(''); const [saving, setSaving] = useState(false)
  async function submit(event: FormEvent) {
    event.preventDefault(); setError('')
    if (!form.name.trim()) { setError('Vui lòng nhập tên sản phẩm.'); return }
    const price = Number(form.defaultPrice)
    if (!Number.isFinite(price) || price < 0) { setError('Phí trải nghiệm phải là số không âm.'); return }
    setSaving(true)
    const payload = { name: form.name.trim(), description: form.description.trim() || null, fragranceNotes: form.fragranceNotes.trim() || null, imageUrl: form.imageUrl.trim() || null, defaultPrice: price, available: form.available }
    try { if (product) await backend.updateProduct(product.id, payload); else await backend.createProduct({ ...payload, tenantId }); saved(); close() }
    catch (reason) { setError(errorText(reason)) } finally { setSaving(false) }
  }
  return <div className="modal-backdrop" onClick={(event) => { if (event.target === event.currentTarget) close() }}><form className="modal" onSubmit={submit}><div className="modal-title"><h3>{product ? `Cập nhật: ${product.name}` : 'Thêm sản phẩm'}</h3><button type="button" aria-label="Đóng" onClick={close}>×</button></div><label>Tên sản phẩm<input autoFocus required value={form.name} onChange={(event) => setForm({ ...form, name: event.target.value })} /></label><label>Nhóm hương<input placeholder="VD: Gỗ & Da thuộc" value={form.fragranceNotes} onChange={(event) => setForm({ ...form, fragranceNotes: event.target.value })} /></label><label>Mô tả<textarea value={form.description} onChange={(event) => setForm({ ...form, description: event.target.value })} /></label><label>Đường dẫn hình ảnh<input type="text" placeholder="https://... hoặc để trống" value={form.imageUrl} onChange={(event) => setForm({ ...form, imageUrl: event.target.value })} /></label><label>Phí trải nghiệm (VND)<input required min="0" step="1" type="number" placeholder="VD: 10000" value={form.defaultPrice} onChange={(event) => setForm({ ...form, defaultPrice: event.target.value })} /></label><label className="switch"><input type="checkbox" checked={form.available} onChange={(event) => setForm({ ...form, available: event.target.checked })} />Đang kinh doanh</label>{error && <div className="error-box">{error}</div>}<div className="modal-actions"><button type="button" onClick={close}>Hủy</button><button className="primary" disabled={saving}>{saving ? 'Đang lưu…' : 'Lưu sản phẩm'}</button></div></form></div>
}

function Admin({ principal, refreshPrincipal, exit }: { principal: Principal; refreshPrincipal: (next: Principal) => void; exit: () => void }) {
  const platform = principal.roles.includes('PLATFORM_SUPER_ADMIN')
  const isAdminRole = platform || principal.roles.includes('BRAND_ADMIN')
  const hasBrandProfile = !platform && can(principal, ['BRAND_PROFILE_READ'])
  const isOpsManager = principal.roles.includes('OPERATIONS_MANAGER')
  const isTechnician = principal.roles.includes('TECHNICIAN')
  const isPureInventoryStaff = principal.roles.includes('INVENTORY_STAFF') && !isAdminRole && !isOpsManager
  const menu = useMemo(
    () => pages.filter((item) => (can(principal, item.permissions) || (item.id === 'products' && isOpsManager)) && (platform || item.id !== 'tenants' || hasBrandProfile) && !(isPureInventoryStaff && item.id === 'transactions')),
    [principal, platform, hasBrandProfile, isOpsManager, isPureInventoryStaff],
  )
  const [mobileNavOpen, setMobileNavOpen] = useState(false)
  const canAccessPage = useCallback(
    (target: Page) => menu.some((item) => item.id === target) || (target === 'tenants' && hasBrandProfile),
    [menu, hasBrandProfile],
  )
  const hashPage = window.location.hash.slice(1) as Page
  const [page, setPage] = useState<Page>(canAccessPage(hashPage) ? hashPage : (menu[0]?.id ?? 'products'))
  const [tenants, setTenants] = useState<Tenant[]>([]); const [tenantId, setTenantId] = useState<number | undefined>(principal.tenantId ?? undefined)
  const [rows, setRows] = useState<Row[]>([]); const [dashboard, setDashboard] = useState<Row | null>(null); const [operationalReport, setOperationalReport] = useState<Row | null>(null); const [dashboardPeriod, setDashboardPeriod] = useState<DashboardPeriod>('month'); const [columns, setColumns] = useState<string[]>([])
  const [loading, setLoading] = useState(false); const [error, setError] = useState(''); const [notice, setNotice] = useState(''); const [search, setSearch] = useState('')
  const [orderKind, setOrderKind] = useState<OrderKind>('ALL'); const [orderStatusFilter, setOrderStatusFilter] = useState('')
  const [inventoryKind, setInventoryKind] = useState<InventoryKind>('ALL')
  const [selectedBottleProduct, setSelectedBottleProduct] = useState<{ productId: number; productName: string; tenantName: string } | null>(null)
  const [bottleBatchFilter, setBottleBatchFilter] = useState('')
  const [alertSeverityFilter, setAlertSeverityFilter] = useState(''); const [alertStatusFilter, setAlertStatusFilter] = useState('')
  const [onlyMyTickets, setOnlyMyTickets] = useState(false)
  const [maintenancePrefill, setMaintenancePrefill] = useState<{ machineId?: number; title?: string; description?: string; category?: string; severity?: string } | undefined>(undefined)
  const [productEditor, setProductEditor] = useState<Product | 'new' | null>(null); const [selectedMachine, setSelectedMachine] = useState<Machine | null>(null); const [machineSlots, setMachineSlots] = useState<Row[]>([]); const [machineInstallations, setMachineInstallations] = useState<BottleInstallation[]>([]); const [slotsLoading, setSlotsLoading] = useState(false)
  const showProduct = productEditor === 'new'; const setShowProduct = (show: boolean) => setProductEditor(show ? 'new' : null)
  const [tenantEditor, setTenantEditor] = useState<Tenant | 'new' | null>(null); const [userEditor, setUserEditor] = useState<Account | 'new' | null>(null)
  const [productPriceEditor, setProductPriceEditor] = useState<Product | null>(null); const [campaignEditor, setCampaignEditor] = useState<Campaign | 'new' | null>(null)
  const [catalogProducts, setCatalogProducts] = useState<Product[]>([])
  const [locations, setLocations] = useState<Location[]>([]); const [machineEditor, setMachineEditor] = useState<Machine | 'new' | null>(null); const [slotEditor, setSlotEditor] = useState<Slot | 'new' | null>(null); const [showLocation, setShowLocation] = useState(false)
  const [inventoryBatches, setInventoryBatches] = useState<InventoryBatch[]>([]); const [inventoryBottles, setInventoryBottles] = useState<Bottle[]>([]); const [showInventoryForm, setShowInventoryForm] = useState(false); const [inventoryInitialProductId, setInventoryInitialProductId] = useState<number | undefined>(undefined); const [showInventoryWorkflow, setShowInventoryWorkflow] = useState(false); const [inventoryWorkflowPrefill, setInventoryWorkflowPrefill] = useState<InventoryWorkflowPrefill | undefined>(undefined); const [inventoryDisposeTarget, setInventoryDisposeTarget] = useState<InventoryDisposeTarget | null>(null); const [maintenanceEditor, setMaintenanceEditor] = useState<MaintenanceTicket | 'new' | null>(null); const [maintenanceWorkflow, setMaintenanceWorkflow] = useState<MaintenanceTicket | null>(null)
  const [showAccountSettings, setShowAccountSettings] = useState(false)
  const [maintenanceActionModal, setMaintenanceActionModal] = useState<{ mode: 'CLOSE' | 'REPORT_COMPLETE'; ticket: MaintenanceTicket; tenantId: number } | null>(null)
  const [maintenanceActionNote, setMaintenanceActionNote] = useState('')
  const [maintenanceActionBusy, setMaintenanceActionBusy] = useState(false)
  const [maintenanceActionError, setMaintenanceActionError] = useState('')
  const [selectedDetailRow, setSelectedDetailRow] = useState<Row | null>(null)
  const [pendingStaffCount, setPendingStaffCount] = useState(0)
  const [transactionFilters, setTransactionFilters] = useState<TransactionFilters>(() => ({
    machineId: principal.machineIds.length === 1 ? principal.machineIds[0] : undefined,
  }))

  const refreshTenants = useCallback(async () => {
    const list = platform ? await backend.tenants() : [await backend.brandTenant()]
    setTenants(list); if (list.length && !platform) setTenantId((current) => current ?? list[0].id)
    return list
  }, [platform])
  useEffect(() => { void refreshTenants().catch((reason) => { if ((reason as ApiError).status !== 403) setError(errorText(reason)) }) }, [refreshTenants])
  const refreshPendingStaff = useCallback(async () => {
    if (!can(principal, ['BRAND_USER_MANAGE'])) { setPendingStaffCount(0); return }
    try {
      const list = await backend.users(platform, tenantId)
      setPendingStaffCount(list.filter((acc) => acc.pendingApproval).length)
    } catch { /* ignore */ }
  }, [principal, platform, tenantId])
  useEffect(() => { void refreshPendingStaff() }, [refreshPendingStaff])
  useEffect(() => {
    setNotice('')
    setSelectedDetailRow(null)
    window.history.replaceState(null, '', `${window.location.pathname}${window.location.search}#${page}`)
  }, [page])
  useEffect(() => {
    if (menu.length && !canAccessPage(page)) {
      setPage(menu[0].id)
      setError('Quyền truy cập của bạn đã thay đổi. Đã chuyển về trang được phép.')
    }
  }, [menu, page, canAccessPage])
  useEffect(() => {
    const onHashChange = () => {
      const requested = window.location.hash.slice(1) as Page
      if (!requested || requested === page) return
      if (canAccessPage(requested)) {
        setSelectedMachine(null)
        setPage(requested)
      } else {
        window.history.replaceState(null, '', `${window.location.pathname}${window.location.search}#${page}`)
        setError('Bạn không có quyền truy cập trang được yêu cầu.')
      }
    }
    window.addEventListener('hashchange', onHashChange)
    return () => window.removeEventListener('hashchange', onHashChange)
  }, [page, canAccessPage])

  const load = useCallback(async () => {
    setLoading(true); setError(''); setDashboard(null); setOperationalReport(null)
    try {
      let data: Row[] = []
      const targetTenantIds = tenantId ? [tenantId] : platform ? tenants.map((tenant) => tenant.id) : principal.tenantId ? [principal.tenantId] : []
      const tenantNameMap = new Map(tenants.map((tenant) => [String(tenant.id), tenant.name]))
      const tenantNameOf = (id: string | number | undefined) => (id !== undefined ? tenantNameMap.get(String(id)) ?? `#${id}` : '—')
      switch (page) {
        case 'dashboard': {
          const scopedTenantId = tenantId ?? principal.tenantId ?? undefined
          const range = periodRange(dashboardPeriod)
          const liveTenantIds = scopedTenantId ? [scopedTenantId] : platform ? tenants.map((t) => t.id) : []
          const [summary, opReport, orderPair, liveData] = await Promise.all([
            backend.dashboard(tenantId, dashboardPeriod) as Promise<unknown>,
            scopedTenantId
              ? backend.operationalReport({ tenantId: scopedTenantId, period: dashboardPeriod }).catch(() => null)
              : platform && tenants.length
                ? Promise.all(tenants.map((t) => backend.operationalReport({ tenantId: t.id, period: dashboardPeriod }).catch(() => null)))
                    .then((items) => aggregateOperationalReports(items.filter(Boolean) as unknown as Row[], range.startDate, range.endDate))
                : Promise.resolve(null),
            can(principal, ['ORDER_READ'])
              ? Promise.all([backend.orders(), backend.payments()]).catch(() => null)
              : Promise.resolve(null),
            liveTenantIds.length
              ? Promise.all([
                  can(principal, ['MACHINE_READ']) ? Promise.all(liveTenantIds.map((id) => backend.machines(id).catch(() => []))).then((g) => g.flat()) : Promise.resolve(null),
                  can(principal, ['ALERT_READ']) ? Promise.all(liveTenantIds.map((id) => backend.alerts(id).catch(() => []))).then((g) => g.flat()) : Promise.resolve(null),
                  can(principal, ['INVENTORY_READ']) ? Promise.all(liveTenantIds.map((id) => backend.bottles(id).catch(() => []))).then((g) => g.flat()) : Promise.resolve(null),
                ]).catch(() => null)
              : Promise.resolve(null),
          ])
          const dashboardData = summary as Row
          setOperationalReport(opReport as unknown as Row | null)
          if (orderPair) {
            const [orders, payments] = orderPair
            dashboardData.transactions = transactionSummaryForTenant(payments, orders, scopedTenantId, dashboardPeriod)
          }
          if (liveData) {
            const [liveMachines, liveAlerts, liveBottles] = liveData
            if (liveMachines) {
              const machineCounts: Row = { total: liveMachines.length, online: 0, offline: 0, unstable: 0, disabled: 0, maintenance: 0, error: 0, unknown: 0 }
              for (const machine of liveMachines) {
                const status = machine.operationalStatus.toLowerCase()
                machineCounts[status in machineCounts ? status : 'unknown'] = Number(machineCounts[status in machineCounts ? status : 'unknown']) + 1
              }
              dashboardData.machines = machineCounts
            }
            if (liveAlerts) {
              const alertCounts: Row = { total: liveAlerts.length, open: 0, acknowledged: 0, assigned: 0, escalated: 0, resolved: 0 }
              for (const alert of liveAlerts) {
                const status = alert.status.toLowerCase()
                if (status in alertCounts) alertCounts[status] = Number(alertCounts[status]) + 1
              }
              dashboardData.alerts = alertCounts
            }
            if (liveBottles) {
              const bottleCounts: Row = { bottles: liveBottles.length, available: 0, installed: 0, nearlyEmpty: 0, empty: 0, damaged: 0 }
              for (const bottle of liveBottles) {
                const s = bottle.status.toUpperCase()
                if (s === 'AVAILABLE') bottleCounts.available = Number(bottleCounts.available) + 1
                else if (s === 'INSTALLED') bottleCounts.installed = Number(bottleCounts.installed) + 1
                else if (s === 'NEARLY_EMPTY') bottleCounts.nearlyEmpty = Number(bottleCounts.nearlyEmpty) + 1
                else if (s === 'EMPTY') bottleCounts.empty = Number(bottleCounts.empty) + 1
                else if (s === 'DAMAGED' || s === 'EXPIRED') bottleCounts.damaged = Number(bottleCounts.damaged) + 1
              }
              dashboardData.inventory = bottleCounts
            }
          }
          setDashboard(dashboardData)
          break
        }
        case 'tenants': {
          const tenantRows = platform ? await backend.tenants() : [await backend.brandTenant()]
          data = await Promise.all(tenantRows.map(async (tenant) => {
            if (!platform) return tenant as unknown as Row
            const [machines, accounts] = await Promise.all([backend.machines(tenant.id), backend.users(true, tenant.id)])
            return { ...tenant, machineCount: machines.length, onlineMachineCount: machines.filter((machine) => machine.operationalStatus === 'ONLINE').length, adminCount: accounts.filter((account) => account.roles.includes('BRAND_ADMIN')).length }
          }))
          break
        }
        case 'users': {
          const userList = await backend.users(platform, tenantId)
          setPendingStaffCount(userList.filter((acc) => acc.pendingApproval).length)
          data = userList as unknown as Row[]
          break
        }
        case 'products': {
          const products = (await Promise.all(targetTenantIds.map((id) => backend.products(id)))).flat()
          setCatalogProducts(products)
          data = products.map((product) => ({ ...product, tenantName: tenantNameOf(product.tenantId) })) as unknown as Row[]
          break
        }
        case 'campaigns': {
          const groups = await Promise.all(targetTenantIds.map(async (id) => {
            const [campaigns, products] = await Promise.all([backend.campaigns(id), backend.products(id)])
            return { campaigns, products }
          }))
          const products = groups.flatMap((group) => group.products)
          setCatalogProducts(products)
          const productMap = new Map(products.map((p) => [p.id, p.name]))
          const mergedMap = new Map<string, Row & { _groupedIds: number[]; _productNames: string[] }>()
          for (const campaign of groups.flatMap((group) => group.campaigns)) {
            const key = `${campaign.tenantId}|${campaign.name}|${campaign.discountType}|${campaign.discountValue}|${campaign.startAt}|${campaign.endAt}|${campaign.active}`
            const pName = productMap.get(campaign.productId) ?? `Sản phẩm #${campaign.productId}`
            const existing = mergedMap.get(key)
            if (existing) {
              existing._groupedIds.push(campaign.id)
              if (!existing._productNames.includes(pName)) existing._productNames.push(pName)
            } else {
              mergedMap.set(key, {
                ...(campaign as unknown as Row),
                tenantName: tenantNameOf(campaign.tenantId),
                productName: pName,
                _groupedIds: [campaign.id],
                _productNames: [pName],
              })
            }
          }
          data = Array.from(mergedMap.values()).map((entry) => ({
            ...entry,
            productName: entry._productNames.length > 1
              ? `${entry._productNames.length} sản phẩm: ${entry._productNames.join(', ')}`
              : entry._productNames[0],
          }))
          break
        }
        case 'machines': { const groups = await Promise.all(targetTenantIds.map(async (id) => { const [machines, machineLocations] = await Promise.all([backend.machines(id), backend.locations(id)]); return { machines, machineLocations } })); const machineLocations = groups.flatMap((group) => group.machineLocations); setLocations(machineLocations); const locMap = new Map(machineLocations.map((l) => [l.locationId, l.name])); data = groups.flatMap((group) => group.machines).map((machine) => ({ ...machine, kind: 'MACHINE', tenantName: tenantNameOf(machine.tenantId), locationName: locMap.get(machine.locationId) ?? machine.locationId })) as unknown as Row[]; break }
        case 'inventory': {
          const groups = await Promise.all(targetTenantIds.map(async (id) => {
            const [batches, bottles, movements, products] = await Promise.all([
              backend.batches(id), backend.bottles(id), backend.movements(id),
              can(principal, ['CATALOG_READ']) ? backend.products(id) : Promise.resolve([]),
            ])
            return { id, batches, bottles, movements, products }
          }))
          setInventoryBatches(groups.flatMap((group) => group.batches))
          setInventoryBottles(groups.flatMap((group) => group.bottles))
          const rowTime = (item: Row) => {
            const raw = item.updatedAt ?? item.createdAt ?? item.cancelledAt ?? item.receivedAt
            const parsed = typeof raw === 'string' ? Date.parse(raw) : NaN
            return Number.isNaN(parsed) ? 0 : parsed
          }
          data = groups.flatMap((group) => {
            const tenantName = tenantNameOf(group.id)
            const productObjMap = new Map(group.products.map((p) => [p.id, p]))
            const batchCodeMap = new Map(group.batches.map((b) => [b.id, b.batchCode]))
            const bottleMap = new Map(group.bottles.map((b) => [b.id, b.productId]))
            const bottleBatchCodeMap = new Map(group.bottles.map((b) => [b.id, batchCodeMap.get(b.batchId) ?? `Lô #${b.batchId}`]))
            const productName = (productId?: number) => (productId ? (productObjMap.get(productId)?.name ?? `Sản phẩm #${productId}`) : '—')
            const batchMovements = group.batches.map((item) => {
              const opTime = item.cancelledAt ?? item.updatedAt ?? item.createdAt ?? item.receivedAt
              return {
                kind: 'MOVEMENT',
                id: `batch-${item.id}`,
                tenantName,
                productName: productName(item.productId),
                batchCode: item.batchCode,
                movementType: item.status === 'CANCELLED' ? 'BATCH_CANCEL' : 'BATCH_RECEIVE',
                reason: item.status === 'CANCELLED'
                  ? `Hủy lô ${item.batchCode}: ${item.cancelReason ?? ''}`
                  : `Nhập lô ${item.batchCode} (SL nhận: ${item.receivedQuantity})`,
                updatedAt: opTime,
              }
            })
            const activeProductIds = new Set(
              group.bottles
                .filter((b) => !['DAMAGED', 'EXPIRED'].includes(String(b.status).toUpperCase()))
                .map((b) => b.productId),
            )
            const visibleBottles = group.bottles.filter((b) => {
              const disposed = ['DAMAGED', 'EXPIRED'].includes(String(b.status).toUpperCase())
              return !disposed || !activeProductIds.has(b.productId)
            })
            const summaryProductIds = Array.from(new Set([
              ...group.products.map((p) => p.id),
              ...group.bottles.map((b) => b.productId),
              ...group.batches.map((b) => b.productId),
            ]))
            const productSummaries = summaryProductIds.map((pid) => {
              const pBottles = group.bottles.filter((b) => b.productId === pid && !['DAMAGED', 'EXPIRED'].includes(String(b.status).toUpperCase()))
              const pBatches = group.batches.filter((b) => b.productId === pid && String(b.status ?? 'ACTIVE').toUpperCase() !== 'CANCELLED')
              const totalRemaining = pBottles.reduce((sum, b) => sum + Number(b.currentQuantity || 0), 0)
              const totalInitial = pBottles.reduce((sum, b) => sum + Number(b.initialQuantity || 0), 0)
              const vols = Array.from(new Set(pBottles.map((b) => Number(b.initialQuantity || 0)).filter((v) => v > 0))).sort((a, b) => a - b)
              const volLabel = vols.length === 0 ? '—' : vols.length === 1 ? `${vols[0]} ml` : `${vols[0]}–${vols[vols.length - 1]} ml`
              const availCnt = pBottles.filter((b) => String(b.status).toUpperCase() === 'AVAILABLE').length
              const instCnt = pBottles.filter((b) => String(b.status).toUpperCase() === 'INSTALLED').length
              const lowCnt = pBottles.filter((b) => String(b.status).toUpperCase() === 'NEARLY_EMPTY').length
              const status = pBottles.length === 0 || totalRemaining <= 0
                ? 'EMPTY'
                : lowCnt > 0 || (totalInitial > 0 && totalRemaining / totalInitial < 0.2)
                  ? 'NEARLY_EMPTY'
                  : availCnt === 0 && instCnt > 0
                    ? 'INSTALLED'
                    : 'AVAILABLE'
              const latestTs = [...pBottles, ...pBatches]
                .map((item) => {
                  const r = item as unknown as Row
                  return String(r.updatedAt ?? r.createdAt ?? r.receivedAt ?? '')
                })
                .filter(Boolean)
                .sort((a, b) => Date.parse(b) - Date.parse(a))[0] ?? ''
              return {
                kind: 'SUMMARY',
                id: `summary-${group.id}-${pid}`,
                tenantName,
                productId: pid,
                productName: productName(pid),
                bottleCount: `${pBottles.length} chai`,
                bottleVolumeMl: volLabel,
                totalRemainingMl: `${Math.round(totalRemaining * 10) / 10} ml`,
                totalInitialMl: `${Math.round(totalInitial * 10) / 10} ml`,
                availableBottles: `${availCnt} chai`,
                installedBottles: `${instCnt} chai`,
                nearlyEmptyBottles: `${lowCnt} chai`,
                batchCount: `${pBatches.length} lô`,
                status,
                updatedAt: latestTs,
              }
            })
            return [
              ...productSummaries,
              ...group.batches.map((item) => {
                const batchBottles = group.bottles.filter((b) => b.batchId === item.id)
                const totalMl = Math.round(batchBottles.reduce((sum, b) => sum + Number(b.currentQuantity ?? 0), 0) * 10) / 10
                const bottleSummary = batchBottles.length
                  ? batchBottles.map((b) => `${b.bottleCode} (${productName(b.productId)} · ${b.currentQuantity}/${b.initialQuantity} ml · ${b.status})`).join('; ')
                  : 'Chưa có chai được tạo trong lô này'
                return {
                  kind: 'BATCH',
                  tenantName,
                  ...item,
                  status: item.status ?? 'ACTIVE',
                  reason: item.cancelReason ?? undefined,
                  productName: productName(item.productId),
                  bottleCount: `${batchBottles.length} chai`,
                  totalRemainingMl: `${totalMl} ml`,
                  batchProducts: bottleSummary,
                  updatedAt: item.cancelledAt ?? item.updatedAt ?? item.createdAt ?? item.receivedAt,
                }
              }),
              ...visibleBottles.map((item) => ({ kind: 'BOTTLE', tenantName, ...item, batchCode: batchCodeMap.get(item.batchId) ?? `Lô #${item.batchId}`, productName: productName(item.productId), bottleVolumeMl: item.initialQuantity })),
              ...batchMovements,
              ...group.movements.map((item) => ({ kind: 'MOVEMENT', tenantName, ...item, batchCode: bottleBatchCodeMap.get(Number(item.bottleId)) ?? '—', updatedAt: item.createdAt ?? item.updatedAt, productName: productName(bottleMap.get(Number(item.bottleId))) })),
            ]
          }) as unknown as Row[]
          data.sort((a, b) => {
            const diff = rowTime(b) - rowTime(a)
            if (diff !== 0) return diff
            return Number(b.id ?? 0) - Number(a.id ?? 0)
          })
          break
        }
        case 'alerts': {
          const [alertGroups, ticketGroups] = await Promise.all([
            Promise.all(targetTenantIds.map((id) => backend.alerts(id))),
            can(principal, ['MAINTENANCE_READ'])
              ? Promise.all(targetTenantIds.map((id) => backend.maintenance(id).catch(() => [] as MaintenanceTicket[])))
              : Promise.resolve([] as MaintenanceTicket[][]),
          ])
          const linkedByAlertId = new Map<number, MaintenanceTicket>()
          for (const ticket of ticketGroups.flat()) {
            if (String(ticket.status ?? '').toUpperCase() === 'CANCELLED') continue
            const text = `${ticket.title ?? ''} ${ticket.description ?? ''}`
            const match = text.match(/\[(?:Cảnh báo|Sự cố máy)\s*#(\d+)\]/i) ?? text.match(/từ cảnh báo[^#]*#(\d+)/i)
            if (match) {
              const aid = Number(match[1])
              if (Number.isInteger(aid) && aid > 0 && !linkedByAlertId.has(aid)) {
                linkedByAlertId.set(aid, ticket)
              }
            }
          }
          data = alertGroups.flat().map((alert) => {
            const linked = linkedByAlertId.get(alert.id)
            return {
              ...alert,
              tenantName: tenantNameOf(alert.tenantId),
              ...(linked ? { _linkedTicket: linked, _linkedTicketId: linked.id, _linkedTicketStatus: linked.status } : {}),
            }
          }) as unknown as Row[]
          break
        }
        case 'maintenance': { const groups = await Promise.all(targetTenantIds.map(async (id) => ({ id, tickets: await backend.maintenance(id) }))); data = groups.flatMap((group) => group.tickets.map((ticket) => ({ ...ticket, tenantName: tenantNameOf(group.id) }))) as unknown as Row[]; break }
        case 'orders': {
          const reviews = can(principal, ['ORDER_REVIEW']) ? backend.reviews() : Promise.resolve([])
          const [orders, payments, paymentReviews] = await Promise.all([backend.orders(), backend.payments(), reviews])
          const orderTenantMap = new Map(orders.map((order) => [order.id, order.tenantId]))
          const visibleOrders = tenantId ? orders.filter((order) => String(order.tenantId) === String(tenantId)) : orders
          const visibleOrderIds = new Set(visibleOrders.map((order) => order.id))
          const visiblePayments = payments.filter((payment) => visibleOrderIds.has(payment.orderId))
          const visibleReviews = paymentReviews.filter((review) => visibleOrderIds.has(review.orderId))
          const orderRowTime = (item: Row) => {
            const raw = item.updatedAt ?? item.paidAt ?? item.resolvedAt ?? item.createdAt
            const parsed = typeof raw === 'string' ? Date.parse(raw) : NaN
            return Number.isNaN(parsed) ? 0 : parsed
          }
          data = [
            ...visibleOrders.map((item) => {
              const needsCheck = item.manualReviewRequired || item.dispensingStatus === 'FAILED' || (item.status === 'PAID' && item.dispensingStatus !== 'DISPENSED')
              return { kind: 'ORDER', ...item, reconciliationFlag: needsCheck ? '⚠ Cần đối soát / chưa xác nhận phun' : 'Bình thường', tenantName: tenantNameOf(item.tenantId), items: item.items.map((orderItem) => `${orderItem.productName} ×${orderItem.quantity}`).join(', ') }
            }),
            ...visiblePayments.map((item) => ({ kind: 'PAYMENT', ...item, tenantName: tenantNameOf(orderTenantMap.get(item.orderId)) })),
            ...visibleReviews.map((item) => ({ kind: 'REVIEW', ...item, reconciliationFlag: '⚠ Cần đối soát', tenantName: tenantNameOf(orderTenantMap.get(item.orderId)) })),
          ] as unknown as Row[]
          data.sort((a, b) => {
            const diff = orderRowTime(b) - orderRowTime(a)
            if (diff !== 0) return diff
            return Number(b.id ?? b.orderId ?? 0) - Number(a.id ?? a.orderId ?? 0)
          })
          break
        }
        case 'transactions': data = (await backend.transactions({ ...transactionFilters, tenantId })).content as unknown as Row[]; break
        case 'audit': data = await backend.audit(tenantId); break
      }
      setRows(data)
      const map: Record<Page, string[]> = {
        dashboard: [],
        tenants: ['code', 'name', 'status', 'machineCount', 'onlineMachineCount'],
        users: ['username', 'fullName', 'roles', 'pendingApproval', 'active'],
        products: ['imageUrl', 'name', 'fragranceNotes', 'defaultPrice', 'available'],
        campaigns: ['name', 'productName', 'discountValue', 'active', 'endAt'],
        machines: ['name', 'serialNumber', 'locationName', 'operationalStatus', 'lastSeenAt'],
        inventory: ['kind', 'productName', 'batchCode', 'bottleCode', 'movementType', 'currentQuantity', 'quantityAfter', 'expiryDate', 'status', 'updatedAt'],
        alerts: ['severity', 'type', 'summary', 'machineId', 'status'],
        maintenance: ['title', 'machineId', 'severity', 'status', 'dueAt'],
        orders: ['kind', 'id', 'reference', 'orderId', 'items', 'totalAmount', 'amount', 'status', 'dispensingStatus', 'createdAt'],
        transactions: ['reference', 'orderId', 'amount', 'status', 'paidAt'],
        audit: ['occurredAt', 'actorId', 'action', 'targetType', 'outcome'],
      }
      setColumns(map[page].filter((key) => data.some((item) => key in item)))
    } catch (reason) { setRows([]); setError(errorText(reason)) } finally { setLoading(false) }
  }, [page, tenantId, platform, principal, transactionFilters, tenants, dashboardPeriod])
  useEffect(() => { void load() }, [load])

  const loadMachineSlots = useCallback(async (machine: Machine) => {
    setSlotsLoading(true); setError('')
    try {
      const machineTenantId = Number(machine.tenantId)
      const [slots, products, bottles, installations] = await Promise.all([
        backend.slots(machine.id),
        can(principal, ['CATALOG_READ']) ? backend.products(machineTenantId).catch(() => []) : Promise.resolve([]),
        can(principal, ['INVENTORY_READ']) ? backend.bottles(machineTenantId).catch(() => []) : Promise.resolve([]),
        can(principal, ['INVENTORY_READ']) ? backend.installations(machineTenantId, machine.id).catch(() => []) : Promise.resolve([]),
      ])
      setCatalogProducts(products)
      setInventoryBottles(bottles)
      setMachineInstallations(installations)
      const productMap = new Map(products.map((p) => [String(p.id), p.name]))
      const bottleMap = new Map(bottles.map((b) => [b.id, b]))
      const installationBySlot = new Map(installations.map((inst) => [inst.slotId, inst]))
      setMachineSlots(slots.map((s) => {
        const inst = installationBySlot.get(s.id)
        const bottle = inst ? bottleMap.get(inst.bottleId) : undefined
        const effectiveDose = s.doseMl ?? bottle?.calibratedConsumptionPerSpray ?? 0.12
        const estimatedSprays = bottle && effectiveDose > 0
          ? Math.floor(bottle.currentQuantity / effectiveDose)
          : null
        return {
          ...s,
          productName: s.productId ? (productMap.get(String(s.productId)) ?? `Sản phẩm #${s.productId}`) : '—',
          installedBottleCode: bottle ? bottle.bottleCode : 'Chưa lắp chai',
          remainingMl: bottle ? `${Number(bottle.currentQuantity)} / ${Number(bottle.initialQuantity)} ml` : '—',
          estimatedSprays: estimatedSprays !== null ? `${estimatedSprays} lượt` : '—',
        }
      }) as unknown as Row[])
    } catch (reason) {
      setMachineSlots([])
      setMachineInstallations([])
      setError(errorText(reason))
    } finally {
      setSlotsLoading(false)
    }
  }, [principal])

  const openMachineSlots = useCallback((machine: Machine) => {
    setNotice(''); setError(''); setSearch(''); setMachineSlots([]); setMachineInstallations([])
    setSelectedMachine(machine)
    void loadMachineSlots(machine)
  }, [loadMachineSlots])

  const closeMachineSlots = useCallback(() => {
    setSelectedMachine(null); setMachineSlots([]); setMachineInstallations([]); setNotice(''); setError(''); setSearch('')
  }, [])

  const isViewingMachineSlots = page === 'machines' && selectedMachine !== null
  const isViewingBottleGroups = page === 'inventory' && inventoryKind === 'BOTTLE' && selectedBottleProduct === null
  const isViewingProductBottles = page === 'inventory' && inventoryKind === 'BOTTLE' && selectedBottleProduct !== null
  const bottleBatchOptions = useMemo(() => {
    if (!isViewingProductBottles || !selectedBottleProduct) return []
    const codes = new Set<string>()
    for (const item of rows) {
      if (item.kind !== 'BOTTLE') continue
      if (Number(item.productId) !== selectedBottleProduct.productId) continue
      if (platform && String(item.tenantName ?? '') !== selectedBottleProduct.tenantName) continue
      const code = String(item.batchCode ?? '').trim()
      if (code) codes.add(code)
    }
    return Array.from(codes).sort()
  }, [isViewingProductBottles, selectedBottleProduct, rows, platform])
  const activeRows = isViewingMachineSlots ? machineSlots : rows
  const activeLoading = isViewingMachineSlots ? slotsLoading : loading
  const filtered = activeRows.filter((item) => {
    if (page === 'orders' && orderKind !== 'ALL' && item.kind !== orderKind) return false
    if (page === 'orders' && orderStatusFilter && String(item.status ?? '').toUpperCase() !== orderStatusFilter) return false
    if (page === 'inventory' && inventoryKind === 'ALL' && item.kind !== 'SUMMARY') return false
    if (isViewingBottleGroups && item.kind !== 'SUMMARY') return false
    if (isViewingProductBottles && selectedBottleProduct) {
      if (item.kind !== 'BOTTLE') return false
      if (Number(item.productId) !== selectedBottleProduct.productId) return false
      if (platform && String(item.tenantName ?? '') !== selectedBottleProduct.tenantName) return false
      if (bottleBatchFilter && String(item.batchCode ?? '') !== bottleBatchFilter) return false
    } else if (page === 'inventory' && inventoryKind !== 'ALL' && inventoryKind !== 'BOTTLE' && item.kind !== inventoryKind) return false
    if (page === 'alerts' && !isAdminRole && !isOpsManager) {
      const alertType = String(item.type ?? '').toUpperCase()
      const isInvAlert = alertType === 'LOW_STOCK' || alertType === 'SLOT_EMPTY'
      if (isTechnician && !principal.roles.includes('INVENTORY_STAFF') && isInvAlert) return false
      if (principal.roles.includes('INVENTORY_STAFF') && !isTechnician && !isInvAlert) return false
    }
    if (page === 'alerts' && alertSeverityFilter && String(item.severity ?? '').toUpperCase() !== alertSeverityFilter) return false
    if (page === 'alerts' && alertStatusFilter && String(item.status ?? '').toUpperCase() !== alertStatusFilter) return false
    if (page === 'maintenance' && isTechnician && !isAdminRole && !isOpsManager) {
      const assignedToSelf = Number(item.assignedToActorId) === principal.id
      const reportedBySelf = Number(item.reportedByActorId) === principal.id
      if (!assignedToSelf && !reportedBySelf) return false
    }
    if (page === 'maintenance' && onlyMyTickets && Number(item.assignedToActorId) !== principal.id) return false
    return JSON.stringify(item).toLowerCase().includes(search.trim().toLowerCase())
  })
  const lowStockBottleCount = inventoryBottles.filter((b) => ['NEARLY_EMPTY', 'EMPTY', 'EXPIRED'].includes(String(b.status).toUpperCase())).length
  const orderCounts = { orders: rows.filter((item) => item.kind === 'ORDER').length, payments: rows.filter((item) => item.kind === 'PAYMENT').length, reviews: rows.filter((item) => item.kind === 'REVIEW').length }
  const inventoryCounts = {
    summary: rows.filter((item) => item.kind === 'SUMMARY').length,
    batches: rows.filter((item) => item.kind === 'BATCH').length,
    bottles: rows.filter((item) => item.kind === 'BOTTLE').length,
    movements: rows.filter((item) => item.kind === 'MOVEMENT').length,
  }
  const productStockSummary = useMemo(() => {
    if (page !== 'inventory') return []
    const map = new Map<string, { key: string; productName: string; tenantName: string; warehouseBottles: number; warehouseMl: number; installedBottles: number; installedMl: number; totalBottles: number; totalMl: number }>()
    for (const row of rows) {
      if (row.kind !== 'BOTTLE') continue
      const status = String(row.status ?? '').toUpperCase()
      if (status === 'DAMAGED' || status === 'EXPIRED') continue
      const productId = String(row.productId ?? '')
      const tenantName = String(row.tenantName ?? '')
      const key = `${tenantName}:${productId}`
      const qty = Number(row.currentQuantity ?? 0)
      const safeQty = Number.isFinite(qty) ? qty : 0
      const entry = map.get(key) ?? {
        key,
        productName: String(row.productName ?? `Sản phẩm #${productId}`),
        tenantName,
        warehouseBottles: 0,
        warehouseMl: 0,
        installedBottles: 0,
        installedMl: 0,
        totalBottles: 0,
        totalMl: 0,
      }
      if (status === 'AVAILABLE' && safeQty > 0) {
        entry.warehouseBottles += 1
        entry.warehouseMl = Math.round((entry.warehouseMl + safeQty) * 1000) / 1000
      } else if (status === 'INSTALLED' || status === 'NEARLY_EMPTY') {
        entry.installedBottles += 1
        entry.installedMl = Math.round((entry.installedMl + safeQty) * 1000) / 1000
      }
      entry.totalBottles = entry.warehouseBottles + entry.installedBottles
      entry.totalMl = Math.round((entry.warehouseMl + entry.installedMl) * 1000) / 1000
      map.set(key, entry)
    }
    return Array.from(map.values()).filter((item) => item.totalBottles > 0 || item.totalMl > 0)
  }, [page, rows])
  const visibleColumns = useMemo(() => {
    const stripTenantForBrand = (cols: string[]) => platform ? cols : cols.filter((col) => col !== 'tenantName' && col !== 'tenantId')
    const present = (keys: string[]) => keys.filter((key) => activeRows.some((item) => key in item))
    if (isViewingMachineSlots) return ['slotNumber', 'productName', 'installedBottleCode', 'remainingMl', 'price', 'status', 'available']
    if (isViewingBottleGroups) return stripTenantForBrand(['tenantName', 'productName', 'bottleCount', 'availableBottles', 'installedBottles', 'totalRemainingMl', 'batchCount', 'status'])
    if (isViewingProductBottles) return ['id', 'bottleCode', 'batchCode', 'currentQuantity', 'initialQuantity', 'status', 'updatedAt']
    if (page === 'inventory' && inventoryKind === 'BATCH') return stripTenantForBrand(['tenantName', 'id', 'batchCode', 'productName', 'bottleCount', 'totalRemainingMl', 'expiryDate'])
    if (page === 'inventory' && inventoryKind === 'MOVEMENT') return stripTenantForBrand(['tenantName', 'productName', 'batchCode', 'movementType', 'reason', 'updatedAt'])
    if (page === 'inventory') return stripTenantForBrand(['tenantName', 'kind', 'id', 'batchCode'])
    if (page === 'orders' && orderKind === 'ALL') return stripTenantForBrand(present(['tenantName', 'kind', 'id', 'reference', 'status', 'createdAt']))
    if (page === 'orders' && orderKind === 'ORDER') return stripTenantForBrand(present(['tenantName', 'id', 'items', 'totalAmount', 'status', 'dispensingStatus', 'createdAt']))
    if (page === 'orders' && orderKind === 'PAYMENT') return stripTenantForBrand(present(['tenantName', 'reference', 'orderId', 'amount', 'status', 'paidAt']))
    if (page === 'orders' && orderKind === 'REVIEW') return stripTenantForBrand(present(['tenantName', 'reference', 'orderId', 'status', 'reconciliationFlag', 'createdAt']))
    if (page === 'alerts') return stripTenantForBrand(present(['tenantName', 'id', 'type', 'severity', 'status', 'machineId', 'lastSeenAt']))
    return stripTenantForBrand(columns)
  }, [isViewingMachineSlots, isViewingBottleGroups, isViewingProductBottles, page, inventoryKind, orderKind, columns, activeRows, platform])
  async function mutate(job: () => Promise<unknown>, message: string) { try { setError(''); await job(); setNotice(message); await load() } catch (reason) { setError(errorText(reason)) } }
  function action(row: Row) {
    if (page === 'tenants') { const tenant = row as unknown as Tenant; const editable = platform || can(principal, ['BRAND_PROFILE_EDIT']); if (!editable) return null; return <><button onClick={() => setTenantEditor(tenant)}>Chỉnh sửa</button>{platform && <button className={tenant.status === 'ACTIVE' ? 'danger' : ''} onClick={() => { if (tenant.status === 'ACTIVE' && !window.confirm(`Thương hiệu ${tenant.name} đang hoạt động. Tạm ngưng sẽ chặn các nghiệp vụ thuộc thương hiệu này. Bạn chắc chắn muốn tiếp tục?`)) return; void mutate(() => backend.updateTenantStatus(tenant.id, tenant.status === 'ACTIVE' ? 'SUSPENDED' : 'ACTIVE'), tenant.status === 'ACTIVE' ? 'Đã tạm ngưng thương hiệu.' : 'Đã kích hoạt thương hiệu.') }}>{tenant.status === 'ACTIVE' ? 'Tạm ngưng' : 'Kích hoạt'}</button>}</> }
    if (page === 'users') {
      const account = row as unknown as Account
      if (account.pendingApproval) {
        return <>
          <button className="primary" onClick={() => void mutate(() => backend.approveUser(platform, account.id), `Đã phê duyệt vai trò nhân viên cho ${account.username}.`)}>Phê duyệt vai trò</button>
          <button className="danger" onClick={() => { if (!window.confirm(`Từ chối yêu cầu đăng ký nhân viên của ${account.username}?`)) return; void mutate(() => backend.rejectUser(platform, account.id), `Đã từ chối yêu cầu của ${account.username}.`) }}>Từ chối</button>
        </>
      }
      if (!canManageAccount(principal, account)) return null
      return <><button onClick={() => setUserEditor(account)}>Quản lý</button><button className={account.locked ? '' : 'danger'} onClick={() => { if (!account.locked && !window.confirm(`Bạn có chắc chắn muốn khóa tài khoản ${account.username}? Phiên đăng nhập hiện tại của tài khoản này sẽ bị vô hiệu hóa.`)) return; void mutate(() => backend.updateUserStatus(platform, account.id, account.active, !account.locked), account.locked ? 'Đã mở khóa tài khoản.' : 'Đã khóa tài khoản.') }}>{account.locked ? 'Mở khóa' : 'Khóa'}</button></>
    }
    if (page === 'products' && tenantId && !platform && can(principal, ['CATALOG_MANAGE'])) { const product = row as unknown as Product; return <><button onClick={() => setProductEditor(product)}>Chỉnh sửa</button><button onClick={() => setProductPriceEditor(product)}>Cập nhật nhanh giá</button><button onClick={() => void mutate(() => backend.setProductAvailability(product.id, !product.available), 'Đã cập nhật sản phẩm.')}>{product.available ? 'Tạm ngưng' : 'Mở bán'}</button></> }
    if (page === 'campaigns' && tenantId && can(principal, ['CAMPAIGN_MANAGE'])) {
      const campaign = row as unknown as Campaign
      const groupedIds = Array.isArray(row._groupedIds) ? (row._groupedIds as number[]) : [campaign.id]
      return <>
        <button onClick={() => setCampaignEditor(campaign)}>Chỉnh sửa</button>
        <button className="danger" onClick={() => {
          if (!window.confirm(`Bạn có chắc chắn muốn xóa chiến dịch "${campaign.name}" (${groupedIds.length} sản phẩm)?`)) return
          void mutate(() => Promise.all(groupedIds.map((id) => backend.deleteCampaign(id, tenantId))), 'Đã xóa chiến dịch.')
        }}>Xóa</button>
      </>
    }
    if (page === 'inventory' && row.kind === 'SUMMARY') {
      const openProductBottles = () => {
        setInventoryKind('BOTTLE')
        setSelectedBottleProduct({
          productId: Number(row.productId),
          productName: String(row.productName ?? `Sản phẩm #${row.productId}`),
          tenantName: String(row.tenantName ?? ''),
        })
        setBottleBatchFilter('')
        setSearch('')
        setSelectedDetailRow(null)
      }
      return <>
        <button className={isViewingBottleGroups ? 'primary' : ''} onClick={openProductBottles}>Danh sách chai</button>
        {!isViewingBottleGroups && !platform && can(principal, ['INVENTORY_MANAGE']) && <button className="primary" onClick={() => { setInventoryInitialProductId(Number(row.productId)); setShowInventoryForm(true); setSelectedDetailRow(null) }}>Nhập lô</button>}
      </>
    }
    if (page === 'inventory' && !platform && can(principal, ['INVENTORY_MANAGE'])) {
      if (row.kind === 'BATCH') {
        const batch = row as unknown as InventoryBatch
        const isCancelled = String(batch.status ?? 'ACTIVE').toUpperCase() === 'CANCELLED'
        if (isCancelled) return null
        return <button className="danger" onClick={() => setInventoryDisposeTarget({ kind: 'BATCH', item: batch })}>Hủy lô</button>
      }
      if (row.kind === 'BOTTLE') {
        const bottle = row as unknown as Bottle
        const bottleStatus = String(bottle.status ?? '').toUpperCase()
        const isDisposed = ['DAMAGED', 'EXPIRED'].includes(bottleStatus)
        if (isDisposed) return null
        const canRefill = ['INSTALLED', 'NEARLY_EMPTY', 'EMPTY'].includes(bottleStatus)
        return <>
          {tenantId && canRefill && <button onClick={() => { setInventoryWorkflowPrefill({ mode: 'refill', bottleId: bottle.id }); setShowInventoryWorkflow(true) }}>Nạp thêm</button>}
          <button className="danger" onClick={() => setInventoryDisposeTarget({ kind: 'BOTTLE', item: bottle })}>Hủy / báo hư</button>
        </>
      }
      return null
    }
    if (isViewingMachineSlots && selectedMachine) {
      if (platform) return null
      const canConfigureSlot = can(principal, ['MACHINE_CONFIGURE'])
      const canSwapBottle = can(principal, ['INVENTORY_MANAGE'])
      if (!canConfigureSlot && !canSwapBottle) return null
      const slot = row as unknown as Slot
      const activeInst = machineInstallations.find((inst) => inst.slotId === slot.id)
      return <>
        {canConfigureSlot && <button onClick={() => setSlotEditor(slot)}>Chỉnh sửa</button>}
        {canSwapBottle && activeInst && (
          <>
            <button onClick={() => { setInventoryWorkflowPrefill({ mode: 'refill', bottleId: activeInst.bottleId }); setShowInventoryWorkflow(true) }}>Nạp thêm</button>
            <button onClick={() => { setInventoryWorkflowPrefill({ mode: 'replace', machineId: selectedMachine.id, slotId: slot.id, oldBottleId: activeInst.bottleId, productId: slot.productId ? Number(slot.productId) : undefined }); setShowInventoryWorkflow(true) }}>Thay chai</button>
          </>
        )}
        {canSwapBottle && !activeInst && (
          <button
            disabled={!slot.enabled}
            title={slot.enabled ? 'Lắp chai khả dụng cùng sản phẩm vào đầu phun' : 'Đầu phun đang bị tắt — cần bật đầu phun trước khi lắp chai'}
            onClick={() => { setInventoryWorkflowPrefill({ mode: 'install', machineId: selectedMachine.id, slotId: slot.id, productId: slot.productId ? Number(slot.productId) : undefined }); setShowInventoryWorkflow(true) }}
          >
            {slot.enabled ? 'Lắp chai' : 'Đầu phun đang tắt'}
          </button>
        )}
        {canConfigureSlot && <button onClick={() => void (async () => { try { await backend.setSlotEnabled(selectedMachine.id, slot.id, !slot.enabled); await loadMachineSlots(selectedMachine); setNotice(slot.enabled ? 'Đã tắt đầu phun.' : 'Đã bật đầu phun.') } catch (reason) { setError(errorText(reason)) } })()}>{slot.enabled ? 'Tắt' : 'Bật'}</button>}
      </>
    }
    if (page === 'machines') {
      const machine = row as unknown as Machine
      if (platform) return <button onClick={() => openMachineSlots(machine)}>Xem đầu phun</button>
      return <><button onClick={() => openMachineSlots(machine)}>Xem đầu phun</button>{tenantId && can(principal, ['MACHINE_CONFIGURE']) && <button onClick={() => setMachineEditor(machine)}>Chỉnh sửa</button>}{can(principal, ['MACHINE_CONTROL']) && <>{(machine.operationalStatus === 'OFFLINE' || machine.operationalStatus === 'UNSTABLE') && <button className="primary" onClick={() => void mutate(() => backend.setMachineOperationalStatus(machine.id, 'ONLINE'), 'Đã đưa kiosk về trạng thái trực tuyến.')}>Đưa về trực tuyến</button>}<button onClick={() => void mutate(() => backend.controlMachine(machine.id, machine.operationalStatus === 'DISABLED' ? 'ENABLE' : 'DISABLE'), machine.operationalStatus === 'DISABLED' ? 'Đã bật máy.' : 'Đã tắt máy.')}>{machine.operationalStatus === 'DISABLED' ? 'Bật máy' : 'Tắt máy'}</button></>}{can(principal, ['MACHINE_MAINTENANCE_CONTROL']) && machine.operationalStatus !== 'MAINTENANCE' && <button onClick={() => void mutate(() => backend.controlMachine(machine.id, 'ENTER_MAINTENANCE'), 'Đã chuyển máy sang trạng thái bảo trì.')}>Bảo trì</button>}</>
    }
    if (page === 'alerts') {
      if (isAdminRole) return null
      const alert = row as unknown as Alert
      const alertTenantId = Number(alert.tenantId)
      const alertType = String(alert.type ?? '').toUpperCase()
      const isInvAlert = alertType === 'LOW_STOCK' || alertType === 'SLOT_EMPTY'
      const linkedTicket = (row._linkedTicket as MaintenanceTicket | undefined) ?? null
      const linkedTicketId = linkedTicket?.id ?? (typeof row._linkedTicketId === 'number' ? row._linkedTicketId : null)
      const linkedStatus = String(linkedTicket?.status ?? row._linkedTicketStatus ?? '').toUpperCase()

      if (isOpsManager && can(principal, ['ALERT_MANAGE'])) {
        return <>
          {alert.status === 'OPEN' && <button onClick={() => void mutate(() => backend.alertAction(alertTenantId, alert.id, 'acknowledge'), 'Đã xác nhận cảnh báo.')}>Xác nhận</button>}
          {linkedTicketId
            ? linkedStatus === 'COMPLETED'
              ? <span className="badge success">Đã hoàn thành (#{linkedTicketId})</span>
              : <span className="badge active">Đã tạo phiếu (#{linkedTicketId})</span>
            : alert.status !== 'RESOLVED' && !isInvAlert && can(principal, ['MAINTENANCE_MANAGE']) && <button onClick={() => { setMaintenancePrefill({ machineId: alert.machineId, title: `[Cảnh báo #${alert.id}] ${alert.type}`, description: alert.summary || `Tạo từ cảnh báo #${alert.id}`, category: alert.type, severity: alert.severity === 'CRITICAL' ? 'CRITICAL' : alert.severity === 'HIGH' ? 'MAJOR' : 'MODERATE' }); setMaintenanceEditor('new') }}>Tạo phiếu bảo trì</button>}
          {alert.status !== 'RESOLVED' && <button onClick={() => void mutate(() => backend.alertAction(alertTenantId, alert.id, 'resolve', 'Đã xử lý bởi quản lý vận hành'), 'Đã đóng cảnh báo.')}>Đóng cảnh báo</button>}
          {alert.status === 'RESOLVED' && <button onClick={() => void mutate(() => backend.alertAction(alertTenantId, alert.id, 'reopen', 'Mở lại từ quản lý vận hành'), 'Đã mở lại cảnh báo.')}>Mở lại</button>}
        </>
      }
      if (isTechnician && !isInvAlert && alert.status !== 'RESOLVED' && can(principal, ['MAINTENANCE_MANAGE'])) {
        if (linkedTicketId) {
          if (linkedStatus === 'COMPLETED') {
            return <span className="badge success">Đã hoàn thành (#{linkedTicketId})</span>
          }
          if (linkedTicket?.assignedToActorId && linkedTicket.assignedToActorId !== principal.id) {
            return <span className="badge pending">Đã giao tech khác (#{linkedTicketId})</span>
          }
          return <span className="badge active">Đã tạo phiếu (#{linkedTicketId})</span>
        }
        return <button className="primary" onClick={() => { setMaintenancePrefill({ machineId: alert.machineId, title: `[Cảnh báo #${alert.id}] ${alert.type}`, description: alert.summary || `Tạo từ cảnh báo #${alert.id}`, category: alert.type, severity: alert.severity === 'CRITICAL' ? 'CRITICAL' : alert.severity === 'HIGH' ? 'MAJOR' : 'MODERATE' }); setMaintenanceEditor('new') }}>Tạo phiếu bảo trì</button>
      }
      return null
    }
    if (page === 'maintenance' && can(principal, ['MAINTENANCE_READ'])) {
      const ticket = row as unknown as MaintenanceTicket
      const ticketTenantId = ticket.tenantId || tenantId || principal.tenantId || 1
      if (ticket.status === 'COMPLETED' || ticket.status === 'CANCELLED') {
        return <button onClick={() => setMaintenanceWorkflow(ticket)}>Chi tiết</button>
      }
      if (ticket.status === 'READY_FOR_TEST') {
        if (isAdminRole || isOpsManager) {
          return <>
            <button onClick={() => setMaintenanceWorkflow(ticket)}>Chi tiết</button>
            <button className="primary" onClick={() => { setMaintenanceActionModal({ mode: 'CLOSE', ticket, tenantId: ticketTenantId }); setMaintenanceActionNote('Đã kiểm tra và đóng phiếu bảo trì'); setMaintenanceActionError('') }}>Đóng phiếu</button>
          </>
        }
        return <>
          <button onClick={() => setMaintenanceWorkflow(ticket)}>Chi tiết</button>
          <span className="badge active">Đã báo hoàn thành</span>
        </>
      }
      if (isAdminRole) {
        return <button onClick={() => setMaintenanceWorkflow(ticket)}>Chi tiết</button>
      }
      if (isOpsManager) {
        const needsOpsApproval = !ticket.approved && ticket.reportedByActorId !== principal.id
        return <>
          {needsOpsApproval && (
            <button className="primary" onClick={() => void mutate(() => backend.approveMaintenance(ticket.id, ticketTenantId, principal.id, 'Đã chấp nhận phiếu bảo trì'), 'Đã chấp nhận phiếu bảo trì.')}>Chấp nhận phiếu</button>
          )}
          <button onClick={() => setMaintenanceWorkflow(ticket)}>Chi tiết & phân công</button>
          {can(principal, ['MAINTENANCE_MANAGE']) && <button onClick={() => setMaintenanceEditor(ticket)}>Chỉnh sửa</button>}
        </>
      }
      if (isTechnician) {
        return <>
          <button onClick={() => setMaintenanceWorkflow(ticket)}>Chi tiết & xử lý</button>
          <button className="primary" onClick={() => { setMaintenanceActionModal({ mode: 'REPORT_COMPLETE', ticket, tenantId: ticketTenantId }); setMaintenanceActionNote('Đã hoàn thành bảo trì'); setMaintenanceActionError('') }}>Hoàn thành bảo trì</button>
        </>
      }
      return <button onClick={() => setMaintenanceWorkflow(ticket)}>Chi tiết</button>
    }
    if (page === 'orders' && row.kind === 'REVIEW' && row.status !== 'RESOLVED' && can(principal, ['ORDER_REVIEW'])) { const review = row as unknown as PaymentReview; return <button onClick={() => void mutate(() => backend.resolveReview(review.reference), 'Đã hoàn tất đối soát.')}>Hoàn tất đối soát</button> }
    return null
  }
  async function logout() { try { await backend.logout() } catch { /* kết thúc phiên cục bộ */ } clearApiCache(); authToken.clear(); exit() }

  const activeBrand = !platform ? (tenants[0] ?? (rows[0] as unknown as Tenant | undefined) ?? null) : null
  const orderHeading = ({
    ALL: { title: 'Đơn hàng & thanh toán', description: 'Theo dõi toàn bộ đơn hàng, thanh toán và các giao dịch cần đối soát' },
    ORDER: { title: 'Danh sách đơn hàng', description: 'Theo dõi trạng thái xử lý và kết quả xịt của từng đơn hàng' },
    PAYMENT: { title: 'Thanh toán', description: 'Kiểm tra mã giao dịch, số tiền và trạng thái thanh toán' },
    REVIEW: { title: 'Đối soát thanh toán', description: 'Xử lý các giao dịch cần kiểm tra hoặc xác nhận thủ công' },
  } satisfies Record<OrderKind, { title: string; description: string }>)[orderKind]
  const inventoryHeading = ({
    ALL: { title: 'Kho', description: platform ? 'Theo dõi toàn bộ lô hàng, chai nước hoa và biến động kho trên nền tảng' : 'Theo dõi lô hàng, chai nước hoa và biến động tồn kho' },
    BATCH: { title: 'Lô hàng', description: 'Theo dõi nguồn nhập, hạn sử dụng và trạng thái từng lô nước hoa' },
    BOTTLE: { title: 'Chai nước hoa', description: 'Theo dõi dung tích còn lại và trạng thái lắp đặt của từng chai' },
    MOVEMENT: { title: 'Biến động kho', description: 'Tra cứu lịch sử nhập, lắp, tháo và điều chỉnh tồn kho' },
  } satisfies Record<InventoryKind, { title: string; description: string }>)[inventoryKind]
  return <div className="app-shell">
    <div className={`drawer-backdrop ${mobileNavOpen ? 'open' : ''}`} onClick={() => setMobileNavOpen(false)} />
    <aside className={`sidebar ${mobileNavOpen ? 'mobile-open' : ''}`}>
      <div className="sidebar-brand">
        <div className="sidebar-brand__logo"><strong>S.</strong><span>ScentStation</span></div>
      </div>
      <AdminNavigation menu={menu} page={page} platform={platform} orderKind={orderKind} inventoryKind={inventoryKind} orderCounts={orderCounts} inventoryCounts={inventoryCounts} pendingStaffCount={pendingStaffCount} navigate={(target, kind) => { clearApiCache(); closeMachineSlots(); setSelectedBottleProduct(null); setBottleBatchFilter(''); if (target !== page) { setRows([]); setSelectedDetailRow(null) } setSearch(''); setOrderStatusFilter(''); setMobileNavOpen(false); if (target === 'orders' && kind) setOrderKind(kind as OrderKind); if (target === 'inventory' && kind) setInventoryKind(kind as InventoryKind); setPage(target) }} />
    </aside>
    <main className="workspace">
      <header className="topbar">
        <div className="topbar__left">
          <button type="button" className="icon-btn mobile-menu-btn" aria-label="Mở menu" onClick={() => setMobileNavOpen((v) => !v)}><span className="material-symbols-outlined" aria-hidden="true">menu</span></button>
          <div className="top-search">
            <span className="material-symbols-outlined" aria-hidden="true">search</span>
            <input aria-label="Tìm kiếm nhanh" value={search} onChange={(event) => setSearch(event.target.value)} placeholder="Tìm kiếm…" />
          </div>
        </div>
        <div className="header-actions topbar__right">
          {(platform || tenants.length > 1) && !!tenants.length && <label className="scope-select"><select aria-label="Phạm vi thương hiệu" value={tenantId ?? ''} onChange={(event) => { clearApiCache(); closeMachineSlots(); setTenantId(event.target.value ? Number(event.target.value) : undefined) }}>{platform && <option value="">Toàn nền tảng</option>}{tenants.map((tenant) => <option key={tenant.id} value={tenant.id}>{tenant.name} ({tenant.code})</option>)}</select></label>}
          {hasBrandProfile && <button type="button" className={`brand-scope-btn ${page === 'tenants' ? 'active' : ''}`} title="Hồ sơ thương hiệu" onClick={() => { clearApiCache(); closeMachineSlots(); setPage('tenants') }}>{activeBrand?.name || 'Hồ sơ thương hiệu'}</button>}
          {can(principal, ['NOTIFICATION_READ']) && <NotificationCenter principal={principal} tenantId={tenantId} />}
          <button type="button" className="icon-btn" aria-label="Cài đặt tài khoản" title="Cài đặt tài khoản" onClick={() => setShowAccountSettings(true)}><span className="material-symbols-outlined" aria-hidden="true">settings</span></button>
          <button type="button" className="avatar-btn" title={`${principal.username} · ${principal.roles.map((role) => valueLabels[role] ?? role).join(', ')}`} onClick={() => setShowAccountSettings(true)}>{principal.username.slice(0, 2).toUpperCase()}</button>
          <button type="button" className="icon-btn" aria-label="Đăng xuất" title="Đăng xuất" onClick={() => void logout()}><span className="material-symbols-outlined" aria-hidden="true">logout</span></button>
        </div>
      </header>
      <div className="content"><div className="page-heading"><div><p className="eyebrow">SCENTSTATION · QUẢN TRỊ VẬN HÀNH</p><h1>{isViewingMachineSlots ? `Đầu phun: ${selectedMachine.name}` : isViewingProductBottles && selectedBottleProduct ? `Chai nước hoa: ${selectedBottleProduct.productName}` : (!platform && page === 'tenants' ? 'Hồ sơ thương hiệu' : page === 'orders' ? orderHeading.title : page === 'inventory' ? inventoryHeading.title : titles[page][0])}</h1><p>{isViewingMachineSlots ? `Máy #${selectedMachine.id} (${selectedMachine.serialNumber})` : isViewingProductBottles ? 'Danh sách từng chai chi tiết theo ID chai và mã lô nhập' : isViewingBottleGroups ? 'Gom nhóm theo từng sản phẩm — nhấn vào một sản phẩm để xem danh sách chai chi tiết theo ID & số lô' : (page === 'alerts' && isAdminRole ? 'Theo dõi sự cố thiết bị (Nhân viên vận hành và kỹ thuật viên phụ trách xử lý)' : page === 'maintenance' && isAdminRole ? 'Theo dõi tiến độ và kết quả phiếu bảo trì' : page === 'inventory' ? inventoryHeading.description : page === 'orders' ? orderHeading.description : titles[page][1])}</p></div><div className="heading-actions">{isViewingMachineSlots && <button onClick={closeMachineSlots}>← Danh sách máy</button>}{isViewingProductBottles && <button onClick={() => { setSelectedBottleProduct(null); setBottleBatchFilter(''); setSearch(''); setSelectedDetailRow(null) }}>← Nhóm sản phẩm</button>}{page === 'tenants' && platform && <button className="primary" onClick={() => setTenantEditor('new')}>＋ Tạo thương hiệu</button>}{page === 'tenants' && !platform && activeBrand && can(principal, ['BRAND_PROFILE_EDIT']) && <button className="primary" onClick={() => setTenantEditor(activeBrand)}>✎ Chỉnh sửa hồ sơ</button>}{page === 'users' && <button className="primary" onClick={() => setUserEditor('new')}>＋ Tạo tài khoản</button>}{page === 'products' && !platform && tenantId && can(principal, ['CATALOG_MANAGE']) && <button className="primary" onClick={() => setShowProduct(true)}>＋ Thêm sản phẩm</button>}{page === 'campaigns' && !platform && tenantId && can(principal, ['CAMPAIGN_MANAGE']) && <button className="primary" onClick={() => setCampaignEditor('new')}>＋ Tạo chiến dịch</button>}{page === 'machines' && !platform && tenantId && principal.tenantId && can(principal, ['MACHINE_CONFIGURE']) && <>{!isViewingMachineSlots && <button onClick={() => setShowLocation(true)}>＋ Địa điểm</button>}<button className="primary" onClick={() => isViewingMachineSlots ? setSlotEditor('new') : setMachineEditor('new')}>＋ {isViewingMachineSlots ? 'Tạo đầu phun' : 'Đăng ký máy'}</button></>}{page === 'inventory' && inventoryKind === 'BATCH' && !platform && tenantId && can(principal, ['INVENTORY_MANAGE', 'INVENTORY_ADJUST']) && <button className="primary" onClick={() => setShowInventoryForm(true)}>＋ Nhập lô hàng</button>}{page === 'maintenance' && (isOpsManager || isTechnician) && tenantId && can(principal, ['MAINTENANCE_MANAGE']) && <button className="primary" onClick={() => setMaintenanceEditor('new')}>{isOpsManager ? '＋ Tạo phiếu bảo trì định kỳ' : '＋ Tạo phiếu bảo trì'}</button>}</div></div>{error && <div className="error-box"><span>{error}</span><button onClick={() => { if (isViewingMachineSlots && selectedMachine) void loadMachineSlots(selectedMachine); else void load() }}>Thử lại</button></div>}{notice && <div className="notice">✓ {notice}</div>}{page === 'users' && pendingStaffCount > 0 && <div className="notice" style={{ background: '#fff8e7', color: '#7a5c18', borderColor: '#e4cd8f' }}><span>🔔 Có <strong>{pendingStaffCount}</strong> yêu cầu đăng ký tài khoản nhân viên đang chờ Quản trị thương hiệu phê duyệt vai trò bên dưới.</span></div>}{page === 'dashboard' ? <Dashboard data={dashboard} operational={operationalReport} period={dashboardPeriod} setPeriod={setDashboardPeriod} principal={principal} canNavigate={canAccessPage} navigate={(target) => { clearApiCache(); closeMachineSlots(); setSearch(''); setPage(target) }} /> : page === 'tenants' && !platform ? <section className="panel">{activeLoading ? <div className="empty"><span className="spinner" /> Đang tải hồ sơ thương hiệu…</div> : activeBrand ? <div className="brand-profile-card"><div className="brand-profile-head"><div className="brand-profile-identity">{activeBrand.logoUrl ? <img className="brand-profile-logo" src={activeBrand.logoUrl} alt={activeBrand.name} /> : <div className="brand-profile-logo">{activeBrand.name.slice(0, 1).toUpperCase()}</div>}<div><h2>{activeBrand.name}</h2><span className={`badge ${activeBrand.status.toLowerCase()}`}>{display(activeBrand.status, 'status')}</span></div></div>{can(principal, ['BRAND_PROFILE_EDIT']) && <button className="primary" onClick={() => setTenantEditor(activeBrand)}>Chỉnh sửa thông tin thương hiệu</button>}</div><div className="brand-profile-grid"><div className="brand-profile-item"><span>Mã thương hiệu</span><strong>{activeBrand.code}</strong></div><div className="brand-profile-item"><span>ID hệ thống</span><strong>#{activeBrand.id}</strong></div><div className="brand-profile-item"><span>Email liên hệ</span><strong>{activeBrand.contactEmail || '—'}</strong></div><div className="brand-profile-item"><span>Số điện thoại</span><strong>{activeBrand.contactPhone || '—'}</strong></div><div className="brand-profile-item full"><span>Mô tả thương hiệu</span><strong>{activeBrand.description || 'Chưa cập nhật mô tả.'}</strong></div><div className="brand-profile-item full"><span>Nội dung hiển thị trên Kiosk</span><strong>{activeBrand.kioskContent || 'Chưa cập nhật nội dung Kiosk.'}</strong></div></div></div> : <div className="empty">Không tìm thấy hồ sơ thương hiệu.</div>}</section> : <>{page === 'transactions' && <ReportingTools filters={transactionFilters} apply={setTransactionFilters} canExport={can(principal, ['REPORT_EXPORT'])} tenantId={tenantId} />}{page === 'inventory' && lowStockBottleCount > 0 && <div className="inventory-alert">⚠ {lowStockBottleCount} chai đang gần hết, đã hết hoặc hết hạn</div>}{page === 'inventory' && inventoryKind === 'ALL' && (activeLoading ? <section className="panel"><div className="empty"><span className="spinner" /> Đang tải dữ liệu tồn kho…</div></section> : <section className="panel inventory-summary-panel"><div className="inventory-summary-head"><div><h3>Tổng hợp tồn kho theo loại nước hoa</h3><small>Cộng gộp số chai và dung tích từ mọi lô đang hoạt động</small></div><span className="inventory-summary-pill">{productStockSummary.length} loại sản phẩm</span></div>{productStockSummary.length > 0 ? <div className="table-wrap"><table className="inventory-summary-table"><thead><tr><th>Thương hiệu</th><th>Sản phẩm</th><th className="num">Chai trong kho</th><th className="num">Dung tích kho</th><th className="num">Chai trên máy</th><th className="num">Dung tích máy</th><th className="num">Tổng số chai</th><th className="num">Tổng dung tích</th></tr></thead><tbody>{productStockSummary.map((item) => <tr key={item.key}><td>{item.tenantName || '—'}</td><td><strong>{item.productName}</strong></td><td className="num">{item.warehouseBottles} chai</td><td className="num">{item.warehouseMl} ml</td><td className="num">{item.installedBottles} chai</td><td className="num">{item.installedMl} ml</td><td className="num inventory-summary-total">{item.totalBottles} chai</td><td className="num inventory-summary-total">{item.totalMl} ml</td></tr>)}</tbody></table></div> : <div className="empty">Chưa có dữ liệu tồn kho.</div>}</section>)}{!(page === 'inventory' && inventoryKind === 'ALL') && <section className="panel"><div className="toolbar"><label className="search">⌕<input value={search} onChange={(event) => setSearch(event.target.value)} placeholder="Tìm trong dữ liệu đã tải…" /></label><div className="toolbar-filters">{page === 'orders' && <label style={{ display: 'flex', alignItems: 'center', gap: 8 }}><span>Trạng thái:</span><select aria-label="Lọc trạng thái" value={orderStatusFilter} onChange={(event) => setOrderStatusFilter(event.target.value)}>{orderKind === 'REVIEW' ? <><option value="">Mọi trạng thái đối soát</option><option value="OPEN">Đang mở</option><option value="RESOLVED">Đã xử lý</option></> : orderKind === 'PAYMENT' ? <><option value="">Mọi trạng thái thanh toán</option><option value="PENDING">Đang chờ</option><option value="PAID">Đã thanh toán</option><option value="FAILED">Thất bại</option><option value="EXPIRED">Hết hạn</option><option value="REFUNDED">Đã hoàn tiền</option></> : <><option value="">{orderKind === 'ORDER' ? 'Mọi trạng thái đơn' : 'Mọi trạng thái'}</option><option value="PENDING">Đang chờ</option><option value="PAID">Đã thanh toán</option><option value="FAILED">Thất bại</option><option value="EXPIRED">Hết hạn</option><option value="CANCELLED">Đã hủy</option><option value="REFUNDED">Đã hoàn tiền</option></>}</select></label>}{page === 'alerts' && <><select aria-label="Lọc mức độ cảnh báo" value={alertSeverityFilter} onChange={(event) => setAlertSeverityFilter(event.target.value)}><option value="">Mọi mức độ</option><option value="LOW">Thấp</option><option value="MEDIUM">Trung bình</option><option value="HIGH">Cao</option><option value="CRITICAL">Nghiêm trọng</option></select><select aria-label="Lọc trạng thái cảnh báo" value={alertStatusFilter} onChange={(event) => setAlertStatusFilter(event.target.value)}><option value="">Mọi trạng thái</option><option value="OPEN">Đang mở</option><option value="ACKNOWLEDGED">Đã xác nhận</option><option value="ASSIGNED">Đã phân công</option><option value="ESCALATED">Đã chuyển cấp</option><option value="RESOLVED">Đã xử lý</option></select></>}{page === 'maintenance' && (isOpsManager || isAdminRole) && <label className="switch"><input type="checkbox" checked={onlyMyTickets} onChange={(event) => setOnlyMyTickets(event.target.checked)} />Chỉ phiếu được giao cho tôi</label>}{isViewingProductBottles && bottleBatchOptions.length > 0 && <select aria-label="Lọc theo lô hàng" value={bottleBatchFilter} onChange={(event) => setBottleBatchFilter(event.target.value)}><option value="">Mọi lô hàng ({bottleBatchOptions.length} lô)</option>{bottleBatchOptions.map((code) => <option key={code} value={code}>{code}</option>)}</select>}<span>{filtered.length} bản ghi{page !== 'audit' ? (isViewingBottleGroups ? ' · Nhấn vào sản phẩm để xem danh sách chai' : ' · Nhấn vào dòng để xem chi tiết') : ''}</span></div></div>{activeLoading ? <div className="empty"><span className="spinner" /> Đang tải dữ liệu thực…</div> : <Table rows={filtered} columns={visibleColumns} action={action} onSelect={page === 'audit' ? undefined : isViewingBottleGroups ? (row) => { setSelectedBottleProduct({ productId: Number(row.productId), productName: String(row.productName ?? `Sản phẩm #${row.productId}`), tenantName: String(row.tenantName ?? '') }); setBottleBatchFilter(''); setSearch(''); setSelectedDetailRow(null) } : setSelectedDetailRow} />}</section>}</>}</div></main>
    {selectedDetailRow && <RowDetailDrawer row={selectedDetailRow} title={isViewingMachineSlots ? `Chi tiết đầu phun · ${selectedMachine.name}` : titles[page][0]} actions={action(selectedDetailRow)} close={() => setSelectedDetailRow(null)} />}
    {showAccountSettings && <AccountSettingsModal principal={principal} brandCode={activeBrand?.code ?? tenants.find((t) => t.id === principal.tenantId)?.code} close={() => setShowAccountSettings(false)} savedUsername={(next, message) => { refreshPrincipal(next); setNotice(message) }} savedPassword={(message) => setNotice(message)} />}
    {showProduct && tenantId && <ProductForm tenantId={tenantId} close={() => setShowProduct(false)} saved={() => void load()} />}
    {productEditor && productEditor !== 'new' && tenantId && <ProductForm tenantId={tenantId} product={productEditor} close={() => setProductEditor(null)} saved={() => { setNotice('Đã cập nhật đầy đủ thông tin sản phẩm.'); void load() }} />}
    {tenantEditor && <TenantForm tenant={tenantEditor === 'new' ? undefined : tenantEditor} platform={platform} close={() => setTenantEditor(null)} saved={() => { setNotice('Đã lưu thông tin thương hiệu.'); void refreshTenants(); void load() }} />}
    {userEditor && <UserForm account={userEditor === 'new' ? undefined : userEditor} principal={principal} platform={platform} tenants={tenants} selectedTenantId={tenantId} close={() => setUserEditor(null)} saved={() => { setNotice('Đã lưu tài khoản và phân quyền.'); void load() }} />}
    {productPriceEditor && <ProductPriceForm product={productPriceEditor} close={() => setProductPriceEditor(null)} saved={() => { setNotice('Đã cập nhật giá sản phẩm.'); void load() }} />}
    {campaignEditor && tenantId && <CampaignForm campaign={campaignEditor === 'new' ? undefined : campaignEditor} tenantId={tenantId} products={catalogProducts} close={() => setCampaignEditor(null)} saved={(_saved, message) => { setNotice(message || 'Đã lưu chiến dịch.'); void load() }} />}
    {showLocation && tenantId && <LocationForm tenantId={tenantId} close={() => setShowLocation(false)} saved={(location) => { setLocations((current) => [...current, location]); setNotice('Đã tạo địa điểm.') }} />}
    {machineEditor && tenantId && <MachineForm machine={machineEditor === 'new' ? undefined : machineEditor} tenantId={tenantId} locations={locations} close={() => setMachineEditor(null)} saved={() => { setNotice('Đã lưu máy.'); void load() }} />}
    {slotEditor && selectedMachine && <SlotForm slot={slotEditor === 'new' ? undefined : slotEditor} machineId={selectedMachine.id} tenantId={Number(selectedMachine.tenantId)} principal={principal} products={catalogProducts} bottles={inventoryBottles} activeInstallation={slotEditor === 'new' ? null : (machineInstallations.find((inst) => inst.slotId === slotEditor.id) ?? null)} close={() => setSlotEditor(null)} saved={(_savedSlot, message) => { setNotice(message || 'Đã lưu đầu phun.'); void loadMachineSlots(selectedMachine) }} />}
    {showInventoryForm && tenantId && <InventoryForm tenantId={tenantId} principal={principal} batches={inventoryBatches} bottles={inventoryBottles} initialProductId={inventoryInitialProductId} close={() => { setShowInventoryForm(false); setInventoryInitialProductId(undefined) }} saved={(message) => { clearApiCache(); setNotice(message || 'Đã hoàn thành nghiệp vụ kho.'); void load() }} />}
    {showInventoryWorkflow && (selectedMachine ? Number(selectedMachine.tenantId) : tenantId) && <InventoryWorkflowForm tenantId={selectedMachine ? Number(selectedMachine.tenantId) : (tenantId as number)} principal={principal} bottles={inventoryBottles} prefill={inventoryWorkflowPrefill} close={() => { setShowInventoryWorkflow(false); setInventoryWorkflowPrefill(undefined) }} saved={() => { clearApiCache(); setNotice('Đã ghi nhận nạp thêm / lắp / thay chai.'); if (isViewingMachineSlots && selectedMachine) void loadMachineSlots(selectedMachine); else void load() }} />}
    {inventoryDisposeTarget && <InventoryDisposeForm target={inventoryDisposeTarget} principal={principal} close={() => setInventoryDisposeTarget(null)} saved={(message) => { clearApiCache(); setNotice(message); void load() }} />}
    {maintenanceEditor && tenantId && <MaintenanceForm ticket={maintenanceEditor === 'new' ? undefined : maintenanceEditor} prefill={maintenanceEditor === 'new' ? maintenancePrefill : undefined} tenantId={tenantId} principal={principal} close={() => { setMaintenanceEditor(null); setMaintenancePrefill(undefined) }} saved={() => { setNotice('Đã lưu phiếu bảo trì.'); setMaintenancePrefill(undefined); void load() }} />}
    {maintenanceWorkflow && <MaintenanceWorkflowForm ticket={maintenanceWorkflow} tenantId={maintenanceWorkflow.tenantId || tenantId || principal.tenantId || 1} principal={principal} close={() => setMaintenanceWorkflow(null)} saved={() => { setNotice('Đã cập nhật quy trình bảo trì.'); void load() }} />}
    {maintenanceActionModal && (
      <Modal
        title={maintenanceActionModal.mode === 'REPORT_COMPLETE'
          ? `Hoàn thành bảo trì phiếu #${maintenanceActionModal.ticket.id}`
          : `Đóng phiếu bảo trì #${maintenanceActionModal.ticket.id}`}
        close={() => { if (!maintenanceActionBusy) setMaintenanceActionModal(null) }}
      >
        <form className="form-grid" onSubmit={(event) => {
          event.preventDefault()
          const isReport = maintenanceActionModal.mode === 'REPORT_COMPLETE'
          const defaultNote = isReport ? 'Đã hoàn thành bảo trì' : 'Đã kiểm tra và đóng phiếu bảo trì'
          const finalNote = maintenanceActionNote.trim() || defaultNote
          setMaintenanceActionBusy(true); setMaintenanceActionError('')
          const runAction = async () => {
            if (isReport) {
              await backend.reportMaintenanceComplete(maintenanceActionModal.ticket.id, maintenanceActionModal.tenantId, principal.id, finalNote)
              return 'Đã báo cáo hoàn thành bảo trì và gửi thông báo tới Admin & Ops.'
            }
            await backend.closeMaintenance(maintenanceActionModal.ticket.id, maintenanceActionModal.tenantId, principal.id, finalNote, true)
            const resolvedAlerts = await resolveLinkedAlertsAfterMaintenance(maintenanceActionModal.tenantId, maintenanceActionModal.ticket, finalNote)
            return resolvedAlerts > 0
              ? 'Đã đóng phiếu bảo trì và tự động xác nhận đóng cảnh báo liên quan trên máy.'
              : 'Đã đóng phiếu bảo trì.'
          }
          void runAction()
            .then((message) => {
              setMaintenanceActionModal(null)
              setMaintenanceActionNote('')
              setNotice(message)
              void load()
            })
            .catch((reason) => setMaintenanceActionError(errorText(reason)))
            .finally(() => setMaintenanceActionBusy(false))
        }}>
          <div className="full" style={{ fontSize: 13, color: '#475569' }}>
            <strong>{maintenanceActionModal.ticket.title}</strong>
          </div>
          <label className="full">
            {maintenanceActionModal.mode === 'REPORT_COMPLETE' ? 'Ghi chú báo cáo gửi Admin & Ops (tùy chọn)' : 'Ghi chú nghiệm thu / đóng phiếu (tùy chọn)'}
            <textarea
              autoFocus
              rows={3}
              placeholder={maintenanceActionModal.mode === 'REPORT_COMPLETE' ? 'VD: Đã vệ sinh đầu phun và kiểm tra hoạt động ổn định…' : 'VD: Đã kiểm tra và xác nhận hoàn tất…'}
              value={maintenanceActionNote}
              onChange={(event) => setMaintenanceActionNote(event.target.value)}
            />
          </label>
          {maintenanceActionError && <div className="error-box full">{maintenanceActionError}</div>}
          <div className="modal-actions full">
            <button type="button" disabled={maintenanceActionBusy} onClick={() => setMaintenanceActionModal(null)}>Hủy</button>
            <button type="submit" className="primary" disabled={maintenanceActionBusy}>
              {maintenanceActionBusy
                ? 'Đang xử lý…'
                : maintenanceActionModal.mode === 'REPORT_COMPLETE' ? 'Xác nhận hoàn thành' : 'Xác nhận đóng phiếu'}
            </button>
          </div>
        </form>
      </Modal>
    )}
  </div>
}

export default function App() {
  const [principal, setPrincipal] = useState<Principal | null>(null)
  const [restoring, setRestoring] = useState(Boolean(authToken.get()))
  const [sessionNotice, setSessionNotice] = useState('')
  const lastForbiddenSyncRef = useRef(0)
  useEffect(() => {
    const unauthorized = (event: Event) => {
      const detail = (event as CustomEvent<string>).detail
      setSessionNotice(detail || 'Phiên đăng nhập đã hết hạn hoặc tài khoản đã bị khóa. Vui lòng đăng nhập lại.')
      setPrincipal(null)
    }
    const forbidden = () => {
      const now = Date.now()
      if (!authToken.get() || now - lastForbiddenSyncRef.current < 5000) return
      lastForbiddenSyncRef.current = now
      backend.me()
        .then((next) => setPrincipal((current) => (current && JSON.stringify(current) === JSON.stringify(next) ? current : next)))
        .catch(() => { /* 401 đã xử lý bởi sự kiện unauthorized */ })
    }
    window.addEventListener('scentstation:unauthorized', unauthorized)
    window.addEventListener('scentstation:forbidden', forbidden)
    if (authToken.get()) {
      backend.me().then(setPrincipal).catch(() => authToken.clear()).finally(() => setRestoring(false))
    } else {
      setRestoring(false)
    }
    return () => {
      window.removeEventListener('scentstation:unauthorized', unauthorized)
      window.removeEventListener('scentstation:forbidden', forbidden)
    }
  }, [])
  if (restoring) return <div className="boot"><span className="spinner" /> Đang khôi phục phiên bảo mật…</div>
  if (!principal) return <Login done={(next) => { setSessionNotice(''); setPrincipal(next) }} sessionNotice={sessionNotice} />
  const needsStaffOnboarding = !principal.roles.includes('PLATFORM_SUPER_ADMIN') && principal.grants.length === 0
  if (needsStaffOnboarding) {
    return <StaffOnboarding principal={principal} refreshPrincipal={(next) => setPrincipal(next)} exit={() => { setSessionNotice(''); setPrincipal(null) }} />
  }
  return <Admin principal={principal} refreshPrincipal={(next) => setPrincipal(next)} exit={() => { setSessionNotice(''); setPrincipal(null) }} />
}
