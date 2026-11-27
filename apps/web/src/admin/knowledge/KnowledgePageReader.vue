<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import type { KnowledgeArticleResponse, KnowledgeTreeNode } from '@property-agent/api-client'
import SafeMarkdownView from './SafeMarkdownView.vue'
import KnowledgeLinksPanel from './KnowledgeLinksPanel.vue'
import KnowledgeRevisionHistoryPanel from './KnowledgeRevisionHistoryPanel.vue'
import { splitMarkdownSections } from './sectionSplitter'
import {
  articleRevisionStatus,
  articleStatusTag,
  articleStatusText,
  describeAudiences,
  pageTypeLabel,
  revisionStatusTag,
  revisionStatusText,
} from './knowledgeWikiMeta'
import { canPublishFromList } from './knowledgeEditor'

const props = defineProps<{
  article: KnowledgeArticleResponse | null
  loading: boolean
  error: string
  canManage: boolean
  treeNodes: KnowledgeTreeNode[]
}>()

const emit = defineEmits<{
  (e: 'retry'): void
  (e: 'edit', article: KnowledgeArticleResponse): void
  (e: 'review', articleId: string): void
  (e: 'publish', article: KnowledgeArticleResponse): void
  (e: 'disable', article: KnowledgeArticleResponse): void
  (e: 'navigate', articleId: string): void
  (e: 'rolled-back'): void
}>()

const activeTab = ref<'content' | 'links' | 'history'>('content')
const readerBodyEl = ref<InstanceType<typeof window.HTMLElement> | null>(null)
const split = computed(() => splitMarkdownSections(props.article?.content ?? ''))

function scrollToSection(anchor: string): void {
  const target = readerBodyEl.value?.querySelector(`[data-section-anchor="${anchor}"]`)
  if (target && typeof target.scrollIntoView === 'function') {
    target.scrollIntoView({ behavior: 'smooth', block: 'start' })
  }
}

watch(() => props.article?.id, () => {
  if (!props.canManage && activeTab.value === 'history') {
    activeTab.value = 'content'
  }
})
</script>

<template>
  <section class="page-reader" data-testid="knowledge-page-reader">
    <p v-if="loading" class="reader-state">正在加载知识页详情…</p>
    <div v-else-if="error" class="reader-state reader-error">
      <span>{{ error }}</span>
      <el-button size="small" @click="emit('retry')">重试</el-button>
    </div>
    <div v-else-if="!article" class="reader-empty">
      <p>从左侧目录树选择一篇知识页查看正文、实时章节结构与双向链接。</p>
    </div>

    <template v-else>
      <header class="reader-header">
        <div class="reader-title-block">
          <div class="reader-title-row">
            <h2>{{ article.title }}</h2>
            <el-tag :type="articleStatusTag(article.status)" size="small">{{ articleStatusText(article.status) }}</el-tag>
            <el-tag v-if="article.pageType" type="info" size="small">{{ pageTypeLabel(article.pageType) }}</el-tag>
            <el-tag v-if="canManage" :type="revisionStatusTag(articleRevisionStatus(article))" size="small">
              {{ revisionStatusText(articleRevisionStatus(article)) }}
            </el-tag>
          </div>
          <div class="reader-meta">
            <span>分类：{{ article.category || '未分类' }}</span>
            <span v-if="article.slug">标识：<code>{{ article.slug }}</code></span>
            <span>受众：{{ describeAudiences(article.audiences).join('、') || '—' }}</span>
            <span>乐观锁版本：v{{ article.version }}</span>
          </div>
          <p v-if="article.summary" class="reader-summary">摘要：{{ article.summary }}</p>
        </div>

        <div v-if="canManage" class="reader-actions">
          <el-button size="small" @click="emit('edit', article)">编辑</el-button>
          <el-button
            v-if="article.workingVersionStatus === 'IN_REVIEW'"
            size="small"
            type="primary"
            plain
            @click="emit('review', article.id)"
          >
            审核待审
          </el-button>
          <el-button
            v-if="canPublishFromList(article)"
            size="small"
            type="success"
            plain
            @click="emit('publish', article)"
          >
            发布
          </el-button>
          <el-button
            v-if="article.status === 'PUBLISHED'"
            size="small"
            type="danger"
            plain
            @click="emit('disable', article)"
          >
            停用
          </el-button>
        </div>
      </header>

      <el-tabs v-model="activeTab" class="reader-tabs">
        <el-tab-pane label="正文与章节结构" name="content">
          <div class="reader-content-grid">
            <div ref="readerBodyEl" class="reader-body">
              <template v-if="split.sections.length">
                <section
                  v-for="sec in split.sections"
                  :key="sec.anchor"
                  :data-section-anchor="sec.anchor"
                  class="reader-section-block"
                >
                  <SafeMarkdownView :content="sec.content" />
                </section>
              </template>
              <SafeMarkdownView v-else :content="article.content" />
            </div>
            <aside class="reader-toc" aria-label="章节切分结构">
              <h3>章节切分（{{ split.sections.length }} 节）</h3>
              <p v-if="!split.sections.length" class="toc-empty">暂无章节。</p>
              <ol v-else class="toc-list">
                <li v-for="sec in split.sections" :key="sec.anchor">
                  <button type="button" class="toc-jump-btn" @click="scrollToSection(sec.anchor)">
                    <span class="toc-anchor">{{ sec.anchor }}</span>
                    <span class="toc-title">{{ sec.headingPath.join(' / ') || '无标题正文块' }}</span>
                    <span class="toc-chars">{{ sec.charCount }} 字</span>
                  </button>
                </li>
              </ol>
            </aside>
          </div>
        </el-tab-pane>

        <el-tab-pane label="双向链接" name="links">
          <KnowledgeLinksPanel
            :article-id="article.id"
            :can-manage="canManage"
            :available-targets="treeNodes"
            @navigate="(id) => emit('navigate', id)"
          />
        </el-tab-pane>

        <el-tab-pane v-if="canManage" label="修订版历史与回滚" name="history">
          <KnowledgeRevisionHistoryPanel
            :article-id="article.id"
            @rolled-back="emit('rolled-back')"
          />
        </el-tab-pane>
      </el-tabs>
    </template>
  </section>
