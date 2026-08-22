export type MoneyInput = string | number | null | undefined

/** Convert a numeric(12,2) amount to integer cents without floating-point arithmetic. */
export function moneyToCents(value: MoneyInput): number | null {
  if (value === null || value === undefined) return null
  const normalized = String(value).trim()
  const match = /^(\d{1,10})(?:\.(\d{1,2}))?$/.exec(normalized)
  if (!match) return null

  const whole = Number(match[1])
  const fraction = Number((match[2] ?? '').padEnd(2, '0'))
  const cents = whole * 100 + fraction
  return Number.isSafeInteger(cents) ? cents : null
}

export function centsToMoney(cents: number): string {
  if (!Number.isSafeInteger(cents) || cents < 0) throw new Error('Invalid money cents')
  return `${Math.floor(cents / 100)}.${String(cents % 100).padStart(2, '0')}`
}
