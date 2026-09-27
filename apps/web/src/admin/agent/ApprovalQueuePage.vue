<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { approveApprovalRequest, getApprovalRequest, listApprovalRequests, listInternalAccounts, rejectApprovalRequest, returnApprovalRequest, withdrawApprovalRequest, type ApprovalRequestResponse, type InternalAccountResponse } from '@property-agent/api-client'
import { useAuthStore } from '@/stores/auth'
import { errorMessage } from '@/shared/api/errors'
import { canApproveApproval, canWithdrawApproval } from './approvalPermissions'
import { isApprovalRefreshConflict } from './approvalConflict'

const auth = useAuthStore()
const items = ref<ApprovalRequestResponse[]>([])
const selected = ref<ApprovalRequestResponse | null>(null)
const repairers = ref<InternalAccountResponse[]>([])
const repairerId = ref<string | null>(null)
const tab = ref<'pending' | 'all' | 'mine'>('pending')
const page = ref(1), total = ref(0), loading = ref(false), dialog = ref(false)
const limit = 10
const terminal = (status?: string) => ['APPROVED', 'REJECTED', 'RETURNED', 'WITHDRAWN', 'EXPIRED', 'INVALIDATED'].includes(status || '')

const ACTION_TEXT: Record<string, string> = {
  WORK_ORDER_ASSIGNMENT: '工单派单',
  WORK_ORDER_PRIORITY_CHANGE: '调整工单优先级',
  COLLECTION_RESUME: '恢复催缴',
  COLLECTION_LETTER_SEND: '发送催缴函',
}
const TARGET_TEXT: Record<string, string> = {
  workOrder: '工单',
  bill: '账单',
  collectionTask: '催缴任务',
  serviceDispute: '服务争议',
}
const STATUS_TEXT: Record<string, string> = {
  PENDING: '待审批',
  APPROVED: '已批准',
  REJECTED: '已拒绝',
  RETURNED: '已退回',
  WITHDRAWN: '已撤回',
  EXPIRED: '已过期',
  INVALIDATED: '已失效',
}
const STATUS_TAG: Record<string, 'warning' | 'success' | 'danger' | 'info'> = {
  PENDING: 'warning',
  APPROVED: 'success',
  REJECTED: 'danger',
  RETURNED: 'info',
  WITHDRAWN: 'info',
  EXPIRED: 'info',
  INVALIDATED: 'danger',
}
const RISK_TEXT: Record<string, string> = {
  L1: '自动执行',
  L2: '人工审批',
  L3: '人工处理',
}

function actionText(actionType: string) { return ACTION_TEXT[actionType] || actionType }
function targetText(targetType: string) { return TARGET_TEXT[targetType] || targetType }
function statusText(status: string) { return STATUS_TEXT[status] || status }
function riskText(riskLevel: string) { return RISK_TEXT[riskLevel] || '风险待确认' }
function riskClass(riskLevel: string) { return `risk-badge--${riskLevel.toLowerCase()}` }
function approvalRoleText(item: ApprovalRequestResponse) {
  if (item.requiresRole003 === true) return '财务/收费'
  if (item.requiresRole003 === false) return '经理/管理员'
  return '以请求权限校验为准'
}
function approvalCardLabel(item: ApprovalRequestResponse) {
  return `${actionText(item.actionType)}，${statusText(item.status)}，${item.targetSummary || '未提供对象摘要'}，按 Enter 或空格打开详情`
}

