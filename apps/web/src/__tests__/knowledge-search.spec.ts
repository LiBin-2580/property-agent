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

  it('清空筛选省略 keyword/category/status/audience/pageType 参数并回第一页', async () => {
    api.listKnowledgeArticles.mockResolvedValue(pageOf(100))
    const search = useKnowledgeSearch({ listKnowledgeArticles: api.listKnowledgeArticles })
    search.query.keyword = '词'
    search.query.category = '分类'
    search.query.status = 'DRAFT'
    search.query.audience = 'OWNER'
    search.query.pageType = 'POLICY'
    search.query.revisionStatus = 'IN_REVIEW'
    search.page.value = 3

    search.clearFilters()
    await vi.waitFor(() => expect(search.loading.value).toBe(false))

    expect(search.page.value).toBe(1)
    expect(api.listKnowledgeArticles).toHaveBeenCalledWith({
      query: expect.not.objectContaining({
        keyword: expect.anything(),
        category: expect.anything(),
        status: expect.anything(),
        audience: expect.anything(),
        pageType: expect.anything(),
        revisionStatus: expect.anything(),
      }),
    })
  })

  it('P018 受众/页面类型/修订版状态筛选随请求提交，未选择时省略', async () => {
    api.listKnowledgeArticles.mockResolvedValue(pageOf(0))
    const search = useKnowledgeSearch({ listKnowledgeArticles: api.listKnowledgeArticles })

    search.query.audience = 'STAFF'
    search.query.pageType = 'SOP'
    search.query.revisionStatus = 'IN_REVIEW'
    await search.load()
    expect(api.listKnowledgeArticles).toHaveBeenCalledWith({
      query: expect.objectContaining({ audience: 'STAFF', pageType: 'SOP', revisionStatus: 'IN_REVIEW' }),
    })

    api.listKnowledgeArticles.mockClear()
    search.query.audience = ''
    search.query.pageType = ''
    search.query.revisionStatus = ''
    await search.load()
    expect(api.listKnowledgeArticles).toHaveBeenCalledWith({
      query: expect.not.objectContaining({
        audience: expect.anything(),
        pageType: expect.anything(),
        revisionStatus: expect.anything(),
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
      { label: '财务', count: 2, selectable: true },
      { label: '未分类', count: 1, selectable: false },
    ])

    search.page.value = 4
    api.listKnowledgeArticles.mockClear()
    api.listKnowledgeArticles.mockResolvedValue(pageOf(1))
    search.applyCategorySuggestion({ label: '财务', count: 2, selectable: true })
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

describe('DEFECT-01：搜索失败后不得显示旧结果（11.b Review 修复）', () => {
  beforeEach(() => vi.clearAllMocks())

  it('成功→改条件→新搜索失败：清空旧列表与统计，仅显示错误态', async () => {
    api.listKnowledgeArticles.mockResolvedValueOnce(pageOf(3, ['旧结果一', '旧结果二', '旧结果三']))
    const search = useKnowledgeSearch({ listKnowledgeArticles: api.listKnowledgeArticles })

    await search.load()
    expect(search.items.value).toHaveLength(3)
    expect(search.total.value).toBe(3)
    expect(search.listState.value).toBe('ready')

    // 改条件后第二次请求失败
    api.listKnowledgeArticles.mockRejectedValueOnce(new Error('网络失败'))
    search.query.keyword = '新条件'
    search.load()
    // 新请求已开始：旧结果立即不可见（loading 期间不展示旧数据）
    expect(search.items.value).toHaveLength(0)
    expect(search.total.value).toBe(0)

    await vi.waitFor(() => expect(search.loading.value).toBe(false))

    expect(search.listState.value).toBe('error')
    expect(search.items.value).toHaveLength(0)
    expect(search.total.value).toBe(0)
    expect(search.statsLoaded.value).toBe(false)
    expect(search.isEmptyResult.value).toBe(false)
  })

  it('旧请求迟到成功不得覆盖新请求的失败态', async () => {
    const search = useKnowledgeSearch({ listKnowledgeArticles: api.listKnowledgeArticles })

    const first = deferred()
    search.load()
    api.listKnowledgeArticles.mockRejectedValueOnce(new Error('新请求失败'))
    search.query.keyword = '新条件'
    await search.load()

    expect(search.listState.value).toBe('error')

    // 旧请求迟到成功：不得把旧数据写回
    first.resolve(pageOf(9, ['旧数据']))
    await Promise.resolve()
    expect(search.listState.value).toBe('error')
    expect(search.items.value).toHaveLength(0)
    expect(search.total.value).toBe(0)
  })

  it('失败→重试成功：恢复 success 四态', async () => {
    api.listKnowledgeArticles.mockRejectedValueOnce(new Error('网络失败'))
    const search = useKnowledgeSearch({ listKnowledgeArticles: api.listKnowledgeArticles })

    await search.load()
    expect(search.listState.value).toBe('error')

    api.listKnowledgeArticles.mockResolvedValueOnce(pageOf(1, ['恢复结果']))
    search.retry()
    await vi.waitFor(() => expect(search.loading.value).toBe(false))

    expect(search.listState.value).toBe('ready')
    expect(search.items.value.map((item) => item.title)).toEqual(['恢复结果'])
    expect(search.statsLoaded.value).toBe(true)
  })
})

describe('DEFECT-02：“未分类”占位不可作为查询分类（11.b Review 修复）', () => {
  beforeEach(() => vi.clearAllMocks())

  function article(category: string | null, title = '文章'): never {
    return {
      id: `id-${title}-${category}`,
      title,
      content: '',
      category,
      status: 'PUBLISHED',
      version: 0,
      publishedAt: null,
      publishedBy: null,
      createdAt: '',
      updatedAt: '',
    } as never
  }

  it('NULL 与空分类归并为“未分类”占位且不可点击', async () => {
    api.listKnowledgeArticles.mockResolvedValue(pageOf(0))
    const search = useKnowledgeSearch({ listKnowledgeArticles: api.listKnowledgeArticles })
    search.items.value = [article(null), article(null, '二'), article('', '三')]

    const placeholder = search.pageCategories.value.filter((c) => c.label === '未分类')
    expect(placeholder).toHaveLength(1)
    expect(placeholder[0]).toMatchObject({ label: '未分类', count: 3, selectable: false })
  })

  it('数据库真实字符串“未分类”与 NULL 占位分开计数且可点击', async () => {
    api.listKnowledgeArticles.mockResolvedValue(pageOf(0))
    const search = useKnowledgeSearch({ listKnowledgeArticles: api.listKnowledgeArticles })
    search.items.value = [article(null), article('未分类', '真实未分类一'), article('未分类', '真实未分类二')]

    const groups = search.pageCategories.value
    const placeholder = groups.find((c) => !c.selectable)
    const real = groups.find((c) => c.selectable && c.label === '未分类')

    expect(placeholder?.count).toBe(1)
    expect(real?.count).toBe(2)
    expect(real?.selectable).toBe(true)
  })

  it('点击占位“未分类”不发起查询；真实分类点击精确筛选', async () => {
    api.listKnowledgeArticles.mockResolvedValue(pageOf(0))
    const search = useKnowledgeSearch({ listKnowledgeArticles: api.listKnowledgeArticles })
    search.items.value = [article(null), article('财务')]

    const placeholder = search.pageCategories.value.find((c) => !c.selectable)
    const real = search.pageCategories.value.find((c) => c.selectable)
    expect(placeholder).toBeDefined()
    expect(real).toBeDefined()

    api.listKnowledgeArticles.mockClear()
    search.applyCategorySuggestion(placeholder as never)
    expect(api.listKnowledgeArticles).not.toHaveBeenCalled()
    expect(search.query.category).toBe('')

    api.listKnowledgeArticles.mockResolvedValue(pageOf(0))
    search.applyCategorySuggestion(real as never)
    await vi.waitFor(() => expect(search.loading.value).toBe(false))
    expect(api.listKnowledgeArticles).toHaveBeenCalledWith({
      query: expect.objectContaining({ category: '财务' }),
    })
    expect(search.query.category).toBe('财务')
  })
})
