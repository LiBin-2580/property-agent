<script setup lang="ts">
import { onShow } from '@dcloudio/uni-app'
import { computed, ref } from 'vue'
import type { RepairWorkOrderResponse } from '@property-agent/api-client'

import { getRepairWorkOrdersOverview } from '@/api/dashboardApi'
import AppTabBar from '@/components/AppTabBar.vue'
import MetricCard from '@/components/MetricCard.vue'
import PageState from '@/components/PageState.vue'
import { summarizeRepairWorkOrders } from '@/shared/dashboard'
import { repairWorkOrderStatusLabel } from '@/shared/repairDomain'
import { useSession } from '@/stores/session'

const session = useSession()
const items = ref<RepairWorkOrderResponse[]>([])
const loading = ref(true)
const error = ref('')

const repairer = computed(() => session.repairer.value)
const summary = computed(() => summarizeRepairWorkOrders(items.value))

async function load(): Promise<void> {
  loading.value = true
  error.value = ''
  try {
    if (!await session.ensureRepairer()) return
    const page = await getRepairWorkOrdersOverview()
    items.value = page.items ?? []
  } catch (loadError) {
    error.value = loadError instanceof Error ? loadError.message : '维修工单加载失败'
  } finally {
    loading.value = false
  }
}

function goOrders(): void {
  uni.reLaunch({ url: '/pages-repair/work-orders/index' })
}

function openOrder(id: string): void {
  uni.navigateTo({ url: `/pages-repair/work-orders/detail?id=${encodeURIComponent(id)}` })
}

onShow(load)
</script>

<template>
  <view class="app-page with-tab-bar">
    <view class="hero-panel">
      <text class="hero-eyebrow">REPAIR WORKBENCH</text>
      <text class="hero-title">您好，{{ repairer?.displayName ?? '维修人员' }}</text>
      <text class="hero-subtitle">查看本人任务，及时接单并更新维修进度。</text>
    </view>

    <PageState v-if="loading" type="loading" message="正在加载维修任务…" />
    <PageState v-else-if="error" type="error" :message="error" @retry="load" />
    <template v-else>
      <view class="metric-grid">
        <MetricCard icon="▣" label="全部工单" :value="summary.total" />
        <MetricCard icon="!" label="待接单" :value="summary.pendingAcceptance" tone="orange" />
        <MetricCard icon="⌁" label="处理中" :value="summary.inProgress" tone="green" />
      </view>

      <view class="section-header">
        <text class="section-title">最近任务</text>
        <text class="section-link" @click="goOrders">查看全部</text>
      </view>
      <PageState v-if="!items.length" type="empty" message="当前没有分配给你的维修工单" />
      <view v-else class="task-list">
        <button v-for="item in items.slice(0, 3)" :key="item.id" class="surface-card task-card" @click="openOrder(item.id)">
          <view class="task-row"><text class="task-no">{{ item.no ?? item.id }}</text><text :class="['status-badge', item.status.toLowerCase()]">{{ repairWorkOrderStatusLabel(item.status) }}</text></view>
          <text class="task-unit">{{ item.unitName ?? item.unitAddress ?? '房屋信息待补充' }}</text>
          <text class="task-desc">{{ item.description ?? item.category ?? '暂无问题描述' }}</text>
        </button>
      </view>
    </template>

    <AppTabBar identity="repair" current="home" />
  </view>
</template>

<style scoped>
.metric-grid { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 14rpx; margin-top: 24rpx; }
.task-list { display: grid; gap: 16rpx; }
.task-card { display: block; width: 100%; margin: 0; padding: 28rpx; text-align: left; }
.task-row { display: flex; align-items: center; justify-content: space-between; gap: 16rpx; }
.task-no { font-size: 28rpx; font-weight: 600; }
.status-badge { flex: none; padding: 7rpx 13rpx; border-radius: 999rpx; color: var(--pa-text-muted); background: var(--pa-surface-soft); font-size: 20rpx; font-weight: 500; }
.status-badge.pending_info,
.status-badge.pending_assignment,
.status-badge.pending_acceptance { color: var(--pa-warning); background: var(--pa-warning-soft); }
.status-badge.in_progress,
.status-badge.pending_inspection { color: var(--pa-success); background: var(--pa-success-soft); }
.status-badge.closed,
.status-badge.cancelled,
.status-badge.rejected { color: var(--pa-text-muted); background: var(--pa-surface-soft); }
.task-unit { display: block; margin-top: 14rpx; color: var(--pa-text-muted); font-size: 23rpx; }
.task-desc { display: block; margin-top: 10rpx; font-size: 26rpx; line-height: 1.55; }
</style>
