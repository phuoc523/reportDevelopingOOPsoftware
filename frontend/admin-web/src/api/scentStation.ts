import { api, authToken, download, query } from './client.ts'
import type { Account, AccountCreateInput, Alert, AuthResponse, Bottle, BottleInstallation, Campaign, CampaignInput, Dashboard, DeviceRegistration, InventoryBatch, JsonRecord, Location, Machine, MachineInput, MaintenanceHistory, MaintenanceTicket, NotificationItem, NotificationPage, OperationalReport, Order, PageResponse, Payment, PaymentReview, Permission, Principal, Product, PublicTenantSummary, RevenueBreakdown, Role, Slot, SlotInput, StaffRegisterResponse, Tenant, TenantInput, Transaction } from './types'

type ReportExportFormat = 'xlsx' | 'csv'

type TransactionQueryParams = {
  reference?: string
  orderId?: string
  status?: string
  startDate?: string
  endDate?: string
  minAmount?: number
  maxAmount?: number
  tenantId?: number
  machineId?: number
  machineIds?: number[]
  locationId?: string
  page?: number
  size?: number
}

type OperationalReportParams = {
  tenantId?: number
  period?: string
  startDate?: string
  endDate?: string
  machineId?: number
  machineIds?: number[]
  locationId?: string
  productId?: number
}

const exportAcceptHeader = (format: ReportExportFormat) =>
  format === 'csv'
    ? 'text/csv'
    : 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet'

