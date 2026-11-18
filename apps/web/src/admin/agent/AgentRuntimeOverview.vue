<script setup lang="ts">
import { computed } from 'vue'
import {
  getAgentRuntimeOverview,
  type AgentRuntimeOverview as Overview,
  type RuntimeOperationsAgentType,
} from '@property-agent/api-client'
import { requireApiData } from '@/shared/api/errors'
import { useScopedOverview } from '../useScopedOverview'

const timeFormatter = new Intl.DateTimeFormat('zh-CN', {
  timeZone: 'Asia/Shanghai',
  month: '2-digit',
  day: '2-digit',
  hour: '2-digit',
  minute: '2-digit',
  second: '2-digit',
  hourCycle: 'h23',
})
const agentName: Record<RuntimeOperationsAgentType, string> = {
  CUSTOMER_SERVICE: '客服',
  WORK_ORDER: '工单',
  COLLECTION: '催缴',
}

const availableAlerts = new Set<string>(['RECENT_FAILURE_LIMIT', 'RUNNING_AGE_LIMIT'])
const timestampPattern = /^\d{4}-\d{2}-\d{2}T(?:[01]\d|2[0-3]):[0-5]\d:[0-5]\d(?:\.\d+)?(?:Z|[+-]\d{2}:\d{2})$/i

function isIntegerInRange(value: unknown, minimum = 0, maximum = Infinity): value is number {
  return typeof value === 'number' && Number.isInteger(value) && value >= minimum && value <= maximum
}

function isCalendarDate(value: unknown): value is string {
  if (typeof value !== 'string' || !/^\d{4}-\d{2}-\d{2}$/.test(value)) return false
  const date = new Date(value + 'T00:00:00Z')
  return Number.isFinite(date.getTime()) && date.toISOString().slice(0, 10) === value
}

function isAvailableOverview(data: Overview): boolean {
  const { snapshot, thresholds, alerts } = data
  if (data.availability !== 'AVAILABLE' || !snapshot || !thresholds) return false

  const { observedAt, agentTypes, activeRuns, dailyRuns, recentFailures, longRunning } = snapshot
  if (typeof observedAt !== 'string' || !timestampPattern.test(observedAt)
    || !isCalendarDate(observedAt.slice(0, 10)) || !Number.isFinite(Date.parse(observedAt))) return false
  if (!Array.isArray(agentTypes) || agentTypes.length < 1 || agentTypes.length > 3
    || new Set(agentTypes).size !== agentTypes.length
    || !agentTypes.every((agent) => typeof agent === 'string' && Object.hasOwn(agentName, agent))) return false
  if (!activeRuns || ![activeRuns.queued, activeRuns.running, activeRuns.waitingApproval, activeRuns.waitingHuman]
    .every((count) => isIntegerInRange(count))) return false
  if (!Array.isArray(dailyRuns) || dailyRuns.length !== 7
    || !dailyRuns.every((day) => day && isCalendarDate(day.date) && isIntegerInRange(day.count))
    || new Set(dailyRuns.map((day) => day.date)).size !== dailyRuns.length) return false

  return isIntegerInRange(recentFailures) && isIntegerInRange(longRunning)
    && isIntegerInRange(thresholds.failureWindowMinutes, 1, 1440)
    && isIntegerInRange(thresholds.failureCountThreshold, 1)
    && isIntegerInRange(thresholds.runningAgeSeconds, 1, 86400)
    && Array.isArray(alerts) && new Set(alerts).size === alerts.length
    && alerts.every((alert) => availableAlerts.has(alert))
}

const { overview, loading, failed: requestFailed, sessionChanged, refresh } = useScopedOverview<Overview>(async (signal, expectedScope) => {
  const data = requireApiData(await getAgentRuntimeOverview({
    signal, headers: { 'X-Expected-Overview-Scope': expectedScope }, throwOnError: false,
  }), 'Runtime 概览响应为空')
  return isAvailableOverview(data) ? data : null
})
const snapshot = computed(() => overview.value?.snapshot ?? null)
const alerts = computed(() => overview.value?.alerts ?? [])
const maxDailyRuns = computed(() => Math.max(1, ...(snapshot.value?.dailyRuns ?? []).map((day) => day.count)))
</script>

