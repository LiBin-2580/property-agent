import { describe, expect, it } from 'vitest'

import { SessionCookieJar } from '@/api/cookieJar'
import {
  MiniappHttpClient,
  MiniappHttpError,
  type MiniappRequestOptions,
  type MiniappRequestResponse,
  type MiniappRequestRuntime,
} from '@/api/httpClient'

const integrationEnabled = process.env.MINIAPP_AUTH_POC === '1'

const nodeRuntime: MiniappRequestRuntime = {
  async request<T>(options: MiniappRequestOptions): Promise<MiniappRequestResponse<T>> {
    const response = await fetch(options.url, {
      method: options.method,
      headers: options.header,
      body: options.data === undefined ? undefined : JSON.stringify(options.data),
    })
    const text = await response.text()
    const headers = response.headers as Headers & { getSetCookie?: () => string[] }
    return {
      statusCode: response.status,
      data: (text ? JSON.parse(text) : '') as T,
      header: Object.fromEntries(response.headers.entries()),
      cookies: headers.getSetCookie?.() ?? [],
    }
  },
}

function requiredEnv(name: string): string {
  const value = process.env[name]
  if (!value) throw new Error(`Missing integration environment variable: ${name}`)
  return value
}

describe.runIf(integrationEnabled)('real Session + CSRF authentication', () => {
  const baseUrl = process.env.MINIAPP_API_BASE_URL ?? 'http://127.0.0.1:8080/api/v1'

  it('completes owner login, me, csrf logout and rejects the expired session', async () => {
    const jar = new SessionCookieJar()
    const client = new MiniappHttpClient(baseUrl, nodeRuntime, jar)

    const login = await client.request<{ ownerAccountId: string; name: string }>('/auth/owner/login', {
      method: 'POST',
      body: {
        phone: requiredEnv('MINIAPP_OWNER_PHONE'),
        password: requiredEnv('MINIAPP_OWNER_PASSWORD'),
      },
      csrf: false,
    })
    expect(login.ownerAccountId).toBeTruthy()
    expect(jar.cookieHeader()).toContain('SESSION=')
    expect(jar.xsrfToken()).toBeTruthy()

    const me = await client.request<{ ownerAccountId: string }>('/auth/owner/me')
    expect(me.ownerAccountId).toBe(login.ownerAccountId)

    await client.request('/auth/owner/logout', { method: 'POST' })
    await expect(client.request('/auth/owner/me')).rejects.toMatchObject({
      statusCode: 401,
    } satisfies Partial<MiniappHttpError>)
  })

  it('completes repair login, role verification and csrf logout', async () => {
    const jar = new SessionCookieJar()
    const client = new MiniappHttpClient(baseUrl, nodeRuntime, jar)

    const login = await client.request<{ accountId: string; roles: string[] }>('/auth/internal/login', {
      method: 'POST',
      body: {
        username: requiredEnv('MINIAPP_REPAIR_USERNAME'),
        password: requiredEnv('MINIAPP_REPAIR_PASSWORD'),
      },
      csrf: false,
    })
    expect(login.roles).toContain('ROLE-004')
    expect(jar.xsrfToken()).toBeTruthy()

    const me = await client.request<{ accountId: string; roles: string[] }>('/auth/internal/me')
    expect(me.accountId).toBe(login.accountId)
    expect(me.roles).toContain('ROLE-004')

    await client.request('/auth/internal/logout', { method: 'POST' })
  })

  it('lists a page and opens a work order visible to the repair principal', async () => {
    const jar = new SessionCookieJar()
    const client = new MiniappHttpClient(baseUrl, nodeRuntime, jar)
    const login = await client.request<{ roles: string[] }>('/auth/internal/login', {
      method: 'POST',
      body: {
        username: requiredEnv('MINIAPP_REPAIR_USERNAME'),
        password: requiredEnv('MINIAPP_REPAIR_PASSWORD'),
      },
      csrf: false,
    })
    expect(login.roles).toContain('ROLE-004')

    const page = await client.request<{
      total: number
      items: Array<{ id: string; status: string }>
    }>('/repair/work-orders?offset=0&limit=100')
    expect(page.total).toBeGreaterThanOrEqual(page.items.length)
    expect(page.items.length).toBeGreaterThan(0)
    expect(page.items.length).toBeLessThanOrEqual(100)
    try {
      const detail = await client.request<{ id: string; status: string; timeline?: unknown[] }>(
        `/repair/work-orders/${encodeURIComponent(page.items[0].id)}`,
      )
      expect(detail.id).toBe(page.items[0].id)
      expect(detail.status).toBe(page.items[0].status)
      expect(Array.isArray(detail.timeline)).toBe(true)
    } finally {
      await client.request('/auth/internal/logout', { method: 'POST' })
    }
  })
})