async function load() { loading.value = true; try { const { data } = await listApprovalRequests({ query: { scope: tab.value, offset: (page.value - 1) * limit, limit } }); items.value = data?.items || []; total.value = Number(data?.total || 0) } catch (e) { ElMessage.error(errorMessage(e, '加载审批失败')) } finally { loading.value = false } }
async function open(item: ApprovalRequestResponse) { repairerId.value = null; try { const { data } = await getApprovalRequest({ path: { requestId: item.id } }); selected.value = data || item; dialog.value = true } catch (e) { ElMessage.error(errorMessage(e, '加载审批详情失败')) } }
async function decide(kind: 'approve' | 'reject' | 'return' | 'withdraw') { if (!selected.value) return; try { if (kind === 'withdraw') await withdrawApprovalRequest({ path: { requestId: selected.value.id }, headers: { 'If-Match': selected.value.version || '0' } }); else { const comment = (await ElMessageBox.prompt('请输入审批意见', '审批操作', { inputValidator: value => !!value?.trim() || '意见不能为空' })).value; const base = { path: { requestId: selected.value.id }, headers: { 'If-Match': selected.value.version || '0' }, body: { comment, repairerId: repairerId.value } }; if (kind === 'approve') await approveApprovalRequest({ ...base, headers: { ...base.headers, 'Idempotency-Key': `approval-${selected.value.id}` } }); else if (kind === 'reject') await rejectApprovalRequest(base); else await returnApprovalRequest(base) } dialog.value = false; await load() } catch (e) { if (e instanceof Error && e.name === 'CanceledError') return; if (isApprovalRefreshConflict(e)) { const staleSelection = selected.value; ElMessage.warning(errorMessage(e, '审批数据已变化，已刷新最新状态')); await load(); if (staleSelection) await open(staleSelection); return } ElMessage.error(errorMessage(e, '审批操作失败')) } }
async function loadRepairers() { try { const { data } = await listInternalAccounts({ query: { role: 'ROLE-004', status: 'ACTIVE', offset: 0, limit: 100 } }); repairers.value = data?.items || [] } catch (e) { ElMessage.error(errorMessage(e, '加载维修人员失败')) } }
onMounted(async () => { await auth.fetchMe(); await Promise.all([load(), loadRepairers()]) })
</script>
<template>
  <section v-loading="loading" class="approval-page">
    <header class="page-heading">
      <div>
        <span class="page-kicker">Agent 中心 · 风险审批</span>
        <h1 class="page-title">审批队列</h1>
        <p class="page-description">核对对象快照、建议动作和风险后，再决定是否交给系统执行。</p>
      </div>
    </header>

    <el-tabs v-model="tab" class="approval-tabs" @tab-change="page = 1; load()">
      <el-tab-pane label="待审批" name="pending" />
      <el-tab-pane label="全部" name="all" />
      <el-tab-pane label="我的" name="mine" />
    </el-tabs>

    <el-empty v-if="!items.length && !loading" description="暂无审批事项" />

    <div v-else class="approval-list">
      <el-card
        v-for="item in items"
        :key="item.id"
        class="approval-card"
        role="button"
        tabindex="0"
        :aria-label="approvalCardLabel(item)"
        @click="open(item)"
        @keydown.enter.prevent="open(item)"
        @keydown.space.prevent="open(item)"
      >
        <div class="approval-card__header">
          <div>
            <span class="approval-card__kicker">{{ item.riskLevel }} · {{ riskText(item.riskLevel) }}</span>
            <h2>{{ actionText(item.actionType) }}</h2>
          </div>
          <el-tag class="status-tag" :type="STATUS_TAG[item.status] || 'info'">
            {{ statusText(item.status) }}
          </el-tag>
        </div>

        <div class="approval-card__snapshot">
          <span class="field-label">对象快照</span>
          <p>{{ item.targetSummary || '未提供对象摘要' }}</p>
        </div>

        <div class="approval-card__meta">
          <span><b>对象</b>{{ targetText(item.targetType) }}</span>
          <span class="identifier-value" :title="item.targetId"><b>ID</b>{{ item.targetId }}</span>
          <span><b>版本</b>{{ item.targetVersion || '未提供' }}</span>
          <span><b>发起人</b>{{ item.requesterName || '未提供' }}</span>
          <span><b>待谁审批</b>{{ approvalRoleText(item) }}</span>
        </div>

        <div class="approval-card__footer">
          <span class="risk-badge" :class="riskClass(item.riskLevel)"><strong>{{ item.riskLevel }}</strong>{{ riskText(item.riskLevel) }}</span>
          <span class="card-hint">Enter / Space 查看详情</span>
        </div>
      </el-card>
    </div>

    <el-pagination v-if="total" v-model:current-page="page" :page-size="limit" :total="total" layout="prev,pager,next" class="pager" @current-change="load" />

    <el-dialog
      v-model="dialog"
      title="审批详情"
      width="min(680px, calc(100vw - var(--spacing-8)))"
      class="approval-dialog"
    >
      <template v-if="selected">
        <div class="dialog-context">
          <span class="approval-card__kicker">{{ selected.riskLevel }} · {{ riskText(selected.riskLevel) }}</span>
          <strong>{{ actionText(selected.actionType) }}</strong>
          <el-tag class="status-tag" :type="STATUS_TAG[selected.status] || 'info'">
            {{ statusText(selected.status) }}
          </el-tag>
        </div>
        <el-descriptions :column="1" border class="approval-descriptions">
          <el-descriptions-item label="对象快照">
            {{ selected.targetSummary || '未提供对象摘要' }}
          </el-descriptions-item>
          <el-descriptions-item label="对象 / ID">
            {{ targetText(selected.targetType) }} · <span class="identifier-value">{{ selected.targetId }}</span>
          </el-descriptions-item>
          <el-descriptions-item label="建议理由">
            {{ selected.reason || '未提供理由' }}
          </el-descriptions-item>
          <el-descriptions-item label="风险等级">
            <span class="risk-badge" :class="riskClass(selected.riskLevel)"><strong>{{ selected.riskLevel }}</strong>{{ riskText(selected.riskLevel) }}</span>
          </el-descriptions-item>
          <el-descriptions-item label="预计副作用">
            {{ selected.expectedSideEffects || '未说明' }}
          </el-descriptions-item>
          <el-descriptions-item label="版本 / 有效期">
            {{ selected.targetVersion || '未提供' }} · {{ selected.expiresAt }}
          </el-descriptions-item>
          <el-descriptions-item label="发起人 / 审批人">
            {{ selected.requesterName || '未提供' }} / {{ selected.decidedByName || '—' }}
          </el-descriptions-item>
          <el-descriptions-item v-if="selected.actionType === 'WORK_ORDER_ASSIGNMENT'" label="维修人员">
            <el-select v-model="repairerId" placeholder="选择 ACTIVE ROLE-004" class="repairer-select">
              <el-option v-for="r in repairers" :key="r.id" :label="r.displayName" :value="r.id" />
            </el-select>
          </el-descriptions-item>
        </el-descriptions>
      </template>

      <template #footer>
        <div class="dialog-actions">
          <template v-if="selected && !terminal(selected.status)">
            <el-button v-if="canApproveApproval(auth.user?.roles || [], selected)" type="success" @click="decide('approve')">批准</el-button>
            <el-button v-if="canApproveApproval(auth.user?.roles || [], selected)" type="warning" @click="decide('return')">退回补充</el-button>
            <el-button v-if="canApproveApproval(auth.user?.roles || [], selected)" type="danger" @click="decide('reject')">拒绝</el-button>
            <el-button v-if="canWithdrawApproval(auth.user?.roles || [], selected, auth.user?.accountId || '')" @click="decide('withdraw')">撤回申请</el-button>
          </template>
        </div>
      </template>
    </el-dialog>
  </section>
