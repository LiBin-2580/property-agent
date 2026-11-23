<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import {
  createAssistantModelTurn, findAssistantModelTurnReceipt, getAssistantModelRuntimeStatus,
  getAssistantModelSetting, getAssistantModelTurn, updateAssistantModelSetting,
  type AssistantModelRuntimeStatus, type AssistantModelSetting, type AssistantModelTurn,
} from '@property-agent/api-client'
import { useAuthStore } from '@/stores/auth'
import { errorMessage, hasProblemCode, problemStatus, requireApiData } from '@/shared/api/errors'
import { assistantFailure, assistantRequest, newAssistantKey } from './assistantRequests'
import {
  candidateProofLocator, forgetCandidateProof, forgetReceipt, rememberCandidateProof,
  rememberReceipt, savedReceipt, type ReceiptLookup,
} from './assistantReceipt'
import StaffModelEvidence from './StaffModelEvidence.vue'
import PrototypeStatGrid, { type PrototypeStat } from '@/admin/components/PrototypeStatGrid.vue'
import billingEvidence from './staff-model-evaluation.json'
import toolEvidence from './staff-tool-evaluation.json'
import { staffSessionScope } from '@/shared/api/sessionScope'

const auth = useAuthStore()
const scope = computed(() => auth.user && auth.hasAnyRole(['ROLE-001']) ? staffSessionScope(auth.user) : '')
const setting = ref<AssistantModelSetting>()
const selected = ref('')
const task = ref<AssistantModelTurn>()
const busy = ref(false)
const notice = ref('')
const failure = ref('')
const statusText = { QUEUED: '排队中', RUNNING: '正在验证', SUCCEEDED: '验证成功', FAILED: '验证未完成' }
const timeFormatter = new Intl.DateTimeFormat('zh-CN', {
  timeZone: 'Asia/Shanghai',
  hour: '2-digit',
  minute: '2-digit',
  second: '2-digit',
  hour12: false,
})
const hasActiveTask = computed(() => task.value?.status === 'QUEUED' || task.value?.status === 'RUNNING')
const currentLabel = computed(() => setting.value?.allowedModels.find(m => m.modelId === setting.value?.modelId)?.displayName)
let identity = ''
const lastWasCandidate = ref(false)
type Attempt = { key: string, candidate?: { modelId: string, revision: number } }
const pending = ref<Attempt>()
const receiptLookup = ref<ReceiptLookup>('idle')
const unresolved = computed(() => receiptLookup.value !== 'idle')
const proof = ref<AssistantModelTurn>()
let expiryTimer: number | undefined
const canPromote = computed(() => !!proof.value && !!setting.value && !busy.value
  && !hasActiveTask.value && !pending.value && !unresolved.value
  && proof.value.modelId === selected.value && proof.value.modelConfigRevision === setting.value.modelConfigRevision
  && setting.value.allowedModels.some(model => model.modelId === selected.value))

const proofExpiresText = computed(() => {
  const raw = proof.value?.verificationExpiresAt
  if (!raw || !canPromote.value) return ''
  const parsed = new Date(raw)
  return Number.isNaN(parsed.getTime()) ? '' : timeFormatter.format(parsed)
})

const selectedDisplayName = computed(() =>
  setting.value?.allowedModels.find(m => m.modelId === selected.value)?.displayName || selected.value,
)

const runtimeStatus = ref<AssistantModelRuntimeStatus>()
const runtimeFailure = ref('')
const runtimeLoading = ref(false)
const checkedAtFormatter = new Intl.DateTimeFormat('zh-CN', {
  timeZone: 'Asia/Shanghai',
  month: '2-digit',
  day: '2-digit',
  hour: '2-digit',
  minute: '2-digit',
  hour12: false,
})
const runtimeCheckedAt = computed(() => {
  const raw = runtimeStatus.value?.checkedAt
  if (!raw) return '尚未预检'
  const parsed = new Date(raw)
  return Number.isNaN(parsed.getTime()) ? '尚未预检' : checkedAtFormatter.format(parsed)
})
const runtimeGatewayEnabled = computed(() => runtimeStatus.value?.model.gatewayEnabled !== false)
const runtimeStateText = computed(() => {
  if (!runtimeStatus.value) return '未知'
  if (runtimeStatus.value.availability === 'UNAVAILABLE') return '读取失败'
  if (!runtimeGatewayEnabled.value) return '统一网关已关闭'
  return runtimeStatus.value.status === 'ok' ? '模型配置正常' : '模型配置降级'
})
const runtimeTone = computed(() => {
  if (!runtimeStatus.value || runtimeStatus.value.availability === 'UNAVAILABLE') return 'is-danger'
  if (!runtimeGatewayEnabled.value) return 'is-warning'
  return runtimeStatus.value.status === 'ok' ? 'is-success' : 'is-warning'
})
const runtimeFailureHints: Record<string, string> = {
  MISSING_BASE_URL: '在 Runtime 运行环境配置 MODEL_GATEWAY_BASE_URL。',
  MISSING_MODEL: '在 Runtime 运行环境配置 MODEL_GATEWAY_MODEL。',
  INVALID_MODEL_CONFIGURATION: '检查网关地址、模型名称和密钥是否匹配。',
  GATEWAY_DISABLED: '统一模型网关已关闭；确认 P017_UNIFIED_GATEWAY_ENABLED。',
  CATALOG_UNAVAILABLE: '检查 config/model_catalog.json 是否可读且格式正确。',
  MODEL_NOT_IN_CATALOG: '将当前模型加入模型目录，或切换为目录中的 ACTIVE 型号。',
  MODEL_REVOKED: '当前型号已撤销；切换到目录中的 ACTIVE 型号。',
  MODEL_NOT_ACTIVE: '当前型号不在 ACTIVE 状态；切换到可用型号。',
  MISSING_API_KEY: '在运行环境配置模型密钥（不要提交到仓库）。',
  MISSING_DEPLOYMENT_KEY: '配置正式服务认证密钥；开发占位密钥不生成部署指纹。',
  PROFILE_UNAVAILABLE: '检查模型目录、网关地址和部署指纹配置。',
  RUNTIME_UNAVAILABLE: '检查 Agent Runtime 是否运行，以及 agent-runtime.url 是否正确。',
  RUNTIME_STATUS_INVALID: 'Runtime 返回的状态格式不合法，请检查版本是否一致。',
  RUNTIME_ENDPOINT_INVALID: '检查 agent-runtime.url 是否为合法的 http(s) 地址。',
  READINESS_UNAVAILABLE: 'Runtime 尚未完成启动预检，请稍后刷新。',
}
const runtimeFailureHint = computed(() => {
  const code = runtimeStatus.value?.model.failureCode
  return code ? runtimeFailureHints[code] ?? '请检查 Runtime 模型配置和日志。' : ''
})

