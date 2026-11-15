import {
  queryStaffAssistant,
  type StaffAssistantAnchor,
  type StaffAssistantFilters,
  type StaffAssistantQuery,
} from '@property-agent/api-client'

export async function runStaffAssistantQuery(body: StaffAssistantQuery, signal: AbortSignal) {
  const { data } = await queryStaffAssistant({ body, signal, throwOnError: true })
  if (!data) throw new Error('Assistant query response is empty')
  return data
}

export function queryAnchor(value?: { tool?: string; filters?: StaffAssistantFilters }): StaffAssistantAnchor | undefined {
  return value?.tool && value.filters ? { tool: value.tool, filters: value.filters } : undefined
}

const TOOL_NAMES: Record<string, string> = {
  billing_unpaid_people: '欠费人数与清单',
  billing_arrears: '欠费账单',
  billing_bills: '账单列表',
  bill_detail: '账单详情',
  bill_with_collection: '账单详情',
  customer_service_bill: '账单概要',
  billing_payment: '缴费记录',
  collection_rate: '收缴统计',
  billing_trend: '收款趋势',
  billing_standards: '收费标准',
  collection_tasks: '催缴任务',
  collection_task_detail: '催缴任务详情',
  collection_tasks_for_bill: '关联催缴任务',
  collection_reminders: '催缴提醒',
  payment_promises: '缴费承诺',
  service_disputes: '服务争议',
  work_orders: '维修工单',
  work_order_detail: '维修工单详情',
  work_order_statistics: '工单统计',
  repairer_candidates: '可派单维修人员',
  conversations: '客服对话',
  conversation_detail: '客服对话详情',
  conversation_statistics: '客服对话统计',
  published_knowledge: '已发布知识',
  community: '小区台账',
  buildings: '楼栋台账',
  units: '房屋台账',
  unit_bindings: '房屋绑定关系',
  owner_contacts: '业主联系人',
  dashboard_summary: '工作台统计',
  approval_requests: '审批队列',
  agent_controls: 'Agent 控制',
  failed_tasks: '失败任务',
  my_work_items: '工作台待办',
  task_detail: '任务详情',
  audit_events: '审计事件',
  audit_statistics: '审计月度统计',
}

const CONDITION_NAMES: Record<string, string> = {
  feeType: '费用类型',
  periodStart: '账期起始',
  periodEnd: '账期截止',
  overdueOnly: '仅统计逾期',
  minArrearsDays: '最低逾期天数',
  maxArrearsDays: '最高逾期天数',
  arrearsDaysMin: '最低逾期天数',
  arrearsDaysMax: '最高逾期天数',
  status: '状态',
  paymentStatus: '缴费状态',
  keyword: '关键词',
  query: '关键词',
  unitName: '房屋名称',
  unitId: '房屋编号',
  buildingId: '楼栋编号',
  ownerName: '业主',
  buildingName: '楼栋',
  category: '分类',
  billNo: '账单编号',
  billId: '账单编号',
  paymentId: '缴费记录编号',
  taskId: '催缴任务编号',
  requestId: '审批请求编号',
  workOrderNo: '工单编号',
  workOrderId: '工单编号',
  conversationId: '对话编号',
  disputeId: '争议编号',
  scope: '适用范围',
  scopeType: '控制范围',
  controlState: '接管状态',
  riskLevel: '风险等级',
  statDate: '统计日期',
  from: '起始时间',
  to: '截止时间',
  startDate: '起始日期',
  endDate: '截止日期',
  startMonth: '起始月份',
  endMonth: '截止月份',
  createdFrom: '创建起始日',
  createdTo: '创建截止日',
  retryable: '可重试',
}

const VALUE_NAMES: Record<string, string> = {
  PROPERTY_FEE: '物业费',
  WATER_FEE: '水费',
  ELECTRICITY_FEE: '电费',
  PARKING_FEE: '停车费',
  UNPAID: '未缴',
  CONFIRMED_UNPAID: '待缴费',
  DRAFT: '草稿',
  FULLY_PAID: '已缴清',
  PARTIAL: '部分缴费',
  PARTIALLY_PAID: '部分缴费',
  PAID: '已缴清',
  CANCELLED: '已取消',
  PENDING_ASSIGNMENT: '待派单',
  PENDING_DISPATCH: '待派单',
  PENDING_ACCEPTANCE: '待接单',
  IN_PROGRESS: '处理中',
  PENDING_INSPECTION: '待验收',
  CLOSED: '已关闭',
  OPEN: '待处理',
  WAITING_STAFF: '等待客服',
  WAITING_OWNER: '等待业主',
  RESOLVED: '已解决',
  PENDING: '待处理',
  COMPLETED: '已完成',
  FAILED: '失败',
  RESULT: '已返回',
  EMPTY: '无匹配记录',
  FORBIDDEN: '无权限',
  UNAVAILABLE: '暂不可用',
  UNSUPPORTED: '不支持',
  CLARIFY: '待补充条件',
  SUCCEEDED: '成功',
}

export function toolLabel(tool: string) {
  return Object.hasOwn(TOOL_NAMES, tool) ? (TOOL_NAMES[tool] ?? tool) : tool
}

function isPresent(value: unknown) {
  return value !== null && value !== undefined && value !== ''
}

export function displayValue(value: unknown): string {
  if (!isPresent(value)) return '—'
  if (typeof value === 'boolean') return value ? '是' : '否'
  if (typeof value === 'number') return String(value)
  if (typeof value === 'string') return Object.hasOwn(VALUE_NAMES, value) ? (VALUE_NAMES[value] ?? value) : value
  if (Array.isArray(value)) return value.map(displayValue).join('、')
  return JSON.stringify(value) ?? '—'
}

export function displayConditions(conditions: Record<string, unknown> | undefined) {
  return Object.entries(conditions ?? {})
    .filter(([key, value]) => isPresent(value) && !['tenantId', 'communityId', 'page', 'pageSize', 'offset', 'limit'].includes(key))
    .map(([key, value]) => ({ key, label: Object.hasOwn(CONDITION_NAMES, key) ? CONDITION_NAMES[key] : key, value: displayValue(value) }))
}

const DESTINATIONS = {
  'admin-billing-bills': '账单与缴费',
  'admin-billing-standards': '收费标准',
  'admin-collection': '催缴管理',
  'admin-workorders': '工单管理',
  'admin-conversations': '对话列表',
  'admin-conversation-detail': '对话列表',
  'admin-workorder-detail': '工单管理',
  'admin-knowledge': '知识库',
  'admin-approvals': '审批队列',
  'admin-agent-controls': '控制与失败任务',
  'admin-audit-events': '审计查询',
  'admin-audit-exceptions': '异常处置',
  'admin-community': '小区台账',
  'admin-owner-contacts': '业主联系人',
  'admin-owner-accounts': '业主账号',
  'admin-owner-notifications': '业主公告',
  'admin-imports': '台账导入',
  'admin-home': '工作台',
} as const

export function destinationLabel(name: string) {
  return Object.hasOwn(DESTINATIONS, name) ? DESTINATIONS[name as keyof typeof DESTINATIONS] : undefined
}
