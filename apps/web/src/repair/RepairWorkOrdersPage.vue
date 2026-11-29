<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { acceptWorkOrder, addRepairProgress, completeWorkOrder, getRepairWorkOrder, listMyRepairWorkOrders, rejectAssignment, uploadRepairWorkOrderAttachments, type RepairWorkOrderResponse } from '@property-agent/api-client'
import { errorMessage } from '@/shared/api/errors'
import { canAcceptRepairWorkOrder, canCompleteRepairWorkOrder, canRecordRepairProgress, canRejectRepairWorkOrder, isRepairStateConflict } from './repairWorkOrderPermissions'

const REPAIR_STATUS_LABEL: Record<string, string> = {
  PENDING_ASSIGNMENT: '待派单',
  PENDING_ACCEPTANCE: '待接单',
  IN_PROGRESS: '处理中',
  PENDING_INSPECTION: '待验收',
  CLOSED: '已完成',
  CANCELLED: '已取消',
  REJECTED: '已拒绝',
}

function repairWorkOrderStatusLabel(status: string): string {
  return REPAIR_STATUS_LABEL[status] || status
}

const router = useRouter()
const items = ref<RepairWorkOrderResponse[]>([])
const selected = ref<RepairWorkOrderResponse | null>(null)
const dialogVisible = ref(false)
const attachmentIds = ref<string[]>([])
const attachmentInput = ref<{ click: () => void } | null>(null)
const loading = ref(false)
const loadError = ref('')

async function load() {
  loading.value = true
  loadError.value = ''
  try { const { data } = await listMyRepairWorkOrders(); items.value = data?.items ?? [] }
  catch (error) { loadError.value = errorMessage(error, '加载维修工单失败'); ElMessage.error(loadError.value) }
  finally { loading.value = false }
}
async function open(item: RepairWorkOrderResponse) {
  try { const { data } = await getRepairWorkOrder({ path: { workOrderId: item.id } }); selected.value = data ?? item; attachmentIds.value = []; dialogVisible.value = true }
  catch (error) { ElMessage.error(errorMessage(error, '加载工单详情失败')) }
}
async function recoverStateConflict() { await load(); if (selected.value) await open(selected.value); ElMessage.error('工单状态已变化，请重试') }
async function transition(kind: 'accept' | 'reject' | 'complete') {
  if (!selected.value) return
  try {
    const input = await ElMessageBox.prompt(kind === 'reject' ? '请输入拒单原因' : kind === 'complete' ? '请输入完工摘要' : '确认接单？', kind === 'reject' ? '拒单' : kind === 'complete' ? '提交完工' : '接单', { inputValidator: value => kind === 'accept' || !!value?.trim() || '内容不能为空' })
    const options = { path: { workOrderId: selected.value.id }, headers: { 'If-Match': selected.value.version ?? '0' } }
    if (kind === 'accept') await acceptWorkOrder(options)
    else if (kind === 'reject') await rejectAssignment({ ...options, body: { reason: input.value } })
    else await completeWorkOrder({ ...options, body: { summary: input.value, attachmentIds: attachmentIds.value } })
    ElMessage.success(kind === 'accept' ? '已接单' : kind === 'reject' ? '已拒单' : '已提交完工'); await load(); await open(selected.value)
  } catch (error) { if (error instanceof Error && error.name === 'CanceledError') return; if (isRepairStateConflict(error)) { await recoverStateConflict(); return }; ElMessage.error(errorMessage(error, '操作失败')) }
}
async function progress() {
  if (!selected.value) return
  try { const { value } = await ElMessageBox.prompt('请输入处理记录', '新增过程记录', { inputValidator: value => !!value?.trim() || '内容不能为空' }); await addRepairProgress({ path: { workOrderId: selected.value.id }, body: { content: value, attachmentIds: attachmentIds.value } }); ElMessage.success('过程记录已保存'); await open(selected.value) }
  catch (error) { if (error instanceof Error && error.name === 'CanceledError') return; if (isRepairStateConflict(error)) { await recoverStateConflict(); return }; ElMessage.error(errorMessage(error, '保存失败')) }
}
async function uploadAttachments(event: unknown) {
  if (!selected.value) return
  const files = Array.from((event as { target?: { files?: File[] } }).target?.files || [])
  if (!files.length) return
  try { const { data } = await uploadRepairWorkOrderAttachments({ path: { workOrderId: selected.value.id }, body: { files } }); attachmentIds.value.push(...(data || []).map(file => file.fileId)); ElMessage.success('附件已上传') }
  catch (error) { ElMessage.error(errorMessage(error, '附件上传失败')) }
}
onMounted(load)
</script>

