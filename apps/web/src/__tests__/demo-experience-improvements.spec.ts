import { describe, expect, it } from 'vitest'
import agentControlSource from '@/admin/agent/AgentControlPage.vue?raw'
import conversationListSource from '@/admin/customerservice/ConversationListPage.vue?raw'
import workOrderDetailSource from '@/admin/workorders/WorkOrderDetailPage.vue?raw'
import workOrderDecisionSource from '@/admin/workorders/workOrderDecision.ts?raw'
import generatedTypesSource from '../../../../packages/api-client/src/generated/types.gen.ts?raw'
import bashSource from '../../../../scripts/reset-demo.sh?raw'
import seedSource from '../../../../scripts/seed-demo.sql?raw'
import powershellSource from '../../../../scripts/reset-demo.ps1?raw'

describe('M9 demo reset safety', () => {
  it('requires explicit confirmation and fails the seed transaction atomically', () => {
    expect(bashSource).toContain('DEMO_RESET_CONFIRM')
    expect(bashSource).toContain('ON_ERROR_STOP=1')
    expect(bashSource).toContain('--single-transaction')
    expect(seedSource).not.toContain('SET session_replication_role')
  })

  it('resets all volatile workflow, Agent, audit and session state', () => {
    for (const table of [
      'agent_run', 'agent_control', 'work_item', 'failed_task', 'approval_request',
      'workflow_task', 'idempotency_record', 'audit_event', 'spring_session',
    ]) {
      expect(seedSource).toContain(table)
    }
  })

  it('provides a Windows entry point and waits for the Agent Runtime', () => {
    expect(powershellSource).toContain('start-dev.ps1')
    expect(powershellSource).toContain('DEMO_RESET_CONFIRM')
    expect(powershellSource).toContain("Test-Port 5173 'localhost'")
    expect(bashSource).toContain('8081/healthz')
    expect(bashSource).toContain('http://localhost:5173')
  })
})

describe('M9 Agent decision visibility', () => {
  it('exposes decision fields in the generated internal detail type and renders a decision card', () => {
    for (const field of [
      'recommendedRepairerId', 'recommendedRepairerName', 'recommendationReason',
      'classificationConfidence', 'l3Reason', 'classifiedAt',
    ]) {
      expect(generatedTypesSource).toContain(field)
      expect(`${workOrderDetailSource}\n${workOrderDecisionSource}`).toContain(field)
    }
    expect(workOrderDetailSource).toContain('Agent 决策')
    expect(workOrderDetailSource).toContain('决策/执行记录')
  })
})

describe('P016 work-order reopen confirmation wiring', () => {
  it('uses the existing confirmation API with the current version and reloads after success or conflict', () => {
    expect(workOrderDetailSource).toContain('confirmWorkOrderReopen')
    expect(workOrderDetailSource).toContain("headers:{'If-Match':detail.value.version||'0'}")
    expect(workOrderDetailSource).toContain('body:{approved:true}')
    expect(workOrderDetailSource).toContain("ElMessage.success('工单已重开');await load()")
    expect(workOrderDetailSource).toContain("if(stateConflict(e)){await load();ElMessage.error('工单状态已变化，请重试')")
    expect(workOrderDetailSource).toContain('canConfirmWorkOrderReopen(detail.status, detail.reopenRequested, auth.user?.roles || [])')
    expect(workOrderDetailSource).toContain(':loading="reopenSubmitting"')
    expect(workOrderDetailSource).not.toContain('approved:false')
    expect(workOrderDetailSource).not.toContain('驳回重开')
  })
})

describe('M9 governance usability', () => {
  it('uses permission-aware object selection instead of an editable UUID input', () => {
    expect(agentControlSource).toContain('loadScopeOptionPage')
    expect(agentControlSource).toContain('<el-select')
    expect(agentControlSource).toContain('<el-pagination')
    expect(agentControlSource).toContain('onScopeOptionSearch')
    expect(agentControlSource).toContain('v-model="pauseForm.scopeId"')
    expect(agentControlSource).not.toContain('placeholder="输入对象 UUID"')
  })

  it('explains conversation business states and handles PAUSED defensively', () => {
    expect(conversationListSource).toContain('状态说明')
    expect(conversationListSource).toContain('收到业主新消息后回到“待处理”')
    expect(conversationListSource).toContain("PAUSED: '已暂停'")
  })
})
