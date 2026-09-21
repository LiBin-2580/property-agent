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

const displayName = computed(() => auth.user?.displayName || auth.user?.username || '物业人员')
const roles = computed(() => (auth.user?.roles ?? []).join(' / '))

// 授权导航分区
const entries = computed(() =>
  [
    { path: '/admin/accounts', title: '账号管理', desc: '内部账号与角色分配', roles: ['ROLE-001'] },
    { path: '/admin/community', title: '小区台账', desc: '楼栋、房屋与小区设置', roles: ['ROLE-001', 'ROLE-002'] },
    { path: '/admin/owner-contacts', title: '业主联系人', desc: '联系人信息维护', roles: ['ROLE-001', 'ROLE-002', 'ROLE-003'] },
    { path: '/admin/owner-accounts', title: '业主账号', desc: '业主登录账号与密码', roles: ['ROLE-001', 'ROLE-002'] },
    { path: '/admin/imports', title: '台账导入', desc: 'Excel 批量导入与确认', roles: ['ROLE-001'] },
    { path: '/admin/knowledge', title: '知识库', desc: '客服知识条目管理', roles: ['ROLE-001', 'ROLE-002', 'ROLE-003'] },
    { path: '/admin/work-orders', title: '工单管理', desc: '报修工单全流程', roles: ['ROLE-001', 'ROLE-002'] },
    { path: '/admin/conversations', title: '客服对话', desc: '对话列表与消息', roles: ['ROLE-001', 'ROLE-002'] },
    { path: '/admin/agent-controls', title: 'Agent 控制', desc: '暂停/恢复与失败任务', roles: ['ROLE-001', 'ROLE-002', 'ROLE-003'] },
    { path: '/admin/approvals', title: '审批队列', desc: '待审批工单', roles: ['ROLE-001', 'ROLE-002', 'ROLE-003'] },
    { path: '/admin/billing/bills', title: '账单与缴费', desc: '账单管理与缴费记录', roles: ['ROLE-001', 'ROLE-003'] },
    { path: '/admin/collection', title: '催缴管理', desc: '催缴任务与提醒', roles: ['ROLE-001', 'ROLE-003'] },
    { path: '/admin/audit-events', title: '审计查询', desc: '操作审计与追溯', roles: ['ROLE-001', 'ROLE-002', 'ROLE-003', 'ROLE-004'] },
  ].filter((entry) => auth.hasAnyRole(entry.roles)),
)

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

function openEntry(path: string) {
  void router.push(path)
}

onMounted(loadDashboard)
</script>

<template>
  <div class="admin-home">
    <section class="welcome">
      <div class="welcome-copy">
        <span class="page-kicker">AI 运营驾驶舱</span>
        <h1>{{ displayName }}，欢迎回来</h1>
        <p v-if="roles" class="roles">当前身份：{{ roles }}</p>
      </div>
      <span class="ai-status" aria-label="AI 服务状态正常">
        <span class="ai-orb" aria-hidden="true" />
        AI 服务已接入
      </span>
    </section>

    <section v-loading="loading" class="summary-section">
      <div class="section-heading">
        <div>
          <span class="section-kicker">运营摘要</span>
          <h2>核心指标</h2>
        </div>
        <span class="section-caption">数据来自当前小区业务状态</span>
      </div>
      <div class="summary-grid">
        <el-card class="summary-card" shadow="never">
          <div class="metric-label">我的待办</div>
          <div class="metric-value">{{ dashboard?.pendingWorkItems ?? '-' }}</div>
          <div class="metric-context">需要跟进的工作项</div>
        </el-card>
        <el-card class="summary-card" shadow="never">
          <div class="metric-label">超时工单</div>
          <div class="metric-value">{{ dashboard?.overdueWorkOrders ?? '-' }}</div>
          <div class="metric-context">需要关注的服务请求</div>
        </el-card>
        <el-card class="summary-card metric-card-ai" shadow="never">
          <div class="metric-label">待审批</div>
          <div class="metric-value">{{ dashboard?.pendingApprovals ?? '-' }}</div>
          <div class="metric-context">人工确认队列</div>
        </el-card>
        <el-card class="summary-card" shadow="never">
          <div class="metric-label">服务争议</div>
          <div class="metric-value">{{ dashboard?.activeDisputes ?? '-' }}</div>
          <div class="metric-context">需要协调的事项</div>
        </el-card>
        <el-card class="summary-card" shadow="never">
          <div class="metric-label">暂停 Agent</div>
          <div class="metric-value">{{ dashboard?.pausedAgents?.length ?? '-' }}</div>
          <div class="metric-context">当前暂停的自动化任务</div>
        </el-card>
        <el-card class="summary-card" shadow="never">
          <div class="metric-label">欠费</div>
          <div class="metric-value">
            {{ dashboard?.arrearsSummary ? `${dashboard.arrearsSummary.count} 笔` : '-' }}
          </div>
          <div v-if="dashboard?.arrearsSummary" class="metric-context">
            {{ dashboard.arrearsSummary.amount }}
          </div>
          <div v-else class="metric-context">当前暂无可用数据</div>
        </el-card>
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

    <section class="entry-section">
      <div class="section-heading">
        <div>
          <span class="section-kicker">业务动态与审批</span>
          <h2>工作入口</h2>
        </div>
        <span class="section-caption">按权限展示可用功能</span>
      </div>
      <div class="entry-grid">
        <el-card
          v-for="entry in entries"
          :key="entry.path"
          class="entry-card"
          shadow="hover"
          tabindex="0"
          role="button"
          :aria-label="`打开${entry.title}`"
          @click="openEntry(entry.path)"
          @keydown.enter.prevent="openEntry(entry.path)"
          @keydown.space.prevent="openEntry(entry.path)"
        >
          <div class="entry-card-header">
            <h3>{{ entry.title }}</h3>
            <span class="entry-arrow" aria-hidden="true">↗</span>
          </div>
          <p>{{ entry.desc }}</p>
        </el-card>
      </div>
    </section>
  </div>
