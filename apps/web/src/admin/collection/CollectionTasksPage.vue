<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  exportCollectionTasks,
  getBill,
  getCollectionStrategy,
  getCollectionTask,
  listArrears,
  listCollectionTasks,
  listUnits,
  requestCollectionRecovery,
  queryCollectionReminderRecords,
  skipReminder,
  updateCollectionStrategy,
  type ArrearsItemResponse,
  type ArrearsStageCounts,
  type ReminderRecord,
  type CollectionStrategyResponse,
  type CollectionTaskResponse,
  type CollectionTaskStatus,
  type BillDetailResponse,
  type ServiceDisputeResponse,
  type UnitResponse,
} from '@property-agent/api-client'
import { errorMessage, isStateOrVersionConflict, isUserCancellation } from '@/shared/api/errors'
import { useAuthStore } from '@/stores/auth'
import PrototypeStatGrid from '@/admin/components/PrototypeStatGrid.vue'
import CollectionTaskCreateDialog from './CollectionTaskCreateDialog.vue'
import CollectionReminderBatchPanel from './CollectionReminderBatchPanel.vue'
import { canCreateCollectionTask, canEditCollectionStrategy, canExportCollectionTask, canRequestCollectionRecovery, canSkipCollectionReminder } from './collectionPermissions'
import { buildArrearsQuery, buildTaskQuery, validArrearsRange, validTaskDateRange } from './collectionFilters'
import { buildCollectionExportBody, isCsvBlob, triggerCsvDownload } from './collectionExport'
import { isSkippedReminderResponse, refreshDetailIfCurrent, REMINDER_STATUS_TEXT, reminderStatusText, useCollectionReminders, validateReminderSkipReason } from './collectionReminders'

const auth = useAuthStore()
const loading = ref(false)
const arrearsLoading = ref(false)
const tasks = ref<CollectionTaskResponse[]>([])
const selectedBatchTasks = ref(new Map<string, CollectionTaskResponse>())
const taskSelectionTableKey = ref(0)
const units = ref<UnitResponse[]>([])
const arrears = ref<ArrearsItemResponse[]>([])
const arrearsTotal = ref(0)
const arrearsPage = ref(1)
const arrearsStages = ref<ArrearsStageCounts | null>(null)
const arrearsAsOf = ref('')
const taskError = ref(false)
const arrearsError = ref(false)
let taskRequestId = 0
let arrearsRequestId = 0
const total = ref(0)
const page = ref(1)
const query = reactive({
  status: '' as CollectionTaskStatus | '',
  unitId: '',
  createdFrom: '',
  createdTo: '',
  keyword: '',
  feeType: '' as '' | 'PROPERTY_FEE' | 'PARKING_FEE',
  arrearsUnitId: '',
  ownerAccountId: '',
  periodStart: '',
  periodEnd: '',
  arrearsDaysMin: undefined as number | undefined,
  arrearsDaysMax: undefined as number | undefined,
  limit: 20,
})
const detailVisible = ref(false)
const detailClosing = ref(false)
const detail = ref<CollectionTaskResponse | null>(null)
const detailBill = ref<BillDetailResponse | null>(null)
const detailBillLoading = ref(false)
const detailBillError = ref(false)
const activeTab = ref('tasks')
const activeDetailTab = ref('overview')
const pendingAction = ref<string | null>(null)
const recoveryAttempt = ref<{ fingerprint: string; key: string } | null>(null)
const createVisible = ref(false)
const createBill = ref<ArrearsItemResponse | null>(null)
const exportLoading = ref(false)
const exportStage = ref<0 | 1 | 7 | 15 | 30 | ''>('')
const PROMISE_STATUS_TEXT: Record<string, string> = { RECORDED: '已登记', DUE: '待跟进', FULFILLED: '已履约', BROKEN: '未履约', CANCELLED: '已取消' }
const DISPUTE_STATUS_TEXT: Record<string, string> = { OPEN: '处理中', SERVICE_RESOLVED: '服务问题已解决', RECOVERY_PENDING: '待恢复催缴', CLOSED: '已关闭' }
const FEE_TYPE_LABEL: Record<string, string> = { PROPERTY_FEE: '物业费', PARKING_FEE: '停车费' }
const latestPromise = computed(() => [...(detail.value?.promises || [])].sort((a, b) => Date.parse(b.createdAt) - Date.parse(a.createdAt))[0] || null)
const summaryStats = computed(() => [
  { label: '催缴任务', value: loading.value || taskError.value ? '—' : total.value, note: '当前筛选结果', tone: 'brand' as const, icon: 'document' as const },
  { label: '进行中', value: loading.value || taskError.value ? '—' : tasks.value.filter((item) => item.status === 'ACTIVE').length, note: '当前页任务', tone: 'warning' as const, icon: 'clock' as const },
  { label: '已完成', value: loading.value || taskError.value ? '—' : tasks.value.filter((item) => item.status === 'COMPLETED').length, note: '当前页任务', tone: 'success' as const, icon: 'chart' as const },
  { label: '欠费记录', value: arrearsLoading.value || arrearsError.value ? '—' : arrearsTotal.value, note: '当前筛选结果', tone: 'danger' as const, icon: 'alert' as const },
])
const collectionScopeKey = computed(() => `${auth.user?.tenantId || ''}:${auth.user?.communityId || ''}:${auth.user?.accountId || ''}:${[...(auth.user?.roles || [])].sort().join(',')}`)

function canSelectBatchTask(task: CollectionTaskResponse) {
  return auth.user?.roles.includes('ROLE-003') === true
    && task.status === 'ACTIVE'
    && (selectedBatchTasks.value.has(task.id) || selectedBatchTasks.value.size < 100)
}

function updateBatchSelection(rows: CollectionTaskResponse[]) {
  const currentIds = new Set(tasks.value.map((task) => task.id))
  const next = new Map([...selectedBatchTasks.value].filter(([id]) => !currentIds.has(id)))
  for (const task of rows) {
    if (currentIds.has(task.id) && canSelectBatchTask(task)) next.set(task.id, task)
  }
  if (next.size > 100) {
    ElMessage.warning('每批最多选择 100 个任务')
    for (const id of [...next.keys()].slice(100)) next.delete(id)
  }
  selectedBatchTasks.value = next
}

function clearBatchSelection() {
  selectedBatchTasks.value.clear()
  selectedBatchTasks.value = new Map()
  taskSelectionTableKey.value++
}

watch(collectionScopeKey, clearBatchSelection)

