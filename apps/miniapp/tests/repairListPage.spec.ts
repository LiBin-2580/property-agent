import { beforeEach, describe, expect, it, vi } from 'vitest'
import type { Ref } from 'vue'
import type { RepairWorkOrderPage, RepairWorkOrderResponse, WorkOrderStatus } from '@property-agent/api-client'
const api = vi.hoisted(() => ({ listRepairWorkOrders: vi.fn() }))
vi.mock('@/api/repairApi', () => api)
vi.mock('@dcloudio/uni-app', () => ({ onShow: vi.fn(), onPullDownRefresh: vi.fn(), onReachBottom: vi.fn() }))
vi.mock('@/stores/session', () => ({ useSession: () => ({ ensureRepairer: async () => true }) }))
vi.mock('@/components/PageState.vue', () => ({ default: {} }))
vi.mock('@/components/AppTabBar.vue', () => ({ default: {} }))
import ListPage from '@/pages-repair/work-orders/index.vue'
interface Page {
  activeStatus: Ref<WorkOrderStatus | undefined>
  items: Ref<RepairWorkOrderResponse[]>
  total: Ref<number>
  loading: Ref<boolean>
  load(reset?: boolean): Promise<void>
}
const result = (id: string): RepairWorkOrderPage => ({ offset: 0, limit: 20, total: 1,
  items: [{ id, unitId: 'unit-1', status: 'IN_PROGRESS', createdAt: '' }] })
beforeEach(() => { vi.resetAllMocks(); vi.stubGlobal('uni', { stopPullDownRefresh: vi.fn() }) })
describe('repair list request ordering', () => {
  it('ignores an older response after the filter changes', async () => {
    const component = ListPage as unknown as { setup: (props: object, ctx: object) => Page }
    const p = component.setup({}, { expose() {} })
    let oldResult!: (value: RepairWorkOrderPage) => void
    api.listRepairWorkOrders.mockImplementationOnce(() => new Promise(resolve => { oldResult = resolve }))
      .mockResolvedValueOnce(result('current'))
    const first = p.load()
    await vi.waitFor(() => expect(api.listRepairWorkOrders).toHaveBeenCalledOnce())
    p.activeStatus.value = 'IN_PROGRESS'
    await p.load()
    oldResult(result('stale'))
    await first
    expect(p.items.value.map(item => item.id)).toEqual(['current'])
  })
})
