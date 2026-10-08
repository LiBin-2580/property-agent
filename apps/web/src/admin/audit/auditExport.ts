import type { AuditActorType, BusinessDomain, RiskLevel } from '@property-agent/api-client'

/**
 * PAGE-AUDIT-001 审计导出纯逻辑（P016-B02-C10）。
 *
 * <p>从 AuditEventPage.vue 抽取，便于不挂载组件即可验证导出范围校验、
 * 请求体构造与"非 CSV 响应不触发下载"的门禁。</p>
 */

/** 导出使用的当前筛选（与页面 filters 形状一致，空串表示未选）。 */
export interface AuditExportFilterInput {
  businessDomain: BusinessDomain | ''
  actorType: AuditActorType | ''
  riskLevel: RiskLevel | ''
  result: 'SUCCESS' | 'FAILURE' | 'REJECTED' | ''
  actorId: string
  action: string
  objectType: string
  objectId: string
  correlationId: string
}

/** 与生成 Client `exportAuditEvents` 请求体结构一致。 */
export interface AuditExportBody {
  from: string
  to: string
  businessDomain?: BusinessDomain
  objectType?: string
  objectId?: string
  actorType?: AuditActorType
  actorId?: string
  action?: string
  riskLevel?: RiskLevel
  result?: 'SUCCESS' | 'FAILURE' | 'REJECTED'
  correlationId?: string
}

export type AuditExportRangeCheck =
  | { ok: true; body: AuditExportBody }
  | { ok: false; reason: 'required' | 'invalid'; message: string }

/** 服务端上限：请求跨度不超过 31×24 小时。 */
export const MAX_AUDIT_EXPORT_RANGE_MS = 31 * 24 * 60 * 60 * 1000

export const AUDIT_EXPORT_REQUIRED_MESSAGE = '请先填写导出起止时间'
export const AUDIT_EXPORT_RANGE_MESSAGE = '时间范围无效：起点须早于终点和当前时间，且范围不超过 31 天'

/**
 * 构造导出请求体。
 *
 * <p>页面"至"控件含义为"包含所选时刻"，导出 API 上界右开，
 * 因此结束时间 +1ms 转成右开；未选筛选字段不发送。</p>
 *
 * @param now 客户端当前毫秒时间戳；起点须早于它，避免导出未来区间
 */
export function buildAuditExportBody(
  filters: AuditExportFilterInput,
  from: string,
  to: string,
  now: number,
): AuditExportRangeCheck {
  if (!from || !to) {
    return { ok: false, reason: 'required', message: AUDIT_EXPORT_REQUIRED_MESSAGE }
  }
  const start = new Date(from)
  const endExclusive = new Date(new Date(to).getTime() + 1)
  const range = endExclusive.getTime() - start.getTime()
  if (
    !Number.isFinite(start.getTime()) ||
    !Number.isFinite(endExclusive.getTime()) ||
    range <= 0 ||
    range > MAX_AUDIT_EXPORT_RANGE_MS ||
    start.getTime() >= now
  ) {
    return { ok: false, reason: 'invalid', message: AUDIT_EXPORT_RANGE_MESSAGE }
  }
  return {
    ok: true,
    body: {
      from: start.toISOString(),
      to: endExclusive.toISOString(),
      businessDomain: filters.businessDomain || undefined,
      objectType: filters.objectType || undefined,
      objectId: filters.objectId || undefined,
      actorType: filters.actorType || undefined,
      actorId: filters.actorId || undefined,
      action: filters.action || undefined,
      riskLevel: filters.riskLevel || undefined,
      result: filters.result || undefined,
      correlationId: filters.correlationId || undefined,
    },
  }
}

/**
 * 只有真正的 CSV 文件才允许触发下载。
 *
 * <p>Problem Details 错误响应、意外 JSON 或空值一律不构成可下载文件，
 * 防止把错误体当作 CSV 落盘。</p>
 */
export function isCsvBlob(data: unknown): data is Blob {
  return data instanceof Blob
}

/** 成功路径唯一的下载动作；仅在 {@link isCsvBlob} 通过后调用。 */
export function triggerCsvDownload(data: Blob, filename = 'audit-events.csv'): void {
  const url = URL.createObjectURL(data)
  const link = document.createElement('a')
  link.href = url
  link.download = filename
  document.body.append(link)
  link.click()
  link.remove()
  window.setTimeout(() => URL.revokeObjectURL(url), 1000)
}
