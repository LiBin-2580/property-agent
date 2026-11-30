import { test, expect } from '@playwright/test'
import { mkdirSync, writeFileSync } from 'node:fs'
import path from 'node:path'

/**
 * 万象智枢全站视觉覆盖（浏览器测试层夹具）。
 * 仅用于视觉和路由烟测；数据是合成夹具，不写生产源码。
 */

const OUT = path.resolve(process.cwd(), '..', 'evidence', 'full', 'web')
mkdirSync(OUT, { recursive: true })

const ADMIN_ME = {
  accountId: 'acct-linlan', username: 'linlan', displayName: '林岚',
  roles: ['ROLE-001', 'ROLE-002', 'ROLE-003'], tenantId: 'tenant-yunqi',
  communityId: 'community-yunqi', communityName: '云栖里',
}
const OWNER_ME = {
  ownerAccountId: 'owner-zhou', name: '周敏', phone: '13900001111',
  units: [{ unitId: 'unit-3-202', unitName: '3 栋 2 单元 202', isPrimaryPayer: true }],
}
const REPAIR_ME = {
  accountId: 'acct-repairer', username: 'repairer', displayName: '陈建国',
  roles: ['ROLE-004'], tenantId: 'tenant-yunqi', communityId: 'community-yunqi', communityName: '云栖里',
}

const now = Date.now()
const iso = (offset = 0) => new Date(now + offset).toISOString()
const page = (items: unknown[] = [], total = 0) => ({ offset: 0, limit: 20, total, items })

const WO = {
  id: 'wo-017', no: 'WO-2026-1128-017', unitId: 'unit-3-202', unitName: '3 栋 2 单元 202',
  ownerName: '周敏', category: '公共设施 · 电梯井渗水',
  description: '电梯井道顶部持续渗水，电梯门口积水，已放置警示牌。',
  status: 'IN_PROGRESS', riskLevel: 'EMERGENCY',
  recommendedRepairerId: 'repairer-chen', recommendedRepairerName: '陈建国',
  recommendationReason: '机电维修 · 电梯井道经验 8 年。', classificationConfidence: 0.94,
  l3Reason: null, classifiedAt: iso(-3600000), assignedRepairerName: '陈建国',
  expectedCompletionAt: iso(9 * 3600000), cancelRequested: false, cancelRequestReason: null,
  rejectReason: null, ownerFeedback: null, reopenRequested: false, closedWithoutOwnerConfirmation: false,
  attachments: [
    { fileId: 'file-1', fileName: '电梯井积水-01.jpg', mimeType: 'image/jpeg', sizeBytes: 1843200 },
    { fileId: 'file-2', fileName: '井道顶部渗水点.png', mimeType: 'image/png', sizeBytes: 987136 },
    { fileId: 'file-3', fileName: '现场警示与积水范围.webp', mimeType: 'image/webp', sizeBytes: 1423360 },
  ],
  assignmentHistory: [
    { id: 'assign-1', repairerId: 'repairer-chen', repairerName: '陈建国', status: 'ACCEPTED', assignedAt: iso(-8 * 3600000), acceptedAt: iso(-7 * 3600000), rejectReason: null },
  ],
  timeline: [
    { id: 'evt-1', at: iso(-10 * 3600000), actorType: 'OWNER', actorName: '周敏', action: '提交报修', toState: 'PENDING_ASSIGNMENT', comment: '电梯井顶部持续渗水，门口已积水。' },
    { id: 'evt-2', at: iso(-9 * 3600000), actorType: 'AGENT', actorName: '维修 Agent', action: '完成分类', comment: '公共设施 / 电梯井渗水 · 紧急；置信度 94%。' },
    { id: 'evt-3', at: iso(-8 * 3600000), actorType: 'STAFF', actorName: '林岚', action: '人工派单', fromState: 'PENDING_ASSIGNMENT', toState: 'PENDING_ACCEPTANCE', comment: '按推荐人员派单。' },
    { id: 'evt-4', at: iso(-7 * 3600000), actorType: 'STAFF', actorName: '陈建国', action: '维修人员接单', fromState: 'PENDING_ACCEPTANCE', toState: 'IN_PROGRESS', comment: '已出发。' },
  ],
  createdAt: iso(-10 * 3600000), version: '7',
  source: { conversationId: 'conv-017', sourceMessageId: 'msg-017-1' },
}

