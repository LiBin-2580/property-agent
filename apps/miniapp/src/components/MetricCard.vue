<script setup lang="ts">
defineProps<{
  icon: string
  label: string
  value: string | number
  tone?: 'blue' | 'orange' | 'green'
}>()
</script>

<template>
  <view :class="['metric-card', tone ?? 'blue']">
    <text class="metric-icon">{{ icon }}</text>
    <text class="metric-value">{{ value }}</text>
    <text class="metric-label">{{ label }}</text>
  </view>
</template>

<style scoped>
.metric-card {
  display: flex;
  flex-direction: column;
  align-items: center;
  min-width: 0;
  padding: 28rpx 12rpx;
  border: 1rpx solid var(--pa-border);
  border-radius: var(--pa-radius-md);
  background: var(--pa-surface);
}

.metric-icon { font-size: 34rpx; }
.metric-value { margin-top: 8rpx; color: var(--pa-primary); font-size: 40rpx; font-weight: 600; }
.metric-label { margin-top: 4rpx; color: var(--pa-text-muted); font-size: 23rpx; text-align: center; }
.metric-card.orange .metric-value { color: var(--pa-warning); }
.metric-card.green .metric-value { color: var(--pa-success); }
</style>