<template>
  <section v-loading="loading" class="repair-page">
    <header class="repair-page-head">
      <button class="repair-back" type="button" aria-label="返回维修工作台" @click="router.push({ name: 'repair-home' })">
        <svg viewBox="0 0 20 20" fill="none" aria-hidden="true"><path d="M15 10H5m5-5-5 5 5 5" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round" /></svg>
      </button>
      <div>
        <p class="repair-eyebrow">维修工单</p>
        <h1>我的维修工单</h1>
        <p>接单、记录进度并提交完工。</p>
      </div>
    </header>

    <div v-if="loadError" class="repair-error" role="alert">
      <strong>工单暂时没有接上</strong>
      <span>{{ loadError }}</span>
      <el-button @click="load">重新加载</el-button>
    </div>
    <el-empty v-else-if="!items.length && !loading" description="暂无分配给您的工单" />
    <div v-else class="repair-order-list">
      <button v-for="item in items" :key="item.id" class="order-card" type="button" @click="open(item)">
        <span class="order-status">{{ repairWorkOrderStatusLabel(item.status) }}</span>
        <strong>{{ item.no }}</strong>
        <span class="order-meta">{{ item.unitName || item.unitId }} · {{ item.category || '维修' }}</span>
        <p>{{ item.description }}</p>
        <span class="order-enter" aria-hidden="true">→</span>
      </button>
    </div>

    <el-dialog v-model="dialogVisible" class="p018-dialog" modal-class="p018-overlay" title="维修工单详情" width="min(680px, 92vw)" append-to-body>
      <template v-if="selected">
        <div class="dialog-status-row">
          <span class="order-status">{{ repairWorkOrderStatusLabel(selected.status) }}</span>
          <span class="status-raw p018-mono">{{ selected.status }}</span>
        </div>
        <el-descriptions :column="1" border><el-descriptions-item label="工单号">{{ selected.no }}</el-descriptions-item><el-descriptions-item label="房屋">{{ selected.unitName || selected.unitId }}</el-descriptions-item><el-descriptions-item label="联系方式">{{ selected.contactPhone }}</el-descriptions-item><el-descriptions-item label="问题">{{ selected.description }}</el-descriptions-item><el-descriptions-item label="状态">{{ repairWorkOrderStatusLabel(selected.status) }}</el-descriptions-item></el-descriptions>
        <el-timeline class="timeline"><el-timeline-item v-for="event in selected.timeline || []" :key="event.id" :timestamp="event.at">{{ event.action }} · {{ event.comment || '' }}</el-timeline-item></el-timeline>
        <el-button @click="attachmentInput?.click()">上传处理附件</el-button><input ref="attachmentInput" hidden type="file" multiple accept="image/jpeg,image/png,image/webp" @change="uploadAttachments" />
      </template>
      <template #footer>
        <el-button v-if="selected && canAcceptRepairWorkOrder(selected.status)" type="primary" @click="transition('accept')">接单</el-button>
        <el-button v-if="selected && canRejectRepairWorkOrder(selected.status)" type="warning" @click="transition('reject')">拒单</el-button>
        <el-button v-if="selected && canRecordRepairProgress(selected.status)" @click="progress">记录进度</el-button>
        <el-button v-if="selected && canCompleteRepairWorkOrder(selected.status)" type="success" @click="transition('complete')">提交完工</el-button>
      </template>
    </el-dialog>
  </section>
</template>

<style scoped>
.repair-page {
  display: grid;
  gap: var(--spacing-4);
}

.repair-page-head {
  display: flex;
  align-items: flex-start;
  gap: var(--spacing-3);
  padding: var(--spacing-2) 0 0;
}

.repair-back {
  display: inline-grid;
  width: 40px;
  height: 40px;
  flex: 0 0 auto;
  place-items: center;
  padding: 0;
  border: 1px solid var(--p018-border);
  border-radius: 999px;
  background: var(--p018-paper-raised);
  color: var(--p018-ink-soft);
  cursor: pointer;
}

.repair-back svg {
  width: 19px;
  height: 19px;
}

.repair-eyebrow {
  margin: 0;
  color: var(--p018-ink-muted);
  font-size: 12px;
  font-weight: 600;
}

.repair-page-head h1 {
  margin: 3px 0 0;
  color: var(--p018-ink);
  font-family: var(--p018-font-display);
  font-size: 27px;
  font-weight: 600;
  letter-spacing: 0.01em;
  line-height: 1.3;
}

.repair-page-head p:last-child {
  margin: 5px 0 0;
  color: var(--p018-ink-muted);
  font-size: 13px;
  line-height: 1.6;
}

.repair-error {
  display: grid;
  gap: 8px;
  padding: 14px;
  border: 1px solid var(--p018-danger-soft);
  border-radius: var(--p018-radius-sm);
  background: var(--p018-danger-soft);
  color: var(--p018-danger);
  font-size: 12px;
}

.repair-error strong {
  font-size: 13px;
}

.repair-error :deep(.el-button) {
  justify-self: start;
}

.repair-order-list {
  display: grid;
  gap: 8px;
}

.order-card {
  position: relative;
  display: grid;
  gap: 4px;
  width: 100%;
  padding: 14px;
  border: 1px solid var(--p018-border);
  border-radius: var(--p018-radius-md);
  background: var(--p018-paper-raised);
  color: inherit;
  font: inherit;
  text-align: left;
  cursor: pointer;
  box-shadow: var(--p018-shadow-soft);
}

.order-card strong {
  padding-right: 78px;
  color: var(--p018-ink);
  font-family: var(--p018-font-mono);
  font-size: 13px;
  font-weight: 600;
}

.order-status {
  align-self: start;
  justify-self: start;
  padding: 4px 9px;
  border-radius: 999px;
  background: var(--p018-info-soft);
  color: var(--p018-info);
  font-size: 12px;
  font-weight: 600;
}

.order-card > .order-status {
  position: absolute;
  top: 12px;
  right: 12px;
}

.order-meta {
  color: var(--p018-ink-muted);
  font-size: 12px;
}

.order-card p {
  margin: 2px 0 0;
  color: var(--p018-ink-soft);
  font-size: 13px;
  line-height: 1.6;
  white-space: pre-wrap;
}

.order-enter {
  position: absolute;
  right: 14px;
  bottom: 13px;
  color: var(--p018-accent-deep);
  font-size: 16px;
}

.dialog-status-row {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 12px;
}

.status-raw {
  color: var(--p018-ink-muted);
  font-size: 12px;
}

.timeline {
  margin-top: var(--spacing-4);
}
</style>