const STATUS_TEXT: Record<string, string> = { ACTIVE: '活跃', PAUSED: '已暂停', COMPLETED: '已完成', CANCELLED: '已取消' }
const SOURCE_TEXT: Record<string, string> = { SCAN: '系统扫描', MANUAL: '人工创建' }
const DIRECTION_TEXT: Record<string, string> = { OWNER: '业主', STAFF: '物业', AGENT: 'Agent', SYSTEM: '系统' }
const STATUS_TAG: Record<string, 'warning' | 'primary' | 'success' | 'info'> = { ACTIVE: 'warning', PAUSED: 'primary', COMPLETED: 'success', CANCELLED: 'info' }
const STAGE_TEXT: Record<number, string> = { 0: '未开始', 1: 'DAY_1（第 1 天）', 7: 'DAY_7（第 7 天）', 15: 'DAY_15（第 15 天）', 30: 'DAY_30（第 30 天）' }
const reminderQuery = useCollectionReminders(async (taskId, query) => {
  const { data } = await queryCollectionReminderRecords({ path: { taskId }, query })
  if (!data) throw new Error('提醒记录响应为空')
  return data
})
let detailRequestId = 0

watch([detailVisible, activeDetailTab, () => detail.value?.id], ([visible, tab, taskId]) => {
  if (visible && tab === 'reminders' && taskId) void reminderQuery.load(taskId)
  if (!visible) {
    ++detailRequestId
    detail.value = null
    reminderQuery.invalidate()
  }
})

async function loadTasks() {
  const requestId = ++taskRequestId
  const requestPage = page.value
  if (!validTaskDateRange(query)) {
    loading.value = false; tasks.value = []; total.value = 0; taskError.value = true
    ElMessage.warning('结束日期不得早于开始日期')
    return
  }
  loading.value = true
  taskError.value = false
  tasks.value = []
  try {
    const { data } = await listCollectionTasks({ query: buildTaskQuery(query, requestPage) })
    if (requestId === taskRequestId) {
      if (!data) throw new Error('催缴任务响应为空')
      tasks.value = data.items; total.value = data.total
    }
  } catch (err) {
    if (requestId === taskRequestId) {
      tasks.value = []; total.value = 0; taskError.value = true
      ElMessage.error(errorMessage(err, '加载催缴任务失败'))
    }
  } finally { if (requestId === taskRequestId) loading.value = false }
}

/** 28 催缴数据导出（FR-COL-015）：复用当前状态/日期筛选，日期必填，错误不触发下载。 */
async function exportTasks() {
  const check = buildCollectionExportBody(
    { status: query.status, stage: exportStage.value },
    query.createdFrom,
    query.createdTo,
  )
  if (!check.ok) {
    if (check.reason === 'required') ElMessage.warning(check.message)
    else ElMessage.error(check.message)
    return
  }
  exportLoading.value = true
  try {
    const { data } = await exportCollectionTasks({ parseAs: 'blob', body: check.body })
    if (!isCsvBlob(data)) {
      ElMessage.error('服务器未返回可下载的 CSV 文件')
      return
    }
    const stamp = new Date().toISOString().slice(0, 19).replace(/[-:T]/g, '')
    triggerCsvDownload(data, `collection-tasks-${stamp}.csv`)
    ElMessage.success('催缴任务已导出')
  } catch (error) {
    ElMessage.error(errorMessage(error, '导出催缴任务失败'))
  } finally {
    exportLoading.value = false
  }
}

function changeTaskPage(nextPage: number) {
  page.value = nextPage
  void loadTasks()
}

async function loadArrears() {
  const requestId = ++arrearsRequestId
  if (!validArrearsRange(query)) {
    arrearsLoading.value = false; arrears.value = []; arrearsTotal.value = 0
    arrearsStages.value = null; arrearsAsOf.value = ''; arrearsError.value = true
    ElMessage.warning('账期或逾期天数的结束值不得早于开始值')
    return
  }
  arrearsLoading.value = true
  arrearsError.value = false
  arrears.value = []; arrearsTotal.value = 0; arrearsStages.value = null; arrearsAsOf.value = ''
  try {
    const { data } = await listArrears({ query: buildArrearsQuery(query, arrearsPage.value) })
    if (requestId === arrearsRequestId) {
      if (!data) throw new Error('欠费清单响应为空')
      arrears.value = data.items
      arrearsTotal.value = data.total
      arrearsStages.value = data.stageCounts
      arrearsAsOf.value = data.asOfDate
    }
  } catch (err) {
    if (requestId === arrearsRequestId) {
      arrears.value = []; arrearsTotal.value = 0; arrearsStages.value = null; arrearsAsOf.value = ''
      arrearsError.value = true
      ElMessage.error(errorMessage(err, '加载欠费清单失败'))
    }
  } finally { if (requestId === arrearsRequestId) arrearsLoading.value = false }
}

function resetTaskFilters() {
  query.status = ''
  query.unitId = ''
  query.createdFrom = ''
  query.createdTo = ''
  query.keyword = ''
  page.value = 1
  loadTasks()
}

function resetArrearsFilters() {
  query.feeType = ''; query.arrearsUnitId = ''; query.ownerAccountId = ''
  query.periodStart = ''; query.periodEnd = ''
  query.arrearsDaysMin = undefined; query.arrearsDaysMax = undefined
  arrearsPage.value = 1
  loadArrears()
}

async function loadUnits() {
  try {
    const loaded: UnitResponse[] = []
    for (let offset = 0; ; offset += 100) {
      const { data } = await listUnits({ query: { offset, limit: 100 } })
      if (!data) throw new Error('房屋列表响应为空')
      loaded.push(...data.items)
      if (loaded.length >= data.total || data.items.length === 0) break
    }
    units.value = loaded
  } catch (err) { ElMessage.error(errorMessage(err, '加载房屋筛选选项失败')) }
}

async function openDetail(row: Pick<CollectionTaskResponse, 'id'>, resetTab = true) {
  const requestId = ++detailRequestId
  detailClosing.value = false
  detail.value = null
  detailBill.value = null
  detailBillLoading.value = false
  detailBillError.value = false
  reminderQuery.invalidate()
  detailVisible.value = true
  if (resetTab) activeDetailTab.value = 'overview'
  try {
    const { data } = await getCollectionTask({ path: { taskId: row.id } })
    if (requestId !== detailRequestId) return
    if (!data) throw new Error('催缴任务详情响应为空')
    detail.value = data || null
    if (data?.billId) {
      detailBillLoading.value = true
      try {
        const { data: bill } = await getBill({ path: { billId: data.billId } })
        if (requestId === detailRequestId && detail.value?.id === data.id) detailBill.value = bill || null
      } catch {
        if (requestId === detailRequestId && detail.value?.id === data.id) detailBillError.value = true
      } finally {
        if (requestId === detailRequestId && detail.value?.id === data.id) detailBillLoading.value = false
      }
    }
  } catch (err) {
    if (requestId === detailRequestId) {
      detail.value = null
      detailVisible.value = false
      ElMessage.error(errorMessage(err, '加载催缴任务详情失败'))
    }
  }
}

async function refreshCollectionTask(taskId: string, expectedDetailRequestId: number) {
  await refreshDetailIfCurrent(taskId, expectedDetailRequestId, () => ({
    visible: detailVisible.value && !detailClosing.value, taskId: detail.value?.id, requestId: detailRequestId,
  }), loadTasks, () => openDetail({ id: taskId }, false))
}

function onDetailClosing() {
  detailClosing.value = true
  ++detailRequestId
  reminderQuery.invalidate()
}

