<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  createKnowledgeArticle,
  disableKnowledgeArticle,
  getKnowledgeArticle,
  getKnowledgeTree,
  getKnowledgeWorkingRevision,
  publishKnowledgeArticle,
  updateKnowledgeArticle,
  updateKnowledgeArticleAudiences,
  type KnowledgeArticleResponse,
  type KnowledgeArticleStatus,
  type KnowledgeAudienceRule,
  type KnowledgeCurationJobResponse,
  type KnowledgeCurationProposalItem,
  type KnowledgeGapItem,
  type KnowledgePageType,
  type KnowledgeTreeNode,
} from '@property-agent/api-client'
import { useAuthStore } from '@/stores/auth'
import { errorMessage, isUserCancellation, requireApiData } from '@/shared/api/errors'
import PrototypeStatGrid from '@/admin/components/PrototypeStatGrid.vue'
import KnowledgeDocumentImportDialog from './KnowledgeDocumentImportDialog.vue'
import KnowledgeWorkbenchTree from './KnowledgeWorkbenchTree.vue'
import KnowledgePageReader from './KnowledgePageReader.vue'
import KnowledgeDiffViewer from './KnowledgeDiffViewer.vue'
import KnowledgeGapsPanel from './KnowledgeGapsPanel.vue'
import KnowledgeSandboxPanel from './KnowledgeSandboxPanel.vue'
import SafeMarkdownView from './SafeMarkdownView.vue'
import { splitMarkdownSections } from './sectionSplitter'
import { showAnalysisRegion, useKnowledgeSearch } from './knowledgeSearch'
import { canImportKnowledgeDocuments } from './knowledgeDocumentImport'
import { useKnowledgeOutboundSettings } from './knowledgeOutboundSettings'
import { useKnowledgeCuration, type ReviewCitationDraft } from './knowledgeCuration'
import {
  canPublishFromList,
  editorNeedsWorkingRevision,
  isDefaultNewPageAudience,
  prepareAudienceSubmission,
  validateEditorForm,
} from './knowledgeEditor'
import {
  AUDIENCE_OPTIONS,
  KNOWLEDGE_AUDIENCE_CONFIRM_NOTICE,
  KNOWLEDGE_CURATION_TEXT_MAX,
  PAGE_TYPE_OPTIONS,
  REVISION_FILTER_OPTIONS,
  STAFF_ROLE_OPTIONS,
  articleRevisionStatus,
  articleStatusTag,
  articleStatusText,
  audienceDraftFromRules,
  audienceRulesFromDraft,
  curationJobStatusTag,
  curationJobStatusText,
  describeAudiences,
  dynamicFactWarningTexts,
  emptyAudienceDraft,
  formatAliasesInput,
  newPageAudienceDraft,
  pageTypeLabel,
  parseAliasesInput,
  piiWarningTexts,
  proposalApprovable,
  proposalConflictText,
  revisionStatusTag,
  revisionStatusText,
  sameAudienceRules,
} from './knowledgeWikiMeta'

const auth = useAuthStore()
const canManage = canImportKnowledgeDocuments(auth.user?.roles ?? [])
const analysisVisible = showAnalysisRegion(canManage)

const {
  loading,
  statsLoaded,
  items,
  total,
  page,
  query,
  listState,
  pageCategories,
  load: loadList,
  search,
  clearFilters,
  retry,
  goToPage,
  applyCategorySuggestion,
} = useKnowledgeSearch()

const summaryStats = computed(() => [
  { label: '知识条目', value: statsLoaded.value ? total.value : '—', note: '当前筛选结果', tone: 'brand' as const, icon: 'document' as const },
  { label: '已发布', value: statsLoaded.value ? items.value.filter((item) => item.status === 'PUBLISHED').length : '—', note: '本页条目', tone: 'success' as const, icon: 'chart' as const },
  { label: '草稿', value: statsLoaded.value ? items.value.filter((item) => item.status === 'DRAFT').length : '—', note: '本页条目', tone: 'warning' as const, icon: 'clock' as const },
  { label: '分类数', value: statsLoaded.value ? new Set(items.value.map((item) => item.category).filter(Boolean)).size : '—', note: '本页覆盖分类', tone: 'ai' as const, icon: 'building' as const },
])

const dialogVisible = ref(false)
const editingId = ref('')
const editingStatus = ref<KnowledgeArticleStatus | ''>('')
const editingRevisionStatus = ref('')
const originalAudiences = ref<KnowledgeAudienceRule[]>([])
const form = reactive({
  title: '',
  content: '',
  category: '',
  pageType: '' as KnowledgePageType | '',
  summary: '',
  aliasesText: '',
  audiences: emptyAudienceDraft(),
  sourceGapId: '' as string,
})
const sourceGapQuestion = ref('')
const editorPreviewSplit = computed(() => splitMarkdownSections(form.content))

// ---------------------------------------------------------------------
// Phase 2 Wiki 工作台：顶栏分区 / 轻量树 / 右侧详情阅读器
// ---------------------------------------------------------------------
type WorkbenchSection = 'workbench' | 'curation' | 'gaps' | 'sandbox' | 'outbound'
const workbenchSection = ref<WorkbenchSection>('workbench')
const workbenchMode = ref<'tree' | 'table'>('tree')
const treeLoading = ref(false)
const treeError = ref('')
const treeNodes = ref<KnowledgeTreeNode[]>([])
const allTreeNodes = ref<KnowledgeTreeNode[]>([])
const treeTotal = ref(0)
const treeTruncated = ref(false)
const selectedArticleId = ref('')
const selectedArticle = ref<KnowledgeArticleResponse | null>(null)
const readerLoading = ref(false)
const readerError = ref('')
let treeSeq = 0
let readerSeq = 0

const hasActiveTreeFilter = computed(() => Boolean(
  query.keyword.trim()
  || query.category.trim()
  || (canManage && query.status)
  || query.audience
  || query.pageType
  || (canManage && query.revisionStatus),
))

const publishedTreeNodes = computed(() =>
  (allTreeNodes.value.length ? allTreeNodes.value : treeNodes.value).filter((node) => node.status === 'PUBLISHED'),
)

const pickerTreeNodes = computed(() =>
  allTreeNodes.value.length ? allTreeNodes.value : treeNodes.value,
)

async function loadTree(): Promise<void> {
  const seq = ++treeSeq
  treeLoading.value = true
  treeError.value = ''
  try {
    const data = requireApiData(await getKnowledgeTree({
      query: {
        keyword: query.keyword.trim() || undefined,
        category: query.category.trim() || undefined,
        status: canManage && query.status ? query.status : undefined,
        audience: query.audience || undefined,
        pageType: query.pageType || undefined,
        revisionStatus: canManage && (
          query.revisionStatus === 'DRAFT'
          || query.revisionStatus === 'IN_REVIEW'
          || query.revisionStatus === 'PUBLISHED'
        )
          ? query.revisionStatus
          : undefined,
      },
      throwOnError: false,
    }), '加载 Wiki 目录树失败')
    if (seq !== treeSeq) return
    treeNodes.value = data.items ?? []
    if (!hasActiveTreeFilter.value) {
      allTreeNodes.value = treeNodes.value
    }
    treeTotal.value = data.total ?? 0
    treeTruncated.value = Boolean(data.truncated)
    const firstNode = treeNodes.value[0]
    if (selectedArticleId.value && treeNodes.value.some((n) => n.id === selectedArticleId.value)) {
      await loadSelectedArticle(selectedArticleId.value)
    } else if (firstNode) {
      await selectTreeNode(firstNode.id)
    } else {
      selectedArticleId.value = ''
      selectedArticle.value = null
    }
  } catch (err) {
    if (seq !== treeSeq) return
    treeError.value = errorMessage(err, '加载 Wiki 目录树失败，请重试')
  } finally {
    if (seq === treeSeq) treeLoading.value = false
  }
}

async function selectTreeNode(articleId: string): Promise<void> {
  if (!articleId) return
  selectedArticleId.value = articleId
  await loadSelectedArticle(articleId)
}

async function loadSelectedArticle(articleId: string): Promise<void> {
  const seq = ++readerSeq
  readerLoading.value = true
  readerError.value = ''
  try {
    const data = requireApiData(
      await getKnowledgeArticle({ path: { articleId }, throwOnError: false }),
      '加载知识页详情失败',
    )
    if (seq !== readerSeq) return
    selectedArticle.value = data
  } catch (err) {
    if (seq !== readerSeq) return
    readerError.value = errorMessage(err, '加载知识页详情失败，请重试')
  } finally {
    if (seq === readerSeq) readerLoading.value = false
  }
}

async function load(): Promise<void> {
  await Promise.all([loadList(), loadTree()])
}

async function refreshAllViews(): Promise<void> {
  await load()
}

async function runWorkbenchSearch(): Promise<void> {
  await Promise.all([search(), loadTree()])
}

async function clearWorkbenchFilters(): Promise<void> {
  await Promise.all([clearFilters(), loadTree()])
}