const CONV = {
  id: 'conv-017', status: 'WAITING_STAFF', controlState: 'AGENT_ACTIVE', agentPaused: false,
  ownerName: '周敏', unitName: '3 栋 2 单元 202', processingState: 'RESULT',
  source: null, relatedObjects: {},
  messages: [
    { id: 'msg-1', conversationId: 'conv-017', senderType: 'OWNER', senderName: '周敏', channel: 'OWNER_WEB', content: '电梯井门口一直有水，能安排人来看看吗？', createdAt: iso(-9 * 3600000) },
    { id: 'msg-2', conversationId: 'conv-017', senderType: 'AGENT', senderName: '客服 Agent', channel: 'OWNER_WEB', content: '已记录位置和情况，建议先设置警示并暂停使用电梯。', createdAt: iso(-8 * 3600000), kind: 'ANSWER', sources: [{ reference: 'KB-WO-001', title: '公共区域渗水处置', snippet: '先隔离现场，再派维修。' }] },
  ],
}

const ACCOUNTS = [
  { id: 'acct-linlan', username: 'linlan', displayName: '林岚', phone: '13800001111', status: 'ACTIVE', roles: ['ROLE-001', 'ROLE-002'], createdAt: iso(-86400000 * 40), version: '3' },
  { id: 'acct-finance', username: 'finance', displayName: '沈禾', phone: '13800002222', status: 'ACTIVE', roles: ['ROLE-003'], createdAt: iso(-86400000 * 28), version: '2' },
  { id: 'acct-repairer', username: 'repairer', displayName: '陈建国', phone: '13800003333', status: 'DISABLED', roles: ['ROLE-004'], createdAt: iso(-86400000 * 12), version: '1' },
]

const KNOWLEDGE_ARTICLE = {
  id: 'art-parking-2026', slug: 'parking-fee-2026', pageType: 'POLICY',
  title: '2026 停车收费说明', summary: '地下车位月租与临停计费口径。',
  aliases: ['停车费', '地下车位'], category: '收费标准',
  content: '# 2026 停车收费说明\n\n地下固定车位每月 300 元，按自然月计费。\n\n## 临停\n\n前 30 分钟免费，超出部分每小时 5 元，单日封顶 30 元。\n',
  status: 'PUBLISHED', version: '4', publishedVersionId: 'rev-parking-2', workingVersionId: 'rev-parking-2',
  workingVersionStatus: 'PUBLISHED', audiences: [{ audience: 'STAFF', allowedRoles: ['ROLE-001', 'ROLE-002'] }],
  publishedAt: iso(-86400000 * 9), publishedBy: '林岚', createdAt: iso(-86400000 * 30),
}

const BILLS = [
  { id: 'bill-2026-11', no: 'B-2026-11-001', unitId: 'unit-3-202', unitName: '3 栋 2 单元 202', ownerName: '周敏', feeType: 'PROPERTY_FEE', periodStart: '2026-11-01', periodEnd: '2026-11-30', basis: '118.00 ㎡ × 2.78 元/㎡', amount: '328.50', paidAmount: '0.00', unpaidAmount: '328.50', dueDate: '2026-12-10', status: 'CONFIRMED_UNPAID', confirmedAt: iso(-86400000 * 2), version: '2' },
  { id: 'bill-2026-10', no: 'B-2026-10-018', unitId: 'unit-3-202', unitName: '3 栋 2 单元 202', ownerName: '周敏', feeType: 'PARKING_FEE', periodStart: '2026-10-01', periodEnd: '2026-10-31', basis: '地下车位 B-102', amount: '180.00', paidAmount: '180.00', unpaidAmount: '0.00', dueDate: '2026-11-10', status: 'PAID', confirmedAt: iso(-86400000 * 32), version: '3' },
]