function validateActionReason(value: string): true | string {
  const reason = value.trim()
  if (!reason) return '请输入原因'
  if (reason.length > 500) return '原因不能超过 500 个字符'
  return true
}

async function skipCollectionReminder(row: ReminderRecord) {
  if (!detail.value || pendingAction.value) return
  const taskId = detail.value.id
  const expectedDetailRequestId = detailRequestId
  const action = `skip:${row.id}`
  pendingAction.value = action
  try {
    const { value } = await ElMessageBox.prompt('请输入跳过原因', '跳过提醒', { inputValidator: validateReminderSkipReason })
    if (detailRequestId !== expectedDetailRequestId || !detailVisible.value || detail.value?.id !== taskId
      || !canSkipCollectionReminder(auth.user?.roles || [], detail.value.status, row.status)) return
    const { data } = await skipReminder({ path: { taskId, reminderId: row.id }, body: { reason: value.trim() } })
    if (!isSkippedReminderResponse(data, row.id)) throw new Error('跳过提醒响应状态无效，请刷新后核对')
    ElMessage.success('提醒已跳过')
    if (detailRequestId === expectedDetailRequestId && detailVisible.value && detail.value?.id === taskId) {
      await refreshCollectionTask(taskId, expectedDetailRequestId)
    }
  } catch (err) {
    if (isUserCancellation(err)) return
    ElMessage.error(errorMessage(err, '跳过提醒失败'))
    if (isStateOrVersionConflict(err) && detailRequestId === expectedDetailRequestId
      && detailVisible.value && detail.value?.id === taskId) await refreshCollectionTask(taskId, expectedDetailRequestId)
  } finally {
    pendingAction.value = null
  }
}

async function requestRecovery(row: ServiceDisputeResponse) {
  if (!detail.value || pendingAction.value) return
  const taskId = detail.value.id
  const expectedDetailRequestId = detailRequestId
  const action = `recover:${row.id}`
  pendingAction.value = action
  try {
    const { value } = await ElMessageBox.prompt('请输入恢复催缴说明', '提交恢复审批', { inputValidator: validateActionReason })
    const comment = value.trim()
    const fingerprint = JSON.stringify({ disputeId: row.id, comment })
    if (!recoveryAttempt.value || recoveryAttempt.value.fingerprint !== fingerprint) {
      recoveryAttempt.value = { fingerprint, key: globalThis.crypto.randomUUID() }
    }
    await requestCollectionRecovery({
      path: { disputeId: row.id },
      headers: { 'Idempotency-Key': recoveryAttempt.value.key },
      body: { comment },
    })
    recoveryAttempt.value = null
    ElMessage.success('恢复催缴申请已提交审批')
    await refreshCollectionTask(taskId, expectedDetailRequestId)
  } catch (err) {
    if (isUserCancellation(err)) return
    ElMessage.error(errorMessage(err, '提交恢复审批失败'))
    if (isStateOrVersionConflict(err) && detailRequestId === expectedDetailRequestId
      && detailVisible.value && detail.value?.id === taskId) await refreshCollectionTask(taskId, expectedDetailRequestId)
  } finally {
    pendingAction.value = null
  }
}

function openCreateTask(row?: ArrearsItemResponse) {
  if (pendingAction.value) return
  createBill.value = row ?? null
  createVisible.value = true
}

async function onTaskCreated(taskId: string) {
  createVisible.value = false
  createBill.value = null
  ElMessage.success('催缴任务已创建')
  await Promise.all([loadTasks(), loadArrears()])
  await openDetail({ id: taskId })
}

async function onCreateConflict() {
  createVisible.value = false
  createBill.value = null
  ElMessage.warning('该账单已存在有效催缴任务')
  await Promise.all([loadTasks(), loadArrears()])
}

// ===== 15.c/29 催缴策略（FR-COL-016）：查看 ROLE-001/003，编辑仅 ROLE-003 =====

const canEditStrategy = canEditCollectionStrategy(auth.user?.roles || [])
const strategyDialog = ref(false)
const strategyLoading = ref(false)
const strategySaving = ref(false)
const strategy = ref<CollectionStrategyResponse | null>(null)
const strategyForm = reactive({
  '1': true, '7': true, '15': true, '30': true,
})
const STRATEGY_STAGE_TEXT: Record<string, string> = {
  '1': '第 1 天 · 温和提醒',
  '7': '第 7 天 · 温和提醒',
  '15': '第 15 天 · 温和提醒',
  '30': '第 30 天 · 催缴函草稿与 L2 审批',
}

async function openStrategyDialog() {
  strategyDialog.value = true
  strategyLoading.value = true
  try {
    const { data } = await getCollectionStrategy()
    if (!data) throw new Error('催缴策略查询没有返回数据')
    strategy.value = data
    for (const stage of ['1', '7', '15', '30'] as const) {
      strategyForm[stage] = data.nodes[stage]?.enabled ?? true
    }
  } catch (err) {
    strategyDialog.value = false
    ElMessage.error(errorMessage(err, '催缴策略查询失败'))
  }
  finally { strategyLoading.value = false }
}

async function saveStrategy() {
  if (strategySaving.value || !strategy.value) return
  strategySaving.value = true
  try {
    const { data } = await updateCollectionStrategy({
      body: { nodes: {
        '1': { enabled: strategyForm['1'], channel: 'OWNER_WEB' },
        '7': { enabled: strategyForm['7'], channel: 'OWNER_WEB' },
        '15': { enabled: strategyForm['15'], channel: 'OWNER_WEB' },
        '30': { enabled: strategyForm['30'], channel: 'OWNER_WEB' },
      } },
      headers: { 'If-Match': strategy.value.version || '0' },
    })
    if (!data) throw new Error('催缴策略保存没有返回数据')
    strategy.value = data
    ElMessage.success('催缴策略已保存，停用节点即刻不再触达')
  } catch (err) {
    ElMessage.error(errorMessage(err, '催缴策略保存失败'))
    if (isStateOrVersionConflict(err)) await openStrategyDialog()
  }
  finally { strategySaving.value = false }
}

onMounted(() => { loadUnits(); loadTasks(); loadArrears() })
</script>