const billingBenchmarkMap = new Map(billingEvidence.models.map(item => [item.modelId, item]))
const selectionLocked = computed(() => busy.value || hasActiveTask.value || !!pending.value || !(setting.value?.allowedModels.length))

function modelProfile(modelId: string) {
  const bench = billingBenchmarkMap.get(modelId)
  const latency = bench?.medianMs != null ? `中位 ${bench.medianMs} ms` : ''
  const accuracy = bench ? `收费口径 ${bench.correct}/${bench.planned}` : ''
  const metrics = [accuracy, latency].filter(Boolean).join(' · ')
  if (modelId === 'deepseek-flash') {
    return { badge: '默认高速', desc: metrics || '响应更快，适合日常财务查询与派单建议' }
  }
  if (modelId === 'deepseek-v4-pro') {
    return { badge: '深度推理', desc: metrics || '适合复杂口径对照与多步工具决策' }
  }
  return { badge: '获准候选', desc: metrics || '支持原生工具调用的已登记部署' }
}

const summaryStats = computed<PrototypeStat[]>(() => {
  if (!setting.value) return []
  const bindingState = !currentLabel.value ? '已停用' : setting.value.deploymentBound ? '已绑定' : '待绑定'
  const bindingTone = !currentLabel.value ? 'danger' : setting.value.deploymentBound ? 'success' : 'warning'
  const billingPlanned = billingEvidence.models[0]?.planned ?? 0
  const toolPlanned = toolEvidence.models[0]?.planned ?? 0
  return [
    {
      label: '当前生效型号',
      value: currentLabel.value || setting.value.modelId,
      note: '新受理 AI 任务默认型号',
      tone: 'ai',
      icon: 'chart',
    },
    {
      label: '部署绑定状态',
      value: bindingState,
      note: `配置版本 v${setting.value.modelConfigRevision}`,
      tone: bindingTone,
      icon: 'document',
    },
    {
      label: '可用候选型号',
      value: `${setting.value.allowedModels.length} 个`,
      note: '支持工具调用的获准目录',
      tone: 'brand',
      icon: 'building',
    },
    {
      label: '官方评测基线',
      value: `${billingPlanned} 题 / ${toolPlanned} 次`,
      note: '收费口径与两步派单实测',
      tone: 'brand',
      icon: 'clock',
    },
  ]
})

const guardrails = [
  { title: '在途任务隔离', desc: '任务受理时即固定模型与部署，切换设置不影响排队和运行中的任务。' },
  { title: '预验 10 分钟有效', desc: '切换前须通过固定工具探测，凭据绑定当前账号、小区与配置版本。' },
  { title: '探针零业务外泄', desc: '连通性检查仅发送固定指令常量，不附带租户、员工或账单数据。' },
]

function clearProof() {
  window.clearTimeout(expiryTimer)
  proof.value = undefined
  forgetCandidateProof(scope.value)
}
function checkProof(turn: AssistantModelTurn) {
  const owner = scope.value
  const remaining = turn.verificationExpiresAt ? Date.parse(turn.verificationExpiresAt) - Date.now() : 0
  if (turn.status !== 'SUCCEEDED' || !(remaining > 0)
      || turn.modelConfigRevision !== setting.value?.modelConfigRevision
      || !setting.value.allowedModels.some(model => model.modelId === turn.modelId)) {
    clearProof()
    return false
  }
  window.clearTimeout(expiryTimer)
  rememberCandidateProof(owner, turn.turnId)
  proof.value = turn
  expiryTimer = window.setTimeout(() => {
    if (scope.value === owner && proof.value?.turnId === turn.turnId) clearProof()
  }, remaining)
  return true
}
function rememberCheck(turn: AssistantModelTurn) {
  task.value = turn
  if (turn.verificationExpiresAt) checkProof(turn)
  if (turn.status === 'FAILED' || turn.status === 'SUCCEEDED') forgetReceipt(scope.value, false)
}
let generation = 0
let timer: number | undefined
let request = new window.AbortController()

function invalidate() {
  generation++
  window.clearTimeout(timer)
  request.abort()
  request = new window.AbortController()
  busy.value = false
  setting.value = undefined
  selected.value = ''
  failure.value = ''
  notice.value = ''
  runtimeStatus.value = undefined
  runtimeFailure.value = ''
  runtimeLoading.value = false
}

async function loadRuntime(current: number) {
  runtimeLoading.value = true
  runtimeFailure.value = ''
  try {
    const data = requireApiData(await getAssistantModelRuntimeStatus({
      ...options(),
      headers: { 'X-Expected-Overview-Scope': scope.value },
    }), '读取运行时模型状态失败')
    if (current === generation) runtimeStatus.value = data
  } catch (err) {
    if (current === generation) runtimeFailure.value = errorMessage(err, '暂时无法读取运行时模型状态')
  } finally {
    if (current === generation) runtimeLoading.value = false
  }
}

function options() {
  return assistantRequest(request.signal)
}

