import { describe, expect, it, vi } from 'vitest'
import { createChargeStandardSearch } from '../admin/billing/chargeStandardSearch'

const result = (name: string, total = 1) => ({ items: [{ name }], total })

describe('收费标准关键词查询状态', () => {
  it('提交时trim关键词并组合筛选，翻页使用已提交快照，清空和重置回第一页', async () => {
    const fetchPage = vi.fn(async () => result('水费'))
    const search = createChargeStandardSearch(fetchPage)
    search.state.draft = { keyword: '  水费  ', feeType: 'PROPERTY_FEE', status: 'ACTIVE' }

    await search.submit()
    expect(fetchPage).toHaveBeenLastCalledWith({ keyword: '水费', feeType: 'PROPERTY_FEE', status: 'ACTIVE' }, 0, 20)
    await search.changePage(2)
    search.state.draft.keyword = '未提交的编辑'
    await search.changePage(3)
    expect(fetchPage).toHaveBeenLastCalledWith({ keyword: '水费', feeType: 'PROPERTY_FEE', status: 'ACTIVE' }, 40, 20)

    await search.clearKeyword()
    expect(search.state.page).toBe(1)
    expect(fetchPage).toHaveBeenLastCalledWith({ keyword: '', feeType: 'PROPERTY_FEE', status: 'ACTIVE' }, 0, 20)
    await search.reset()
    expect(search.state.draft).toEqual({ keyword: '', feeType: '', status: '' })
    expect(fetchPage).toHaveBeenLastCalledWith({ keyword: '', feeType: '', status: '' }, 0, 20)
  })

  it('失败保留失败请求快照供重试，并在开始加载时清空旧结果', async () => {
    const fetchPage = vi.fn()
      .mockResolvedValueOnce(result('成功'))
      .mockRejectedValueOnce(new Error('网络错误'))
      .mockResolvedValueOnce(result('重试成功'))
    const search = createChargeStandardSearch(fetchPage)
    await search.submit()
    search.state.draft.keyword = ' 查询词 '
    await search.submit()
    expect(search.state).toMatchObject({ items: [], total: 0, loading: false, error: true, page: 1 })
    search.state.draft.keyword = '另一个未提交词'
    await search.retry()
    expect(fetchPage).toHaveBeenLastCalledWith({ keyword: '查询词', feeType: '', status: '' }, 0, 20)
    expect(search.state).toMatchObject({ items: [{ name: '重试成功' }], total: 1, error: false })
  })

  it('较旧的成功/失败响应和卸载后的响应都不能回填', async () => {
    let resolveFirst!: (value: ReturnType<typeof result>) => void
    let rejectSecond!: (error: Error) => void
    const fetchPage = vi.fn()
      .mockImplementationOnce(() => new Promise((resolve) => { resolveFirst = resolve }))
      .mockImplementationOnce(() => new Promise((_resolve, reject) => { rejectSecond = reject }))
      .mockResolvedValueOnce(result('最新'))
    const search = createChargeStandardSearch(fetchPage)
    const first = search.submit()
    search.state.draft.keyword = '第二'
    const second = search.submit()
    search.state.draft.keyword = '第三'
    const third = search.submit()
    await third
    resolveFirst(result('旧成功'))
    rejectSecond(new Error('旧失败'))
    await Promise.all([first, second])
    expect(search.state).toMatchObject({ items: [{ name: '最新' }], error: false, loading: false })

    let resolveAfterDispose!: (value: ReturnType<typeof result>) => void
    const afterDispose = createChargeStandardSearch<{ name: string }>(
      () => new Promise((resolve) => { resolveAfterDispose = resolve }),
    )
    const pending = afterDispose.submit()
    afterDispose.dispose()
    resolveAfterDispose(result('卸载后'))
    await pending
    expect(afterDispose.state.items).toEqual([])
  })
})
