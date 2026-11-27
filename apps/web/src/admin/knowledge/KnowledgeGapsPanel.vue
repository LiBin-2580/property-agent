<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  createKnowledgeCurationJob,
  ignoreKnowledgeGap,
  listKnowledgeGaps,
  reopenKnowledgeGap,
  resolveKnowledgeGap,
  type KnowledgeAudienceType,
  type KnowledgeCurationJobResponse,
  type KnowledgeGapItem,
  type KnowledgeTreeNode,
} from '@property-agent/api-client'
import { errorMessage, isUserCancellation, problemCode, requireApiData } from '@/shared/api/errors'

const props = defineProps<{
  publishedTargets: KnowledgeTreeNode[]
  outboundEnabled: boolean
}>()

const emit = defineEmits<{
  (e: 'manual-draft', gap: KnowledgeGapItem): void
  (e: 'job-created', job: KnowledgeCurationJobResponse): void
  (e: 'open-review', articleId: string): void
  (e: 'open-outbound'): void
}>()

const loading = ref(false)
const error = ref('')
const items = ref<KnowledgeGapItem[]>([])
const total = ref(0)
const page = ref(1)
const limit = 20
const busyGapId = ref('')
const selectedIds = ref<string[]>([])
let loadSeq = 0

const filters = reactive<{
  status: 'OPEN' | 'RESOLVED' | 'IGNORED' | 'ARCHIVED' | 'ALL'
  audience: KnowledgeAudienceType | ''
  keyword: string
}>({
  status: 'OPEN',
  audience: '',
  keyword: '',
})

const gapToFaqVisible = ref(false)
const gapToFaqSubmitting = ref(false)
const gapToFaqForm = reactive({
  managerGuidance: '',
  targetArticleId: '',
})

const resolveDialogVisible = ref(false)
const resolvingGap = ref<KnowledgeGapItem | null>(null)
const resolveArticleId = ref('')
const resolveSubmitting = ref(false)

const selectedGaps = computed(() => items.value.filter((g) => selectedIds.value.includes(g.id)))
const canTriggerGapToFaq = computed(() => {
  if (!selectedGaps.value.length || selectedGaps.value.length > 10) return false
  if (selectedGaps.value.some((g) => g.status !== 'OPEN')) return false
  const audiences = new Set(selectedGaps.value.map((g) => g.audience))
  return audiences.size === 1
})

function gapStatusLabel(status: KnowledgeGapItem['status']): string {
  switch (status) {
    case 'RESOLVED': return '已解决'
    case 'IGNORED': return '已忽略'
    case 'ARCHIVED': return '已归档'
    default: return '待处理'
  }
}

function audienceLabel(audience: KnowledgeAudienceType): string {
  switch (audience) {
    case 'OWNER': return '业主（OWNER）'
    case 'STAFF': return '内部员工（STAFF）'
    case 'REPAIR': return '维修团队（REPAIR）'
    case 'COLLECTION': return '催缴团队（COLLECTION）'
    default: return audience
  }
}

async function loadGaps(): Promise<void> {
  const seq = ++loadSeq
  loading.value = true
  error.value = ''
  try {
    const data = requireApiData(await listKnowledgeGaps({
      query: {
        status: filters.status,
        audience: filters.audience || undefined,
        keyword: filters.keyword.trim() || undefined,
        offset: (page.value - 1) * limit,
        limit,
      },
      throwOnError: false,
    }), '加载知识缺口失败')
    if (seq !== loadSeq) return
    items.value = data.items ?? []
    total.value = data.total ?? 0
    selectedIds.value = []
  } catch (err) {
    if (seq !== loadSeq) return
    error.value = errorMessage(err, '加载知识缺口失败，请重试')
  } finally {
    if (seq === loadSeq) loading.value = false
  }
}

function goToGapPage(nextPage: number): void {
  page.value = nextPage
  void loadGaps()
}

function searchGaps(): void {
  page.value = 1
  void loadGaps()
}

function toggleSelect(gapId: string, checked: boolean): void {
  if (checked) {
    if (!selectedIds.value.includes(gapId)) {
      selectedIds.value = [...selectedIds.value, gapId]
    }
  } else {
    selectedIds.value = selectedIds.value.filter((id) => id !== gapId)
  }
}

