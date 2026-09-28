<script setup lang="ts">
import { computed, nextTick, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  createStaffMessage,
  getConversation,
  releaseConversation,
  takeoverConversation,
  type ConversationDetailResponse,
  type MessageChannel,
  type MessageResponse,
} from '@property-agent/api-client'
import { errorMessage, isStateOrVersionConflict, isUserCancellation } from '@/shared/api/errors'
import { useProcessingPolling } from '@/shared/composables/useProcessingPolling'
import BillSummaryCard from './components/BillSummaryCard.vue'

const STATUS_TEXT: Record<string, string> = {
  OPEN: '待处理',
  WAITING_OWNER: '等待业主',
  WAITING_STAFF: '客服处理中',
  RESOLVED: '已解决',
}

const STATUS_TAG: Record<string, 'primary' | 'warning' | 'success' | 'info'> = {
  OPEN: 'primary',
  WAITING_OWNER: 'warning',
  WAITING_STAFF: 'warning',
  RESOLVED: 'success',
}

const CHANNEL_TEXT: Record<MessageChannel, string> = {
  OWNER_WEB: '业主端',
  PHONE: '电话',
  WECHAT: '微信',
  OFFLINE: '线下',
  OTHER: '其他',
}

const CHANNEL_OPTIONS: { label: string; value: MessageChannel }[] = [
  { label: '业主端', value: 'OWNER_WEB' },
  { label: '电话', value: 'PHONE' },
  { label: '微信', value: 'WECHAT' },
  { label: '线下', value: 'OFFLINE' },
  { label: '其他', value: 'OTHER' },
]

const route = useRoute()
const router = useRouter()

const conversationId = computed(() => String(route.params.id))
const loading = ref(false)
const detail = ref<ConversationDetailResponse | null>(null)
const error = ref('')
type MessageListElement = {
  scrollHeight: number
  scrollTop: number
  clientHeight: number
  scrollTo: (options: { top: number; behavior?: 'auto' | 'smooth' }) => void
}
const messageListRef = ref<MessageListElement | null>(null)

// ---- 消息发送 ----
const newContent = ref('')
const channel = ref<MessageChannel>('OWNER_WEB')
const sending = ref(false)

// ---- 接管/归还 ----
const takeoverVisible = ref(false)
const takeoverReason = ref('')
const controlPending = ref<'takeover' | 'release' | null>(null)

const isTakeover = computed(() => detail.value?.controlState === 'HUMAN_TAKEOVER')
const showEscalationBanner = computed(
  () => detail.value?.status === 'WAITING_STAFF'
    && detail.value?.controlState === 'AGENT_ACTIVE',
)
const isAgent = (m: MessageResponse) => m.senderType === 'AGENT'

const PROCESSING_STATE_TEXT: Record<string, string> = {
  PROCESSING: '处理中',
  WAITING_HUMAN: '等待人工',
  DEGRADED: '已降级',
  FAILED: '处理失败',
}

const PROCESSING_STATE_TYPE: Record<string, 'warning' | 'danger'> = {
  PROCESSING: 'warning',
  WAITING_HUMAN: 'danger',
  DEGRADED: 'warning',
  FAILED: 'danger',
}

// M4-5：轮询 composable
const { loadAndEvaluate, startPollingAfterSend } = useProcessingPolling(
  async () => { await load() },
  () => detail.value?.processingState,
)

async function load() {
  const shouldFollowLatest = !detail.value || isMessageListNearBottom()
  loading.value = true
  error.value = ''
  try {
    const { data } = await getConversation({ path: { conversationId: conversationId.value } })
    detail.value = data ?? null
    if (shouldFollowLatest) await scrollMessagesToLatest()
    return true
  } catch (err) {
    error.value = errorMessage(err, '加载对话详情失败')
    return false
  } finally {
    loading.value = false
  }
}

function backToList() {
  router.push('/admin/conversations')
}

