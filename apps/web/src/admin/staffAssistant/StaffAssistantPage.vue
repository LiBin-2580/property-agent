<script setup lang="ts">
/* global AbortController, HTMLTextAreaElement, KeyboardEvent */
import { computed, nextTick, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import { RouterLink, useRouter, type RouteLocationRaw } from 'vue-router'
import type {
  StaffAssistantAnchor,
  StaffAssistantQuery,
  StaffAssistantResult,
  StaffAssistantSection,
} from '@property-agent/api-client'
import { useAuthStore } from '@/stores/auth'
import { errorMessage, hasProblemCode } from '@/shared/api/errors'
import {
  destinationLabel,
  displayConditions,
  displayValue,
  queryAnchor,
  runStaffAssistantQuery,
  toolLabel,
} from './staffAssistantQuery'

interface QueryHistoryEntry {
  id: number
  question: string
  request: StaffAssistantQuery
  anchor?: StaffAssistantAnchor
  multiTool?: boolean
}

const LIMIT = 800
const STAFF_ROLES = ['ROLE-001', 'ROLE-002', 'ROLE-003']
const auth = useAuthStore()
const router = useRouter()
const composer = ref<HTMLTextAreaElement>()
const draft = ref('')
const entries = ref<QueryHistoryEntry[]>([])
const activeId = ref<number>()
const result = ref<StaffAssistantResult>()
const previous = ref<StaffAssistantAnchor>()
const focusedSection = ref(false)
const pendingQuestion = ref('')
const loading = ref(false)
const sessionVerified = ref(false)
const requestError = ref('')
const retryQuery = ref<() => void>()
let nextEntryId = 1
let activeRequest: AbortController | undefined
let sessionCheck: Promise<boolean> | undefined
let visibilityVersion = 0
let mounted = false

const sessionIdentity = computed(() => {
  const user = auth.user
  return user && [user.accountId, user.tenantId, user.communityId, ...[...user.roles].sort()].join(':')
})
const activeEntry = computed(() => entries.value.find(entry => entry.id === activeId.value))
const conditions = computed(() => displayConditions(result.value?.conditions ?? result.value?.filters))
const sections = computed(() => (result.value?.sections ?? []).map((section) => {
  const targets = section.rows.map(row => recordTarget(section, row.recordId))
  return {
    section,
    target: sectionTarget(section),
    recordTargets: targets,
    hasRecordTargets: targets.some(Boolean),
    conditions: activeEntry.value?.multiTool ? displayConditions(section.filters) : [],
  }
}))
const calls = computed(() =>
  result.value?.calls?.length
    ? result.value.calls
    : result.value?.tool && result.value.calledAt
      ? [{ tool: result.value.tool, status: result.value.status, calledAt: result.value.calledAt }]
      : [],
)
const suggestions = computed(() => [
  ...(auth.hasAnyRole(['ROLE-001', 'ROLE-003']) ? [
    '本月还有多少人没交物业费？列出欠费人员',
    '查看本月创建的催缴任务',
  ] : []),
  ...(auth.hasAnyRole(['ROLE-001', 'ROLE-002']) ? [
    '列出待派单工单',
    '统计今天的客服对话',
  ] : []),
  '查一下报修流程说明',
  '查看工作台待办',
  '查看待审批事项',
])

const STATUS_LABEL: Record<StaffAssistantResult['status'], string> = {
  RESULT: '查询结果',
  CLARIFY: '还需补充条件',
  EMPTY: '没有匹配记录',
  UNSUPPORTED: '暂不支持此操作',
  FORBIDDEN: '无访问权限',
  UNAVAILABLE: '查询未完成',
}

watch(sessionIdentity, clearConversation, { flush: 'sync' })
onMounted(() => {
  mounted = true
  document.addEventListener('visibilitychange', recheckVisibleSession)
  recheckVisibleSession()
})
onBeforeUnmount(() => {
  mounted = false
  document.removeEventListener('visibilitychange', recheckVisibleSession)
  activeRequest?.abort()
})

async function recheckVisibleSession() {
  const version = ++visibilityVersion
  sessionVerified.value = false
  if (document.hidden) return
  // An identity lookup started before the tab was restored cannot reveal earlier results.
  if (sessionCheck) await sessionCheck
  if (mounted && version === visibilityVersion) await verifySession()
}

async function verifySession() {
  const version = visibilityVersion
  const expectedIdentity = sessionIdentity.value
  sessionCheck ??= auth.fetchMe().finally(() => { sessionCheck = undefined })
  const signedIn = await sessionCheck
  if (!mounted || version !== visibilityVersion) return undefined
  const allowed = signedIn && auth.hasAnyRole(STAFF_ROLES)
  sessionVerified.value = allowed && !document.hidden
  if (!allowed) {
    void router.replace(signedIn ? { name: 'forbidden' } : {
      name: 'login', query: { redirect: router.currentRoute.value.fullPath },
    })
    return undefined
  }
  return expectedIdentity === sessionIdentity.value ? auth.user?.accountId : undefined
}

function clearConversation() {
  activeRequest?.abort()
  activeRequest = undefined
  loading.value = false
  pendingQuestion.value = ''
  draft.value = ''
  entries.value = []
  activeId.value = undefined
  result.value = undefined
  previous.value = undefined
  focusedSection.value = false
  requestError.value = ''
  retryQuery.value = undefined
}

async function fillSuggestion(question: string) {
  draft.value = question
  await nextTick()
  composer.value?.focus()
}

async function execute(request: StaffAssistantQuery, entry: QueryHistoryEntry, pagedSection = false) {
  activeRequest?.abort()
  const controller = new AbortController()
  activeRequest = controller
  loading.value = true
  pendingQuestion.value = entry.question
  requestError.value = ''
  retryQuery.value = undefined
  activeId.value = entry.id
  focusedSection.value = pagedSection
  // A new request or a history selection must never display the old result while it is checked.
  result.value = undefined
  const retry = () => void execute(request, entry, pagedSection)
  try {
    const expectedActorId = await verifySession()
    if (controller.signal.aborted) return
    if (!expectedActorId) {
      requestError.value = '会话核验中断，查询未发出。'
      retryQuery.value = retry
      return
    }
    const body = { ...request, expectedActorId }
    let response = await runStaffAssistantQuery(body, controller.signal)
    const recoveredPage = lastPageFor(response, body)
    if (!controller.signal.aborted && recoveredPage) {
      response = await runStaffAssistantQuery({ ...body, page: recoveredPage }, controller.signal)
    }
    if (response.status === 'FORBIDDEN' && !controller.signal.aborted) await verifySession()
    if (controller.signal.aborted) return
    const anchor = queryAnchor(response)

    if (response.status === 'RESULT' || response.status === 'EMPTY') {
      if (!pagedSection) {
        const responseCalls = response.calls ?? []
        const [first, second] = responseCalls
        const isLinkedBillPair = responseCalls.length === 2 && anchor?.tool === 'bill_with_collection'
          && first?.tool === anchor.tool && first.status === 'RESULT' && second?.tool === 'collection_tasks_for_bill'
        entry.multiTool = responseCalls.length > 1
        entry.anchor = !entry.multiTool || isLinkedBillPair ? anchor : undefined
      }
      previous.value = anchor
    } else if (response.status === 'CLARIFY') {
      previous.value = anchor ?? request.previous
    } else if (response.status === 'UNAVAILABLE') {
      previous.value = request.previous
      retryQuery.value = retry
    } else {
      entry.anchor = undefined
      previous.value = undefined
    }
    result.value = response
  } catch (error) {
    if (controller.signal.aborted) return
    if (hasProblemCode(error, ['UNAUTHENTICATED', 'FORBIDDEN'])) {
      await verifySession()
      if (controller.signal.aborted) return
      entry.anchor = undefined
      previous.value = undefined
    } else {
      previous.value = request.previous
      retryQuery.value = retry
    }
    requestError.value = errorMessage(error, '查询失败，请稍后重试。')
  } finally {
    if (activeRequest === controller) {
      activeRequest = undefined
      loading.value = false
      pendingQuestion.value = ''
    }
  }
}

function submit() {
  const question = draft.value.trim()
  if (!question || question.length > LIMIT || loading.value) return
  const priorQuestion = result.value?.status === 'CLARIFY' ? activeEntry.value?.request.message : undefined
  const combined = priorQuestion ? `${priorQuestion}\n补充条件：${question}` : question
  if (combined.length > LIMIT) {
    requestError.value = '问题和补充条件合计超过 800 字，请缩短问题后重新提问。'
    return
  }
  draft.value = ''
  const entry = reactive<QueryHistoryEntry>({
    id: nextEntryId++,
    question,
    request: { message: combined, previous: previous.value },
  })
  entries.value.push(entry)
  void execute(entry.request, entry)
}

function onComposerKeydown(event: KeyboardEvent) {
  if (event.key !== 'Enter' || event.shiftKey || event.isComposing) return
  event.preventDefault()
  submit()
}

function selectHistory(entry: QueryHistoryEntry) {
  if (loading.value) return
  previous.value = undefined
  if (entry.anchor) {
    void execute({ message: entry.question, previous: entry.anchor, replay: true }, entry)
    return
  }
  void execute(entry.request, entry)
}

function pageCount(section: StaffAssistantSection) {
  return section.pageSize && section.total !== undefined ? Math.ceil(section.total / section.pageSize) : 0
}

function lastPageFor(response: StaffAssistantResult, request: StaffAssistantQuery) {
  if (!request.page || request.page <= 1 || (response.status !== 'RESULT' && response.status !== 'EMPTY')) return undefined
  const section = response.sections.find(item => item.page === request.page && item.pageSize && item.total !== undefined)
  if (!section) return undefined
  const lastPage = Math.max(1, pageCount(section))
  return request.page > lastPage ? lastPage : undefined
}

function previousPage(section: StaffAssistantSection) {
  return Math.min((section.page ?? 1) - 1, Math.max(1, pageCount(section)))
}

function turnPage(section: StaffAssistantSection, page: number) {
  const anchor = queryAnchor(section) ?? (result.value?.sections?.length === 1 ? queryAnchor(result.value) : undefined)
  const entry = activeEntry.value
  if (!entry || !anchor || page < 1 || page > Math.max(1, pageCount(section)) || loading.value) return
  void execute({ message: entry.question, previous: anchor, replay: true, page }, entry, true)
}

function canPaginate(section: StaffAssistantSection) {
  return (pageCount(section) > 1 || (section.page ?? 1) > 1) && Boolean(
    queryAnchor(section) ?? (result.value?.sections?.length === 1 ? queryAnchor(result.value) : undefined),
  )
}

function canOpen(name: string) {
  const route = router.getRoutes().find(item => item.name === name)
  return route && (!route.meta.roles?.length || auth.hasAnyRole(route.meta.roles))
}

function sectionTarget(section: StaffAssistantSection): RouteLocationRaw | undefined {
  const destination = section.destination
  if (!destination || !destinationLabel(destination)) return undefined
  const name = destination === 'admin-workorder-detail'
    ? 'admin-workorders'
    : destination === 'admin-conversation-detail' ? 'admin-conversations' : destination
  return canOpen(name) ? { name } : undefined
}

function recordTarget(section: StaffAssistantSection, recordId?: string): RouteLocationRaw | undefined {
  if (!recordId || !/^[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}$/i.test(recordId)) return undefined
  const destination = section.destination
  if ((destination === 'admin-workorder-detail' || destination === 'admin-workorders') && canOpen('admin-workorder-detail')) {
    return { name: 'admin-workorder-detail', params: { workOrderId: recordId } }
  }
  if ((destination === 'admin-conversation-detail' || destination === 'admin-conversations') && canOpen('admin-conversation-detail')) {
    return { name: 'admin-conversation-detail', params: { id: recordId } }
  }
  if (destination === 'admin-audit-events' && canOpen(destination)) {
    return { name: destination, query: { eventId: recordId } }
  }
  return undefined
}

function displayTime(value: string) {
  const time = new Date(value)
  if (Number.isNaN(time.getTime())) return value
  return new Intl.DateTimeFormat('zh-CN', {
    timeZone: 'Asia/Shanghai',
    year: 'numeric', month: '2-digit', day: '2-digit',
    hour: '2-digit', minute: '2-digit', second: '2-digit',
    hourCycle: 'h23',
  }).format(time)
}
</script>

<template>
  <section class="staff-assistant" aria-labelledby="staff-assistant-title">
    <header class="assistant-header">
      <div>
        <h1 id="staff-assistant-title">AI 助手</h1>
        <p>查询物业数据，核对业务记录。</p>
      </div>
      <el-button v-if="sessionVerified && (entries.length || draft)" @click="clearConversation">
        新对话
      </el-button>
    </header>

    <p v-if="!sessionVerified" class="assistant-feedback" role="status">正在核对登录会话…</p>
    <div v-else class="assistant-layout">
      <nav class="assistant-history" :class="{ 'assistant-history-empty': !entries.length }" aria-label="本次对话问题">
        <h2>本次对话</h2>
        <p v-if="!entries.length" class="history-empty">暂无查询</p>
        <ol v-else class="history-list">
          <li v-for="entry in entries" :key="entry.id">
            <button
              type="button"
              class="history-item"
              :aria-current="entry.id === activeId ? 'true' : undefined"
              :disabled="loading"
              @click="selectHistory(entry)"
            >
              {{ entry.question }}
            </button>
          </li>
        </ol>
      </nav>

      <section class="assistant-workspace" aria-label="业务问答">
        <form class="assistant-composer" @submit.prevent="submit">
          <label for="staff-assistant-question">输入查询问题</label>
          <textarea
            id="staff-assistant-question"
            ref="composer"
            v-model="draft"
            :maxlength="LIMIT"
            rows="2"
            :placeholder="entries.length ? '继续追问，或输入新的查询' : `例如，${suggestions[0]}`"
            @keydown="onComposerKeydown"
          />
          <div class="composer-actions">
            <span>Enter 查询 · Shift+Enter 换行</span>
            <el-button type="primary" native-type="submit" :disabled="!draft.trim()" :loading="loading">
              查询
            </el-button>
          </div>
        </form>

        <section v-if="!entries.length" class="assistant-suggestions" aria-labelledby="assistant-suggestions-title">
          <h2 id="assistant-suggestions-title">常用查询</h2>
          <ul>
            <li v-for="question in suggestions" :key="question">
              <button type="button" @click="fillSuggestion(question)">
                {{ question }}
              </button>
            </li>
          </ul>
        </section>

        <section v-else class="assistant-output" aria-label="查询结果" :aria-busy="loading">
          <p v-if="loading" class="assistant-feedback" role="status">
            正在查询「{{ pendingQuestion }}」…
          </p>
          <el-alert v-if="requestError" :title="requestError" type="error" :closable="false" show-icon />
          <template v-if="result && !loading">
            <p class="asked-question">{{ activeEntry?.question }}</p>
            <div class="response-heading">
              <h2>{{ STATUS_LABEL[result.status] ?? '查询结果' }}</h2>
              <p v-if="result.calledAt">查询时间 <time :datetime="result.calledAt">{{ displayTime(result.calledAt) }}</time></p>
            </div>
            <p class="response-message" role="status">{{ result.message }}</p>

            <dl
              v-if="conditions.length && !activeEntry?.multiTool"
              class="assistant-conditions"
              aria-label="实际查询条件"
            >
              <div v-for="condition in conditions" :key="condition.key">
                <dt>{{ condition.label }}</dt>
                <dd>{{ condition.value }}</dd>
              </div>
            </dl>
            <el-button
              v-if="focusedSection && activeEntry?.multiTool"
              size="small"
              @click="selectHistory(activeEntry)"
            >
              重新查询全部结果
            </el-button>

            <section
              v-for="({ section, target, recordTargets, hasRecordTargets, conditions: toolConditions }, index) in sections"
              :key="section.title + index"
              class="result-section"
              :aria-labelledby="`assistant-section-${index}`"
            >
              <div class="section-heading">
                <h3 :id="`assistant-section-${index}`">{{ section.title }}</h3>
                <RouterLink v-if="target" :to="target">
                  打开{{ destinationLabel(section.destination ?? '') }}
                </RouterLink>
              </div>
              <p v-if="section.summary" class="section-summary">{{ section.summary }}</p>
              <dl v-if="toolConditions.length" class="assistant-conditions" aria-label="实际查询条件">
                <div v-for="condition in toolConditions" :key="condition.key">
                  <dt>{{ condition.label }}</dt>
                  <dd>{{ condition.value }}</dd>
                </div>
              </dl>
              <div
                v-if="section.rows?.length && section.columns?.length"
                class="result-table-scroll"
                tabindex="0"
                role="region"
                :aria-label="`${section.title}明细`"
              >
                <table>
                  <thead>
                    <tr>
                      <th v-for="column in section.columns" :key="column.key" scope="col">{{ column.label }}</th>
                      <th v-if="hasRecordTargets" scope="col">业务记录</th>
                    </tr>
                  </thead>
                  <tbody>
                    <tr v-for="(row, rowIndex) in section.rows" :key="row.recordId ?? rowIndex">
                      <td v-for="column in section.columns" :key="column.key">{{ displayValue(row.values[column.key]) }}</td>
                      <td v-if="hasRecordTargets">
                        <RouterLink v-if="recordTargets[rowIndex]" :to="recordTargets[rowIndex]">
                          查看
                        </RouterLink>
                        <span v-else>—</span>
                      </td>
                    </tr>
                  </tbody>
                </table>
              </div>
              <p v-else-if="section.total === 0" class="section-summary">没有匹配记录。</p>
              <div v-if="section.total !== undefined" class="section-pagination">
                <span>共 {{ section.total }} 条<span v-if="pageCount(section) > 1 && (section.page ?? 1) <= pageCount(section)">，第 {{ section.page ?? 1 }} / {{ pageCount(section) }} 页</span></span>
                <div v-if="canPaginate(section)" class="page-buttons">
                  <el-button size="small" :disabled="(section.page ?? 1) <= 1" @click="turnPage(section, previousPage(section))">
                    上一页
                  </el-button>
                  <el-button
                    size="small"
                    :disabled="(section.page ?? 1) >= pageCount(section)"
                    @click="turnPage(section, (section.page ?? 1) + 1)"
                  >
                    下一页
                  </el-button>
                </div>
              </div>
            </section>

            <details v-if="calls.length || result.traceId" class="assistant-provenance">
              <summary>查看查询记录</summary>
              <ul v-if="calls.length">
                <li v-for="(call, index) in calls" :key="call.tool + index">
                  {{ toolLabel(call.tool) }} · {{ displayValue(call.status) }}
                  <time v-if="call.calledAt" :datetime="call.calledAt"> · {{ displayTime(call.calledAt) }}</time>
                </li>
              </ul>
              <p v-if="result.traceId">追踪编号 {{ result.traceId }}</p>
            </details>
          </template>
          <el-button v-if="retryQuery" class="assistant-retry" @click="retryQuery">
            重试本次查询
          </el-button>
        </section>
      </section>
    </div>
  </section>
</template>

<style scoped>
.staff-assistant {
  max-width: 90rem;
  margin: 0 auto;
  color: var(--color-text-primary);
}

.assistant-header,
.composer-actions,
.response-heading,
.section-heading,
.section-pagination {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: var(--spacing-2);
}

.assistant-header { margin: 0 0 var(--spacing-5); }
.assistant-header h1 { margin: 0; font-size: var(--font-size-h1); }
.assistant-header p { margin: var(--spacing-2) 0 0; color: var(--color-text-secondary); }

.assistant-layout {
  display: grid;
  grid-template-columns: minmax(10rem, 13rem) minmax(0, 1fr);
  background: var(--color-surface);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-lg);
  overflow: hidden;
}

