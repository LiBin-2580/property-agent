import { beforeEach, describe, expect, it, vi } from 'vitest'

const outboundApi = vi.hoisted(() => ({
  getKnowledgeOutboundSettings: vi.fn(),
  updateKnowledgeOutboundSettings: vi.fn(),
}))

const curationApi = vi.hoisted(() => ({
  uploadKnowledgeCurationSource: vi.fn(),
  createKnowledgeCurationJob: vi.fn(),
  getKnowledgeCurationJob: vi.fn(),
  getKnowledgeWorkingRevision: vi.fn(),
  editKnowledgeReviewRevision: vi.fn(),
  approveKnowledgeWorkingRevision: vi.fn(),
  discardKnowledgeWorkingRevision: vi.fn(),
}))

vi.mock('@property-agent/api-client', () => ({ ...outboundApi, ...curationApi }))

import pageSource from '@/admin/knowledge/KnowledgeBasePage.vue?raw'
import { useKnowledgeOutboundSettings } from '@/admin/knowledge/knowledgeOutboundSettings'
import { useKnowledgeCuration } from '@/admin/knowledge/knowledgeCuration'
import {
  canPublishFromList,
  editorNeedsWorkingRevision,
  isDefaultNewPageAudience,
  prepareAudienceSubmission,
  validateEditorForm,
} from '@/admin/knowledge/knowledgeEditor'
import {
  articleRevisionStatus,
  audienceDraftFromRules,
  audienceRulesFromDraft,
  curationErrorText,
  describeAudiences,
  dynamicFactWarningTexts,
  emptyAudienceDraft,
  isAudienceBroadening,
  newPageAudienceDraft,
  piiWarningTexts,
  proposalApprovable,
  proposalConflictText,
  sameAudienceRules,
  validateCurationText,
} from '@/admin/knowledge/knowledgeWikiMeta'
import type { KnowledgeAudienceRule, KnowledgeCurationJobResponse, KnowledgeRevisionResponse } from '@property-agent/api-client'

function deferred<T>() {
  let resolve!: (value: T) => void
  let reject!: (error: unknown) => void
  const promise = new Promise<T>((res, rej) => {
    resolve = res
    reject = rej
  })
  return { promise, resolve, reject }
}

function settingsOf(overrides: Partial<{ curationOutboundEnabled: boolean; internalWikiOutboundEnabled: boolean; version: number }> = {}) {
  return { curationOutboundEnabled: false, internalWikiOutboundEnabled: false, version: 3, ...overrides }
}

function jobOf(status: KnowledgeCurationJobResponse['status'], overrides: Partial<KnowledgeCurationJobResponse> = {}): KnowledgeCurationJobResponse {
  return {
    jobId: 'job-1',
    jobType: 'COMPILE_TEXT',
    status,
    proposals: [],
    createdAt: '2026-11-27T00:00:00Z',
    ...overrides,
  }
}

function proposalOf(overrides: Record<string, unknown> = {}) {
  return {
    action: 'CREATE_PAGE',
    articleId: 'article-1',
    revisionId: 'revision-1',
    title: '消防通道管理',
    status: 'IN_REVIEW',
    unverifiedCitationCount: 0,
    warningCount: 0,
    ...overrides,
  }
}

function revisionOf(overrides: Partial<KnowledgeRevisionResponse> = {}): KnowledgeRevisionResponse {
  return {
    id: 'revision-1',
    articleId: 'article-1',
    revisionNo: 2,
    title: '消防通道管理',
    summary: '摘要',
    aliases: [],
    category: '制度',
    contentMd: '# 消防通道\n\n不得堆放杂物。',
    status: 'IN_REVIEW',
    sourceKind: 'LLM_DRAFT',
    citations: [
      { id: 'citation-1', sourceType: 'IMPORT_DOCUMENT', quote: '不得堆放杂物', verified: false, sourceArchived: false },
      { id: 'citation-2', sourceType: 'IMPORT_DOCUMENT', quote: '保持畅通', verified: true, sourceArchived: false },
    ],
    piiWarnings: ['PHONE_NUMBER'],
    dynamicFactWarnings: ['DYNAMIC_BILLING_FACT'],
    createdAt: '2026-11-27T00:00:00Z',
    ...overrides,
  }
}

