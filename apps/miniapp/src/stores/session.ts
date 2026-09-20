import { computed, ref } from 'vue'
import type {
  InternalMeResponse,
  OwnerMeResponse,
} from '@property-agent/api-client'

import {
  getInternalMe,
  getOwnerMe,
  loginOwner,
  loginRepairer,
  logoutInternal,
  logoutOwner,
} from '@/api/authApi'
import type { MiniappIdentity } from '@/shared/navigation'
import { getHomeRoute, isRepairRole } from '@/shared/navigation'

type SessionStatus = 'idle' | 'loading' | 'authenticated'

const identity = ref<MiniappIdentity | null>(null)
const owner = ref<OwnerMeResponse | null>(null)
const repairer = ref<InternalMeResponse | null>(null)
const status = ref<SessionStatus>('idle')

function clear(): void {
  identity.value = null
  owner.value = null
  repairer.value = null
  status.value = 'idle'
}

function setOwner(value: OwnerMeResponse): void {
  identity.value = 'owner'
  owner.value = value
  repairer.value = null
  status.value = 'authenticated'
}

function setRepairer(value: InternalMeResponse): void {
  identity.value = 'repair'
  repairer.value = value
  owner.value = null
  status.value = 'authenticated'
}

async function loginAsOwner(phone: string, password: string): Promise<void> {
  status.value = 'loading'
  try {
    setOwner(await loginOwner({ phone, password }))
  } catch (error) {
    clear()
    throw error
  }
}

async function loginAsRepairer(username: string, password: string): Promise<void> {
  status.value = 'loading'
  try {
    setRepairer(await loginRepairer({ username, password }))
  } catch (error) {
    clear()
    throw error
  }
}

async function ensureOwner(): Promise<boolean> {
  if (identity.value === 'owner' && owner.value) return true
  status.value = 'loading'
  try {
    setOwner(await getOwnerMe())
    return true
  } catch {
    clear()
    uni.reLaunch({ url: '/pages/login/index' })
    return false
  }
}

async function ensureRepairer(): Promise<boolean> {
  if (identity.value === 'repair' && repairer.value && isRepairRole(repairer.value.roles)) return true
  status.value = 'loading'
  try {
    const me = await getInternalMe()
    if (!isRepairRole(me.roles)) throw new Error('当前账号不是维修人员')
    setRepairer(me)
    return true
  } catch {
    clear()
    uni.reLaunch({ url: '/pages/login/index' })
    return false
  }
}

async function logout(): Promise<void> {
  try {
    if (identity.value === 'owner') await logoutOwner()
    else if (identity.value === 'repair') await logoutInternal()
  } finally {
    clear()
    uni.reLaunch({ url: '/pages/login/index' })
  }
}

export function useSession() {
  return {
    identity: computed(() => identity.value),
    owner: computed(() => owner.value),
    repairer: computed(() => repairer.value),
    status: computed(() => status.value),
    loginAsOwner,
    loginAsRepairer,
    ensureOwner,
    ensureRepairer,
    logout,
    homeRoute: computed(() => identity.value ? getHomeRoute(identity.value) : '/pages/login/index'),
  }
}
