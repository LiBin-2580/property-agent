import { describe, expect, it } from 'vitest'
import {
  allocationError,
  allocationTotalCents,
  allocationValid,
  canCancelDetail,
  buildBillListQuery,
  buildPreviewBody,
  moneyForSubmission,
} from '../admin/billing/billingLogic'

/**
 * 纯逻辑测试：从 billingLogic.ts 生产模块导入，不复制实现。
 * BillsPage.vue 和 BillGenerationPage.vue 均导入同一模块。
 */

// ---------- allocationError ----------

describe('allocationError', () => {
  const bills = [
    { id: 'bill-1', unpaidAmount: '100.00' },
    { id: 'bill-2', unpaidAmount: '50.00' },
  ]

  it('returns error when billId is empty', () => {
    expect(allocationError({ billId: '', amount: 50 }, 0, [{ billId: '', amount: 50 }], bills))
      .toBe('请选择账单')
  })

  it('returns error for duplicate billId', () => {
    const second = { billId: 'bill-1', amount: 30 }
    const allocs: Array<{ billId: string; amount: number }> = [
      { billId: 'bill-1', amount: 50 },
      second,
    ]
    expect(allocationError(second, 1, allocs, bills))
      .toBe('同一账单不能重复分配')
  })

  it('returns error when amount is zero', () => {
    expect(allocationError({ billId: 'bill-1', amount: 0 }, 0, [{ billId: 'bill-1', amount: 0 }], bills))
      .toBe('分配金额必须大于 0')
  })

  it('returns error when amount exceeds unpaid', () => {
    expect(allocationError({ billId: 'bill-1', amount: 150 }, 0, [{ billId: 'bill-1', amount: 150 }], bills))
      .toBe('最多可分配 100.00')
  })

  it('returns empty string for valid allocation', () => {
    expect(allocationError({ billId: 'bill-1', amount: 80 }, 0, [{ billId: 'bill-1', amount: 80 }], bills))
      .toBe('')
  })
})

// ---------- canCancelDetail ----------

describe('canCancelDetail', () => {
  it('allows cancel for CONFIRMED_UNPAID with no payments/adjustments', () => {
    expect(canCancelDetail({ status: 'CONFIRMED_UNPAID', payments: [], adjustments: [] }, true)).toBe(true)
  })

  it('rejects when has payments', () => {
    expect(canCancelDetail({ status: 'CONFIRMED_UNPAID', payments: [{ id: 'p1' }], adjustments: [] }, true)).toBe(false)
  })

  it('rejects when has adjustments', () => {
    expect(canCancelDetail({ status: 'CONFIRMED_UNPAID', payments: [], adjustments: [{ id: 'a1' }] }, true)).toBe(false)
  })

  it('rejects when status is PAID', () => {
    expect(canCancelDetail({ status: 'PAID', payments: [], adjustments: [] }, true)).toBe(false)
  })

  it('rejects when not finance role', () => {
    expect(canCancelDetail({ status: 'CONFIRMED_UNPAID', payments: [], adjustments: [] }, false)).toBe(false)
  })

  it('rejects when detail is null', () => {
    expect(canCancelDetail(null, true)).toBe(false)
  })
})

// ---------- allocationTotalCents ----------

describe('allocationTotalCents', () => {
  it('sums multiple allocations in integer cents', () => {
    expect(allocationTotalCents([{ amount: 50.3 }, { amount: 49.7 }])).toBe(10000)
  })

  it('returns null for invalid amount', () => {
    expect(allocationTotalCents([{ amount: -1 }])).toBeNull()
  })

  it('returns 0 for empty allocations', () => {
    expect(allocationTotalCents([])).toBe(0)
  })
})

// ---------- allocationValid ----------

describe('allocationValid', () => {
  it('valid when total matches amount and no errors', () => {
    expect(allocationValid(10000, 10000, 1, false)).toBe(true)
  })

  it('invalid when total does not match', () => {
    expect(allocationValid(10000, 9000, 1, false)).toBe(false)
  })

  it('invalid when no allocations', () => {
    expect(allocationValid(10000, 10000, 0, false)).toBe(false)
  })

  it('invalid when has errors', () => {
    expect(allocationValid(10000, 10000, 1, true)).toBe(false)
  })

  it('invalid when payment amount is null', () => {
    expect(allocationValid(null, 0, 1, false)).toBe(false)
  })
})

// ---------- buildBillListQuery ----------

describe('buildBillListQuery', () => {
  it('passes through non-empty filter values', () => {
    const q = buildBillListQuery({
      feeType: 'PROPERTY_FEE', status: 'CONFIRMED_UNPAID', unitId: 'u1',
      periodStart: '2026-01-01', periodEnd: '2026-03-31', offset: 20, limit: 10,
    })
    expect(q.feeType).toBe('PROPERTY_FEE')
    expect(q.status).toBe('CONFIRMED_UNPAID')
    expect(q.unitId).toBe('u1')
    expect(q.periodStart).toBe('2026-01-01')
    expect(q.periodEnd).toBe('2026-03-31')
    expect(q.offset).toBe(20)
    expect(q.limit).toBe(10)
  })

  it('converts empty strings to undefined', () => {
    const q = buildBillListQuery({
      feeType: '', status: '', unitId: '', periodStart: '', periodEnd: '', offset: 0, limit: 20,
    })
    expect(q.feeType).toBeUndefined()
    expect(q.status).toBeUndefined()
    expect(q.unitId).toBeUndefined()
    expect(q.periodStart).toBeUndefined()
    expect(q.periodEnd).toBeUndefined()
    expect(q.offset).toBe(0)
    expect(q.limit).toBe(20)
  })
})

// ---------- buildPreviewBody ----------

describe('buildPreviewBody', () => {
  it('includes unitIds when non-empty', () => {
    const body = buildPreviewBody({
      feeType: 'PROPERTY_FEE', periodStart: '2026-01-01', periodEnd: '2026-03-31', unitIds: ['u1', 'u2'],
    })
    expect(body.unitIds).toEqual(['u1', 'u2'])
  })

  it('omits unitIds when empty array (means all units)', () => {
    const body = buildPreviewBody({
      feeType: 'PROPERTY_FEE', periodStart: '2026-01-01', periodEnd: '2026-03-31', unitIds: [],
    })
    expect(body).not.toHaveProperty('unitIds')
  })

  it('passes feeType and date range through', () => {
    const body = buildPreviewBody({
      feeType: 'PARKING_FEE', periodStart: '2026-04-01', periodEnd: '2026-06-30', unitIds: [],
    })
    expect(body.feeType).toBe('PARKING_FEE')
    expect(body.periodStart).toBe('2026-04-01')
    expect(body.periodEnd).toBe('2026-06-30')
  })
})

// ---------- moneyForSubmission ----------

describe('moneyForSubmission', () => {
  it('converts number to exact money string', () => {
    expect(moneyForSubmission(100)).toBe('100.00')
    expect(moneyForSubmission(0.1)).toBe('0.10')
    expect(moneyForSubmission(123.45)).toBe('123.45')
  })
})
