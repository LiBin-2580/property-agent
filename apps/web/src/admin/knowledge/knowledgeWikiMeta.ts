import type {
  KnowledgeArticleResponse,
  KnowledgeAudienceRule,
  KnowledgeAudienceType,
  KnowledgePageType,
  KnowledgeRevisionStatus,
} from '@property-agent/api-client'

/**
 * P018 Wiki 管理端展示与受众安全判定（PAGE-KB-001 Phase 1 最小闭环）。
 *
 * 纯函数模块：页面类型/受众/修订版状态文案、受众草稿与规则互转、
 * 受众扩大（I9 二次确认）判定、策展作业/告警文案。
 * 受众扩大判定与服务端 `KnowledgeAudienceRule.broaderThan` 保持同一语义：
 * 新增 OWNER、新增带角色 STAFF、或在已有 STAFF 上追加角色需要确认；
 * 仅新增“仅经理可见”的 STAFF（无角色）或新增维修/追缴受众不需要确认。
 */

export const KNOWLEDGE_CURATION_TEXT_MAX = 60_000
export const KNOWLEDGE_CURATION_POLL_INTERVAL_MS = 3_000
export const KNOWLEDGE_CURATION_OUTBOUND_HINT = '策展外发开关关闭：编译会把来源文本发送给模型服务，请先在「外发安全开关」中开启「策展外发」后重试。'
export const KNOWLEDGE_AUDIENCE_CONFIRM_NOTICE = '本次保存将向业主开放知识页或放宽员工可见角色，服务端会写入含修改前后差量的审计事件。'

export const PAGE_TYPE_OPTIONS: ReadonlyArray<{ value: KnowledgePageType; label: string }> = [
  { value: 'FAQ', label: '常见问题' },
  { value: 'POLICY', label: '制度' },
  { value: 'SOP', label: '作业流程' },
  { value: 'TROUBLESHOOTING', label: '故障处置' },
  { value: 'GLOSSARY', label: '术语' },
]

export const AUDIENCE_OPTIONS: ReadonlyArray<{ value: KnowledgeAudienceType; label: string }> = [
  { value: 'OWNER', label: '业主' },
  { value: 'STAFF', label: '员工' },
  { value: 'REPAIR', label: '维修' },
  { value: 'COLLECTION', label: '追缴' },
]

export const REVISION_FILTER_OPTIONS: ReadonlyArray<{ value: KnowledgeRevisionStatus; label: string }> = [
  { value: 'DRAFT', label: '草稿' },
  { value: 'IN_REVIEW', label: '待审' },
  { value: 'PUBLISHED', label: '已发布' },
]

export const STAFF_ROLE_OPTIONS: ReadonlyArray<{ value: string; label: string }> = [
  { value: 'ROLE-002', label: '客服' },
  { value: 'ROLE-003', label: '财务' },
]

export const ARTICLE_STATUS_TEXT: Record<string, string> = {
  DRAFT: '草稿',
  PUBLISHED: '已发布',
  DISABLED: '已停用',
}

export const ARTICLE_STATUS_TAG: Record<string, 'warning' | 'success' | 'info'> = {
  DRAFT: 'warning',
  PUBLISHED: 'success',
  DISABLED: 'info',
}

export const REVISION_STATUS_TEXT: Record<string, string> = {
  DRAFT: '草稿',
  IN_REVIEW: '待审',
  PUBLISHED: '已发布',
  SUPERSEDED: '已替代',
  REJECTED: '已退回',
}

export const REVISION_STATUS_TAG: Record<string, 'warning' | 'primary' | 'success' | 'info'> = {
  DRAFT: 'warning',
  IN_REVIEW: 'primary',
  PUBLISHED: 'success',
  SUPERSEDED: 'info',
  REJECTED: 'info',
}

export const CURATION_JOB_STATUS_TEXT: Record<string, string> = {
  QUEUED: '排队中',
  RUNNING: '编译中',
  SUCCEEDED: '已完成',
  FAILED: '失败',
}

export const CURATION_JOB_STATUS_TAG: Record<string, 'info' | 'warning' | 'success' | 'danger'> = {
  QUEUED: 'info',
  RUNNING: 'warning',
  SUCCEEDED: 'success',
  FAILED: 'danger',
}

