<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import {
  createAssistantModelTurn, findAssistantModelTurnReceipt, getAssistantModelSetting, getAssistantModelTurn,
  updateAssistantModelSetting, type AssistantModelSetting, type AssistantModelTurn,
} from '@property-agent/api-client'
import { useAuthStore } from '@/stores/auth'
import { errorMessage, hasProblemCode, problemStatus, requireApiData } from '@/shared/api/errors'
import { assistantFailure, assistantRequest, newAssistantKey } from './assistantRequests'
import { candidateProofLocator, forgetCandidateProof, forgetReceipt, rememberCandidateProof,
  rememberReceipt, savedReceipt, type ReceiptLookup } from './assistantReceipt'
import StaffModelEvidence from './StaffModelEvidence.vue'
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
  rememberCandidateProof(owner,turn.turnId)
  proof.value = turn
  expiryTimer = window.setTimeout(() => {
    if (scope.value === owner && proof.value?.turnId === turn.turnId) clearProof()
  }, remaining)
  return true
}
function rememberCheck(turn: AssistantModelTurn) {
  task.value = turn
  if (turn.verificationExpiresAt) checkProof(turn)
  if (turn.status === 'FAILED' || turn.status === 'SUCCEEDED') forgetReceipt(scope.value,false)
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
    receiptLookup.value = 'idle'
    const saved = savedReceipt(scope.value,false)
    if (saved && !pending.value && !task.value) {
      receiptLookup.value = 'unavailable'
      try {
        const receipt=requireApiData(await findAssistantModelTurnReceipt({...options(),path:{requestKey:saved.key},
          headers:{'X-Expected-Overview-Scope':scope.value}}),'未能读取上次受理回执')
        if (current !== generation) return
        const turn=requireApiData(await getAssistantModelTurn({...options(),path:{turnId:receipt.turnId},
          headers:{'X-Expected-Overview-Scope':scope.value}}),'读取上次验证失败')
        if (current !== generation) return
        lastWasCandidate.value = saved.kind === 'candidate'
        rememberCheck(turn)
        receiptLookup.value = 'idle'
      } catch (err) {
        if (current !== generation) return
        const status=problemStatus(err)
        if ([401,403].includes(status ?? 0)) { invalidate(); failure.value='当前登录无权读取上次验证。'; return }
        if (status===404) receiptLookup.value='not-found'
        failure.value = status===404 ? '尚未找到上次验证回执，可刷新状态再次核对。' : '暂时无法找回上次验证，请刷新状态。'
      }
    }
    const proofId = candidateProofLocator(scope.value)
    if (!unresolved.value && proofId && proof.value?.turnId !== proofId) {
      try {
        const turn = requireApiData(await getAssistantModelTurn({...options(),path:{turnId:proofId},
          headers:{'X-Expected-Overview-Scope':scope.value}}),'读取候选验证失败')
        if (current !== generation) return
        if (checkProof(turn) && !task.value) {
          task.value=turn
          lastWasCandidate.value=true
        }
      } catch (err) {
        if (current !== generation) return
        const status=problemStatus(err)
        if (status===401 || status===403) { invalidate(); failure.value='当前登录无权读取候选验证。'; return }
        if (status===404) clearProof()
        else { receiptLookup.value='unavailable'; failure.value='暂时无法读取候选验证，请刷新状态。' }
      }
    }
    if (proof.value && (proof.value.modelConfigRevision !== data.modelConfigRevision ||
        !data.allowedModels.some(model => model.modelId === proof.value?.modelId))) clearProof()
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
    const saved = requireApiData(await updateAssistantModelSetting({ ...options(), body: { modelId: selected.value, verifiedTurnId: proof.value.turnId },
      headers: { 'X-Expected-Staff-Session': original.sessionContext, 'X-Expected-Model-Revision': original.modelConfigRevision } }), '保存型号失败')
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
    rememberReceipt(scope.value,{key:attempt.key,kind:candidate?'candidate':'current'})
    pending.value = attempt
    if (candidate) clearProof()
    const data = requireApiData(await createAssistantModelTurn({ ...options(),
      body: attempt.candidate ? { purpose: 'CANDIDATE_CHECK', modelId: attempt.candidate.modelId } : { purpose: 'MODEL_CHECK' },
      headers: { 'X-Expected-Staff-Session': identity, 'Idempotency-Key': attempt.key,
        ...(attempt.candidate ? { 'X-Expected-Model-Revision': attempt.candidate.revision } : {}) },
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
    if (status && status < 500) { pending.value = undefined; forgetReceipt(scope.value,false) }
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
  if (receiptLookup.value!=='not-found') return
  forgetReceipt(scope.value,false); receiptLookup.value='idle'; failure.value=''
  notice.value='已结束查找。若再次验证，将作为新任务受理。'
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
  <div class="model-settings">
    <header class="page-heading"><div><p>AI 助手</p><h1>模型设置</h1></div></header>
    <p v-if="failure" role="alert" class="failure">{{ failure }} <el-button link @click="refresh">刷新状态</el-button></p>
    <p v-if="receiptLookup==='not-found' && !busy && setting">上次请求仍可能已执行。<el-button link @click="abandonUnknown">结束查找并允许新任务</el-button></p>
    <p v-if="notice" role="status">{{ notice }}</p>
    <p v-if="busy && !setting" role="status">正在读取模型设置…</p>
    <section v-if="setting" class="settings-section">
      <h2>当前使用的型号</h2>
      <p class="model-name">{{ currentLabel || setting.modelId }}</p>
      <p class="muted">{{ auth.user?.communityName || '当前小区' }} · 配置版本 {{ setting.modelConfigRevision }}</p>
      <p v-if="!setting.deploymentBound" class="muted">当前设置尚未绑定部署。可重新验证当前型号，再保存本次部署。</p>
      <div class="impact">
        <h3>本次切换影响什么</h3>
        <p>本小区新受理的工作对话查询、两步派单 AI 验证和当前型号诊断使用保存后的型号。已排队和运行中的任务沿用原型号。</p>
        <p>日常待派查询和制度对照直接读取业务数据。客服、工单和催缴业务图使用部署默认型号。</p>
      </div>
      <p v-if="!currentLabel" role="status">当前型号不可用于新任务。</p>
      <StaffModelEvidence />
      <label for="assistant-model">新任务使用的型号</label>
      <select id="assistant-model" v-model="selected" :disabled="busy || hasActiveTask || !!pending || !setting.allowedModels.length">
        <option v-if="!currentLabel" :value="setting.modelId" disabled>{{ setting.modelId }}（当前不可选）</option>
        <option v-for="model in setting.allowedModels" :key="model.modelId" :value="model.modelId">{{ model.displayName }}</option>
      </select>
      <p v-if="!setting.allowedModels.length || (setting.allowedModels.length === 1 && currentLabel)" class="muted">{{ setting.allowedModels.length ? '当前只有一个可用型号。' : '暂无可选型号。' }}</p>
      <p v-if="selected !== setting.modelId" class="muted">先用固定工具调用验证候选型号。验证通过后可在十分钟内启用。</p>
      <el-button v-if="setting.allowedModels.some(m => m.modelId === selected) || pending?.candidate" :disabled="busy || unresolved || hasActiveTask || (!!pending && !pending.candidate)" @click="verifyModel(true)">{{ pending?.candidate ? '找回候选验证' : selected === setting.modelId ? '重新验证当前部署' : '验证候选型号' }}</el-button>
      <el-button type="primary" :disabled="!canPromote" @click="save">保存型号</el-button>
      <p v-if="task && (task.verificationExpiresAt || lastWasCandidate)" role="status">
        {{ statusText[task.status] }} · {{ task.modelId }}<span v-if="task.status === 'FAILED'"> · {{ assistantFailure(task.failureReason) }}</span>
      </p>
      <hr>
      <h2>验证当前型号</h2>
      <p class="muted">发送一条固定测试指令，检查当前型号能否正常应答。</p>
      <el-button :disabled="busy || unresolved || hasActiveTask || !!pending?.candidate || (!setting.currentDiagnosticAvailable && !pending)" @click="verifyModel(false)">{{ pending && !pending.candidate ? '找回上次验证' : '验证当前型号' }}</el-button>
      <p v-if="task && !lastWasCandidate" role="status">{{ statusText[task.status] }} · {{ task.modelId }} · 版本 {{ task.modelConfigRevision }}<span v-if="task.status === 'FAILED'"> · {{ assistantFailure(task.failureReason) }}</span></p>
    </section>
  </div>
</template>

<style scoped>
.model-settings { max-width: 48rem; }
.settings-section { padding: clamp(16px, 3vw, 32px); border: 1px solid var(--color-border); background: white; border-radius: 10px; }
h2 { font-size: 1.1rem; margin: 0 0 12px; }
.impact h3 { font-size: 1rem; margin: 16px 0 4px; }
.impact p { margin: 4px 0; line-height: 1.6; color: var(--color-text-regular); }
.model-name { font-size: 1.5rem; margin: 0; font-weight: 600; overflow-wrap: anywhere; }
.muted { color: var(--color-text-secondary); line-height: 1.6; }
label { display: block; font-weight: 600; margin: 20px 0 8px; }
select { display: block; width: min(100%, 22rem); min-height: 44px; padding: 0 10px; font: inherit; border: 1px solid var(--color-border-strong); border-radius: 4px; }
hr { border: 0; border-top: 1px solid var(--color-border); margin: 28px 0; }
.failure { color: var(--el-color-danger); }
</style>
