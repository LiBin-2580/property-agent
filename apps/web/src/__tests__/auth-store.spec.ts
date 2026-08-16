import { createPinia, setActivePinia } from 'pinia'
import { describe, expect, it } from 'vitest'
import { useAuthStore } from '@/stores/auth'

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
})