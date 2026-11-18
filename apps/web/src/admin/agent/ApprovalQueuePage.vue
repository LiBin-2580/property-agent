<script setup lang="ts">
import { computed, h, nextTick, onBeforeUnmount, onMounted, ref, watch, type VNode } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  approveApprovalRequest, getApprovalActivity, getApprovalRequest, internalMe, listApprovalRequests,
  listInternalAccounts, rejectApprovalRequest, returnApprovalRequest, withdrawApprovalRequest,
  type ApprovalActivityEvent, type ApprovalRequestPage, type ApprovalRequestResponse,
  type InternalAccountResponse, type RiskLevel,
} from '@property-agent/api-client'
import { useAuthStore } from '@/stores/auth'
import { errorMessage, hasProblemCode, isStateOrVersionConflict, isUserCancellation, problemStatus, requireApiData, type ApiDataResult } from '@/shared/api/errors'
import { staffSessionScope } from '@/shared/api/sessionScope'
import { canApproveApproval, canWithdrawApproval } from './approvalPermissions'
import AgentRuleReference from './AgentRuleReference.vue'
import PrototypeStatGrid from '@/admin/components/PrototypeStatGrid.vue'

const auth = useAuthStore()
const pageScope = auth.user ? staffSessionScope(auth.user) : null
const items = ref<ApprovalRequestResponse[]>([])
const selected = ref<ApprovalRequestResponse | null>(null)
const repairers = ref<InternalAccountResponse[]>([])
const repairerId = ref<string | null>(null)
const tab = ref<'pending' | 'all' | 'mine'>('pending')
const page = ref(1), total = ref(0), loading = ref(false), dialog = ref(false)
type ApprovalAction = 'approve' | 'reject' | 'return' | 'withdraw'
const pendingAction = ref<ApprovalAction | null>(null)
const statsLoaded = ref(false)
const riskCounts = ref<ApprovalRequestPage['riskCounts'] | null>(null)
const draft = ref({ createdFrom: '', createdTo: '', riskLevel: '' as RiskLevel | '' | null })
const filters = ref<typeof draft.value>({ ...draft.value })
const filterError = ref('')
const listError = ref('')
const listRetryable = ref(false)
const sessionError = ref('')
const checkingSession = ref(true)
const approvalPromptHost = ref<InstanceType<typeof window.HTMLElement> | null>(null)
const approvalPromptVisible = computed(() => !checkingSession.value && !sessionError.value)
const detailLoading = ref(false)
const detailOutdated = ref(false)
const detailAccessError = ref('')
const activityLoading = ref(false)
const activityError = ref(false)
const activity = ref<ApprovalActivityEvent[]>([])
let listRequest = 0
let detailRequest = 0
let windowFocused = false
let foreground = false
let foregroundCheck: InstanceType<typeof window.AbortController> | undefined
let initialReadStarted = false
let approvalPromptOpen = false
let cancelApprovalPrompt: (() => void) | undefined
let active = true