function openGapToFaqDialog(): void {
  if (!props.outboundEnabled) {
    ElMessage.warning('策展外发开关未开启，请先开启外发开关，或点击行内「手工转草稿」兜底')
    emit('open-outbound')
    return
  }
  if (!canTriggerGapToFaq.value) {
    ElMessage.warning('请勾选 1～10 条相同受众的待处理（OPEN）缺口')
    return
  }
  gapToFaqForm.managerGuidance = ''
  gapToFaqForm.targetArticleId = ''
  gapToFaqVisible.value = true
}

async function submitGapToFaq(): Promise<void> {
  if (gapToFaqSubmitting.value) return
  if (!gapToFaqForm.managerGuidance.trim()) {
    ElMessage.warning('请填写物业经理权威答复要点（防模型编造政策）')
    return
  }
  gapToFaqSubmitting.value = true
  try {
    const job = requireApiData(await createKnowledgeCurationJob({
      headers: { 'Idempotency-Key': globalThis.crypto.randomUUID() },
      body: {
        jobType: 'GAP_TO_FAQ',
        gapIds: selectedGaps.value.map((g) => g.id),
        managerGuidance: gapToFaqForm.managerGuidance.trim(),
        targetArticleId: gapToFaqForm.targetArticleId || null,
      },
      throwOnError: false,
    }), '提交转 FAQ 作业失败')
    gapToFaqVisible.value = false
    ElMessage.success('GAP_TO_FAQ 编译作业已受理；批准发布后将自动标记关联缺口已解决')
    emit('job-created', job)
  } catch (err) {
    const code = problemCode(err)
    if (code === 'EXTERNAL_SEND_DISABLED') {
      ElMessage.warning('策展外发开关未开启，请先开启外发设置')
      emit('open-outbound')
    } else if (code === 'WORKING_REVISION_EXISTS') {
      ElMessage.warning('目标知识页存在活跃工作修订版，请先审核或丢弃')
    } else {
      ElMessage.error(errorMessage(err, '提交 GAP_TO_FAQ 作业失败'))
    }
  } finally {
    gapToFaqSubmitting.value = false
  }
}

async function handleIgnore(gap: KnowledgeGapItem): Promise<void> {
  try {
    await ElMessageBox.confirm('忽略后该指纹再次触发将保持静默，可随时在「已忽略」中手动恢复。确定忽略？', '忽略缺口', {
      type: 'warning',
    })
    busyGapId.value = gap.id
    const res = await ignoreKnowledgeGap({ path: { gapId: gap.id }, throwOnError: false })
    if (res.error) throw res.error
    ElMessage.success('已忽略该缺口')
    await loadGaps()
  } catch (err) {
    if (isUserCancellation(err)) return
    ElMessage.error(errorMessage(err, '忽略失败'))
  } finally {
    busyGapId.value = ''
  }
}

async function handleReopen(gap: KnowledgeGapItem): Promise<void> {
  busyGapId.value = gap.id
  try {
    const res = await reopenKnowledgeGap({ path: { gapId: gap.id }, throwOnError: false })
    if (res.error) throw res.error
    ElMessage.success('已恢复为待处理（OPEN）')
    await loadGaps()
  } catch (err) {
    ElMessage.error(errorMessage(err, '恢复失败'))
  } finally {
    busyGapId.value = ''
  }
}

function openResolveDialog(gap: KnowledgeGapItem): void {
  resolvingGap.value = gap
  resolveArticleId.value = ''
  resolveDialogVisible.value = true
}

async function submitResolve(): Promise<void> {
  if (!resolvingGap.value || !resolveArticleId.value || resolveSubmitting.value) return
  resolveSubmitting.value = true
  try {
    const res = await resolveKnowledgeGap({
      path: { gapId: resolvingGap.value.id },
      body: { articleId: resolveArticleId.value },
      throwOnError: false,
    })
    if (res.error) throw res.error
    resolveDialogVisible.value = false
    ElMessage.success('已关联知识页并标记解决')
    await loadGaps()
  } catch (err) {
    ElMessage.error(errorMessage(err, '关联解决失败'))
  } finally {
    resolveSubmitting.value = false
  }
}

