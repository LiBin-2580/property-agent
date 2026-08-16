import { client } from '@property-agent/api-client'

client.setConfig({
  baseUrl: '/api/v1',
  credentials: 'include',
  throwOnError: true,
})

// CSRF（P003-M2-1 注记 6）：服务端用 CookieCsrfTokenRepository 下发
// HttpOnly=false 的 XSRF-TOKEN cookie；所有非安全方法自动回传 X-XSRF-TOKEN。
const SAFE_METHODS = new Set(['GET', 'HEAD', 'OPTIONS'])

function readCookie(name: string): string | null {
  const prefix = `${name}=`
  for (const part of document.cookie.split(';')) {
    const trimmed = part.trim()
    if (trimmed.startsWith(prefix)) {
      return trimmed.slice(prefix.length)
    }
  }
  return null
}

client.interceptors.request.use((request) => {
  const method = (request.method ?? 'GET').toUpperCase()
  if (!SAFE_METHODS.has(method)) {
    const token = readCookie('XSRF-TOKEN')
    if (token) {
      request.headers.set('X-XSRF-TOKEN', token)
    }
  }
  return request
})

export { client }