.assistant-history {
  min-width: 0;
  padding: var(--spacing-5) var(--spacing-4);
  background: var(--color-page);
  border-right: 1px solid var(--color-border);
}

.assistant-history h2,
.assistant-suggestions h2 {
  margin: 0 0 var(--spacing-3);
  font-size: var(--font-size-h3);
}

.history-empty { margin: 0; color: var(--color-text-secondary); }
.history-list,
.assistant-suggestions ul { padding: 0; margin: 0; list-style: none; }
.history-list { display: grid; gap: var(--spacing-1); max-height: 35rem; overflow: auto; }

.history-item {
  display: block;
  width: 100%;
  min-height: 44px;
  padding: var(--spacing-2);
  border: 1px solid transparent;
  border-radius: var(--radius-sm);
  background: transparent;
  font: inherit;
  color: var(--color-text-regular);
  text-align: left;
  overflow-wrap: anywhere;
  cursor: pointer;
}

.history-item:hover:not(:disabled),
.history-item[aria-current='true'] {
  border-color: var(--color-brand-100);
  background: var(--color-brand-50);
  color: var(--color-brand-700);
}

.history-item:disabled { cursor: wait; }

.assistant-workspace { min-width: 0; padding: var(--spacing-5); }
.assistant-composer { display: grid; gap: var(--spacing-2); }
.assistant-composer label { font-weight: 600; }
.assistant-composer textarea {
  display: block;
  width: 100%;
  min-height: 6.5rem;
  box-sizing: border-box;
  resize: vertical;
  border: 1px solid var(--el-border-color);
  border-radius: var(--radius-md);
  padding: var(--spacing-3);
  font: inherit;
  line-height: 1.55;
  background: var(--color-surface);
  color: var(--color-text-primary);
}