const limit = 10
const approvalRules = [
  { label: '审批权限', description: '财务领域须由具备财务角色的员工审批，非财务领域须由具备经理角色的员工审批。' },
  { label: '待审批操作', description: '授权审批人可批准、拒绝或退回，发起人可以撤回本人提交且仍待审批的申请。操作时校验当前版本。' },
  { label: '有效期', description: '提交 24 小时后仍待审批的申请过期。目标状态或版本变化导致前置条件不满足时，原申请失效。' },
  { label: '退回后处理', description: '退回的申请保留原记录。需继续处理时，按原业务流程重新发起申请。' },
  { label: '结果核对', description: '审批结论见审批详情。实际执行结果以相关业务记录和审计事件为准。' },
]
const summaryStats = computed(() => [
  { label: '审批事项', value: statsLoaded.value ? total.value : '—', note: '当前筛选结果', tone: 'brand' as const, icon: 'document' as const },
  { label: 'L2 人工审批', value: riskCounts.value?.L2 ?? '—', note: '审批队列仅含 L2', tone: 'warning' as const, icon: 'clock' as const },
])
const terminal = (status?: string) => ['APPROVED', 'REJECTED', 'RETURNED', 'WITHDRAWN', 'EXPIRED', 'INVALIDATED'].includes(status || '')
const statusText = (status?: string) => ({ PENDING: '待审批', APPROVED: '已批准', REJECTED: '已拒绝', RETURNED: '已退回', WITHDRAWN: '已撤回', EXPIRED: '已过期', INVALIDATED: '已失效' })[status || ''] || status || '-'
const handleRowClick = (row: unknown) => {
  if (row && !pendingAction.value) void open((row as ApprovalRequestResponse).id)
}
const riskText = (risk?: string) => ({ L1: 'L1 自动执行', L2: 'L2 人工审批', L3: 'L3 人工处理' })[risk || ''] || risk || '-'
const shanghaiTime = new Intl.DateTimeFormat('zh-CN', {
  dateStyle: 'short', timeStyle: 'medium', timeZone: 'Asia/Shanghai',
})

function closeDetail() {
  detailRequest++
  dialog.value = false
  detailLoading.value = false
  detailOutdated.value = false
  detailAccessError.value = ''
  activityLoading.value = false
  activityError.value = false
  activity.value = []
}

function dismissApprovalPrompt() {
  if (!approvalPromptOpen) return
  if (cancelApprovalPrompt) cancelApprovalPrompt()
  else void nextTick(() => cancelApprovalPrompt?.())
}

function cancelForegroundCheck() {
  foregroundCheck?.abort()
  foregroundCheck = undefined
}

function invalidateApprovalSession(message: string) {
  sessionError.value = message
  cancelForegroundCheck()
  checkingSession.value = false
  dismissApprovalPrompt()
  closeDetail()
  selected.value = null
  repairerId.value = null
  repairers.value = []
  listRequest++
  loading.value = false
  items.value = []
  total.value = 0
  statsLoaded.value = false
  riskCounts.value = null
}

function canReadPage() {
  return active && !sessionError.value && pageScope !== null
}

function handleSessionError(error: unknown): boolean {
  const status = problemStatus(error)
  if (status === 401) {
    invalidateApprovalSession('登录已过期，请重新登录')
    return true
  }
  if (status === 403 && hasProblemCode(error, ['APPROVAL_SESSION_CHANGED'])) {
    invalidateApprovalSession('会话已变更，请重新加载页面')
    return true
  }
  return false
}

function handleDetailAccessError(error: unknown, requestId: string): boolean {
  const status = problemStatus(error)
  if (status !== 403 && status !== 404) return false

  closeDetail()
  selected.value = null
  repairerId.value = null
  if (items.value.some((item) => item.id === requestId)) {
    listRequest++
    loading.value = false
    items.value = items.value.filter((item) => item.id !== requestId)
    total.value = Math.max(0, total.value - 1)
  }
  statsLoaded.value = false
  riskCounts.value = null
  detailAccessError.value = status === 403 ? '当前账号无权查看此审批事项' : '审批事项不存在或已不可查看'
  return true
}

function changeScope() {
  closeDetail()
  selected.value = null
  page.value = 1
  void load()
}

function changePage() {
  if (!pendingAction.value) {
    closeDetail()
    selected.value = null
  }
  void load()
}

function applyFilters() {
  if (pendingAction.value) return
  const { createdFrom, createdTo } = draft.value
  if (createdFrom && createdTo && createdFrom > createdTo) {
    filterError.value = '结束日期不能早于起始日期'
    return
  }
  filterError.value = ''
  filters.value = { ...draft.value }
  changeScope()
}

function resetFilters() {
  draft.value = { createdFrom: '', createdTo: '', riskLevel: '' }
  applyFilters()
}

