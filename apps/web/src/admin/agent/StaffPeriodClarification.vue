<script setup lang="ts">
import { computed, ref } from 'vue'
import type { StaffPeriodClarification } from '@property-agent/api-client'

const props = defineProps<{ turnId: string; card: StaffPeriodClarification; active: boolean; disabled: boolean }>()
const emit = defineEmits<{ choose: [answer: string] }>()
const answer = ref<string | number>('')
const overdue = computed(() => props.card.field === 'minArrearsDays')
const valid = computed(() => overdue.value
  ? /^[1-9]\d{0,3}$/.test(String(answer.value)) && Number(answer.value) <= 3650
  : /^[1-9]\d{3}-(?:0[1-9]|1[0-2])$/.test(String(answer.value)))
function confirm() {
  if (valid.value) emit('choose', String(answer.value))
}
</script>

<template>
  <fieldset class="clarification" :disabled="disabled">
    <legend class="clarify-legend">
      <svg class="clarify-icon" viewBox="0 0 20 20" fill="none" aria-hidden="true">
        <circle cx="10" cy="10" r="7.5" stroke="currentColor" stroke-width="1.8" />
        <path d="M8.1 7.8a2.1 2.1 0 0 1 3.9 1c0 1.3-1.9 1.6-1.9 2.7M10 14.2h.01" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" />
      </svg>
      <span>{{ card.question }}</span>
    </legend>
    <template v-if="active">
      <div v-if="card.options.length" class="periods">
        <button
          v-for="option in card.options"
          :key="option"
          type="button"
          class="choice-pill"
          @click="emit('choose', option)"
        >
          {{ overdue ? option + ' 天' : option }}
        </button>
      </div>
      <details v-if="card.allowFreeText" class="custom-details">
        <summary>{{ overdue ? '输入其他天数' : '选择其他月份' }}</summary>
        <form class="custom-month" @submit.prevent="confirm">
          <label :for="'clarify-' + turnId">{{ overdue ? '逾期下限（天）' : '账期' }}</label>
          <input v-if="overdue" :id="'clarify-' + turnId" v-model="answer" type="number" required min="1" max="3650" step="1" />
          <input v-else :id="'clarify-' + turnId" v-model="answer" type="month" required min="1000-01" max="9999-12" />
          <button type="submit" class="confirm-btn" :disabled="!valid">{{ overdue ? '确认天数' : '确认月份' }}</button>
        </form>
      </details>
    </template>
  </fieldset>
</template>

<style scoped>
.clarification {
  min-width: 0;
  margin: var(--spacing-3) 0 0;
  padding: var(--spacing-3) var(--spacing-4);
  border: 1px solid var(--color-brand-200);
  border-radius: var(--radius-md);
  background: var(--color-brand-50);
}

.clarify-legend {
  display: inline-flex;
  align-items: center;
  gap: var(--spacing-2);
  padding: 0;
  color: var(--color-text-primary);
  font-weight: 600;
  font-size: 0.92rem;
}

.clarify-icon {
  width: 18px;
  height: 18px;
  color: var(--color-brand-600);
  flex-shrink: 0;
}

.periods,
.custom-month {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: var(--spacing-2);
  margin-top: var(--spacing-3);
}

.choice-pill {
  min-height: 38px;
  padding: 6px 16px;
  border: 1px solid var(--color-brand-200);
  border-radius: var(--radius-pill);
  background: var(--color-surface);
  color: var(--color-brand-700);
  font: inherit;
  font-size: 0.875rem;
  font-weight: 500;
  cursor: pointer;
  transition: background-color var(--duration-interaction), border-color var(--duration-interaction);
}

.choice-pill:hover:not(:disabled) {
  background: var(--color-brand-100);
  border-color: var(--color-brand-500);
}

.custom-details {
  margin-top: var(--spacing-2);
}

.clarification summary {
  width: fit-content;
  padding: var(--spacing-1) 0;
  font-size: 0.85rem;
  font-weight: 500;
  color: var(--color-brand-700);
  cursor: pointer;
}

.custom-month label {
  font-size: 0.85rem;
  color: var(--color-text-regular);
  font-weight: 500;
}

.custom-month input {
  min-height: 38px;
  padding: 4px 10px;
  border: 1px solid var(--color-border-strong);
  border-radius: var(--radius-sm);
  background: var(--color-surface);
  color: var(--color-text-primary);
  font: inherit;
}

.confirm-btn {
  min-height: 38px;
  padding: 6px 14px;
  border: 1px solid var(--color-brand-600);
  border-radius: var(--radius-sm);
  background: var(--color-brand-600);
  color: var(--color-surface);
  font: inherit;
  font-size: 0.85rem;
  font-weight: 500;
  cursor: pointer;
}

.confirm-btn:disabled,
.choice-pill:disabled {
  opacity: 0.5;
  cursor: default;
}

.clarification :focus-visible {
  outline: 2px solid var(--color-brand-600);
  outline-offset: 2px;
}

@media (max-width: 600px) {
  .choice-pill,
  .confirm-btn,
  .clarification summary,
  .custom-month input {
    min-height: 44px;
  }
}
</style>
