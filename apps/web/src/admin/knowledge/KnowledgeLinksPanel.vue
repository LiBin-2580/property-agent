<script setup lang="ts">
import { computed, reactive, ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  approveKnowledgeArticleLink,
  createKnowledgeArticleLink,
  deleteKnowledgeArticleLink,
  listKnowledgeArticleLinks,
  rejectKnowledgeArticleLink,
  type KnowledgeLinkItem,
  type KnowledgeLinkRelation,
  type KnowledgeTreeNode,
} from '@property-agent/api-client'
import { errorMessage, isUserCancellation, problemCode, requireApiData } from '@/shared/api/errors'
import { articleStatusText } from './knowledgeWikiMeta'

const props = defineProps<{
  articleId: string
  canManage: boolean
  availableTargets: KnowledgeTreeNode[]
}>()

const emit = defineEmits<{
  (e: 'navigate', articleId: string): void
}>()

const loading = ref(false)
const error = ref('')
const outgoing = ref<KnowledgeLinkItem[]>([])
const incoming = ref<KnowledgeLinkItem[]>([])
const submitting = ref(false)
const busyLinkId = ref('')
let requestSeq = 0

const form = reactive<{ toArticleId: string; relation: KnowledgeLinkRelation; label: string }>({
  toArticleId: '',
  relation: 'RELATED',
  label: '',
})

const selectableTargets = computed(() =>
  props.availableTargets.filter((node) => node.id !== props.articleId),
)

const RELATION_OPTIONS: Array<{ value: KnowledgeLinkRelation; label: string }> = [
  { value: 'RELATED', label: '相关关联（RELATED）' },
  { value: 'PREREQUISITE', label: '前置背景（PREREQUISITE：本页依赖目标页）' },
  { value: 'SUPERSEDES', label: '替代旧版（SUPERSEDES：本页替代目标旧页）' },
  { value: 'SEE_ALSO', label: '延伸阅读（SEE_ALSO）' },
]

function outgoingRelationText(relation: KnowledgeLinkRelation): string {
  switch (relation) {
    case 'SUPERSEDES': return '替代了 →'
    case 'PREREQUISITE': return '前置依赖 →'
    case 'SEE_ALSO': return '延伸阅读 →'
    default: return '相关关联 →'
  }
}

function incomingRelationText(relation: KnowledgeLinkRelation): string {
  switch (relation) {
    case 'SUPERSEDES': return '← 已被替代'
    case 'PREREQUISITE': return '← 被作为前置'
    case 'SEE_ALSO': return '← 延伸反链'
    default: return '← 相关反链'
  }
}

function linkStatusText(status: KnowledgeLinkItem['status']): string {
  if (status === 'PROPOSED') return '待审提案'
  if (status === 'REJECTED') return '已拒绝'
  return '已生效'
}

async function loadLinks(): Promise<void> {
  if (!props.articleId) return
  const seq = ++requestSeq
  loading.value = true
  error.value = ''
  try {
    const data = requireApiData(
      await listKnowledgeArticleLinks({ path: { articleId: props.articleId }, throwOnError: false }),
      '加载双向链接失败',
    )
    if (seq !== requestSeq) return
    outgoing.value = data.outgoing ?? []
    incoming.value = data.incoming ?? []
  } catch (err) {
    if (seq !== requestSeq) return
    error.value = errorMessage(err, '加载双向链接失败，请重试')
  } finally {
    if (seq === requestSeq) loading.value = false
  }
}

async function addLink(): Promise<void> {
  if (!props.canManage || submitting.value) return
  if (!form.toArticleId) {
    ElMessage.warning('请选择目标知识页')
    return
  }
  submitting.value = true
  try {
    requireApiData(await createKnowledgeArticleLink({
      path: { articleId: props.articleId },
      body: {
        toArticleId: form.toArticleId,
        relation: form.relation,
        label: form.label.trim() || null,
      },
      throwOnError: false,
    }), '创建链接失败')
    ElMessage.success('链接已添加并生效')
    form.toArticleId = ''
    form.label = ''
    await loadLinks()
  } catch (err) {
    const code = problemCode(err)
    if (code === 'LINK_CYCLE_CONFLICT') {
      ElMessage.error('该关系会形成循环依赖（如 A→B→A），已被服务端拒绝')
    } else if (code === 'LINK_ALREADY_EXISTS') {
      ElMessage.warning('相同方向的知识页关系已存在')
    } else {
      ElMessage.error(errorMessage(err, '创建链接失败，请重试'))
    }
  } finally {
    submitting.value = false
  }
}