export const backend = {
  async login(username: string, password: string) {
    const result = await api<AuthResponse>('/api/auth/login', { method: 'POST', body: JSON.stringify({ username, password }) })
    authToken.set(result.token)
    return result
  },
  publicTenants: () => api<PublicTenantSummary[]>('/api/auth/tenants'),
  registerStaffAccount: (data: { username: string; email: string; password: string; fullName: string }) => api<AuthResponse>('/api/auth/register-staff-account', { method: 'POST', body: JSON.stringify(data) }),
  submitStaffRoleRequest: async (data: { tenantId: number; requestedRole: Role }) => {
    const res = await api<StaffRegisterResponse>('/api/auth/staff-role-request', { method: 'POST', body: JSON.stringify(data) })
    if (res.token) authToken.set(res.token)
    return res
  },
  changeOwnPassword: (currentPassword: string, newPassword: string) => api<void>('/api/auth/change-password', { method: 'POST', body: JSON.stringify({ currentPassword, newPassword }) }),
  changeOwnUsername: async (newUsername: string) => {
    const res = await api<AuthResponse>('/api/auth/change-username', { method: 'POST', body: JSON.stringify({ newUsername }) })
    if (res.token) authToken.set(res.token)
    return res
  },
  me: () => api<Principal>('/api/auth/me'),
  logout: () => api<void>('/api/auth/logout', { method: 'POST' }),
  tenants: () => api<Tenant[]>('/api/platform/tenants'),
  brandTenant: () => api<Tenant>('/api/brand/tenant'),
  createTenant: (data: TenantInput) => api<Tenant>('/api/platform/tenants', { method: 'POST', body: JSON.stringify(data) }),
  updateTenant: (platform: boolean, id: number, data: Omit<TenantInput, 'code'>) => api<Tenant>(platform ? `/api/platform/tenants/${id}` : '/api/brand/tenant', { method: 'PATCH', body: JSON.stringify(data) }),
  updateTenantStatus: (id: number, status: Tenant['status']) => api<Tenant>(`/api/platform/tenants/${id}/status`, { method: 'PATCH', body: JSON.stringify({ status }) }),
  users: (platform: boolean, tenantId?: number) => api<Account[]>(`${platform ? '/api/platform/users' : '/api/brand/users'}${query({ tenantId: platform ? tenantId : undefined })}`),
  technicians: (tenantId?: number) => api<Account[]>(`/api/brand/users/technicians${query({ tenantId })}`),
  user: (platform: boolean, id: number) => api<Account>(`${platform ? '/api/platform/users' : '/api/brand/users'}/${id}`),
  createUser: (platform: boolean, data: AccountCreateInput) => api<Account>(`${platform ? '/api/platform/users' : '/api/brand/users'}`, { method: 'POST', body: JSON.stringify(data) }),
  updateUserProfile: (platform: boolean, id: number, email: string, fullName: string, username?: string) => api<Account>(`${platform ? '/api/platform/users' : '/api/brand/users'}/${id}`, { method: 'PATCH', body: JSON.stringify({ email, fullName, username }) }),
  updateUserRoles: (platform: boolean, id: number, roles: Role[]) => api<Account>(`${platform ? '/api/platform/users' : '/api/brand/users'}/${id}/roles`, { method: 'PATCH', body: JSON.stringify({ roles }) }),
  updateUserGrants: (platform: boolean, id: number, permissions: Permission[]) => api<Account>(`${platform ? '/api/platform/users' : '/api/brand/users'}/${id}/grants`, { method: 'PATCH', body: JSON.stringify({ permissions }) }),
  updateUserScopes: (platform: boolean, id: number, locationIds: number[], machineIds: number[]) => api<Account>(`${platform ? '/api/platform/users' : '/api/brand/users'}/${id}/scopes`, { method: 'PATCH', body: JSON.stringify({ locationIds, machineIds }) }),
  resetUserPassword: (platform: boolean, id: number, newPassword: string) => api<void>(`${platform ? '/api/platform/users' : '/api/brand/users'}/${id}/reset-password`, { method: 'POST', body: JSON.stringify({ newPassword }) }),
  approveUser: (platform: boolean, id: number) => api<Account>(`${platform ? '/api/platform/users' : '/api/brand/users'}/${id}/approve`, { method: 'POST' }),
  rejectUser: (platform: boolean, id: number) => api<Account>(`${platform ? '/api/platform/users' : '/api/brand/users'}/${id}/reject`, { method: 'POST' }),
  updateUserStatus: (platform: boolean, id: number, active: boolean, locked: boolean) => api<Account>(`${platform ? '/api/platform/users' : '/api/brand/users'}/${id}/status`, { method: 'PATCH', body: JSON.stringify({ active, locked }) }),
  products: (tenantId?: number) => api<Product[]>(`/api/products${query({ tenantId })}`),
  createProduct: (data: Pick<Product, 'tenantId' | 'name' | 'description' | 'fragranceNotes' | 'imageUrl' | 'defaultPrice' | 'available'>) => api<Product>('/api/products', { method: 'POST', body: JSON.stringify(data) }),
  updateProduct: (id: number, data: Pick<Product, 'name' | 'description' | 'fragranceNotes' | 'imageUrl' | 'defaultPrice' | 'available'>) => api<Product>(`/api/products/${id}`, { method: 'PUT', body: JSON.stringify(data) }),
  setProductAvailability: (id: number, available: boolean) => api<Product>(`/api/products/${id}/availability`, { method: 'PATCH', body: JSON.stringify({ available }) }),
  setProductPrice: (id: number, defaultPrice: number) => api<Product>(`/api/products/${id}/price`, { method: 'PATCH', body: JSON.stringify({ defaultPrice }) }),
  campaigns: (tenantId: number) => api<Campaign[]>(`/api/campaigns${query({ tenantId })}`),
  createCampaign: (data: CampaignInput) => api<Campaign>('/api/campaigns', { method: 'POST', body: JSON.stringify(data) }),
  updateCampaign: (id: number, tenantId: number, data: Omit<CampaignInput, 'tenantId' | 'productId'> & { productId?: number }) => api<Campaign>(`/api/campaigns/${id}${query({ tenantId })}`, { method: 'PUT', body: JSON.stringify(data) }),
  deleteCampaign: (id: number, tenantId: number) => api<void>(`/api/campaigns/${id}${query({ tenantId })}`, { method: 'DELETE' }),
  machines: (tenantId?: number) => api<Machine[]>(`/api/machines${query({ tenantId })}`),
  locations: (tenantId: number) => api<Location[]>(`/api/locations${query({ tenantId })}`),
  createLocation: (data: { locationId: string; tenantId: string; name: string; address: string | null }) => api<Location>('/api/locations', { method: 'POST', body: JSON.stringify(data) }),
  createMachine: (data: Required<MachineInput>) => api<Machine>('/api/machines', { method: 'POST', body: JSON.stringify(data) }),
  updateMachine: (id: number, data: MachineInput) => api<Machine>(`/api/machines/${id}`, { method: 'PUT', body: JSON.stringify(data) }),
  controlMachine: (id: number, action: 'ENABLE' | 'DISABLE' | 'ENTER_MAINTENANCE') => api<Machine>(`/api/machines/${id}/control`, { method: 'PATCH', body: JSON.stringify({ action }) }),
  setMachineOperationalStatus: (id: number, status: Machine['operationalStatus']) => api<Machine>(`/api/machines/${id}/operational-status`, { method: 'PATCH', body: JSON.stringify({ status }) }),
  slots: (machineId: number) => api<Slot[]>(`/api/machines/${machineId}/slots`),
  createSlot: (machineId: number, data: Required<SlotInput>) => api<Slot>(`/api/machines/${machineId}/slots`, { method: 'POST', body: JSON.stringify(data) }),
  updateSlot: (machineId: number, id: number, data: SlotInput) => api<Slot>(`/api/machines/${machineId}/slots/${id}`, { method: 'PUT', body: JSON.stringify(data) }),
  setSlotEnabled: (machineId: number, id: number, enabled: boolean) => api<Slot>(`/api/machines/${machineId}/slots/${id}/enabled`, { method: 'PATCH', body: JSON.stringify({ enabled }) }),
  alerts: (tenantId: number) => api<Alert[]>(`/api/alerts${query({ tenantId })}`),
  alertAction: (tenantId: number, id: number, action: 'acknowledge' | 'resolve' | 'reopen', notes = '') => api<Alert>(`/api/alerts/${id}/${action}${query({ tenantId })}`, { method: 'POST', body: JSON.stringify({ notes }) }),
  assignAlert: (tenantId: number, id: number, assigneeId: string, notes = '') => api<Alert>(`/api/alerts/${id}/assign${query({ tenantId })}`, { method: 'POST', body: JSON.stringify({ assigneeId, notes }) }),
  batches: (tenantId: number) => api<InventoryBatch[]>(`/api/inventory/batches${query({ tenantId })}`),
  createBatch: (data: { tenantId: number; productId: number; batchCode: string; receivedQuantity: number; receivedAt: string; expiryDate: string | null }) => api<InventoryBatch>('/api/inventory/batches', { method: 'POST', body: JSON.stringify(data) }),
  disposeBatch: (id: number, data: { tenantId: number; actorId: number; reason: string }) => api<InventoryBatch>(`/api/inventory/batches/${id}/dispose`, { method: 'POST', body: JSON.stringify(data) }),
  bottles: (tenantId: number) => api<Bottle[]>(`/api/inventory/bottles${query({ tenantId })}`),
  createBottle: (data: { tenantId: number; productId: number; batchId: number; bottleCode: string; initialQuantity: number }) => api<Bottle>('/api/inventory/bottles', { method: 'POST', body: JSON.stringify(data) }),
  disposeBottle: (id: number, data: { tenantId: number; actorId: number; reason: string; targetStatus?: 'DAMAGED' | 'EXPIRED' }) => api<Bottle>(`/api/inventory/bottles/${id}/dispose`, { method: 'POST', body: JSON.stringify(data) }),
  adjustInventory: (data: { tenantId: number; bottleId: number; newQuantity: number; actorId: number; reason: string }) => api<JsonRecord>('/api/inventory/adjustments', { method: 'POST', body: JSON.stringify(data) }),
  refillBottle: (data: { tenantId: number; bottleId: number; refillQuantity: number; actorId: number; reason: string }) => api<JsonRecord>('/api/inventory/refills', { method: 'POST', body: JSON.stringify(data) }),
  installations: (tenantId: number, machineId?: number) => api<BottleInstallation[]>(`/api/inventory/installations${query({ tenantId, machineId })}`),
  installBottle: (data: { tenantId: number; bottleId: number; machineId: number; slotId: number; actorId: number; measuredQuantityBefore: number }) => api<BottleInstallation>('/api/inventory/installations/install', { method: 'POST', body: JSON.stringify(data) }),
  removeBottle: (data: { tenantId: number; bottleId: number; actorId: number; reason: string; measuredQuantityAfter: number }) => api<BottleInstallation>('/api/inventory/installations/remove', { method: 'POST', body: JSON.stringify(data) }),
  replaceBottle: (data: { tenantId: number; oldBottleId: number; newBottleId: number; actorId: number; reason: string; oldBottleMeasuredQuantityAfter: number; newBottleMeasuredQuantityBefore: number }) => api<BottleInstallation>('/api/inventory/installations/replace', { method: 'POST', body: JSON.stringify(data) }),
  updateSprayCalibration: (data: { tenantId: number; bottleId: number; consumptionPerSpray: number }) => api<JsonRecord>('/api/inventory/estimations/calibration', { method: 'PUT', body: JSON.stringify(data) }),
  movements: (tenantId: number) => api<JsonRecord[]>(`/api/inventory/movements${query({ tenantId })}`),
  maintenance: (tenantId: number) => api<MaintenanceTicket[]>(`/api/maintenance/tickets${query({ tenantId })}`),
  createMaintenance: (data: { tenantId: number; machineId: number; locationId: number | null; slotId: number | null; bottleId: number | null; title: string; description: string; category: string; severity: string; priority: string; reportedByActorId: number; dueAt: string | null; critical: boolean }) => api<MaintenanceTicket>('/api/maintenance/tickets', { method: 'POST', body: JSON.stringify(data) }),
  updateMaintenance: (id: number, tenantId: number, data: { title: string; description: string; category: string; severity: string; priority: string; dueAt: string | null }) => api<MaintenanceTicket>(`/api/maintenance/tickets/${id}${query({ tenantId })}`, { method: 'PUT', body: JSON.stringify(data) }),
  approveMaintenance: (id: number, tenantId: number, approvedByActorId: number, note = '') => api<MaintenanceTicket>(`/api/maintenance/tickets/${id}/approve`, { method: 'POST', body: JSON.stringify({ tenantId, approvedByActorId, note }) }),
  reportMaintenanceComplete: (id: number, tenantId: number, completedByActorId: number, note: string) => api<MaintenanceTicket>(`/api/maintenance/tickets/${id}/report-complete`, { method: 'POST', body: JSON.stringify({ tenantId, completedByActorId, note }) }),
  closeMaintenance: (id: number, tenantId: number, closedByActorId: number, closeNote: string, quickComplete = false) => api<MaintenanceTicket>(`/api/maintenance/tickets/${id}/close`, { method: 'POST', body: JSON.stringify({ tenantId, closedByActorId, closeNote, quickComplete }) }),
  reopenMaintenance: (id: number, tenantId: number, reopenedByActorId: number, reason: string) => api<MaintenanceTicket>(`/api/maintenance/tickets/${id}/reopen`, { method: 'POST', body: JSON.stringify({ tenantId, reopenedByActorId, reason }) }),
  maintenanceHistory: (id: number, tenantId: number) => api<MaintenanceHistory>(`/api/maintenance/tickets/${id}/history${query({ tenantId })}`),
  assignMaintenance: (id: number, tenantId: number, technicianActorId: number, assignedByActorId: number) => api<JsonRecord>(`/api/maintenance/tickets/${id}/assignment`, { method: 'POST', body: JSON.stringify({ tenantId, technicianActorId, assignedByActorId }) }),
  acknowledgeMaintenance: (id: number, tenantId: number, technicianActorId: number) => api<JsonRecord>(`/api/maintenance/tickets/${id}/assignment/acknowledge`, { method: 'POST', body: JSON.stringify({ tenantId, technicianActorId }) }),
  createChecklistItem: (id: number, tenantId: number, itemName: string, description: string, required: boolean) => api<JsonRecord>(`/api/maintenance/tickets/${id}/checklist`, { method: 'POST', body: JSON.stringify({ tenantId, itemName, description, required }) }),
  completeChecklistItem: (ticketId: number, itemId: number, tenantId: number, completedByActorId: number, resultNote: string) => api<JsonRecord>(`/api/maintenance/tickets/${ticketId}/checklist/${itemId}/complete`, { method: 'POST', body: JSON.stringify({ tenantId, completedByActorId, resultNote }) }),
  createRepairLog: (id: number, data: { tenantId: number; diagnosedByActorId: number; diagnosticResult: string; correctiveAction: string; replacedPart: string | null; cost: number | null; repairResult: string; note: string | null; evidenceUrl: string | null }) => api<JsonRecord>(`/api/maintenance/tickets/${id}/repair-logs`, { method: 'POST', body: JSON.stringify(data) }),
  requestPostMaintenanceTest: (id: number, tenantId: number, requestedByActorId: number) => api<JsonRecord>(`/api/maintenance/tickets/${id}/post-tests`, { method: 'POST', body: JSON.stringify({ tenantId, requestedByActorId }) }),
  recordPostMaintenanceTestResult: (data: { tenantId: number; externalTestId: string; status: 'PASSED' | 'FAILED'; resultMessage?: string }) => api<JsonRecord>('/api/maintenance/post-tests/results', { method: 'POST', body: JSON.stringify(data) }),
  orders: () => api<Order[]>('/api/v1/orders'),
  payments: () => api<Payment[]>('/api/v1/payments'),
  reviews: () => api<PaymentReview[]>('/api/v1/payments/reviews'),
  resolveReview: (reference: string) => api<PaymentReview>(`/api/v1/payments/reviews/${encodeURIComponent(reference)}/resolve`, { method: 'POST' }),
  transactions: (filters: TransactionQueryParams = {}) =>
    api<PageResponse<Transaction>>(`/api/reporting/transactions${query({ ...filters, size: filters.size ?? 100, direction: 'desc' })}`),
  revenueBreakdown: (startDate: string, endDate: string, tenantId?: number, machineIds?: number[], locationId?: string) =>
    api<RevenueBreakdown>(`/api/reporting/revenue/breakdown${query({ startDate, endDate, tenantId, machineIds, locationId })}`),
  exportTransactions: (filters: TransactionQueryParams = {}, format: ReportExportFormat = 'xlsx') =>
    download(`/api/reporting/export/transactions${query({ ...filters, format })}`, `transactions.${format}`, exportAcceptHeader(format)),
  exportRevenue: (startDate: string, endDate: string, tenantId?: number, format: ReportExportFormat = 'xlsx', machineIds?: number[], locationId?: string) =>
    download(`/api/reporting/export/revenue${query({ startDate, endDate, tenantId, machineIds, locationId, format })}`, `revenue-report.${format}`, exportAcceptHeader(format)),
  exportOperations: (filters: OperationalReportParams, format: ReportExportFormat = 'xlsx') =>
    download(`/api/reporting/export/operations${query({ ...filters, format })}`, `operations-report.${format}`, exportAcceptHeader(format)),
  dashboard: (tenantId?: number, period = 'month') =>
    api<Dashboard>(`/api/reporting/dashboard${query({ tenantId, period })}`),
  operationalReport: (filters: OperationalReportParams) =>
    api<OperationalReport>(`/api/reporting/operations${query(filters)}`),
  audit: (tenantId?: number) => api<JsonRecord[]>(`/api/audit/recent${query({ tenantId })}`),
  notifications: (tenantId?: number, page = 0, size = 20) => api<NotificationPage>(`/api/notifications${query({ tenantId, page, size, sortDirection: 'DESC' })}`),
  createNotification: (data: { tenantId: string; title: string; content: string; notificationType: string; priority: string; source: string; sourceEventId: string; recipientIds: string[] }) => api<NotificationItem>('/api/notifications', { method: 'POST', body: JSON.stringify(data) }),
  unreadNotifications: (tenantId?: number) => api<{ unreadCount: number }>(`/api/notifications/unread-count${query({ tenantId })}`),
  markNotificationRead: (id: number, tenantId?: number) => api<NotificationItem>(`/api/notifications/${id}/read${query({ tenantId })}`, { method: 'PATCH' }),
  markNotificationsRead: (notificationIds: number[], tenantId?: number) => api<{ updatedCount: number }>(`/api/notifications/read${query({ tenantId })}`, { method: 'PATCH', body: JSON.stringify({ notificationIds }) }),
  registerNotificationDevice: (data: { tenantId?: string; deviceId: string; firebaseToken: string; platform: 'WEB' }) => api<DeviceRegistration>('/api/notification-device-tokens', { method: 'POST', body: JSON.stringify(data) }),
  notificationDevice: (deviceId: string, tenantId?: number) => api<DeviceRegistration>(`/api/notification-device-tokens/${encodeURIComponent(deviceId)}${query({ tenantId })}`),
  revokeNotificationDevice: (deviceId: string, tenantId?: number) => api<DeviceRegistration>(`/api/notification-device-tokens/${encodeURIComponent(deviceId)}${query({ tenantId })}`, { method: 'DELETE' }),
}
