<script setup lang="ts">
/**
 * PAGE-AGT-002：Agent 控制与失败任务。
 *
 * Tab 1：控制项（Agent/Owner/Conversation/Collection 暂停/恢复）
 * Tab 2：失败任务（列表、接管、重试）
 *
 * M8-6a 实现。M8-6 Review fixes:
 * - 按角色裁剪暂停/恢复按钮
 * - 409 冲突使用 current 刷新
 * - pause/resume reason 必填校验
 * - version 列显示
 * - 失败任务表补齐列
 * - 筛选变更重置分页
 */
import { ref, computed, onMounted } from 'vue'
import { ElMessage } from 'element-plus'
import {
  listAgentControls,
  pauseAgentControl,
  resumeAgentControl,
  listFailedTasks,
  takeoverFailedTask,
  retryFailedTask,
  type AgentControlResponse,
  type AgentControlScope,
  type FailedTaskResponse,
} from '@property-agent/api-client'
import { errorMessage, isStateOrVersionConflict } from '@/shared/api/errors'
import { useAuthStore } from '@/stores/auth'
import { getAllowedScopes, canOperateFailedTaskDomain, canPauseScope } from './agentControlPermissions'
import PrototypeStatGrid from '@/admin/components/PrototypeStatGrid.vue'
import AgentRuleReference from './AgentRuleReference.vue'
import AgentRuntimeOverview from './AgentRuntimeOverview.vue'
import AgentRuntimeRunStatusDialog from './AgentRuntimeRunStatusDialog.vue'
import {
  loadScopeOptionPage,
  SCOPE_OPTION_PAGE_SIZE,
  type ScopeOption,
} from './agentControlScopeOptions'

const auth = useAuthStore()
const activeTab = ref('controls')
const runtimeRunId = ref<string | null>(null)

const allowedScopes = computed(() => getAllowedScopes(auth.user?.roles ?? []))

function canPause(scopeType: string): boolean {
  return canPauseScope(auth.user?.roles ?? [], scopeType)
}

// ==================== Controls Tab ====================
const controlsLoading = ref(false)
const controlsLoaded = ref(false)
const controls = ref<AgentControlResponse[]>([])
const controlsTotal = ref(0)
const controlPage = ref(1)
const scopeTypeFilter = ref<AgentControlScope | ''>('')
const scopeTypes: AgentControlScope[] = ['AGENT', 'OWNER', 'CONVERSATION', 'COLLECTION']
const SCOPE_TEXT: Record<AgentControlScope, string> = {
  AGENT: 'Agent', OWNER: '业主', CONVERSATION: '会话', COLLECTION: '催缴',
}
const operationRules = computed(() => [
  {
    label: '当前账号控制范围',
    description: allowedScopes.value.map((scope) => SCOPE_TEXT[scope]).join('、') || '无可操作范围',
  },
  { label: '暂停与恢复', description: '在控制项中对有权限的对象执行暂停或恢复。操作须填写原因，由服务端校验权限并记录。' },
  { label: '执行等级', description: 'L1 写操作须满足权限、状态和控制条件。L2 须先经人工审批。L3 由人工处理，未分级写操作默认不得自动执行。' },
  { label: '运行时限', description: '单次 Agent Run 默认执行时限为 60 秒（不含待审批时间）。模型请求默认超时为 15 秒，无副作用的请求最多重试一次。' },
])

// Pause form
const pauseDialogVisible = ref(false)
const pauseForm = ref<{ scopeType: AgentControlScope; scopeId: string; reason: string }>({ scopeType: 'AGENT', scopeId: '', reason: '' })
const pauseLoading = ref(false)
const pauseAttempt = ref<{ fingerprint: string; key: string } | null>(null)
const scopeOptions = ref<ScopeOption[]>([])
const scopeOptionsLoading = ref(false)
const scopeOptionPage = ref(1)
const scopeOptionTotal = ref(0)
const scopeOptionKeyword = ref('')
let scopeOptionRequest = 0
const supportsRemoteScopeSearch = computed(() => ['OWNER', 'CONVERSATION'].includes(pauseForm.value.scopeType))

// Resume form
const resumeDialogVisible = ref(false)
const resumeForm = ref<{ scopeType: AgentControlScope; scopeId: string; reason: string }>({ scopeType: 'AGENT', scopeId: '', reason: '' })
const resumeLoading = ref(false)
const resumeVersion = ref('')
const resumeAttempt = ref<{ fingerprint: string; key: string } | null>(null)

