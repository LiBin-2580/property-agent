<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  getCollectionReminderBatch,
  listCollectionReminderBatches,
  retryCollectionReminderBatch,
  submitCollectionReminderBatch,
  type CollectionReminderBatchResponse,
  type CollectionReminderBatchSummary,
} from '@property-agent/api-client'
import { errorMessage } from '@/shared/api/errors'

const props = defineProps<{
  selectedTaskIds: string[]
  roles: string[]
  scopeKey: string
}>()
const emit = defineEmits<{
  clearSelection: []
  accepted: []
}>()

const router = useRouter()
const canSubmit = computed(() => props.roles.includes('ROLE-003'))
const summaries = ref<CollectionReminderBatchSummary[]>([])
const detail = ref<CollectionReminderBatchResponse | null>(null)
const busy = ref(false)
const listBusy = ref(false)
const detailBusy = ref(false)
const listError = ref(false)
const uncertain = ref<{ key: string; taskIds: string[] } | null>(null)
const retryAttempt = ref<{ parentBatchId: string; key: string } | null>(null)
const currentKey = ref(makeKey())
const selectionFingerprint = computed(() => [...new Set(props.selectedTaskIds)].sort().join('|'))
let listRequest = 0
let detailRequest = 0
let scopeGeneration = 0
let pollTimer: ReturnType<typeof globalThis.setTimeout> | undefined

function makeKey() {
  return globalThis.crypto?.randomUUID?.() || `${Date.now()}-${Math.random().toString(36).slice(2)}`
}

const STATUS_TEXT: Record<string, string> = {
  RUNNING: '处理中', COMPLETED: '已处理', INTERRUPTED: '处理被中断',
  PENDING: '待处理', SENT: '已创建站内消息', AWAITING_APPROVAL: '待审批', SKIPPED: '已跳过', FAILED: '失败',
}
const REASON_TEXT: Record<string, string> = {
  TASK_PAUSED: '任务已暂停', TASK_TERMINAL: '任务已结束',
  BILL_NOT_COLLECTIBLE: '账单当前不可催缴', OPEN_DISPUTE: '存在未关闭争议',
  NO_ELIGIBLE_STAGE: '当前没有符合条件的催缴阶段', STAGE_CHANGED: '催缴阶段已变化，请刷新核对',
  BILL_TASK_MISMATCH: '账单与催缴任务不匹配', NODE_ALREADY_PROCESSED: '该催缴阶段已处理',
  IN_PROGRESS: '该阶段已有处理正在进行', APPROVAL_NOT_PENDING: '关联审批已不在待审批状态',
  MESSAGE_NOT_CREATED: '未创建站内消息，请核对对应房屋对话后重试',
  PROCESSING_FAILED: '本项处理失败，可在确认当前状态后安全重试',
  ITEM_CONSTRAINT_FAILED: '数据约束冲突，请刷新核对后重试',
  HUMAN_FOLLOWUP_PENDING: '业主会话待人工处理，本轮未发送；处理后可安全重试',
}

function reasonText(code: string | null) {
  if (!code) return '—'
  return REASON_TEXT[code] || '当前不可处理，请刷新核对'
}

function canRetryBatch(batch: CollectionReminderBatchResponse) {
  return canSubmit.value && batch.status !== 'RUNNING'
    && batch.items.some((item) => item.status === 'FAILED'
      || (item.status === 'PENDING' && batch.status === 'INTERRUPTED'))
}


async function loadList() {
  if (!canSubmit.value) {
    summaries.value = []
    return
  }
  const generation = scopeGeneration
  const request = ++listRequest
  listBusy.value = true
  listError.value = false
  try {
    const { data } = await listCollectionReminderBatches()
    if (request !== listRequest || generation !== scopeGeneration) return
    if (!Array.isArray(data)) throw new Error('最近批次响应格式无效')
    summaries.value = data
  } catch {
    if (request === listRequest && generation === scopeGeneration) {
      summaries.value = []
      listError.value = true
    }
  } finally {
    if (request === listRequest && generation === scopeGeneration) listBusy.value = false
  }
}

