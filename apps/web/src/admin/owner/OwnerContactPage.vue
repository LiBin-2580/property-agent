<script setup lang="ts">
import ContactList from './components/ContactList.vue'
import BindingPanel from './components/BindingPanel.vue'
</script>

<template>
  <div class="owner-page">
    <header class="page-heading">
      <div>
        <p class="page-path">业主与房屋 / 业主联系人</p>
        <h1>业主联系人</h1>
        <p>维护业主联系人信息与房屋绑定关系。</p>
      </div>
    </header>
    <ContactList />
    <BindingPanel />
  </div>
</template>

<style scoped>
.page-heading {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--spacing-4);
}

.page-heading h1 {
  margin: var(--spacing-1) 0;
  color: var(--color-text-primary);
  font-size: var(--font-size-h1);
  line-height: var(--line-height-h1);
}

.page-heading p {
  margin: var(--spacing-1) 0 0;
  color: var(--color-text-secondary);
}

.page-path {
  font-size: var(--font-size-secondary);
}

.owner-page {
  display: flex;
  flex-direction: column;
  gap: var(--spacing-6);
}
</style>
