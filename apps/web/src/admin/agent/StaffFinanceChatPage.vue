<script setup lang="ts">
import { computed, nextTick, ref, watch } from 'vue'
import { useStaffFinanceChat } from './useStaffFinanceChat'
import { useAuthStore } from '@/stores/auth'
import { chatCapabilityDescription, chatCapabilityTags, role002WithoutChatTools, visibleChatExamples } from './staffChatCapabilities'
import FinancePayerBills from './FinancePayerBills.vue'
import StaffFinanceChatHistory from './StaffFinanceChatHistory.vue'
import StaffPeriodClarification from './StaffPeriodClarification.vue'
import StaffFinanceTurnInsights from './StaffFinanceTurnInsights.vue'

const auth = useAuthStore()

const {
  entries, draft, verified, enabled, loopEnabled, canStartLoop, availableTools, catalogAvailable, busy, alert, receiptState, pendingKey, canAsk,
  ask, retry, clarify, recover, abandon, refresh, startNew, drillAccess, historyEgressEnabled,
  canReadHistory, historyOpen, historyList, historyTurns, historySelection, historyLoading, historyError, toggleHistory, readHistory,
  historyListCursor, historyTurnsCursor, updateSavedConversation, streamEnabled, stopping, stopQuery,
  canReadInsights, insightsTurnId, insightsOrigin, insightsMode, draftHelpful, turnTrace, insightsLoading, insightsError, feedbackSaved,
  toggleTurnInsights, openTurnFeedback, requestTurnInsights, toolTracePromptEnabled,
} = useStaffFinanceChat()

const timeline = ref<InstanceType<typeof window.HTMLElement>>()
const input = ref<InstanceType<typeof window.HTMLTextAreaElement>>()
const formatter = new Intl.DateTimeFormat('zh-CN', {
  timeZone: 'Asia/Shanghai', dateStyle: 'short', timeStyle: 'medium',
})

const examples = computed(() => visibleChatExamples(availableTools.value))

const capabilityTags = computed(() => chatCapabilityTags(availableTools.value))

const capabilityDescription = computed(() => chatCapabilityDescription(availableTools.value))

const role002Fallback = computed(() => role002WithoutChatTools(auth.user?.roles ?? [], availableTools.value))

function toolLabel(id: string) {
  const names: Record<string, string> = {
    'fin.bills.unpaid_query': '查询未缴账单',
    'fin.bills.collection_summary': '查询收款汇总',
    'fin.bills.query': '查询账单明细',
    'fin.arrears.query': '查询欠费概况',
    'fin.charge_standard.query': '查询收费标准',
    'fin.collection.tasks': '查询催缴任务',
    'ops.audit.query': '查询审计概况',
    'ops.approval.query': '查询审批概况',
    'ops.audit_exception.query': '查询审计异常处置',
    'ops.dashboard.overview': '查询运营看板',
    'kb.article.search': '检索制度知识',
    'wo.work_order.overview': '查询工单概况',
    'cs.conversation.overview': '查询会话统计',
  }
  return names[id] || '查询工具'
}

