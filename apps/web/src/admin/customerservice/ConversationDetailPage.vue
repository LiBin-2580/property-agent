<script setup lang="ts">
import { computed, nextTick, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  createWorkOrderFromConversation,
  createStaffMessage,
  getConversation,
  listUnits,
  releaseConversation,
  takeoverConversation,
  type ConversationDetailResponse,
  type MessageChannel,
  type MessageResponse,
  type UnitResponse,
} from '@property-agent/api-client'
import { errorMessage, hasProblemCode, isStateOrVersionConflict, isUserCancellation } from '@/shared/api/errors'
import { useProcessingPolling } from '@/shared/composables/useProcessingPolling'
import { useAuthStore } from '@/stores/auth'
import BillSummaryCard from './components/BillSummaryCard.vue'
import {
  canAbandonBlockedConversationWorkOrderAttempt,
  canCreateConversationWorkOrder,
  canSubmitConversationWorkOrder,
  conversationWorkOrderBody,
  eligibleSourceMessages,
  reuseOrCreateConversationWorkOrderAttempt,
  type ConversationWorkOrderAttempt,
  type ConversationWorkOrderForm,
  type ConversationWorkOrderSubmitState,
} from './conversationWorkOrder'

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
const auth = useAuthStore()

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

// ---- 人工转工单 ----
const workOrderDialogVisible = ref(false)
const workOrderForm = ref<ConversationWorkOrderForm>(emptyConversationWorkOrderForm())
const workOrderAttempt = ref<ConversationWorkOrderAttempt | null>(null)
const workOrderSubmitState = ref<ConversationWorkOrderSubmitState>('idle')
const workOrderSubmitError = ref('')
const workOrderUnits = ref<UnitResponse[]>([])
const workOrderUnitsLoading = ref(false)
let workOrderUnitSearchSequence = 0

const isTakeover = computed(() => detail.value?.controlState === 'HUMAN_TAKEOVER')
const canStartWorkOrder = computed(() => canCreateConversationWorkOrder(
  detail.value?.status,
  auth.user?.roles ?? [],
))
const canAbandonBlockedWorkOrderAttempt = computed(() => canAbandonBlockedConversationWorkOrderAttempt(
  workOrderSubmitState.value,
  canStartWorkOrder.value,
))
const canResumeWorkOrderAttempt = computed(() => Boolean(workOrderAttempt.value)
  && (auth.user?.roles ?? []).some((role) => role === 'ROLE-001' || role === 'ROLE-002'))
const canOpenWorkOrderDialog = computed(() => canStartWorkOrder.value || canResumeWorkOrderAttempt.value)
const linkedSourceMessageIds = computed(() => new Set(
  (detail.value?.workOrderSources ?? []).map((source) => source.sourceMessageId),
))
const selectableSourceMessages = computed(() => eligibleSourceMessages(
  detail.value?.messages ?? [],
  linkedSourceMessageIds.value,
))
const selectedSourceMessage = computed(() => selectableSourceMessages.value
  .find((message) => message.id === workOrderForm.value.sourceMessageId) ?? null)
const workOrderRequestBody = computed(() => conversationWorkOrderBody(workOrderForm.value))
const canSubmitWorkOrder = computed(() => canSubmitConversationWorkOrder(
  workOrderSubmitState.value,
  Boolean(workOrderRequestBody.value || workOrderAttempt.value?.body),
  canStartWorkOrder.value,
  workOrderAttempt.value !== null,
))
const workOrderFormLocked = computed(() => workOrderAttempt.value !== null)
const showEscalationBanner = computed(
  () => detail.value?.status === 'WAITING_STAFF'
    && detail.value?.controlState === 'AGENT_ACTIVE',
)
const isAgent = (m: MessageResponse) => m.senderType === 'AGENT'
const isSystem = (m: MessageResponse) => m.senderType === 'SYSTEM'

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
    if (route.hash) await focusMessageFromHash()
    else if (shouldFollowLatest) await scrollMessagesToLatest()
    return true
  } catch (err) {
    error.value = errorMessage(err, '加载对话详情失败')
    return false
  } finally {
    loading.value = false
  }
}

function emptyConversationWorkOrderForm(): ConversationWorkOrderForm {
  return { sourceMessageId: '', unitId: '', category: '', categorySpecified: false, description: '', contactPhone: '' }
}

function openConversationWorkOrderDialog() {
  if (!canOpenWorkOrderDialog.value || workOrderSubmitState.value === 'loading') return
  if (!workOrderAttempt.value) {
    workOrderForm.value = emptyConversationWorkOrderForm()
    workOrderSubmitState.value = 'idle'
    workOrderSubmitError.value = ''
  }
  workOrderDialogVisible.value = true
  if (!workOrderUnits.value.length) void searchWorkOrderUnits('')
}