const APPROVAL = {
  id: 'approval-017', actionType: 'COLLECTION_RESUME', targetType: 'collectionTask', targetId: 'task-017',
  targetSummary: '3 栋 2 单元 202 · 欠费 328.50 元', targetVersion: '2', status: 'PENDING', riskLevel: 'L2',
  requiresRole003: true, requesterId: 'acct-linlan', requesterName: '林岚', reason: '业主已说明本周五前缴费，申请恢复催缴沟通。',
  expectedSideEffects: '恢复催缴任务并记录审计事件。', comment: null, agentRunId: null, previousRequestId: null,
  createdAt: iso(-3600000), expiresAt: iso(23 * 3600000), decidedById: null, decidedByName: null, decidedAt: null, version: '2',
}

const AGENT_CONTROLS = [
  { id: 'control-1', scopeType: 'AGENT', scopeId: 'agent-cs', scopeName: '客服 Agent', state: 'PAUSED', reason: '等待知识库校对完成。', operatedBy: '林岚', operatedAt: iso(-7200000), version: '3' },
  { id: 'control-2', scopeType: 'COLLECTION', scopeId: 'collection-default', scopeName: '催缴默认范围', state: 'ACTIVE', reason: '策略复核完成。', operatedBy: '林岚', operatedAt: iso(-86400000), version: '1' },
]

const UNITS = [
  { id: 'unit-3-202', name: '2 单元 202', buildingName: '3 栋', unitName: '3 栋 2 单元 202' },
  { id: 'unit-5-101', name: '1 单元 101', buildingName: '5 栋', unitName: '5 栋 1 单元 101' },
]

const OWNER_BILLS = [
  { id: 'bill-2026-11', feeType: 'PROPERTY_FEE', periodStart: '2026-11-01', periodEnd: '2026-11-30', amount: '328.50', paidAmount: '0.00', unpaidAmount: '328.50', dueDate: '2026-12-10', status: 'CONFIRMED_UNPAID' },
  { id: 'bill-2026-10', feeType: 'PARKING_FEE', periodStart: '2026-10-01', periodEnd: '2026-10-31', amount: '180.00', paidAmount: '180.00', unpaidAmount: '0.00', dueDate: '2026-11-10', status: 'PAID' },
]

const OWNER_CONVERSATIONS = [
  { id: 'conv-owner-1', status: 'WAITING_STAFF', controlState: 'AGENT_ACTIVE', processingState: 'RESULT', messages: [{ id: 'm1', conversationId: 'conv-owner-1', senderType: 'OWNER', senderName: '周敏', channel: 'OWNER_WEB', content: '厨房水槽下水慢，能安排师傅看看吗？', createdAt: iso(-3600000) }, { id: 'm2', conversationId: 'conv-owner-1', senderType: 'AGENT', senderName: '客服 Agent', channel: 'OWNER_WEB', content: '已收到，请补充一张水槽下方照片。', createdAt: iso(-3000000) }] },
]

