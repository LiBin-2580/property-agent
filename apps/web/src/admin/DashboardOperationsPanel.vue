<script setup lang="ts">
import { getDashboardOperations, type DashboardOperations } from '@property-agent/api-client'
import { requireApiData } from '@/shared/api/errors'
import { useScopedOverview } from './useScopedOverview'

defineProps<{ activityOnly?: boolean }>()

const facts: Record<DashboardOperations['facts'][number]['metric'], string> = {
  PENDING_WORK_ITEMS: '我的待办',
  OVERDUE_WORK_ORDERS: '超时工单',
  PENDING_APPROVALS: '当前账号待审批',
  ACTIVE_DISPUTES: '服务争议',
  PAUSED_AGENTS: '暂停范围',
  ARREARS_BILLS: '欠费账单',
}

const activityLabels: Record<DashboardOperations['activity']['items'][number]['type'], string> = {
  STAFF_CONVERSATION_CREATED: '客服创建会话',
  CONVERSATION_WORK_ORDER_CREATED: '会话转为工单',
  BATCH_WORK_ORDER_ASSIGNED: '工单完成批量派单',
  CHARGE_STANDARDS_IMPORTED: '已导入收费标准',
  CHARGE_STANDARD_ADJUSTED: '收费标准已调价',
  COLLECTION_TASK_CREATED: '已创建催缴任务',
  COLLECTION_REMINDER_BATCH_COMPLETED: '催缴批次处理结束',
  AGENT_CONTROL_PAUSED: 'Agent 范围已暂停',
  AGENT_CONTROL_RESUMED: 'Agent 范围已恢复',
}

const healthLabels: Record<DashboardOperations['health'], string> = {
  ATTENTION: '需要关注',
  NO_ALERT: '未发现待关注信号',
  UNAVAILABLE: '状态不可用',
}

const timestampPattern = /^\d{4}-\d{2}-\d{2}T(?:[01]\d|2[0-3]):[0-5]\d:[0-5]\d(?:\.\d+)?(?:Z|[+-]\d{2}:\d{2})$/i

function isTimestamp(value: unknown): boolean {
  if (typeof value !== 'string' || !timestampPattern.test(value) || !Number.isFinite(Date.parse(value))) {
    return false
  }
  const calendarDate = value.slice(0, 10)
  const date = new Date(calendarDate + 'T00:00:00Z')
  return Number.isFinite(date.getTime()) && date.toISOString().slice(0, 10) === calendarDate
}

function isValidOverview(data: DashboardOperations): boolean {
  const { asOf, health, facts: metrics, activity } = data
  if (!isTimestamp(asOf) || typeof health !== 'string' || !Object.hasOwn(healthLabels, health)) return false
  if (!Array.isArray(metrics) || !metrics.every((fact) => fact
    && typeof fact.metric === 'string' && Object.hasOwn(facts, fact.metric)
    && (fact.count === null || (Number.isInteger(fact.count) && fact.count >= 0)))
    || new Set(metrics.map((fact) => fact.metric)).size !== metrics.length) return false

  return (activity?.status === 'AVAILABLE' || activity?.status === 'UNAVAILABLE')
    && Array.isArray(activity.items) && activity.items.length <= 12
    && activity.items.every((item) => item && typeof item.type === 'string'
      && Object.hasOwn(activityLabels, item.type) && isTimestamp(item.occurredAt))
}

const { overview: snapshot, loading, failed, sessionChanged, refresh } = useScopedOverview<DashboardOperations>(async (signal, expectedScope) => {
  const data = requireApiData(await getDashboardOperations({
    signal, headers: { 'X-Expected-Overview-Scope': expectedScope }, throwOnError: false,
  }), '运营概览响应为空')
  return isValidOverview(data) ? data : null
})

const shanghaiTime = new Intl.DateTimeFormat('zh-CN', {
  timeZone: 'Asia/Shanghai',
  hour: '2-digit',
  minute: '2-digit',
  second: '2-digit',
  hourCycle: 'h23',
})

function timeLabel(value: string) {
  return shanghaiTime.format(new Date(value))
}

</script>

