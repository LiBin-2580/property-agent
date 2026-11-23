<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import type { StaffFinanceConversationHistory, StaffFinanceConversationList } from '@property-agent/api-client'

const props = defineProps<{
  conversations: StaffFinanceConversationList['items']
  turns: StaffFinanceConversationHistory['items']
  selection: string
  loading: boolean
  error: string
  moreSessions: boolean
  moreTurns: boolean
}>()
const emit = defineEmits<{
  select: [id: string]
  moreSessions: []
  moreTurns: []
  rename: [title: string]
  remove: []
  close: []
}>()
const action = ref<'edit' | 'delete'>()
const titleText = ref('')
watch(() => props.selection, () => { action.value = undefined; titleText.value = '' })

function editTitle() {
  titleText.value = props.conversations.find(row => row.conversationId === props.selection)?.title ?? ''
  action.value = 'edit'
}
function saveTitle() {
  const title = titleText.value.trim()
  if (title && title.length <= 80) {
    action.value = undefined
    emit('rename', title)
  }
}

const dateTime = new Intl.DateTimeFormat('zh-CN', {
  timeZone: 'Asia/Shanghai', dateStyle: 'short', timeStyle: 'medium',
})
function formatTime(value: string) {
  const date = new Date(value)
  return Number.isNaN(date.getTime()) ? '时间未知' : dateTime.format(date)
}

const options = computed(() => {
  const occurrences = new Map<string, number>()
  return props.conversations.map(({ conversationId, lastAt, title }) => {
    const date = formatTime(lastAt)
    const count = (occurrences.get(date) ?? 0) + 1
    occurrences.set(date, count)
    const time = count > 1 ? `${date}（${count}）` : date
    return {
      conversationId,
      title: title || '',
      time,
      label: title ? `${title} · ${time}` : time,
    }
  })
})

const selectedOption = computed(() => options.value.find(row => row.conversationId === props.selection))

const fallback = {
  SUCCEEDED: '查询已完成，答复未保存。',
  FAILED: '查询未成功。',
  CLARIFY: '本轮需要补充查询条件。',
  CANCELLED: '本轮已停止。',
}
</script>

<template>
  <section id="finance-chat-history" class="history-panel" aria-label="历史对话">
    <header class="history-header">
      <div>
        <h2>历史对话</h2>
        <p id="finance-chat-history-label" class="history-subtitle">最近保存的对话（上海时间）</p>
      </div>
      <button type="button" class="close-btn" aria-label="收起历史对话" @click="emit('close')">
        <svg viewBox="0 0 20 20" fill="none" aria-hidden="true">
          <path d="M5.5 5.5l9 9M14.5 5.5l-9 9" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" />
        </svg>
      </button>
    </header>

    <div v-if="options.length" class="session-list-wrap">
      <ul
        class="session-list"
        role="listbox"
        aria-labelledby="finance-chat-history-label"
      >
        <li
          v-for="option in options"
          :key="option.conversationId"
          class="session-item"
          :class="{ 'is-selected': selection === option.conversationId }"
          role="option"
          :aria-selected="selection === option.conversationId"
          :data-conversation-id="option.conversationId"
          tabindex="0"
          @click="emit('select', option.conversationId)"
          @keydown.enter.prevent="emit('select', option.conversationId)"
          @keydown.space.prevent="emit('select', option.conversationId)"
        >
          <span v-if="option.title" class="session-title">{{ option.title }}</span>
          <span class="session-time">{{ option.time }}</span>
        </li>
      </ul>
      <div v-if="moreSessions" class="more-sessions">
        <el-button link type="primary" :disabled="loading" @click="emit('moreSessions')">更多会话</el-button>
      </div>
    </div>

    <div v-if="selection && !error" class="history-management">
      <div v-if="!action" class="management-bar">
        <span class="selected-caption">{{ selectedOption?.title || '已选对话' }}</span>
        <div class="management-actions">
          <el-button link type="primary" :disabled="loading" @click="editTitle">修改标题</el-button>
          <el-button link type="danger" :disabled="loading" @click="action = 'delete'">删除对话</el-button>
        </div>
      </div>
      <form v-else-if="action === 'edit'" class="rename-form" @submit.prevent="saveTitle">
        <label for="finance-chat-history-title">对话标题</label>
        <input id="finance-chat-history-title" v-model="titleText" maxlength="80" required placeholder="输入新标题" />
        <div class="inline-actions">
          <el-button native-type="submit" size="small" type="primary" :disabled="!titleText.trim() || loading">保存标题</el-button>
          <el-button link @click="action = undefined">取消</el-button>
        </div>
      </form>
      <div v-else class="delete-confirm">
        <p>删除后将清除本段保存的问答。</p>
        <div class="inline-actions">
          <el-button size="small" type="danger" plain :disabled="loading" @click="action = undefined; emit('remove')">确认删除</el-button>
          <el-button link @click="action = undefined">取消</el-button>
        </div>
      </div>
    </div>

    <p v-if="loading" class="history-note" role="status">
      <span class="loading-dot" aria-hidden="true" />
      <span>{{ selection ? '正在读取这段对话…' : '正在读取历史对话…' }}</span>
    </p>
    <div v-else-if="error" class="history-error">
      <p role="alert">{{ error }}</p>
      <el-button link type="primary" @click="emit('select', selection)">重新读取</el-button>
    </div>
    <p v-else-if="!options.length" class="history-note" role="status">暂无可回看的对话。</p>
    <p v-else-if="selection && !turns.length" class="history-note" role="status">这段对话暂无可回看的轮次。</p>

    <div v-else-if="turns.length" class="history-transcript" role="region" aria-label="已保存的问答" tabindex="0">
      <div v-if="moreTurns" class="older-turns-wrap">
        <el-button class="older-turns" link type="primary" @click="emit('moreTurns')">读取更早问答</el-button>
      </div>
      <ol role="list">
        <li v-for="turn in turns" :key="turn.turnId" class="history-turn">
          <time :datetime="turn.createdAt">{{ formatTime(turn.createdAt) }}</time>
          <dl class="history-exchange">
            <dt class="sr-only">我的问题</dt>
            <dd class="history-q">{{ turn.question || '问题未保存。' }}</dd>
            <dt class="history-speaker">物业助手</dt>
            <dd class="history-a">{{ turn.answer || fallback[turn.status] || '本轮未保存答复。' }}</dd>
          </dl>
          <slot name="insights" :turn-id="turn.turnId" />
        </li>
      </ol>
    </div>
  </section>
