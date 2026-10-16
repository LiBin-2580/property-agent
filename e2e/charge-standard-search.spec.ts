import { expect, test, type Page, type Route } from '@playwright/test'

// 真实 Vue 页面与生成 Client 的功能交互；查询结果为明确合成数据。
// SQL、分页与隔离由真实 PostgreSQL 集成测试独立验证。
const standards = Array.from({ length: 25 }, (_, index) => ({
  id: `cccccccc-0000-0000-0000-${String(index + 1).padStart(12, '0')}`,
  name: `合成Parking月费 ${index + 1}`, feeType: 'PARKING_FEE', status: 'ACTIVE',
  unitPrice: '100.00', billingPeriod: 'MONTH', effectiveFrom: '2026-01-01',
  effectiveTo: null, version: '0',
})).concat([{ id: 'dddddddd-0000-0000-0000-000000000001', name: '合成物业费',
  feeType: 'PROPERTY_FEE', status: 'DISABLED', unitPrice: '1.50', billingPeriod: 'MONTH',
  effectiveFrom: '2026-01-01', effectiveTo: null, version: '0' }])

async function setup(page: Page) {
  const queries: URLSearchParams[] = []
  let failNext = false
  let delayed: Route | undefined
  await page.route('**/api/v1/**', async route => {
    const url = new URL(route.request().url())
    if (url.pathname.endsWith('/auth/internal/me')) {
      return route.fulfill({ json: { accountId: 'aaaaaaaa-0000-0000-0000-000000000001',
        username: 'synthetic-finance', displayName: '合成财务', roles: ['ROLE-003'],
        tenantId: '11111111-1111-1111-1111-111111111111',
        communityId: '22222222-2222-2222-2222-222222222222' } })
    }
    if (!url.pathname.endsWith('/charge-standards')) {
      return route.fulfill({ json: { offset: 0, limit: 20, total: 0, items: [] } })
    }
    queries.push(url.searchParams)
    if (url.searchParams.get('keyword') === '迟到') { delayed = route; return }
    if (failNext) {
      failNext = false
      return route.fulfill({ status: 503, contentType: 'application/problem+json',
        body: JSON.stringify({ status: 503, code: 'INFRASTRUCTURE_UNAVAILABLE', detail: '合成查询故障' }) })
    }
    const keyword = (url.searchParams.get('keyword') ?? '').trim().toLowerCase()
    const items = standards.filter(item => (!keyword || item.name.toLowerCase().includes(keyword))
      && (!url.searchParams.get('feeType') || item.feeType === url.searchParams.get('feeType'))
      && (!url.searchParams.get('status') || item.status === url.searchParams.get('status')))
    const offset = Number(url.searchParams.get('offset') ?? 0)
    const limit = Number(url.searchParams.get('limit') ?? 20)
    return route.fulfill({ json: { offset, limit, total: items.length, items: items.slice(offset, offset + limit) } })
  })
  await page.goto('/admin/billing/standards')
  const panel = page.getByRole('region', { name: '收费标准列表', exact: true })
  await expect(panel.getByText('当前筛选共 26 项', { exact: true })).toBeVisible()
  const input = panel.locator('.toolbar input').first()
  return { panel, input, queries, failOnce: () => { failNext = true },
    releaseDelayed: async (fail = false) => {
      expect(delayed).toBeDefined()
      await delayed!.fulfill(fail ? { status: 503, json: { status: 503, detail: '旧请求失败' } }
        : { json: { offset: 0, limit: 20, total: 1, items: [{ ...standards[0], name: '旧请求结果' }] } })
    }, hasDelayed: () => delayed !== undefined }
}

