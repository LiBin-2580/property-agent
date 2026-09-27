<script setup lang="ts">
/**
 * PAGE-HOME-001：管理端首页（AI 运营驾驶舱）。
 *
 * 按原型「核心指标 → 业务动态 → 待我审批」组织；
 * 不再使用入口宫格（Design System §6.1）。全部数字来自
 * getDashboardSummary 真实字段，缺失显式用 '-' 或空态。
 */
import { ref, computed, onMounted } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { getDashboardSummary, type DashboardSummary } from '@property-agent/api-client'
import { useAuthStore } from '@/stores/auth'
import { errorMessage } from '@/shared/api/errors'
import PrototypeStatGrid from '@/admin/components/PrototypeStatGrid.vue'

const auth = useAuthStore()
const router = useRouter()
const loading = ref(false)
const dashboard = ref<DashboardSummary | null>(null)

const displayName = computed(() => auth.user?.displayName || auth.user?.username || '物业人员')
const roles = computed(() => (auth.user?.roles ?? []).join(' / '))

const summaryStats = computed(() => [
  { label: '我的待办', value: dashboard.value?.pendingWorkItems ?? '-', note: '需要跟进的工作项', tone: 'brand' as const, icon: 'document' as const },
  { label: '超时工单', value: dashboard.value?.overdueWorkOrders ?? '-', note: '需要关注的服务请求', tone: 'warning' as const, icon: 'clock' as const },
  { label: '当前账号待审批', value: dashboard.value?.pendingApprovals ?? '-', note: '人工确认队列', tone: 'danger' as const, icon: 'alert' as const },
  { label: '服务争议', value: dashboard.value?.activeDisputes ?? '-', note: '需要协调的事项', tone: 'success' as const, icon: 'chart' as const },
])

const pausedAgents = computed(() => dashboard.value?.pausedAgents ?? [])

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
  loading.value = true
  try {
    const { data } = await getDashboardSummary()
    dashboard.value = data ?? null
  } catch (error) {
    ElMessage.warning(errorMessage(error, '看板数据加载失败'))
  } finally {
    loading.value = false
  }
}

function goApprovals() {
  void router.push('/admin/approvals')
}

onMounted(loadDashboard)
</script>

<template>
  <div v-loading="loading" class="admin-home">
    <header class="page-heading">
      <div>
        <p class="page-path">首页 / 工作台</p>
        <h1>工作台</h1>
        <p>欢迎回来，{{ displayName }}<span v-if="roles">（{{ roles }}）</span>。以下为核心运营指标与需要您处理的事项。</p>
      </div>
      <span class="ai-status" aria-label="AI 服务状态正常">
        <span class="ai-orb" aria-hidden="true" />
        AI 服务已接入
      </span>
    </header>

    <PrototypeStatGrid :items="summaryStats" />

    <el-alert
      v-if="unavailableCount > 0"
      :title="`${unavailableCount} 项指标暂不可用`"
      description="部分看板数据查询失败，显示为 '-' 的指标暂不可用，不影响其他功能。"
      type="warning"
      show-icon
      :closable="false"
      class="unavailable-alert"
    />

    <section class="dashboard-grid">
      <article class="dashboard-panel">
        <div class="panel-heading">
          <h2>业务动态</h2>
          <span class="panel-caption">Agent 运行与欠费情况</span>
        </div>
        <div class="dynamic-row">
          <div class="dynamic-block">
            <h3>暂停 Agent</h3>
            <div v-if="!pausedAgents.length" class="compact-empty">
              <span class="empty-mark" aria-hidden="true">✓</span>
              <span>当前没有暂停的 Agent 范围</span>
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

      <article class="dashboard-panel">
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