async function adminFixture(pageObj: any) {
  await pageObj.route('**/api/v1/**', async (route: any) => {
    const request = route.request()
    const url = new URL(request.url())
    const p = url.pathname
    const method = request.method()
    const json = (body: unknown, status = 200) => route.fulfill({ status, contentType: 'application/json', body: JSON.stringify(body) })
    if (p === '/api/v1/auth/internal/me') return json(ADMIN_ME)
    if (p === '/api/v1/auth/owner/me') return json({}, 401)
    if (p === '/api/v1/dashboard/summary') return json({ pendingWorkItems: 12, overdueWorkOrders: 3, pendingApprovals: 2, activeDisputes: 1, pausedAgents: [], arrearsSummary: { count: 18, amount: '86420.00' }, unavailableMetrics: [] })
    if (p === '/api/v1/dashboard/operations') return json({ asOf: iso(), health: 'ATTENTION', facts: [], activity: { status: 'AVAILABLE', items: [] } })
    if (p === '/api/v1/my-work-items') return json(page([{ id: 'wi-017', type: 'WORK_ORDER_TIMEOUT', status: 'PENDING', objectId: 'wo-017', summary: '3 栋 2 单元 · 电梯井渗水，业主等待到场', assignedToName: '林岚', createdAt: iso(-3600000), dueAt: iso(600000) }], 1))
    if (p === '/api/v1/work-orders/wo-017') return json(WO)
    if (p === '/api/v1/work-orders/wo-017/timeout-settings') return json({ effectiveAcceptanceTimeoutMinutes: 30, effectiveInspectionTimeoutHours: 24, source: 'DEFAULT', version: '0' })
    if (p === '/api/v1/work-orders/statistics') return json({ dailyCreatedTrend: [], trendStartDate: '2026-11-23', trendEndDate: '2026-11-29', timeZone: 'Asia/Shanghai', slaSnapshot: { overdueCount: 3, incompleteTimeFactCount: 0, asOf: iso() } })
    if (p === '/api/v1/work-orders/repairer-candidates') return json([{ id: 'repairer-chen', name: '陈建国' }])
    if (p === '/api/v1/conversations/conv-017') return json(CONV)
    if (p === '/api/v1/approval-requests') return json({ offset: 0, limit: 10, total: 1, items: [APPROVAL], riskCounts: { L1: 0, L2: 1, L3: 0 } })
    if (p === '/api/v1/buildings') return json([])
    if (p === '/api/v1/admin/accounts') return json({ offset: 0, limit: 20, total: ACCOUNTS.length, items: ACCOUNTS })
    if (p === '/api/v1/owner-contacts') return json(page())
    if (p === '/api/v1/owner-accounts') return json(page())
    if (p === '/api/v1/owner-accounts/statistics') return json({ total: 0, bound: 0, unbound: 0 })
    if (/\/charge-standards$/.test(p)) return json(page())
    if (/\/charge-standards\/[^/]+\/(adjustments|history)$/.test(p)) return json(page())
    if (p === '/api/v1/collection-tasks') return json(page())
    if (p === '/api/v1/billing/arrears') return json({
      offset: 0, limit: 20, total: 0, asOfDate: '2026-11-29',
      stageCounts: { days1To6: 0, days7To14: 0, days15To29: 0, days30Plus: 0 }, items: [],
    })
    if (p === '/api/v1/collection-strategy') return json({ version: '0', source: 'DEFAULT', nodes: {} })
    if (p === '/api/v1/knowledge/articles') return json({ offset: 0, limit: 20, total: 1, items: [KNOWLEDGE_ARTICLE] })
    if (p === '/api/v1/knowledge/articles/art-parking-2026') return json(KNOWLEDGE_ARTICLE)
    if (p === '/api/v1/knowledge/tree') return json({
      total: 1, truncated: false,
      items: [{ id: KNOWLEDGE_ARTICLE.id, slug: KNOWLEDGE_ARTICLE.slug, title: KNOWLEDGE_ARTICLE.title, category: KNOWLEDGE_ARTICLE.category, pageType: KNOWLEDGE_ARTICLE.pageType, status: 'PUBLISHED', workingVersionStatus: 'PUBLISHED', audiences: KNOWLEDGE_ARTICLE.audiences, reviewDueAt: null, updatedAt: iso(-86400000) }],
    })
    if (p === '/api/v1/knowledge/gaps') return json({ offset: 0, limit: 20, total: 0, items: [] })
    if (p === '/api/v1/bills') return json({ offset: 0, limit: 20, total: BILLS.length, items: BILLS })
    if (p === '/api/v1/units') return json({ offset: 0, limit: 100, total: UNITS.length, items: UNITS })
    if (p === '/api/v1/agent-controls') return json({ offset: 0, limit: 20, total: AGENT_CONTROLS.length, items: AGENT_CONTROLS })
    if (p === '/api/v1/agent-controls/runtime-overview') return json({
      availability: 'AVAILABLE', thresholds: { failureWindowMinutes: 60, failureCountThreshold: 3, runningAgeSeconds: 120 },
      alerts: [],
      snapshot: {
        observedAt: iso(), agentTypes: ['CUSTOMER_SERVICE', 'WORK_ORDER', 'COLLECTION'],
        activeRuns: { queued: 0, running: 1, waitingApproval: 1, waitingHuman: 0 },
        dailyRuns: Array.from({ length: 7 }, (_, i) => ({ date: `2026-11-${23 + i}`, count: i === 6 ? 4 : 2 })),
        recentFailures: 0, longRunning: 0,
      },
    })
    if (p === '/api/v1/failed-tasks') return json(page())
    if (p === '/api/v1/staff-assistant/admin/model-setting') return json({
      sessionContext: 'staff-assistant', modelId: 'deepseek-flash', modelConfigRevision: '12',
      deploymentBound: true, currentDiagnosticAvailable: true, allowedModels: [],
    })
    if (p === '/api/v1/staff-assistant/admin/model-runtime') return json({
      availability: 'AVAILABLE', status: 'ok', checkpoint: 'ok', checkedAt: iso(),
      model: {
        configuredModel: 'deepseek-flash', catalogMatch: true, state: 'ACTIVE', supportsTools: true,
        maxOutputTokens: 8192, deploymentFingerprint: 'fp-preview', keyConfigured: true,
        gatewayHost: 'gateway.internal', gatewayEnabled: true, failureCode: null,
      },
    })
    if (p === '/api/v1/owner/notices') return json(page())
    if (p === '/api/v1/owner/bills') return json({ offset: 0, limit: 20, total: OWNER_BILLS.length, items: OWNER_BILLS })
    if (/^\/api\/v1\/owner\/bills\/[^/]+$/.test(p)) return json({ ...OWNER_BILLS[0], basis: '建筑面积 118.00 ㎡ · 2.78 元/㎡·月', paymentMethod: 'WECHAT', voucherReference: 'PAY-20261118-0031', adjustmentNotes: [] })
    if (p === '/api/v1/owner/conversations') return json({ offset: 0, limit: 20, total: OWNER_CONVERSATIONS.length, items: OWNER_CONVERSATIONS })
    if (p === '/api/v1/owner/conversations/conv-owner-1') return json(OWNER_CONVERSATIONS[0])
    if (p === '/api/v1/owner/work-orders') return json(page([{ id: 'wo-017', no: 'WO-2026-1128-017', unitId: 'unit-3-202', unitName: '3 栋 2 单元 202', category: '公共设施 · 电梯井渗水', description: '电梯井道顶部持续渗水。', status: 'IN_PROGRESS', createdAt: iso(-3600000), version: '7' }], 1))
    if (p === '/api/v1/owner/work-orders/wo-017') return json({ ...WO, repairerNote: '已到场，设置警示。', completionSummary: null })
    if (p === '/api/v1/owner/dashboard-summary') return json({ outstandingBillCount: 2, activeWorkOrderCount: 1, unreadMessageCount: 1 })
    if (p === '/api/v1/repair/work-orders') return json(page([{ id: 'wo-017', no: 'WO-2026-1128-017', unitId: 'unit-3-202', unitName: '3 栋 2 单元 202', category: '公共设施 · 电梯井渗水', description: '电梯井道顶部持续渗水。', status: 'PENDING_ACCEPTANCE', riskLevel: 'EMERGENCY', createdAt: iso(-3600000), version: '7' }], 1))
    if (p === '/api/v1/repair/work-orders/wo-017') return json({ ...WO, status: 'PENDING_ACCEPTANCE', contactPhone: '13900001111' })
    if (method !== 'GET') return route.fulfill({ status: 204, body: '' })
    if (/\/(knowledge|audit|approvals|bills|collection|accounts|community|owners|notifications|imports|units|conversations|work-orders)/.test(p)) return json(page())
    return json({})
  })
}