<template>
  <section class="runtime-overview" aria-labelledby="runtime-overview-title">
    <div class="overview-header">
      <div>
        <h2 id="runtime-overview-title">Runtime 运行概览</h2>
        <p v-if="snapshot" class="overview-meta snapshot-meta">
          <span>{{ snapshot.agentTypes.map((agent) => agentName[agent]).join('、') }} Agent</span>
          <span>采样于 <time :datetime="snapshot.observedAt">{{ timeFormatter.format(new Date(snapshot.observedAt)) }}</time>（上海时间）</span>
        </p>
      </div>
      <el-button size="small" :loading="loading" @click="refresh">刷新</el-button>
    </div>

    <el-alert
      v-if="requestFailed"
      type="warning"
      :title="snapshot ? 'Runtime 刷新失败' : 'Runtime 数据暂不可用'"
      :description="sessionChanged ? '会话已变更，请重新加载页面。' : snapshot ? '以下为上次采样的数据，可以刷新重试。' : '可以刷新重试，控制项与失败任务仍可单独查询。'"
      :closable="false"
      show-icon
    />
    <p v-else-if="!snapshot" class="overview-meta" role="status">正在读取 Runtime 状态…</p>
    <template v-if="snapshot && overview">
      <dl class="active-runs" aria-label="当前运行记录">
        <div><dt>排队中</dt><dd>{{ snapshot.activeRuns.queued }}</dd></div>
        <div><dt>运行中</dt><dd>{{ snapshot.activeRuns.running }}</dd></div>
        <div><dt>待审批</dt><dd>{{ snapshot.activeRuns.waitingApproval }}</dd></div>
        <div><dt>待人工</dt><dd>{{ snapshot.activeRuns.waitingHuman }}</dd></div>
      </dl>

      <div class="overview-details">
        <div class="trend-section">
          <h3>近 7 天新建运行</h3>
          <ul class="daily-runs">
            <li v-for="day in snapshot.dailyRuns" :key="day.date">
              <time :datetime="day.date">{{ day.date.slice(5) }}</time>
              <span class="daily-track" aria-hidden="true">
                <span :style="{ width: day.count / maxDailyRuns * 100 + '%' }" />
              </span>
              <span class="daily-count">{{ day.count }}</span>
            </li>
          </ul>
        </div>
        <div class="threshold-section">
          <h3>阈值告警</h3>
          <ul class="thresholds">
            <li>
              <div>
                <strong>近 {{ overview.thresholds.failureWindowMinutes }} 分钟失败 {{ snapshot.recentFailures }} 次</strong>
                <p>达到 {{ overview.thresholds.failureCountThreshold }} 次时告警</p>
              </div>
              <el-tag v-if="alerts.includes('RECENT_FAILURE_LIMIT')" size="small" type="warning">已触发</el-tag>
            </li>
            <li>
              <div>
                <strong>运行达到 {{ overview.thresholds.runningAgeSeconds }} 秒的记录 {{ snapshot.longRunning }} 条</strong>
                <p>至少有 1 条时告警</p>
              </div>
              <el-tag v-if="alerts.includes('RUNNING_AGE_LIMIT')" size="small" type="warning">已触发</el-tag>
            </li>
          </ul>
          <p v-if="alerts.length === 0" class="overview-meta">当前未触发告警</p>
        </div>
      </div>
    </template>
  </section>
</template>

<style scoped>
.runtime-overview {
  min-width: 0;
  padding: var(--spacing-4);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-md);
  background: var(--color-surface);
}

.overview-header {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--spacing-3);
  margin-bottom: var(--spacing-3);
}

.overview-header h2,
.overview-details h3 {
  margin: 0;
  color: var(--color-text-primary);
  font-size: var(--font-size-h3);
}

.overview-meta {
  margin: var(--spacing-1) 0 0;
  color: var(--color-text-secondary);
  font-size: var(--font-size-secondary);
  overflow-wrap: anywhere;
}

.snapshot-meta {
  display: flex;
  flex-wrap: wrap;
  column-gap: var(--spacing-3);
}

.snapshot-meta span { white-space: nowrap; }

.runtime-overview > :deep(.el-alert) {
  --el-color-warning: var(--color-warning-text);
  margin-bottom: var(--spacing-3);
}

.active-runs {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: var(--spacing-3);
  margin: 0;
  padding: var(--spacing-3) 0;
  border-block: 1px solid var(--color-border);
}

.active-runs dt,
.daily-runs time,
.thresholds p {
  color: var(--color-text-secondary);
  font-size: var(--font-size-secondary);
}

.active-runs dd {
  margin: var(--spacing-1) 0 0;
  color: var(--color-text-primary);
  font-size: var(--font-size-h2);
  font-weight: 600;
  font-variant-numeric: tabular-nums;
  overflow-wrap: anywhere;
}

.overview-details {
  display: grid;
  grid-template-columns: minmax(0, 6fr) minmax(0, 5fr);
  gap: var(--spacing-5);
  padding-top: var(--spacing-4);
}

.daily-runs,
.thresholds {
  display: grid;
  gap: var(--spacing-2);
  margin: var(--spacing-2) 0 0;
  padding: 0;
  list-style: none;
}

.daily-runs li {
  display: grid;
  grid-template-columns: 4em minmax(0, 1fr) minmax(2ch, auto);
  align-items: center;
  gap: var(--spacing-2);
}

.daily-track {
  height: 0.5rem;
  overflow: hidden;
  border-radius: var(--radius-pill);
  background: var(--color-surface-soft);
}

.daily-track > span {
  display: block;
  height: 100%;
  background: var(--color-brand-600);
}

.daily-count {
  color: var(--color-text-primary);
  text-align: right;
  font-size: var(--font-size-secondary);
  font-variant-numeric: tabular-nums;
}

.thresholds li {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--spacing-2);
  padding-bottom: var(--spacing-2);
  border-bottom: 1px solid var(--color-border);
}

.thresholds strong { color: var(--color-text-primary); }
.thresholds p { margin: var(--spacing-1) 0 0; }

@media (max-width: 720px) {
  .overview-details { grid-template-columns: minmax(0, 1fr); gap: var(--spacing-4); }
  .active-runs { grid-template-columns: repeat(2, minmax(0, 1fr)); }
}
</style>
