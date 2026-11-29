<script setup lang="ts">
import { onLoad, onShow } from '@dcloudio/uni-app'
import { computed, ref } from 'vue'
import type { RepairWorkOrderResponse } from '@property-agent/api-client'

import {
  acceptRepairWorkOrder,
  addRepairProgress,
  completeRepairWorkOrder,
  getRepairWorkOrder,
  rejectRepairWorkOrder,
  uploadRepairWorkOrderImages,
} from '@/api/repairApi'
import PageState from '@/components/PageState.vue'
import {
  canAcceptRepairWorkOrder,
  canCompleteRepairWorkOrder,
  canRecordRepairProgress,
  canRejectRepairWorkOrder,
  isRepairStateConflict,
  remainingRepairImageSlots,
  repairWorkOrderStatusLabel,
} from '@/shared/repairDomain'
import { useSession } from '@/stores/session'

interface SelectedImage {
  path: string
  size: number
  fileIds?: string[]
}

type ActionMode = 'reject' | 'progress' | 'complete' | null

const session = useSession()
const id = ref('')
const detail = ref<RepairWorkOrderResponse | null>(null)
const loading = ref(true)
const error = ref('')
const submitting = ref(false)
const actionMode = ref<ActionMode>(null)
const actionText = ref('')
const images = ref<SelectedImage[]>([])
const choosingImages = ref(false)

const canAccept = computed(() => detail.value ? canAcceptRepairWorkOrder(detail.value.status) : false)
const canReject = computed(() => detail.value ? canRejectRepairWorkOrder(detail.value.status) : false)
const canProgress = computed(() => detail.value ? canRecordRepairProgress(detail.value.status) : false)
const canComplete = computed(() => detail.value ? canCompleteRepairWorkOrder(detail.value.status) : false)
const existingImageCount = computed(() => detail.value?.attachments?.length ?? 0)
const pendingImageCount = computed(() => images.value.filter(image => !image.fileIds).length)
const remainingImageSlots = computed(() => {
  const saved = new Set(detail.value?.attachments?.map(file => file.fileId) ?? [])
  images.value.forEach(image => image.fileIds?.forEach(fileId => saved.add(fileId)))
  return remainingRepairImageSlots(saved.size, images.value.filter(image => !image.fileIds).length)
})
const formTitle = computed(() => actionMode.value === 'reject'
  ? '拒绝工单'
  : actionMode.value === 'progress' ? '记录处理进度' : '提交完工')
const formPlaceholder = computed(() => actionMode.value === 'reject'
  ? '请说明无法接单的原因'
  : actionMode.value === 'progress' ? '请记录已完成的处理内容' : '请填写完工情况与结果')
const actionMaxlength = computed(() => actionMode.value === 'reject' ? 500 : 2000)

async function load(): Promise<boolean> {
  loading.value = true
  error.value = ''
  try {
    if (!await session.ensureRepairer()) return false
    detail.value = await getRepairWorkOrder(id.value)
    return true
  } catch (loadError) {
    error.value = loadError instanceof Error ? loadError.message : '维修工单详情加载失败'
    return false
  } finally {
    loading.value = false
  }
}

function openAction(mode: Exclude<ActionMode, null>): void {
  if (submitting.value) return
  actionMode.value = actionMode.value === mode ? null : mode
  actionText.value = ''
  images.value = []
}

function clearDraft(): void {
  actionMode.value = null
  actionText.value = ''
  images.value = []
}

function resetAction(): void {
  if (!submitting.value) clearDraft()
}

