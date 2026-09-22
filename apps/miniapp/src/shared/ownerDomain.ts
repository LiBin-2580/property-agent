import type {
  BillStatus,
  OwnerWorkOrderCreateRequest,
  WorkOrderStatus,
} from '@property-agent/api-client'

const BILL_STATUS_LABELS: Record<BillStatus, string> = {
  DRAFT_PREVIEW: '预览',
  CONFIRMED_UNPAID: '未缴',
  PARTIALLY_PAID: '部分缴费',
  PAID: '已缴清',
  CANCELLED: '已取消',
}

const CANCELLABLE_STATUSES = new Set<WorkOrderStatus>([
  'PENDING_INFO',
  'PENDING_ASSIGNMENT',
  'PENDING_ACCEPTANCE',
])

export function billStatusLabel(status: BillStatus): string {
  return BILL_STATUS_LABELS[status] ?? status
}

export function canRequestOwnerCancel(status: WorkOrderStatus, cancelRequested: boolean): boolean {
  return !cancelRequested && CANCELLABLE_STATUSES.has(status)
}

export function canSubmitOwnerFeedback(status: WorkOrderStatus): boolean {
  return status === 'PENDING_INSPECTION' || status === 'CLOSED'
}

export function validateOwnerWorkOrderDraft(
  draft: Pick<OwnerWorkOrderCreateRequest, 'unitId' | 'description' | 'contactPhone'>,
): string | null {
  if (!draft.unitId) return '请选择房屋'
  if (!draft.description.trim()) return '请填写问题描述'
  if (!/^1[3-9]\d{9}$/.test(draft.contactPhone)) return '请输入有效手机号'
  return null
}

export function workOrderStatusLabel(status: WorkOrderStatus): string {
  const labels: Partial<Record<WorkOrderStatus, string>> = {
    PENDING_INFO: '待补充',
    PENDING_ASSIGNMENT: '待派单',
    PENDING_ACCEPTANCE: '待接单',
    IN_PROGRESS: '处理中',
    PENDING_INSPECTION: '待验收',
    CLOSED: '已关闭',
    CANCELLED: '已取消',
    REJECTED: '已驳回',
  }
  return labels[status] ?? status
}

export function feeTypeLabel(feeType: string): string {
  return feeType === 'PROPERTY_FEE' ? '物业费' : feeType === 'PARKING_FEE' ? '停车费' : feeType
}

export function createIdempotencyKey(prefix: string): string {
  const random = Math.random().toString(16).slice(2)
  return `${prefix}-${Date.now()}-${random}`
}
