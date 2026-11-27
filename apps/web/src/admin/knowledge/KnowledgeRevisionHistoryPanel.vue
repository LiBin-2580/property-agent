<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  getKnowledgeArticleRevision,
  listKnowledgeArticleRevisions,
  rollbackKnowledgeArticleRevision,
  type KnowledgeRevisionDetailResponse,
  type KnowledgeRevisionHistoryItem,
} from '@property-agent/api-client'
import { errorMessage, isUserCancellation, problemCode, requireApiData } from '@/shared/api/errors'
import KnowledgeDiffViewer from './KnowledgeDiffViewer.vue'
import { revisionStatusTag, revisionStatusText } from './knowledgeWikiMeta'

const props = defineProps<{
  articleId: string
}>()

const emit = defineEmits<{
  (e: 'rolled-back'): void
}>()

const loading = ref(false)
const error = ref('')
const revisions = ref<KnowledgeRevisionHistoryItem[]>([])
const baseRevisionId = ref('')
const compareRevisionId = ref('')
const diffLoading = ref(false)
const diffError = ref('')
const baseDetail = ref<KnowledgeRevisionDetailResponse | null>(null)
const compareDetail = ref<KnowledgeRevisionDetailResponse | null>(null)
const rollingBackId = ref('')
let listSeq = 0
let diffSeq = 0

function sourceKindLabel(kind: KnowledgeRevisionHistoryItem['sourceKind']): string {
  switch (kind) {
    case 'IMPORT': return '文档导入'
    case 'LLM_DRAFT': return 'AI 编译提案'
    case 'ROLLBACK': return '历史回滚'
    default: return '手工编辑'
  }
}

const baseLabel = computed(() =>
  baseDetail.value ? `v${baseDetail.value.revisionNo}（${revisionStatusText(baseDetail.value.status)}）` : '基准版本',
)
const compareLabel = computed(() =>
  compareDetail.value ? `v${compareDetail.value.revisionNo}（${revisionStatusText(compareDetail.value.status)}）` : '对比版本',
)

async function loadRevisions(): Promise<void> {
  if (!props.articleId) return
  const seq = ++listSeq
  loading.value = true
  error.value = ''
  revisions.value = []
  baseDetail.value = null
  compareDetail.value = null
  try {
    const data = requireApiData(
      await listKnowledgeArticleRevisions({ path: { articleId: props.articleId }, throwOnError: false }),
      '加载修订版历史失败',
    )
    if (seq !== listSeq) return
    revisions.value = data
    const latest = data[0]
    const previous = data[1]
    if (latest && previous) {
      compareRevisionId.value = latest.id
      baseRevisionId.value = previous.id
      await loadDiffPair()
    } else if (latest) {
      compareRevisionId.value = latest.id
      baseRevisionId.value = latest.id
      await loadDiffPair()
    } else {
      baseRevisionId.value = ''
      compareRevisionId.value = ''
    }
  } catch (err) {
    if (seq !== listSeq) return
    error.value = errorMessage(err, '加载修订版历史失败，请重试')
  } finally {
    if (seq === listSeq) loading.value = false
  }
}

async function loadDiffPair(): Promise<void> {
  if (!props.articleId || !baseRevisionId.value || !compareRevisionId.value) return
  const seq = ++diffSeq
  diffLoading.value = true
  diffError.value = ''
  try {
    const [leftRes, rightRes] = await Promise.all([
      getKnowledgeArticleRevision({
        path: { articleId: props.articleId, revisionId: baseRevisionId.value },
        throwOnError: false,
      }),
      baseRevisionId.value === compareRevisionId.value
        ? Promise.resolve(null)
        : getKnowledgeArticleRevision({
            path: { articleId: props.articleId, revisionId: compareRevisionId.value },
            throwOnError: false,
          }),
    ])
    if (seq !== diffSeq) return
    const left = requireApiData(leftRes, '读取基准修订版失败')
    const right = rightRes ? requireApiData(rightRes, '读取对比修订版失败') : left
    baseDetail.value = left
    compareDetail.value = right
  } catch (err) {
    if (seq !== diffSeq) return
    diffError.value = errorMessage(err, '读取修订版对比内容失败，请重试')
  } finally {
    if (seq === diffSeq) diffLoading.value = false
  }
}

async function confirmRollback(item: KnowledgeRevisionHistoryItem, mode: 'PUBLISH' | 'DRAFT'): Promise<void> {
  if (rollingBackId.value) return
  const actionText = mode === 'PUBLISH' ? '回滚并立即发布' : '基于此版本生成草稿'
  let reason: string
  try {
    const result = await ElMessageBox.prompt(
      `确定以历史修订版 v${item.revisionNo}（${item.title}）执行「${actionText}」？\n`
      + '说明：仅恢复内容、章节与历史引用，保持当前受众/slug/页面类型不变；若当前存在活跃草稿或待审修订版会被阻断。',
      actionText,
      {
        type: 'warning',
        inputPlaceholder: '回滚原因（可选，最长 300 字，写入审计）',
        confirmButtonText: actionText,
        cancelButtonText: '取消',
      },
    )
    reason = result.value.trim()
  } catch (err) {
    if (isUserCancellation(err)) return
    return
  }

  rollingBackId.value = item.id
  try {
    requireApiData(await rollbackKnowledgeArticleRevision({
      path: { articleId: props.articleId, revisionId: item.id },
      body: { mode, reason: reason || null },
      throwOnError: false,
    }), '回滚操作失败')
    ElMessage.success(mode === 'PUBLISH'
      ? `已回滚至 v${item.revisionNo} 并生成新发布修订版`
      : `已基于 v${item.revisionNo} 生成 ROLLBACK 工作草稿`)
    await loadRevisions()
    emit('rolled-back')
  } catch (err) {
    const code = problemCode(err)
    if (code === 'WORKING_REVISION_EXISTS') {
      ElMessage.warning('当前存在活跃草稿或待审修订版，请先发布、审核或丢弃后再回滚')
    } else if (code === 'INVALID_ROLLBACK_TARGET') {
      ElMessage.warning('仅支持对历史已替代（SUPERSEDED）修订版执行回滚')
    } else {
      ElMessage.error(errorMessage(err, '回滚失败，请重试'))
    }
  } finally {
    rollingBackId.value = ''
  }
}