async function chooseImages(): Promise<void> {
  if (submitting.value || choosingImages.value) return
  const remaining = remainingImageSlots.value
  if (remaining <= 0) {
    uni.showToast({ title: '最多选择 9 张图片', icon: 'none' })
    return
  }
  choosingImages.value = true
  try {
    const result = await new Promise<UniApp.ChooseMediaSuccessCallbackResult>((resolve, reject) => {
      uni.chooseMedia({
        count: remaining,
        mediaType: ['image'],
        sourceType: ['album', 'camera'],
        success: resolve,
        fail: (chooseError) => reject(new Error(chooseError.errMsg || '选择图片失败')),
      })
    })
    const additions = result.tempFiles.map((file) => ({ path: file.tempFilePath, size: file.size }))
    if (additions.some((file) => file.size > 10 * 1024 * 1024)) {
      uni.showToast({ title: '单张图片不能超过 10 MiB', icon: 'none' })
      return
    }
    images.value.push(...additions)
  } catch (chooseError) {
    if (!(chooseError instanceof Error) || !chooseError.message.includes('cancel')) {
      uni.showToast({ title: chooseError instanceof Error ? chooseError.message : '选择图片失败', icon: 'none' })
    }
  } finally {
    choosingImages.value = false
  }
}

function removeImage(index: number): void {
  if (submitting.value) return
  images.value.splice(index, 1)
}

function confirmAccept(): Promise<boolean> {
  return new Promise((resolve) => {
    uni.showModal({
      title: '确认接单',
      content: '接单后工单将进入处理中，是否继续？',
      success: (result) => resolve(result.confirm),
      fail: () => resolve(false),
    })
  })
}

async function handleActionError(actionError: unknown, fallback: string): Promise<void> {
  if (isRepairStateConflict(actionError)) {
    clearDraft()
    const refreshed = await load()
    uni.showToast({ title: refreshed ? '工单状态已变化，已刷新' : '工单状态已变化，刷新失败，请重新加载', icon: 'none' })
    return
  }
  uni.showToast({ title: actionError instanceof Error ? actionError.message : fallback, icon: 'none' })
}

async function accept(): Promise<void> {
  if (submitting.value || !detail.value || !canAccept.value) return
  submitting.value = true
  try {
    if (!await confirmAccept()) return
    if (detail.value.version === undefined) throw new Error('缺少工单版本，请重新加载')
    await acceptRepairWorkOrder(detail.value.id, detail.value.version)
    uni.showToast({ title: '已接单', icon: 'success' })
    await load()
  } catch (actionError) {
    await handleActionError(actionError, '接单失败')
  } finally {
    submitting.value = false
  }
}

async function uploadActionImages(): Promise<string[] | null> {
  if (!detail.value || !images.value.length) return []
  const attachmentIds: string[] = []
  try {
    for (const image of images.value) {
      if (!image.fileIds) {
        const uploaded = await uploadRepairWorkOrderImages(detail.value.id, [image.path])
        image.fileIds = uploaded.map((file) => file.fileId)
      }
      attachmentIds.push(...image.fileIds)
    }
    return attachmentIds
  } catch (uploadError) {
    await load()
    uni.showToast({
      title: uploadError instanceof Error ? uploadError.message : '附件未全部上传，请刷新后重试',
      icon: 'none',
    })
    return null
  }
}

async function submitAction(): Promise<void> {
  if (submitting.value || choosingImages.value) return
  if (!detail.value || !actionMode.value || !actionText.value.trim()) {
    uni.showToast({ title: '请填写处理内容', icon: 'none' })
    return
  }
  const mode = actionMode.value
  if ((mode === 'reject' && !canReject.value) || (mode === 'progress' && !canProgress.value)
    || (mode === 'complete' && !canComplete.value)) {
    clearDraft()
    uni.showToast({ title: '当前状态不允许此操作，请重新加载', icon: 'none' })
    return
  }
  const text = actionText.value.trim()
  submitting.value = true
  try {
    if (mode !== 'progress' && detail.value.version === undefined) throw new Error('缺少工单版本，请重新加载')
    if (mode === 'reject') {
      await rejectRepairWorkOrder(detail.value.id, detail.value.version!, { reason: text })
      uni.showToast({ title: '已拒绝该工单', icon: 'success' })
      clearDraft()
      detail.value = null
      uni.navigateBack({ fail: () => uni.reLaunch({ url: '/pages-repair/work-orders/index' }) })
      return
    }

    const attachmentIds = await uploadActionImages()
    if (attachmentIds === null) return
    if (mode === 'progress') {
      await addRepairProgress(detail.value.id, { content: text, attachmentIds })
      uni.showToast({ title: '处理进度已保存', icon: 'success' })
    } else {
      await completeRepairWorkOrder(detail.value.id, detail.value.version!, {
        summary: text,
        attachmentIds,
      })
      uni.showToast({ title: '已提交完工', icon: 'success' })
    }
    clearDraft()
    await load()
  } catch (actionError) {
    await handleActionError(actionError, '操作失败')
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
  void load()
})
onShow(() => { if (id.value && detail.value && !submitting.value && !choosingImages.value) void load() })
</script>

