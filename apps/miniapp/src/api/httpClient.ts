import type { ProblemDetails } from '@property-agent/api-client'

import type { SessionCookieJar } from './cookieJar'

export type MiniappHttpMethod = 'GET' | 'HEAD' | 'OPTIONS' | 'POST' | 'PUT' | 'DELETE'

export interface MiniappRequestOptions {
  url: string
  method: MiniappHttpMethod
  data?: unknown
  header: Record<string, string>
  timeout: number
}

export interface MiniappRequestResponse<T = unknown> {
  statusCode: number
  data: T
  header: Record<string, unknown>
  cookies?: string[]
}

export interface MiniappRequestRuntime {
  request<T = unknown>(options: MiniappRequestOptions): Promise<MiniappRequestResponse<T>>
}

export interface HttpRequestOptions {
  method?: MiniappHttpMethod
  body?: unknown
  headers?: Record<string, string>
  /** 登录端点已由服务端明确豁免 CSRF，其他非安全请求不得关闭。 */
  csrf?: boolean
}

const SAFE_METHODS = new Set<MiniappHttpMethod>(['GET', 'HEAD', 'OPTIONS'])
const KNOWN_COOKIE_PATTERN = /(?:^|,\s*)(SESSION|XSRF-TOKEN)=[^;]*(?:;[^,]*)?/gi

function normalizeBaseUrl(value: string): string {
  return value.replace(/\/+$/, '')
}

function normalizePath(value: string): string {
  return value.startsWith('/') ? value : `/${value}`
}

function responseCookies(response: MiniappRequestResponse): string[] {
  if (response.cookies && response.cookies.length > 0) return response.cookies

  const headerEntry = Object.entries(response.header).find(([name]) => name.toLowerCase() === 'set-cookie')
  if (!headerEntry) return []

  const raw = headerEntry[1]
  if (Array.isArray(raw)) return raw.filter((value): value is string => typeof value === 'string')
  if (typeof raw !== 'string') return []

  return Array.from(raw.matchAll(KNOWN_COOKIE_PATTERN), (match) => match[0].replace(/^,\s*/, ''))
}

function problemMessage(data: unknown, statusCode: number): string {
  if (data && typeof data === 'object') {
    const problem = data as Partial<ProblemDetails>
    if (typeof problem.detail === 'string' && problem.detail.trim()) return problem.detail
    if (typeof problem.title === 'string' && problem.title.trim()) return problem.title
  }
  return `请求失败（${statusCode}）`
}

export class MiniappHttpError extends Error {
  readonly statusCode: number
  readonly problem: unknown

  constructor(statusCode: number, problem: unknown) {
    super(problemMessage(problem, statusCode))
    this.name = 'MiniappHttpError'
    this.statusCode = statusCode
    this.problem = problem
  }
}

export class MiniappHttpClient {
  private readonly baseUrl: string

  constructor(
    baseUrl: string,
    private readonly runtime: MiniappRequestRuntime,
    private readonly cookieJar: SessionCookieJar,
  ) {
    this.baseUrl = normalizeBaseUrl(baseUrl)
  }

  async request<T = unknown>(path: string, options: HttpRequestOptions = {}): Promise<T> {
    const method = options.method ?? 'GET'
    const headers: Record<string, string> = {
      Accept: 'application/json',
      ...options.headers,
    }

    if (options.body !== undefined && !headers['Content-Type']) {
      headers['Content-Type'] = 'application/json'
    }

    const cookie = this.cookieJar.cookieHeader()
    if (cookie) headers.Cookie = cookie

    if (!SAFE_METHODS.has(method) && options.csrf !== false) {
      const token = this.cookieJar.xsrfToken()
      if (token) headers['X-XSRF-TOKEN'] = token
    }

    const response = await this.runtime.request<T>({
      url: `${this.baseUrl}${normalizePath(path)}`,
      method,
      data: options.body,
      header: headers,
      timeout: 30_000,
    })

    this.cookieJar.ingest(responseCookies(response))

    if (response.statusCode < 200 || response.statusCode >= 300) {
      throw new MiniappHttpError(response.statusCode, response.data)
    }

    return response.data
  }
}
