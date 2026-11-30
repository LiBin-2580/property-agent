<script setup lang="ts">
import { onPullDownRefresh, onReachBottom, onShow } from '@dcloudio/uni-app'
import { computed, ref } from 'vue'
import type { OwnerConversationResponse } from '@property-agent/api-client'

import {
  createOwnerConversation,
  listOwnerConversations,
} from '@/api/conversationApi'
import AppTabBar from '@/components/AppTabBar.vue'
import PageState from '@/components/PageState.vue'
import {
  conversationPreview,
  conversationStatusLabel,
  lastItem,
} from '@/shared/conversationDomain'
import { useSession } from '@/stores/session'

const PAGE_SIZE = 20
const session = useSession()
const items = ref<OwnerConversationResponse[]>([])
const total = ref(0)
const loading = ref(true)
const loadingMore = ref(false)
const error = ref('')
const createVisible = ref(false)
const creating = ref(false)
const content = ref('')
const unitIndex = ref(0)

const units = computed(() => [
  { unitId: '', unitName: '不关联房屋' },
  ...(session.owner.value?.units ?? []),
])
const selectedUnit = computed(() => units.value[unitIndex.value])

async function load(reset = true): Promise<void> {
  if (reset) {
    loading.value = true
    error.value = ''
  } else {
    if (loadingMore.value || items.value.length >= total.value) return
    loadingMore.value = true
  }
  try {
    if (!await session.ensureOwner()) return
    const offset = reset ? 0 : items.value.length
    const page = await listOwnerConversations(offset, PAGE_SIZE)
    items.value = reset ? page.items : [...items.value, ...page.items]
    total.value = page.total
  } catch (loadError) {
    error.value = loadError instanceof Error ? loadError.message : '对话加载失败'
  } finally {
    loading.value = false
    loadingMore.value = false
    uni.stopPullDownRefresh()
  }
}

function onUnitChange(event: { detail: { value: string } }): void {
  unitIndex.value = Number(event.detail.value)
}

function openDetail(id: string): void {
  uni.navigateTo({ url: `/pages-owner/conversations/detail?id=${encodeURIComponent(id)}` })
}

async function submitCreate(): Promise<void> {
  const value = content.value.trim()
  if (!value) {
    uni.showToast({ title: '请输入诉求内容', icon: 'none' })
    return
  }
  if (value.length > 4000) {
    uni.showToast({ title: '内容最长 4000 字', icon: 'none' })
    return
  }
  creating.value = true
  try {
    const created = await createOwnerConversation({
      content: value,
      unitId: selectedUnit.value?.unitId || undefined,
    })
    content.value = ''
    unitIndex.value = 0
    createVisible.value = false
    uni.navigateTo({ url: `/pages-owner/conversations/detail?id=${encodeURIComponent(created.id)}` })
  } catch (createError) {
    uni.showToast({ title: createError instanceof Error ? createError.message : '发起诉求失败', icon: 'none' })
  } finally {
    creating.value = false
  }
}

onShow(() => load(true))
onPullDownRefresh(() => load(true))
onReachBottom(() => load(false))
</script>

