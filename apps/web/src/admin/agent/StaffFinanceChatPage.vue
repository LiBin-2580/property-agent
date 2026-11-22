<script setup lang="ts">
import { nextTick, ref, watch } from 'vue'
import { useStaffFinanceChat } from './useStaffFinanceChat'
import FinancePayerBills from './FinancePayerBills.vue'
import StaffFinanceChatHistory from './StaffFinanceChatHistory.vue'
import StaffPeriodClarification from './StaffPeriodClarification.vue'
import StaffFinanceTurnInsights from './StaffFinanceTurnInsights.vue'

const {
  entries, draft, verified, enabled, loopEnabled, canStartLoop, catalogAvailable, busy, alert, receiptState, pendingKey, canAsk,
  ask, retry, clarify, recover, abandon, refresh, startNew, drillAccess, historyEgressEnabled,
  canReadHistory, historyOpen, historyList, historyTurns, historySelection, historyLoading, historyError, toggleHistory, readHistory,
  historyListCursor, historyTurnsCursor, updateSavedConversation, streamEnabled, stopping, stopQuery,
  canReadInsights, insightsTurnId, insightsOrigin, turnTrace, insightsLoading, insightsError, feedbackSaved, toggleTurnInsights, requestTurnInsights,
  toolTracePromptEnabled,
} = useStaffFinanceChat()
const timeline = ref<InstanceType<typeof window.HTMLElement>>()
const input = ref<InstanceType<typeof window.HTMLTextAreaElement>>()
const formatter = new Intl.DateTimeFormat('zh-CN', {
  timeZone: 'Asia/Shanghai', dateStyle: 'short', timeStyle: 'medium',
})
function toolLabel(id: string) {
  const names: Record<string, string> = {'fin.bills.unpaid_query':'查询未缴账单','fin.bills.collection_summary':'查询收款汇总','fin.collection.tasks':'查询催缴任务'}
  return names[id] || '查询工具'
}
function fillExample() {
  draft.value = '3 月还有几个人没交物业费？'
  input.value?.focus()
}
async function beginConversation() {
  startNew()
  await nextTick()
  input.value?.focus()
}
function shortcut(event: InstanceType<typeof window.KeyboardEvent>) {
  if (event.isComposing || event.key !== 'Enter' || !(event.ctrlKey || event.metaKey)) return
  event.preventDefault()
  ask()
}
watch([
  () => entries.value.length,
  () => entries.value.at(-1)?.turn?.status,
  () => entries.value.at(-1)?.turn?.steps?.length,
  () => entries.value.at(-1)?.turn?.answer,
], async () => {
  await nextTick()
  const list = timeline.value
  if (list) list.scrollTop = list.scrollHeight
})
</script>

