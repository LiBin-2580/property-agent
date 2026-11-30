<script setup lang="ts">
/**
 * PAGE-HOME-001：管理端首页（AI 运营驾驶舱）。
 *
 * P018 预览：把“我的待办”作为当前工作的主航道，紧急工单占一个完整的
 * 记录镜头；其余指标、审批、暂停与业务动态退到右侧账页。
 * 所有数字仍来自 getDashboardSummary / listMyWorkItems 的真实字段，
 * 不改接口、权限、筛选或分页语义。
 */
import { ref, computed, onMounted, onUnmounted } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { exportDashboardBriefing, getDashboardSummary, internalMe, listMyWorkItems, type DashboardSummary, type WorkItemResponse, type WorkItemStatus } from '@property-agent/api-client'
import { useAuthStore } from '@/stores/auth'
import { errorMessage, hasProblemCode, problemStatus, requireApiData } from '@/shared/api/errors'
import { staffSessionScope } from '@/shared/api/sessionScope'
import DashboardOperationsPanel from './DashboardOperationsPanel.vue'
import PropertyMark from '@/shared/brand/PropertyMark.vue'
import WorkOrderMark from '@/shared/brand/WorkOrderMark.vue'
import { triggerCsvDownload } from './collection/collectionExport'

const auth = useAuthStore()
const router = useRouter()
const pageScope = auth.user ? staffSessionScope(auth.user) : null
const briefingSessionChanged = '会话已变更，请重新加载页面'
let briefingRequest: InstanceType<typeof window.AbortController> | undefined
let briefingNeedsRecheck = false
const loading = ref(false)
const exportingBriefing = ref(false)
const checkingBriefingSession = ref(false)
const dashboardError = ref('')
const dashboard = ref<DashboardSummary | null>(null)

const displayName = computed(() => auth.user?.displayName || auth.user?.username || '物业人员')
const communityName = computed(() => auth.user?.communityName || '当前小区')
const roleText = computed(() => {
  const labels: Record<string, string> = { 'ROLE-001': '经理', 'ROLE-002': '客服', 'ROLE-003': '计费', 'ROLE-004': '维修' }
  return (auth.user?.roles ?? []).map((role) => labels[role] || role).join(' · ') || '物业人员'
})
const todayLabel = computed(() => {
  const now = new Date()
  const weekdays = ['周日', '周一', '周二', '周三', '周四', '周五', '周六']
  return `${now.getMonth() + 1} 月 ${now.getDate()} 日 · ${weekdays[now.getDay()]}`
})
const canReadApprovals = computed(() => auth.hasAnyRole(['ROLE-001', 'ROLE-002', 'ROLE-003']))
const canExportBriefing = computed(() => auth.hasAnyRole(['ROLE-001', 'ROLE-002', 'ROLE-003', 'ROLE-004']))
const canOpenWorkOrders = computed(() => auth.hasAnyRole(['ROLE-001', 'ROLE-002']))

const summaryStats = computed(() => [
  { label: '我的待办', value: dashboard.value?.pendingWorkItems ?? '-', note: '当前账号可见', tone: 'brand', key: 'work' },
  { label: '超时工单', value: dashboard.value?.overdueWorkOrders ?? '-', note: '需要人到场', tone: 'warning', key: 'overdue' },
  { label: '当前账号待审批', value: dashboard.value?.pendingApprovals ?? '-', note: 'L2 人工确认', tone: 'danger', key: 'approval' },
  { label: '服务争议', value: dashboard.value?.activeDisputes ?? '-', note: '等待协调', tone: 'success', key: 'dispute' },
])

const shiftFacts = computed(() => summaryStats.value.filter((stat) => stat.key !== 'overdue'))
const pausedAgents = computed(() => dashboard.value?.pausedAgents ?? null)

const unavailableCount = computed(() => {
  if (!dashboard.value) return 0
  let count = 0
  if (dashboard.value.pendingWorkItems == null) count++
  if (dashboard.value.overdueWorkOrders == null) count++
  if (dashboard.value.pendingApprovals == null) count++
  if (dashboard.value.activeDisputes == null) count++
  if (dashboard.value.pausedAgents == null) count++
  if (dashboard.value.arrearsSummary == null) count++
  return count
})

const leadWorkItem = computed(() => workItems.value.find((item) => item.type === 'WORK_ORDER_TIMEOUT')
  ?? workItems.value.find((item) => item.status === 'PENDING')
  ?? workItems.value[0]
  ?? null)
const queueItems = computed(() => workItems.value.filter((item) => item.id !== leadWorkItem.value?.id))
const leadContext = computed(() => {
  const item = leadWorkItem.value
  if (!item) return ''
  const owner = item.assignedToName ? `当前负责人：${item.assignedToName}。` : '当前还没有负责人。'
  return `${owner}本项来自${workItemTypeText(item.type)}，到期时间与状态取自服务端记录。`
})

