<script setup lang="ts">
/**
 * PAGE-HOME-001：管理端首页（AI 运营驾驶舱）。
 *
 * 按原型「核心指标 → 业务动态 → 待我审批」组织；
 * 不再使用入口宫格（Design System §6.1）。全部数字来自
 * getDashboardSummary 真实字段，缺失显式用 '-' 或空态。
 */
import { ref, computed, onMounted, onUnmounted } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { exportDashboardBriefing, getDashboardSummary, internalMe, listMyWorkItems, type DashboardSummary, type WorkItemResponse, type WorkItemStatus } from '@property-agent/api-client'
import { useAuthStore } from '@/stores/auth'
import { errorMessage, hasProblemCode, problemStatus, requireApiData } from '@/shared/api/errors'
import { staffSessionScope } from '@/shared/api/sessionScope'
import PrototypeStatGrid from '@/admin/components/PrototypeStatGrid.vue'
import DashboardOperationsPanel from './DashboardOperationsPanel.vue'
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
const roles = computed(() => (auth.user?.roles ?? []).join(' / '))
const canReadApprovals = computed(() => auth.hasAnyRole(['ROLE-001', 'ROLE-002', 'ROLE-003']))
const canExportBriefing = computed(() => auth.hasAnyRole(['ROLE-001', 'ROLE-002', 'ROLE-003', 'ROLE-004']))

const summaryStats = computed(() => [
  { label: '我的待办', value: dashboard.value?.pendingWorkItems ?? '-', note: '需要跟进的工作项', tone: 'brand' as const, icon: 'document' as const },
  { label: '超时工单', value: dashboard.value?.overdueWorkOrders ?? '-', note: '需要关注的服务请求', tone: 'warning' as const, icon: 'clock' as const },
  { label: '当前账号待审批', value: dashboard.value?.pendingApprovals ?? '-', note: '人工确认队列', tone: 'danger' as const, icon: 'alert' as const },
  { label: '服务争议', value: dashboard.value?.activeDisputes ?? '-', note: '需要协调的事项', tone: 'success' as const, icon: 'chart' as const },
])

const pausedAgents = computed(() => dashboard.value?.pausedAgents ?? null)

