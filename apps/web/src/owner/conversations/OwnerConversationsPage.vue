<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import {
  createOwnerConversation,
  createOwnerMessage,
  getOwnerConversation,
  listOwnerConversations,
  type MessageResponse,
  type OwnerConversationResponse,
} from '@property-agent/api-client'
import { useOwnerAuthStore } from '@/stores/ownerAuth'
import { errorMessage } from '@/shared/api/errors'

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

async function openDetail(id: string) {
  currentId.value = id
  detailLoading.value = true
  try {
    const { data } = await getOwnerConversation({ path: { conversationId: id } })
    detail.value = data ?? null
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
      headers: { 'Idempotency-Key': globalThis.crypto.randomUUID() },
    })
    newMessage.value = ''
    if (data && detail.value) {
      detail.value.messages.push(data)
    }
    await load()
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

function openCreate() {
  newContent.value = ''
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
    <template v-if="!currentId">
      <div class="page-toolbar">
        <h3 class="page-title">物业服务</h3>
        <el-button type="primary" size="small" @click="openCreate">发起诉求</el-button>
      </div>

      <el-empty v-if="!loading && total === 0" description="暂无对话，点击右上角发起诉求" />

      <div v-loading="loading" class="conversation-list">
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

    <template v-else>
      <div v-loading="detailLoading" class="detail-view">
        <div class="detail-header">
          <el-button link @click="backToList">&lt; 返回列表</el-button>
          <el-tag v-if="detail" :type="STATUS_TAG[detail.status]" size="small">
            {{ STATUS_TEXT[detail.status] ?? detail.status }}
          </el-tag>
        </div>

        <div v-if="detail" class="message-list">
          <div
            v-for="message in detail.messages"
            :key="message.id"
            class="message-row"
            :class="isMine(message) ? 'mine' : 'theirs'"
          >
            <div class="bubble">
              <p class="bubble-text">{{ message.content }}</p>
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
  margin-bottom: var(--spacing-sm);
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
  padding: var(--spacing-sm) var(--spacing-md);
  background: var(--color-surface-alt);
  border-radius: var(--radius-lg);
}

.message-row.mine .bubble {
  background: var(--color-primary);
  color: #fff;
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
</style>