async function openBatch(batchId: string) {
  const generation = scopeGeneration
  const request = ++detailRequest
  detailBusy.value = true
  detail.value = null
  try {
    const { data } = await getCollectionReminderBatch({ path: { batchId } })
    if (request === detailRequest && generation === scopeGeneration) detail.value = data || null
  } catch (err) {
    if (request === detailRequest && generation === scopeGeneration) {
      ElMessage.error(errorMessage(err, '加载批次详情失败'))
    }
  } finally {
    if (request === detailRequest && generation === scopeGeneration) detailBusy.value = false
  }
}

function handleAccepted(result: CollectionReminderBatchResponse, submittedIds: string[]) {
  detailRequest++
  globalThis.clearTimeout(pollTimer)
  detailBusy.value = false
  detail.value = result
  uncertain.value = null
  void loadList()
  emit('accepted')
  if (selectionFingerprint.value === [...submittedIds].sort().join('|')) emit('clearSelection')
}

async function postSnapshot(snapshot: { key: string; taskIds: string[] }) {
  if (busy.value || !canSubmit.value) return
  const generation = scopeGeneration
  busy.value = true
  try {
    const { data } = await submitCollectionReminderBatch({
      body: { taskIds: snapshot.taskIds },
      headers: { 'Idempotency-Key': snapshot.key },
    })
    if (generation !== scopeGeneration) return
    if (!data) throw new Error('批量触达响应为空')
    handleAccepted(data, snapshot.taskIds)
    currentKey.value = makeKey()
  } catch (err) {
    if (generation !== scopeGeneration) return
    // 网络超时可能发生在服务端受理之后，保留原请求快照与幂等键供安全重放。
    uncertain.value = { key: snapshot.key, taskIds: [...snapshot.taskIds] }
    ElMessage.warning(errorMessage(err, '请求结果待确认，可使用同一请求安全重试'))
  } finally {
    if (generation === scopeGeneration) busy.value = false
  }
}

async function submit() {
  const taskIds = [...new Set(props.selectedTaskIds)].sort()
  if (!canSubmit.value || !taskIds.length || taskIds.length > 100 || busy.value) return
  const generation = scopeGeneration
  const fingerprint = selectionFingerprint.value
  const key = currentKey.value
  try {
    await ElMessageBox.confirm(
      `将处理 ${taskIds.length} 个催缴任务：仅使用 OWNER_WEB 固定模板和已到期节点。30 天任务只创建催缴函草稿并进入 L2 审批，不会直接发送。`,
      '确认批量触达', { confirmButtonText: '确认提交', cancelButtonText: '返回检查', type: 'warning' },
    )
  } catch { return }
  if (generation !== scopeGeneration || !canSubmit.value || fingerprint !== selectionFingerprint.value) return
  await postSnapshot({ key, taskIds })
}

async function retryUncertain() {
  if (uncertain.value) await postSnapshot(uncertain.value)
}

async function retryBatch(batch: CollectionReminderBatchResponse) {
  if (!canRetryBatch(batch) || busy.value) return
  const generation = scopeGeneration
  busy.value = true
  const requestKey = retryAttempt.value?.parentBatchId === batch.id ? retryAttempt.value.key : makeKey()
  retryAttempt.value = { parentBatchId: batch.id, key: requestKey }
  try {
    const { data } = await retryCollectionReminderBatch({
      path: { batchId: batch.id },
      headers: { 'Idempotency-Key': requestKey },
    })
    if (generation !== scopeGeneration) return
    const acceptedDetailRequest = ++detailRequest
    globalThis.clearTimeout(pollTimer)
    detailBusy.value = false
    await loadList()
    if (generation !== scopeGeneration || acceptedDetailRequest !== detailRequest) return
    detail.value = data || null
    retryAttempt.value = null
  } catch (err) {
    if (generation !== scopeGeneration) return
    ElMessage.warning(errorMessage(err, '重试结果待确认，可使用同一幂等键安全重试'))
    await loadList()
  } finally {
    if (generation === scopeGeneration) busy.value = false
  }
}