const unavailableCount = computed(() => {
  // Count null metrics as unavailable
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

function workItemStatusText(status: string): string {
  return ({ PENDING: '待处理', IN_PROGRESS: '进行中', DONE: '已完成', CANCELLED: '已取消' } as Record<string, string>)[status] || status
}

function workItemTagType(status: string): 'danger' | 'warning' | 'success' | 'info' {
  if (status === 'DONE') return 'success'
  if (status === 'IN_PROGRESS') return 'warning'
  if (status === 'CANCELLED') return 'info'
  return 'danger'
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
  return Number.isNaN(date.getTime()) ? '' : date.toLocaleString('zh-CN', { hour12: false })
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
  <div v-loading="loading" class="admin-home">
    <header class="page-heading">
      <div>
        <p class="page-path">首页 / 工作台</p>
        <h1>工作台</h1>
        <p>欢迎回来，{{ displayName }}<span v-if="roles">（{{ roles }}）</span>。以下为核心运营指标与需要您处理的事项。</p>
      </div>
      <div class="dashboard-actions">
        <span class="ai-status">
          <span class="ai-orb" aria-hidden="true" />
          AI 服务已接入
        </span>
        <el-button
          v-if="canExportBriefing"
          type="primary"
          plain
          :loading="exportingBriefing"
          :disabled="checkingBriefingSession"
          @click="downloadBriefing"
        >
          导出简报
        </el-button>
      </div>
    </header>

    <PrototypeStatGrid :items="summaryStats" />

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

    <DashboardOperationsPanel />

    <section class="dashboard-grid">
      <article class="dashboard-panel">
        <div class="panel-heading">
          <h2>Agent 暂停与欠费</h2>
        </div>
        <div class="dynamic-row">
          <div class="dynamic-block">
            <h3>暂停 Agent</h3>
            <div v-if="pausedAgents === null" class="compact-empty">
              <span>{{ loading ? '正在加载暂停信息…' : '暂停信息暂不可用' }}</span>
            </div>
            <div v-else-if="!pausedAgents.length" class="compact-empty">
              <span class="empty-mark" aria-hidden="true">✓</span>
              <span>当前可见范围暂无暂停记录</span>
            </div>
            <ul v-else class="pause-list">
              <li v-for="(item, index) in pausedAgents" :key="index">
                <strong>{{ item.scopeName || '未命名范围' }}</strong>
                <span>{{ item.reason || '未填写原因' }}</span>
              </li>
            </ul>
          </div>
          <div class="dynamic-block">
            <h3>欠费摘要</h3>
            <template v-if="dashboard?.arrearsSummary">
              <div class="arrears-total">
                <strong>{{ dashboard.arrearsSummary.count }} 笔</strong>
                <span>{{ dashboard.arrearsSummary.amount }}</span>
              </div>
              <p class="dynamic-note">当前小区欠费账单数量与合计金额</p>
            </template>
            <div v-else class="compact-empty">
              <span class="empty-mark empty-mark-muted" aria-hidden="true">—</span>
              <span>欠费摘要暂不可用</span>
            </div>
          </div>
        </div>
      </article>

      <article v-if="canReadApprovals" class="dashboard-panel">
        <div class="panel-heading">
          <h2>待我审批</h2>
          <span class="panel-caption">L2 人工审批队列</span>
        </div>
        <div class="approval-total">
          <strong>{{ dashboard?.pendingApprovals ?? '-' }}</strong>
          <span>项等待审批</span>
        </div>
        <p class="dynamic-note">人工确认对象快照、风险等级与执行影响后再批准、退回或拒绝。</p>
        <el-button type="primary" @click="goApprovals">前往审批队列</el-button>
      </article>

      <article class="dashboard-panel work-item-panel">
        <div class="panel-heading">
          <h2>我的待办</h2>
          <span class="panel-caption">{{ workItemTotal > 0 ? `共 ${workItemTotal} 项` : '按当前角色可见范围' }}</span>
        </div>
        <div class="work-item-toolbar">
          <el-select v-model="workItemStatus" class="short-filter" clearable placeholder="全部状态" @change="reloadWorkItems">
            <el-option label="待处理" value="PENDING" />
            <el-option label="进行中" value="IN_PROGRESS" />
            <el-option label="已完成" value="DONE" />
            <el-option label="已取消" value="CANCELLED" />
          </el-select>
          <el-button :loading="workItemsLoading" @click="reloadWorkItems">刷新</el-button>
        </div>
        <p v-if="workItemsLoading && !workItems.length" class="panel-empty">正在加载待办…</p>
        <p v-else-if="workItemsError" class="panel-empty">
          {{ workItemsError }}
          <el-button link type="primary" @click="reloadWorkItems">重试</el-button>
        </p>
        <div v-else-if="!workItems.length" class="compact-empty">
          <span class="empty-mark" aria-hidden="true">✓</span>
          <span>当前没有需要处理的待办</span>
        </div>
        <ul v-else class="work-item-list">
          <li v-for="item in workItems" :key="item.id">
            <div class="work-item-main">
              <strong>{{ item.summary || item.type }}</strong>
              <span class="work-item-meta">{{ workItemTypeText(item.type) }} · {{ workItemStatusText(item.status) }} · {{ formatWorkItemTime(item.createdAt) }}</span>
            </div>
            <el-tag :type="workItemTagType(item.status)" size="small">{{ workItemStatusText(item.status) }}</el-tag>
          </li>
        </ul>
        <el-button v-if="workItemsHasMore" :loading="workItemsLoading" @click="loadMoreWorkItems">加载更多</el-button>
      </article>
    </section>
  </div>
</template>

<style scoped>
.admin-home {
  display: flex;
  flex-direction: column;
  gap: var(--spacing-6);
}

.page-heading,
.panel-heading {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--spacing-4);
}

.page-heading h1 {
  margin: var(--spacing-1) 0;
  color: var(--color-text-primary);
  font-size: var(--font-size-h1);
  line-height: var(--line-height-h1);
}

.page-heading p {
  margin: var(--spacing-1) 0 0;
  color: var(--color-text-secondary);
}

.page-path {
  font-size: var(--font-size-secondary);
}

.dashboard-actions {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: flex-end;
  gap: var(--spacing-2);
}

.ai-status {
  display: inline-flex;
  align-items: center;
  gap: var(--spacing-2);
  flex: 0 0 auto;
  padding: var(--spacing-2) var(--spacing-4);
  border: 1px solid var(--color-ai-100);
  border-radius: var(--radius-pill);
  background: var(--color-ai-50);
  color: var(--color-ai-600);
  font-size: var(--font-size-secondary);
  font-weight: 600;
}

.ai-orb {
  width: 10px;
  height: 10px;
  border-radius: 50%;
  background: linear-gradient(135deg, var(--color-brand-500), var(--color-ai-500));
}

.unavailable-alert {
  margin-bottom: var(--spacing-2);
}

.dashboard-grid {
  display: grid;
  grid-template-columns: minmax(0, 1.35fr) minmax(280px, 0.65fr);
  gap: var(--spacing-4);
  align-items: stretch;
}

.dashboard-panel {
  min-width: 0;
  padding: var(--spacing-5);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-md);
  background: var(--color-surface);
}

.panel-heading {
  align-items: center;
  margin-bottom: var(--spacing-4);
  border-bottom: 1px solid var(--color-border);
  padding-bottom: var(--spacing-3);
}

.panel-heading h2 {
  margin: 0;
  color: var(--color-text-primary);
  font-size: var(--font-size-h2);
  line-height: var(--line-height-h2);
}

.panel-caption {
  color: var(--color-text-secondary);
  font-size: var(--font-size-secondary);
}

.dynamic-row {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: var(--spacing-4);
}

.dynamic-block h3 {
  margin: 0 0 var(--spacing-3);
  color: var(--color-text-primary);
  font-size: var(--font-size-h3);
  line-height: var(--line-height-h3);
}

.compact-empty {
  display: flex;
  align-items: center;
  gap: var(--spacing-2);
  min-height: 36px;
  color: var(--color-text-secondary);
  font-size: var(--font-size-secondary);
}

.empty-mark {
  display: inline-grid;
  width: 22px;
  height: 22px;
  flex: 0 0 auto;
  place-items: center;
  border-radius: 50%;
  background: var(--color-success-soft);
  color: var(--color-success-text);
  font-size: var(--font-size-secondary);
  font-weight: 700;
}

.empty-mark-muted {
  background: var(--color-surface-soft);
  color: var(--color-text-secondary);
}

.pause-list {
  display: grid;
  gap: var(--spacing-3);
  margin: 0;
  padding: 0;
  list-style: none;
}

.pause-list li {
  display: grid;
  gap: var(--spacing-1);
  padding: var(--spacing-3);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-sm);
  background: var(--color-surface-soft);
}

