<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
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
import { errorMessage } from '@/shared/api/errors'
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

// ---- 消息发送 ----
const newContent = ref('')
const channel = ref<MessageChannel>('OWNER_WEB')
const sending = ref(false)

// ---- 接管/归还 ----
const takeoverVisible = ref(false)
const takeoverReason = ref('')
const takeoverSubmitting = ref(false)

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
  loading.value = true
  error.value = ''
  try {
    const { data } = await getConversation({ path: { conversationId: conversationId.value } })
    detail.value = data ?? null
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
  takeoverReason.value = ''
  takeoverVisible.value = true
}

async function submitTakeover() {
  const reason = takeoverReason.value.trim()
  if (!reason) {
    ElMessage.warning('请填写接管原因')
    return
  }
  if (reason.length > 500) {
    ElMessage.warning('接管原因最长 500 字')
    return
  }
  takeoverSubmitting.value = true
  try {
    await takeoverConversation({
      path: { conversationId: conversationId.value },
      body: { reason },
    })
    takeoverVisible.value = false
    await load()
    ElMessage.success('已接管该对话')
  } catch (err) {
    ElMessage.error(errorMessage(err, '接管失败'))
    await load()
  } finally {
    takeoverSubmitting.value = false
  }
}

async function submitRelease() {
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
    if (err === 'cancel' || err === 'close') {
      return
    }
    ElMessage.error(errorMessage(err, '归还失败'))
    await load()
  }
}

onMounted(async () => {
  await load()
  // M4-5：加载后评估轮询条件
  await loadAndEvaluate()
})
</script>

<template>
  <section class="conversation-detail-page">
    <header class="detail-toolbar">
      <el-button link class="back-button" @click="backToList">&lt; 返回列表</el-button>
      <div class="page-heading">
        <span class="page-kicker">客服中心 · 人工协作</span>
        <h1 class="page-title">对话详情</h1>
      </div>
      <span class="toolbar-spacer" aria-hidden="true" />
    </header>

    <div v-loading="loading" class="detail-body">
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
            <div class="conversation-identity">
              <span class="owner-name">{{ detail.ownerName || '—' }}</span>
              <span class="unit-name">{{ detail.unitName || '未关联房屋' }}</span>
            </div>
            <div class="status-group" aria-live="polite">
              <el-tag :type="STATUS_TAG[detail.status] ?? 'info'" size="small">
                {{ STATUS_TEXT[detail.status] ?? detail.status }}
              </el-tag>
              <el-tag :type="isTakeover ? 'warning' : 'info'" size="small" effect="plain">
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
          </div>
          <div class="header-actions">
            <el-button v-if="!isTakeover" type="warning" @click="openTakeover">接管</el-button>
            <el-button v-else type="info" @click="submitRelease">归还</el-button>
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
        <div v-if="detail.relatedObjects?.billIds?.length" class="bill-summary-list">
          <BillSummaryCard
            v-for="billId in detail.relatedObjects.billIds"
            :key="billId"
            :bill-id="billId"
          />
        </div>

        <div class="message-panel">
          <div class="panel-heading">
            <div>
              <span class="section-kicker">沟通记录</span>
              <h2>消息时间线</h2>
            </div>
            <span class="panel-note">{{ detail.messages.length }} 条消息</span>
          </div>
          <div class="message-list">
            <div
              v-for="message in detail.messages"
              :key="message.id"
              class="message-row"
              :class="isStaff(message) ? 'staff' : 'owner'"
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
                <p class="bubble-text">{{ message.content }}</p>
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
        </div>

        <div class="composer">
          <div class="composer-heading">
            <span class="section-kicker">人工回复</span>
            <span class="panel-note">Enter 发送</span>
          </div>
          <el-form class="composer-form" inline>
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
          <el-input
            v-model="newContent"
            type="textarea"
            :rows="2"
            maxlength="4000"
            placeholder="输入客服回复或补录其他渠道收到的诉求内容"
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
      </template>

      <el-skeleton v-else :rows="6" animated />
    </div>

    <el-dialog
      v-model="takeoverVisible"
      title="接管对话"
      width="min(520px, calc(100vw - var(--spacing-8)))"
      class="takeover-dialog"
    >
      <p class="takeover-tip">接管后 Agent 将停止自动处理该对话，由人工全程处理。</p>
      <el-input
        v-model="takeoverReason"
        type="textarea"
        :rows="3"
        maxlength="500"
        show-word-limit
        placeholder="请填写接管原因（必填）"
      />
      <template #footer>
        <el-button @click="takeoverVisible = false">取消</el-button>
        <el-button type="warning" :loading="takeoverSubmitting" @click="submitTakeover">
          确认接管
        </el-button>
      </template>
    </el-dialog>
  </section>
</template>

<style scoped>
.conversation-detail-page {
  display: flex;
  flex-direction: column;
  gap: var(--spacing-6);
}

.detail-toolbar {
  display: flex;
  align-items: center;
  gap: var(--spacing-4);
}

.back-button {
  flex: 0 0 auto;
}

.page-heading {
  min-width: 0;
  flex: 1;
  text-align: center;
}

.page-kicker,
.section-kicker {
  color: var(--color-ai-600);
  font-size: var(--font-size-secondary);
  font-weight: 800;
  letter-spacing: 0.02em;
}

