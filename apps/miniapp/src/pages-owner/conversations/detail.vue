<script setup lang="ts">
import { onHide, onLoad, onShow, onUnload } from '@dcloudio/uni-app'
import { computed, nextTick, ref } from 'vue'
import type { MessageResponse, OwnerConversationResponse } from '@property-agent/api-client'

import {
  createOwnerMessage,
  getOwnerConversation,
} from '@/api/conversationApi'
import PageState from '@/components/PageState.vue'
import {
  conversationStateMessage,
  conversationStatusLabel,
  isAgentMessage,
  lastItem,
  shouldContinueProcessingPolling,
} from '@/shared/conversationDomain'
import { createIdempotencyKey } from '@/shared/ownerDomain'
import { useSession } from '@/stores/session'

const session = useSession()
const id = ref('')
const detail = ref<OwnerConversationResponse | null>(null)
const loading = ref(true)
const error = ref('')
const content = ref('')
const sending = ref(false)
const scrollTarget = ref('')
let timer: ReturnType<typeof setInterval> | null = null
let fetching = false

const stateMessage = computed(() => detail.value
  ? conversationStateMessage(detail.value.status, detail.value.controlState, detail.value.processingState)
  : '')

function stopPolling(): void {
  if (timer) clearInterval(timer)
  timer = null
}

function scrollToLatest(): void {
  void nextTick(() => {
    const last = detail.value ? lastItem(detail.value.messages) : undefined
    if (last) scrollTarget.value = `message-${last.id}`
  })
}

async function load(silent = false): Promise<boolean> {
  if (fetching) return false
  fetching = true
  if (!silent) {
    loading.value = true
    error.value = ''
  }
  try {
    if (!await session.ensureOwner()) return false
    detail.value = await getOwnerConversation(id.value)
    scrollToLatest()
    return true
  } catch (loadError) {
    if (!silent) error.value = loadError instanceof Error ? loadError.message : '对话详情加载失败'
    return false
  } finally {
    loading.value = false
    fetching = false
  }
}

function startPolling(): void {
  stopPolling()
  timer = setInterval(async () => {
    const loaded = await load(true)
    if (!shouldContinueProcessingPolling(detail.value?.processingState, loaded)) stopPolling()
  }, 2000)
}

async function refreshAndEvaluate(): Promise<void> {
  const loaded = await load(true)
  if (shouldContinueProcessingPolling(detail.value?.processingState, loaded)) startPolling()
  else stopPolling()
}

async function send(): Promise<void> {
  const value = content.value.trim()
  if (!value || sending.value) return
  if (value.length > 4000) {
    uni.showToast({ title: '内容最长 4000 字', icon: 'none' })
    return
  }
  sending.value = true
  try {
    const message = await createOwnerMessage(id.value, { content: value }, createIdempotencyKey('owner-message'))
    content.value = ''
    if (detail.value) detail.value.messages.push(message)
    scrollToLatest()
    await refreshAndEvaluate()
  } catch (sendError) {
    uni.showToast({ title: sendError instanceof Error ? sendError.message : '发送失败', icon: 'none' })
  } finally {
    sending.value = false
  }
}

function senderLabel(message: MessageResponse): string {
  if (message.senderType === 'AGENT') return '客服 Agent'
  if (message.senderType === 'STAFF') return message.senderName || '物业客服'
  if (message.senderType === 'SYSTEM') return '系统消息'
  return '我'
}

onLoad((query) => {
  id.value = typeof query?.id === 'string' ? decodeURIComponent(query.id) : ''
  if (!id.value) {
    error.value = '缺少对话 ID'
    loading.value = false
    return
  }
  void load(false).then(() => {
    if (detail.value?.processingState === 'PROCESSING') startPolling()
  })
})
onShow(() => { if (id.value && detail.value) void refreshAndEvaluate() })
onHide(stopPolling)
onUnload(stopPolling)
</script>

