<script setup lang="ts">
import { onShow } from '@dcloudio/uni-app'
import { computed, ref } from 'vue'

import {
  completeOwnerWorkOrderAttachments,
  createOwnerWorkOrder,
  uploadOwnerWorkOrderImages,
} from '@/api/ownerApi'
import {
  createIdempotencyKey,
  validateOwnerWorkOrderDraft,
} from '@/shared/ownerDomain'
import { useSession } from '@/stores/session'

interface SelectedImage {
  path: string
  size: number
}

const session = useSession()
const unitIndex = ref(0)
const category = ref('')
const description = ref('')
const contactPhone = ref('')
const images = ref<SelectedImage[]>([])
const submitting = ref(false)
const submissionKey = ref(createIdempotencyKey('owner-work-order'))

const units = computed(() => session.owner.value?.units ?? [])
const selectedUnit = computed(() => units.value[unitIndex.value])

async function initialize(): Promise<void> {
  if (!await session.ensureOwner()) return
  if (!contactPhone.value) contactPhone.value = session.owner.value?.phone ?? ''
}

function onUnitChange(event: { detail: { value: string } }): void {
  unitIndex.value = Number(event.detail.value)
}

async function chooseImages(): Promise<void> {
  const remaining = 9 - images.value.length
  if (remaining <= 0) {
    uni.showToast({ title: '最多选择 9 张图片', icon: 'none' })
    return
  }
  const result = await new Promise<UniApp.ChooseMediaSuccessCallbackResult>((resolve, reject) => {
    uni.chooseMedia({
      count: remaining,
      mediaType: ['image'],
      sourceType: ['album', 'camera'],
      success: resolve,
      fail: (error) => reject(new Error(error.errMsg || '选择图片失败')),
    })
  })
  const additions = result.tempFiles.map((file) => ({ path: file.tempFilePath, size: file.size }))
  if (additions.some((file) => file.size > 10 * 1024 * 1024)) {
    uni.showToast({ title: '单张图片不能超过 10 MiB', icon: 'none' })
    return
  }
  images.value.push(...additions)
}

function removeImage(index: number): void {
  images.value.splice(index, 1)
}

async function submit(): Promise<void> {
  if (submitting.value) return
  const selectedImages = [...images.value]
  const body = {
    unitId: selectedUnit.value?.unitId ?? '',
    category: category.value.trim() || undefined,
    description: description.value.trim(),
    contactPhone: contactPhone.value.trim(),
    attachmentsPending: selectedImages.length ? true : undefined,
  }
  const validation = validateOwnerWorkOrderDraft(body)
  if (validation) {
    uni.showToast({ title: validation, icon: 'none' })
    return
  }

  submitting.value = true
  try {
    const created = await createOwnerWorkOrder(body, submissionKey.value)
    let attachmentFailed = false
    let completionFailed = false
    if (selectedImages.length) {
      const attachmentIds: string[] = []
      for (const image of selectedImages) {
        try {
          const files = await uploadOwnerWorkOrderImages(created.id, [image.path])
          if (files.length) attachmentIds.push(...files.map((file) => file.fileId))
          else attachmentFailed = true
        } catch {
          attachmentFailed = true
        }
      }
      try {
        await completeOwnerWorkOrderAttachments(created.id, { attachmentIds })
      } catch {
        completionFailed = true
      }
    }
    if (attachmentFailed || completionFailed) {
      const issues = [
        attachmentFailed ? '部分图片未上传成功，可在详情页查看已保存的附件。' : '',
        completionFailed ? '附件状态未确认，系统稍后会处理工单。' : '',
      ]
      await uni.showModal({ title: '报修已创建', content: issues.join(''), showCancel: false })
    } else {
      uni.showToast({ title: '报修已提交', icon: 'success' })
    }
    submissionKey.value = createIdempotencyKey('owner-work-order')
    setTimeout(() => uni.redirectTo({ url: `/pages-owner/work-orders/detail?id=${encodeURIComponent(created.id)}` }), 500)
  } catch (error) {
    uni.showToast({ title: error instanceof Error ? error.message : '提交失败', icon: 'none' })
  } finally {
    submitting.value = false
  }
}

onShow(initialize)
</script>

<template>
  <view class="app-page">
    <view class="surface-card form-card">
      <label class="field">
        <text class="field-label">房屋 *</text>
        <picker mode="selector" :range="units" range-key="unitName" :value="unitIndex" @change="onUnitChange">
          <view class="picker-input">{{ selectedUnit?.unitName ?? '请选择本人绑定房屋' }}<text>›</text></view>
        </picker>
      </label>
      <label class="field"><text class="field-label">分类</text><input v-model="category" class="text-input" maxlength="64" placeholder="如：水管维修、门锁、电路" /></label>
      <label class="field"><text class="field-label">问题描述 *</text><textarea v-model="description" class="textarea" maxlength="2000" placeholder="请描述故障位置、现象和影响" /></label>
      <label class="field"><text class="field-label">联系电话 *</text><input v-model="contactPhone" class="text-input" type="number" maxlength="11" /></label>

      <view class="field">
        <view class="image-heading"><text class="field-label">现场图片（最多 9 张）</text><text class="image-count">{{ images.length }}/9</text></view>
        <view class="image-grid">
          <view v-for="(image, index) in images" :key="image.path" class="image-item">
            <image :src="image.path" mode="aspectFill" />
            <text class="remove-image" @click="removeImage(index)">×</text>
          </view>
          <button v-if="images.length < 9" class="image-picker" @click="chooseImages"><text>＋</text><text>添加图片</text></button>
        </view>
      </view>

      <button class="submit-button" :loading="submitting" :disabled="submitting" @click="submit">提交报修</button>
    </view>
  </view>
</template>

<style scoped>
.form-card { padding: 32rpx; }
.field { display: block; margin-bottom: 28rpx; }
.field-label { display: block; margin-bottom: 12rpx; color: var(--pa-text-muted); font-size: 24rpx; }
.text-input,.picker-input,.textarea { width: 100%; border: 1rpx solid var(--pa-border); border-radius: 18rpx; background: var(--pa-surface-soft); font-size: 27rpx; }
.text-input,.picker-input { height: 88rpx; padding: 0 24rpx; line-height: 88rpx; }
.picker-input { display: flex; justify-content: space-between; color: var(--pa-text); }
.textarea { min-height: 240rpx; padding: 22rpx 24rpx; line-height: 1.6; }
.image-heading { display: flex; justify-content: space-between; }
.image-count { color: var(--pa-text-muted); font-size: 22rpx; }
.image-grid { display: grid; grid-template-columns: repeat(3, 1fr); gap: 14rpx; }
.image-item,.image-picker { position: relative; height: 180rpx; border-radius: 18rpx; overflow: hidden; }
.image-item image { width: 100%; height: 100%; }
.remove-image { position: absolute; top: 8rpx; right: 8rpx; display: flex; align-items: center; justify-content: center; width: 40rpx; height: 40rpx; border-radius: 50%; color: var(--pa-surface); background: rgba(27, 42, 43, .72); font-size: 30rpx; }
.image-picker { display: flex; flex-direction: column; align-items: center; justify-content: center; margin: 0; border: 2rpx dashed var(--pa-border-strong); color: var(--pa-text-muted); background: var(--pa-surface-soft); font-size: 23rpx; }
.image-picker text:first-child { color: var(--pa-primary); font-size: 42rpx; }
.submit-button { min-height: 92rpx; margin-top: 10rpx; border-radius: 20rpx; color: var(--pa-surface); background: var(--pa-primary); font-size: 29rpx; font-weight: 600; }
</style>