function fillExample(prompt: string) {
  draft.value = prompt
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

function isFeedbackSelected(turnId: string, origin: 'current' | 'history', helpful: boolean) {
  if (insightsOrigin.value !== origin || insightsTurnId.value !== turnId) return false
  if (insightsMode.value === 'feedback' && draftHelpful.value === helpful) return true
  return turnTrace.value?.turnId === turnId && turnTrace.value.feedback?.helpful === helpful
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
      <div class="heading-copy">
        <span class="ai-orb" aria-hidden="true" />
        <div>
          <p class="eyebrow">AI 助手</p>
          <h1 id="chat-title">工作对话</h1>
        </div>
      </div>
      <div class="heading-actions">
        <button
          v-if="canReadHistory"
          class="toolbar-btn history-toggle"
          :class="{ 'is-active': historyOpen }"
          type="button"
          :aria-expanded="historyOpen"
          :aria-controls="historyOpen ? 'finance-chat-history' : undefined"
          @click="toggleHistory"
        >
          <svg class="btn-icon" viewBox="0 0 20 20" fill="none" aria-hidden="true">
            <circle cx="10" cy="10" r="7.2" stroke="currentColor" stroke-width="1.7" />
            <path d="M10 6.2v4.1l2.7 1.6" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round" />
          </svg>
          <span>历史对话</span>
        </button>
        <button
          v-if="verified && canStartLoop && entries.length"
          class="toolbar-btn"
          type="button"
          :disabled="!canAsk"
          @click="beginConversation"
        >
          <svg class="btn-icon" viewBox="0 0 20 20" fill="none" aria-hidden="true">
            <path d="M10 4.5v11M4.5 10h11" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" />
          </svg>
          <span>新对话</span>
        </button>
      </div>
    </header>

    <div class="chat-workspace" :class="{ 'has-history': canReadHistory && historyOpen }">
      <StaffFinanceChatHistory
        v-if="canReadHistory && historyOpen"
        :conversations="historyList"
        :turns="historyTurns"
        :selection="historySelection"
        :loading="historyLoading"
        :error="historyError"
        :more-sessions="!!historyListCursor"
        :more-turns="!!historyTurnsCursor"
        @select="readHistory"
        @more-sessions="readHistory('', true)"
        @more-turns="readHistory(historySelection, true)"
        @rename="updateSavedConversation"
        @remove="updateSavedConversation()"
        @close="toggleHistory"
      >
        <template #insights="{ turnId }">
          <div v-if="canReadInsights" class="turn-footer turn-footer-compact">
            <div class="quick-feedback">
              <button
                type="button"
                class="pill-action"
                :aria-pressed="isFeedbackSelected(turnId, 'history', true)"
                @click="openTurnFeedback(turnId, 'history', true)"
              >
                有用
              </button>
              <button
                type="button"
                class="pill-action"
                :aria-pressed="isFeedbackSelected(turnId, 'history', false)"
                @click="openTurnFeedback(turnId, 'history', false)"
              >
                需改进
              </button>
            </div>
            <button
              type="button"
              class="text-button trace-toggle"
              :aria-expanded="insightsOrigin === 'history' && insightsTurnId === turnId && insightsMode === 'trace'"
              @click="toggleTurnInsights(turnId, 'history')"
            >
              执行时间线
            </button>
          </div>
          <StaffFinanceTurnInsights
            v-if="insightsOrigin === 'history' && insightsTurnId === turnId"
            :key="turnId"
            :mode="insightsMode"
            :initial-helpful="draftHelpful"
            :trace="turnTrace"
            :loading="insightsLoading"
            :error="insightsError"
            :saved="feedbackSaved"
            :tool-label="toolLabel"
            @read="requestTurnInsights(turnId)"
            @save="requestTurnInsights(turnId, $event)"
          />
        </template>
      </StaffFinanceChatHistory>

      <section class="conversation" aria-label="财务工作对话">
        <template v-if="!verified">
          <div class="state-card">
            <p class="notice" role="status">{{ alert || '正在核对当前账号…' }}</p>
            <el-button v-if="alert" plain type="primary" @click="refresh">重新核验</el-button>
          </div>
        </template>
        <div v-else-if="!enabled" class="state-card">
          <p class="notice" role="status">当前小区尚未开通财务工作对话。</p>
        </div>
        <div v-else-if="!loopEnabled" class="state-card">
          <p class="notice" role="status">当前小区尚未开通 DeepSeek 查询。</p>
        </div>
        <div v-else-if="!catalogAvailable" class="state-card state-card-danger">
          <p class="notice" role="alert">查询服务不可用，请联系管理员核对工具目录。</p>
        </div>
        <div v-else-if="!canStartLoop" class="state-card">
          <template v-if="role002Fallback">
            <p class="notice" role="status">当前角色暂未开通工作对话查询工具。客服可使用「待派工单与候选查询」完成派单辅助。</p>
            <RouterLink class="toolbar-btn state-link" to="/admin/staff-assistant/dispatch-advice">
              前往待派工单与候选查询
            </RouterLink>
          </template>
          <p v-else class="notice" role="status">当前角色暂无可用查询工具。</p>
        </div>

        <template v-else>
          <div ref="timeline" class="timeline" role="log" aria-label="本次对话">
            <div v-if="!entries.length" class="starting">
              <div class="starting-inner">
                <div class="starting-head">
                  <h2>查询物业业务</h2>
                  <p v-if="capabilityDescription">{{ capabilityDescription }}</p>
                </div>
                <div class="example-grid">
                  <button
                    v-for="item in examples"
                    :key="item.prompt"
                    type="button"
                    class="example-card"
                    :disabled="!canAsk"
                    @click="fillExample(item.prompt)"
                  >
                    <div class="example-card-top">
                      <span class="example-tag">
                        <svg class="example-icon" viewBox="0 0 20 20" fill="none" aria-hidden="true">
                          <template v-if="item.icon === 'chart'">
                            <path d="M4 16V4m0 12h12" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" />
                            <path d="M7 13l2.6-3 2.4 1.6L15 7.5" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round" />
                          </template>
                          <template v-else-if="item.icon === 'clock'">
                            <circle cx="10" cy="10" r="6.8" stroke="currentColor" stroke-width="1.7" />
                            <path d="M10 6.5v3.8l2.5 1.5" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round" />
                          </template>
                          <template v-else-if="item.icon === 'bell'">
                            <path d="M10 3.5a4.2 4.2 0 0 1 4.2 4.2v2.9l1.3 2H4.5l1.3-2V7.7A4.2 4.2 0 0 1 10 3.5z" stroke="currentColor" stroke-width="1.7" stroke-linejoin="round" />
                            <path d="M8.3 15.2a1.8 1.8 0 0 0 3.4 0" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" />
                          </template>
                          <template v-else>
                            <path d="M5.5 3.5h6.2l2.8 2.8v10.2h-9V3.5z" stroke="currentColor" stroke-width="1.7" stroke-linejoin="round" />
                            <path d="M8 9.5h4M8 12.5h3" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" />
                          </template>
                        </svg>
                        <span>{{ item.tag }}</span>
                      </span>
                      <svg class="example-arrow" viewBox="0 0 20 20" fill="none" aria-hidden="true">
                        <path d="M6.5 13.5l7-7M8.5 6.5h5v5" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round" />
                      </svg>
                    </div>
                    <span class="example-prompt">{{ item.prompt }}</span>
                  </button>
                </div>
              </div>
            </div>

            <article v-for="entry in entries" :key="entry.key" class="exchange">
              <div class="exchange-inner">
                <p class="ask"><span class="sr-only">我的问题：</span>{{ entry.question }}</p>
                <div class="answer">
                  <div class="speaker-row">
                    <span class="ai-orb ai-orb-sm" aria-hidden="true" />
                    <p class="speaker">物业助手</p>
                    <span
                      v-if="entry.turn && (entry.turn.status === 'SUBMITTED' || entry.turn.status === 'RUNNING')"
                      class="turn-status is-running"
                    >
                      <span class="status-pulse" aria-hidden="true" />
                      处理中
                    </span>
                    <span v-else-if="entry.turn?.status === 'CLARIFY'" class="turn-status is-clarify">待补充条件</span>
                    <span v-else-if="entry.turn?.status === 'CANCELLED'" class="turn-status is-cancelled">已停止</span>
                    <span v-else-if="entry.turn?.status === 'FAILED'" class="turn-status is-failed">读取失败</span>
                  </div>

                  <template v-if="entry.turn">
                    <div v-if="entry.turn.activeTool" class="active-tool-banner" role="status">
                      <span class="status-pulse" aria-hidden="true" />
                      <span>正在执行：{{ toolLabel(entry.turn.activeTool.toolId) }}</span>
                    </div>

                    <ol v-if="entry.turn.steps?.length" class="trace" aria-label="查询步骤">
                      <li v-for="step in entry.turn.steps" :key="step.stepNo" class="trace-chip" :class="'is-' + step.status.toLowerCase()">
                        <span class="trace-dot" aria-hidden="true" />
                        <span class="trace-name">{{ toolLabel(step.toolId) }}</span>
                        <small>{{ step.status === 'OK' ? '已查' : step.status === 'REJECTED' ? '已拒绝' : '读取失败' }} · {{ step.durationMs }} ms</small>
                      </li>
                    </ol>

                    <p
                      v-if="entry.turn.status === 'SUCCEEDED' && (entry.turn.answer || entry.turn.displayContent)"
                      class="loop-answer"
                    >
                      {{ entry.turn.answer || entry.turn.displayContent }}
                    </p>

                    <p v-if="entry.turn.filters" class="query-scope">
                      <span class="scope-chip">{{ entry.turn.filters.period }} 物业费</span>
                      <span class="scope-chip">{{ entry.turn.filters.minArrearsDays == null ? '全部未缴' : '逾期满 ' + entry.turn.filters.minArrearsDays + ' 天' }}</span>
                      <span class="scope-chip">统计日 {{ entry.turn.filters.asOfDate }}（上海）</span>
                    </p>

                    <template v-if="entry.turn.status === 'SUCCEEDED' && entry.turn.result">
                      <dl class="totals">
                        <div class="total-card">
                          <dt>已识别责任人</dt>
                          <dd>{{ entry.turn.result.people }} <small>人</small></dd>
                        </div>
                        <div class="total-card">
                          <dt>未缴账单</dt>
                          <dd>{{ entry.turn.result.bills }} <small>张</small></dd>
                        </div>
                        <div class="total-card total-card-accent">
                          <dt>未收金额（元）</dt>
                          <dd>{{ entry.turn.result.amount }}</dd>
                        </div>
                      </dl>
                      <p v-if="entry.turn.result.unassignedBills" class="unassigned">
                        其中 {{ entry.turn.result.unassignedBills }} 张账单尚未确定缴费责任人，未收 {{ entry.turn.result.unassignedAmount }} 元。
                      </p>
                      <p v-if="!entry.turn.result.bills" class="empty-result">当前条件下没有未缴账单。</p>
                      <div v-else-if="entry.turn.result.billNos.length" class="references">
                        <details :open="entry.turn.result.billNos.length <= 6">
                          <summary>账单编号（{{ entry.turn.result.billNos.length }} 个）</summary>
                          <ul>
                            <li v-for="no in entry.turn.result.billNos" :key="no">{{ no }}</li>
                          </ul>
                        </details>
                      </div>
                      <p v-if="entry.turn.result.billNos.length < entry.turn.result.bills" class="meta">
                        汇总包含全部 {{ entry.turn.result.bills }} 张账单，编号仅展示本次返回的 {{ entry.turn.result.billNos.length }} 个。
                      </p>
                      <p class="meta">读取时间 {{ formatter.format(new Date(entry.turn.result.readAt)) }}（上海）</p>
                      <FinancePayerBills
                        v-if="entry.turn.result.people && drillAccess"
                        :turn-id="entry.turn.turnId"
                        :access="drillAccess"
                        @revalidate="refresh"
                      />
                    </template>

                    <div v-else-if="entry.turn.status === 'SUBMITTED' || entry.turn.status === 'RUNNING'" class="running-bar">
                      <p class="running-text" role="status">
                        <span class="typing-dots" aria-hidden="true"><span /><span /><span /></span>
                        <span>正在查询…</span>
                      </p>
                      <el-button v-if="streamEnabled" size="small" plain type="danger" :disabled="stopping" @click="stopQuery">停止查询</el-button>
                    </div>

                    <p v-else-if="entry.turn.status === 'CANCELLED'" class="status-note" role="status">本轮已停止。</p>

                    <template v-else-if="entry.turn.status === 'FAILED'">
                      <div class="failed-box">
                        <p class="failed">{{ entry.turn.message || '本次读取失败，尚未取得结果。' }}</p>
                        <el-button v-if="entry.turn.canRetry" size="small" plain type="primary" :disabled="!canAsk" @click="retry(entry)">重试这次查询</el-button>
                      </div>
                    </template>

                    <StaffPeriodClarification
                      v-else-if="entry.turn.status === 'CLARIFY' && entry.turn.clarification"
                      :turn-id="entry.turn.turnId"
                      :card="entry.turn.clarification"
                      :active="entry.turn.turnId === entries.at(-1)?.turn?.turnId"
                      :disabled="!canAsk"
                      @choose="clarify(entry, $event)"
                    />

                    <p v-else-if="entry.turn.displayAvailable === false && !entry.turn.answer" class="meta">本轮只保留查询状态。</p>
                    <p v-else-if="entry.turn.status === 'CLARIFY'" class="status-note">{{ entry.turn.message || '请说明要查哪个月的物业费。' }}</p>
                    <p v-else-if="!entry.turn.answer && !entry.turn.displayContent" class="meta">上次查询已完成。如需查看当前明细，请重新提问。</p>

                    <template
                      v-if="canReadInsights && entry.turn.conversationId && entry.turn.displayAvailable !== false
                        && entry.turn.status !== 'SUBMITTED' && entry.turn.status !== 'RUNNING'"
                    >
                      <div class="turn-footer">
                        <div class="quick-feedback" role="group" aria-label="快捷评价">
                          <button
                            type="button"
                            class="pill-action"
                            :aria-pressed="isFeedbackSelected(entry.turn.turnId, 'current', true)"
                            @click="openTurnFeedback(entry.turn.turnId, 'current', true)"
                          >
                            <svg class="action-icon" viewBox="0 0 20 20" fill="none" aria-hidden="true">
                              <path d="M6.5 9.5V16H4.2a1 1 0 0 1-1-1v-4.5a1 1 0 0 1 1-1h2.3zm0 0l2.8-5.2a1.3 1.3 0 0 1 2.4.7v2.8h3.3a1.5 1.5 0 0 1 1.5 1.8l-1 5.1a1.5 1.5 0 0 1-1.5 1.3H6.5" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round" />
                            </svg>
                            <span>有用</span>
                          </button>
                          <button
                            type="button"
                            class="pill-action"
                            :aria-pressed="isFeedbackSelected(entry.turn.turnId, 'current', false)"
                            @click="openTurnFeedback(entry.turn.turnId, 'current', false)"
                          >
                            <svg class="action-icon" viewBox="0 0 20 20" fill="none" aria-hidden="true">
                              <path d="M13.5 10.5V4h2.3a1 1 0 0 1 1 1v4.5a1 1 0 0 1-1 1h-2.3zm0 0l-2.8 5.2a1.3 1.3 0 0 1-2.4-.7v-2.8H5a1.5 1.5 0 0 1-1.5-1.8l1-5.1A1.5 1.5 0 0 1 6 4h7.5" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round" />
                            </svg>
                            <span>需改进</span>
                          </button>
                        </div>
                        <button
                          type="button"
                          class="text-button trace-toggle"
                          :aria-expanded="insightsOrigin === 'current' && insightsTurnId === entry.turn.turnId && insightsMode === 'trace'"
                          @click="toggleTurnInsights(entry.turn.turnId, 'current')"
                        >
                          <svg class="action-icon" viewBox="0 0 20 20" fill="none" aria-hidden="true">
                            <path d="M4 6h12M4 10h8M4 14h10" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" />
                          </svg>
                          <span>执行时间线</span>
                        </button>
                      </div>
                      <StaffFinanceTurnInsights
                        v-if="insightsOrigin === 'current' && insightsTurnId === entry.turn.turnId"
                        :key="entry.turn.turnId"
                        :mode="insightsMode"
                        :initial-helpful="draftHelpful"
                        :trace="turnTrace"
                        :loading="insightsLoading"
                        :error="insightsError"
                        :saved="feedbackSaved"
                        :tool-label="toolLabel"
                        @read="requestTurnInsights(entry.turn.turnId)"
                        @save="requestTurnInsights(entry.turn.turnId, $event)"
                      />
                    </template>
                  </template>
                  <p v-else class="running-text" role="status">
                    <span v-if="busy" class="typing-dots" aria-hidden="true"><span /><span /><span /></span>
                    <span>{{ busy ? '正在查询…' : '等待确认原请求状态。' }}</span>
                  </p>
                </div>
              </div>
            </article>
          </div>

          <div v-if="pendingKey && receiptState !== 'idle'" class="feedback feedback-warning" role="status">
            <div class="composer-inner">
              <p>{{ receiptState === 'absent' ? '暂未找到原请求，它仍可能正在受理。' : '暂时无法确认查询是否已受理。' }}</p>
              <div class="feedback-actions">
                <el-button size="small" plain type="primary" :disabled="busy" @click="recover">查找原请求</el-button>
                <el-button v-if="receiptState === 'absent'" size="small" link :disabled="busy" @click="abandon">结束查找，继续提问</el-button>
              </div>
            </div>
          </div>

          <p v-if="alert" class="feedback feedback-danger" role="alert"><span class="composer-inner">{{ alert }}</span></p>

          <form class="composer" @submit.prevent="ask">
            <div class="composer-inner">
              <label for="finance-question" class="sr-only">问题</label>
              <div class="composer-box">
                <textarea
                  id="finance-question"
                  ref="input"
                  v-model="draft"
                  rows="3"
                  maxlength="300"
                  placeholder="输入业务问题，例如“3 月还有几个人没交物业费？”，或继续上一次查询…"
                  @keydown="shortcut"
                />
                <div class="actions">
                  <div class="composer-left">
                    <div class="capability-pills" aria-hidden="true">
                      <span v-for="cap in capabilityTags" :key="cap" class="capability-pill">
                        <span class="capability-dot" />
                        {{ cap }}
                      </span>
                    </div>
                    <button
                      v-if="draft.length"
                      type="button"
                      class="clear-draft-btn"
                      @click="draft = ''; input?.focus()"
                    >
                      清空
                    </button>
                  </div>
                  <div class="composer-right">
                    <span class="shortcut">Ctrl / ⌘ + Enter 发送</span>
                    <span class="char-count" :class="{ 'is-near-limit': draft.length >= 260 }">{{ draft.length }} / 300</span>
                    <el-button type="primary" native-type="submit" class="send-btn" :disabled="!canAsk || !draft.trim()">
                      <span>发送</span>
                      <svg class="send-icon" viewBox="0 0 20 20" fill="none" aria-hidden="true">
                        <path d="M3.5 10l13-6-3.2 12-3.4-4-6.4-2z" stroke="currentColor" stroke-width="1.7" stroke-linejoin="round" />
                      </svg>
                    </el-button>
                  </div>
                </div>
              </div>
              <p class="disclosure">
                <svg class="disclosure-icon" viewBox="0 0 20 20" fill="none" aria-hidden="true">
                  <circle cx="10" cy="10" r="7.5" stroke="currentColor" stroke-width="1.7" />
                  <path d="M10 9.2v4.3M10 6.7h.01" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" />
                </svg>
                <span>
                  {{ historyEgressEnabled ? '问题、获准的近期查询条件和本次查询结果将发送至 DeepSeek 处理。' : '问题与查询结果将发送至 DeepSeek 处理。' }}
                  <span v-if="toolTracePromptEnabled">近期工具的类别和状态也可能被使用。</span>
                </span>
              </p>
            </div>
          </form>
        </template>
      </section>
    </div>
  </main>
</template>

<style scoped>
.finance-chat {
  display: flex;
  flex-direction: column;
  width: 100%;
  min-height: calc(100vh - 120px);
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

.ai-orb {
  display: inline-block;
  width: 36px;
  height: 36px;
  border-radius: var(--radius-pill);
  background: linear-gradient(135deg, var(--color-brand-600), var(--color-ai-500));
  flex-shrink: 0;
  box-shadow: var(--shadow-sm);
}

.ai-orb-lg {
  width: 44px;
  height: 44px;
}

.ai-orb-sm {
  width: 20px;
  height: 20px;
}

.heading-actions {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: var(--spacing-2);
}

.toolbar-btn {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  min-height: 38px;
  padding: 6px 14px;
  border: 1px solid var(--color-border-strong);
  border-radius: var(--radius-sm);
  background: var(--color-surface);
  color: var(--color-text-primary);
  font: inherit;
  font-size: 0.875rem;
  font-weight: 500;
  cursor: pointer;
  transition: border-color var(--duration-interaction), background-color var(--duration-interaction), color var(--duration-interaction);
}

.toolbar-btn:hover:not(:disabled) {
  border-color: var(--color-brand-500);
  color: var(--color-brand-700);
  background: var(--color-brand-50);
}

.toolbar-btn.is-active {
  border-color: var(--color-brand-600);
  background: var(--color-brand-50);
  color: var(--color-brand-700);
  font-weight: 600;
}

.btn-icon,
.action-icon {
  width: 16px;
  height: 16px;
  flex-shrink: 0;
}

.chat-workspace {
  display: grid;
  grid-template-columns: minmax(0, 1fr);
  gap: var(--spacing-4);
  align-items: stretch;
  flex: 1;
  min-height: 0;
}

@media (min-width: 960px) {
  .chat-workspace.has-history {
    grid-template-columns: minmax(320px, 380px) minmax(0, 1fr);
  }
}

.conversation {
  display: flex;
  flex-direction: column;
  background: var(--color-surface);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-md);
  box-shadow: var(--shadow-sm);
  overflow: hidden;
  min-width: 0;
  min-height: 0;
}

.state-card {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: var(--spacing-3);
  padding: clamp(20px, 4vw, 36px);
}

.state-card-danger {
  background: var(--color-danger-soft);
  color: var(--color-danger-text);
}

.state-link {
  text-decoration: none;
}

.notice {
  margin: 0;
  font-size: 0.925rem;
  color: inherit;
}

.timeline {
  flex: 1;
  display: flex;
  flex-direction: column;
  min-height: 360px;
  max-height: calc(100vh - 300px);
  overflow-y: auto;
  overscroll-behavior: contain;
}

.starting {
  flex: 1;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: clamp(28px, 5vw, 56px) clamp(20px, 4vw, 40px);
}

.starting-inner,
.exchange-inner,
.composer-inner {
  width: 100%;
  max-width: 1240px;
  margin-inline: auto;
}

.composer-inner {
  display: block;
}

.starting-head {
  text-align: center;
  margin-bottom: var(--spacing-6);
}

.starting h2 {
  margin: 0;
  font-size: 1.45rem;
  color: var(--color-text-primary);
}

.starting p {
  margin: var(--spacing-2) auto 0;
  max-width: 44rem;
  font-size: 0.925rem;
  line-height: 1.65;
  color: var(--color-text-secondary);
}

.example-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(240px, 1fr));
  gap: var(--spacing-3);
}

