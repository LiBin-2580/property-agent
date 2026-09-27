import { describe, expect, it } from 'vitest'
import agentControlSource from '@/admin/agent/AgentControlPage.vue?raw'
import conversationDetailSource from '@/admin/customerservice/ConversationDetailPage.vue?raw'
import conversationListSource from '@/admin/customerservice/ConversationListPage.vue?raw'
import billSummarySource from '@/admin/customerservice/components/BillSummaryCard.vue?raw'
import knowledgeSource from '@/admin/knowledge/KnowledgeBasePage.vue?raw'
import routerSource from '@/router/index.ts?raw'

const productionSources = {
  KnowledgeBasePage: knowledgeSource,
  ConversationListPage: conversationListSource,
  ConversationDetailPage: conversationDetailSource,
  BillSummaryCard: billSummarySource,
  AgentControlPage: agentControlSource,
}

// Keep the exact-token boundary: --color-text-primary/regular/secondary are
// active tokens and must not be mistaken for the --color-text alias.
const legacyToken = /--(?:color-(?:primary(?:-dark)?|bg(?:-page)?|surface-alt|text(?:-muted)?(?!-[a-z]))|spacing-(?:xs|sm|md|lg|xl|2xl|3xl)|font-size-(?:xs|sm|base|md|lg|xl|xxl))\b/i
const hardCodedColor = /#[0-9a-f]{3,8}\b/i
const hardCodedFont = /font-size\s*:\s*[^;}\n]*(?:\d+px|rem|em)/i
const hardCodedShadow = /box-shadow\s*:\s*[^;}\n]*(?:\d+px|rgba?\(|#)/i
const hardCodedRadius = /border-radius\s*:\s*[^;}\n]*(?:\d+px|rem|em)/i
const hardCodedSpacing = /(?:margin|padding|gap)(?:-(?:top|right|bottom|left))?\s*:\s*[^;}\n]*(?:\d+px|rem|em)/i
const inlineSpacing = /style\s*=\s*["'][^"']*(?:margin|padding|gap|width|height)\s*:/i
const viewportSize = /(?:width|size)="min\(\d+px,\s*(?:calc\(100vw - var\(--spacing-\d+\)\)|100vw)\)"/i

function expectToContainAll(source: string, snippets: string[]) {
  for (const snippet of snippets) expect(source).toContain(snippet)
}

describe('P012 UI-7 customer service and Agent visual contract', () => {
  it('uses active visual tokens without local literals or inline spacing', () => {
    expect('--color-text').toMatch(legacyToken)
    expect('--color-text-primary').not.toMatch(legacyToken)
    expect('--color-text-regular').not.toMatch(legacyToken)
    expect('--color-text-secondary').not.toMatch(legacyToken)

    for (const [name, source] of Object.entries(productionSources)) {
      expect(source, `${name} contains a Legacy compatibility token`).not.toMatch(legacyToken)
      expect(source, `${name} contains a hard-coded color`).not.toMatch(hardCodedColor)
      expect(source, `${name} contains a hard-coded font declaration`).not.toMatch(hardCodedFont)
      expect(source, `${name} contains a non-token shadow`).not.toMatch(hardCodedShadow)
      expect(source, `${name} contains a hard-coded radius`).not.toMatch(hardCodedRadius)
      expect(source, `${name} contains a hard-coded spacing declaration`).not.toMatch(hardCodedSpacing)
      expect(source, `${name} contains inline spacing`).not.toMatch(inlineSpacing)
    }
  })

  it('preserves knowledge CRUD, ROLE-001 gate, publish/disable states and safety confirmations', () => {
    expectToContainAll(knowledgeSource, [
      'createKnowledgeArticle', 'disableKnowledgeArticle', 'listKnowledgeArticles', 'publishKnowledgeArticle', 'updateKnowledgeArticle',
      "const canManage = auth.hasAnyRole(['ROLE-001'])",
      "DRAFT: '草稿'", "PUBLISHED: '已发布'", "DISABLED: '已停用'",
      'async function load()', 'function search()', 'function openCreate()', 'function openEdit(row: KnowledgeArticleResponse)',
      'async function submitForm()', 'async function confirmPublish(row: KnowledgeArticleResponse)', 'async function confirmDisable(row: KnowledgeArticleResponse)',
      'status: query.status || undefined', 'offset: (page.value - 1) * query.limit', 'limit: query.limit',
      'title: form.title.trim()', 'content: form.content.trim()', 'category: form.category.trim() || undefined',
      '发布后', '不再作为客服 Agent 自动回答的依据',
      '@click="openCreate"', '@click="openEdit(asArticle(row))"', '@click="confirmPublish(asArticle(row))"', '@click="confirmDisable(asArticle(row))"',
      'v-if="canManage"',
    ])
    expect(knowledgeSource).toMatch(viewportSize)
    expect(knowledgeSource).toMatch(/overflow-x\s*:\s*auto/i)
  })

  it('preserves conversation list query, state/control semantics and detail routing', () => {
    expectToContainAll(conversationListSource, [
      'listConversations', 'useRouter', 'async function load()', 'function search()', 'function reset()', 'function openDetail(id: string)',
      "OPEN: '待处理'", "WAITING_OWNER: '等待业主'", "WAITING_STAFF: '客服处理中'", "RESOLVED: '已解决'",
      "AGENT_ACTIVE: '自动处理'", "HUMAN_TAKEOVER: '人工接管中'", "PAUSED: '已暂停'",
      'status: filterStatus.value || undefined', 'controlState: filterControl.value || undefined', 'keyword: keyword.value.trim() || undefined',
      'offset: (page.value - 1) * pageSize', 'limit: pageSize',
      "router.push(`/admin/conversations/${id}`)", '状态说明', '接管状态',
      '@keydown.enter="search"', '@click="search"', '@click="reset"', '@row-click',
    ])
    expect(routerSource).toMatch(/path:\s*'conversations'[\s\S]*?name:\s*'admin-conversations'[\s\S]*?meta:\s*\{ roles: \['ROLE-001', 'ROLE-002'\] \}/s)
    expect(routerSource).toMatch(/path:\s*'conversations\/:id'[\s\S]*?name:\s*'admin-conversation-detail'[\s\S]*?meta:\s*\{ roles: \['ROLE-001', 'ROLE-002'\] \}/s)
    expect(conversationListSource).toMatch(/overflow-x\s*:\s*auto/i)
  })

  it('preserves conversation detail polling, takeover/release, Agent states and bill-summary privacy boundary', () => {
    expectToContainAll(conversationDetailSource, [
      'createStaffMessage', 'getConversation', 'releaseConversation', 'takeoverConversation', 'useProcessingPolling', 'BillSummaryCard',
      "WAITING_STAFF: '客服处理中'", "HUMAN_TAKEOVER", "PROCESSING: '处理中'", "WAITING_HUMAN: '等待人工'", "DEGRADED: '已降级'", "FAILED: '处理失败'",
      'const { loadAndEvaluate, startPollingAfterSend } = useProcessingPolling(',
      'headers: { \'Idempotency-Key\': globalThis.crypto.randomUUID() }', 'await startPollingAfterSend()',
      "detail.value?.status === 'WAITING_STAFF'", "detail.value?.controlState === 'AGENT_ACTIVE'",
      'async function submitTakeover()', 'async function submitRelease()', '请填写接管原因', '接管原因最长 500 字',
      'body: { reason }', 'showEscalationBanner', 'takeover-banner', 'Agent 仅可提供只读建议',
      'detail.relatedObjects?.billIds?.length', ':bill-id="billId"', 'followUpQuestions', 'sources',
      'v-if="error"', '加载失败', '@click="load"', 'v-model="newContent"', 'maxlength="4000"',
    ])
    expect(conversationDetailSource).toMatch(viewportSize)
    expect(conversationDetailSource).toMatch(/overflow-y\s*:\s*auto/i)
    expect(billSummarySource).toContain('getCustomerServiceBillSummary')
    expect(billSummarySource).toContain('BILL_STATUS_TEXT')
    expect(billSummarySource).toContain('BILL_STATUS_TAG')
    expect(billSummarySource).toContain('FEE_TYPE_TEXT')
    expect(billSummarySource).toContain('formatMoney')
    expect(billSummarySource).toContain('formatPeriod')
    expect(billSummarySource).toContain('placeholder')
    for (const sensitiveField of ['paymentMethod', 'voucherReference', 'adjustmentNotes', 'ownerPhone']) {
      expect(billSummarySource).not.toContain(sensitiveField)
    }
    expect(billSummarySource).toMatch(/grid-template-columns:\s*repeat\(2,/)
  })

  it('preserves Agent scope permissions, pause/resume guards and failed-task takeover/retry semantics', () => {
    expectToContainAll(agentControlSource, [
      'listAgentControls', 'pauseAgentControl', 'resumeAgentControl', 'listFailedTasks', 'takeoverFailedTask', 'retryFailedTask',
      'getAllowedScopes', 'canPauseScope', 'loadScopeOptionPage', 'SCOPE_OPTION_PAGE_SIZE',
      "const scopeTypes: AgentControlScope[] = ['AGENT', 'OWNER', 'CONVERSATION', 'COLLECTION']",
      'function canPause(scopeType: string)', 'const allowedScopes = computed(',
      'supportsRemoteScopeSearch', 'scopeOptionRequest', 'async function loadScopeOptions(scopeType: AgentControlScope',
      'async function openPause(scopeType: AgentControlScope)', 'onScopeOptionPageChange', 'onScopeOptionSearch',
      'if (!pauseForm.value.scopeId)', 'if (!pauseForm.value.reason.trim())', 'Idempotency-Key',
      'async function doResume()', "'If-Match': resumeVersion.value", 'resumeVersion.value = String(control.version)',
      'FAILED', 'TAKEN_OVER', 'RETRY_SUBMITTED', 'RECOVERED', 'businessDomain', 'correlationId',
      'function canTakeover(task: FailedTaskResponse)', 'function canRetry(task: FailedTaskResponse)',
      'async function doTakeover(task: FailedTaskResponse)', 'async function doRetry(task: FailedTaskResponse)',
      "'If-Match': String(task.version)", 'problem?.status === 409 && problem.current',
      'const current = problem.current', 'statusTagType(status: string)', 'row.retryable', 'row.takeoverBy', 'row.retryTaskId',
      'v-if="row.state === \'PAUSED\' && canPause(row.scopeType)"', '@click="openResume(row as AgentControlResponse)"',
      '@click="doTakeover(row as FailedTaskResponse)"', '@click="doRetry(row as FailedTaskResponse)"',
    ])
    expect(agentControlSource).toMatch(/(?:width|size)="min\(\d+px,\s*(?:calc\(100vw - var\(--spacing-\d+\)\)|100vw)\)"/)
    expect(agentControlSource).toMatch(/overflow-x\s*:\s*auto/i)
  })
})
