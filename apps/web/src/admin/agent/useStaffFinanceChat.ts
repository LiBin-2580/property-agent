import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import {
  findStaffFinanceChatReceipt, getStaffFinanceChatContext, getStaffFinanceChatConversationTurns,
  getStaffFinanceChatTurn, internalMe, listStaffFinanceChatConversations, submitStaffFinanceChatTurn,
  deleteStaffFinanceChatConversation, renameStaffFinanceChatConversation, streamStaffFinanceChatTurn,
  stopStaffFinanceChatTurn, getStaffFinanceChatTrace, submitStaffFinanceChatFeedback,
  type StaffFinanceChatCommand, type StaffFinanceChatTurn, type StaffFinanceConversationHistory,
  type StaffFinanceConversationList, type StaffFinanceChatFeedback, type StaffFinanceChatTrace,
} from '@property-agent/api-client'
import { errorMessage, hasProblemCode, problemStatus, requireApiData } from '@/shared/api/errors'
import { staffSessionScope } from '@/shared/api/sessionScope'
import { useAuthStore } from '@/stores/auth'
import { assistantRequest, newAssistantKey } from './assistantRequests'
import { financeReadOptions } from './financeBillNavigation'
import { forgetChatBookmark, legacyChatReceipt, loadChatBookmark, saveChatBookmark } from './staffChatBookmark'

type Turn = StaffFinanceChatTurn
type Body = StaffFinanceChatCommand
type Exchange = { key: string; question: string; turn?: Turn }
type ReceiptState = 'idle' | 'unknown' | 'absent'
type RefreshMode = 'restore' | 'context-only'

const monthNames = ['一', '二', '三', '四', '五', '六', '七', '八', '九', '十', '十一', '十二']
function periodReply(input: string) {
  const match = /^(?:([1-9]\d{3})[-年])?(0?[1-9]|1[0-2]|[一二三四五六七八九十]{1,2})月?$/.exec(input.replace(/\s/g, ''))
  if (!match || !match[2]) return
  const month = Number(match[2]) || monthNames.indexOf(match[2]) + 1
  if (month) return match[1] ? match[1] + '-' + String(month).padStart(2, '0') : month + '月'
}

