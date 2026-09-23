<script setup lang="ts">
/**
 * PAGE-HOME-001：管理端首页。
 *
 * M8-6c 实现：
 * - 待办、超时工单、待审批、欠费、争议、暂停 Agent 摘要
 * - 不可用指标提示
 * - 授权导航
 */
import { ref, computed, onMounted } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { getDashboardSummary, type DashboardSummary } from '@property-agent/api-client'
import { useAuthStore } from '@/stores/auth'
import { errorMessage } from '@/shared/api/errors'

const auth = useAuthStore()
const router = useRouter()
const loading = ref(false)
const dashboard = ref<DashboardSummary | null>(null)
const loadFailed = ref(false)

const displayName = computed(() => auth.user?.displayName || auth.user?.username || '物业人员')
const roleLabels: Record<string, string> = {
  'ROLE-001': '物业经理 / 管理员',
  'ROLE-002': '客服人员',
  'ROLE-003': '财务 / 收费人员',
  'ROLE-004': '维修人员',
}
const roles = computed(() => (auth.user?.roles ?? []).map((role) => roleLabels[role] ?? '内部人员').join(' / '))
const canViewAgentControls = computed(() => auth.hasAnyRole(['ROLE-001', 'ROLE-002', 'ROLE-003']))

type EntryGroup = 'service' | 'finance' | 'foundation'

// 授权导航分区
const entries = computed(() =>
  [
    { path: '/admin/accounts', title: '账号管理', desc: '内部账号与角色分配', group: 'foundation' as EntryGroup, roles: ['ROLE-001'] },
    { path: '/admin/community', title: '小区台账', desc: '楼栋、房屋与小区设置', group: 'foundation' as EntryGroup, roles: ['ROLE-001', 'ROLE-002'] },
    { path: '/admin/owner-contacts', title: '业主联系人', desc: '联系人信息维护', group: 'foundation' as EntryGroup, roles: ['ROLE-001', 'ROLE-002', 'ROLE-003'] },
    { path: '/admin/owner-accounts', title: '业主账号', desc: '业主登录账号与密码', group: 'foundation' as EntryGroup, roles: ['ROLE-001', 'ROLE-002'] },
    { path: '/admin/imports', title: '台账导入', desc: 'Excel 批量导入与确认', group: 'foundation' as EntryGroup, roles: ['ROLE-001'] },
    { path: '/admin/knowledge', title: '知识库', desc: '客服知识条目管理', group: 'service' as EntryGroup, roles: ['ROLE-001', 'ROLE-002', 'ROLE-003'] },
    { path: '/admin/work-orders', title: '工单管理', desc: '报修工单全流程', group: 'service' as EntryGroup, roles: ['ROLE-001', 'ROLE-002'] },
    { path: '/admin/conversations', title: '客服对话', desc: '对话列表与消息', group: 'service' as EntryGroup, roles: ['ROLE-001', 'ROLE-002'] },
    { path: '/admin/agent-controls', title: 'Agent 控制', desc: '暂停、恢复与失败任务', group: 'service' as EntryGroup, roles: ['ROLE-001', 'ROLE-002', 'ROLE-003'] },
    { path: '/admin/approvals', title: '审批队列', desc: '风险动作与待审批任务', group: 'service' as EntryGroup, roles: ['ROLE-001', 'ROLE-002', 'ROLE-003'] },
    { path: '/admin/billing/bills', title: '账单与缴费', desc: '账单管理与缴费记录', group: 'finance' as EntryGroup, roles: ['ROLE-001', 'ROLE-003'] },
    { path: '/admin/collection', title: '催缴管理', desc: '催缴任务与服务争议', group: 'finance' as EntryGroup, roles: ['ROLE-001', 'ROLE-003'] },
    { path: '/admin/audit-events', title: '审计查询', desc: '操作审计与追溯', group: 'service' as EntryGroup, roles: ['ROLE-001', 'ROLE-002', 'ROLE-003', 'ROLE-004'] },
  ].filter((entry) => auth.hasAnyRole(entry.roles)),
)