function jumpToArticle(articleId: string): void {
  workbenchSection.value = 'workbench'
  workbenchMode.value = 'tree'
  void selectTreeNode(articleId)
}

function openManualDraftFromGap(gap: KnowledgeGapItem): void {
  resetForm()
  originalAudiences.value = []
  openCreateDefaults()
  form.sourceGapId = gap.id
  sourceGapQuestion.value = gap.sampleQuestionRedacted ?? ''
  form.pageType = 'FAQ'
  form.title = (gap.sampleQuestionRedacted ?? '常见问题补充').slice(0, 60)
  form.content = `## 常见问题\n\n${gap.sampleQuestionRedacted ?? ''}\n\n## 物业解答\n\n请填写明确办理口径与依据。`
  dialogVisible.value = true
}

function onGapJobCreated(accepted: KnowledgeCurationJobResponse): void {
  attachJob(accepted)
  workbenchSection.value = 'curation'
}
type EditorField = 'title' | 'summary' | 'content' | 'category' | 'aliases' | 'audiences'
const formErrors = reactive<Partial<Record<EditorField, string>>>({})
const submitError = ref('')
const submitting = ref(false)
const importDialogVisible = ref(false)
const openingImportedDraft = ref(false)

/** 待审修订版存在时内容编辑被服务端拒绝（409 WORKING_REVISION_IN_REVIEW），由审核区处理。 */
const editorBlockedByReview = computed(() => editingRevisionStatus.value === 'IN_REVIEW')
const editorIsPublished = computed(() => editingStatus.value === 'PUBLISHED')

const audienceConfirmVisible = ref(false)
const audienceConfirmChecked = ref(false)
/** 已确认的受众扩大集合：受众再次变化后需要重新确认。 */
const confirmedBroadening = ref<KnowledgeAudienceRule[] | null>(null)

function resetForm() {
  editingId.value = ''
  editingStatus.value = ''
  editingRevisionStatus.value = ''
  originalAudiences.value = []
  form.title = ''
  form.content = ''
  form.category = ''
  form.pageType = ''
  form.summary = ''
  form.aliasesText = ''
  form.audiences = emptyAudienceDraft()
  form.sourceGapId = ''
  sourceGapQuestion.value = ''
  submitError.value = ''
  clearFormErrors()
  audienceConfirmVisible.value = false
  audienceConfirmChecked.value = false
  confirmedBroadening.value = null
}

function clearFormErrors(): void {
  for (const key of Object.keys(formErrors)) {
    delete formErrors[key as EditorField]
  }
}

/** 新建页默认仅经理可见的 STAFF 受众。 */
function openCreateDefaults(): void {
  form.audiences = newPageAudienceDraft()
}

function openCreate() {
  resetForm()
  originalAudiences.value = []
  openCreateDefaults()
  dialogVisible.value = true
}

async function openEdit(row: KnowledgeArticleResponse) {
  resetForm()
  editingId.value = row.id
  editingStatus.value = row.status
  editingRevisionStatus.value = row.workingVersionStatus ?? ''
  originalAudiences.value = row.audiences ?? []
  form.category = row.category || ''
  form.pageType = row.pageType ?? ''
  form.audiences = audienceDraftFromRules(row.audiences)
  if (editorNeedsWorkingRevision(row)) {
    // 列表 content 是发布投影、summary/aliases 取自已发布修订版；已有 DRAFT 工作草稿时
    // 必须从真实工作修订版回填，否则再次保存会静默覆盖上一次草稿。
    try {
      const revision = requireApiData(await getKnowledgeWorkingRevision({
        path: { articleId: row.id },
        throwOnError: false,
      }), '工作草稿响应为空')
      form.title = revision.title
      form.content = revision.contentMd
      form.summary = revision.summary ?? ''
      form.category = revision.category ?? ''
      form.aliasesText = formatAliasesInput(revision.aliases)
    } catch (err) {
      ElMessage.error(errorMessage(err, '加载工作草稿失败，请稍后重试'))
      return
    }
  } else {
    form.title = row.title
    form.content = row.content
    form.summary = row.summary ?? ''
    form.aliasesText = formatAliasesInput(row.aliases)
  }
  if (row.status === 'PUBLISHED') {
    ElMessage.info('已发布页面：旧发布版本继续对外服务，保存仅生成工作草稿，需重新审核发布后才生效')
  }
  dialogVisible.value = true
}

function validateForm(): boolean {
  clearFormErrors()
  const result = validateEditorForm({
    title: form.title,
    summary: form.summary,
    content: form.content,
    category: form.category,
    aliasesText: form.aliasesText,
    audiences: form.audiences,
  })
  Object.assign(formErrors, result.errors)
  return result.valid
}

async function submitForm(): Promise<void> {
  if (submitting.value) return
  if (!validateForm()) return
  const audience = prepareAudienceSubmission(
    originalAudiences.value, form.audiences, confirmedBroadening.value,
  )
  const rules = audience.rules
  const broadening = audience.broadened
  if (audience.requiresConfirmation) {
    audienceConfirmChecked.value = false
    audienceConfirmVisible.value = true
    return
  }
  submitting.value = true
  submitError.value = ''
  let contentSaved = false
  try {
    if (editingId.value) {
      requireApiData(await updateKnowledgeArticle({
        path: { articleId: editingId.value },
        body: {
          title: form.title.trim(),
          content: form.content.trim(),
          category: form.category.trim() || undefined,
          pageType: form.pageType || undefined,
          summary: form.summary.trim() || undefined,
          aliases: parseAliasesInput(form.aliasesText),
        },
        throwOnError: false,
      }), '保存响应为空')
      contentSaved = true
      if (!sameAudienceRules(originalAudiences.value, rules)) {
        requireApiData(await updateKnowledgeArticleAudiences({
          path: { articleId: editingId.value },
          body: { audiences: rules, ...(broadening ? { confirmOwnerExposure: true } : {}) },
          throwOnError: false,
        }), '受众更新响应为空')
      }
      ElMessage.success(editingStatus.value === 'PUBLISHED' ? '已保存为工作草稿，旧发布版本仍对外服务' : '已保存')
    } else {
      const created = requireApiData(await createKnowledgeArticle({
        body: {
          title: form.title.trim(),
          content: form.content.trim(),
          category: form.category.trim() || undefined,
          pageType: form.pageType || undefined,
          summary: form.summary.trim() || undefined,
          aliases: parseAliasesInput(form.aliasesText),
          ...(form.sourceGapId ? { sourceGapId: form.sourceGapId } : {}),
        },
        throwOnError: false,
      }), '创建响应为空')
      contentSaved = true
      // 新建默认 STAFF（仅经理）；受众走独立接口，确保 I9 二次确认与差量审计不被创建接口绕过。
      editingId.value = created.id
      editingStatus.value = created.status
      originalAudiences.value = [{ audience: 'STAFF', allowedRoles: null }]
      if (!isDefaultNewPageAudience(rules)) {
        requireApiData(await updateKnowledgeArticleAudiences({
          path: { articleId: created.id },
          body: { audiences: rules, ...(broadening ? { confirmOwnerExposure: true } : {}) },
          throwOnError: false,
        }), '受众更新响应为空')
      }
      ElMessage.success('知识页已创建（草稿）')
    }
    dialogVisible.value = false
    resetForm()
    await refreshAllViews()
  } catch (err) {
    // 内容与受众是两个服务端命令，不承诺原子性：受众失败时如实说明内容已保存
    if (contentSaved) {
      submitError.value = `${editingStatus.value ? '知识页已保存' : '知识页已创建'}，但受众更新失败：${errorMessage(err, '请重试')}`
      formErrors.audiences = errorMessage(err, '受众更新失败')
      await load()
    } else {
      submitError.value = errorMessage(err, '保存失败，请检查输入')
    }
  } finally {
    submitting.value = false
  }
}

function confirmAudienceChange(): void {
  if (!audienceConfirmChecked.value) {
    submitError.value = '请先勾选确认受众扩大范围与审计记录'
    return
  }
  confirmedBroadening.value = audienceRulesFromDraft(form.audiences)
  audienceConfirmVisible.value = false
  void submitForm()
}

async function confirmPublish(row: KnowledgeArticleResponse) {
  try {
    await ElMessageBox.confirm(
      `发布后「${row.title}」将作为客服 Agent 自动回答的依据，确定发布？`,
      '发布知识页',
      { type: 'warning' },
    )
    requireApiData(await publishKnowledgeArticle({ path: { articleId: row.id }, throwOnError: false }), '发布响应为空')
    ElMessage.success('已发布')
    await refreshAllViews()
  } catch (err) {
    if (isUserCancellation(err)) return
    ElMessage.error(errorMessage(err, '发布失败，请重试'))
  }
}