async function load(): Promise<boolean> {
  if (!canReadPage()) return false
  const request = ++listRequest
  loading.value = true
  statsLoaded.value = false
  riskCounts.value = null
  listError.value = ''
  listRetryable.value = false
  try {
    const data = await readForPage((options) => listApprovalRequests({
      ...options,
      query: {
        scope: tab.value,
        offset: (page.value - 1) * limit,
        limit,
        createdFrom: filters.value.createdFrom || undefined,
        createdTo: filters.value.createdTo || undefined,
        riskLevel: filters.value.riskLevel || undefined,
      },
    }), '审批列表响应缺失', () => request === listRequest)
    if (request !== listRequest || !data) return false
    items.value = data.items
    total.value = data.total
    riskCounts.value = data.riskCounts ?? null
    statsLoaded.value = true
    if (!pendingAction.value && selected.value && !items.value.some((item) => item.id === selected.value?.id)) {
      selected.value = null
      closeDetail()
    }
    if (!pendingAction.value && !selected.value && !detailLoading.value && !detailAccessError.value && items.value[0]) {
      void open(items.value[0].id)
    }
    return true
  } catch (error) {
    if (request !== listRequest) return false
    const status = problemStatus(error)
    items.value = []
    total.value = 0
    selected.value = null
    closeDetail()
    let fallback = '审批列表暂不可用'
    if (status === 400 || status === 422) fallback = '审批筛选条件无效，请检查日期和风险等级'
    if (status === 403) fallback = '当前账号无权查看审批列表'
    listError.value = errorMessage(error, fallback)
    listRetryable.value = status === undefined || status === 408 || status === 429 || status >= 500
    return status !== 403 && status !== 404
  } finally {
    if (request === listRequest) loading.value = false
  }
}

async function refreshApproval(requestId: string) {
  if (!active) return
  const canRefreshDetail = await load()
  if (active && canRefreshDetail && !detailAccessError.value) await open(requestId)
}

async function loadActivity(requestId: string, request: number) {
  activityLoading.value = true
  activityError.value = false
  try {
    const isCurrent = () => request === detailRequest && selected.value?.id === requestId
    if (!detailOutdated.value) {
      const data = await readForPage(
        (options) => getApprovalActivity({ ...options, path: { requestId } }), '审批动态响应缺失', isCurrent,
      )
      if (!isCurrent() || !data) return
      activity.value = data.items
    }
    const decision = activity.value.find((event) => event.type !== 'CREATED')
    detailOutdated.value = !!decision && selected.value?.status !== decision.type
    if (detailOutdated.value) {
      const freshDetail = await readForPage(
        (options) => getApprovalRequest({ ...options, path: { requestId } }), '审批详情响应缺失', isCurrent,
      )
      if (!isCurrent() || !freshDetail) return
      if (freshDetail.status !== decision?.type) {
        throw new Error('审批详情与动态状态不一致')
      }
      selected.value = freshDetail
      detailOutdated.value = false
    }
  } catch (error) {
    if (request !== detailRequest || handleDetailAccessError(error, requestId)) return
    activityError.value = true
  } finally {
    if (request === detailRequest) activityLoading.value = false
  }
}

async function open(requestId: string) {
  if (!canReadPage()) return
  const request = ++detailRequest
  repairerId.value = null
  selected.value = null
  dialog.value = true
  detailLoading.value = true
  detailOutdated.value = false
  detailAccessError.value = ''
  activity.value = []
  activityError.value = false
  activityLoading.value = false
  try {
    const data = await readForPage(
      (options) => getApprovalRequest({ ...options, path: { requestId } }), '审批详情响应缺失', () => request === detailRequest,
    )
    if (request !== detailRequest || !data) return
    selected.value = data
    void loadActivity(requestId, request)
  } catch (error) {
    if (request !== detailRequest || handleDetailAccessError(error, requestId)) return
    closeDetail()
    ElMessage.error(errorMessage(error, '加载审批详情失败'))
  } finally {
    if (request === detailRequest) detailLoading.value = false
  }
}