async function loadDashboard() {
  if (loading.value) return
  loading.value = true
  dashboardError.value = ''
  try {
    const { data, error } = await getDashboardSummary()
    if (error) throw error
    if (!data) throw new Error('看板响应为空')
    dashboard.value = data
  } catch (error) {
    dashboard.value = null
    dashboardError.value = errorMessage(error, '看板数据加载失败')
  } finally {
    loading.value = false
  }
}

function goApprovals() {
  void router.push('/admin/approvals')
}

function matchesBriefingScope(expectedScope: string) {
  return !!auth.user && staffSessionScope(auth.user) === expectedScope
}

function clearBriefingRequest() {
  briefingRequest = undefined
  exportingBriefing.value = false
  checkingBriefingSession.value = false
}

function cancelBriefingDownload() {
  const pending = briefingRequest
  clearBriefingRequest()
  pending?.abort()
}

function briefingWindowActive() {
  return document.visibilityState === 'visible' && document.hasFocus()
}

function onWindowBlur() {
  briefingNeedsRecheck = !!pageScope && canExportBriefing.value
  if (briefingRequest) cancelBriefingDownload()
}

function onWindowFocus() {
  if (!briefingNeedsRecheck || !briefingWindowActive()) return
  briefingNeedsRecheck = false
  if (pageScope && canExportBriefing.value) void recheckBriefingSession(pageScope)
}

function onVisibilityChange() {
  if (document.visibilityState === 'visible') onWindowFocus()
  else onWindowBlur()
}

async function confirmBriefingSession(expectedScope: string, request: InstanceType<typeof window.AbortController>) {
  if (!matchesBriefingScope(expectedScope)) {
    ElMessage.warning(briefingSessionChanged)
    return false
  }

  const timeout = window.setTimeout(() => request.abort(), 15_000)
  try {
    const result = await internalMe({ signal: request.signal, cache: 'no-store', throwOnError: false })
    if (briefingRequest !== request) return false
    request.signal.throwIfAborted()
    if (result.response?.status !== 403
      && staffSessionScope(requireApiData(result, '当前会话响应为空')) === expectedScope
      && matchesBriefingScope(expectedScope)) return true
    ElMessage.warning(briefingSessionChanged)
    return false
  } finally {
    window.clearTimeout(timeout)
  }
}

function reportBriefingError(error: unknown, expectedScope: string, fallback: string) {
  if (!matchesBriefingScope(expectedScope) || hasProblemCode(error, ['DASHBOARD_SESSION_CHANGED'])) {
    ElMessage.warning(briefingSessionChanged)
    return
  }
  const message = problemStatus(error) === 401 ? '登录已过期，请重新登录' : fallback
  ElMessage.error(errorMessage(error, message))
}

async function recheckBriefingSession(expectedScope: string) {
  const request = new window.AbortController()
  briefingRequest = request
  checkingBriefingSession.value = true
  try {
    await confirmBriefingSession(expectedScope, request)
  } catch (error) {
    if (briefingRequest === request) reportBriefingError(error, expectedScope, '暂时无法核验简报导出的会话')
  } finally {
    if (briefingRequest === request) clearBriefingRequest()
  }
}

async function downloadBriefing() {
  if (!pageScope || !canExportBriefing.value || briefingRequest || briefingNeedsRecheck || !briefingWindowActive()) return
  const request = new window.AbortController()
  briefingRequest = request
  exportingBriefing.value = true
  try {
    if (!await confirmBriefingSession(pageScope, request) || briefingRequest !== request) return
    const result = await exportDashboardBriefing({
      headers: { 'X-Expected-Overview-Scope': pageScope }, parseAs: 'blob', throwOnError: false,
      signal: request.signal,
    })
    if (briefingRequest !== request) return
    const data = requireApiData(result, '导出简报响应为空')
    const { response } = result
    if (!response?.ok || !(data instanceof window.Blob) || data.size === 0
      || !/^text\/csv(?:\s*;|$)/i.test(data.type)) {
      ElMessage.error('服务器未返回可下载的 CSV 文件')
      return
    }
    if (!await confirmBriefingSession(pageScope, request) || briefingRequest !== request) return
    const disposition = response.headers.get('Content-Disposition')
    const filename = disposition?.match(/filename="?(dashboard-briefing-\d{14}\.csv)"?(?:;|$)/i)?.[1]
      ?? 'dashboard-briefing.csv'
    triggerCsvDownload(data, filename)
  } catch (error) {
    if (briefingRequest === request) reportBriefingError(error, pageScope, '导出简报失败')
  } finally {
    if (briefingRequest === request) clearBriefingRequest()
  }
}

// 我的待办：按当前账号角色可见范围只读查询（P016-B02-C01，FR-OPS-004）。
const workItems = ref<WorkItemResponse[]>([])
const workItemTotal = ref(0)
const workItemStatus = ref<WorkItemStatus | ''>('')
const workItemsLoading = ref(false)
const workItemsError = ref('')
const workItemPageSize = 20
const workItemsHasMore = computed(() => workItems.value.length < workItemTotal.value)
const statusFilters: Array<{ label: string; value: WorkItemStatus | '' }> = [
  { label: '待处理', value: 'PENDING' },
  { label: '进行中', value: 'IN_PROGRESS' },
  { label: '全部', value: '' },
]

