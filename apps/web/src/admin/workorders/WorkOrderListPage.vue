<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { batchAssignWorkOrders, createWorkOrder, getWorkOrderAssignmentBatch, getWorkOrderStatistics, listUnits, listWorkOrders, type BatchWorkOrderAssignmentItemRequest, type BatchWorkOrderAssignmentResponse, type UnitResponse, type WorkOrderResponse, type WorkOrderRisk, type WorkOrderStatistics, type WorkOrderStatus } from '@property-agent/api-client'
import { errorMessage } from '@/shared/api/errors'
import { useAuthStore } from '@/stores/auth'
import { canBatchAssignWorkOrders } from './workOrderPermissions'
import PrototypeStatGrid from '@/admin/components/PrototypeStatGrid.vue'
const router = useRouter()
const route = useRoute()
const auth = useAuthStore()
const loading = ref(false), statsLoaded = ref(false), items = ref<WorkOrderResponse[]>([]), total = ref(0), page = ref(1)
const statisticsLoading = ref(false), statisticsError = ref(false), statistics = ref<WorkOrderStatistics | null>(null)
const createVisible = ref(false), createStatus = ref<'idle' | 'loading' | 'error'>('idle')
const createUnits = ref<UnitResponse[]>([]), createUnitLoading = ref(false)
const createForm = ref({ unitId: '', description: '', contactPhone: '' })
const createAttempt = ref<{ key: string; body: { unitId: string; description: string; contactPhone: string } } | null>(null)
const batchVisible = ref(false), batchStatus = ref<'idle' | 'loading' | 'running' | 'error' | 'completed'>('idle')
const selectedOrders = ref<WorkOrderResponse[]>([])
const batchReasons = ref<Record<string, string>>({})
const batchAttempt = ref<{ key: string; body: { items: BatchWorkOrderAssignmentItemRequest[] }; batchId?: string } | null>(null)
const batchResult = ref<BatchWorkOrderAssignmentResponse | null>(null)
const batchPolling = ref(false)
let batchPollTimer: number | undefined
let unitSearchSequence = 0
const filters = ref({ status: '', riskLevel: '', buildingId: '', keyword: '' })
const statuses = ['PENDING_INFO','PENDING_ASSIGNMENT','PENDING_ACCEPTANCE','IN_PROGRESS','PENDING_INSPECTION','CLOSED','CANCELLED','REJECTED']
const summaryStats = computed(() => [
  { label: '工单总数', value: statsLoaded.value ? total.value : '—', note: '当前筛选结果', tone: 'brand' as const, icon: 'document' as const },
  { label: '处理中', value: statsLoaded.value ? items.value.filter((item) => item.status === 'IN_PROGRESS').length : '—', note: '本页工单', tone: 'warning' as const, icon: 'clock' as const },
  { label: '待验收', value: statsLoaded.value ? items.value.filter((item) => item.status === 'PENDING_INSPECTION').length : '—', note: '本页工单', tone: 'danger' as const, icon: 'alert' as const },
  { label: '已关闭', value: statsLoaded.value ? items.value.filter((item) => item.status === 'CLOSED').length : '—', note: '本页工单', tone: 'success' as const, icon: 'chart' as const },
])
const riskOrders = computed(() => items.value.filter((item) => item.riskLevel !== 'NORMAL').slice(0, 4))
function statusTagType(status: string): 'success' | 'info' | 'warning' | 'danger' | undefined {
  if (status === 'CLOSED') return 'success'
  if (status === 'CANCELLED' || status === 'REJECTED') return 'info'
  if (status === 'PENDING_INSPECTION' || status === 'PENDING_ACCEPTANCE') return 'warning'
  return undefined
}
function statusText(status: string): string {
  return ({ PENDING_INFO: '待补充信息', PENDING_ASSIGNMENT: '待派单', PENDING_ACCEPTANCE: '待接单', IN_PROGRESS: '处理中', PENDING_INSPECTION: '待验收', CLOSED: '已关闭', CANCELLED: '已取消', REJECTED: '已驳回' } as Record<string, string>)[status] || status
}
function riskText(risk: string): string {
  return ({ NORMAL: '普通', EMERGENCY: '紧急', L3_RISK: 'L3 高风险' } as Record<string, string>)[risk] || risk
}
let listGeneration = 0
async function load() {
  const generation = ++listGeneration
  selectedOrders.value = []
  loading.value = true
  statsLoaded.value = false
  try {
    const { data } = await listWorkOrders({ query: {
      ...filters.value,
      status: (filters.value.status || undefined) as WorkOrderStatus | undefined,
      riskLevel: (filters.value.riskLevel || undefined) as WorkOrderRisk | undefined,
      buildingId: filters.value.buildingId || undefined,
      keyword: filters.value.keyword || undefined,
      offset: (page.value - 1) * 20, limit: 20,
    } })
    if (generation !== listGeneration || !data) return
    items.value = data.items
    total.value = data.total
    statsLoaded.value = true
  } catch (error) {
    if (generation === listGeneration) ElMessage.error(errorMessage(error, '加载工单失败'))
  } finally {
    if (generation === listGeneration) loading.value = false
  }
}
async function loadStatistics() { statisticsLoading.value = true; statisticsError.value = false; try { const { data } = await getWorkOrderStatistics(); if (!data) throw new Error('工单统计接口未返回数据'); statistics.value = data } catch { statistics.value = null; statisticsError.value = true } finally { statisticsLoading.value = false } }
const trendMax = computed(() => Math.max(1, ...(statistics.value?.dailyCreatedTrend.map((item) => item.count) ?? [])))
const createFormValid = computed(() => Boolean(createForm.value.unitId)
  && createForm.value.description.trim().length > 0
  && createForm.value.description.trim().length <= 2000
  && /^1[3-9]\d{9}$/.test(createForm.value.contactPhone.trim()))
