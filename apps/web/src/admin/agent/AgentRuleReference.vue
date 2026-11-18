<script setup lang="ts">
defineProps<{
  title: string
  rules: ReadonlyArray<{ label: string; description: string }>
  source: string
}>()
</script>

<template>
  <details class="rule-reference">
    <summary>{{ title }}</summary>
    <dl class="rule-reference-list">
      <div v-for="rule in rules" :key="rule.label" class="rule-reference-row">
        <dt>{{ rule.label }}</dt>
        <dd>{{ rule.description }}</dd>
      </div>
    </dl>
    <p class="rule-reference-source">{{ source }}</p>
  </details>
</template>

<style scoped>
.rule-reference {
  min-width: 0;
  border: 1px solid var(--color-border);
  border-radius: var(--radius-md);
  background: var(--color-surface);
}

.rule-reference summary {
  padding: var(--spacing-3) var(--spacing-4);
  border-radius: var(--radius-md);
  color: var(--color-text-primary);
  font-weight: 600;
  cursor: pointer;
}

.rule-reference summary:hover { background: var(--color-surface-soft); }
.rule-reference summary:focus-visible { outline: 2px solid var(--color-brand-600); outline-offset: 2px; }

.rule-reference-list {
  margin: 0 var(--spacing-4);
}

.rule-reference-row {
  display: grid;
  grid-template-columns: minmax(8rem, 10rem) minmax(0, 1fr);
  gap: var(--spacing-3);
  padding: var(--spacing-2) 0;
  border-top: 1px solid var(--color-border);
}

.rule-reference-row dt { color: var(--color-text-primary); font-weight: 600; }
.rule-reference-row dd { min-width: 0; margin: 0; color: var(--color-text-secondary); overflow-wrap: anywhere; }

.rule-reference-source {
  margin: var(--spacing-2) var(--spacing-4) var(--spacing-3);
  color: var(--color-text-secondary);
  font-size: var(--font-size-secondary);
}

@media (max-width: 600px) {
  .rule-reference-row { grid-template-columns: minmax(0, 1fr); gap: var(--spacing-1); }
}
</style>
