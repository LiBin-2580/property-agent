<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import type { StaffFinanceChatFeedback, StaffFinanceChatTrace } from '@property-agent/api-client'

const props = defineProps<{
  mode: 'trace' | 'feedback'
  initialHelpful?: boolean
  trace?: StaffFinanceChatTrace
  loading: boolean
  error: string
  saved: boolean
  toolLabel: (toolId: string) => string
}>()
const emit = defineEmits<{ read: []; save: [feedback: StaffFinanceChatFeedback] }>()
const helpful = ref<boolean>()
const reason = ref('')

watch(
  () => props.initialHelpful,
  (next) => {
    if (next !== undefined) helpful.value = next
  },
  { immediate: true },
)

watch(
  () => props.trace?.feedback,
  (stored) => {
    if (props.initialHelpful === undefined) {
      helpful.value = stored?.helpful
    }
    reason.value = stored?.reason ?? ''
  },
  { immediate: true },
)

const rows = computed(() => {
  const calls = props.trace?.calls.map(call => ({
    key: 'model-' + call.callNo,
    name: (call.purpose === 'SUMMARY' ? '摘要模型 · ' : '查询模型 · ') + call.modelId,
    status: call.invalidOutput ? '输出未通过校验' : call.finishReason === 'error' ? '调用失败' : '',
    kind: 'model',
    start: call.startedOffsetMs,
    duration: call.latencyMs,
    prompt: call.promptVersion,
  })) ?? []
  const tools = props.trace?.steps.map(step => ({
    key: 'tool-' + step.stepNo,
    name: props.toolLabel(step.toolId),
    status: step.status === 'OK' ? '已完成' : step.status === 'REJECTED' ? '已拒绝' : '读取失败',
    kind: 'tool',
    start: step.startedOffsetMs,
    duration: step.durationMs,
    prompt: step.promptVersion,
  })) ?? []
  return [...calls, ...tools].sort((a, b) => (a.start ?? Infinity) - (b.start ?? Infinity))
})

const span = computed(() => Math.max(1, ...rows.value.map(row => row.start == null ? 0 : row.start + row.duration)))

const tokenAndCost = computed(() => {
  const calls = props.trace?.calls ?? []
  const tokenCalls = calls.filter(call => call.inputTokens != null && call.outputTokens != null)
  const costCalls = calls.filter(call => call.estimatedCostMicrosCny != null)
  return {
    input: tokenCalls.reduce((sum, call) => sum + (call.inputTokens ?? 0), 0),
    output: tokenCalls.reduce((sum, call) => sum + (call.outputTokens ?? 0), 0),
    tokenCalls: tokenCalls.length,
    costCalls: costCalls.length,
    cost: costCalls.reduce((sum, call) => sum + (call.estimatedCostMicrosCny ?? 0), 0) / 1_000_000,
    total: calls.length,
  }
})

function save() {
  if (helpful.value === undefined) return
  const note = reason.value.trim()
  emit('save', { helpful: helpful.value, ...(note ? { reason: note } : {}) })
}
</script>

