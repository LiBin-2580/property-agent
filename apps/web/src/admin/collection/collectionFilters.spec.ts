import { describe, expect, it } from 'vitest'
import { buildArrearsQuery, buildTaskQuery, validArrearsRange, validTaskDateRange } from './collectionFilters'

describe('催缴运营筛选', () => {
  it('组合任务日期、状态、关键词并从第一页重新分页', () => {
    const filters = {
      status: 'ACTIVE' as const,
      unitId: 'unit-1',
      createdFrom: '2026-10-13',
      createdTo: '2026-10-14',
      keyword: '  bill-a-001  ',
      limit: 20,
    }
    expect(validTaskDateRange(filters)).toBe(true)
    expect(buildTaskQuery(filters, 2)).toEqual({
      status: 'ACTIVE', unitId: 'unit-1', createdFrom: '2026-10-13', createdTo: '2026-10-14',
      keyword: 'bill-a-001', offset: 20, limit: 20,
    })
    expect(buildTaskQuery({ ...filters, keyword: '   ', status: '' }, 1)).toEqual({
      unitId: 'unit-1', createdFrom: '2026-10-13', createdTo: '2026-10-14', offset: 0, limit: 20,
    })
    expect(validTaskDateRange({ ...filters, createdTo: '2026-10-12' })).toBe(false)
  })

  it('把欠费时长的上下界传给生成 Client，保留完整分页偏移', () => {
    const filters = {
      feeType: 'PROPERTY_FEE' as const, arrearsUnitId: 'unit-2', ownerAccountId: 'owner-1',
      periodStart: '2026-09-01', periodEnd: '2026-09-30',
      arrearsDaysMin: 7, arrearsDaysMax: 14, limit: 20,
    }
    expect(validArrearsRange(filters)).toBe(true)
    expect(buildArrearsQuery(filters, 3)).toEqual({
      feeType: 'PROPERTY_FEE', unitId: 'unit-2', ownerAccountId: 'owner-1',
      periodStart: '2026-09-01', periodEnd: '2026-09-30',
      minArrearsDays: 7, maxArrearsDays: 14, offset: 40, limit: 20,
    })
    expect(validArrearsRange({ ...filters, arrearsDaysMin: 15 })).toBe(false)
    expect(validArrearsRange({ ...filters, periodEnd: '2026-08-31' })).toBe(false)
  })
})
