import { describe, expect, it } from 'vitest'
import { canAcceptRepairWorkOrder, canCompleteRepairWorkOrder, canRecordRepairProgress, canRejectRepairWorkOrder, isRepairStateConflict } from './repairWorkOrderPermissions'

describe('repair operation visibility', () => {
  it('shows accept/reject only while awaiting acceptance', () => {
    expect(canAcceptRepairWorkOrder('PENDING_ACCEPTANCE')).toBe(true)
    expect(canRejectRepairWorkOrder('PENDING_ACCEPTANCE')).toBe(true)
    expect(canAcceptRepairWorkOrder('IN_PROGRESS')).toBe(false)
  })
  it('shows progress and completion only while in progress', () => {
    expect(canRecordRepairProgress('IN_PROGRESS')).toBe(true)
    expect(canCompleteRepairWorkOrder('IN_PROGRESS')).toBe(true)
    expect(canRecordRepairProgress('PENDING_INSPECTION')).toBe(false)
    expect(canCompleteRepairWorkOrder('CLOSED')).toBe(false)
  })
  it('recognizes conflicts that require refreshing the list and detail', () => {
    expect(isRepairStateConflict({ code: 'STATE_CONFLICT' })).toBe(true)
    expect(isRepairStateConflict({ code: 'VERSION_CONFLICT' })).toBe(true)
    expect(isRepairStateConflict({ code: 'NOT_FOUND' })).toBe(false)
  })
})
