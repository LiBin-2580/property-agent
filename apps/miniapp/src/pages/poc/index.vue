<script setup lang="ts">
import { computed, ref } from 'vue'

import {
  getInternalMe,
  getOwnerMe,
  loginOwner,
  loginRepairer,
  logoutInternal,
  logoutOwner,
} from '@/api/authApi'
import { MiniappHttpError } from '@/api/httpClient'

type Identity = 'owner' | 'repair'
type ViewStatus = 'idle' | 'loading' | 'success' | 'error'

const identity = ref<Identity>('owner')
const phone = ref('')
const username = ref('')
const password = ref('')
const status = ref<ViewStatus>('idle')
const result = ref('尚未验证')

const accountLabel = computed(() => identity.value === 'owner' ? '手机号' : '维修账号')
const accountValue = computed({
  get: () => identity.value === 'owner' ? phone.value : username.value,
  set: (value: string) => {
    if (identity.value === 'owner') phone.value = value
    else username.value = value
  },
})

function messageOf(error: unknown): string {
  if (error instanceof MiniappHttpError) return error.message
  if (error instanceof Error) return error.message
  return '请求失败，请检查 Java 服务和开发者工具网络设置'
}

async function run(action: () => Promise<string>): Promise<void> {
  status.value = 'loading'
  try {
    result.value = await action()
    status.value = 'success'
  } catch (error) {
    result.value = messageOf(error)
    status.value = 'error'
  }
}

async function login(): Promise<void> {
  await run(async () => {
    if (!accountValue.value.trim() || !password.value) throw new Error('请输入账号和密码')

    if (identity.value === 'owner') {
      const me = await loginOwner({ phone: phone.value.trim(), password: password.value })
      password.value = ''
      return `业主登录成功：${me.name}，绑定房屋 ${me.units?.length ?? 0} 套`
    }

    const me = await loginRepairer({ username: username.value.trim(), password: password.value })
    password.value = ''
    return `维修登录成功：${me.displayName}（${me.roles.join('、')}）`
  })
}

async function verifySession(): Promise<void> {
  await run(async () => {
    if (identity.value === 'owner') {
      const me = await getOwnerMe()
      return `Session 有效：${me.name}，${me.phone}`
    }
    const me = await getInternalMe()
    if (!me.roles.includes('ROLE-004')) throw new Error('当前会话不是维修人员')
    return `Session 有效：${me.displayName}，ROLE-004 已确认`
  })
}

async function logout(): Promise<void> {
  await run(async () => {
    if (identity.value === 'owner') await logoutOwner()
    else await logoutInternal()
    return '退出成功：本地 Cookie jar 已清空'
  })
}
</script>

<template>
  <view class="page-shell">
    <view class="hero-card">
      <text class="eyebrow">P012 · AUTH SPIKE</text>
      <text class="hero-title">万象智枢小程序</text>
      <text class="hero-description">先验证 Session + CSRF，再开始迁移业务页面</text>
    </view>

    <view class="identity-switch" role="tablist">
      <button :class="['identity-button', { active: identity === 'owner' }]" @click="identity = 'owner'">业主</button>
      <button :class="['identity-button', { active: identity === 'repair' }]" @click="identity = 'repair'">维修</button>
    </view>

    <view class="form-card">
      <text class="section-title">{{ identity === 'owner' ? '业主账号登录' : '维修账号登录' }}</text>
      <label class="field">
        <text class="field-label">{{ accountLabel }}</text>
        <input v-model="accountValue" class="field-input" :placeholder="`请输入${accountLabel}`" />
      </label>
      <label class="field">
        <text class="field-label">密码</text>
        <input v-model="password" class="field-input" password placeholder="请输入密码" />
      </label>

      <button class="primary-button" :loading="status === 'loading'" :disabled="status === 'loading'" @click="login">
        登录并接收 Cookie
      </button>
      <view class="secondary-actions">
        <button class="secondary-button" :disabled="status === 'loading'" @click="verifySession">验证会话</button>
        <button class="secondary-button danger" :disabled="status === 'loading'" @click="logout">验证 CSRF 退出</button>
      </view>
    </view>

    <view :class="['result-card', status]">
      <text class="result-title">验证结果</text>
      <text class="result-text">{{ result }}</text>
    </view>

    <view class="notice-card">
      <text class="notice-title">开发者工具设置</text>
      <text class="notice-line">1. Java API 运行于 http://127.0.0.1:8080</text>
      <text class="notice-line">2. 本地调试关闭“校验合法域名”</text>
      <text class="notice-line">3. 应用重启后必须重新登录，Session 不落盘</text>
    </view>
  </view>