<template>
  <main class="finance-chat" aria-labelledby="chat-title">
    <header class="page-heading">
      <div><p>AI 助手</p><h1 id="chat-title">工作对话</h1></div>
      <div class="heading-actions">
        <button
          v-if="canReadHistory" class="text-button history-toggle" type="button"
          :aria-expanded="historyOpen" :aria-controls="historyOpen ? 'finance-chat-history' : undefined" @click="toggleHistory"
        >
          历史对话
        </button>
        <button v-if="verified && canStartLoop && entries.length" class="text-button" type="button" :disabled="!canAsk" @click="beginConversation">新对话</button>
      </div>
    </header>
    <StaffFinanceChatHistory
      v-if="canReadHistory && historyOpen" :conversations="historyList" :turns="historyTurns"
      :selection="historySelection" :loading="historyLoading" :error="historyError"
      :more-sessions="!!historyListCursor" :more-turns="!!historyTurnsCursor" @select="readHistory"
      @more-sessions="readHistory('', true)" @more-turns="readHistory(historySelection, true)"
      @rename="updateSavedConversation" @remove="updateSavedConversation()"
    >
      <template #insights="{ turnId }">
        <button v-if="canReadInsights" type="button" class="text-button"
          :aria-expanded="insightsOrigin === 'history' && insightsTurnId === turnId"
          @click="toggleTurnInsights(turnId, 'history')">执行时间线与反馈</button>
        <StaffFinanceTurnInsights
          v-if="insightsOrigin === 'history' && insightsTurnId === turnId" :key="turnId"
          :trace="turnTrace" :loading="insightsLoading" :error="insightsError" :saved="feedbackSaved" :tool-label="toolLabel"
          @read="requestTurnInsights(turnId)" @save="requestTurnInsights(turnId, $event)"
        />
      </template>
    </StaffFinanceChatHistory>
    <section class="conversation" aria-label="财务工作对话">
      <template v-if="!verified">
        <p class="notice" role="status">{{ alert || '正在核对当前账号…' }}</p>
        <button v-if="alert" class="text-button" type="button" @click="refresh">重新核验</button>
      </template>
      <p v-else-if="!enabled" class="notice" role="status">当前小区尚未开通财务工作对话。</p>
      <p v-else-if="!loopEnabled" class="notice" role="status">当前小区尚未开通 DeepSeek 查询。</p>
      <p v-else-if="!catalogAvailable" class="notice" role="alert">查询服务不可用，请联系管理员核对工具目录。</p>
      <p v-else-if="!canStartLoop" class="notice" role="status">当前角色暂无可用查询工具。</p>
      <template v-else>
        <div ref="timeline" class="timeline" role="log" aria-label="本次对话">
          <div v-if="!entries.length" class="starting">
            <h2>查询物业业务</h2>
            <p>可查询未缴物业费、按收款日期统计的实收金额，以及催缴任务。</p>
            <button type="button" class="example" :disabled="!canAsk" @click="fillExample">3 月还有几个人没交物业费？</button>
          </div>
          <article v-for="entry in entries" :key="entry.key" class="exchange">
            <p class="ask"><span class="sr-only">我的问题：</span>{{ entry.question }}</p>
            <div class="answer">
              <p class="speaker">物业助手</p>
              <template v-if="entry.turn">
                <p v-if="entry.turn.activeTool" class="meta" role="status">正在执行：{{ toolLabel(entry.turn.activeTool.toolId) }}</p>
                <ol v-if="entry.turn.steps?.length" class="trace" aria-label="查询步骤">
                  <li v-for="step in entry.turn.steps" :key="step.stepNo">
                    <span>{{ toolLabel(step.toolId) }}</span>
                    <small>{{ step.status === 'OK' ? '已查' : step.status === 'REJECTED' ? '已拒绝' : '读取失败' }} · {{ step.durationMs }} ms</small>
                  </li>
                </ol>
                <p v-if="entry.turn.status === 'SUCCEEDED' && (entry.turn.answer || entry.turn.displayContent)" class="loop-answer">{{ entry.turn.answer || entry.turn.displayContent }}</p>
                <p v-if="entry.turn.filters" class="query-scope">
                  <span>{{ entry.turn.filters.period }} 物业费</span>
                  <span>{{ entry.turn.filters.minArrearsDays == null ? '全部未缴' : '逾期满 ' + entry.turn.filters.minArrearsDays + ' 天' }}</span>
                  <span>统计日 {{ entry.turn.filters.asOfDate }}（上海）</span>
                </p>
                <template v-if="entry.turn.status === 'SUCCEEDED' && entry.turn.result">
                  <dl class="totals">
                    <div><dt>已识别责任人</dt><dd>{{ entry.turn.result.people }} <small>人</small></dd></div>
                    <div><dt>未缴账单</dt><dd>{{ entry.turn.result.bills }} <small>张</small></dd></div>
                    <div><dt>未收金额（元）</dt><dd>{{ entry.turn.result.amount }}</dd></div>
                  </dl>
                  <p v-if="entry.turn.result.unassignedBills" class="unassigned">
                    其中 {{ entry.turn.result.unassignedBills }} 张账单尚未确定缴费责任人，未收 {{ entry.turn.result.unassignedAmount }} 元。
                  </p>
                  <p v-if="!entry.turn.result.bills">当前条件下没有未缴账单。</p>
                  <div v-else-if="entry.turn.result.billNos.length" class="references">
                    <details :open="entry.turn.result.billNos.length <= 6">
                      <summary>账单编号（{{ entry.turn.result.billNos.length }} 个）</summary>
                      <ul><li v-for="no in entry.turn.result.billNos" :key="no">{{ no }}</li></ul>
                    </details>
                  </div>
                  <p v-if="entry.turn.result.billNos.length < entry.turn.result.bills" class="meta">
                    汇总包含全部 {{ entry.turn.result.bills }} 张账单，编号仅展示本次返回的 {{ entry.turn.result.billNos.length }} 个。
                  </p>
                  <p class="meta">读取时间 {{ formatter.format(new Date(entry.turn.result.readAt)) }}（上海）</p>
                  <FinancePayerBills
                    v-if="entry.turn.result.people && drillAccess" :turn-id="entry.turn.turnId"
                    :access="drillAccess" @revalidate="refresh"
                  />
                </template>
                <div v-else-if="entry.turn.status === 'SUBMITTED' || entry.turn.status === 'RUNNING'">
                  <p class="meta" role="status">正在查询…</p>
                  <el-button v-if="streamEnabled" link type="primary" :disabled="stopping" @click="stopQuery">停止查询</el-button>
                </div>
                <p v-else-if="entry.turn.status === 'CANCELLED'" role="status">本轮已停止。</p>
                <template v-else-if="entry.turn.status === 'FAILED'">
                  <p class="failed">{{ entry.turn.message || '本次读取失败，尚未取得结果。' }}</p>
                  <button v-if="entry.turn.canRetry" type="button" class="text-button" :disabled="!canAsk" @click="retry(entry)">重试这次查询</button>
                </template>
                <StaffPeriodClarification
                  v-else-if="entry.turn.status === 'CLARIFY' && entry.turn.clarification"
                  :turn-id="entry.turn.turnId" :card="entry.turn.clarification"
                  :active="entry.turn.turnId === entries.at(-1)?.turn?.turnId" :disabled="!canAsk"
                  @choose="clarify(entry, $event)"
                />
                <p v-else-if="entry.turn.displayAvailable === false && !entry.turn.answer">本轮只保留查询状态。</p>
                <p v-else-if="entry.turn.status === 'CLARIFY'">{{ entry.turn.message || '请说明要查哪个月的物业费。' }}</p>
                <p v-else-if="!entry.turn.answer && !entry.turn.displayContent">上次查询已完成。如需查看当前明细，请重新提问。</p>
                <template v-if="canReadInsights && entry.turn.conversationId && entry.turn.displayAvailable !== false
                  && entry.turn.status !== 'SUBMITTED' && entry.turn.status !== 'RUNNING'">
                  <button type="button" class="text-button"
                    :aria-expanded="insightsOrigin === 'current' && insightsTurnId === entry.turn.turnId"
                    @click="toggleTurnInsights(entry.turn.turnId, 'current')">执行时间线与反馈</button>
                  <StaffFinanceTurnInsights
                    v-if="insightsOrigin === 'current' && insightsTurnId === entry.turn.turnId" :key="entry.turn.turnId"
                    :trace="turnTrace" :loading="insightsLoading" :error="insightsError" :saved="feedbackSaved" :tool-label="toolLabel"
                    @read="requestTurnInsights(entry.turn.turnId)" @save="requestTurnInsights(entry.turn.turnId, $event)"
                  />
                </template>
              </template>
              <p v-else class="meta">{{ busy ? '正在查询…' : '等待确认原请求状态。' }}</p>
            </div>
          </article>
        </div>
        <div v-if="pendingKey && receiptState !== 'idle'" class="feedback" role="status">
          <p>{{ receiptState === 'absent' ? '暂未找到原请求，它仍可能正在受理。' : '暂时无法确认查询是否已受理。' }}</p>
          <button type="button" class="text-button" :disabled="busy" @click="recover">查找原请求</button>
          <button v-if="receiptState === 'absent'" class="text-button" type="button" :disabled="busy" @click="abandon">结束查找，继续提问</button>
        </div>
        <p v-if="alert" class="feedback failed" role="alert">{{ alert }}</p>
        <form class="composer" @submit.prevent="ask">
          <p class="disclosure">
            {{ historyEgressEnabled ? '问题、获准的近期查询条件和本次查询结果将发送至 DeepSeek 处理。' : '问题与查询结果将发送至 DeepSeek 处理。' }}
            <span v-if="toolTracePromptEnabled">近期工具的类别和状态也可能被使用。</span>
          </p>
          <label for="finance-question">问题</label>
          <textarea
            id="finance-question" ref="input" v-model="draft" rows="2" maxlength="300"
            placeholder="输入业务问题，或继续上一次查询…" @keydown="shortcut"
          />
          <div class="actions">
            <span class="shortcut">Ctrl / ⌘ + Enter 发送</span>
            <el-button type="primary" native-type="submit" :disabled="!canAsk || !draft.trim()">发送</el-button>
          </div>
        </form>
      </template>
    </section>
  </main>
