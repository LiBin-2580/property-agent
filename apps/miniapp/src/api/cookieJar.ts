const ALLOWED_COOKIE_NAMES = ['SESSION', 'XSRF-TOKEN'] as const

type AllowedCookieName = (typeof ALLOWED_COOKIE_NAMES)[number]

function isAllowedCookieName(name: string): name is AllowedCookieName {
  return ALLOWED_COOKIE_NAMES.includes(name as AllowedCookieName)
}

/**
 * 微信小程序不会像浏览器一样自动维护 Cookie。
 *
 * P012 本地演示只在当前 JS 进程内保留服务端 Session 与 CSRF Cookie；
 * 不落盘、不记录日志，也不接受其他 Cookie，应用重启后要求重新登录。
 */
export class SessionCookieJar {
  private readonly cookies = new Map<AllowedCookieName, string>()

  ingest(setCookies: readonly string[]): void {
    for (const setCookie of setCookies) {
      const pair = setCookie.split(';', 1)[0]?.trim()
      if (!pair) continue

      const separator = pair.indexOf('=')
      if (separator < 1) continue

      const name = pair.slice(0, separator).trim()
      if (!isAllowedCookieName(name)) continue

      const value = pair.slice(separator + 1).trim()
      const expired = value.length === 0 || /(?:^|;)\s*Max-Age=0(?:;|$)/i.test(setCookie)
      if (expired) {
        this.cookies.delete(name)
      } else {
        this.cookies.set(name, value)
      }
    }
  }

  cookieHeader(): string | null {
    const values = ALLOWED_COOKIE_NAMES
      .map((name) => {
        const value = this.cookies.get(name)
        return value ? `${name}=${value}` : null
      })
      .filter((value): value is string => value !== null)

    return values.length > 0 ? values.join('; ') : null
  }

  xsrfToken(): string | null {
    return this.cookies.get('XSRF-TOKEN') ?? null
  }

  clear(): void {
    this.cookies.clear()
  }
}
