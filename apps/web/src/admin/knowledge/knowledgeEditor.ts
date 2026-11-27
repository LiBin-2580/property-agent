import type { KnowledgeArticleResponse, KnowledgeAudienceRule } from '@property-agent/api-client'
import {
  audienceRulesFromDraft,
  isAudienceBroadening,
  parseAliasesInput,
  sameAudienceRules,
  type AudienceDraft,
} from './knowledgeWikiMeta'

/**
 * 知识页编辑器可测行为（P018 Ticket 06）。
 *
 * 从页面抽出的纯函数：字段校验、受众二次确认门禁、发布入口可见性、
 * 已发布页编辑时的数据来源判定。页面只做绑定，不重复业务判定。
 */

export type EditorField = 'title' | 'summary' | 'content' | 'category' | 'aliases' | 'audiences'

export interface EditorFormInput {
  title: string
  summary: string
  content: string
  category: string
  aliasesText: string
  audiences: AudienceDraft
}

export interface EditorValidation {
  errors: Partial<Record<EditorField, string>>
  valid: boolean
}

export function validateEditorForm(form: EditorFormInput): EditorValidation {
  const errors: Partial<Record<EditorField, string>> = {}
  const title = form.title.trim()
  if (!title) errors.title = '请输入标题'
  else if (title.length > 200) errors.title = '标题最长 200 字'
  if (!form.content.trim()) errors.content = '请输入内容'
  if (form.category && form.category.length > 64) errors.category = '分类最长 64 字'
  if (form.summary.length > 300) errors.summary = '摘要最长 300 字'
  if (parseAliasesInput(form.aliasesText).some((alias) => alias.length > 100)) {
    errors.aliases = '单个别名最长 100 字'
  }
  if (!audienceRulesFromDraft(form.audiences).length) errors.audiences = '请至少选择一个受众'
  return { errors, valid: Object.keys(errors).length === 0 }
}

export interface AudienceSubmission {
  rules: KnowledgeAudienceRule[]
  /** 相对原始受众是否构成 I9 扩大；请求体 confirmOwnerExposure 必须用它，不能用确认状态。 */
  broadened: boolean
  /** 当前待提交受众尚未被确认时阻断提交并弹窗。 */
  requiresConfirmation: boolean
}

/**
 * 受众提交门禁：相对原始受众扩大且当前确认集与待提交受众不同时需要确认；
 * 确认集必须精确等于本次受众，修改受众后自动重新确认。
 */
export function prepareAudienceSubmission(
  original: readonly KnowledgeAudienceRule[] | null | undefined,
  draft: AudienceDraft,
  confirmed: readonly KnowledgeAudienceRule[] | null | undefined,
): AudienceSubmission {
  const rules = audienceRulesFromDraft(draft)
  const broadened = isAudienceBroadening(original, rules)
  return {
    rules,
    broadened,
    requiresConfirmation: broadened && !sameAudienceRules(confirmed, rules),
  }
}

/** 新建页默认受众是否可跳过受众更新接口。 */
export function isDefaultNewPageAudience(rules: readonly KnowledgeAudienceRule[]): boolean {
  return sameAudienceRules(rules, [{ audience: 'STAFF', allowedRoles: null }])
}

/** 已发布/停用页存在 DRAFT 工作草稿时，编辑必须从工作修订版回填。 */
export function editorNeedsWorkingRevision(
  article: Pick<KnowledgeArticleResponse, 'status' | 'workingVersionStatus'>,
): boolean {
  return article.status !== 'DRAFT' && article.workingVersionStatus === 'DRAFT'
}

/** 手工草稿可直接发布；IN_REVIEW 必须走审核，不得从列表直发。 */
export function canPublishFromList(
  article: Pick<KnowledgeArticleResponse, 'status' | 'workingVersionStatus'>,
): boolean {
  if (article.workingVersionStatus === 'IN_REVIEW') return false
  return article.status === 'DRAFT'
    || article.status === 'DISABLED'
    || article.workingVersionStatus === 'DRAFT'
}