async function load(message = '') {
  invalidate()
  if (!scope.value || document.visibilityState === 'hidden') return
  const current = generation
  busy.value = true
  try {
    const data = requireApiData(await getAssistantModelSetting({ ...options(), headers: { 'X-Expected-Overview-Scope': scope.value } }), '读取模型设置失败')
    if (current !== generation) return
    if (data.sessionContext !== identity) {
      task.value = undefined
      pending.value = undefined
      proof.value = undefined
    }
    identity = data.sessionContext
    setting.value = data
    void loadRuntime(current)
    receiptLookup.value = 'idle'
    const saved = savedReceipt(scope.value, false)
    if (saved && !pending.value && !task.value) {
      receiptLookup.value = 'unavailable'
      try {
        const receipt = requireApiData(await findAssistantModelTurnReceipt({
          ...options(),
          path: { requestKey: saved.key },
          headers: { 'X-Expected-Overview-Scope': scope.value },
        }), '未能读取上次受理回执')
        if (current !== generation) return
        const turn = requireApiData(await getAssistantModelTurn({
          ...options(),
          path: { turnId: receipt.turnId },
          headers: { 'X-Expected-Overview-Scope': scope.value },
        }), '读取上次验证失败')
        if (current !== generation) return
        lastWasCandidate.value = saved.kind === 'candidate'
        rememberCheck(turn)
        receiptLookup.value = 'idle'
      } catch (err) {
        if (current !== generation) return
        const status = problemStatus(err)
        if ([401, 403].includes(status ?? 0)) { invalidate(); failure.value = '当前登录无权读取上次验证。'; return }
        if (status === 404) receiptLookup.value = 'not-found'
        failure.value = status === 404 ? '尚未找到上次验证回执，可刷新状态再次核对。' : '暂时无法找回上次验证，请刷新状态。'
      }
    }
    const proofId = candidateProofLocator(scope.value)
    if (!unresolved.value && proofId && proof.value?.turnId !== proofId) {
      try {
        const turn = requireApiData(await getAssistantModelTurn({
          ...options(),
          path: { turnId: proofId },
          headers: { 'X-Expected-Overview-Scope': scope.value },
        }), '读取候选验证失败')
        if (current !== generation) return
        if (checkProof(turn) && !task.value) {
          task.value = turn
          lastWasCandidate.value = true
        }
      } catch (err) {
        if (current !== generation) return
        const status = problemStatus(err)
        if (status === 401 || status === 403) { invalidate(); failure.value = '当前登录无权读取候选验证。'; return }
        if (status === 404) clearProof()
        else { receiptLookup.value = 'unavailable'; failure.value = '暂时无法读取候选验证，请刷新状态。' }
      }
    }
    if (proof.value && (proof.value.modelConfigRevision !== data.modelConfigRevision
        || !data.allowedModels.some(model => model.modelId === proof.value?.modelId))) clearProof()
    const candidate = pending.value?.candidate?.modelId || (lastWasCandidate.value && task.value?.modelConfigRevision === data.modelConfigRevision ? task.value?.modelId : undefined)
    selected.value = candidate && data.allowedModels.some(model => model.modelId === candidate) ? candidate : data.modelId
    notice.value = message
    if (hasActiveTask.value) schedulePoll()
  } catch (err) {
    if (current === generation) failure.value = errorMessage(err, '暂时无法读取模型设置')
  } finally {
    if (current === generation) busy.value = false
  }
}

function schedulePoll() {
  window.clearTimeout(timer)
  if (hasActiveTask.value && setting.value) timer = window.setTimeout(poll, 1000)
}

async function poll() {
  const current = generation
  const previous = task.value
  if (!previous || !setting.value || !scope.value) return
  try {
    const data = requireApiData(await getAssistantModelTurn({ ...options(), path: { turnId: previous.turnId }, headers: { 'X-Expected-Overview-Scope': scope.value } }), '读取验证结果失败')
    if (current !== generation || previous.turnId !== task.value?.turnId) return
    rememberCheck(data)
    schedulePoll()
  } catch (err) {
    if (current !== generation) return
    if ([401, 403, 404].includes(problemStatus(err) ?? 0)) {
      invalidate()
      task.value = undefined
    }
    failure.value = errorMessage(err, '暂时无法确认验证结果，请刷新状态')
  }
}

async function save() {
  const original = setting.value
  if (!original || !canPromote.value || !proof.value) return
  const current = generation
  busy.value = true
  failure.value = ''
  notice.value = ''
  try {
    const saved = requireApiData(await updateAssistantModelSetting({
      ...options(),
      body: { modelId: selected.value, verifiedTurnId: proof.value.turnId },
      headers: { 'X-Expected-Staff-Session': original.sessionContext, 'X-Expected-Model-Revision': original.modelConfigRevision },
    }), '保存型号失败')
    if (current === generation) {
      clearProof()
      if (lastWasCandidate.value) task.value = undefined
      await load(saved.changed ? '已保存，新受理的任务将使用本次验证的部署。' : '已核对，当前型号与部署均相同。')
    }
  } catch (err) {
    if (current !== generation) return
    const status = problemStatus(err)
    if (status === 409) {
      clearProof()
      if (lastWasCandidate.value) task.value = undefined
    }
    const message = hasProblemCode(err, ['DEPLOYMENT_CHANGED']) ? '部署或型号能力已变更，请重新验证后再保存。'
      : hasProblemCode(err, ['MODEL_VERIFICATION_REQUIRED']) ? '候选验证已失效，请重新验证后再启用。'
      : status === 409 ? '设置已被修改，请核对当前版本后重新选择。'
      : status && status < 500 ? errorMessage(err, '保存失败') : '未收到保存确认，请核对当前设置。'
    await load(message)
  } finally {
    if (current === generation) busy.value = false
  }
}

