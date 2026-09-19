import { describe, expect, it } from 'vitest'
import { agentDecisionPath, hasAgentDecision, type DecisionDetail } from '@/admin/workorders/workOrderDecision'

const detail = (overrides: Partial<DecisionDetail> = {}): DecisionDetail => ({
  classifiedAt: '2026-09-19T08:30:00Z',
  recommendationReason: '技能匹配',
  recommendedRepairerId: 'repairer-1',
  classificationConfidence: 0.93,
  l3Reason: null,
  riskLevel: 'NORMAL',
  timeline: [],
  ...overrides,
})

describe('repair Agent decision presentation', () => {
  it('does not mistake a recommendation for an executed L1 decision', () => {
    expect(agentDecisionPath(detail())).toBe('已分类，等待执行')
  })

  it('uses persisted approval and assignment facts for the execution path', () => {
    expect(agentDecisionPath(detail({
      timeline: [{ action: 'APPROVAL_REQUESTED', actorType: 'AGENT' }],
    }))).toBe('L2 人工审批')
    expect(agentDecisionPath(detail({
      timeline: [{ action: 'ASSIGNED', actorType: 'AGENT' }],
    }))).toBe('L1 自动派单')
  })

  it('uses the latest decision event instead of a stale historical approval', () => {
    expect(agentDecisionPath(detail({ timeline: [
      { action: 'APPROVAL_REQUESTED', actorType: 'AGENT' },
      { action: 'ASSIGNED', actorType: 'AGENT' },
    ] }))).toBe('L1 自动派单')
    expect(agentDecisionPath(detail({ timeline: [
      { action: 'ASSIGNED', actorType: 'AGENT' },
      { action: 'APPROVAL_REQUESTED', actorType: 'AGENT' },
    ] }))).toBe('L2 人工审批')
  })

  it('stops presenting a rejected assignment as the current decision', () => {
    expect(agentDecisionPath(detail({ timeline: [
      { action: 'ASSIGNED', actorType: 'AGENT' },
      { action: 'ASSIGNMENT_REJECTED', actorType: 'STAFF' },
    ] }))).toBe('派单已拒绝，等待重新决策')
    expect(agentDecisionPath(detail({ timeline: [
      { action: 'ASSIGNED', actorType: 'AGENT' },
      { action: 'ASSIGNMENT_REJECTED', actorType: 'STAFF' },
      { action: 'CLASSIFIED', actorType: 'AGENT' },
    ] }))).toBe('已分类，等待执行')
  })

  it('routes mandatory risk and confidence conditions without inventing execution', () => {
    expect(agentDecisionPath(detail({ riskLevel: 'L3_RISK', l3Reason: '燃气泄漏' }))).toBe('L3 人工处理')
    expect(agentDecisionPath(detail({ classificationConfidence: 0.8 }))).toBe('已分类，等待 L2 审批')
    expect(hasAgentDecision(detail({ classifiedAt: null, recommendationReason: null,
      recommendedRepairerId: null, classificationConfidence: 0.8 }))).toBe(true)
  })
})