describe('P018 权限视图与受众安全判定', () => {
  it('新建页默认 STAFF 受众且仅经理可见，空草稿不含任何受众', () => {
    expect(newPageAudienceDraft()).toEqual({ owner: false, staff: true, repair: false, collection: false, staffRoles: [] })
    expect(audienceRulesFromDraft(newPageAudienceDraft())).toEqual([{ audience: 'STAFF', allowedRoles: null }])
    expect(audienceRulesFromDraft(emptyAudienceDraft())).toEqual([])
  })

  it('受众草稿与契约规则互转：STAFF 无角色保持仅经理可见', () => {
    const rules: KnowledgeAudienceRule[] = [
      { audience: 'OWNER' },
      { audience: 'STAFF', allowedRoles: ['ROLE-002'] },
      { audience: 'REPAIR' },
    ]
    const draft = audienceDraftFromRules(rules)
    expect(draft).toMatchObject({ owner: true, staff: true, repair: true, collection: false, staffRoles: ['ROLE-002'] })
    expect(audienceRulesFromDraft(draft)).toEqual([
      { audience: 'OWNER' },
      { audience: 'STAFF', allowedRoles: ['ROLE-002'] },
      { audience: 'REPAIR' },
    ])

    const staffOnly = audienceRulesFromDraft(newPageAudienceDraft())
    expect(staffOnly).toEqual([{ audience: 'STAFF', allowedRoles: null }])
  })

  it('向 OWNER 开放、新增带角色 STAFF 或追加角色需要二次确认', () => {
    expect(isAudienceBroadening([{ audience: 'STAFF', allowedRoles: null }], [{ audience: 'STAFF', allowedRoles: null }, { audience: 'OWNER' }])).toBe(true)
    expect(isAudienceBroadening([], [{ audience: 'STAFF', allowedRoles: ['ROLE-002'] }])).toBe(true)
    expect(isAudienceBroadening([{ audience: 'STAFF', allowedRoles: ['ROLE-002'] }], [{ audience: 'STAFF', allowedRoles: ['ROLE-002', 'ROLE-003'] }])).toBe(true)
  })

  it('仅新增经理可见 STAFF 或维修/追缴受众不需要确认；缩小范围不需要确认', () => {
    expect(isAudienceBroadening([], [{ audience: 'STAFF', allowedRoles: null }])).toBe(false)
    expect(isAudienceBroadening([], [{ audience: 'REPAIR' }])).toBe(false)
    expect(isAudienceBroadening([], [{ audience: 'COLLECTION' }])).toBe(false)
    expect(isAudienceBroadening([{ audience: 'STAFF', allowedRoles: ['ROLE-002', 'ROLE-003'] }], [{ audience: 'STAFF', allowedRoles: ['ROLE-002'] }])).toBe(false)
    expect(isAudienceBroadening([{ audience: 'OWNER' }], [{ audience: 'STAFF', allowedRoles: null }])).toBe(false)
  })

  it('受众等价判定与顺序/角色顺序无关', () => {
    expect(sameAudienceRules(
      [{ audience: 'OWNER' }, { audience: 'STAFF', allowedRoles: ['ROLE-002', 'ROLE-003'] }],
      [{ audience: 'STAFF', allowedRoles: ['ROLE-003', 'ROLE-002'] }, { audience: 'OWNER' }],
    )).toBe(true)
    expect(sameAudienceRules([{ audience: 'OWNER' }], [{ audience: 'OWNER' }, { audience: 'REPAIR' }])).toBe(false)
  })

  it('修订版状态优先展示工作修订版，停用且无修订版时为空', () => {
    expect(articleRevisionStatus({ status: 'PUBLISHED', workingVersionStatus: 'IN_REVIEW' })).toBe('IN_REVIEW')
    expect(articleRevisionStatus({ status: 'DRAFT', workingVersionStatus: 'DRAFT' })).toBe('DRAFT')
    expect(articleRevisionStatus({ status: 'PUBLISHED', workingVersionStatus: null })).toBe('PUBLISHED')
    expect(articleRevisionStatus({ status: 'DISABLED', workingVersionStatus: null })).toBe(null)
  })

  it('受众展示与告警文案不泄露原始敏感值', () => {
    expect(describeAudiences([
      { audience: 'OWNER' },
      { audience: 'STAFF', allowedRoles: ['ROLE-002', 'ROLE-003'] },
      { audience: 'STAFF', allowedRoles: null },
      { audience: 'REPAIR' },
    ])).toEqual(['业主', '员工（客服、财务）', '员工（仅经理）', '维修'])
    expect(piiWarningTexts(['PHONE_NUMBER', 'UNKNOWN'])).toEqual(['手机号', '其他敏感信息'])
    expect(dynamicFactWarningTexts(['DYNAMIC_BILLING_FACT'])).toEqual(['疑似账单/欠费动态事实'])
  })

  it('未核验引用阻断一键批准；冲突提案不可批准', () => {
    expect(proposalApprovable(proposalOf({ unverifiedCitationCount: 1 }) as never)).toBe(false)
    expect(proposalApprovable(proposalOf({ unverifiedCitationCount: 0 }) as never)).toBe(true)
    expect(proposalApprovable(proposalOf({ status: 'CONFLICT_SKIPPED' }) as never)).toBe(false)
    expect(proposalConflictText('ACTIVE_WORKING_REVISION')).toContain('已有活跃工作草稿')
    expect(proposalConflictText('SLUG_CONFLICT')).toContain('页面标识已存在')
  })

  it('外发关闭与策展失败文案明确且不静默', () => {
    expect(curationErrorText('EXTERNAL_SEND_DISABLED')).toContain('策展外发开关')
    expect(curationErrorText('CURATION_DAILY_LIMIT_EXCEEDED')).toContain('今日')
    expect(curationErrorText('UNKNOWN_CODE')).not.toContain('UNKNOWN_CODE')
    expect(curationErrorText('UNKNOWN_CODE')).toContain('策展作业失败')
    expect(validateCurationText('  ')).toBe('请粘贴需要编译的原始文本')
    expect(validateCurationText('字'.repeat(60_001))).toContain('60,000')
    expect(validateCurationText(' 制度原文 ')).toBe(null)
  })
})

