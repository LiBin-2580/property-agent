<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { RouterLink } from 'vue-router'
import { ElMessage } from 'element-plus'
import {
  createOwnerConversation,
  createOwnerMessage,
  getOwnerConversation,
  listOwnerConversations,
  listOwnerNotices,
  type MessageResponse,
  type OwnerNoticeResponse,
  type OwnerConversationResponse,
} from '@property-agent/api-client'
import { useOwnerAuthStore } from '@/stores/ownerAuth'
import { createOwnerActionKey } from '@/owner/ownerActionKey'
import { errorMessage } from '@/shared/api/errors'
import { useProcessingPolling } from '@/shared/composables/useProcessingPolling'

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

const ownerAuth = useOwnerAuthStore()
const units = computed(() => ownerAuth.user?.units ?? [])
const activeSection = ref<'conversations' | 'notices'>('conversations')
const notices = ref<OwnerNoticeResponse[]>([])
const noticesLoading = ref(false)
const noticesError = ref('')

async function loadNotices() {
  noticesLoading.value = true
  noticesError.value = ''
  try {
    const { data } = await listOwnerNotices({ query: { offset: 0, limit: 100 } })
    notices.value = data?.items ?? []
  } catch (err) {
    noticesError.value = errorMessage(err, '物业公告暂时无法加载')
  } finally {
    noticesLoading.value = false
  }
}

function changeSection(value: string | number) {
  activeSection.value = value === 'notices' ? 'notices' : 'conversations'
  if (activeSection.value === 'notices') void loadNotices()
}

// ---- 列表视图 ----
const loading = ref(false)
const items = ref<OwnerConversationResponse[]>([])
const total = ref(0)
const page = ref(1)
const pageSize = 20

async function load() {
  loading.value = true
  try {
    const { data } = await listOwnerConversations({
      query: { offset: (page.value - 1) * pageSize, limit: pageSize },
    })
    if (data) {
      items.value = data.items
      total.value = data.total
    }
  } catch (err) {
    ElMessage.error(errorMessage(err, '加载对话失败'))
  } finally {
    loading.value = false
  }
}

// ---- 详情视图 ----
const currentId = ref('')
const detail = ref<OwnerConversationResponse | null>(null)
const detailLoading = ref(false)
const waitingForStaff = computed(() => {
  const conversation = detail.value
  return conversation?.processingState === 'WAITING_HUMAN'
    || (conversation?.status === 'WAITING_STAFF' && conversation.processingState !== 'PROCESSING')
})

async function openDetail(id: string) {
  currentId.value = id
  detailLoading.value = true
  try {
    const { data } = await getOwnerConversation({ path: { conversationId: id } })
    detail.value = data ?? null
    // M4-5：加载后评估轮询条件（processingState === PROCESSING 时启动轮询）
    await loadAndEvaluate()
  } catch (err) {
    ElMessage.error(errorMessage(err, '加载对话详情失败'))
  } finally {
    detailLoading.value = false
  }
}

function backToList() {
  currentId.value = ''
  detail.value = null
  load()
}

const isMine = (m: MessageResponse) => m.senderType === 'OWNER'
const isAgent = (m: MessageResponse) => m.senderType === 'AGENT'
const isCollectionReminder = (m: MessageResponse) => m.senderType === 'SYSTEM' && m.content?.includes('逾期')
const COLLECTION_STAGE_REGEX = /DAY_(\d+)/
const extractCollectionStage = (m: MessageResponse) => {
  const match = m.content?.match(COLLECTION_STAGE_REGEX)
  return match ? `DAY_${match[1]}` : ''
}

const PROCESSING_STATE_TEXT: Record<string, string> = {
  PROCESSING: '助手正在处理',
  WAITING_HUMAN: '等待物业人员处理',
  DEGRADED: '暂时无法自动处理',
  FAILED: '处理失败',
}

const PROCESSING_STATE_TYPE: Record<string, 'warning' | 'danger'> = {
  PROCESSING: 'warning',
  WAITING_HUMAN: 'danger',
  DEGRADED: 'warning',
  FAILED: 'danger',
}

// ---- 轮询（M4-5 §5.3）----
const { loadAndEvaluate, startPollingAfterSend } = useProcessingPolling(
  async () => {
    if (currentId.value) {
      const { data } = await getOwnerConversation({ path: { conversationId: currentId.value } })
      detail.value = data ?? null
    }
  },
  () => detail.value?.processingState,
)

// ---- 发送消息 ----
const newMessage = ref('')
const sending = ref(false)

