<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { approveApprovalRequest, getApprovalRequest, listApprovalRequests, listInternalAccounts, rejectApprovalRequest, returnApprovalRequest, withdrawApprovalRequest, type ApprovalRequestResponse, type InternalAccountResponse } from '@property-agent/api-client'
import { useAuthStore } from '@/stores/auth'
import { errorMessage } from '@/shared/api/errors'
import { canApproveApproval, canWithdrawApproval } from './approvalPermissions'

const auth = useAuthStore()
const items = ref<ApprovalRequestResponse[]>([])
const selected = ref<ApprovalRequestResponse | null>(null)
const repairers = ref<InternalAccountResponse[]>([])
const repairerId = ref<string | null>(null)
const tab = ref<'pending' | 'all' | 'mine'>('pending')
const page = ref(1), total = ref(0), loading = ref(false), dialog = ref(false)
const limit = 10
const terminal = (status?: string) => ['APPROVED', 'REJECTED', 'RETURNED', 'WITHDRAWN', 'EXPIRED', 'INVALIDATED'].includes(status || '')
const statusText = (status?: string) => ({ PENDING: '待审批', APPROVED: '已批准', REJECTED: '已拒绝', RETURNED: '已退回', WITHDRAWN: '已撤回', EXPIRED: '已过期', INVALIDATED: '已失效' })[status || ''] || status || '-'
const riskText = (risk?: string) => ({ L1: 'L1 自动执行', L2: 'L2 人工审批', L3: 'L3 人工处理' })[risk || ''] || risk || '-'

async function load() { loading.value = true; try { const { data } = await listApprovalRequests({ query: { scope: tab.value, offset: (page.value - 1) * limit, limit } }); items.value = data?.items || []; total.value = Number(data?.total || 0) } catch (e) { ElMessage.error(errorMessage(e, '加载审批失败')) } finally { loading.value = false } }
async function open(item: ApprovalRequestResponse) { repairerId.value = null; try { const { data } = await getApprovalRequest({ path: { requestId: item.id } }); selected.value = data || item; dialog.value = true } catch (e) { ElMessage.error(errorMessage(e, '加载审批详情失败')) } }
async function decide(kind: 'approve' | 'reject' | 'return' | 'withdraw') { if (!selected.value) return; try { if (kind === 'withdraw') await withdrawApprovalRequest({ path: { requestId: selected.value.id }, headers: { 'If-Match': selected.value.version || '0' } }); else { const comment = (await ElMessageBox.prompt('请输入审批意见', '审批操作', { inputValidator: value => !!value?.trim() || '意见不能为空' })).value; const base = { path: { requestId: selected.value.id }, headers: { 'If-Match': selected.value.version || '0' }, body: { comment, repairerId: repairerId.value } }; if (kind === 'approve') await approveApprovalRequest({ ...base, headers: { ...base.headers, 'Idempotency-Key': `approval-${selected.value.id}` } }); else if (kind === 'reject') await rejectApprovalRequest(base); else await returnApprovalRequest(base) } dialog.value = false; await load() } catch (e) { if (e instanceof Error && e.name === 'CanceledError') return; ElMessage.error(errorMessage(e, '审批操作失败')); if (errorMessage(e, '').includes('状态')) { await load(); if (selected.value) await open(selected.value) } } }
async function loadRepairers() { try { const { data } = await listInternalAccounts({ query: { role: 'ROLE-004', status: 'ACTIVE', offset: 0, limit: 100 } }); repairers.value = data?.items || [] } catch (e) { ElMessage.error(errorMessage(e, '加载维修人员失败')) } }
onMounted(async () => { await auth.fetchMe(); await Promise.all([load(), loadRepairers()]) })
</script>
<template>
  <section class="approval-page">
    <header class="page-heading">
      <div>
        <p class="page-path">Agent 中心 / 审批队列</p>
        <h1>审批队列</h1>
        <p>集中处理需要人工审批的 Agent 动作，核对对象快照与执行影响。</p>
      </div>
      <el-tag type="warning" effect="light">当前范围 {{ total }} 项</el-tag>
    </header>

    <div class="approval-workspace">
      <section v-loading="loading" class="approval-list-panel" aria-label="审批列表">
        <div class="panel-heading">
          <h2>审批列表</h2>
          <span>请选择一项查看详情</span>
        </div>
        <el-tabs v-model="tab" @tab-change="page = 1; load()">
          <el-tab-pane label="待审批" name="pending" />
          <el-tab-pane label="全部" name="all" />
          <el-tab-pane label="我的" name="mine" />
        </el-tabs>
        <el-empty v-if="!items.length && !loading" description="当前范围暂无审批事项" />
        <div class="approval-list">
          <button
            v-for="item in items" :key="item.id" type="button" class="approval-row"
            :class="{ 'is-selected': selected?.id === item.id && dialog }" @click="open(item)"
          >
            <span class="row-top"><strong>{{ item.actionType }}</strong><el-tag size="small" :type="item.status === 'PENDING' ? 'warning' : 'info'">{{ statusText(item.status) }}</el-tag></span>
            <span class="target-summary">{{ item.targetSummary }}</span>
            <span class="row-meta">{{ riskText(item.riskLevel) }} · 版本 {{ item.targetVersion }} · {{ item.requesterName }}</span>
          </button>
        </div>
        <el-pagination v-if="total" v-model:current-page="page" :page-size="limit" :total="total" layout="total,prev,pager,next" @current-change="load" />
      </section>

      <aside class="approval-detail-panel" aria-label="审批详情">
        <template v-if="dialog && selected">
          <div class="panel-heading"><h2>审批详情</h2><el-button link @click="dialog = false">关闭</el-button></div>
          <el-tag :type="selected.status === 'PENDING' ? 'warning' : 'info'">{{ statusText(selected.status) }}</el-tag>
          <el-descriptions :column="1" border class="approval-descriptions">
            <el-descriptions-item label="审批动作">{{ selected.actionType }}</el-descriptions-item>
            <el-descriptions-item label="对象快照">{{ selected.targetSummary }}</el-descriptions-item>
            <el-descriptions-item label="版本 / 风险">{{ selected.targetVersion }} / {{ riskText(selected.riskLevel) }}</el-descriptions-item>
            <el-descriptions-item label="预计副作用">{{ selected.expectedSideEffects }}</el-descriptions-item>
            <el-descriptions-item label="发起人 / 审批人">{{ selected.requesterName }} / {{ selected.decidedByName || '—' }}</el-descriptions-item>
            <el-descriptions-item v-if="selected.actionType === 'WORK_ORDER_ASSIGNMENT'" label="维修人员">
              <el-select v-model="repairerId" placeholder="选择在岗维修人员"><el-option v-for="r in repairers" :key="r.id" :label="r.displayName" :value="r.id" /></el-select>
            </el-descriptions-item>
          </el-descriptions>
          <div v-if="!terminal(selected.status)" class="detail-actions">
            <el-button v-if="canApproveApproval(auth.user?.roles || [], selected)" type="primary" @click="decide('approve')">批准</el-button>
            <el-button v-if="canApproveApproval(auth.user?.roles || [], selected)" type="warning" plain @click="decide('return')">退回</el-button>
            <el-button v-if="canApproveApproval(auth.user?.roles || [], selected)" type="danger" plain @click="decide('reject')">拒绝</el-button>
            <el-button v-if="canWithdrawApproval(auth.user?.roles || [], selected, auth.user?.accountId || '')" @click="decide('withdraw')">撤回</el-button>
          </div>
        </template>
        <el-empty v-else description="选择左侧审批项查看对象与操作" />
      </aside>
    </div>
  </section>