const createFieldsLocked = computed(() => createAttempt.value !== null || createStatus.value === 'loading')
function unitLabel(unit: UnitResponse): string { return `${unit.buildingName || '楼栋'} · ${unit.name}` }
async function searchCreateUnits(keyword = '') {
  const sequence = ++unitSearchSequence
  createUnitLoading.value = true
  try {
    const { data } = await listUnits({ query: { keyword: keyword.trim() || undefined, offset: 0, limit: 50 } })
    if (sequence === unitSearchSequence) createUnits.value = data?.items || []
  } catch (error) {
    if (sequence === unitSearchSequence) ElMessage.error(errorMessage(error, '房屋列表加载失败'))
  } finally {
    if (sequence === unitSearchSequence) createUnitLoading.value = false
  }
}
function openCreate() {
  createForm.value = { unitId: '', description: '', contactPhone: '' }
  createAttempt.value = null
  createStatus.value = 'idle'
  createVisible.value = true
  void searchCreateUnits('')
}
function closeCreate(done: () => void) { if (!createFieldsLocked.value) done() }
async function submitCreate() {
  if (createStatus.value === 'loading') return
  if (!createAttempt.value && !createFormValid.value) {
    ElMessage.warning('请选择房屋，并填写问题描述和正确的 11 位手机号')
    return
  }
  const body = createAttempt.value?.body || {
    unitId: createForm.value.unitId,
    description: createForm.value.description.trim(),
    contactPhone: createForm.value.contactPhone.trim(),
  }
  createAttempt.value ||= { key: globalThis.crypto.randomUUID(), body }
  createStatus.value = 'loading'
  try {
    const { data } = await createWorkOrder({ headers: { 'Idempotency-Key': createAttempt.value.key }, body: createAttempt.value.body })
    if (!data) throw new Error('工单创建响应缺少工单信息')
    const workOrderId = data.id
    createAttempt.value = null
    createStatus.value = 'idle'
    createVisible.value = false
    ElMessage.success('工单已创建，正在打开工单详情')
    await router.push({ name: 'admin-workorder-detail', params: { workOrderId } })
  } catch (error) {
    createStatus.value = 'error'
    ElMessage.error(errorMessage(error, '创建请求未确认；请使用相同内容重试，避免重复创建'))
  }
}
const canUseBatchAssignment = computed(() => canBatchAssignWorkOrders(auth.user?.roles ?? []))
function batchSelectable(order: WorkOrderResponse): boolean {
  return canUseBatchAssignment.value && Boolean(order.version)
    && order.status === 'PENDING_ASSIGNMENT' && order.riskLevel === 'NORMAL'
}
function onBatchSelectionChange(selection: WorkOrderResponse[]) {
  selectedOrders.value = selection.filter(batchSelectable).slice(0, 20)
}
function openBatchAssignment() {
  batchReasons.value = Object.fromEntries(selectedOrders.value.map((order) => [order.id, '']))
  batchAttempt.value = null
  batchResult.value = null
  batchStatus.value = 'idle'
  batchVisible.value = true
}
const batchFormValid = computed(() => selectedOrders.value.length > 0
  && selectedOrders.value.length <= 20
  && selectedOrders.value.every((order) => (batchReasons.value[order.id] || '').trim().length > 0
    && (batchReasons.value[order.id] || '').trim().length <= 500))