function formatTime(iso: string | undefined) {
  if (!iso) {
    return ''
  }
  return new Date(iso).toLocaleString()
}

function messageDisplayContent(content: string) {
  return content
    .replace(/\r\n?/g, '\n')
    .replace(/\\r\\n/g, '\n')
    .replace(/\\n/g, '\n')
}

function isMessageListNearBottom() {
  const element = messageListRef.value
  if (!element) return true
  return element.scrollHeight - element.scrollTop - element.clientHeight < 100
}

async function scrollMessagesToLatest(behavior: 'auto' | 'smooth' = 'auto') {
  await nextTick()
  const element = messageListRef.value
  if (element) element.scrollTo({ top: element.scrollHeight, behavior })
}

const isStaff = (m: MessageResponse) => m.senderType === 'STAFF'

async function sendMessage() {
  const content = newContent.value.trim()
  if (!content) {
    return
  }
  if (content.length > 4000) {
    ElMessage.warning('内容最长 4000 字')
    return
  }
  sending.value = true
  try {
    const { data } = await createStaffMessage({
      path: { conversationId: conversationId.value },
      body: { content, channel: channel.value },
      headers: { 'Idempotency-Key': globalThis.crypto.randomUUID() },
    })
    newContent.value = ''
    if (data && detail.value) {
      detail.value.messages.push(data)
      await scrollMessagesToLatest('smooth')
    }
    // M4-5：发送消息后启动轮询
    await startPollingAfterSend()
  } catch (err) {
    ElMessage.error(errorMessage(err, '发送失败，请重试'))
  } finally {
    sending.value = false
  }
}

function openTakeover() {
  if (controlPending.value) return
  takeoverReason.value = ''
  takeoverVisible.value = true
}

async function submitTakeover() {
  if (controlPending.value) return
  const reason = takeoverReason.value.trim()
  if (!reason) {
    ElMessage.warning('请填写接管原因')
    return
  }
  if (reason.length > 500) {
    ElMessage.warning('接管原因最长 500 字')
    return
  }
  controlPending.value = 'takeover'
  try {
    await takeoverConversation({
      path: { conversationId: conversationId.value },
      body: { reason },
    })
    takeoverVisible.value = false
    await load()
    ElMessage.success('已接管该对话')
  } catch (err) {
    if (isStateOrVersionConflict(err)) {
      await load()
      ElMessage.warning(errorMessage(err, '对话控制状态已变化，已刷新'))
    } else {
      ElMessage.error(errorMessage(err, '接管失败'))
      await load()
    }
  } finally {
    controlPending.value = null
  }
}

async function submitRelease() {
  if (controlPending.value) return
  controlPending.value = 'release'
  try {
    await ElMessageBox.confirm('确认归还对话控制权？归还后恢复 Agent 自动处理。', '归还确认', {
      confirmButtonText: '确认归还',
      cancelButtonText: '取消',
      type: 'warning',
    })
    await releaseConversation({ path: { conversationId: conversationId.value } })
    await load()
    ElMessage.success('已归还对话控制权')
  } catch (err) {
    if (isUserCancellation(err)) return
    if (isStateOrVersionConflict(err)) {
      await load()
      ElMessage.warning(errorMessage(err, '对话控制状态已变化，已刷新'))
    } else {
      ElMessage.error(errorMessage(err, '归还失败'))
      await load()
    }
  } finally {
    controlPending.value = null
  }
}

onMounted(async () => {
  await load()
  // M4-5：加载后评估轮询条件
  await loadAndEvaluate()
})
</script>