async function confirmApprovalSession(
  expectedScope: string,
  isCurrent: () => boolean,
  validation = new window.AbortController(),
) {
  if (!isCurrent()) return false
  const timeout = window.setTimeout(() => validation.abort(), 15_000)
  try {
    const result = await internalMe({ cache: 'no-store', signal: validation.signal, throwOnError: false })
    if (!isCurrent()) return false
    if (result.response?.status !== 403
      && staffSessionScope(requireApiData(result, '当前会话响应为空')) === expectedScope) return true

    invalidateApprovalSession('会话已变更，请重新加载页面')
    return false
  } catch (error) {
    if (isCurrent() && !handleSessionError(error)) {
      invalidateApprovalSession('无法确认当前会话，请重新加载页面')
    }
    return false
  } finally {
    window.clearTimeout(timeout)
  }
}

interface ApprovalReadOptions {
  headers: { 'X-Expected-Approval-Scope': string }
  cache: 'no-store'
  throwOnError: false
}

async function readForPage<T>(
  read: (options: ApprovalReadOptions) => Promise<ApiDataResult<T>>,
  missing: string,
  requestIsCurrent = () => true,
): Promise<T | undefined> {
  const isCurrent = () => canReadPage() && requestIsCurrent()
  if (!pageScope || !isCurrent()) return

  let data: T
  try {
    const result = await read({ headers: { 'X-Expected-Approval-Scope': pageScope }, cache: 'no-store', throwOnError: false })
    if (!isCurrent()) return
    data = requireApiData(result, missing)
  } catch (error) {
    if (!isCurrent() || handleSessionError(error)) return
    if (!await confirmApprovalSession(pageScope, isCurrent) || !isCurrent()) return
    throw error
  }

  if (await confirmApprovalSession(pageScope, isCurrent) && isCurrent()) return data
}

