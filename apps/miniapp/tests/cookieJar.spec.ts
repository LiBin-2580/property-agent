import { describe, expect, it } from 'vitest'

import { SessionCookieJar } from '@/api/cookieJar'

describe('SessionCookieJar', () => {
  it('keeps only the session and csrf cookies from response cookies', () => {
    const jar = new SessionCookieJar()

    jar.ingest([
      'SESSION=session-1; Path=/; HttpOnly; SameSite=Lax',
      'XSRF-TOKEN=csrf-1; Path=/; SameSite=Lax',
      'unrelated=value; Path=/',
    ])

    expect(jar.cookieHeader()).toBe('SESSION=session-1; XSRF-TOKEN=csrf-1')
    expect(jar.xsrfToken()).toBe('csrf-1')
  })

  it('replaces rotated cookies and removes expired cookies', () => {
    const jar = new SessionCookieJar()
    jar.ingest(['SESSION=session-1; Path=/', 'XSRF-TOKEN=csrf-1; Path=/'])

    jar.ingest(['SESSION=session-2; Path=/', 'XSRF-TOKEN=; Max-Age=0; Path=/'])

    expect(jar.cookieHeader()).toBe('SESSION=session-2')
    expect(jar.xsrfToken()).toBeNull()
  })

  it('clears all authentication cookies without exposing their values', () => {
    const jar = new SessionCookieJar()
    jar.ingest(['SESSION=session-1; Path=/', 'XSRF-TOKEN=csrf-1; Path=/'])

    jar.clear()

    expect(jar.cookieHeader()).toBeNull()
    expect(jar.xsrfToken()).toBeNull()
  })
})