async function sendMessage() {
  const content = newMessage.value.trim()
  if (!content) {
    return
  }
  if (content.length > 4000) {
    ElMessage.warning('内容最长 4000 字')
    return
  }
  sending.value = true
  try {
    const { data } = await createOwnerMessage({
      path: { conversationId: currentId.value },
      body: { content },
      headers: { 'Idempotency-Key': createOwnerActionKey() },
    })
    newMessage.value = ''
    if (data && detail.value) {
      detail.value.messages.push(data)
    }
    // M4-5：发送消息后启动轮询（预期 processingState 变为 PROCESSING）
    await startPollingAfterSend()
  } catch (err) {
    ElMessage.error(errorMessage(err, '发送失败，请重试'))
  } finally {
    sending.value = false
  }
}

// ---- 新建对话 ----
const createVisible = ref(false)
const creating = ref(false)
const newContent = ref('')
const newUnitId = ref('')
const commonQuestions = ['水管漏了怎么报修？', '报修要准备什么信息？', '报修提交后谁联系我？']

function openCreate(initialContent = '') {
  newContent.value = initialContent
  newUnitId.value = ''
  createVisible.value = true
}

async function submitCreate() {
  const content = newContent.value.trim()
  if (!content) {
    ElMessage.warning('请输入诉求内容')
    return
  }
  if (content.length > 4000) {
    ElMessage.warning('内容最长 4000 字')
    return
  }
  creating.value = true
  try {
    const { data } = await createOwnerConversation({
      body: { content, unitId: newUnitId.value || undefined },
    })
    createVisible.value = false
    if (data) {
      await openDetail(data.id)
      await load()
    }
  } catch (err) {
    ElMessage.error(errorMessage(err, '发起对话失败'))
  } finally {
    creating.value = false
  }
}

function formatTime(iso: string | undefined) {
  if (!iso) {
    return ''
  }
  return new Date(iso).toLocaleString()
}

onMounted(load)
</script>