async function decide(kind: ApprovalAction) {
  const item = selected.value
  const actor = auth.user
  if (!pageScope || !item || !actor || pendingAction.value || !canReadPage()) return

  const request = detailRequest
  const requestId = item.id
  const version = item.version || '0'
  const override = repairerId.value
  const expectedScope = pageScope
  const canSubmit = () => {
    const current = selected.value
    const currentActor = auth.user
    return canReadPage() && foreground && approvalPromptVisible.value && document.visibilityState === 'visible'
      && request === detailRequest && !detailOutdated.value
      && current?.id === requestId && (current.version || '0') === version
      && !!currentActor && staffSessionScope(currentActor) === expectedScope
      && (kind === 'withdraw'
        ? canWithdrawApproval(currentActor.roles, current, currentActor.accountId)
        : canApproveApproval(currentActor.roles, current))
  }
  if (!canSubmit()) return

  pendingAction.value = kind
  try {
    let comment = ''
    if (kind !== 'withdraw') {
      const host = approvalPromptHost.value
      if (!host) return
      approvalPromptOpen = true
      try {
        comment = (await ElMessageBox.prompt(({ cancel }) => {
          cancelApprovalPrompt = cancel
          return h('label', {
            onVnodeMounted: ({ el }: VNode) => {
              const input = host.querySelector('input')
              if (el instanceof window.HTMLLabelElement && input) el.htmlFor = input.id
            },
          }, '请输入审批意见')
        }, '审批操作', {
          appendTo: host,
          inputValidator: (value) => !!value?.trim() || '意见不能为空',
          beforeClose(action, _instance, done) {
            const canInteract = active && foreground && approvalPromptVisible.value && document.visibilityState === 'visible'
            const cancelOnExit = action !== 'confirm' && (!active || !!sessionError.value)
            if (canInteract || cancelOnExit) done()
          },
        })).value
      } finally {
        approvalPromptOpen = false
        cancelApprovalPrompt = undefined
      }
    }
    if (!active) return
    if (!canSubmit()) {
      ElMessage.warning('审批状态或权限已变化，本次操作未提交')
      return
    }
    if (!await confirmApprovalSession(expectedScope, canReadPage)) return
    if (!canSubmit()) {
      ElMessage.warning('审批状态或权限已变化，本次操作未提交')
      return
    }

    const options = {
      path: { requestId },
      headers: { 'If-Match': version, 'X-Expected-Approval-Scope': expectedScope },
      throwOnError: false as const,
    }
    if (kind === 'withdraw') {
      requireApiData(await withdrawApprovalRequest(options), '撤回操作响应为空')
    } else {
      const base = { ...options, body: { comment, repairerId: override } }
      if (kind === 'approve') {
        requireApiData(await approveApprovalRequest({ ...base, headers: { ...base.headers, 'Idempotency-Key': `approval-${requestId}` } }), '批准操作响应为空')
      } else if (kind === 'reject') {
        requireApiData(await rejectApprovalRequest(base), '拒绝操作响应为空')
      } else {
        requireApiData(await returnApprovalRequest(base), '退回操作响应为空')
      }
    }
    await refreshApproval(requestId)
  } catch (e) {
    if (!canReadPage() || isUserCancellation(e) || handleSessionError(e)) return
    const status = problemStatus(e)
    if (status === 404 && request === detailRequest) {
      handleDetailAccessError(e, requestId)
      await confirmApprovalSession(expectedScope, canReadPage)
      return
    }
    // 普通失败可能发生在范围校验前。确认仍是同一会话后才保留旧详情。
    if (!await confirmApprovalSession(expectedScope, canReadPage)) return
    ElMessage.error(errorMessage(e, '审批操作失败'))
    if (isStateOrVersionConflict(e)) {
      await refreshApproval(requestId)
    }
  } finally {
    pendingAction.value = null
  }
}
async function loadRepairers() {
  if (!(auth.user?.roles || []).includes('ROLE-001')) {
    repairers.value = []
    return
  }
  try {
    const data = await readForPage((options) => listInternalAccounts({
      ...options, query: { role: 'ROLE-004', status: 'ACTIVE', offset: 0, limit: 100 },
    }), '维修人员响应为空')
    if (canReadPage() && data) repairers.value = data.items
  } catch (e) {
    if (active && !sessionError.value) ElMessage.error(errorMessage(e, '加载维修人员失败'))
  }
}
async function verifyForegroundSession() {
  if (!pageScope || !canReadPage()) return
  const validation = new window.AbortController()
  foregroundCheck = validation
  const isCurrent = () => foregroundCheck === validation && foreground && canReadPage()
  try {
    if (!await confirmApprovalSession(pageScope, isCurrent, validation) || !isCurrent()) return
    checkingSession.value = false
  } finally {
    if (foregroundCheck === validation) foregroundCheck = undefined
  }

  if (!initialReadStarted) {
    initialReadStarted = true
    await Promise.all([load(), loadRepairers()])
  }
}

function syncForeground() {
  const nextForeground = windowFocused && document.visibilityState === 'visible'
  if (foreground === nextForeground) return
  foreground = nextForeground
  if (!canReadPage()) return
  checkingSession.value = true
  if (foreground) void verifyForegroundSession()
  else cancelForegroundCheck()
}

function handleWindowFocus() {
  windowFocused = true
  syncForeground()
}

function handleWindowBlur() {
  windowFocused = false
  syncForeground()
}

watch(() => auth.user ? staffSessionScope(auth.user) : null, (scope) => {
  if (pageScope && scope !== pageScope && canReadPage()) {
    invalidateApprovalSession(scope ? '会话已变更，请重新加载页面' : '登录已过期，请重新登录')
  }
}, { flush: 'sync' })

watch(approvalPromptVisible, (visible) => {
  if (visible && approvalPromptOpen) {
    window.requestAnimationFrame(() => {
      if (active && foreground && approvalPromptVisible.value && approvalPromptOpen && document.visibilityState === 'visible') {
        approvalPromptHost.value?.querySelector('input')?.focus({ preventScroll: true })
      }
    })
  }
}, { flush: 'post' })

