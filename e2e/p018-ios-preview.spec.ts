import { test, expect } from '@playwright/test'
import { mkdirSync } from 'node:fs'
import path from 'node:path'

/**
 * P018 iOS preview — 浏览器测试层合成夹具。
 *
 * 本文件只存在于 Playwright 测试层，用来在本地 Java/PostgreSQL/Runtime 未启动时
 * 观察真实 Vue 页面。没有 API、权限、路由或业务流程的生产源码改动。
 *
 * 三页共享同一张合成工单 WO-2026-1128-017（3 栋 2 单元电梯井渗水）。
 * 运行：P018_EVIDENCE_DIR=../evidence/before npx playwright test e2e/p018-ios-preview.spec.ts
 */

const EVIDENCE_DIR = process.env.P018_EVIDENCE_DIR
  ? path.resolve(process.cwd(), process.env.P018_EVIDENCE_DIR)
  : path.resolve(process.cwd(), '..', 'evidence', 'after')
const SHOT_LABEL = process.env.P018_SHOT_LABEL || 'after'

test.use({ video: { mode: 'on', size: { width: 390, height: 844 } } })

const WO = {
  id: 'wo-017',
  no: 'WO-2026-1128-017',
  unitId: 'unit-3-202',
  unitName: '3 栋 2 单元 202',
  ownerName: '周敏',
  category: '公共设施 · 电梯井渗水',
  description: '昨晚 22:40 起，3 栋 2 单元电梯井道顶部持续渗水，电梯门口积水，已放置警示牌。业主希望今天上午到场排查。',
  status: 'IN_PROGRESS',
  riskLevel: 'EMERGENCY',
  recommendedRepairerId: 'repairer-chen',
  recommendedRepairerName: '陈建国',
  recommendationReason: '机电维修 · 电梯井道经验 8 年，当前在小区内且 15 分钟可到场。',
  classificationConfidence: 0.94,
  l3Reason: null,
  classifiedAt: '2026-11-28T22:43:00+08:00',
  assignedRepairerId: 'repairer-chen',
  assignedRepairerName: '陈建国',
  expectedCompletionAt: '2026-11-29T12:00:00+08:00',
  cancelRequested: false,
  cancelRequestReason: null,
  rejectReason: null,
  ownerFeedback: null,
  reopenRequested: false,
  closedWithoutOwnerConfirmation: false,
  attachments: [
    { fileId: 'file-017-1', fileName: '电梯井积水-01.jpg', mimeType: 'image/jpeg', sizeBytes: 1843200 },
    { fileId: 'file-017-2', fileName: '井道顶部渗水点.png', mimeType: 'image/png', sizeBytes: 987136 },
    { fileId: 'file-017-3', fileName: '现场警示与积水范围.webp', mimeType: 'image/webp', sizeBytes: 1423360 },
  ],
  assignmentHistory: [
    { id: 'assign-1', repairerId: 'repairer-chen', repairerName: '陈建国', status: 'ASSIGNED', assignedAt: '2026-11-28T22:48:00+08:00', acceptedAt: null, rejectReason: null },
    { id: 'assign-1', repairerId: 'repairer-chen', repairerName: '陈建国', status: 'ACCEPTED', assignedAt: '2026-11-28T22:48:00+08:00', acceptedAt: '2026-11-28T22:55:00+08:00', rejectReason: null },
  ],
  timeline: [
    { id: 'evt-1', at: '2026-11-28T22:40:00+08:00', actorType: 'OWNER', actorName: '周敏', action: '提交报修', toState: 'PENDING_ASSIGNMENT', comment: '电梯井顶部持续渗水，门口已积水。' },
    { id: 'evt-2', at: '2026-11-28T22:41:00+08:00', actorType: 'AGENT', actorName: '维修 Agent', action: '完成分类', toState: 'PENDING_ASSIGNMENT', comment: '公共设施 / 电梯井渗水 · 紧急；置信度 94%。' },
    { id: 'evt-3', at: '2026-11-28T22:42:00+08:00', actorType: 'AGENT', actorName: '维修 Agent', action: '推荐维修人员', comment: '推荐陈建国：机电维修，电梯井道经验 8 年。' },
    { id: 'evt-4', at: '2026-11-28T22:48:00+08:00', actorType: 'STAFF', actorName: '林岚', action: '人工派单', fromState: 'PENDING_ASSIGNMENT', toState: 'PENDING_ACCEPTANCE', comment: '紧急工单，按推荐人员派单。' },
    { id: 'evt-5', at: '2026-11-28T22:55:00+08:00', actorType: 'STAFF', actorName: '陈建国', action: '维修人员接单', fromState: 'PENDING_ACCEPTANCE', toState: 'IN_PROGRESS', comment: '已出发，预计 15 分钟到场。' },
    { id: 'evt-6', at: '2026-11-29T00:18:00+08:00', actorType: 'STAFF', actorName: '陈建国', action: '补充现场照片', comment: '已关闭电梯并设置警示，等待防水材料。' },
    { id: 'evt-7', at: '2026-11-29T01:06:00+08:00', actorType: 'SYSTEM', actorName: 'SLA 计时', action: '超时预警', comment: '距承诺完成时间剩余 10 小时 54 分。' },
  ],
  createdAt: '2026-11-28T22:40:00+08:00',
  version: '7',
  source: {
    conversationId: 'conv-017',
    sourceMessageId: 'msg-017-1',
  },
}