async function confirmDisable(row: KnowledgeArticleResponse) {
  try {
    await ElMessageBox.confirm(
      `停用后「${row.title}」将不再作为客服 Agent 自动回答的依据，确定停用？`,
      '停用知识页',
      { type: 'warning' },
    )
    requireApiData(await disableKnowledgeArticle({ path: { articleId: row.id }, throwOnError: false }), '停用响应为空')
    ElMessage.success('已停用')
    await refreshAllViews()
  } catch (err) {
    if (isUserCancellation(err)) return
    ElMessage.error(errorMessage(err, '停用失败，请重试'))
  }
}

async function openImportedDraft(articleId: string) {
  if (!canManage || openingImportedDraft.value) return
  openingImportedDraft.value = true
  try {
    const data = requireApiData(await getKnowledgeArticle({ path: { articleId }, throwOnError: false }), '草稿详情响应为空')
    importDialogVisible.value = false
    openEdit(data)
  } catch (err) {
    ElMessage.error(errorMessage(err, '加载草稿详情失败，请稍后重试'))
  } finally {
    openingImportedDraft.value = false
  }
}

const asArticle = (row: unknown) => row as KnowledgeArticleResponse

// ---------------------------------------------------------------------
// 小区级外发安全开关（仅 ROLE-001）
// ---------------------------------------------------------------------
const {
  state: outboundState,
  saving: outboundSaving,
  conflict: outboundConflict,
  settings: outboundSettings,
  load: loadOutbound,
  save: saveOutbound,
  dispose: disposeOutbound,
} = useKnowledgeOutboundSettings()
const outboundForm = reactive({ curationOutboundEnabled: false, internalWikiOutboundEnabled: false })
const safetyPanel = ref<InstanceType<typeof window.HTMLElement> | null>(null)

watch(outboundSettings, (settings) => {
  if (!settings) return
  outboundForm.curationOutboundEnabled = settings.curationOutboundEnabled
  outboundForm.internalWikiOutboundEnabled = settings.internalWikiOutboundEnabled
}, { immediate: true })

async function saveOutboundSettings(): Promise<void> {
  if (!canManage || outboundSaving.value) return
  const outcome = await saveOutbound({
    curationOutboundEnabled: outboundForm.curationOutboundEnabled,
    internalWikiOutboundEnabled: outboundForm.internalWikiOutboundEnabled,
  })
  if (outcome === 'saved') {
    ElMessage.success('外发开关已保存，变更已写入审计')
  } else if (outcome === 'conflict') {
    ElMessage.warning('外发设置已被他人修改，已刷新为最新版本，请重新确认后再保存')
  } else {
    ElMessage.error('外发开关保存失败，请重试')
  }
}

function scrollToSafetyPanel(): void {
  workbenchSection.value = 'outbound'
  safetyPanel.value?.scrollIntoView({ behavior: 'smooth', block: 'start' })
}

// ---------------------------------------------------------------------
// AI 编译入库与待审列表（仅 ROLE-001）
// ---------------------------------------------------------------------
const {
  job,
  state: curationState,
  jobLoading,
  jobError,
  proposals,
  running,
  jobFailureText,
  sourceDocumentId,
  sourceCharCount,
  sourceUploading,
  sourceMessage,
  submitting: curationSubmitting,
  submitMessage,
  outboundRequired,
  reviewRevision,
  reviewState,
  reviewMessage,
  savingReview,
  busyArticleId,
  refresh: refreshJob,
  attachJob,
  uploadSource,
  compileImport,
  compileText,
  isResolved,
  resolvedText,
  approveProposal,
  discardProposal,
  openReviewRevision,
  saveReviewRevision,
  closeReview,
  dispose: disposeCuration,
} = useKnowledgeCuration()

const sourceMode = ref<'text' | 'document'>('text')
const curationText = ref('')
const sourceFile = ref<File | null>(null)

function onSourceFileChange(event: { target: unknown }): void {
  const target = event.target as InstanceType<typeof window.HTMLInputElement>
  sourceFile.value = target.files?.[0] ?? null
}

async function uploadCurationSource(): Promise<void> {
  if (!sourceFile.value) {
    ElMessage.warning('请选择 PDF/DOCX 来源文档')
    return
  }
  const ok = await uploadSource(sourceFile.value)
  if (ok) {
    ElMessage.success('来源文档已解析，可发起编译')
  } else if (sourceMessage.value) {
    ElMessage.error(sourceMessage.value)
  }
}

function ensureOutboundReady(): boolean {
  if (outboundState.value === 'loading') {
    ElMessage.warning('正在加载外发设置，请稍候再试')
    return false
  }
  if (!outboundSettings.value) {
    ElMessage.error('外发设置加载失败，无法发起编译；请先在「外发安全开关」中重试加载')
    scrollToSafetyPanel()
    return false
  }
  if (outboundRequired.value || !outboundSettings.value.curationOutboundEnabled) {
    ElMessage.warning('策展外发开关未开启，请先在「外发安全开关」中开启策展外发')
    scrollToSafetyPanel()
    return false
  }
  return true
}

function reportCompileOutcome(outcome: { status: string; message?: string }): void {
  if (outcome.status === 'accepted') {
    ElMessage.success('编译作业已受理，正在生成逐页提案')
  } else if (outcome.status === 'outbound-disabled') {
    ElMessage.warning('策展外发开关未开启，请先在「外发安全开关」中开启策展外发')
    scrollToSafetyPanel()
  } else {
    ElMessage.error(outcome.message ?? '编译作业提交失败，请重试')
  }
}

async function startTextCompile(): Promise<void> {
  if (!ensureOutboundReady()) return
  reportCompileOutcome(await compileText(curationText.value))
}

async function startDocumentCompile(): Promise<void> {
  if (!ensureOutboundReady()) return
  reportCompileOutcome(await compileImport())
}

async function approveFromCard(proposal: KnowledgeCurationProposalItem): Promise<void> {
  if (!proposal.articleId) return
  await runApprove(proposal.articleId, {}, false)
}

async function runApprove(articleId: string, options: { overrideReason?: string }, ownerConfirmed: boolean): Promise<boolean> {
  const outcome = await approveProposal(articleId, { ...options, confirmOwnerExposure: ownerConfirmed })
  if (outcome === 'approved') {
    ElMessage.success('已批准发布')
    await refreshAllViews()
    return true
  }
  if (outcome === 'owner-confirmation-required') {
    const confirmed = await confirmOwnerExposure()
    if (!confirmed) return false
    return runApprove(articleId, options, true)
  }
  if (outcome === 'unverified-citation') {
    ElMessage.error('存在未核验引用，请微调修正/删除引用，或填写原因覆写后再批准')
    await openReview(articleId)
    return false
  }
  if (outcome === 'state-conflict') {
    ElMessage.warning('页面状态已变化，请刷新作业后重试')
    return false
  }
  ElMessage.error(reviewMessage.value || '批准失败，请重试')
  return false
}

async function confirmOwnerExposure(): Promise<boolean> {
  try {
    await ElMessageBox.confirm(
      '批准后业主可通过客服 Agent 获得该知识内容，服务端将写入受众差量审计。确认继续？',
      '确认业主可见',
      { type: 'warning', confirmButtonText: '确认并发布', cancelButtonText: '取消' },
    )
    return true
  } catch {
    return false
  }
}

async function overrideAndApprove(proposal: KnowledgeCurationProposalItem): Promise<void> {
  if (!proposal.articleId) return
  let reason: string
  try {
    const result = await ElMessageBox.prompt(
      '存在未落地的来源引用。填写原因后将带高风险审计覆写并批准发布。',
      '覆写未核验引用',
      {
        type: 'warning',
        inputPlaceholder: '覆写原因（必填，最长 500 字）',
        inputValidator: (value: string) => Boolean(value && value.trim().length > 0) || '请填写覆写原因',
        confirmButtonText: '覆写并批准',
        cancelButtonText: '取消',
      },
    )
    reason = result.value.trim()
  } catch {
    return
  }
  await runApprove(proposal.articleId, { overrideReason: reason }, false)
}

async function discardFromCard(proposal: KnowledgeCurationProposalItem): Promise<void> {
  if (!proposal.articleId) return
  let reason: string
  try {
    const result = await ElMessageBox.prompt('退回后该页提案将被标记 REJECTED，不写入正式知识。可填写退回原因。', '退回丢弃提案', {
      inputPlaceholder: '退回原因（可选，最长 300 字）',
      confirmButtonText: '确认退回',
      cancelButtonText: '取消',
    })
    reason = result.value.trim()
  } catch {
    return
  }
  const outcome = await discardProposal(proposal.articleId, reason)
  if (outcome === 'discarded') {
    ElMessage.success('已退回丢弃')
  } else if (outcome === 'only-draft') {
    ElMessage.warning('从未发布的知识页不可丢弃唯一草稿，请保留并完善后发布')
  } else {
    ElMessage.error(reviewMessage.value || '退回失败，请重试')
  }
}

// ---------------------------------------------------------------------
// 待审修订版微调与批准
// ---------------------------------------------------------------------
const reviewVisible = ref(false)
const reviewArticleId = ref('')
const reviewPublishedContent = ref<string | null>(null)
const reviewForm = reactive({ title: '', summary: '', aliasesText: '', category: '', contentMd: '' })
const reviewCitations = ref<ReviewCitationDraft[]>([])
const overrideReason = ref('')

