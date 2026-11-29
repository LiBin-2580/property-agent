<script setup lang="ts">
import { computed, ref } from 'vue'

import { MiniappHttpError } from '@/api/httpClient'
import { useSession } from '@/stores/session'
import type { MiniappIdentity } from '@/shared/navigation'
import { getHomeRoute } from '@/shared/navigation'

type ViewStatus = 'idle' | 'loading' | 'error'

const session = useSession()
const identity = ref<MiniappIdentity>('owner')
const account = ref('')
const password = ref('')
const status = ref<ViewStatus>('idle')
const errorText = ref('')

const accountLabel = computed(() => identity.value === 'owner' ? '手机号' : '维修账号')
const title = computed(() => identity.value === 'owner' ? '业主账号登录' : '维修账号登录')

function messageOf(error: unknown): string {
  if (error instanceof MiniappHttpError) return error.message
  if (error instanceof Error) return error.message
  return '登录失败，请稍后重试'
}

async function submit(): Promise<void> {
  if (!account.value.trim() || !password.value) {
    status.value = 'error'
    errorText.value = '请输入账号和密码'
    return
  }

  status.value = 'loading'
  errorText.value = ''
  try {
    if (identity.value === 'owner') await session.loginAsOwner(account.value.trim(), password.value)
    else await session.loginAsRepairer(account.value.trim(), password.value)
    password.value = ''
    uni.reLaunch({ url: getHomeRoute(identity.value) })
  } catch (error) {
    status.value = 'error'
    errorText.value = messageOf(error)
  } finally {
    if (status.value === 'loading') status.value = 'idle'
  }
}

function switchIdentity(value: MiniappIdentity): void {
  identity.value = value
  account.value = ''
  password.value = ''
  status.value = 'idle'
  errorText.value = ''
}
</script>

<template>
  <view class="login-page">
    <view class="brand-panel">
      <text class="brand-mark">枢</text>
      <text class="brand-title">万象智枢</text>
      <text class="brand-subtitle">业主服务与维修协作，一处完成</text>
    </view>

    <view class="identity-switch">
      <button :class="['identity-button', { active: identity === 'owner' }]" @click="switchIdentity('owner')">业主</button>
      <button :class="['identity-button', { active: identity === 'repair' }]" @click="switchIdentity('repair')">维修</button>
    </view>

    <view class="surface-card login-card">
      <text class="login-title">{{ title }}</text>
      <text class="login-hint">使用物业提供的演示账号登录</text>

      <label class="field">
        <text class="field-label">{{ accountLabel }}</text>
        <input v-model="account" class="field-input" :placeholder="`请输入${accountLabel}`" />
      </label>
      <label class="field">
        <text class="field-label">密码</text>
        <input v-model="password" class="field-input" password placeholder="请输入密码" />
      </label>

      <view v-if="status === 'error'" class="error-banner">{{ errorText }}</view>
      <button class="login-button" :loading="status === 'loading'" :disabled="status === 'loading'" @click="submit">登录</button>
    </view>

    <text class="environment-note">本地演示环境 · 不含微信授权登录与在线支付</text>
  </view>
</template>

<style scoped>
.login-page { min-height: 100vh; padding: 64rpx 34rpx calc(48rpx + env(safe-area-inset-bottom)); }
.brand-panel { display: flex; flex-direction: column; align-items: center; padding: 34rpx 20rpx 42rpx; }
.brand-mark { display: flex; align-items: center; justify-content: center; width: 104rpx; height: 104rpx; border-radius: 30rpx; color: var(--pa-surface); background: linear-gradient(135deg, var(--pa-primary), var(--pa-accent)); box-shadow: 0 16rpx 38rpx rgba(180, 83, 51, .22); font-size: 38rpx; font-weight: 600; }
.brand-title { margin-top: 20rpx; font-size: 44rpx; font-weight: 600; }
.brand-subtitle { margin-top: 8rpx; color: var(--pa-text-muted); font-size: 25rpx; }
.identity-switch { display: grid; grid-template-columns: repeat(2, 1fr); gap: 10rpx; padding: 8rpx; border-radius: 24rpx; background: var(--pa-surface-soft); }
.identity-button { min-height: 82rpx; margin: 0; border-radius: 18rpx; color: var(--pa-text-muted); background: transparent; font-size: 28rpx; }
.identity-button.active { color: var(--pa-primary); background: var(--pa-surface); box-shadow: 0 6rpx 22rpx rgba(27, 42, 43, .08); font-weight: 600; }
.login-card { margin-top: 22rpx; padding: 36rpx 32rpx; }
.login-title { display: block; font-size: 34rpx; font-weight: 600; }
.login-hint { display: block; margin-top: 8rpx; color: var(--pa-text-muted); font-size: 24rpx; }
.field { display: block; margin-top: 28rpx; }
.field-label { display: block; margin-bottom: 12rpx; color: var(--pa-text-muted); font-size: 24rpx; }
.field-input { width: 100%; height: 92rpx; padding: 0 26rpx; border: 1rpx solid var(--pa-border); border-radius: 20rpx; background: var(--pa-surface-soft); font-size: 28rpx; }
.error-banner { margin-top: 22rpx; padding: 18rpx 22rpx; border-radius: 16rpx; color: var(--pa-danger); background: var(--pa-danger-soft); font-size: 24rpx; }
.login-button { min-height: 92rpx; margin-top: 30rpx; border-radius: 20rpx; color: var(--pa-surface); background: var(--pa-primary); font-size: 29rpx; font-weight: 600; }
.environment-note { display: block; margin-top: 28rpx; color: var(--pa-text-muted); font-size: 22rpx; text-align: center; }
</style>
