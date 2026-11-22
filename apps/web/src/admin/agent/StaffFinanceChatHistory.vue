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
const emit = defineEmits<{ select: [id: string]; moreSessions: []; moreTurns: []; rename: [title: string]; remove: [] }>()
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
function choose(event: InstanceType<typeof window.Event>) {
  emit('select', (event.currentTarget as InstanceType<typeof window.HTMLSelectElement>).value)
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
    return { conversationId, label: title ? title + ' · ' + time : time }
  })
})
const fallback = {
  SUCCEEDED: '查询已完成，答复未保存。',
  FAILED: '查询未成功。',
  CLARIFY: '本轮需要补充查询条件。',
  CANCELLED: '本轮已停止。',
}
</script>

<template>
  <section id="finance-chat-history" class="history-panel" aria-label="历史对话">
    <div v-if="options.length" class="history-picker">
      <label for="finance-chat-history-select">最近保存的对话（上海时间）</label>
      <select id="finance-chat-history-select" :value="selection" @change="choose">
        <option value="" disabled>选择对话</option>
        <option v-for="option in options" :key="option.conversationId" :value="option.conversationId">{{ option.label }}</option>
      </select>
      <el-button v-if="moreSessions" link type="primary" :disabled="loading" @click="emit('moreSessions')">更多会话</el-button>
    </div>
    <div v-if="selection && !error" class="history-management">
      <template v-if="!action">
        <el-button link type="primary" :disabled="loading" @click="editTitle">修改标题</el-button>
        <el-button link type="danger" :disabled="loading" @click="action = 'delete'">删除对话</el-button>
      </template>
      <form v-else-if="action === 'edit'" class="history-management" @submit.prevent="saveTitle">
        <label for="finance-chat-history-title">对话标题</label>
        <input id="finance-chat-history-title" v-model="titleText" maxlength="80" required />
        <el-button native-type="submit" size="small" type="primary" :disabled="!titleText.trim() || loading">保存标题</el-button>
        <el-button link @click="action = undefined">取消</el-button>
      </form>
      <template v-else>
        <span>删除后将清除本段保存的问答。</span>
        <el-button link type="danger" :disabled="loading" @click="action = undefined; emit('remove')">确认删除</el-button>
        <el-button link @click="action = undefined">取消</el-button>
      </template>
    </div>
    <p v-if="loading" class="history-note" role="status">{{ selection ? '正在读取这段对话…' : '正在读取历史对话…' }}</p>
    <div v-else-if="error" class="history-error">
      <p role="alert">{{ error }}</p>
      <el-button link type="primary" @click="emit('select', selection)">重新读取</el-button>
    </div>
    <p v-else-if="!options.length" class="history-note" role="status">暂无可回看的对话。</p>
    <p v-else-if="selection && !turns.length" class="history-note" role="status">这段对话暂无可回看的轮次。</p>
    <div v-else-if="turns.length" class="history-transcript" role="region" aria-label="已保存的问答" tabindex="0">
      <el-button v-if="moreTurns" class="older-turns" link type="primary" @click="emit('moreTurns')">读取更早问答</el-button>
      <ol role="list">
        <li v-for="turn in turns" :key="turn.turnId" class="history-turn">
          <time :datetime="turn.createdAt">{{ formatTime(turn.createdAt) }}</time>
          <dl>
            <dt>我的问题</dt>
            <dd>{{ turn.question || '问题未保存。' }}</dd>
            <dt>物业助手</dt>
            <dd>{{ turn.answer || fallback[turn.status] || '本轮未保存答复。' }}</dd>
          </dl>
          <slot name="insights" :turn-id="turn.turnId" />
        </li>
      </ol>
    </div>
  </section>
</template>

<style scoped>
.history-panel { margin-bottom: 16px; border: 1px solid var(--color-border); border-radius: 10px; background: var(--color-surface); }
.history-picker { display: flex; flex-wrap: wrap; align-items: center; gap: 7px 14px; padding: 12px clamp(16px, 3vw, 30px); }
.history-picker label { font-size: .875rem; font-weight: 600; }
.history-management { display: flex; flex-wrap: wrap; align-items: center; gap: 7px 12px; margin: 0 16px 10px; font-size: .875rem; }
.history-management form { margin: 0; }
.history-management input { max-width: 100%; border: 1px solid var(--color-border-strong); border-radius: var(--radius-sm); padding: 6px 10px; color: inherit; font: inherit; }
.older-turns { margin: 12px 16px 0; }
.history-picker select { max-width: 100%; min-height: 36px; padding: 4px 10px; border: 1px solid var(--color-border-strong); border-radius: var(--radius-sm); background: var(--color-surface); font: inherit; color: inherit; font-variant-numeric: tabular-nums; }
.history-picker select:focus-visible, .history-transcript:focus-visible { outline: 2px solid var(--color-brand-600); outline-offset: 2px; }
.history-note, .history-error { margin: 0; padding: 12px clamp(16px, 3vw, 30px); font-size: .875rem; }
.history-note, time { color: var(--color-text-secondary); }
.history-error { display: flex; flex-wrap: wrap; align-items: center; gap: 6px 12px; color: var(--color-danger-text); }
.history-error p, dl { margin: 0; }
.history-transcript { max-height: min(40vh, 24rem); overflow-y: auto; overscroll-behavior: contain; border-top: 1px solid var(--color-border); }
.history-transcript ol { margin: 0; padding: 0; list-style: none; }
.history-turn { padding: 12px clamp(16px, 3vw, 30px); }
.history-turn + .history-turn { border-top: 1px solid var(--color-border); }
.history-turn time, .history-turn dt { font-size: .825rem; }
.history-turn time { font-variant-numeric: tabular-nums; }
.history-turn dt { font-weight: 600; margin-top: 8px; }
.history-turn dd { margin: 2px 0 0; line-height: 1.6; white-space: pre-wrap; overflow-wrap: anywhere; }
</style>