<template>
  <view class="app-page with-tab-bar">
    <view class="heading-row">
      <view class="page-heading"><text class="page-title">物业服务</text><text class="page-description">咨询物业问题，查看 Agent 或人工客服回复。</text></view>
      <button class="create-button" @click="createVisible = !createVisible">发起诉求</button>
    </view>

    <view v-if="createVisible" class="surface-card create-card">
      <text class="form-title">发起新诉求</text>
      <picker mode="selector" :range="units" range-key="unitName" :value="unitIndex" @change="onUnitChange">
        <view class="picker-input">{{ selectedUnit?.unitName }}<text>›</text></view>
      </picker>
      <textarea v-model="content" class="textarea" maxlength="4000" placeholder="请描述您的问题，如：物业费怎么交、水管漏水" />
      <button class="submit-button" :loading="creating" :disabled="creating" @click="submitCreate">提交诉求</button>
    </view>

    <PageState v-if="loading" type="loading" message="正在加载物业对话…" />
    <PageState v-else-if="error" type="error" :message="error" @retry="load(true)" />
    <PageState v-else-if="!items.length" type="empty" message="暂无对话，点击“发起诉求”开始咨询" />
    <view v-else class="conversation-list">
      <button v-for="item in items" :key="item.id" class="surface-card conversation-card" @click="openDetail(item.id)">
        <view class="card-row"><text class="card-title">物业对话</text><text :class="['status-badge', item.status.toLowerCase()]">{{ conversationStatusLabel(item.status) }}</text></view>
        <text class="preview">{{ conversationPreview(item) }}</text>
        <view class="card-footer">
          <text>{{ new Date(lastItem(item.messages)?.createdAt ?? '').toLocaleString() }}</text>
          <text v-if="item.processingState === 'PROCESSING'" class="processing">处理中…</text>
        </view>
      </button>
      <text v-if="loadingMore" class="list-footer">正在加载更多…</text>
      <text v-else-if="items.length >= total" class="list-footer">已显示全部 {{ total }} 个对话</text>
    </view>

    <AppTabBar identity="owner" current="conversations" />
  </view>
</template>

<style scoped>
.heading-row { display: flex; align-items: flex-end; justify-content: space-between; gap: 18rpx; }
.create-button { flex: none; min-height: 68rpx; margin: 0 0 4rpx; padding: 0 22rpx; border-radius: 18rpx; color: var(--pa-surface); background: var(--pa-primary); font-size: 24rpx; line-height: 68rpx; }
.create-card { margin-top: 20rpx; padding: 28rpx; }
.form-title { display: block; font-size: 29rpx; font-weight: 600; }
.picker-input { display: flex; justify-content: space-between; height: 78rpx; margin-top: 18rpx; padding: 0 22rpx; border: 1rpx solid var(--pa-border); border-radius: 16rpx; background: var(--pa-surface-soft); font-size: 25rpx; line-height: 78rpx; }
.textarea { width: 100%; min-height: 190rpx; margin-top: 16rpx; padding: 20rpx 22rpx; border: 1rpx solid var(--pa-border); border-radius: 16rpx; background: var(--pa-surface-soft); font-size: 25rpx; line-height: 1.55; }
.submit-button { min-height: 78rpx; margin-top: 16rpx; border-radius: 17rpx; color: var(--pa-surface); background: var(--pa-primary); font-size: 25rpx; }
.conversation-list { display: grid; gap: 16rpx; margin-top: 24rpx; }
.conversation-card { display: block; width: 100%; margin: 0; padding: 28rpx; text-align: left; }
.card-row { display: flex; align-items: center; justify-content: space-between; gap: 16rpx; }
.card-title { font-size: 29rpx; font-weight: 600; }
.status-badge { flex: none; padding: 7rpx 14rpx; border-radius: 999rpx; color: var(--pa-text-muted); background: var(--pa-surface-soft); font-size: 21rpx; font-weight: 500; }
.status-badge.open,
.status-badge.waiting_staff { color: var(--pa-warning); background: var(--pa-warning-soft); }
.status-badge.waiting_owner { color: var(--pa-brand); background: var(--pa-brand-soft); }
.status-badge.resolved { color: var(--pa-success); background: var(--pa-success-soft); }
.preview { display: -webkit-box; margin-top: 16rpx; overflow: hidden; font-size: 26rpx; line-height: 1.55; -webkit-box-orient: vertical; -webkit-line-clamp: 2; }
.card-footer { display: flex; justify-content: space-between; gap: 16rpx; margin-top: 14rpx; color: var(--pa-text-muted); font-size: 21rpx; }
.processing { color: var(--pa-warning); }
.list-footer { display: block; padding: 20rpx; color: var(--pa-text-muted); font-size: 22rpx; text-align: center; }
</style>