const ADMIN_ME = {
  accountId: 'acct-linlan',
  username: 'linlan',
  displayName: '林岚',
  roles: ['ROLE-001', 'ROLE-002'],
  tenantId: 'tenant-yunqi',
  communityId: 'community-yunqi',
  communityName: '云栖里',
}

const OWNER_ME = {
  ownerAccountId: 'owner-zhou',
  name: '周敏',
  phone: '13900001111',
  units: [{ unitId: 'unit-3-202', unitName: '3 栋 2 单元 202', isPrimaryPayer: true }],
}

const DASHBOARD = {
  pendingWorkItems: 12,
  overdueWorkOrders: 3,
  pendingApprovals: 2,
  activeDisputes: 1,
  pausedAgents: [],
  arrearsSummary: { count: 18, amount: '86420.00' },
  unavailableMetrics: [],
}

const OPERATIONS = {
  asOf: '2026-11-29T02:40:00+08:00',
  health: 'ATTENTION',
  facts: [
    { metric: 'PENDING_WORK_ITEMS', count: 12 },
    { metric: 'OVERDUE_WORK_ORDERS', count: 3 },
    { metric: 'PENDING_APPROVALS', count: 2 },
    { metric: 'ACTIVE_DISPUTES', count: 1 },
    { metric: 'PAUSED_AGENTS', count: 0 },
    { metric: 'ARREARS_BILLS', count: 18 },
  ],
  activity: {
    status: 'AVAILABLE',
    items: [
      { type: 'CONVERSATION_WORK_ORDER_CREATED', occurredAt: '2026-11-29T01:06:00+08:00' },
      { type: 'BATCH_WORK_ORDER_ASSIGNED', occurredAt: '2026-11-28T23:52:00+08:00' },
      { type: 'COLLECTION_TASK_CREATED', occurredAt: '2026-11-28T22:48:00+08:00' },
      { type: 'AGENT_CONTROL_RESUMED', occurredAt: '2026-11-28T21:30:00+08:00' },
    ],
  },
}