describe('外发安全开关（P018 仅 ROLE-001）', () => {
  beforeEach(() => vi.resetAllMocks())

  it('加载当前设置；失败时置错误态且不展示过期数据', async () => {
    outboundApi.getKnowledgeOutboundSettings.mockResolvedValueOnce({ data: settingsOf({ version: 5 }) })
    const outbound = useKnowledgeOutboundSettings(outboundApi as never)
    await outbound.load()
    expect(outbound.settings.value?.version).toBe(5)
    expect(outbound.loaded.value).toBe(true)

    outboundApi.getKnowledgeOutboundSettings.mockRejectedValueOnce(new Error('网络失败'))
    await outbound.load()
    expect(outbound.error.value).toBe(true)
    expect(outbound.settings.value).toBeNull()
  })

  it('保存携带乐观锁版本并落地新版本', async () => {
    outboundApi.getKnowledgeOutboundSettings.mockResolvedValue({ data: settingsOf() })
    outboundApi.updateKnowledgeOutboundSettings.mockResolvedValue({
      data: settingsOf({ curationOutboundEnabled: true, version: 4 }),
    })
    const outbound = useKnowledgeOutboundSettings(outboundApi as never)
    await outbound.load()

    const outcome = await outbound.save({ curationOutboundEnabled: true, internalWikiOutboundEnabled: false })
    expect(outcome).toBe('saved')
    expect(outboundApi.updateKnowledgeOutboundSettings).toHaveBeenCalledWith({
      body: { curationOutboundEnabled: true, internalWikiOutboundEnabled: false, version: 3 },
      throwOnError: false,
    })
    expect(outbound.settings.value?.curationOutboundEnabled).toBe(true)
    expect(outbound.settings.value?.version).toBe(4)
  })

  it('409 冲突刷新最新版本并提示重试', async () => {
    outboundApi.getKnowledgeOutboundSettings
      .mockResolvedValueOnce({ data: settingsOf({ version: 1 }) })
      .mockResolvedValueOnce({ data: settingsOf({ curationOutboundEnabled: true, version: 2 }) })
    outboundApi.updateKnowledgeOutboundSettings.mockRejectedValueOnce({
      status: 409,
      code: 'VERSION_CONFLICT',
    })
    const outbound = useKnowledgeOutboundSettings(outboundApi as never)
    await outbound.load()

    const outcome = await outbound.save({ curationOutboundEnabled: false, internalWikiOutboundEnabled: true })
    expect(outcome).toBe('conflict')
    expect(outbound.conflict.value).toBe(true)
    expect(outboundApi.getKnowledgeOutboundSettings).toHaveBeenCalledTimes(2)
    expect(outbound.settings.value?.version).toBe(2)
    expect(outbound.settings.value?.curationOutboundEnabled).toBe(true)
  })

  it('保存失败保留已加载设置，不误报加载失败', async () => {
    outboundApi.getKnowledgeOutboundSettings.mockResolvedValue({ data: settingsOf({ version: 7 }) })
    outboundApi.updateKnowledgeOutboundSettings.mockRejectedValueOnce({ status: 500, code: 'INTERNAL_ERROR' })
    const outbound = useKnowledgeOutboundSettings(outboundApi as never)
    await outbound.load()

    const outcome = await outbound.save({ curationOutboundEnabled: true, internalWikiOutboundEnabled: true })
    expect(outcome).toBe('failed')
    expect(outbound.error.value).toBe(false)
    expect(outbound.state.value).toBe('ready')
    expect(outbound.settings.value?.version).toBe(7)
  })

  it('切换/卸载后迟到响应不回填', async () => {
    const pending = deferred<{ data: ReturnType<typeof settingsOf> }>()
    outboundApi.getKnowledgeOutboundSettings.mockReturnValueOnce(pending.promise)
    const outbound = useKnowledgeOutboundSettings(outboundApi as never)
    const loading = outbound.load()
    outbound.dispose()
    pending.resolve({ data: settingsOf({ version: 9 }) })
    await loading
    expect(outbound.settings.value).toBeNull()
    expect(outbound.loading.value).toBe(false)
  })
})

