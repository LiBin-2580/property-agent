<script setup lang="ts">
import { RouterView } from 'vue-router'
import { ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { useAuthStore } from '@/stores/auth'
import PropertyMark from '@/shared/brand/PropertyMark.vue'
import AppNavIcon from '@/shared/brand/AppNavIcon.vue'

const auth = useAuthStore()
const router = useRouter()
const route = useRoute()
const loggingOut = ref(false)

const tabs = [
  { label: '工作台', icon: 'home' as const, path: '/repair' },
  { label: '工单', icon: 'wrench' as const, path: '/repair/work-orders' },
  { label: '我的', icon: 'user' as const, path: '' },
]

function isActive(path: string) {
  if (!path) return false
  if (path === '/repair') return route.path === '/repair'
  return route.path.startsWith(path)
}

function go(path: string) {
  if (!path || route.path === path) return
  void router.push(path)
}

async function logout() {
  loggingOut.value = true
  try {
    await auth.logout()
    await router.replace('/login')
  } catch {
    ElMessage.error('退出登录失败，请重试')
  } finally {
    loggingOut.value = false
  }
}
</script>

<template>
  <div class="repair-layout p018">
    <div class="repair-ambient" aria-hidden="true" />
    <div class="repair-stage">
      <header class="repair-header p018-glass">
        <div class="repair-brand">
          <span class="repair-brand-mark" aria-hidden="true"><PropertyMark /></span>
          <div>
            <strong>万象智枢</strong>
            <span>维修工作台</span>
          </div>
        </div>
        <el-button link type="primary" :loading="loggingOut" @click="logout">退出登录</el-button>
      </header>

      <main class="repair-main">
        <RouterView />
      </main>

      <nav class="repair-tabbar p018-glass" aria-label="维修导航">
        <button
          v-for="tab in tabs"
          :key="tab.label"
          type="button"
          class="repair-tab"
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
.repair-layout {
  display: flex;
  min-height: 100vh;
  justify-content: center;
  background-color: var(--p018-paper-sunk);
  background-image:
    radial-gradient(circle at 16% 8%, var(--p018-specular), transparent 30%),
    linear-gradient(90deg, var(--p018-grid-line) 1px, transparent 1px),
    linear-gradient(var(--p018-grid-line) 1px, transparent 1px);
  background-size: auto, 64px 64px, 64px 64px;
}

.repair-ambient {
  position: fixed;
  inset: 0;
  pointer-events: none;
  background: radial-gradient(circle at 78% 92%, var(--p018-brass-soft), transparent 34%);
  opacity: 0.44;
}

.repair-stage {
  position: relative;
  z-index: 1;
  display: flex;
  width: min(100%, 540px);
  min-height: 100vh;
  flex-direction: column;
  border-right: 1px solid var(--p018-border);
  border-left: 1px solid var(--p018-border);
  background-color: var(--p018-paper);
  background-image:
    linear-gradient(90deg, var(--p018-grid-line) 1px, transparent 1px),
    linear-gradient(var(--p018-grid-line) 1px, transparent 1px);
  background-size: 48px 48px;
  box-shadow: var(--p018-shadow-lift);
}

.repair-header {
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

.repair-brand {
  display: flex;
  min-width: 0;
  align-items: center;
  gap: 10px;
}

.repair-brand-mark {
  width: 32px;
  height: 32px;
  flex: 0 0 auto;
  color: var(--p018-accent-deep);
}

.repair-brand div {
  display: grid;
  gap: 1px;
}

.repair-brand strong {
  color: var(--p018-ink);
  font-family: var(--p018-font-display);
  font-size: 19px;
  font-weight: 600;
  letter-spacing: 0.08em;
  line-height: 1.35;
}

.repair-brand span {
  color: var(--p018-ink-muted);
  font-size: 12px;
  line-height: 1.5;
}

.repair-main {
  flex: 1;
  min-width: 0;
  padding: 18px 18px 106px;
}

.repair-tabbar {
  position: fixed;
  right: 0;
  bottom: 14px;
  left: 50%;
  z-index: 40;
  display: grid;
  width: min(calc(100% - 24px), 516px);
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 2px;
  padding: 6px;
  border-radius: 24px;
  transform: translateX(-50%);
}

.repair-tab {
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
}

.repair-tab.is-active {
  color: var(--p018-accent-deep);
  background: color-mix(in srgb, var(--p018-brass-soft) 64%, transparent);
}

.repair-tab:disabled {
  opacity: 0.5;
}

@media (max-width: 560px) {
  .repair-layout {
    background-image: none;
  }

  .repair-stage {
    border: 0;
    box-shadow: none;
  }

  .repair-header {
    padding: 8px 16px;
    border-radius: 0;
  }

  .repair-main {
    padding: 16px 16px calc(98px + env(safe-area-inset-bottom));
  }

  .repair-tabbar {
    bottom: calc(8px + env(safe-area-inset-bottom));
    width: calc(100% - 16px);
    border-radius: 22px;
  }
}
</style>