async function verifyModel(candidate: boolean) {
  const original = setting.value
  if (busy.value || unresolved.value || !original || hasActiveTask.value) return
  if (pending.value && Boolean(pending.value.candidate) !== candidate) return
  if (!pending.value && (candidate ? !original.allowedModels.some(m => m.modelId === selected.value) : !original.currentDiagnosticAvailable)) return
  const current = generation
  busy.value = true
  failure.value = ''
  notice.value = ''
  try {
    const attempt = pending.value ?? { key: newAssistantKey(), candidate: candidate ? { modelId: selected.value, revision: original.modelConfigRevision } : undefined }
    rememberReceipt(scope.value, { key: attempt.key, kind: candidate ? 'candidate' : 'current' })
    pending.value = attempt
    if (candidate) clearProof()
    const data = requireApiData(await createAssistantModelTurn({
      ...options(),
      body: attempt.candidate ? { purpose: 'CANDIDATE_CHECK', modelId: attempt.candidate.modelId } : { purpose: 'MODEL_CHECK' },
      headers: {
        'X-Expected-Staff-Session': identity,
        'Idempotency-Key': attempt.key,
        ...(attempt.candidate ? { 'X-Expected-Model-Revision': attempt.candidate.revision } : {}),
      },
    }), '未能确认任务受理')
    if (current !== generation) return
    lastWasCandidate.value = candidate
    rememberCheck(data)
    pending.value = undefined
    schedulePoll()
  } catch (err) {
    if (current !== generation) return
    const status = problemStatus(err)
    if (status === 401 || status === 403) {
      invalidate()
      task.value = undefined
    }
    const createdKey = Boolean(pending.value)
    if (status && status < 500) { pending.value = undefined; forgetReceipt(scope.value, false) }
    failure.value = createdKey
      ? errorMessage(err, '未能确认受理，可再次点击验证以找回本次任务。')
      : '浏览器未能生成验证任务编号，请重试。'
  } finally {
    if (current === generation) busy.value = false
  }
}

function onVisibility() {
  if (document.visibilityState === 'hidden') invalidate()
  else void load()
}
function refresh() { void load() }
function abandonUnknown() {
  if (receiptLookup.value !== 'not-found') return
  forgetReceipt(scope.value, false); receiptLookup.value = 'idle'; failure.value = ''
  notice.value = '已结束查找。若再次验证，将作为新任务受理。'
}
watch(scope, () => { task.value = undefined; proof.value = undefined; pending.value = undefined; identity = ''; void load() }, { flush: 'sync' })
onMounted(() => {
  refresh()
  document.addEventListener('visibilitychange', onVisibility)
  window.addEventListener('focus', refresh)
  window.addEventListener('blur', invalidate)
})
onUnmounted(() => {
  document.removeEventListener('visibilitychange', onVisibility)
  window.removeEventListener('focus', refresh)
  window.removeEventListener('blur', invalidate)
  window.clearTimeout(expiryTimer)
  invalidate()
})
</script>

