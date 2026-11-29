<script setup lang="ts">
import { computed } from 'vue'
import { RouterView } from 'vue-router'
import { useRoute, useRouter } from 'vue-router'
import { useOwnerAuthStore } from '@/stores/ownerAuth'
import PropertyMark from '@/shared/brand/PropertyMark.vue'
import AppNavIcon from '@/shared/brand/AppNavIcon.vue'

const router = useRouter()
const route = useRoute()
const auth = useOwnerAuthStore()
const unitLabel = computed(() => auth.user?.units[0]?.unitName || '业主服务')

const tabs = [
  { label: '首页', path: '/owner', icon: 'home' as const },
  { label: '报修', path: '/owner/work-orders', icon: 'wrench' as const },
  { label: '账单', path: '/owner/bills', icon: 'bill' as const },
  { label: '消息', path: '/owner/conversations', icon: 'chat' as const },
  { label: '我的', path: '', icon: 'user' as const },
]

function isActive(path: string) {
  if (!path) return false
  if (path === '/owner') return route.path === '/owner'
  return route.path.startsWith(path)
}

function go(path: string) {
  if (!path || route.path === path) return
  void router.push(path)
}
</script>

<template>
  <div class="owner-layout p018">
    <div class="owner-ambient" aria-hidden="true">
      <span class="ambient-line ambient-line-one" />
      <span class="ambient-line ambient-line-two" />
    </div>
    <div class="owner-stage">
      <header class="owner-header p018-glass">
        <div class="owner-brand">
          <span class="owner-brand-mark" aria-hidden="true"><PropertyMark /></span>
          <div>
            <strong>万象智枢</strong>
            <span>{{ unitLabel }}</span>
          </div>
        </div>
        <span class="owner-user" :aria-label="auth.user ? `当前业主 ${auth.user.name}` : '业主'">
          {{ auth.user?.name?.slice(0, 1) || '业' }}
        </span>
      </header>

      <main class="owner-main">
        <RouterView />
      </main>

      <nav class="owner-tabbar p018-glass" aria-label="业主导航">
        <button
          v-for="tab in tabs"
          :key="tab.label"
          type="button"
          class="owner-tab"
          :class="{ 'is-active': isActive(tab.path) }"
          :aria-current="isActive(tab.path) ? 'page' : undefined"
          :disabled="!tab.path"
          @click="go(tab.path)"
        >
          <AppNavIcon :name="tab.icon" />
          <span>{{ tab.label }}</span>
        </button>
      </nav>
    </div>
  </div>
</template>

<style scoped>
.owner-layout {
  position: relative;
  display: flex;
  min-height: 100dvh;
  justify-content: center;
  overflow: hidden;
  background-color: var(--p018-paper-sunk);
  background-image:
    radial-gradient(circle at 18% 8%, var(--p018-specular), transparent 30%),
    linear-gradient(90deg, var(--p018-grid-line) 1px, transparent 1px),
    linear-gradient(var(--p018-grid-line) 1px, transparent 1px);
  background-size: auto, 64px 64px, 64px 64px;
}

.owner-ambient {
  position: fixed;
  inset: 0;
  pointer-events: none;
}

.ambient-line {
  position: absolute;
  border: 1px solid var(--p018-border);
  border-radius: 50%;
}

.ambient-line-one {
  top: -22vw;
  left: -14vw;
  width: 62vw;
  height: 62vw;
}

.ambient-line-two {
  right: -18vw;
  bottom: -28vw;
  width: 72vw;
  height: 72vw;
}

.owner-stage {
  position: relative;
  z-index: 1;
  display: flex;
  width: min(100%, 540px);
  min-height: 100dvh;
  flex-direction: column;
  border-right: 1px solid var(--p018-border);
  border-left: 1px solid var(--p018-border);
  background-color: var(--p018-paper);
  background-image:
    radial-gradient(circle at 86% 2%, var(--p018-specular-soft), transparent 34%),
    linear-gradient(90deg, var(--p018-grid-line) 1px, transparent 1px),
    linear-gradient(var(--p018-grid-line) 1px, transparent 1px);
  background-size: auto, 48px 48px, 48px 48px;
  box-shadow: var(--p018-shadow-lift);
}

