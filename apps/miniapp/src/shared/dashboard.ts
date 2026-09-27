import type { RepairWorkOrderResponse } from '@property-agent/api-client'

export interface RepairDashboardSummary {
  total: number
  pendingAcceptance: number
  inProgress: number
}

export function summarizeRepairWorkOrders(items: readonly RepairWorkOrderResponse[]): RepairDashboardSummary {
  return {
    total: items.length,
    pendingAcceptance: items.filter((item) => item.status === 'PENDING_ACCEPTANCE').length,
    inProgress: items.filter((item) => item.status === 'IN_PROGRESS').length,
  }
}
