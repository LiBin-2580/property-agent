import { computed, reactive, ref } from 'vue'
import {
  listKnowledgeArticles,
  type KnowledgeArticleResponse,
  type KnowledgeArticleStatus,
  type ListKnowledgeArticlesData,
} from '@property-agent/api-client'

/**
 * 知识列表搜索行为模块（P016-B04 11.b，FR-CS-012/BR-035、PAGE-KB-001）。
 *
 * 组件通过 {@link useKnowledgeSearch} 接线；本模块承载可观察行为：
 * keyword/category/status/分页组合请求、keyword trim 与空白等同未提供、
 * 清空筛选回第一页、翻页保留条件、请求序号迟到保护、loading/empty/error/retry 分离、
 * 重试保留输入且不持久化（keyword 仅组件内存，不进 URL/router/localStorage）。
 */

export interface KnowledgeListQuery {
  keyword: string
  category: string
  status: KnowledgeArticleStatus | ''
  offset: number
  limit: number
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
    offset: 0,
    limit: 20,
  })

  /** 请求序号：仅最新请求的响应可落地（防逆序迟到覆盖）。 */
  let requestSeq = 0

  const isEmptyResult = computed(() => statsLoaded.value && !error.value && total.value === 0)

  /** 当前页分类建议（仅来自当前页，不是全库候选）。 */
  const pageCategories = computed(() => {
    const counts = new Map<string, number>()
    for (const article of items.value) {
      const category = article.category || '未分类'
      counts.set(category, (counts.get(category) ?? 0) + 1)
    }
    return [...counts.entries()].map(([label, count]) => ({ label, count }))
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
    return requestQuery
  }

  async function load() {
    const seq = ++requestSeq
    loading.value = true
    error.value = false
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

  /** 清空全部筛选：省略 keyword/category/status 参数并回第一页。 */
  function clearFilters() {
    query.keyword = ''
    query.category = ''
    query.status = ''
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

  /** 本页分类建议点击：填入精确分类输入（建议仅来自当前页）。 */
  function applyCategorySuggestion(label: string) {
    query.category = label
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