test('16.c 名称与费用类型/状态组合，翻页沿用提交条件', async ({ page }) => {
  const { panel, input, queries } = await setup(page)
  await input.fill('  parking  ')
  await panel.locator('.el-select').nth(0).click()
  await page.getByRole('option', { name: '停车费', exact: true }).click()
  await panel.locator('.el-select').nth(1).click()
  await page.getByRole('option', { name: '启用', exact: true }).click()
  await input.press('Enter')
  await expect(panel.getByText('当前筛选共 25 项', { exact: true })).toBeVisible()
  expect(queries.at(-1)?.get('keyword')).toBe('parking')
  expect(queries.at(-1)?.get('feeType')).toBe('PARKING_FEE')
  expect(queries.at(-1)?.get('status')).toBe('ACTIVE')
  await input.fill('尚未提交')
  await panel.locator('.el-pager .number').filter({ hasText: /^2$/ }).click()
  await expect(panel.locator('.el-table__body tbody tr')).toHaveCount(5)
  expect(queries.at(-1)?.get('offset')).toBe('20')
  expect(queries.at(-1)?.get('keyword')).toBe('parking')
  await expect(panel.getByText('当前筛选共 25 项', { exact: true })).toBeVisible()
})

test('16.c 清空与重置回第一页，空结果明确显示', async ({ page }) => {
  const { panel, input, queries } = await setup(page)
  await input.fill('没有这个名称')
  await panel.getByRole('button', { name: '查询', exact: true }).click()
  await expect(panel.getByText('当前筛选共 0 项', { exact: true })).toBeVisible()
  await expect(panel.getByText(/没有.*收费标准|暂无.*收费标准/)).toBeVisible()
  await input.fill('Parking')
  await input.press('Enter')
  await expect(panel.getByText('当前筛选共 25 项', { exact: true })).toBeVisible()
  await panel.locator('.el-pager .number').filter({ hasText: /^2$/ }).click()
  await expect(panel.locator('.el-table__body tbody tr')).toHaveCount(5)
  await input.hover()
  await panel.locator('.el-input__clear').click()
  await expect(panel.getByText('当前筛选共 26 项', { exact: true })).toBeVisible()
  expect(queries.at(-1)?.get('offset')).toBe('0')
  expect(queries.at(-1)?.has('keyword')).toBe(false)
  await input.fill('合成物业费')
  await input.press('Enter')
  await expect(panel.getByText('当前筛选共 1 项', { exact: true })).toBeVisible()
  await panel.getByRole('button', { name: '重置', exact: true }).click()
  await expect(input).toHaveValue('')
  await expect(panel.getByText('当前筛选共 26 项', { exact: true })).toBeVisible()
})

test('16.c 失败不冒充空结果，重试沿用失败条件', async ({ page }) => {
  const { panel, input, queries, failOnce } = await setup(page)
  failOnce()
  await input.fill('Parking')
  await input.press('Enter')
  await expect(panel.getByRole('button', { name: '重试', exact: true })).toBeVisible()
  await expect(panel.getByText('当前筛选共 0 项', { exact: true })).toHaveCount(0)
  await expect(panel.getByText('合成Parking月费 1', { exact: true })).toHaveCount(0)
  await input.fill('合成物业费')
  await panel.getByRole('button', { name: '重试', exact: true }).click()
  await expect(panel.getByText('当前筛选共 25 项', { exact: true })).toBeVisible()
  expect(queries.at(-1)?.get('keyword')).toBe('Parking')
})

for (const fail of [false, true]) {
  test(`16.c 迟到${fail ? '失败' : '成功'}不能覆盖最新查询`, async ({ page }) => {
    const { panel, input, releaseDelayed, hasDelayed } = await setup(page)
    await input.fill('迟到')
    await input.press('Enter')
    await expect.poll(hasDelayed).toBe(true)
    await expect(panel.getByText('合成Parking月费 1', { exact: true })).toHaveCount(0)
    await input.fill('合成物业费')
    await input.press('Enter')
    await expect(panel.getByText('当前筛选共 1 项', { exact: true })).toBeVisible()
    await releaseDelayed(fail)
    await page.waitForLoadState('networkidle')
    await expect(panel.getByText('当前筛选共 1 项', { exact: true })).toBeVisible()
    await expect(panel.locator('.el-table').getByText('合成物业费', { exact: true })).toBeVisible()
    await expect(panel.getByText('旧请求结果', { exact: true })).toHaveCount(0)
    await expect(panel.getByRole('button', { name: '重试', exact: true })).toHaveCount(0)
  })
}