const WORK_ITEMS = {
  offset: 0,
  limit: 20,
  total: 12,
  items: [
    { id: 'wi-017', type: 'WORK_ORDER_TIMEOUT', status: 'PENDING', objectId: 'wo-017', summary: '3 栋 2 单元 · 电梯井渗水，业主等待到场', assignedToId: 'acct-linlan', assignedToName: '林岚', createdAt: '2026-11-28T22:40:00+08:00', dueAt: '2026-11-29T03:10:00+08:00' },
    { id: 'wi-018', type: 'WORK_ORDER_INSPECTION', status: 'PENDING', objectId: 'wo-018', summary: '5 栋 1 单元 · 入户门锁更换待验收', assignedToId: 'acct-linlan', assignedToName: '林岚', createdAt: '2026-11-28T18:20:00+08:00', dueAt: '2026-11-29T05:30:00+08:00' },
    { id: 'wi-019', type: 'CONVERSATION', status: 'PENDING', objectId: 'conv-019', summary: '业主群：地下车库 B 区积水反馈', assignedToId: 'acct-linlan', assignedToName: '林岚', createdAt: '2026-11-28T20:05:00+08:00', dueAt: null },
    { id: 'wi-020', type: 'COLLECTION', status: 'IN_PROGRESS', objectId: 'col-020', summary: '2026 年 11 月物业费催缴 · 12 户', assignedToId: null, assignedToName: null, createdAt: '2026-11-28T09:00:00+08:00', dueAt: '2026-11-29T15:00:00+08:00' },
    { id: 'wi-021', type: 'FAILED_TASK', status: 'PENDING', objectId: 'task-021', summary: '知识库编译任务失败待重试', assignedToId: null, assignedToName: null, createdAt: '2026-11-28T16:32:00+08:00', dueAt: null },
  ],
}

const OWNER_LIST = {
  offset: 0,
  limit: 20,
  total: 3,
  items: [
    { id: 'wo-017', no: 'WO-2026-1128-017', unitId: 'unit-3-202', unitName: '3 栋 2 单元 202', category: '公共设施 · 电梯井渗水', description: '电梯井道顶部持续渗水，电梯门口积水，已放置警示牌。', status: 'IN_PROGRESS', cancelRequested: false, canCancel: false, createdAt: '2026-11-28T22:40:00+08:00', version: '7' },
    { id: 'wo-021', no: 'WO-2026-1127-021', unitId: 'unit-3-202', unitName: '3 栋 2 单元 202', category: '公共区域 · 楼道照明', description: '12 层楼道东侧灯不亮，晚间通行不便。', status: 'PENDING_ASSIGNMENT', cancelRequested: false, canCancel: true, createdAt: '2026-11-27T19:12:00+08:00', version: '2' },
    { id: 'wo-006', no: 'WO-2026-1112-006', unitId: 'unit-3-202', unitName: '3 栋 2 单元 202', category: '室内维修 · 厨房下水', description: '厨房水槽下水缓慢，已疏通。', status: 'CLOSED', cancelRequested: false, canCancel: false, createdAt: '2026-11-12T10:20:00+08:00', completedAt: '2026-11-13T16:05:00+08:00', version: '9' },
  ],
}

const EMPTY_DASHBOARD = {
  ...DASHBOARD,
  pendingWorkItems: 0,
  overdueWorkOrders: 0,
  pendingApprovals: 0,
  activeDisputes: 0,
  arrearsSummary: { count: 0, amount: '0.00' },
}

const OWNER_DETAIL = {
  id: 'wo-017',
  no: 'WO-2026-1128-017',
  unitId: 'unit-3-202',
  unitName: '3 栋 2 单元 202',
  category: '公共设施 · 电梯井渗水',
  description: '电梯井道顶部持续渗水，电梯门口积水，已放置警示牌。',
  status: 'IN_PROGRESS',
  repairerNote: '陈建国已到场，关闭电梯并设置警示，等待防水材料。',
  completionSummary: null,
  cancelRequested: false,
  reopenRequested: false,
  closedWithoutOwnerConfirmation: false,
  attachments: WO.attachments,
  timeline: WO.timeline.filter((event) => ['提交报修', '维修人员接单', '补充现场照片', '超时预警'].includes(event.action)),
  createdAt: WO.createdAt,
  version: '7',
}

