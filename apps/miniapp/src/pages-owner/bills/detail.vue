<script setup lang="ts">
import { onLoad } from '@dcloudio/uni-app'
import { ref } from 'vue'
import type { OwnerBillDetailResponse } from '@property-agent/api-client'

import { getOwnerBill } from '@/api/ownerApi'
import PageState from '@/components/PageState.vue'
import { billStatusLabel, feeTypeLabel } from '@/shared/ownerDomain'
import { useSession } from '@/stores/session'

const session = useSession()
const id = ref('')
const detail = ref<OwnerBillDetailResponse | null>(null)
const loading = ref(true)
const error = ref('')

async function load(): Promise<void> {
  loading.value = true
  error.value = ''
  if (!await session.ensureOwner()) return
  try {
    detail.value = await getOwnerBill(id.value)
  } catch (loadError) {
    error.value = loadError instanceof Error ? loadError.message : '账单详情加载失败'
  } finally {
    loading.value = false
  }
}

onLoad((query) => {
  id.value = typeof query?.id === 'string' ? decodeURIComponent(query.id) : ''
  if (!id.value) {
    error.value = '缺少账单 ID'
    loading.value = false
    return
  }
  load()
})
</script>

<template>
  <view class="app-page">
    <PageState v-if="loading" type="loading" message="正在加载账单详情…" />
    <PageState v-else-if="error" type="error" :message="error" @retry="load" />
    <template v-else-if="detail">
      <view class="hero-panel bill-hero">
        <text class="hero-eyebrow">{{ feeTypeLabel(detail.feeType) }}</text>
        <text class="hero-title">¥ {{ detail.unpaidAmount }}</text>
        <text class="hero-subtitle">当前未缴金额 · {{ billStatusLabel(detail.status) }}</text>
      </view>
      <view class="surface-card detail-card">
        <view class="detail-row"><text>账期</text><text>{{ detail.periodStart ?? '—' }} 至 {{ detail.periodEnd ?? '—' }}</text></view>
        <view class="detail-row"><text>到期日</text><text>{{ detail.dueDate }}</text></view>
        <view class="detail-row"><text>应缴金额</text><text>¥ {{ detail.amount }}</text></view>
        <view class="detail-row"><text>已缴金额</text><text>¥ {{ detail.paidAmount }}</text></view>
        <view class="detail-row"><text>计算依据</text><text class="detail-value">{{ detail.basis ?? '—' }}</text></view>
        <view v-if="detail.paymentMethod" class="detail-row"><text>付款方式</text><text>{{ detail.paymentMethod }}</text></view>
        <view v-if="detail.voucherReference" class="detail-row"><text>缴费凭据</text><text class="detail-value">{{ detail.voucherReference }}</text></view>
      </view>
      <view v-if="detail.adjustmentNotes?.length" class="surface-card notes-card">
        <text class="notes-title">更正备注</text>
        <text v-for="(note, index) in detail.adjustmentNotes" :key="index" class="note">{{ note }}</text>
      </view>
    </template>
  </view>
</template>

<style scoped>
.bill-hero { margin-top: 8rpx; }
.detail-card { margin-top: 24rpx; padding: 8rpx 28rpx; }
.detail-row { display: flex; justify-content: space-between; gap: 28rpx; padding: 25rpx 0; border-bottom: 1rpx solid var(--pa-border); color: var(--pa-text-muted); font-size: 25rpx; }
.detail-row:last-child { border-bottom: 0; }
.detail-row text:last-child { color: var(--pa-text); text-align: right; }
.detail-value { max-width: 65%; line-height: 1.55; }
.notes-card { margin-top: 20rpx; padding: 28rpx; }
.notes-title { display: block; font-size: 29rpx; font-weight: 750; }
.note { display: block; margin-top: 14rpx; color: var(--pa-text-muted); font-size: 24rpx; line-height: 1.55; }
</style>
