import { createPinia, setActivePinia } from 'pinia'
import { describe, expect, it, vi } from 'vitest'
import { internalLogout, internalMe } from '@property-agent/api-client'
import { useAuthStore } from '@/stores/auth'

vi.mock('@property-agent/api-client', () => ({
  internalLogin: vi.fn(),
  internalLogout: vi.fn(),
  internalMe: vi.fn(),
}))

describe('auth store（登录态骨架 smoke）', () => {
  it('初始 user 为 null、status 为 idle', () => {
    setActivePinia(createPinia())
    const auth = useAuthStore()

    expect(auth.user).toBeNull()
    expect(auth.status).toBe('idle')
  })

  it('clear 后恢复初始状态', () => {
    setActivePinia(createPinia())
    const auth = useAuthStore()

    auth.clear()
    expect(auth.user).toBeNull()
    expect(auth.status).toBe('idle')
  })

  it('hasAnyRole 在未登录时恒为 false', () => {
    setActivePinia(createPinia())
    const auth = useAuthStore()

    expect(auth.hasAnyRole(['ROLE-001'])).toBe(false)
  })

  it('退出登录后忽略之前发出的身份查询回包', async () => {
    setActivePinia(createPinia())
    const auth = useAuthStore()
    type MeSuccess = Awaited<ReturnType<typeof internalMe<true>>>
    let releaseResponse: () => void = () => {}
    vi.mocked(internalMe).mockImplementationOnce(() => new Promise<MeSuccess>(resolve => {
      releaseResponse = () => resolve({
        data: {
          accountId: 'staff-one', username: 'staff', displayName: '员工',
          roles: ['ROLE-003'], tenantId: 'tenant-one', communityId: 'community-one',
        },
        request: new Request('https://test.invalid/auth/internal/me'),
        response: new Response(),
      })
    }))

    const refresh = auth.fetchMe()
    await auth.logout()
    expect(internalLogout).toHaveBeenCalledOnce()
    releaseResponse()
    expect(await refresh).toBe(false)
    expect(auth.user).toBeNull()
    expect(auth.status).toBe('idle')
  })
})
