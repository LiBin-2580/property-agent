<script setup lang="ts">
import { computed } from 'vue'

/**
 * 同一枚“屋脊/门洞”标记贯穿工单列表、详情和时间线。
 * 风格：urgent 菱形门灯；progress 半开门；done 合拢门洞；waiting 空心门灯。
 */
const props = defineProps<{
  tone?: 'urgent' | 'progress' | 'done' | 'waiting' | 'neutral'
  size?: 'sm' | 'md' | 'lg'
}>()

const toneClass = computed(() => `tone-${props.tone ?? 'neutral'}`)
</script>

<template>
  <span class="work-order-mark" :class="[toneClass, `size-${size ?? 'sm'}`]" aria-hidden="true">
    <svg viewBox="0 0 32 32" fill="none">
      <path class="mark-roof" d="M4.2 15.5 16 5.2l11.8 10.3" />
      <path class="mark-frame" d="M7.8 15.5v12h16.4v-12" />
      <path class="mark-door" d="M13 27.5v-6.4a3 3 0 0 1 6 0v6.4" />
      <path v-if="tone === 'done'" class="mark-signal" d="m12.2 17.2 2.5 2.5 5.2-5.4" />
      <path v-else-if="tone === 'urgent'" class="mark-signal" d="M16 15.8v4.6M16 23.2h.01" />
      <path v-else-if="tone === 'progress'" class="mark-signal" d="M20.5 15.5v5.2" />
      <circle v-else class="mark-signal-dot" cx="16" cy="18.1" r="1.35" />
    </svg>
  </span>
</template>

<style scoped>
.work-order-mark {
  display: inline-grid;
  flex: 0 0 auto;
  place-items: center;
  width: 28px;
  height: 28px;
  border: 1px solid var(--p018-border);
  border-radius: 9px;
  background: var(--p018-paper-raised);
  color: var(--p018-ink-muted);
}

.work-order-mark svg {
  width: 20px;
  height: 20px;
}

.size-md {
  width: 36px;
  height: 36px;
  border-radius: 12px;
}

.size-md svg {
  width: 26px;
  height: 26px;
}

.size-lg {
  width: 48px;
  height: 48px;
  border-radius: 15px;
}

.size-lg svg {
  width: 34px;
  height: 34px;
}

.mark-roof,
.mark-frame,
.mark-door,
.mark-signal {
  stroke: currentColor;
  stroke-width: 1.7;
  stroke-linecap: round;
  stroke-linejoin: round;
}

.mark-frame {
  opacity: 0.66;
}

.mark-door {
  opacity: 0.9;
}

.mark-signal-dot {
  fill: currentColor;
}

.tone-urgent {
  border-color: var(--p018-accent-soft);
  background: var(--p018-accent-soft);
  color: var(--p018-accent-deep);
}

.tone-progress {
  border-color: var(--p018-info-soft);
  background: var(--p018-info-soft);
  color: var(--p018-info);
}

.tone-done {
  border-color: var(--p018-success-soft);
  background: var(--p018-success-soft);
  color: var(--p018-success);
}

.tone-waiting {
  border-color: var(--p018-warning-soft);
  background: var(--p018-warning-soft);
  color: var(--p018-warning);
}

.tone-neutral {
  border-color: var(--p018-border);
  background: var(--p018-paper-sunk);
  color: var(--p018-ink-muted);
}
</style>
