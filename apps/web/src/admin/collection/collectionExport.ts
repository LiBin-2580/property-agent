import type { CollectionTaskStatus } from '@property-agent/api-client'

/**
 * PAGE-COL-001 催缴数据导出纯逻辑（P016-B05-28，FR-COL-015）。
 *
 * <p>不挂载组件即可验证导出日期校验、请求体构造与"非 CSV 响应不触发下载"的门禁，
 * 与审计导出（auditExport.ts）语义对齐：日期为上海自然日含两端，跨度不超过 31 天。</p>
 */

export interface CollectionExportFilterInput {
  status: CollectionTaskStatus | ''
  stage: 0 | 1 | 7 | 15 | 30 | ''
}

/** 与生成 Client `exportCollectionTasks` 请求体结构一致。 */
export interface CollectionExportBody {
  createdFrom: string
  createdTo: string
  status?: CollectionTaskStatus
  stage?: 0 | 1 | 7 | 15 | 30
}

export type CollectionExportRangeCheck =
  | { ok: true; body: CollectionExportBody }
  | { ok: false; reason: 'required' | 'invalid'; message: string }

/** 服务端上限：起止日期含两端共不超过 31 个自然日（跨度 ≤30 天）。 */
export const MAX_COLLECTION_EXPORT_SPAN_DAYS = 30

export const COLLECTION_EXPORT_REQUIRED_MESSAGE = '请先填写导出起止日期'
export const COLLECTION_EXPORT_RANGE_MESSAGE =
  '导出日期范围无效：起点不得晚于终点，且起止跨度不超过 31 天'

/** 解析 YYYY-MM-DD 为 UTC 自然日毫秒；要求严格格式（不接受空白），非法格式或不存在日期返回 NaN。 */
export function parseNaturalDay(value: string): number {
  const match = /^(\d{4})-(\d{2})-(\d{2})$/.exec(value)
  if (!match) return Number.NaN
  const ms = Date.UTC(Number(match[1]), Number(match[2]) - 1, Number(match[3]))
  const date = new Date(ms)
  return date.getUTCFullYear() === Number(match[1])
    && date.getUTCMonth() === Number(match[2]) - 1
    && date.getUTCDate() === Number(match[3])
    ? ms
    : Number.NaN
}

/**
 * 构造导出请求体。
 *
 * <p>日期均为上海自然日字符串（YYYY-MM-DD），与列表查询语义一致；
 * 状态空串表示使用服务端默认 ACTIVE；阶段空串表示不筛选。</p>
 */
export function buildCollectionExportBody(
  filters: CollectionExportFilterInput,
  createdFrom: string,
  createdTo: string,
): CollectionExportRangeCheck {
  if (!createdFrom || !createdTo) {
    return { ok: false, reason: 'required', message: COLLECTION_EXPORT_REQUIRED_MESSAGE }
  }
  const start = parseNaturalDay(createdFrom)
  const end = parseNaturalDay(createdTo)
  const dayMs = 24 * 60 * 60 * 1000
  const spanDays = (end - start) / dayMs
  if (!Number.isFinite(start) || !Number.isFinite(end)
    || start > end || spanDays > MAX_COLLECTION_EXPORT_SPAN_DAYS) {
    return { ok: false, reason: 'invalid', message: COLLECTION_EXPORT_RANGE_MESSAGE }
  }
  return {
    ok: true,
    body: {
      createdFrom,
      createdTo,
      status: filters.status || undefined,
      stage: filters.stage === '' ? undefined : filters.stage,
    },
  }
}

/** 只有真正的 CSV 文件才允许触发下载；Problem Details 等错误体一律不落盘。 */
export function isCsvBlob(data: unknown): data is Blob {
  return data instanceof Blob
}

/** 成功路径唯一的下载动作；仅在 {@link isCsvBlob} 通过后调用。 */
export function triggerCsvDownload(data: Blob, filename: string): void {
  const url = URL.createObjectURL(data)
  const link = document.createElement('a')
  link.href = url
  link.download = filename
  document.body.append(link)
  link.click()
  link.remove()
  window.setTimeout(() => URL.revokeObjectURL(url), 1000)
}