function json(route: any, body: unknown, status = 200) {
  return route.fulfill({ status, contentType: 'application/json', body: JSON.stringify(body) })
}

async function installFixture(page: any) {
  await page.route('**/api/v1/**', async (route: any) => {
    const request = route.request()
    const url = new URL(request.url())
    const pathname = url.pathname
    const method = request.method()

    if (pathname === '/api/v1/auth/internal/me') return json(route, ADMIN_ME)
    if (pathname === '/api/v1/auth/owner/me') return json(route, OWNER_ME)
    if (pathname === '/api/v1/dashboard/summary') return json(route, DASHBOARD)
    if (pathname === '/api/v1/dashboard/operations') return json(route, OPERATIONS)
    if (pathname === '/api/v1/my-work-items') return json(route, WORK_ITEMS)
    if (pathname === '/api/v1/work-orders/wo-017' && method === 'GET') return json(route, WO)
    if (pathname === '/api/v1/work-orders/wo-017/timeout-settings' && method === 'GET') {
      return json(route, { effectiveAcceptanceTimeoutMinutes: 30, effectiveInspectionTimeoutHours: 24, source: 'DEFAULT', version: '0' })
    }
    if (pathname === '/api/v1/work-orders/wo-017/attachments' && method === 'POST') {
      return json(route, [{ fileId: 'file-017-4', fileName: '现场补充.jpg', mimeType: 'image/jpeg', sizeBytes: 884736 }], 201)
    }
    if (pathname === '/api/v1/owner/work-orders' && method === 'GET') return json(route, OWNER_LIST)
    if (pathname === '/api/v1/owner/work-orders' && method === 'POST') {
      return json(route, { ...OWNER_LIST.items[0], id: 'wo-022', no: 'WO-2026-1129-022', status: 'PENDING_ASSIGNMENT', createdAt: '2026-11-29T02:50:00+08:00' }, 201)
    }
    if (pathname === '/api/v1/owner/work-orders/wo-017' && method === 'GET') return json(route, OWNER_DETAIL)
    if (pathname === '/api/v1/owner/work-orders/wo-022/attachments' && method === 'POST') {
      return json(route, [
        { fileId: 'file-022-1', fileName: '电梯井积水-01.png', mimeType: 'image/png', sizeBytes: 1048576 },
        { fileId: 'file-022-2', fileName: '井道顶部渗水点.png', mimeType: 'image/png', sizeBytes: 1048576 },
      ], 201)
    }
    if (pathname === '/api/v1/owner/work-orders/wo-022/attachments/complete' && method === 'POST') {
      return route.fulfill({ status: 204, body: '' })
    }
    if (pathname === '/api/v1/auth/internal/logout') return route.fulfill({ status: 204, body: '' })
    if (pathname === '/api/v1/auth/owner/logout') return route.fulfill({ status: 204, body: '' })

    return json(route, { status: 404, code: 'FIXTURE_MISS', title: 'Fixture route not found', detail: pathname }, 404)
  })
}

async function shot(page: any, name: string) {
  mkdirSync(EVIDENCE_DIR, { recursive: true })
  await page.screenshot({ path: path.join(EVIDENCE_DIR, `${SHOT_LABEL}-${name}.png`), animations: 'disabled' })
}