</template>

<style scoped>
.approval-page {
  display: flex;
  flex-direction: column;
  gap: var(--spacing-6);
}

.page-heading {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--spacing-4);
}

.page-kicker,
.approval-card__kicker {
  color: var(--color-ai-600);
  font-size: var(--font-size-secondary);
  font-weight: 800;
  letter-spacing: 0.02em;
}

.page-title {
  margin: var(--spacing-1) 0 0;
  color: var(--color-text-primary);
  font-size: var(--font-size-h1);
  line-height: var(--line-height-heading);
}

.page-description {
  margin: var(--spacing-2) 0 0;
  color: var(--color-text-secondary);
}

.approval-tabs :deep(.el-tabs__header) {
  margin-bottom: 0;
}

.approval-list {
  display: grid;
  gap: var(--spacing-4);
}

.approval-card {
  cursor: pointer;
  border: 1px solid var(--color-border);
  border-radius: var(--radius-md);
  background: var(--color-surface);
  box-shadow: var(--shadow-sm);
  transition: border-color var(--transition-fast), box-shadow var(--transition-fast), transform var(--transition-fast);
}

.approval-card:hover {
  border-color: var(--color-brand-200);
  box-shadow: var(--shadow-md);
  transform: translateY(-1px);
}

.approval-card:focus-visible {
  outline: none;
  border-color: var(--color-brand-600);
  box-shadow: var(--shadow-focus);
}

