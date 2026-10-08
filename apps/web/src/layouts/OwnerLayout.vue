<script setup lang="ts">
import { RouterView } from 'vue-router'
import { useRouter } from 'vue-router'
const router = useRouter()
</script>

<template>
  <div class="owner-layout">
    <header class="owner-header">业主端（骨架）</header>
    <main class="owner-main">
      <RouterView />
    </main>
    <nav class="owner-tabbar">
      <span @click="router.push('/owner')">首页</span>
      <span @click="router.push('/owner/work-orders')">报修</span>
      <span @click="router.push('/owner/bills')">账单</span>
      <span @click="router.push('/owner/conversations')">消息</span>
      <span>我的</span>
    </nav>
  </div>
</template>

<style scoped>
.owner-layout {
  display: flex;
  flex-direction: column;
  min-height: 100vh;
  max-width: 480px;
  margin: 0 auto;
  background: var(--color-bg);
}

.owner-header {
  padding: var(--spacing-md);
  background: var(--color-surface);
  border-bottom: 1px solid var(--color-border);
  font-weight: 600;
}

.owner-main {
  flex: 1;
  padding: var(--spacing-md);
}

.owner-tabbar {
  display: flex;
  justify-content: space-around;
  padding: var(--spacing-md) 0;
  background: var(--color-surface);
  border-top: 1px solid var(--color-border);
}
.owner-tabbar span { cursor: pointer; min-height: 44px; display: flex; align-items: center; }
</style>
