import { describe, expect, it } from 'vitest'
import auditEventPageSource from '@/admin/audit/AuditEventPage.vue?raw'
import exceptionPageSource from '@/admin/audit/AuditExceptionCasesPage.vue?raw'
import adminLayoutSource from '@/layouts/AdminLayout.vue?raw'
import routerSource from '@/router/index.ts?raw'
import { errorMessage, isStateOrVersionConflict } from '@/shared/api/errors'

/**
 * TEST-OPS-006 前端：审计异常 Case 建案入口、队列筛选、状态动作、
 * 冲突保留输入不自动重放、ROLE-001 门禁。
 */
describe('审计事件详情的建案入口', () => {
  it('仅 ROLE-001 显示建案按钮并调用生成 Client', () => {
    expect(auditEventPageSource).toContain('创建处置 Case')
    expect(auditEventPageSource).toContain('createAuditExceptionCase({ path: { eventId: event.id } })')
    expect(auditEventPageSource).toContain('v-if="canExport"')
    expect(auditEventPageSource).toContain("auth.hasAnyRole(['ROLE-001'])")
  })

  it('重复或并发创建跳转既有 Case', () => {
    expect(auditEventPageSource).toContain("name: 'admin-audit-exceptions'")
    expect(auditEventPageSource).toContain('query: { caseId: data.id }')
  })

  it('建案期间禁用重复提交', () => {
    expect(auditEventPageSource).toContain(':loading="caseSubmitting"')
    expect(auditEventPageSource).toContain(':disabled="caseSubmitting"')
    expect(auditEventPageSource).toContain('if (caseSubmitting.value) return')
  })
})

describe('审计异常处置队列与详情', () => {
  it('路由与导航项仅 ROLE-001', () => {
    expect(routerSource).toContain("path: 'audit-exceptions'")
    expect(routerSource).toContain("component: () => import('@/admin/audit/AuditExceptionCasesPage.vue')")
    expect(routerSource).toContain("meta: { roles: ['ROLE-001'] }")
    expect(adminLayoutSource).toContain("showAuditExceptions = auth.hasAnyRole(['ROLE-001'])")
    expect(adminLayoutSource).toContain('index="/admin/audit-exceptions"')
  })

  it('所有更新命令都带当前版本的 If-Match', () => {
    expect(exceptionPageSource).toContain('String(detail.value.version)')
    expect(exceptionPageSource).toContain("headers: { 'If-Match': version }")
    expect(exceptionPageSource).toContain('claimAuditExceptionCase')
    expect(exceptionPageSource).toContain('reassignAuditExceptionCase')
    expect(exceptionPageSource).toContain('closeAuditExceptionCase')
    expect(exceptionPageSource).toContain('reopenAuditExceptionCase')
  })

  it('冲突时保留填写内容、刷新详情且不自动重放', () => {
    expect(exceptionPageSource).toContain('isStateOrVersionConflict(error)')
    expect(exceptionPageSource).toContain('请基于最新版本重试')
    expect(exceptionPageSource).not.toContain('retry(')

    // 冲突分支必须用 preserveForm 刷新详情，不能重置动作表单（回归防护）
    const conflictAt = exceptionPageSource.indexOf('isStateOrVersionConflict(error)')
    const conflictBranch = exceptionPageSource.slice(conflictAt, conflictAt + 400)
    expect(conflictBranch).toContain('openDetail(caseId, { preserveForm: true })')

    // 表单重置只允许在不保留时发生
    expect(exceptionPageSource).toContain('if (!options.preserveForm)')
    expect(exceptionPageSource).toContain('function resetActionForm()')
  })

  it('动作按当前状态与归属显示', () => {
    expect(exceptionPageSource).toContain("detail.value?.status === 'OPEN' && !detail.value?.assigneeActorId")
    expect(exceptionPageSource).toContain("detail.value.status === 'OPEN' || detail.value.status === 'IN_PROGRESS'")
    expect(exceptionPageSource).toContain("detail.value?.status === 'CLOSED'")
    expect(exceptionPageSource).toContain('已修复')
    expect(exceptionPageSource).toContain('误报')
  })

  it('队列支持状态、未分派与处理人筛选且互斥', () => {
    expect(exceptionPageSource).toContain('status: statusFilter.value || undefined')
    expect(exceptionPageSource).toContain('unassigned: unassignedOnly.value')
    expect(exceptionPageSource).toContain('assigneeActorId: unassignedOnly.value ? undefined')
  })

  it('原因长度按 1–500 校验且不提供删除/批量入口', () => {
    expect(exceptionPageSource).toContain('codePoints < 1 || codePoints > 500')
    expect(exceptionPageSource).toContain('请勿填写姓名、手机号等个人信息')
    expect(exceptionPageSource).not.toContain('批量')
    expect(exceptionPageSource).not.toContain('删除')
  })

  it('详情通过既有审计查询读取时间线，不渲染源事件 context', () => {
    expect(exceptionPageSource).toContain("objectType: 'exception_case'")
    expect(exceptionPageSource).toContain('listAuditEvents(')
    expect(exceptionPageSource).not.toContain('.context')
  })
})

describe('冲突与错误码文案', () => {
  const problem = (status: number, code: string) => ({ type: `urn:problem:${code.toLowerCase()}`, status, code })

  it('可辨识版本与状态冲突', () => {
    expect(isStateOrVersionConflict(problem(409, 'VERSION_CONFLICT'))).toBe(true)
    expect(isStateOrVersionConflict(problem(409, 'STATE_CONFLICT'))).toBe(true)
    expect(errorMessage(problem(409, 'VERSION_CONFLICT'), '兜底')).toContain('刷新')
  })

  it('403/404 有稳定中文文案', () => {
    expect(errorMessage(problem(403, 'FORBIDDEN'), '兜底')).toContain('无权')
    expect(errorMessage(problem(404, 'NOT_FOUND'), '兜底')).toContain('不存在')
  })
})