</template>

<style scoped>
.admin-home {
  display: flex;
  flex-direction: column;
  gap: var(--spacing-8);
}

.welcome {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--spacing-6);
}

.page-kicker,
.section-kicker {
  display: block;
  color: var(--color-brand-600);
  font-size: var(--font-size-secondary);
  font-weight: 700;
  letter-spacing: 0.06em;
  line-height: var(--line-height-secondary);
  text-transform: uppercase;
}

.welcome h1,
.section-heading h2 {
  margin: var(--spacing-2) 0 0;
  color: var(--color-text-primary);
}

.welcome h1 {
  font-size: var(--font-size-h1);
  line-height: var(--line-height-h1);
}

.roles {
  margin: var(--spacing-2) 0 0;
  color: var(--color-text-secondary);
  font-size: var(--font-size-body);
}

.ai-status {
  display: inline-flex;
  align-items: center;
  gap: var(--spacing-2);
  flex-shrink: 0;
  padding: var(--spacing-2) var(--spacing-3);
  border: 1px solid var(--color-ai-100);
  border-radius: var(--radius-pill);
  background: var(--color-ai-50);
  color: var(--color-ai-600);
  font-size: var(--font-size-secondary);
  font-weight: 600;
}

.ai-orb {
  width: 8px;
  height: 8px;
  border-radius: 50%;
  background: var(--color-ai-500);
  box-shadow: 0 0 0 4px var(--color-ai-100);
}

.summary-section,
.entry-section {
  display: flex;
  flex-direction: column;
  gap: var(--spacing-4);
}

.section-heading {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  gap: var(--spacing-4);
}

.section-heading h2 {
  font-size: var(--font-size-h2);
  line-height: var(--line-height-h2);
}

.section-caption {
  color: var(--color-text-secondary);
  font-size: var(--font-size-secondary);
}

.summary-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: var(--spacing-4);
}

.summary-card {
  min-height: 142px;
  border: 1px solid var(--color-border);
  border-radius: var(--radius-md);
  background: var(--color-surface);
  box-shadow: var(--shadow-sm);
}

.summary-card :deep(.el-card__body) {
  padding: var(--spacing-5);
}

.metric-card-ai {
  border-color: var(--color-ai-100);
  background: linear-gradient(135deg, var(--color-surface) 0%, var(--color-ai-50) 100%);
}

.metric-label {
  color: var(--color-text-secondary);
  font-size: var(--font-size-secondary);
  font-weight: 600;
  line-height: var(--line-height-secondary);
}

.metric-value {
  margin-top: var(--spacing-2);
  color: var(--color-text-primary);
  font-size: var(--font-size-display);
  font-weight: 700;
  line-height: var(--line-height-display);
}

.metric-context {
  margin-top: var(--spacing-2);
  color: var(--color-text-secondary);
  font-size: var(--font-size-secondary);
  line-height: var(--line-height-secondary);
}

.unavailable-alert {
  margin: 0;
}

.entry-grid {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: var(--spacing-4);
}

.entry-card {
  cursor: pointer;
  min-height: 112px;
  border: 1px solid var(--color-border);
  border-radius: var(--radius-md);
  transition: border-color var(--duration-interaction) ease, box-shadow var(--duration-interaction) ease,
    transform var(--duration-interaction) ease;
}

.entry-card:hover {
  border-color: var(--color-brand-200);
  transform: translateY(-2px);
}

.entry-card:focus-visible {
  outline: none;
  box-shadow: var(--shadow-focus);
}

.entry-card :deep(.el-card__body) {
  padding: var(--spacing-5);
}

.entry-card-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--spacing-3);
}

.entry-card h3 {
  margin: 0;
  color: var(--color-text-primary);
  font-size: var(--font-size-h3);
  line-height: var(--line-height-h3);
}

.entry-arrow {
  color: var(--color-brand-600);
  font-size: var(--font-size-h3);
  font-weight: 700;
}

.entry-card p {
  margin: var(--spacing-3) 0 0;
  color: var(--color-text-secondary);
  font-size: var(--font-size-body);
  line-height: var(--line-height-body);
}

@media (max-width: 1100px) {
  .summary-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }

  .entry-grid {
    grid-template-columns: repeat(3, minmax(0, 1fr));
  }
}

@media (max-width: 767px) {
  .welcome,
  .section-heading {
    align-items: flex-start;
    flex-direction: column;
  }

  .ai-status {
    align-self: flex-start;
  }

  .summary-grid,
  .entry-grid {
    grid-template-columns: 1fr;
  }
}
</style>
