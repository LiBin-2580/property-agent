import { describe, expect, it } from 'vitest'
import { canCancelWorkOrder, canInspectWorkOrder, canRejectWorkOrder, canSetExpectedCompletion, canViewTimeoutSettings, canManageTimeoutSettings } from './workOrderPermissions'

describe('work-order operation visibility', () => {
  it('limits manager operations to the contract states', () => {
    expect(canCancelWorkOrder('IN_PROGRESS', ['ROLE-001'])).toBe(true)
    expect(canSetExpectedCompletion('PENDING_INSPECTION', ['ROLE-001'])).toBe(true)
    expect(canRejectWorkOrder('PENDING_ACCEPTANCE', ['ROLE-001'])).toBe(false)
    expect(canCancelWorkOrder('CLOSED', ['ROLE-001'])).toBe(false)
  })
  it('limits customer service cancellation and hides expected completion', () => {
    expect(canCancelWorkOrder('PENDING_INFO', ['ROLE-002'])).toBe(true)
    expect(canCancelWorkOrder('PENDING_ASSIGNMENT', ['ROLE-002'])).toBe(true)
    expect(canCancelWorkOrder('IN_PROGRESS', ['ROLE-002'])).toBe(false)
    expect(canCancelWorkOrder('PENDING_INSPECTION', ['ROLE-002'])).toBe(false)
    expect(canSetExpectedCompletion('PENDING_INFO', ['ROLE-002'])).toBe(false)
  })
  it('allows rejection only before assignment/acceptance', () => {
    expect(canRejectWorkOrder('PENDING_INFO', ['ROLE-002'])).toBe(true)
    expect(canRejectWorkOrder('PENDING_ASSIGNMENT', ['ROLE-001'])).toBe(true)
    expect(canRejectWorkOrder('CANCELLED', ['ROLE-001'])).toBe(false)
  })
  it('allows inspection only for manager or customer service in pending inspection', () => {
    expect(canInspectWorkOrder('PENDING_INSPECTION', ['ROLE-001'])).toBe(true)
    expect(canInspectWorkOrder('PENDING_INSPECTION', ['ROLE-002'])).toBe(true)
    expect(canInspectWorkOrder('IN_PROGRESS', ['ROLE-001'])).toBe(false)
    expect(canInspectWorkOrder('PENDING_INSPECTION', ['ROLE-003'])).toBe(false)
    expect(canInspectWorkOrder('PENDING_INSPECTION', ['ROLE-004'])).toBe(false)
  })
  it('restricts timeout settings management to ROLE-001 only', () => {
    expect(canViewTimeoutSettings(['ROLE-001'])).toBe(true)
    expect(canViewTimeoutSettings(['ROLE-002'])).toBe(false)
    expect(canViewTimeoutSettings(['ROLE-003'])).toBe(false)
    expect(canViewTimeoutSettings(['ROLE-004'])).toBe(false)
    expect(canViewTimeoutSettings(['ROLE-005'])).toBe(false)
    expect(canManageTimeoutSettings(['ROLE-001'])).toBe(true)
    expect(canManageTimeoutSettings(['ROLE-002'])).toBe(false)
    expect(canManageTimeoutSettings(['ROLE-003'])).toBe(false)
    expect(canManageTimeoutSettings(['ROLE-004'])).toBe(false)
    expect(canManageTimeoutSettings(['ROLE-005'])).toBe(false)
    expect(canManageTimeoutSettings(['ROLE-001', 'ROLE-002'])).toBe(true)
    expect(canManageTimeoutSettings([])).toBe(false)
  })
})