<template>
  <main class="model-settings" aria-labelledby="model-settings-title">
    <header class="page-heading">
      <div class="heading-copy">
        <span class="ai-orb" aria-hidden="true" />
        <div>
          <p class="eyebrow">AI 助手</p>
          <h1 id="model-settings-title">模型设置</h1>
        </div>
      </div>
      <div v-if="setting" class="heading-meta">
        <span class="binding-pill" :class="!currentLabel ? 'is-danger' : setting.deploymentBound ? 'is-bound' : 'is-unbound'">
          <span class="pill-dot" aria-hidden="true" />
          {{ !currentLabel ? '当前型号已停用' : setting.deploymentBound ? '部署已绑定' : '待绑定部署' }}
        </span>
      </div>
    </header>

    <div v-if="failure" role="alert" class="status-banner is-danger">
      <svg class="banner-icon" viewBox="0 0 20 20" fill="none" aria-hidden="true">
        <circle cx="10" cy="10" r="7.5" stroke="currentColor" stroke-width="1.8" />
        <path d="M10 6.3v4.4M10 13.5h.01" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" />
      </svg>
      <span class="banner-text">{{ failure }}</span>
      <el-button link type="danger" @click="refresh">刷新状态</el-button>
    </div>

    <div v-if="receiptLookup === 'not-found' && !busy && setting" class="status-banner is-warning" role="status">
      <svg class="banner-icon" viewBox="0 0 20 20" fill="none" aria-hidden="true">
        <path d="M10 3.2L17.2 16H2.8L10 3.2z" stroke="currentColor" stroke-width="1.7" stroke-linejoin="round" />
        <path d="M10 8v3.6M10 14h.01" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" />
      </svg>
      <span class="banner-text">上次请求仍可能已执行。</span>
      <el-button link type="primary" @click="abandonUnknown">结束查找并允许新任务</el-button>
    </div>

    <div v-if="notice" role="status" class="status-banner is-info">
      <svg class="banner-icon" viewBox="0 0 20 20" fill="none" aria-hidden="true">
        <circle cx="10" cy="10" r="7.5" stroke="currentColor" stroke-width="1.8" />
        <path d="M10 9.1v4.2M10 6.6h.01" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" />
      </svg>
      <span class="banner-text">{{ notice }}</span>
    </div>

    <div v-if="busy && !setting" class="loading-card" role="status">
      <span class="pulse-dot" aria-hidden="true" />
      <span>正在读取模型设置…</span>
    </div>

    <PrototypeStatGrid v-if="setting" class="settings-stats" :items="summaryStats" />

    <div v-if="setting" class="settings-grid">
      <div class="settings-column">
        <!-- Card 1: Current Active Model & Impact -->
        <section class="settings-card" aria-labelledby="current-model-heading">
          <div class="card-header">
            <h2 id="current-model-heading">当前使用的型号</h2>
            <p class="version-meta">{{ auth.user?.communityName || '当前小区' }} · 配置版本 {{ setting.modelConfigRevision }}</p>
          </div>

          <div class="active-model-hero">
            <p class="model-name">{{ currentLabel || setting.modelId }}</p>
            <p v-if="!currentLabel" class="inline-callout is-danger" role="status">
              <svg class="banner-icon" viewBox="0 0 20 20" fill="none" aria-hidden="true">
                <circle cx="10" cy="10" r="7.5" stroke="currentColor" stroke-width="1.8" />
                <path d="M10 6.3v4.4M10 13.5h.01" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" />
              </svg>
              <span>当前型号不可用于新任务。</span>
            </p>
            <p v-else-if="!setting.deploymentBound" class="inline-callout is-warning">
              <svg class="banner-icon" viewBox="0 0 20 20" fill="none" aria-hidden="true">
                <path d="M10 3.2L17.2 16H2.8L10 3.2z" stroke="currentColor" stroke-width="1.7" stroke-linejoin="round" />
                <path d="M10 8v3.6M10 14h.01" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" />
              </svg>
              <span>当前设置尚未绑定部署。可重新验证当前型号，再保存本次部署。</span>
            </p>
          </div>

          <div class="impact">
            <h3>本次切换影响什么</h3>
            <div class="impact-grid">
              <div class="impact-card">
                <span class="impact-tag is-affected">新受理任务生效</span>
                <p>本小区新受理的工作对话查询、两步派单 AI 验证和当前型号诊断使用保存后的型号。已排队和运行中的任务沿用原型号。</p>
              </div>
              <div class="impact-card">
                <span class="impact-tag is-unchanged">保持既有规则</span>
                <p>日常待派查询和制度对照直接读取业务数据。客服、工单和催缴业务图使用部署默认型号。</p>
              </div>
            </div>
          </div>
        </section>

        <!-- Card 2: Candidate Model Selection & 2-Step Verification -->
        <section class="settings-card" aria-labelledby="switch-model-heading">
          <div class="card-header">
            <h2 id="switch-model-heading">切换与验证候选型号</h2>
          </div>

          <ol class="step-guide" aria-label="切换步骤">
            <li class="step-item" :class="canPromote ? 'is-done' : 'is-active'">
              <span class="step-badge" aria-hidden="true">{{ canPromote ? '✓' : '1' }}</span>
              <div class="step-copy">
                <strong>验证候选部署</strong>
                <span class="step-desc">用固定工具调用检查连通性与工具能力</span>
              </div>
            </li>
            <li class="step-item" :class="{ 'is-active': canPromote }">
              <span class="step-badge" aria-hidden="true">2</span>
              <div class="step-copy">
                <strong>保存并启用</strong>
                <span class="step-desc">验证通过后 10 分钟内点击保存生效</span>
              </div>
            </li>
          </ol>

          <div v-if="setting.allowedModels.length" class="model-card-grid" role="group" aria-label="候选型号卡片">
            <button
              v-for="model in setting.allowedModels"
              :key="model.modelId"
              type="button"
              class="model-choice-card"
              :class="{ 'is-selected': selected === model.modelId }"
              :disabled="selectionLocked"
              :aria-pressed="selected === model.modelId"
              @click="selected = model.modelId"
            >
              <div class="model-choice-top">
                <span class="model-choice-name">{{ model.displayName }}</span>
                <span
                  v-if="model.modelId === setting.modelId"
                  class="choice-pill is-current"
                >当前生效</span>
                <span
                  v-else-if="proof?.modelId === model.modelId && canPromote"
                  class="choice-pill is-verified"
                >已通过预验</span>
                <span v-else class="choice-pill">{{ modelProfile(model.modelId).badge }}</span>
              </div>
              <span class="model-choice-id">{{ model.modelId }}</span>
              <span class="model-choice-desc">{{ modelProfile(model.modelId).desc }}</span>
            </button>
          </div>

          <div class="field-block">
            <label for="assistant-model">新任务使用的型号</label>
            <select
              id="assistant-model"
              v-model="selected"
              :disabled="selectionLocked"
            >
              <option v-if="!currentLabel" :value="setting.modelId" disabled>{{ setting.modelId }}（当前不可选）</option>
              <option v-for="model in setting.allowedModels" :key="model.modelId" :value="model.modelId">{{ model.displayName }}</option>
            </select>
            <p v-if="!setting.allowedModels.length || (setting.allowedModels.length === 1 && currentLabel)" class="field-hint">
              {{ setting.allowedModels.length ? '当前只有一个可用型号。' : '暂无可选型号。' }}
            </p>
            <p v-if="selected !== setting.modelId" class="field-hint">
              先用固定工具调用验证候选型号。验证通过后可在十分钟内启用。
            </p>
          </div>

          <div v-if="canPromote && proofExpiresText" class="proof-banner" role="status">
            <svg class="banner-icon" viewBox="0 0 20 20" fill="none" aria-hidden="true">
              <circle cx="10" cy="10" r="7.5" stroke="currentColor" stroke-width="1.8" />
              <path d="M6.8 10.2l2.1 2.1 4.4-4.6" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" />
            </svg>
            <span>
              <strong>{{ selectedDisplayName }}</strong> 候选验证已通过，请在 <strong>{{ proofExpiresText }}</strong>（上海）前点击「保存型号」生效。
            </span>
          </div>

          <div class="action-row">
            <el-button
              v-if="setting.allowedModels.some(m => m.modelId === selected) || pending?.candidate"
              :disabled="busy || unresolved || hasActiveTask || (!!pending && !pending.candidate)"
              @click="verifyModel(true)"
            >
              {{ pending?.candidate ? '找回候选验证' : selected === setting.modelId ? '重新验证当前部署' : '验证候选型号' }}
            </el-button>
            <el-button type="primary" :disabled="!canPromote" @click="save">保存型号</el-button>
          </div>

          <p
            v-if="task && (task.verificationExpiresAt || lastWasCandidate)"
            class="task-status"
            :class="'is-' + task.status.toLowerCase()"
            role="status"
          >
            <span v-if="task.status === 'QUEUED' || task.status === 'RUNNING'" class="pulse-dot" aria-hidden="true" />
            <span>{{ statusText[task.status] }} · {{ task.modelId }}<span v-if="task.status === 'FAILED'"> · {{ assistantFailure(task.failureReason) }}</span></span>
          </p>
        </section>
      </div>

      <div class="settings-column settings-aside">
        <!-- Card 3: Current Diagnostic -->
        <section class="settings-card" aria-labelledby="diagnostic-heading">
          <div class="diagnostic-row">
            <div>
              <h2 id="diagnostic-heading">验证当前型号</h2>
              <p class="muted">发送一条固定测试指令，检查当前型号能否正常应答。</p>
            </div>
            <el-button
              :disabled="busy || unresolved || hasActiveTask || !!pending?.candidate || (!setting.currentDiagnosticAvailable && !pending)"
              @click="verifyModel(false)"
            >
              {{ pending && !pending.candidate ? '找回上次验证' : '验证当前型号' }}
            </el-button>
          </div>

          <p
            v-if="task && !lastWasCandidate"
            class="task-status"
            :class="'is-' + task.status.toLowerCase()"
            role="status"
          >
            <span v-if="task.status === 'QUEUED' || task.status === 'RUNNING'" class="pulse-dot" aria-hidden="true" />
            <span>{{ statusText[task.status] }} · {{ task.modelId }} · 版本 {{ task.modelConfigRevision }}<span v-if="task.status === 'FAILED'"> · {{ assistantFailure(task.failureReason) }}</span></span>
          </p>
        </section>

        <!-- Card 3b: Runtime model readiness (read-only) -->
        <section class="settings-card" aria-labelledby="runtime-readiness-heading">
          <div class="card-header">
            <h2 id="runtime-readiness-heading">运行时模型配置</h2>
            <p class="version-meta">只读 · 不发包、不消耗 token</p>
          </div>

          <div v-if="runtimeLoading && !runtimeStatus" class="runtime-placeholder" role="status">
            <span class="pulse-dot" aria-hidden="true" />
            <span>正在读取 Runtime 状态…</span>
          </div>
          <p v-else-if="runtimeFailure" class="inline-callout is-warning" role="status">
            <span>{{ runtimeFailure }}</span>
          </p>
          <template v-else-if="runtimeStatus">
            <div class="runtime-status-line">
              <span class="choice-pill" :class="runtimeTone">{{ runtimeStateText }}</span>
              <span class="version-meta">预检 {{ runtimeCheckedAt }}</span>
            </div>
            <dl class="runtime-grid">
              <div><dt>统一网关</dt><dd>{{ runtimeStatus.model.gatewayEnabled === false ? '已关闭' : '已开启' }}</dd></div>
              <div><dt>网关主机</dt><dd>{{ runtimeStatus.model.gatewayHost || '未配置' }}</dd></div>
              <div><dt>当前模型</dt><dd>{{ runtimeStatus.model.configuredModel || '未配置' }}</dd></div>
              <div><dt>目录匹配</dt><dd>{{ runtimeStatus.model.catalogMatch ? '已匹配' : '未匹配' }}</dd></div>
              <div><dt>型号状态</dt><dd>{{ runtimeStatus.model.state || '不可用' }}</dd></div>
              <div><dt>工具能力</dt><dd>{{ runtimeStatus.model.supportsTools ? '支持' : '不支持' }}</dd></div>
              <div><dt>最大输出</dt><dd>{{ runtimeStatus.model.maxOutputTokens ?? '未知' }}</dd></div>
              <div><dt>模型密钥</dt><dd>{{ runtimeStatus.model.keyConfigured ? '已配置' : '未配置' }}</dd></div>
              <div><dt>部署指纹</dt><dd class="fingerprint">{{ runtimeStatus.model.deploymentFingerprint || '未生成' }}</dd></div>
            </dl>
            <p v-if="runtimeStatus.model.failureCode" class="inline-callout is-warning" role="status">
              <span><strong>{{ runtimeStatus.model.failureCode }}</strong> · {{ runtimeFailureHint }}</span>
            </p>
          </template>
          <p v-else class="muted">运行时状态尚未就绪，请刷新。</p>
        </section>

        <!-- Card 4: Evaluation Comparison -->
        <section class="settings-card" aria-labelledby="evidence-heading">
          <div class="card-header">
            <h2 id="evidence-heading">型号评测参考</h2>
          </div>
          <p class="muted evidence-intro">基于公开合成题的收费口径与派单工具决策表现，供切换型号前参考，不发起在线计费请求。</p>
          <StaffModelEvidence />
        </section>

        <!-- Card 5: Operational Guardrails -->
        <section class="settings-card" aria-labelledby="guardrails-heading">
          <div class="card-header">
            <h2 id="guardrails-heading">运行治理与安全边界</h2>
          </div>
          <ul class="guardrail-list">
            <li v-for="item in guardrails" :key="item.title" class="guardrail-item">
              <span class="guardrail-icon" aria-hidden="true">
                <svg viewBox="0 0 20 20" fill="none">
                  <path d="M10 3l6 2.4v4.4c0 3.7-2.5 6.4-6 7.4-3.5-1-6-3.7-6-7.4V5.4L10 3z" stroke="currentColor" stroke-width="1.6" stroke-linejoin="round" />
                  <path d="M7.5 10.1l1.7 1.7 3.5-3.6" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round" />
                </svg>
              </span>
              <div>
                <strong>{{ item.title }}</strong>
                <p>{{ item.desc }}</p>
              </div>
            </li>
          </ul>
        </section>
      </div>
    </div>
  </main>