function makeBatchAttempt(orders: WorkOrderResponse[], reasons: Record<string, string>) {
  const items = orders.map((order) => {
    if (!order.version) throw new Error(`工单 ${order.no} 缺少版本信息，请刷新列表`)
    return {
      workOrderId: order.id,
      version: order.version,
      itemIdempotencyKey: globalThis.crypto.randomUUID(),
      reason: (reasons[order.id] ?? '').trim(),
    }
  })
  return {
    key: globalThis.crypto.randomUUID(),
    body: { items },
  }
}
function finishBatch(result: BatchWorkOrderAssignmentResponse) {
  batchResult.value = result
  batchStatus.value = result.status === 'COMPLETED' ? 'completed' : 'running'
  if (result.status === 'COMPLETED') {
    stopBatchPolling()
    const succeeded = result.items.filter((item) => item.status === 'SUCCEEDED').length
    const failed = result.items.filter((item) => item.status === 'FAILED').length
    ElMessage.success(`批量派单已结束：成功 ${succeeded} 项，失败 ${failed} 项`)
    selectedOrders.value = []
    void load()
  }
}
function stopBatchPolling() {
  if (batchPollTimer !== undefined) window.clearTimeout(batchPollTimer)
  batchPollTimer = undefined
  batchPolling.value = false
}
async function pollBatchProgress() {
  if (!batchAttempt.value?.batchId || batchPolling.value) return
  batchPolling.value = true
  try {
    const { data, error } = await getWorkOrderAssignmentBatch({ path: { batchId: batchAttempt.value.batchId } })
    if (error) throw error
    if (data) finishBatch(data)
  } catch (error) {
    batchStatus.value = 'error'
    ElMessage.error(errorMessage(error, '批次进度暂时无法读取；可以稍后重试查询'))
  } finally {
    batchPolling.value = false
    if (batchStatus.value === 'running') batchPollTimer = window.setTimeout(() => { void pollBatchProgress() }, 1500)
  }
}
async function submitBatch() {
  if (batchStatus.value === 'loading' || batchStatus.value === 'running') return
  if (!batchAttempt.value) {
    if (!batchFormValid.value) {
      ElMessage.warning('请为每张工单填写派单理由')
      return
    }
    try {
      batchAttempt.value = makeBatchAttempt(selectedOrders.value, batchReasons.value)
    } catch (error) {
      ElMessage.error(errorMessage(error, '工单信息已变化，请刷新后重试'))
      return
    }
  }
  const attempt = batchAttempt.value
  if (!attempt) return
  batchStatus.value = 'loading'
  try {
    const { data, error } = await batchAssignWorkOrders({
      headers: { 'Idempotency-Key': attempt.key },
      body: attempt.body,
    })
    if (error) {
      const problem = error as { code?: string; batchId?: string }
      if (problem.code === 'TASK_IN_PROGRESS' && problem.batchId) {
        attempt.batchId = problem.batchId
        batchStatus.value = 'running'
        void pollBatchProgress()
        return
      }
      throw error
    }
    if (!data) throw new Error('批量派单响应为空')
    attempt.batchId = data.batchId
    finishBatch(data)
    if (data.status === 'RUNNING') batchPollTimer = window.setTimeout(() => { void pollBatchProgress() }, 500)
  } catch (error) {
    batchStatus.value = 'error'
    ElMessage.error(errorMessage(error, '批量请求结果未确认；重试会复用原键和原请求内容'))
  }
}
function retryFailedBatchItems() {
  const attempt = batchAttempt.value
  const result = batchResult.value
  if (!attempt || !result || result.status !== 'COMPLETED') return
  const failedIds = new Set(result.items.filter((item) => item.status === 'FAILED').map((item) => item.workOrderId))
  const failedItems = attempt.body.items.filter((item) => failedIds.has(item.workOrderId))
  if (!failedItems.length) return
  batchAttempt.value = {
    key: globalThis.crypto.randomUUID(),
    body: { items: failedItems.map((item) => ({ ...item, itemIdempotencyKey: globalThis.crypto.randomUUID() })) },
  }
  batchResult.value = null
  batchStatus.value = 'idle'
  void submitBatch()
}
function closeBatch(done: () => void) {
  if (batchStatus.value === 'loading' || batchStatus.value === 'running') return
  done()
}
function resumeBatch() {
  batchVisible.value = true
  if (batchAttempt.value?.batchId) void pollBatchProgress()
  else void submitBatch()
}
function applyLinkedStatus(value: unknown) {
  filters.value.status = typeof value === 'string' && statuses.includes(value) ? value : ''
  page.value = 1
}
watch(() => route.query.status, value => { applyLinkedStatus(value); void load(); void loadStatistics() })
onMounted(() => { applyLinkedStatus(route.query.status); void load(); void loadStatistics() })
onUnmounted(() => { ++listGeneration; stopBatchPolling() })
</script>
<template>
  <section class="work-orders">
    <header class="page-heading">
      <div>
        <p class="page-path">报修管理 / 工单管理</p>
        <h1>工单管理</h1>
        <p>统一跟踪报修、投诉、服务等各类工单，提升处理效率与业主满意度。</p>
      </div>
      <div class="page-actions">
        <el-button v-if="canUseBatchAssignment && batchAttempt && batchStatus === 'error'" @click="resumeBatch">恢复批量派单</el-button>
        <el-button v-if="canUseBatchAssignment" type="primary" :disabled="selectedOrders.length === 0" @click="openBatchAssignment">批量派单{{ selectedOrders.length ? `（${selectedOrders.length}）` : '' }}</el-button>
        <el-button type="primary" @click="openCreate">新建工单</el-button>
      </div>
    </header>
    <div class="workorder-content">
      <div class="workorder-main">
        <PrototypeStatGrid :items="summaryStats" />
        <section class="workorder-panel" aria-labelledby="workorder-list-title">
          <h2 id="workorder-list-title">工单列表</h2>
          <el-form inline @submit.prevent="page=1;load()">
            <el-select v-model="filters.status" class="short-filter" clearable placeholder="状态" @change="page=1;load()">
              <el-option v-for="status in statuses" :key="status" :label="statusText(status)" :value="status" />
            </el-select>
            <el-select v-model="filters.riskLevel" class="short-filter" clearable placeholder="风险">
              <el-option label="普通" value="NORMAL" />
              <el-option label="紧急" value="EMERGENCY" />
              <el-option label="L3 高风险" value="L3_RISK" />
            </el-select>
            <el-input v-model="filters.buildingId" class="short-filter" placeholder="楼栋 ID" clearable />
            <el-input v-model="filters.keyword" class="keyword-filter" placeholder="工单号/房屋/业主" clearable @keyup.enter="page=1;load()" />
            <el-button type="primary" @click="page=1;load()">查询</el-button>
          </el-form>
          <el-table v-loading="loading" :data="items" border @selection-change="onBatchSelectionChange">
            <el-table-column v-if="canUseBatchAssignment" type="selection" width="48" :selectable="batchSelectable" />
            <el-table-column prop="no" label="工单号" min-width="180" />
            <el-table-column prop="unitName" label="房屋" />
            <el-table-column prop="ownerName" label="业主" />
            <el-table-column prop="description" label="问题" min-width="220" />
            <el-table-column label="状态" width="160">
              <template #default="{ row }"><el-tag :type="statusTagType(row.status)" size="small">{{ statusText(row.status) }}</el-tag></template>
            </el-table-column>
            <el-table-column label="风险"><template #default="{ row }">{{ riskText(row.riskLevel) }}</template></el-table-column>
            <el-table-column label="操作" width="90">
              <template #default="{ row }"><el-button link type="primary" @click="router.push({ name:'admin-workorder-detail', params:{ workOrderId: row.id } })">详情</el-button></template>
            </el-table-column>
          </el-table>
          <el-empty v-if="!loading&&!items.length" description="暂无工单" />
          <el-pagination v-model:current-page="page" :page-size="20" :total="total" layout="total,prev,pager,next" @current-change="load" />
        </section>
      </div>
      <aside class="workorder-aside">
        <section class="workorder-panel" aria-labelledby="risk-reminder-title">
          <div class="panel-heading">
            <h2 id="risk-reminder-title">风险工单提醒</h2>
            <span class="panel-caption">{{ statsLoaded ? riskOrders.length : '—' }} 项</span>
          </div>
          <p class="panel-caption">当前筛选页 · 紧急与 L3 高风险</p>
          <p v-if="loading" class="panel-empty">正在加载当前筛选结果…</p>
          <p v-else-if="!riskOrders.length" class="panel-empty">当前页没有紧急或 L3 高风险工单。</p>
          <ul v-else class="risk-list">
            <li v-for="order in riskOrders" :key="order.id">
              <strong>{{ order.no || order.id }}</strong>
              <span>{{ riskText(order.riskLevel) }} · {{ statusText(order.status) }}</span>
              <el-button link type="primary" @click="router.push({ name:'admin-workorder-detail', params:{ workOrderId: order.id } })">查看详情</el-button>
            </li>
          </ul>
        </section>
        <section class="workorder-panel trend-panel" aria-labelledby="workorder-trend-title">
          <div class="panel-heading"><h2 id="workorder-trend-title">工单趋势</h2></div>
          <div v-if="statisticsLoading" class="unavailable-state" role="status">
            <p>正在加载工单统计…</p>
          </div>
          <div v-else-if="statisticsError || !statistics" class="unavailable-state" role="status">
            <span aria-hidden="true">⌁</span>
            <p>统计数据暂不可用</p>
            <small>工单列表仍可使用，请稍后重试。</small>
          </div>
          <div v-else class="statistics-content">
            <p class="panel-caption">{{ statistics.trendStartDate }} 至 {{ statistics.trendEndDate }} · {{ statistics.timeZone }}</p>
            <ul class="trend-list" aria-label="近七日新增工单数">
              <li v-for="day in statistics.dailyCreatedTrend" :key="day.date">
                <span>{{ day.date.slice(5) }}</span>
                <span class="trend-count">{{ day.count }}</span>
                <span class="trend-track"><span class="trend-bar" :style="{ width: `${day.count / trendMax * 100}%` }" /></span>
              </li>
            </ul>
            <dl class="sla-summary">
              <div><dt>当前超时</dt><dd>{{ statistics.slaSnapshot.overdueCount }}</dd></div>
              <div><dt>缺少时间依据</dt><dd>{{ statistics.slaSnapshot.incompleteTimeFactCount }}</dd></div>
            </dl>
            <small class="snapshot-time">统计截至 {{ statistics.slaSnapshot.asOf }}</small>
          </div>
        </section>
      </aside>
    </div>
    <el-dialog v-model="createVisible" title="客服创建工单" width="560px" :close-on-click-modal="!createFieldsLocked" :show-close="!createFieldsLocked" :before-close="closeCreate">
      <el-alert v-if="createFieldsLocked" type="warning" :closable="false" title="创建结果尚未确认" description="为避免重复建单，重试会复用原幂等键和相同内容。" />
      <el-form label-position="top" @submit.prevent="submitCreate">
        <el-form-item label="房屋" required>
          <el-select v-model="createForm.unitId" filterable remote reserve-keyword :remote-method="searchCreateUnits" :loading="createUnitLoading" :disabled="createFieldsLocked" placeholder="搜索房屋编号" class="full-width">
            <el-option v-for="unit in createUnits" :key="unit.id" :label="unitLabel(unit)" :value="unit.id" />
          </el-select>
        </el-form-item>
        <el-form-item label="问题描述" required>
          <el-input v-model="createForm.description" type="textarea" :rows="4" maxlength="2000" show-word-limit :disabled="createFieldsLocked" placeholder="描述业主报修的问题" />
        </el-form-item>
        <el-form-item label="联系电话" required>
          <el-input v-model="createForm.contactPhone" maxlength="11" :disabled="createFieldsLocked" placeholder="11 位手机号" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button v-if="!createFieldsLocked" @click="createVisible = false">取消</el-button>
        <el-button type="primary" :loading="createStatus === 'loading'" :disabled="createStatus === 'loading' || (!createFieldsLocked && !createFormValid)" @click="submitCreate">{{ createFieldsLocked ? '使用相同请求重试' : '创建工单' }}</el-button>
      </template>
    </el-dialog>
    <el-dialog v-model="batchVisible" title="批量派单" width="720px" :show-close="batchStatus !== 'loading' && batchStatus !== 'running'" :close-on-click-modal="batchStatus !== 'loading' && batchStatus !== 'running'" :before-close="closeBatch">
      <el-alert v-if="batchStatus === 'loading' || batchStatus === 'running'" type="info" :closable="false" title="批次处理中" description="逐项结果已持久化；如果连接中断，可继续用原请求恢复或查询进度。" />
      <el-alert v-if="batchStatus === 'error' && !batchAttempt?.batchId" type="warning" :closable="false" title="请求结果未确认" description="重试会复用原批次键、逐项键和相同请求内容，避免重复派单。" />
      <div v-if="!batchResult" class="batch-items">
        <article v-for="order in selectedOrders" :key="order.id" class="batch-item-form">
          <div><strong>{{ order.no }}</strong><span>{{ order.unitName }} · {{ statusText(order.status) }}</span></div>
          <label :for="`batch-reason-${order.id}`">派单理由</label>
          <el-input :id="`batch-reason-${order.id}`" v-model="batchReasons[order.id]" type="textarea" :rows="2" maxlength="500" show-word-limit :disabled="batchAttempt !== null" />
        </article>
      </div>
      <div v-else class="batch-results" role="status" aria-live="polite">
        <p>批次 {{ batchResult.batchId }} · {{ batchResult.status === 'COMPLETED' ? '已完成' : '处理中' }} · 保留至 {{ batchResult.expiresAt }}</p>
        <ul>
          <li v-for="item in batchResult.items" :key="item.workOrderId">
            <strong>{{ item.workOrder?.no || item.workOrderId }}</strong>
            <span>{{ item.status === 'SUCCEEDED' ? '派单成功' : item.status === 'FAILED' ? `${item.error?.code}：${item.error?.detail}` : '等待处理' }}</span>
          </li>
        </ul>
      </div>
      <template #footer>
        <el-button v-if="batchStatus === 'completed' && batchResult?.items.some((item) => item.status === 'FAILED')" @click="retryFailedBatchItems">仅重试失败项</el-button>
        <el-button v-if="batchStatus === 'running' && batchAttempt?.batchId" :loading="batchPolling" @click="pollBatchProgress">查询进度</el-button>
        <el-button v-if="batchStatus === 'idle' || batchStatus === 'error'" type="primary" :disabled="batchAttempt === null && !batchFormValid" @click="submitBatch">{{ batchAttempt ? '使用相同请求重试' : '提交批量派单' }}</el-button>
        <el-button v-if="batchStatus === 'completed' || batchStatus === 'error'" @click="batchVisible = false">关闭</el-button>
      </template>
    </el-dialog>
  </section>
