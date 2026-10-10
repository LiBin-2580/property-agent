<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import {
  createStaffConversation,
  listOwnerAccounts,
  type OwnerAccountResponse,
  type StaffConversationChannel,
} from '@property-agent/api-client'
import { errorMessage, hasProblemCode } from '@/shared/api/errors'
import {
  activeOwnerOptions,
  currentOwnerBindings,
  reuseOrCreateStaffConversationAttempt,
  staffConversationCreateBody,
  staffConversationOwnerLabel,
  STAFF_CONVERSATION_CHANNELS,
  type StaffConversationCreateAttempt,
  type StaffConversationCreateForm,
} from './staffConversationCreate'

const props = defineProps<{ modelValue: boolean }>()
const emit = defineEmits<{
  'update:modelValue': [value: boolean]
  created: [conversationId: string]
}>()

const emptyForm = (): StaffConversationCreateForm => ({
  ownerAccountId: '',
  unitId: '',
  channel: '',
  content: '',
})

const form = ref<StaffConversationCreateForm>(emptyForm())
const owners = ref<OwnerAccountResponse[]>([])
const selectedOwner = ref<OwnerAccountResponse | null>(null)
const ownerLoading = ref(false)
const ownerError = ref('')
const submitError = ref('')
const submitting = ref(false)
const attempt = ref<StaffConversationCreateAttempt | null>(null)
let ownerRequestSequence = 0

const availableOwners = computed(() => activeOwnerOptions(owners.value))
const availableBindings = computed(() => currentOwnerBindings(selectedOwner.value))
const requestBody = computed(() => staffConversationCreateBody(form.value))
const canSubmit = computed(() => requestBody.value !== null && !submitting.value)
const isRetryingSameRequest = computed(() => Boolean(
  attempt.value && requestBody.value
    && attempt.value.body.ownerAccountId === requestBody.value.ownerAccountId
    && (attempt.value.body.unitId ?? '') === (requestBody.value.unitId ?? '')
    && attempt.value.body.channel === requestBody.value.channel
    && attempt.value.body.content === requestBody.value.content,
))

function resetForm(): void {
  ownerRequestSequence += 1
  form.value = emptyForm()
  owners.value = []
  selectedOwner.value = null
  ownerLoading.value = false
  ownerError.value = ''
  submitError.value = ''
  submitting.value = false
  attempt.value = null
}

async function searchOwners(keyword = ''): Promise<void> {
  const sequence = ++ownerRequestSequence
  ownerLoading.value = true
  ownerError.value = ''
  try {
    const { data } = await listOwnerAccounts({
      query: { keyword: keyword.trim() || undefined, offset: 0, limit: 50 },
    })
    if (sequence !== ownerRequestSequence) return
    const active = activeOwnerOptions(data?.items ?? [])
    const selected = selectedOwner.value
    owners.value = selected && !active.some((owner) => owner.id === selected.id)
      ? [selected, ...active]
      : active
  } catch (error) {
    if (sequence === ownerRequestSequence) {
      owners.value = []
      ownerError.value = errorMessage(error, '业主账号加载失败，请重试')
    }
  } finally {
    if (sequence === ownerRequestSequence) ownerLoading.value = false
  }
}

function onOwnerChange(ownerId: string): void {
  selectedOwner.value = availableOwners.value.find((owner) => owner.id === ownerId) ?? null
  form.value.ownerAccountId = selectedOwner.value?.id ?? ''
  form.value.unitId = ''
  submitError.value = ''
}

function onUnitChange(unitId: string): void {
  form.value.unitId = unitId
  submitError.value = ''
}

function onChannelChange(channel: StaffConversationChannel): void {
  form.value.channel = channel
  submitError.value = ''
}

function updateVisibility(value: boolean): void {
  if (submitting.value && !value) return
  emit('update:modelValue', value)
}

function beforeClose(done: () => void): void {
  if (!submitting.value) done()
}

async function submit(): Promise<void> {
  if (submitting.value) return
  const body = requestBody.value
  if (!body) {
    submitError.value = '请选择有效业主和来源渠道，并填写 1～4000 字的首条内容'
    return
  }

  attempt.value = reuseOrCreateStaffConversationAttempt(
    body,
    attempt.value,
    () => globalThis.crypto.randomUUID(),
  )
  submitting.value = true
  submitError.value = ''
  try {
    const { data } = await createStaffConversation({
      headers: { 'Idempotency-Key': attempt.value.key },
      body: attempt.value.body,
    })
    if (!data?.id) throw new Error('创建响应缺少会话信息')
    const conversationId = data.id
    emit('update:modelValue', false)
    emit('created', conversationId)
  } catch (error) {
    if (hasProblemCode(error, ['IDEMPOTENCY_CONFLICT'])) {
      attempt.value = null
      submitError.value = '请求标识与已记录内容冲突。输入已保留，请再次提交以创建新请求。'
    } else {
      submitError.value = errorMessage(error, '创建未确认。可用相同内容安全重试')
    }
  } finally {
    submitting.value = false
  }
}

