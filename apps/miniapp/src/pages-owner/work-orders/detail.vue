<script setup lang="ts">
import { onLoad } from '@dcloudio/uni-app'
import { computed, ref } from 'vue'
import type { OwnerWorkOrderDetailResponse } from '@property-agent/api-client'

import {
  getOwnerWorkOrder,
  requestOwnerWorkOrderCancel,
  submitOwnerWorkOrderFeedback,
} from '@/api/ownerApi'
import PageState from '@/components/PageState.vue'
import {
  canRequestOwnerCancel,
  canSubmitOwnerFeedback,
  workOrderStatusLabel,
} from '@/shared/ownerDomain'
import { useSession } from '@/stores/session'

const session = useSession()
const id = ref('')
const detail = ref<OwnerWorkOrderDetailResponse | null>(null)
const loading = ref(true)
const error = ref('')
const cancelVisible = ref(false)
const cancelReason = ref('')
const feedbackVisible = ref(false)
const feedbackSatisfied = ref(true)
const feedbackComment = ref('')
const submitting = ref(false)

const canCancel = computed(() => detail.value ? canRequestOwnerCancel(detail.value.status, Boolean(detail.value.cancelRequested)) : false)
const canFeedback = computed(() => detail.value ? canSubmitOwnerFeedback(detail.value.status) : false)

async function load(): Promise<void> {
  loading.value = true
  error.value = ''
  if (!await session.ensureOwner()) return
  try {
    detail.value = await getOwnerWorkOrder(id.value)
  } catch (loadError) {
    error.value = loadError instanceof Error ? loadError.message : '报修详情加载失败'
  } finally {
    loading.value = false
  }
}

async function submitCancel(): Promise<void> {
  if (!detail.value?.version || !cancelReason.value.trim()) {
    uni.showToast({ title: '请填写取消原因', icon: 'none' })
    return
  }
  submitting.value = true
  try {
    await requestOwnerWorkOrderCancel(detail.value.id, detail.value.version, { reason: cancelReason.value.trim() })
    uni.showToast({ title: '取消申请已提交', icon: 'success' })
    cancelVisible.value = false
    await load()
  } catch (submitError) {
    uni.showToast({ title: submitError instanceof Error ? submitError.message : '提交失败', icon: 'none' })
  } finally {
    submitting.value = false
  }
}

async function submitFeedback(): Promise<void> {
  if (!detail.value?.version) return
  submitting.value = true
  try {
    await submitOwnerWorkOrderFeedback(detail.value.id, detail.value.version, {
      satisfied: feedbackSatisfied.value,
      comment: feedbackComment.value.trim() || undefined,
    })
    uni.showToast({ title: feedbackSatisfied.value ? '感谢您的反馈' : '已提交未解决反馈', icon: 'success' })
    feedbackVisible.value = false
    await load()
  } catch (submitError) {
    uni.showToast({ title: submitError instanceof Error ? submitError.message : '提交失败', icon: 'none' })
  } finally {
    submitting.value = false
  }
}

onLoad((query) => {
  id.value = typeof query?.id === 'string' ? decodeURIComponent(query.id) : ''
  if (!id.value) {
    error.value = '缺少工单 ID'
    loading.value = false
    return
  }
  load()
})
</script>

<template>
  <view class="app-page">
    <PageState v-if="loading" type="loading" message="正在加载报修详情…" />
    <PageState v-else-if="error" type="error" :message="error" @retry="load" />
    <template v-else-if="detail">
      <view class="surface-card summary-card">
        <view class="summary-row"><text class="order-no">{{ detail.no ?? detail.id }}</text><text :class="['status-badge', detail.status.toLowerCase()]">{{ workOrderStatusLabel(detail.status) }}</text></view>
        <text class="unit-name">{{ detail.unitName ?? '房屋信息待补充' }}</text>
        <text class="description">{{ detail.description ?? '暂无问题描述' }}</text>
        <text v-if="detail.repairerNote" class="repair-note">处理记录：{{ detail.repairerNote }}</text>
        <text v-if="detail.completionSummary" class="repair-note">完工说明：{{ detail.completionSummary }}</text>
        <text v-if="detail.cancelRequested" class="warning-note">取消申请等待物业确认</text>
        <text v-if="detail.reopenRequested" class="warning-note">未解决反馈等待物业确认重开</text>
      </view>

      <view class="action-row">
        <button v-if="canCancel" class="secondary-action" @click="cancelVisible = !cancelVisible">申请取消</button>
        <button v-if="canFeedback" class="primary-action" @click="feedbackVisible = !feedbackVisible">提交反馈</button>
      </view>

      <view v-if="cancelVisible" class="surface-card action-form">
        <text class="form-title">申请取消报修</text>
        <textarea v-model="cancelReason" class="textarea" maxlength="500" placeholder="请说明取消原因" />
        <button class="danger-submit" :loading="submitting" @click="submitCancel">提交取消申请</button>
      </view>

      <view v-if="feedbackVisible" class="surface-card action-form">
        <text class="form-title">维修反馈</text>
        <view class="feedback-options">
          <button :class="['feedback-option', { active: feedbackSatisfied }]" @click="feedbackSatisfied = true">满意</button>
          <button :class="['feedback-option', { active: !feedbackSatisfied }]" @click="feedbackSatisfied = false">仍未解决</button>
        </view>
        <textarea v-model="feedbackComment" class="textarea" maxlength="1000" placeholder="补充说明（选填）" />
        <button class="primary-submit" :loading="submitting" @click="submitFeedback">提交反馈</button>
      </view>

      <view class="section-header"><text class="section-title">处理时间线</text></view>
      <PageState v-if="!detail.timeline.length" type="empty" message="暂无处理记录" />
      <view v-else class="surface-card timeline-card">
        <view v-for="event in detail.timeline" :key="event.id" class="timeline-item">
          <view class="timeline-dot" />
          <view class="timeline-content">
            <view class="timeline-head"><text>{{ event.action }}</text><text>{{ new Date(event.at).toLocaleString() }}</text></view>
            <text v-if="event.actorName" class="timeline-actor">{{ event.actorName }}</text>
            <text v-if="event.comment" class="timeline-comment">{{ event.comment }}</text>
          </view>
        </view>
      </view>

      <view class="section-header"><text class="section-title">附件</text></view>
      <PageState v-if="!detail.attachments?.length" type="empty" message="暂无附件" />
      <view v-else class="surface-card attachment-list">
        <view v-for="file in detail.attachments" :key="file.fileId" class="attachment-row"><text>{{ file.fileName ?? '报修图片' }}</text><text>{{ file.mimeType ?? '' }}</text></view>
      </view>
    </template>
  </view>
