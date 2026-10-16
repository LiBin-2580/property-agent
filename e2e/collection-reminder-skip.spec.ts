import { expect, test, type Page, type Route } from '@playwright/test'

// 27.b 真实 Vue 页面功能测试；API 为合成记录，权限/事务由 Java PostgreSQL 测试验证。
const TASK = 'cccccccc-0001-0000-0000-000000000001'
const REMINDER = 'ffffffff-0001-0000-0000-000000000001'
const BILL = '99999999-9999-9999-9999-999999999999'

async function setup(page: Page, role = 'ROLE-003') {
  let reminderStatus = 'PENDING'
  let failure = 0
  let detailReads = 0
  let hold = false
  let pending: Route | undefined
  const writes: unknown[] = []
  const record = () => ({ id: REMINDER, stage: 1, sequence: 1, scheduledDay: 1,
    templateId: 'COL_REMIND_V1_D1', status: reminderStatus, content: '合成计划提醒',
    channel: 'OWNER_WEB', createdAt: '2026-10-16T00:00:00Z', deliveryStatus: 'UNAVAILABLE',
    skipReason: reminderStatus === 'SKIPPED' ? '人工核对后跳过' : null })
  await page.route('**/api/v1/**', async route => {
    const path = new URL(route.request().url()).pathname
    if (path.endsWith('/auth/internal/me')) return route.fulfill({ json: {
      accountId: 'aaaaaaaa-0000-0000-0000-000000000001', username: 'synthetic-finance',
      displayName: '合成测试账号', roles: [role], tenantId: '11111111-1111-1111-1111-111111111111',
      communityId: '22222222-2222-2222-2222-222222222222',
    } })
    if (path.endsWith('/skip')) {
      writes.push(route.request().postDataJSON())
      if (hold) { pending = route; return }
      if (failure) {
        if (failure === 409) reminderStatus = 'SENT'
        return route.fulfill({ status: failure, contentType: 'application/problem+json',
          json: { type: 'urn:problem:synthetic', status: failure, code: failure === 409 ? 'STATE_CONFLICT' : 'INTERNAL_ERROR',
            title: '合成操作失败', detail: failure === 409 ? '提醒已发送，请刷新' : '合成服务故障' } })
      }
      reminderStatus = 'SKIPPED'
      return route.fulfill({ json: record() })
    }
    if (path.endsWith('/reminder-records')) return route.fulfill({ json: {
      offset: 0, limit: 20, total: 1, items: [record()], sentCount: reminderStatus === 'SENT' ? 1 : 0,
      failedCount: 0, retryCount: 0,
    } })
    if (path.endsWith(`/collection-tasks/${TASK}`)) {
      detailReads++
      return route.fulfill({ json: { id: TASK, billId: BILL, status: 'ACTIVE', currentStage: 1,
        version: '1', reminders: [record()], promises: [], disputes: [] } })
    }
    if (path.endsWith('/collection-tasks')) return route.fulfill({ json: {
      offset: 0, limit: 20, total: 1, items: [{ id: TASK, billId: BILL, billNo: 'SYNTHETIC-27B',
        unitName: '合成房屋', status: 'ACTIVE', createdAt: '2026-10-16T00:00:00Z' }],
    } })
    if (path.endsWith(`/bills/${BILL}`)) return route.fulfill({ json: {
      id: BILL, feeType: 'PROPERTY_FEE', amount: '100.00', paidAmount: '0.00', unpaidAmount: '100.00',
    } })
    return route.fulfill({ json: { offset: 0, limit: 20, total: 0, items: [],
      stageCounts: { day1To6: 0, day7To14: 0, day15To29: 0, day30Plus: 0 } } })
  })
  await page.goto('/admin/collection')
  await page.getByRole('button', { name: TASK, exact: true }).click()
  const drawer = page.locator('.el-drawer')
  await drawer.getByRole('tab', { name: '提醒记录', exact: true }).click()
  await expect(drawer.getByText('合成计划提醒', { exact: true })).toBeVisible()
  return { drawer, writes, fail: (status: number) => { failure = status },
    reads: () => detailReads, hold: () => { hold = true }, pending: () => pending,
    release: async () => { reminderStatus = 'SKIPPED'; await pending!.fulfill({ json: record() }) } }
}

async function confirmSkip(page: Page) {
  const prompt = page.locator('.el-message-box')
  await prompt.locator('input').fill('人工核对后跳过')
  await prompt.getByRole('button', { name: 'OK', exact: true }).click()
}

test('27.b 原因校验、取消、成功刷新及终态禁用', async ({ page }) => {
  const state = await setup(page)
  await state.drawer.getByRole('button', { name: '跳过', exact: true }).click()
  const prompt = page.locator('.el-message-box')
  await prompt.locator('input').fill('\uFEFF\u00A0')
  await prompt.getByRole('button', { name: 'OK', exact: true }).click()
  await expect(prompt.getByText('请输入原因', { exact: true })).toBeVisible()
  expect(state.writes).toHaveLength(0)
  await prompt.getByRole('button', { name: 'Cancel', exact: true }).click()
  await expect(prompt).toBeHidden()
  expect(state.writes).toHaveLength(0)
  await state.drawer.getByRole('button', { name: '跳过', exact: true }).click()
  await confirmSkip(page)
  await expect(page.getByText('提醒已跳过', { exact: true })).toBeVisible()
  await expect(state.drawer.getByText('已跳过', { exact: true })).toBeVisible()
  await expect(state.drawer.getByRole('button', { name: '跳过', exact: true })).toHaveCount(0)
  expect(state.writes).toEqual([{ reason: '人工核对后跳过' }])
  expect(state.reads()).toBe(2)
})

test('27.b 服务失败不报成功，状态冲突刷新真实现态', async ({ page }) => {
  const state = await setup(page)
  state.fail(500)
  await state.drawer.getByRole('button', { name: '跳过', exact: true }).click()
  await confirmSkip(page)
  await expect(page.getByText('系统繁忙，请稍后重试', { exact: true })).toBeVisible()
  await expect(page.getByText('提醒已跳过', { exact: true })).toHaveCount(0)
  expect(state.reads()).toBe(1)
  state.fail(409)
  await state.drawer.getByRole('button', { name: '跳过', exact: true }).click()
  await confirmSkip(page)
  await expect(page.getByText('当前状态不允许此操作', { exact: true })).toBeVisible()
  await expect(state.drawer.getByText('记录为已发送', { exact: true })).toBeVisible()
  await expect(state.drawer.getByRole('button', { name: '跳过', exact: true })).toHaveCount(0)
  expect(state.reads()).toBe(2)
})

test('27.b 请求中禁用重复点击，关闭后迟到写响应不重开详情', async ({ page }) => {
  const state = await setup(page)
  state.hold()
  await state.drawer.getByRole('button', { name: '跳过', exact: true }).click()
  await confirmSkip(page)
  await expect.poll(() => !!state.pending()).toBe(true)
  await expect(state.drawer.getByRole('button', { name: '跳过', exact: true })).toBeDisabled()
  expect(state.writes).toHaveLength(1)
  await state.drawer.locator('.el-drawer__close-btn').click()
  await state.release()
  await expect(state.drawer).toBeHidden()
  expect(state.reads()).toBe(1)
})

test('27.b 经理可查询但无跳过入口', async ({ page }) => {
  const { drawer, writes } = await setup(page, 'ROLE-001')
  await expect(drawer.getByRole('button', { name: '跳过', exact: true })).toHaveCount(0)
  expect(writes).toHaveLength(0)
})
