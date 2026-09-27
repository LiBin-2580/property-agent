<script setup lang="ts">
import AppTabBar from './AppTabBar.vue'
import type { MiniappIdentity } from '@/shared/navigation'

defineProps<{
  identity: MiniappIdentity
  current: string
  title: string
  description: string
}>()
</script>

<template>
  <view class="app-page with-tab-bar">
    <view class="page-heading">
      <text class="page-title">{{ title }}</text>
      <text class="page-description">{{ description }}</text>
    </view>
    <view class="surface-card coming-card">
      <text class="coming-icon">⌁</text>
      <text class="coming-title">功能迁移中</text>
      <text class="coming-text">基础导航已经可用，业务列表将在对应里程碑接入真实 API。</text>
    </view>
    <AppTabBar :identity="identity" :current="current" />
  </view>
</template>

<style scoped>
.coming-card { display: flex; flex-direction: column; align-items: center; margin-top: 24rpx; padding: 80rpx 32rpx; text-align: center; }
.coming-icon { color: var(--pa-primary); font-size: 72rpx; }
.coming-title { margin-top: 18rpx; font-size: 32rpx; font-weight: 750; }
.coming-text { margin-top: 12rpx; color: var(--pa-text-muted); font-size: 25rpx; line-height: 1.7; }
</style>