onMounted(() => { void loadGaps() })
</script>

<template>
  <section class="gaps-panel" data-testid="knowledge-gaps-panel">
    <div class="gaps-header">
      <div>
        <h2>脱敏知识缺口中心</h2>
        <p>聚合客服未命中/依据不足转人工的脱敏高频问题；AI 一键转 FAQ 须提供经理权威要点，批准发布时自动关闭缺口。</p>
      </div>
      <div class="gaps-toolbar-actions">
        <el-button type="primary" :disabled="!canTriggerGapToFaq" @click="openGapToFaqDialog">
          AI 一键转 FAQ（已选 {{ selectedIds.length }}）
        </el-button>
      </div>
    </div>

    <form class="gaps-filters" @submit.prevent="searchGaps">
      <el-select v-model="filters.status" size="small" class="gap-filter-select" @change="searchGaps">
        <el-option label="待处理（OPEN）" value="OPEN" />
        <el-option label="已解决（RESOLVED）" value="RESOLVED" />
        <el-option label="已忽略（IGNORED）" value="IGNORED" />
        <el-option label="已归档（ARCHIVED）" value="ARCHIVED" />
        <el-option label="全部状态" value="ALL" />
      </el-select>
      <el-select v-model="filters.audience" clearable size="small" placeholder="全部受众" class="gap-filter-select" @change="searchGaps">
        <el-option label="业主（OWNER）" value="OWNER" />
        <el-option label="内部（STAFF）" value="STAFF" />
        <el-option label="维修（REPAIR）" value="REPAIR" />
        <el-option label="催缴（COLLECTION）" value="COLLECTION" />
      </el-select>
      <el-input v-model="filters.keyword" size="small" clearable placeholder="搜索脱敏问题样本" class="gap-filter-keyword" />
      <el-button size="small" native-type="submit">查询</el-button>
    </form>

    <p v-if="loading" class="gaps-state">正在加载知识缺口…</p>
    <div v-else-if="error" class="gaps-state gaps-error">
      <span>{{ error }}</span>
      <el-button size="small" @click="loadGaps">重试</el-button>
    </div>
    <p v-else-if="!items.length" class="gaps-state">当前条件下暂无知识缺口记录。</p>

    <div v-else class="gaps-list">
      <div v-for="gap in items" :key="gap.id" class="gap-card">
        <div class="gap-main">
          <el-checkbox
            v-if="gap.status === 'OPEN'"
            :model-value="selectedIds.includes(gap.id)"
            @change="(val: unknown) => toggleSelect(gap.id, Boolean(val))"
          />
          <div class="gap-body">
            <div class="gap-question">{{ gap.sampleQuestionRedacted || '（无脱敏样本）' }}</div>
            <div class="gap-meta">
              <el-tag size="small">{{ gapStatusLabel(gap.status) }}</el-tag>
              <span>受众：{{ audienceLabel(gap.audience) }}</span>
              <span>触发：<strong>{{ gap.occurrenceCount }}</strong> 次</span>
              <span v-if="gap.resolvedArticleTitle">已关联：《{{ gap.resolvedArticleTitle }}》</span>
              <button
                v-for="artId in gap.pendingProposalArticleIds"
                :key="artId"
                type="button"
                class="pending-link"
                @click="emit('open-review', artId)"
              >
                已有待审 FAQ 提案（去审核）
              </button>
            </div>
          </div>
        </div>
        <div class="gap-actions">
          <el-button v-if="gap.status === 'OPEN'" size="small" @click="emit('manual-draft', gap)">手工转草稿</el-button>
          <el-button v-if="gap.status === 'OPEN'" size="small" @click="openResolveDialog(gap)">关联已有页</el-button>
          <el-button v-if="gap.status === 'OPEN'" size="small" type="warning" link :loading="busyGapId === gap.id" @click="handleIgnore(gap)">忽略</el-button>
          <el-button v-else size="small" type="primary" link :loading="busyGapId === gap.id" @click="handleReopen(gap)">恢复 OPEN</el-button>
        </div>
      </div>
      <el-pagination
        v-if="total > limit"
        v-model:current-page="page"
        :page-size="limit"
        :total="total"
        layout="total, prev, pager, next"
        class="gaps-pager"
        @current-change="goToGapPage"
      />
    </div>

    <el-dialog v-model="gapToFaqVisible" title="AI 一键转 FAQ（GAP_TO_FAQ）" width="600px">
      <p class="dialog-hint">
        已选 <strong>{{ selectedGaps.length }}</strong> 条同受众缺口。本作业最多生成 1 篇待审 FAQ 提案，批准发布后自动将关联缺口标为已解决。
      </p>
      <el-form label-position="top">
        <el-form-item label="物业经理权威答复要点（必填，防止模型编造小区政策）" required>
          <el-input
            v-model="gapToFaqForm.managerGuidance"
            type="textarea"
            :rows="5"
            maxlength="5000"
            show-word-limit
            placeholder="请填写明确收费标准、办理流程、时限与责任边界等真实口径…"
          />
        </el-form-item>
        <el-form-item label="补充到已有知识页（可选；留空则由 AI 建议新建或匹配 FAQ）">
          <el-select v-model="gapToFaqForm.targetArticleId" clearable filterable placeholder="不指定（新建或自动匹配）" class="gap-full-select">
            <el-option
              v-for="node in publishedTargets"
              :key="node.id"
              :label="`${node.title}（${node.category || '未分类'}）`"
              :value="node.id"
            />
          </el-select>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="gapToFaqVisible = false">取消</el-button>
        <el-button type="primary" :loading="gapToFaqSubmitting" @click="submitGapToFaq">提交 AI 编译</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="resolveDialogVisible" title="关联已有已发布知识页" width="520px">
      <el-select v-model="resolveArticleId" filterable placeholder="选择已发布知识页" class="gap-full-select">
        <el-option
          v-for="node in publishedTargets"
          :key="node.id"
          :label="`${node.title}（${node.category || '未分类'}）`"
          :value="node.id"
        />
      </el-select>
      <template #footer>
        <el-button @click="resolveDialogVisible = false">取消</el-button>
        <el-button type="primary" :disabled="!resolveArticleId" :loading="resolveSubmitting" @click="submitResolve">确认解决</el-button>
      </template>
    </el-dialog>
  </section>