async function loadWorkItems(reset = true) {
  if (reset) {
    workItems.value = []
    workItemTotal.value = 0
  }
  workItemsLoading.value = true
  workItemsError.value = ''
  try {
    const { data, error } = await listMyWorkItems({
      query: {
        offset: workItems.value.length,
        limit: workItemPageSize,
        status: workItemStatus.value || undefined,
      },
    })
    if (error) throw error
    if (!data) throw new Error('待办响应为空')
    workItems.value = reset ? data.items : [...workItems.value, ...data.items]
    workItemTotal.value = data.total
  } catch (error) {
    workItemsError.value = errorMessage(error, '待办加载失败')
  } finally {
    workItemsLoading.value = false
  }
}

function reloadWorkItems() {
  void loadWorkItems(true)
}

function loadMoreWorkItems() {
  void loadWorkItems(false)
}

function chooseStatus(value: WorkItemStatus | '') {
  if (workItemStatus.value === value) return
  workItemStatus.value = value
  reloadWorkItems()
}

function workItemStatusText(status: string): string {
  return ({ PENDING: '待处理', IN_PROGRESS: '进行中', DONE: '已完成', CANCELLED: '已取消' } as Record<string, string>)[status] || status
}

function workItemTypeText(type: string): string {
  return ({
    CONVERSATION: '待处理对话',
    WORK_ORDER_INSPECTION: '工单验收',
    WORK_ORDER_TIMEOUT: '超时工单',
    COLLECTION: '催缴任务',
    FAILED_TASK: '失败任务',
  } as Record<string, string>)[type] || type
}

function formatWorkItemTime(value?: string | null): string {
  if (!value) return ''
  const date = new Date(value)
  return Number.isNaN(date.getTime()) ? '' : date.toLocaleString('zh-CN', { hour12: false, month: 'numeric', day: 'numeric', hour: '2-digit', minute: '2-digit' })
}

function workItemDue(value?: string | null): string {
  if (!value) return '无时限'
  const due = Date.parse(value)
  if (!Number.isFinite(due)) return '时限未读取'
  const diff = due - Date.now()
  if (diff <= 0) return '已超时'
  const minutes = Math.max(1, Math.round(diff / 60_000))
  if (minutes < 60) return `${minutes} 分钟后`
  const hours = Math.floor(minutes / 60)
  return `${hours} 小时 ${minutes % 60} 分后`
}

function workItemTone(item: WorkItemResponse): 'urgent' | 'progress' | 'done' | 'waiting' | 'neutral' {
  if (item.type === 'WORK_ORDER_TIMEOUT' || item.status === 'PENDING') return 'urgent'
  if (item.status === 'IN_PROGRESS') return 'progress'
  if (item.status === 'DONE') return 'done'
  if (item.status === 'CANCELLED') return 'neutral'
  return 'waiting'
}

function canOpenWorkOrder(item: WorkItemResponse): boolean {
  return canOpenWorkOrders.value && item.type.startsWith('WORK_ORDER')
}

function openWorkItem(item: WorkItemResponse | null) {
  if (!item || !canOpenWorkOrder(item)) return
  void router.push({ name: 'admin-workorder-detail', params: { workOrderId: item.objectId } })
}

onMounted(() => {
  document.addEventListener('visibilitychange', onVisibilityChange)
  window.addEventListener('blur', onWindowBlur)
  window.addEventListener('focus', onWindowFocus)
  void loadDashboard()
  void loadWorkItems(true)
})

onUnmounted(() => {
  document.removeEventListener('visibilitychange', onVisibilityChange)
  window.removeEventListener('blur', onWindowBlur)
  window.removeEventListener('focus', onWindowFocus)
  cancelBriefingDownload()
})
</script>