async function searchWorkOrderUnits(keyword = '') {
  const sequence = ++workOrderUnitSearchSequence
  workOrderUnitsLoading.value = true
  try {
    const { data } = await listUnits({ query: { keyword: keyword.trim() || undefined, offset: 0, limit: 50 } })
    if (sequence === workOrderUnitSearchSequence) workOrderUnits.value = data?.items ?? []
  } catch (err) {
    if (sequence === workOrderUnitSearchSequence) ElMessage.error(errorMessage(err, '房屋列表加载失败'))
  } finally {
    if (sequence === workOrderUnitSearchSequence) workOrderUnitsLoading.value = false
  }
}

function unitLabel(unit: UnitResponse): string {
  return `${unit.buildingName || '楼栋'} · ${unit.name}`
}

function sourceMessageLabel(message: MessageResponse): string {
  const sender = message.senderType === 'STAFF' ? '客服人工消息' : '业主消息'
  const excerpt = message.content.replace(/\s+/g, ' ').slice(0, 56)
  return `${sender} · ${formatTime(message.createdAt)} · ${excerpt}`
}

function clearRejectedWorkOrderAttempt() {
  if (workOrderSubmitState.value !== 'rejected') return
  workOrderAttempt.value = null
  workOrderSubmitState.value = 'idle'
  workOrderSubmitError.value = ''
}

function abandonBlockedWorkOrderAttempt() {
  if (!canAbandonBlockedWorkOrderAttempt.value) return
  workOrderAttempt.value = null
  workOrderSubmitState.value = 'idle'
  workOrderSubmitError.value = ''
  if (!selectableSourceMessages.value.some((message) => message.id === workOrderForm.value.sourceMessageId)) {
    workOrderForm.value.sourceMessageId = ''
  }
}

async function submitConversationWorkOrder() {
  if (!canSubmitWorkOrder.value) return
  const body = workOrderAttempt.value?.body ?? workOrderRequestBody.value
  if (!body) {
    workOrderSubmitError.value = '请选择来源消息和房屋，并填写问题描述及正确的 11 位手机号'
    return
  }
  workOrderAttempt.value = reuseOrCreateConversationWorkOrderAttempt(
    body,
    workOrderAttempt.value,
    () => globalThis.crypto.randomUUID(),
  )
  workOrderSubmitState.value = 'loading'
  workOrderSubmitError.value = ''
  try {
    const { data } = await createWorkOrderFromConversation({
      path: { conversationId: conversationId.value },
      headers: { 'Idempotency-Key': workOrderAttempt.value.key },
      body: workOrderAttempt.value.body,
    })
    if (!data?.id) throw new Error('转单响应缺少工单信息')
    const created = data
    workOrderAttempt.value = null
    workOrderSubmitState.value = 'idle'
    workOrderDialogVisible.value = false
    workOrderForm.value = emptyConversationWorkOrderForm()
    ElMessage.success(`工单 ${created.no || created.id} 已创建`)
    await load()
    await router.push({ name: 'admin-workorder-detail', params: { workOrderId: created.id } })
  } catch (err) {
    if (hasProblemCode(err, ['DUPLICATE_KEY', 'IDEMPOTENCY_CONFLICT', 'STATE_CONFLICT'])) {
      workOrderSubmitState.value = 'blocked'
      const problem = err as { code?: string; detail?: string }
      workOrderSubmitError.value = problem.code === 'DUPLICATE_KEY' && problem.detail
        ? problem.detail
        : errorMessage(err, '请求冲突，请核对当前会话和已关联工单')
      await load()
    } else if (hasProblemCode(err, ['VALIDATION_FAILED', 'NOT_FOUND', 'FORBIDDEN'])) {
      workOrderSubmitState.value = 'rejected'
      workOrderSubmitError.value = errorMessage(err, '当前来源、房屋或操作者不符合转单条件')
    } else {
      workOrderSubmitState.value = 'uncertain'
      workOrderSubmitError.value = errorMessage(err, '请求结果未确认；重试会复用原幂等键和请求内容')
    }
  }
}

