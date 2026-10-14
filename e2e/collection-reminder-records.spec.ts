import { expect, test, type Page, type Route } from '@playwright/test'

// 15.b 的真实 Vue 组件功能交互；所有 API 使用明确合成记录。
// PostgreSQL/授权由 Java 集成测试验证，本测试不提供外部送达证据。
const TASK = 'cccccccc-0001-0000-0000-000000000001'
const BILL = '99999999-9999-9999-9999-999999999999'
const records = [
  { id: 'ffffffff-0001-0000-0000-000000000001', sequence: 1, scheduledDay: 1, stage: 1,
    templateId: 'COL_REMIND_V1_D1', content: '合成提醒记录', status: 'SENT',
    channel: 'OWNER_WEB', createdAt: '2026-10-14T00:00:00Z', sentAt: '2026-10-14T00:01:00Z',
    skipReason: null, deliveryStatus: 'UNAVAILABLE' },
  { id: 'ffffffff-0002-0000-0000-000000000002', sequence: 7, scheduledDay: 7, stage: 7,
    templateId: 'COL_REMIND_V1_D7', content: '合成失败记录', status: 'FAILED',
    channel: 'OWNER_WEB', createdAt: '2026-10-13T00:00:00Z', sentAt: null,
    skipReason: '合成发送失败', deliveryStatus: 'UNAVAILABLE' },
]

async function setup(page: Page) {
  let failNext = false
  const queries: URLSearchParams[] = []
  await page.route('**/api/v1/**', async (route) => {
    const url = new URL(route.request().url())
    const path = url.pathname
    let data: unknown = { offset: 0, limit: 20, total: 0, items: [] }
    if (path.endsWith('/auth/internal/me')) {
      data = { accountId: 'aaaaaaaa-0000-0000-0000-000000000001', username: 'synthetic-finance',
        displayName: '合成财务', roles: ['ROLE-003'], tenantId: '11111111-1111-1111-1111-111111111111',
        communityId: '22222222-2222-2222-2222-222222222222' }
    } else if (path.endsWith('/reminder-records')) {
      queries.push(url.searchParams)
      if (failNext) {
        failNext = false
        return route.fulfill({ status: 503, contentType: 'application/problem+json',
          body: JSON.stringify({ status: 503, title: '不可用', detail: '合成查询故障', code: 'INFRASTRUCTURE_UNAVAILABLE' }) })
      }
      const status = url.searchParams.get('status')
      const items = records.filter((item) => !status || item.status === status)
      data = { offset: 0, limit: 20, total: items.length, items,
        sentCount: items.filter((item) => item.status === 'SENT').length,
        failedCount: items.filter((item) => item.status === 'FAILED').length, retryCount: 0 }
    } else if (path.endsWith(`/collection-tasks/${TASK}`)) {
      data = { id: TASK, billId: BILL, status: 'ACTIVE', currentStage: 7,
        createdAt: '2026-10-13T00:00:00Z', version: '1', reminders: records, promises: [], disputes: [] }
    } else if (path.endsWith('/collection-tasks')) {
      data = { offset: 0, limit: 20, total: 1, items: [{ id: TASK, billId: BILL, billNo: 'SYNTHETIC-15B',
        unitName: '合成房屋', status: 'ACTIVE', createdAt: '2026-10-13T00:00:00Z' }] }
    } else if (path.endsWith(`/bills/${BILL}`)) {
      data = { id: BILL, feeType: 'PROPERTY_FEE', dueDate: '2026-10-01',
        amount: '100.00', paidAmount: '0.00', unpaidAmount: '100.00' }
    } else if (path.endsWith('/billing/arrears')) {
      data = { offset: 0, limit: 20, total: 0, items: [], asOfDate: '2026-10-14',
        stageCounts: { day1To6: 0, day7To14: 0, day15To29: 0, day30Plus: 0 } }
    }
    return route.fulfill({ contentType: 'application/json', body: JSON.stringify(data) })
  })
  await page.goto('/admin/collection')
  await page.getByRole('button', { name: TASK, exact: true }).click()
  const drawer = page.locator('.el-drawer')
  await drawer.getByRole('tab', { name: '提醒记录', exact: true }).click()
  await expect(drawer.getByText('DAY_1', { exact: false })).toBeVisible()
  return { drawer, queries, failOnce: () => { failNext = true } }
}

