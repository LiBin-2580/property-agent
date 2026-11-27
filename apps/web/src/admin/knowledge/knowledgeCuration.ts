import { computed, ref } from 'vue'
import {
  approveKnowledgeWorkingRevision,
  createKnowledgeCurationJob,
  discardKnowledgeWorkingRevision,
  editKnowledgeReviewRevision,
  getKnowledgeCurationJob,
  getKnowledgeWorkingRevision,
  uploadKnowledgeCurationSource,
  type KnowledgeCitationEditRequest,
  type KnowledgeCitationResponse,
  type KnowledgeCurationJobCreateRequest,
  type KnowledgeCurationJobResponse,
  type KnowledgeRevisionApproveRequest,
  type KnowledgeRevisionResponse,
} from '@property-agent/api-client'
import { errorMessage, problemCode, requireApiData } from '@/shared/api/errors'
import {
  KNOWLEDGE_CURATION_POLL_INTERVAL_MS,
  curationErrorText,
  validateCurationText,
} from './knowledgeWikiMeta'
import { knowledgeDocumentImportProblemFeedback, validateKnowledgeDocumentImportFile } from './knowledgeDocumentImport'

/**
 * AI 编译入库与逐页审核（P018 §6.2/§7，PAGE-KB-001 Phase 1 最小闭环）。
 *
 * 可观察行为：
 * - 待编译来源：上传 PDF/DOCX（`COMPILE_IMPORT`）或粘贴文本（`COMPILE_TEXT`，≤60,000 字）；
 * - 异步作业：受理 202 后轮询 `GET /knowledge/curation-jobs/{jobId}`，终态停止；
 * - 外发关闭：`403 EXTERNAL_SEND_DISABLED` 明确提示先开启开关，不静默失败；
 * - 逐页审核：未核验引用阻断一键批准，支持微调修正/删除引用、带原因覆写、退回丢弃；
 * - 迟到响应：切换/刷新/卸载后旧作业响应不得回填。
 */

export interface KnowledgeCurationApi {
  uploadKnowledgeCurationSource: typeof uploadKnowledgeCurationSource
  createKnowledgeCurationJob: typeof createKnowledgeCurationJob
  getKnowledgeCurationJob: typeof getKnowledgeCurationJob
  getKnowledgeWorkingRevision: typeof getKnowledgeWorkingRevision
  editKnowledgeReviewRevision: typeof editKnowledgeReviewRevision
  approveKnowledgeWorkingRevision: typeof approveKnowledgeWorkingRevision
  discardKnowledgeWorkingRevision: typeof discardKnowledgeWorkingRevision
}

const defaultApi: KnowledgeCurationApi = {
  uploadKnowledgeCurationSource,
  createKnowledgeCurationJob,
  getKnowledgeCurationJob,
  getKnowledgeWorkingRevision,
  editKnowledgeReviewRevision,
  approveKnowledgeWorkingRevision,
  discardKnowledgeWorkingRevision,
}

export interface KnowledgeCurationOptions {
  pollIntervalMs?: number
  createKey?: () => string
}

/** 审核弹窗内的引用草稿：API 响应类型 + 可编辑 locator（null 归一为空串）。 */
export type ReviewCitationDraft = Omit<KnowledgeCitationResponse, 'locator'> & { locator: string }

export interface ReviewRevisionPayload {
  title: string
  summary: string
  aliases: string[]
  category: string
  contentMd: string
  citations: KnowledgeCitationEditRequest[]
}

export interface ApproveOptions {
  confirmOwnerExposure?: boolean
  overrideReason?: string
}

export type ApproveOutcome =
  | 'approved'
  | 'owner-confirmation-required'
  | 'unverified-citation'
  | 'state-conflict'
  | 'failed'

export type SubmitOutcome =
  | { status: 'accepted'; jobId: string }
  | { status: 'outbound-disabled' }
  | { status: 'failed'; message: string }

function isTerminal(status: KnowledgeCurationJobResponse['status'] | undefined): boolean {
  return status === 'SUCCEEDED' || status === 'FAILED'
}