.owner-header {
  position: sticky;
  top: 0;
  z-index: 30;
  display: flex;
  min-height: 64px;
  align-items: center;
  justify-content: space-between;
  gap: var(--spacing-3);
  padding: 10px 18px;
  border-bottom: 1px solid var(--p018-glass-border-light);
  border-radius: 0 0 var(--p018-radius-md) var(--p018-radius-md);
}

.owner-brand {
  display: flex;
  min-width: 0;
  align-items: center;
  gap: 10px;
}

.owner-brand-mark {
  width: 32px;
  height: 32px;
  flex: 0 0 auto;
  color: var(--p018-accent-deep);
}

.owner-brand div {
  display: grid;
  min-width: 0;
  gap: 1px;
}

.owner-brand strong {
  color: var(--p018-ink);
  font-family: var(--p018-font-display);
  font-size: 19px;
  font-weight: 600;
  line-height: 1.35;
  letter-spacing: 0.08em;
}

.owner-brand span {
  overflow: hidden;
  color: var(--p018-ink-muted);
  font-size: 12px;
  font-weight: 400;
  letter-spacing: 0.01em;
  line-height: 1.5;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.owner-user {
  display: inline-grid;
  width: 38px;
  height: 38px;
  flex: 0 0 auto;
  place-items: center;
  border: 1px solid var(--p018-brass-soft);
  border-radius: 50%;
  background: var(--p018-brass-soft);
  color: var(--p018-accent-deep);
  font-family: var(--p018-font-display);
  font-size: 16px;
  font-weight: 600;
}

.owner-main {
  flex: 1;
  min-width: 0;
  padding: 18px 18px 106px;
}

.owner-tabbar {
  position: fixed;
  right: 0;
  bottom: 14px;
  left: 50%;
  z-index: 40;
  display: grid;
  width: min(calc(100% - 24px), 516px);
  grid-template-columns: repeat(5, minmax(0, 1fr));
  gap: 2px;
  padding: 6px;
  border-radius: 24px;
  transform: translateX(-50%);
}

.owner-tab {
  display: grid;
  min-height: 52px;
  place-items: center;
  gap: 2px;
  padding: 4px 2px;
  border: 0;
  border-radius: 18px;
  background: transparent;
  color: var(--p018-ink-muted);
  font: inherit;
  font-size: 12px;
  font-weight: 600;
  cursor: pointer;
  transition: color var(--p018-quick) ease, background-color var(--p018-quick) ease, transform var(--p018-press) var(--p018-ease-press);
}

.owner-tab :deep(.app-nav-icon) {
  width: 20px;
  height: 20px;
}

.owner-tab:hover:not(:disabled),
.owner-tab.is-active {
  color: var(--p018-accent-deep);
}

.owner-tab.is-active {
  background: color-mix(in srgb, var(--p018-brass-soft) 64%, transparent);
}

.owner-tab:active:not(:disabled) {
  transform: scale(0.96);
}

.owner-tab:disabled {
  cursor: default;
  opacity: 0.5;
}

@media (max-width: 560px) {
  .owner-layout {
    background-image: none;
  }

  .owner-stage {
    border: 0;
    box-shadow: none;
  }

  .owner-header {
    padding: 8px 16px;
    border-radius: 0;
  }

  .owner-main {
    padding: 16px 16px calc(98px + env(safe-area-inset-bottom));
  }

  .owner-tabbar {
    bottom: calc(8px + env(safe-area-inset-bottom));
    width: calc(100% - 16px);
    border-radius: 22px;
  }

  .ambient-line {
    display: none;
  }
}
</style>
