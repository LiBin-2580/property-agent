import { defineStore } from 'pinia'
import { ref } from 'vue'
import {
  ownerLogin,
  ownerLogout,
  ownerMe,
  type OwnerMeResponse,
} from '@property-agent/api-client'

export type OwnerAuthStatus = 'idle' | 'loading' | 'authenticated'

export interface OwnerSessionUser {
  ownerAccountId: string
  name: string
  phone: string
  units: OwnerMeResponse['units']
}

function toSessionUser(me: OwnerMeResponse): OwnerSessionUser {
  return {
    ownerAccountId: me.ownerAccountId,
    name: me.name,
    phone: me.phone,
    units: me.units ?? [],
  }
}

/**
 * 业主身份 store（P003-M2-4 子任务 D，假设 9）。
 *
 * <p>与 auth store（内部账号）共用同一 SESSION Cookie，身份互斥：
 * 登录态唯一来源是各自分区的 me 端点，前端不做跨身份隐式切换。</p>
 */
export const useOwnerAuthStore = defineStore('ownerAuth', () => {
  const user = ref<OwnerSessionUser | null>(null)
  const status = ref<OwnerAuthStatus>('idle')

  /** 拉取当前业主会话身份（/owner 分区路由守卫用；401 清空状态返回 false）。 */
  async function fetchMe(): Promise<boolean> {
    status.value = 'loading'
    try {
      const { data } = await ownerMe()
      if (!data) {
        clear()
        return false
      }
      user.value = toSessionUser(data)
      status.value = 'authenticated'
      return true
    } catch {
      clear()
      return false
    }
  }

  async function login(phone: string, password: string): Promise<void> {
    const { data } = await ownerLogin({
      body: { phone, password },
    })
    if (!data) {
      throw new Error('登录响应为空')
    }
    user.value = toSessionUser(data)
    status.value = 'authenticated'
  }

  async function logout(): Promise<void> {
    try {
      await ownerLogout()
    } finally {
      clear()
    }
  }

  function clear() {
    user.value = null
    status.value = 'idle'
  }

  return { user, status, fetchMe, login, logout, clear }
})
