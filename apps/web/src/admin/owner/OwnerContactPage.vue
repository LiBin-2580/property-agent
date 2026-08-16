<script setup lang="ts">
import ContactList from './components/ContactList.vue'
import BindingPanel from './components/BindingPanel.vue'
</script>

<template>
  <div class="owner-page">
    <ContactList />
    <BindingPanel />
  </div>
</template>

<style scoped>
.owner-page {
  display: flex;
  flex-direction: column;
  gap: var(--spacing-lg);
}
</style>