</template>
<style scoped>
.approval-page {
  display: grid;
  gap: var(--spacing-6);
}
.page-heading,
.panel-heading,
.row-top,
.detail-actions {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--spacing-3);
}
.page-heading h1 { margin: var(--spacing-1) 0; font-size: var(--font-size-h1); }
.page-heading p { margin: 0; color: var(--color-text-secondary); }
.page-path { font-size: var(--font-size-secondary); }
.approval-workspace { display: grid; grid-template-columns: minmax(0, 1.7fr) minmax(300px, 1fr); gap: var(--spacing-4); align-items: start; }
.approval-list-panel,
.approval-detail-panel {
  min-width: 0;
  padding: var(--spacing-5);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-md);
  background: var(--color-surface);
}
.panel-heading { margin-bottom: var(--spacing-4); }
.panel-heading h2 { margin: 0; font-size: var(--font-size-h3); }
.panel-heading span,
.row-meta { color: var(--color-text-secondary); font-size: var(--font-size-secondary); }
.approval-list { display: grid; gap: var(--spacing-2); }
.approval-row {
  display: grid;
  width: 100%;
  gap: var(--spacing-2);
  padding: var(--spacing-4);
  text-align: left;
  cursor: pointer;
  border: 1px solid var(--color-border);
  border-radius: var(--radius-sm);
  background: var(--color-surface);
  color: var(--color-text-primary);
}
.approval-row:hover,
.approval-row.is-selected { border-color: var(--color-brand-500); background: var(--color-brand-50); }
.approval-row:focus-visible { outline: none; box-shadow: var(--shadow-focus); }
.target-summary { line-height: var(--line-height-body); }
.approval-descriptions { margin-top: var(--spacing-4); }
.detail-actions { justify-content: flex-start; flex-wrap: wrap; margin-top: var(--spacing-5); }
.approval-list-panel :deep(.el-pagination) { margin-top: var(--spacing-4); justify-content: flex-end; }
@media (max-width: 1050px) {
  .approval-workspace { grid-template-columns: 1fr; }
}
</style>