function overdueReply(input: string) {
  const normalized = input.replace(/\s/g, '').replace(/天$/, '')
  if (/^[1-9]\d{0,3}$/.test(normalized) && Number(normalized) <= 3650) return normalized
}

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
  const availableTools = ref<string[]>([])
  const catalogAvailable = ref(false)
  const busy = ref(false)
  const alert = ref('')
  const receiptState = ref<ReceiptState>('idle')
  const pendingKey = ref('')
  const conversationId = ref('')
  const conversationEnabled = ref(false)
  const historyEgressEnabled = ref(false)
  const toolTracePromptEnabled = ref(false)
  const turnInsightsEnabled = ref(false)
  const historyEnabled = ref(false)
  const streamEnabled = ref(false)
  const stopping = ref(false)
  let streamController: InstanceType<typeof window.AbortController> | undefined
  let streamFallback = ''
  const historyOpen = ref(false)
  const historyList = ref<StaffFinanceConversationList['items']>([])
  const historyTurns = ref<StaffFinanceConversationHistory['items']>([])
  const historySelection = ref('')
  const historyListCursor = ref('')
  const historyTurnsCursor = ref('')
  const historyLoading = ref(false)
  const historyError = ref('')
  const historyRechecking = ref(false)
  const insightsTurnId = ref('')
  const insightsOrigin = ref<'current' | 'history'>('current')
  const insightsMode = ref<'trace' | 'feedback'>('trace')
  const draftHelpful = ref<boolean>()
  const turnTrace = ref<StaffFinanceChatTrace>()
  const insightsLoading = ref(false)
  const insightsError = ref('')
  const feedbackSaved = ref(false)
  let historyRequest: InstanceType<typeof window.AbortController> | undefined
  let insightsRequest: InstanceType<typeof window.AbortController> | undefined
  let completed: string[] = []
  let activeTurnId = ''
  let pendingLegacyScope = ''
  const lastSuccess = computed(() => [...entries.value].reverse().find(entry => entry.turn?.status === 'SUCCEEDED')?.turn)
  const canAsk = computed(() => verified.value && canStartLoop.value && !busy.value && !pendingKey.value)
  let session = ''
  let roleScopeRevision: string | undefined
  let lifecycle = new window.AbortController()
  let focused = true
  let timer: number | undefined
  let pollTimer: number | undefined
  const drillAccess = computed(() => verified.value && canQuery.value
    ? { scope: scope.value, session } : undefined)
  const canReadHistory = computed(() => verified.value && canStartLoop.value && historyEnabled.value && !!session && !historyRechecking.value)
  const canReadInsights = computed(() => canReadHistory.value && turnInsightsEnabled.value)

  function clearHistoryDisplay() {
    historyOpen.value = false
    historyList.value = []
    historyTurns.value = []
    historySelection.value = ''
    historyListCursor.value = ''
    historyTurnsCursor.value = ''
    historyLoading.value = false
    historyError.value = ''
  }
  function closeHistory() {
    historyRequest?.abort()
    historyRequest = undefined
    historyRechecking.value = false
    clearHistoryDisplay()
  }
  function closeTurnInsights() {
    insightsRequest?.abort()
    insightsRequest = undefined
    insightsTurnId.value = ''
    insightsMode.value = 'trace'
    draftHelpful.value = undefined
    turnTrace.value = undefined
    insightsError.value = ''
    insightsLoading.value = false
    feedbackSaved.value = false
  }
  async function requestTurnInsights(turnId: string, feedback?: StaffFinanceChatFeedback) {
    if (!canReadInsights.value || (insightsTurnId.value === turnId && insightsLoading.value)) return
    if (turnId !== insightsTurnId.value) {
      insightsRequest?.abort()
      insightsRequest = undefined
      turnTrace.value = undefined
      insightsError.value = ''
      feedbackSaved.value = false
    }
    insightsTurnId.value = turnId
    insightsRequest = new window.AbortController()
    const signal = insightsRequest.signal
    const options = { ...financeReadOptions({ scope: scope.value, session }, signal), path: { turnId } }
    insightsLoading.value = true
    insightsError.value = ''
    feedbackSaved.value = false
    const fallback = feedback ? '暂时无法保存反馈。' : '暂时无法读取执行时间线。'
    try {
      if (feedback) {
        if (!turnTrace.value || !await confirmIdentity(signal, 'context-only') || signal.aborted) return
        const response = await submitStaffFinanceChatFeedback({ ...options, body: feedback })
        if (!response.response?.ok) requireApiData(response, fallback)
        if (!signal.aborted && await confirmIdentity(signal, 'context-only') && !signal.aborted && turnTrace.value) {
          turnTrace.value = { ...turnTrace.value, feedback }
          feedbackSaved.value = true
        }
      } else {
        const result = requireApiData(await getStaffFinanceChatTrace(options), fallback)
        if (result.turnId !== turnId) throw new Error(fallback)
        if (!signal.aborted && await confirmIdentity(signal, 'context-only') && !signal.aborted) turnTrace.value = result
      }
    } catch (err) {
      if (signal.aborted) return
      const status = problemStatus(err)
      if (status === 401 || status === 403) {
        closeTurnInsights()
        try { await confirmIdentity(lifecycle.signal, 'context-only') }
        catch { void revalidate('context-only') }
      } else if (status === 404) {
        turnTrace.value = undefined
        insightsError.value = '本轮执行记录已无法查看。'
      } else {
        insightsError.value = errorMessage(err, fallback)
      }
    } finally {
      if (!signal.aborted) {
        insightsLoading.value = false
        insightsRequest = undefined
      }
    }
  }
  function toggleTurnInsights(turnId: string, origin: 'current' | 'history') {
    const alreadyOpen = turnId === insightsTurnId.value && origin === insightsOrigin.value && insightsMode.value === 'trace'
    if (alreadyOpen) {
      closeTurnInsights()
      return
    }
    if (turnId === insightsTurnId.value && origin === insightsOrigin.value) {
      insightsMode.value = 'trace'
      if (!turnTrace.value && !insightsLoading.value) void requestTurnInsights(turnId)
      return
    }
    closeTurnInsights()
    insightsOrigin.value = origin
    insightsMode.value = 'trace'
    void requestTurnInsights(turnId)
  }
  function openTurnFeedback(turnId: string, origin: 'current' | 'history', helpful: boolean) {
    if (turnId === insightsTurnId.value && origin === insightsOrigin.value) {
      if (insightsMode.value === 'feedback' && draftHelpful.value === helpful) {
        closeTurnInsights()
        return
      }
      insightsMode.value = 'feedback'
      draftHelpful.value = helpful
      feedbackSaved.value = false
      if (!turnTrace.value && !insightsLoading.value) void requestTurnInsights(turnId)
      return
    }
    closeTurnInsights()
    insightsOrigin.value = origin
    insightsMode.value = 'feedback'
    draftHelpful.value = helpful
    void requestTurnInsights(turnId)
  }
  async function recheckDeniedHistory(signal: AbortSignal) {
    clearHistoryDisplay()
    closeTurnInsights()
    historyRechecking.value = true
    try {
      await confirmIdentity(signal, 'context-only')
    } catch {
      if (!signal.aborted) void revalidate('context-only')
    } finally {
      if (!signal.aborted) historyRechecking.value = false
    }
  }
  async function readHistory(id = '', more = false) {
    if (!canReadHistory.value || !historyOpen.value || (id && !historyList.value.some(row => row.conversationId === id))) return
    const cursor = more ? (id ? historyTurnsCursor.value : historyListCursor.value) : ''
    if (more && (!cursor || historyLoading.value)) return
    if (!more && id !== historySelection.value) closeTurnInsights()
    historyRequest?.abort()
    historyRequest = new window.AbortController()
    const signal = historyRequest.signal
    const access = { scope: scope.value, session }
    const options = financeReadOptions(access, signal)
    if (!more || id) historySelection.value = id
    if (!more) {
      historyTurns.value = []
      historyTurnsCursor.value = ''
      if (!id) historyListCursor.value = ''
    }
    historyLoading.value = true
    historyError.value = ''
    const failure = id ? '暂时无法读取这段对话。' : '暂时无法读取历史对话。'
    try {
      if (id) {
        const result = requireApiData(await getStaffFinanceChatConversationTurns({
          ...options, path: { conversationId: id },
          ...(cursor ? {query:{cursor}} : {}),
        }), failure)
        if (!signal.aborted && await confirmIdentity(signal, 'context-only') && !signal.aborted) {
          const known = new Set(historyTurns.value.map(row => row.turnId))
          historyTurns.value = more ? [...result.items.filter(row => !known.has(row.turnId)), ...historyTurns.value] : result.items
          historyTurnsCursor.value = result.nextCursor ?? ''
        }
      } else {
        const result = requireApiData(await listStaffFinanceChatConversations({
          ...options, ...(cursor ? {query:{cursor}} : {}),
        }), failure)
        if (!signal.aborted && await confirmIdentity(signal, 'context-only') && !signal.aborted) {
          const known = new Set(historyList.value.map(row => row.conversationId))
          historyList.value = more ? [...historyList.value, ...result.items.filter(row => !known.has(row.conversationId))] : result.items
          historyListCursor.value = result.nextCursor ?? ''
        }
      }
    } catch (err) {
      if (signal.aborted) return
      const status = problemStatus(err)
      if (status === 401 || status === 403) {
        await recheckDeniedHistory(signal)
        return
      }
      historyError.value = id && status === 404 ? '这段对话已无法回看。' : errorMessage(err, failure)
    } finally {
      if (!signal.aborted) historyLoading.value = false
    }
  }
  async function updateSavedConversation(title?: string) {
    const id = historySelection.value
    if (!id || !canReadHistory.value || !historyOpen.value || historyLoading.value) return
    if (title === undefined) closeTurnInsights()
    historyRequest?.abort()
    historyRequest = new window.AbortController()
    const signal = historyRequest.signal
    const options = {...financeReadOptions({scope:scope.value, session}, signal), path:{conversationId:id}}
    historyLoading.value = true
    historyError.value = ''
    try {
      const response = title === undefined ? await deleteStaffFinanceChatConversation(options)
        : await renameStaffFinanceChatConversation({...options, body:{title}})
      if (!response.response?.ok) requireApiData(response, '无法保存会话变更。')
      if (signal.aborted || !await confirmIdentity(signal, 'context-only')) return
      if (title === undefined && id === conversationId.value && !pendingKey.value) {
        const text = draft.value
        clearConversation()
        draft.value = text
      }
      void readHistory()
    } catch (err) {
      if (signal.aborted) return
      if ([401,403].includes(problemStatus(err) ?? 0)) await recheckDeniedHistory(signal)
      else historyError.value = errorMessage(err, '无法保存会话变更。')
    } finally {
      if (!signal.aborted) historyLoading.value = false
    }
  }
  function toggleHistory() {
    if (historyOpen.value) {
      closeHistory()
      closeTurnInsights()
    }
    else if (canReadHistory.value) {
      historyOpen.value = true
      void readHistory()
    }
  }

  function remember() {
    saveChatBookmark(scope.value, session, {
      conversationId: conversationId.value, completed, activeTurnId, pendingKey: pendingKey.value,
    })
  }
  function savePending(key: string) {
    pendingKey.value = key
    if (!key) activeTurnId = ''
    remember()
  }
  function clearConversation(forget = true, keepReceipt = false) {
    closeTurnInsights()
    entries.value = []
    conversationId.value = ''
    completed = []
    draft.value = ''
    alert.value = ''
    if (keepReceipt) {
      remember()
    } else {
      if (forget && pendingLegacyScope) legacyChatReceipt(pendingLegacyScope, true)
      pendingLegacyScope = ''
      activeTurnId = ''
      pendingKey.value = ''
      receiptState.value = 'idle'
      if (forget) forgetChatBookmark()
    }
  }
  function suspend() {
    closeHistory()
    closeTurnInsights()
    streamController?.abort()
    streamController = undefined
    streamFallback = ''
    stopping.value = false
    window.clearTimeout(pollTimer)
    lifecycle.abort()
    lifecycle = new window.AbortController()
    verified.value = false
    enabled.value = false
    canQuery.value = false
    canStartLoop.value = false
    availableTools.value = []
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
  async function readTurn(id: string, signal: AbortSignal) {
    return requireApiData(await getStaffFinanceChatTurn({
      ...assistantRequest(signal), headers: { 'X-Expected-Overview-Scope': scope.value }, path: {turnId:id},
    }), '暂时无法读取这次查询。')
  }
  async function restoreConversation(signal: AbortSignal, mode: RefreshMode) {
    const saved = loadChatBookmark(scope.value, session)
    if (saved) {
      conversationId.value = saved.conversationId
      completed = saved.completed
      activeTurnId = saved.activeTurnId
      pendingKey.value = saved.pendingKey
    } else if (!pendingKey.value && !conversationId.value) {
      const oldKey = legacyChatReceipt(scope.value)
      if (oldKey) {
        pendingKey.value = oldKey
        pendingLegacyScope = scope.value
        receiptState.value = 'unknown'
      }
    }
    if (!conversationId.value) return true
    if (!conversationEnabled.value) {
      conversationId.value = ''
      completed = []
      entries.value = []
      draft.value = ''
      remember()
      return true
    }
    if (mode === 'context-only') return true
    const restored: Exchange[] = []
    for (const id of completed) {
      try {
        const turn = await readTurn(id, signal)
        if (signal.aborted) return false
        if (turn.turnId === id && turn.conversationId === conversationId.value) {
          if (historyEnabled.value && turn.displayAvailable) {
            restored.push({key:id, question:turn.displayQuestion || '上次提交的查询', turn})
          } else {
            restored.push({key:id, question:'上次提交的查询', turn:{
              turnId:turn.turnId, conversationId:turn.conversationId, status:turn.status, canRetry:turn.canRetry,
              engine:turn.engine, displayAvailable:false,
            }})
          }
        }
      } catch (error) {
        if (signal.aborted) return false
        if (problemStatus(error) !== 404) throw error
      }
    }
    if (signal.aborted || !await confirmIdentity(signal)) return false
    completed = restored.map(row => row.key)
    entries.value = restored
    if (!completed.length && !pendingKey.value) conversationId.value = ''
    remember()
    return true
  }
  function refresh() { return revalidate('restore') }
  async function revalidate(mode: RefreshMode) {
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
      const sameSession = !!session && current.sessionContext === session
      const changedRole = sameSession && current.roleScopeRevision !== roleScopeRevision
      if ((session && !sameSession) || changedRole || !current.loopEnabled || !current.canStartLoop) {
        clearConversation(true, mode === 'context-only' && sameSession && !changedRole)
      } else if (historyEnabled.value && !current.historyEnabled) {
        entries.value = []
        if (mode === 'restore') draft.value = ''
      }
      session = current.sessionContext
      roleScopeRevision = current.roleScopeRevision
      enabled.value = current.enabled
      canQuery.value = current.enabled && current.canQuery
      loopEnabled.value = current.loopEnabled
      catalogAvailable.value = current.catalogAvailable
      canStartLoop.value = current.loopEnabled && current.canStartLoop
      availableTools.value = Array.isArray(current.availableTools) ? current.availableTools : []
      conversationEnabled.value = !!current.conversationEnabled
      historyEnabled.value = !!current.historyEnabled
      historyEgressEnabled.value = !!current.historyEgressEnabled
      toolTracePromptEnabled.value = !!current.toolTracePromptEnabled
      turnInsightsEnabled.value = !!current.turnInsightsEnabled
      streamEnabled.value = !!current.streamEnabled
      alert.value = ''
      if (canStartLoop.value && !await restoreConversation(signal, mode)) return
      if (signal.aborted) return
      verified.value = true
      if (mode === 'restore' && canStartLoop.value && pendingKey.value && !pendingLegacyScope) await recover()
    } catch (err) {
      if (signal.aborted) return
      if ([401, 403].includes(problemStatus(err) ?? 0)) {
        clearConversation()
        session = ''
      }
      alert.value = errorMessage(err, '暂时无法核对当前账号，请重新核验。')
    }
  }
  function setTurn(key: string, turn: Turn, follow = true) {
    if (turn.conversationId && conversationEnabled.value) {
      if (conversationId.value && conversationId.value !== turn.conversationId) {
        clearConversation()
        alert.value = '会话已变更，请重新提问。'
        return
      }
      conversationId.value = turn.conversationId
      if (turn.status === 'SUBMITTED' || turn.status === 'RUNNING') activeTurnId = turn.turnId
      else completed = [...completed.filter(id => id !== turn.turnId), turn.turnId].slice(-3)
    }
    const entry = entries.value.find(row => row.key === key)
    if (entry) {
      entry.turn = turn
      if (turn.displayQuestion) entry.question = turn.displayQuestion
    } else entries.value.push({ key, question: turn.displayQuestion || '上次提交的查询', turn })
    receiptState.value = 'idle'
    if (turn.status === 'SUBMITTED' || turn.status === 'RUNNING') {
      window.clearTimeout(pollTimer)
      remember()
      if (follow) scheduleProgress(key, turn.turnId)
    } else {
      streamController?.abort()
      streamController = undefined
      savePending('')
    }
  }
  function scheduleProgress(key: string, id: string) {
    if (streamEnabled.value && streamFallback !== id) {
      streamController?.abort()
      streamController = new window.AbortController()
      void readProgressStream(key, id, streamController)
    } else pollTimer = window.setTimeout(() => { void poll(key, id) }, 750)
  }
  async function readProgressStream(key: string, id: string, controller: InstanceType<typeof window.AbortController>) {
    const signal = window.AbortSignal.any([controller.signal, lifecycle.signal, window.AbortSignal.timeout(30_000)])
    try {
      const {stream} = await streamStaffFinanceChatTurn({
        signal, cache:'no-store', throwOnError:false, path:{turnId:id},
        headers:{'X-Expected-Staff-Session':session, 'X-Expected-Overview-Scope':scope.value},
        sseMaxRetryAttempts:2, sseDefaultRetryDelay:500,
      })
      for await (const value of stream) {
        if (signal.aborted || key !== pendingKey.value || streamController !== controller) break
        if (!value || typeof value !== 'object' || value.turnId !== id) continue
        if (!await confirmIdentity(signal) || signal.aborted || key !== pendingKey.value) break
        setTurn(key, value, false)
        if (!pendingKey.value) break
      }
    } catch {
      // Reconnect/fallback on the same receipt. Submission remains a separate action.
    } finally {
      if (streamController === controller && key === pendingKey.value && !lifecycle.signal.aborted) {
        streamController = undefined
        streamFallback = id
        pollTimer = window.setTimeout(() => { void poll(key, id) }, 750)
      }
    }
  }
  async function stopQuery() {
    const key = pendingKey.value
    const id = activeTurnId
    if (!verified.value || !streamEnabled.value || !key || !id || stopping.value) return
    const signal = lifecycle.signal
    stopping.value = true
    try {
      const result = requireApiData(await stopStaffFinanceChatTurn({
        ...financeReadOptions({scope:scope.value,session}, signal), path:{turnId:id},
      }), '暂时无法停止查询。')
      if (signal.aborted || key !== pendingKey.value || result.turnId !== id) return
      if (await confirmIdentity(signal) && !signal.aborted && key === pendingKey.value) setTurn(key, result)
    } catch (err) {
      if (!signal.aborted && key === pendingKey.value)
        alert.value = errorMessage(err, '暂时无法确认停止，继续查看原查询进度。')
    } finally {
      if (!signal.aborted) stopping.value = false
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
      if (!signal.aborted && key === pendingKey.value && await confirmIdentity(signal)
          && !signal.aborted && key === pendingKey.value) setTurn(key, turn)
    } catch (err) {
      if (signal.aborted || key !== pendingKey.value) return
      if ([401,403].includes(problemStatus(err) ?? 0)) {
        clearConversation()
        void refresh()
      } else {
        receiptState.value = 'unknown'
        alert.value = errorMessage(err, '暂时无法读取进度，可以查找原请求。')
      }
    } finally { if (!signal.aborted) busy.value = false }
  }
  async function confirmIdentity(signal: AbortSignal, mode: RefreshMode = 'restore') {
    const current = await readContext(signal)
    if (signal.aborted) return false
    if (current.sessionContext === session && current.roleScopeRevision !== roleScopeRevision) {
      clearConversation()
      void revalidate('context-only')
      return false
    }
    if (current.loopEnabled && current.canStartLoop && current.sessionContext === session) {
      const nextHistory = !!current.historyEnabled
      const nextConversation = !!current.conversationEnabled
      historyEgressEnabled.value = !!current.historyEgressEnabled
      toolTracePromptEnabled.value = !!current.toolTracePromptEnabled
      if (turnInsightsEnabled.value && !current.turnInsightsEnabled) closeTurnInsights()
      turnInsightsEnabled.value = !!current.turnInsightsEnabled
      streamEnabled.value = !!current.streamEnabled
      if (nextHistory === historyEnabled.value && nextConversation === conversationEnabled.value) return true
      if (mode === 'restore') {
        void revalidate('restore')
        return false
      }
      const discardSavedTurns = (historyEnabled.value && !nextHistory) || (conversationEnabled.value && !nextConversation)
      historyEnabled.value = nextHistory
      conversationEnabled.value = nextConversation
      closeHistory()
      closeTurnInsights()
      if (discardSavedTurns) {
        entries.value = entries.value.filter(entry => entry.key === pendingKey.value)
        conversationId.value = ''
        completed = []
        remember()
      }
      return false
    }
    if (mode === 'restore' || current.sessionContext !== session) clearConversation()
    void revalidate(mode)
    return false
  }
  async function renew() {
    if (!verified.value || !canStartLoop.value || !focused || busy.value
      || (!entries.value.length && !draft.value && !historyOpen.value && !insightsTurnId.value)) return
    const signal = lifecycle.signal
    try {
      await confirmIdentity(signal, historyOpen.value || historyRechecking.value || insightsTurnId.value ? 'context-only' : 'restore')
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
    if (pendingLegacyScope) {
      legacyChatReceipt(pendingLegacyScope, true)
      pendingLegacyScope = ''
      remember()
    }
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
      if (activeTurnId && receipt.turnId !== activeTurnId) throw new Error('回执与原轮次不符，请重新核验。')
      const turn = requireApiData(await getStaffFinanceChatTurn({
        ...assistantRequest(signal), headers, path: { turnId: receipt.turnId },
      }), '读取原查询状态失败。')
      if (turn.turnId !== receipt.turnId) throw new Error('回执与读取到的轮次不符。')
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
    let accepted = false
    let retryAfter = ''
    try {
      const submitted = await submitStaffFinanceChatTurn({
        ...assistantRequest(signal), body,
        headers: { 'Idempotency-Key': key, 'X-Expected-Staff-Session': session,
          'X-Expected-Overview-Scope': scope.value },
      })
      retryAfter = submitted.response?.headers.get('Retry-After') || ''
      const turn = requireApiData(submitted, '未收到查询结果。')
      accepted = true
      if (!signal.aborted && await confirmIdentity(signal)) setTurn(key, turn)
    } catch (err) {
      if (signal.aborted) return
      const status = problemStatus(err)
      if (status === 401 || status === 403) {
        savePending('')
        clearConversation()
        void refresh()
      } else if (!accepted && status === 429 && hasProblemCode(err, ['RATE_LIMITED'])) {
        if (await confirmIdentity(signal).catch(() => false) && !signal.aborted) {
          entries.value = entries.value.filter(row => row.key !== key)
          savePending('')
          if (body.mode === 'ASK' && 'question' in body && !draft.value) draft.value = body.question
          alert.value = /^\d{1,5}$/.test(retryAfter) && Number(retryAfter) > 0
            ? `查询次数已达上限，请在 ${retryAfter} 秒后再试。` : '查询次数已达上限，请稍后再试。'
        }
      } else if (!accepted && (status === 400 || status === 404 || status === 422)) {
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
    const latest = entries.value.at(-1)
    if (latest?.turn?.clarification && clarify(latest, question)) {
      draft.value = ''
      return
    }
    draft.value = ''
    const previous = lastSuccess.value?.turnId
    if (conversationEnabled.value) {
      if (!conversationId.value) void send({mode:'ASK',question,startConversation:true}, question)
      else void send({mode:'ASK',question,conversationId:conversationId.value,...(previous ? {sourceTurnId:previous} : {})}, question)
      return
    }
    void send({ mode: 'ASK', question, ...(previous ? { sourceTurnId: previous } : {}) }, question)
  }
  function clarify(entry: Exchange, input: string) {
    const turn = entry.turn
    const overdue = turn?.clarification?.field === 'minArrearsDays'
    const answer = overdue ? overdueReply(input) : periodReply(input)
    if (!canAsk.value || !turn?.clarification || turn.status !== 'CLARIFY' || turn.conversationId !== conversationId.value
      || entries.value.at(-1)?.turn?.turnId !== turn.turnId || !conversationId.value || !answer) return false
    void send({mode:'ASK',conversationId:conversationId.value,sourceTurnId:turn.turnId,clarificationAnswer:answer}, overdue ? answer + ' 天' : answer)
    return true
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
  watch(scope, (_next, old) => { clearConversation(!!old); session = ''; void refresh() }, {flush: 'sync'})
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
    clearConversation(false)
  })
  return { entries, draft, verified, enabled, canQuery, loopEnabled, canStartLoop, availableTools, catalogAvailable, busy, alert, receiptState, pendingKey, canAsk, drillAccess, historyEgressEnabled,
    ask, retry, clarify, recover, abandon, refresh, startNew,
    canReadHistory, historyOpen, historyList, historyTurns, historySelection, historyLoading, historyError,
    historyListCursor, historyTurnsCursor, toggleHistory, readHistory, updateSavedConversation,
    streamEnabled, stopping, stopQuery, toolTracePromptEnabled,
    canReadInsights, insightsTurnId, insightsOrigin, insightsMode, draftHelpful, turnTrace, insightsLoading, insightsError, feedbackSaved, toggleTurnInsights, openTurnFeedback, requestTurnInsights }
}
