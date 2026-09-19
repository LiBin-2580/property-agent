import type { WorkOrderDetailResponse } from '@property-agent/api-client'

type DecisionEvent = Pick<WorkOrderDetailResponse['timeline'][number], 'action' | 'actorType' | 'approvalRequestId'>

export type DecisionDetail = Pick<
  WorkOrderDetailResponse,
  'classifiedAt' | 'recommendationReason' | 'recommendedRepairerId' |
  'classificationConfidence' | 'l3Reason' | 'riskLevel'
> & { timeline?: DecisionEvent[] }

export function hasAgentDecision(detail: DecisionDetail | null): boolean {
  return !!detail && [
    detail.classifiedAt,
    detail.recommendationReason,
    detail.recommendedRepairerId,
    detail.classificationConfidence,
    detail.l3Reason,
  ].some((value) => value !== null && value !== undefined && value !== '')
}

/**
 * 仅按已落库事实展示当前路径，避免把“推荐人员”误当成已经选择 AUTO_ASSIGN。
 */
export function agentDecisionPath(detail: DecisionDetail | null): string {
  if (!detail || !hasAgentDecision(detail)) return '等待 Agent 决策'
  if (detail.riskLevel === 'L3_RISK') return 'L3 人工处理'

  const events = detail.timeline ?? []
  for (let index = events.length - 1; index >= 0; index -= 1) {
    const event = events[index]
    if (!event) continue
    if (event.action === 'CLASSIFIED') break
    if (event.action === 'ASSIGNMENT_REJECTED') return '派单已拒绝，等待重新决策'
    if (event.action === 'APPROVAL_REQUESTED') return 'L2 人工审批'
    if (event.action !== 'ASSIGNED') continue
    if (event.approvalRequestId) return 'L2 人工审批'
    if (event.actorType === 'AGENT') return 'L1 自动派单'
    return '人工派单'
  }
  if (detail.riskLevel === 'EMERGENCY'
    || (detail.classificationConfidence != null && Number(detail.classificationConfidence) < 0.85)) {
    return '已分类，等待 L2 审批'
  }
  return '已分类，等待执行'
}