<template>
  <view class="app-page">
    <PageState v-if="loading" type="loading" message="正在加载维修工单…" />
    <PageState v-else-if="error" type="error" :message="error" @retry="load" />
    <template v-else-if="detail">
      <view class="surface-card summary-card">
        <view class="summary-row"><text class="order-no">{{ detail.no ?? detail.id }}</text><text :class="['status-badge', detail.status.toLowerCase()]">{{ repairWorkOrderStatusLabel(detail.status) }}</text></view>
        <text class="unit-name">{{ detail.unitName ?? detail.unitAddress ?? '房屋信息待补充' }}</text>
        <text class="description">{{ detail.description ?? '暂无问题描述' }}</text>
        <view class="meta-grid">
          <view><text class="meta-label">类别</text><text>{{ detail.category ?? '维修' }}</text></view>
          <view><text class="meta-label">联系方式</text><text>{{ detail.contactPhone ?? '未提供' }}</text></view>
        </view>
        <text v-if="detail.expectedCompletionAt" class="expected">预计完成：{{ new Date(detail.expectedCompletionAt).toLocaleString() }}</text>
      </view>

      <view v-if="canAccept || canReject || canProgress || canComplete" class="action-grid">
        <button v-if="canAccept" class="primary-action" :loading="submitting" :disabled="submitting" @click="accept">确认接单</button>
        <button v-if="canReject" class="warning-action" :disabled="submitting" @click="openAction('reject')">拒绝工单</button>
        <button v-if="canProgress" class="secondary-action" :disabled="submitting" @click="openAction('progress')">记录进度</button>
        <button v-if="canComplete" class="success-action" :disabled="submitting" @click="openAction('complete')">提交完工</button>
      </view>

      <view v-if="actionMode" class="surface-card action-form">
        <view class="form-heading"><text class="form-title">{{ formTitle }}</text><text class="close-form" @click="resetAction">取消</text></view>
        <textarea v-model="actionText" class="textarea" :disabled="submitting" :maxlength="actionMaxlength" :placeholder="formPlaceholder" />
        <view v-if="actionMode !== 'reject'" class="image-section">
          <view class="image-heading"><text>处理图片（含已有最多 9 张）</text><text>已有 {{ existingImageCount }}，待上传 {{ pendingImageCount }}</text></view>
          <view class="image-grid">
            <view v-for="(image, index) in images" :key="image.path" class="image-item">
              <image :src="image.path" mode="aspectFill" />
              <text v-if="image.fileIds" class="uploaded-label">已上传</text>
              <text class="remove-image" @click="removeImage(index)">×</text>
            </view>
            <button v-if="remainingImageSlots > 0" class="image-picker" @click="chooseImages"><text>＋</text><text>添加图片</text></button>
          </view>
        </view>
        <button :class="['submit-action', { danger: actionMode === 'reject', success: actionMode === 'complete' }]" :loading="submitting" :disabled="submitting || choosingImages" @click="submitAction">确认提交</button>
      </view>

      <view class="section-header"><text class="section-title">处理时间线</text></view>
      <PageState v-if="!detail.timeline?.length" type="empty" message="暂无处理记录" />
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
        <view v-for="file in detail.attachments" :key="file.fileId" class="attachment-row"><text>{{ file.fileName ?? '处理图片' }}</text><text>{{ file.mimeType ?? '' }}</text></view>
      </view>
    </template>
  </view>
