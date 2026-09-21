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
  <section v-loading="loading" class="approval-page">
    <el-page-header content="审批队列" />
    <el-tabs v-model="tab" @tab-change="page = 1; load()"><el-tab-pane label="待审批" name="pending" /><el-tab-pane label="全部" name="all" /><el-tab-pane label="我的" name="mine" /></el-tabs>
    <el-empty v-if="!items.length && !loading" description="暂无审批事项" />
    <el-card v-for="item in items" :key="item.id" class="approval-card" tabindex="0" role="button" :aria-label="`查看${item.actionType}审批`" @click="open(item)" @keydown.enter.prevent="open(item)" @keydown.space.prevent="open(item)"><div class="row"><strong>{{ item.actionType }}</strong><el-tag>{{ statusText(item.status) }}</el-tag></div><div class="target-summary">{{ item.targetSummary }}</div><small>版本 {{ item.targetVersion }} · 发起人 {{ item.requesterName }} · 审批人 {{ item.decidedByName || '—' }}</small></el-card>
    <el-pagination v-if="total" v-model:current-page="page" :page-size="limit" :total="total" layout="prev,pager,next" @current-change="load" />
    <el-dialog v-model="dialog" title="审批详情"><template v-if="selected"><el-descriptions :column="1" border><el-descriptions-item label="快照">{{ selected.targetSummary }}</el-descriptions-item><el-descriptions-item label="版本/风险">{{ selected.targetVersion }} / {{ riskText(selected.riskLevel) }}</el-descriptions-item><el-descriptions-item label="预计副作用">{{ selected.expectedSideEffects }}</el-descriptions-item><el-descriptions-item label="发起人/审批人">{{ selected.requesterName }} / {{ selected.decidedByName || '—' }}</el-descriptions-item><el-descriptions-item v-if="selected.actionType === 'WORK_ORDER_ASSIGNMENT'" label="维修人员"><el-select v-model="repairerId" placeholder="选择 ACTIVE ROLE-004"><el-option v-for="r in repairers" :key="r.id" :label="r.displayName" :value="r.id" /></el-select></el-descriptions-item></el-descriptions></template><template #footer><template v-if="selected && !terminal(selected.status)"><el-button v-if="canApproveApproval(auth.user?.roles || [], selected)" type="success" @click="decide('approve')">批准</el-button><el-button v-if="canApproveApproval(auth.user?.roles || [], selected)" type="warning" @click="decide('return')">退回</el-button><el-button v-if="canApproveApproval(auth.user?.roles || [], selected)" type="danger" @click="decide('reject')">拒绝</el-button><el-button v-if="canWithdrawApproval(auth.user?.roles || [], selected, auth.user?.accountId || '')" @click="decide('withdraw')">撤回</el-button></template></template></el-dialog>
  </section>
</template>
<style scoped>
.approval-page {
  display: grid;
  gap: var(--spacing-4);
}

.approval-card {
  cursor: pointer;
  border: 1px solid var(--color-border);
  border-radius: var(--radius-md);
  transition: border-color var(--duration-interaction) ease, box-shadow var(--duration-interaction) ease;
}

.approval-card:hover {
  border-color: var(--color-brand-200);
}

.approval-card:focus-visible {
  outline: none;
  box-shadow: var(--shadow-focus);
}

.row {
  display: flex;
  justify-content: space-between;
  gap: var(--spacing-4);
}

.target-summary {
  margin-top: var(--spacing-3);
  color: var(--color-text-regular);
  line-height: var(--line-height-body);
}

small {
  display: block;
  margin-top: var(--spacing-3);
  color: var(--color-text-secondary);
  font-size: var(--font-size-secondary);
}
</style>
