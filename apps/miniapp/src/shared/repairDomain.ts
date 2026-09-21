import type { WorkOrderStatus } from '@property-agent/api-client'

const STATUS_LABELS: Record<WorkOrderStatus, string> = {
  PENDING_INFO: '待补充',
  PENDING_ASSIGNMENT: '待派单',
  PENDING_ACCEPTANCE: '待接单',
  IN_PROGRESS: '处理中',
  PENDING_INSPECTION: '待验收',
  CLOSED: '已关闭',
  CANCELLED: '已取消',
  REJECTED: '已驳回',
}

export function repairWorkOrderStatusLabel(status: WorkOrderStatus): string {
  return STATUS_LABELS[status] ?? status
}

export function canAcceptRepairWorkOrder(status: WorkOrderStatus): boolean {
  return status === 'PENDING_ACCEPTANCE'
}

export function canRejectRepairWorkOrder(status: WorkOrderStatus): boolean {
  return status === 'PENDING_ACCEPTANCE'
}

export function canRecordRepairProgress(status: WorkOrderStatus): boolean {
  return status === 'IN_PROGRESS'
}

export function canCompleteRepairWorkOrder(status: WorkOrderStatus): boolean {
  return status === 'IN_PROGRESS'
}

export function isRepairStateConflict(error: unknown): boolean {
  if (!error || typeof error !== 'object') return false
  const value = error as { code?: unknown; problem?: { code?: unknown } }
  const code = value.problem?.code ?? value.code
  return code === 'VERSION_CONFLICT' || code === 'STATE_CONFLICT'
}

export function remainingRepairImageSlots(existingCount: number, selectedCount: number): number {
  return Math.max(0, 9 - Math.max(0, existingCount) - Math.max(0, selectedCount))
}