async function ownerFixture(pageObj: any) {
  await pageObj.route('**/api/v1/**', async (route: any) => {
    const request = route.request()
    const p = new URL(request.url()).pathname
    const method = request.method()
    const json = (body: unknown, status = 200) => route.fulfill({ status, contentType: 'application/json', body: JSON.stringify(body) })
    if (p === '/api/v1/auth/owner/me') return json(OWNER_ME)
    if (p === '/api/v1/auth/internal/me') return json({}, 401)
    if (p === '/api/v1/owner/dashboard-summary') return json({ outstandingBillCount: 2, activeWorkOrderCount: 1, unreadMessageCount: 1 })
    if (p === '/api/v1/owner/work-orders') return json(page([{ id: 'wo-017', no: 'WO-2026-1128-017', unitId: 'unit-3-202', unitName: '3 栋 2 单元 202', category: '公共设施 · 电梯井渗水', description: '电梯井道顶部持续渗水。', status: 'IN_PROGRESS', createdAt: iso(-3600000), version: '7' }], 1))
    if (p === '/api/v1/owner/work-orders/wo-017') return json({ ...WO, repairerNote: '已到场，设置警示。', completionSummary: null })
    if (p === '/api/v1/owner/bills') return json({ offset: 0, limit: 20, total: OWNER_BILLS.length, items: OWNER_BILLS })
    if (/^\/api\/v1\/owner\/bills\/[^/]+$/.test(p)) return json({ ...OWNER_BILLS[0], basis: '建筑面积 118.00 ㎡ · 2.78 元/㎡·月', paymentMethod: 'WECHAT', voucherReference: 'PAY-20261118-0031', adjustmentNotes: [] })
    if (p === '/api/v1/owner/conversations') return json({ offset: 0, limit: 20, total: OWNER_CONVERSATIONS.length, items: OWNER_CONVERSATIONS })
    if (p === '/api/v1/owner/conversations/conv-owner-1') return json(OWNER_CONVERSATIONS[0])
    if (p === '/api/v1/owner/notices') return json(page())
    if (method !== 'GET') return route.fulfill({ status: 204, body: '' })
    return json(page())
  })
}