onMounted(() => {
  if (!pageScope) invalidateApprovalSession('登录已过期，请重新登录')
  windowFocused = document.hasFocus()
  window.addEventListener('focus', handleWindowFocus)
  window.addEventListener('blur', handleWindowBlur)
  document.addEventListener('visibilitychange', syncForeground)
  syncForeground()
})
onBeforeUnmount(() => {
  active = false
  dismissApprovalPrompt()
  listRequest++
  detailRequest++
  cancelForegroundCheck()
  window.removeEventListener('focus', handleWindowFocus)
  window.removeEventListener('blur', handleWindowBlur)
  document.removeEventListener('visibilitychange', syncForeground)
})
</script>
<template>
  <section class="approval-page">
    <header class="page-heading">
      <div>
        <p class="page-path">Agent 中心 / 审批队列</p>
        <h1>审批队列</h1>
        <p>集中处理 Agent 需要人工审批的关键操作，确保业务安全合规。</p>
      </div>
    </header>

    <PrototypeStatGrid v-if="!checkingSession" class="approval-summary" :items="summaryStats" />
    <AgentRuleReference
      title="L2 审批规则"
      :rules="approvalRules"
      source="规则依据：《产品需求文档》FR-AGT-003 至 FR-AGT-005，《领域模型》STATE-APR-001。"
    />

    <p v-if="checkingSession" role="status">正在核对当前会话…</p>
    <div v-else class="approval-workspace">
      <div class="approval-main">
        <section v-loading="loading" class="approval-list-panel" aria-label="审批列表">
          <div class="panel-heading">
            <h2>审批列表</h2>
            <span>当前范围 {{ statsLoaded ? total : '—' }} 项</span>
          </div>
          <el-tabs v-model="tab" @tab-change="changeScope">
            <el-tab-pane label="待审批" name="pending" :disabled="pendingAction !== null || !!sessionError" />
            <el-tab-pane label="全部" name="all" :disabled="pendingAction !== null || !!sessionError" />
            <el-tab-pane label="我的" name="mine" :disabled="pendingAction !== null || !!sessionError" />
          </el-tabs>
          <form class="approval-filters" aria-label="审批筛选" @submit.prevent="applyFilters">
            <label>
              <span>提交起日</span>
              <input v-model="draft.createdFrom" class="approval-date-input" type="date" />
            </label>
            <label>
              <span>提交止日</span>
              <input v-model="draft.createdTo" class="approval-date-input" type="date" />
            </label>
            <label>
              <span>风险等级（审批队列仅含 L2）</span>
              <el-select v-model="draft.riskLevel" clearable placeholder="全部风险" aria-label="风险等级">
                <el-option v-for="risk in (['L1', 'L2', 'L3'] as const)" :key="risk" :label="riskText(risk)" :value="risk" />
              </el-select>
            </label>
            <div class="filter-actions">
              <el-button type="primary" native-type="submit" :disabled="pendingAction !== null || !!sessionError">筛选</el-button>
              <el-button :disabled="pendingAction !== null || !!sessionError" @click="resetFilters">清空</el-button>
            </div>
          </form>
          <p v-if="filterError" class="filter-error" role="alert">{{ filterError }}</p>
          <div v-if="sessionError || listError" class="approval-query-error" role="alert">
            {{ sessionError || listError }}
            <el-button v-if="listRetryable && !sessionError" link type="primary" @click="load">重试</el-button>
          </div>
          <el-table v-else v-loading="loading" :data="items" border class="approval-table" empty-text="当前范围暂无审批事项" @row-click="handleRowClick">
            <el-table-column type="index" label="#" width="48" />
            <el-table-column prop="id" label="审批编号" min-width="150" show-overflow-tooltip />
            <el-table-column prop="actionType" label="审批类型" min-width="125" show-overflow-tooltip />
            <el-table-column prop="targetType" label="对象类型" min-width="110" />
            <el-table-column prop="requesterName" label="申请人" width="100" />
            <el-table-column label="风险等级" width="110"><template #default="{ row }">{{ riskText(row.riskLevel) }}</template></el-table-column>
            <el-table-column prop="createdAt" label="提交时间（上海时间）" min-width="170"><template #default="{ row }">{{ shanghaiTime.format(new Date(row.createdAt)) }}</template></el-table-column>
            <el-table-column label="状态" width="94"><template #default="{ row }"><el-tag size="small" :type="row.status === 'PENDING' ? 'warning' : 'success'">{{ statusText(row.status) }}</el-tag></template></el-table-column>
            <el-table-column label="操作" width="74" fixed="right"><template #default="{ row }"><el-button link type="primary" @click.stop="handleRowClick(row)">查看</el-button></template></el-table-column>
          </el-table>
          <el-pagination v-if="total" v-model:current-page="page" :page-size="limit" :total="total" :disabled="pendingAction !== null" layout="total,prev,pager,next" @current-change="changePage" />
        </section>
      </div>

      <aside class="approval-detail-panel" aria-label="审批详情">
        <template v-if="dialog && selected">
          <div class="panel-heading"><h2>审批详情</h2><el-button link :disabled="pendingAction !== null" @click="closeDetail">关闭</el-button></div>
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
          <section class="approval-activity" aria-label="审批动态">
            <h3>审批动态</h3>
            <p v-if="activityLoading" role="status">正在读取审批动态…</p>
            <div v-else-if="activityError" role="alert">
              {{ detailOutdated ? '审批状态已变化，请重试刷新详情' : '动态暂不可用' }}
              <el-button link type="primary" @click="loadActivity(selected.id, detailRequest)">重试</el-button>
            </div>
            <ol v-else-if="activity.length">
              <li v-for="event in activity" :key="event.type">
                <strong>{{ event.type === 'CREATED' ? '提交申请' : statusText(event.type) }}</strong>
                <time :datetime="event.occurredAt">{{ shanghaiTime.format(new Date(event.occurredAt)) }}</time>
                <span v-if="event.actorName">{{ event.actorName }}</span>
                <span v-else-if="event.type === 'EXPIRED' || event.type === 'INVALIDATED'">系统</span>
              </li>
            </ol>
            <p v-else>暂无动态记录</p>
          </section>
          <div v-if="!terminal(selected.status)" class="detail-actions">
            <el-button v-if="canApproveApproval(auth.user?.roles || [], selected)" type="primary" :loading="pendingAction === 'approve'" :disabled="pendingAction !== null || detailOutdated" @click="decide('approve')">批准</el-button>
            <el-button v-if="canApproveApproval(auth.user?.roles || [], selected)" type="warning" plain :loading="pendingAction === 'return'" :disabled="pendingAction !== null || detailOutdated" @click="decide('return')">退回</el-button>
            <el-button v-if="canApproveApproval(auth.user?.roles || [], selected)" type="danger" plain :loading="pendingAction === 'reject'" :disabled="pendingAction !== null || detailOutdated" @click="decide('reject')">拒绝</el-button>
            <el-button v-if="canWithdrawApproval(auth.user?.roles || [], selected, auth.user?.accountId || '')" :loading="pendingAction === 'withdraw'" :disabled="pendingAction !== null || detailOutdated" @click="decide('withdraw')">撤回</el-button>
          </div>
        </template>
        <div v-else-if="detailAccessError" class="detail-empty" role="alert">
          <p>{{ detailAccessError }}</p>
        </div>
        <div v-else-if="!sessionError" class="detail-empty" role="status">
          <p>{{ detailLoading ? '正在读取审批详情…' : '选择审批项查看详情和动态' }}</p>
        </div>
      </aside>
    </div>
    <Teleport to="body">
      <div v-show="approvalPromptVisible" ref="approvalPromptHost" class="approval-prompt-host" />
    </Teleport>
  </section>
