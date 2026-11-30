<script setup lang="ts">
import { onPullDownRefresh, onReachBottom, onShow } from '@dcloudio/uni-app'
import { ref } from 'vue'
import type { RepairWorkOrderResponse, WorkOrderStatus } from '@property-agent/api-client'

import { listRepairWorkOrders } from '@/api/repairApi'
import AppTabBar from '@/components/AppTabBar.vue'
import PageState from '@/components/PageState.vue'
import { repairWorkOrderStatusLabel } from '@/shared/repairDomain'
import { useSession } from '@/stores/session'

const PAGE_SIZE = 20
const session = useSession()
const items = ref<RepairWorkOrderResponse[]>([])
const total = ref(0)
const loading = ref(true)
const loadingMore = ref(false)
const error = ref('')
const activeStatus = ref<WorkOrderStatus | undefined>()
let requestVersion = 0

const filters: Array<{ label: string; status?: WorkOrderStatus }> = [
  { label: '全部' },
  { label: '待接单', status: 'PENDING_ACCEPTANCE' },
  { label: '处理中', status: 'IN_PROGRESS' },
  { label: '待验收', status: 'PENDING_INSPECTION' },
]

async function load(reset = true): Promise<void> {
  if (reset) {
    loading.value = true
    error.value = ''
  } else {
    if (loading.value || loadingMore.value || items.value.length >= total.value) return
    loadingMore.value = true
  }
  const version = ++requestVersion
  const status = activeStatus.value
  const offset = reset ? 0 : items.value.length
  try {
    if (!await session.ensureRepairer()) return
    const page = await listRepairWorkOrders(offset, PAGE_SIZE, status)
    if (version !== requestVersion) return
    items.value = reset ? page.items : [...items.value, ...page.items]
    total.value = page.total
  } catch (loadError) {
    if (version !== requestVersion) return
    error.value = loadError instanceof Error ? loadError.message : '维修工单加载失败'
  } finally {
    if (version === requestVersion) {
      loading.value = false
      loadingMore.value = false
      uni.stopPullDownRefresh()
    }
  }
}

function selectStatus(status?: WorkOrderStatus): void {
  if (activeStatus.value === status) return
  activeStatus.value = status
  void load(true)
}

function openDetail(id: string): void {
  uni.navigateTo({ url: `/pages-repair/work-orders/detail?id=${encodeURIComponent(id)}` })
}

onShow(() => load(true))
onPullDownRefresh(() => load(true))
onReachBottom(() => load(false))
</script>

<template>
  <view class="app-page with-tab-bar">
    <view class="page-heading"><text class="page-title">我的维修工单</text><text class="page-description">仅显示分配给当前账号的任务。</text></view>
    <scroll-view scroll-x class="filter-scroll" :show-scrollbar="false">
      <view class="filter-row">
        <button
          v-for="filter in filters"
          :key="filter.label"
          :class="['filter-chip', { active: activeStatus === filter.status }]"
          @click="selectStatus(filter.status)"
        >{{ filter.label }}</button>
      </view>
    </scroll-view>

    <PageState v-if="loading" type="loading" message="正在加载维修工单…" />
    <PageState v-else-if="error" type="error" :message="error" @retry="load(true)" />
    <PageState v-else-if="!items.length" type="empty" message="当前筛选下没有分配给你的工单" />
    <view v-else class="order-list">
      <button v-for="item in items" :key="item.id" class="surface-card order-card" @click="openDetail(item.id)">
        <view class="order-row"><text class="order-no">{{ item.no ?? item.id }}</text><text :class="['status-badge', item.status.toLowerCase()]">{{ repairWorkOrderStatusLabel(item.status) }}</text></view>
        <text class="order-unit">{{ item.unitName ?? item.unitAddress ?? '房屋信息待补充' }}</text>
        <text class="order-desc">{{ item.description ?? item.category ?? '暂无问题描述' }}</text>
        <view class="order-footer"><text>{{ item.category ?? '维修' }}</text><text>{{ new Date(item.createdAt).toLocaleString() }}</text></view>
      </button>
      <text v-if="loadingMore" class="list-footer">正在加载更多…</text>
      <text v-else-if="items.length >= total" class="list-footer">已显示全部 {{ total }} 条工单</text>
    </view>

    <AppTabBar identity="repair" current="work-orders" />
  </view>
</template>

<style scoped>
.filter-scroll { margin: 24rpx -24rpx 0; white-space: nowrap; }
.filter-row { display: inline-flex; gap: 12rpx; padding: 0 24rpx 8rpx; }
.filter-chip { min-height: 62rpx; margin: 0; padding: 0 23rpx; border-radius: 999rpx; color: var(--pa-text-muted); background: var(--pa-surface-soft); font-size: 23rpx; line-height: 62rpx; }
.filter-chip.active { color: var(--pa-surface); background: var(--pa-primary); }
.order-list { display: grid; gap: 16rpx; margin-top: 20rpx; }
.order-card { display: block; width: 100%; margin: 0; padding: 28rpx; text-align: left; }
.order-row { display: flex; align-items: center; justify-content: space-between; gap: 16rpx; }
.order-no { min-width: 0; overflow: hidden; font-size: 28rpx; font-weight: 600; text-overflow: ellipsis; white-space: nowrap; }
.status-badge { flex: none; padding: 7rpx 14rpx; border-radius: 999rpx; color: var(--pa-text-muted); background: var(--pa-surface-soft); font-size: 21rpx; font-weight: 500; }
.status-badge.pending_info,
.status-badge.pending_assignment,
.status-badge.pending_acceptance { color: var(--pa-warning); background: var(--pa-warning-soft); }
.status-badge.in_progress,
.status-badge.pending_inspection { color: var(--pa-success); background: var(--pa-success-soft); }
.status-badge.closed,
.status-badge.cancelled,
.status-badge.rejected { color: var(--pa-text-muted); background: var(--pa-surface-soft); }
.order-unit { display: block; margin-top: 15rpx; color: var(--pa-text-muted); font-size: 23rpx; }
.order-desc { display: -webkit-box; margin-top: 12rpx; overflow: hidden; font-size: 27rpx; line-height: 1.55; -webkit-box-orient: vertical; -webkit-line-clamp: 2; }
.order-footer { display: flex; justify-content: space-between; gap: 16rpx; margin-top: 14rpx; color: var(--pa-text-muted); font-size: 21rpx; }
.list-footer { display: block; padding: 20rpx; color: var(--pa-text-muted); font-size: 22rpx; text-align: center; }
</style>