async function loadControls() {
  controlsLoading.value = true
  controlsLoaded.value = false
  try {
    const { data } = await listAgentControls({
      query: {
        scopeType: scopeTypeFilter.value || undefined,
        offset: (controlPage.value - 1) * 20,
        limit: 20,
      },
    })
    if (data) {
      controls.value = data.items ?? []
      controlsTotal.value = data.total ?? 0
      controlsLoaded.value = true
    }
  } catch (error) {
    ElMessage.error(errorMessage(error, '加载控制项失败'))
  } finally {
    controlsLoading.value = false
  }
}

function onScopeFilterChange() {
  controlPage.value = 1
  loadControls()
}

async function loadScopeOptions(scopeType: AgentControlScope, page = 1, keyword = '') {
  const request = ++scopeOptionRequest
  scopeOptionsLoading.value = true
  scopeOptions.value = []
  scopeOptionTotal.value = 0
  try {
    const result = await loadScopeOptionPage(scopeType, page, keyword)
    if (request !== scopeOptionRequest || pauseForm.value.scopeType !== scopeType) return
    scopeOptions.value = result.items
    scopeOptionTotal.value = result.total
    if (!scopeOptions.value.length) {
      ElMessage.warning('当前没有可暂停的对象')
    }
  } catch (error) {
    if (request === scopeOptionRequest && pauseForm.value.scopeType === scopeType) {
      ElMessage.error(errorMessage(error, '加载暂停对象失败'))
    }
  } finally {
    if (request === scopeOptionRequest) scopeOptionsLoading.value = false
  }
}

async function openPause(scopeType: AgentControlScope) {
  pauseForm.value = { scopeType, scopeId: '', reason: '' }
  pauseAttempt.value = null
  scopeOptionPage.value = 1
  scopeOptionTotal.value = 0
  scopeOptionKeyword.value = ''
  pauseDialogVisible.value = true
  await loadScopeOptions(scopeType, 1)
}

async function onScopeOptionPageChange(page: number) {
  pauseForm.value.scopeId = ''
  scopeOptionPage.value = page
  await loadScopeOptions(pauseForm.value.scopeType, page, scopeOptionKeyword.value)
}

async function onScopeOptionSearch(keyword: string) {
  pauseForm.value.scopeId = ''
  scopeOptionKeyword.value = keyword
  scopeOptionPage.value = 1
  await loadScopeOptions(pauseForm.value.scopeType, 1, keyword)
}

async function doPause() {
  if (pauseLoading.value) return
  if (!pauseForm.value.scopeId) {
    ElMessage.warning('请选择暂停对象')
    return
  }
  if (!pauseForm.value.reason.trim()) {
    ElMessage.warning('请输入暂停原因')
    return
  }
  const body = { ...pauseForm.value, reason: pauseForm.value.reason.trim() }
  const fingerprint = JSON.stringify(body)
  if (!pauseAttempt.value || pauseAttempt.value.fingerprint !== fingerprint) {
    pauseAttempt.value = { fingerprint, key: globalThis.crypto.randomUUID() }
  }
  pauseLoading.value = true
  try {
    await pauseAgentControl({
      body,
      headers: { 'Idempotency-Key': pauseAttempt.value.key },
    })
    pauseAttempt.value = null
    ElMessage.success('暂停成功')
    pauseDialogVisible.value = false
    await loadControls()
  } catch (error: unknown) {
    const problem = error as Record<string, unknown> | undefined
    if (isStateOrVersionConflict(error)) {
      if (problem?.current) {
        const current = problem.current as AgentControlResponse
        const idx = controls.value.findIndex((c) => c.id === current.id)
        if (idx >= 0) controls.value.splice(idx, 1, current)
        else await loadControls()
      } else {
        await loadControls()
      }
      pauseAttempt.value = null
      pauseDialogVisible.value = false
      ElMessage.warning(errorMessage(error, '数据已被他人修改，已刷新'))
    } else {
      ElMessage.error(errorMessage(error, '暂停失败'))
    }
  } finally {
    pauseLoading.value = false
  }
}