</template>
<style scoped>
.work-orders { display: grid; gap: var(--spacing-4); }
.page-actions { display: flex; flex-wrap: wrap; gap: var(--spacing-2); }
.batch-items, .batch-results ul { display: grid; gap: var(--spacing-3); }
.batch-item-form { display: grid; gap: var(--spacing-2); padding: var(--spacing-3); border: 1px solid var(--color-border-subtle); border-radius: var(--radius-md); }
.batch-item-form > div, .batch-results li { display: flex; justify-content: space-between; gap: var(--spacing-3); }
.batch-item-form span, .batch-results li span { color: var(--color-text-secondary); }
.batch-results ul { padding-left: var(--spacing-4); }
.page-heading { display: flex; align-items: flex-start; justify-content: space-between; gap: var(--spacing-4); }
header { display: flex; justify-content: space-between; }
h1 { margin: var(--spacing-1) 0; color: var(--color-text-primary); font-size: var(--font-size-h1); line-height: var(--line-height-h1); }
h2 { margin: 0; color: var(--color-text-primary); font-size: var(--font-size-h2); line-height: var(--line-height-h2); }
p { margin: var(--spacing-1) 0 0; color: var(--color-text-secondary); }
.page-path { font-size: var(--font-size-secondary); }
.workorder-content { display: grid; grid-template-columns: minmax(0, 2.2fr) minmax(280px, 0.9fr); align-items: start; gap: var(--spacing-3); min-width: 0; }
.workorder-main, .workorder-aside { display: grid; gap: var(--spacing-3); min-width: 0; }
.workorder-panel { min-width: 0; padding: var(--spacing-4); border: 1px solid var(--color-border); border-radius: var(--radius-md); background: var(--color-surface); box-shadow: var(--shadow-sm); }
.full-width { width: 100%; }
.workorder-panel h2 { font-size: var(--font-size-h3); }
.panel-heading { display: flex; align-items: center; justify-content: space-between; gap: var(--spacing-3); padding-bottom: var(--spacing-3); border-bottom: 1px solid var(--color-border); }
.panel-heading h2 { margin: 0; }
.workorder-panel .el-form { display: flex; flex-wrap: wrap; gap: var(--spacing-2); margin: var(--spacing-4) 0; }
.short-filter { width: 160px; }
.keyword-filter { width: 200px; }
.panel-caption, .panel-empty, .risk-list span { color: var(--color-text-secondary); font-size: var(--font-size-secondary); }
.panel-empty { margin-top: var(--spacing-4); }
.risk-list { display: grid; gap: var(--spacing-3); margin: var(--spacing-4) 0 0; padding: 0; list-style: none; }
.risk-list li { display: grid; justify-items: start; gap: var(--spacing-1); padding-bottom: var(--spacing-3); border-bottom: 1px solid var(--color-border); }
.unavailable-state { display: flex; min-height: 140px; flex-direction: column; align-items: center; justify-content: center; text-align: center; }
.unavailable-state > span { color: var(--color-text-placeholder); font-size: 26px; line-height: 1; }
.unavailable-state p { margin: var(--spacing-2) 0 var(--spacing-1); color: var(--color-text-regular); font-size: var(--font-size-body); }
.unavailable-state small { max-width: 240px; color: var(--color-text-secondary); font-size: var(--font-size-secondary); line-height: var(--line-height-secondary); }
.statistics-content > .panel-caption { margin: var(--spacing-3) 0; }
.trend-list { display: grid; gap: var(--spacing-2); margin: 0; padding: 0; list-style: none; }
.trend-list li { display: grid; grid-template-columns: 52px 28px minmax(0, 1fr); align-items: center; gap: var(--spacing-2); color: var(--color-text-secondary); font-size: var(--font-size-secondary); }
.trend-count { color: var(--color-text-primary); text-align: right; font-variant-numeric: tabular-nums; }
.trend-track { height: 8px; overflow: hidden; border-radius: var(--radius-full); background: var(--color-surface-soft); }
.trend-bar { display: block; height: 100%; border-radius: inherit; background: var(--color-brand-600); }
.sla-summary { display: grid; grid-template-columns: 1fr 1fr; gap: var(--spacing-2); margin: var(--spacing-4) 0 var(--spacing-2); }
.sla-summary div { padding: var(--spacing-2); border-radius: var(--radius-sm); background: var(--color-surface-soft); }
.sla-summary dt { color: var(--color-text-secondary); font-size: var(--font-size-secondary); }
.sla-summary dd { margin: var(--spacing-1) 0 0; color: var(--color-text-primary); font-size: var(--font-size-h3); font-weight: 600; font-variant-numeric: tabular-nums; }
.snapshot-time { color: var(--color-text-secondary); font-size: var(--font-size-secondary); }
@media (max-width: 1100px) { .workorder-content { grid-template-columns: minmax(0, 1fr); } .workorder-aside { grid-template-columns: repeat(2, minmax(0, 1fr)); } }
@media (max-width: 700px) { .workorder-aside { grid-template-columns: minmax(0, 1fr); } }
</style>
