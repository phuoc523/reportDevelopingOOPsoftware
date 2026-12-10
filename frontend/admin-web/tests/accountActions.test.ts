import assert from 'node:assert/strict'
import { test } from 'node:test'
import { canManageAccount } from '../src/config/rbac.ts'
import type { Account, Principal, Role } from '../src/api/types.ts'

const principal: Principal = { id: 1, username: 'brand', tenantId: 1,
  roles: ['BRAND_ADMIN'], grants: ['BRAND_USER_MANAGE'], locationIds: [], machineIds: [] }
const account = (id: number, roles: Role[], tenantId: number | null = 1): Account => ({
  id, roles, tenantId, username: 'test', email: 'test@example.org', fullName: 'Test',
  explicitGrants: [], locationIds: [], machineIds: [], active: true, locked: false,
})

test('Brand Admin can manage only eligible staff and brand kiosk accounts in own tenant, never self or privileged accounts', () => {
  for (const role of ['OPERATIONS_MANAGER','TECHNICIAN','INVENTORY_STAFF','CUSTOMER'] as const)
    assert.equal(canManageAccount(principal, account(2, [role])), true)
  for (const target of [account(1, ['BRAND_ADMIN']), account(2, ['BRAND_ADMIN']),
    account(2, ['CUSTOMER'], null), account(2, ['CUSTOMER'], 2), account(2, ['TECHNICIAN'], 2),
    account(2, ['TECHNICIAN','BRAND_ADMIN']), account(2, [])])
    assert.equal(canManageAccount(principal, target), false)
  assert.equal(canManageAccount({...principal, grants: []}, account(2, ['TECHNICIAN'])), false)
})

test('Platform Admin can manage other accounts but not self from account-list actions', () => {
  const admin: Principal = {...principal, tenantId: null, roles: ['PLATFORM_SUPER_ADMIN']}
  assert.equal(canManageAccount(admin, account(1, ['PLATFORM_SUPER_ADMIN'], null)), false)
  assert.equal(canManageAccount(admin, account(2, ['BRAND_ADMIN'], 2)), true)
  assert.equal(canManageAccount(admin, account(2, ['CUSTOMER'])), true)
})