function openResume(control: AgentControlResponse) {
  resumeForm.value = { scopeType: control.scopeType as AgentControlScope, scopeId: control.scopeId, reason: '' }
  resumeVersion.value = String(control.version)
  resumeAttempt.value = null
  resumeDialogVisible.value = true
}

async function doResume() {
  if (resumeLoading.value) return
  if (!resumeForm.value.reason.trim()) {
    ElMessage.warning('请输入恢复原因')
    return
  }
  const body = { ...resumeForm.value, reason: resumeForm.value.reason.trim() }
  const fingerprint = JSON.stringify({ ...body, version: resumeVersion.value })
  if (!resumeAttempt.value || resumeAttempt.value.fingerprint !== fingerprint) {
    resumeAttempt.value = { fingerprint, key: globalThis.crypto.randomUUID() }
  }
  resumeLoading.value = true
  try {
    await resumeAgentControl({
      body,
      headers: {
        'Idempotency-Key': resumeAttempt.value.key,
        'If-Match': resumeVersion.value,
      },
    })
    resumeAttempt.value = null
    ElMessage.success('恢复成功')
    resumeDialogVisible.value = false
    await loadControls()
  } catch (error: unknown) {
    const problem = error as Record<string, unknown> | undefined
    if (isStateOrVersionConflict(error)) {
      if (problem?.current) {
        const current = problem.current as AgentControlResponse
        const idx = controls.value.findIndex((c) => c.id === current.id)
        if (idx >= 0) controls.value.splice(idx, 1, current)
        else await loadControls()
      } else {
        await loadControls()
      }
      resumeAttempt.value = null
      resumeDialogVisible.value = false
      ElMessage.warning(errorMessage(error, '数据已被他人修改，已刷新'))
    } else {
      ElMessage.error(errorMessage(error, '恢复失败'))
    }
  } finally {
    resumeLoading.value = false
  }
}

// ==================== Failed Tasks Tab ====================
const failedLoading = ref(false)
const failedLoaded = ref(false)
const failedTasks = ref<FailedTaskResponse[]>([])
const failedTotal = ref(0)
const failedPage = ref(1)
const retryableFilter = ref<boolean | undefined>(undefined)
const summaryStats = computed(() => [
  { label: '控制项', value: controlsLoaded.value ? controlsTotal.value : '—', note: '当前范围结果', tone: 'brand' as const, icon: 'document' as const },
  { label: '运行控制项', value: controlsLoaded.value ? controls.value.filter((item) => item.state === 'ACTIVE').length : '—', note: '本页控制项', tone: 'success' as const, icon: 'chart' as const },
  { label: '失败任务', value: failedLoaded.value ? failedTotal.value : '—', note: '当前筛选结果', tone: 'danger' as const, icon: 'alert' as const },
  { label: '可重试', value: failedLoaded.value ? failedTasks.value.filter((item) => item.retryable).length : '—', note: '本页失败任务', tone: 'warning' as const, icon: 'clock' as const },
])
const failureReasons = computed(() => {
  const counts = new Map<string, number>()
  for (const task of failedTasks.value) {
    const reason = task.lastErrorCode || '未提供错误码'
    counts.set(reason, (counts.get(reason) || 0) + 1)
  }
  return [...counts.entries()].sort((a, b) => b[1] - a[1]).slice(0, 5)
})
const visibleFailedStatuses = computed(() => {
  const counts = new Map<string, number>()
  for (const task of failedTasks.value) counts.set(task.status, (counts.get(task.status) || 0) + 1)
  return [...counts.entries()].map(([status, count]) => ({ status, count, label: failedStatusText(status) }))
})

const takeoverLoading = ref<string | null>(null)
const retryLoading = ref<string | null>(null)
const failedTaskPending = ref<string | null>(null)
const takeoverAttempt = ref<{ fingerprint: string; key: string } | null>(null)
const retryAttempt = ref<{ fingerprint: string; key: string } | null>(null)

async function loadFailedTasks() {
  failedLoading.value = true
  failedLoaded.value = false
  try {
    const { data } = await listFailedTasks({
      query: {
        retryable: retryableFilter.value,
        offset: (failedPage.value - 1) * 20,
        limit: 20,
      },
    })
    if (data) {
      failedTasks.value = data.items ?? []
      failedTotal.value = data.total ?? 0
      failedLoaded.value = true
    }
  } catch (error) {
    ElMessage.error(errorMessage(error, '加载失败任务失败'))
  } finally {
    failedLoading.value = false
  }
}