const CURATION_ERROR_TEXT: Record<string, string> = {
  EXTERNAL_SEND_DISABLED: KNOWLEDGE_CURATION_OUTBOUND_HINT,
  CURATION_DAILY_LIMIT_EXCEEDED: '今日策展作业已达上限，请明日再试。',
  CURATION_MODEL_UNAVAILABLE: '策展模型服务暂不可用，本次未生成提案；请稍后重新发起。',
  INVALID_MODEL_OUTPUT: '模型输出不符合知识草案规范，本次作业已失败；请检查来源文本后重新发起。',
  CURATION_SOURCE_UNAVAILABLE: '来源文本不可用或超过 60,000 字上限，请重新上传或粘贴。',
  CURATION_LEASE_EXPIRED: '作业租约已过期，本次未完成；请重新发起编译。',
  CURATION_LEASE_LOST: '作业租约丢失，本次未完成；请重新发起编译。',
  CURATION_OUTPUT_LIMIT_EXCEEDED: '模型输出超过页面/章节上限，本次作业已失败；请缩小来源范围后重试。',
  CURATION_TARGET_NOT_FOUND: '目标知识页不存在或已变更，请刷新后重新发起。',
  CURATION_AUTH_FAILED: '策展服务鉴权失败，请联系管理员检查服务配置。',
  CURATION_REQUEST_INVALID: '策展请求不合法，请检查来源文本后重新发起。',
  CURATION_FAILED: '策展作业失败，请稍后重新发起。',
  IDEMPOTENCY_CONFLICT: '该请求标识已用于不同内容，请重新发起。',
}

const PII_WARNING_TEXT: Record<string, string> = {
  PHONE_NUMBER: '手机号',
  ID_CARD: '身份证号',
  BANK_CARD: '银行卡号',
  ROOM_NUMBER: '房号',
}

const DYNAMIC_FACT_WARNING_TEXT: Record<string, string> = {
  DYNAMIC_BILLING_FACT: '疑似账单/欠费动态事实',
}

export function articleStatusText(status: string | null | undefined): string {
  return status ? ARTICLE_STATUS_TEXT[status] ?? '状态未知' : '状态未知'
}

export function articleStatusTag(status: string | null | undefined): 'warning' | 'success' | 'info' {
  return status ? ARTICLE_STATUS_TAG[status] ?? 'info' : 'info'
}

export function curationJobStatusText(status: string | null | undefined): string {
  return status ? CURATION_JOB_STATUS_TEXT[status] ?? '状态未知' : '状态未知'
}

export function curationJobStatusTag(status: string | null | undefined): 'info' | 'warning' | 'success' | 'danger' {
  return status ? CURATION_JOB_STATUS_TAG[status] ?? 'info' : 'info'
}

export function pageTypeLabel(pageType: KnowledgePageType | null | undefined): string {
  if (!pageType) return '未标注类型'
  return PAGE_TYPE_OPTIONS.find((option) => option.value === pageType)?.label ?? '其他类型'
}

/** 页面当前展示修订版状态：优先工作修订版，其次页面状态（DISABLED 无修订版时为 null）。 */
export function articleRevisionStatus(article: Pick<KnowledgeArticleResponse, 'status' | 'workingVersionStatus'>): KnowledgeRevisionStatus | null {
  if (article.workingVersionStatus) return article.workingVersionStatus
  if (article.status === 'PUBLISHED') return 'PUBLISHED'
  if (article.status === 'DRAFT') return 'DRAFT'
  return null
}

export function revisionStatusText(status: KnowledgeRevisionStatus | null): string {
  return status ? REVISION_STATUS_TEXT[status] ?? '状态未知' : '—'
}

export function revisionStatusTag(status: KnowledgeRevisionStatus | null): 'warning' | 'primary' | 'success' | 'info' {
  return status ? REVISION_STATUS_TAG[status] ?? 'info' : 'info'
}

export function describeAudienceRule(rule: KnowledgeAudienceRule): string {
  if (rule.audience === 'OWNER') return '业主'
  if (rule.audience === 'REPAIR') return '维修'
  if (rule.audience === 'COLLECTION') return '追缴'
  const roles = rule.allowedRoles ?? []
  if (!roles.length) return '员工（仅经理）'
  const labels = roles.map((role) => STAFF_ROLE_OPTIONS.find((option) => option.value === role)?.label ?? '其他角色')
  return `员工（${labels.join('、')}）`
}

export function describeAudiences(rules: readonly KnowledgeAudienceRule[] | null | undefined): string[] {
  return (rules ?? []).map(describeAudienceRule)
}

export interface AudienceDraft {
  owner: boolean
  staff: boolean
  repair: boolean
  collection: boolean
  staffRoles: string[]
}

export function emptyAudienceDraft(): AudienceDraft {
  return { owner: false, staff: false, repair: false, collection: false, staffRoles: [] }
}

/** 新建页默认受众：员工可见但仅经理（STAFF.allowedRoles=null），绝不默认暴露给业主。 */
export function newPageAudienceDraft(): AudienceDraft {
  return { ...emptyAudienceDraft(), staff: true }
}