<template>
  <section class="operations-overview" aria-labelledby="dashboard-operations-heading">
    <header class="overview-heading">
      <h2 id="dashboard-operations-heading">运营概览</h2>
      <div class="overview-actions">
        <span v-if="snapshot" class="secondary">
          更新于 <time :datetime="snapshot.asOf">{{ timeLabel(snapshot.asOf) }}</time>（上海时间）
        </span>
        <el-button size="small" :loading="loading" @click="refresh">刷新概览</el-button>
      </div>
    </header>

    <p v-if="sessionChanged" class="overview-message" role="alert">会话已变更，请重新加载页面。</p>
    <p v-else-if="failed" class="overview-message" role="alert">
      {{ snapshot ? '运营概览刷新失败，以下为上次更新的数据。' : '运营概览暂不可用，可以刷新重试。' }}
    </p>
    <p v-else-if="!snapshot" class="overview-message" role="status">正在加载运营概览…</p>
    <div v-if="snapshot" class="overview-body" :class="{ 'is-activity-only': activityOnly }">
      <section v-if="!activityOnly" class="facts-pane" aria-labelledby="dashboard-operations-facts">
        <div class="pane-heading">
          <h3 id="dashboard-operations-facts">事实摘要</h3>
          <span class="health-status" :data-health="snapshot.health">{{ healthLabels[snapshot.health] }}</span>
        </div>
        <dl v-if="snapshot.facts.length" class="metric-list">
          <div v-for="fact in snapshot.facts" :key="fact.metric" class="metric-line">
            <dt>{{ facts[fact.metric] }}</dt>
            <dd :class="{ secondary: fact.count === null }">{{ fact.count ?? '不可用' }}</dd>
          </div>
        </dl>
        <p v-else class="overview-message">事实摘要暂不可用。</p>
      </section>

      <section class="activity-pane" aria-labelledby="dashboard-operations-activity">
        <div class="pane-heading">
          <h3 id="dashboard-operations-activity">今日业务动态</h3>
          <router-link class="audit-link" to="/admin/audit-events">查看审计记录</router-link>
        </div>
        <p v-if="snapshot.activity.status === 'UNAVAILABLE'" class="overview-message">业务动态暂不可用。</p>
        <p v-else-if="!snapshot.activity.items.length" class="overview-message">今日暂无可见业务动态。</p>
        <ol v-else class="activity-list">
          <li v-for="(item, index) in snapshot.activity.items" :key="index">
            <span>{{ activityLabels[item.type] }}</span>
            <time :datetime="item.occurredAt">{{ timeLabel(item.occurredAt) }}</time>
          </li>
        </ol>
      </section>
    </div>
  </section>
</template>

<style scoped>
.operations-overview {
  min-width: 0;
  padding: var(--spacing-5);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-md);
  background: var(--color-surface);
}

.overview-heading,
.overview-actions,
.pane-heading {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: var(--spacing-2) var(--spacing-4);
}

.overview-heading {
  padding-bottom: var(--spacing-3);
  border-bottom: 1px solid var(--color-border);
}

h2,
h3 {
  margin: 0;
  color: var(--color-text-primary);
}

h2 {
  font-size: var(--font-size-h2);
  line-height: var(--line-height-h2);
}

h3 {
  font-size: var(--font-size-h3);
  line-height: var(--line-height-h3);
}

.overview-body {
  display: grid;
  grid-template-columns: minmax(0, 1fr) minmax(0, 1fr);
  gap: var(--spacing-5);
  padding-top: var(--spacing-4);
}

.overview-body.is-activity-only {
  grid-template-columns: minmax(0, 1fr);
}

.is-activity-only .activity-pane {
  padding-top: 0;
  padding-left: 0;
  border-top: 0;
  border-left: 0;
}

.activity-pane {
  min-width: 0;
  padding-left: var(--spacing-5);
  border-left: 1px solid var(--color-border);
}

.health-status {
  color: var(--color-text-secondary);
  font-size: var(--font-size-secondary);
  font-weight: 600;
}

.health-status[data-health='ATTENTION'] {
  color: var(--color-warning-text);
}

.health-status[data-health='NO_ALERT'] {
  color: var(--color-success-text);
}

.metric-list,
.activity-list {
  margin: var(--spacing-3) 0 0;
  padding: 0;
  list-style: none;
}

.metric-line,
.activity-list li {
  display: flex;
  justify-content: space-between;
  align-items: baseline;
  gap: var(--spacing-3);
  min-height: 30px;
  padding-block: var(--spacing-2);
  border-top: 1px solid var(--color-border);
}

.metric-line dd {
  margin: 0;
  font-weight: 600;
}

.activity-list time {
  flex-shrink: 0;
}

time,
.metric-line dd {
  font-variant-numeric: tabular-nums;
}

.secondary,
.activity-list time,
.overview-message {
  color: var(--color-text-secondary);
  font-size: var(--font-size-secondary);
}

.overview-message {
  margin: var(--spacing-3) 0 0;
}

.audit-link {
  color: var(--color-brand-600);
  font-size: var(--font-size-secondary);
  text-underline-offset: 0.18em;
}

@media (max-width: 760px) {
  .overview-body {
    grid-template-columns: minmax(0, 1fr);
    gap: var(--spacing-4);
  }

  .activity-pane {
    padding-top: var(--spacing-4);
    padding-left: 0;
    border-top: 1px solid var(--color-border);
    border-left: 0;
  }
}
</style>