.example-card {
  display: flex;
  flex-direction: column;
  align-items: stretch;
  gap: var(--spacing-3);
  padding: var(--spacing-4);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-md);
  background: var(--color-surface-soft);
  color: var(--color-text-primary);
  text-align: left;
  font: inherit;
  cursor: pointer;
  transition: border-color var(--duration-interaction), background-color var(--duration-interaction), box-shadow var(--duration-interaction), transform var(--duration-interaction);
}

.example-card:hover:not(:disabled) {
  border-color: var(--color-brand-200);
  background: var(--color-brand-50);
  box-shadow: var(--shadow-sm);
  transform: translateY(-1px);
}

.example-card-top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--spacing-2);
}

.example-tag {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  padding: 3px 10px;
  border-radius: var(--radius-pill);
  background: var(--color-surface);
  border: 1px solid var(--color-border);
  color: var(--color-brand-700);
  font-size: 0.76rem;
  font-weight: 600;
}

.example-icon,
.example-arrow {
  width: 14px;
  height: 14px;
  flex-shrink: 0;
}

.example-arrow {
  color: var(--color-text-secondary);
  transition: color var(--duration-interaction), transform var(--duration-interaction);
}

.example-card:hover:not(:disabled) .example-arrow {
  color: var(--color-brand-600);
  transform: translate(1px, -1px);
}

