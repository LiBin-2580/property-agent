<script setup lang="ts">
import { computed, ref } from 'vue'
import { computeParagraphDiff } from './paragraphDiff'

const props = withDefaults(defineProps<{
  beforeLabel?: string
  afterLabel?: string
  beforeContent: string | null | undefined
  afterContent: string | null | undefined
}>(), {
  beforeLabel: '变更前',
  afterLabel: '变更后',
})

const onlyChanges = ref(false)
const diff = computed(() => computeParagraphDiff(props.beforeContent, props.afterContent))
const visibleBlocks = computed(() => (
  onlyChanges.value ? diff.value.blocks.filter((block) => block.kind !== 'equal') : diff.value.blocks
))
const hasChanges = computed(() => (
  diff.value.addedCount + diff.value.removedCount + diff.value.modifiedCount > 0
))
</script>

<template>
  <div class="diff-viewer" data-testid="knowledge-diff-viewer">
    <div class="diff-toolbar">
      <div class="diff-stats">
        <span class="diff-pill pill-mod">修改 {{ diff.modifiedCount }}</span>
        <span class="diff-pill pill-add">新增 {{ diff.addedCount }}</span>
        <span class="diff-pill pill-del">删除 {{ diff.removedCount }}</span>
        <span class="diff-pill pill-eq">未变 {{ diff.equalCount }}</span>
      </div>
      <el-checkbox v-model="onlyChanges" size="small">仅看变化段落</el-checkbox>
    </div>

    <p v-if="!hasChanges && onlyChanges" class="diff-empty">两个版本正文段落完全一致。</p>
    <p v-else-if="!visibleBlocks.length" class="diff-empty">暂无可对比内容。</p>

    <div v-else class="diff-blocks">
      <div
        v-for="(block, idx) in visibleBlocks"
        :key="idx"
        class="diff-block"
        :class="`diff-${block.kind}`"
      >
        <template v-if="block.kind === 'equal'">
          <div class="diff-single">{{ block.after }}</div>
        </template>
        <template v-else-if="block.kind === 'added'">
          <div class="diff-badge">新增（{{ afterLabel }}）</div>
          <div class="diff-single">{{ block.after }}</div>
        </template>
        <template v-else-if="block.kind === 'removed'">
          <div class="diff-badge">删除（{{ beforeLabel }}）</div>
          <div class="diff-single">{{ block.before }}</div>
        </template>
        <template v-else>
          <div class="diff-split">
            <div class="diff-pane diff-pane-before">
              <div class="diff-badge">{{ beforeLabel }}</div>
              <pre class="diff-text">{{ block.before }}</pre>
            </div>
            <div class="diff-pane diff-pane-after">
              <div class="diff-badge">{{ afterLabel }}</div>
              <pre class="diff-text">{{ block.after }}</pre>
            </div>
          </div>
        </template>
      </div>
    </div>
  </div>
</template>

<style scoped>
.diff-viewer {
  display: flex;
  flex-direction: column;
  gap: 10px;
}
.diff-toolbar {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}
.diff-stats {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}
.diff-pill {
  font-size: 12px;
  padding: 2px 8px;
  border-radius: 999px;
}
.pill-mod { background: var(--color-warning-soft); color: var(--color-warning-text); }
.pill-add { background: var(--color-success-soft); color: var(--color-success-text); }
.pill-del { background: var(--color-danger-soft); color: var(--color-danger-text); }
.pill-eq { background: var(--color-surface-soft); color: var(--color-text-regular); }
.diff-empty {
  margin: 4px 0;
  color: var(--color-text-secondary);
  font-size: 13px;
}
.diff-blocks {
  display: flex;
  flex-direction: column;
  gap: 8px;
  max-height: 440px;
  overflow-y: auto;
}
.diff-block {
  border-radius: var(--radius-sm);
  border: 1px solid var(--color-border);
  padding: 8px 10px;
  font-size: 13px;
}
.diff-equal { background: var(--color-surface); color: var(--color-text-regular); }
.diff-added { background: var(--color-success-soft); border-color: var(--color-success); color: var(--color-success-text); }
.diff-removed { background: var(--color-danger-soft); border-color: var(--color-danger); color: var(--color-danger-text); }
.diff-modified { background: var(--color-warning-soft); border-color: var(--color-warning); }
.diff-badge {
  font-size: var(--font-size-secondary);
  font-weight: 600;
  margin-bottom: 4px;
  color: var(--color-text-regular);
}
.diff-single {
  white-space: pre-wrap;
  word-break: break-word;
}
.diff-split {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 8px;
}
.diff-pane {
  padding: 6px 8px;
  border-radius: 6px;
}
.diff-pane-before { background: var(--color-danger-soft); color: var(--color-danger-text); }
.diff-pane-after { background: var(--color-success-soft); color: var(--color-success-text); }
.diff-text {
  margin: 0;
  white-space: pre-wrap;
  word-break: break-word;
  font-family: inherit;
}
@media (max-width: 768px) {
  .diff-split {
    grid-template-columns: 1fr;
  }
}
</style>