function refreshSelected() {
  if (detail.value) void openBatch(detail.value.id)
  void loadList()
}

function openApproval() {
  void router.push({ name: 'admin-approvals' })
}

watch(selectionFingerprint, () => { currentKey.value = makeKey() })
watch(() => props.scopeKey, () => {
  scopeGeneration++
  listRequest++
  detailRequest++
  summaries.value = []
  detail.value = null
  uncertain.value = null
  retryAttempt.value = null
  listBusy.value = false
  detailBusy.value = false
  busy.value = false
  globalThis.clearTimeout(pollTimer)
  void loadList()
})
watch(() => props.roles.join('|'), () => {
  scopeGeneration++
  listRequest++
  detailRequest++
  globalThis.clearTimeout(pollTimer)
  busy.value = false
  retryAttempt.value = null
  if (canSubmit.value) void loadList()
  else {
    summaries.value = []
    detail.value = null
    uncertain.value = null
    listBusy.value = false
    detailBusy.value = false
  }
})
watch(() => detail.value, (current) => {
  globalThis.clearTimeout(pollTimer)
  if (current?.status === 'RUNNING') pollTimer = globalThis.setTimeout(() => { if (detail.value?.id === current.id) void openBatch(current.id) }, 2000)
})
onMounted(() => { if (canSubmit.value) void loadList() })
onUnmounted(() => {
  scopeGeneration++
  listRequest++
  detailRequest++
  globalThis.clearTimeout(pollTimer)
})
</script>