<template>
  <section
    class="insights"
    :class="mode === 'feedback' ? 'insights-feedback' : 'insights-trace'"
    :aria-label="mode === 'feedback' ? '答复反馈' : '执行时间线'"
    :aria-busy="loading"
  >
    <p v-if="error" class="error-banner" role="alert">
      <svg class="banner-icon" viewBox="0 0 20 20" fill="none" aria-hidden="true">
        <circle cx="10" cy="10" r="7.5" stroke="currentColor" stroke-width="1.8" />
        <path d="M10 6.5v4.2M10 13.5h.01" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" />
      </svg>
      <span>{{ error }}</span>
    </p>

    <template v-if="trace">
      <template v-if="mode === 'trace'">
        <div class="trace-header">
          <div class="trace-title">
            <span class="trace-badge">执行时间线</span>
            <span class="model-chip">本轮查询型号 <strong>{{ trace.modelId }}</strong></span>
          </div>
          <div v-if="tokenAndCost.total < trace.modelCalls" class="partial-refresh">
            <span>已记录 {{ tokenAndCost.total }} 次调用</span>
            <el-button link type="primary" :disabled="loading" @click="emit('read')">刷新执行记录</el-button>
          </div>
        </div>

        <div class="metric-strip">
          <div class="metric-item">
            <span class="metric-label">模型调用</span>
            <span class="metric-value">
              模型调用尝试 {{ trace.modelCalls }} 次
            </span>
          </div>
          <div class="metric-item">
            <span class="metric-label">Token 用量</span>
            <span class="metric-value">
              <template v-if="tokenAndCost.tokenCalls">
                输入 {{ tokenAndCost.input }} / 输出 {{ tokenAndCost.output }} tokens
                <small v-if="tokenAndCost.tokenCalls < trace.modelCalls">（部分调用未记录）</small>
              </template>
              <template v-else>用量未记录</template>
            </span>
          </div>
          <div class="metric-item">
            <span class="metric-label">费用估算</span>
            <span class="metric-value">
              费用估算
              <template v-if="tokenAndCost.costCalls">
                ¥{{ tokenAndCost.cost.toFixed(6) }}（按未命中缓存计）
                <small v-if="tokenAndCost.costCalls < trace.modelCalls">· 部分调用未记录</small>
              </template>
              <template v-else>不可用</template>
            </span>
          </div>
        </div>

        <ol v-if="rows.length" class="spans" aria-label="模型与工具步骤">
          <li v-for="row in rows" :key="row.key" class="span-row">
            <div class="span-label">
              <span class="span-name">
                <span class="kind-dot" :class="row.kind" aria-hidden="true" />
                <strong>{{ row.name }}</strong>
              </span>
              <span class="span-timing">{{ row.start == null ? '起点未记录' : row.start + ' ms 起' }} · {{ row.duration }} ms</span>
            </div>
            <p class="span-meta">
              <span v-if="row.status" class="status-note">{{ row.status }}</span>
              <span v-if="row.status" aria-hidden="true"> · </span>
              <span>{{ row.prompt }}</span>
            </p>
            <div v-if="row.start != null" class="span-track" aria-hidden="true">
              <span :class="row.kind" :style="{ left: row.start / span * 100 + '%', width: Math.max(row.duration / span * 100, 1.5) + '%' }" />
            </div>
          </li>
        </ol>
        <p v-else class="empty-note">本轮暂无可展示的步骤。</p>

        <div v-if="trace.feedback" class="stored-feedback-summary">
          <span class="stored-tag" :class="trace.feedback.helpful ? 'is-good' : 'is-bad'">
            {{ trace.feedback.helpful ? '已评价：有用' : '已评价：需改进' }}
          </span>
          <span v-if="trace.feedback.reason" class="stored-reason">{{ trace.feedback.reason }}</span>
        </div>
      </template>

      <form v-else class="feedback-form" @submit.prevent="save">
        <div class="feedback-top">
          <p class="feedback-prompt">这条答复有用吗？</p>
          <div class="feedback-choice">
            <button type="button" :aria-pressed="helpful === true" :disabled="loading" @click="helpful = true">有用</button>
            <button type="button" :aria-pressed="helpful === false" :disabled="loading" @click="helpful = false">需改进</button>
          </div>
        </div>
        <template v-if="helpful !== undefined">
          <label class="reason-label">
            <span>反馈原因（可选）</span>
            <textarea v-model="reason" rows="2" maxlength="300" placeholder="例如：需要补充统计口径或说明漏掉的筛选条件" />
          </label>
          <div class="save-row">
            <el-button native-type="submit" size="small" type="primary" :disabled="loading">保存反馈</el-button>
            <span class="char-hint">{{ reason.length }} / 300</span>
            <p v-if="saved" class="saved-status" role="status">
              <svg class="banner-icon" viewBox="0 0 20 20" fill="none" aria-hidden="true">
                <circle cx="10" cy="10" r="7.5" stroke="currentColor" stroke-width="1.8" />
                <path d="M6.8 10.2l2.1 2.1 4.4-4.6" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" />
              </svg>
              <span>已保存反馈。</span>
            </p>
          </div>
        </template>
      </form>
    </template>

    <p v-else-if="loading" class="loading-note" role="status">
      <span class="pulse-dot" aria-hidden="true" />
      <span>{{ mode === 'feedback' ? '正在加载反馈状态…' : '正在读取执行记录…' }}</span>
    </p>
    <el-button v-else link type="primary" @click="emit('read')">重新读取执行记录</el-button>
  </section>