<template>
  <div v-loading="loading" class="admin-home p018-admin-home">
    <header class="shift-head">
      <div class="shift-title">
        <p class="p018-eyebrow">{{ communityName }} · {{ todayLabel }}</p>
        <h1>工作台</h1>
        <p class="shift-sub">
          {{ displayName }}，{{ roleText }}。当前有 {{ dashboard?.pendingWorkItems ?? '-' }} 项可见待办，
          其中 {{ dashboard?.overdueWorkOrders ?? '-' }} 件超时。
        </p>
      </div>
      <div class="head-tools p018-glass">
        <span class="model-chip">
          <span class="model-mark" aria-hidden="true"><PropertyMark /></span>
          <span class="model-copy">
            <strong>AI 服务已接入</strong>
            <small>建议与执行状态分开显示</small>
          </span>
        </span>
        <el-button
          v-if="canExportBriefing"
          type="primary"
          plain
          class="export-briefing"
          :loading="exportingBriefing"
          :disabled="checkingBriefingSession"
          @click="downloadBriefing"
        >
          导出简报
        </el-button>
      </div>
    </header>

    <section class="shift-strip" aria-label="当前工作摘要">
      <div class="shift-lead">
        <div class="shift-lead-copy">
          <span class="shift-label">超时工单</span>
          <strong>{{ dashboard?.overdueWorkOrders ?? '—' }}</strong>
          <span class="shift-note">件需要人到场</span>
        </div>
        <span class="shift-pulse" aria-hidden="true" />
      </div>
      <dl class="shift-facts">
        <div v-for="stat in shiftFacts" :key="stat.key" class="shift-fact">
          <dt>{{ stat.label }}</dt>
          <dd>{{ stat.value }}</dd>
          <span>{{ stat.note }}</span>
        </div>
      </dl>
    </section>

    <el-alert
      v-if="dashboardError"
      title="看板摘要暂不可用"
      type="warning"
      show-icon
      :closable="false"
      class="unavailable-alert"
    >
      {{ dashboardError }}
      <el-button link type="primary" @click="loadDashboard">重试看板</el-button>
    </el-alert>
    <el-alert
      v-else-if="unavailableCount > 0"
      :title="`${unavailableCount} 项指标暂不可用`"
      description="部分看板数据查询失败，显示为 '-' 的指标暂不可用，不影响其他功能。"
      type="warning"
      show-icon
      :closable="false"
      class="unavailable-alert"
    />

    <div class="home-grid">
      <section class="queue-board" aria-label="我的待办列表">
        <header class="queue-head">
          <div>
            <p class="p018-eyebrow">待办队列</p>
            <h2>我的待办</h2>
            <p>按到期时间排列，先处理需要人到场的那一件。</p>
          </div>
          <div class="p018-segment" role="group" aria-label="筛选我的待办">
            <button
              v-for="filter in statusFilters"
              :key="filter.label"
              type="button"
              :aria-pressed="workItemStatus === filter.value"
              @click="chooseStatus(filter.value)"
            >
              {{ filter.label }}
            </button>
          </div>
        </header>

        <article v-if="leadWorkItem" class="lead-ticket">
          <div class="lead-copy">
            <div class="lead-topline">
              <span class="lead-pill p018-pill p018-pill-accent">
                <WorkOrderMark tone="urgent" size="sm" />
                紧急优先
              </span>
              <span class="lead-due">{{ workItemDue(leadWorkItem.dueAt) }}</span>
            </div>
            <p class="lead-type">{{ workItemTypeText(leadWorkItem.type) }} · <span class="p018-mono">{{ leadWorkItem.objectId }}</span></p>
            <h3>{{ leadWorkItem.summary }}</h3>
            <p class="lead-context">{{ leadContext }}</p>
            <dl class="lead-meta">
              <div><dt>进入队列</dt><dd>{{ formatWorkItemTime(leadWorkItem.createdAt) }}</dd></div>
              <div><dt>当前状态</dt><dd>{{ workItemStatusText(leadWorkItem.status) }}</dd></div>
              <div><dt>负责人</dt><dd>{{ leadWorkItem.assignedToName || '待接手' }}</dd></div>
            </dl>
            <div class="lead-actions">
              <button class="p018-btn p018-btn-primary" type="button" @click="openWorkItem(leadWorkItem)">
                进入工单
                <svg viewBox="0 0 20 20" fill="none" aria-hidden="true"><path d="M4 10h11M11 5l5 5-5 5" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round" /></svg>
              </button>
              <button class="p018-btn p018-btn-quiet" type="button" @click="reloadWorkItems">刷新队列</button>
            </div>
          </div>
        </article>

        <div v-if="workItemsLoading && !workItems.length" class="queue-loading" aria-busy="true">
          <p class="queue-state">正在加载待办…</p>
          <div v-for="index in 3" :key="index" class="queue-skeleton-row">
            <span class="p018-skeleton skeleton-mark" />
            <span class="p018-skeleton skeleton-copy" />
            <span class="p018-skeleton skeleton-due" />
          </div>
        </div>
        <div v-else-if="workItemsError" class="queue-state queue-error" role="alert">
          <strong>队列暂时没接上</strong>
          <span>{{ workItemsError }}</span>
          <button class="p018-btn p018-btn-quiet" type="button" @click="reloadWorkItems">重试</button>
        </div>
        <div v-else-if="!workItems.length" class="queue-state queue-empty">
          <span class="empty-ring" aria-hidden="true"><svg viewBox="0 0 24 24" fill="none"><path d="m6 12 4 4 8-9" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" /></svg></span>
          <strong>当前没有需要处理的待办</strong>
        </div>
        <ol v-else class="queue-list">
          <li v-for="item in queueItems" :key="item.id">
            <button class="queue-row" type="button" :disabled="!canOpenWorkOrder(item)" @click="openWorkItem(item)">
              <WorkOrderMark :tone="workItemTone(item)" size="sm" />
              <span class="queue-copy">
                <strong>{{ item.summary }}</strong>
                <span>{{ workItemTypeText(item.type) }} · {{ item.objectId }} · {{ workItemStatusText(item.status) }}</span>
              </span>
              <span class="queue-due" :class="{ 'is-late': workItemDue(item.dueAt) === '已超时' }">{{ workItemDue(item.dueAt) }}</span>
              <span class="queue-arrow" aria-hidden="true">↗</span>
            </button>
          </li>
        </ol>
        <button v-if="workItemsHasMore" class="load-more" type="button" :disabled="workItemsLoading" @click="loadMoreWorkItems">
          <span>{{ workItemsLoading ? '加载中…' : '加载更多' }}</span>
          <span aria-hidden="true">+</span>
        </button>
      </section>

      <aside class="home-rail" aria-label="值班账页">
        <DashboardOperationsPanel activity-only />

        <article v-if="canReadApprovals" class="rail-card approval-card">
          <div class="rail-head">
            <div>
              <p class="p018-eyebrow">L2 / Approval</p>
              <h2>待我审批</h2>
            </div>
            <span class="rail-count">{{ dashboard?.pendingApprovals ?? '-' }}</span>
          </div>
          <p>人工确认对象快照、风险等级与执行影响后再批准、退回或拒绝。</p>
          <button class="rail-link" type="button" @click="goApprovals">前往审批队列 <span aria-hidden="true">→</span></button>
        </article>

        <article class="rail-card pause-card">
          <div class="rail-head">
            <div>
              <p class="p018-eyebrow">Quiet / Ledger</p>
              <h2>Agent 暂停与欠费</h2>
            </div>
            <span class="rail-seal" aria-hidden="true"><PropertyMark /></span>
          </div>
          <div class="rail-block">
            <h3>暂停 Agent</h3>
            <div v-if="pausedAgents === null" class="rail-empty">暂停信息暂不可用</div>
            <div v-else-if="!pausedAgents.length" class="rail-empty">当前可见范围暂无暂停记录</div>
            <ul v-else class="pause-list">
              <li v-for="(item, index) in pausedAgents" :key="index">
                <strong>{{ item.scopeName || '未命名范围' }}</strong>
                <span>{{ item.reason || '未填写原因' }}</span>
              </li>
            </ul>
          </div>
          <div class="rail-block rail-arrears">
            <h3>欠费摘要</h3>
            <template v-if="dashboard?.arrearsSummary">
              <strong>{{ dashboard.arrearsSummary.count }} 笔</strong>
              <span>{{ dashboard.arrearsSummary.amount }}</span>
            </template>
            <div v-else class="rail-empty">欠费摘要暂不可用</div>
          </div>
        </article>
      </aside>
    </div>
  </div>
