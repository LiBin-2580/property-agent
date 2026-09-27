import { describe, expect, it } from 'vitest'
import approvalQueueSource from '@/admin/agent/ApprovalQueuePage.vue?raw'
import billGenerationSource from '@/admin/billing/BillGenerationPage.vue?raw'
import billsSource from '@/admin/billing/BillsPage.vue?raw'
import chargeStandardSource from '@/admin/billing/ChargeStandardPage.vue?raw'
import collectionTasksSource from '@/admin/collection/CollectionTasksPage.vue?raw'

const productionSources = {
  ChargeStandardPage: chargeStandardSource,
  BillGenerationPage: billGenerationSource,
  BillsPage: billsSource,
  CollectionTasksPage: collectionTasksSource,
  ApprovalQueuePage: approvalQueueSource,
}

// Match the complete compatibility-alias family. The negative lookahead protects
// active tokens such as --color-text-primary and --color-text-secondary.
const legacyToken = /--(?:color-(?:primary(?:-dark)?|bg(?:-page)?|surface-alt|text(?:-muted)?(?!-[a-z]))|spacing-(?:xs|sm|md|lg|xl|2xl|3xl)|font-size-(?:xs|sm|base|md|lg|xl|xxl))\b/i
const hardCodedColor = /#[0-9a-f]{3,8}\b/i
const hardCodedFont = /font-size\s*:\s*[^;}\n]*(?:\d+px|rem|em)/i
const hardCodedShadow = /box-shadow\s*:\s*[^;}\n]*(?:\d+px|rgba?\(|#)/i
const hardCodedSpacing = /(?:margin|padding|gap)(?:-(?:top|right|bottom|left))?\s*:\s*[^;}\n]*(?:\d+px|rem|em)/i
const inlineSpacing = /style\s*=\s*["'][^"']*(?:margin|padding|gap)\s*:/i

function expectToContainAll(source: string, snippets: string[]) {
  for (const snippet of snippets) expect(source).toContain(snippet)
}

describe('P012 UI-4 finance operations visual contract', () => {
  it('uses active visual tokens without local literals or inline spacing', () => {
    // Keep the exact-token boundary explicit so this test cannot regress by
    // treating active --color-text-* tokens as Legacy aliases.
    expect('--color-text').toMatch(legacyToken)
    expect('--color-text-primary').not.toMatch(legacyToken)
    expect('--color-text-regular').not.toMatch(legacyToken)
    expect('--color-text-secondary').not.toMatch(legacyToken)

    for (const [name, source] of Object.entries(productionSources)) {
      expect(source, `${name} contains a Legacy compatibility token`).not.toMatch(legacyToken)
      expect(source, `${name} contains a hard-coded color`).not.toMatch(hardCodedColor)
      expect(source, `${name} contains a hard-coded font declaration`).not.toMatch(hardCodedFont)
      expect(source, `${name} contains a non-token shadow`).not.toMatch(hardCodedShadow)
      expect(source, `${name} contains a hard-coded spacing declaration`).not.toMatch(hardCodedSpacing)
      expect(source, `${name} contains inline spacing`).not.toMatch(inlineSpacing)
    }
  })

  it('preserves charge-standard APIs, roles, handlers and optimistic version guards', () => {
    expectToContainAll(chargeStandardSource, [
      'listChargeStandards', 'createChargeStandard', 'updateChargeStandard', 'disableChargeStandard',
      "const canEdit = auth.hasAnyRole(['ROLE-003'])",
      "const canDisable = auth.hasAnyRole(['ROLE-001'])",
      '@click="openCreate"', '@click="openEdit(asStandard(row))"', '@click="disable(asStandard(row))"',
      'function openCreate()', 'function openEdit(row: ChargeStandardResponse)', 'async function save()', 'async function disable(row: ChargeStandardResponse)',
      "headers: { 'If-Match': editing.value.version || '0' }",
      "headers: { 'If-Match': row.version || '0' }",
    ])
    expect(chargeStandardSource).toMatch(/width="min\(560px,\s*calc\(100vw - var\(--spacing-\d+\)\)\)"/)
  })

  it('preserves preview-only billing generation and exception gating', () => {
    expectToContainAll(billGenerationSource, [
      'listUnits', 'previewBills', 'generateBills',
      'async function loadUnits()', 'async function createPreview()', 'async function confirmGenerate()',
      'if (!preview.value || preview.value.errorCount > 0) return',
      ':disabled="preview.errorCount > 0"',
      "'Idempotency-Key': globalThis.crypto.randomUUID()",
      '预览不形成正式应收，确认后才生成账单。',
    ])
    expect(billGenerationSource).toMatch(/\.summary\s*\{[^}]*grid-template-columns:\s*repeat\(\s*3\s*,[^)]*1fr\)/s)
    expect(billGenerationSource).toMatch(
      /@media\s*\(max-width:\s*1279px\)\s*\{[\s\S]*?\.generation-form\s*\{[^}]*grid-template-columns:\s*repeat\(\s*2\s*,\s*minmax\(0,\s*1fr\)\)[^}]*\}[\s\S]*?\.field-units\s*\{[^}]*grid-column:\s*span\s+2[^}]*\}/s,
    )
    expect(billGenerationSource).toMatch(
      /@media\s*\(max-width:\s*767px\)\s*\{[\s\S]*?\.generation-form\s*\{[^}]*grid-template-columns:\s*1fr[^}]*\}[\s\S]*?\.field-units\s*\{[^}]*grid-column:\s*auto[^}]*\}/s,
    )
  })

  it('preserves bill payment allocation, finance permissions, idempotency and version guards', () => {
    expectToContainAll(billsSource, [
      'cancelBill', 'createPaymentAdjustment', 'getBill', 'listBills', 'listUnits', 'registerPayment',
      "const canFinance = auth.hasAnyRole(['ROLE-003'])",
      'async function openDetail(row: BillResponse)', 'async function openPayment(row?: BillResponse)',
      'async function submitPayment()', 'async function submitAdjustment()', 'async function doCancel(row:BillResponse)',
      'calcAllocationTotalCents', 'calcAllocationValid', 'allocationError', 'moneyToCents', 'centsToMoney', 'moneyForSubmission',
      'const allocationValid = computed(', ':disabled="!allocationValid"', 'allocationTotalText', 'paymentAmountText',
      "'Idempotency-Key':globalThis.crypto.randomUUID()", "'If-Match':row.version||'0'",
    ])
    expect(billsSource).toMatch(/size="min\(640px,\s*calc\(100vw - var\(--spacing-\d+\)\)\)"/)
    expect(billsSource).toMatch(/width="min\(680px,\s*calc\(100vw - var\(--spacing-\d+\)\)\)"/)
    expect(billsSource).toMatch(/width="min\(480px,\s*calc\(100vw - var\(--spacing-\d+\)\)\)"/)
    expect(billsSource).toMatch(/@media\s*\(max-width:\s*767px\)[\s\S]*\.allocation\s*\{[^}]*grid-template-columns:\s*1fr/s)
  })

  it('preserves collection queries, status semantics and responsive task details', () => {
    expectToContainAll(collectionTasksSource, [
      'listCollectionTasks', 'listArrears', 'getCollectionTask',
      'async function loadTasks()', 'async function loadArrears()', 'async function openDetail(row: CollectionTaskResponse)',
      'const STATUS_TEXT', 'const STATUS_TAG', 'STAGE_TEXT',
      'show-overflow-tooltip', 'flex-wrap: wrap',
    ])
    expect(collectionTasksSource).toMatch(/size="min\(700px,\s*calc\(100vw - var\(--spacing-\d+\)\)\)"/)
  })

  it('preserves approval permission helpers, conflict guards and keyboard card entry', () => {
    expectToContainAll(approvalQueueSource, [
      'approveApprovalRequest', 'getApprovalRequest', 'listApprovalRequests', 'listInternalAccounts',
      'rejectApprovalRequest', 'returnApprovalRequest', 'withdrawApprovalRequest',
      'canApproveApproval', 'canWithdrawApproval',
      'const ACTION_TEXT: Record<string, string>',
      `WORK_ORDER_ASSIGNMENT: '工单派单'`,
      `WORK_ORDER_PRIORITY_CHANGE: '调整工单优先级'`,
      `COLLECTION_RESUME: '恢复催缴'`,
      `COLLECTION_LETTER_SEND: '发送催缴函'`,
      'const STATUS_TEXT: Record<string, string>',
      `PENDING: '待审批'`,
      `APPROVED: '已批准'`,
      `REJECTED: '已拒绝'`,
      `RETURNED: '已退回'`,
      `WITHDRAWN: '已撤回'`,
      `EXPIRED: '已过期'`,
      `INVALIDATED: '已失效'`,
      'const STATUS_TAG:',
      `PENDING: 'warning'`,
      `APPROVED: 'success'`,
      `REJECTED: 'danger'`,
      `RETURNED: 'info'`,
      `WITHDRAWN: 'info'`,
      `EXPIRED: 'info'`,
      `INVALIDATED: 'danger'`,
      'const RISK_TEXT: Record<string, string>',
      `L1: '自动执行'`,
      `L2: '人工审批'`,
      `L3: '人工处理'`,
      `if (item.requiresRole003 === true) return '财务/收费'`,
      `if (item.requiresRole003 === false) return '经理/管理员'`,
      `return '以请求权限校验为准'`,
      '<span class="approval-card__kicker">{{ item.riskLevel }} · {{ riskText(item.riskLevel) }}</span>',
      '<span class="approval-card__kicker">{{ selected.riskLevel }} · {{ riskText(selected.riskLevel) }}</span>',
      'async function load()', 'async function open(item: ApprovalRequestResponse)', 'async function decide(kind:', 'async function loadRepairers()',
      'auth.user?.roles || []', "auth.user?.accountId || ''",
      "headers: { 'If-Match': selected.value.version || '0' }",
      "'Idempotency-Key': `approval-${selected.value.id}`",
      'const terminal = (status?: string)',
      'if (kind === \'approve\') await approveApprovalRequest',
      'else if (kind === \'reject\') await rejectApprovalRequest(base)',
      'else await returnApprovalRequest(base)',
      `const base = { path: { requestId: selected.value.id }, headers: { 'If-Match': selected.value.version || '0' }, body: { comment, repairerId: repairerId.value } }`,
      "if (isApprovalRefreshConflict(e))",
      'const staleSelection = selected.value',
      'await load(); if (staleSelection) await open(staleSelection)',
      'ROLE-004', 'role: \'ROLE-004\'',
      '@click="open(item)"',
      '@click="decide(\'approve\')"', '@click="decide(\'return\')"', '@click="decide(\'reject\')"', '@click="decide(\'withdraw\')"',
      'v-if="selected && !terminal(selected.status)"',
      'tabindex="0"', 'role="button"', '@keydown.enter', '@keydown.space',
    ])
    expect(approvalQueueSource.match(/v-if="canApproveApproval\(auth\.user\?\.roles \|\| \[\], selected\)"/g) ?? []).toHaveLength(3)
    expect(approvalQueueSource.match(/v-if="canWithdrawApproval\(auth\.user\?\.roles \|\| \[\], selected, auth\.user\?\.accountId \|\| ''\)"/g) ?? []).toHaveLength(1)
  })
})
