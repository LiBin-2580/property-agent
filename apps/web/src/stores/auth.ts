import { defineStore } from 'pinia'
import { ref } from 'vue'
import {
  internalLogin,
  internalLogout,
  internalMe,
  type InternalMeResponse,
} from '@property-agent/api-client'

export type AuthStatus = 'idle' | 'loading' | 'authenticated'

export interface SessionUser {
  accountId: string
  username: string
  displayName: string
  roles: string[]
  tenantId: string
  communityId: string
  communityName?: string
}

function toSessionUser(me: InternalMeResponse): SessionUser {
  return {
    accountId: me.accountId,
    username: me.username,
    displayName: me.displayName,
    roles: me.roles,
    tenantId: me.tenantId,
    communityId: me.communityId,
    communityName: me.communityName,
  }
}

export const useAuthStore = defineStore('auth', () => {
  const user = ref<SessionUser | null>(null)
  const status = ref<AuthStatus>('idle')
  let identityVersion = 0

  /** 拉取当前会话身份（路由守卫用；401 清空状态返回 false）。 */
  async function fetchMe(): Promise<boolean> {
    const version = identityVersion
    status.value = 'loading'
    try {
      const { data } = await internalMe({ cache: 'no-store' })
      if (version !== identityVersion) return Boolean(user.value)
      if (!data) {
        clear()
        return false
      }
      user.value = toSessionUser(data)
      status.value = 'authenticated'
      return true
    } catch {
      if (version !== identityVersion) return Boolean(user.value)
      clear()
      return false
    }
  }

  async function login(username: string, password: string): Promise<void> {
    const { data } = await internalLogin({
      body: { username, password },
    })
    if (!data) {
      throw new Error('登录响应为空')
    }
    identityVersion++
    user.value = toSessionUser(data)
    status.value = 'authenticated'
  }

  async function logout(): Promise<void> {
    await internalLogout()
    clear()
  }

  function clear() {
    identityVersion++
    user.value = null
    status.value = 'idle'
  }

  function hasAnyRole(roles: string[]): boolean {
    const current = user.value
    if (!current) return false
    return roles.some((role) => current.roles.includes(role))
  }

  return { user, status, fetchMe, login, logout, clear, hasAnyRole }
})
