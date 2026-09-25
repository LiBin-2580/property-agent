<script setup lang="ts">
export interface PrototypeStat {
  label: string
  value: string | number
  note: string
  tone?: 'brand' | 'success' | 'warning' | 'danger' | 'ai'
  icon?: 'document' | 'people' | 'clock' | 'chart' | 'alert' | 'building'
}

defineProps<{ items: PrototypeStat[] }>()
</script>

<template>
  <section class="prototype-stat-grid" aria-label="页面摘要">
    <article v-for="(item, index) in items" :key="`${item.label}-${index}`" class="stat-card">
      <span class="stat-icon" :class="`tone-${item.tone || 'brand'}`" aria-hidden="true">
        <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
          <template v-if="item.icon === 'people'">
            <circle cx="9" cy="8" r="3" /><path d="M3 20v-1a6 6 0 0 1 12 0v1z" /><path d="M16 5a3 3 0 0 1 0 6m2 3a5 5 0 0 1 3 5v1h-3" />
          </template>
          <template v-else-if="item.icon === 'clock'">
            <circle cx="12" cy="12" r="9" /><path d="M12 7v5l4 2" />
          </template>
          <template v-else-if="item.icon === 'chart'">
            <path d="M4 19V5m0 14h17" /><path d="m7 15 4-4 3 2 5-6" />
          </template>
          <template v-else-if="item.icon === 'alert'">
            <path d="m12 3 10 18H2L12 3z" /><path d="M12 9v5m0 3h.01" />
          </template>
          <template v-else-if="item.icon === 'building'">
            <path d="M4 21V4l10-2v19M14 9h6v12M2 21h20" /><path d="M7 7h2m-2 4h2m-2 4h2m5-8h1m-1 4h1" />
          </template>
          <template v-else>
            <path d="M6 3h9l4 4v14H6z" /><path d="M14 3v5h5M9 12h7m-7 4h7" />
          </template>
        </svg>
      </span>
      <span class="stat-copy">
        <span class="stat-label">{{ item.label }}</span>
        <strong class="stat-value">{{ item.value }}</strong>
        <span class="stat-note">{{ item.note }}</span>
      </span>
    </article>
  </section>
</template>

<style scoped>
.prototype-stat-grid {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: var(--spacing-3);
}

.stat-card {
  display: flex;
  box-sizing: border-box;
  min-width: 0;
  min-height: 115px;
  align-items: center;
  gap: var(--spacing-4);
  padding: var(--spacing-4);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-md);
  background: var(--color-surface);
  box-shadow: var(--shadow-sm);
}

.stat-icon {
  display: grid;
  width: var(--admin-metric-icon-size);
  height: var(--admin-metric-icon-size);
  flex: 0 0 auto;
  place-items: center;
  border-radius: var(--radius-md);
  color: var(--color-surface);
  box-shadow: var(--shadow-sm);
}

.stat-icon svg { width: 26px; height: 26px; }
.tone-brand { background: var(--color-brand-600); }
.tone-success { background: var(--color-success); }
.tone-warning { background: var(--color-warning); }
.tone-danger { background: var(--color-danger); }
.tone-ai { background: var(--color-ai-500); }
.stat-copy { display: grid; min-width: 0; gap: var(--spacing-1); }
.stat-label, .stat-note { color: var(--color-text-secondary); font-size: var(--font-size-secondary); }
.stat-value { color: var(--color-text-primary); font-size: var(--admin-metric-value-size); line-height: 1.2; }

@media (max-width: 1100px) {
  .prototype-stat-grid { grid-template-columns: repeat(2, minmax(0, 1fr)); }
}

@media (max-width: 560px) {
  .stat-card { min-height: 96px; gap: var(--spacing-3); padding: var(--spacing-3); }
  .stat-icon { width: 44px; height: 44px; }
}
</style>