</template>

<style scoped>
.summary-card { margin-top: 8rpx; padding: 30rpx; }
.summary-row { display: flex; align-items: center; justify-content: space-between; gap: 16rpx; }
.order-no { font-size: 29rpx; font-weight: 600; }
.status-badge { padding: 7rpx 14rpx; border-radius: 999rpx; color: var(--pa-text-muted); background: var(--pa-surface-soft); font-size: 21rpx; font-weight: 500; }
.status-badge.pending_info,
.status-badge.pending_assignment,
.status-badge.pending_acceptance { color: var(--pa-warning); background: var(--pa-warning-soft); }
.status-badge.in_progress,
.status-badge.pending_inspection { color: var(--pa-success); background: var(--pa-success-soft); }
.status-badge.closed,
.status-badge.cancelled,
.status-badge.rejected { color: var(--pa-text-muted); background: var(--pa-surface-soft); }
.unit-name { display: block; margin-top: 16rpx; color: var(--pa-text-muted); font-size: 23rpx; }
.description { display: block; margin-top: 12rpx; font-size: 28rpx; line-height: 1.6; }
.repair-note,.warning-note { display: block; margin-top: 16rpx; padding: 16rpx 18rpx; border-radius: 15rpx; color: var(--pa-text-muted); background: var(--pa-surface-soft); font-size: 23rpx; line-height: 1.55; }
.warning-note { color: var(--pa-warning); background: var(--pa-warning-soft); }
.action-row { display: flex; gap: 16rpx; margin-top: 20rpx; }
.action-row button { flex: 1; min-height: 76rpx; margin: 0; border-radius: 18rpx; font-size: 25rpx; }
.secondary-action { color: var(--pa-warning); background: var(--pa-warning-soft); }
.primary-action { color: var(--pa-surface); background: var(--pa-primary); }
.action-form { margin-top: 18rpx; padding: 28rpx; }
.form-title { display: block; font-size: 29rpx; font-weight: 600; }
.textarea { width: 100%; min-height: 180rpx; margin-top: 18rpx; padding: 20rpx; border: 1rpx solid var(--pa-border); border-radius: 16rpx; background: var(--pa-surface-soft); font-size: 25rpx; line-height: 1.55; }
.danger-submit,.primary-submit { min-height: 78rpx; margin-top: 18rpx; border-radius: 17rpx; color: var(--pa-surface); font-size: 25rpx; }
.danger-submit { background: var(--pa-danger); }
.primary-submit { background: var(--pa-primary); }
.feedback-options { display: grid; grid-template-columns: repeat(2, 1fr); gap: 12rpx; margin-top: 18rpx; }
.feedback-option { min-height: 68rpx; margin: 0; border-radius: 16rpx; color: var(--pa-text-muted); background: var(--pa-surface-soft); font-size: 24rpx; }
.feedback-option.active { color: var(--pa-surface); background: var(--pa-primary); }
.timeline-card { padding: 24rpx 26rpx; }
.timeline-item { position: relative; display: flex; gap: 20rpx; padding-bottom: 30rpx; }
.timeline-item:last-child { padding-bottom: 0; }
.timeline-item::before { position: absolute; top: 20rpx; bottom: -4rpx; left: 9rpx; width: 2rpx; background: var(--pa-border); content: ''; }
.timeline-item:last-child::before { display: none; }
.timeline-dot { z-index: 1; flex: none; width: 20rpx; height: 20rpx; margin-top: 5rpx; border: 5rpx solid var(--pa-brand-soft); border-radius: 50%; background: var(--pa-primary); }
.timeline-content { min-width: 0; flex: 1; }
.timeline-head { display: flex; justify-content: space-between; gap: 16rpx; font-size: 24rpx; font-weight: 600; }
.timeline-head text:last-child { flex: none; color: var(--pa-text-muted); font-size: 20rpx; font-weight: 400; }
.timeline-actor,.timeline-comment { display: block; margin-top: 8rpx; color: var(--pa-text-muted); font-size: 22rpx; line-height: 1.5; }
.attachment-list { padding: 8rpx 26rpx; }
.attachment-row { display: flex; justify-content: space-between; gap: 20rpx; padding: 22rpx 0; border-bottom: 1rpx solid var(--pa-border); font-size: 23rpx; }
.attachment-row:last-child { border-bottom: 0; }
.attachment-row text:last-child { color: var(--pa-text-muted); }
</style>