watch(reviewRevision, (revision) => {
  if (!revision || revision.articleId !== reviewArticleId.value) return
  reviewForm.title = revision.title
  reviewForm.summary = revision.summary ?? ''
  reviewForm.aliasesText = formatAliasesInput(revision.aliases)
  reviewForm.category = revision.category ?? ''
  reviewForm.contentMd = revision.contentMd
  reviewCitations.value = (revision.citations ?? []).map((citation) => ({
    ...citation,
    locator: citation.locator ?? '',
  }))
})

async function openReview(articleId: string): Promise<void> {
  if (!articleId) return
  reviewArticleId.value = articleId
  reviewPublishedContent.value = null
  reviewVisible.value = true
  overrideReason.value = ''
  await Promise.all([
    openReviewRevision(articleId),
    getKnowledgeArticle({ path: { articleId }, throwOnError: false }).then((res) => {
      if (reviewArticleId.value !== articleId) return
      const art = res.data as KnowledgeArticleResponse | undefined
      reviewPublishedContent.value = art && art.status === 'PUBLISHED' ? art.content : null
    }).catch(() => { /* 若当前页尚无已发布版则忽略 Diff 基准 */ }),
  ])
}

function closeReviewDialog(): void {
  reviewVisible.value = false
  reviewPublishedContent.value = null
  closeReview()
}

function removeCitation(index: number): void {
  reviewCitations.value.splice(index, 1)
}

function reviewPayload() {
  return {
    title: reviewForm.title,
    summary: reviewForm.summary,
    aliases: parseAliasesInput(reviewForm.aliasesText),
    category: reviewForm.category,
    contentMd: reviewForm.contentMd,
    citations: reviewCitations.value.map((citation) => ({
      id: citation.id,
      quote: citation.quote,
      locator: citation.locator || null,
    })),
  }
}

async function saveReviewOnly(): Promise<void> {
  if (!reviewArticleId.value || savingReview.value) return
  const outcome = await saveReviewRevision(reviewArticleId.value, reviewPayload())
  if (outcome === 'saved') {
    ElMessage.success('微调已保存，引用核验与告警已重新计算')
  } else {
    ElMessage.error(reviewMessage.value || '保存微调失败，请重试')
  }
}

async function saveAndApprove(): Promise<void> {
  if (!reviewArticleId.value || savingReview.value) return
  const saved = await saveReviewRevision(reviewArticleId.value, reviewPayload())
  if (saved !== 'saved') {
    ElMessage.error(reviewMessage.value || '保存微调失败，请重试')
    return
  }
  const stillUnverified = (reviewRevision.value?.citations ?? []).some((citation) => !citation.verified)
  if (stillUnverified && !overrideReason.value.trim()) {
    ElMessage.error('存在未核验引用：请修正 quote、删除对应引用，或填写覆写原因')
    return
  }
  const approved = await runApprove(
    reviewArticleId.value,
    stillUnverified ? { overrideReason: overrideReason.value.trim() } : {},
    false,
  )
  if (approved) {
    closeReviewDialog()
  }
}

async function discardFromReview(): Promise<void> {
  if (!reviewArticleId.value) return
  let reason: string
  try {
    const result = await ElMessageBox.prompt('退回后该页提案将被标记 REJECTED，不写入正式知识。', '退回丢弃提案', {
      inputPlaceholder: '退回原因（可选，最长 300 字）',
      confirmButtonText: '确认退回',
      cancelButtonText: '取消',
    })
    reason = result.value.trim()
  } catch {
    return
  }
  const outcome = await discardProposal(reviewArticleId.value, reason)
  if (outcome === 'discarded') {
    ElMessage.success('已退回丢弃')
    closeReviewDialog()
  } else if (outcome === 'only-draft') {
    ElMessage.warning('从未发布的知识页不可丢弃唯一草稿，请保留并完善后发布')
  } else {
    ElMessage.error(reviewMessage.value || '退回失败，请重试')
  }
}

const reviewWarnings = computed(() => ({
  pii: piiWarningTexts(reviewRevision.value?.piiWarnings),
  dynamic: dynamicFactWarningTexts(reviewRevision.value?.dynamicFactWarnings),
}))

async function refreshCurationJob(): Promise<void> {
  const result = await refreshJob()
  if (!result && jobError.value) {
    ElMessage.error('作业状态刷新失败，请重试')
  }
}

async function copyJobId(): Promise<void> {
  const id = job.value?.jobId
  if (!id) return
  if (!window.navigator.clipboard) {
    ElMessage.warning('当前浏览器不支持自动复制，请手动选择作业 ID')
    return
  }
  try {
    await window.navigator.clipboard.writeText(id)
    ElMessage.success('作业 ID 已复制')
  } catch {
    ElMessage.warning('复制失败，请手动选择作业 ID')
  }
}

async function retryReviewLoad(): Promise<void> {
  if (!reviewArticleId.value) return
  await openReviewRevision(reviewArticleId.value)
}

onMounted(async () => {
  await load()
  if (canManage) {
    await loadOutbound()
  }
})

onBeforeUnmount(() => {
  disposeOutbound()
  disposeCuration()
})
</script>

