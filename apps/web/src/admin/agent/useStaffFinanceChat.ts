import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import {
  findStaffFinanceChatReceipt, getStaffFinanceChatContext, getStaffFinanceChatTurn, internalMe,
  submitStaffFinanceChatTurn, type StaffFinanceChatCommand, type StaffFinanceChatTurn,
} from '@property-agent/api-client'
import { errorMessage, problemStatus, requireApiData } from '@/shared/api/errors'
import { staffSessionScope } from '@/shared/api/sessionScope'
import { useAuthStore } from '@/stores/auth'
import { assistantRequest, newAssistantKey } from './assistantRequests'

type Turn = StaffFinanceChatTurn
type Body = StaffFinanceChatCommand
type Exchange = { key: string; question: string; turn?: Turn }
type ReceiptState = 'idle' | 'unknown' | 'absent'

export function useStaffFinanceChat() {
  const auth = useAuthStore()
  const scope = computed(() => auth.user && auth.hasAnyRole(['ROLE-001', 'ROLE-002', 'ROLE-003'])
    ? staffSessionScope(auth.user) : '')
  const entries = ref<Exchange[]>([])
  const draft = ref('')
  const verified = ref(false)
  const enabled = ref(false)
  const canQuery = ref(false)
  const loopEnabled = ref(false)
  const canStartLoop = ref(false)
  const catalogAvailable = ref(false)
  const busy = ref(false)
  const alert = ref('')
  const receiptState = ref<ReceiptState>('idle')
  const pendingKey = ref('')
  const lastSuccess = computed(() => [...entries.value].reverse().find(entry => entry.turn?.status === 'SUCCEEDED')?.turn)
  const canAsk = computed(() => verified.value && canStartLoop.value && !busy.value && !pendingKey.value)
  let session = ''
  let lifecycle = new window.AbortController()
  let focused = true
  let timer: number | undefined
  let pollTimer: number | undefined
  const drillAccess = computed(() => verified.value && canQuery.value
    ? { scope: scope.value, session } : undefined)

  function storageKey() { return 'finance-chat:pending:' + scope.value }
  function savePending(key: string) {
    pendingKey.value = key
    try {
      if (key) window.sessionStorage.setItem(storageKey(), key)
      else window.sessionStorage.removeItem(storageKey())
    } catch { /* The current page can still recover its in-memory operation number. */ }
  }
  function restorePending() {
    if (pendingKey.value) return
    try {
      const key = window.sessionStorage.getItem(storageKey())
      if (key && /^[a-f\d]{8}(?:-[a-f\d]{4}){3}-[a-f\d]{12}$/i.test(key)) pendingKey.value = key
    } catch { /* No persisted locator is available. */ }
  }
  function clearConversation() {
    entries.value = []
    draft.value = ''
    pendingKey.value = ''
    receiptState.value = 'idle'
    alert.value = ''
  }
  function suspend() {
    window.clearTimeout(pollTimer)
    lifecycle.abort()
    lifecycle = new window.AbortController()
    verified.value = false
    enabled.value = false
    canQuery.value = false
    canStartLoop.value = false
    catalogAvailable.value = false
    loopEnabled.value = false
    busy.value = false
    if (pendingKey.value) receiptState.value = 'unknown'
  }
  async function readContext(signal: AbortSignal) {
    return requireApiData(await getStaffFinanceChatContext({
      ...assistantRequest(signal), headers: { 'X-Expected-Overview-Scope': scope.value },
    }), '暂时无法核对当前账号。')
  }
  async function refresh() {
    suspend()
    if (!scope.value || !focused || document.visibilityState === 'hidden') return
    const signal = lifecycle.signal
    try {
      const me = requireApiData(await internalMe(assistantRequest(signal)), '暂时无法核对当前账号。')
      if (signal.aborted) return
      if (staffSessionScope(me) !== scope.value) {
        // The synchronous scope watcher clears the old view before it can render for this login.
        auth.user = me
        return
      }
      const current = await readContext(signal)
      if (signal.aborted) return
      if ((session && current.sessionContext !== session) || !current.loopEnabled || !current.canStartLoop) clearConversation()
      session = current.sessionContext
      enabled.value = current.enabled
      canQuery.value = current.enabled && current.canQuery
      loopEnabled.value = current.loopEnabled
      catalogAvailable.value = current.catalogAvailable
      canStartLoop.value = current.loopEnabled && current.canStartLoop
      verified.value = true
      alert.value = ''
      if (canStartLoop.value) {
        restorePending()
        if (pendingKey.value) await recover()
      }
    } catch (err) {
      if (signal.aborted) return
      if ([401, 403].includes(problemStatus(err) ?? 0)) {
        clearConversation()
        session = ''
      }
      alert.value = errorMessage(err, '暂时无法核对当前账号，请重新核验。')
    }
  }
  function setTurn(key: string, turn: Turn) {
    const entry = entries.value.find(row => row.key === key)
    if (entry) entry.turn = turn
    else entries.value.push({ key, question: '上次提交的查询', turn })
    receiptState.value = 'idle'
    if (turn.status === 'SUBMITTED' || turn.status === 'RUNNING') {
      window.clearTimeout(pollTimer)
      pollTimer = window.setTimeout(() => { void poll(key, turn.turnId) }, 750)
    } else {
      savePending('')
    }
  }
  async function poll(key: string, id: string) {
    if (key !== pendingKey.value || !verified.value || !canStartLoop.value || !focused) return
    const signal = lifecycle.signal
    busy.value = true
    try {
      const turn = requireApiData(await getStaffFinanceChatTurn({
        ...assistantRequest(signal), headers: { 'X-Expected-Overview-Scope': scope.value }, path: {turnId:id},
      }), '读取查询进度失败。')
      if (!signal.aborted && await confirmIdentity(signal)) setTurn(key, turn)
    } catch (err) {
      if (signal.aborted) return
      if ([401,403].includes(problemStatus(err) ?? 0)) {
        clearConversation()
        void refresh()
      } else {
        receiptState.value = 'unknown'
        alert.value = errorMessage(err, '暂时无法读取进度，可以查找原请求。')
      }
    } finally { if (!signal.aborted) busy.value = false }
  }
  async function confirmIdentity(signal: AbortSignal) {
    const current = await readContext(signal)
    if (signal.aborted) return false
    if (current.loopEnabled && current.canStartLoop && current.sessionContext === session) return true
    clearConversation()
    void refresh()
    return false
  }
  async function renew() {
    if (!verified.value || !canStartLoop.value || !focused || busy.value || !entries.value.length) return
    const signal = lifecycle.signal
    try {
      await confirmIdentity(signal)
    } catch {
      if (!signal.aborted) {
        suspend()
        alert.value = '暂时无法核对当前账号，请重新核验。'
      }
    }
  }
  async function recover() {
    const key = pendingKey.value
    if (!key || busy.value || !verified.value || !canStartLoop.value) return
    const signal = lifecycle.signal
    const headers = { 'X-Expected-Overview-Scope': scope.value }
    busy.value = true
    alert.value = ''
    receiptState.value = 'unknown'
    let receiptFound = false
    try {
      const receipt = requireApiData(await findStaffFinanceChatReceipt({
        ...assistantRequest(signal), headers, path: { requestKey: key },
      }), '查找原请求失败。')
      if (signal.aborted) return
      receiptFound = true
      const turn = requireApiData(await getStaffFinanceChatTurn({
        ...assistantRequest(signal), headers, path: { turnId: receipt.turnId },
      }), '读取原查询状态失败。')
      if (!signal.aborted && await confirmIdentity(signal)) setTurn(key, turn)
    } catch (err) {
      if (signal.aborted) return
      const status = problemStatus(err)
      if (status === 401 || status === 403) { savePending(''); clearConversation(); void refresh(); return }
      if (status === 404 && !receiptFound) receiptState.value = 'absent'
      else alert.value = errorMessage(err, '暂时无法查找原请求，请稍后再试。')
    } finally {
      if (!signal.aborted) busy.value = false
    }
  }
  function abandon() {
    if (busy.value || receiptState.value !== 'absent') return
    entries.value = entries.value.filter(row => row.key !== pendingKey.value)
    savePending('')
    receiptState.value = 'idle'
    alert.value = ''
  }
  async function send(body: Body, question: string) {
    if (!canAsk.value) return
    const signal = lifecycle.signal
    const key = newAssistantKey()
    savePending(key)
    entries.value.push({ key, question })
    receiptState.value = 'idle'
    busy.value = true
    alert.value = ''
    try {
      const turn = requireApiData(await submitStaffFinanceChatTurn({
        ...assistantRequest(signal), body,
        headers: { 'Idempotency-Key': key, 'X-Expected-Staff-Session': session,
          'X-Expected-Overview-Scope': scope.value },
      }), '未收到查询结果。')
      if (!signal.aborted && await confirmIdentity(signal)) setTurn(key, turn)
    } catch (err) {
      if (signal.aborted) return
      const status = problemStatus(err)
      if (status === 401 || status === 403) {
        savePending('')
        clearConversation()
        void refresh()
      } else if (status === 400 || status === 404 || status === 422) {
        entries.value = entries.value.filter(row => row.key !== key)
        savePending('')
        alert.value = errorMessage(err, '无法使用这个问题或来源，请重新提问。')
      } else {
        receiptState.value = 'unknown'
        alert.value = errorMessage(err, '暂时无法确认请求状态，请查找原请求。')
      }
    } finally {
      if (!signal.aborted) busy.value = false
    }
  }
  function ask() {
    const question = draft.value.trim()
    if (!question || !canAsk.value) return
    draft.value = ''
    const previous = lastSuccess.value?.turnId
    void send({ mode: 'ASK', question, ...(previous ? { sourceTurnId: previous } : {}) }, question)
  }
  function startNew() {
    if (canAsk.value) clearConversation()
  }
  function retry(entry: Exchange) {
    if (entry.turn?.status === 'FAILED' && entry.turn.canRetry) {
      void send({ mode: 'RETRY', retryOfTurnId: entry.turn.turnId }, '重试 · ' + entry.question)
    }
  }
  function blur() { focused = false; suspend() }
  function focus() { focused = true; void refresh() }
  function visibility() {
    if (document.visibilityState === 'hidden') blur()
    else if (document.hasFocus()) focus()
  }
  watch(scope, () => { clearConversation(); session = ''; void refresh() }, {flush: 'sync'})
  onMounted(() => {
    window.addEventListener('blur', blur)
    window.addEventListener('focus', focus)
    window.addEventListener('pagehide', blur)
    window.addEventListener('pageshow', focus)
    document.addEventListener('visibilitychange', visibility)
    void refresh()
    // A background permission check must not take focus from an employee composing a follow-up.
    timer = window.setInterval(() => { void renew() }, 20000)
  })
  onUnmounted(() => {
    window.clearInterval(timer)
    window.removeEventListener('blur', blur)
    window.removeEventListener('focus', focus)
    window.removeEventListener('pagehide', blur)
    window.removeEventListener('pageshow', focus)
    document.removeEventListener('visibilitychange', visibility)
    suspend()
    clearConversation()
  })
  return { entries, draft, verified, enabled, canQuery, loopEnabled, canStartLoop, catalogAvailable, busy, alert, receiptState, pendingKey, canAsk, drillAccess,
    ask, retry, recover, abandon, refresh, startNew }
}
