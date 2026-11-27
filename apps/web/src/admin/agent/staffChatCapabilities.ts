export type ChatToolId =
  | 'fin.bills.unpaid_query'
  | 'fin.bills.collection_summary'
  | 'fin.bills.query'
  | 'fin.arrears.query'
  | 'fin.charge_standard.query'
  | 'fin.collection.tasks'
  | 'ops.audit.query'
  | 'ops.approval.query'
  | 'ops.audit_exception.query'
  | 'ops.dashboard.overview'
  | 'kb.article.search'
  | 'wo.work_order.overview'
  | 'cs.conversation.overview'

export type ChatExampleIcon = 'bill' | 'chart' | 'clock' | 'bell'

export interface ChatExample {
  tool: ChatToolId
  tag: string
  icon: ChatExampleIcon
  prompt: string
}

const capabilityLabels: Record<ChatToolId, string> = {
  'fin.bills.unpaid_query': '未缴账单',
  'fin.bills.collection_summary': '收款汇总',
  'fin.bills.query': '账单明细',
  'fin.arrears.query': '欠费概况',
  'fin.charge_standard.query': '收费标准',
  'fin.collection.tasks': '催缴任务',
  'ops.audit.query': '审计概况',
  'ops.approval.query': '审批概况',
  'ops.audit_exception.query': '异常处置',
  'ops.dashboard.overview': '运营看板',
  'kb.article.search': '制度检索',
  'wo.work_order.overview': '工单概况',
  'cs.conversation.overview': '会话统计',
}

const capabilityDescriptions: Record<ChatToolId, string> = {
  'fin.bills.unpaid_query': '未缴物业费',
  'fin.bills.collection_summary': '按收款登记日期汇总的全费种实收金额',
  'fin.bills.query': '账单明细与应收/已收/未收金额',
  'fin.arrears.query': '欠费阶段分布与欠费摘要',
  'fin.charge_standard.query': '收费标准与已生效调价历史',
  'fin.collection.tasks': '催缴任务',
  'ops.audit.query': '审计概况',
  'ops.approval.query': '审批概况',
  'ops.audit_exception.query': '审计异常处置概况',
  'ops.dashboard.overview': '运营看板聚合指标与动态',
  'kb.article.search': '已发布制度修订版的标题、章节与摘要',
  'wo.work_order.overview': '工单概况与最近 7 天新建趋势',
  'cs.conversation.overview': '客服会话统计',
}

export const chatExamples: ChatExample[] = [
  { tool: 'fin.bills.unpaid_query', tag: '未缴查询', icon: 'bill', prompt: '3 月还有几个人没交物业费？' },
  { tool: 'fin.bills.collection_summary', tag: '实收统计', icon: 'chart', prompt: '按收款登记日期，3 月全部费种实收多少？' },
  { tool: 'fin.bills.query', tag: '账单明细', icon: 'bill', prompt: '2026 年 11 月的账单明细有哪些？' },
  { tool: 'fin.bills.unpaid_query', tag: '逾期筛查', icon: 'clock', prompt: '3 月逾期满 15 天的未缴账单有哪些？' },
  { tool: 'fin.arrears.query', tag: '欠费概况', icon: 'chart', prompt: '当前欠费 30 天以上的有多少？' },
  { tool: 'fin.charge_standard.query', tag: '收费标准', icon: 'bill', prompt: '现行物业费标准是多少？' },
  { tool: 'fin.collection.tasks', tag: '催缴进度', icon: 'bell', prompt: '查一下 3 月未缴账单对应的催缴任务进度' },
  { tool: 'ops.audit.query', tag: '审计概况', icon: 'chart', prompt: '最近一天有多少条审计失败记录？' },
  { tool: 'ops.approval.query', tag: '审批概况', icon: 'bell', prompt: '我当前有哪些待审批的请求？' },
  { tool: 'ops.audit_exception.query', tag: '异常处置', icon: 'clock', prompt: '当前有哪些未处理的审计异常？' },
  { tool: 'ops.dashboard.overview', tag: '运营看板', icon: 'chart', prompt: '今天运营有什么要关注的？' },
  { tool: 'kb.article.search', tag: '制度检索', icon: 'bell', prompt: '制度里关于装修押金怎么规定？' },
  { tool: 'wo.work_order.overview', tag: '工单概况', icon: 'chart', prompt: '今天有多少逾期工单？' },
  { tool: 'cs.conversation.overview', tag: '会话统计', icon: 'bell', prompt: '今天的会话积压和首次响应情况怎么样？' },
]

function knownTool(id: string): ChatToolId | undefined {
  return Object.prototype.hasOwnProperty.call(capabilityLabels, id) ? id as ChatToolId : undefined
}

export function visibleChatExamples(availableTools: readonly string[]): ChatExample[] {
  const available = new Set(availableTools)
  return chatExamples.filter(example => available.has(example.tool))
}

export function chatCapabilityTags(availableTools: readonly string[]): string[] {
  return availableTools.flatMap((id) => {
    const tool = knownTool(id)
    return tool ? [capabilityLabels[tool]] : []
  })
}

export function chatCapabilityDescription(availableTools: readonly string[]): string {
  const parts = availableTools.flatMap((id) => {
    const tool = knownTool(id)
    return tool ? [capabilityDescriptions[tool]] : []
  })
  return parts.length
    ? `可查询${parts.join('、')}。所有查询均实时读取当前权限内的业务数据。`
    : ''
}

export function role002WithoutChatTools(roles: readonly string[], availableTools: readonly string[]): boolean {
  return availableTools.length === 0 && roles.includes('ROLE-002')
}