async function repairFixture(pageObj: any) {
  await pageObj.route('**/api/v1/**', async (route: any) => {
    const request = route.request()
    const p = new URL(request.url()).pathname
    const method = request.method()
    const json = (body: unknown, status = 200) => route.fulfill({ status, contentType: 'application/json', body: JSON.stringify(body) })
    if (p === '/api/v1/auth/internal/me') return json(REPAIR_ME)
    if (p === '/api/v1/auth/owner/me') return json({}, 401)
    if (p === '/api/v1/repair/work-orders') return json(page([{ id: 'wo-017', no: 'WO-2026-1128-017', unitId: 'unit-3-202', unitName: '3 栋 2 单元 202', category: '公共设施 · 电梯井渗水', description: '电梯井道顶部持续渗水。', status: 'PENDING_ACCEPTANCE', riskLevel: 'EMERGENCY', createdAt: iso(-3600000), version: '7' }], 1))
    if (p === '/api/v1/repair/work-orders/wo-017') return json({ ...WO, status: 'PENDING_ACCEPTANCE', contactPhone: '13900001111' })
    if (method !== 'GET') return route.fulfill({ status: 204, body: '' })
    return json({})
  })
}

async function shot(page: any, name: string, viewport?: { width: number; height: number }) {
  if (viewport) await page.setViewportSize(viewport)
  await page.waitForTimeout(700)
  await page.screenshot({ path: path.join(OUT, `${name}.png`), animations: 'disabled', fullPage: false })
}