const entryGroups = computed(() => [
  { key: 'service', title: '服务运营', description: '工单、客服、Agent 与审批', items: entries.value.filter((entry) => entry.group === 'service') },
  { key: 'finance', title: '财务运营', description: '账单、缴费与催缴任务', items: entries.value.filter((entry) => entry.group === 'finance') },
  { key: 'foundation', title: '基础管理', description: '账号、小区与业主资料', items: entries.value.filter((entry) => entry.group === 'foundation') },
].filter((group) => group.items.length > 0))

const metrics = computed(() => [
  {
    key: 'work-items', label: '我的待办',
    value: dashboard.value?.pendingWorkItems == null ? '-' : String(dashboard.value.pendingWorkItems),
    detail: '需要人工继续处理', tone: 'brand',
  },
  {
    key: 'overdue', label: '超时工单',
    value: dashboard.value?.overdueWorkOrders == null ? '-' : String(dashboard.value.overdueWorkOrders),
    detail: '需要关注服务时效', tone: 'danger',
  },
  {
    key: 'approval', label: '待审批',
    value: dashboard.value?.pendingApprovals == null ? '-' : String(dashboard.value.pendingApprovals),
    detail: 'L2 风险动作等待确认', tone: 'warning',
  },
  {
    key: 'disputes', label: '服务争议',
    value: dashboard.value?.activeDisputes == null ? '-' : String(dashboard.value.activeDisputes),
    detail: '已进入暂停或复核流程', tone: 'warning',
  },
  {
    key: 'agents', label: '暂停 Agent',
    value: dashboard.value?.pausedAgents == null ? '-' : String(dashboard.value.pausedAgents.length),
    detail: '自动执行能力受控', tone: 'ai',
  },
  {
    key: 'arrears', label: '欠费账单',
    value: dashboard.value?.arrearsSummary == null ? '-' : `${dashboard.value.arrearsSummary.count} 笔`,
    detail: dashboard.value?.arrearsSummary?.amount ?? '金额暂不可用', tone: 'brand',
  },
])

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
  loadFailed.value = false
  try {
    const { data } = await getDashboardSummary()
    dashboard.value = data ?? null
  } catch (error) {
    loadFailed.value = true
    ElMessage.warning(errorMessage(error, '看板数据加载失败'))
  } finally {
    loading.value = false
  }
}

onMounted(loadDashboard)
</script>

<template>
  <div class="admin-home">
    <header class="welcome">
      <div>
        <span class="page-eyebrow">运营工作台</span>
        <h1>{{ displayName }}，欢迎回来</h1>
        <p>聚焦待办、风险和需要人工确认的下一动作。</p>
      </div>
      <span v-if="roles" class="role-badge">{{ roles }}</span>
    </header>

    <section aria-labelledby="dashboard-summary-title">
      <div class="section-heading">
        <div>
          <span class="section-kicker">当前业务状态</span>
          <h2 id="dashboard-summary-title">运营总览</h2>
        </div>
        <el-button :loading="loading" @click="loadDashboard">刷新数据</el-button>
      </div>

      <div v-loading="loading" class="summary-grid" aria-live="polite">
        <article
          v-for="metric in metrics"
          :key="metric.key"
          class="summary-card"
          :class="`tone-${metric.tone}`"
        >
          <span class="metric-label">{{ metric.label }}</span>
          <strong class="metric-value">{{ metric.value }}</strong>
          <span class="metric-sub">{{ metric.detail }}</span>
        </article>
      </div>
    </section>

    <el-alert
      v-if="unavailableCount > 0"
      :title="`${unavailableCount} 项指标暂不可用`"
      description="部分看板数据查询失败，显示为 '-' 的指标暂不可用，不影响其他功能。"
      type="warning"
      show-icon
      :closable="false"
      class="unavailable-alert"
    />

    <div
      v-if="loadFailed"
      class="load-error"
      role="alert"
    >
      <span><strong>运营总览加载失败</strong><small>请重试；当前数据可能不是最新状态。</small></span>
      <el-button type="primary" @click="loadDashboard">重新加载</el-button>
    </div>

    <section class="workspace-grid" aria-label="运营工作区">
      <article class="ai-governance-panel">
        <div class="ai-panel-heading">
          <span class="ai-mark" aria-hidden="true">AI</span>
          <div>
            <span class="section-kicker">可信智能运营</span>
            <h2>Agent 治理与人工门禁</h2>
          </div>
        </div>
        <p class="ai-description">建议、风险和实际执行状态分开呈现，高风险动作始终由人工确认。</p>
        <dl class="risk-list">
          <div><dt>L1 自动执行</dt><dd>满足规则后执行并保留结果</dd></div>
          <div><dt>L2 人工审批</dt><dd>{{ dashboard?.pendingApprovals ?? '-' }} 项等待授权</dd></div>
          <div><dt>L3 人工处理</dt><dd>无法安全自动处理时明确转交</dd></div>
        </dl>
        <el-button v-if="canViewAgentControls" type="primary" @click="router.push('/admin/agent-controls')">
          查看 Agent 控制台
        </el-button>
      </article>

      <article class="business-panel">
        <div class="section-heading compact">
          <div>
            <span class="section-kicker">按职责进入</span>
            <h2>业务工作区</h2>
          </div>
        </div>
        <div class="entry-groups">
          <section v-for="group in entryGroups" :key="group.key" class="entry-group">
            <div class="entry-group-heading">
              <h3>{{ group.title }}</h3>
              <p>{{ group.description }}</p>
            </div>
            <div class="entry-list">
              <button
                v-for="entry in group.items"
                :key="entry.path"
                type="button"
                class="entry-row"
                @click="router.push(entry.path)"
              >
                <span><strong>{{ entry.title }}</strong><small>{{ entry.desc }}</small></span>
                <span class="entry-arrow" aria-hidden="true">→</span>
              </button>
            </div>
          </section>
        </div>
      </article>
    </section>
  </div>