</template>

<style scoped>
.disclosure { font-size:.85rem; color:var(--color-text-secondary); margin:0 0 .55rem; }
.trace { padding-inline-start:1.55rem; margin:.55rem 0; }
.trace li { padding:.16rem 0; }
.trace small { margin-inline-start:.65rem; color:var(--color-text-secondary); }
.loop-answer { white-space:pre-wrap; overflow-wrap:anywhere; line-height:1.65; }
.finance-chat { max-width: 56rem; }
.page-heading { display: flex; align-items: flex-end; justify-content: space-between; gap: 12px; margin-bottom: 16px; }
.heading-actions { display: flex; flex-wrap: wrap; justify-content: flex-end; }
.history-toggle { min-height: 36px; }
.history-toggle:hover, .history-toggle[aria-expanded=true] { text-decoration: underline; text-underline-offset: .18em; }
.page-heading p { margin: 0 0 6px; font-size: .85rem; color: var(--color-text-secondary); }
.page-heading h1 { margin: 0; font-size: clamp(1.5rem, 3vw, 1.875rem); }
.conversation { background: white; border: 1px solid var(--color-border); border-radius: 10px; overflow: hidden; }
.notice, .starting { margin: 0; padding: clamp(20px, 4vw, 40px); }
.notice + .text-button { margin: 0 24px 20px; }
.timeline { max-height: 58vh; overflow-y: auto; overscroll-behavior: contain; }
.starting h2 { margin: 0; font-size: 1.15rem; }
.starting p, .meta, .query-scope, .shortcut { color: var(--color-text-secondary); }
.starting p { margin: 9px 0 18px; }
.example { background: var(--color-brand-50, #f4f6ff); color: var(--color-brand-700); padding: 9px 14px; border: 1px solid var(--color-border); border-radius: 6px; font: inherit; cursor: pointer; }
.exchange { padding: 20px clamp(16px, 3vw, 30px); }
.exchange + .exchange { border-top: 1px solid var(--color-border); }
.ask { background: var(--color-brand-50, #f4f6ff); border-radius: 8px; width: fit-content; max-width: 85%; margin: 0 0 15px auto; padding: 9px 13px; white-space: pre-wrap; overflow-wrap: anywhere; }
.answer p { margin: 6px 0; }
.speaker { font-weight: 650; color: var(--color-ai-600); }
.query-scope, .meta { font-size: .825rem; line-height: 1.65; }
.query-scope { display: flex; flex-wrap: wrap; column-gap: .9em; }
.totals { display: flex; flex-wrap: wrap; gap: 12px clamp(18px, 4vw, 42px); margin: 14px 0; }
.totals dt { font-size: .82rem; color: var(--color-text-secondary); }
.totals dd { margin: 3px 0 0; font-size: 1.25rem; font-variant-numeric: tabular-nums; font-weight: 650; overflow-wrap: anywhere; }
.totals small { font-size: .85rem; font-weight: 400; }
.references { margin: 12px 0 5px; font-size: .85rem; }
.references summary { cursor: pointer; }
.references ul { display: flex; flex-wrap: wrap; gap: 5px 16px; list-style: none; padding: 0; margin: 6px 0; }
.references li { font-variant-numeric: tabular-nums; overflow-wrap: anywhere; }
.unassigned { font-size: .9rem; }
.failed { color: var(--color-danger-text); }
.composer, .feedback { border-top: 1px solid var(--color-border); padding: 14px clamp(16px, 3vw, 30px); }
.composer label { display: block; margin-bottom: 6px; font-weight: 600; }
.composer textarea { display: block; box-sizing: border-box; resize: vertical; width: 100%; min-height: 4rem; border: 1px solid var(--color-border-strong); border-radius: 6px; padding: 9px 12px; color: inherit; font: inherit; line-height: 1.6; }
.composer textarea:focus-visible, button:focus-visible, summary:focus-visible { outline: 2px solid var(--color-brand-600); outline-offset: 2px; }
.actions { display: flex; justify-content: space-between; align-items: center; gap: 10px; margin-top: 9px; }
.shortcut { font-size: .77rem; }
.text-button { background: none; border: none; color: var(--color-brand-700); min-height: 30px; padding: 2px 8px 2px 0; font: inherit; cursor: pointer; }
button:disabled { opacity: .55; cursor: default; }
.feedback p { margin: 0 0 5px; }
.sr-only { position: absolute; width: 1px; height: 1px; clip-path: inset(50%); overflow: hidden; }
@media (max-width: 600px) {
  .ask { max-width: 95%; }
  .shortcut { display: none; }
  .actions { justify-content: flex-end; }
  .timeline { max-height: 52vh; }
}
</style>
