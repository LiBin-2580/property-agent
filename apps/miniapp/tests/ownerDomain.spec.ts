import { describe, expect, it } from 'vitest'

import {
  billStatusLabel,
  canRequestOwnerCancel,
  canSubmitOwnerFeedback,
  validateOwnerWorkOrderDraft,
} from '@/shared/ownerDomain'

describe('owner miniapp presentation rules', () => {
  it('maps bill statuses to owner-facing labels', () => {
    expect(billStatusLabel('CONFIRMED_UNPAID')).toBe('未缴')
    expect(billStatusLabel('PARTIALLY_PAID')).toBe('部分缴费')
    expect(billStatusLabel('PAID')).toBe('已缴清')
  })

  it('shows cancel only before repair starts and before a request exists', () => {
    expect(canRequestOwnerCancel('PENDING_ASSIGNMENT', false)).toBe(true)
    expect(canRequestOwnerCancel('PENDING_ACCEPTANCE', true)).toBe(false)
    expect(canRequestOwnerCancel('IN_PROGRESS', false)).toBe(false)
  })

  it('shows feedback only for inspection or closed work orders', () => {
    expect(canSubmitOwnerFeedback('PENDING_INSPECTION')).toBe(true)
    expect(canSubmitOwnerFeedback('CLOSED')).toBe(true)
    expect(canSubmitOwnerFeedback('IN_PROGRESS')).toBe(false)
  })

  it('validates required work order fields and phone format', () => {
    expect(validateOwnerWorkOrderDraft({ unitId: '', description: '', contactPhone: '' })).toBe('请选择房屋')
    expect(validateOwnerWorkOrderDraft({ unitId: 'u1', description: '漏水', contactPhone: '123' })).toBe('请输入有效手机号')
    expect(validateOwnerWorkOrderDraft({ unitId: 'u1', description: '漏水', contactPhone: '13900001111' })).toBeNull()
  })
})