.example-prompt {
  font-size: 0.9rem;
  line-height: 1.55;
  color: var(--color-text-primary);
}

.exchange {
  padding: var(--spacing-5) clamp(16px, 3vw, 28px);
}

.exchange + .exchange {
  border-top: 1px solid var(--color-border);
}

.ask {
  background: var(--color-brand-50);
  border: 1px solid var(--color-brand-100);
  border-radius: var(--radius-md) var(--radius-md) 4px var(--radius-md);
  color: var(--color-text-primary);
  width: fit-content;
  max-width: 85%;
  margin: 0 0 var(--spacing-4) auto;
  padding: 10px 14px;
  line-height: 1.6;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
}

.speaker-row {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: var(--spacing-2);
  margin-bottom: var(--spacing-2);
}

.speaker {
  margin: 0;
  font-weight: 600;
  font-size: 0.9rem;
  color: var(--color-ai-600);
}

.turn-status {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  padding: 2px 9px;
  border-radius: var(--radius-pill);
  font-size: 0.75rem;
  font-weight: 600;
}

.turn-status.is-running {
  background: var(--color-ai-50);
  color: var(--color-ai-600);
}

.turn-status.is-clarify {
  background: var(--color-warning-soft);
  color: var(--color-warning-text);
}

.turn-status.is-cancelled {
  background: var(--color-surface-soft);
  color: var(--color-text-secondary);
}

