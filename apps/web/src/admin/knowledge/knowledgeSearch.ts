import { computed, reactive, ref } from 'vue'
import {
  listKnowledgeArticles,
  type KnowledgeArticleResponse,
  type KnowledgeArticleStatus,
  type KnowledgeAudienceType,
  type KnowledgePageType,
  type KnowledgeRevisionStatus,
  type ListKnowledgeArticlesData,
} from '@property-agent/api-client'

/**
 * 知识列表搜索行为模块（P016-B04 11.b，FR-CS-012/BR-035、PAGE-KB-001）。
 *
 * 组件通过 {@link useKnowledgeSearch} 接线；本模块承载可观察行为：
 * keyword/category/status/分页组合请求、keyword trim 与空白等同未提供、
 * 清空筛选回第一页、翻页保留条件、请求序号迟到保护、loading/empty/error/retry 分离、
 * 重试保留输入且不持久化（keyword 仅组件内存，不进 URL/router/localStorage）。
 *
 * P018 Ticket 06 扩展：受众（OWNER/STAFF/REPAIR/COLLECTION）与页面类型筛选，
 * 与服务端队列同语义（省略即不筛选，枚举外值由服务端拒绝）。
 *
 * 11.b Review 缺陷修复：
 * - DEFECT-01：新请求开始即清空旧结果，失败不回退旧列表/统计（listState 四态互斥）。
 * - DEFECT-02：null/空分类归并“未分类”占位且不可点击；真实字符串“未分类”独立计数可点击。
 */

export interface KnowledgeListQuery {
  keyword: string
  category: string
  status: KnowledgeArticleStatus | ''
  audience: KnowledgeAudienceType | ''
  pageType: KnowledgePageType | ''
  revisionStatus: KnowledgeRevisionStatus | ''
  offset: number
  limit: number
}

/** 本页分类建议项：仅真实非空分类字符串可点击筛选（占位“未分类”不可点）。 */
export interface CategorySuggestion {
  label: string
  count: number
  selectable: boolean
}

export interface KnowledgeSearchApi {
  listKnowledgeArticles: typeof listKnowledgeArticles
}

export function useKnowledgeSearch(api: KnowledgeSearchApi = { listKnowledgeArticles }) {
  const loading = ref(false)
  const statsLoaded = ref(false)
  const error = ref(false)
  const items = ref<KnowledgeArticleResponse[]>([])
  const total = ref(0)
  const page = ref(1)
  const query = reactive<KnowledgeListQuery>({
    keyword: '',
    category: '',
    status: '',
    audience: '',
    pageType: '',
    revisionStatus: '',
    offset: 0,
    limit: 20,
  })

  /** 请求序号：仅最新请求的响应可落地（防逆序迟到覆盖）。 */
  let requestSeq = 0

  const isEmptyResult = computed(() => statsLoaded.value && !error.value && total.value === 0)

  /** 列表区四态互斥：loading / error / empty / ready（DEFECT-01）。 */
  const listState = computed<'loading' | 'error' | 'empty' | 'ready'>(() => {
    if (loading.value) return 'loading'
    if (error.value) return 'error'
    if (isEmptyResult.value) return 'empty'
    return 'ready'
  })

  /**
   * 当前页分类建议（仅来自当前页，不是全库候选）。
   *
   * null/空分类归并为占位“未分类”标签且不可点击；数据库真实字符串“未分类”
   * 作为独立真实分类组，可点击并与占位组分开计数（DEFECT-02）。
   */
  const pageCategories = computed<CategorySuggestion[]>(() => {
    const groups = new Map<string, CategorySuggestion>()
    for (const article of items.value) {
      const raw = article.category
      const isPlaceholder = raw == null || raw === ''
      const key = isPlaceholder ? ' placeholder' : 'cat:' + raw
      const existing = groups.get(key)
      if (existing) {
        existing.count += 1
      } else {
        groups.set(key, {
          label: isPlaceholder ? '未分类' : raw,
          count: 1,
          selectable: !isPlaceholder,
        })
      }
    }
    return [...groups.values()]
  })

  /** 组装请求参数：keyword trim 后空白省略；category/status 清空省略；翻页保留条件。 */
  function buildRequestQuery() {
    const requestQuery: Record<string, string | number> = {
      offset: (page.value - 1) * query.limit,
      limit: query.limit,
    }
    const keyword = query.keyword.trim()
    if (keyword) {
      requestQuery.keyword = keyword
    }
    if (query.category) {
      requestQuery.category = query.category
    }
    if (query.status) {
      requestQuery.status = query.status
    }
    if (query.audience) {
      requestQuery.audience = query.audience
    }
    if (query.pageType) {
      requestQuery.pageType = query.pageType
    }
    if (query.revisionStatus) {
      requestQuery.revisionStatus = query.revisionStatus
    }
    return requestQuery
  }

  async function load() {
    const seq = ++requestSeq
    loading.value = true
    error.value = false
    // DEFECT-01：新请求开始即清空旧列表/统计，旧结果不得被当作当前结果展示
    items.value = []
    total.value = 0
    statsLoaded.value = false
    try {
      const { data } = await api.listKnowledgeArticles({
        query: buildRequestQuery() as ListKnowledgeArticlesData['query'],
      })
      if (seq !== requestSeq) {
        // 迟到响应：不落地、不清当前 loading（由最新请求负责收尾）
        return
      }
      if (data) {
        items.value = data.items
        total.value = data.total
        statsLoaded.value = true
      }
    } catch {
      if (seq !== requestSeq) {
        return
      }
      // 失败：保留空列表与 error 态，不回退到旧结果
      error.value = true
    } finally {
      if (seq === requestSeq) {
        loading.value = false
      }
    }
  }

  /** 搜索提交/筛选变更：回第一页重新加载。 */
  function search() {
    page.value = 1
    load()
  }

  /** 清空全部筛选：省略 keyword/category/status/audience/pageType 参数并回第一页。 */
  function clearFilters() {
    query.keyword = ''
    query.category = ''
    query.status = ''
    query.audience = ''
    query.pageType = ''
    query.revisionStatus = ''
    page.value = 1
    load()
  }

  /** 错误重试：保留当前输入（组件内存，不持久化），同条件重查。 */
  function retry() {
    load()
  }

  /** 翻页：保留筛选条件。 */
  function goToPage(nextPage: number) {
    page.value = nextPage
    load()
  }

  /** 本页分类建议点击：仅真实非空分类可筛选（占位“未分类”防御性拦截，DEFECT-02）。 */
  function applyCategorySuggestion(suggestion: CategorySuggestion) {
    if (!suggestion || !suggestion.selectable || !suggestion.label) {
      return
    }
    query.category = suggestion.label
    search()
  }

  return {
    loading,
    statsLoaded,
    error,
    items,
    total,
    page,
    query,
    isEmptyResult,
    listState,
    pageCategories,
    load,
    search,
    clearFilters,
    retry,
    goToPage,
    applyCategorySuggestion,
  }
}

/** 分析区可见性（仅 ROLE-001 显示热门分析 unavailable；002/003 不见统计管理内容）。 */
export function showAnalysisRegion(canManage: boolean): boolean {
  return canManage
}