</template>

<style scoped>
.history-panel {
  display: flex;
  flex-direction: column;
  border: 1px solid var(--color-border);
  border-radius: var(--radius-md);
  background: var(--color-surface);
  box-shadow: var(--shadow-sm);
  overflow: hidden;
  min-width: 0;
}

.history-header {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--spacing-2);
  padding: var(--spacing-4);
  border-bottom: 1px solid var(--color-border);
  background: var(--color-surface-soft);
}

.history-header h2 {
  margin: 0;
  font-size: 0.98rem;
  font-weight: 600;
  color: var(--color-text-primary);
}

.history-subtitle {
  margin: 2px 0 0;
  font-size: 0.78rem;
  color: var(--color-text-secondary);
}

.close-btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 32px;
  height: 32px;
  border: 1px solid transparent;
  border-radius: var(--radius-sm);
  background: transparent;
  color: var(--color-text-secondary);
  cursor: pointer;
  flex-shrink: 0;
}

.close-btn:hover {
  background: var(--color-surface);
  border-color: var(--color-border);
  color: var(--color-text-primary);
}

.close-btn svg {
  width: 16px;
  height: 16px;
}

.session-list-wrap {
  padding: var(--spacing-2);
  border-bottom: 1px solid var(--color-border);
  max-height: 220px;
  overflow-y: auto;
  overscroll-behavior: contain;
}

.session-list {
  list-style: none;
  margin: 0;
  padding: 0;
  display: flex;
  flex-direction: column;
  gap: var(--spacing-1);
}

.session-item {
  position: relative;
  display: flex;
  flex-direction: column;
  gap: 2px;
  padding: var(--spacing-2) var(--spacing-3);
  border: 1px solid transparent;
  border-radius: var(--radius-sm);
  cursor: pointer;
  transition: background-color var(--duration-interaction), border-color var(--duration-interaction);
}

.session-item:hover {
  background: var(--color-surface-soft);
  border-color: var(--color-border);
}

.session-item.is-selected {
  background: var(--color-brand-50);
  border-color: var(--color-brand-200);
}

.session-item.is-selected::before {
  content: '';
  position: absolute;
  left: 0;
  top: 6px;
  bottom: 6px;
  width: 3px;
  border-radius: var(--radius-pill);
  background: var(--color-brand-600);
}

