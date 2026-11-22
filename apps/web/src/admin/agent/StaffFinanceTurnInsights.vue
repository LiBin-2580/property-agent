<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import type { StaffFinanceChatFeedback, StaffFinanceChatTrace } from '@property-agent/api-client'

const props = defineProps<{
  trace?: StaffFinanceChatTrace
  loading: boolean
  error: string
  saved: boolean
  toolLabel: (toolId: string) => string
}>()
const emit = defineEmits<{ read: []; save: [feedback: StaffFinanceChatFeedback] }>()
const helpful = ref<boolean>()
const reason = ref('')
watch(() => props.trace?.feedback, (stored) => {
  helpful.value = stored?.helpful
  reason.value = stored?.reason ?? ''
}, { immediate: true })

const rows = computed(() => {
  const calls = props.trace?.calls.map(call => ({
    key: 'model-' + call.callNo,
    name: (call.purpose === 'SUMMARY' ? '摘要模型 · ' : '查询模型 · ') + call.modelId,
    status: call.invalidOutput ? '输出未通过校验' : call.finishReason === 'error' ? '调用失败' : '',
    kind: 'model', start: call.startedOffsetMs, duration: call.latencyMs, prompt: call.promptVersion,
  })) ?? []
  const tools = props.trace?.steps.map(step => ({
    key: 'tool-' + step.stepNo, name: props.toolLabel(step.toolId),
    status: step.status === 'OK' ? '已完成' : step.status === 'REJECTED' ? '已拒绝' : '读取失败',
    kind: 'tool', start: step.startedOffsetMs, duration: step.durationMs, prompt: step.promptVersion,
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
  <section class="insights" aria-label="执行时间线与反馈" :aria-busy="loading">
    <p v-if="error" class="error" role="alert">{{ error }}</p>
    <template v-if="trace">
      <p class="summary">本轮查询型号 <strong>{{ trace.modelId }}</strong></p>
      <p class="summary">
        模型调用尝试 {{ trace.modelCalls }} 次<span v-if="tokenAndCost.tokenCalls">
          · 输入 {{ tokenAndCost.input }} / 输出 {{ tokenAndCost.output }} tokens
          <template v-if="tokenAndCost.tokenCalls < trace.modelCalls">（部分调用未记录）</template>
        </span><span v-else> · 用量未记录</span>
      </p>
      <p class="summary">
        费用估算 <template v-if="tokenAndCost.costCalls">
          ¥{{ tokenAndCost.cost.toFixed(6) }}（按未命中缓存计）<template v-if="tokenAndCost.costCalls < trace.modelCalls"> · 部分调用未记录</template>
        </template><template v-else>不可用</template>
      </p>
      <ol v-if="rows.length" class="spans" aria-label="模型与工具步骤">
        <li v-for="row in rows" :key="row.key">
          <div class="span-label">
            <strong>{{ row.name }}</strong>
            <span>{{ row.start == null ? '起点未记录' : row.start + ' ms 起' }} · {{ row.duration }} ms</span>
          </div>
          <p class="span-meta"><span v-if="row.status">{{ row.status }} · </span>{{ row.prompt }}</p>
          <div v-if="row.start != null" class="span-track" aria-hidden="true">
            <span :class="row.kind" :style="{ left: row.start / span * 100 + '%', width: row.duration / span * 100 + '%' }" />
          </div>
        </li>
      </ol>
      <p v-else class="summary">本轮暂无可展示的步骤。</p>
      <div v-if="tokenAndCost.total < trace.modelCalls" class="save summary">
        已记录 {{ tokenAndCost.total }} 次调用
        <el-button link type="primary" :disabled="loading" @click="emit('read')">刷新执行记录</el-button>
      </div>
      <form class="feedback-form" @submit.prevent="save">
        <p>这条答复有用吗？</p>
        <div class="feedback-choice">
          <button type="button" :aria-pressed="helpful === true" :disabled="loading" @click="helpful = true">有用</button>
          <button type="button" :aria-pressed="helpful === false" :disabled="loading" @click="helpful = false">需改进</button>
        </div>
        <template v-if="helpful !== undefined">
          <label>
            反馈原因（可选）
            <textarea v-model="reason" rows="2" maxlength="300" placeholder="例如：需要补充统计口径" />
          </label>
          <div class="save">
            <el-button native-type="submit" size="small" type="primary" :disabled="loading">保存反馈</el-button>
            <p v-if="saved" role="status">已保存反馈。</p>
          </div>
        </template>
      </form>
    </template>
    <p v-else-if="loading" role="status">正在读取执行记录…</p>
    <el-button v-else link type="primary" @click="emit('read')">重新读取执行记录</el-button>
  </section>
</template>

<style scoped>
.insights { margin: 6px 0 0; padding: 12px 14px; border: 1px solid var(--color-border); border-radius: 6px; background: var(--color-surface); }
p { margin: 0; }
.summary, .span-meta, .span-label span { color: var(--color-text-secondary); font-size: .82rem; line-height: 1.55; }
.summary strong { color: var(--color-text); }
.error { margin-bottom: 9px; color: var(--color-danger-text); }
.spans { list-style: none; margin: 9px 0 0; padding: 0; }
.spans li { padding: 7px 0; border-top: 1px solid var(--color-border); }
.span-label { display: flex; flex-wrap: wrap; align-items: baseline; justify-content: space-between; gap: 2px 15px; font-size: .875rem; }
.span-label strong, .span-meta { overflow-wrap: anywhere; }
.span-label span { font-variant-numeric: tabular-nums; }
.span-track { position: relative; height: 5px; margin-top: 5px; border-radius: 4px; background: var(--color-border); }
.span-track span { position: absolute; inset-block: 0; border-radius: inherit; background: var(--color-brand-600); }
.span-track .tool { background: var(--color-ai-600); }
.feedback-form { display: grid; gap: 6px; margin-top: 6px; padding-top: 10px; border-top: 1px solid var(--color-border); font-size: .875rem; }
.feedback-choice, .save { display: flex; flex-wrap: wrap; align-items: center; gap: 7px 10px; }
.feedback-choice button { min-height: 32px; padding: 3px 11px; border: 1px solid var(--color-border-strong); border-radius: 4px; background: var(--color-surface); color: inherit; font: inherit; cursor: pointer; }
.feedback-choice [aria-pressed=true] { color: var(--color-brand-700); border-color: var(--color-brand-600); background: var(--color-brand-50); }
textarea { display: block; box-sizing: border-box; width: 100%; resize: vertical; margin-top: 5px; padding: 6px 8px; border: 1px solid var(--color-border-strong); border-radius: 4px; font: inherit; color: inherit; }
button:focus-visible, textarea:focus-visible { outline: 2px solid var(--color-brand-600); outline-offset: 2px; }
</style>
