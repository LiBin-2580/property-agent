import { describe, expect, it } from 'vitest'

import {
  canAcceptRepairWorkOrder,
  canCompleteRepairWorkOrder,
  canRecordRepairProgress,
  canRejectRepairWorkOrder,
  isRepairStateConflict,
  remainingRepairImageSlots,
  repairWorkOrderStatusLabel,
} from '@/shared/repairDomain'

describe('repair miniapp work-order rules', () => {
  it('exposes actions only in the server-supported states', () => {
    expect(canAcceptRepairWorkOrder('PENDING_ACCEPTANCE')).toBe(true)
    expect(canRejectRepairWorkOrder('PENDING_ACCEPTANCE')).toBe(true)
    expect(canRecordRepairProgress('IN_PROGRESS')).toBe(true)
    expect(canCompleteRepairWorkOrder('IN_PROGRESS')).toBe(true)

    expect(canAcceptRepairWorkOrder('IN_PROGRESS')).toBe(false)
    expect(canRejectRepairWorkOrder('PENDING_INSPECTION')).toBe(false)
    expect(canRecordRepairProgress('CLOSED')).toBe(false)
    expect(canCompleteRepairWorkOrder('PENDING_INSPECTION')).toBe(false)
  })

  it('maps repair states to owner-facing Chinese labels', () => {
    expect(repairWorkOrderStatusLabel('PENDING_ACCEPTANCE')).toBe('待接单')
    expect(repairWorkOrderStatusLabel('IN_PROGRESS')).toBe('处理中')
    expect(repairWorkOrderStatusLabel('PENDING_INSPECTION')).toBe('待验收')
  })

  it('recognizes both version and state conflicts from Problem Details', () => {
    expect(isRepairStateConflict({ problem: { code: 'VERSION_CONFLICT' } })).toBe(true)
    expect(isRepairStateConflict({ problem: { code: 'STATE_CONFLICT' } })).toBe(true)
    expect(isRepairStateConflict({ problem: { code: 'FORBIDDEN' } })).toBe(false)
    expect(isRepairStateConflict(new Error('network'))).toBe(false)
  })

  it('keeps new image selection within the nine-file total limit', () => {
    expect(remainingRepairImageSlots(3, 4)).toBe(2)
    expect(remainingRepairImageSlots(9, 0)).toBe(0)
    expect(remainingRepairImageSlots(12, 1)).toBe(0)
  })
})