</template>

<style scoped>
.admin-home {
  display: flex;
  flex-direction: column;
  gap: var(--spacing-4);
  min-width: 0;
  animation: p018-reveal 420ms var(--p018-ease-out) both;
}

.shift-head {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  gap: var(--spacing-6);
  padding: var(--spacing-2) 0 var(--spacing-1);
}

.shift-title {
  min-width: 0;
}

.shift-title h1 {
  margin: 6px 0 0;
  color: var(--p018-ink);
  font-size: 27px;
  font-weight: 600;
  letter-spacing: 0.01em;
  line-height: 1.3;
}

.shift-sub {
  max-width: 620px;
  margin: 10px 0 0;
  color: var(--p018-ink-muted);
  font-size: 14px;
  line-height: 1.65;
}

.head-tools {
  display: flex;
  flex: 0 0 auto;
  align-items: center;
  gap: var(--spacing-3);
  padding: 6px 6px 6px 10px;
  border-radius: 999px;
}

.model-chip,
.model-copy {
  display: flex;
  align-items: center;
}

.model-chip {
  gap: var(--spacing-2);
  min-height: 38px;
}

.model-mark {
  width: 24px;
  height: 24px;
  color: var(--p018-accent-deep);
}

.model-copy {
  flex-direction: column;
  align-items: flex-start;
  gap: 1px;
  padding-right: var(--spacing-2);
}

.model-copy strong {
  color: var(--p018-ink);
  font-size: 12px;
  font-weight: 600;
  line-height: 1.25;
  white-space: nowrap;
}

.model-copy small {
  color: var(--p018-success);
  font-size: 12px;
  line-height: 1.25;
  white-space: nowrap;
}

.export-briefing {
  min-height: 38px;
  border-radius: 999px;
}

.shift-strip {
  display: grid;
  grid-template-columns: minmax(220px, 0.7fr) minmax(0, 2fr);
  overflow: hidden;
  border: 1px solid var(--p018-border);
  border-radius: var(--p018-radius-md);
  background: var(--p018-paper-raised);
  box-shadow: var(--p018-shadow-soft);
}

