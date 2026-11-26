import { expect, test, type Page } from '@playwright/test'

const chat = '/admin/assistant/chat'
const api = '/staff-assistant/finance-chat'
const turnId = (n: number) => '00000000-0000-4000-8000-' + String(n).padStart(12, '0')
const finance = { accountId: 'finance', tenantId: 't', communityId: 'c', roles: ['ROLE-003'], username: 'finance', displayName: '测试财务' }
const service = { ...finance, accountId: 'service', roles: ['ROLE-002'], username: 'service', displayName: '测试客服' }
const regular = { people: 2, bills: 3, amount: '240.00', unassignedBills: 0, unassignedAmount: '0.00', billNos: ['M01', 'M02', 'M03'], readAt: '2026-04-20T04:00:00Z' }
const overdue = { ...regular, bills: 2, amount: '180.00', billNos: ['M01', 'M03'] }

async function mockChat(page: Page) {
  const state = {
    account: finance,
    login: 'session-A',
    enabled: true,
    canQuery: true,
    failNext: false,
    dropNext: false,
    receiptStatus: 200,
    delay: Promise.resolve(),
    posts: [] as {body: Record<string, unknown>, key: string}[],
    lookups: 0,
  }
  await page.route('**/api/v1/**', async route => {
    const request = route.request()
    const path = new URL(request.url()).pathname
    if (path.endsWith('/auth/internal/me')) return route.fulfill({ json: state.account })
    if (path.endsWith(api + '/context')) {
      expect(request.headers()['x-expected-overview-scope']).toBe(
        [state.account.accountId, 't', 'c', state.account.roles[0]].join('/'))
      return route.fulfill({json: {sessionContext: state.login, enabled: state.enabled, canQuery: state.canQuery, catalogAvailable:true,loopEnabled:state.enabled, canStartLoop:state.enabled && state.canQuery}})
    }
    if (path.includes(api + '/turn-receipts/')) {
      state.lookups++
      return route.fulfill({status: state.receiptStatus, json: {turnId: turnId(state.posts.length)}})
    }
    if (path.includes(api + '/turns/')) {
      return route.fulfill({json: {turnId: turnId(state.posts.length), status: 'SUCCEEDED', canRetry: false}})
    }
    if (path.endsWith(api + '/turns')) {
      expect(request.headers()['x-expected-staff-session']).toBe(state.login)
      const body = request.postDataJSON()
      state.posts.push({ body, key: request.headers()['idempotency-key'] })
      const id = turnId(state.posts.length)
      const filtered = body.mode === 'RETRY' || String(body.question).includes('逾期')
      if (state.dropNext) {
        state.dropNext = false
        return route.abort('failed')
      }
      const failed = state.failNext
      state.failNext = false
      await state.delay
      return route.fulfill({json: {
        turnId: id, status: failed ? 'FAILED' : 'SUCCEEDED', canRetry: failed,
        filters: {period: body.question?.includes('四月') ? '2026-04' : '2026-03', feeType: 'PROPERTY_FEE', asOfDate: '2026-04-20', minArrearsDays: filtered ? 15 : null},
        ...(failed ? {} : {result: filtered ? overdue : regular}),
      }})
    }
    return route.fulfill({json: { items: [], total: 0 }})
  })
  return state
}

async function send(page: Page, text: string) {
  await page.getByRole('textbox', {name: '问题'}).fill(text)
  await page.getByRole('button', {name: '发送', exact: true}).click()
}

test('从管理端菜单进入工作对话，追问沿用成功轮，重试绑定原失败轮', async ({page}) => {
  const state = await mockChat(page)
  await page.goto('/admin')
  await page.getByRole('menuitem', {name: 'AI 助手', exact: true}).click()
  await page.getByRole('menuitem', {name: '工作对话', exact: true}).click()
  await expect(page).toHaveURL(new RegExp(chat + '$'))
  await send(page, '3 月还有几个人没交物业费？')
  await expect(page.getByText('240.00', {exact: true})).toBeVisible()
  await expect(page.getByText('M02', {exact: true})).toBeVisible()
  state.failNext = true
  await send(page, '只看逾期满 15 天的')
  const retry = page.getByRole('button', {name: '重试这次查询'})
  await expect(retry).toBeVisible()
  await send(page, '四月还有几个人没交物业费？')
  await expect(page.getByText('240.00', {exact: true})).toHaveCount(2)
  await retry.click()
  await expect(page.getByText('180.00', {exact: true})).toBeVisible()
  expect(state.posts[1].body.sourceTurnId).toBe(turnId(1))
  expect(state.posts[3].body).toEqual({mode: 'RETRY', retryOfTurnId: turnId(2)})
  expect(new Set(state.posts.map(p => p.key)).size).toBe(4)
  const storage = await page.evaluate(() => JSON.stringify([window.localStorage, window.sessionStorage]))
  expect(storage).not.toContain('M02')
  expect(storage).not.toContain('240.00')
})

test('提交响应丢失后刷新，只按原编号查询回执', async ({page}) => {
  const state = await mockChat(page)
  state.dropNext = true
  await page.goto(chat)
  await send(page, '三月还有几个人没交物业费？')
  await expect(page.getByRole('button', {name: '查找原请求'})).toBeVisible()
  await page.reload()
  await expect.poll(() => state.lookups).toBeGreaterThan(0)
  await expect(page.getByText(/已完成.*重新提问/)).toBeVisible()
  expect(state.posts).toHaveLength(1)
})