</template>

<style scoped>
.insights {
  margin-top: var(--spacing-3);
  padding: var(--spacing-4);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-md);
  background: var(--color-surface-soft);
}

.insights-feedback {
  background: var(--color-surface);
  border-color: var(--color-brand-200);
}

p {
  margin: 0;
}

.error-banner {
  display: flex;
  align-items: center;
  gap: var(--spacing-2);
  margin-bottom: var(--spacing-3);
  padding: var(--spacing-2) var(--spacing-3);
  border-radius: var(--radius-sm);
  background: var(--color-danger-soft);
  color: var(--color-danger-text);
  font-size: 0.85rem;
}

.banner-icon {
  width: 16px;
  height: 16px;
  flex-shrink: 0;
}

.trace-header {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: var(--spacing-2);
  margin-bottom: var(--spacing-3);
}

.trace-title {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: var(--spacing-2);
}

.trace-badge {
  display: inline-flex;
  align-items: center;
  padding: 2px 10px;
  border-radius: var(--radius-pill);
  background: var(--color-brand-50);
  color: var(--color-brand-700);
  font-size: 0.78rem;
  font-weight: 600;
}

.model-chip {
  font-size: 0.82rem;
  color: var(--color-text-secondary);
}

.model-chip strong {
  color: var(--color-text-primary);
}

.partial-refresh {
  display: flex;
  align-items: center;
  gap: var(--spacing-2);
  font-size: 0.82rem;
  color: var(--color-text-secondary);
}

.metric-strip {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(170px, 1fr));
  gap: var(--spacing-2);
  margin-bottom: var(--spacing-3);
}

.metric-item {
  display: flex;
  flex-direction: column;
  gap: 2px;
  padding: var(--spacing-2) var(--spacing-3);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-sm);
  background: var(--color-surface);
}

.metric-label {
  font-size: 0.75rem;
  color: var(--color-text-secondary);
}

.metric-value {
  font-size: 0.82rem;
  color: var(--color-text-primary);
  font-variant-numeric: tabular-nums;
  line-height: 1.45;
}

.metric-value small {
  color: var(--color-text-secondary);
  font-size: 0.78rem;
}

.spans {
  list-style: none;
  margin: 0;
  padding: 0;
  display: flex;
  flex-direction: column;
  gap: var(--spacing-2);
}

.span-row {
  padding: var(--spacing-2) var(--spacing-3);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-sm);
  background: var(--color-surface);
}

.span-label {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: var(--spacing-1) var(--spacing-3);
  font-size: 0.85rem;
}

.span-name {
  display: inline-flex;
  align-items: center;
  gap: var(--spacing-2);
  color: var(--color-text-primary);
  overflow-wrap: anywhere;
}

.kind-dot {
  width: 8px;
  height: 8px;
  border-radius: var(--radius-pill);
  background: var(--color-brand-600);
  flex-shrink: 0;
}

.kind-dot.tool {
  background: var(--color-ai-500);
}

.span-timing {
  font-size: 0.8rem;
  color: var(--color-text-secondary);
  font-variant-numeric: tabular-nums;
}

.span-meta {
  margin-top: 2px;
  font-size: 0.78rem;
  color: var(--color-text-secondary);
  overflow-wrap: anywhere;
}