<template>
  <view class="conversation-page">
    <PageState v-if="loading" type="loading" message="正在加载对话…" />
    <PageState v-else-if="error" type="error" :message="error" @retry="load(false)" />
    <template v-else-if="detail">
      <view class="conversation-header">
        <text>{{ conversationStatusLabel(detail.status) }}</text>
        <text v-if="detail.processingState && detail.processingState !== 'RESULT'" class="processing-badge">{{ detail.processingState }}</text>
      </view>
      <view v-if="stateMessage" :class="['state-banner', detail.processingState?.toLowerCase()]">{{ stateMessage }}</view>

      <scroll-view scroll-y class="message-scroll" :scroll-into-view="scrollTarget" scroll-with-animation>
        <view class="message-list">
          <view v-for="message in detail.messages" :id="`message-${message.id}`" :key="message.id" :class="['message-row', { mine: message.senderType === 'OWNER' }]">
            <view class="message-bubble">
              <view class="message-meta"><text>{{ senderLabel(message) }}</text><text v-if="isAgentMessage(message.senderType) && message.kind" class="kind-badge">{{ message.kind === 'ANSWER' ? '回答' : '追问' }}</text></view>
              <text class="message-text">{{ message.content }}</text>
              <view v-if="message.followUpQuestions?.length" class="follow-up-block">
                <text v-for="(question, index) in message.followUpQuestions" :key="index">• {{ question }}</text>
              </view>
              <view v-if="message.sources?.length" class="source-block">
                <text class="source-title">引用依据</text>
                <view v-for="(source, index) in message.sources" :key="index" class="source-item">
                  <text>{{ source.title ?? source.reference }}</text>
                  <text v-if="source.snippet">{{ source.snippet }}</text>
                </view>
              </view>
              <text class="message-time">{{ new Date(message.createdAt).toLocaleString() }}</text>
            </view>
          </view>
        </view>
      </scroll-view>

      <view class="composer">
        <textarea v-model="content" class="composer-input" maxlength="4000" auto-height placeholder="请输入消息内容" />
        <button class="send-button" :loading="sending" :disabled="sending || !content.trim()" @click="send">发送</button>
      </view>
    </template>
  </view>
</template>

<style scoped>
.conversation-page { min-height: 100vh; padding: 20rpx 24rpx calc(190rpx + env(safe-area-inset-bottom)); background: var(--pa-bg); }
.conversation-header { display: flex; align-items: center; justify-content: space-between; padding: 14rpx 6rpx 20rpx; color: var(--pa-text-muted); font-size: 24rpx; }
.processing-badge,.kind-badge { padding: 6rpx 12rpx; border-radius: 999rpx; color: var(--pa-warning); background: var(--pa-warning-soft); font-size: 19rpx; }
.state-banner { margin-bottom: 18rpx; padding: 18rpx 22rpx; border-radius: 17rpx; color: var(--pa-warning); background: var(--pa-warning-soft); font-size: 23rpx; line-height: 1.55; }
.state-banner.waiting_human,.state-banner.failed { color: var(--pa-danger); background: var(--pa-danger-soft); }
.message-scroll { height: calc(100vh - 330rpx - env(safe-area-inset-bottom)); }
.message-list { display: flex; flex-direction: column; gap: 18rpx; padding-bottom: 28rpx; }
.message-row { display: flex; justify-content: flex-start; }
.message-row.mine { justify-content: flex-end; }
.message-bubble { max-width: 82%; padding: 20rpx 23rpx; border: 1rpx solid var(--pa-border); border-radius: 24rpx 24rpx 24rpx 7rpx; background: var(--pa-surface); box-shadow: 0 6rpx 20rpx rgba(27, 42, 43, .04); }
.message-row.mine .message-bubble { color: var(--pa-surface); border-color: var(--pa-primary); border-radius: 24rpx 24rpx 7rpx 24rpx; background: var(--pa-primary); }
.message-meta { display: flex; align-items: center; gap: 10rpx; margin-bottom: 10rpx; font-size: 21rpx; font-weight: 600; }
.message-text { display: block; font-size: 26rpx; line-height: 1.65; word-break: break-word; }
.message-time { display: block; margin-top: 10rpx; color: var(--pa-text-muted); font-size: 19rpx; }
.message-row.mine .message-time { color: rgba(252, 250, 243, .76); }
.follow-up-block,.source-block { margin-top: 14rpx; padding: 15rpx; border-radius: 14rpx; color: var(--pa-text); background: var(--pa-surface-soft); font-size: 22rpx; }
.follow-up-block text { display: block; margin-top: 5rpx; }
.source-title { display: block; font-weight: 600; }
.source-item { display: block; margin-top: 10rpx; }
.source-item text { display: block; line-height: 1.5; }
.source-item text:last-child { margin-top: 4rpx; color: var(--pa-text-muted); font-size: 20rpx; }
.composer { position: fixed; right: 0; bottom: 0; left: 0; display: grid; grid-template-columns: 1fr 128rpx; gap: 14rpx; padding: 18rpx 24rpx calc(18rpx + env(safe-area-inset-bottom)); border-top: 1rpx solid var(--pa-border); background: var(--pa-surface); }
.composer-input { width: 100%; min-height: 78rpx; max-height: 180rpx; padding: 17rpx 20rpx; border: 1rpx solid var(--pa-border); border-radius: 18rpx; background: var(--pa-surface-soft); font-size: 25rpx; line-height: 1.5; }
.send-button { min-height: 78rpx; margin: 0; border-radius: 18rpx; color: var(--pa-surface); background: var(--pa-primary); font-size: 25rpx; line-height: 78rpx; }
</style>