function onRetryableFilterChange() {
  failedPage.value = 1
  loadFailedTasks()
}

async function refreshFailedTaskConflict(error: unknown): Promise<boolean> {
  const problem = error as Record<string, unknown> | undefined
  if (problem?.status !== 409) return false
  if (problem.current) {
    const current = problem.current as FailedTaskResponse
    const idx = failedTasks.value.findIndex((task) => task.id === current.id)
    if (idx >= 0) failedTasks.value.splice(idx, 1, current)
    else await loadFailedTasks()
  } else {
    await loadFailedTasks()
  }
  ElMessage.warning(errorMessage(error, '数据已被他人修改，已刷新'))
  return true
}

async function doTakeover(task: FailedTaskResponse) {
  if (failedTaskPending.value || !canTakeover(task)) return
  const fingerprint = `${task.id}:${task.version}`
  if (!takeoverAttempt.value || takeoverAttempt.value.fingerprint !== fingerprint) {
    takeoverAttempt.value = { fingerprint, key: globalThis.crypto.randomUUID() }
  }
  failedTaskPending.value = `takeover:${task.id}`
  takeoverLoading.value = task.id
  try {
    await takeoverFailedTask({
      path: { taskId: task.id },
      headers: {
        'Idempotency-Key': takeoverAttempt.value.key,
        'If-Match': String(task.version),
      },
    })
    takeoverAttempt.value = null
    ElMessage.success('接管成功')
    await loadFailedTasks()
  } catch (error: unknown) {
    if (await refreshFailedTaskConflict(error)) takeoverAttempt.value = null
    else ElMessage.error(errorMessage(error, '接管失败'))
  } finally {
    takeoverLoading.value = null
    failedTaskPending.value = null
  }
}

async function doRetry(task: FailedTaskResponse) {
  if (failedTaskPending.value || !canRetry(task)) return
  const fingerprint = `${task.id}:${task.version}`
  if (!retryAttempt.value || retryAttempt.value.fingerprint !== fingerprint) {
    retryAttempt.value = { fingerprint, key: globalThis.crypto.randomUUID() }
  }
  failedTaskPending.value = `retry:${task.id}`
  retryLoading.value = task.id
  try {
    await retryFailedTask({
      path: { taskId: task.id },
      headers: {
        'Idempotency-Key': retryAttempt.value.key,
        'If-Match': String(task.version),
      },
    })
    retryAttempt.value = null
    ElMessage.success('重试已提交')
    await loadFailedTasks()
  } catch (error: unknown) {
    if (await refreshFailedTaskConflict(error)) retryAttempt.value = null
    else ElMessage.error(errorMessage(error, '重试失败'))
  } finally {
    retryLoading.value = null
    failedTaskPending.value = null
  }
}

function statusTagType(status: string): 'success' | 'info' | 'warning' | 'danger' | undefined {
  if (status === 'RECOVERED') return 'success'
  if (status === 'RETRY_SUBMITTED') return 'warning'
  if (status === 'TAKEN_OVER') return 'info'
  return 'danger'
}

function controlStateText(state: string): string {
  return state === 'PAUSED' ? '已暂停' : state === 'ACTIVE' ? '运行中' : state
}

function failedStatusText(status: string): string {
  const labels: Record<string, string> = {
    FAILED: '失败',
    RETRY_SUBMITTED: '重试已提交',
    TAKEN_OVER: '已接管',
    RECOVERED: '已恢复',
  }
  return labels[status] ?? status
}

function canTakeover(task: FailedTaskResponse): boolean {
  return canOperateFailedTaskDomain(auth.user?.roles ?? [], task.businessDomain) && task.status === 'FAILED'
}

function canRetry(task: FailedTaskResponse): boolean {
  return canOperateFailedTaskDomain(auth.user?.roles ?? [], task.businessDomain)
    && (task.status === 'FAILED' || task.status === 'TAKEN_OVER')
    && task.retryable
}

function truncatedId(id: string | null | undefined): string {
  if (!id) return '-'
  return id.length > 12 ? `${id.substring(0, 8)}…` : id
}

function formatTime(iso: string | undefined | null): string {
  if (!iso) return '-'
  return new Date(iso).toLocaleString()
}

onMounted(() => {
  loadControls()
  loadFailedTasks()
})
</script>

