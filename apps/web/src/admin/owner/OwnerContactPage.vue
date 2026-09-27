<script setup lang="ts">
import { computed, ref } from 'vue'
import type { OwnerContactResponse } from '@property-agent/api-client'
import ContactList from './components/ContactList.vue'
import BindingPanel from './components/BindingPanel.vue'
import PrototypeStatGrid from '@/admin/components/PrototypeStatGrid.vue'

const selectedContact = ref<OwnerContactResponse | null>(null)
const summary = ref<{ total: number | null; pageContacts: number | null; linkedContacts: number | null; linkedUnits: number | null }>({
  total: null,
  pageContacts: null,
  linkedContacts: null,
  linkedUnits: null,
})
const summaryStats = computed(() => [
  { label: '联系人总数', value: summary.value.total ?? '—', note: '当前小区全部联系人', tone: 'brand' as const, icon: 'people' as const },
  { label: '当前页联系人', value: summary.value.pageContacts ?? '—', note: '本页查询结果', tone: 'success' as const, icon: 'document' as const },
  { label: '已关联房屋', value: summary.value.linkedContacts ?? '—', note: '当前页联系人', tone: 'ai' as const, icon: 'building' as const },
  { label: '房屋关联数', value: summary.value.linkedUnits ?? '—', note: '当前页关联关系', tone: 'warning' as const, icon: 'chart' as const },
])
</script>

<template>
  <div class="owner-page">
    <header class="page-heading">
      <div>
        <p class="page-path">业主与房屋 / 业主联系人</p>
        <h1>业主联系人</h1>
        <p>维护业主家庭成员、紧急联系人及联系关系，便于物业及时沟通与应急联系。</p>
      </div>
    </header>
    <PrototypeStatGrid :items="summaryStats" />
    <div class="contact-content">
      <ContactList @select="selectedContact = $event" @summary="summary = $event" />
      <aside class="contact-aside">
        <section class="contact-panel" aria-labelledby="contact-detail-title">
          <div class="panel-heading">
            <h2 id="contact-detail-title">联系人详情</h2>
            <span v-if="selectedContact" class="detail-count">{{ selectedContact.units.length }} 套关联房屋</span>
          </div>
          <p v-if="!selectedContact" class="panel-empty">从左侧列表选择联系人查看详情。</p>
          <template v-else>
            <div class="profile-header">
              <span class="contact-avatar" aria-hidden="true">{{ selectedContact.name.slice(0, 1) }}</span>
              <div class="profile-copy">
                <strong>{{ selectedContact.name }}</strong>
                <span>{{ selectedContact.phone }}</span>
              </div>
            </div>
            <div class="detail-row">
              <span>关联房屋</span>
              <strong>{{ selectedContact.units.length }} 套</strong>
            </div>
            <ul v-if="selectedContact.units.length" class="unit-list">
              <li v-for="unit in selectedContact.units" :key="unit.unitId">
                <span class="unit-dot" aria-hidden="true"></span>{{ unit.unitName }}
              </li>
            </ul>
            <p v-else class="panel-empty">该联系人尚未关联房屋。</p>
            <p class="detail-note">当前接口仅提供姓名、手机号及房屋关联信息。</p>
          </template>
        </section>
        <section class="contact-panel" aria-labelledby="relation-distribution-title">
          <div class="panel-heading">
            <h2 id="relation-distribution-title">联系人关系分布</h2>
          </div>
          <div class="unavailable-state">
            <span class="relation-mark" aria-hidden="true">◌</span>
            <p>暂无关系类型统计</p>
            <small>接口未提供家庭关系、紧急程度或变更时间字段。</small>
          </div>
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

.contact-content { display: grid; grid-template-columns: minmax(0, 2.2fr) minmax(280px, 0.9fr); align-items: start; gap: var(--spacing-3); min-width: 0; }
.contact-aside { display: grid; gap: var(--spacing-4); min-width: 0; }
.contact-panel { min-width: 0; padding: var(--spacing-4); border: 1px solid var(--color-border); border-radius: var(--radius-md); background: var(--color-surface); box-shadow: var(--shadow-sm); }
.panel-heading { display: flex; align-items: center; justify-content: space-between; gap: var(--spacing-2); padding-bottom: var(--spacing-3); border-bottom: 1px solid var(--color-border); }
.contact-panel h2 { margin: 0; color: var(--color-text-primary); font-size: var(--font-size-h3); }
.detail-count { color: var(--color-text-secondary); font-size: var(--font-size-secondary); white-space: nowrap; }
.profile-header { display: flex; align-items: center; gap: var(--spacing-3); padding: var(--spacing-4) 0; }
.contact-avatar { display: grid; flex: 0 0 44px; width: 44px; height: 44px; place-items: center; border-radius: var(--radius-pill); background: var(--color-brand-50); color: var(--color-brand-700); font-size: var(--font-size-h3); font-weight: 600; }
.profile-copy { display: grid; gap: var(--spacing-1); min-width: 0; }
.profile-copy strong { color: var(--color-text-primary); font-size: var(--font-size-h3); }
.profile-copy span { color: var(--color-text-secondary); font-size: var(--font-size-secondary); }
.detail-row { display: flex; justify-content: space-between; padding: var(--spacing-3) 0; border-top: 1px solid var(--color-border); color: var(--color-text-secondary); font-size: var(--font-size-secondary); }
.detail-row strong { color: var(--color-text-primary); font-size: var(--font-size-body); }
.detail-note { margin: var(--spacing-3) 0 0; color: var(--color-text-secondary); font-size: var(--font-size-caption); line-height: var(--line-height-secondary); }
.unit-list { display: grid; gap: var(--spacing-2); padding: 0; margin: 0; list-style: none; color: var(--color-text-regular); }
.unit-list li { display: flex; align-items: center; gap: var(--spacing-2); padding: var(--spacing-2) var(--spacing-3); border: 1px solid var(--color-border); border-radius: var(--radius-sm); background: var(--color-surface-soft); font-size: var(--font-size-secondary); }
.unit-dot { flex: 0 0 6px; width: 6px; height: 6px; border-radius: 50%; background: var(--color-brand-500); }
.contact-panel .panel-empty { color: var(--color-text-secondary); font-size: var(--font-size-secondary); }
.unavailable-state { display: flex; min-height: 132px; flex-direction: column; align-items: center; justify-content: center; text-align: center; }
.relation-mark { color: var(--color-text-placeholder); font-size: 26px; line-height: 1; }
.unavailable-state p { margin: var(--spacing-2) 0 var(--spacing-1); color: var(--color-text-regular); font-size: var(--font-size-body); }
.unavailable-state small { max-width: 240px; color: var(--color-text-secondary); font-size: var(--font-size-secondary); line-height: var(--line-height-secondary); }
@media (max-width: 1100px) { .contact-content { grid-template-columns: minmax(0, 1fr); } .contact-aside { grid-template-columns: repeat(2, minmax(0, 1fr)); } }
@media (max-width: 700px) { .contact-aside { grid-template-columns: minmax(0, 1fr); } }
</style>