async function focusMessageFromHash() {
  const messageId = decodeURIComponent(route.hash.replace(/^#/, ''))
  if (!messageId) return
  await nextTick()
  document.getElementById(messageId)?.scrollIntoView({ behavior: 'smooth', block: 'center' })
}

function openWorkOrderDetail(workOrderId: string) {
  void router.push({ name: 'admin-workorder-detail', params: { workOrderId } })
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
              :type="detail.source === 'COLLECTION_REMINDER' ? 'info' : (isTakeover ? 'warning' : 'info')"
              size="small"
              effect="plain"
            >
              {{ detail.source === 'COLLECTION_REMINDER' ? '系统通知' : (isTakeover ? '人工接管中' : '自动处理') }}
            </el-tag>
            <el-tag v-if="detail.source === 'COLLECTION_REMINDER'" type="warning" size="small" effect="plain">
              系统催缴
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
            <el-button
              v-if="canOpenWorkOrderDialog"
              type="primary"
              :disabled="selectableSourceMessages.length === 0 && !workOrderAttempt"
              @click="openConversationWorkOrderDialog"
            >
              {{ workOrderAttempt ? '恢复转单请求' : '转为工单' }}
            </el-button>
            <el-button v-if="detail.source !== 'COLLECTION_REMINDER' && !isTakeover" type="warning" :loading="controlPending === 'takeover'" :disabled="controlPending !== null" @click="openTakeover">接管</el-button>
            <el-button v-else-if="detail.source !== 'COLLECTION_REMINDER'" type="info" :loading="controlPending === 'release'" :disabled="controlPending !== null" @click="submitRelease">归还</el-button>
          </div>
        </div>

        <el-alert
          v-if="showEscalationBanner && detail.source !== 'COLLECTION_REMINDER'"
          class="escalation-banner"
          type="info"
          :closable="false"
          show-icon
          title="Agent 已转人工"
          description="Agent 无法置信地回答该问题，已自动创建人工任务。请人工处理后回复业主。"
        />

        <el-alert
          v-if="isTakeover && detail.source !== 'COLLECTION_REMINDER'"
          class="takeover-banner"
          type="warning"
          :closable="false"
          show-icon
          title="人工控制中：客服已接管，Agent 自动处理已暂停"
          description="接管期间 Agent 仅可提供只读建议，人工消息不受影响；归还后恢复自动处理。"
        />

        <section v-if="detail.workOrderSources?.length" class="conversation-work-orders" aria-label="已关联工单">
          <div class="conversation-work-orders-head">
            <div><h2>已关联工单</h2><p>来源关系来自服务端持久记录</p></div>
          </div>
          <ul>
            <li v-for="source in detail.workOrderSources" :key="source.workOrderId">
              <span>来源消息 {{ source.sourceMessageId }}</span>
              <el-button link type="primary" @click="openWorkOrderDetail(source.workOrderId)">
                {{ source.no || source.workOrderId }} · 查看工单
              </el-button>
            </li>
          </ul>
        </section>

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
            :id="`message-${message.id}`"
            :key="message.id"
            class="message-row"
            :class="[isStaff(message) ? 'staff' : 'owner', { agent: isAgent(message) }]"
          >
            <div class="bubble">
              <div class="bubble-meta">
                <!-- M4-5：Agent 消息标识 -->
                <span v-if="isAgent(message)" class="sender-name">客服 Agent</span>
                <span v-else-if="isSystem(message)" class="sender-name">系统通知</span>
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
      v-model="workOrderDialogVisible"
      title="从会话人工创建工单"
      width="620px"
      :close-on-click-modal="workOrderSubmitState !== 'loading'"
      :close-on-press-escape="workOrderSubmitState !== 'loading'"
      :show-close="workOrderSubmitState !== 'loading'"
    >
      <el-alert
        type="info"
        :closable="false"
        title="请人工核对报修信息后提交"
        description="Agent 消息不能作为来源；服务端会再次核验当前会话、业主和房屋资格。"
        class="work-order-dialog-alert"
      />
      <el-form label-position="top" class="work-order-form">
        <el-form-item label="来源消息" required>
          <el-select
            v-model="workOrderForm.sourceMessageId"
            filterable
            class="work-order-full-width"
            placeholder="选择一条业主或客服人工消息"
            :disabled="workOrderFormLocked || workOrderSubmitState === 'loading'"
          >
            <el-option
              v-for="message in selectableSourceMessages"
              :key="message.id"
              :label="sourceMessageLabel(message)"
              :value="message.id"
            />
          </el-select>
        </el-form-item>
        <div v-if="selectedSourceMessage" class="selected-source-preview">
          <strong>人工核对来源内容</strong>
          <p>{{ messageDisplayContent(selectedSourceMessage.content) }}</p>
        </div>
        <el-form-item label="房屋" required>
          <el-select
            v-model="workOrderForm.unitId"
            filterable
            remote
            reserve-keyword
            class="work-order-full-width"
            placeholder="搜索并选择房屋"
            :remote-method="searchWorkOrderUnits"
            :loading="workOrderUnitsLoading"
            :disabled="workOrderFormLocked || workOrderSubmitState === 'loading'"
          >
            <el-option v-for="unit in workOrderUnits" :key="unit.id" :label="unitLabel(unit)" :value="unit.id" />
          </el-select>
          <small v-if="detail?.unitName" class="work-order-field-tip">当前会话房屋：{{ detail.unitName }}。所选房屋必须符合服务端的会话和有效绑定校验。</small>
          <small v-else class="work-order-field-tip">当前会话未关联房屋；仅可选择该业主当前有效绑定的房屋。</small>
        </el-form-item>
        <el-form-item label="问题分类（可选）">
          <el-input
            v-model="workOrderForm.category"
            maxlength="64"
            placeholder="不指定分类时留空；如需显式空分类，请勾选下方选项"
            :disabled="workOrderFormLocked || workOrderSubmitState === 'loading'"
          />
          <el-checkbox
            v-model="workOrderForm.categorySpecified"
            :disabled="workOrderFormLocked || workOrderSubmitState === 'loading'"
          >
            即使为空也提交分类字段
          </el-checkbox>
        </el-form-item>
        <el-form-item label="问题描述" required>
          <el-input
            v-model="workOrderForm.description"
            type="textarea"
            :rows="4"
            maxlength="2000"
            show-word-limit
            placeholder="根据人工核对结果填写，不会自动把消息或 Agent 建议写入工单"
            :disabled="workOrderFormLocked || workOrderSubmitState === 'loading'"
          />
        </el-form-item>
        <el-form-item label="联系电话" required>
          <el-input
            v-model="workOrderForm.contactPhone"
            maxlength="11"
            placeholder="请输入 11 位手机号"
            :disabled="workOrderFormLocked || workOrderSubmitState === 'loading'"
          />
        </el-form-item>
      </el-form>
      <el-alert v-if="workOrderSubmitError" class="work-order-submit-error" type="error" :closable="false" :title="workOrderSubmitError" />
      <template #footer>
        <el-button :disabled="workOrderSubmitState === 'loading'" @click="workOrderDialogVisible = false">关闭</el-button>
        <el-button
          v-if="workOrderSubmitState === 'rejected'"
          @click="clearRejectedWorkOrderAttempt"
        >
          修改表单并开始新请求
        </el-button>
        <el-button
          v-if="canAbandonBlockedWorkOrderAttempt"
          @click="abandonBlockedWorkOrderAttempt"
        >
          放弃原请求并重新核对
        </el-button>
        <el-button
          type="primary"
          :loading="workOrderSubmitState === 'loading'"
          :disabled="!canSubmitWorkOrder"
          @click="submitConversationWorkOrder"
        >
          {{ workOrderSubmitState === 'uncertain' ? '使用原请求安全重试' : '确认创建工单' }}
        </el-button>
      </template>
    </el-dialog>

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

.header-actions {
  display: flex;
  align-items: center;
  gap: var(--spacing-2);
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

.conversation-work-orders {
  margin-bottom: var(--spacing-4);
  padding: var(--spacing-3) var(--spacing-4);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-md);
  background: var(--color-surface-soft);
}

.conversation-work-orders-head h2 { margin: 0; font-size: var(--font-size-body); }
.conversation-work-orders-head p { margin: var(--spacing-1) 0 0; color: var(--color-text-secondary); font-size: var(--font-size-secondary); }
.conversation-work-orders ul { margin: var(--spacing-2) 0 0; padding: 0; list-style: none; }
.conversation-work-orders li { display: flex; justify-content: space-between; align-items: center; gap: var(--spacing-2); padding: var(--spacing-1) 0; }
.conversation-work-orders li + li { border-top: 1px solid var(--color-border); }
.conversation-work-orders li span { overflow-wrap: anywhere; color: var(--color-text-secondary); font-size: var(--font-size-secondary); }
.work-order-dialog-alert,
.work-order-submit-error { margin-bottom: var(--spacing-3); }
.work-order-form { margin-top: var(--spacing-3); }
.work-order-full-width { width: 100%; }
.selected-source-preview { margin: 0 0 var(--spacing-3); padding: var(--spacing-3); border-radius: var(--radius-sm); background: var(--color-surface-soft); }
.selected-source-preview p { margin: var(--spacing-1) 0 0; white-space: pre-wrap; overflow-wrap: anywhere; }
.work-order-field-tip { display: block; margin-top: var(--spacing-1); color: var(--color-text-secondary); line-height: 1.5; }
.message-row:target .bubble { outline: 2px solid var(--color-brand-500); outline-offset: 2px; }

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
  .conversation-work-orders li { align-items: flex-start; flex-direction: column; }
}
</style>
