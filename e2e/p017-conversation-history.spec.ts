import { expect, test, type Page } from '@playwright/test'

const base = '/api/v1/staff-assistant/finance-chat'
const endpoint = `${base}/conversations`
const scope = 'account/tenant/community/ROLE-003'
const staff = { accountId: 'account', tenantId: 'tenant', communityId: 'community', roles: ['ROLE-003'], username: 'finance', displayName: '财务' }
const recent = '00000000-0000-4000-8000-000000000011'
const earlier = '00000000-0000-4000-8000-000000000012'
const lastAt = '2026-11-20T08:05:06Z'
const question = '11 月有多少张未缴账单？'
const previousAnswer = '有 3 张未缴账单，共 240.00 元。'
const otherAnswer = '有 1 条催缴任务。'
const liveTurn = '00000000-0000-4000-8000-000000000021'
const liveAnswer = '原查询已完成。'
const previousLiveTurn = '00000000-0000-4000-8000-000000000022'
const previousLiveAnswer = '之前的查询答复。'

async function mockHistory(page: Page, initialHistory = true) {
  const requests: { path: string; method: string; session?: string; scope?: string }[] = []
  const liveReads: string[] = []
  let session = 'history-session-one'
  let historyEnabled = initialHistory
  let denyDetail = false
  let posts = 0
  let pendingKey = ''
  let receiptAvailable = false
  let hold: Promise<void> | undefined
  let completeSubmissions = false
  let holdSubmit: Promise<void> | undefined
  await page.route('**/api/v1/**', async route => {
    const request = route.request()
    const path = new URL(request.url()).pathname
    if (request.method() === 'POST') posts++
    if (path.endsWith('/auth/internal/me')) return route.fulfill({ json: staff })
    if (path === `${base}/context`) return route.fulfill({ json: {
      sessionContext: session, enabled: true, loopEnabled: true,
      catalogAvailable: true, canQuery: true, canStartLoop: true,
      conversationEnabled: true, historyEnabled, historyEgressEnabled: false,
    } })
    if (path === `${base}/turns` && request.method() === 'POST') {
      pendingKey = request.headers()['idempotency-key'] ?? ''
      if (completeSubmissions) {
        const first = posts === 1
        await holdSubmit
        return route.fulfill({ json: {
          turnId: first ? previousLiveTurn : liveTurn, conversationId: recent, engine: 'LOOP',
          status: 'SUCCEEDED', canRetry: false, answer: first ? previousLiveAnswer : liveAnswer,
        } }).catch(() => {})
      }
      return route.fulfill({ status: 503, json: { code: 'SERVICE_UNAVAILABLE' } })
    }
    if (path.startsWith(`${base}/turn-receipts/`)) {
      liveReads.push(path)
      if (!receiptAvailable || path !== `${base}/turn-receipts/${pendingKey}`) {
        return route.fulfill({ status: 404, json: { code: 'NOT_FOUND' } })
      }
      return route.fulfill({ json: { turnId: liveTurn } })
    }
    if (path === `${base}/turns/${liveTurn}`) {
      liveReads.push(path)
      return route.fulfill({ json: { turnId: liveTurn, engine: 'LOOP', status: 'SUCCEEDED', canRetry: false, answer: liveAnswer } })
    }
    if (path === endpoint || path.startsWith(`${endpoint}/`)) {
      requests.push({ path, method: request.method(), session: request.headers()['x-expected-staff-session'],
        scope: request.headers()['x-expected-overview-scope'] })
    }
    if (path === endpoint) return route.fulfill({ json: { items: [
      { conversationId: recent, lastAt }, { conversationId: earlier, lastAt },
    ] } })
    if (path.startsWith(`${endpoint}/`)) {
      if (denyDetail) return route.fulfill({ status: 403, json: { code: 'FORBIDDEN' } })
      const first = path === `${endpoint}/${recent}/turns`
      const response = { json: { items: [
        { turnId: 'answered', createdAt: lastAt, status: 'SUCCEEDED', question, answer: first ? previousAnswer : otherAnswer },
        { turnId: 'failed', createdAt: lastAt, status: 'FAILED' },
        { turnId: 'clarify', createdAt: lastAt, status: 'CLARIFY' },
      ] } }
      if (first && hold) {
        await hold
        // Selection changes cancel this fetch before the fixture releases its response.
        await route.fulfill(response).catch(() => {})
        return
      }
      return route.fulfill(response)
    }
    return route.fulfill({ json: {} })
  })
  await page.goto('/admin/assistant/chat')
  const toggle = page.getByRole('button', { name: '历史对话', exact: true })
  const panel = page.getByRole('region', { name: '历史对话', exact: true })
  const list = panel.getByRole('listbox', { name: '最近保存的对话（上海时间）' })
  const choose = (id: string) => list.locator(`[data-conversation-id="${id}"]`).click()
  return {
    requests, toggle, panel, list, choose, liveReads, posts: () => posts,
    receiveOriginal: () => { receiptAvailable = true },
    completeSubmissions: () => { completeSubmissions = true },
    enable: () => { historyEnabled = true }, revoke: () => { historyEnabled = false }, deny: () => { denyDetail = true },
    changeSession: () => { session = 'history-session-two' },
    holdDetail: () => {
      let release!: () => void
      hold = new Promise(resolve => { release = resolve })
      return release
    },
    holdSubmission: () => {
      let release!: () => void
      holdSubmit = new Promise(resolve => { release = resolve })
      return release
    },
  }
}

