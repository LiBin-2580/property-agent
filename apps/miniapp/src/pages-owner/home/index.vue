<script setup lang="ts">
import { onShow } from '@dcloudio/uni-app'
import { computed, ref } from 'vue'
import type { OwnerDashboardSummary } from '@property-agent/api-client'

import { getOwnerDashboard } from '@/api/dashboardApi'
import AppTabBar from '@/components/AppTabBar.vue'
import MetricCard from '@/components/MetricCard.vue'
import PageState from '@/components/PageState.vue'
import { useSession } from '@/stores/session'

const session = useSession()
const summary = ref<OwnerDashboardSummary | null>(null)
const loading = ref(true)
const error = ref('')

const owner = computed(() => session.owner.value)

async function load(): Promise<void> {
  loading.value = true
  error.value = ''
  if (!await session.ensureOwner()) return
  try {
    summary.value = await getOwnerDashboard()
  } catch (loadError) {
    error.value = loadError instanceof Error ? loadError.message : '首页摘要加载失败'
  } finally {
    loading.value = false
  }
}

function go(path: string): void {
  uni.reLaunch({ url: path })
}

onShow(load)
</script>

<template>
  <view class="app-page with-tab-bar">
    <view class="hero-panel">
      <text class="hero-eyebrow">OWNER SERVICE</text>
      <text class="hero-title">您好，{{ owner?.name ?? '业主' }}</text>
      <text class="hero-subtitle">查看房屋、账单和报修进度，随时联系物业。</text>
      <view class="hero-actions">
        <button class="logout-button" @click="session.logout">退出登录</button>
      </view>
    </view>

    <PageState v-if="loading" type="loading" message="正在加载首页数据…" />
    <PageState v-else-if="error" type="error" :message="error" @retry="load" />
    <template v-else>
      <view class="section-header"><text class="section-title">我的房屋</text></view>
      <view v-if="owner?.units.length" class="surface-card unit-card">
        <view v-for="unit in owner.units" :key="unit.unitId" class="unit-row">
          <view>
            <text class="unit-name">{{ unit.unitName }}</text>
            <text class="unit-caption">已绑定房屋</text>
          </view>
          <text v-if="unit.isPrimaryPayer" class="payer-badge">主要缴费责任人</text>
        </view>
      </view>
      <PageState v-else type="empty" message="当前账号尚未绑定房屋" />

      <view class="metric-grid">
        <MetricCard icon="¥" label="待缴账单" :value="summary?.outstandingBillCount ?? 0" tone="orange" />
        <MetricCard icon="⌕" label="进行中报修" :value="summary?.activeWorkOrderCount ?? 0" />
        <MetricCard icon="◌" label="未读消息" :value="summary?.unreadMessageCount ?? 0" tone="green" />
      </view>

      <view class="section-header"><text class="section-title">常用服务</text></view>
      <view class="service-grid">
        <button class="surface-card service-card" @click="go('/pages-owner/work-orders/index')"><text class="service-icon">⌕</text><text class="service-title">报修服务</text><text class="service-desc">提交报修并查看处理进度</text></button>
        <button class="surface-card service-card" @click="go('/pages-owner/bills/index')"><text class="service-icon">¥</text><text class="service-title">物业账单</text><text class="service-desc">查看账期、金额与缴费状态</text></button>
        <button class="surface-card service-card wide" @click="go('/pages-owner/conversations/index')"><text class="service-icon">◌</text><text class="service-title">物业服务</text><text class="service-desc">咨询物业问题并查看 Agent 回复</text></button>
      </view>
    </template>

    <AppTabBar identity="owner" current="home" />
  </view>
</template>

<style scoped>
.hero-actions { display: flex; justify-content: flex-end; margin-top: 18rpx; }
.logout-button { min-height: 58rpx; margin: 0; padding: 0 24rpx; border: 1rpx solid rgba(252, 250, 243, .42); border-radius: 999rpx; color: var(--pa-surface); background: rgba(252, 250, 243, .14); font-size: 23rpx; line-height: 58rpx; }
.unit-card { padding: 6rpx 28rpx; }
.unit-row { display: flex; align-items: center; justify-content: space-between; padding: 26rpx 0; border-bottom: 1rpx solid var(--pa-border); }
.unit-row:last-child { border-bottom: 0; }
.unit-name { display: block; font-size: 31rpx; font-weight: 600; }
.unit-caption { display: block; margin-top: 6rpx; color: var(--pa-text-muted); font-size: 22rpx; }
.payer-badge { padding: 8rpx 14rpx; border-radius: 999rpx; color: var(--pa-primary); background: var(--pa-primary-soft); font-size: 21rpx; }
.metric-grid { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 14rpx; margin-top: 24rpx; }
.service-grid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 16rpx; }
.service-card { display: flex; flex-direction: column; align-items: flex-start; min-height: 230rpx; margin: 0; padding: 28rpx; text-align: left; }
.service-card.wide { grid-column: 1 / -1; min-height: 190rpx; }
.service-icon { color: var(--pa-primary); font-size: 42rpx; }
.service-title { margin-top: 18rpx; font-size: 30rpx; font-weight: 600; }
.service-desc { margin-top: 8rpx; color: var(--pa-text-muted); font-size: 23rpx; line-height: 1.55; }
</style>
