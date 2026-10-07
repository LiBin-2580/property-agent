import { listImportBatches, type ImportBatchHistoryPage } from '@property-agent/api-client'

/**
 * 导入批次历史加载逻辑（10.b，FR-ADM-012：仅 ROLE-001，PAGE-ADM-004 最近导入区域）。
 *
 * <p>纯逻辑模块（编码约定：可测试的数据装配），页面只负责渲染。
 * 查询失败呈现不可用/重试而非伪零；403 单独呈现无权限态；
 * items/total/statusCounts 均来自服务端同一响应，不做本地推算。</p>
 */

export type ImportHistoryState = 'loading' | 'ready' | 'unavailable' | 'forbidden'

export interface ImportHistoryView {
  state: ImportHistoryState
  /** 服务端响应；仅 ready 态非空。失败时保留 null，不显示旧数据或伪零。 */
  page: ImportBatchHistoryPage | null
  offset: number
  /** unavailable 态提供重试入口；forbidden 为授权边界，不提供重试。 */
  canRetry: boolean
  canPrev: boolean
  canNext: boolean
}

export const HISTORY_PAGE_SIZE = 20

const LOADING_VIEW: ImportHistoryView = {
  state: 'loading',
  page: null,
  offset: 0,
  canRetry: false,
  canPrev: false,
  canNext: false,
}

export function loadingHistoryView(): ImportHistoryView {
  return { ...LOADING_VIEW }
}

function isForbidden(err: unknown): boolean {
  if (err && typeof err === 'object') {
    const candidate = err as { status?: unknown; code?: unknown }
    return candidate.status === 403 || candidate.code === 'FORBIDDEN'
  }
  return false
}

/** 拉取历史分页（固定 createdAt DESC, id DESC；计数与 total 由服务端全量返回）。 */
export async function loadImportHistory(offset = 0): Promise<ImportHistoryView> {
  try {
    const { data } = await listImportBatches({ query: { offset, limit: HISTORY_PAGE_SIZE } })
    if (!data) {
      return { state: 'unavailable', page: null, offset, canRetry: true, canPrev: false, canNext: false }
    }
    return {
      state: 'ready',
      page: data,
      offset,
      canRetry: false,
      canPrev: offset > 0,
      canNext: offset + data.items.length < data.total,
    }
  } catch (err) {
    if (isForbidden(err)) {
      return { state: 'forbidden', page: null, offset, canRetry: false, canPrev: false, canNext: false }
    }
    return { state: 'unavailable', page: null, offset, canRetry: true, canPrev: false, canNext: false }
  }
}