<template>
  <div class="conversations-page">
    <el-tabs v-if="!currentId" :model-value="activeSection" class="message-tabs" @tab-change="changeSection">
      <el-tab-pane label="客服对话" name="conversations" />
      <el-tab-pane label="物业公告" name="notices" />
    </el-tabs>

    <header v-if="currentId || activeSection === 'conversations'" class="page-toolbar assistant-toolbar">
      <h2 class="page-title">物业 AI 助手</h2>
      <div class="assistant-actions">
        <RouterLink :to="{ name: 'owner-work-orders' }" class="el-button assistant-repair-link">
          我要报修
        </RouterLink>
        <el-button v-if="!currentId" type="primary" @click="openCreate()">发起诉求</el-button>
      </div>
    </header>

    <section v-if="!currentId && activeSection === 'notices'" class="notices-section">
      <div class="page-toolbar"><h3 class="page-title">物业公告</h3><el-button v-if="noticesError" link @click="loadNotices">重试</el-button></div>
      <el-alert v-if="noticesError" :title="noticesError" type="error" show-icon :closable="false" />
      <el-empty v-else-if="!noticesLoading && notices.length === 0" description="暂无物业公告" />
      <div v-loading="noticesLoading" class="notice-list">
        <el-card v-for="notice in notices" :key="notice.id" class="notice-card" shadow="never">
          <h4>{{ notice.title }}</h4>
          <p class="notice-content">{{ notice.content }}</p>
          <time>{{ formatTime(notice.sentAt) }}</time>
        </el-card>
      </div>
    </section>

    <template v-if="!currentId && activeSection === 'conversations'">
      <section v-if="!loading && total === 0" class="assistant-empty" aria-labelledby="common-questions-heading">
        <h3 id="common-questions-heading">可以先问这些问题</h3>
        <div class="common-questions">
          <el-button v-for="question in commonQuestions" :key="question" @click="openCreate(question)">
            {{ question }}
          </el-button>
        </div>
      </section>

      <div v-if="loading || items.length" v-loading="loading" class="conversation-list">
        <el-card
          v-for="item in items"
          :key="item.id"
          class="conversation-card"
          shadow="hover"
          @click="openDetail(item.id)"
        >
          <div class="card-header">
            <span class="card-unit">物业对话</span>
            <el-tag :type="STATUS_TAG[item.status]" size="small">
              {{ STATUS_TEXT[item.status] ?? item.status }}
            </el-tag>
          </div>
          <p class="card-preview">{{ item.messages.at(-1)?.content || '暂无消息' }}</p>
          <div class="card-footer">
            <span class="card-time">{{ formatTime(item.messages.at(-1)?.createdAt) }}</span>
          </div>
        </el-card>
      </div>

      <el-pagination
        v-if="total > pageSize"
        v-model:current-page="page"
        :page-size="pageSize"
        :total="total"
        layout="prev, pager, next"
        class="pager"
        @current-change="load"
      />
    </template>

    <template v-if="currentId">
      <div v-loading="detailLoading" class="detail-view">
        <div class="detail-header">
          <el-button link @click="backToList">&lt; 返回列表</el-button>
          <div class="header-tags">
            <el-tag
              v-if="detail && (detail.status !== 'WAITING_STAFF' || detail.processingState !== 'PROCESSING')"
              :type="STATUS_TAG[detail.status]"
              size="small"
            >
              {{ STATUS_TEXT[detail.status] ?? detail.status }}
            </el-tag>
            <el-tag v-if="detail?.source === 'COLLECTION_REMINDER'" type="warning" size="small" effect="plain">
              系统催缴
            </el-tag>
            <!-- M4-5：processingState 标签（非 RESULT 时显示） -->
            <el-tag
              v-if="detail?.processingState && detail.processingState !== 'RESULT'"
              :type="PROCESSING_STATE_TYPE[detail.processingState] ?? 'warning'"
              size="small"
              effect="plain"
            >
              {{ PROCESSING_STATE_TEXT[detail.processingState] ?? detail.processingState }}
            </el-tag>
          </div>
        </div>

        <p
          v-if="waitingForStaff"
          class="handoff-note"
          role="status"
        >
          诉求已记录，等待物业人员处理。回复会显示在这段对话中。
        </p>

        <div v-if="detail" class="message-list">
          <div
            v-for="message in detail.messages"
            :key="message.id"
            class="message-row"
            :class="isMine(message) ? 'mine' : 'theirs'"
          >
            <div class="bubble" :class="{ 'collection-reminder': isCollectionReminder(message) }">
              <!-- M7-8：催缴提醒标识 -->
              <div v-if="isCollectionReminder(message)" class="bubble-meta">
                <span class="sender-name">催缴提醒</span>
                <el-tag v-if="extractCollectionStage(message)" size="small" effect="plain" type="warning">
                  {{ extractCollectionStage(message) }}
                </el-tag>
              </div>
              <!-- M4-5：Agent 消息标识 -->
              <div v-else-if="isAgent(message)" class="bubble-meta">
                <span class="sender-name">客服 Agent</span>
                <el-tag v-if="message.kind" size="small" effect="plain" type="info">
                  {{ message.kind === 'ANSWER' ? '回答' : '追问' }}
                </el-tag>
              </div>
              <p class="bubble-text">{{ message.content }}</p>
              <!-- M4-5：追问问题列表 -->
              <ul v-if="isAgent(message) && message.followUpQuestions?.length" class="follow-up-list">
                <li v-for="(q, i) in message.followUpQuestions" :key="i">{{ q }}</li>
              </ul>
              <!-- M4-5：引用依据 -->
              <div v-if="isAgent(message) && message.sources?.length" class="sources-block">
                <span class="sources-label">引用依据</span>
                <ul class="source-list">
                  <li v-for="(source, index) in message.sources" :key="index">
                    <strong>{{ source.title ?? source.reference }}</strong>
                    <p v-if="source.snippet" class="source-snippet">{{ source.snippet }}</p>
                  </li>
                </ul>
              </div>
              <span class="bubble-time">{{ formatTime(message.createdAt) }}</span>
            </div>
          </div>
        </div>

        <div class="composer">
          <p v-if="sending" class="processing-hint">处理中…</p>
          <el-input
            v-model="newMessage"
            type="textarea"
            :rows="2"
            maxlength="4000"
            placeholder="请输入消息内容"
            @keydown.enter.exact.prevent="sendMessage"
          />
          <el-button
            class="send-button"
            type="primary"
            :loading="sending"
            :disabled="!newMessage.trim()"
            @click="sendMessage"
          >
            发送
          </el-button>
        </div>
      </div>
    </template>

    <el-dialog v-model="createVisible" title="发起诉求" width="90%">
      <el-form label-position="top">
        <el-form-item label="关联房屋（可选）">
          <el-select v-model="newUnitId" placeholder="选择房屋" clearable class="unit-select">
            <el-option
              v-for="unit in units"
              :key="unit.unitId"
              :label="unit.unitName"
              :value="unit.unitId"
            />
          </el-select>
        </el-form-item>
        <el-form-item label="诉求内容">
          <el-input
            v-model="newContent"
            type="textarea"
            :rows="4"
            maxlength="4000"
            show-word-limit
            placeholder="请描述您的诉求，如：水管漏水、电梯故障"
          />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="createVisible = false">取消</el-button>
        <el-button type="primary" :loading="creating" @click="submitCreate">提交</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.page-toolbar {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: var(--spacing-md);
}

.page-title {
  margin: 0;
  font-size: var(--font-size-lg);
}

.assistant-toolbar,
.assistant-actions {
  flex-wrap: wrap;
  gap: var(--spacing-sm);
}

.assistant-actions {
  display: flex;
}

.assistant-actions .el-button {
  min-height: 44px;
  margin: 0;
}

.assistant-repair-link {
  text-decoration: none;
}

