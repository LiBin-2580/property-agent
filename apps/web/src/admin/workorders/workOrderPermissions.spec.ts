import { describe, expect, it } from 'vitest'
import { canCancelWorkOrder, canRejectWorkOrder, canSetExpectedCompletion } from './workOrderPermissions'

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
})