</template>

<style scoped>
.model-settings {
  width: 100%;
}

.page-heading {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: var(--spacing-3);
  margin-bottom: var(--spacing-4);
}

.heading-copy {
  display: flex;
  align-items: center;
  gap: var(--spacing-3);
}

.ai-orb {
  display: inline-block;
  width: 36px;
  height: 36px;
  border-radius: var(--radius-pill);
  background: linear-gradient(135deg, var(--color-brand-600), var(--color-ai-500));
  flex-shrink: 0;
  box-shadow: var(--shadow-sm);
}

.eyebrow {
  margin: 0 0 2px;
  font-size: 0.8rem;
  font-weight: 600;
  color: var(--color-ai-600);
}

.page-heading h1 {
  margin: 0;
  font-size: clamp(1.375rem, 2.6vw, 1.75rem);
  line-height: 1.25;
  color: var(--color-text-primary);
}

.binding-pill {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 4px 12px;
  border-radius: var(--radius-pill);
  font-size: 0.8rem;
  font-weight: 600;
}

.binding-pill.is-bound {
  background: var(--color-success-soft);
  color: var(--color-success-text);
}

.binding-pill.is-unbound {
  background: var(--color-warning-soft);
  color: var(--color-warning-text);
}

.binding-pill.is-danger {
  background: var(--color-danger-soft);
  color: var(--color-danger-text);
}

.pill-dot {
  width: 7px;
  height: 7px;
  border-radius: var(--radius-pill);
  background: currentColor;
}

.status-banner {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: var(--spacing-2);
  margin-bottom: var(--spacing-3);
  padding: var(--spacing-3) var(--spacing-4);
  border-radius: var(--radius-sm);
  border: 1px solid transparent;
  font-size: 0.875rem;
}

.status-banner.is-danger {
  background: var(--color-danger-soft);
  border-color: var(--color-danger);
  color: var(--color-danger-text);
}

