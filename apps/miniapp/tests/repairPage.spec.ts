import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { Ref } from 'vue'
import type { RepairWorkOrderResponse } from '@property-agent/api-client'

const api = vi.hoisted(() => ({
  acceptRepairWorkOrder: vi.fn(), addRepairProgress: vi.fn(), completeRepairWorkOrder: vi.fn(),
  getRepairWorkOrder: vi.fn(), rejectRepairWorkOrder: vi.fn(), uploadRepairWorkOrderImages: vi.fn(),
}))
vi.mock('@/api/repairApi', () => api)
vi.mock('@dcloudio/uni-app', () => ({ onLoad: vi.fn(), onShow: vi.fn() }))
vi.mock('@/stores/session', () => ({ useSession: () => ({ ensureRepairer: async () => true }) }))
vi.mock('@/components/PageState.vue', () => ({ default: {} }))
import DetailPage from '@/pages-repair/work-orders/detail.vue'

interface Page {
  detail: Ref<RepairWorkOrderResponse | null>
  id: Ref<string>
  actionMode: Ref<'reject' | 'progress' | 'complete' | null>
  actionText: Ref<string>
  images: Ref<Array<{ path: string; size: number; fileIds?: string[] }>>
  canComplete: Ref<boolean>
  submitting: Ref<boolean>
  error: Ref<string>
  load(): Promise<unknown>
  submitAction(): Promise<void>
  resetAction(): void
}
const order = (status: RepairWorkOrderResponse['status'], version = '2'): RepairWorkOrderResponse => ({
  id: 'order-1', unitId: 'unit-1', status, version, createdAt: '2026-09-21T00:00:00Z', attachments: [],
})
function page(status: RepairWorkOrderResponse['status'] = 'IN_PROGRESS'): Page {
  const component = DetailPage as unknown as { setup: (props: object, context: object) => Page }
  const result = component.setup({}, { expose() {} })
  result.id.value = 'order-1'
  result.detail.value = order(status)
  return result
}
const toast = vi.fn()
const navigateBack = vi.fn()

beforeEach(() => {
  vi.resetAllMocks()
  vi.stubGlobal('uni', { showToast: toast, navigateBack, reLaunch: vi.fn() })
  api.getRepairWorkOrder.mockResolvedValue(order('IN_PROGRESS'))
})
afterEach(() => { vi.useRealTimers(); vi.unstubAllGlobals() })

describe('repair page actions', () => {
  it('rejects with reason/version and leaves the no-longer-authorized detail', async () => {
    vi.useFakeTimers()
    const p = page('PENDING_ACCEPTANCE')
    p.actionMode.value = 'reject'
    p.actionText.value = '  无法处理该类型  '
    await p.submitAction()
    expect(api.rejectRepairWorkOrder).toHaveBeenCalledWith('order-1', '2', { reason: '无法处理该类型' })
    expect(p.actionMode.value).toBeNull()
    await vi.runAllTimersAsync()
    expect(navigateBack).toHaveBeenCalledOnce()
    expect(api.getRepairWorkOrder).not.toHaveBeenCalled()
  })

  it('closes the obsolete form after a 409 refresh and cannot submit it again', async () => {
    const p = page()
    p.actionMode.value = 'complete'
    p.actionText.value = '维修完成'
    api.completeRepairWorkOrder.mockRejectedValue({ problem: { code: 'VERSION_CONFLICT' } })
    api.getRepairWorkOrder.mockResolvedValue(order('PENDING_INSPECTION', '3'))
    await p.submitAction()
    expect(p.detail.value?.version).toBe('3')
    expect(p.canComplete.value).toBe(false)
    expect(p.actionMode.value).toBeNull()
    expect(toast).toHaveBeenCalledWith(expect.objectContaining({ title: '工单状态已变化，已刷新' }))
    await p.submitAction()
    expect(api.completeRepairWorkOrder).toHaveBeenCalledOnce()
  })

  it('retains uploaded file ids across a failed progress save without reuploading', async () => {
    const p = page()
    p.actionMode.value = 'progress'
    p.actionText.value = '现场检查'
    p.images.value = [{ path: 'local/a.jpg', size: 12 }]
    api.uploadRepairWorkOrderImages.mockResolvedValue([{ fileId: 'file-1' }])
    api.addRepairProgress.mockRejectedValueOnce(new Error('network')).mockResolvedValueOnce({ id: 'event-1' })
    await p.submitAction()
    await p.submitAction()
    expect(api.uploadRepairWorkOrderImages).toHaveBeenCalledOnce()
    expect(api.addRepairProgress).toHaveBeenNthCalledWith(2, 'order-1', { content: '现场检查', attachmentIds: ['file-1'] })
  })

  it('blocks duplicate submits and draft edits while the request is in flight', async () => {
    const p = page()
    p.actionMode.value = 'progress'
    p.actionText.value = '现场检查'
    let finish!: () => void
    api.addRepairProgress.mockImplementation(() => new Promise<void>(resolve => { finish = resolve }))
    const first = p.submitAction()
    await vi.waitFor(() => expect(api.addRepairProgress).toHaveBeenCalledOnce())
    p.resetAction()
    expect(p.actionMode.value).toBe('progress')
    const second = p.submitAction()
    expect(api.addRepairProgress).toHaveBeenCalledOnce()
    finish()
    await Promise.all([first, second])
    expect(p.submitting.value).toBe(false)
  })

  it('keeps successful uploads and retries only the failed image', async () => {
    const p = page()
    p.actionMode.value = 'progress'
    p.actionText.value = '现场检查'
    p.images.value = [{ path: 'a.jpg', size: 12 }, { path: 'b.jpg', size: 12 }]
    api.uploadRepairWorkOrderImages.mockResolvedValueOnce([{ fileId: 'file-a' }])
      .mockRejectedValueOnce(new Error('upload failed')).mockResolvedValueOnce([{ fileId: 'file-b' }])
    await p.submitAction()
    expect(api.addRepairProgress).not.toHaveBeenCalled()
    expect(p.images.value).toHaveLength(2)
    await p.submitAction()
    expect(api.uploadRepairWorkOrderImages.mock.calls.map(call => call[1])).toEqual([['a.jpg'], ['b.jpg'], ['b.jpg']])
    expect(api.addRepairProgress).toHaveBeenCalledWith('order-1', { content: '现场检查', attachmentIds: ['file-a', 'file-b'] })
  })

  it('does not claim a successful refresh when the 409 recovery read fails', async () => {
    const p = page()
    p.actionMode.value = 'complete'
    p.actionText.value = '维修完成'
    api.completeRepairWorkOrder.mockRejectedValue({ problem: { code: 'STATE_CONFLICT' } })
    api.getRepairWorkOrder.mockRejectedValue(new Error('offline'))
    await p.submitAction()
    expect(p.actionMode.value).toBeNull()
    expect(p.error.value).toBe('offline')
    expect(toast).toHaveBeenCalledWith(expect.objectContaining({ title: '工单状态已变化，刷新失败，请重新加载' }))
  })
})