.turn-status.is-failed {
  background: var(--color-danger-soft);
  color: var(--color-danger-text);
}

.status-pulse {
  width: 7px;
  height: 7px;
  border-radius: var(--radius-pill);
  background: var(--color-ai-500);
  animation: chat-pulse 1.2s ease-in-out infinite;
}

@keyframes chat-pulse {
  0%, 100% { opacity: 0.35; transform: scale(0.85); }
  50% { opacity: 1; transform: scale(1.15); }
}

.active-tool-banner {
  display: inline-flex;
  align-items: center;
  gap: var(--spacing-2);
  margin: var(--spacing-2) 0;
  padding: 6px 12px;
  border: 1px solid var(--color-ai-100);
  border-radius: var(--radius-sm);
  background: var(--color-ai-50);
  color: var(--color-ai-600);
  font-size: 0.84rem;
  font-weight: 500;
}

.trace {
  display: flex;
  flex-wrap: wrap;
  gap: var(--spacing-2);
  list-style: none;
  padding: 0;
  margin: var(--spacing-2) 0 var(--spacing-3);
}

.trace-chip {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 4px 10px;
  border: 1px solid var(--color-border);
  border-radius: var(--radius-pill);
  background: var(--color-surface-soft);
  font-size: 0.8rem;
  color: var(--color-text-primary);
}