.status-banner.is-warning {
  background: var(--color-warning-soft);
  border-color: var(--color-warning);
  color: var(--color-warning-text);
}

.status-banner.is-info {
  background: var(--color-brand-50);
  border-color: var(--color-brand-200);
  color: var(--color-brand-700);
}

.banner-icon {
  width: 17px;
  height: 17px;
  flex-shrink: 0;
}

.banner-text {
  flex: 1 1 auto;
  min-width: 0;
  overflow-wrap: anywhere;
}

.loading-card {
  display: flex;
  align-items: center;
  gap: var(--spacing-2);
  padding: var(--spacing-5);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-md);
  background: var(--color-surface);
  color: var(--color-text-secondary);
  font-size: 0.9rem;
}

.settings-grid {
  display: grid;
  grid-template-columns: minmax(0, 1fr);
  gap: var(--spacing-4);
  align-items: start;
}

@media (min-width: 1180px) {
  .settings-grid {
    grid-template-columns: minmax(0, 1.35fr) minmax(380px, 1fr);
  }
}

.settings-column {
  display: flex;
  flex-direction: column;
  gap: var(--spacing-4);
  min-width: 0;
}

.settings-card {
  padding: clamp(18px, 3vw, 24px);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-md);
  background: var(--color-surface);
  box-shadow: var(--shadow-sm);
  min-width: 0;
}

.card-header {
  display: flex;
  flex-wrap: wrap;
  align-items: baseline;
  justify-content: space-between;
  gap: var(--spacing-2);
  margin-bottom: var(--spacing-4);
}

h2 {
  display: inline-flex;
  align-items: center;
  margin: 0;
  font-size: 1.05rem;
  font-weight: 600;
  color: var(--color-text-primary);
}

h2::before {
  content: '';
  display: inline-block;
  width: 4px;
  height: 18px;
  margin-right: var(--spacing-2);
  border-radius: var(--radius-pill);
  background: var(--color-brand-600);
}

.version-meta {
  margin: 0;
  font-size: 0.84rem;
  color: var(--color-text-secondary);
  font-variant-numeric: tabular-nums;
}

.active-model-hero {
  padding: var(--spacing-4);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-sm);
  background: var(--color-surface-soft);
}

.model-name {
  margin: 0;
  font-size: clamp(1.25rem, 2.5vw, 1.55rem);
  font-weight: 700;
  color: var(--color-text-primary);
  overflow-wrap: anywhere;
}

.inline-callout {
  display: flex;
  align-items: flex-start;
  gap: var(--spacing-2);
  margin: var(--spacing-3) 0 0;
  padding: var(--spacing-2) var(--spacing-3);
  border-radius: var(--radius-sm);
  font-size: 0.85rem;
  line-height: 1.55;
}

.inline-callout.is-warning {
  background: var(--color-warning-soft);
  color: var(--color-warning-text);
}

.inline-callout.is-danger {
  background: var(--color-danger-soft);
  color: var(--color-danger-text);
}

.impact {
  margin-top: var(--spacing-4);
}

.impact h3 {
  margin: 0 0 var(--spacing-2);
  font-size: 0.92rem;
  font-weight: 600;
  color: var(--color-text-primary);
}

.impact-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(240px, 1fr));
  gap: var(--spacing-3);
}

.impact-card {
  padding: var(--spacing-3) var(--spacing-4);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-sm);
  background: var(--color-surface-soft);
}

.impact-card p {
  margin: var(--spacing-2) 0 0;
  font-size: 0.85rem;
  line-height: 1.6;
  color: var(--color-text-regular);
}

.impact-tag {
  display: inline-block;
  padding: 2px 9px;
  border-radius: var(--radius-pill);
  font-size: 0.74rem;
  font-weight: 600;
}

.impact-tag.is-affected {
  background: var(--color-brand-50);
  color: var(--color-brand-700);
}

.impact-tag.is-unchanged {
  background: var(--color-surface);
  border: 1px solid var(--color-border);
  color: var(--color-text-secondary);
}

.step-guide {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(220px, 1fr));
  gap: var(--spacing-3);
  list-style: none;
  margin: 0 0 var(--spacing-4);
  padding: 0;
}

.step-item {
  display: flex;
  align-items: flex-start;
  gap: var(--spacing-3);
  padding: var(--spacing-3);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-sm);
  background: var(--color-surface-soft);
}

.step-item.is-active {
  border-color: var(--color-brand-200);
  background: var(--color-brand-50);
}

.step-item.is-done {
  border-color: var(--color-success);
  background: var(--color-success-soft);
}

.step-badge {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 24px;
  height: 24px;
  border-radius: var(--radius-pill);
  background: var(--color-border-strong);
  color: var(--color-text-primary);
  font-size: 0.8rem;
  font-weight: 700;
  flex-shrink: 0;
}

.step-item.is-active .step-badge {
  background: var(--color-brand-600);
  color: var(--color-surface);
}

.step-item.is-done .step-badge {
  background: var(--color-success);
  color: var(--color-surface);
}

.step-copy {
  min-width: 0;
}

.step-copy strong {
  display: block;
  font-size: 0.875rem;
  color: var(--color-text-primary);
}

.step-desc {
  display: block;
  margin-top: 2px;
  font-size: 0.78rem;
  color: var(--color-text-secondary);
}

.field-block label {
  display: block;
  font-size: 0.875rem;
  font-weight: 600;
  color: var(--color-text-primary);
  margin: 0 0 var(--spacing-2);
}

.field-block select {
  display: block;
  width: min(100%, 28rem);
  min-height: 44px;
  padding: 0 var(--spacing-3);
  font: inherit;
  color: var(--color-text-primary);
  background: var(--color-surface);
  border: 1px solid var(--color-border-strong);
  border-radius: var(--radius-sm);
}

.field-block select:focus-visible {
  outline: 2px solid var(--color-brand-600);
  outline-offset: 2px;
}

.field-hint,
.muted {
  margin: var(--spacing-2) 0 0;
  font-size: 0.84rem;
  line-height: 1.6;
  color: var(--color-text-secondary);
}

