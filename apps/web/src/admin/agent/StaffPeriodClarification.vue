<script setup lang="ts">
import { computed, ref } from 'vue'
import type { StaffPeriodClarification } from '@property-agent/api-client'

const props = defineProps<{turnId: string; card: StaffPeriodClarification; active: boolean; disabled: boolean}>()
const emit = defineEmits<{choose: [answer: string]}>()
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
    <legend>{{ card.question }}</legend>
    <template v-if="active">
      <div v-if="card.options.length" class="periods">
        <button v-for="option in card.options" :key="option" type="button" @click="emit('choose', option)">{{ overdue ? option + ' 天' : option }}</button>
      </div>
      <details v-if="card.allowFreeText">
        <summary>{{ overdue ? '输入其他天数' : '选择其他月份' }}</summary>
        <form class="custom-month" @submit.prevent="confirm">
          <label :for="'clarify-' + turnId">{{ overdue ? '逾期下限（天）' : '账期' }}</label>
          <input v-if="overdue" :id="'clarify-' + turnId" v-model="answer" type="number" required min="1" max="3650" step="1" />
          <input v-else :id="'clarify-' + turnId" v-model="answer" type="month" required min="1000-01" max="9999-12" />
          <button type="submit" :disabled="!valid">{{ overdue ? '确认天数' : '确认月份' }}</button>
        </form>
      </details>
    </template>
  </fieldset>
</template>

<style scoped>
.clarification { min-width: 0; margin: .65rem 0 0; padding: 0; border: 0; }
.clarification legend { padding: 0; color: var(--color-text-primary); font-weight: 600; }
.periods, .custom-month { display: flex; align-items: center; flex-wrap: wrap; gap: .55rem; margin: .55rem 0; }
.clarification button, .custom-month input { min-height: 40px; padding: .3rem .75rem; border: 1px solid var(--color-border-strong); border-radius: 6px; background: white; color: var(--color-brand-700); font: inherit; }
.clarification button, .clarification summary { cursor: pointer; }
.clarification summary { width: fit-content; padding: .35rem 0; color: var(--color-brand-700); }
.clarification :focus-visible { outline: 2px solid var(--color-brand-600); outline-offset: 2px; }
@media (max-width: 600px) { .clarification button, .clarification summary, .custom-month input { min-height: 44px; } }
</style>
