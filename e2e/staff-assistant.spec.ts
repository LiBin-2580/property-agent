import { expect, test, type Page } from '@playwright/test'

// Browser regression uses synthetic API responses. The real tools and role checks are covered separately.
interface Query {
  message: string
  expectedActorId?: string
  previous?: { tool: string; filters: Record<string, unknown> }
  page?: number
  replay?: boolean
}

const filters = { feeType: 'PROPERTY_FEE', periodStart: '2026-11-01', periodEnd: '2026-11-30' }
const anchor = { tool: 'billing_unpaid_people', filters }
const calledAt = '2026-11-16T08:10:13Z'
const traceId = '11111111-dddd-0000-0000-000000000001'
const workOrderId = '11111111-aaaa-0000-0000-000000000001'
const accountId = 'aaaaaaaa-0000-0000-0000-000000000001'
const communityId = '22222222-2222-2222-2222-222222222222'
const question = '本月还有多少人没交物业费？列出欠费人员'

type Identity = { accountId?: string; communityId?: string; roles?: string[]; displayName?: string; communityName?: string }

async function setup(
  page: Page,
  role: string,
  respond: (query: Query) => Record<string, unknown>,
  identity: () => Identity = () => ({}),
) {
  const queries: Query[] = []
  await page.route('**/api/v1/**', async route => {
    const path = new URL(route.request().url()).pathname
    if (path.endsWith('/auth/internal/me')) {
      return route.fulfill({ json: {
        accountId, username: 'synthetic-test-staff',
        displayName: '测试员工', roles: [role],
        tenantId: '11111111-1111-1111-1111-111111111111', communityId,
        ...identity(),
      } })
    }
    if (path.endsWith('/staff-assistant/query')) {
      const query = route.request().postDataJSON() as Query
      queries.push(query)
      return route.fulfill({ json: respond(query) })
    }
    return route.fulfill({ json: { items: [], total: 0 } })
  })
  await page.goto('/admin/staff-assistant')
  return queries
}

function arrearsResult(page: number) {
  return {
    status: 'RESULT', message: '查询完成。', calledAt, traceId, ...anchor,
    calls: [{ tool: anchor.tool, status: 'RESULT', calledAt }],
    sections: [{
      ...anchor, title: '欠费人员清单', total: 2, page, pageSize: 1, destination: 'admin-billing-bills',
      columns: [{ key: 'owner', label: '责任人' }, { key: 'unit', label: '房屋' }],
      rows: [{ values: { owner: page === 1 ? '合成业主甲' : '合成业主乙', unit: '合成楼栋 / 101 室' } }],
    }],
  }
}

test('独立入口展示接口返回的筛选条件和查询记录，翻页重新调用接口', async ({ page }) => {
  const queries = await setup(page, 'ROLE-003', query => arrearsResult(query.page ?? 1))
  await expect(page.getByRole('heading', { name: 'AI 助手', exact: true })).toBeVisible()
  await expect(page.locator('.admin-menu > .el-menu-item').getByText('AI 助手', { exact: true })).toBeVisible()
  const input = page.getByRole('textbox', { name: '输入查询问题' })
  await page.getByRole('button', { name: question, exact: true }).click()
  await expect(input).toHaveValue(question)
  await input.press('Enter')
  await expect(page.getByRole('table').getByText('合成业主甲')).toBeVisible()
  await expect(page.getByText('2026-11-01', { exact: true })).toBeVisible()
  await expect(page.getByRole('link', { name: '打开账单与缴费' })).toHaveAttribute('href', '/admin/billing/bills')
  await page.getByText('查看查询记录', { exact: true }).click()
  await expect(page.getByText(/欠费人数与清单 · 已返回/)).toBeVisible()
  await expect(page.getByText(`追踪编号 ${traceId}`)).toBeVisible()
  await page.getByRole('button', { name: '下一页' }).click()
  await expect(page.getByRole('table').getByText('合成业主乙')).toBeVisible()
  await expect(page.getByText('合成业主甲')).toHaveCount(0)
  expect(queries.at(-1)).toEqual({ message: question, previous: anchor, page: 2, replay: true, expectedActorId: accountId })
})