async function approve(item: KnowledgeLinkItem): Promise<void> {
  busyLinkId.value = item.id
  try {
    const res = await approveKnowledgeArticleLink({
      path: { articleId: props.articleId, linkId: item.id },
      throwOnError: false,
    })
    if (res.error) throw res.error
    ElMessage.success('提案链接已批准生效')
    await loadLinks()
  } catch (err) {
    const code = problemCode(err)
    ElMessage.error(code === 'LINK_CYCLE_CONFLICT'
      ? '批准该链接将导致循环依赖，已被拦截'
      : errorMessage(err, '批准失败，请重试'))
  } finally {
    busyLinkId.value = ''
  }
}

async function reject(item: KnowledgeLinkItem): Promise<void> {
  busyLinkId.value = item.id
  try {
    const res = await rejectKnowledgeArticleLink({
      path: { articleId: props.articleId, linkId: item.id },
      throwOnError: false,
    })
    if (res.error) throw res.error
    ElMessage.success('提案链接已拒绝（已留痕防止重复建议）')
    await loadLinks()
  } catch (err) {
    ElMessage.error(errorMessage(err, '拒绝失败，请重试'))
  } finally {
    busyLinkId.value = ''
  }
}

async function remove(item: KnowledgeLinkItem): Promise<void> {
  try {
    await ElMessageBox.confirm(`确定移除与「${item.peer.title}」的链接？移除记录将写入审计。`, '移除链接', {
      type: 'warning',
    })
    busyLinkId.value = item.id
    const res = await deleteKnowledgeArticleLink({
      path: { articleId: props.articleId, linkId: item.id },
      throwOnError: false,
    })
    if (res.error) throw res.error
    ElMessage.success('链接已移除')
    await loadLinks()
  } catch (err) {
    if (isUserCancellation(err)) return
    ElMessage.error(errorMessage(err, '移除失败，请重试'))
  } finally {
    busyLinkId.value = ''
  }
}

watch(() => props.articleId, () => { void loadLinks() }, { immediate: true })
</script>