.assistant-repair-link:focus-visible {
  outline: 2px solid var(--color-primary);
  outline-offset: 2px;
}

.assistant-empty {
  padding: var(--spacing-lg) 0;
  border-top: 1px solid var(--color-border);
}

.assistant-empty h3 {
  margin: 0 0 var(--spacing-sm);
  font-size: var(--font-size-base);
}

.common-questions {
  display: flex;
  flex-wrap: wrap;
  gap: var(--spacing-sm);
}

.common-questions .el-button {
  min-height: 44px;
  margin: 0;
}

.message-tabs { margin-bottom: var(--spacing-md); }
.notices-section { display: grid; gap: var(--spacing-md); }
.notice-list { display: grid; gap: var(--spacing-sm); }
.notice-card h4 { margin: 0 0 var(--spacing-sm); color: var(--color-text-primary); }
.notice-content { white-space: pre-wrap; line-height: 1.65; }
.notice-card time { color: var(--color-text-secondary); font-size: var(--font-size-sm); }

.conversation-list {
  display: grid;
  gap: var(--spacing-sm);
  min-height: 120px;
}

.conversation-card {
  cursor: pointer;
}

.card-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: var(--spacing-xs);
}

.card-unit {
  font-weight: 600;
  font-size: var(--font-size-base);
}

.card-preview {
  margin: 0 0 var(--spacing-xs);
  color: var(--color-text-secondary);
  font-size: var(--font-size-base);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.card-time {
  color: var(--color-text-muted);
  font-size: var(--font-size-sm);
}

.pager {
  margin-top: var(--spacing-md);
  justify-content: center;
}

.detail-view {
  display: flex;
  flex-direction: column;
  min-height: 60vh;
}

.detail-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  flex-wrap: wrap;
  gap: var(--spacing-xs);
  margin-bottom: var(--spacing-sm);
}

.handoff-note {
  margin: 0 0 var(--spacing-sm);
  padding: var(--spacing-sm) var(--spacing-md);
  background: var(--color-surface-alt);
  border-radius: var(--radius-lg);
  color: var(--color-text-secondary);
  font-size: var(--font-size-sm);
}

.message-list {
  flex: 1;
  display: flex;
  flex-direction: column;
  gap: var(--spacing-sm);
  overflow-y: auto;
}

.message-row {
  display: flex;
}

.message-row.mine {
  justify-content: flex-end;
}

.message-row.theirs {
  justify-content: flex-start;
}

.bubble {
  max-width: 78%;
  min-width: 0;
  padding: var(--spacing-sm) var(--spacing-md);
  background: var(--color-surface-alt);
  border-radius: var(--radius-lg);
}

.message-row.mine .bubble {
  background: var(--color-primary);
  color: #fff;
}

.collection-reminder {
  border-left: 3px solid var(--color-primary);
  background: var(--color-primary-light-9);
}

.bubble-text {
  margin: 0;
  font-size: var(--font-size-base);
  word-break: break-word;
}

.bubble-time {
  display: block;
  margin-top: var(--spacing-xs);
  font-size: var(--font-size-sm);
  color: var(--color-text-muted);
}

.message-row.mine .bubble-time {
  color: rgba(255, 255, 255, 0.8);
}

.composer {
  margin-top: var(--spacing-md);
  padding-top: var(--spacing-md);
  border-top: 1px solid var(--color-border);
}

.processing-hint {
  margin: 0 0 var(--spacing-xs);
  color: var(--color-text-muted);
  font-size: var(--font-size-sm);
}

.send-button {
  margin-top: var(--spacing-sm);
  width: 100%;
}

.unit-select {
  width: 100%;
}

.header-tags {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: var(--spacing-xs);
}

.bubble-meta {
  display: flex;
  align-items: center;
  gap: var(--spacing-xs);
  margin-bottom: var(--spacing-xs);
}

.sender-name {
  font-size: var(--font-size-sm);
  font-weight: 600;
}

.follow-up-list {
  margin: var(--spacing-xs) 0 0;
  padding-left: var(--spacing-md);
  font-size: var(--font-size-sm);
  color: var(--color-text-secondary);
}

.follow-up-list li {
  margin-bottom: 2px;
}

.sources-block {
  margin-top: var(--spacing-sm);
  padding-top: var(--spacing-sm);
  border-top: 1px solid var(--color-border);
  font-size: var(--font-size-sm);
}

.sources-label {
  color: var(--color-text-secondary);
  font-weight: 600;
}

.source-list {
  display: grid;
  gap: var(--spacing-xs);
  margin: var(--spacing-xs) 0 0;
  padding: 0;
  list-style: none;
  overflow-wrap: anywhere;
}

.source-snippet {
  margin: 2px 0 0;
  font-size: var(--font-size-sm);
  color: var(--color-text-secondary);
  white-space: pre-wrap;
}
</style>