describe('AI 编译作业与逐页审核（P018 Phase 1）', () => {
  beforeEach(() => {
    vi.resetAllMocks()
    vi.useRealTimers()
  })

  it('粘贴文本编译：trim 后提交、带幂等键并开始轮询到终态', async () => {
    vi.useFakeTimers()
    curationApi.createKnowledgeCurationJob.mockResolvedValue({ data: jobOf('QUEUED') })
    curationApi.getKnowledgeCurationJob.mockResolvedValue({ data: jobOf('SUCCEEDED') })
    const curation = useKnowledgeCuration(curationApi as never, { pollIntervalMs: 1000, createKey: () => 'idem-1' })

    const outcome = await curation.compileText('  制度原文  ')
    expect(outcome).toEqual({ status: 'accepted', jobId: 'job-1' })
    expect(curationApi.createKnowledgeCurationJob).toHaveBeenCalledWith({
      body: { jobType: 'COMPILE_TEXT', rawText: '制度原文' },
      headers: { 'Idempotency-Key': 'idem-1' },
      throwOnError: false,
    })
    expect(curation.job.value?.status).toBe('QUEUED')

    await vi.advanceTimersByTimeAsync(1000)
    expect(curationApi.getKnowledgeCurationJob).toHaveBeenCalledWith({ path: { jobId: 'job-1' }, throwOnError: false })
    expect(curation.job.value?.status).toBe('SUCCEEDED')

    await vi.advanceTimersByTimeAsync(5000)
    expect(curationApi.getKnowledgeCurationJob).toHaveBeenCalledTimes(1)
    vi.useRealTimers()
  })

  it('外发关闭时明确提示先开启开关，不静默失败', async () => {
    curationApi.createKnowledgeCurationJob.mockRejectedValue({ status: 403, code: 'EXTERNAL_SEND_DISABLED' })
    const curation = useKnowledgeCuration(curationApi as never, { createKey: () => 'idem-2' })

    const outcome = await curation.compileText('制度原文')
    expect(outcome.status).toBe('outbound-disabled')
    expect(curation.outboundRequired.value).toBe(true)
    expect(curation.submitMessage.value).toContain('策展外发开关')
  })

  it('空文本与超长文本本地拦截，不发请求', async () => {
    const curation = useKnowledgeCuration(curationApi as never)
    expect((await curation.compileText('   ')).status).toBe('failed')
    expect((await curation.compileText('字'.repeat(60_001))).status).toBe('failed')
    expect(curationApi.createKnowledgeCurationJob).not.toHaveBeenCalled()
  })

  it('上传来源文档后按 COMPILE_IMPORT 提交', async () => {
    curationApi.uploadKnowledgeCurationSource.mockResolvedValue({
      data: { sourceDocumentId: 'source-1', sourceFormat: 'pdf', charCount: 1234, createdAt: '2026-11-27T00:00:00Z' },
    })
    curationApi.createKnowledgeCurationJob.mockResolvedValue({ data: jobOf('RUNNING', { jobType: 'COMPILE_IMPORT' }) })
    curationApi.getKnowledgeCurationJob.mockResolvedValue({ data: jobOf('RUNNING', { jobType: 'COMPILE_IMPORT' }) })
    const curation = useKnowledgeCuration(curationApi as never, { createKey: () => 'idem-3' })

    const uploaded = await curation.uploadSource(new File(['%PDF-1.7'], 'source.pdf', { type: 'application/pdf' }))
    expect(uploaded).toBe(true)
    expect(curation.sourceDocumentId.value).toBe('source-1')
    expect(curation.sourceCharCount.value).toBe(1234)

    const outcome = await curation.compileImport()
    expect(outcome.status).toBe('accepted')
    expect(curationApi.createKnowledgeCurationJob).toHaveBeenCalledWith({
      body: { jobType: 'COMPILE_IMPORT', sourceDocumentId: 'source-1' },
      headers: { 'Idempotency-Key': 'idem-3' },
      throwOnError: false,
    })
    curation.dispose()
  })

  it('上传非法文件不发请求；上传失败展示安全提示', async () => {
    const curation = useKnowledgeCuration(curationApi as never, { createKey: () => 'idem-4' })
    expect(await curation.uploadSource(new File(['x'], 'source.txt', { type: 'text/plain' }))).toBe(false)
    expect(curationApi.uploadKnowledgeCurationSource).not.toHaveBeenCalled()
    expect(curation.sourceMessage.value).toContain('仅支持 PDF 或 DOCX')

    curationApi.uploadKnowledgeCurationSource.mockRejectedValue({ status: 503, code: 'IMPORT_BUSY' })
    expect(await curation.uploadSource(new File(['%PDF'], 'source.pdf', { type: 'application/pdf' }))).toBe(false)
    expect(curation.sourceMessage.value).toContain('繁忙')
  })

  it('切换/卸载后旧作业迟到响应不回填', async () => {
    curationApi.createKnowledgeCurationJob.mockResolvedValue({ data: jobOf('RUNNING') })
    const pending = deferred<{ data: KnowledgeCurationJobResponse }>()
    curationApi.getKnowledgeCurationJob.mockReturnValue(pending.promise)
    const curation = useKnowledgeCuration(curationApi as never, { createKey: () => 'idem-5', pollIntervalMs: 10 })
    await curation.compileText('制度原文')

    const refresh = curation.refresh()
    curation.dispose()
    pending.resolve({ data: jobOf('SUCCEEDED') })
    await refresh
    expect(curation.job.value?.status).toBe('RUNNING')
  })

  it('逐页批准：成功标记已发布；未核验引用与业主开放确认返回专用结果', async () => {
    curationApi.approveKnowledgeWorkingRevision.mockResolvedValueOnce({ data: { status: 'PUBLISHED' } })
    const curation = useKnowledgeCuration(curationApi as never, { createKey: () => 'idem-6' })
    await expect(curation.approveProposal('article-1')).resolves.toBe('approved')
    expect(curation.isResolved('article-1')).toBe(true)
    expect(curation.resolvedText('article-1')).toBe('已批准发布')

    curationApi.approveKnowledgeWorkingRevision.mockRejectedValueOnce({ status: 409, code: 'UNVERIFIED_CITATION' })
    await expect(curation.approveProposal('article-2')).resolves.toBe('unverified-citation')

    curationApi.approveKnowledgeWorkingRevision.mockRejectedValueOnce({ status: 409, code: 'OWNER_EXPOSURE_CONFIRMATION_REQUIRED' })
    await expect(curation.approveProposal('article-3')).resolves.toBe('owner-confirmation-required')

    curationApi.approveKnowledgeWorkingRevision.mockResolvedValueOnce({ data: { status: 'PUBLISHED' } })
    await curation.approveProposal('article-3', { confirmOwnerExposure: true, overrideReason: '人工确认引用内容准确' })
    expect(curationApi.approveKnowledgeWorkingRevision).toHaveBeenLastCalledWith({
      path: { articleId: 'article-3' },
      body: { confirmOwnerExposure: true, overrideUnverifiedCitations: true, overrideReason: '人工确认引用内容准确' },
      throwOnError: false,
    })
  })

  it('微调保存整体替换引用（删除的引用不再提交）并回填最新核验状态', async () => {
    curationApi.editKnowledgeReviewRevision.mockResolvedValue({ data: revisionOf({ citations: [] }) })
    const curation = useKnowledgeCuration(curationApi as never, { createKey: () => 'idem-7' })

    const outcome = await curation.saveReviewRevision('article-1', {
      title: '消防通道管理',
      summary: '摘要',
      aliases: ['消防'],
      category: '制度',
      contentMd: '# 消防通道',
      citations: [{ id: 'citation-2', quote: '保持畅通', locator: null }],
    })
    expect(outcome).toBe('saved')
    expect(curationApi.editKnowledgeReviewRevision).toHaveBeenCalledWith({
      body: {
        title: '消防通道管理',
        summary: '摘要',
        aliases: ['消防'],
        category: '制度',
        contentMd: '# 消防通道',
        citations: [{ id: 'citation-2', quote: '保持畅通', locator: null }],
      },
      path: { articleId: 'article-1' },
      throwOnError: false,
    })
    expect(curation.reviewRevision.value?.citations).toEqual([])
  })

  it('切换审核对象时丢弃前一个待审修订版的迟到响应', async () => {
    const first = deferred<{ data: KnowledgeRevisionResponse }>()
    const second = deferred<{ data: KnowledgeRevisionResponse }>()
    curationApi.getKnowledgeWorkingRevision
      .mockReturnValueOnce(first.promise)
      .mockReturnValueOnce(second.promise)
    const curation = useKnowledgeCuration(curationApi as never, { createKey: () => 'idem-9' })

    const firstLoad = curation.openReviewRevision('article-1')
    const secondLoad = curation.openReviewRevision('article-2')
    first.resolve({ data: revisionOf({ articleId: 'article-1' }) })
    await firstLoad
    expect(curation.reviewRevision.value).toBeNull()
    expect(curation.reviewLoading.value).toBe(true)

    second.resolve({ data: revisionOf({ articleId: 'article-2' }) })
    await secondLoad
    expect(curation.reviewRevision.value?.articleId).toBe('article-2')
    expect(curation.reviewLoading.value).toBe(false)
  })

  it('作业与审核加载状态使用判别联合，失败态可重试', async () => {
    curationApi.createKnowledgeCurationJob.mockResolvedValue({ data: jobOf('RUNNING') })
    curationApi.getKnowledgeCurationJob.mockResolvedValue({ data: jobOf('FAILED', { errorCode: 'CURATION_MODEL_UNAVAILABLE' }) })
    curationApi.getKnowledgeWorkingRevision.mockRejectedValueOnce({ status: 500 })
    const curation = useKnowledgeCuration(curationApi as never, { createKey: () => 'idem-10' })

    expect(curation.state.value).toBe('idle')
    await curation.compileText('制度原文')
    expect(curation.state.value).toBe('ready')
    await curation.refresh('job-1')
    expect(curation.job.value?.status).toBe('FAILED')
    expect(curation.jobFailureText.value).toContain('模型服务暂不可用')

    expect(curation.reviewState.value).toBe('idle')
    await curation.openReviewRevision('article-1')
    expect(curation.reviewState.value).toBe('error')
    expect(curation.reviewMessage.value).toContain('加载待审修订版失败')
    curation.dispose()
  })

  it('读取待审修订版失败时给出安全提示；退回唯一草稿被识别', async () => {
    curationApi.getKnowledgeWorkingRevision.mockRejectedValue({ status: 404, code: 'NOT_FOUND' })
    const curation = useKnowledgeCuration(curationApi as never, { createKey: () => 'idem-8' })
    await expect(curation.openReviewRevision('article-1')).resolves.toBeNull()
    expect(curation.reviewMessage.value).toContain('没有待审修订版')

    curationApi.discardKnowledgeWorkingRevision.mockResolvedValue({ response: { ok: false, status: 409 }, error: { status: 409, code: 'CANNOT_DISCARD_ONLY_DRAFT' } })
    await expect(curation.discardProposal('article-1', '重复')).resolves.toBe('only-draft')

    curationApi.discardKnowledgeWorkingRevision.mockResolvedValue({ response: { ok: true, status: 204 } })
    await expect(curation.discardProposal('article-2', '不采用')).resolves.toBe('discarded')
    expect(curationApi.discardKnowledgeWorkingRevision).toHaveBeenLastCalledWith({
      path: { articleId: 'article-2' },
      query: { reason: '不采用' },
      throwOnError: false,
    })
  })
})

