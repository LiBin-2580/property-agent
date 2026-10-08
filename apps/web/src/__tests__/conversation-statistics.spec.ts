import { describe, expect, it } from 'vitest'
import { buildSummaryStats, buildSourceSlices, buildStatsMeta, formatDuration } from '@/admin/customerservice/conversationStats'
import pageSource from '@/admin/customerservice/ConversationListPage.vue?raw'
import type { ConversationStatisticsResponse } from '@property-agent/api-client'

function statsWith(overrides: Partial<ConversationStatisticsResponse>): ConversationStatisticsResponse {
  return {
    statDate: '2026-10-07',
    timeZone: 'Asia/Shanghai',
    asOf: '2026-10-07T12:00:00Z',
    totalCount: 4,
    openCount: 3,
    humanTakeoverCount: 1,
    resolvedCount: 1,
    unansweredCount: 2,
    firstResponseMedianSeconds: 1200,
    firstResponseSampleCount: 2,
    sourceCounts: { OWNER_WEB: 1, WECHAT: 1, PHONE: 1, OFFLINE: 1, OTHER: 0 },
    intentTopicAvailability: 'UNAVAILABLE',
    ...overrides,
  }
}

describe('会话统计展示逻辑（07.b，TEST-CS-002 前端口径）', () => {
  it('formatDuration 把秒数格式化为易读时长', () => {
    expect(formatDuration(45)).toBe('45 秒')
    expect(formatDuration(1200)).toBe('20 分钟')
    expect(formatDuration(7200)).toBe('2.0 小时')
    expect(formatDuration(59.6)).toBe('59 秒')
  })

  it('正常统计：全量计数来自服务端聚合，零样本显示"暂无样本"', () => {
    const cards = buildSummaryStats(statsWith({}), true, false)
    const byLabel = new Map(cards.map((c) => [c.label, c]))
    expect(byLabel.get('对话总数')?.value).toBe(4)
    expect(byLabel.get('待处理')?.value).toBe(3)
    expect(byLabel.get('人工接管')?.value).toBe(1)
    expect(byLabel.get('已解决')?.value).toBe(1)
    expect(byLabel.get('未首响')?.value).toBe(2)
    expect(byLabel.get('首响中位数')?.value).toBe('20 分钟')
    expect(byLabel.get('首响中位数')?.note).toBe('2 个样本')
  })

  it('零首响样本：中位数显示"暂无样本"且样本数 0，计数不伪装', () => {
    const cards = buildSummaryStats(
      statsWith({ firstResponseMedianSeconds: null, firstResponseSampleCount: 0, unansweredCount: 1 }),
      true,
      false,
    )
    const byLabel = new Map(cards.map((c) => [c.label, c]))
    expect(byLabel.get('首响中位数')?.value).toBe('暂无样本')
    expect(byLabel.get('首响中位数')?.note).toBe('0 个样本')
    expect(byLabel.get('未首响')?.value).toBe(1)
  })

  it('查询失败：显示不可用并提示重试，不以 0 伪装', () => {
    const cards = buildSummaryStats(null, false, true)
    expect(cards).toHaveLength(1)
    expect(cards.at(0)?.value).toBe('不可用')
    expect(cards.at(0)?.note).toContain('重试')
  })

  it('来源分布与统计时间范围（Product Design PAGE-CS-001）', () => {
    const slices = buildSourceSlices(statsWith({}))
    expect(slices.map((x) => x.label)).toEqual(['网页', '微信', '电话', '线下', '其他'])
    expect(slices.map((x) => x.count)).toEqual([1, 1, 1, 1, 0])
    expect(buildStatsMeta(statsWith({}))).toContain('统计日期 2026-10-07')
    expect(buildStatsMeta(null)).toBe('')
  })

  it('Intent 主题单项不可用，不影响其余统计', () => {
    const cards = buildSummaryStats(statsWith({}), true, false)
    const byLabel = new Map(cards.map((c) => [c.label, c]))
    expect(byLabel.get('意图主题')?.value).toBe('暂不可用')
    expect(byLabel.get('意图主题')?.note).toContain('D22')
    expect(byLabel.get('对话总数')?.value).toBe(4)
  })
})

describe('统计页面接线（源码断言）', () => {
  const source = pageSource

  it('页面从统计 API 取全量聚合，不以本页 items 估算', () => {
    expect(source).toContain('getConversationStatistics')
    expect(source).toContain('buildSummaryStats')
    expect(source).not.toContain("items.value.filter((item) => item.status === 'OPEN')")
  })

  it('统计失败置不可用并提供重试，筛选变化经 load 刷新统计', () => {
    expect(source).toContain('statsError.value = true')
    expect(source).toContain('loadStats')
    expect(source).toContain('重试统计')
  })

  it('statDate 选择器、时间范围显示与来源分布已接线（M5 Review ❌-1）', () => {
    expect(source).toContain('stat-date-picker')
    expect(source).toContain('statDate: statDate.value || undefined')
    expect(source).toContain('buildSourceSlices')
    expect(source).toContain('buildStatsMeta')
    expect(source).toContain('source-breakdown')
  })

  it('统计请求有竞态保护，只接受最后一次响应（M5 Review ⚠️-5）', () => {
    expect(source).toContain('statsRequestSeq')
    expect(source).toContain('seq !== statsRequestSeq')
  })

  it('PAUSED 筛选项与 agentPaused 行标记已接线', () => {
    expect(source).toContain('value="PAUSED"')
    expect(source).toContain('row.agentPaused')
  })
})
