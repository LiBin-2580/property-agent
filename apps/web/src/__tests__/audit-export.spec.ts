import { describe, expect, it } from 'vitest'
import auditPageSource from '@/admin/audit/AuditEventPage.vue?raw'
import { errorMessage } from '@/shared/api/errors'
import {
  AUDIT_EXPORT_RANGE_MESSAGE,
  AUDIT_EXPORT_REQUIRED_MESSAGE,
  MAX_AUDIT_EXPORT_RANGE_MS,
  buildAuditExportBody,
  isCsvBlob,
  type AuditExportFilterInput,
} from '@/admin/audit/auditExport'

/**
 * TEST-OPS-005 前端：审计 CSV 导出状态与下载门禁。
 *
 * 覆盖导出时间范围校验、请求体与筛选一致、结束时刻右开转换、
 * 非 CSV 响应不触发下载，以及 400/401/403/422/500 错误码文案与组件接线。
 */

const NOW = Date.parse('2026-10-03T04:00:00Z')

const emptyFilters: AuditExportFilterInput = {
  businessDomain: '',
  actorType: '',
  riskLevel: '',
  result: '',
  actorId: '',
  action: '',
  objectType: '',
  objectId: '',
  correlationId: '',
}

const iso = (ms: number) => new Date(ms).toISOString()

describe('buildAuditExportBody', () => {
  it('缺起止时间时返回必填提示', () => {
    expect(buildAuditExportBody(emptyFilters, '', iso(NOW), NOW)).toEqual({
      ok: false,
      reason: 'required',
      message: AUDIT_EXPORT_REQUIRED_MESSAGE,
    })
    expect(buildAuditExportBody(emptyFilters, iso(NOW - 3600_000), '', NOW)).toMatchObject({
      ok: false,
      reason: 'required',
    })
  })

  it('起点不早于终点时拒绝', () => {
    const from = NOW - 1000

    const result = buildAuditExportBody(emptyFilters, iso(from), iso(from - 1000), NOW)

    expect(result).toMatchObject({ ok: false, reason: 'invalid', message: AUDIT_EXPORT_RANGE_MESSAGE })
  })

  it('起点不早于当前时间时拒绝', () => {
    const result = buildAuditExportBody(emptyFilters, iso(NOW), iso(NOW + 1000), NOW)

    expect(result).toMatchObject({ ok: false, reason: 'invalid' })
  })

  it('恰好 31 天允许，超一毫秒拒绝', () => {
    const from = NOW - MAX_AUDIT_EXPORT_RANGE_MS - 1000

    const allowed = buildAuditExportBody(
      emptyFilters,
      iso(from),
      iso(from + MAX_AUDIT_EXPORT_RANGE_MS - 1),
      NOW,
    )
    const rejected = buildAuditExportBody(
      emptyFilters,
      iso(from),
      iso(from + MAX_AUDIT_EXPORT_RANGE_MS),
      NOW,
    )

    expect(allowed.ok).toBe(true)
    expect(rejected).toMatchObject({ ok: false, reason: 'invalid' })
  })

  it('非法日期字符串被拒绝', () => {
    expect(buildAuditExportBody(emptyFilters, 'not-a-time', iso(NOW), NOW)).toMatchObject({
      ok: false,
      reason: 'invalid',
    })
  })

  it('结束时刻转为右开上界并序列化为 ISO 8601', () => {
    const from = NOW - 3600_000
    const to = NOW - 60_000

    const result = buildAuditExportBody(emptyFilters, iso(from), iso(to), NOW)

    expect(result.ok).toBe(true)
    if (!result.ok) return
    expect(result.body.from).toBe(iso(from))
    expect(new Date(result.body.to).getTime()).toBe(to + 1)
  })

  it('筛选与页面一致，未选字段不发送', () => {
    const from = NOW - 3600_000
    const to = NOW - 60_000
    const filters: AuditExportFilterInput = {
      businessDomain: 'AGENT',
      actorType: 'STAFF',
      riskLevel: 'L3',
      result: 'SUCCESS',
      actorId: 'aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa',
      action: 'TOOL_CALL',
      objectType: 'agent_run',
      objectId: 'bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb',
      correlationId: 'corr-1',
    }

    const result = buildAuditExportBody(filters, iso(from), iso(to), NOW)

    expect(result.ok).toBe(true)
    if (!result.ok) return
    expect(result.body).toMatchObject({
      businessDomain: 'AGENT',
      actorType: 'STAFF',
      riskLevel: 'L3',
      result: 'SUCCESS',
      actorId: filters.actorId,
      action: 'TOOL_CALL',
      objectType: 'agent_run',
      objectId: filters.objectId,
      correlationId: 'corr-1',
    })

    const blank = buildAuditExportBody(emptyFilters, iso(from), iso(to), NOW)
    expect(blank.ok).toBe(true)
    if (!blank.ok) return
    for (const value of Object.values(blank.body)) {
      expect(value).not.toBe('')
    }
  })
})