</template>

<style scoped>
.gaps-panel { background: var(--color-surface); border: 1px solid var(--color-border); border-radius: var(--radius-md); padding: var(--spacing-4); display: flex; flex-direction: column; gap: 12px; }
.gaps-header { display: flex; justify-content: space-between; align-items: flex-start; gap: 12px; flex-wrap: wrap; }
.gaps-header h2 { margin: 0 0 4px; font-size: var(--font-size-h3); color: var(--color-text-primary); }
.gaps-header p { margin: 0; font-size: 13px; color: var(--color-text-secondary); }
.gaps-filters { display: flex; flex-wrap: wrap; gap: 8px; align-items: center; }
.gap-filter-select { width: 140px; }
.gap-filter-keyword { width: 220px; }
.gap-full-select { width: 100%; }
.gaps-state { font-size: 13px; color: var(--color-text-secondary); display: flex; gap: 8px; align-items: center; }
.gaps-error { color: var(--color-danger-text); }
.gaps-list { display: flex; flex-direction: column; gap: 8px; }
.gap-card { display: flex; justify-content: space-between; align-items: center; gap: 12px; padding: 10px 12px; border: 1px solid var(--color-border); border-radius: var(--radius-sm); flex-wrap: wrap; }
.gap-main { display: flex; align-items: flex-start; gap: 10px; flex: 1; }
.gap-body { display: flex; flex-direction: column; gap: 4px; }
.gap-question { font-size: var(--font-size-body); font-weight: 600; color: var(--color-text-primary); }
.gap-meta { display: flex; flex-wrap: wrap; gap: 8px; align-items: center; font-size: var(--font-size-secondary); color: var(--color-text-secondary); }
.pending-link { border: none; background: var(--color-warning-soft); color: var(--color-warning-text); border-radius: 4px; padding: 2px 6px; font-size: var(--font-size-secondary); cursor: pointer; }
.gap-actions { display: flex; gap: 6px; align-items: center; }
.dialog-hint { margin: 0 0 12px; font-size: 13px; color: var(--color-text-regular); }
</style>