<template>
  <div class="agent-control-page">
    <header class="page-header">
      <div>
        <p class="page-path">Agent 中心 / 控制与失败任务</p>
        <h1 class="page-title">控制与失败任务</h1>
        <p class="page-description">实时监控 Agent 任务执行情况，处理失败任务，保障业务稳定运行。</p>
      </div>
    </header>

    <AgentRuntimeOverview />
    <PrototypeStatGrid :items="summaryStats" />
    <AgentRuleReference
      title="Agent 运行规则"
      :rules="operationRules"
      source="规则依据：《AI Agent 规范》5.1、5.3 和 11 节，《产品需求文档》FR-AGT-001 至 FR-AGT-006。"
    />

    <section class="agent-panel" aria-label="Agent 控制台">
      <el-tabs v-model="activeTab">
        <!-- Controls Tab -->
        <el-tab-pane label="控制项" name="controls">
          <div class="tab-toolbar">
            <el-select v-model="scopeTypeFilter" clearable placeholder="范围类型" @change="onScopeFilterChange">
              <el-option v-for="t in scopeTypes" :key="t" :label="SCOPE_TEXT[t]" :value="t" />
            </el-select>
            <el-button-group>
              <el-button v-for="t in allowedScopes" :key="t" size="small" @click="openPause(t)">
                暂停{{ SCOPE_TEXT[t] }}
              </el-button>
            </el-button-group>
          </div>

          <el-table v-loading="controlsLoading" :data="controls" border>
            <el-table-column label="范围" width="110"><template #default="{ row }">{{ SCOPE_TEXT[row.scopeType as AgentControlScope] ?? row.scopeType }}</template></el-table-column>
            <el-table-column prop="scopeName" label="名称" min-width="160" />
            <el-table-column label="状态" width="85">
              <template #default="{ row }">
                <el-tag :type="row.state === 'PAUSED' ? 'danger' : 'success'" size="small">
                  {{ controlStateText(row.state) }}
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column prop="reason" label="原因" min-width="160" show-overflow-tooltip />
            <el-table-column prop="operatedBy" label="操作者" width="100" />
            <el-table-column prop="operatedAt" label="操作时间" width="165">
              <template #default="{ row }">
                {{ formatTime(row.operatedAt) }}
              </template>
            </el-table-column>
            <el-table-column prop="version" label="版本" width="70" />
            <el-table-column label="操作" width="85" fixed="right">
              <template #default="{ row }">
                <el-button
                  v-if="row.state === 'PAUSED' && canPause(row.scopeType)"
                  link type="primary" size="small"
                  @click="openResume(row as AgentControlResponse)"
                >
                  恢复
                </el-button>
              </template>
            </el-table-column>
          </el-table>
          <el-empty v-if="!controlsLoading && !controls.length" description="暂无控制项" />
          <el-pagination
            v-model:current-page="controlPage"
            :page-size="20" :total="controlsTotal"
            layout="total,prev,pager,next"
            @current-change="loadControls"
          />
        </el-tab-pane>

        <!-- Failed Tasks Tab -->
        <el-tab-pane label="失败任务" name="failed">
          <div class="tab-toolbar">
            <el-select v-model="retryableFilter" clearable placeholder="可重试" @change="onRetryableFilterChange">
              <el-option label="可重试" :value="true" />
              <el-option label="不可重试" :value="false" />
            </el-select>
          </div>

          <el-table v-loading="failedLoading" :data="failedTasks" border>
            <el-table-column prop="sourceType" label="来源" width="120" />
            <el-table-column label="来源 ID" width="120">
              <template #default="{ row }">
                <div class="id-link">{{ truncatedId(row.sourceId) }}</div>
                <el-button
                  v-if="row.sourceType === 'AGENT_RUN'"
                  link type="primary" size="small"
                  @click="runtimeRunId = row.sourceId"
                >
                  运行详情
                </el-button>
              </template>
            </el-table-column>
            <el-table-column label="状态" width="140">
              <template #default="{ row }">
                <el-tag :type="statusTagType(row.status)" size="small">{{ failedStatusText(row.status) }}</el-tag>
              </template>
            </el-table-column>
            <el-table-column prop="taskType" label="类型" width="140" />
            <el-table-column prop="businessDomain" label="业务域" width="140" />
            <el-table-column label="尝试" width="80">
              <template #default="{ row }">
                <div>{{ row.attempts }}/{{ row.maxAttempts }}</div>
                <div v-if="row.manualRetryLimit > 0" class="text-muted">
                  人工 {{ row.manualRetryCount }}/{{ row.manualRetryLimit }}
                </div>
              </template>
            </el-table-column>
            <el-table-column prop="lastErrorCode" label="错误码" width="120" show-overflow-tooltip />
            <el-table-column prop="lastErrorMessage" label="错误信息" min-width="200" show-overflow-tooltip />
            <el-table-column label="关联 ID" width="180" show-overflow-tooltip>
              <template #default="{ row }">
                <span v-if="row.taskType === 'batch_work_order_assignment' && row.correlationId" :title="row.correlationId">
                  批量派单批次 {{ truncatedId(row.correlationId) }}
                </span>
                <span v-else>{{ row.correlationId || '-' }}</span>
              </template>
            </el-table-column>
            <el-table-column prop="createdAt" label="创建时间" width="170">
              <template #default="{ row }">{{ formatTime(row.createdAt) }}</template>
            </el-table-column>
            <el-table-column label="可重试" width="80">
              <template #default="{ row }">
                <el-tag :type="row.retryable ? 'success' : 'info'" size="small">
                  {{ row.retryable ? '是' : '否' }}
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column label="接管信息" min-width="200">
              <template #default="{ row }">
                <template v-if="row.takeoverBy">
                  <div>{{ row.takeoverBy }}</div>
                  <div class="text-muted">{{ formatTime(row.takeoverAt) }}</div>
                  <div v-if="row.takeoverWorkItemId" class="text-muted">工单 {{ truncatedId(row.takeoverWorkItemId) }}</div>
                </template>
                <span v-else>-</span>
              </template>
            </el-table-column>
            <el-table-column label="重试任务" width="140">
              <template #default="{ row }">
                <div v-if="row.retryTaskId" class="id-link">
                  {{ truncatedId(row.retryTaskId) }}
                  <div v-if="row.sourceType === 'AGENT_RUN'">
                    <el-button link type="primary" size="small" @click="runtimeRunId = row.retryTaskId">
                      重试运行详情
                    </el-button>
                  </div>
                </div>
                <span v-else>-</span>
              </template>
            </el-table-column>
            <el-table-column label="操作" width="160" fixed="right">
              <template #default="{ row }">
                <el-button
                  v-if="canTakeover(row as FailedTaskResponse)"
                  link type="primary" size="small"
                  :loading="takeoverLoading === row.id"
                  :disabled="failedTaskPending !== null"
                  @click="doTakeover(row as FailedTaskResponse)"
                >
                  接管
                </el-button>
                <el-button
                  v-if="canRetry(row as FailedTaskResponse)"
                  link type="warning" size="small"
                  :loading="retryLoading === row.id"
                  :disabled="failedTaskPending !== null"
                  @click="doRetry(row as FailedTaskResponse)"
                >
                  重试
                </el-button>
                <span v-if="!canTakeover(row as FailedTaskResponse) && !canRetry(row as FailedTaskResponse)" class="text-muted">-</span>
              </template>
            </el-table-column>
          </el-table>
          <el-empty v-if="!failedLoading && !failedTasks.length" description="暂无失败任务" />
          <el-pagination
            v-model:current-page="failedPage"
            :page-size="20" :total="failedTotal"
            layout="total,prev,pager,next"
            @current-change="loadFailedTasks"
          />
        </el-tab-pane>
      </el-tabs>
    </section>

    <section class="agent-support-grid" aria-label="失败任务辅助信息">
      <article class="agent-support-panel">
        <div class="support-heading"><h2>失败原因分布</h2><span>当前页</span></div>
        <el-empty v-if="failedLoading" description="正在加载失败任务…" :image-size="54" />
        <el-empty v-else-if="!failureReasons.length" description="当前页暂无失败原因" :image-size="54" />
        <div v-for="[reason, count] in failureReasons" :key="reason" class="support-list-row">
          <span class="support-color-dot" />
          <span class="support-row-label">{{ reason }}</span>
          <strong>{{ count }}</strong>
        </div>
      </article>
      <article class="agent-support-panel">
        <div class="support-heading"><h2>最近失败任务</h2><span>当前页</span></div>
        <el-empty v-if="failedLoading" description="正在加载失败任务…" :image-size="54" />
        <el-empty v-else-if="!failedTasks.length" description="当前页暂无任务" :image-size="54" />
        <div v-for="task in failedTasks.slice(0, 4)" :key="task.id" class="support-task-row">
          <el-tag :type="statusTagType(task.status)" size="small">{{ failedStatusText(task.status) }}</el-tag>
          <div><strong>{{ task.taskType }}</strong><span>{{ task.lastErrorMessage || task.lastErrorCode || '没有错误摘要' }}</span></div>
          <time>{{ formatTime(task.createdAt) }}</time>
        </div>
      </article>
      <article class="agent-support-panel">
        <div class="support-heading"><h2>重试概览</h2><span>当前页</span></div>
        <p v-if="failedLoading" class="support-caption">正在加载当前页任务…</p>
        <template v-else>
          <div class="retry-summary-row"><span>允许重试</span><strong>{{ failedTasks.filter((task) => task.retryable).length }}</strong></div>
          <div class="retry-summary-row"><span>暂不可重试</span><strong>{{ failedTasks.filter((task) => !task.retryable).length }}</strong></div>
          <div class="retry-summary-row"><span>已提交重试</span><strong>{{ failedTasks.filter((task) => task.status === 'RETRY_SUBMITTED').length }}</strong></div>
        </template>
        <p class="support-caption">具体操作仍以任务状态、权限和服务端校验为准。</p>
      </article>
      <article class="agent-support-panel">
        <div class="support-heading"><h2>任务处理状态</h2><span>当前页</span></div>
        <el-empty v-if="failedLoading" description="正在加载失败任务…" :image-size="54" />
        <el-empty v-else-if="!visibleFailedStatuses.length" description="当前页暂无状态记录" :image-size="54" />
        <div v-for="entry in visibleFailedStatuses" :key="entry.status" class="support-list-row">
          <span class="support-color-dot" :class="`status-${entry.status.toLowerCase()}`" />
          <span class="support-row-label">{{ entry.label }}</span>
          <strong>{{ entry.count }}</strong>
        </div>
      </article>
    </section>

    <!-- Pause Dialog -->
    <el-dialog v-model="pauseDialogVisible" title="暂停控制" width="480px">
      <el-form label-width="80px">
        <el-form-item label="范围类型">
          <el-input :model-value="pauseForm.scopeType" disabled />
        </el-form-item>
        <el-form-item label="范围 ID">
          <el-select
            v-model="pauseForm.scopeId"
            filterable
            :remote="supportsRemoteScopeSearch"
            :remote-method="onScopeOptionSearch"
            :loading="scopeOptionsLoading"
            placeholder="选择暂停对象"
            class="full-width"
          >
            <el-option v-for="option in scopeOptions" :key="option.value" :label="option.label" :value="option.value" />
          </el-select>
          <el-pagination
            v-if="scopeOptionTotal > SCOPE_OPTION_PAGE_SIZE"
            v-model:current-page="scopeOptionPage"
            :page-size="SCOPE_OPTION_PAGE_SIZE"
            :total="scopeOptionTotal"
            small
            layout="prev,pager,next"
            class="scope-pagination"
            @current-change="onScopeOptionPageChange"
          />
        </el-form-item>
        <el-form-item label="原因" required>
          <el-input v-model="pauseForm.reason" type="textarea" placeholder="暂停原因（必填，最多500字）" maxlength="500" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button :disabled="pauseLoading" @click="pauseDialogVisible = false">取消</el-button>
        <el-button type="danger" :loading="pauseLoading" :disabled="scopeOptionsLoading || !pauseForm.scopeId || pauseLoading" @click="doPause">确认暂停</el-button>
      </template>
    </el-dialog>

    <!-- Resume Dialog -->
    <el-dialog v-model="resumeDialogVisible" title="恢复控制" width="480px">
      <el-form label-width="80px">
        <el-form-item label="范围类型">
          <el-input :model-value="resumeForm.scopeType" disabled />
        </el-form-item>
        <el-form-item label="范围 ID">
          <el-input :model-value="resumeForm.scopeId" disabled />
        </el-form-item>
        <el-form-item label="原因" required>
          <el-input v-model="resumeForm.reason" type="textarea" placeholder="恢复原因（必填，最多500字）" maxlength="500" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button :disabled="resumeLoading" @click="resumeDialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="resumeLoading" :disabled="resumeLoading" @click="doResume">确认恢复</el-button>
      </template>
    </el-dialog>
    <AgentRuntimeRunStatusDialog v-model="runtimeRunId" />
  </div>
