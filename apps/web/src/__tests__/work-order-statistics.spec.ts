import { describe, expect, it } from 'vitest'
import workOrderListSource from '@/admin/workorders/WorkOrderListPage.vue?raw'

describe('管理端工单统计页面契约', () => {
  it('通过生成 Client 独立读取统计，不把列表筛选或分页传给统计端点', () => {
    expect(workOrderListSource).toContain('getWorkOrderStatistics')
    expect(workOrderListSource).toContain('listWorkOrders')
    expect(workOrderListSource).toContain('await getWorkOrderStatistics()')
    expect(workOrderListSource).toContain('void load(); void loadStatistics()')
  })

  it('直接展示服务端七日趋势和 SLA 快照，不从当前页推算或新增即将超时指标', () => {
    expect(workOrderListSource).toContain('statistics.dailyCreatedTrend')
    expect(workOrderListSource).toContain('statistics.slaSnapshot.overdueCount')
    expect(workOrderListSource).toContain('statistics.slaSnapshot.incompleteTimeFactCount')
    expect(workOrderListSource).not.toContain('soonOverdue')
  })

  it('统计失败时单独显示不可用状态，保留工单列表', () => {
    expect(workOrderListSource).toContain('statistics.value = null; statisticsError.value = true')
    expect(workOrderListSource).toContain('统计数据暂不可用')
    expect(workOrderListSource).toContain('aria-labelledby="workorder-list-title"')
  })
})