test('15.b 展示真实发送语义、渠道和不可获取送达，筛选与重置接通 Client', async ({ page }) => {
  const { drawer, queries } = await setup(page)
  await expect(drawer.getByText('记录为已发送', { exact: true })).toBeVisible()
  await expect(drawer.getByText('计数来自当前系统状态', { exact: true })).toBeVisible()
  await expect(drawer.getByText('发送失败', { exact: true })).toBeVisible()
  await expect(drawer.getByText('OWNER_WEB', { exact: true })).toHaveCount(2)
  await expect(drawer.getByText('不可获取', { exact: true })).toHaveCount(2)
  await drawer.locator('.el-select').click()
  await page.getByRole('option', { name: '发送失败', exact: true }).click()
  await drawer.getByRole('button', { name: '查询', exact: true }).click()
  await expect.poll(() => queries.at(-1)?.get('status')).toBe('FAILED')
  await expect(drawer.getByText('OWNER_WEB', { exact: true })).toHaveCount(1)
  await drawer.getByRole('button', { name: '重置', exact: true }).click()
  await expect.poll(() => queries.at(-1)?.get('status')).toBeNull()
  await expect(drawer.getByText('OWNER_WEB', { exact: true })).toHaveCount(2)
})

test('15.b 查询失败清空旧记录，重试恢复；空状态筛选有独立空态', async ({ page }) => {
  const { drawer, failOnce } = await setup(page)
  failOnce()
  await drawer.getByRole('button', { name: '查询', exact: true }).click()
  await expect(drawer.getByRole('button', { name: '重试', exact: true })).toBeVisible()
  await expect(drawer.getByText('OWNER_WEB', { exact: true })).toHaveCount(0)
  await drawer.getByRole('button', { name: '重试', exact: true }).click()
  await expect(drawer.getByText('OWNER_WEB', { exact: true })).toHaveCount(2)
  await drawer.locator('.el-select').click()
  await page.getByRole('option', { name: '待重试', exact: true }).click()
  await drawer.getByRole('button', { name: '查询', exact: true }).click()
  await expect(drawer.getByText('当前筛选没有提醒记录', { exact: true })).toBeVisible()
  await expect(drawer.getByText('OWNER_WEB', { exact: true })).toHaveCount(0)
})

test('15.b 关闭详情后迟到的提醒响应不会回填，重新打开可重新查询', async ({ page }) => {
  const { drawer } = await setup(page)
  let pending: Route | undefined
  let held = false
  await page.route('**/reminder-records*', async (route) => {
    if (held) return route.fallback()
    held = true
    pending = route
  })
  await drawer.getByRole('button', { name: '查询', exact: true }).click()
  await expect.poll(() => pending !== undefined).toBe(true)
  await drawer.locator('.el-drawer__close-btn').click()
  await pending!.fulfill({ contentType: 'application/json', body: JSON.stringify({
    offset: 0, limit: 20, total: 1, items: [{ ...records[0], content: '迟到记录不可回填' }],
    sentCount: 1, failedCount: 0, retryCount: 0,
  }) })
  await expect(drawer).toBeHidden()
  await page.getByRole('button', { name: TASK, exact: true }).click()
  await drawer.getByRole('tab', { name: '提醒记录', exact: true }).click()
  await expect(drawer.getByText('OWNER_WEB', { exact: true })).toHaveCount(2)
  await expect(drawer.getByText('迟到记录不可回填', { exact: true })).toHaveCount(0)
})