.status-note {
  color: var(--color-text-regular);
  font-weight: 500;
}

.span-track {
  position: relative;
  height: 6px;
  margin-top: var(--spacing-2);
  border-radius: var(--radius-pill);
  background: var(--color-border);
  overflow: hidden;
}

.span-track span {
  position: absolute;
  inset-block: 0;
  border-radius: inherit;
  background: var(--color-brand-600);
}

.span-track .tool {
  background: var(--color-ai-500);
}

.empty-note {
  font-size: 0.84rem;
  color: var(--color-text-secondary);
}

.stored-feedback-summary {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: var(--spacing-2);
  margin-top: var(--spacing-3);
  padding-top: var(--spacing-3);
  border-top: 1px solid var(--color-border);
  font-size: 0.82rem;
}

.stored-tag {
  padding: 2px 10px;
  border-radius: var(--radius-pill);
  font-weight: 600;
}

.stored-tag.is-good {
  background: var(--color-success-soft);
  color: var(--color-success-text);
}

.stored-tag.is-bad {
  background: var(--color-warning-soft);
  color: var(--color-warning-text);
}

.stored-reason {
  color: var(--color-text-regular);
  overflow-wrap: anywhere;
}

.feedback-form {
  display: grid;
  gap: var(--spacing-3);
  font-size: 0.875rem;
}

.feedback-top {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: var(--spacing-2);
}

.feedback-prompt {
  font-weight: 600;
  color: var(--color-text-primary);
}

.feedback-choice {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: var(--spacing-2);
}

.feedback-choice button {
  min-height: 32px;
  padding: 4px 14px;
  border: 1px solid var(--color-border-strong);
  border-radius: var(--radius-pill);
  background: var(--color-surface);
  color: var(--color-text-regular);
  font: inherit;
  font-size: 0.84rem;
  cursor: pointer;
  transition: border-color var(--duration-interaction), background-color var(--duration-interaction), color var(--duration-interaction);
}

.feedback-choice button:hover:not(:disabled) {
  border-color: var(--color-brand-500);
  color: var(--color-brand-700);
}

.feedback-choice [aria-pressed='true'] {
  color: var(--color-brand-700);
  border-color: var(--color-brand-600);
  background: var(--color-brand-50);
  font-weight: 600;
}

.reason-label {
  display: grid;
  gap: var(--spacing-1);
  color: var(--color-text-regular);
  font-size: 0.84rem;
  font-weight: 500;
}

.reason-label textarea {
  display: block;
  box-sizing: border-box;
  width: 100%;
  resize: vertical;
  padding: var(--spacing-2) var(--spacing-3);
  border: 1px solid var(--color-border-strong);
  border-radius: var(--radius-sm);
  background: var(--color-surface);
  font: inherit;
  color: var(--color-text-primary);
  line-height: 1.55;
}

.save-row {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: var(--spacing-3);
}

.char-hint {
  font-size: 0.78rem;
  color: var(--color-text-secondary);
  font-variant-numeric: tabular-nums;
}

.saved-status {
  display: inline-flex;
  align-items: center;
  gap: var(--spacing-1);
  color: var(--color-success-text);
  font-size: 0.84rem;
  font-weight: 500;
}

.loading-note {
  display: inline-flex;
  align-items: center;
  gap: var(--spacing-2);
  font-size: 0.85rem;
  color: var(--color-text-secondary);
}

.pulse-dot {
  width: 8px;
  height: 8px;
  border-radius: var(--radius-pill);
  background: var(--color-ai-500);
  animation: insight-pulse 1.2s ease-in-out infinite;
}

@keyframes insight-pulse {
  0%, 100% { opacity: 0.35; transform: scale(0.85); }
  50% { opacity: 1; transform: scale(1.1); }
}

button:focus-visible,
textarea:focus-visible {
  outline: 2px solid var(--color-brand-600);
  outline-offset: 2px;
}
</style>