test('澄清后继承原问题，历史回看被拒绝时不显示旧业务数据', async ({ page }) => {
  const queries = await setup(page, 'ROLE-003', query => {
    if (query.replay) return { status: 'FORBIDDEN', message: '当前账号无权查看这项数据。' }
    if (query.message === '谁没交费') return { status: 'CLARIFY', message: '请补充账期和费用类型。' }
    return arrearsResult(1)
  })
  const input = page.getByRole('textbox', { name: '输入查询问题' })
  await input.fill('谁没交费')
  await input.press('Enter')
  await expect(page.getByText('请补充账期和费用类型。')).toBeVisible()
  await input.fill('本月物业费')
  await input.press('Enter')
  await expect(page.getByRole('table').getByText('合成业主甲')).toBeVisible()
  expect(queries.at(-1)?.message).toBe('谁没交费\n补充条件：本月物业费')
  await page.getByRole('navigation', { name: '本次对话问题' })
    .getByRole('button', { name: '本月物业费' }).click()
  await expect(page.getByRole('heading', { name: '无访问权限' })).toBeVisible()
  await expect(page.getByText('合成业主甲')).toHaveCount(0)
  expect(queries.at(-1)).toEqual({ message: '本月物业费', previous: anchor, replay: true, expectedActorId: accountId })
  await page.getByRole('button', { name: '新对话' }).click()
  await expect(page.getByRole('heading', { name: '常用查询' })).toBeVisible()
  await expect(page.getByRole('navigation', { name: '本次对话问题' }).getByRole('button')).toHaveCount(0)
})

test('组合查询翻页只显示刚核验的分区，恢复全部结果时重新发起查询', async ({ page }) => {
  const combinedQuestion = '列出本月未缴物业费的人和催缴任务'
  const collection = { tool: 'collection_tasks', filters: { status: 'PENDING' } }
  const queries = await setup(page, 'ROLE-003', query => {
    const base = arrearsResult(query.page ?? 1)
    if (query.page) return base
    return {
      ...base,
      calls: [...base.calls, { tool: collection.tool, status: 'RESULT', calledAt }],
      sections: [...base.sections, {
        ...collection, title: '催缴任务列表', destination: 'admin-collection',
        columns: [{ key: 'no', label: '任务编号' }],
        rows: [{ values: { no: '合成催缴任务一' } }],
      }],
    }
  })
  const input = page.getByRole('textbox', { name: '输入查询问题' })
  await input.fill(combinedQuestion)
  await input.press('Enter')
  await expect(page.getByText('合成催缴任务一')).toBeVisible()
  await page.getByRole('button', { name: '下一页' }).click()
  await expect(page.getByRole('table').getByText('合成业主乙')).toBeVisible()
  await expect(page.getByText('合成催缴任务一')).toHaveCount(0)
  await page.getByRole('button', { name: '重新查询全部结果' }).click()
  await expect(page.getByText('合成催缴任务一')).toBeVisible()
  expect(queries.at(-1)).toEqual({ message: combinedQuestion, expectedActorId: accountId })
})

