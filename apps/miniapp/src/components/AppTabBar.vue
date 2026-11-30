<script setup lang="ts">
import { computed } from 'vue'

import { getNavigationItems, type MiniappIdentity } from '@/shared/navigation'

const props = defineProps<{
  identity: MiniappIdentity
  current: string
}>()

const items = computed(() => getNavigationItems(props.identity))
const gridStyle = computed(() => ({ gridTemplateColumns: `repeat(${items.value.length}, minmax(0, 1fr))` }))

function navigate(path: string, key: string): void {
  if (key === props.current) return
  uni.reLaunch({ url: path })
}
</script>

<template>
  <view class="tab-bar" :style="gridStyle">
    <button
      v-for="item in items"
      :key="item.key"
      :class="['tab-item', { active: item.key === current }]"
      @click="navigate(item.path, item.key)"
    >
      <image class="tab-icon" :src="item.iconPath" mode="aspectFit" />
      <text class="tab-label">{{ item.label }}</text>
    </button>
  </view>
</template>

<style scoped>
.tab-bar {
  position: fixed;
  right: 0;
  bottom: 0;
  left: 0;
  z-index: 20;
  display: grid;
  padding: 10rpx 18rpx calc(10rpx + env(safe-area-inset-bottom));
  border-top: 1rpx solid var(--pa-border);
  background: var(--pa-surface);
  box-shadow: 0 -10rpx 30rpx rgba(44, 39, 30, 0.07);
}

.tab-item {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  min-height: 84rpx;
  margin: 0;
  padding: 6rpx 2rpx;
  border-radius: 18rpx;
  color: var(--pa-text-muted);
  background: transparent;
  font-size: 22rpx;
  line-height: 1.25;
}

.tab-item.active {
  color: var(--pa-primary);
  background: var(--pa-primary-soft);
  font-weight: 600;
}

.tab-icon,
.tab-label {
  display: block;
}

.tab-icon {
  width: 38rpx;
  height: 38rpx;
}

.tab-label {
  margin-top: 3rpx;
}

</style>
