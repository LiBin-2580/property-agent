<script setup lang="ts">
import AppNavIcon from '@/shared/brand/AppNavIcon.vue'
</script>

<template>
  <section class="repair-home">
    <header class="repair-home-head">
      <p class="repair-eyebrow">维修端</p>
      <h1>维修工作台</h1>
      <p>处理分配给您的维修工单，接单、记录进度并提交完工。</p>
    </header>

    <article class="repair-focus">
      <span class="repair-focus-icon" aria-hidden="true"><AppNavIcon name="wrench" /></span>
      <div class="repair-focus-copy">
        <h2>我的维修工单</h2>
        <p>查看待接单、处理中和待完工任务。</p>
      </div>
      <el-button type="primary" @click="$router.push({ name: 'repair-work-orders' })">我的维修工单</el-button>
    </article>
  </section>
</template>

<style scoped>
.repair-home {
  display: grid;
  gap: var(--spacing-4);
}

.repair-home-head {
  padding: var(--spacing-2) 2px 0;
}

.repair-eyebrow {
  margin: 0;
  color: var(--p018-ink-muted);
  font-size: 12px;
  font-weight: 600;
  letter-spacing: 0.02em;
}

.repair-home-head h1 {
  margin: 4px 0 0;
  color: var(--p018-ink);
  font-family: var(--p018-font-display);
  font-size: 30px;
  font-weight: 600;
  letter-spacing: 0.01em;
  line-height: 1.3;
}

.repair-home-head p:last-child {
  margin: 8px 0 0;
  color: var(--p018-ink-muted);
  font-size: 13px;
  line-height: 1.65;
}

.repair-focus {
  display: grid;
  gap: var(--spacing-3);
  padding: var(--spacing-5);
  border: 1px solid var(--p018-border);
  border-radius: var(--p018-radius-md);
  background: var(--p018-paper-raised);
  box-shadow: var(--p018-shadow-soft);
}

.repair-focus-icon {
  display: inline-grid;
  width: 44px;
  height: 44px;
  place-items: center;
  border: 1px solid var(--p018-brass-soft);
  border-radius: 14px;
  background: var(--p018-brass-soft);
  color: var(--p018-accent-deep);
}

.repair-focus-copy h2 {
  margin: 0;
  color: var(--p018-ink);
  font-family: var(--p018-font-display);
  font-size: 22px;
  font-weight: 600;
  line-height: 1.35;
}

.repair-focus-copy p {
  margin: 4px 0 0;
  color: var(--p018-ink-muted);
  font-size: 13px;
  line-height: 1.6;
}

.repair-focus :deep(.el-button) {
  justify-self: start;
}
</style>