.trace-chip small {
  color: var(--color-text-secondary);
  font-variant-numeric: tabular-nums;
}

.trace-dot {
  width: 7px;
  height: 7px;
  border-radius: var(--radius-pill);
  background: var(--color-success);
  flex-shrink: 0;
}

.trace-chip.is-rejected .trace-dot {
  background: var(--color-warning);
}

.trace-chip.is-failed .trace-dot,
.trace-chip.is-error .trace-dot {
  background: var(--color-danger);
}

.loop-answer {
  margin: var(--spacing-2) 0;
  color: var(--color-text-primary);
  white-space: pre-wrap;
  overflow-wrap: anywhere;
  line-height: 1.65;
}

.query-scope {
  display: flex;
  flex-wrap: wrap;
  gap: var(--spacing-2);
  margin: var(--spacing-3) 0;
}

.scope-chip {
  padding: 3px 10px;
  border: 1px solid var(--color-border);
  border-radius: var(--radius-pill);
  background: var(--color-surface-soft);
  color: var(--color-text-secondary);
  font-size: 0.78rem;
}

.totals {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(150px, 1fr));
  gap: var(--spacing-3);
  margin: var(--spacing-3) 0;
}

.total-card {
  padding: var(--spacing-3) var(--spacing-4);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-sm);
  background: var(--color-surface-soft);
}

