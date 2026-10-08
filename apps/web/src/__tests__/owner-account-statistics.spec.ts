import { describe, expect, it } from 'vitest'
import ownerAccountsSource from '@/admin/owner/OwnerAccountsPage.vue?raw'

describe('业主账号本周新增统计', () => {
  it('使用生成 Client 单独请求汇总，保持 ROLE-001/002 展示授权', () => {
    expect(ownerAccountsSource).toContain('getOwnerAccountStatistics')
    expect(ownerAccountsSource).toContain("auth.hasAnyRole(['ROLE-001', 'ROLE-002'])")
    expect(ownerAccountsSource).toContain('...(canViewStatistics')
    expect(ownerAccountsSource).toContain("'owner-account-stat-grid': canViewStatistics")
    expect(ownerAccountsSource).toContain('void loadStatistics()')
  })

  it('统计失败独立呈现不可用，不改变账号列表状态', () => {
    expect(ownerAccountsSource).toContain('ownerStatisticsUnavailable.value = true')
    expect(ownerAccountsSource).toContain('本周新增统计暂不可用')
    expect(ownerAccountsSource).toContain('账号列表仍可正常使用')
    expect(ownerAccountsSource).not.toContain('thisWeekCreatedCount || 0')
  })

  it('展示合法零值、服务端上海周区间和 asOf，不渲染统计明细', () => {
    expect(ownerAccountsSource).toContain('ownerStatistics.value?.thisWeekCreatedCount')
    expect(ownerAccountsSource).toContain('{{ ownerStatistics.weekStart }} 至 {{ ownerStatistics.asOf }}')
    expect(ownerAccountsSource).not.toContain('ownerStatistics.items')
  })
})