</template>

<style scoped>
.page-shell {
  min-height: 100vh;
  padding: 32rpx 28rpx calc(48rpx + env(safe-area-inset-bottom));
}

.hero-card {
  display: flex;
  flex-direction: column;
  padding: 44rpx 36rpx;
  border-radius: 32rpx;
  color: var(--pa-surface);
  background: linear-gradient(135deg, var(--pa-text) 0%, var(--pa-brand) 100%);
  box-shadow: 0 20rpx 48rpx rgba(25, 49, 47, 0.18);
}

.eyebrow {
  font-size: 22rpx;
  font-weight: 600;
  letter-spacing: 2rpx;
  opacity: 0.78;
}

.hero-title {
  margin-top: 16rpx;
  font-size: 44rpx;
  font-weight: 600;
}

.hero-description {
  margin-top: 12rpx;
  font-size: 26rpx;
  line-height: 1.6;
  opacity: 0.88;
}

.identity-switch {
  display: grid;
  grid-template-columns: repeat(2, 1fr);
  gap: 12rpx;
  margin: 28rpx 0 20rpx;
  padding: 8rpx;
  border-radius: 24rpx;
  background: var(--pa-surface-soft);
}

.identity-button {
  min-height: 88rpx;
  margin: 0;
  border-radius: 18rpx;
  color: var(--pa-text-muted);
  font-size: 28rpx;
  background: transparent;
}

.identity-button.active {
  color: var(--pa-primary);
  font-weight: 600;
  background: var(--pa-surface);
  box-shadow: 0 8rpx 24rpx rgba(27, 42, 43, 0.08);
}

.form-card,
.result-card,
.notice-card {
  margin-top: 20rpx;
  padding: 32rpx;
  border: 1rpx solid var(--pa-border);
  border-radius: 28rpx;
  background: var(--pa-surface);
  box-shadow: 0 12rpx 32rpx rgba(27, 42, 43, 0.05);
}

.section-title,
.result-title,
.notice-title {
  display: block;
  font-size: 30rpx;
  font-weight: 600;
}

.field {
  display: block;
  margin-top: 28rpx;
}

.field-label {
  display: block;
  margin-bottom: 12rpx;
  color: var(--pa-text-muted);
  font-size: 24rpx;
}

.field-input {
  width: 100%;
  height: 92rpx;
  padding: 0 28rpx;
  border: 1rpx solid var(--pa-border-strong);
  border-radius: 20rpx;
  background: var(--pa-surface-soft);
  font-size: 28rpx;
}

.primary-button,
.secondary-button {
  display: flex;
  align-items: center;
  justify-content: center;
  min-height: 88rpx;
  margin: 28rpx 0 0;
  border-radius: 20rpx;
  font-size: 28rpx;
  font-weight: 650;
}

.primary-button {
  color: var(--pa-surface);
  background: var(--pa-primary);
}

.secondary-actions {
  display: grid;
  grid-template-columns: repeat(2, 1fr);
  gap: 16rpx;
}

.secondary-button {
  color: var(--pa-primary);
  background: var(--pa-primary-soft);
}

.secondary-button.danger {
  color: var(--pa-danger);
  background: var(--pa-danger-soft);
}

.result-card.success {
  border-color: var(--pa-success);
  background: var(--pa-success-soft);
}

.result-card.error {
  border-color: var(--pa-danger);
  background: var(--pa-danger-soft);
}

.result-text,
.notice-line {
  display: block;
  margin-top: 12rpx;
  color: var(--pa-text-muted);
  font-size: 25rpx;
  line-height: 1.6;
}
</style>