.session-title {
  font-size: 0.875rem;
  font-weight: 600;
  color: var(--color-text-primary);
  overflow-wrap: anywhere;
}

.session-time {
  font-size: 0.78rem;
  color: var(--color-text-secondary);
  font-variant-numeric: tabular-nums;
}

.more-sessions {
  padding: var(--spacing-2) var(--spacing-2) 0;
  text-align: center;
}

.history-management {
  padding: var(--spacing-3) var(--spacing-4);
  border-bottom: 1px solid var(--color-border);
  background: var(--color-surface-soft);
  font-size: 0.85rem;
}

.management-bar {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: var(--spacing-2);
}

.selected-caption {
  font-weight: 600;
  color: var(--color-text-primary);
  overflow-wrap: anywhere;
}

.management-actions,
.inline-actions {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: var(--spacing-2);
}

.rename-form {
  display: flex;
  flex-direction: column;
  gap: var(--spacing-2);
}

.rename-form label {
  font-size: 0.8rem;
  font-weight: 600;
  color: var(--color-text-regular);
}

.rename-form input {
  box-sizing: border-box;
  width: 100%;
  min-height: 36px;
  padding: 6px 10px;
  border: 1px solid var(--color-border-strong);
  border-radius: var(--radius-sm);
  background: var(--color-surface);
  color: var(--color-text-primary);
  font: inherit;
}

.delete-confirm {
  display: flex;
  flex-direction: column;
  gap: var(--spacing-2);
  padding: var(--spacing-2) var(--spacing-3);
  border-radius: var(--radius-sm);
  background: var(--color-danger-soft);
  color: var(--color-danger-text);
}

.delete-confirm p {
  margin: 0;
  font-size: 0.82rem;
}

.history-note,
.history-error {
  margin: 0;
  padding: var(--spacing-4);
  font-size: 0.85rem;
}

.history-note {
  display: flex;
  align-items: center;
  gap: var(--spacing-2);
  color: var(--color-text-secondary);
}

.loading-dot {
  width: 8px;
  height: 8px;
  border-radius: var(--radius-pill);
  background: var(--color-ai-500);
  flex-shrink: 0;
}

.history-error {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: var(--spacing-2);
  background: var(--color-danger-soft);
  color: var(--color-danger-text);
}

.history-error p {
  margin: 0;
}

.history-transcript {
  flex: 1;
  min-height: 0;
  max-height: min(46vh, 30rem);
  overflow-y: auto;
  overscroll-behavior: contain;
  background: var(--color-surface);
}

@media (min-width: 960px) {
  .history-panel {
    max-height: calc(100vh - 180px);
  }

  .history-transcript {
    max-height: none;
  }
}

.older-turns-wrap {
  padding: var(--spacing-2) var(--spacing-4) 0;
  text-align: center;
}

.history-transcript ol {
  margin: 0;
  padding: 0;
  list-style: none;
}

.history-turn {
  padding: var(--spacing-3) var(--spacing-4);
}

.history-turn + .history-turn {
  border-top: 1px solid var(--color-border);
}

.history-turn time {
  display: block;
  margin-bottom: var(--spacing-2);
  font-size: 0.76rem;
  color: var(--color-text-secondary);
  font-variant-numeric: tabular-nums;
}

.history-exchange {
  margin: 0;
  display: flex;
  flex-direction: column;
  gap: var(--spacing-2);
}

.history-q {
  margin: 0 0 0 auto;
  max-width: 90%;
  padding: 7px 11px;
  border-radius: var(--radius-sm);
  background: var(--color-brand-50);
  color: var(--color-text-primary);
  font-size: 0.85rem;
  line-height: 1.55;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
}

.history-speaker {
  font-size: 0.78rem;
  font-weight: 600;
  color: var(--color-ai-600);
}

.history-a {
  margin: 0;
  padding: 8px 11px;
  border: 1px solid var(--color-border);
  border-radius: var(--radius-sm);
  background: var(--color-surface-soft);
  color: var(--color-text-primary);
  font-size: 0.85rem;
  line-height: 1.6;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
}

.sr-only {
  position: absolute;
  width: 1px;
  height: 1px;
  clip-path: inset(50%);
  overflow: hidden;
}

.session-item:focus-visible,
.close-btn:focus-visible,
.rename-form input:focus-visible,
.history-transcript:focus-visible {
  outline: 2px solid var(--color-brand-600);
  outline-offset: 2px;
}
</style>