/** 在浏览器测试层画一张现场照片占位图，避免把真实业主照片或私有资产带入仓库。 */
async function makePhoto(page: any, variant: number) {
  const dataUrl = await page.evaluate((seed: number) => {
    const canvas = document.createElement('canvas')
    canvas.width = 480
    canvas.height = 360
    const ctx = canvas.getContext('2d')
    if (!ctx) return ''
    const palettes = [
      ['#d9d2c0', '#a7b3ad', '#6f8580', '#314a48'],
      ['#e2d6bd', '#b7a17a', '#7e8b83', '#394d4b'],
    ]
    const palette = palettes[(seed - 1) % palettes.length] ?? palettes[0]!
    const gradient = ctx.createLinearGradient(0, 0, 480, 360)
    gradient.addColorStop(0, palette[0]!)
    gradient.addColorStop(0.55, palette[1]!)
    gradient.addColorStop(1, palette[3]!)
    ctx.fillStyle = gradient
    ctx.fillRect(0, 0, 480, 360)

    ctx.strokeStyle = 'rgba(255,255,255,0.22)'
    ctx.lineWidth = 2
    for (let y = 110; y < 360; y += 62) {
      ctx.beginPath()
      ctx.moveTo(0, y)
      ctx.lineTo(480, y)
      ctx.stroke()
    }
    for (let x = 56; x < 480; x += 92) {
      ctx.beginPath()
      ctx.moveTo(x, 110)
      ctx.lineTo(x - 24, 360)
      ctx.stroke()
    }

    ctx.fillStyle = 'rgba(48, 68, 66, 0.46)'
    ctx.beginPath()
    ctx.ellipse(250, 305, 154, 42, -0.06, 0, Math.PI * 2)
    ctx.fill()
    ctx.strokeStyle = 'rgba(34, 74, 83, 0.7)'
    ctx.lineWidth = 3
    ctx.beginPath()
    ctx.ellipse(250, 305, 126, 28, -0.04, 0, Math.PI * 2)
    ctx.stroke()

    ctx.fillStyle = 'rgba(181, 83, 50, 0.92)'
    ctx.beginPath()
    ctx.arc(255, 118, 11, 0, Math.PI * 2)
    ctx.fill()
    ctx.strokeStyle = 'rgba(255,255,255,0.9)'
    ctx.lineWidth = 2
    ctx.beginPath()
    ctx.arc(255, 118, 24, 0, Math.PI * 2)
    ctx.stroke()

    ctx.fillStyle = 'rgba(255,255,255,0.12)'
    ctx.beginPath()
    ctx.moveTo(0, 0)
    ctx.lineTo(250, 0)
    ctx.lineTo(90, 220)
    ctx.lineTo(0, 220)
    ctx.closePath()
    ctx.fill()

    return canvas.toDataURL('image/png')
  }, variant)
  return Buffer.from(String(dataUrl).split(',')[1] ?? '', 'base64')
}

async function gotoAdmin(page: any) {
  await page.goto('/admin', { waitUntil: 'domcontentloaded' })
  await expect(page).toHaveTitle('万象智枢')
  await expect(page.locator('.admin-layout')).toBeVisible()
  await page.waitForTimeout(500)
}

