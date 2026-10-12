import { describe, expect, it } from 'vitest'
import workOrderListSource from '@/admin/workorders/WorkOrderListPage.vue?raw'
import workOrderDetailSource from '@/admin/workorders/WorkOrderDetailPage.vue?raw'
import assignmentSource from '@/admin/workorders/useWorkOrderAssignment.ts?raw'
import agentControlSource from '@/admin/agent/AgentControlPage.vue?raw'

describe('管理端工单单笔操作契约', () => {
  it('创建只使用生成 Client 和可由两个管理角色读取的房屋查询', () => {
    expect(workOrderListSource).toMatch(/import \{[^}]*createWorkOrder[^}]*getWorkOrderStatistics[^}]*listUnits[^}]*listWorkOrders[^}]*\} from '@property-agent\/api-client'/)
    expect(workOrderListSource).toContain("listUnits({ query: { keyword: keyword.trim() || undefined, offset: 0, limit: 50 } })")
    expect(workOrderListSource).toContain("headers: { 'Idempotency-Key': createAttempt.value.key }")
    expect(workOrderListSource).toContain('body: createAttempt.value.body')
  })

  it('批量派单使用生成 Client、限制可选项并按项提交版本与理由', () => {
    expect(workOrderListSource).toContain('batchAssignWorkOrders')
    expect(workOrderListSource).toContain('getWorkOrderAssignmentBatch')
    expect(workOrderListSource).toContain("if (data.status === 'RUNNING') batchPollTimer")
    expect(workOrderListSource).toContain("order.status === 'PENDING_ASSIGNMENT' && order.riskLevel === 'NORMAL'")
    expect(workOrderListSource).toContain('itemIdempotencyKey: globalThis.crypto.randomUUID()')
    expect(workOrderListSource).toContain('version: order.version')
    expect(workOrderListSource).toContain('仅重试失败项')
    expect(workOrderListSource).not.toContain('repairerId:')
    expect(agentControlSource).toContain('批量派单批次 {{ truncatedId(row.correlationId) }}')
    expect(agentControlSource).toContain('人工 {{ row.manualRetryCount }}/{{ row.manualRetryLimit }}')
  })

  it('创建请求未确认时锁定原内容并用同一幂等键安全重试', () => {
    expect(workOrderListSource).toContain('const createFieldsLocked = computed(() => createAttempt.value !== null')
    expect(workOrderListSource).toContain('createAttempt.value ||= { key: globalThis.crypto.randomUUID(), body }')
    expect(workOrderListSource).toContain('使用相同请求重试')
    expect(workOrderListSource).toContain('1[3-9]\\d{9}')
  })

  it('人工派单使用候选接口、生成 Client 和完整冻结请求', () => {
    expect(assignmentSource).toContain('listWorkOrderRepairerCandidates()')
    expect(assignmentSource).toContain('assignWorkOrder({')
    expect(assignmentSource).toContain("headers: { 'Idempotency-Key': proposed.key, 'If-Match': proposed.version }")
    expect(assignmentSource).toContain('body: proposed.body')
    expect(workOrderDetailSource).toContain('filterable')
    expect(workOrderDetailSource).toContain('使用原请求安全重试')
  })

  it('遇到 409 刷新详情并要求重新确认，不自动再次派单', () => {
    expect(assignmentSource).toContain('problem?.status === 409')
    expect(assignmentSource).toContain('await options.reload()')
    expect(assignmentSource.match(/assignWorkOrder\(\{/g)).toHaveLength(1)
  })
})
