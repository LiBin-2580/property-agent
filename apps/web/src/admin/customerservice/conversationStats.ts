import type { ConversationStatisticsResponse } from '@property-agent/api-client'

/**
 * 会话统计展示纯逻辑（07.b，FR-CS-011/AC-047）。
 *
 * 口径：全量计数来自服务端统计 API（不是当前页 items）；零首响样本显示
 * "暂无样本"（与查询故障 unavailable 区分）；Intent 主题按 D22 单项不可用。
 */

export interface StatCard {
  label: string
  value: string | number
  note: string
  tone: 'brand' | 'warning' | 'success' | 'ai' | 'danger'
  icon: 'clock' | 'people' | 'chart' | 'document' | 'alert' | 'building'
}

/** 秒数格式化为易读时长（契约：前端把秒数格式化为易读时长；分钟/小时边界向下取整防进位溢出）。 */
export function formatDuration(seconds: number): string {
  if (seconds < 60) return `${Math.floor(seconds)} 秒`
  if (seconds < 3600) return `${Math.floor(seconds / 60)} 分钟`
  return `${(seconds / 3600).toFixed(1)} 小时`
}

export interface SourceSlice {
  label: string
  count: number
}

/** 来源分布（Product Design PAGE-CS-001：统计包含来源）；五渠道固定键，缺省 0。 */
export function buildSourceSlices(stats: ConversationStatisticsResponse | null): SourceSlice[] {
  if (!stats) return []
  return [
    { label: '网页', count: stats.sourceCounts?.OWNER_WEB ?? 0 },
    { label: '微信', count: stats.sourceCounts?.WECHAT ?? 0 },
    { label: '电话', count: stats.sourceCounts?.PHONE ?? 0 },
    { label: '线下', count: stats.sourceCounts?.OFFLINE ?? 0 },
    { label: '其他', count: stats.sourceCounts?.OTHER ?? 0 },
  ]
}

/** 统计时间范围描述（cohort 日期 + 唯一 asOf，Product Design 要求显示）。 */
export function buildStatsMeta(stats: ConversationStatisticsResponse | null): string {
  if (!stats) return ''
  const asOf = new Date(stats.asOf).toLocaleString()
  return `统计日期 ${stats.statDate}（${stats.timeZone}）· 数据时点 ${asOf}`
}

/**
 * 统计卡片：失败显示单一"不可用"卡（提示重试，不以 0 伪装）；
 * 加载中显示占位；零样本显示"暂无样本"。
 */
export function buildSummaryStats(
  stats: ConversationStatisticsResponse | null,
  loaded: boolean,
  error: boolean,
): StatCard[] {
  if (error) {
    return [{ label: '会话统计', value: '不可用', note: '点击重试获取统计', tone: 'warning', icon: 'clock' }]
  }
  const ready = loaded && stats !== null
  const medianLabel = !ready
    ? '—'
    : stats.firstResponseSampleCount === 0
      ? '暂无样本'
      : formatDuration(stats.firstResponseMedianSeconds ?? 0)
  return [
    { label: '对话总数', value: ready ? stats.totalCount : '—', note: '当前筛选全量', tone: 'brand', icon: 'people' },
    { label: '待处理', value: ready ? stats.openCount : '—', note: '当前筛选全量', tone: 'warning', icon: 'clock' },
    { label: '人工接管', value: ready ? stats.humanTakeoverCount : '—', note: '当前筛选全量', tone: 'ai', icon: 'people' },
    { label: '已解决', value: ready ? stats.resolvedCount : '—', note: '当前筛选全量', tone: 'success', icon: 'chart' },
    { label: '未首响', value: ready ? stats.unansweredCount : '—', note: '无人工回复', tone: 'warning', icon: 'clock' },
    {
      label: '首响中位数',
      value: medianLabel,
      note: ready ? `${stats.firstResponseSampleCount} 个样本` : '当前筛选全量',
      tone: 'success',
      icon: 'chart',
    },
    { label: '意图主题', value: '暂不可用', note: 'B04 暂缓（D22）', tone: 'ai', icon: 'alert' },
  ]
}