describe('知识页编辑门禁（Ticket 06 行为）', () => {
  const owner = { audience: 'OWNER' as const }
  const staffOnlyManager = { audience: 'STAFF' as const, allowedRoles: null }

  function form(overrides: Partial<Record<string, unknown>> = {}) {
    return {
      title: '门禁制度',
      summary: '',
      content: '正文',
      category: '制度',
      aliasesText: '',
      audiences: { owner: false, staff: true, repair: false, collection: false, staffRoles: [] },
      ...overrides,
    } as never
  }

  it('字段校验返回就近错误且保留输入', () => {
    const result = validateEditorForm(form({
      title: ' ', content: '', summary: 'x'.repeat(301), aliasesText: 'a'.repeat(101),
      audiences: { owner: false, staff: false, repair: false, collection: false, staffRoles: [] },
    }))
    expect(result.valid).toBe(false)
    expect(result.errors).toMatchObject({
      title: '请输入标题',
      content: '请输入内容',
      summary: '摘要最长 300 字',
      aliases: '单个别名最长 100 字',
      audiences: '请至少选择一个受众',
    })
    expect(validateEditorForm(form()).valid).toBe(true)
  })

  it('受众扩大未确认时阻断提交；确认后放行；改动受众后重新要求确认', () => {
    const before = [staffOnlyManager]
    const draft = { owner: true, staff: true, repair: false, collection: false, staffRoles: [] }
    const pending = prepareAudienceSubmission(before, draft as never, null)
    expect(pending.broadened).toBe(true)
    expect(pending.requiresConfirmation).toBe(true)
    expect(pending.rules).toContainEqual({ audience: 'OWNER' })

    const confirmed = prepareAudienceSubmission(before, draft as never, pending.rules)
    expect(confirmed.broadened).toBe(true)
    expect(confirmed.requiresConfirmation).toBe(false)

    const changedDraft = { ...draft, collection: true }
    const changed = prepareAudienceSubmission(before, changedDraft as never, pending.rules)
    expect(changed.requiresConfirmation).toBe(true) // 确认集变化后重新确认
    const widenStaff = { ...draft, staffRoles: ['ROLE-002'] }
    const widened = prepareAudienceSubmission(before, widenStaff as never, pending.rules)
    expect(widened.broadened).toBe(true)
    expect(widened.requiresConfirmation).toBe(true)
  })

  it('仅员工（仅经理）与维修/追缴不触发确认；新建默认受众走安全默认', () => {
    const nonBroadening = prepareAudienceSubmission([], {
      owner: false, staff: true, repair: true, collection: false, staffRoles: [],
    } as never, null)
    expect(nonBroadening.broadened).toBe(false)
    expect(nonBroadening.requiresConfirmation).toBe(false)
    expect(isDefaultNewPageAudience([staffOnlyManager])).toBe(true)
    expect(isDefaultNewPageAudience([owner])).toBe(false)
  })

  it('已发布/停用页的 DRAFT 工作草稿必须从工作修订版回填；IN_REVIEW 阻断直发', () => {
    expect(editorNeedsWorkingRevision({ status: 'PUBLISHED', workingVersionStatus: 'DRAFT' })).toBe(true)
    expect(editorNeedsWorkingRevision({ status: 'DISABLED', workingVersionStatus: 'DRAFT' })).toBe(true)
    expect(editorNeedsWorkingRevision({ status: 'DRAFT', workingVersionStatus: 'DRAFT' })).toBe(false)
    expect(editorNeedsWorkingRevision({ status: 'PUBLISHED', workingVersionStatus: null })).toBe(false)

    expect(canPublishFromList({ status: 'DRAFT', workingVersionStatus: 'DRAFT' })).toBe(true)
    expect(canPublishFromList({ status: 'PUBLISHED', workingVersionStatus: 'DRAFT' })).toBe(true)
    expect(canPublishFromList({ status: 'DISABLED', workingVersionStatus: null })).toBe(true)
    expect(canPublishFromList({ status: 'PUBLISHED', workingVersionStatus: 'IN_REVIEW' })).toBe(false)
  })
})

