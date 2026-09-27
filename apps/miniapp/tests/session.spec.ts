import { beforeEach, describe, expect, it, vi } from 'vitest'

import type { InternalMeResponse, OwnerMeResponse } from '@property-agent/api-client'

const authMocks = vi.hoisted(() => ({
  getInternalMe: vi.fn(),
  getOwnerMe: vi.fn(),
  loginOwner: vi.fn(),
  loginRepairer: vi.fn(),
  logoutInternal: vi.fn(),
  logoutOwner: vi.fn(),
}))

vi.mock('@/api/authApi', () => authMocks)

import { useSession } from '@/stores/session'

const owner: OwnerMeResponse = {
  ownerAccountId: 'owner-1',
  name: '张三',
  phone: '13900001111',
  units: [{ unitId: 'unit-1', unitName: '101', isPrimaryPayer: true }],
}

const repairer: InternalMeResponse = {
  accountId: 'repair-1',
  username: 'demo-repair',
  displayName: '演示维修',
  roles: ['ROLE-004'],
  tenantId: 'tenant-1',
  communityId: 'community-1',
}

describe('miniapp session guards', () => {
  const reLaunch = vi.fn()

  beforeEach(() => {
    vi.clearAllMocks()
    vi.stubGlobal('uni', { reLaunch })
  })

  it('revalidates the server session instead of trusting stale in-memory identity', async () => {
    authMocks.loginOwner.mockResolvedValue(owner)
    authMocks.getOwnerMe.mockRejectedValue(new Error('登录已失效'))
    const session = useSession()

    await session.loginAsOwner(owner.phone, 'Owner@2026')

    await expect(session.ensureOwner()).resolves.toBe(false)
    expect(authMocks.getOwnerMe).toHaveBeenCalledOnce()
    expect(session.identity.value).toBeNull()
    expect(reLaunch).toHaveBeenCalledWith({ url: '/pages/login/index' })
  })

  it('also revalidates a repair session before allowing page access', async () => {
    authMocks.loginRepairer.mockResolvedValue(repairer)
    authMocks.getInternalMe.mockRejectedValue(new Error('登录已失效'))
    const session = useSession()

    await session.loginAsRepairer(repairer.username, 'Demo@2026')

    await expect(session.ensureRepairer()).resolves.toBe(false)
    expect(authMocks.getInternalMe).toHaveBeenCalledOnce()
    expect(session.identity.value).toBeNull()
    expect(reLaunch).toHaveBeenCalledWith({ url: '/pages/login/index' })
  })
})