<template>
  <div class="conversation-detail-page">
    <header class="detail-toolbar">
      <div>
        <p class="page-path">客服中心 / 对话列表 / 对话详情</p>
        <h1 class="page-title">对话详情</h1>
        <p class="page-description">核对会话状态与消息记录，继续处理业主诉求。</p>
      </div>
      <el-button @click="backToList">返回列表</el-button>
    </header>

    <div v-loading="loading" class="detail-body" :class="{ 'conversation-loaded': detail && !error }">
      <template v-if="error">
        <el-result icon="error" title="加载失败" :sub-title="error">
          <template #extra>
            <el-button type="primary" @click="load">重试</el-button>
            <el-button @click="backToList">返回列表</el-button>
          </template>
        </el-result>
      </template>

      <template v-else-if="detail">
        <div class="detail-header">
          <div class="header-info">
            <span class="owner-name">{{ detail.ownerName || '—' }}</span>
            <span class="unit-name">{{ detail.unitName || '未关联房屋' }}</span>
            <el-tag :type="STATUS_TAG[detail.status] ?? 'info'" size="small">
              {{ STATUS_TEXT[detail.status] ?? detail.status }}
            </el-tag>
            <el-tag
              :type="isTakeover ? 'warning' : 'info'"
              size="small"
              effect="plain"
            >
              {{ isTakeover ? '人工接管中' : '自动处理' }}
            </el-tag>
            <!-- M4-5：processingState 标签（非 RESULT 时显示） -->
            <el-tag
              v-if="detail.processingState && detail.processingState !== 'RESULT'"
              :type="PROCESSING_STATE_TYPE[detail.processingState] ?? 'warning'"
              size="small"
              effect="plain"
            >
              {{ PROCESSING_STATE_TEXT[detail.processingState] ?? detail.processingState }}
            </el-tag>
          </div>
          <div class="header-actions">
            <el-button v-if="!isTakeover" type="warning" :loading="controlPending === 'takeover'" :disabled="controlPending !== null" @click="openTakeover">接管</el-button>
            <el-button v-else type="info" :loading="controlPending === 'release'" :disabled="controlPending !== null" @click="submitRelease">归还</el-button>
          </div>
        </div>

        <el-alert
          v-if="showEscalationBanner"
          class="escalation-banner"
          type="info"
          :closable="false"
          show-icon
          title="Agent 已转人工"
          description="Agent 无法置信地回答该问题，已自动创建人工任务。请人工处理后回复业主。"
        />

        <el-alert
          v-if="isTakeover"
          class="takeover-banner"
          type="warning"
          :closable="false"
          show-icon
          title="人工控制中：客服已接管，Agent 自动处理已暂停"
          description="接管期间 Agent 仅可提供只读建议，人工消息不受影响；归还后恢复自动处理。"
        />

        <!-- 账单摘要卡片（relatedObjects.billIds 非空时展示，M3 恒空，M6/M7 数据接线后自然可见） -->
        <template v-if="detail.relatedObjects?.billIds?.length">
          <BillSummaryCard
            v-for="billId in detail.relatedObjects.billIds"
            :key="billId"
            :bill-id="billId"
          />
        </template>

        <div ref="messageListRef" class="message-list" aria-label="对话消息记录" aria-live="polite">
          <div
            v-for="message in detail.messages"
            :key="message.id"
            class="message-row"
            :class="[isStaff(message) ? 'staff' : 'owner', { agent: isAgent(message) }]"
          >
            <div class="bubble">
              <div class="bubble-meta">
                <!-- M4-5：Agent 消息标识 -->
                <span v-if="isAgent(message)" class="sender-name">客服 Agent</span>
                <span v-else class="sender-name">{{ message.senderName }}</span>
                <el-tag v-if="isAgent(message) && message.kind" size="small" effect="plain" type="info">
                  {{ message.kind === 'ANSWER' ? '回答' : '追问' }}
                </el-tag>
                <span v-if="isStaff(message)" class="channel-tag">
                  {{ CHANNEL_TEXT[message.channel as MessageChannel] ?? message.channel }}
                </span>
              </div>
              <p class="bubble-text">{{ messageDisplayContent(message.content) }}</p>
              <!-- M4-5：追问问题列表 -->
              <ul v-if="isAgent(message) && message.followUpQuestions?.length" class="follow-up-list">
                <li v-for="(q, i) in message.followUpQuestions" :key="i">{{ q }}</li>
              </ul>
              <!-- M4-5：引用依据 -->
              <div v-if="isAgent(message) && message.sources?.length" class="sources-block">
                <el-collapse>
                  <el-collapse-item title="引用依据">
                    <div v-for="(s, i) in message.sources" :key="i" class="source-item">
                      <strong>{{ s.title ?? s.reference }}</strong>
                      <p v-if="s.snippet" class="source-snippet">{{ s.snippet }}</p>
                    </div>
                  </el-collapse-item>
                </el-collapse>
              </div>
              <span class="bubble-time">{{ formatTime(message.createdAt) }}</span>
            </div>
          </div>
          <el-empty v-if="detail.messages.length === 0" description="暂无消息" />
        </div>

        <div class="composer">
          <el-form inline class="composer-form">
            <el-form-item label="渠道">
              <el-select v-model="channel" class="channel-select">
                <el-option
                  v-for="option in CHANNEL_OPTIONS"
                  :key="option.value"
                  :label="option.label"
                  :value="option.value"
                />
              </el-select>
            </el-form-item>
          </el-form>
          <div class="composer-input-row">
            <el-input
              v-model="newContent"
              type="textarea"
              :autosize="{ minRows: 2, maxRows: 5 }"
              maxlength="4000"
              placeholder="输入客服回复或补录其他渠道收到的诉求内容（Enter 发送，Shift+Enter 换行）"
              @keydown.enter.exact.prevent="sendMessage"
            />
            <el-button
              class="send-button"
              type="primary"
              :loading="sending"
              :disabled="!newContent.trim()"
              @click="sendMessage"
            >
              发送
            </el-button>
          </div>
        </div>
      </template>

      <el-skeleton v-else :rows="6" animated />
    </div>

    <el-dialog
      v-model="takeoverVisible"
      title="接管对话"
      width="480px"
      :close-on-click-modal="controlPending === null"
      :close-on-press-escape="controlPending === null"
      :show-close="controlPending === null"
    >
      <p class="takeover-tip">接管后 Agent 将停止自动处理该对话，由人工全程处理。</p>
      <el-input
        v-model="takeoverReason"
        type="textarea"
        :rows="3"
        maxlength="500"
        show-word-limit
        :disabled="controlPending !== null"
        placeholder="请填写接管原因（必填）"
      />
      <template #footer>
        <el-button :disabled="controlPending !== null" @click="takeoverVisible = false">取消</el-button>
        <el-button type="warning" :loading="controlPending === 'takeover'" :disabled="controlPending !== null" @click="submitTakeover">
          确认接管
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.detail-toolbar {
  display: flex;
  justify-content: space-between;
  align-items: flex-end;
  gap: var(--spacing-4);
  margin-bottom: var(--spacing-5);
}