const adminRoutes = [
  ['admin', '/admin'], ['accounts', '/admin/accounts'], ['community', '/admin/community'],
  ['owner-contacts', '/admin/owner-contacts'], ['owner-accounts', '/admin/owner-accounts'],
  ['owner-notifications', '/admin/owner-notifications'], ['imports', '/admin/imports'],
  ['knowledge-compare', '/admin/knowledge/compare'], ['knowledge', '/admin/knowledge'],
  ['conversations', '/admin/conversations'], ['conversation-detail', '/admin/conversations/conv-017'],
  ['assistant-chat', '/admin/assistant/chat'], ['dispatch-advice', '/admin/staff-assistant/dispatch-advice'],
  ['dispatch-verification', '/admin/staff-assistant/dispatch-advice/verification'],
  ['model-settings', '/admin/staff-assistant/model-settings'], ['agent-controls', '/admin/agent-controls'],
  ['audit-events', '/admin/audit-events'], ['audit-exceptions', '/admin/audit-exceptions'],
  ['approvals', '/admin/approvals'], ['work-orders', '/admin/work-orders'],
  ['work-order-detail', '/admin/work-orders/wo-017'], ['billing-standards', '/admin/billing/standards'],
  ['billing-generate', '/admin/billing/generate'], ['billing-bills', '/admin/billing/bills'],
  ['collection', '/admin/collection'],
] as const

const ownerRoutes = [
  ['owner-home', '/owner'],
  ['owner-conversations', '/owner/conversations'],
  ['owner-bills', '/owner/bills'],
  ['owner-work-orders', '/owner/work-orders'],
] as const

const repairRoutes = [
  ['repair-home', '/repair'],
  ['repair-work-orders', '/repair/work-orders'],
] as const