test('回看账单组合查询时恢复额外查的欠费清单，单独查询账单关联时沿用原条件', async ({ page }) => {
  const billQuestion = '查账单 B001 和关联催缴任务'
  const combinedQuestion = `${billQuestion}，再查未缴物业费人数`
  const bill = { tool: 'bill_with_collection', filters: { billNo: 'B001' } }
  const linked = { tool: 'collection_tasks_for_bill', filters: { billId: '11111111-bbbb-0000-0000-000000000001' } }
  const queries = await setup(page, 'ROLE-003', query => {
    const base = arrearsResult(1)
    const calls = [bill, linked].map(({ tool }) => ({ tool, status: 'RESULT', calledAt }))
    const sections = [bill, linked].map((invocation, index) => ({
      ...invocation,
      title: index === 0 ? '账单详情' : '关联催缴任务',
      columns: [{ key: 'number', label: '编号' }],
      rows: [{ values: { number: index === 0 ? 'B001' : '合成催缴任务一' } }],
    }))
    const includeArrears = !query.replay && query.message === combinedQuestion
    return {
      ...base, ...bill,
      calls: includeArrears ? [...calls, ...base.calls] : calls,
      sections: includeArrears ? [...sections, ...base.sections] : sections,
    }
  })
  const input = page.getByRole('textbox', { name: '输入查询问题' })
  const history = page.getByRole('navigation', { name: '本次对话问题' })
  await input.fill(billQuestion)
  await input.press('Enter')
  await expect(page.getByText('合成催缴任务一')).toBeVisible()
  await history.getByRole('button', { name: billQuestion, exact: true }).click()
  await expect(page.getByText('合成催缴任务一')).toBeVisible()
  expect(queries.at(-1)).toEqual({ message: billQuestion, previous: bill, replay: true, expectedActorId: accountId })

  await input.fill(combinedQuestion)
  await input.press('Enter')
  await expect(page.getByText('合成业主甲')).toBeVisible()
  const originalQuery = queries.at(-1)
  await history.getByRole('button', { name: combinedQuestion, exact: true }).click()
  await expect(page.getByText('合成业主甲')).toBeVisible()
  expect(queries.at(-1)).toEqual(originalQuery)
  await expect(page.getByText('合成催缴任务一')).toBeVisible()
})

test('重试未完成的财务追问时保留原账期、费用类型和问题', async ({ page }) => {
  const firstQuestion = '2026 年 3 月还有多少人没交物业费？'
  const followUp = '只看逾期 15 天以上'
  const march = { ...anchor, filters: { ...filters, periodStart: '2026-03-01', periodEnd: '2026-03-31' } }
  const overdue = { ...march, filters: { ...march.filters, minArrearsDays: 15 } }
  let attempts = 0
  const queries = await setup(page, 'ROLE-003', query => {
    if (query.message === followUp && ++attempts === 1) {
      return { ...march, status: 'UNAVAILABLE', message: '查询暂不可用，请稍后重试。', sections: [] }
    }
    return { ...arrearsResult(1), ...(query.message === followUp ? overdue : march) }
  })
  const input = page.getByRole('textbox', { name: '输入查询问题' })
  await input.fill(firstQuestion)
  await input.press('Enter')
  await expect(page.getByText('2026-03-01', { exact: true })).toBeVisible()
  await input.fill(followUp)
  await input.press('Enter')
  await expect(page.getByRole('heading', { name: '查询未完成' })).toBeVisible()
  const originalQuery = { message: followUp, previous: march, expectedActorId: accountId }
  expect(queries.at(-1)).toEqual(originalQuery)
  await page.getByRole('button', { name: '重试本次查询' }).click()
  await expect(page.getByText('2026-03-01', { exact: true })).toBeVisible()
  await expect(page.getByText('最低逾期天数', { exact: true })).toBeVisible()
  expect(queries.slice(1)).toEqual([originalQuery, originalQuery])
  await expect(page.getByRole('navigation', { name: '本次对话问题' }).getByRole('button')).toHaveCount(2)
})