describe('PAGE-KB-001 Phase 1 页面对接契约', () => {
  it('ROLE-002/003 不渲染写入口、外发设置与待审区', () => {
    expect(pageSource).toContain('canImportKnowledgeDocuments(auth.user?.roles ?? [])')
    expect(pageSource).toMatch(/v-if="canManage"\s+ref="safetyPanel"/)
    expect(pageSource).toMatch(/v-if="canManage"\s+class="knowledge-panel curation-panel"/)
    expect(pageSource).toMatch(/v-if="canManage"\s+label="操作"/)
    expect(pageSource).toContain('v-if="canManage" v-model="query.status"')
    expect(pageSource).toContain('v-if="canManage" v-model="query.revisionStatus"')
  })

  it('受众扩大必须勾选确认后才提交，并显式确认业主可见', () => {
    expect(pageSource).toContain('prepareAudienceSubmission(')
    expect(pageSource).toContain('audienceConfirmVisible.value = true')
    expect(pageSource).toContain('KNOWLEDGE_AUDIENCE_CONFIRM_NOTICE')
    expect(pageSource).toContain('confirmOwnerExposure: true')
    expect(pageSource).toContain('const broadening = audience.broadened')
    expect(pageSource).toContain('confirmedBroadening.value')
    expect(pageSource).toMatch(/audienceConfirmChecked[\s\S]*确认并保存/)
  })

  it('编辑已发布页提示旧版本继续服务；待审页阻断直接编辑', () => {
    expect(pageSource).toContain('旧发布版本继续对外服务')
    expect(pageSource).toContain('editorBlockedByReview')
    expect(pageSource).toContain('该页存在待审修订版')
  })

  it('外发关闭时不静默失败；未核验引用阻断一键批准并保留覆写入口', () => {
    expect(pageSource).toContain('策展外发开关未开启')
    expect(pageSource).toContain('scrollToSafetyPanel')
    expect(pageSource).toContain('v-if="!proposalApprovable(proposal)"')
    expect(pageSource).toContain(`v-if="row.workingVersionStatus === 'IN_REVIEW'"`)
    expect(pageSource).toContain(':error="formErrors.title"')
    expect(pageSource).toContain('overrideAndApprove')
    expect(pageSource).toContain('覆写并批准')
    expect(pageSource).toContain('proposalConflictText')
  })

  it('轮询、冲突刷新与卸载丢弃迟到响应接线完整', () => {
    expect(pageSource).toContain('refreshCurationJob')
    expect(pageSource).toContain('outboundConflict')
    expect(pageSource).toContain("outboundState === 'ready'")
    expect(pageSource).toContain("reviewState === 'error'")
    expect(pageSource).toContain('retryReviewLoad')
    expect(pageSource).toContain('disposeOutbound()')
    expect(pageSource).toContain('disposeCuration()')
    expect(pageSource).toContain('onBeforeUnmount')
  })
})
