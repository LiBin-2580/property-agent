import { describe, expect, it } from 'vitest'
import { centsToMoney, moneyToCents } from '../shared/money'
import { errorMessage, isStateOrVersionConflict } from '../shared/api/errors'

describe('billing money helpers', () => {
  it('sums decimal amounts exactly in integer cents', () => {
    const amounts = ['0.10', '0.20', '100', '1.05']
    expect(amounts.reduce((sum, amount) => sum + (moneyToCents(amount) ?? 0), 0)).toBe(10135)
  })

  it('rejects amounts outside numeric(12,2) input precision', () => {
    expect(moneyToCents('1.001')).toBeNull()
    expect(moneyToCents('-1.00')).toBeNull()
    expect(moneyToCents('not-money')).toBeNull()
  })

  it('formats integer cents for API submission', () => {
    expect(centsToMoney(1)).toBe('0.01')
    expect(centsToMoney(12345)).toBe('123.45')
  })
})

describe('billing conflict messages', () => {
  it('asks the operator to refresh after a version conflict', () => {
    const message = errorMessage({
      type: 'about:blank',
      title: 'Conflict',
      status: 409,
      code: 'VERSION_CONFLICT',
      detail: 'stale version',
    }, 'operation failed')

    expect(message).toContain('刷新后重试')
  })

  it('identifies state and version conflicts without relying on translated text', () => {
    const problem = (code: string) => ({ type: 'about:blank', title: 'Conflict', status: 409, code })

    expect(isStateOrVersionConflict(problem('VERSION_CONFLICT'))).toBe(true)
    expect(isStateOrVersionConflict(problem('STATE_CONFLICT'))).toBe(true)
    expect(isStateOrVersionConflict(problem('IDEMPOTENCY_CONFLICT'))).toBe(false)
    expect(isStateOrVersionConflict(new Error('network error'))).toBe(false)
  })
})