test('翻页断线后重试原页，手机尺寸仍能操作', async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 })
  const queries = await setup(page, 'ROLE-003', query => arrearsResult(query.page ?? 1))
  const input = page.getByRole('textbox', { name: '输入查询问题' })
  await input.fill(question)
  await input.press('Enter')
  await expect(page.getByText('合成业主甲')).toBeVisible()
  let failedQuery: Query | undefined
  await page.route('**/api/v1/staff-assistant/query', async route => {
    failedQuery = route.request().postDataJSON() as Query
    await route.abort('failed')
  }, { times: 1 })
  await page.getByRole('button', { name: '下一页' }).click()
  const retry = page.getByRole('button', { name: '重试本次查询' })
  await expect(page.getByText('查询失败，请稍后重试。')).toBeVisible()
  await expect(page.getByText('合成业主甲')).toHaveCount(0)
  await expect(retry).toBeVisible()
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBe(390)
  await retry.click()
  await expect(page.getByText('合成业主乙')).toBeVisible()
  expect(failedQuery).toEqual({ message: question, previous: anchor, page: 2, replay: true, expectedActorId: accountId })
  expect(queries.at(-1)).toEqual(failedQuery)
})

test('核验同一会话期间切换标签页时提示查询未发出并可重试', async ({ page }) => {
  const queries = await setup(page, 'ROLE-003', () => arrearsResult(1))
  const input = page.getByRole('textbox', { name: '输入查询问题' })
  await input.fill(question)
  let release = () => {}
  const holdIdentity = new Promise<void>(resolve => { release = resolve })
  await page.route('**/api/v1/auth/internal/me', async route => {
    await holdIdentity
    await route.fallback()
  }, { times: 1 })
  const identityRequested = page.waitForRequest('**/api/v1/auth/internal/me')
  await input.press('Enter')
  await identityRequested
  await page.evaluate(() => document.dispatchEvent(new Event('visibilitychange')))
  release()
  await expect(page.getByText('会话核验中断，查询未发出。')).toBeVisible()
  expect(queries).toHaveLength(0)
  await page.getByRole('button', { name: '重试本次查询' }).click()
  await expect(page.getByText('合成业主甲')).toBeVisible()
  expect(queries).toEqual([{ message: question, expectedActorId: accountId }])
})

test('进入下一页后总数缩减，自动回查最后有效页', async ({ page }) => {
  const queries = await setup(page, 'ROLE-003', query => {
    const base = arrearsResult(query.page ?? 1)
    if (query.page === 2) {
      return {
        ...base, status: 'EMPTY', message: '未查询到符合条件的记录。',
        sections: [{ ...base.sections[0], total: 1, rows: [] }],
      }
    }
    if (query.page === 1) {
      return { ...base, sections: [{ ...base.sections[0], total: 1 }] }
    }
    return base
  })
  const input = page.getByRole('textbox', { name: '输入查询问题' })
  await input.fill(question)
  await input.press('Enter')
  await page.getByRole('button', { name: '下一页' }).click()
  await expect(page.getByText('共 1 条', { exact: true })).toBeVisible()
  await expect(page.getByRole('table').getByText('合成业主甲')).toBeVisible()
  await expect(page.getByRole('heading', { name: '没有匹配记录' })).toHaveCount(0)
  expect(queries.map(query => query.page)).toEqual([undefined, 2, 1])
})

test('另一标签页切换身份时，旧问题及结果清空且本次翻页没有发出', async ({ page }) => {
  let switched: Identity = {}
  const queries = await setup(page, 'ROLE-003', query => arrearsResult(query.page ?? 1), () => switched)
  const input = page.getByRole('textbox', { name: '输入查询问题' })
  await input.fill(question)
  await input.press('Enter')
  await expect(page.getByRole('table').getByText('合成业主甲')).toBeVisible()
  switched = {
    accountId: 'aaaaaaaa-0000-0000-0000-000000000008',
    communityId: '22222222-2222-2222-2222-222222222228',
    displayName: '切换后的员工', communityName: '另一小区',
  }
  await page.getByRole('button', { name: '下一页' }).click()
  await expect(page.getByText('切换后的员工', { exact: true })).toBeVisible()
  await expect(page.getByRole('navigation', { name: '本次对话问题' }).getByRole('button')).toHaveCount(0)
  await expect(page.getByText('合成业主甲')).toHaveCount(0)
  expect(queries).toHaveLength(1)
})