<template>
  <section v-if="canSubmit" class="batch-panel" aria-label="催缴批量触达">
    <div class="batch-toolbar">
      <div>
        <strong>批量触达</strong>
        <span class="batch-muted">已选 {{ selectedTaskIds.length }} / 100 个任务</span>
      </div>
      <div class="batch-actions">
        <el-button v-if="selectedTaskIds.length" link @click="emit('clearSelection')">清空选择</el-button>
        <el-button type="primary" :disabled="selectedTaskIds.length === 0 || selectedTaskIds.length > 100 || busy" :loading="busy" @click="submit">确认批量触达</el-button>
        <el-button :loading="listBusy || detailBusy" @click="refreshSelected">刷新批次</el-button>
      </div>
    </div>
    <p class="batch-muted">仅当前页明确勾选的任务会进入选择；跨页选择会保留。暂停、已完成和已取消任务不能选择。争议、结清及其他资格由服务端逐项复核。</p>
    <el-alert v-if="uncertain" type="warning" :closable="false" title="上次请求结果待确认" description="重试会使用原任务快照与同一幂等键，不会带入后来新选的任务。">
      <el-button link :loading="busy" :disabled="busy" @click="retryUncertain">安全重试原请求</el-button>
    </el-alert>
    <el-alert v-if="listError && canSubmit" type="error" :closable="false" title="最近批次暂不可用"><el-button link @click="loadList">重试</el-button></el-alert>

    <div v-if="canSubmit" class="batch-history-heading"><h3>最近批次</h3><span>最多显示 20 批</span></div>
    <el-empty v-if="canSubmit && !listBusy && !listError && summaries.length === 0" description="暂无批量触达记录" :image-size="48" />
    <div v-else-if="canSubmit" class="batch-history-list">
      <button v-for="batch in summaries" :key="batch.id" type="button" class="batch-summary" :aria-label="`查看批次 ${batch.id}`" @click="openBatch(batch.id)">
        <span><strong>{{ STATUS_TEXT[batch.status] }}</strong><small>{{ batch.createdAt }} · {{ batch.id }}</small></span>
        <span>消息 {{ batch.counts.sent }} · 待审批 {{ batch.counts.awaitingApproval }} · 跳过 {{ batch.counts.skipped }} · 失败 {{ batch.counts.failed }} · 待处理 {{ batch.counts.pending }}</span>
      </button>
    </div>

    <section v-if="detail" class="batch-detail" aria-label="批量触达结果">
      <div class="batch-history-heading"><h3>批次结果</h3><span>{{ STATUS_TEXT[detail.status] }}</span></div>
      <p class="batch-muted">{{ detail.id }} · 共 {{ detail.counts.total }} 项；“已创建站内消息”不表示已送达。</p>
      <el-table :data="detail.items" border class="batch-result-table">
        <el-table-column prop="taskId" label="任务编号" min-width="210" show-overflow-tooltip />
        <el-table-column label="阶段" width="110"><template #default="{ row }">{{ row.stage ? `第 ${row.stage} 天` : '未进入阶段' }}</template></el-table-column>
        <el-table-column label="结果" width="130"><template #default="{ row }"><el-tag :type="row.status === 'SENT' ? 'success' : row.status === 'FAILED' ? 'danger' : row.status === 'AWAITING_APPROVAL' ? 'warning' : 'info'">{{ STATUS_TEXT[row.status] || '待处理' }}</el-tag></template></el-table-column>
        <el-table-column label="说明" min-width="180"><template #default="{ row }">{{ reasonText(row.reasonCode) }}</template></el-table-column>
        <el-table-column label="审批" width="110"><template #default="{ row }"><el-button v-if="row.approvalId" link type="primary" @click="openApproval">查看审批</el-button><span v-else>—</span></template></el-table-column>
      </el-table>
      <div class="batch-actions batch-detail-actions">
        <el-button v-if="canRetryBatch(detail)" type="warning" :loading="busy" :disabled="busy" @click="retryBatch(detail)">{{ retryAttempt?.parentBatchId === detail.id ? '安全重试原重试请求' : '仅重试失败/中断项' }}</el-button>
        <el-button @click="refreshSelected">刷新此批次</el-button>
      </div>
    </section>
  </section>
</template>

<style scoped>
.batch-panel { margin-top: var(--spacing-4); padding: var(--spacing-4); border: 1px solid var(--color-border); border-radius: var(--radius-lg); background: var(--color-surface); }
.batch-toolbar, .batch-actions, .batch-history-heading, .batch-summary { display: flex; align-items: center; justify-content: space-between; gap: var(--spacing-3); }
.batch-toolbar > div:first-child { display: flex; align-items: baseline; gap: var(--spacing-3); }
.batch-actions { flex-wrap: wrap; }
.batch-muted, .batch-summary small, .batch-history-heading span { color: var(--color-text-secondary); font-size: var(--font-size-secondary); }
.batch-history-heading { margin-top: var(--spacing-4); }
.batch-history-heading h3 { margin: 0; font-size: var(--font-size-body); }
.batch-history-list { display: grid; gap: var(--spacing-2); }
.batch-summary { width: 100%; padding: var(--spacing-3); border: 1px solid var(--color-border); border-radius: var(--radius-md); background: var(--color-surface); color: var(--color-text-primary); text-align: left; cursor: pointer; }
.batch-summary > span:first-child { display: grid; gap: var(--spacing-1); }
.batch-summary:hover, .batch-summary:focus-visible { border-color: var(--color-brand); outline: 2px solid var(--color-brand-soft); }
.batch-detail { margin-top: var(--spacing-4); }
.batch-result-table { width: 100%; }
.batch-detail-actions { justify-content: flex-end; margin-top: var(--spacing-3); }
@media (max-width: 700px) {
  .batch-toolbar, .batch-summary { align-items: flex-start; flex-direction: column; }
  .batch-toolbar > div:first-child { flex-wrap: wrap; }
  .batch-result-table { overflow-x: auto; }
}
</style>