test('Web 全量 34 路由视觉烟测', async ({ browser }) => {
  const coverage: Array<{ path: string; status: string; error?: string }> = []
  const errors: string[] = []

  const adminContext = await browser.newContext({ viewport: { width: 1440, height: 900 } })
  const adminPage = await adminContext.newPage()
  await adminFixture(adminPage)
  adminPage.on('pageerror', (error) => errors.push(`pageerror ${adminPage.url()}: ${error.message}`))
  for (const [name, route] of adminRoutes) {
    await adminPage.goto(route, { waitUntil: 'domcontentloaded' })
    await expect(adminPage.locator('.admin-layout')).toBeVisible()
    await shot(adminPage, `web-${name}-1440`)
    coverage.push({ path: route, status: 'captured-1440' })
  }

  await adminPage.goto('/admin/accounts', { waitUntil: 'domcontentloaded' })
  await expect(adminPage.locator('.el-table__body tr').first()).toBeVisible()
  await adminPage.goto('/admin/knowledge', { waitUntil: 'domcontentloaded' })
  await expect(adminPage.getByText('2026 停车收费说明').first()).toBeVisible()
  await adminPage.goto('/admin/billing/bills', { waitUntil: 'domcontentloaded' })
  await expect(adminPage.locator('.el-table__body tr').first()).toBeVisible()
  await adminPage.goto('/admin/approvals', { waitUntil: 'domcontentloaded' })
  await expect(adminPage.locator('.el-table__body tr').first()).toBeVisible()
  await adminPage.goto('/admin/agent-controls', { waitUntil: 'domcontentloaded' })
  await expect(adminPage.locator('.el-table__body tr').first()).toBeVisible()

  // 390 管理端：至少覆盖表格、知识库、账单生成与审批，并逐页检查无全页横向溢出。
  await adminPage.setViewportSize({ width: 390, height: 844 })
  const adminMobile = ['accounts', 'knowledge', 'billing-generate', 'approvals', 'billing-bills']
  for (const name of adminMobile) {
    const route = adminRoutes.find(([routeName]) => routeName === name)?.[1]
    if (!route) continue
    await adminPage.goto(route, { waitUntil: 'domcontentloaded' })
    const size = await adminPage.evaluate(() => ({
      viewport: window.innerWidth,
      scrollWidth: document.documentElement.scrollWidth,
    }))
    if (size.scrollWidth > size.viewport + 1) {
      errors.push(`horizontal-overflow ${route}: ${size.scrollWidth} > ${size.viewport}`)
    }
    await shot(adminPage, `web-${name}-390`)
    coverage.push({ path: route, status: 'captured-390' })
  }
  await adminPage.setViewportSize({ width: 1440, height: 900 })
  await adminPage.goto('/forbidden', { waitUntil: 'domcontentloaded' })
  await shot(adminPage, 'web-forbidden-1440')
  coverage.push({ path: '/forbidden', status: 'captured-1440' })
  await adminContext.close()

  const ownerContext = await browser.newContext({ viewport: { width: 390, height: 844 } })
  const ownerPage = await ownerContext.newPage()
  await ownerFixture(ownerPage)
  ownerPage.on('pageerror', (error) => errors.push(`pageerror ${ownerPage.url()}: ${error.message}`))
  for (const [name, route] of ownerRoutes) {
    await ownerPage.goto(route, { waitUntil: 'domcontentloaded' })
    await expect(ownerPage.locator('.owner-layout')).toBeVisible()
    const size = await ownerPage.evaluate(() => ({ viewport: window.innerWidth, scrollWidth: document.documentElement.scrollWidth }))
    if (size.scrollWidth > size.viewport + 1) errors.push(`horizontal-overflow ${route}: ${size.scrollWidth} > ${size.viewport}`)
    await shot(ownerPage, `web-${name}-390`)
    coverage.push({ path: route, status: 'captured-390' })
  }
  await ownerContext.close()

  const repairContext = await browser.newContext({ viewport: { width: 390, height: 844 } })
  const repairPage = await repairContext.newPage()
  await repairFixture(repairPage)
  repairPage.on('pageerror', (error) => errors.push(`pageerror ${repairPage.url()}: ${error.message}`))
  for (const [name, route] of repairRoutes) {
    await repairPage.goto(route, { waitUntil: 'domcontentloaded' })
    await expect(repairPage.locator('.repair-layout')).toBeVisible()
    const size = await repairPage.evaluate(() => ({ viewport: window.innerWidth, scrollWidth: document.documentElement.scrollWidth }))
    if (size.scrollWidth > size.viewport + 1) errors.push(`horizontal-overflow ${route}: ${size.scrollWidth} > ${size.viewport}`)
    await shot(repairPage, `web-${name}-390`)
    coverage.push({ path: route, status: 'captured-390' })
  }
  await repairContext.close()

  const loginContext = await browser.newContext({ viewport: { width: 1440, height: 900 } })
  const loginPage = await loginContext.newPage()
  await loginPage.route('**/api/v1/**', (route) => route.fulfill({ status: 401, contentType: 'application/json', body: '{}' }))
  for (const [name, route] of [['login', '/login'], ['owner-login', '/owner/login']] as const) {
    await loginPage.goto(route, { waitUntil: 'domcontentloaded' })
    await shot(loginPage, `web-${name}-1440`)
    coverage.push({ path: route, status: 'captured-1440' })
  }
  await loginPage.setViewportSize({ width: 390, height: 844 })
  for (const [name, route] of [['login', '/login'], ['owner-login', '/owner/login']] as const) {
    await loginPage.goto(route, { waitUntil: 'domcontentloaded' })
    const size = await loginPage.evaluate(() => ({ viewport: window.innerWidth, scrollWidth: document.documentElement.scrollWidth }))
    if (size.scrollWidth > size.viewport + 1) errors.push(`horizontal-overflow ${route}: ${size.scrollWidth} > ${size.viewport}`)
    await shot(loginPage, `web-${name}-390`)
    coverage.push({ path: route, status: 'captured-390' })
  }
  await loginContext.close()

  writeFileSync(path.join(OUT, 'coverage.json'), JSON.stringify({ coverage, errors }, null, 2))
  await expect(errors).toEqual([])
})