.proof-banner {
  display: flex;
  align-items: flex-start;
  gap: var(--spacing-2);
  margin-top: var(--spacing-4);
  padding: var(--spacing-3);
  border: 1px solid var(--color-success);
  border-radius: var(--radius-sm);
  background: var(--color-success-soft);
  color: var(--color-success-text);
  font-size: 0.86rem;
  line-height: 1.55;
}

.action-row {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: var(--spacing-3);
  margin-top: var(--spacing-4);
}

.action-row :deep(.el-button + .el-button) {
  margin-left: 0;
}

.task-status {
  display: flex;
  align-items: center;
  gap: var(--spacing-2);
  margin: var(--spacing-3) 0 0;
  padding: var(--spacing-2) var(--spacing-3);
  border-radius: var(--radius-sm);
  font-size: 0.85rem;
  line-height: 1.5;
  font-variant-numeric: tabular-nums;
  overflow-wrap: anywhere;
}

.task-status.is-queued,
.task-status.is-running {
  background: var(--color-ai-50);
  color: var(--color-ai-600);
}

.task-status.is-succeeded {
  background: var(--color-success-soft);
  color: var(--color-success-text);
}

.task-status.is-failed {
  background: var(--color-danger-soft);
  color: var(--color-danger-text);
}

.diagnostic-row {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: var(--spacing-3);
}

.settings-stats {
  margin-bottom: var(--spacing-4);
}

.model-card-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(220px, 1fr));
  gap: var(--spacing-3);
  margin-bottom: var(--spacing-4);
}

.model-choice-card {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 5px;
  padding: var(--spacing-3) var(--spacing-4);
  border: 1px solid var(--color-border-strong);
  border-radius: var(--radius-sm);
  background: var(--color-surface);
  text-align: left;
  font: inherit;
  cursor: pointer;
  transition: border-color var(--duration-interaction), background-color var(--duration-interaction), box-shadow var(--duration-interaction);
}

.model-choice-card:hover:not(:disabled) {
  border-color: var(--color-brand-500);
  background: var(--color-surface-soft);
}

.model-choice-card.is-selected {
  border-color: var(--color-brand-600);
  background: var(--color-brand-50);
  box-shadow: 0 0 0 1px var(--color-brand-600);
}

.model-choice-card:disabled {
  opacity: 0.6;
  cursor: default;
}

.model-choice-card:focus-visible {
  outline: 2px solid var(--color-brand-600);
  outline-offset: 2px;
}

.model-choice-top {
  display: flex;
  width: 100%;
  align-items: center;
  justify-content: space-between;
  gap: var(--spacing-2);
}

.model-choice-name {
  font-size: 0.95rem;
  font-weight: 700;
  color: var(--color-text-primary);
}

.model-choice-id {
  padding: 1px 7px;
  border-radius: var(--radius-sm);
  background: var(--color-surface-soft);
  border: 1px solid var(--color-border);
  font-size: 0.74rem;
  color: var(--color-text-secondary);
}

.model-choice-desc {
  font-size: 0.8rem;
  line-height: 1.5;
  color: var(--color-text-secondary);
}

.choice-pill {
  padding: 2px 8px;
  border-radius: var(--radius-pill);
  background: var(--color-surface-soft);
  border: 1px solid var(--color-border);
  color: var(--color-text-secondary);
  font-size: 0.72rem;
  font-weight: 600;
  flex-shrink: 0;
}

.choice-pill.is-current {
  border-color: transparent;
  background: var(--color-success-soft);
  color: var(--color-success-text);
}

.choice-pill.is-verified {
  border-color: transparent;
  background: var(--color-ai-50);
  color: var(--color-ai-600);
}

.choice-pill.is-success {
  border-color: transparent;
  background: var(--color-success-soft);
  color: var(--color-success-text);
}

.choice-pill.is-warning {
  border-color: transparent;
  background: var(--color-warning-soft);
  color: var(--color-warning-text);
}

.choice-pill.is-danger {
  border-color: transparent;
  background: var(--color-danger-soft);
  color: var(--color-danger-text);
}

.runtime-status-line {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--spacing-2);
  margin-bottom: var(--spacing-3);
  flex-wrap: wrap;
}

.runtime-status-line .version-meta {
  margin: 0;
}

.runtime-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: var(--spacing-2) var(--spacing-3);
  margin: 0;
}

.runtime-grid dt {
  margin: 0 0 2px;
  font-size: 0.74rem;
  color: var(--color-text-secondary);
}

.runtime-grid dd {
  margin: 0;
  font-size: 0.84rem;
  color: var(--color-text-primary);
  overflow-wrap: anywhere;
}

.runtime-grid .fingerprint {
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  font-size: 0.7rem;
  line-height: 1.45;
}

.runtime-placeholder {
  display: flex;
  align-items: center;
  gap: var(--spacing-2);
  color: var(--color-text-secondary);
  font-size: 0.84rem;
}

.guardrail-list {
  list-style: none;
  margin: 0;
  padding: 0;
  display: flex;
  flex-direction: column;
  gap: var(--spacing-3);
}

.guardrail-item {
  display: flex;
  align-items: flex-start;
  gap: var(--spacing-3);
  padding: var(--spacing-3);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-sm);
  background: var(--color-surface-soft);
}

.guardrail-icon {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 30px;
  height: 30px;
  border-radius: var(--radius-sm);
  background: var(--color-brand-50);
  color: var(--color-brand-600);
  flex-shrink: 0;
}

.guardrail-icon svg {
  width: 17px;
  height: 17px;
}

.guardrail-item strong {
  display: block;
  font-size: 0.86rem;
  color: var(--color-text-primary);
}

.guardrail-item p {
  margin: 3px 0 0;
  font-size: 0.8rem;
  line-height: 1.55;
  color: var(--color-text-secondary);
}

.evidence-intro {
  margin: 0 0 var(--spacing-3);
}

.pulse-dot {
  width: 8px;
  height: 8px;
  border-radius: var(--radius-pill);
  background: var(--color-ai-500);
  flex-shrink: 0;
  animation: model-pulse 1.2s ease-in-out infinite;
}

@keyframes model-pulse {
  0%, 100% { opacity: 0.35; transform: scale(0.85); }
  50% { opacity: 1; transform: scale(1.15); }
}
</style>
