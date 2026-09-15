import { createPinia, setActivePinia } from 'pinia'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { internalLogout } from '@property-agent/api-client'
import { useAuthStore } from '@/stores/auth'

vi.mock('@property-agent/api-client', () => ({
  internalLogin: vi.fn(),
  internalLogout: vi.fn(),
  internalMe: vi.fn(),
}))

describe('internal logout', () => {
  beforeEach(() => {
    setActivePinia(createPinia())
    vi.clearAllMocks()
  })

  it('calls the logout endpoint and clears local session state', async () => {
    vi.mocked(internalLogout).mockResolvedValue({} as never)
    const auth = useAuthStore()

    await auth.logout()

    expect(internalLogout).toHaveBeenCalledOnce()
    expect(auth.user).toBeNull()
    expect(auth.status).toBe('idle')
  })

  it('keeps the authenticated state when the endpoint fails', async () => {
    vi.mocked(internalLogout).mockRejectedValue(new Error('network error'))
    const auth = useAuthStore()
    auth.user = {
      accountId: 'account-1',
      username: 'repairer',
      displayName: '维修人员',
      roles: ['ROLE-004'],
      tenantId: 'tenant-1',
      communityId: 'community-1',
    }
    auth.status = 'authenticated'

    await expect(auth.logout()).rejects.toThrow('network error')
    expect(auth.user?.accountId).toBe('account-1')
    expect(auth.status).toBe('authenticated')
  })
})