watch(() => props.articleId, () => { void loadRevisions() }, { immediate: true })
</script>

<template>
  <div class="history-panel" data-testid="knowledge-revision-history">
    <p v-if="loading" class="history-state">正在加载修订版历史…</p>
    <div v-else-if="error" class="history-state history-error">
      <span>{{ error }}</span>
      <el-button size="small" @click="loadRevisions">重试</el-button>
    </div>
    <p v-else-if="!revisions.length" class="history-state">暂无修订版历史。</p>

    <template v-else>
      <div class="diff-selector">
        <span>段落级 Diff 对比：</span>
        <el-select v-model="baseRevisionId" size="small" class="rev-select" @change="loadDiffPair">
          <el-option
            v-for="rev in revisions"
            :key="`base-${rev.id}`"
            :label="`v${rev.revisionNo} · ${revisionStatusText(rev.status)} · ${rev.title}`"
            :value="rev.id"
          />
        </el-select>
        <span>→</span>
        <el-select v-model="compareRevisionId" size="small" class="rev-select" @change="loadDiffPair">
          <el-option
            v-for="rev in revisions"
            :key="`cmp-${rev.id}`"
            :label="`v${rev.revisionNo} · ${revisionStatusText(rev.status)} · ${rev.title}`"
            :value="rev.id"
          />
        </el-select>
      </div>

      <p v-if="diffLoading" class="history-state">正在加载版本对比…</p>
      <p v-else-if="diffError" class="history-state history-error">{{ diffError }}</p>
      <KnowledgeDiffViewer
        v-else-if="baseDetail && compareDetail"
        :before-label="baseLabel"
        :after-label="compareLabel"
        :before-content="baseDetail.contentMd"
        :after-content="compareDetail.contentMd"
      />

      <div class="revision-list">
        <h3>修订版时间线（共 {{ revisions.length }} 版）</h3>
        <ul>
          <li v-for="rev in revisions" :key="rev.id" class="revision-row">
            <div class="rev-meta">
              <strong>v{{ rev.revisionNo }}</strong>
              <el-tag size="small" :type="revisionStatusTag(rev.status)">{{ revisionStatusText(rev.status) }}</el-tag>
              <span class="rev-kind">{{ sourceKindLabel(rev.sourceKind) }}</span>
              <span class="rev-title">{{ rev.title }}</span>
              <span v-if="rev.rejectReason" class="rev-reason">退回原因：{{ rev.rejectReason }}</span>
            </div>
            <div class="rev-actions">
              <el-button
                v-if="rev.status === 'SUPERSEDED'"
                size="small"
                type="primary"
                :loading="rollingBackId === rev.id"
                @click="confirmRollback(rev, 'PUBLISH')"
              >
                回滚并发布
              </el-button>
              <el-button
                v-if="rev.status === 'SUPERSEDED'"
                size="small"
                :loading="rollingBackId === rev.id"
                @click="confirmRollback(rev, 'DRAFT')"
              >
                回滚为草稿
              </el-button>
            </div>
          </li>
        </ul>
      </div>
    </template>
  </div>
</template>

<style scoped>
.history-panel { display: flex; flex-direction: column; gap: 14px; }
.history-state { font-size: 13px; color: var(--color-text-secondary); display: flex; align-items: center; gap: 8px; }
.history-error { color: var(--color-danger-text); }
.diff-selector { display: flex; flex-wrap: wrap; align-items: center; gap: 8px; font-size: 13px; padding: 10px; background: var(--color-surface-soft); border-radius: var(--radius-sm); }
.rev-select { width: 220px; }
.revision-list h3 { margin: 0 0 8px; font-size: var(--font-size-body); color: var(--color-text-primary); }
.revision-list ul { list-style: none; margin: 0; padding: 0; display: flex; flex-direction: column; gap: 8px; }
.revision-row { display: flex; justify-content: space-between; align-items: center; gap: 10px; padding: 8px 10px; border: 1px solid var(--color-border); border-radius: var(--radius-sm); flex-wrap: wrap; }
.rev-meta { display: flex; flex-wrap: wrap; align-items: center; gap: 8px; font-size: 13px; }
.rev-kind { font-size: var(--font-size-secondary); color: var(--color-text-regular); background: var(--color-surface-soft); padding: 1px 6px; border-radius: 4px; }
.rev-title { font-weight: 500; color: var(--color-text-primary); }
.rev-reason { font-size: var(--font-size-secondary); color: var(--color-warning-text); }
.rev-actions { display: flex; gap: 6px; }
</style>
