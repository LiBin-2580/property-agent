import { describe, expect, it, vi } from 'vitest'

import { SessionCookieJar } from '@/api/cookieJar'
import { MiniappHttpClient, MiniappHttpError, type MiniappRequestRuntime } from '@/api/httpClient'

describe('MiniappHttpClient', () => {
  it('captures login cookies and sends cookie plus csrf on unsafe requests', async () => {
    const runtime: MiniappRequestRuntime = {
      request: vi
        .fn()
        .mockResolvedValueOnce({
          statusCode: 200,
          data: { ownerAccountId: 'owner-1' },
          header: {},
          cookies: [
            'SESSION=session-1; Path=/; HttpOnly; SameSite=Lax',
            'XSRF-TOKEN=csrf-1; Path=/; SameSite=Lax',
          ],
        })
        .mockResolvedValueOnce({ statusCode: 204, data: '', header: {}, cookies: [] }),
    }
    const jar = new SessionCookieJar()
    const client = new MiniappHttpClient('http://127.0.0.1:8080/api/v1', runtime, jar)

    await client.request('/auth/owner/login', { method: 'POST', body: { phone: 'demo', password: 'secret' }, csrf: false })
    await client.request('/auth/owner/logout', { method: 'POST' })

    expect(runtime.request).toHaveBeenNthCalledWith(2, expect.objectContaining({
      url: 'http://127.0.0.1:8080/api/v1/auth/owner/logout',
      method: 'POST',
      header: expect.objectContaining({
        Cookie: 'SESSION=session-1; XSRF-TOKEN=csrf-1',
        'X-XSRF-TOKEN': 'csrf-1',
      }),
    }))
  })

  it('does not send csrf on a safe request', async () => {
    const runtime: MiniappRequestRuntime = {
      request: vi.fn().mockResolvedValue({ statusCode: 200, data: { ok: true }, header: {}, cookies: [] }),
    }
    const jar = new SessionCookieJar()
    jar.ingest(['SESSION=session-1; Path=/', 'XSRF-TOKEN=csrf-1; Path=/'])
    const client = new MiniappHttpClient('http://127.0.0.1:8080/api/v1/', runtime, jar)

    await client.request('/auth/owner/me')

    expect(runtime.request).toHaveBeenCalledWith(expect.objectContaining({
      url: 'http://127.0.0.1:8080/api/v1/auth/owner/me',
      method: 'GET',
      header: expect.not.objectContaining({ 'X-XSRF-TOKEN': expect.anything() }),
    }))
  })

  it('throws a structured error for a problem response', async () => {
    const runtime: MiniappRequestRuntime = {
      request: vi.fn().mockResolvedValue({
        statusCode: 401,
        data: { title: 'Unauthorized', detail: '登录已失效' },
        header: {},
        cookies: [],
      }),
    }
    const client = new MiniappHttpClient('http://127.0.0.1:8080/api/v1', runtime, new SessionCookieJar())

    await expect(client.request('/auth/owner/me')).rejects.toMatchObject({
      name: 'MiniappHttpError',
      statusCode: 401,
      message: '登录已失效',
    } satisfies Partial<MiniappHttpError>)
  })
})