.assistant-composer textarea::placeholder { color: var(--color-text-secondary); }
.assistant-composer textarea:hover { border-color: var(--color-text-secondary); }
.assistant-composer textarea:focus-visible,
.history-item:focus-visible,
.assistant-suggestions button:focus-visible,
.result-table-scroll:focus-visible,
.assistant-provenance summary:focus-visible {
  outline: 2px solid var(--color-brand-600);
  outline-offset: 2px;
}

.composer-actions span,
.response-heading p,
.section-pagination,
.section-summary,
.assistant-provenance {
  color: var(--color-text-secondary);
}

.assistant-suggestions,
.assistant-output {
  margin-top: var(--spacing-5);
  padding-top: var(--spacing-5);
  border-top: 1px solid var(--color-border);
}

.assistant-suggestions ul { display: flex; flex-wrap: wrap; gap: var(--spacing-2); }
.assistant-suggestions button {
  min-height: 44px;
  border: 1px solid var(--color-border);
  border-radius: var(--radius-sm);
  padding: var(--spacing-2) var(--spacing-3);
  background: var(--color-page);
  color: var(--color-text-primary);
  font: inherit;
  text-align: left;
  cursor: pointer;
}
.assistant-suggestions button:hover { border-color: var(--color-brand-600); }

.assistant-feedback,
.asked-question {
  margin: 0 0 var(--spacing-4);
  padding: var(--spacing-3);
  border-radius: var(--radius-md);
  background: var(--color-ai-50);
  color: var(--color-ai-600);
  overflow-wrap: anywhere;
}