test.describe('P018 三页 iOS preview 证据', () => {
  test('1440 与 390 基线/改后截图', async ({ page }) => {
    await page.setViewportSize({ width: 1440, height: 900 })
    await installFixture(page)

    await gotoAdmin(page)
    await expect(page.locator('.admin-brand')).toHaveText('万象智枢')
    await expect(page.getByText('庭序', { exact: true })).toHaveCount(0)
    await expect(page.getByText('物业 Agent', { exact: true })).toHaveCount(0)
    await shot(page, 'admin-1440')

    await page.setViewportSize({ width: 390, height: 844 })
    await page.goto('/admin', { waitUntil: 'domcontentloaded' })
    await expect(page.locator('.admin-layout')).toBeVisible()
    await expect(page.getByText('万象智枢 · 管理端')).toBeVisible()
    await page.waitForTimeout(400)
    await shot(page, 'admin-390')

    await page.setViewportSize({ width: 1440, height: 900 })
    await page.goto('/admin/work-orders/wo-017', { waitUntil: 'domcontentloaded' })
    await expect(page.locator('.admin-layout')).toBeVisible()
    await expect(page.locator('.workorder-detail-page')).toBeVisible()
    await page.waitForTimeout(500)
    await shot(page, 'detail-1440')

    await page.setViewportSize({ width: 390, height: 844 })
    await page.goto('/admin/work-orders/wo-017', { waitUntil: 'domcontentloaded' })
    await expect(page.locator('.workorder-detail-page')).toBeVisible()
    await page.waitForTimeout(400)
    await shot(page, 'detail-390')

    await page.setViewportSize({ width: 1440, height: 900 })
    await page.goto('/owner/work-orders', { waitUntil: 'domcontentloaded' })
    await expect(page.locator('.owner-layout')).toBeVisible()
    await expect(page.locator('.owner-brand strong')).toHaveText('万象智枢')
    await expect(page.getByText('庭序', { exact: true })).toHaveCount(0)
    await expect(page.getByText('物业 Agent', { exact: true })).toHaveCount(0)
    await page.waitForTimeout(500)
    await shot(page, 'owner-1440')

    await page.setViewportSize({ width: 390, height: 844 })
    await page.goto('/owner/work-orders', { waitUntil: 'domcontentloaded' })
    await expect(page.locator('.owner-layout')).toBeVisible()
    await page.waitForTimeout(400)
    await shot(page, 'owner-390')

    await page.getByRole('button', { name: '新建报修' }).click()
    await expect(page.getByRole('dialog')).toBeVisible()
    const dialogSurface = await page.locator('.p018-dialog').evaluate((element) => getComputedStyle(element).backgroundColor)
    expect(dialogSurface).not.toBe('rgba(0, 0, 0, 0)')
    const layers = await page.evaluate(() => ({
      overlay: Number(getComputedStyle(document.querySelector('.p018-overlay') as HTMLElement).zIndex || 0),
      tabbar: Number(getComputedStyle(document.querySelector('.owner-tabbar') as HTMLElement).zIndex || 0),
    }))
    expect(layers.overlay).toBeGreaterThan(layers.tabbar)
    await page.waitForTimeout(200)
    await shot(page, 'owner-dialog-390')

    const photoOne = await makePhoto(page, 1)
    const photoTwo = await makePhoto(page, 2)
    await page.locator('input[type="file"]').setInputFiles([
      { name: '电梯井积水-01.png', mimeType: 'image/png', buffer: photoOne },
      { name: '井道顶部渗水点.png', mimeType: 'image/png', buffer: photoTwo },
    ])
    await page.locator('.el-dialog__body').evaluate((element) => {
      const body = element as HTMLElement
      body.scrollTop = body.scrollHeight
    })
    await page.waitForTimeout(200)
    await shot(page, 'owner-dialog-files-390')
  })

  test('工单详情的附件、时间线与关键交互', async ({ page }) => {
    await page.setViewportSize({ width: 1440, height: 900 })
    await installFixture(page)
    await page.goto('/admin/work-orders/wo-017', { waitUntil: 'domcontentloaded' })
    await expect(page.locator('.workorder-detail-page')).toBeVisible()
    await page.waitForTimeout(400)

    await page.locator('.attachment-block').scrollIntoViewIfNeeded()
    await page.waitForTimeout(200)
    await shot(page, 'detail-attachments-1440')

    await page.getByRole('tab', { name: /附件/ }).click()
    await page.waitForTimeout(200)
    await shot(page, 'detail-tab-attachments-1440')

    await page.getByRole('tab', { name: /时间线/ }).click()
    await page.waitForTimeout(200)
    await shot(page, 'detail-tab-timeline-1440')

    await page.getByRole('tab', { name: /现场/ }).focus()
    await page.keyboard.press('ArrowRight')
    await expect(page.getByRole('tab', { name: /Agent 决策/ })).toHaveAttribute('aria-selected', 'true')
  })

  test('业主上传反馈与提交回执', async ({ page }) => {
    await page.setViewportSize({ width: 390, height: 844 })
    await installFixture(page)
    await page.goto('/owner/work-orders', { waitUntil: 'domcontentloaded' })
    await expect(page.locator('.owner-layout')).toBeVisible()

    await page.getByRole('button', { name: '新建报修' }).click()
    const photoOne = await makePhoto(page, 1)
    const photoTwo = await makePhoto(page, 2)
    const chooserPromise = page.waitForEvent('filechooser')
    await page.locator('.upload-zone').click()
    const chooser = await chooserPromise
    await chooser.setFiles([
      { name: '电梯井积水-01.png', mimeType: 'image/png', buffer: photoOne },
      { name: '井道顶部渗水点.png', mimeType: 'image/png', buffer: photoTwo },
    ])
    await page.locator('textarea').fill('电梯井顶部还在渗水，门口积水已经铺了防滑垫，希望今天上午有人到场。')
    await page.locator('.el-dialog__body').evaluate((element) => {
      const body = element as HTMLElement
      body.scrollTop = body.scrollHeight
    })
    await page.waitForTimeout(150)
    await shot(page, 'owner-dialog-upload-ready-390')

    await page.getByRole('button', { name: /提交并上传 2 张/ }).click()
    await expect(page.getByText(/2 张现场照片已随工单上传/)).toBeVisible()
    await page.evaluate(() => window.scrollTo(0, 0))
    await page.waitForTimeout(250)
    await shot(page, 'owner-submitted-390')
  })

  test('管理端加载、空队列与错误状态', async ({ page }) => {
    await page.setViewportSize({ width: 1440, height: 900 })
    await installFixture(page)
    await page.route('**/api/v1/dashboard/summary', (route: any) => json(route, EMPTY_DASHBOARD))
    let releaseList: (() => void) | undefined
    const workItemsPattern = /\/api\/v1\/my-work-items(?:\?.*)?$/
    await page.route(workItemsPattern, async (route: any) => {
      await new Promise<void>((resolve) => { releaseList = resolve })
      await json(route, { offset: 0, limit: 20, total: 0, items: [] })
    })
    await gotoAdmin(page)
    await page.waitForTimeout(350)
    await shot(page, 'admin-loading-1440')
    releaseList?.()
    await page.waitForTimeout(300)
    await shot(page, 'admin-empty-1440')

    await page.unroute(workItemsPattern)
    await page.route(workItemsPattern, (route: any) => json(route, {
      type: 'about:blank',
      title: 'Internal server error',
      status: 500,
      detail: '待办查询暂时不可用',
      code: 'INTERNAL_ERROR',
    }, 500))
    await page.reload({ waitUntil: 'domcontentloaded' })
    await expect(page.locator('.admin-home')).toBeVisible()
    await page.waitForTimeout(350)
    await shot(page, 'admin-error-1440')
  })

  test('工单详情加载与错误状态', async ({ page }) => {
    await page.setViewportSize({ width: 1440, height: 900 })
    await installFixture(page)
    let releaseDetail: (() => void) | undefined
    await page.route('**/api/v1/work-orders/wo-017', async (route: any) => {
      await new Promise<void>((resolve) => { releaseDetail = resolve })
      await json(route, WO)
    })
    await page.goto('/admin/work-orders/wo-017', { waitUntil: 'domcontentloaded' })
    await expect(page.locator('.workorder-detail-page')).toBeVisible()
    await page.waitForTimeout(250)
    await shot(page, 'detail-loading-1440')
    releaseDetail?.()
    await page.waitForTimeout(250)

    await page.unroute('**/api/v1/work-orders/wo-017')
    await page.route('**/api/v1/work-orders/wo-017', (route: any) => json(route, {
      type: 'about:blank',
      title: 'Internal server error',
      status: 500,
      detail: '工单读取暂时失败',
      code: 'INTERNAL_ERROR',
    }, 500))
    await page.reload({ waitUntil: 'domcontentloaded' })
    await expect(page.locator('.workorder-detail-page')).toBeVisible()
    await page.waitForTimeout(350)
    await shot(page, 'detail-error-1440')
  })

  test('390 长中文待办不溢出', async ({ page }) => {
    await page.setViewportSize({ width: 390, height: 844 })
    await installFixture(page)
    await page.route(/\/api\/v1\/my-work-items(?:\?.*)?$/, (route: any) => json(route, {
      ...WORK_ITEMS,
      total: 1,
      items: [{
        ...WORK_ITEMS.items[0],
        summary: '三栋二单元电梯井道顶部持续渗水，电梯门口积水已放置警示牌，业主希望今天上午到场并电话联系确认具体入户检查时间',
      }],
    }))
    await page.goto('/admin', { waitUntil: 'domcontentloaded' })
    await expect(page.locator('.admin-home')).toBeVisible()
    await page.waitForTimeout(350)
    await shot(page, 'admin-long-390')
    const horizontalOverflow = await page.evaluate(() => document.documentElement.scrollWidth - window.innerWidth)
    expect(horizontalOverflow).toBeLessThanOrEqual(1)
  })

  test('390 窄屏键盘焦点与减少动效', async ({ page }) => {
    await page.setViewportSize({ width: 390, height: 844 })
    await installFixture(page)

    await page.goto('/owner/work-orders', { waitUntil: 'domcontentloaded' })
    await expect(page.locator('.owner-layout')).toBeVisible()
    await page.getByRole('button', { name: '新建报修' }).focus()
    await shot(page, 'owner-focus-390')

    await page.emulateMedia({ reducedMotion: 'reduce' })
    await page.getByRole('button', { name: '新建报修' }).click()
    await expect(page.getByRole('dialog')).toBeVisible()
    await shot(page, 'owner-dialog-reduced-390')
  })
})