<template>
  <div class="knowledge-page">
    <header class="page-heading">
      <div>
        <p class="page-path">客服中心 / 知识库</p>
        <h1>知识库</h1>
        <p>整理物业服务 SOP、常见问题及应答素材，提升客服效率与服务质量。</p>
      </div>
      <RouterLink to="/admin/knowledge/compare">对照已发布制度</RouterLink>
    </header>

    <PrototypeStatGrid :items="summaryStats" />

    <nav class="workbench-nav" aria-label="Wiki 工作台功能分区" data-testid="workbench-nav">
      <el-radio-group v-model="workbenchSection" size="default">
        <el-radio-button value="workbench">Wiki 工作台</el-radio-button>
        <el-radio-button v-if="canManage" value="curation">AI 编译与待审</el-radio-button>
        <el-radio-button v-if="canManage" value="gaps">知识缺口中心</el-radio-button>
        <el-radio-button v-if="canManage" value="sandbox">检索调试沙盒</el-radio-button>
        <el-radio-button v-if="canManage" value="outbound">外发安全开关</el-radio-button>
      </el-radio-group>
      <div v-if="workbenchSection === 'workbench'" class="workbench-mode-switch">
        <el-radio-group v-model="workbenchMode" size="small">
          <el-radio-button value="tree">目录树工作台</el-radio-button>
          <el-radio-button value="table">列表视图</el-radio-button>
        </el-radio-group>
      </div>
    </nav>

    <template v-if="workbenchSection === 'outbound'">
      <section
        v-if="canManage"
        ref="safetyPanel"
        class="knowledge-panel safety-panel"
        aria-labelledby="outbound-title"
      >
        <div class="panel-heading">
          <h2 id="outbound-title">外发安全开关</h2>
          <span class="panel-caption">仅物业经理可见 · 默认全部关闭 · 变更写入审计</span>
        </div>
        <p v-if="outboundState === 'loading'" class="panel-empty">正在加载外发设置…</p>
        <p v-else-if="outboundState === 'error'" class="panel-empty">
          外发设置加载失败，暂不能发起 AI 编译。
          <el-button size="small" @click="loadOutbound">重试</el-button>
        </p>
        <template v-else-if="outboundState === 'ready' && outboundSettings">
          <div class="safety-body">
            <div class="safety-switch">
              <el-switch v-model="outboundForm.curationOutboundEnabled" active-text="策展外发" />
              <p>开启后，AI 编译会把导入文档或粘贴文本发送给外部模型服务，仅用于生成待审提案。</p>
            </div>
            <div class="safety-switch">
              <el-switch v-model="outboundForm.internalWikiOutboundEnabled" active-text="内部 Wiki 外发" />
              <p>控制内部受众知识（STAFF / REPAIR / COLLECTION）是否允许外发给外部模型（影响员工助手内部制度检索、维修/追缴 Agent 及非业主视角沙盒）。</p>
            </div>
            <div class="safety-actions">
              <span class="panel-caption">乐观锁版本 v{{ outboundSettings.version }}</span>
              <el-button type="primary" :loading="outboundSaving" @click="saveOutboundSettings">保存开关</el-button>
            </div>
          </div>
          <p v-if="outboundConflict" class="safety-conflict">
            设置已被他人修改，已刷新为最新版本；请确认开关状态后重新保存。
          </p>
          <p class="safety-risk">
            风险提示：外发开关与受众调整都会写入含修改前后差量的审计事件；关闭策展外发后无法发起新的 AI 编译作业。
          </p>
        </template>
      </section>
    </template>

    <KnowledgeGapsPanel
      v-if="canManage && workbenchSection === 'gaps'"
      :published-targets="publishedTreeNodes"
      :outbound-enabled="Boolean(outboundSettings?.curationOutboundEnabled)"
      @manual-draft="openManualDraftFromGap"
      @job-created="onGapJobCreated"
      @open-review="openReview"
      @open-outbound="scrollToSafetyPanel"
    />

    <KnowledgeSandboxPanel
      v-if="canManage && workbenchSection === 'sandbox'"
      @navigate="jumpToArticle"
      @open-outbound="scrollToSafetyPanel"
    />

    <div v-if="workbenchSection === 'workbench'" class="workbench-container">
      <div class="workbench-filter-bar knowledge-panel">
        <div class="filters">
          <el-input
            v-model="query.keyword"
            placeholder="搜索标题或正文"
            clearable
            class="keyword-input"
            @keyup.enter="runWorkbenchSearch"
            @clear="runWorkbenchSearch"
          />
          <el-input
            v-model="query.category"
            placeholder="分类精确匹配"
            clearable
            class="category-input"
            @keyup.enter="runWorkbenchSearch"
            @clear="runWorkbenchSearch"
          />
          <el-select v-if="canManage" v-model="query.status" placeholder="全部状态" clearable class="status-select" @change="runWorkbenchSearch">
            <el-option label="草稿" value="DRAFT" />
            <el-option label="已发布" value="PUBLISHED" />
            <el-option label="已停用" value="DISABLED" />
          </el-select>
          <el-select v-model="query.audience" placeholder="全部受众" clearable class="status-select" @change="runWorkbenchSearch">
            <el-option v-for="option in AUDIENCE_OPTIONS" :key="option.value" :label="option.label" :value="option.value" />
          </el-select>
          <el-select v-model="query.pageType" placeholder="全部类型" clearable class="status-select" @change="runWorkbenchSearch">
            <el-option v-for="option in PAGE_TYPE_OPTIONS" :key="option.value" :label="option.label" :value="option.value" />
          </el-select>
          <el-select v-if="canManage" v-model="query.revisionStatus" placeholder="全部修订版" clearable class="status-select" @change="runWorkbenchSearch">
            <el-option v-for="option in REVISION_FILTER_OPTIONS" :key="option.value" :label="option.label" :value="option.value" />
          </el-select>
          <el-button type="primary" plain @click="runWorkbenchSearch">搜索</el-button>
          <el-button @click="clearWorkbenchFilters">清空</el-button>
        </div>
        <div v-if="canManage" class="knowledge-actions">
          <el-button type="primary" plain @click="importDialogVisible = true">导入文档</el-button>
          <el-button type="primary" @click="openCreate">新建知识页</el-button>
        </div>
      </div>

      <div v-if="workbenchMode === 'tree'" class="workbench-split" data-testid="knowledge-workbench-split">
        <KnowledgeWorkbenchTree
          :nodes="treeNodes"
          :total="treeTotal"
          :truncated="treeTruncated"
          :loading="treeLoading"
          :error="treeError"
          :selected-id="selectedArticleId"
          :can-manage="canManage"
          @select="selectTreeNode"
          @retry="loadTree"
        />
        <KnowledgePageReader
          :article="selectedArticle"
          :loading="readerLoading"
          :error="readerError"
          :can-manage="canManage"
          :tree-nodes="pickerTreeNodes"
          @retry="() => loadSelectedArticle(selectedArticleId)"
          @edit="openEdit"
          @review="openReview"
          @publish="confirmPublish"
          @disable="confirmDisable"
          @navigate="selectTreeNode"
          @rolled-back="refreshAllViews"
        />
      </div>

      <div v-else class="knowledge-content">
        <div class="knowledge-main">
          <section class="knowledge-panel category-panel" aria-labelledby="category-title">
            <div class="panel-heading">
              <h2 id="category-title">当前页分类</h2>
              <span class="panel-caption">按当前结果汇总</span>
            </div>
            <p v-if="loading" class="panel-empty">正在加载当前页分类…</p>
            <p v-else-if="!pageCategories.length" class="panel-empty">当前页没有知识条目。</p>
            <ul v-else class="category-list">
              <li v-for="category in pageCategories" :key="category.label + (category.selectable ? '' : '-placeholder')">
                <button
                  type="button"
                  class="category-suggestion"
                  :disabled="!category.selectable"
                  :title="category.selectable ? '按该分类精确筛选' : '未分类占位不可筛选'"
                  @click="applyCategorySuggestion(category)"
                >
                  <span>{{ category.label }}</span><strong>{{ category.count }}</strong>
                </button>
              </li>
            </ul>
            <p class="panel-caption category-note">建议仅来自当前页结果，点击可按该分类精确筛选；完整分类需手动输入。</p>
          </section>

          <section class="knowledge-panel" aria-labelledby="knowledge-list-title">
            <div class="panel-heading">
              <h2 id="knowledge-list-title">知识列表 <span class="panel-caption">当前筛选结果共 {{ statsLoaded ? total : '—' }} 条</span></h2>
            </div>
            <div class="page-toolbar">
              <div class="filters">
                <el-input
                  v-model="query.keyword"
                  placeholder="搜索标题或正文"
                  clearable
                  class="keyword-input"
                  @keyup.enter="search"
                  @clear="search"
                />
                <el-input
                  v-model="query.category"
                  placeholder="分类精确匹配"
                  clearable
                  class="category-input"
                  @keyup.enter="search"
                  @clear="search"
                />
                <el-select v-if="canManage" v-model="query.status" placeholder="全部状态" clearable class="status-select" @change="search">
                  <el-option label="草稿" value="DRAFT" />
                  <el-option label="已发布" value="PUBLISHED" />
                  <el-option label="已停用" value="DISABLED" />
                </el-select>
                <el-select v-model="query.audience" placeholder="全部受众" clearable class="status-select" @change="search">
                  <el-option v-for="option in AUDIENCE_OPTIONS" :key="option.value" :label="option.label" :value="option.value" />
                </el-select>
                <el-select v-model="query.pageType" placeholder="全部类型" clearable class="status-select" @change="search">
                  <el-option v-for="option in PAGE_TYPE_OPTIONS" :key="option.value" :label="option.label" :value="option.value" />
                </el-select>
                <el-select v-if="canManage" v-model="query.revisionStatus" placeholder="全部修订版" clearable class="status-select" @change="search">
                  <el-option v-for="option in REVISION_FILTER_OPTIONS" :key="option.value" :label="option.label" :value="option.value" />
                </el-select>
                <el-button type="primary" plain @click="search">搜索</el-button>
                <el-button @click="clearFilters">清空</el-button>
              </div>
              <div v-if="canManage" class="knowledge-actions">
                <el-button type="primary" plain @click="importDialogVisible = true">导入文档</el-button>
                <el-button type="primary" @click="openCreate">新建知识页</el-button>
              </div>
            </div>

            <p v-if="listState === 'loading'" class="panel-empty list-state">正在加载知识列表…</p>

            <el-table v-if="listState === 'ready'" v-loading="loading" :data="items" border stripe>
              <el-table-column prop="title" label="标题" min-width="200" show-overflow-tooltip />
              <el-table-column prop="category" label="分类" min-width="90">
                <template #default="{ row }">{{ row.category || '—' }}</template>
              </el-table-column>
              <el-table-column label="类型" min-width="90">
                <template #default="{ row }">
                  <el-tag size="small" type="info">{{ pageTypeLabel(row.pageType) }}</el-tag>
                </template>
              </el-table-column>
              <el-table-column label="受众" min-width="150">
                <template #default="{ row }">
                  <template v-if="describeAudiences(row.audiences).length">
                    <el-tag v-for="label in describeAudiences(row.audiences)" :key="label" size="small" class="audience-tag">{{ label }}</el-tag>
                  </template>
                  <span v-else>—</span>
                </template>
              </el-table-column>
              <el-table-column label="状态" width="90">
                <template #default="{ row }">
                  <el-tag :type="articleStatusTag(row.status)" size="small">{{ articleStatusText(row.status) }}</el-tag>
                </template>
              </el-table-column>
              <el-table-column v-if="canManage" label="修订版" width="90">
                <template #default="{ row }">
                  <el-tag :type="revisionStatusTag(articleRevisionStatus(asArticle(row)))" size="small">
                    {{ revisionStatusText(articleRevisionStatus(asArticle(row))) }}
                  </el-tag>
                </template>
              </el-table-column>
              <el-table-column label="发布时间" min-width="150">
                <template #default="{ row }">
                  {{ row.publishedAt ? new Date(row.publishedAt).toLocaleString() : '—' }}
                </template>
              </el-table-column>
              <el-table-column v-if="canManage" label="操作" width="260" fixed="right">
                <template #default="{ row }">
                  <el-button size="small" @click="openEdit(asArticle(row))">编辑</el-button>
                  <el-button
                    v-if="row.workingVersionStatus === 'IN_REVIEW'"
                    size="small"
                    type="primary"
                    plain
                    @click="openReview(row.id)"
                  >
                    审核
                  </el-button>
                  <el-button
                    v-if="canPublishFromList(asArticle(row))"
                    size="small"
                    type="success"
                    plain
                    @click="confirmPublish(asArticle(row))"
                  >
                    发布
                  </el-button>
                  <el-button
                    v-if="row.status === 'PUBLISHED'"
                    size="small"
                    type="danger"
                    plain
                    @click="confirmDisable(asArticle(row))"
                  >
                    停用
                  </el-button>
                </template>
              </el-table-column>
            </el-table>

            <p v-if="listState === 'error'" class="panel-empty list-state">
              加载失败，已不显示过期结果，请重试。
              <el-button size="small" @click="retry">重试</el-button>
            </p>
            <p v-else-if="listState === 'empty'" class="panel-empty list-state">当前筛选条件没有匹配的知识条目。</p>

            <el-pagination
              v-model:current-page="page"
              :page-size="query.limit"
              :total="total"
              layout="total, prev, pager, next"
              class="pager"
              @current-change="goToPage"
            />
          </section>
        </div>
        <aside v-if="analysisVisible" class="knowledge-aside">
          <section class="knowledge-panel" aria-labelledby="popular-analysis-title">
            <div class="panel-heading"><h2 id="popular-analysis-title">热门分析</h2></div>
            <div class="unavailable-state">
              <span aria-hidden="true">≋</span>
              <p>热门分析暂不可用：来源引用完整性尚未核实</p>
              <small>引用来源覆盖与发布时态核实完成后才会提供排行数据。</small>
            </div>
          </section>
        </aside>
      </div>
    </div>

    <template v-if="workbenchSection === 'curation'">
      <section
        v-if="canManage"
        class="knowledge-panel curation-panel"
        aria-labelledby="curation-title"
      >
        <div class="panel-heading">
          <h2 id="curation-title">AI 编译入库与待审列表</h2>
          <span class="panel-caption">仅物业经理可见 · 零自动发布 · 逐页人工批准</span>
        </div>

        <div v-if="outboundRequired || (outboundSettings && !outboundSettings.curationOutboundEnabled)" class="curation-outbound-alert">
          <el-alert type="warning" :closable="false" show-icon title="策展外发开关未开启">
            编译会把来源文本发送给外部模型服务，请先开启「策展外发」，否则作业会被服务端拒绝。
          </el-alert>
          <el-button size="small" @click="scrollToSafetyPanel">去开启开关</el-button>
        </div>

        <div class="curation-trigger">
          <el-radio-group v-model="sourceMode" class="curation-mode">
            <el-radio-button value="text">粘贴文本</el-radio-button>
            <el-radio-button value="document">上传文档</el-radio-button>
          </el-radio-group>

          <div v-if="sourceMode === 'text'" class="curation-source">
            <el-input
              v-model="curationText"
              type="textarea"
              :rows="5"
              :maxlength="KNOWLEDGE_CURATION_TEXT_MAX"
              show-word-limit
              placeholder="粘贴需要拆解为知识页的原始文本（≤60,000 字）"
            />
            <div class="curation-submit">
              <el-button type="primary" :loading="curationSubmitting" @click="startTextCompile">开始编译</el-button>
            </div>
          </div>

          <div v-else class="curation-source">
            <div class="curation-file">
              <input type="file" accept=".pdf,.docx" @change="onSourceFileChange" />
              <el-button :loading="sourceUploading" @click="uploadCurationSource">上传来源文档</el-button>
              <span v-if="sourceDocumentId" class="panel-caption">
                已解析 {{ sourceCharCount ?? 0 }} 字，可发起编译
              </span>
            </div>
            <p class="panel-caption">支持 PDF/DOCX（≤10 MiB，不支持 OCR）；90 天后来源原件与提取正文自动清理。</p>
            <div class="curation-submit">
              <el-button type="primary" :loading="curationSubmitting" @click="startDocumentCompile">开始编译</el-button>
            </div>
          </div>
        </div>

        <p v-if="sourceMessage" class="curation-error">{{ sourceMessage }}</p>
        <p v-if="submitMessage" class="curation-error">{{ submitMessage }}</p>

        <div v-if="curationState === 'ready' && job" class="curation-job">
          <div class="curation-job-head">
            <div class="curation-job-meta">
              <el-tag :type="curationJobStatusTag(job.status)" size="small">
                {{ curationJobStatusText(job.status) }}
              </el-tag>
              <span class="panel-caption" :title="job.jobId">作业 {{ job.jobId.slice(0, 8) }}…</span>
              <el-button size="small" text @click="copyJobId">复制 ID</el-button>
              <span v-if="running" class="panel-caption">自动刷新中…</span>
            </div>
            <el-button size="small" :loading="jobLoading" @click="refreshCurationJob">刷新状态</el-button>
          </div>
          <p v-if="job.status === 'FAILED'" class="curation-error">{{ jobFailureText }}</p>
          <p v-if="jobError" class="curation-error">作业状态刷新失败，请重试。</p>

          <div v-if="proposals.length" class="proposal-grid">
            <article v-for="proposal in proposals" :key="(proposal.articleId ?? proposal.title) + proposal.status" class="proposal-card">
              <header class="proposal-head">
                <strong>{{ proposal.title }}</strong>
                <div class="proposal-tags">
                  <el-tag size="small" type="info">{{ proposal.action === 'CREATE_PAGE' ? '新建页' : '更新页' }}</el-tag>
                  <el-tag size="small" :type="proposal.status === 'CONFLICT_SKIPPED' ? 'warning' : 'primary'">
                    {{ proposal.status === 'CONFLICT_SKIPPED' ? '冲突已跳过' : '待审' }}
                  </el-tag>
                </div>
              </header>
              <p v-if="proposal.status === 'CONFLICT_SKIPPED'" class="proposal-conflict">
                {{ proposalConflictText(proposal.conflictReason) }}
              </p>
              <p v-if="proposal.suggestedAudience === 'OWNER'" class="proposal-owner-hint">
                提案建议向业主开放；批准时需二次确认并写入受众差量审计。
              </p>
              <div class="proposal-tags">
                <el-tag v-if="(proposal.unverifiedCitationCount ?? 0) > 0" size="small" type="danger">
                  未核验引用 {{ proposal.unverifiedCitationCount }}
                </el-tag>
                <el-tag v-else size="small" type="success">引用已核验</el-tag>
                <el-tag v-if="(proposal.warningCount ?? 0) > 0" size="small" type="warning">
                  敏感/动态事实告警 {{ proposal.warningCount }}
                </el-tag>
              </div>
              <footer class="proposal-actions">
                <template v-if="isResolved(proposal.articleId ?? '')">
                  <el-tag size="small" type="success">{{ resolvedText(proposal.articleId ?? '') }}</el-tag>
                </template>
                <template v-else-if="proposal.status === 'IN_REVIEW' && proposal.articleId">
                  <el-button size="small" @click="openReview(proposal.articleId ?? '')">查看并微调</el-button>
                  <el-tooltip
                    v-if="!proposalApprovable(proposal)"
                    content="存在未核验引用，请先微调修正/删除引用，或填写原因覆写"
                    placement="top"
                  >
                    <span>
                      <el-button size="small" type="primary" disabled>一键批准</el-button>
                    </span>
                  </el-tooltip>
                  <el-button
                    v-else
                    size="small"
                    type="primary"
                    :loading="busyArticleId === proposal.articleId"
                    @click="approveFromCard(proposal)"
                  >
                    一键批准
                  </el-button>
                  <el-button
                    v-if="(proposal.unverifiedCitationCount ?? 0) > 0"
                    size="small"
                    type="warning"
                    plain
                    @click="overrideAndApprove(proposal)"
                  >
                    覆写并批准
                  </el-button>
                  <el-button size="small" type="danger" plain @click="discardFromCard(proposal)">退回丢弃</el-button>
                </template>
              </footer>
            </article>
          </div>
          <p v-else-if="job.status === 'SUCCEEDED'" class="panel-empty">本次作业没有生成提案。</p>
        </div>
        <p v-else class="panel-empty">上传文档或粘贴文本发起编译，作业完成后在这里逐页审核。</p>
      </section>
    </template>

    <el-dialog v-model="dialogVisible" :title="editingId ? '编辑知识页' : '新建知识页'" width="980px" @closed="resetForm">
      <el-alert
        v-if="form.sourceGapId"
        type="success"
        :closable="false"
        show-icon
        title="关联脱敏知识缺口（手工转草稿）"
        :description="`源缺口：${sourceGapQuestion || form.sourceGapId}；保存并发布该知识页后，系统将同事务自动标记该缺口已解决。`"
        class="editor-alert"
      />
      <el-alert
        v-if="editorIsPublished"
        type="info"
        :closable="false"
        show-icon
        title="旧发布版本继续对外服务"
        description="保存不会改变已发布内容，只会生成工作草稿；需重新审核发布后才生效。"
        class="editor-alert"
      />
      <el-alert
        v-if="editorBlockedByReview"
        type="warning"
        :closable="false"
        show-icon
        title="该页存在待审修订版"
        description="可直接在「AI 编译与待审」或右侧「审核待审」入口处理该修订版。"
        class="editor-alert"
      />
      <div class="editor-split">
        <el-form :model="form" label-width="84px">
          <el-form-item label="标题" :error="formErrors.title">
            <el-input v-model="form.title" maxlength="200" show-word-limit placeholder="如：电梯困人处理流程" />
          </el-form-item>
          <el-form-item label="摘要" :error="formErrors.summary">
            <el-input v-model="form.summary" maxlength="300" show-word-limit placeholder="用于目录与检索摘要（可选）" />
          </el-form-item>
          <el-form-item label="Markdown" :error="formErrors.content">
            <el-input
              v-model="form.content"
              type="textarea"
              :rows="10"
              placeholder="支持 Markdown；客服 Agent 自动回答将以此为依据，请描述完整、准确"
            />
          </el-form-item>
          <el-form-item label="分类" :error="formErrors.category">
            <el-input v-model="form.category" maxlength="64" placeholder="如：应急 / 缴费 / 管理（可选）" />
          </el-form-item>
          <el-form-item label="别名" :error="formErrors.aliases">
            <el-input v-model="form.aliasesText" placeholder="多个别名用逗号或顿号分隔（可选）" />
          </el-form-item>
          <el-form-item label="类型">
            <el-select v-model="form.pageType" placeholder="未标注类型" clearable class="page-type-select">
              <el-option v-for="option in PAGE_TYPE_OPTIONS" :key="option.value" :label="option.label" :value="option.value" />
            </el-select>
          </el-form-item>
          <el-form-item label="受众" :error="formErrors.audiences">
            <div class="audience-editor">
              <el-checkbox v-model="form.audiences.owner">业主</el-checkbox>
              <el-checkbox v-model="form.audiences.staff">员工</el-checkbox>
              <el-checkbox v-model="form.audiences.repair">维修</el-checkbox>
              <el-checkbox v-model="form.audiences.collection">追缴</el-checkbox>
              <div v-if="form.audiences.staff" class="staff-roles">
                <span class="panel-caption">员工可见角色（不勾选即仅经理可见）：</span>
                <el-checkbox-group v-model="form.audiences.staffRoles">
                  <el-checkbox v-for="role in STAFF_ROLE_OPTIONS" :key="role.value" :value="role.value">
                    {{ role.label }}
                  </el-checkbox>
                </el-checkbox-group>
              </div>
            </div>
          </el-form-item>
        </el-form>

        <aside class="editor-live-preview" data-testid="editor-live-preview">
          <h3>实时章节切分预览（{{ editorPreviewSplit.sections.length }} 节）</h3>
          <ul v-if="editorPreviewSplit.sections.length" class="preview-sections">
            <li v-for="sec in editorPreviewSplit.sections" :key="sec.anchor">
              <code>{{ sec.anchor }}</code>
              <span>{{ sec.headingPath.join(' / ') || '无标题正文块' }}</span>
              <small>{{ sec.charCount }} 字</small>
            </li>
          </ul>
          <p v-else class="panel-caption">输入正文后实时预览确定性章节切分结果。</p>
          <div class="preview-render">
            <SafeMarkdownView :content="form.content" />
          </div>
        </aside>
      </div>
      <p v-if="submitError" class="form-error">{{ submitError }}</p>
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="submitting" :disabled="editorBlockedByReview" @click="submitForm">保存</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="audienceConfirmVisible" title="确认扩大受众范围" width="520px" append-to-body>
      <p class="audience-confirm-notice">{{ KNOWLEDGE_AUDIENCE_CONFIRM_NOTICE }}</p>
      <el-checkbox v-model="audienceConfirmChecked">我已确认受众扩大范围，并知悉本次操作会写入差量审计</el-checkbox>
      <template #footer>
        <el-button @click="audienceConfirmVisible = false">取消</el-button>
        <el-button type="warning" :disabled="!audienceConfirmChecked" @click="confirmAudienceChange">确认并保存</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="reviewVisible" title="逐页审核与原地微调" width="880px" @closed="closeReviewDialog">
      <p v-if="reviewState === 'loading'" class="panel-empty">正在加载待审修订版…</p>
      <p v-else-if="reviewState === 'error'" class="panel-empty">
        {{ reviewMessage }}
        <el-button size="small" @click="retryReviewLoad">重试</el-button>
      </p>
      <template v-else-if="reviewState === 'ready' && reviewRevision">
        <section v-if="reviewPublishedContent !== null" class="review-diff-section" aria-label="与已发布版本段落差异">
          <h3>与当前已发布版本段落差异</h3>
          <KnowledgeDiffViewer
            before-label="当前已发布"
            after-label="待审提案"
            :before-content="reviewPublishedContent"
            :after-content="reviewForm.contentMd"
          />
        </section>
        <div class="review-warnings">
          <el-tag v-for="warning in reviewWarnings.pii" :key="warning" size="small" type="danger">
            PII：{{ warning }}
          </el-tag>
          <el-tag v-for="warning in reviewWarnings.dynamic" :key="warning" size="small" type="warning">
            动态事实：{{ warning }}
          </el-tag>
          <span v-if="!reviewWarnings.pii.length && !reviewWarnings.dynamic.length" class="panel-caption">
            未发现 PII 或动态业务事实告警
          </span>
        </div>
        <el-form :model="reviewForm" label-width="84px">
          <el-form-item label="标题">
            <el-input v-model="reviewForm.title" maxlength="200" show-word-limit />
          </el-form-item>
          <el-form-item label="摘要">
            <el-input v-model="reviewForm.summary" maxlength="300" show-word-limit />
          </el-form-item>
          <el-form-item label="Markdown">
            <el-input v-model="reviewForm.contentMd" type="textarea" :rows="8" />
          </el-form-item>
          <el-form-item label="分类">
            <el-input v-model="reviewForm.category" maxlength="64" />
          </el-form-item>
          <el-form-item label="别名">
            <el-input v-model="reviewForm.aliasesText" />
          </el-form-item>
        </el-form>

        <section class="review-citations" aria-label="来源引用核验">
          <h3>来源引用</h3>
          <p v-if="!reviewCitations.length" class="panel-caption">该修订版没有来源引用。</p>
          <div v-for="(citation, index) in reviewCitations" :key="citation.id" class="citation-row">
            <div class="citation-meta">
              <el-tag size="small" :type="citation.verified ? 'success' : 'danger'">
                {{ citation.verified ? '已核验' : '未核验' }}
              </el-tag>
              <el-tag v-if="citation.sourceArchived" size="small" type="info">来源已归档</el-tag>
              <el-button size="small" type="danger" plain @click="removeCitation(index)">删除引用</el-button>
            </div>
            <el-input v-model="citation.quote" type="textarea" :rows="2" placeholder="引用原文（需在来源文本中可命中）" />
            <el-input v-model="citation.locator" size="small" placeholder="定位信息（可选）" />
          </div>
        </section>

        <div v-if="reviewCitations.some((citation) => !citation.verified)" class="review-override">
          <p class="panel-caption">存在未核验引用。修正 quote 或删除引用后可解除；也可填写原因覆写（高风险审计）。</p>
          <el-input v-model="overrideReason" maxlength="500" placeholder="覆写原因（必填，最长 500 字）" />
        </div>
        <p v-if="reviewMessage" class="form-error">{{ reviewMessage }}</p>
      </template>
      <template #footer>
        <el-button @click="closeReviewDialog">取消</el-button>
        <el-button type="danger" plain @click="discardFromReview">退回丢弃</el-button>
        <el-button :loading="savingReview" @click="saveReviewOnly">保存微调</el-button>
        <el-button type="primary" :loading="savingReview" @click="saveAndApprove">保存并批准发布</el-button>
      </template>
    </el-dialog>

    <KnowledgeDocumentImportDialog
      v-if="canManage"
      v-model="importDialogVisible"
      @imported="() => load()"
      @edit-draft="openImportedDraft"
    />
  </div>