.approval-card :deep(.el-card__body) {
  display: grid;
  gap: var(--spacing-4);
}

.approval-card__header,
.approval-card__footer {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--spacing-4);
}

.approval-card__header h2 {
  margin: var(--spacing-1) 0 0;
  color: var(--color-text-primary);
  font-size: var(--font-size-h3);
  line-height: var(--line-height-heading);
}

.status-tag {
  flex: 0 0 auto;
  white-space: nowrap;
}

.approval-card__snapshot {
  padding: var(--spacing-4);
  border: 1px solid var(--color-ai-100);
  border-radius: var(--radius-sm);
  background: var(--color-ai-50);
}

.field-label {
  color: var(--color-ai-600);
  font-size: var(--font-size-secondary);
  font-weight: 700;
}

.approval-card__snapshot p {
  margin: var(--spacing-2) 0 0;
  color: var(--color-text-primary);
  line-height: var(--line-height-body);
}

.approval-card__meta {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(140px, 1fr));
  gap: var(--spacing-3);
  color: var(--color-text-regular);
  font-size: var(--font-size-secondary);
}

.approval-card__meta span {
  min-width: 0;
  overflow-wrap: anywhere;
}

.approval-card__meta b {
  display: block;
  margin-bottom: var(--spacing-1);
  color: var(--color-text-secondary);
  font-size: var(--font-size-caption);
  font-weight: 700;
}

.identifier-value {
  overflow-wrap: anywhere;
  word-break: break-word;
}

.approval-card__footer {
  align-items: center;
  padding-top: var(--spacing-3);
  border-top: 1px solid var(--color-border);
}

.risk-badge {
  display: inline-flex;
  align-items: center;
  gap: var(--spacing-2);
  color: var(--color-warning-text);
  font-size: var(--font-size-secondary);
}

.risk-badge--l1 {
  color: var(--color-success-text);
}

.risk-badge--l1 strong {
  color: var(--color-success-text);
  background: var(--color-success-soft);
}

.risk-badge--l3 {
  color: var(--color-danger-text);
}

.risk-badge--l3 strong {
  color: var(--color-danger-text);
  background: var(--color-danger-soft);
}

.risk-badge strong {
  padding: var(--spacing-1) var(--spacing-2);
  border-radius: var(--radius-pill);
  color: var(--color-warning-text);
  background: var(--color-warning-soft);
  font-size: var(--font-size-secondary);
}

.card-hint {
  color: var(--color-text-secondary);
  font-size: var(--font-size-secondary);
}

.pager {
  align-self: flex-end;
}

.dialog-context {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: var(--spacing-3);
  margin-bottom: var(--spacing-4);
}

.dialog-context strong {
  color: var(--color-text-primary);
  font-size: var(--font-size-h3);
}

.approval-descriptions {
  width: 100%;
}

.repairer-select {
  width: min(100%, 320px);
}

.dialog-actions {
  display: flex;
  flex-wrap: wrap;
  justify-content: flex-end;
  gap: var(--spacing-2);
}

@media (max-width: 767px) {
  .page-title {
    font-size: var(--font-size-h2);
  }

  .approval-card__meta {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }

  .approval-card__header,
  .approval-card__footer {
    flex-wrap: wrap;
  }

  .pager {
    align-self: center;
  }

  .dialog-actions {
    justify-content: stretch;
  }

  .dialog-actions :deep(.el-button) {
    flex: 1 1 calc(50% - var(--spacing-2));
    margin-left: 0;
  }
}
</style>