test.describe('P018 动效录像', () => {
  test('业主报修：分段分类、上传与提交回执', async ({ page }) => {
    await page.setViewportSize({ width: 390, height: 844 })
    await installFixture(page)
    await page.goto('/owner/work-orders', { waitUntil: 'domcontentloaded' })
    await expect(page.locator('.owner-layout')).toBeVisible()
    await page.waitForTimeout(500)

    await page.getByRole('button', { name: '新建报修' }).click()
    await expect(page.getByRole('dialog')).toBeVisible()
    await page.getByRole('dialog').getByRole('button', { name: /公共设施/ }).click()
    const photoOne = await makePhoto(page, 1)
    const photoTwo = await makePhoto(page, 2)
    const chooserPromise = page.waitForEvent('filechooser')
    await page.locator('.upload-zone').click()
    const chooser = await chooserPromise
    await chooser.setFiles([
      { name: '电梯井积水-01.png', mimeType: 'image/png', buffer: photoOne },
      { name: '井道顶部渗水点.png', mimeType: 'image/png', buffer: photoTwo },
    ])
    await page.locator('textarea').fill('电梯井顶部还在渗水，门口积水已经铺了防滑垫，希望今天上午有人到场。')
    await page.locator('.el-dialog__body').evaluate((element) => {
      const body = element as HTMLElement
      body.scrollTop = body.scrollHeight
    })
    await page.waitForTimeout(500)
    await page.getByRole('button', { name: /提交并上传 2 张/ }).click()
    await expect(page.getByText(/2 张现场照片已随工单上传/)).toBeVisible()
    await page.evaluate(() => window.scrollTo(0, 0))
    await page.waitForTimeout(1400)

    const videoDir = path.resolve(EVIDENCE_DIR, '..', 'video')
    mkdirSync(videoDir, { recursive: true })
    const video = page.video()
    await page.close()
    if (video) await video.saveAs(path.join(videoDir, 'p018-owner-flow.webm'))
  })
})
