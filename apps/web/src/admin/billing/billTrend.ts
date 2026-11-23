import { ref } from 'vue'
import type { BillTrendResponse } from '@property-agent/api-client'

export function defaultTrendMonths(now = new Date()): [string, string] {
  const parts = new Intl.DateTimeFormat('en-CA', { timeZone: 'Asia/Shanghai', year: 'numeric', month: '2-digit' }).formatToParts(now)
  const year = Number(parts.find(part => part.type === 'year')?.value)
  const month = Number(parts.find(part => part.type === 'month')?.value)
  const start = new Date(Date.UTC(year, month - 6, 1))
  return [start.toISOString().slice(0, 7), `${year}-${String(month).padStart(2, '0')}`]
}

export function trendRangeError(range: string[] | null): string | null {
  if (!range || range.length !== 2 || range.some(month => !/^[0-9]{4}-(0[1-9]|1[0-2])$/.test(month) || Number(month.slice(0, 4)) < 1)) return '请选择完整的起止月份'
  const index = (value: string) => Number(value.slice(0, 4)) * 12 + Number(value.slice(5))
  const [start = '', end = ''] = range
  const count = index(end) - index(start) + 1
  return count < 1 || count > 12 ? '统计范围必须为连续 1～12 个月' : null
}

function amountCents(value: string): bigint {
  const [whole = '0', fraction = ''] = value.split('.')
  return BigInt(whole) * 100n + BigInt(fraction.padEnd(2, '0'))
}

export function trendMoney(value: string): string {
  const cents = amountCents(value)
  return `${cents / 100n}.${String(cents % 100n).padStart(2, '0')}`
}

export function channelShare(amount: string, total: string): string {
  const denominator = amountCents(total)
  if (denominator === 0n) return '—'
  const hundredths = (amountCents(amount) * 10000n + denominator / 2n) / denominator
  return `${hundredths / 100n}.${String(hundredths % 100n).padStart(2, '0')}%`
}

/** 查询互不污染；失败清除旧结果，重试沿用用户选定月份。 */
export function useBillTrend(
  fetcher: (startMonth: string, endMonth: string) => Promise<BillTrendResponse>,
  onLoadError?: (error: unknown) => void,
) {
  const data = ref<BillTrendResponse | null>(null)
  const state = ref<'loading' | 'success' | 'empty' | 'error'>('loading')
  const error = ref('')
  let sequence = 0
  let disposed = false
  async function load(range: string[] | null) {
    const request = ++sequence
    data.value = null
    const invalid = trendRangeError(range)
    if (invalid) { error.value = invalid; state.value = 'error'; return }
    state.value = 'loading'
    error.value = ''
    try {
      const [start = '', end = ''] = range ?? []
      const result = await fetcher(start, end)
      if (request !== sequence) return
      data.value = result
      state.value = amountCents(result.totals.registeredAmount) === 0n ? 'empty' : 'success'
    } catch (err) {
      if (disposed) return
      onLoadError?.(err)
      if (request !== sequence) return
      error.value = '趋势统计暂不可用，请重试'
      state.value = 'error'
    }
  }
  function dispose() {
    disposed = true
    sequence++
  }
  return { data, state, error, load, dispose }
}
