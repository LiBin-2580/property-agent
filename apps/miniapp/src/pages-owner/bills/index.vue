<script setup lang="ts">
import { onPullDownRefresh, onReachBottom, onShow } from '@dcloudio/uni-app'
import { ref } from 'vue'
import type { BillStatus, OwnerBillResponse } from '@property-agent/api-client'

import { listOwnerBills } from '@/api/ownerApi'
import AppTabBar from '@/components/AppTabBar.vue'
import PageState from '@/components/PageState.vue'
import { billStatusLabel, feeTypeLabel } from '@/shared/ownerDomain'
import { useSession } from '@/stores/session'

const PAGE_SIZE = 20
const session = useSession()
const items = ref<OwnerBillResponse[]>([])
const selectedStatus = ref<BillStatus | ''>('')
const loading = ref(true)
const loadingMore = ref(false)
const error = ref('')
const total = ref(0)

const filters: Array<{ value: BillStatus | ''; label: string }> = [
  { value: '', label: '全部' },
  { value: 'CONFIRMED_UNPAID', label: '未缴' },
  { value: 'PARTIALLY_PAID', label: '部分缴费' },
  { value: 'PAID', label: '已缴清' },
]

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
    const page = await listOwnerBills(offset, PAGE_SIZE, selectedStatus.value || undefined)
    items.value = reset ? page.items : [...items.value, ...page.items]
    total.value = page.total
  } catch (loadError) {
    error.value = loadError instanceof Error ? loadError.message : '账单加载失败'
  } finally {
    loading.value = false
    loadingMore.value = false
    uni.stopPullDownRefresh()
  }
}

function selectStatus(value: BillStatus | ''): void {
  if (selectedStatus.value === value) return
  selectedStatus.value = value
  load(true)
}

function openDetail(id: string): void {
  uni.navigateTo({ url: `/pages-owner/bills/detail?id=${encodeURIComponent(id)}` })
}

onShow(() => load(true))
onPullDownRefresh(() => load(true))
onReachBottom(() => load(false))
</script>

<template>
  <view class="app-page with-tab-bar">
    <view class="page-heading"><text class="page-title">物业账单</text><text class="page-description">查看应缴、已缴和未缴金额，了解当前账单状态。</text></view>
    <scroll-view scroll-x class="filter-scroll">
      <view class="filter-row">
        <button v-for="filter in filters" :key="filter.value || 'all'" :class="['filter-chip', { active: selectedStatus === filter.value }]" @click="selectStatus(filter.value)">{{ filter.label }}</button>
      </view>
    </scroll-view>

    <PageState v-if="loading" type="loading" message="正在加载账单…" />
    <PageState v-else-if="error" type="error" :message="error" @retry="load(true)" />
    <PageState v-else-if="!items.length" type="empty" message="当前筛选条件下暂无账单" />
    <view v-else class="bill-list">
      <button v-for="bill in items" :key="bill.id" class="surface-card bill-card" @click="openDetail(bill.id)">
        <view class="bill-row"><text class="bill-type">{{ feeTypeLabel(bill.feeType) }}</text><text :class="['status-badge', bill.status.toLowerCase()]">{{ billStatusLabel(bill.status) }}</text></view>
        <text class="unpaid-amount">¥ {{ bill.unpaidAmount }}</text>
        <text class="bill-meta">账期 {{ bill.periodStart ?? '—' }} 至 {{ bill.periodEnd ?? '—' }}</text>
        <text class="bill-meta">应缴 ¥{{ bill.amount }} · 已缴 ¥{{ bill.paidAmount }} · 到期 {{ bill.dueDate }}</text>
      </button>
      <text v-if="loadingMore" class="list-footer">正在加载更多…</text>
      <text v-else-if="items.length >= total" class="list-footer">已显示全部 {{ total }} 张账单</text>
    </view>
    <AppTabBar identity="owner" current="bills" />
  </view>
</template>

<style scoped>
.filter-scroll { margin-top: 22rpx; white-space: nowrap; }
.filter-row { display: inline-flex; gap: 12rpx; padding: 2rpx; }
.filter-chip { min-height: 64rpx; margin: 0; padding: 0 24rpx; border-radius: 999rpx; color: var(--pa-text-muted); background: var(--pa-surface-soft); font-size: 24rpx; line-height: 64rpx; }
.filter-chip.active { color: var(--pa-surface); background: var(--pa-primary); }
.bill-list { display: grid; gap: 16rpx; margin-top: 24rpx; }
.bill-card { display: block; width: 100%; margin: 0; padding: 28rpx; text-align: left; }
.bill-row { display: flex; align-items: center; justify-content: space-between; gap: 16rpx; }
.bill-type { font-size: 29rpx; font-weight: 600; }
.status-badge { padding: 7rpx 14rpx; border-radius: 999rpx; color: var(--pa-text-muted); background: var(--pa-surface-soft); font-size: 21rpx; font-weight: 500; }
.status-badge.confirmed_unpaid,.status-badge.partially_paid { color: var(--pa-warning); background: var(--pa-warning-soft); }
.status-badge.paid { color: var(--pa-success); background: var(--pa-success-soft); }
.status-badge.cancelled { color: var(--pa-text-muted); background: var(--pa-surface-soft); }
.unpaid-amount { display: block; margin-top: 22rpx; color: var(--pa-warning); font-size: 42rpx; font-weight: 600; }
.bill-meta { display: block; margin-top: 10rpx; color: var(--pa-text-muted); font-size: 23rpx; line-height: 1.55; }
.list-footer { display: block; padding: 20rpx; color: var(--pa-text-muted); font-size: 22rpx; text-align: center; }
</style>
