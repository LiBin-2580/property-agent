import type {
  InternalLoginRequest,
  InternalLoginResponse,
  InternalMeResponse2,
  OwnerLoginRequest,
  OwnerLoginResponse,
  OwnerMeResponse2,
} from '@property-agent/api-client'

import { SessionCookieJar } from './cookieJar'
import { MiniappHttpClient } from './httpClient'
import { uniRequestRuntime } from './uniRuntime'

const DEFAULT_API_BASE_URL = 'http://127.0.0.1:8080/api/v1'
export const API_BASE_URL = import.meta.env.VITE_API_BASE_URL || DEFAULT_API_BASE_URL

export const sessionCookieJar = new SessionCookieJar()
export const httpClient = new MiniappHttpClient(
  API_BASE_URL,
  uniRequestRuntime,
  sessionCookieJar,
)

export async function loginOwner(body: OwnerLoginRequest): Promise<OwnerLoginResponse> {
  sessionCookieJar.clear()
  return httpClient.request('/auth/owner/login', { method: 'POST', body, csrf: false })
}

export function getOwnerMe(): Promise<OwnerMeResponse2> {
  return httpClient.request('/auth/owner/me')
}

export async function logoutOwner(): Promise<void> {
  try {
    await httpClient.request('/auth/owner/logout', { method: 'POST' })
  } finally {
    sessionCookieJar.clear()
  }
}

export async function loginRepairer(body: InternalLoginRequest): Promise<InternalLoginResponse> {
  sessionCookieJar.clear()
  const result = await httpClient.request<InternalLoginResponse>('/auth/internal/login', {
    method: 'POST',
    body,
    csrf: false,
  })

  if (!result.roles.includes('ROLE-004')) {
    await logoutInternal()
    throw new Error('当前账号不是维修人员账号')
  }

  return result
}

export function getInternalMe(): Promise<InternalMeResponse2> {
  return httpClient.request('/auth/internal/me')
}

export async function logoutInternal(): Promise<void> {
  try {
    await httpClient.request('/auth/internal/logout', { method: 'POST' })
  } finally {
    sessionCookieJar.clear()
  }
}
