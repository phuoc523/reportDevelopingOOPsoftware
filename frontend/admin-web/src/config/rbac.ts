import type { Account, Permission, Principal, Role } from '../api/types'

export const roles: Role[] = [
  'PLATFORM_SUPER_ADMIN', 'BRAND_ADMIN', 'OPERATIONS_MANAGER',
  'TECHNICIAN', 'INVENTORY_STAFF', 'CUSTOMER',
]

export const brandAssignableRoles: Role[] = [
  'OPERATIONS_MANAGER', 'TECHNICIAN', 'INVENTORY_STAFF',
]

export const permissions: Permission[] = [
  'TENANT_MANAGE', 'PLATFORM_CONFIG_MANAGE', 'PLATFORM_ROLE_MANAGE',
  'PLATFORM_AUDIT_READ', 'PLATFORM_REPORT_READ', 'DEVICE_ACCESS_REVOKE',
  'BRAND_PROFILE_READ', 'BRAND_PROFILE_EDIT', 'BRAND_USER_MANAGE', 'BRAND_ROLE_MANAGE',
  'CATALOG_READ', 'CATALOG_MANAGE', 'CAMPAIGN_MANAGE',
  'LOCATION_READ', 'LOCATION_MANAGE', 'MACHINE_READ', 'MACHINE_CONTROL', 'MACHINE_MAINTENANCE_CONTROL', 'MACHINE_CONFIGURE',
  'ORDER_READ', 'ORDER_REVIEW', 'REFUND_REQUEST', 'REFUND_APPROVE',
  'INVENTORY_READ', 'INVENTORY_MANAGE', 'INVENTORY_ADJUST',
  'MAINTENANCE_READ', 'MAINTENANCE_MANAGE', 'DIAGNOSTIC_SPRAY',
  'ALERT_READ', 'ALERT_MANAGE', 'REPORT_READ', 'REPORT_EXPORT', 'AUDIT_READ',
  'NOTIFICATION_READ', 'NOTIFICATION_CONFIGURE', 'KIOSK_BROWSE', 'KIOSK_ORDER',
]

const platformOnly = new Set<Permission>([
  'TENANT_MANAGE', 'PLATFORM_CONFIG_MANAGE', 'PLATFORM_ROLE_MANAGE',
  'PLATFORM_AUDIT_READ', 'PLATFORM_REPORT_READ', 'DEVICE_ACCESS_REVOKE',
])
const highRisk = new Set<Permission>([
  'REFUND_APPROVE', 'INVENTORY_ADJUST', 'DIAGNOSTIC_SPRAY',
  'DEVICE_ACCESS_REVOKE',
])

export const brandDelegablePermissions = permissions.filter((permission) =>
  highRisk.has(permission) && !platformOnly.has(permission),
)

export const delegablePermissionsForRoles = (assignedRoles: Role[]) => brandDelegablePermissions.filter((permission) =>
  (permission === 'REFUND_APPROVE' && assignedRoles.includes('OPERATIONS_MANAGER'))
  || (permission === 'INVENTORY_ADJUST' && assignedRoles.includes('INVENTORY_STAFF'))
  || (permission === 'DIAGNOSTIC_SPRAY' && assignedRoles.includes('TECHNICIAN')),
)

export const permissionLabel: Partial<Record<Permission, string>> = {
  REFUND_APPROVE: 'Phê duyệt hoàn tiền',
  INVENTORY_ADJUST: 'Điều chỉnh tồn kho có lý do',
  DIAGNOSTIC_SPRAY: 'Xịt chẩn đoán kỹ thuật',
}

export const roleLabel: Record<Role, string> = {
  PLATFORM_SUPER_ADMIN: 'Quản trị nền tảng', BRAND_ADMIN: 'Quản trị thương hiệu',
  OPERATIONS_MANAGER: 'Quản lý vận hành', TECHNICIAN: 'Kỹ thuật viên',
  INVENTORY_STAFF: 'Nhân viên tồn kho', CUSTOMER: 'Khách hàng',
  ADMIN: 'Quản trị viên cũ', STAFF: 'Nhân viên cũ',
}

/** Khớp với AccountAdminService.target: quản trị thương hiệu chỉ sửa nhân sự thuộc thương hiệu mình. */
export function canManageAccount(principal: Principal, account: Account): boolean {
  if (!account || !Array.isArray(account.roles)) return false
  if (account.id === principal.id) return false
  if (principal.roles.includes('PLATFORM_SUPER_ADMIN')) return true
  return principal.grants.includes('BRAND_USER_MANAGE')
    && principal.tenantId !== null
    && account.tenantId === principal.tenantId
    && account.roles.length > 0
    && account.roles.every((role) => brandAssignableRoles.includes(role))
}