</template>

<style scoped>
.workbench-nav {
  display: flex;
  justify-content: space-between;
  align-items: center;
  flex-wrap: wrap;
  gap: 12px;
  margin-bottom: var(--spacing-3);
}
.workbench-container {
  display: flex;
  flex-direction: column;
  gap: var(--spacing-3);
}
.workbench-filter-bar {
  display: flex;
  justify-content: space-between;
  align-items: center;
  flex-wrap: wrap;
  gap: 10px;
}
.workbench-split {
  display: grid;
  grid-template-columns: 320px minmax(0, 1fr);
  gap: var(--spacing-3);
  align-items: start;
}
.editor-split {
  display: grid;
  grid-template-columns: minmax(0, 1.15fr) minmax(0, 0.85fr);
  gap: 16px;
  align-items: start;
}
.editor-live-preview {
  border: 1px solid var(--color-border);
  border-radius: var(--radius-sm);
  padding: 12px;
  background: var(--color-surface-soft);
  max-height: 520px;
  overflow-y: auto;
  display: flex;
  flex-direction: column;
  gap: 10px;
}
.editor-live-preview h3 { margin: 0; font-size: var(--font-size-body); color: var(--color-text-primary); }
.preview-sections { list-style: none; margin: 0; padding: 0; display: flex; flex-direction: column; gap: 4px; font-size: var(--font-size-secondary); }
.preview-sections li { display: flex; gap: 6px; align-items: baseline; background: var(--color-surface); padding: 4px 6px; border-radius: 4px; }
.preview-render { background: var(--color-surface); border: 1px solid var(--color-border); border-radius: 6px; padding: 10px; }
.review-diff-section { margin-bottom: 14px; padding: 10px; background: var(--color-surface-soft); border-radius: var(--radius-sm); border: 1px solid var(--color-border); }
.review-diff-section h3 { margin: 0 0 8px; font-size: var(--font-size-body); color: var(--color-text-primary); }
@media (max-width: 1024px) {
  .workbench-split, .editor-split { grid-template-columns: 1fr; }
}
.knowledge-content {
  display: grid;
  grid-template-columns: minmax(0, 2.2fr) minmax(280px, 0.9fr);
  align-items: start;
  gap: var(--spacing-3);
  min-width: 0;
}