</template>

<style scoped>
.admin-home {
  display: flex;
  flex-direction: column;
  gap: var(--spacing-8);
}

.welcome,
.section-heading,
.ai-panel-heading,
.entry-group-heading,
.entry-row {
  display: flex;
  align-items: center;
}

.welcome {
  justify-content: space-between;
  gap: var(--spacing-6);
}

.welcome h1,
.section-heading h2,
.ai-panel-heading h2,
.entry-group-heading h3 {
  margin: 0;
  color: var(--color-text-primary);
}

.welcome h1 {
  margin-top: var(--spacing-1);
  font-size: var(--font-size-h1);
  line-height: var(--line-height-heading);
}

.welcome p,
.entry-group-heading p,
.ai-description {
  margin: var(--spacing-2) 0 0;
  color: var(--color-text-secondary);
}

.page-eyebrow,
.section-kicker {
  color: var(--color-brand-600);
  font-size: var(--font-size-secondary);
  font-weight: 800;
}

.role-badge {
  flex: none;
  padding: var(--spacing-2) var(--spacing-3);
  border: 1px solid var(--color-brand-100);
  border-radius: var(--radius-pill);
  color: var(--color-brand-700);
  background: var(--color-brand-50);
  font-size: var(--font-size-secondary);
  font-weight: 700;
}

.section-heading {
  justify-content: space-between;
  gap: var(--spacing-4);
  margin-bottom: var(--spacing-4);
}

.section-heading h2,
.ai-panel-heading h2 {
  margin-top: var(--spacing-1);
  font-size: var(--font-size-h2);
}

.section-heading.compact {
  margin-bottom: var(--spacing-5);
}

.summary-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: var(--spacing-4);
}

.summary-card {
  position: relative;
  display: flex;
  min-width: 0;
  flex-direction: column;
  align-items: flex-start;
  padding: var(--spacing-5);
  overflow: hidden;
  border: 1px solid var(--color-border);
  border-radius: var(--radius-md);
  color: var(--color-text-primary);
  background: var(--color-surface);
  box-shadow: var(--shadow-sm);
  text-align: left;
}

.summary-card::before {
  position: absolute;
  inset: 0 auto 0 0;
  width: var(--spacing-1);
  background: var(--color-brand-600);
  content: '';
}

.summary-card.tone-ai::before { background: var(--color-ai-500); }
.summary-card.tone-warning::before { background: var(--color-warning); }
.summary-card.tone-danger::before { background: var(--color-danger); }

.summary-card.tone-ai { background: var(--color-ai-50); }
.summary-card.tone-warning { background: var(--color-warning-soft); }
.summary-card.tone-danger { background: var(--color-danger-soft); }

.entry-row:focus-visible {
  border-color: var(--color-brand-600);
  box-shadow: var(--shadow-focus);
}

