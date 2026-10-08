import { beforeEach, describe, expect, it, vi } from 'vitest'

const api = vi.hoisted(() => ({
  listKnowledgeArticles: vi.fn(),
}))

vi.mock('@property-agent/api-client', () => api)

import { showAnalysisRegion, useKnowledgeSearch } from '@/admin/knowledge/knowledgeSearch'

interface Deferred {
  resolve: (value: { data?: { items: unknown[]; total: number } }) => void
  reject: (error: unknown) => void
}

function deferred(): Deferred {
  let resolve!: Deferred['resolve']
  let reject!: Deferred['reject']
  api.listKnowledgeArticles.mockReturnValue(new Promise((res, rej) => {
    resolve = res
    reject = rej
  }))
  return { resolve, reject }
}

function pageOf(total: number, titles: string[] = []) {
  return {
    data: {
      offset: 0,
      limit: 20,
      total,
      items: titles.map((title, i) => ({
        id: `id-${title}-${i}`,
        title,
        content: '内容',
        category: '财务',
        status: 'PUBLISHED',
        version: 0,
        publishedAt: '2026-10-08T00:00:00Z',
        publishedBy: null,
        createdAt: '2026-10-08T00:00:00Z',
        updatedAt: '2026-10-08T00:00:00Z',
      })),
    },
  }
}