.knowledge-main, .knowledge-aside { display: grid; gap: var(--spacing-3); min-width: 0; }
.knowledge-panel { min-width: 0; padding: var(--spacing-4); border: 1px solid var(--color-border); border-radius: var(--radius-md); background: var(--color-surface); box-shadow: var(--shadow-sm); }
.panel-heading { display: flex; align-items: center; justify-content: space-between; gap: var(--spacing-3); padding-bottom: var(--spacing-3); border-bottom: 1px solid var(--color-border); }
.knowledge-panel h2 { margin: 0; color: var(--color-text-primary); font-size: var(--font-size-h3); }
.panel-caption, .panel-empty { color: var(--color-text-secondary); font-size: var(--font-size-secondary); }
.category-list { display: flex; flex-wrap: wrap; gap: var(--spacing-2); margin: var(--spacing-3) 0 0; padding: 0; list-style: none; }
.category-list li { display: flex; }
.category-list strong { color: var(--color-brand-700); font-weight: 600; }
.category-note { margin: var(--spacing-3) 0 0; }
.unavailable-state { display: flex; min-height: 144px; flex-direction: column; align-items: center; justify-content: center; text-align: center; }
.unavailable-state > span { color: var(--color-text-placeholder); font-size: 26px; line-height: 1; }
.unavailable-state p { margin: var(--spacing-2) 0 var(--spacing-1); color: var(--color-text-regular); font-size: var(--font-size-body); }
.unavailable-state small { max-width: 250px; color: var(--color-text-secondary); font-size: var(--font-size-secondary); line-height: var(--line-height-secondary); }
@media (max-width: 1100px) { .knowledge-content { grid-template-columns: minmax(0, 1fr); } .knowledge-aside { grid-template-columns: repeat(3, minmax(0, 1fr)); } }
@media (max-width: 700px) { .knowledge-aside { grid-template-columns: minmax(0, 1fr); } }
.page-heading {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--spacing-4);
}