<template>
  <section class="collection-page">
    <header>
      <p class="page-path">收费管理 / 催缴管理</p>
      <h1>催缴管理</h1>
      <p>查看欠费清单和催缴任务，管理缴费承诺与服务争议。</p>
    </header>

    <PrototypeStatGrid :items="summaryStats" />

    <section class="collection-panel" aria-label="催缴任务与欠费清单">
      <div class="panel-heading">
        <h2>催缴任务列表</h2>
        <div class="panel-heading-actions">
          <span>{{ taskError ? '当前筛选不可用' : `当前筛选共 ${total} 条任务` }}</span>
          <template v-if="canExportCollectionTask(auth.user?.roles || [])">
            <el-select
              v-model="exportStage"
              clearable
              class="export-stage-select"
              placeholder="全部阶段"
              aria-label="导出催缴阶段筛选"
            >
              <el-option label="阶段 0" :value="0" />
              <el-option label="阶段 1" :value="1" />
              <el-option label="阶段 7" :value="7" />
              <el-option label="阶段 15" :value="15" />
              <el-option label="阶段 30" :value="30" />
            </el-select>
            <el-button :loading="exportLoading" @click="exportTasks()">导出 CSV</el-button>
          </template>
          <el-button @click="openStrategyDialog()">催缴策略</el-button>
          <el-button v-if="canCreateCollectionTask(auth.user?.roles || [])" type="primary" @click="openCreateTask()">新建催缴任务</el-button>
        </div>
      </div>
      <el-tabs v-model="activeTab">
        <el-tab-pane label="催缴任务" name="tasks">
          <div class="toolbar">
            <el-select v-model="query.status" clearable placeholder="全部状态">
              <el-option v-for="(label, key) in STATUS_TEXT" :key="key" :label="label" :value="key" />
            </el-select>
            <el-select v-model="query.unitId" clearable filterable placeholder="全部房屋">
              <el-option v-for="unit in units" :key="unit.id" :label="`${unit.buildingName || ''} ${unit.name}`" :value="unit.id" />
            </el-select>
            <el-date-picker v-model="query.createdFrom" value-format="YYYY-MM-DD" clearable placeholder="创建起始日" />
            <el-date-picker v-model="query.createdTo" value-format="YYYY-MM-DD" clearable placeholder="创建结束日" />
            <el-input v-model="query.keyword" clearable maxlength="100" placeholder="账单号或房屋编号" />
            <el-button type="primary" @click="page = 1; loadTasks()">查询</el-button>
            <el-button @click="resetTaskFilters">重置</el-button>
          </div>
          <el-alert v-if="taskError" type="error" :closable="false" title="催缴任务暂不可用"><el-button link @click="loadTasks">重试</el-button></el-alert>
          <el-table :key="taskSelectionTableKey" v-loading="loading" :data="tasks" row-key="id" border @selection-change="updateBatchSelection">
            <el-table-column v-if="auth.user?.roles.includes('ROLE-003')" type="selection" width="48" reserve-selection :selectable="canSelectBatchTask" />
            <el-table-column prop="id" label="任务编号" min-width="150" show-overflow-tooltip>
              <template #default="{ row }">
                <el-button link type="primary" @click="openDetail(row as CollectionTaskResponse)">{{ row.id }}</el-button>
              </template>
            </el-table-column>
            <el-table-column prop="ownerName" label="业主" min-width="100"><template #default="{ row }">{{ row.ownerName || '—' }}</template></el-table-column>
            <el-table-column prop="unitName" label="房屋" min-width="115"><template #default="{ row }">{{ row.unitName || '—' }}</template></el-table-column>
            <el-table-column prop="billNo" label="账单编号" min-width="150"><template #default="{ row }">{{ row.billNo || row.billId }}</template></el-table-column>
            <el-table-column label="状态" width="100">
              <template #default="{ row }">
                <el-tag :type="STATUS_TAG[row.status]">{{ STATUS_TEXT[row.status] || row.status }}</el-tag>
              </template>
            </el-table-column>
            <el-table-column label="来源" width="105">
              <template #default="{ row }">
                <el-tag size="small" effect="plain" :type="row.source === 'MANUAL' ? 'primary' : 'info'">{{ SOURCE_TEXT[row.source] || '—' }}</el-tag>
              </template>
            </el-table-column>
            <el-table-column prop="nextActionAt" label="下次处理时间" min-width="155"><template #default="{ row }">{{ row.nextActionAt || '—' }}</template></el-table-column>
            <el-table-column prop="createdAt" label="创建时间" min-width="155" />
          </el-table>

          <CollectionReminderBatchPanel
            :selected-task-ids="[...selectedBatchTasks.keys()]"
            :roles="auth.user?.roles || []"
            :scope-key="collectionScopeKey"
            @clear-selection="clearBatchSelection"
            @accepted="loadTasks"
          />

          <el-empty v-if="!loading && !taskError && total === 0" description="当前筛选没有催缴任务" />
          <el-pagination v-if="!taskError" :current-page="page" :page-size="query.limit" :total="total" layout="total,prev,pager,next" @current-change="changeTaskPage" />
        </el-tab-pane>

        <el-tab-pane label="欠费清单" name="arrears">
          <div class="toolbar">
            <el-select v-model="query.feeType" clearable placeholder="全部费用类型">
              <el-option label="物业费" value="PROPERTY_FEE" /><el-option label="停车费" value="PARKING_FEE" />
            </el-select>
            <el-select v-model="query.arrearsUnitId" clearable filterable placeholder="全部房屋">
              <el-option v-for="unit in units" :key="unit.id" :label="`${unit.buildingName || ''} ${unit.name}`" :value="unit.id" />
            </el-select>
            <el-input v-model="query.ownerAccountId" clearable placeholder="主要缴费责任人账号 ID" />
            <el-date-picker v-model="query.periodStart" value-format="YYYY-MM-DD" clearable placeholder="账期开始" />
            <el-date-picker v-model="query.periodEnd" value-format="YYYY-MM-DD" clearable placeholder="账期结束" />
            <el-input-number v-model="query.arrearsDaysMin" :min="0" placeholder="最少逾期天数" clearable />
            <el-input-number v-model="query.arrearsDaysMax" :min="0" placeholder="最多逾期天数" clearable />
            <el-button type="primary" @click="arrearsPage = 1; loadArrears()">查询</el-button>
            <el-button @click="resetArrearsFilters">重置</el-button>
          </div>
          <el-alert v-if="arrearsError" type="error" :closable="false" title="欠费清单与阶段统计暂不可用"><el-button link @click="loadArrears">重试</el-button></el-alert>
          <div v-if="arrearsStages && !arrearsError" class="arrears-stage-grid" aria-label="完整筛选结果的逾期阶段统计">
            <span>统计日期 {{ arrearsAsOf }}（上海）</span>
            <span>1～6 天 <strong>{{ arrearsStages.days1To6 }}</strong></span>
            <span>7～14 天 <strong>{{ arrearsStages.days7To14 }}</strong></span>
            <span>15～29 天 <strong>{{ arrearsStages.days15To29 }}</strong></span>
            <span>30 天及以上 <strong>{{ arrearsStages.days30Plus }}</strong></span>
          </div>
          <el-table v-loading="arrearsLoading" :data="arrears" border>
            <el-table-column prop="ownerName" label="业主姓名" />
            <el-table-column prop="unitName" label="房屋编号" />
            <el-table-column prop="feeType" label="费用类型" width="100">
              <template #default="{ row }">
                {{ row.feeType === 'PROPERTY_FEE' ? '物业费' : '停车费' }}
              </template>
            </el-table-column>
            <el-table-column prop="unpaidAmount" label="欠费金额" width="120" />
            <el-table-column prop="dueDate" label="到期日" width="120" />
            <el-table-column prop="arrearsDays" label="逾期天数" width="100" />
            <el-table-column label="操作" width="130">
              <template #default="{ row }">
                <el-button
                  v-if="canCreateCollectionTask(auth.user?.roles || [])"
                  link type="primary"
                  :disabled="pendingAction !== null"
                  @click="openCreateTask(row as ArrearsItemResponse)"
                >
                  建催缴任务
                </el-button>
                <span v-else>—</span>
              </template>
            </el-table-column>
          </el-table>
          <el-empty v-if="!arrearsLoading && !arrearsError && arrearsTotal === 0" description="当前筛选没有欠费记录" />
          <el-pagination v-if="!arrearsError" v-model:current-page="arrearsPage" :page-size="query.limit" :total="arrearsTotal" layout="total,prev,pager,next" @current-change="loadArrears" />
        </el-tab-pane>
      </el-tabs>
    </section>

    <section class="collection-support-grid" aria-label="催缴趋势与辅助信息">
      <article class="collection-support-panel">
        <div class="support-heading"><h2>回款趋势</h2><span>统计接口待接入</span></div>
        <el-empty description="当前没有回款趋势统计，待 API 提供时间序列数据" :image-size="54" />
      </article>
      <article class="collection-support-panel">
        <div class="support-heading"><h2>催缴阶段</h2><span>系统阶段枚举</span></div>
        <div v-for="[stage, label] in Object.entries(STAGE_TEXT)" :key="stage" class="stage-preview-row">
          <span>{{ label }}</span><el-tag size="small" effect="plain">DAY_{{ stage }}</el-tag>
        </div>
      </article>
      <article class="collection-support-panel">
        <div class="support-heading"><h2>逾期情况</h2><span>{{ arrearsError ? '当前查询不可用' : '当前已加载欠费记录' }}</span></div>
        <el-empty v-if="arrearsLoading" description="正在加载欠费记录" :image-size="54" />
        <el-empty v-else-if="arrearsError" description="欠费情况暂不可用" :image-size="54" />
        <el-empty v-else-if="!arrears.length" description="当前没有欠费记录" :image-size="54" />
        <div v-for="row in [...arrears].sort((a, b) => b.arrearsDays - a.arrearsDays).slice(0, 4)" :key="row.billId" class="arrears-preview-row">
          <span><strong>{{ row.ownerName || '业主' }}</strong><small>{{ row.unitName }}</small></span>
          <b>{{ row.arrearsDays }} 天</b>
        </div>
      </article>
      <article class="collection-support-panel">
        <div class="support-heading"><h2>最近沟通记录</h2><span>人工沟通关联待 14.f 确认</span></div>
        <el-empty description="当前没有可可靠归属到催缴任务的人工沟通记录" :image-size="54" />
      </article>
    </section>

    <el-drawer v-model="detailVisible" title="催缴任务详情" size="min(920px, 96vw)" class="collection-detail-drawer" @close="onDetailClosing">
      <template v-if="detail">
        <section class="collection-detail-hero">
          <div class="collection-detail-hero-head">
            <div class="collection-detail-identity">
              <span class="detail-code">{{ detail.id }}</span>
              <h2>{{ detail.ownerName || '业主信息未提供' }}<span v-if="detail.unitName"> · {{ detail.unitName }}</span></h2>
              <p>关联账单 {{ detail.billNo || detail.billId }}<span v-if="detail.workOrderNo"> · 关联工单 {{ detail.workOrderNo }}</span></p>
              <div class="detail-badges">
                <el-tag :type="STATUS_TAG[detail.status]">{{ STATUS_TEXT[detail.status] || detail.status }}</el-tag>
                <el-tag v-if="detail.status === 'PAUSED'" type="warning">催缴已暂停</el-tag>
                <el-tag v-if="detail.disputes?.some((item) => item.status !== 'CLOSED')" type="warning">关联服务争议</el-tag>
              </div>
            </div>
          </div>

          <div class="collection-detail-summary-grid">
            <article class="collection-summary-card">
              <span>当前未缴金额</span>
              <strong v-if="detailBillLoading">加载中…</strong>
              <strong v-else-if="detailBill">¥ {{ detailBill.unpaidAmount }}</strong>
              <strong v-else>—</strong>
              <small>{{ detailBill ? FEE_TYPE_LABEL[detailBill.feeType] || detailBill.feeType : '关联账单金额' }}</small>
            </article>
            <article class="collection-summary-card">
              <span>账单到期日</span>
              <strong v-if="detailBillLoading">加载中…</strong>
              <strong v-else>{{ detailBill?.dueDate || '—' }}</strong>
              <small>{{ detailBillError ? '账单详情暂不可用' : '来自关联账单详情' }}</small>
            </article>
            <article class="collection-summary-card">
              <span>最近缴费承诺</span>
              <strong>{{ latestPromise?.promisedDate || '暂无承诺' }}</strong>
              <small v-if="latestPromise">{{ PROMISE_STATUS_TEXT[latestPromise.status] || latestPromise.status }}<span v-if="latestPromise.amount"> · ¥ {{ latestPromise.amount }}</span></small>
              <small v-else>以当前任务真实记录为准</small>
            </article>
            <article class="collection-summary-card">
              <span>下次处理时间</span>
              <strong>{{ detail.nextActionAt || '未安排' }}</strong>
              <small>创建于 {{ detail.createdAt }}</small>
            </article>
          </div>
        </section>

        <el-tabs v-model="activeDetailTab" class="collection-detail-tabs">
          <el-tab-pane label="任务概览" name="overview">
            <section class="collection-detail-section">
              <div class="support-heading"><div><h3>任务与关联信息</h3><p>数据来自催缴任务和关联账单接口</p></div></div>
              <dl class="collection-detail-kv">
                <div><dt>任务编号</dt><dd>{{ detail.id }}</dd></div>
                <div><dt>任务状态</dt><dd><el-tag size="small" :type="STATUS_TAG[detail.status]">{{ STATUS_TEXT[detail.status] || detail.status }}</el-tag></dd></div>
                <div><dt>任务来源</dt><dd>{{ SOURCE_TEXT[detail.source || ''] || '未提供' }}</dd></div>
                <div><dt>业主</dt><dd>{{ detail.ownerName || '未提供' }}</dd></div>
                <div><dt>房屋</dt><dd>{{ detail.unitName || '未提供' }}</dd></div>
                <div><dt>关联账单</dt><dd>{{ detail.billNo || detail.billId }}</dd></div>
                <div><dt>账单费用类型</dt><dd>{{ detailBill ? FEE_TYPE_LABEL[detailBill.feeType] || detailBill.feeType : '未提供' }}</dd></div>
                <div><dt>账单应缴</dt><dd>{{ detailBill ? `¥ ${detailBill.amount}` : '未提供' }}</dd></div>
                <div><dt>账单已缴</dt><dd>{{ detailBill ? `¥ ${detailBill.paidAmount}` : '未提供' }}</dd></div>
                <div><dt>账单未缴</dt><dd>{{ detailBill ? `¥ ${detailBill.unpaidAmount}` : '未提供' }}</dd></div>
                <div><dt>账单到期日</dt><dd>{{ detailBill?.dueDate || '未提供' }}</dd></div>
                <div><dt>最近处理时间</dt><dd>{{ detail.nextActionAt || '未安排' }}</dd></div>
                <div><dt>任务创建时间</dt><dd>{{ detail.createdAt }}</dd></div>
                <div v-if="detail.pausedReason" class="collection-detail-kv-full"><dt>暂停原因</dt><dd>{{ detail.pausedReason }}</dd></div>
                <div v-if="detail.workOrderNo"><dt>关联工单</dt><dd>{{ detail.workOrderNo }} · {{ detail.workOrderStatus || '状态未提供' }}</dd></div>
              </dl>
              <el-alert v-if="detailBillError" class="collection-detail-note" type="warning" :closable="false" title="关联账单详情暂不可用" description="催缴任务信息仍可查看；请稍后重试或从账单列表核对金额与到期日。" />
            </section>
            <section v-if="detail.communicationSummary" class="collection-detail-section collection-detail-secondary" aria-label="人工沟通概要">
              <div class="support-heading"><div><h3>沟通概要</h3><p>摘要级：只含计数/时间/方向，不含消息正文</p></div></div>
              <dl class="collection-detail-kv">
                <div><dt>催缴通知会话消息</dt><dd>{{ detail.communicationSummary.notificationMessageCount }} 条</dd></div>
                <div><dt>通知会话最近沟通</dt><dd>{{ detail.communicationSummary.notificationLastMessageAt ? `${detail.communicationSummary.notificationLastMessageAt.replace('T', ' ').slice(0, 19)}（${DIRECTION_TEXT[detail.communicationSummary.notificationLastDirection || ''] || detail.communicationSummary.notificationLastDirection || '未知'}）` : '暂无沟通记录' }}</dd></div>
                <div><dt>近期同期沟通（窗口内）</dt><dd>{{ detail.communicationSummary.recentMessageCount }} 条</dd></div>
                <div><dt>同期最近沟通</dt><dd>{{ detail.communicationSummary.recentLastMessageAt ? detail.communicationSummary.recentLastMessageAt.replace('T', ' ').slice(0, 19) : '暂无' }}</dd></div>
                <div class="collection-detail-kv-full"><dt>同期口径</dt><dd>按业主/房屋聚合的普通会话消息，非任务专属，不与欠费任务绑定</dd></div>
              </dl>
            </section>
            <section class="collection-detail-section collection-detail-secondary">
              <div class="support-heading"><div><h3>服务争议摘要</h3><p>只展示关联任务中已记录的争议</p></div><span>{{ detail.disputes?.length || 0 }} 条</span></div>
              <el-empty v-if="!detail.disputes?.length" description="当前任务没有关联服务争议" :image-size="52" />
              <div v-for="dispute in detail.disputes" :key="dispute.id" class="collection-dispute-row">
                <div><strong>{{ DISPUTE_STATUS_TEXT[dispute.status] || dispute.status }}</strong><p>{{ dispute.reason }}</p><small>{{ dispute.relatedWorkOrderId ? `关联工单 ${dispute.relatedWorkOrderId}` : '未关联工单' }} · {{ dispute.createdAt }}</small></div>
                <el-tag size="small" :type="dispute.status === 'CLOSED' ? 'success' : 'warning'">{{ dispute.status === 'CLOSED' ? '已关闭' : '需关注' }}</el-tag>
              </div>
            </section>
          </el-tab-pane>

          <el-tab-pane label="提醒记录" name="reminders">
            <section class="collection-detail-section">
              <div class="support-heading"><div><h3>提醒发送记录</h3><p>展示服务端记录的发送状态；送达不可获取，无可靠回执</p></div><span v-if="reminderQuery.data.value">{{ reminderQuery.data.value.total }} 条</span></div>
              <div class="toolbar">
                <el-select v-model="reminderQuery.filters.value.status" clearable placeholder="全部提醒状态">
                  <el-option v-for="(label, key) in REMINDER_STATUS_TEXT" :key="key" :label="label" :value="key" />
                </el-select>
                <el-date-picker v-model="reminderQuery.filters.value.createdFrom" value-format="YYYY-MM-DD" clearable placeholder="创建起始日" />
                <el-date-picker v-model="reminderQuery.filters.value.createdTo" value-format="YYYY-MM-DD" clearable placeholder="创建结束日" />
                <el-button type="primary" @click="reminderQuery.query">查询</el-button>
                <el-button @click="reminderQuery.reset">重置</el-button>
              </div>
              <div v-if="reminderQuery.data.value && reminderQuery.state.value !== 'error'" class="arrears-stage-grid">
                <span>记录为已发送 <strong>{{ reminderQuery.data.value.sentCount }}</strong></span>
                <span>发送失败 <strong>{{ reminderQuery.data.value.failedCount }}</strong></span>
                <span>待重试 <strong>{{ reminderQuery.data.value.retryCount }}</strong></span>
                <span>按当前匹配集统计</span>
              </div>
              <el-alert v-if="reminderQuery.state.value === 'error'" class="collection-detail-note" type="error" :closable="false" :title="reminderQuery.error.value">
                <el-button link @click="reminderQuery.load(detail.id)">重试</el-button>
              </el-alert>
              <el-table v-if="reminderQuery.state.value === 'loading' || reminderQuery.state.value === 'success'" v-loading="reminderQuery.state.value === 'loading'" :data="reminderQuery.data.value?.items || []" border>
                <el-table-column label="催缴阶段" width="145"><template #default="{ row }">DAY_{{ row.scheduledDay }}<small class="table-secondary">逾期第 {{ row.scheduledDay }} 天</small></template></el-table-column>
                <el-table-column label="状态" width="140"><template #default="{ row }"><el-tag size="small" :type="row.status === 'SENT' ? 'success' : row.status === 'FAILED' ? 'danger' : row.status === 'DRAFT_LETTER' ? 'warning' : 'info'">{{ reminderStatusText(row.status) }}</el-tag></template></el-table-column>
                <el-table-column label="送达状态" width="120"><template #default="{ row }">{{ row.deliveryStatus === 'UNAVAILABLE' ? '不可获取' : '未知' }}</template></el-table-column>
                <el-table-column prop="channel" label="渠道" width="130"><template #default="{ row }">{{ row.channel || '—' }}</template></el-table-column>
                <el-table-column prop="createdAt" label="创建时间" min-width="180"><template #default="{ row }">{{ row.createdAt || '—' }}</template></el-table-column>
                <el-table-column label="发送时间" min-width="180"><template #default="{ row }">{{ row.sentAt || '—' }}</template></el-table-column>
                <el-table-column label="模板" min-width="180"><template #default="{ row }">{{ row.templateId || '—' }}</template></el-table-column>
                <el-table-column label="记录说明" min-width="220"><template #default="{ row }">{{ row.skipReason || row.content || '—' }}</template></el-table-column>
                <el-table-column label="操作" width="100"><template #default="{ row }"><el-button v-if="canSkipCollectionReminder(auth.user?.roles || [], detail.status, row.status)" link type="danger" :loading="pendingAction === `skip:${row.id}`" :disabled="pendingAction !== null" @click="skipCollectionReminder(row as ReminderRecord)">跳过</el-button><span v-else>—</span></template></el-table-column>
              </el-table>
              <el-empty v-if="reminderQuery.state.value === 'empty'" description="当前筛选没有提醒记录" :image-size="64" />
              <el-pagination v-if="reminderQuery.data.value && reminderQuery.data.value.total > 0" :current-page="reminderQuery.page.value" :page-size="reminderQuery.filters.value.limit" :total="reminderQuery.data.value.total" layout="total,prev,pager,next" @current-change="reminderQuery.changePage" />
              <el-alert class="collection-detail-note" type="info" :closable="false" title="计数来自当前系统状态" description="历史提醒没有关联消息记录，无法独立核实消息是否创建；送达/已读状态不可获取，无可靠回执。" />
            </section>
          </el-tab-pane>

          <el-tab-pane label="缴费承诺" name="promises">
            <section class="collection-detail-section">
              <div class="support-heading"><div><h3>缴费承诺记录</h3><p>展示已登记的承诺日期、金额与履约状态</p></div><span>{{ detail.promises?.length || 0 }} 条</span></div>
              <el-empty v-if="!detail.promises?.length" description="暂无缴费承诺" :image-size="64" />
              <el-table v-else :data="detail.promises" border>
                <el-table-column prop="billNo" label="账单编号" min-width="155"><template #default="{ row }">{{ row.billNo || detail.billNo || '—' }}</template></el-table-column>
                <el-table-column prop="promisedDate" label="承诺日期" width="150" />
                <el-table-column label="承诺金额" width="140"><template #default="{ row }">{{ row.amount ? `¥ ${row.amount}` : '未提供' }}</template></el-table-column>
                <el-table-column label="状态" width="140"><template #default="{ row }"><el-tag size="small" :type="row.status === 'FULFILLED' ? 'success' : row.status === 'BROKEN' ? 'danger' : 'warning'">{{ PROMISE_STATUS_TEXT[row.status] || row.status }}</el-tag></template></el-table-column>
                <el-table-column prop="createdAt" label="登记时间" min-width="180" />
              </el-table>
            </section>
          </el-tab-pane>

          <el-tab-pane label="服务争议" name="disputes">
            <section class="collection-detail-section">
              <div class="support-heading"><div><h3>关联服务争议</h3><p>关联争议可能影响催缴进度，状态由业务记录决定</p></div><span>{{ detail.disputes?.length || 0 }} 条</span></div>
              <el-empty v-if="!detail.disputes?.length" description="当前任务没有关联服务争议" :image-size="64" />
              <el-table v-else :data="detail.disputes" border>
                <el-table-column label="状态" width="170"><template #default="{ row }"><el-tag size="small" :type="row.status === 'CLOSED' ? 'success' : 'warning'">{{ DISPUTE_STATUS_TEXT[row.status] || row.status }}</el-tag></template></el-table-column>
                <el-table-column prop="reason" label="争议原因" min-width="240" />
                <el-table-column label="关联工单" min-width="160"><template #default="{ row }">{{ row.relatedWorkOrderId || '—' }}</template></el-table-column>
                <el-table-column label="恢复建议" min-width="200"><template #default="{ row }">{{ row.recoverySuggestion || '—' }}</template></el-table-column>
                <el-table-column prop="createdAt" label="登记时间" min-width="180" />
                <el-table-column label="操作" width="130"><template #default="{ row }"><el-button v-if="canRequestCollectionRecovery(auth.user?.roles || [], detail.status, row.status)" link type="primary" :loading="pendingAction === `recover:${row.id}`" :disabled="pendingAction !== null" @click="requestRecovery(row as ServiceDisputeResponse)">申请恢复</el-button><span v-else>—</span></template></el-table-column>
              </el-table>
            </section>
          </el-tab-pane>

          <el-tab-pane label="处理时间线" name="timeline">
            <section class="collection-detail-section">
              <div class="support-heading"><div><h3>催缴任务时间线</h3><p>当前任务详情不含完整操作事件序列</p></div></div>
              <el-empty description="操作时间线接口待接入；提醒、承诺与争议分别查看各自记录。" :image-size="72" />
            </section>
          </el-tab-pane>
        </el-tabs>
      </template>
    </el-drawer>

    <CollectionTaskCreateDialog
      v-model="createVisible"
      :bill="createBill"
      :units="units"
      @created="onTaskCreated"
      @conflict="onCreateConflict"
    />

    <el-dialog v-model="strategyDialog" title="催缴策略" width="640px" aria-label="催缴策略配置">
      <div v-loading="strategyLoading" class="strategy-body">
        <p class="strategy-source">
          来源：{{ strategy?.source === 'CUSTOM' ? '自定义' : '系统默认' }}
          <span v-if="strategy">（版本 {{ strategy.version }}）</span>
        </p>
        <p class="strategy-note">停用节点即刻不再自动触达，也不出现在人工批量中；已发送提醒与任务历史不受影响。</p>
        <div v-for="(label, stage) in STRATEGY_STAGE_TEXT" :key="stage" class="strategy-row">
          <div>
            <strong>{{ label }}</strong>
            <small>渠道：OWNER_WEB 站内消息</small>
          </div>
          <el-switch
            v-model="strategyForm[stage as '1' | '7' | '15' | '30']"
            :disabled="!canEditStrategy || strategySaving || strategyLoading"
            :aria-label="`节点 ${stage} 启用开关`"
          />
        </div>
      </div>
      <template #footer>
        <el-button :disabled="strategySaving" @click="strategyDialog=false">关闭</el-button>
        <el-button
          v-if="canEditStrategy"
          type="primary"
          :loading="strategySaving"
          :disabled="strategySaving || strategyLoading || !strategy"
          @click="saveStrategy"
        >保存</el-button>
      </template>
    </el-dialog>
  </section>