.page-title {
  margin: var(--spacing-1) 0 0;
  color: var(--color-text-primary);
  font-size: var(--font-size-h1);
  line-height: var(--line-height-heading);
}

.toolbar-spacer {
  width: var(--spacing-8);
}

.detail-body {
  min-height: 60vh;
}

.detail-header {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--spacing-4);
  margin-bottom: var(--spacing-4);
  padding: var(--spacing-4);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-md);
  background: var(--color-surface);
}

.header-info {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: var(--spacing-3);
  min-width: 0;
}

.conversation-identity {
  display: flex;
  align-items: baseline;
  flex-wrap: wrap;
  gap: var(--spacing-2);
  min-width: 0;
}

.owner-name {
  color: var(--color-text-primary);
  font-size: var(--font-size-h3);
  font-weight: 700;
}

.unit-name {
  color: var(--color-text-secondary);
  font-size: var(--font-size-secondary);
  overflow-wrap: anywhere;
}

.status-group {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: var(--spacing-2);
}

.header-actions {
  display: flex;
  flex: 0 0 auto;
  gap: var(--spacing-2);
}

.escalation-banner,
.takeover-banner {
  margin-bottom: var(--spacing-4);
}

.bill-summary-list {
  display: grid;
  gap: var(--spacing-3);
}

.message-panel {
  display: flex;
  flex-direction: column;
  gap: var(--spacing-3);
  padding: var(--spacing-4);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-md);
  background: var(--color-surface);
}

.panel-heading,
.composer-heading {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--spacing-4);
}

.panel-heading h2 {
  margin: var(--spacing-1) 0 0;
  color: var(--color-text-primary);
  font-size: var(--font-size-h2);
  line-height: var(--line-height-heading);
}

.panel-note {
  color: var(--color-text-secondary);
  font-size: var(--font-size-secondary);
  line-height: var(--line-height-secondary);
}

.message-list {
  display: flex;
  flex-direction: column;
  gap: var(--spacing-3);
  max-height: 46vh;
  overflow-y: auto;
  padding: var(--spacing-3);
  background: var(--color-surface-soft);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-lg);
}

.message-row {
  display: flex;
  min-width: 0;
}

.message-row.staff {
  justify-content: flex-end;
}

.message-row.owner {
  justify-content: flex-start;
}

.bubble {
  max-width: 72%;
  min-width: 0;
  padding: var(--spacing-3) var(--spacing-4);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-lg);
  background: var(--color-surface);
}

.message-row.staff .bubble {
  border-color: var(--color-brand-600);
  background: var(--color-brand-600);
  color: var(--color-surface);
}

.bubble-meta {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: var(--spacing-1);
  margin-bottom: var(--spacing-1);
}

.sender-name {
  color: inherit;
  font-size: var(--font-size-secondary);
  font-weight: 700;
}

.channel-tag {
  color: inherit;
  font-size: var(--font-size-secondary);
  opacity: 0.85;
}

.bubble-text {
  margin: 0;
  color: inherit;
  font-size: var(--font-size-body);
  line-height: var(--line-height-body);
  white-space: pre-wrap;
  overflow-wrap: anywhere;
}

.bubble-time {
  display: block;
  margin-top: var(--spacing-1);
  color: var(--color-text-secondary);
  font-size: var(--font-size-secondary);
}

.message-row.staff .bubble-time,
.message-row.staff .bubble-meta {
  color: var(--color-brand-100);
}

.composer {
  display: flex;
  flex-direction: column;
  gap: var(--spacing-2);
  margin-top: var(--spacing-4);
  padding: var(--spacing-4);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-md);
  background: var(--color-surface);
}

.composer-form {
  margin: 0;
}

.channel-select {
  width: 140px;
}

.send-button {
  align-self: flex-end;
  min-width: 96px;
}

.takeover-tip {
  margin: 0 0 var(--spacing-3);
  color: var(--color-text-secondary);
  font-size: var(--font-size-body);
  line-height: var(--line-height-body);
}

.follow-up-list {
  margin: var(--spacing-2) 0 0;
  padding-left: var(--spacing-4);
  color: var(--color-text-secondary);
  font-size: var(--font-size-secondary);
}

.follow-up-list li {
  margin-bottom: var(--spacing-1);
}

.sources-block {
  margin-top: var(--spacing-2);
}

.source-item {
  margin-bottom: var(--spacing-1);
}

.source-snippet {
  margin: var(--spacing-1) 0 0;
  color: var(--color-text-secondary);
  font-size: var(--font-size-secondary);
  line-height: var(--line-height-body);
  overflow-wrap: anywhere;
}

@media (max-width: 767px) {
  .conversation-detail-page {
    gap: var(--spacing-4);
  }

  .detail-toolbar {
    align-items: flex-start;
  }

  .page-title {
    font-size: var(--font-size-h2);
  }

  .toolbar-spacer {
    display: none;
  }

  .detail-header {
    flex-direction: column;
    padding: var(--spacing-3);
  }

  .header-actions,
  .header-actions :deep(.el-button) {
    width: 100%;
  }

  .bubble {
    max-width: 90%;
  }

  .message-panel,
  .composer {
    padding: var(--spacing-3);
  }

  .panel-heading,
  .composer-heading {
    flex-direction: column;
    gap: var(--spacing-1);
  }

  .channel-select,
  .send-button {
    width: 100%;
  }

  .send-button {
    align-self: stretch;
  }
}
</style>
