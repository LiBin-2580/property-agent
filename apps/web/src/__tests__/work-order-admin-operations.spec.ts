import { describe, expect, it } from 'vitest'
import workOrderListSource from '@/admin/workorders/WorkOrderListPage.vue?raw'
import workOrderDetailSource from '@/admin/workorders/WorkOrderDetailPage.vue?raw'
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

  it('派单沿用详情推荐人和服务端风险门禁，不发送维修人员选择值', () => {
    expect(workOrderDetailSource).toContain('assignWorkOrder({')
    expect(workOrderDetailSource).toContain("headers: { 'Idempotency-Key': attempt.key, 'If-Match': attempt.version }")
    expect(workOrderDetailSource).toContain('body: { reason: attempt.reason }')
    expect(workOrderDetailSource).not.toContain('repairerId:')
    expect(workOrderDetailSource).toContain("response?.status === 202\n      ? '已进入审批或人工处理流程'")
    expect(workOrderDetailSource).toContain("response?.status === 200\n        ? '工单已派单'")
  })

  it('遇到 409 刷新详情并要求重新确认，不自动再次派单', () => {
    expect(workOrderDetailSource).toContain('if (isHttpConflict(error) || stateConflict(error))')
    expect(workOrderDetailSource).toContain("await load()\n      ElMessage.error('工单状态、版本或维修人员已变化；已刷新详情，请重新确认后再操作')")
    expect(workOrderDetailSource.match(/assignWorkOrder\(\{/g)).toHaveLength(1)
  })
})
