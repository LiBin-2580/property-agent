import { describe, expect, it } from 'vitest'

import type { RepairWorkOrderResponse } from '@property-agent/api-client'

import { summarizeRepairWorkOrders } from '@/shared/dashboard'

function workOrder(id: string, status: RepairWorkOrderResponse['status']): RepairWorkOrderResponse {
  return {
    id,
    unitId: `unit-${id}`,
    status,
    createdAt: '2026-09-20T00:00:00Z',
  }
}

describe('repair dashboard summary', () => {
  it('counts actionable and in-progress assigned work orders', () => {
    const result = summarizeRepairWorkOrders([
      workOrder('1', 'PENDING_ACCEPTANCE'),
      workOrder('2', 'IN_PROGRESS'),
      workOrder('3', 'CLOSED'),
    ])

    expect(result).toEqual({ total: 3, pendingAcceptance: 1, inProgress: 1 })
  })
})