describe('知识列表搜索行为（11.b，FR-CS-012/BR-035）', () => {
  beforeEach(() => vi.clearAllMocks())

  it('keyword trim 后提交；纯空白等同未提供；category/status 组合传参', async () => {
    api.listKnowledgeArticles.mockResolvedValue(pageOf(0))
    const search = useKnowledgeSearch({ listKnowledgeArticles: api.listKnowledgeArticles })

    search.query.keyword = '  缴费  '
    search.query.category = '财务'
    search.query.status = 'PUBLISHED'
    await search.load()

    expect(api.listKnowledgeArticles).toHaveBeenCalledWith({
      query: expect.objectContaining({ keyword: '缴费', category: '财务', status: 'PUBLISHED', offset: 0, limit: 20 }),
    })

    api.listKnowledgeArticles.mockClear()
    search.query.keyword = '   '
    await search.load()
    expect(api.listKnowledgeArticles).toHaveBeenCalledWith({
      query: expect.not.objectContaining({ keyword: expect.anything() }),
    })
  })

  it('清空筛选省略 keyword/category/status 参数并回第一页', async () => {
    api.listKnowledgeArticles.mockResolvedValue(pageOf(100))
    const search = useKnowledgeSearch({ listKnowledgeArticles: api.listKnowledgeArticles })
    search.query.keyword = '词'
    search.query.category = '分类'
    search.query.status = 'DRAFT'
    search.page.value = 3

    search.clearFilters()
    await vi.waitFor(() => expect(search.loading.value).toBe(false))

    expect(search.page.value).toBe(1)
    expect(api.listKnowledgeArticles).toHaveBeenCalledWith({
      query: expect.not.objectContaining({
        keyword: expect.anything(),
        category: expect.anything(),
        status: expect.anything(),
      }),
    })
  })

  it('翻页保留筛选条件', async () => {
    api.listKnowledgeArticles.mockResolvedValue(pageOf(100))
    const search = useKnowledgeSearch({ listKnowledgeArticles: api.listKnowledgeArticles })
    search.query.keyword = '电梯'
    search.query.status = 'DRAFT'

    search.goToPage(3)
    await vi.waitFor(() => expect(search.loading.value).toBe(false))

    expect(api.listKnowledgeArticles).toHaveBeenCalledWith({
      query: expect.objectContaining({ keyword: '电梯', status: 'DRAFT', offset: 40, limit: 20 }),
    })
    expect(search.page.value).toBe(3)
  })

  it('连续两次筛选逆序完成：仅最新请求落地，旧响应不污染', async () => {
    const search = useKnowledgeSearch({ listKnowledgeArticles: api.listKnowledgeArticles })

    const first = deferred()
    search.query.keyword = '旧条件'
    search.load()
    const second = deferred()
    search.query.keyword = '新条件'
    search.load()

    // 新请求先完成
    second.resolve(pageOf(2, ['新结果']))
    await vi.waitFor(() => expect(search.loading.value).toBe(false))
    expect(search.items.value.map((item) => item.title)).toEqual(['新结果'])
    expect(search.total.value).toBe(2)

    // 旧请求迟到完成：不得覆盖
    first.resolve(pageOf(99, ['旧结果']))
    await Promise.resolve()
    expect(search.items.value.map((item) => item.title)).toEqual(['新结果'])
    expect(search.total.value).toBe(2)
  })

  it('迟到响应不打断当前 loading 与错误态', async () => {
    const search = useKnowledgeSearch({ listKnowledgeArticles: api.listKnowledgeArticles })

    const first = deferred()
    search.load()
    const second = deferred()
    search.load()
    expect(search.loading.value).toBe(true)

    // 旧请求失败：不得清当前 loading、不得置错误
    first.reject(new Error('迟到失败'))
    await Promise.resolve()
    expect(search.loading.value).toBe(true)
    expect(search.error.value).toBe(false)

    second.resolve(pageOf(0))
    await vi.waitFor(() => expect(search.loading.value).toBe(false))
    expect(search.error.value).toBe(false)
  })

  it('空态与错误分离；重试保留输入并同条件重查', async () => {
    api.listKnowledgeArticles.mockRejectedValueOnce(new Error('网络失败'))
    const search = useKnowledgeSearch({ listKnowledgeArticles: api.listKnowledgeArticles })
    search.query.keyword = '保留的检索词'

    await search.load()
    expect(search.error.value).toBe(true)
    expect(search.isEmptyResult.value).toBe(false)

    api.listKnowledgeArticles.mockResolvedValueOnce(pageOf(0))
    search.retry()
    await vi.waitFor(() => expect(search.loading.value).toBe(false))

    expect(search.error.value).toBe(false)
    expect(search.isEmptyResult.value).toBe(true)
    expect(search.query.keyword).toBe('保留的检索词')
    expect(api.listKnowledgeArticles).toHaveBeenLastCalledWith({
      query: expect.objectContaining({ keyword: '保留的检索词' }),
    })
  })

  it('本页分类建议来自当前页且点击后精确筛选回第一页', async () => {
    api.listKnowledgeArticles.mockResolvedValue(pageOf(2))
    const search = useKnowledgeSearch({ listKnowledgeArticles: api.listKnowledgeArticles })
    search.items.value = [
      { id: '1', title: '一', content: '', category: '财务', status: 'PUBLISHED', version: 0, publishedAt: null, publishedBy: null, createdAt: '', updatedAt: '' },
      { id: '2', title: '二', content: '', category: '财务', status: 'PUBLISHED', version: 0, publishedAt: null, publishedBy: null, createdAt: '', updatedAt: '' },
      { id: '3', title: '三', content: '', category: null as never, status: 'DRAFT', version: 0, publishedAt: null, publishedBy: null, createdAt: '', updatedAt: '' },
    ] as never

    expect(search.pageCategories.value).toEqual([
      { label: '财务', count: 2 },
      { label: '未分类', count: 1 },
    ])

    search.page.value = 4
    api.listKnowledgeArticles.mockClear()
    api.listKnowledgeArticles.mockResolvedValue(pageOf(1))
    search.applyCategorySuggestion('财务')
    await vi.waitFor(() => expect(search.loading.value).toBe(false))

    expect(search.page.value).toBe(1)
    expect(api.listKnowledgeArticles).toHaveBeenCalledWith({
      query: expect.objectContaining({ category: '财务' }),
    })
  })

  it('keyword 仅组件内存：不写入 localStorage/sessionStorage', async () => {
    const localSetItem = vi.fn()
    const sessionSetItem = vi.fn()
    vi.stubGlobal('localStorage', { setItem: localSetItem, getItem: vi.fn(), removeItem: vi.fn() })
    vi.stubGlobal('sessionStorage', { setItem: sessionSetItem, getItem: vi.fn(), removeItem: vi.fn() })
    api.listKnowledgeArticles.mockResolvedValue(pageOf(0))
    const search = useKnowledgeSearch({ listKnowledgeArticles: api.listKnowledgeArticles })

    search.query.keyword = '敏感检索词XYZ'
    await search.load()

    expect(localSetItem).not.toHaveBeenCalled()
    expect(sessionSetItem).not.toHaveBeenCalled()
    vi.unstubAllGlobals()
  })

  it('热门分析区仅 ROLE-001 可见（002/003 不见统计管理内容）', () => {
    expect(showAnalysisRegion(true)).toBe(true)
    expect(showAnalysisRegion(false)).toBe(false)
  })
})
