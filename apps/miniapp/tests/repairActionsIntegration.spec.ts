import { describe, expect, it, vi } from 'vitest'
import type { InternalMeResponse, OwnerMeResponse, WorkOrderResponse } from '@property-agent/api-client'
import { SessionCookieJar } from '@/api/cookieJar'
import { MiniappHttpClient, type MiniappRequestOptions, type MiniappRequestResponse } from '@/api/httpClient'

// Explicit opt-in: creates one labelled local UAT work order and rejects it.
// Does not reuse or delete existing user work orders.
const enabled = process.env.MINIAPP_REPAIR_ACTIONS === '1'
const base = process.env.MINIAPP_API_BASE_URL ?? 'http://127.0.0.1:8080/api/v1'
function env(name: string): string {
  const value = process.env[name]
  if (!value) throw new Error(`Missing integration environment variable: ${name}`)
  return value
}
async function request<T>(options: MiniappRequestOptions): Promise<MiniappRequestResponse<T>> {
  const response = await fetch(options.url, {
    method: options.method, headers: options.header,
    body: options.data === undefined ? undefined : JSON.stringify(options.data),
    signal: AbortSignal.timeout(30_000),
  })
  const body = await response.text()
  return { statusCode: response.status, data: (body ? JSON.parse(body) : '') as T,
    header: Object.fromEntries(response.headers.entries()), cookies: response.headers.getSetCookie() }
}
vi.mock('@/api/uniRuntime', () => ({ uniRequestRuntime: { request: (options: MiniappRequestOptions) => request(options) } }))
import { loginRepairer, logoutInternal } from '@/api/authApi'
import { getRepairWorkOrder, listRepairWorkOrders, rejectRepairWorkOrder } from '@/api/repairApi'

describe.runIf(enabled)('local repair reject/conflict UAT via actual miniapp API adapter', () => {
  it('rejects a stale version then rejects the fresh assignment and loses access', async () => {
    const owner = new MiniappHttpClient(base, { request }, new SessionCookieJar())
    const manager = new MiniappHttpClient(base, { request }, new SessionCookieJar())
    let sampleId: string | undefined
    try {
      const me = await owner.request<OwnerMeResponse>('/auth/owner/login', { method: 'POST', csrf: false,
        body: { phone: env('MINIAPP_OWNER_PHONE'), password: env('MINIAPP_OWNER_PASSWORD') } })
      expect(me.units.length).toBeGreaterThan(0)
      await manager.request<InternalMeResponse>('/auth/internal/login', { method: 'POST', csrf: false,
        body: { username: env('MINIAPP_MANAGER_USERNAME'), password: env('MINIAPP_MANAGER_PASSWORD') } })
      const repairer = await loginRepairer({ username: env('MINIAPP_REPAIR_USERNAME'), password: env('MINIAPP_REPAIR_PASSWORD') })
      const key = `p012-reject-review-${Date.now()}`
      const created = await manager.request<WorkOrderResponse>('/work-orders', {
        method: 'POST', headers: { 'Idempotency-Key': key },
        body: { unitId: me.units[0].unitId, category: '水管维修', description: `P012 拒单/冲突验收样本 ${key}`, contactPhone: me.phone },
      })
      sampleId = created.id
      const assigned = await manager.request<WorkOrderResponse>(`/work-orders/${created.id}/assignments`, {
        method: 'POST', headers: { 'If-Match': created.version!, 'Idempotency-Key': `${key}-assign` },
        body: { repairerId: repairer.accountId, reason: 'P012 拒单/冲突自动抽查' },
      })
      expect(assigned.status).toBe('PENDING_ACCEPTANCE')
      await expect(rejectRepairWorkOrder(created.id, created.version!, { reason: '旧版本不得写入' }))
        .rejects.toMatchObject({ statusCode: 409, problem: { code: 'VERSION_CONFLICT' } })
      const fresh = await getRepairWorkOrder(created.id)
      expect(fresh.version).toBe(assigned.version)
      expect(fresh.status).toBe('PENDING_ACCEPTANCE')
      const rejected = await rejectRepairWorkOrder(created.id, fresh.version!, { reason: 'P012 验收：该类型需重新派单' })
      expect(rejected.status).toBe('PENDING_ASSIGNMENT')
      await expect(getRepairWorkOrder(created.id)).rejects.toMatchObject({ statusCode: 404 })
      const page = await listRepairWorkOrders(0, 100)
      expect(page.items.some(item => item.id === created.id)).toBe(false)
      const staff = await manager.request<{ assignedRepairerId?: string | null; assignmentHistory: Array<{ rejectReason: string }> }>(`/work-orders/${created.id}`)
      expect(staff.assignedRepairerId).toBeNull()
      expect(staff.assignmentHistory.some(item => item.rejectReason === 'P012 验收：该类型需重新派单')).toBe(true)
      console.info(`P012_REJECT_CONFLICT_PASS orderId=${created.id} no=${created.no} final=PENDING_ASSIGNMENT`)
    } catch (error) {
      if (sampleId) console.info(`P012_REVIEW_SAMPLE orderId=${sampleId}`)
      throw error
    } finally {
      await Promise.allSettled([owner.request('/auth/owner/logout', { method: 'POST' }),
        manager.request('/auth/internal/logout', { method: 'POST' }), logoutInternal()])
    }
  }, 60_000)
})
