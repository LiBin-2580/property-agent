<script setup lang="ts">
defineProps<{
  type: 'loading' | 'empty' | 'error'
  message: string
}>()

defineEmits<{
  retry: []
}>()
</script>

<template>
  <view :class="['page-state', type]">
    <text class="state-icon">{{ type === 'loading' ? '…' : type === 'error' ? '!' : '○' }}</text>
    <text class="state-message">{{ message }}</text>
    <button v-if="type === 'error'" class="retry-button" @click="$emit('retry')">重新加载</button>
  </view>
</template>

<style scoped>
.page-state {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  min-height: 320rpx;
  padding: 48rpx;
  color: var(--pa-text-muted);
}

.state-icon { font-size: 58rpx; font-weight: 600; }
.state-message { margin-top: 16rpx; font-size: 27rpx; text-align: center; }
.retry-button { min-width: 220rpx; margin-top: 24rpx; color: var(--pa-surface); background: var(--pa-primary); }
.page-state.error .state-icon { color: var(--pa-danger); }
</style>
