<script setup lang="ts">
import { computed } from 'vue'
import { parseSafeMarkdown } from './safeMarkdown'

const props = defineProps<{
  content: string | null | undefined
}>()

const blocks = computed(() => parseSafeMarkdown(props.content))
</script>

<template>
  <div class="safe-md">
    <p v-if="!blocks.length" class="safe-md-empty">暂无正文内容</p>
    <template v-for="(block, index) in blocks" :key="index">
      <h1 v-if="block.kind === 'heading' && block.level === 1" class="safe-md-h1">{{ block.text }}</h1>
      <h2 v-else-if="block.kind === 'heading' && block.level === 2" class="safe-md-h2">{{ block.text }}</h2>
      <h3 v-else-if="block.kind === 'heading' && block.level === 3" class="safe-md-h3">{{ block.text }}</h3>
      <h4 v-else-if="block.kind === 'heading' && block.level === 4" class="safe-md-h4">{{ block.text }}</h4>
      <p v-else-if="block.kind === 'paragraph'" class="safe-md-p">
        <template v-for="(token, tIdx) in block.tokens" :key="tIdx">
          <strong v-if="token.kind === 'bold'">{{ token.text }}</strong>
          <code v-else-if="token.kind === 'code'" class="safe-md-code">{{ token.text }}</code>
          <template v-else>{{ token.text }}</template>
        </template>
      </p>
      <ul v-else-if="block.kind === 'ul'" class="safe-md-list">
        <li v-for="(item, iIdx) in block.items" :key="iIdx">
          <template v-for="(token, tIdx) in item" :key="tIdx">
            <strong v-if="token.kind === 'bold'">{{ token.text }}</strong>
            <code v-else-if="token.kind === 'code'" class="safe-md-code">{{ token.text }}</code>
            <template v-else>{{ token.text }}</template>
          </template>
        </li>
      </ul>
      <ol v-else-if="block.kind === 'ol'" class="safe-md-list">
        <li v-for="(item, iIdx) in block.items" :key="iIdx">
          <template v-for="(token, tIdx) in item" :key="tIdx">
            <strong v-if="token.kind === 'bold'">{{ token.text }}</strong>
            <code v-else-if="token.kind === 'code'" class="safe-md-code">{{ token.text }}</code>
            <template v-else>{{ token.text }}</template>
          </template>
        </li>
      </ol>
    </template>
  </div>
</template>

<style scoped>
.safe-md {
  color: var(--color-text-primary);
  line-height: 1.7;
  font-size: var(--font-size-body);
  word-break: break-word;
}
.safe-md-empty {
  color: var(--color-text-secondary);
  margin: 0;
}
.safe-md-h1 {
  font-size: var(--font-size-h2);
  margin: 14px 0 8px;
}
.safe-md-h2 {
  font-size: var(--font-size-h3);
  margin: 12px 0 6px;
}
.safe-md-h3,
.safe-md-h4 {
  font-size: var(--font-size-body);
  margin: 10px 0 4px;
}
.safe-md-p {
  margin: 6px 0;
  white-space: pre-wrap;
}
.safe-md-list {
  margin: 6px 0 8px 20px;
  padding: 0;
}
.safe-md-code {
  background: var(--color-surface-soft);
  border-radius: 4px;
  padding: 1px 5px;
  font-size: var(--font-size-secondary);
}
</style>
