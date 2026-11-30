<script setup lang="ts">
import { onPullDownRefresh, onReachBottom, onShow } from '@dcloudio/uni-app'
import { ref } from 'vue'
import type { OwnerWorkOrderResponse } from '@property-agent/api-client'

import { listOwnerWorkOrders } from '@/api/ownerApi'
import AppTabBar from '@/components/AppTabBar.vue'
import PageState from '@/components/PageState.vue'
import { workOrderStatusLabel } from '@/shared/ownerDomain'
import { useSession } from '@/stores/session'

const PAGE_SIZE = 20
const session = useSession()
const items = ref<OwnerWorkOrderResponse[]>([])
const loading = ref(true)
const loadingMore = ref(false)
const error = ref('')
const total = ref(0)

async function load(reset = true): Promise<void> {
  if (!await session.ensureOwner()) return
  if (reset) {
    loading.value = true
    error.value = ''
  } else {
    if (loadingMore.value || items.value.length >= total.value) return
    loadingMore.value = true
  }
  try {
    const offset = reset ? 0 : items.value.length
    const page = await listOwnerWorkOrders(offset, PAGE_SIZE)
    items.value = reset ? page.items : [...items.value, ...page.items]
    total.value = page.total
  } catch (loadError) {
    error.value = loadError instanceof Error ? loadError.message : '报修记录加载失败'
  } finally {
    loading.value = false
    loadingMore.value = false
    uni.stopPullDownRefresh()
  }
}

function openCreate(): void {
  uni.navigateTo({ url: '/pages-owner/work-orders/create' })
}

function openDetail(id: string): void {
  uni.navigateTo({ url: `/pages-owner/work-orders/detail?id=${encodeURIComponent(id)}` })
}

onShow(() => load(true))
onPullDownRefresh(() => load(true))
onReachBottom(() => load(false))
</script>

<template>
  <view class="app-page with-tab-bar">
    <view class="heading-row">
      <view class="page-heading"><text class="page-title">我的报修</text><text class="page-description">提交问题并查看维修处理进度。</text></view>
      <button class="create-button" @click="openCreate">新建报修</button>
    </view>

    <PageState v-if="loading" type="loading" message="正在加载报修记录…" />
    <PageState v-else-if="error" type="error" :message="error" @retry="load(true)" />
    <view v-else-if="!items.length" class="empty-wrap">
      <PageState type="empty" message="暂无报修记录" />
      <button class="empty-create" @click="openCreate">提交第一条报修</button>
    </view>
    <view v-else class="order-list">
      <button v-for="item in items" :key="item.id" class="surface-card order-card" @click="openDetail(item.id)">
        <view class="order-row"><text class="order-category">{{ item.category || '物业报修' }}</text><text :class="['status-badge', item.status.toLowerCase()]">{{ workOrderStatusLabel(item.status) }}</text></view>
        <text class="order-desc">{{ item.description || '暂无问题描述' }}</text>
        <text class="order-meta">{{ item.unitName ?? '房屋信息待补充' }} · {{ item.no ?? item.id }}</text>
        <text class="order-time">{{ new Date(item.createdAt).toLocaleString() }}</text>
        <text v-if="item.cancelRequested" class="request-badge">取消申请处理中</text>
      </button>
      <text v-if="loadingMore" class="list-footer">正在加载更多…</text>
      <text v-else-if="items.length >= total" class="list-footer">已显示全部 {{ total }} 条报修</text>
    </view>
    <AppTabBar identity="owner" current="work-orders" />
  </view>
</template>

<style scoped>
.heading-row { display: flex; align-items: flex-end; justify-content: space-between; gap: 20rpx; }
.create-button { flex: none; min-height: 68rpx; margin: 0 0 4rpx; padding: 0 22rpx; border-radius: 18rpx; color: var(--pa-surface); background: var(--pa-primary); font-size: 24rpx; font-weight: 600; line-height: 68rpx; }
.order-list { display: grid; gap: 16rpx; margin-top: 24rpx; }
.order-card { display: block; width: 100%; margin: 0; padding: 28rpx; text-align: left; }
.order-row { display: flex; align-items: center; justify-content: space-between; gap: 16rpx; }
.order-category { font-size: 29rpx; font-weight: 600; }
.status-badge { flex: none; padding: 7rpx 14rpx; border-radius: 999rpx; color: var(--pa-text-muted); background: var(--pa-surface-soft); font-size: 21rpx; font-weight: 500; }
.status-badge.pending_info,
.status-badge.pending_assignment,
.status-badge.pending_acceptance { color: var(--pa-warning); background: var(--pa-warning-soft); }
.status-badge.in_progress,
.status-badge.pending_inspection { color: var(--pa-success); background: var(--pa-success-soft); }
.status-badge.closed,
.status-badge.cancelled,
.status-badge.rejected { color: var(--pa-text-muted); background: var(--pa-surface-soft); }
.order-desc { display: block; margin-top: 18rpx; font-size: 27rpx; line-height: 1.55; }
.order-meta,.order-time { display: block; margin-top: 10rpx; color: var(--pa-text-muted); font-size: 22rpx; }
.request-badge { display: inline-block; margin-top: 14rpx; padding: 7rpx 13rpx; border-radius: 999rpx; color: var(--pa-warning); background: var(--pa-warning-soft); font-size: 21rpx; }
.list-footer { display: block; padding: 20rpx; color: var(--pa-text-muted); font-size: 22rpx; text-align: center; }
.empty-wrap { text-align: center; }
.empty-create { display: inline-flex; min-height: 74rpx; margin: -40rpx auto 0; padding: 0 28rpx; border-radius: 18rpx; color: var(--pa-surface); background: var(--pa-primary); font-size: 25rpx; line-height: 74rpx; }
</style>
