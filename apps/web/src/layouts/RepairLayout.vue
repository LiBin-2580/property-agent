<script setup lang="ts">
import { RouterView } from 'vue-router'
</script>

<template>
  <div class="repair-layout">
    <header class="repair-header">维修端（骨架）</header>
    <main class="repair-main">
      <RouterView />
    </main>
    <nav class="repair-tabbar">
      <span>我的工单</span>
      <span>消息</span>
      <span>我的</span>
    </nav>
  </div>
</template>

<style scoped>
.repair-layout {
  display: flex;
  flex-direction: column;
  min-height: 100vh;
  max-width: 480px;
  margin: 0 auto;
  background: var(--color-bg);
}

.repair-header {
  padding: var(--spacing-md);
  background: var(--color-surface);
  border-bottom: 1px solid var(--color-border);
  font-weight: 600;
}

.repair-main {
  flex: 1;
  padding: var(--spacing-md);
}

.repair-tabbar {
  display: flex;
  justify-content: space-around;
  padding: var(--spacing-md) 0;
  background: var(--color-surface);
  border-top: 1px solid var(--color-border);
}
</style>
