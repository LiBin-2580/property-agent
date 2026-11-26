<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import { RouterLink } from 'vue-router'
import {
  createDispatchAdviceTurn, findDispatchAdviceReceipt, getDispatchAdviceContext, getDispatchAdviceTurn,
  type DispatchAdviceContext, type DispatchAdviceTurn,
} from '@property-agent/api-client'
import { errorMessage, problemStatus, requireApiData } from '@/shared/api/errors'
import { staffSessionScope } from '@/shared/api/sessionScope'
import { useAuthStore } from '@/stores/auth'
import { assistantFailure, assistantRequest, newAssistantKey } from './assistantRequests'
import { forgetReceipt, rememberReceipt, savedReceipt, type ReceiptLookup } from './assistantReceipt'

const auth = useAuthStore()
const scope = computed(() => auth.user && auth.hasAnyRole(['ROLE-001','ROLE-002']) ? staffSessionScope(auth.user) : '')
const context = ref<DispatchAdviceContext>()
const result = ref<DispatchAdviceTurn>()
const error = ref('')
const submitting = ref(false)
const reading = ref(false)
const pendingKey = ref('')
const receiptLookup = ref<ReceiptLookup>('idle')
const unresolved = computed(() => receiptLookup.value !== 'idle')
const runId = ref('')
const active = computed(() => result.value?.status === 'RUNNING' || result.value?.status === 'QUEUED')
let identity = ''
let timer: number | undefined
let controller = new window.AbortController()
// Only an opaque Run locator survives a reload. Every read is authorized by Java.
function remember(id: string) {
  runId.value = id
  try {
    const key = 'dispatch-advice:' + scope.value
    if (id) window.sessionStorage.setItem(key, id)
    else window.sessionStorage.removeItem(key)
  } catch { /* Storage can be unavailable in restricted browser sessions. */ }
}
function resetView() {
  controller.abort()
  controller = new window.AbortController()
  window.clearTimeout(timer)
  context.value = undefined
  result.value = undefined
  reading.value = false
  submitting.value = false
  error.value = ''
}
async function readTurn(signal: typeof controller.signal) {
  const id = runId.value
  if (!id || !scope.value || !context.value || signal.aborted) return
  try {
    const turn = requireApiData(await getDispatchAdviceTurn({
      ...assistantRequest(signal), path: { turnId: id }, headers: { 'X-Expected-Overview-Scope': scope.value },
    }), '读取派单建议失败')
    if (signal.aborted || id !== runId.value) return
    result.value = turn
    if (!pendingKey.value && (turn.status==='SUCCEEDED' || turn.status==='FAILED')) forgetReceipt(scope.value,true)
    window.clearTimeout(timer)
    if (active.value || turn.status === 'SUCCEEDED') {
      timer = window.setTimeout(() => {
        if (signal.aborted || id !== runId.value) return
        if (!active.value) result.value = undefined
        void readTurn(signal)
      }, active.value ? 1000 : 20000)
    }
  } catch (err) {
    if (signal.aborted || id !== runId.value) return
    result.value = undefined
    const status = problemStatus(err)
    if (status === 404) remember('')
    if (status === 401 || status === 403) resetView()
    error.value = errorMessage(err, '暂时无法读取任务，请刷新状态。')
  }
}
async function refresh() {
  resetView()
  if (!scope.value || document.visibilityState === 'hidden') return
  const signal = controller.signal
  reading.value = true
  try {
    const value = requireApiData(await getDispatchAdviceContext({
      ...assistantRequest(signal), headers: { 'X-Expected-Overview-Scope': scope.value },
    }), '读取当前账号权限失败')
    if (signal.aborted) return
    if (identity !== value.sessionContext) pendingKey.value = ''
    identity = value.sessionContext
    context.value = value
    receiptLookup.value = 'idle'
    const receipt=savedReceipt(scope.value,true)
    if (receipt && !pendingKey.value) {
      receiptLookup.value='unavailable'
      try {
        const found=requireApiData(await findDispatchAdviceReceipt({...assistantRequest(signal),
          path:{requestKey:receipt.key},headers:{'X-Expected-Overview-Scope':scope.value}}),'读取受理编号失败')
        if (signal.aborted) return
        remember(found.turnId); receiptLookup.value='idle'
      } catch (e) {
        if (signal.aborted) return
        const status=problemStatus(e)
        if ([401,403].includes(status ?? 0)) resetView()
        if (status===404) receiptLookup.value='not-found'
        error.value=status===404 ? '尚未找到上次查询回执，请刷新状态再次核对。' : '暂时无法找回上次查询。'
        return
      }
    }
    if (!runId.value) {
      try { runId.value = window.sessionStorage.getItem('dispatch-advice:' + scope.value) || '' } catch { /* In-memory locator still works. */ }
    }
    if (runId.value) await readTurn(signal)
  } catch (err) {
    if (!signal.aborted) error.value = errorMessage(err, '读取当前账号权限失败，请刷新状态。')
  } finally {
    if (!signal.aborted) reading.value = false
  }
}
async function start() {
  if (!context.value || unresolved.value || (!context.value.enabled && !pendingKey.value) || reading.value || submitting.value || active.value || (runId.value && !result.value && !pendingKey.value)) return
  const signal = controller.signal
  submitting.value = true
  error.value = ''
  try {
    const key = pendingKey.value || newAssistantKey()
    rememberReceipt(scope.value,{key,kind:'advice'})
    pendingKey.value = key
    remember('')
    result.value = undefined
    const turn = requireApiData(await createDispatchAdviceTurn({
      ...assistantRequest(signal), headers: { 'X-Expected-Staff-Session': identity, 'Idempotency-Key': pendingKey.value },
    }), '未能确认受理')
    if (signal.aborted) return
    pendingKey.value = ''
    window.clearTimeout(timer)
    remember(turn.turnId)
    result.value = turn
    await readTurn(signal)
  } catch (err) {
    if (signal.aborted) return
    const status = problemStatus(err)
    if (status && status < 500) { pendingKey.value = ''; forgetReceipt(scope.value,true) }
    if (status === 401 || status === 403) resetView()
    error.value = errorMessage(err, pendingKey.value ? '未能确认是否受理，可按原编号找回任务。' : '未能发起查询，请重试。')
  } finally {
    if (!signal.aborted) submitting.value = false
  }
}
function visibility() { if (document.visibilityState === 'hidden') resetView(); else void refresh() }
watch(scope, () => { runId.value = ''; pendingKey.value = ''; identity = ''; void refresh() }, { flush: 'sync' })
onMounted(() => {
  void refresh()
  window.addEventListener('blur', resetView)
  window.addEventListener('focus', refresh)
  document.addEventListener('visibilitychange', visibility)
})
onUnmounted(() => {
  window.removeEventListener('blur', resetView)
  window.removeEventListener('focus', refresh)
  document.removeEventListener('visibilitychange', visibility)
  resetView()
})
</script>