.pause-list strong {
  color: var(--color-text-primary);
  font-size: var(--font-size-body);
}

.pause-list span,
.dynamic-note {
  color: var(--color-text-secondary);
  font-size: var(--font-size-secondary);
  line-height: var(--line-height-secondary);
}

.arrears-total,
.approval-total {
  display: flex;
  align-items: baseline;
  gap: var(--spacing-2);
  margin-bottom: var(--spacing-2);
}

.arrears-total strong,
.approval-total strong {
  color: var(--color-text-primary);
  font-size: var(--font-size-h1);
  line-height: var(--line-height-h1);
}

.arrears-total span,
.approval-total span {
  color: var(--color-text-secondary);
  font-size: var(--font-size-body);
}

.dynamic-note {
  margin: 0 0 var(--spacing-4);
}

.approval-total {
  margin-top: var(--spacing-2);
}

.work-item-panel {
  grid-column: 1 / -1;
}

.work-item-toolbar {
  display: flex;
  align-items: center;
  gap: var(--spacing-2);
  margin-bottom: var(--spacing-3);
}

.short-filter {
  width: 160px;
}

.work-item-list {
  display: grid;
  gap: var(--spacing-2);
  margin: 0 0 var(--spacing-3);
  padding: 0;
  list-style: none;
}

.work-item-list li {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--spacing-3);
  padding: var(--spacing-3);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-sm);
  background: var(--color-surface-soft);
}

.work-item-main {
  display: grid;
  gap: var(--spacing-1);
  min-width: 0;
}

.work-item-main strong {
  color: var(--color-text-primary);
  font-size: var(--font-size-body);
}

.work-item-meta {
  color: var(--color-text-secondary);
  font-size: var(--font-size-secondary);
}

@media (max-width: 1100px) {
  .dashboard-grid {
    grid-template-columns: 1fr;
  }
}

@media (max-width: 640px) {
  .dynamic-row {
    grid-template-columns: 1fr;
  }
}
</style>