</template>

<style scoped>
.collection-page {
  display: grid;
  gap: var(--spacing-5);
}
header h1 {
  margin: var(--spacing-1) 0;
  color: var(--color-text-primary);
  font-size: var(--font-size-h1);
  line-height: var(--line-height-h1);
}
header p:last-child {
  margin: var(--spacing-2) 0 0;
  color: var(--color-text-secondary);
  font-size: var(--font-size-body);
}
.page-path { margin: 0; color: var(--color-text-secondary); font-size: var(--font-size-secondary); }
.strategy-body { display: grid; gap: var(--spacing-3); }
.strategy-source { margin: 0; color: var(--color-text-secondary); font-size: var(--font-size-secondary); }
.strategy-note { margin: 0; padding: var(--spacing-2) var(--spacing-3); border-radius: var(--radius-sm); background: var(--color-surface); color: var(--color-text-secondary); font-size: var(--font-size-secondary); }
.strategy-row { display: flex; align-items: center; justify-content: space-between; gap: var(--spacing-3); padding: var(--spacing-2) 0; border-bottom: 1px solid var(--color-border); }
.strategy-row strong { display: block; }
.strategy-row small { color: var(--color-text-secondary); font-size: var(--font-size-secondary); }
.collection-panel { min-width: 0; padding: var(--spacing-5); border: 1px solid var(--color-border); border-radius: var(--radius-md); background: var(--color-surface); }
.collection-support-grid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: var(--spacing-4); }
.collection-support-panel { min-width: 0; padding: var(--spacing-4); border: 1px solid var(--color-border); border-radius: var(--radius-md); background: var(--color-surface); }
.support-heading { display: flex; align-items: center; justify-content: space-between; gap: var(--spacing-2); margin-bottom: var(--spacing-3); }
.support-heading h2 { margin: 0; font-size: var(--font-size-h3); }
.support-heading span { color: var(--color-text-secondary); font-size: var(--font-size-secondary); }
.arrears-preview-row, .stage-preview-row, .collection-status-row { display: flex; align-items: center; justify-content: space-between; gap: var(--spacing-2); min-height: 38px; padding: var(--spacing-2) 0; border-bottom: 1px solid var(--color-border); }
.arrears-preview-row span { display: grid; min-width: 0; gap: var(--spacing-1); }
.arrears-preview-row small { overflow: hidden; color: var(--color-text-secondary); font-size: var(--font-size-secondary); text-overflow: ellipsis; white-space: nowrap; }
.arrears-preview-row b { flex: 0 0 auto; color: var(--color-danger-text); }
.stage-preview-row:last-child { border-bottom: 0; }
.panel-heading { display: flex; align-items: center; justify-content: space-between; gap: var(--spacing-3); margin-bottom: var(--spacing-4); }
.panel-heading h2 { margin: 0; font-size: var(--font-size-h3); }
.panel-heading span { color: var(--color-text-secondary); font-size: var(--font-size-secondary); }
.panel-heading-actions { display: flex; align-items: center; gap: var(--spacing-3); }
.collection-panel :deep(.el-table th.el-table__cell) { background: var(--color-surface-soft); }
.collection-panel :deep(.el-pagination) { justify-content: flex-end; margin-top: var(--spacing-4); }
.collection-detail-hero { padding: var(--spacing-5); margin: calc(-1 * var(--spacing-4)) calc(-1 * var(--spacing-4)) var(--spacing-4); border-bottom: 1px solid var(--color-border); background: linear-gradient(135deg, var(--color-surface) 0%, var(--color-surface-soft) 100%); }
.collection-detail-hero-head { display: flex; align-items: flex-start; justify-content: space-between; gap: var(--spacing-4); }
.collection-detail-identity { min-width: 0; }
.detail-code { display: inline-flex; padding: 4px 8px; border: 1px solid var(--color-border); border-radius: var(--radius-sm); background: var(--color-surface); color: var(--color-brand-700); font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace; font-size: var(--font-size-secondary); }
.collection-detail-identity h2 { margin: var(--spacing-2) 0 0; color: var(--color-text-primary); font-size: var(--font-size-h2); }
.collection-detail-identity p { margin: var(--spacing-1) 0 0; color: var(--color-text-secondary); font-size: var(--font-size-secondary); }
.detail-badges { display: flex; flex-wrap: wrap; gap: var(--spacing-2); margin-top: var(--spacing-3); }
.collection-detail-summary-grid { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); gap: var(--spacing-3); margin-top: var(--spacing-4); }
.collection-summary-card { display: grid; min-width: 0; gap: var(--spacing-1); padding: var(--spacing-3); border: 1px solid var(--color-border); border-radius: var(--radius-sm); background: var(--color-surface-soft); }
.collection-summary-card span, .collection-summary-card small { color: var(--color-text-secondary); font-size: var(--font-size-secondary); }
.collection-summary-card strong { overflow-wrap: anywhere; color: var(--color-text-primary); font-size: var(--font-size-body); }
.collection-detail-tabs { padding: 0 var(--spacing-4) var(--spacing-4); }
.collection-detail-tabs :deep(.el-tabs__header) { position: sticky; top: 0; z-index: 2; margin-bottom: var(--spacing-4); background: var(--color-surface); }
.collection-detail-section { min-width: 0; padding: var(--spacing-5); border: 1px solid var(--color-border); border-radius: var(--radius-md); background: var(--color-surface); }
.collection-detail-secondary { margin-top: var(--spacing-4); }
.collection-detail-kv { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); margin: 0; border-top: 1px solid var(--color-border); border-left: 1px solid var(--color-border); }
.collection-detail-kv > div { min-width: 0; padding: var(--spacing-3); border-right: 1px solid var(--color-border); border-bottom: 1px solid var(--color-border); }
.collection-detail-kv dt { color: var(--color-text-secondary); font-size: var(--font-size-secondary); }
.collection-detail-kv dd { margin: var(--spacing-1) 0 0; overflow-wrap: anywhere; color: var(--color-text-primary); }
.collection-detail-kv-full { grid-column: 1 / -1; }
.collection-detail-note { margin-top: var(--spacing-4); }
.collection-dispute-row { display: flex; align-items: flex-start; justify-content: space-between; gap: var(--spacing-4); padding: var(--spacing-3) 0; border-bottom: 1px solid var(--color-border); }
.collection-dispute-row:last-child { border-bottom: 0; }
.collection-dispute-row strong { color: var(--color-text-primary); }
.collection-dispute-row p { margin: var(--spacing-1) 0; color: var(--color-text-regular); }
.collection-dispute-row small, .table-secondary { display: block; margin-top: var(--spacing-1); color: var(--color-text-secondary); font-size: var(--font-size-secondary); }
.toolbar {
  display: flex;
  align-items: center;
  gap: var(--spacing-2);
  flex-wrap: wrap;
  margin-bottom: var(--spacing-4);
}
.toolbar :deep(.el-select) { width: calc(var(--spacing-12) * 4); flex: 0 0 auto; }
.arrears-stage-grid {
  display: flex;
  flex-wrap: wrap;
  gap: var(--spacing-2);
  margin-bottom: var(--spacing-4);
}
.arrears-stage-grid span {
  padding: var(--spacing-2) var(--spacing-3);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-sm);
  background: var(--color-surface-soft);
}
.arrears-stage-grid strong { color: var(--color-text-primary); }
h3 {
  margin-top: var(--spacing-6);
  margin-bottom: var(--spacing-2);
  color: var(--color-text-primary);
  font-size: var(--font-size-h3);
  line-height: var(--line-height-h3);
}
@media (max-width: 1050px) { .collection-support-grid { grid-template-columns: repeat(2, minmax(0, 1fr)); } }
@media (max-width: 600px) { .collection-support-grid { grid-template-columns: 1fr; } }
@media (max-width: 720px) { .collection-detail-summary-grid { grid-template-columns: repeat(2, minmax(0, 1fr)); } .collection-detail-kv { grid-template-columns: 1fr; } .collection-detail-kv-full { grid-column: auto; } }
.export-stage-select { width: 130px; }
</style>