test('按上海时间只读回看历史，保留草稿且浏览器不保存历史定位或文本', async ({ page }) => {
  const app = await mockHistory(page)
  const draft = page.getByRole('textbox', { name: '问题', exact: true })
  await draft.fill('未发送的草稿')
  expect(app.requests).toHaveLength(0)
  await app.toggle.focus()
  await page.keyboard.press('Enter')
  await expect(app.toggle).toHaveAttribute('aria-expanded', 'true')
  await expect(app.list.getByRole('option').nth(0)).toHaveText(/16:05:06$/)
  await expect(app.list.getByRole('option').nth(1)).toHaveText(/16:05:06（2）$/)
  await app.choose(recent)
  const turns = app.panel.getByRole('region', { name: '已保存的问答' })
  await expect(turns.getByText(question, { exact: true })).toBeVisible()
  await expect(turns.getByText(previousAnswer, { exact: true })).toBeVisible()
  await expect(turns.getByText('查询未成功。', { exact: true })).toBeVisible()
  await expect(turns.getByText('本轮需要补充查询条件。', { exact: true })).toBeVisible()
  await expect(turns.getByRole('button')).toHaveCount(0)
  expect(app.requests).toEqual([
    { path: endpoint, method: 'GET', session: 'history-session-one', scope },
    { path: `${endpoint}/${recent}/turns`, method: 'GET', session: 'history-session-one', scope },
  ])
  const storage = await page.evaluate(() => JSON.stringify([sessionStorage, localStorage]))
  for (const value of [recent, earlier, question, previousAnswer]) expect(storage).not.toContain(value)
  await app.toggle.click()
  await expect(app.panel).toHaveCount(0)
  await expect(draft).toHaveValue('未发送的草稿')
  expect(app.posts()).toBe(0)
})

test('历史关闭时不请求列表，失焦时清空并在重新聚焦后校验', async ({ page }) => {
  const app = await mockHistory(page, false)
  await expect(page.getByRole('textbox', { name: '问题', exact: true })).toBeVisible()
  await expect(app.toggle).toHaveCount(0)
  expect(app.requests).toHaveLength(0)
  app.enable()
  await page.evaluate(() => window.dispatchEvent(new Event('focus')))
  await app.toggle.click()
  await app.choose(recent)
  await expect(app.panel.getByText(previousAnswer)).toBeVisible()
  await page.evaluate(() => window.dispatchEvent(new Event('blur')))
  await expect(app.panel).toHaveCount(0)
  await expect(app.toggle).toHaveCount(0)
  await page.evaluate(() => window.dispatchEvent(new Event('focus')))
  await expect(app.toggle).toHaveAttribute('aria-expanded', 'false')
  await expect(app.panel).toHaveCount(0)
  expect(app.requests).toHaveLength(2)
})

test('切换历史会话后，迟到的旧详情不会替换当前选择', async ({ page }) => {
  const app = await mockHistory(page)
  const release = app.holdDetail()
  try {
    await app.toggle.click()
    await app.choose(recent)
    await expect.poll(() => app.requests.length).toBe(2)
    const canceled = page.waitForEvent('requestfailed', request => new URL(request.url()).pathname === `${endpoint}/${recent}/turns`)
    await app.choose(earlier)
    await canceled
    await expect(app.panel.getByText(otherAnswer)).toBeVisible()
  } finally { release() }
  await expect(app.list.locator(`[data-conversation-id="${earlier}"]`)).toHaveAttribute('aria-selected', 'true')
  await expect(app.panel.getByText(otherAnswer)).toBeVisible()
  await expect(app.panel.getByText(previousAnswer)).toHaveCount(0)
})

test('同账号换登录会话时，迟到的旧账号详情不会显示', async ({ page }) => {
  const app = await mockHistory(page)
  const draft = page.getByRole('textbox', { name: '问题', exact: true })
  await draft.fill('旧登录的提问')
  await page.getByRole('button', { name: '发送', exact: true }).click()
  const pending = page.getByRole('button', { name: '查找原请求', exact: true })
  await expect(pending).toBeVisible()
  await draft.fill('旧登录的草稿')
  const release = app.holdDetail()
  try {
    await app.toggle.click()
    await app.choose(recent)
    await expect.poll(() => app.requests.length).toBe(2)
    app.changeSession()
  } finally { release() }
  await expect(app.toggle).toHaveAttribute('aria-expanded', 'false')
  await expect(app.panel).toHaveCount(0)
  await expect(pending).toHaveCount(0)
  await expect(draft).toHaveValue('')
  expect(app.liveReads).toEqual([])
  await app.toggle.click()
  await expect(app.list).toBeVisible()
  expect(app.requests.at(-1)?.session).toBe('history-session-two')
})