watch(() => props.modelValue, (visible) => {
  if (visible) {
    resetForm()
    void searchOwners()
  }
})

onBeforeUnmount(() => { ownerRequestSequence += 1 })
</script>

<template>
  <el-dialog
    :model-value="modelValue"
    title="新建客服会话"
    width="620px"
    :close-on-click-modal="!submitting"
    :before-close="beforeClose"
    destroy-on-close
    @update:model-value="updateVisibility"
    @closed="resetForm"
  >
    <p class="create-intro">为已登记业主补录物业收到的诉求。会话将由物业人员处理，不会触发 Agent。</p>
    <el-alert
      v-if="ownerError"
      :title="ownerError"
      type="error"
      show-icon
      :closable="false"
      class="create-alert"
    >
      <template #default>
        <el-button link type="primary" :disabled="ownerLoading" @click="searchOwners()">重试加载业主</el-button>
      </template>
    </el-alert>
    <el-alert
      v-if="submitError"
      :title="submitError"
      type="error"
      show-icon
      :closable="false"
      class="create-alert"
      role="alert"
    />
    <el-form label-position="top" class="create-form" @submit.prevent="submit">
      <el-form-item label="业主账号" required>
        <el-select
          :model-value="form.ownerAccountId"
          filterable
          remote
          clearable
          reserve-keyword
          :remote-method="searchOwners"
          :loading="ownerLoading"
          :disabled="submitting"
          placeholder="输入姓名或手机号搜索 ACTIVE 业主"
          no-data-text="没有匹配的 ACTIVE 业主"
          class="full-width"
          @change="onOwnerChange"
          @visible-change="(visible: boolean) => visible && !owners.length && !ownerLoading && searchOwners()"
        >
          <el-option
            v-for="owner in availableOwners"
            :key="owner.id"
            :label="staffConversationOwnerLabel(owner)"
            :value="owner.id"
          />
        </el-select>
      </el-form-item>
      <el-form-item label="关联房屋（可选）">
        <el-select
          :model-value="form.unitId"
          clearable
          :disabled="!selectedOwner || !availableBindings.length || submitting"
          placeholder="不关联房屋"
          class="full-width"
          @change="onUnitChange"
        >
          <el-option
            v-for="binding in availableBindings"
            :key="binding.id"
            :label="binding.unitName"
            :value="binding.unitId"
          />
        </el-select>
        <p v-if="selectedOwner && !availableBindings.length" class="field-hint">该账号当前没有有效房屋绑定，可以不关联房屋。</p>
      </el-form-item>
      <el-form-item label="诉求来源" required>
        <el-select
          :model-value="form.channel"
          :disabled="submitting"
          placeholder="请选择来源"
          class="full-width"
          @change="onChannelChange"
        >
          <el-option
            v-for="option in STAFF_CONVERSATION_CHANNELS"
            :key="option.value"
            :label="option.label"
            :value="option.value"
          />
        </el-select>
      </el-form-item>
      <el-form-item label="首条诉求内容" required>
        <el-input
          v-model="form.content"
          type="textarea"
          :rows="5"
          maxlength="4000"
          show-word-limit
          :disabled="submitting"
          placeholder="记录物业实际收到的诉求内容"
        />
      </el-form-item>
    </el-form>
    <template #footer>
      <div class="dialog-footer">
        <span class="footer-hint">提交时服务端会再次核验账号状态与房屋绑定。</span>
        <div>
          <el-button :disabled="submitting" @click="updateVisibility(false)">取消</el-button>
          <el-button type="primary" :loading="submitting" :disabled="!canSubmit" @click="submit">
            {{ isRetryingSameRequest ? '使用相同请求重试' : '创建会话' }}
          </el-button>
        </div>
      </div>
    </template>
  </el-dialog>
</template>

<style scoped>
.create-intro { margin: 0 0 var(--spacing-3); color: var(--color-text-secondary); line-height: var(--line-height-body); }
.create-alert { margin-bottom: var(--spacing-3); }
.create-form { display: grid; gap: var(--spacing-1); }
.full-width { width: 100%; }
.field-hint { margin: var(--spacing-1) 0 0; color: var(--color-text-secondary); font-size: var(--font-size-secondary); }
.dialog-footer { display: flex; align-items: center; justify-content: space-between; gap: var(--spacing-3); }
.footer-hint { max-width: 250px; color: var(--color-text-secondary); font-size: var(--font-size-secondary); text-align: left; }
@media (max-width: 640px) {
  .dialog-footer { align-items: flex-start; flex-direction: column; }
  .footer-hint { max-width: none; }
  .dialog-footer > div { display: flex; justify-content: flex-end; width: 100%; }
}
</style>