describe('isCsvBlob', () => {
  it('Blob 响应被视为可下载 CSV', () => {
    expect(isCsvBlob(new Blob(['\uFEFF"id"']))).toBe(true)
  })

  it('Problem Details 错误对象不触发下载', () => {
    expect(isCsvBlob({ type: 'urn:problem:export_limit_exceeded', status: 422, code: 'EXPORT_LIMIT_EXCEEDED' }))
      .toBe(false)
  })

  it('null、字符串与普通对象不触发下载', () => {
    expect(isCsvBlob(null)).toBe(false)
    expect(isCsvBlob(undefined)).toBe(false)
    expect(isCsvBlob('csv')).toBe(false)
    expect(isCsvBlob({ items: [] })).toBe(false)
  })
})

describe('导出错误状态文案', () => {
  const problem = (status: number, code: string) => ({ type: `urn:problem:${code.toLowerCase()}`, status, code })

  it('400 提示修正时间范围', () => {
    expect(errorMessage(problem(400, 'INVALID_EXPORT_RANGE'), '兜底')).toContain('31 天')
  })

  it('401 提示重新登录，403 提示无权限', () => {
    expect(errorMessage(problem(401, 'UNAUTHENTICATED'), '兜底')).toContain('登录')
    expect(errorMessage(problem(403, 'FORBIDDEN'), '兜底')).toContain('无权')
  })

  it('422 提示缩短区间或增加筛选', () => {
    expect(errorMessage(problem(422, 'EXPORT_LIMIT_EXCEEDED'), '兜底')).toContain('10,000')
  })

  it('500 提示导出失败兜底', () => {
    expect(errorMessage(problem(500, 'INTERNAL_ERROR'), '导出审计事件失败')).toContain('系统繁忙')
  })
})

describe('AuditEventPage 导出接线', () => {
  it('复用抽取后的纯逻辑构造请求体并校验', () => {
    expect(auditPageSource).toContain("from './auditExport'")
    expect(auditPageSource).toContain('buildAuditExportBody(filters.value')
  })

  it('loading 期间禁用重复提交', () => {
    expect(auditPageSource).toContain(':loading="exportLoading"')
    expect(auditPageSource).toContain(':disabled="exportLoading"')
    expect(auditPageSource).toContain('exportLoading.value = true')
    expect(auditPageSource).toContain('exportLoading.value = false')
  })

  it('导出响应按 Blob 解析', () => {
    expect(auditPageSource).toContain("parseAs: 'blob'")
  })

  it('仅当响应为 CSV Blob 时才触发下载', () => {
    const gate = auditPageSource.indexOf('if (!isCsvBlob(data))')
    const download = auditPageSource.indexOf('triggerCsvDownload(data)')

    expect(gate).toBeGreaterThan(-1)
    expect(download).toBeGreaterThan(gate)
  })

  it('导出入口仅对 ROLE-001 可见', () => {
    expect(auditPageSource).toContain("auth.hasAnyRole(['ROLE-001'])")
    expect(auditPageSource).toContain('导出 CSV')
  })
})
