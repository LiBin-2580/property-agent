import { describe, expect, it } from 'vitest'
import {
  chatCapabilityDescription,
  chatCapabilityTags,
  role002WithoutChatTools,
  visibleChatExamples,
} from './staffChatCapabilities'

const role001Tools = [
  'fin.bills.unpaid_query',
  'fin.bills.collection_summary',
  'fin.bills.query',
  'fin.arrears.query',
  'fin.charge_standard.query',
  'fin.collection.tasks',
  'ops.audit.query',
  'ops.approval.query',
  'ops.audit_exception.query',
  'ops.dashboard.overview',
  'kb.article.search',
  'wo.work_order.overview',
  'cs.conversation.overview',
]

const role003Tools = [
  'fin.bills.unpaid_query',
  'fin.bills.collection_summary',
  'fin.bills.query',
  'fin.arrears.query',
  'fin.charge_standard.query',
  'fin.collection.tasks',
  'ops.approval.query',
  'kb.article.search',
]

const role002Tools = ['kb.article.search', 'wo.work_order.overview', 'cs.conversation.overview']

describe('staff chat capabilities', () => {
  it('shows every tool, example and capability to the manager', () => {
    expect(chatCapabilityTags(role001Tools)).toEqual([
      '未缴账单', '收款汇总', '账单明细', '欠费概况', '收费标准', '催缴任务',
      '审计概况', '审批概况', '异常处置', '运营看板', '制度检索', '工单概况', '会话统计',
    ])
    expect(visibleChatExamples(role001Tools)).toHaveLength(14)
    const description = chatCapabilityDescription(role001Tools)
    expect(description).toContain('审计异常处置概况')
    expect(description).toContain('工单概况')
    expect(description).toContain('客服会话统计')
    expect(description).toContain('所有查询均实时读取当前权限内的业务数据。')
  })

  it('shows knowledge search, work order, and conversation tools to customer service', () => {
    expect(chatCapabilityTags(role002Tools)).toEqual(['制度检索', '工单概况', '会话统计'])
    expect(visibleChatExamples(role002Tools).map(example => example.tag)).toEqual([
      '制度检索', '工单概况', '会话统计',
    ])
    expect(role002WithoutChatTools(['ROLE-002'], role002Tools)).toBe(false)
  })

  it('merges finance and customer service tools for a multi-role account', () => {
    const unionTools = Array.from(new Set([...role003Tools, ...role002Tools]))
    expect(chatCapabilityTags(unionTools)).toEqual([
      '未缴账单', '收款汇总', '账单明细', '欠费概况', '收费标准', '催缴任务',
      '审批概况', '制度检索', '工单概况', '会话统计',
    ])
  })

  it('hides audit and exception entries from finance while exposing knowledge search', () => {
    expect(chatCapabilityTags(role003Tools)).toEqual([
      '未缴账单', '收款汇总', '账单明细', '欠费概况', '收费标准', '催缴任务',
      '审批概况', '制度检索',
    ])
    expect(visibleChatExamples(role003Tools).map(example => example.tag)).toEqual([
      '未缴查询', '实收统计', '账单明细', '逾期筛查', '欠费概况', '收费标准',
      '催缴进度', '审批概况', '制度检索',
    ])
    const description = chatCapabilityDescription(role003Tools)
    expect(description).toContain('已发布制度修订版的标题、章节与摘要')
    expect(description).not.toContain('审计')
    expect(description).not.toContain('异常处置')
  })

  it('renders nothing without tools', () => {
    expect(chatCapabilityTags([])).toEqual([])
    expect(visibleChatExamples([])).toEqual([])
    expect(chatCapabilityDescription([])).toBe('')
  })

  it('ignores unknown tool ids instead of failing', () => {
    expect(chatCapabilityTags(['fin.unknown.query', 'fin.bills.unpaid_query'])).toEqual(['未缴账单'])
    expect(visibleChatExamples(['fin.unknown.query', 'fin.bills.unpaid_query'])).toHaveLength(2)
    expect(chatCapabilityDescription(['fin.unknown.query'])).toBe('')
    expect(chatCapabilityTags(['constructor', '__proto__', 'toString'])).toEqual([])
    expect(visibleChatExamples(['constructor'])).toEqual([])
  })

  it('only offers the dispatch entry to customer service without tools', () => {
    expect(role002WithoutChatTools(['ROLE-002'], [])).toBe(true)
    expect(role002WithoutChatTools(['ROLE-002'], role003Tools)).toBe(false)
    expect(role002WithoutChatTools(['ROLE-001'], [])).toBe(false)
  })
})