.total-card-accent {
  border-color: var(--color-brand-200);
  background: var(--color-brand-50);
}

.totals dt {
  font-size: 0.8rem;
  color: var(--color-text-secondary);
}

.totals dd {
  margin: 4px 0 0;
  font-size: 1.35rem;
  font-variant-numeric: tabular-nums;
  font-weight: 700;
  color: var(--color-text-primary);
  overflow-wrap: anywhere;
}

.totals small {
  font-size: 0.85rem;
  font-weight: 400;
  color: var(--color-text-secondary);
}

.unassigned,
.empty-result,
.status-note {
  margin: var(--spacing-2) 0;
  font-size: 0.88rem;
  color: var(--color-text-regular);
}

.references {
  margin: var(--spacing-3) 0 var(--spacing-2);
  padding: var(--spacing-2) var(--spacing-3);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-sm);
  background: var(--color-surface-soft);
  font-size: 0.84rem;
}

.references summary {
  cursor: pointer;
  font-weight: 500;
  color: var(--color-text-primary);
}

.references ul {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  list-style: none;
  padding: 0;
  margin: var(--spacing-2) 0 0;
}

.references li {
  padding: 2px 8px;
  border: 1px solid var(--color-border);
  border-radius: var(--radius-sm);
  background: var(--color-surface);
  font-variant-numeric: tabular-nums;
  overflow-wrap: anywhere;
}

.meta {
  margin: var(--spacing-2) 0;
  font-size: 0.8rem;
  line-height: 1.55;
  color: var(--color-text-secondary);
}

.running-bar {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: var(--spacing-3);
  margin-top: var(--spacing-2);
  padding: var(--spacing-2) var(--spacing-3);
  border: 1px solid var(--color-ai-100);
  border-radius: var(--radius-sm);
  background: var(--color-ai-50);
}

.running-text {
  display: inline-flex;
  align-items: center;
  gap: var(--spacing-2);
  margin: 0;
  font-size: 0.85rem;
  color: var(--color-ai-600);
}

.typing-dots {
  display: inline-flex;
  gap: 4px;
}

.typing-dots span {
  width: 6px;
  height: 6px;
  border-radius: var(--radius-pill);
  background: var(--color-ai-500);
  animation: chat-bounce 1.2s ease-in-out infinite;
}

.typing-dots span:nth-child(2) { animation-delay: 0.15s; }
.typing-dots span:nth-child(3) { animation-delay: 0.3s; }

@keyframes chat-bounce {
  0%, 80%, 100% { opacity: 0.3; transform: translateY(0); }
  40% { opacity: 1; transform: translateY(-2px); }
}

.failed-box {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: var(--spacing-3);
  margin-top: var(--spacing-2);
  padding: var(--spacing-3);
  border-radius: var(--radius-sm);
  background: var(--color-danger-soft);
}

.failed {
  margin: 0;
  color: var(--color-danger-text);
  font-size: 0.88rem;
}

.turn-footer {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: var(--spacing-2);
  margin-top: var(--spacing-3);
  padding-top: var(--spacing-3);
  border-top: 1px dashed var(--color-border);
}

.turn-footer-compact {
  margin-top: var(--spacing-2);
  padding-top: var(--spacing-2);
}

.quick-feedback {
  display: inline-flex;
  align-items: center;
  gap: var(--spacing-2);
}

.pill-action {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  min-height: 30px;
  padding: 3px 11px;
  border: 1px solid var(--color-border-strong);
  border-radius: var(--radius-pill);
  background: var(--color-surface);
  color: var(--color-text-regular);
  font: inherit;
  font-size: 0.8rem;
  cursor: pointer;
  transition: border-color var(--duration-interaction), background-color var(--duration-interaction), color var(--duration-interaction);
}

