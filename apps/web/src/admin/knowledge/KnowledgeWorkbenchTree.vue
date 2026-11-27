<script setup lang="ts">
import { computed, ref } from 'vue'
import type { KnowledgeAudienceType, KnowledgeTreeNode } from '@property-agent/api-client'
import { articleStatusText, describeAudiences, pageTypeLabel } from './knowledgeWikiMeta'

const props = defineProps<{
  nodes: KnowledgeTreeNode[]
  total: number
  truncated: boolean
  loading: boolean
  error: string
  selectedId: string
  canManage: boolean
}>()

const emit = defineEmits<{
  (e: 'select', articleId: string): void
  (e: 'retry'): void
}>()

const groupBy = ref<'category' | 'audience'>('category')
const collapsedGroups = ref<Record<string, boolean>>({})

const AUDIENCE_LABELS: Record<KnowledgeAudienceType, string> = {
  OWNER: '业主可见（OWNER）',
  STAFF: '内部员工（STAFF）',
  REPAIR: '维修团队（REPAIR）',
  COLLECTION: '催缴团队（COLLECTION）',
}

interface TreeGroup {
  key: string
  label: string
  items: KnowledgeTreeNode[]
}

const groups = computed<TreeGroup[]>(() => {
  const map = new Map<string, KnowledgeTreeNode[]>()
  if (groupBy.value === 'category') {
    for (const node of props.nodes) {
      const key = node.category?.trim() ? node.category.trim() : '未分类'
      const list = map.get(key) ?? []
      list.push(node)
      map.set(key, list)
    }
    return [...map.entries()].map(([key, items]) => ({ key, label: key, items }))
  }

  for (const node of props.nodes) {
    const auds = node.audiences?.length ? node.audiences.map((a) => a.audience) : ['STAFF' as const]
    for (const aud of auds) {
      const list = map.get(aud) ?? []
      list.push(node)
      map.set(aud, list)
    }
  }
  const order: KnowledgeAudienceType[] = ['OWNER', 'STAFF', 'REPAIR', 'COLLECTION']
  return order
    .filter((aud) => map.has(aud))
    .map((aud) => ({ key: aud, label: AUDIENCE_LABELS[aud], items: map.get(aud) ?? [] }))
})

function toggleGroup(key: string): void {
  collapsedGroups.value[key] = !collapsedGroups.value[key]
}
</script>

<template>
  <aside class="wiki-tree" aria-label="Wiki 知识页目录树" data-testid="knowledge-wiki-tree">
    <div class="tree-header">
      <div>
        <h2>Wiki 目录树</h2>
        <span class="tree-count">共 {{ total }} 页</span>
      </div>
      <el-radio-group v-model="groupBy" size="small">
        <el-radio-button value="category">按分类</el-radio-button>
        <el-radio-button value="audience">按受众</el-radio-button>
      </el-radio-group>
    </div>

    <p v-if="truncated" class="tree-warning">
      当前目录超过 500 页上限，仅展示前 500 项，请通过关键词或分类筛选缩小范围。
    </p>
    <p v-if="loading" class="tree-state">正在加载 Wiki 目录树…</p>
    <div v-else-if="error" class="tree-state tree-error">
      <span>{{ error }}</span>
      <el-button size="small" @click="emit('retry')">重试</el-button>
    </div>
    <p v-else-if="!groups.length" class="tree-state">当前筛选条件下暂无知识页。</p>

    <div v-else class="tree-groups">
      <section v-for="group in groups" :key="group.key" class="tree-group">
        <button type="button" class="tree-group-toggle" @click="toggleGroup(group.key)">
          <span>{{ collapsedGroups[group.key] ? '▸' : '▾' }} {{ group.label }}</span>
          <span class="tree-group-count">{{ group.items.length }}</span>
        </button>
        <ul v-if="!collapsedGroups[group.key]" class="tree-node-list">
          <li v-for="node in group.items" :key="`${group.key}-${node.id}`">
            <button
              type="button"
              class="tree-node-btn"
              :class="{ active: node.id === selectedId }"
              :data-article-id="node.id"
              @click="emit('select', node.id)"
            >
              <span class="node-title">{{ node.title }}</span>
              <span class="node-meta">
                <span v-if="node.pageType" class="node-chip">{{ pageTypeLabel(node.pageType) }}</span>
                <span class="node-chip">{{ articleStatusText(node.status) }}</span>
                <span
                  v-if="canManage && node.workingVersionStatus === 'IN_REVIEW'"
                  class="node-chip chip-review"
                >待审</span>
                <span
                  v-else-if="canManage && node.workingVersionStatus === 'DRAFT' && node.status === 'PUBLISHED'"
                  class="node-chip chip-draft"
                >有草稿</span>
              </span>
              <span class="node-audience">{{ describeAudiences(node.audiences) }}</span>
            </button>
          </li>
        </ul>
      </section>
    </div>
  </aside>
</template>

<style scoped>
.wiki-tree {
  background: var(--color-surface);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-md);
  padding: 14px;
  display: flex;
  flex-direction: column;
  gap: 10px;
}
.tree-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  flex-wrap: wrap;
}
.tree-header h2 {
  margin: 0;
  font-size: 15px;
  color: var(--color-text-primary);
}
.tree-count {
  font-size: var(--font-size-secondary);
  color: var(--color-text-secondary);
}
.tree-warning {
  margin: 0;
  font-size: var(--font-size-secondary);
  background: var(--color-warning-soft);
  color: var(--color-warning-text);
  border-radius: 6px;
  padding: 6px 8px;
}
.tree-state {
  margin: 8px 0;
  font-size: 13px;
  color: var(--color-text-secondary);
  display: flex;
  align-items: center;
  gap: 8px;
}
.tree-error { color: var(--color-danger-text); }
.tree-groups {
  display: flex;
  flex-direction: column;
  gap: 8px;
  max-height: 680px;
  overflow-y: auto;
}
.tree-group-toggle {
  width: 100%;
  display: flex;
  justify-content: space-between;
  align-items: center;
  border: none;
  background: var(--color-surface-soft);
  border-radius: 6px;
  padding: 6px 8px;
  font-size: 13px;
  font-weight: 600;
  color: var(--color-text-regular);
  cursor: pointer;
}
.tree-group-count {
  font-size: var(--font-size-secondary);
  color: var(--color-text-secondary);
}
.tree-node-list {
  list-style: none;
  margin: 4px 0 0;
  padding: 0;
  display: flex;
  flex-direction: column;
  gap: 4px;
}
.tree-node-btn {
  width: 100%;
  text-align: left;
  border: 1px solid transparent;
  background: transparent;
  border-radius: var(--radius-sm);
  padding: 7px 9px;
  cursor: pointer;
  display: flex;
  flex-direction: column;
  gap: 4px;
}
.tree-node-btn:hover {
  background: var(--color-surface-soft);
}
.tree-node-btn.active {
  background: var(--color-brand-50);
  border-color: var(--color-brand-200);
}
.node-title {
  font-size: 13px;
  font-weight: 600;
  color: var(--color-text-primary);
}
.node-meta {
  display: flex;
  flex-wrap: wrap;
  gap: 4px;
}
.node-chip {
  font-size: var(--font-size-secondary);
  padding: 1px 6px;
  border-radius: 4px;
  background: var(--color-surface-soft);
  color: var(--color-text-regular);
}
.chip-review { background: var(--color-warning-soft); color: var(--color-warning-text); }
.chip-draft { background: var(--color-info-soft); color: var(--color-brand-700); }
.node-audience {
  font-size: var(--font-size-secondary);
  color: var(--color-text-secondary);
}
</style>
