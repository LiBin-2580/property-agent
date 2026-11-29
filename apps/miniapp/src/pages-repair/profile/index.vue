<script setup lang="ts">
import { onShow } from '@dcloudio/uni-app'
import { computed } from 'vue'
import AppTabBar from '@/components/AppTabBar.vue'
import { useSession } from '@/stores/session'

const session = useSession()
const repairer = computed(() => session.repairer.value)
onShow(() => session.ensureRepairer())
</script>

<template>
  <view class="app-page with-tab-bar">
    <view class="page-heading"><text class="page-title">我的</text><text class="page-description">查看当前维修账号并安全退出。</text></view>
    <view class="surface-card profile-card">
      <view class="avatar">{{ repairer?.displayName?.slice(0, 1) ?? '维' }}</view>
      <text class="profile-name">{{ repairer?.displayName ?? '维修人员' }}</text>
      <text class="profile-account">{{ repairer?.username ?? '' }}</text>
      <text class="role-badge">ROLE-004 · 维修人员</text>
      <button class="logout-button" @click="session.logout">退出登录</button>
    </view>
    <AppTabBar identity="repair" current="profile" />
  </view>
</template>

<style scoped>
.profile-card { display: flex; flex-direction: column; align-items: center; margin-top: 28rpx; padding: 52rpx 36rpx; }
.avatar { display: flex; align-items: center; justify-content: center; width: 116rpx; height: 116rpx; border-radius: 38rpx; color: var(--pa-surface); background: linear-gradient(135deg, var(--pa-primary), var(--pa-accent)); font-size: 44rpx; font-weight: 600; }
.profile-name { margin-top: 22rpx; font-size: 34rpx; font-weight: 600; }
.profile-account { margin-top: 8rpx; color: var(--pa-text-muted); font-size: 25rpx; }
.role-badge { margin-top: 18rpx; padding: 9rpx 16rpx; border-radius: 999rpx; color: var(--pa-primary); background: var(--pa-primary-soft); font-size: 22rpx; }
.logout-button { width: 100%; min-height: 90rpx; margin-top: 40rpx; border-radius: 20rpx; color: var(--pa-danger); background: var(--pa-danger-soft); font-size: 28rpx; }
</style>