.response-heading h2 { margin: 0; font-size: var(--font-size-h2); }
.response-heading p { margin: 0; }
.response-message { margin: var(--spacing-2) 0 0; white-space: pre-wrap; overflow-wrap: anywhere; }
.assistant-retry { margin-top: var(--spacing-3); min-height: 44px; }
.assistant-conditions {
  display: flex;
  flex-wrap: wrap;
  gap: var(--spacing-2) var(--spacing-5);
  margin: var(--spacing-4) 0 0;
  padding: var(--spacing-3);
  border-radius: var(--radius-md);
  background: var(--color-page);
}
.assistant-conditions div { min-width: 0; }
.assistant-conditions dt { color: var(--color-text-secondary); }
.assistant-conditions dd { margin: var(--spacing-1) 0 0; font-weight: 600; overflow-wrap: anywhere; }

.result-section { margin-top: var(--spacing-5); }
.section-heading h3 { margin: 0; font-size: var(--font-size-h3); }
.section-heading a,
.result-section td a { color: var(--color-brand-700); text-underline-offset: .15em; }
.section-summary { margin: var(--spacing-2) 0; overflow-wrap: anywhere; white-space: pre-wrap; }
.result-table-scroll {
  overflow: auto;
  margin-top: var(--spacing-2);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-md);
}
.result-table-scroll table { width: 100%; border-collapse: collapse; text-align: left; font-variant-numeric: tabular-nums; }
.result-table-scroll th,
.result-table-scroll td {
  padding: var(--spacing-3);
  vertical-align: top;
  min-width: 6rem;
  max-width: 30rem;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
}
.result-table-scroll th { background: var(--color-page); color: var(--color-text-regular); }
.result-table-scroll td { border-top: 1px solid var(--color-border); }
.section-pagination { margin-top: var(--spacing-2); }
.page-buttons { display: flex; align-items: center; }
.assistant-provenance { margin-top: var(--spacing-5); padding-top: var(--spacing-3); border-top: 1px solid var(--color-border); }
.assistant-provenance summary { cursor: pointer; width: fit-content; }
.assistant-provenance p,
.assistant-provenance li { overflow-wrap: anywhere; }

@media (max-width: 860px) {
  .assistant-header { align-items: flex-start; }
  .assistant-header > div { flex: 1; min-width: 0; }
  .assistant-header > .el-button { margin-top: var(--spacing-1); }
  .assistant-layout { grid-template-columns: minmax(0, 1fr); }
  .assistant-history { border-right: 0; border-bottom: 1px solid var(--color-border); padding: var(--spacing-3); }
  .assistant-history-empty { display: none; }
  .assistant-history h2 { margin-bottom: var(--spacing-2); }
  .history-list { display: flex; max-height: 7rem; flex-wrap: wrap; }
  .history-list li { max-width: 100%; }
  .assistant-workspace { padding: var(--spacing-3); }
  .assistant-composer textarea { min-height: 4.5rem; }
}

@media (hover: none) and (pointer: coarse) {
  .composer-actions { justify-content: flex-end; }
  .composer-actions span { display: none; }
}
</style>
