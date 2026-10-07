import { beforeEach, describe, expect, it, vi } from 'vitest'

const api = vi.hoisted(() => ({
  listImportBatches: vi.fn(),
}))

vi.mock('@property-agent/api-client', () => api)

import wizardSource from '@/admin/imports/ImportWizardPage.vue?raw'
import {
  HISTORY_PAGE_SIZE,
  loadImportHistory,
  loadingHistoryView,
} from '@/admin/imports/importHistory'

function historyPage(total: number, itemCount: number, overrides: Record<string, unknown> = {}) {
  return {
    offset: 0,
    limit: 20,
    total,
    items: Array.from({ length: itemCount }, (_, i) => ({
      id: `batch-${i}`,
      templateVersion: 'I1',
      status: 'READY',
      totalRows: 4,
      validRows: 3,
      errorCount: 1,
      summary: { created: 3, updated: 1, conflicts: 0 },
      createdAt: '2026-10-04T04:00:00Z',
      confirmedAt: null,
      ...overrides,
    })),
    statusCounts: {
      UPLOADED: 0,
      VALIDATING: 0,
      INVALID: 0,
      READY: total,
      CONFIRMED: 0,
      FAILED: 0,
    },
  }
}

describe('导入历史加载逻辑（10.b，FR-ADM-012）', () => {
  beforeEach(() => vi.clearAllMocks())

  it('以默认 20 条分页请求集合端点并透传服务端白名单响应', async () => {
    api.listImportBatches.mockResolvedValue({ data: historyPage(45, 20) })

    const view = await loadImportHistory()

    expect(api.listImportBatches).toHaveBeenCalledOnce()
    expect(api.listImportBatches).toHaveBeenCalledWith({ query: { offset: 0, limit: HISTORY_PAGE_SIZE } })
    expect(view.state).toBe('ready')
    expect(view.page?.total).toBe(45)
    expect(view.page?.items).toHaveLength(20)
    expect(view.page?.statusCounts.READY).toBe(45)
    expect(view.canPrev).toBe(false)
    expect(view.canNext).toBe(true)
  })

  it('翻页请求显式 offset 且可回上一页', async () => {
    api.listImportBatches.mockResolvedValue({ data: historyPage(45, 20) })

    const view = await loadImportHistory(20)

    expect(api.listImportBatches).toHaveBeenCalledWith({ query: { offset: 20, limit: 20 } })
    expect(view.offset).toBe(20)
    expect(view.canPrev).toBe(true)
  })

  it('最后一页不提供下一页，空历史不伪造任何计数', async () => {
    api.listImportBatches.mockResolvedValue({ data: historyPage(0, 0) })

    const empty = await loadImportHistory()

    expect(empty.state).toBe('ready')
    expect(empty.page?.items).toHaveLength(0)
    expect(empty.canNext).toBe(false)

    api.listImportBatches.mockResolvedValue({ data: historyPage(40, 20) })
    const lastPage = await loadImportHistory(40)
    expect(lastPage.canNext).toBe(false)
  })

  it('403 呈现无权限态且不提供重试（授权边界）', async () => {
    api.listImportBatches.mockRejectedValue({ status: 403, code: 'FORBIDDEN', type: 'urn:problem:403' })

    const view = await loadImportHistory()

    expect(view.state).toBe('forbidden')
    expect(view.page).toBeNull()
    expect(view.canRetry).toBe(false)
  })

  it('查询失败呈现不可用/重试，不保留旧数据也不显示 0', async () => {
    api.listImportBatches.mockRejectedValue({ status: 500, code: 'INTERNAL_ERROR', type: 'urn:problem:500' })

    const view = await loadImportHistory()

    expect(view.state).toBe('unavailable')
    expect(view.page).toBeNull()
    expect(view.canRetry).toBe(true)
  })

  it('初始视图为 loading 且不可重试', () => {
    const initial = loadingHistoryView()
    expect(initial.state).toBe('loading')
    expect(initial.page).toBeNull()
    expect(initial.canRetry).toBe(false)
  })
})

describe('导入向导历史接线（源码断言）', () => {
  it('页面通过历史模块加载，上传/确认/重传后刷新且不伪造计数', () => {
    expect(wizardSource).toContain('loadImportHistory')
    expect(wizardSource).toContain("void refreshHistory(0)")
    expect(wizardSource).toContain('onMounted')
    expect(wizardSource).toContain('导入历史暂不可用')
    expect(wizardSource).toContain('当前账号无权查看导入历史')
    expect(wizardSource).toContain('item.summary?.created ?? 0')
    expect(wizardSource).not.toContain('当前接口未提供导入历史列表')
  })

  it('失败/无权限态不渲染任何计数行，仅在 ready 态展示列表与分页', () => {
    expect(wizardSource).toContain("v-if=\"history.state === 'loading'\"")
    expect(wizardSource).toContain("v-else-if=\"history.state === 'unavailable'\"")
    expect(wizardSource).toContain("v-else-if=\"history.state === 'forbidden'\"")
    expect(wizardSource).toContain("v-else-if=\"history.state === 'ready' && history.page\"")
    expect(wizardSource).toContain('history.page.items.length === 0')
  })
})