.metric-label {
  font-size: var(--font-size-secondary);
  color: var(--color-text-secondary);
}

.metric-value {
  margin-top: var(--spacing-2);
  font-size: var(--font-size-h1);
  line-height: var(--line-height-heading);
  font-weight: 800;
  color: var(--color-text-primary);
}

.metric-sub {
  margin-top: var(--spacing-2);
  font-size: var(--font-size-secondary);
  color: var(--color-text-secondary);
}

.unavailable-alert {
  margin: 0;
}

.load-error {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--spacing-4);
  padding: var(--spacing-4);
  border: 1px solid var(--color-danger);
  border-radius: var(--radius-md);
  color: var(--color-danger-text);
  background: var(--color-danger-soft);
}

.load-error > span {
  display: flex;
  flex-direction: column;
}

.load-error small {
  margin-top: var(--spacing-1);
  color: var(--color-text-regular);
}

.workspace-grid {
  display: grid;
  grid-template-columns: minmax(0, 0.8fr) minmax(0, 1.6fr);
  gap: var(--spacing-6);
}

.ai-governance-panel,
.business-panel {
  padding: var(--spacing-6);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-lg);
  background: var(--color-surface);
  box-shadow: var(--shadow-sm);
}

.ai-governance-panel {
  border-color: var(--color-ai-100);
  background: var(--color-ai-50);
}

.ai-panel-heading {
  gap: var(--spacing-3);
  align-items: flex-start;
}

.ai-mark {
  display: inline-flex;
  flex: none;
  align-items: center;
  justify-content: center;
  width: var(--spacing-10);
  height: var(--spacing-10);
  border-radius: var(--radius-pill);
  color: var(--color-surface);
  background: var(--color-ai-600);
  box-shadow: var(--shadow-focus);
  font-size: var(--font-size-secondary);
  font-weight: 800;
}

.ai-description {
  line-height: var(--line-height-body);
}

.risk-list {
  display: grid;
  gap: var(--spacing-2);
  margin: var(--spacing-5) 0;
}

.risk-list div {
  padding: var(--spacing-3);
  border: 1px solid var(--color-ai-100);
  border-radius: var(--radius-sm);
  background: var(--color-surface);
}

.risk-list dt {
  color: var(--color-ai-600);
  font-weight: 800;
}

.risk-list dd {
  margin: var(--spacing-1) 0 0;
  color: var(--color-text-regular);
  font-size: var(--font-size-secondary);
}

.entry-groups {
  display: grid;
  gap: var(--spacing-5);
}

.entry-group-heading {
  justify-content: space-between;
  gap: var(--spacing-4);
  margin-bottom: var(--spacing-2);
}

.entry-group-heading h3 {
  font-size: var(--font-size-h3);
}

.entry-group-heading p {
  font-size: var(--font-size-secondary);
  text-align: right;
}

.entry-list {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: var(--spacing-2);
}

.entry-row {
  justify-content: space-between;
  gap: var(--spacing-3);
  min-height: var(--touch-target-default);
  padding: var(--spacing-3);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-sm);
  color: var(--color-text-primary);
  background: var(--color-surface-soft);
  font: inherit;
  text-align: left;
  cursor: pointer;
  transition: border-color var(--transition-fast), background-color var(--transition-fast);
}

.entry-row:hover {
  border-color: var(--color-brand-200);
  background: var(--color-brand-50);
}

.entry-row > span:first-child {
  display: flex;
  min-width: 0;
  flex-direction: column;
}

.entry-row small {
  margin-top: var(--spacing-1);
  color: var(--color-text-secondary);
  font-size: var(--font-size-secondary);
}

.entry-arrow {
  flex: none;
  color: var(--color-brand-600);
  font-size: var(--font-size-h3);
}

@media (max-width: 1199px) {
  .workspace-grid {
    grid-template-columns: 1fr;
  }
}

@media (max-width: 767px) {
  .admin-home {
    gap: var(--spacing-6);
  }

  .welcome,
  .entry-group-heading,
  .load-error {
    align-items: flex-start;
    flex-direction: column;
  }

  .welcome h1 {
    font-size: var(--font-size-h2);
  }

  .summary-grid,
  .entry-list {
    grid-template-columns: 1fr;
  }

  .entry-group-heading p {
    margin-top: 0;
    text-align: left;
  }
}
</style>