</template>
<style scoped>
.approval-prompt-host { display: contents; }
.approval-page {
  display: grid;
  gap: var(--spacing-4);
}
.approval-page > .approval-summary {
  max-width: 720px;
  grid-template-columns: repeat(2, minmax(0, 1fr));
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
.approval-workspace { display: grid; grid-template-columns: minmax(0, 2.1fr) minmax(300px, 1fr); gap: var(--spacing-3); align-items: start; }
.approval-main { display: grid; gap: var(--spacing-3); min-width: 0; }
.approval-list-panel,
.approval-detail-panel {
  min-width: 0;
  padding: var(--spacing-4);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-md);
  background: var(--color-surface);
}
.panel-heading { margin-bottom: var(--spacing-4); }
.panel-heading h2 { margin: 0; font-size: var(--font-size-h3); }
.panel-heading h2::before { display: inline-block; width: 4px; height: 20px; margin-right: var(--spacing-2); border-radius: var(--radius-pill); background: var(--color-brand-600); content: ''; vertical-align: -4px; }
.panel-heading span,
.row-meta { color: var(--color-text-secondary); font-size: var(--font-size-secondary); }
.approval-table { cursor: pointer; }
.approval-list-panel :deep(.el-table th.el-table__cell) { background: var(--color-surface-soft); }
.approval-list-panel :deep(.el-table__empty-block) { min-height: 72px; }
.approval-detail-panel { min-height: 320px; }
.detail-empty { display: grid; min-height: 248px; place-items: center; color: var(--color-text-secondary); }
.detail-empty p { margin: 0; }
.approval-descriptions { margin-top: var(--spacing-4); }
.approval-descriptions :deep(.el-descriptions__label) { width: 6.75rem; word-break: keep-all; }
.approval-descriptions :deep(.el-descriptions__content) { overflow-wrap: anywhere; }
.detail-actions { justify-content: flex-start; flex-wrap: wrap; margin-top: var(--spacing-5); }
.approval-list-panel :deep(.el-pagination) { margin-top: var(--spacing-4); justify-content: flex-end; }
.approval-filters {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr)) auto;
  align-items: end;
  gap: var(--spacing-3);
  margin-bottom: var(--spacing-4);
}
.approval-filters label {
  display: grid;
  gap: var(--spacing-1);
  min-width: 0;
  color: var(--color-text-secondary);
  font-size: var(--font-size-secondary);
}
.approval-date-input {
  box-sizing: border-box;
  width: 100%;
  min-width: 0;
  min-height: 32px;
  padding: 0 var(--spacing-2);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-sm);
  background: var(--color-surface);
  color: var(--color-text-primary);
  font: inherit;
}
.approval-date-input:focus-visible {
  outline: 2px solid var(--color-brand-600);
  outline-offset: 1px;
}
.filter-actions { display: flex; flex-wrap: wrap; gap: var(--spacing-2); }
.filter-actions :deep(.el-button + .el-button) { margin-left: 0; }
.filter-error,
.approval-query-error { color: var(--color-danger); font-size: var(--font-size-secondary); }
.filter-error { margin: 0 0 var(--spacing-3); }
.approval-query-error { padding: var(--spacing-3) 0; }
.approval-activity { margin-top: var(--spacing-5); }
.approval-activity h3 { margin: 0 0 var(--spacing-2); font-size: var(--font-size-h3); }
.approval-activity ol { margin: 0; padding: 0; list-style: none; }
.approval-activity li { padding: var(--spacing-2) 0; border-bottom: 1px solid var(--color-border); }
.approval-activity li:last-child { border-bottom: 0; }
.approval-activity time,
.approval-activity li span {
  display: block;
  margin-top: var(--spacing-1);
  color: var(--color-text-secondary);
  font-size: var(--font-size-secondary);
  overflow-wrap: anywhere;
}
.approval-activity p { margin: 0; color: var(--color-text-secondary); }
@media (max-width: 1050px) {
  .approval-workspace { grid-template-columns: 1fr; }
  .approval-detail-panel { min-height: 0; }
  .detail-empty { min-height: 120px; }
}
@media (max-width: 760px) {
  .approval-filters { grid-template-columns: repeat(2, minmax(0, 1fr)); }
}
</style>