.page-title {
  margin: var(--spacing-1) 0;
  color: var(--color-text-primary);
  font-size: var(--font-size-h1);
  line-height: var(--line-height-h1);
}

.page-path,
.page-description { margin: 0; color: var(--color-text-secondary); }
.page-path { font-size: var(--font-size-secondary); }

.detail-body {
  min-height: 60vh;
  padding: var(--spacing-5);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-md);
  background: var(--color-surface);
}

.detail-body.conversation-loaded {
  display: flex;
  min-height: 72vh;
  flex-direction: column;
}

.detail-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: var(--spacing-4);
}

.header-info {
  display: flex;
  align-items: center;
  gap: var(--spacing-2);
  flex-wrap: wrap;
}

.owner-name {
  font-weight: 600;
  font-size: var(--font-size-body);
}

.unit-name {
  color: var(--color-text-secondary);
  font-size: var(--font-size-secondary);
}

.escalation-banner,
.takeover-banner {
  margin-bottom: var(--spacing-4);
}

.message-list {
  display: flex;
  flex: 1 1 auto;
  flex-direction: column;
  gap: var(--spacing-2);
  min-height: 240px;
  max-height: 54vh;
  overflow-y: auto;
  padding: var(--spacing-4);
  background: var(--color-surface-soft);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-md);
}

