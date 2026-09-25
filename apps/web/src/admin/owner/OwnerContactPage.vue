<script setup lang="ts">
import { ref } from 'vue'
import type { OwnerContactResponse } from '@property-agent/api-client'
import ContactList from './components/ContactList.vue'
import BindingPanel from './components/BindingPanel.vue'

const selectedContact = ref<OwnerContactResponse | null>(null)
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
    <div class="contact-content">
      <ContactList @select="selectedContact = $event" />
      <aside class="contact-aside">
        <section class="contact-panel" aria-labelledby="contact-detail-title">
          <h2 id="contact-detail-title">联系人详情</h2>
          <p v-if="!selectedContact" class="panel-empty">从左侧列表选择联系人查看详情。</p>
          <template v-else>
            <p><strong>{{ selectedContact.name }}</strong></p>
            <p>手机号：{{ selectedContact.phone }}</p>
            <p>关联房屋：{{ selectedContact.units.length }} 套</p>
            <ul v-if="selectedContact.units.length" class="unit-list">
              <li v-for="unit in selectedContact.units" :key="unit.unitId">{{ unit.unitName }}</li>
            </ul>
          </template>
        </section>
        <section class="contact-panel" aria-labelledby="relation-distribution-title">
          <h2 id="relation-distribution-title">联系人关系分布</h2>
          <p class="panel-empty">当前接口没有联系人关系类型，暂无法统计分布。</p>
        </section>
      </aside>
    </div>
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

.contact-content { display: grid; grid-template-columns: minmax(0, 1fr) minmax(280px, 300px); align-items: start; gap: var(--spacing-4); min-width: 0; }
.contact-aside { display: grid; gap: var(--spacing-4); min-width: 0; }
.contact-panel { min-width: 0; padding: var(--spacing-5); border: 1px solid var(--color-border); border-radius: var(--radius-lg); background: var(--color-surface); }
.contact-panel h2 { margin: 0 0 var(--spacing-4); color: var(--color-text-primary); font-size: var(--font-size-h3); }
.contact-panel p, .unit-list { color: var(--color-text-regular); }
.contact-panel .panel-empty { color: var(--color-text-secondary); font-size: var(--font-size-secondary); }
.unit-list { display: grid; gap: var(--spacing-2); padding-left: var(--spacing-5); }
@media (max-width: 1100px) { .contact-content { grid-template-columns: minmax(0, 1fr); } .contact-aside { grid-template-columns: repeat(2, minmax(0, 1fr)); } }
@media (max-width: 700px) { .contact-aside { grid-template-columns: minmax(0, 1fr); } }
</style>