.shift-lead {
  position: relative;
  display: flex;
  align-items: center;
  gap: var(--spacing-3);
  padding: 18px 20px;
  border-right: 1px solid var(--p018-border);
  background: linear-gradient(135deg, var(--p018-accent-soft), var(--p018-paper-raised));
}

.shift-lead-copy {
  display: grid;
  gap: 2px;
}

.shift-label {
  color: var(--p018-accent-deep);
  font-size: 12px;
  font-weight: 600;
}

.shift-lead-copy strong {
  color: var(--p018-accent-deep);
  font-family: var(--p018-font-display);
  font-size: 42px;
  font-weight: 600;
  line-height: 1.05;
}

.shift-note {
  color: var(--p018-ink-muted);
  font-size: 12px;
}

.shift-pulse {
  position: absolute;
  top: 20px;
  right: 18px;
  width: 7px;
  height: 7px;
  border-radius: 50%;
  background: var(--p018-accent);
  box-shadow: 0 0 0 5px var(--p018-accent-soft);
}

.shift-facts {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  margin: 0;
}

.shift-fact {
  display: grid;
  align-content: center;
  gap: 3px;
  min-width: 0;
  padding: 14px 18px;
  border-right: 1px solid var(--p018-border);
}

.shift-fact:last-child {
  border-right: 0;
}

.shift-fact dt {
  overflow: hidden;
  color: var(--p018-ink-muted);
  font-size: 12px;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.shift-fact dd {
  margin: 0;
  color: var(--p018-ink);
  font-family: var(--p018-font-display);
  font-size: 29px;
  font-weight: 600;
  font-variant-numeric: tabular-nums;
  line-height: 1.15;
}

.shift-fact span {
  color: var(--p018-ink-muted);
  font-size: 12px;
}

.unavailable-alert {
  border-radius: var(--p018-radius-sm);
}

.home-grid {
  display: grid;
  grid-template-columns: minmax(0, 1.55fr) minmax(300px, 0.78fr);
  gap: var(--spacing-4);
  align-items: start;
}

.queue-board,
.rail-card {
  min-width: 0;
  border: 1px solid var(--p018-border);
  border-radius: var(--p018-radius-md);
  background: var(--p018-paper-raised);
  box-shadow: var(--p018-shadow-soft);
}

.queue-board {
  overflow: hidden;
}

.queue-head {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  gap: var(--spacing-4);
  padding: 18px 20px 14px;
  border-bottom: 1px solid var(--p018-border);
}

.queue-head h2 {
  margin: 4px 0 0;
  color: var(--p018-ink);
  font-family: var(--p018-font-display);
  font-size: 23px;
  font-weight: 600;
  letter-spacing: 0.01em;
  line-height: 1.3;
}

.queue-head p:last-child {
  margin: 5px 0 0;
  color: var(--p018-ink-muted);
  font-size: 12px;
}

.lead-ticket {
  display: grid;
  grid-template-columns: minmax(0, 1fr);
  margin: 16px;
  overflow: hidden;
  border: 1px solid var(--p018-border);
  border-radius: var(--p018-radius-md);
  background:
    radial-gradient(circle at 96% 0%, var(--p018-accent-soft), transparent 42%),
    linear-gradient(135deg, var(--p018-paper-raised), var(--p018-paper-sunk));
  box-shadow: inset 0 1px 0 var(--p018-specular);
  transition: border-color var(--p018-quick) ease, box-shadow var(--p018-quick) ease;
}

.lead-ticket:hover {
  border-color: var(--p018-border-strong);
  box-shadow: inset 0 1px 0 var(--p018-specular), var(--p018-shadow-soft);
}

.lead-copy {
  padding: 20px 0 20px 20px;
}

.lead-topline {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--spacing-3);
}

.lead-pill {
  border-color: transparent;
  padding-left: 4px;
  font-size: 12px;
}

.lead-pill :deep(.work-order-mark) {
  width: 24px;
  height: 24px;
  border: 0;
  background: transparent;
}

.lead-due {
  color: var(--p018-accent-deep);
  font-family: var(--p018-font-mono);
  font-size: 12px;
  font-variant-numeric: tabular-nums;
  font-weight: 600;
}

.lead-type {
  margin: 15px 0 0;
  color: var(--p018-ink-muted);
  font-family: var(--font-family-base);
  font-size: 12px;
  font-weight: 500;
  letter-spacing: 0.01em;
  line-height: 1.5;
}

.lead-copy h3 {
  max-width: 540px;
  margin: 6px 0 0;
  color: var(--p018-ink);
  font-size: 22px;
  font-weight: 600;
  line-height: 1.45;
  overflow-wrap: anywhere;
}

.lead-context {
  max-width: 540px;
  margin: 7px 0 0;
  color: var(--p018-ink-muted);
  font-size: 13px;
  line-height: 1.6;
}

.lead-meta {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: var(--spacing-3);
  margin: 18px 0 0;
  padding-top: 14px;
  border-top: 1px solid var(--p018-border);
}