test('读取详情被拒绝时，清空此前显示的会话和问答', async ({ page }) => {
  const app = await mockHistory(page)
  await app.toggle.click()
  await app.choose(recent)
  await expect(app.panel.getByText(previousAnswer)).toBeVisible()
  app.deny()
  await app.choose(earlier)
  await expect(app.panel).toHaveCount(0)
  await expect(app.toggle).toHaveAttribute('aria-expanded', 'false')
  expect(app.requests).toHaveLength(3)
})

test('历史详情读取被拒后，只有明确点击才查找原请求', async ({ page }) => {
  const app = await mockHistory(page)
  const draft = page.getByRole('textbox', { name: '问题', exact: true })
  await draft.fill('本次待确认的提问')
  await page.getByRole('button', { name: '发送', exact: true }).click()
  const pending = page.getByRole('button', { name: '查找原请求', exact: true })
  await expect(pending).toBeVisible()
  await draft.fill('继续保留的草稿')
  await app.toggle.click()
  await app.choose(recent)
  await expect(app.panel.getByText(previousAnswer)).toBeVisible()
  await expect(pending).toBeEnabled()
  app.deny()
  await app.choose(earlier)
  await expect(app.panel).toHaveCount(0)
  await expect(app.toggle).toHaveAttribute('aria-expanded', 'false')
  await expect(pending).toBeEnabled()
  await expect(draft).toHaveValue('继续保留的草稿')
  expect(app.liveReads).toEqual([])
  app.receiveOriginal()
  await pending.click()
  await expect(page.getByText(liveAnswer, { exact: true })).toBeVisible()
  expect(app.liveReads).toEqual([expect.stringContaining(`${base}/turn-receipts/`), `${base}/turns/${liveTurn}`])
  expect(app.posts()).toBe(1)
})

test('历史详情返回后发现历史许可已撤销，保留同一登录会话的回执待人工查找', async ({ page }) => {
  const app = await mockHistory(page)
  const draft = page.getByRole('textbox', { name: '问题', exact: true })
  await draft.fill('本次待确认的提问')
  await page.getByRole('button', { name: '发送', exact: true }).click()
  const pending = page.getByRole('button', { name: '查找原请求', exact: true })
  await expect(pending).toBeVisible()
  await draft.fill('继续保留的草稿')
  const release = app.holdDetail()
  try {
    await app.toggle.click()
    await app.choose(recent)
    await expect.poll(() => app.requests.length).toBe(2)
    app.revoke()
  } finally { release() }
  await expect(app.toggle).toHaveCount(0)
  await expect(app.panel).toHaveCount(0)
  await expect(pending).toBeEnabled()
  await expect(draft).toHaveValue('继续保留的草稿')
  expect(app.liveReads).toEqual([])
})

test('回看时撤销历史许可，移除旧轮和定位并让当前发送继续', async ({ page }) => {
  const app = await mockHistory(page)
  app.completeSubmissions()
  const draft = page.getByRole('textbox', { name: '问题', exact: true })
  const send = page.getByRole('button', { name: '发送', exact: true })
  const activeQuestion = page.getByRole('log', { name: '本次对话' }).getByText('本次正在发送的提问')
  await draft.fill('上次的提问')
  await send.click()
  await expect(page.getByText(previousLiveAnswer, { exact: true })).toBeVisible()
  expect(await page.evaluate(() => JSON.stringify(sessionStorage))).toContain(previousLiveTurn)

  const releaseSubmission = app.holdSubmission()
  const releaseDetail = app.holdDetail()
  try {
    await draft.fill('本次正在发送的提问')
    await send.click()
    await expect.poll(app.posts).toBe(2)
    await expect(activeQuestion).toBeVisible()
    await draft.fill('继续保留的草稿')
    await app.toggle.click()
    await app.choose(recent)
    await expect.poll(() => app.requests.length).toBe(2)
    app.revoke()
    releaseDetail()

    await expect(app.toggle).toHaveCount(0)
    await expect(app.panel).toHaveCount(0)
    await expect(draft).toHaveValue('继续保留的草稿')
    await expect(page.getByText(previousLiveAnswer, { exact: true })).toHaveCount(0)
    await expect(page.getByRole('button', { name: '查找原请求', exact: true })).toHaveCount(0)
    await expect(activeQuestion).toBeVisible()
    const storage = await page.evaluate(() => JSON.stringify(sessionStorage))
    expect(storage).not.toContain(previousLiveTurn)
    expect(storage).not.toContain(recent)
  } finally {
    releaseDetail()
    releaseSubmission()
  }
  await expect(page.getByText(liveAnswer, { exact: true })).toBeVisible()
  expect(app.posts()).toBe(2)
  expect(app.liveReads).toEqual([])
})