test('标签页恢复可见时检测到角色降级，立即离开助手', async ({ page }) => {
  let switched: Identity = {}
  const queries = await setup(page, 'ROLE-003', () => arrearsResult(1), () => switched)
  const input = page.getByRole('textbox', { name: '输入查询问题' })
  await input.fill(question)
  await input.press('Enter')
  await expect(page.getByRole('table').getByText('合成业主甲')).toBeVisible()
  switched = { roles: ['ROLE-004'] }
  await page.evaluate(() => document.dispatchEvent(new Event('visibilitychange')))
  await expect(page).toHaveURL(/\/forbidden$/)
  await expect(page.getByText('合成业主甲')).toHaveCount(0)
  expect(queries).toHaveLength(1)
})

test('服务端拒绝已更换的会话后，重新核对身份并刷新可用菜单', async ({ page }) => {
  let switched: Identity = {}
  const queries = await setup(page, 'ROLE-003', query => {
    if (!query.page) return arrearsResult(1)
    switched = { accountId: 'aaaaaaaa-0000-0000-0000-000000000008', roles: ['ROLE-002'], displayName: '新登录客服' }
    return { status: 'FORBIDDEN', message: '登录会话已更换，请重新查询。' }
  }, () => switched)
  const input = page.getByRole('textbox', { name: '输入查询问题' })
  await input.fill(question)
  await input.press('Enter')
  await expect(page.getByRole('table').getByText('合成业主甲')).toBeVisible()
  await page.getByRole('button', { name: '下一页' }).click()
  await expect(page.getByText('新登录客服', { exact: true })).toBeVisible()
  expect(queries).toHaveLength(2)
  expect(queries.at(-1)).toMatchObject({ page: 2, expectedActorId: accountId })
  await expect(page.getByRole('button', { name: '列出待派单工单' })).toBeVisible()
  await expect(page.getByRole('menuitem', { name: '催缴管理' })).toHaveCount(0)
  await expect(page.getByText('合成业主甲')).toHaveCount(0)
})

test('客服手机尺寸下仍可查询，明细跳转受业务页面权限约束', async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 })
  await setup(page, 'ROLE-002', () => ({
    status: 'RESULT', message: '查询完成。', sections: [{
      title: '报修工单', destination: 'admin-workorder-detail',
      columns: Array.from({ length: 6 }, (_, index) => ({ key: String(index), label: `字段${index + 1}` })),
      rows: [{ values: { '0': '合成报修工单' }, recordId: workOrderId }],
    }, {
      title: '不可跳转示例', destination: 'admin-billing-bills', columns: [], rows: [],
    }],
  }))
  await page.getByRole('button', { name: '打开管理端导航' }).click()
  await expect(page.locator('.admin-menu > .el-menu-item').getByText('AI 助手', { exact: true })).toBeVisible()
  await page.getByRole('button', { name: '关闭管理端导航' }).last().click()
  await expect(page.getByRole('button', { name: question, exact: true })).toHaveCount(0)
  await page.getByRole('button', { name: '列出待派单工单' }).click()
  await page.getByRole('button', { name: '查询', exact: true }).click()
  await expect(page.getByRole('link', { name: '查看', exact: true })).toHaveAttribute('href', `/admin/work-orders/${workOrderId}`)
  await expect(page.getByRole('link', { name: '打开账单与缴费' })).toHaveCount(0)
  const table = page.getByRole('region', { name: '报修工单明细' })
  expect(await table.evaluate(el => el.scrollWidth)).toBeGreaterThan(await table.evaluate(el => el.clientWidth))
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBe(390)
})

test('维修角色不能通过直接地址进入管理端助手', async ({ page }) => {
  const queries = await setup(page, 'ROLE-004', () => ({ status: 'FORBIDDEN', message: '无权限' }))
  await expect(page).toHaveURL(/\/forbidden$/)
  await expect(page.getByRole('textbox', { name: '输入查询问题' })).toHaveCount(0)
  expect(queries).toHaveLength(0)
})