.pill-action:hover {
  border-color: var(--color-brand-500);
  color: var(--color-brand-700);
  background: var(--color-brand-50);
}

.pill-action[aria-pressed='true'] {
  border-color: var(--color-brand-600);
  background: var(--color-brand-50);
  color: var(--color-brand-700);
  font-weight: 600;
}

.text-button {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  background: none;
  border: none;
  color: var(--color-brand-700);
  min-height: 30px;
  padding: 2px 6px;
  border-radius: var(--radius-sm);
  font: inherit;
  font-size: 0.82rem;
  cursor: pointer;
}

.text-button:hover {
  background: var(--color-brand-50);
}

.feedback {
  border-top: 1px solid var(--color-border);
  padding: var(--spacing-3) clamp(16px, 3vw, 28px);
  font-size: 0.875rem;
}

.feedback p {
  margin: 0 0 var(--spacing-2);
}

.feedback-warning {
  background: var(--color-warning-soft);
  color: var(--color-warning-text);
}

.feedback-danger {
  margin: 0;
  background: var(--color-danger-soft);
  color: var(--color-danger-text);
}

.feedback-actions {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: var(--spacing-2);
}

.composer {
  border-top: 1px solid var(--color-border);
  padding: var(--spacing-4) clamp(16px, 3vw, 32px) var(--spacing-3);
  background: linear-gradient(180deg, var(--color-surface) 0%, var(--color-surface-soft) 100%);
}

.disclosure {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
  font-size: 0.78rem;
  line-height: 1.5;
  color: var(--color-text-secondary);
  margin: var(--spacing-2) 0 0;
  text-align: center;
}

.disclosure-icon {
  width: 14px;
  height: 14px;
  flex-shrink: 0;
  color: var(--color-ai-600);
}

.composer-box {
  border: 1px solid var(--color-border-strong);
  border-radius: var(--radius-lg);
  background: var(--color-surface);
  box-shadow: var(--shadow-sm);
  padding: var(--spacing-3) var(--spacing-4);
  transition: border-color var(--duration-interaction), box-shadow var(--duration-interaction);
}

.composer-box:focus-within {
  border-color: var(--color-brand-600);
  box-shadow: 0 0 0 3px var(--color-brand-100);
}

.composer textarea {
  display: block;
  box-sizing: border-box;
  resize: vertical;
  width: 100%;
  min-height: 4.5rem;
  border: 0;
  background: transparent;
  padding: 2px 0;
  color: var(--color-text-primary);
  font: inherit;
  font-size: 0.94rem;
  line-height: 1.65;
}

.composer textarea:focus {
  outline: none;
}

.actions {
  display: flex;
  justify-content: space-between;
  align-items: center;
  flex-wrap: wrap;
  gap: var(--spacing-2) var(--spacing-3);
  margin-top: var(--spacing-2);
  padding-top: var(--spacing-2);
  border-top: 1px solid var(--color-border);
}

.composer-left,
.composer-right {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: var(--spacing-2) var(--spacing-3);
}

.capability-pills {
  display: inline-flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px;
}

.capability-pill {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  padding: 3px 10px;
  border-radius: var(--radius-pill);
  border: 1px solid var(--color-border);
  background: var(--color-surface-soft);
  color: var(--color-text-secondary);
  font-size: 0.75rem;
  font-weight: 500;
}

.capability-dot {
  width: 6px;
  height: 6px;
  border-radius: var(--radius-pill);
  background: var(--color-ai-500);
}

.clear-draft-btn {
  border: 0;
  background: transparent;
  padding: 3px 8px;
  border-radius: var(--radius-sm);
  color: var(--color-text-secondary);
  font: inherit;
  font-size: 0.78rem;
  cursor: pointer;
}

.clear-draft-btn:hover {
  background: var(--color-surface-soft);
  color: var(--color-text-primary);
}

.send-btn {
  border-radius: var(--radius-sm);
  padding-inline: 18px;
}

.send-icon {
  width: 15px;
  height: 15px;
  margin-left: 5px;
}

.shortcut,
.char-count {
  font-size: 0.78rem;
  color: var(--color-text-secondary);
  font-variant-numeric: tabular-nums;
}

.char-count.is-near-limit {
  color: var(--color-warning-text);
  font-weight: 600;
}

button:disabled {
  opacity: 0.55;
  cursor: default;
}

button:focus-visible,
summary:focus-visible {
  outline: 2px solid var(--color-brand-600);
  outline-offset: 2px;
}

.sr-only {
  position: absolute;
  width: 1px;
  height: 1px;
  clip-path: inset(50%);
  overflow: hidden;
}

@media (max-width: 720px) {
  .capability-pills { display: none; }
}

@media (max-width: 600px) {
  .finance-chat { min-height: auto; }
  .ask { max-width: 94%; }
  .shortcut { display: none; }
  .timeline { min-height: 260px; max-height: 54vh; }
  .starting { align-items: flex-start; }
  .starting-head { text-align: left; }
  .composer-box { border-radius: var(--radius-md); padding: var(--spacing-3); }
  .disclosure { justify-content: flex-start; text-align: left; }
}
</style>
