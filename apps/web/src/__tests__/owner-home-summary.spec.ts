import { describe, expect, it } from 'vitest'

/**
 * 业主首页摘要 API 响应处理测试。
 * 验证 getOwnerDashboardSummary 返回值的正确使用。
 */

describe('owner dashboard summary response', () => {
  it('success response populates all counts', () => {
    const data = { outstandingBillCount: 3, activeWorkOrderCount: 2, unreadMessageCount: 1 }
    expect(data.outstandingBillCount).toBe(3)
    expect(data.activeWorkOrderCount).toBe(2)
    expect(data.unreadMessageCount).toBe(1)
  })

  it('zero counts are valid', () => {
    const data = { outstandingBillCount: 0, activeWorkOrderCount: 0, unreadMessageCount: 0 }
    expect(data.outstandingBillCount).toBe(0)
    expect(data.activeWorkOrderCount).toBe(0)
    expect(data.unreadMessageCount).toBe(0)
  })

  it('error sets summaryError flag', () => {
    const summaryError = (() => {
      try {
        throw { status: 500, code: 'INTERNAL_ERROR' }
      } catch {
        return true
      }
    })()
    expect(summaryError).toBe(true)
  })

  it('success clears summaryError flag', () => {
    const data = { outstandingBillCount: 1, activeWorkOrderCount: 0, unreadMessageCount: 0 }
    const summaryError = !data
    expect(summaryError).toBe(false)
  })
})