.page-heading h1 {
  margin: var(--spacing-1) 0;
  color: var(--color-text-primary);
  font-size: var(--font-size-h1);
  line-height: var(--line-height-h1);
}

.page-heading p {
  margin: var(--spacing-1) 0 0;
  color: var(--color-text-secondary);
}

.page-path {
  font-size: var(--font-size-secondary);
}

.knowledge-page {
  display: grid;
  gap: var(--spacing-4);
}

.page-toolbar {
  display: flex;
  flex-wrap: wrap;
  justify-content: space-between;
  align-items: center;
  gap: var(--spacing-3);
  margin: var(--spacing-3) 0 var(--spacing-4);
}

.knowledge-actions { display: flex; flex-wrap: wrap; justify-content: flex-end; gap: var(--spacing-2); }

.filters {
  display: flex;
  flex-wrap: wrap;
  gap: var(--spacing-2);
}

.status-select {
  width: 140px;
}

.keyword-input {
  width: 220px;
}

.category-input {
  width: 180px;
}

.audience-tag { margin-right: var(--spacing-1); }

.safety-body { display: grid; gap: var(--spacing-3); margin-top: var(--spacing-3); }
.safety-switch p { margin: var(--spacing-1) 0 0; color: var(--color-text-secondary); font-size: var(--font-size-secondary); }
.safety-actions { display: flex; align-items: center; justify-content: space-between; gap: var(--spacing-3); }
.safety-conflict { margin: var(--spacing-2) 0 0; color: var(--color-warning-text); font-size: var(--font-size-secondary); }
.safety-risk { margin: var(--spacing-3) 0 0; color: var(--color-text-secondary); font-size: var(--font-size-secondary); line-height: var(--line-height-secondary); }

.curation-trigger { display: grid; gap: var(--spacing-3); margin-top: var(--spacing-3); }
.curation-mode { justify-self: start; }
.curation-source { display: grid; gap: var(--spacing-2); }
.curation-submit { display: flex; justify-content: flex-end; }
.curation-file { display: flex; flex-wrap: wrap; align-items: center; gap: var(--spacing-2); }
.curation-outbound-alert { display: flex; align-items: center; justify-content: space-between; gap: var(--spacing-3); margin-top: var(--spacing-3); }
.curation-error { margin: var(--spacing-2) 0 0; color: var(--color-danger-text); font-size: var(--font-size-secondary); }
.curation-job { display: grid; gap: var(--spacing-3); margin-top: var(--spacing-4); }
.curation-job-head { display: flex; align-items: center; justify-content: space-between; gap: var(--spacing-3); }
.curation-job-meta { display: flex; align-items: center; gap: var(--spacing-2); }
.proposal-grid { display: grid; grid-template-columns: repeat(auto-fill, minmax(280px, 1fr)); gap: var(--spacing-3); }
.proposal-card { display: grid; gap: var(--spacing-2); padding: var(--spacing-3); border: 1px solid var(--color-border); border-radius: var(--radius-md); background: var(--color-surface); }
.proposal-head { display: flex; align-items: flex-start; justify-content: space-between; gap: var(--spacing-2); }
.proposal-tags { display: flex; flex-wrap: wrap; gap: var(--spacing-1); }
.proposal-conflict, .proposal-owner-hint { margin: 0; font-size: var(--font-size-secondary); color: var(--color-text-secondary); }
.proposal-owner-hint { color: var(--color-brand-700); }
.proposal-actions { display: flex; flex-wrap: wrap; gap: var(--spacing-1); }

.editor-alert { margin-bottom: var(--spacing-3); }
.form-error { margin: 0 0 var(--spacing-2); color: var(--color-danger-text); font-size: var(--font-size-secondary); }
.page-type-select { width: 220px; }
.audience-editor { display: grid; gap: var(--spacing-2); }
.staff-roles { display: grid; gap: var(--spacing-1); }
.audience-confirm-notice { margin: 0 0 var(--spacing-3); color: var(--color-text-regular); }

.review-warnings { display: flex; flex-wrap: wrap; gap: var(--spacing-1); margin-bottom: var(--spacing-3); }
.review-citations { display: grid; gap: var(--spacing-2); margin-top: var(--spacing-3); padding-top: var(--spacing-3); border-top: 1px solid var(--color-border); }
.review-citations h3 { margin: 0; color: var(--color-text-primary); font-size: var(--font-size-body); }
.citation-row { display: grid; gap: var(--spacing-2); padding: var(--spacing-2); border: 1px solid var(--color-border); border-radius: var(--radius-sm); }
.citation-meta { display: flex; flex-wrap: wrap; align-items: center; gap: var(--spacing-2); }
.review-override { display: grid; gap: var(--spacing-2); margin-top: var(--spacing-3); }

@media (max-width: 900px) {
  .page-toolbar { align-items: stretch; flex-direction: column; }
  .filters { flex-wrap: wrap; }
  .knowledge-actions { justify-content: flex-start; }
  .curation-outbound-alert { align-items: flex-start; flex-direction: column; }
}

@media (max-width: 520px) {
  .filters > * { flex: 1 1 140px; }
  .keyword-input, .category-input, .status-select { width: auto; }
}

.category-suggestion {
  display: flex;
  align-items: center;
  gap: var(--spacing-2);
  padding: var(--spacing-1) var(--spacing-3);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-pill);
  background: transparent;
  color: var(--color-text-regular);
  font-size: var(--font-size-secondary);
  cursor: pointer;
}

.category-suggestion:hover {
  border-color: var(--color-brand-700);
  color: var(--color-brand-700);
}

.category-suggestion:disabled {
  cursor: not-allowed;
  opacity: 0.55;
}

.category-suggestion:disabled:hover {
  border-color: var(--color-border);
  color: var(--color-text-regular);
}

.list-state {
  display: flex;
  align-items: center;
  gap: var(--spacing-3);
  margin: var(--spacing-3) 0 0;
}

.pager {
  margin-top: var(--spacing-4);
  justify-content: flex-end;
}
</style>