</template>

<style scoped>
.summary-card { margin-top: 8rpx; padding: 30rpx; }
.summary-row { display: flex; align-items: center; justify-content: space-between; gap: 16rpx; }
.order-no { min-width: 0; overflow: hidden; font-size: 29rpx; font-weight: 600; text-overflow: ellipsis; white-space: nowrap; }
.status-badge { flex: none; padding: 7rpx 14rpx; border-radius: 999rpx; color: var(--pa-text-muted); background: var(--pa-surface-soft); font-size: 21rpx; font-weight: 500; }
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
.meta-grid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 14rpx; margin-top: 22rpx; }
.meta-grid view { padding: 16rpx; border-radius: 15rpx; background: var(--pa-surface-soft); font-size: 23rpx; }
.meta-grid text { display: block; }
.meta-label { margin-bottom: 6rpx; color: var(--pa-text-muted); font-size: 20rpx; }
.expected { display: block; margin-top: 16rpx; color: var(--pa-warning); font-size: 22rpx; }
.action-grid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 14rpx; margin-top: 20rpx; }
.action-grid button { min-height: 76rpx; margin: 0; border-radius: 18rpx; font-size: 24rpx; }
.primary-action { color: var(--pa-surface); background: var(--pa-primary); }
.warning-action { color: var(--pa-warning); background: var(--pa-warning-soft); }
.secondary-action { color: var(--pa-primary); background: var(--pa-primary-soft); }
.success-action { color: var(--pa-surface); background: var(--pa-success); }
.action-form { margin-top: 18rpx; padding: 28rpx; }
.form-heading,.image-heading { display: flex; align-items: center; justify-content: space-between; gap: 16rpx; }
.form-title { font-size: 29rpx; font-weight: 600; }
.close-form { color: var(--pa-text-muted); font-size: 23rpx; }
.textarea { width: 100%; min-height: 190rpx; margin-top: 18rpx; padding: 20rpx; border: 1rpx solid var(--pa-border); border-radius: 16rpx; background: var(--pa-surface-soft); font-size: 25rpx; line-height: 1.55; }
.image-section { margin-top: 22rpx; }
.image-heading { color: var(--pa-text-muted); font-size: 22rpx; }
.image-grid { display: grid; grid-template-columns: repeat(3, 1fr); gap: 12rpx; margin-top: 14rpx; }
.image-item,.image-picker { position: relative; height: 168rpx; border-radius: 17rpx; overflow: hidden; }
.image-item image { width: 100%; height: 100%; }
.uploaded-label { position: absolute; bottom: 0; left: 0; right: 0; background: rgba(15,23,42,.7); color: var(--pa-surface); font-size: 20rpx; text-align: center; }
.remove-image { position: absolute; top: 8rpx; right: 8rpx; display: flex; align-items: center; justify-content: center; width: 42rpx; height: 42rpx; border-radius: 50%; color: var(--pa-surface); background: rgba(27, 42, 43, .72); font-size: 28rpx; }
.image-picker { display: flex; flex-direction: column; align-items: center; justify-content: center; margin: 0; border: 2rpx dashed var(--pa-border); color: var(--pa-text-muted); background: var(--pa-surface-soft); font-size: 21rpx; }
.image-picker text:first-child { color: var(--pa-primary); font-size: 40rpx; }
.submit-action { min-height: 82rpx; margin-top: 22rpx; border-radius: 18rpx; color: var(--pa-surface); background: var(--pa-primary); font-size: 27rpx; }
.submit-action.danger { background: var(--pa-danger); }
.submit-action.success { background: var(--pa-success); }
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