</template>

<style scoped>
.agent-control-page {
  display: grid;
  gap: var(--spacing-4);
}

.page-header {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  gap: var(--spacing-4);
}

.page-title {
  margin: var(--spacing-1) 0;
  color: var(--color-text-primary);
  font-size: var(--font-size-h1);
  line-height: var(--line-height-h1);
}

.page-path,
.page-description { margin: 0; color: var(--color-text-secondary); }
.page-path { font-size: var(--font-size-secondary); }
.agent-panel { min-width: 0; padding: var(--spacing-4); border: 1px solid var(--color-border); border-radius: var(--radius-md); background: var(--color-surface); box-shadow: var(--shadow-sm); }
.agent-panel :deep(.el-table) { width: 100%; }
.agent-panel :deep(.el-table th.el-table__cell) { background: var(--color-surface-soft); }
.agent-support-grid { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); gap: var(--spacing-3); }
.agent-support-panel { min-width: 0; padding: var(--spacing-4); border: 1px solid var(--color-border); border-radius: var(--radius-md); background: var(--color-surface); }
.support-heading { display: flex; align-items: center; justify-content: space-between; gap: var(--spacing-2); margin-bottom: var(--spacing-3); }
.support-heading h2 { margin: 0; font-size: var(--font-size-h3); }
.support-heading h2::before { display: inline-block; width: 4px; height: 20px; margin-right: var(--spacing-2); border-radius: var(--radius-pill); background: var(--color-brand-600); content: ''; vertical-align: -4px; }
.support-heading > span { color: var(--color-text-secondary); font-size: var(--font-size-secondary); }
.support-list-row, .retry-summary-row { display: flex; align-items: center; gap: var(--spacing-2); min-height: 38px; border-bottom: 1px solid var(--color-border); }
.support-list-row:last-child, .retry-summary-row:last-of-type { border-bottom: 0; }
.support-color-dot { width: 9px; height: 9px; flex: 0 0 auto; border-radius: 50%; background: var(--color-danger); }
.support-color-dot.status-recovered { background: var(--color-success); }
.support-color-dot.status-retry_submitted { background: var(--color-warning); }
.support-color-dot.status-taken_over { background: var(--color-ai-600); }
.support-row-label { flex: 1; overflow: hidden; color: var(--color-text-secondary); text-overflow: ellipsis; white-space: nowrap; }
.support-list-row strong, .retry-summary-row strong { color: var(--color-text-primary); }
.support-task-row { display: grid; grid-template-columns: auto minmax(0, 1fr); align-items: start; gap: var(--spacing-2); padding: var(--spacing-2) 0; border-bottom: 1px solid var(--color-border); }
.support-task-row > div { display: grid; min-width: 0; gap: var(--spacing-1); }
.support-task-row strong, .support-task-row span, .support-task-row time { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.support-task-row > div span, .support-task-row time, .support-caption { color: var(--color-text-secondary); font-size: var(--font-size-secondary); }
.support-task-row time { grid-column: 2; }
.support-caption { margin: var(--spacing-3) 0 0; }

.tab-toolbar {
  display: flex;
  align-items: center;
  gap: var(--spacing-2);
  margin-bottom: var(--spacing-4);
  flex-wrap: wrap;
}
.tab-toolbar :deep(.el-select) { width: calc(var(--spacing-12) * 4); flex: 0 0 auto; }

.text-muted {
  color: var(--color-text-secondary);
  font-size: var(--font-size-secondary);
}

.id-link {
  font-family: monospace;
  font-size: var(--font-size-secondary);
}

.el-pagination {
  margin-top: var(--spacing-4);
  justify-content: flex-end;
}

.full-width {
  width: 100%;
}

@media (max-width: 900px) {
  .page-header { align-items: flex-start; flex-direction: column; }
  .agent-support-grid { grid-template-columns: repeat(2, minmax(0, 1fr)); }
}

@media (max-width: 560px) { .agent-support-grid { grid-template-columns: 1fr; } }

.scope-pagination {
  margin-top: var(--spacing-2);
}
</style>