<template>
  <main class="dispatch-advice">
    <header class="page-heading"><div><p>AI 助手</p><h1>派单建议</h1></div></header>
    <section class="advice-panel">
      <h2>待派工单与维修候选人</h2>
      <p>先查本小区的待派工单。有待派工单时，再查询可参与派单的维修人员。</p>
      <p v-if="reading && !context" role="status">正在核对当前账号…</p>
      <p v-if="context && !context.enabled" role="status">当前小区尚未启用派单建议。</p>
      <el-button type="primary" :disabled="unresolved || !context || (!context.enabled && !pendingKey) || active || reading || submitting || (!!runId && !result && !pendingKey)" @click="start">
        {{ pendingKey ? '找回本次查询' : '查询派单建议' }}
      </el-button>
      <p v-if="error" role="alert">{{ error }} <el-button link @click="refresh">刷新状态</el-button></p>
      <p v-if="receiptLookup==='not-found' && context && !reading">上次请求仍可能已执行。<el-button link @click="forgetReceipt(scope,true); receiptLookup='idle'; error=''; remember('')">结束查找并允许新任务</el-button></p>
      <div v-if="result" class="advice-result">
        <h2>本次查询</h2>
        <p v-if="active" role="status">{{ result.phase === 'SELECT_NEXT' ? '已读取待派状态，正在决定下一步…' : '正在核对待派工单…' }}</p>
        <p v-else-if="result.status === 'FAILED'" role="alert">{{ assistantFailure(result.failureReason) }}</p>
        <template v-else-if="result.status === 'SUCCEEDED'">
          <p v-if="result.hasPendingAssignment === false">查询时没有待派工单。</p>
          <p v-if="result.hasPendingAssignment === false && result.currentHasPendingAssignment === true">当前已有新的待派工单，可重新查询。</p>
          <p v-if="result.hasPendingAssignment && result.currentHasPendingAssignment === false">查询时有待派工单，目前已无待派工单。</p>
          <p v-if="result.candidateLookupStatus === 'SKIPPED_QUEUE_CLEARED' && result.currentHasPendingAssignment">读取候选前待派工单已清空，现在又有新的待派工单。请重新查询。</p>
          <template v-if="result.hasPendingAssignment && result.currentHasPendingAssignment && result.candidateNames">
            <h3>当前可参与派单的人员</h3>
            <ul v-if="result.candidateNames.length"><li v-for="(name, i) in result.candidateNames" :key="i">{{ name }}</li></ul>
            <p v-else>已核对的候选中，目前没有可参与派单的人员。</p>
          </template>
          <RouterLink to="/admin/work-orders">打开工单管理</RouterLink>
        </template>
        <p class="binding">{{ result.modelId }} · 配置版本 {{ result.modelConfigRevision }}</p>
      </div>
    </section>
  </main>
</template>

<style scoped>
.dispatch-advice { max-width: 48rem; }
.advice-panel { padding: clamp(16px, 3vw, 32px); border: 1px solid var(--color-border); border-radius: 10px; background: white; }
h2 { font-size: 1.12rem; margin: 0 0 12px; }
h3 { font-size: 1rem; }
p { line-height: 1.6; }
.advice-result { margin-top: 24px; padding-top: 20px; border-top: 1px solid var(--color-border); }
.binding { color: var(--color-text-secondary); font-size: .9rem; overflow-wrap: anywhere; }
</style>