export function audienceDraftFromRules(rules: readonly KnowledgeAudienceRule[] | null | undefined): AudienceDraft {
  const draft = emptyAudienceDraft()
  for (const rule of rules ?? []) {
    if (rule.audience === 'OWNER') draft.owner = true
    if (rule.audience === 'STAFF') {
      draft.staff = true
      draft.staffRoles = [...(rule.allowedRoles ?? [])]
    }
    if (rule.audience === 'REPAIR') draft.repair = true
    if (rule.audience === 'COLLECTION') draft.collection = true
  }
  return draft
}

/** 受众草稿 → 契约规则；STAFF 无角色时 allowedRoles 显式为 null（仅经理可见）。 */
export function audienceRulesFromDraft(draft: AudienceDraft): KnowledgeAudienceRule[] {
  const rules: KnowledgeAudienceRule[] = []
  if (draft.owner) rules.push({ audience: 'OWNER' })
  if (draft.staff) {
    const roles = [...new Set(draft.staffRoles)]
    rules.push({ audience: 'STAFF', allowedRoles: roles.length ? roles : null })
  }
  if (draft.repair) rules.push({ audience: 'REPAIR' })
  if (draft.collection) rules.push({ audience: 'COLLECTION' })
  return rules
}

export function isAudienceBroadening(
  before: readonly KnowledgeAudienceRule[] | null | undefined,
  after: readonly KnowledgeAudienceRule[] | null | undefined,
): boolean {
  const previous = before ?? []
  return (after ?? []).some((rule) => {
    const existing = previous.find((candidate) => candidate.audience === rule.audience)
    if (!existing) {
      if (rule.audience === 'OWNER') return true
      return rule.audience === 'STAFF' && (rule.allowedRoles?.length ?? 0) > 0
    }
    if (rule.audience !== 'STAFF') return false
    const beforeRoles = new Set(existing.allowedRoles ?? [])
    return (rule.allowedRoles ?? []).some((role) => !beforeRoles.has(role))
  })
}

export function sameAudienceRules(
  left: readonly KnowledgeAudienceRule[] | null | undefined,
  right: readonly KnowledgeAudienceRule[] | null | undefined,
): boolean {
  const normalize = (rules: readonly KnowledgeAudienceRule[] | null | undefined) =>
    [...(rules ?? [])]
      .map((rule) => `${rule.audience}:${[...(rule.allowedRoles ?? [])].sort().join(',')}`)
      .sort()
      .join('|')
  return normalize(left) === normalize(right)
}

export function parseAliasesInput(value: string): string[] {
  return [...new Set(value
    .split(/[,，、\n]/)
    .map((alias) => alias.trim())
    .filter(Boolean))]
}

export function formatAliasesInput(aliases: readonly string[] | null | undefined): string {
  return (aliases ?? []).join('、')
}

export function validateCurationText(rawText: string): string | null {
  const trimmed = rawText.trim()
  if (!trimmed) return '请粘贴需要编译的原始文本'
  if (trimmed.length > KNOWLEDGE_CURATION_TEXT_MAX) {
    return `粘贴文本超过 ${KNOWLEDGE_CURATION_TEXT_MAX.toLocaleString('zh-CN')} 字上限`
  }
  return null
}

export function curationErrorText(errorCode: string | null | undefined): string {
  if (!errorCode) return '策展作业失败，请稍后重新发起。'
  return CURATION_ERROR_TEXT[errorCode] ?? '策展作业失败，请稍后重新发起。'
}

export function piiWarningTexts(codes: readonly string[] | null | undefined): string[] {
  return (codes ?? []).map((code) => PII_WARNING_TEXT[code] ?? code)
}

export function dynamicFactWarningTexts(codes: readonly string[] | null | undefined): string[] {
  return (codes ?? []).map((code) => DYNAMIC_FACT_WARNING_TEXT[code] ?? code)
}

/** 提案可一键批准：待审且无未核验引用（覆写路径单独走审核弹窗）。 */
export function proposalApprovable(proposal: { status: string; unverifiedCitationCount?: number }): boolean {
  return proposal.status === 'IN_REVIEW' && (proposal.unverifiedCitationCount ?? 0) === 0
}

export function proposalConflictText(reason: string | null | undefined): string {
  if (!reason) return '该页已有活跃工作草稿，本次提案已跳过，未覆盖人工草稿。'
  if (reason === 'ACTIVE_WORKING_REVISION') return '该页已有活跃工作草稿，本次提案已跳过，未覆盖人工草稿。'
  if (reason === 'SLUG_CONFLICT') return '页面标识已存在，本次提案已跳过，请人工核对。'
  return `本次提案已跳过（${reason}），未写入任何内容。`
}
