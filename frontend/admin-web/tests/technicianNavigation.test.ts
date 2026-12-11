import assert from 'node:assert/strict'
import { describe, it } from 'node:test'
import {
  canAccessAlertsNavigation,
  canAccessBrandNotifications,
  canAccessInventoryNavigation,
  canManageAccount,
  isPendingStaffApproval,
  isPureInventoryStaff,
  isPureTechnician,
} from '../src/config/rbac.ts'

describe('Technician inventory navigation access', () => {
  it('hides inventory navigation for pure technician accounts even when INVENTORY_READ is granted', () => {
    const technician = {
      roles: ['TECHNICIAN' as const],
      grants: [
        'MACHINE_READ' as const,
        'MACHINE_MAINTENANCE_CONTROL' as const,
        'MAINTENANCE_READ' as const,
        'MAINTENANCE_MANAGE' as const,
        'ALERT_READ' as const,
        'INVENTORY_READ' as const,
        'NOTIFICATION_READ' as const,
      ],
    }

    assert.equal(isPureTechnician(technician), true)
    assert.equal(canAccessInventoryNavigation(technician), false)
  })

  it('keeps inventory navigation for inventory staff, managers, admins, and dual technician + inventory accounts', () => {
    for (const roles of [
      ['INVENTORY_STAFF' as const],
      ['OPERATIONS_MANAGER' as const],
      ['BRAND_ADMIN' as const],
      ['PLATFORM_SUPER_ADMIN' as const],
      ['TECHNICIAN' as const, 'INVENTORY_STAFF' as const],
      ['TECHNICIAN' as const, 'OPERATIONS_MANAGER' as const],
    ]) {
      const principal = { roles, grants: ['INVENTORY_READ' as const] }
      assert.equal(isPureTechnician(principal), false)
      assert.equal(canAccessInventoryNavigation(principal), true)
    }
  })

  it('denies inventory navigation when INVENTORY_READ grant is missing', () => {
    assert.equal(canAccessInventoryNavigation({ roles: ['INVENTORY_STAFF'], grants: ['MACHINE_READ'] }), false)
  })
})

describe('Pending staff approval detection', () => {
  it('returns true for a staff account that submitted a tenant role request and has no grants yet', () => {
    assert.equal(isPendingStaffApproval({ roles: ['TECHNICIAN'], grants: [], tenantId: 2 }), true)
  })

  it('returns false before role request is submitted, after approval grants exist, or for platform super admin', () => {
    assert.equal(isPendingStaffApproval(null), false)
    assert.equal(isPendingStaffApproval({ roles: [], grants: [], tenantId: null }), false)
    assert.equal(isPendingStaffApproval({ roles: ['TECHNICIAN'], grants: ['MACHINE_READ'], tenantId: 2 }), false)
    assert.equal(isPendingStaffApproval({ roles: ['PLATFORM_SUPER_ADMIN'], grants: [], tenantId: 2 }), false)
  })
})

describe('Inventory staff alerts navigation access', () => {
  it('hides alerts navigation for pure inventory staff even when ALERT_READ is granted', () => {
    const inventoryStaff = {
      roles: ['INVENTORY_STAFF' as const],
      grants: ['CATALOG_READ' as const, 'MACHINE_READ' as const, 'INVENTORY_READ' as const, 'INVENTORY_MANAGE' as const, 'ALERT_READ' as const, 'NOTIFICATION_READ' as const, 'REPORT_READ' as const],
    }

    assert.equal(isPureInventoryStaff(inventoryStaff), true)
    assert.equal(canAccessAlertsNavigation(inventoryStaff), false)
  })

  it('keeps alerts navigation for brand technician, manager, brand admin, and dual inventory + technician accounts', () => {
    for (const roles of [
      ['TECHNICIAN' as const],
      ['OPERATIONS_MANAGER' as const],
      ['BRAND_ADMIN' as const],
      ['INVENTORY_STAFF' as const, 'TECHNICIAN' as const],
      ['INVENTORY_STAFF' as const, 'OPERATIONS_MANAGER' as const],
    ]) {
      const principal = { roles, grants: ['ALERT_READ' as const], tenantId: 9106 }
      assert.equal(isPureInventoryStaff(principal), false)
      assert.equal(canAccessAlertsNavigation(principal), true)
    }
  })

  it('hides alerts and brand notifications for platform super admin and unassigned accounts', () => {
    assert.equal(
      canAccessAlertsNavigation({ roles: ['PLATFORM_SUPER_ADMIN'], grants: ['ALERT_READ'], tenantId: null }),
      false,
    )
    assert.equal(
      canAccessAlertsNavigation({ roles: ['OPERATIONS_MANAGER'], grants: ['ALERT_READ'], tenantId: null }),
      false,
    )
    assert.equal(
      canAccessBrandNotifications({ roles: ['PLATFORM_SUPER_ADMIN'], grants: ['NOTIFICATION_READ'], tenantId: null }),
      false,
    )
    assert.equal(
      canAccessBrandNotifications({ roles: ['OPERATIONS_MANAGER'], grants: ['NOTIFICATION_READ'], tenantId: null }),
      false,
    )
    for (const roles of [
      ['BRAND_ADMIN' as const],
      ['OPERATIONS_MANAGER' as const],
      ['TECHNICIAN' as const],
      ['INVENTORY_STAFF' as const],
    ]) {
      assert.equal(
        canAccessBrandNotifications({ roles, grants: ['NOTIFICATION_READ'], tenantId: 9106 }),
        true,
      )
    }
  })

  it('denies alerts navigation when ALERT_READ grant is missing', () => {
    assert.equal(canAccessAlertsNavigation({ roles: ['TECHNICIAN'], grants: ['MACHINE_READ'] }), false)
  })
})

describe('canManageAccount tab-switch safety', () => {
  it('returns false safely when passed a row without roles array during tab transitions', () => {
    const brandAdmin = {
      id: 1,
      username: 'brand.admin',
      tenantId: 9106,
      roles: ['BRAND_ADMIN'],
      grants: ['BRAND_USER_MANAGE' as const],
      locationIds: [],
      machineIds: [],
    }
    const staleProductRow = { id: 99, tenantId: 9106, name: 'Perfume' } as unknown as Parameters<typeof canManageAccount>[1]
    assert.equal(canManageAccount(brandAdmin, staleProductRow), false)
  })
})