.message-row {
  display: flex;
}

.message-row.staff {
  justify-content: flex-end;
}

.message-row.owner {
  justify-content: flex-start;
}

.bubble {
  max-width: 72%;
  padding: var(--spacing-2) var(--spacing-4);
  background: var(--color-surface);
  border-radius: var(--radius-lg);
}

.message-row.staff .bubble {
  background: var(--color-brand-600);
  color: var(--color-surface);
}

.message-row.agent .bubble {
  border: 1px solid var(--color-ai-100);
  background: var(--color-ai-50);
  color: var(--color-text-primary);
}

.bubble-meta {
  display: flex;
  align-items: center;
  gap: var(--spacing-1);
  margin-bottom: var(--spacing-1);
}

.sender-name {
  font-size: var(--font-size-secondary);
  font-weight: 600;
}

.channel-tag {
  font-size: var(--font-size-secondary);
  opacity: 0.85;
}

.bubble-text {
  margin: 0;
  font-size: var(--font-size-body);
  white-space: pre-wrap;
  overflow-wrap: anywhere;
  word-break: break-word;
}

.bubble-time {
  display: block;
  margin-top: var(--spacing-1);
  font-size: var(--font-size-secondary);
  color: var(--color-text-secondary);
}

.message-row.staff .bubble-time,
.message-row.staff .bubble-meta {
  color: color-mix(in srgb, var(--color-surface) 85%, transparent);
}

.composer {
  flex: 0 0 auto;
  margin-top: var(--spacing-4);
  padding-top: var(--spacing-4);
  border-top: 1px solid var(--color-border);
}

.composer-form {
  margin-bottom: var(--spacing-1);
}

.channel-select {
  width: 140px;
}

.composer-input-row {
  display: grid;
  grid-template-columns: minmax(0, 1fr) auto;
  align-items: end;
  gap: var(--spacing-3);
}

.send-button {
  min-width: calc(var(--spacing-12) * 2);
  min-height: 40px;
}

.takeover-tip {
  margin: 0 0 var(--spacing-2);
  color: var(--color-text-secondary);
  font-size: var(--font-size-body);
}

.follow-up-list {
  margin: var(--spacing-1) 0 0;
  padding-left: var(--spacing-4);
  font-size: var(--font-size-secondary);
  color: var(--color-text-secondary);
}

.follow-up-list li {
  margin-bottom: 2px;
}

.sources-block {
  margin-top: var(--spacing-1);
  overflow: hidden;
  border: 1px solid var(--color-border);
  border-radius: var(--radius-sm);
  background: var(--color-surface);
}

.sources-block :deep(.el-collapse) {
  border: 0;
}

.sources-block :deep(.el-collapse-item__header) {
  min-height: 38px;
  padding: 0 var(--spacing-3);
  border-bottom: 0;
  color: var(--color-brand-700);
  font-size: var(--font-size-secondary);
  font-weight: 600;
}

.sources-block :deep(.el-collapse-item__wrap) {
  border-bottom: 0;
  background: var(--color-surface-soft);
}

.sources-block :deep(.el-collapse-item__content) {
  padding: var(--spacing-2) var(--spacing-3);
}

.source-item {
  padding: var(--spacing-2) 0;
  overflow-wrap: anywhere;
}

.source-item + .source-item {
  border-top: 1px solid var(--color-border);
}

.source-snippet {
  margin: 2px 0 0;
  font-size: var(--font-size-secondary);
  color: var(--color-text-secondary);
}

@media (max-width: 760px) {
  .detail-body.conversation-loaded { min-height: 65vh; }
  .message-list { min-height: 200px; max-height: 48vh; padding: var(--spacing-3); }
  .bubble { max-width: 88%; }
  .composer-input-row { grid-template-columns: 1fr; }
  .send-button { justify-self: end; }
}
</style>