.lead-meta div {
  display: grid;
  min-width: 0;
  gap: 2px;
}

.lead-meta dt {
  color: var(--p018-ink-muted);
  font-size: 12px;
}

.lead-meta dd {
  overflow: hidden;
  margin: 0;
  color: var(--p018-ink);
  font-size: 13px;
  font-weight: 600;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.lead-actions {
  display: flex;
  flex-wrap: wrap;
  gap: var(--spacing-2);
  margin-top: 18px;
}

.lead-actions svg {
  width: 18px;
  height: 18px;
}

.queue-list {
  display: grid;
  gap: 0;
  margin: 0;
  padding: 0 16px 12px;
  list-style: none;
}

.queue-list li + li {
  border-top: 1px solid var(--p018-border);
}

.queue-row {
  display: flex;
  width: 100%;
  min-height: 62px;
  align-items: center;
  gap: var(--spacing-3);
  padding: 9px 4px;
  border: 0;
  background: transparent;
  color: inherit;
  font: inherit;
  text-align: left;
  cursor: pointer;
  transition: background-color var(--p018-press) ease, padding var(--p018-press) ease;
}

.queue-row:hover:not(:disabled) {
  background: color-mix(in srgb, var(--p018-brass-soft) 32%, transparent);
}

.queue-row:active:not(:disabled) {
  background: var(--p018-brass-soft);
}

.queue-row:disabled {
  cursor: default;
}

.queue-copy {
  display: grid;
  min-width: 0;
  flex: 1;
  gap: 3px;
}

.queue-copy strong {
  overflow: hidden;
  color: var(--p018-ink);
  font-size: 13px;
  font-weight: 600;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.queue-copy span {
  overflow: hidden;
  color: var(--p018-ink-muted);
  font-size: 12px;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.queue-due {
  flex: 0 0 auto;
  color: var(--p018-ink-muted);
  font-family: var(--p018-font-mono);
  font-size: 12px;
  font-variant-numeric: tabular-nums;
}

.queue-due.is-late {
  color: var(--p018-danger);
}

.queue-arrow {
  width: 22px;
  color: var(--p018-ink-muted);
  font-size: 15px;
  text-align: center;
}

.queue-loading {
  padding: 4px 16px 16px;
}

.queue-state {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: var(--spacing-2) var(--spacing-3);
  margin: 0;
  padding: 22px 20px;
  color: var(--p018-ink-muted);
  font-size: 13px;
}

.queue-state strong {
  color: var(--p018-ink);
}

.queue-error {
  border-top: 1px solid var(--p018-danger-soft);
  background: var(--p018-danger-soft);
}

.queue-error strong {
  color: var(--p018-danger);
}

.queue-empty {
  border-top: 1px solid var(--p018-border);
}

.queue-skeleton-row {
  display: grid;
  grid-template-columns: 28px minmax(0, 1fr) 88px;
  align-items: center;
  gap: var(--spacing-3);
  min-height: 52px;
  border-top: 1px solid var(--p018-border);
}

.skeleton-mark {
  width: 28px;
  height: 28px;
}

.skeleton-copy {
  width: 64%;
  height: 12px;
}

.skeleton-due {
  width: 72px;
  height: 12px;
  justify-self: end;
}

.load-more {
  display: flex;
  width: calc(100% - 32px);
  min-height: 38px;
  align-items: center;
  justify-content: space-between;
  margin: 0 16px 16px;
  padding: 0 14px;
  border: 1px dashed var(--p018-border-strong);
  border-radius: var(--p018-radius-sm);
  background: transparent;
  color: var(--p018-ink-muted);
  font: inherit;
  font-size: 12px;
  cursor: pointer;
}

.load-more:hover {
  border-style: solid;
  background: var(--p018-paper-sunk);
  color: var(--p018-ink);
}

.home-rail {
  display: grid;
  gap: var(--spacing-3);
  min-width: 0;
}

.home-rail :deep(.operations-overview) {
  border: 1px solid var(--p018-border);
  border-radius: var(--p018-radius-md);
  background: var(--p018-paper-raised);
  box-shadow: var(--p018-shadow-soft);
}

.home-rail :deep(.operations-overview h2) {
  font-family: var(--p018-font-display);
  font-size: 22px;
  font-weight: 600;
  letter-spacing: 0.01em;
  line-height: 1.3;
}

.home-rail :deep(.operations-overview h3) {
  color: var(--p018-ink-soft);
  font-size: 13px;
  font-weight: 600;
}

.home-rail :deep(.overview-heading),
.home-rail :deep(.metric-line),
.home-rail :deep(.activity-list li) {
  border-color: var(--p018-border);
}

.home-rail :deep(.overview-body) {
  grid-template-columns: minmax(0, 1fr);
  gap: var(--spacing-3);
}

.home-rail :deep(.activity-pane) {
  padding-top: var(--spacing-3);
  padding-left: 0;
  border-top: 1px solid var(--p018-border);
  border-left: 0;
}

.home-rail :deep(.health-status[data-health='ATTENTION']) {
  color: var(--p018-accent-deep);
}

.home-rail :deep(.health-status[data-health='NO_ALERT']) {
  color: var(--p018-success);
}

.rail-card {
  padding: 18px;
}

.rail-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--spacing-3);
}

.rail-head h2 {
  margin: 4px 0 0;
  color: var(--p018-ink);
  font-family: var(--p018-font-display);
  font-size: 21px;
  font-weight: 600;
  letter-spacing: 0.01em;
  line-height: 1.3;
}

.rail-count {
  color: var(--p018-accent-deep);
  font-family: var(--p018-font-display);
  font-size: 32px;
  font-weight: 600;
  font-variant-numeric: tabular-nums;
  line-height: 1.1;
}

.rail-card > p {
  margin: 10px 0 0;
  color: var(--p018-ink-muted);
  font-size: 12px;
  line-height: 1.6;
}

.rail-link {
  display: flex;
  width: 100%;
  min-height: 40px;
  align-items: center;
  justify-content: space-between;
  margin-top: 14px;
  padding: 0 12px;
  border: 1px solid var(--p018-border);
  border-radius: var(--p018-radius-sm);
  background: var(--p018-paper-sunk);
  color: var(--p018-accent-deep);
  font: inherit;
  font-size: 13px;
  font-weight: 600;
  cursor: pointer;
  transition: background-color var(--p018-quick) ease, transform var(--p018-press) var(--p018-ease-press);
}

.rail-link:hover {
  background: var(--p018-brass-soft);
}

.rail-link:active {
  transform: scale(0.99);
}

.rail-seal {
  width: 32px;
  height: 32px;
  color: var(--p018-brass);
}

.rail-block {
  margin-top: 14px;
  padding-top: 12px;
  border-top: 1px solid var(--p018-border);
}

.rail-block h3 {
  margin: 0 0 8px;
  color: var(--p018-ink-soft);
  font-size: 13px;
}

.rail-empty {
  color: var(--p018-ink-muted);
  font-size: 12px;
}

.rail-arrears {
  display: flex;
  flex-wrap: wrap;
  align-items: baseline;
  gap: var(--spacing-2);
}

.rail-arrears h3 {
  width: 100%;
}

.rail-arrears strong {
  color: var(--p018-ink);
  font-family: var(--p018-font-display);
  font-size: 21px;
  font-weight: 600;
}

.rail-arrears span {
  color: var(--p018-ink-muted);
  font-size: 12px;
}

.pause-list {
  display: grid;
  gap: var(--spacing-2);
  margin: 0;
  padding: 0;
  list-style: none;
}

.pause-list li {
  display: grid;
  gap: 2px;
  padding: 10px;
  border: 1px solid var(--p018-border);
  border-radius: var(--p018-radius-xs);
  background: var(--p018-paper-sunk);
}

.pause-list strong {
  color: var(--p018-ink);
  font-size: 12px;
}

.pause-list span {
  color: var(--p018-ink-muted);
  font-size: 12px;
}

@media (max-width: 1180px) {
  .shift-strip {
    grid-template-columns: minmax(210px, 0.9fr) minmax(0, 1.5fr);
  }

  .home-grid {
    grid-template-columns: minmax(0, 1.4fr) minmax(280px, 0.75fr);
  }
}

@media (max-width: 980px) {
  .home-grid {
    grid-template-columns: minmax(0, 1fr);
  }

  .home-rail {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }

  .home-rail :deep(.operations-overview) {
    grid-column: 1 / -1;
  }
}

@media (max-width: 760px) {
  .shift-head {
    flex-direction: column;
    align-items: stretch;
    gap: var(--spacing-3);
  }

  .shift-title h1 {
    font-size: 24px;
  }

  .head-tools {
    justify-content: space-between;
    border-radius: var(--p018-radius-md);
  }

  .shift-strip {
    grid-template-columns: minmax(0, 1fr);
  }

  .shift-lead {
    border-right: 0;
    border-bottom: 1px solid var(--p018-border);
  }

  .shift-facts {
    grid-template-columns: repeat(3, minmax(0, 1fr));
  }

  .shift-fact {
    padding: 12px;
  }

  .shift-fact dd {
    font-size: 26px;
  }

  .queue-head {
    flex-direction: column;
    align-items: stretch;
  }

  .lead-ticket {
    margin: 12px;
  }

  .lead-copy {
    padding: 16px;
  }

  .lead-meta {
    grid-template-columns: minmax(0, 1fr);
    gap: 8px;
  }

  .queue-list {
    padding-inline: 12px;
  }

  .queue-row {
    flex-wrap: wrap;
    padding: 12px 4px;
  }

  .queue-due {
    margin-left: 40px;
  }

  .queue-arrow {
    display: none;
  }

  .home-rail {
    grid-template-columns: minmax(0, 1fr);
  }
}
</style>