<template>
  <div class="links-panel" data-testid="knowledge-links-panel">
    <form v-if="canManage" class="link-create-form" @submit.prevent="addLink">
      <el-select v-model="form.relation" size="small" class="link-relation-select">
        <el-option v-for="opt in RELATION_OPTIONS" :key="opt.value" :label="opt.label" :value="opt.value" />
      </el-select>
      <el-select v-model="form.toArticleId" filterable clearable size="small" placeholder="选择目标知识页" class="link-target-select">
        <el-option
          v-for="target in selectableTargets"
          :key="target.id"
          :label="`${target.title}（${articleStatusText(target.status)}）`"
          :value="target.id"
        />
      </el-select>
      <el-input v-model="form.label" size="small" maxlength="200" placeholder="可选关系说明" class="link-label-input" />
      <el-button type="primary" size="small" native-type="submit" :loading="submitting">新增链接</el-button>
    </form>

    <p v-if="loading" class="links-state">正在加载双向链接…</p>
    <div v-else-if="error" class="links-state links-error">
      <span>{{ error }}</span>
      <el-button size="small" @click="loadLinks">重试</el-button>
    </div>

    <div v-else class="links-columns">
      <section class="links-col">
        <h3>出链（本页指向他页 · {{ outgoing.length }}）</h3>
        <p v-if="!outgoing.length" class="links-empty">暂无出链。</p>
        <ul v-else class="links-list">
          <li v-for="item in outgoing" :key="item.id" class="link-item">
            <div class="link-main">
              <span class="link-rel">{{ outgoingRelationText(item.relation) }}</span>
              <button type="button" class="link-peer-btn" @click="emit('navigate', item.peer.id)">
                {{ item.peer.title }}
              </button>
              <el-tag size="small" :type="item.status === 'ACTIVE' ? 'success' : item.status === 'PROPOSED' ? 'warning' : 'info'">
                {{ linkStatusText(item.status) }}
              </el-tag>
              <span v-if="item.label" class="link-label">{{ item.label }}</span>
            </div>
            <div v-if="canManage" class="link-actions">
              <el-button v-if="item.status === 'PROPOSED'" size="small" type="success" link :loading="busyLinkId === item.id" @click="approve(item)">批准</el-button>
              <el-button v-if="item.status === 'PROPOSED'" size="small" type="warning" link :loading="busyLinkId === item.id" @click="reject(item)">拒绝</el-button>
              <el-button v-if="item.status === 'ACTIVE'" size="small" type="danger" link :loading="busyLinkId === item.id" @click="remove(item)">移除</el-button>
            </div>
          </li>
        </ul>
      </section>

      <section class="links-col">
        <h3>入向反链（他页指向本页 · {{ incoming.length }}）</h3>
        <p v-if="!incoming.length" class="links-empty">暂无反链。</p>
        <ul v-else class="links-list">
          <li v-for="item in incoming" :key="item.id" class="link-item">
            <div class="link-main">
              <span class="link-rel">{{ incomingRelationText(item.relation) }}</span>
              <button type="button" class="link-peer-btn" @click="emit('navigate', item.peer.id)">
                {{ item.peer.title }}
              </button>
              <el-tag size="small" :type="item.status === 'ACTIVE' ? 'success' : item.status === 'PROPOSED' ? 'warning' : 'info'">
                {{ linkStatusText(item.status) }}
              </el-tag>
              <span v-if="item.label" class="link-label">{{ item.label }}</span>
            </div>
            <div v-if="canManage" class="link-actions">
              <el-button v-if="item.status === 'PROPOSED'" size="small" type="success" link :loading="busyLinkId === item.id" @click="approve(item)">批准</el-button>
              <el-button v-if="item.status === 'PROPOSED'" size="small" type="warning" link :loading="busyLinkId === item.id" @click="reject(item)">拒绝</el-button>
              <el-button v-if="item.status === 'ACTIVE'" size="small" type="danger" link :loading="busyLinkId === item.id" @click="remove(item)">移除</el-button>
            </div>
          </li>
        </ul>
      </section>
    </div>
  </div>
</template>

<style scoped>
.links-panel { display: flex; flex-direction: column; gap: 12px; }
.link-create-form { display: flex; flex-wrap: wrap; gap: 8px; align-items: center; padding: 10px; background: var(--color-surface-soft); border-radius: var(--radius-sm); }
.link-relation-select { width: 240px; }
.link-target-select { min-width: 220px; flex: 1; }
.link-label-input { width: 180px; }
.links-state { color: var(--color-text-secondary); font-size: 13px; display: flex; gap: 8px; align-items: center; }
.links-error { color: var(--color-danger-text); }
.links-columns { display: grid; grid-template-columns: 1fr 1fr; gap: 12px; }
.links-col { border: 1px solid var(--color-border); border-radius: var(--radius-sm); padding: 10px; }
.links-col h3 { margin: 0 0 8px; font-size: var(--font-size-body); color: var(--color-text-primary); }
.links-empty { margin: 4px 0; font-size: 13px; color: var(--color-text-secondary); }
.links-list { list-style: none; margin: 0; padding: 0; display: flex; flex-direction: column; gap: 8px; }
.link-item { display: flex; justify-content: space-between; align-items: center; gap: 8px; padding: 6px 8px; background: var(--color-surface-soft); border-radius: 6px; }
.link-main { display: flex; flex-wrap: wrap; align-items: center; gap: 6px; font-size: 13px; }
.link-rel { font-weight: 600; color: var(--color-ai-600); }
.link-peer-btn { border: none; background: none; padding: 0; color: var(--color-brand-600); cursor: pointer; font-weight: 600; text-decoration: underline; }
.link-label { font-size: var(--font-size-secondary); color: var(--color-text-secondary); }
.link-actions { display: flex; gap: 4px; flex-shrink: 0; }
@media (max-width: 900px) { .links-columns { grid-template-columns: 1fr; } }
</style>
