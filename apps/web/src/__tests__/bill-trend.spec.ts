import { describe, expect, it } from 'vitest'
import type { BillTrendResponse } from '@property-agent/api-client'
import { channelShare, defaultTrendMonths, trendMoney, trendRangeError, useBillTrend } from '../admin/billing/billTrend'

const result = (amount = '0'): BillTrendResponse => ({
  timeZone: 'Asia/Shanghai', startMonth: '2026-01', endMonth: '2026-01', asOf: '2026-10-13T00:00:00Z',
  monthlyReceipts: [{ month: '2026-01', amounts: { registeredAmount: amount, adjustedAmount: '0', netAmount: amount } }],
  channels: [
    { method: 'CASH', amounts: { registeredAmount: amount, adjustedAmount: '0', netAmount: amount } },
    { method: 'BANK_TRANSFER', amounts: { registeredAmount: '0', adjustedAmount: '0', netAmount: '0' } },
    { method: 'WECHAT', amounts: { registeredAmount: '0', adjustedAmount: '0', netAmount: '0' } },
    { method: 'ALIPAY', amounts: { registeredAmount: '0', adjustedAmount: '0', netAmount: '0' } },
    { method: 'OTHER', amounts: { registeredAmount: '0', adjustedAmount: '0', netAmount: '0' } },
  ], totals: { registeredAmount: amount, adjustedAmount: '0', netAmount: amount },
  collectionRate: { periodStart: '2026-01-01', periodEnd: '2026-01-31', confirmedAmount: '0', collectedAmount: '0', rate: 0, cashReceivedAmount: amount },
})

describe('账单趋势', () => {
  it('默认窗口按上海月份跨年计算', () => {
    expect(defaultTrendMonths(new Date('2025-12-31T16:00:00Z'))).toEqual(['2025-08', '2026-01'])
    expect(defaultTrendMonths(new Date('2025-12-31T15:59:59Z'))).toEqual(['2025-07', '2025-12'])
  })
  it('只允许连续一至十二个月且月份完整', () => {
    expect(trendRangeError(['2026-01', '2026-12'])).toBeNull()
    expect(trendRangeError(['2026-01', '2026-01'])).toBeNull()
    for (const range of [null, [], ['2026-01'], ['2026-02', '2026-01'], ['2026-01', '2027-01'], ['2026-13', '2026-13'], ['0000-01','0000-01']]) {
      expect(trendRangeError(range)).not.toBeNull()
    }
  })
  it('金额与渠道比例使用整数分，避免浮点和大额丢失精度', () => {
    expect(trendMoney('900719925474099.03')).toBe('900719925474099.03')
    expect(trendMoney('0.1')).toBe('0.10')
    expect(channelShare('1', '3')).toBe('33.33%')
    expect(channelShare('0', '0')).toBe('—')
    expect(channelShare('0.01', '0.03')).toBe('33.33%')
  })
  it('加载成功与空数据分别记录', async () => {
    const empty = useBillTrend(async () => result())
    await empty.load(['2026-01', '2026-01'])
    expect(empty.state.value).toBe('empty')
    const full = useBillTrend(async () => result('0.01'))
    await full.load(['2026-01', '2026-01'])
    expect(full.state.value).toBe('success')
  })
  it('失败清除旧结果，重试恢复；非法范围不发请求', async () => {
    let fail = false
    let requests = 0
    const model = useBillTrend(async () => { requests++; if (fail) throw new Error('测试故障'); return result('10') })
    await model.load(['2026-01', '2026-01'])
    fail = true
    await model.load(['2026-01', '2026-01'])
    expect(model.data.value).toBeNull()
    expect(model.state.value).toBe('error')
    fail = false
    await model.load(['2026-01', '2026-01'])
    expect(model.state.value).toBe('success')
    await model.load(null)
    expect(requests).toBe(3)
    expect(model.data.value).toBeNull()
  })
  it('仍挂载时报告较早请求的拒绝，卸载后忽略迟到的拒绝', async () => {
    const denied = { type: 'about:blank', status: 403, code: 'FORBIDDEN' }
    const errors: unknown[] = []
    let rejectRequest!: (reason: unknown) => void
    const delayed = () => new Promise<BillTrendResponse>((_, reject) => { rejectRequest = reject })
    const model = useBillTrend(
      startMonth => startMonth === '2026-02' ? Promise.resolve(result('20')) : delayed(),
      err => errors.push(err),
    )
    const earlier = model.load(['2026-01', '2026-01'])
    await model.load(['2026-02', '2026-02'])
    rejectRequest(denied)
    await earlier
    expect(errors).toEqual([denied])
    expect(model.data.value?.totals.registeredAmount).toBe('20')

    const late = model.load(['2026-01', '2026-01'])
    model.dispose()
    rejectRequest(denied)
    await late
    expect(errors).toEqual([denied])
  })
  it('旧请求晚返回不能覆盖新请求，卸载后不更新', async () => {
    let firstResolve: (data: BillTrendResponse) => void = () => { throw new Error('测试回调尚未初始化') }
    let calls = 0
    const model = useBillTrend(async () => ++calls === 1 ? await new Promise(resolve => { firstResolve = resolve }) : result('20'))
    const first = model.load(['2026-01', '2026-01'])
    expect(model.state.value).toBe('loading')
    await model.load(['2026-02', '2026-02'])
    firstResolve(result('10'))
    await first
    expect(model.data.value?.totals.registeredAmount).toBe('20')
    const disposed = useBillTrend(async () => await new Promise(resolve => { firstResolve = resolve }))
    const pending = disposed.load(['2026-01', '2026-01'])
    disposed.dispose()
    firstResolve(result('30'))
    await pending
    expect(disposed.data.value).toBeNull()
  })
})