test('换到客服后清除已见金额、输入草稿以及财务的迟到回包', async ({page}) => {
  const state = await mockChat(page)
  await page.setViewportSize({width: 390, height: 844})
  await page.goto(chat)
  await send(page, '三月还有几个人没交物业费？')
  await expect(page.getByText('240.00', {exact: true})).toBeVisible()
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true)
  let release!: () => void
  state.delay = new Promise(resolve => { release = resolve })
  await send(page, '只看逾期满 15 天')
  await expect.poll(() => state.posts.length).toBe(2)
  await page.getByRole('textbox', {name: '问题'}).fill('未发送的财务草稿')
  await page.evaluate(() => window.dispatchEvent(new Event('blur')))
  await expect(page.getByText('240.00', {exact: true})).toHaveCount(0)
  state.account = service
  state.canQuery = false
  state.login = 'session-B'
  await page.evaluate(() => window.dispatchEvent(new Event('focus')))
  await expect(page.getByText('当前角色暂无可用查询工具。')).toBeVisible()
  release()
  await page.reload()
  await expect(page.getByText('当前角色暂无可用查询工具。')).toBeVisible()
  await expect(page.getByText('180.00', {exact: true})).toHaveCount(0)
  await expect(page.getByText('M01', {exact: true})).toHaveCount(0)
  state.account = finance
  state.canQuery = true
  state.login = 'session-C'
  await page.evaluate(() => window.dispatchEvent(new Event('focus')))
  await expect(page.getByRole('textbox', {name: '问题'})).toHaveValue('')
  expect(state.posts).toHaveLength(2)
})

test('回焦先复核，来自另一登录实例时清除同一财务账号的旧结果和草稿', async ({page}) => {
  const state = await mockChat(page)
  await page.goto(chat)
  await send(page, '三月还有几个人没交物业费？')
  const oldResult = page.getByText('240.00', {exact: true})
  const input = page.getByRole('textbox', {name: '问题'})
  await expect(oldResult).toBeVisible()
  await input.fill('准备追问')
  await page.evaluate(() => window.dispatchEvent(new Event('blur')))
  await expect(oldResult).toHaveCount(0)
  await page.evaluate(() => window.dispatchEvent(new Event('focus')))
  await expect(oldResult).toBeVisible()
  await expect(input).toHaveValue('准备追问')
  state.login = 'new-login-same-account'
  await page.evaluate(() => window.dispatchEvent(new Event('blur')))
  await page.evaluate(() => window.dispatchEvent(new Event('focus')))
  await expect(input).toHaveValue('')
  await expect(oldResult).toHaveCount(0)
  expect(state.posts).toHaveLength(1)
})

test('原请求暂不可读时只能重查，明确 404 后才可结束查找', async ({page}) => {
  const state = await mockChat(page)
  state.dropNext = true
  state.receiptStatus = 503
  await page.goto(chat)
  await send(page, '3 月还有几个人没交物业费？')
  const recover = page.getByRole('button', {name: '查找原请求'})
  const abandon = page.getByRole('button', {name: '结束查找，继续提问'})
  await recover.click()
  await expect(page.getByRole('alert')).toBeVisible()
  await expect(abandon).toHaveCount(0)
  state.receiptStatus = 404
  await recover.click()
  await expect(abandon).toBeVisible()
  await abandon.click()
  expect(state.posts).toHaveLength(1)
  await send(page, '四月还有几个人没交物业费？')
  await expect(page.getByText('240.00', {exact: true})).toBeVisible()
  expect(state.posts[1].body).not.toHaveProperty('sourceTurnId')
})

test('同一账号收回财务权限后，不渲染已在途查询的成功答复', async ({page}) => {
  const state = await mockChat(page)
  await page.goto(chat)
  let release!: () => void
  state.delay = new Promise(resolve => { release = resolve })
  await send(page, '3 月还有几个人没交物业费？')
  await expect.poll(() => state.posts.length).toBe(1)
  state.canQuery = false
  release()
  await expect(page.getByText('当前角色暂无可用查询工具。')).toBeVisible()
  await expect(page.getByText('240.00', {exact: true})).toHaveCount(0)
  await expect(page.getByText('M02', {exact: true})).toHaveCount(0)
})

test('未开通的小区无法发起查询，开通后可以查询，再次关闭会清掉原数据', async ({page}) => {
  const state = await mockChat(page)
  state.enabled = false
  await page.goto(chat)
  const disabled = page.getByText('当前小区尚未开通财务工作对话。')
  await expect(disabled).toBeVisible()
  await expect(page.getByRole('textbox', {name: '问题'})).toHaveCount(0)
  expect(state.posts).toHaveLength(0)
  state.enabled = true
  await page.evaluate(() => window.dispatchEvent(new Event('focus')))
  await send(page, '3 月还有几个人没交物业费？')
  await expect(page.getByText('240.00', {exact: true})).toBeVisible()
  state.enabled = false
  await page.evaluate(() => window.dispatchEvent(new Event('focus')))
  await expect(disabled).toBeVisible()
  await expect(page.getByText('240.00', {exact: true})).toHaveCount(0)
  expect(state.posts).toHaveLength(1)
})