export function useKnowledgeCuration(
  api: KnowledgeCurationApi = defaultApi,
  options: KnowledgeCurationOptions = {},
) {
  const pollIntervalMs = options.pollIntervalMs ?? KNOWLEDGE_CURATION_POLL_INTERVAL_MS
  const createKey = options.createKey ?? (() => globalThis.crypto.randomUUID())

  const job = ref<KnowledgeCurationJobResponse | null>(null)
  const jobLoading = ref(false)
  const jobError = ref(false)
  const polling = ref(false)

  const sourceDocumentId = ref<string | null>(null)
  const sourceCharCount = ref<number | null>(null)
  const sourceUploading = ref(false)
  const sourceMessage = ref('')

  const submitting = ref(false)
  const submitMessage = ref('')
  const outboundRequired = ref(false)

  const reviewRevision = ref<KnowledgeRevisionResponse | null>(null)
  const reviewLoading = ref(false)
  const reviewMessage = ref('')
  const savingReview = ref(false)

  const busyArticleId = ref<string | null>(null)
  const approvedArticleIds = ref<Record<string, true>>({})
  const discardedArticleIds = ref<Record<string, true>>({})

  let requestSeq = 0
  let reviewSeq = 0
  let pollTimer: ReturnType<typeof setTimeout> | null = null

  const proposals = computed(() => job.value?.proposals ?? [])
  const terminal = computed(() => isTerminal(job.value?.status))
  const running = computed(() => job.value?.status === 'QUEUED' || job.value?.status === 'RUNNING')
  const jobFailureText = computed(() => job.value?.status === 'FAILED'
    ? curationErrorText(job.value.errorCode)
    : '')
  const state = computed<'idle' | 'loading' | 'error' | 'ready'>(() => {
    if (job.value) return 'ready'
    if (jobLoading.value) return 'loading'
    if (jobError.value) return 'error'
    return 'idle'
  })
  const reviewState = computed<'idle' | 'loading' | 'error' | 'ready'>(() => {
    if (reviewRevision.value) return 'ready'
    if (reviewLoading.value) return 'loading'
    if (reviewMessage.value) return 'error'
    return 'idle'
  })

  function stopPolling(): void {
    polling.value = false
    if (pollTimer) {
      clearTimeout(pollTimer)
      pollTimer = null
    }
  }

  function scheduleNext(): void {
    if (!polling.value || !running.value) return
    if (pollTimer) clearTimeout(pollTimer)
    pollTimer = setTimeout(() => {
      pollTimer = null
      void refresh(job.value?.jobId)
    }, pollIntervalMs)
  }

  /** 拉取作业状态；同一实例仅最新请求可落地，终态自动停止轮询。 */
  async function refresh(jobId: string | null | undefined = job.value?.jobId): Promise<KnowledgeCurationJobResponse | null> {
    if (!jobId) return null
    const seq = ++requestSeq
    jobLoading.value = true
    try {
      const data = requireApiData(await api.getKnowledgeCurationJob({
        path: { jobId },
        throwOnError: false,
      }), '策展作业响应为空')
      if (seq !== requestSeq || job.value?.jobId !== jobId) return null
      job.value = data
      jobError.value = false
      if (isTerminal(data.status)) stopPolling()
      return data
    } catch {
      if (seq !== requestSeq) return null
      jobError.value = true
      if (polling.value) scheduleNext()
      return null
    } finally {
      if (seq === requestSeq) {
        jobLoading.value = false
        if (polling.value) scheduleNext()
      }
    }
  }

  function startPolling(): void {
    if (!job.value || isTerminal(job.value.status)) {
      stopPolling()
      return
    }
    polling.value = true
    scheduleNext()
  }

  function resetJob(): void {
    stopPolling()
    requestSeq += 1
    job.value = null
    jobLoading.value = false
    jobError.value = false
    submitMessage.value = ''
    outboundRequired.value = false
    approvedArticleIds.value = {}
    discardedArticleIds.value = {}
    reviewRevision.value = null
    reviewMessage.value = ''
  }

  async function createJob(request: KnowledgeCurationJobCreateRequest): Promise<SubmitOutcome> {
    if (submitting.value) return { status: 'failed', message: '正在提交，请勿重复操作' }
    submitting.value = true
    submitMessage.value = ''
    outboundRequired.value = false
    try {
      const data = requireApiData(await api.createKnowledgeCurationJob({
        body: request,
        headers: { 'Idempotency-Key': createKey() },
        throwOnError: false,
      }), '策展作业响应为空')
      stopPolling()
      requestSeq += 1
      job.value = data
      jobError.value = false
      approvedArticleIds.value = {}
      discardedArticleIds.value = {}
      startPolling()
      return { status: 'accepted', jobId: data.jobId }
    } catch (err) {
      const code = problemCode(err)
      if (code === 'EXTERNAL_SEND_DISABLED') {
        outboundRequired.value = true
        submitMessage.value = curationErrorText(code)
        return { status: 'outbound-disabled' }
      }
      submitMessage.value = curationErrorText(code)
      return { status: 'failed', message: submitMessage.value }
    } finally {
      submitting.value = false
    }
  }

  async function uploadSource(file: File): Promise<boolean> {
    if (sourceUploading.value) return false
    const validationCode = validateKnowledgeDocumentImportFile(file)
    if (validationCode) {
      sourceMessage.value = knowledgeDocumentImportProblemFeedback({ code: validationCode }).message
      return false
    }
    sourceUploading.value = true
    sourceMessage.value = ''
    try {
      const data = requireApiData(await api.uploadKnowledgeCurationSource({
        body: { file },
        headers: { 'Idempotency-Key': createKey() },
        throwOnError: false,
      }), '来源文档响应为空')
      sourceDocumentId.value = data.sourceDocumentId
      sourceCharCount.value = data.charCount
      return true
    } catch (err) {
      sourceDocumentId.value = null
      sourceCharCount.value = null
      sourceMessage.value = knowledgeDocumentImportProblemFeedback(err).message
      return false
    } finally {
      sourceUploading.value = false
    }
  }

  async function compileImport(): Promise<SubmitOutcome> {
    if (!sourceDocumentId.value) {
      sourceMessage.value = '请先上传 PDF/DOCX 来源文档'
      return { status: 'failed', message: sourceMessage.value }
    }
    return createJob({ jobType: 'COMPILE_IMPORT', sourceDocumentId: sourceDocumentId.value })
  }

  async function compileText(rawText: string): Promise<SubmitOutcome> {
    const validation = validateCurationText(rawText)
    if (validation) {
      submitMessage.value = validation
      return { status: 'failed', message: validation }
    }
    return createJob({ jobType: 'COMPILE_TEXT', rawText: rawText.trim() })
  }

  function isResolved(articleId: string): boolean {
    return Boolean(approvedArticleIds.value[articleId] || discardedArticleIds.value[articleId])
  }

  function resolvedText(articleId: string): string {
    if (approvedArticleIds.value[articleId]) return '已批准发布'
    if (discardedArticleIds.value[articleId]) return '已退回丢弃'
    return ''
  }

  async function approveProposal(articleId: string, approveOptions: ApproveOptions = {}): Promise<ApproveOutcome> {
    if (busyArticleId.value) return 'failed'
    busyArticleId.value = articleId
    reviewMessage.value = ''
    try {
      const body: KnowledgeRevisionApproveRequest = {}
      if (approveOptions.confirmOwnerExposure) body.confirmOwnerExposure = true
      if (approveOptions.overrideReason) {
        body.overrideUnverifiedCitations = true
        body.overrideReason = approveOptions.overrideReason
      }
      requireApiData(await api.approveKnowledgeWorkingRevision({
        path: { articleId },
        body,
        throwOnError: false,
      }), '批准响应为空')
      approvedArticleIds.value = { ...approvedArticleIds.value, [articleId]: true }
      if (reviewRevision.value?.articleId === articleId) reviewRevision.value = null
      return 'approved'
    } catch (err) {
      const code = problemCode(err)
      if (code === 'OWNER_EXPOSURE_CONFIRMATION_REQUIRED') return 'owner-confirmation-required'
      if (code === 'UNVERIFIED_CITATION') return 'unverified-citation'
      if (code === 'STATE_CONFLICT') {
        await refresh()
        return 'state-conflict'
      }
      reviewMessage.value = errorMessage(err, curationErrorText(code))
      return 'failed'
    } finally {
      busyArticleId.value = null
    }
  }

  async function discardProposal(articleId: string, reason = ''): Promise<'discarded' | 'only-draft' | 'failed'> {
    if (busyArticleId.value) return 'failed'
    busyArticleId.value = articleId
    try {
      const result = await api.discardKnowledgeWorkingRevision({
        path: { articleId },
        query: reason.trim() ? { reason: reason.trim() } : undefined,
        throwOnError: false,
      })
      if (result?.response && !result.response.ok) {
        throw result.error ?? new Error('丢弃待审修订版失败')
      }
      discardedArticleIds.value = { ...discardedArticleIds.value, [articleId]: true }
      if (reviewRevision.value?.articleId === articleId) reviewRevision.value = null
      return 'discarded'
    } catch (err) {
      if (problemCode(err) === 'CANNOT_DISCARD_ONLY_DRAFT') return 'only-draft'
      reviewMessage.value = errorMessage(err, '退回失败，请重试')
      return 'failed'
    } finally {
      busyArticleId.value = null
    }
  }

  async function openReviewRevision(articleId: string): Promise<KnowledgeRevisionResponse | null> {
    const seq = ++reviewSeq
    reviewLoading.value = true
    reviewMessage.value = ''
    reviewRevision.value = null
    try {
      const data = requireApiData(await api.getKnowledgeWorkingRevision({
        path: { articleId },
        throwOnError: false,
      }), '待审修订版响应为空')
      if (seq !== reviewSeq) return null
      reviewRevision.value = data
      return data
    } catch (err) {
      if (seq !== reviewSeq) return null
      reviewMessage.value = problemCode(err) === 'NOT_FOUND'
        ? '当前没有待审修订版，请刷新作业状态'
        : errorMessage(err, '加载待审修订版失败，请重试')
      return null
    } finally {
      if (seq === reviewSeq) reviewLoading.value = false
    }
  }

  async function saveReviewRevision(articleId: string, payload: ReviewRevisionPayload): Promise<'saved' | 'failed'> {
    if (savingReview.value) return 'failed'
    savingReview.value = true
    reviewMessage.value = ''
    try {
      const data = requireApiData(await api.editKnowledgeReviewRevision({
        body: {
          title: payload.title.trim(),
          summary: payload.summary.trim(),
          aliases: payload.aliases,
          category: payload.category.trim() || null,
          contentMd: payload.contentMd,
          citations: payload.citations,
        },
        path: { articleId },
        throwOnError: false,
      }), '待审修订版响应为空')
      reviewRevision.value = data
      return 'saved'
    } catch (err) {
      reviewMessage.value = problemCode(err) === 'UNVERIFIED_CITATION'
        ? '仍存在未落地引用，请修正 quote 或删除对应引用后再保存'
        : errorMessage(err, '保存微调失败，请检查输入后重试')
      return 'failed'
    } finally {
      savingReview.value = false
    }
  }

  function closeReview(): void {
    reviewSeq += 1
    reviewRevision.value = null
    reviewMessage.value = ''
    reviewLoading.value = false
  }

  function attachJob(accepted: KnowledgeCurationJobResponse): void {
    stopPolling()
    requestSeq += 1
    job.value = accepted
    jobError.value = false
    approvedArticleIds.value = {}
    discardedArticleIds.value = {}
    if (!isTerminal(accepted.status)) {
      startPolling()
    }
  }

  /** 切换页面/卸载：停止轮询并丢弃所有在途响应（含审核详情）。 */
  function dispose(): void {
    stopPolling()
    requestSeq += 1
    reviewSeq += 1
    reviewLoading.value = false
    reviewRevision.value = null
  }

  return {
    job,
    state,
    jobLoading,
    jobError,
    polling,
    terminal,
    running,
    proposals,
    jobFailureText,
    sourceDocumentId,
    sourceCharCount,
    sourceUploading,
    sourceMessage,
    submitting,
    submitMessage,
    outboundRequired,
    reviewRevision,
    reviewState,
    reviewLoading,
    reviewMessage,
    savingReview,
    busyArticleId,
    approvedArticleIds,
    discardedArticleIds,
    refresh,
    attachJob,
    startPolling,
    resetJob,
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
    dispose,
  }
}
