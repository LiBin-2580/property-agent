import { createPinia, setActivePinia } from 'pinia'
import { describe, expect, it } from 'vitest'
import { useAuthStore } from '@/stores/auth'

describe('auth store（登录态骨架 smoke）', () => {
  it('初始 user 为 null，setUser 写入后清空可复原', () => {
    setActivePinia(createPinia())
    const auth = useAuthStore()

    expect(auth.user).toBeNull()

    auth.setUser({ account: 'admin@test.local', roles: ['ROLE-001'] })
    expect(auth.user).toEqual({ account: 'admin@test.local', roles: ['ROLE-001'] })

    auth.setUser(null)
    expect(auth.user).toBeNull()
  })
})
