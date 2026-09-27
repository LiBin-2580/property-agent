<script setup lang="ts">
import ContactList from './components/ContactList.vue'
import BindingPanel from './components/BindingPanel.vue'
</script>

<template>
  <section class="owner-page">
    <header class="page-heading">
      <div>
        <span class="page-kicker">业主与房屋</span>
        <h1 class="page-title">业主联系人与房屋绑定</h1>
        <p class="page-description">维护联系人资料、房屋绑定和主要缴费责任人，保留每次变更的可追溯记录。</p>
      </div>
    </header>

    <ContactList />
    <BindingPanel />
  </section>
</template>

<style scoped>
.owner-page {
  display: flex;
  flex-direction: column;
  gap: var(--spacing-6);
}

.page-heading {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--spacing-4);
}

.page-kicker {
  color: var(--color-brand-600);
  font-size: var(--font-size-secondary);
  font-weight: 800;
  letter-spacing: 0.02em;
}

.page-title {
  margin: var(--spacing-1) 0 0;
  color: var(--color-text-primary);
  font-size: var(--font-size-h1);
  line-height: var(--line-height-heading);
}

.page-description {
  margin: var(--spacing-2) 0 0;
  color: var(--color-text-secondary);
  line-height: var(--line-height-body);
}

@media (max-width: 767px) {
  .owner-page {
    gap: var(--spacing-4);
  }

  .page-title {
    font-size: var(--font-size-h2);
  }
}
</style>