</template>

<style scoped>
.page-reader {
  background: var(--color-surface);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-md);
  padding: var(--spacing-4);
  min-height: 420px;
}
.reader-state,
.reader-empty {
  color: var(--color-text-secondary);
  font-size: 13px;
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 20px 0;
}
.reader-error { color: var(--color-danger-text); }
.reader-header {
  display: flex;
  justify-content: space-between;
  align-items: flex-start;
  gap: 12px;
  flex-wrap: wrap;
  padding-bottom: 12px;
  border-bottom: 1px solid var(--color-border);
}
.reader-title-block { display: flex; flex-direction: column; gap: 6px; }
.reader-title-row { display: flex; flex-wrap: wrap; align-items: center; gap: 8px; }
.reader-title-row h2 { margin: 0; font-size: 18px; color: var(--color-text-primary); }
.reader-meta { display: flex; flex-wrap: wrap; gap: 12px; font-size: var(--font-size-secondary); color: var(--color-text-secondary); }
.reader-summary { margin: 0; font-size: 13px; color: var(--color-text-regular); }
.reader-actions { display: flex; flex-wrap: wrap; gap: 6px; }
.reader-content-grid {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 260px;
  gap: 16px;
  align-items: start;
}
.reader-body {
  padding: 4px 0;
}
.reader-toc {
  background: var(--color-surface-soft);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-sm);
  padding: 10px;
}
.reader-toc h3 { margin: 0 0 8px; font-size: 13px; color: var(--color-text-primary); }
.toc-empty { margin: 0; font-size: var(--font-size-secondary); color: var(--color-text-secondary); }
.toc-list { list-style: none; margin: 0; padding: 0; display: flex; flex-direction: column; gap: 6px; font-size: var(--font-size-secondary); }
.toc-jump-btn { width: 100%; border: 1px solid transparent; text-align: left; display: flex; flex-direction: column; gap: 2px; padding: 6px 8px; background: var(--color-surface); border-radius: var(--radius-sm); cursor: pointer; }
.toc-jump-btn:hover { border-color: var(--color-brand-200); background: var(--color-brand-50); }
.toc-anchor { color: var(--color-brand-700); font-family: monospace; font-size: var(--font-size-secondary); }
.toc-title { color: var(--color-text-primary); font-weight: 500; }
.toc-chars { color: var(--color-text-secondary); font-size: var(--font-size-secondary); }
@media (max-width: 1024px) {
  .reader-content-grid { grid-template-columns: 1fr; }
}
</style>
