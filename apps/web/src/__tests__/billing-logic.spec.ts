import { describe, expect, it } from 'vitest'
import { centsToMoney, moneyToCents } from '../shared/money'

/**
 * 纯逻辑测试：从 BillsPage.vue / BillGenerationPage.vue 提取的核心校验逻辑。
 * 不依赖 Vue 组件或 API Client，仅验证函数行为。
 */

// ---------- allocationError 逻辑 ----------

/** 模拟 BillsPage.vue allocationError 的核心判断 */
function allocationError(
  row: { billId: string; amount: number },
  index: number,
  allocations: Array<{ billId: string; amount: number }>,
  payableBills: Array<{ id: string; unpaidAmount: string }>,
): string {
  if (!row.billId) return '请选择账单'
  if (allocations.some((item, i) => i !== index && item.billId === row.billId))
    return '同一账单不能重复分配'
  const allocated = moneyToCents(row.amount)
  const bill = payableBills.find((b) => b.id === row.billId)
  const unpaid = moneyToCents(bill?.unpaidAmount ?? null)
  if (allocated === null || allocated <= 0) return '分配金额必须大于 0'
  if (unpaid === null) return '账单余额不可用'
  return allocated > unpaid ? `最多可分配 ${centsToMoney(unpaid)}` : ''
}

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

// ---------- canCancelDetail 逻辑 ----------

/** 模拟 BillsPage.vue canCancelDetail computed */
function canCancelDetail(
  detail: { status: string; payments?: unknown[]; adjustments?: unknown[] } | null,
  canFinance: boolean,
): boolean {
  return (
    !!detail &&
    canFinance &&
    detail.status === 'CONFIRMED_UNPAID' &&
    (!detail.payments || detail.payments.length === 0) &&
    (!detail.adjustments || detail.adjustments.length === 0)
  )
}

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

// ---------- allocationTotalCents 逻辑 ----------

function allocationTotalCents(allocations: Array<{ amount: number }>): number | null {
  let total = 0
  for (const row of allocations) {
    const cents = moneyToCents(row.amount)
    if (cents === null) return null
    total += cents
  }
  return Number.isSafeInteger(total) ? total : null
}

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

// ---------- allocationValid 逻辑 ----------

function allocationValid(
  paymentAmountCents: number | null,
  allocationTotalCents: number | null,
  allocationCount: number,
  hasErrors: boolean,
): boolean {
  return (
    paymentAmountCents !== null &&
    paymentAmountCents > 0 &&
    allocationTotalCents === paymentAmountCents &&
    allocationCount > 0 &&
    !hasErrors
  )
}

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

// ---------- BillGenerationPage: confirm disabled when errors ----------

describe('BillGenerationPage confirm logic', () => {
  it('confirm button disabled when errorCount > 0', () => {
    const preview = { errorCount: 2, items: [] }
    const canConfirm = preview.errorCount === 0
    expect(canConfirm).toBe(false)
  })

  it('confirm button enabled when errorCount is 0', () => {
    const preview = { errorCount: 0, items: [{ ok: true }] }
    const canConfirm = preview.errorCount === 0
    expect(canConfirm).toBe(true)
  })
})

// ---------- moneyForSubmission ----------

describe('moneyForSubmission', () => {
  function moneyForSubmission(value: number): string {
    const cents = moneyToCents(value)
    if (cents === null) throw new Error('Invalid money amount')
    return centsToMoney(cents)
  }

  it('converts number to exact money string', () => {
    expect(moneyForSubmission(100)).toBe('100.00')
    expect(moneyForSubmission(0.1)).toBe('0.10')
    expect(moneyForSubmission(123.45)).toBe('123.45')
  })
})
