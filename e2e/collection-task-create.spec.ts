import { expect, test, type Page } from '@playwright/test'

// 27.c 真实 Vue 页面功能测试；API 为合成记录，权限/RLS/并发由 Java PostgreSQL 测试验证。
const TASK = 'cccccccc-0001-0000-0000-000000000001'
const CREATED_TASK = 'cccccccc-0002-0000-0000-000000000002'
const BILL = '99999999-9999-9999-9999-999999999999'

type CreateMode = 'success' | 'conflict' | 'failure' | 'method-not-allowed'

async function setup(page: Page, role = 'ROLE-003', mode: CreateMode = 'success') {
  const writes: { body: unknown; idempotencyKey: string | undefined }[] = []
  let currentMode = mode
  let taskCreated = false
  let createdCount = 0

  const task = (id: string, source: string) => ({
    id, billId: BILL, billNo: 'SYN-27C', unitName: '合成房屋', ownerName: '合成业主',
    status: 'ACTIVE', source, createdAt: '2026-10-16T00:00:00Z', version: '1',
  })

  await page.route('**/api/v1/**', async route => {
    const path = new URL(route.request().url()).pathname
    const method = route.request().method()
    if (path.endsWith('/auth/internal/me')) return route.fulfill({ json: {
      accountId: 'aaaaaaaa-0000-0000-0000-000000000001', username: 'synthetic-finance',
      displayName: '合成测试账号', roles: [role], tenantId: '11111111-1111-1111-1111-111111111111',
      communityId: '22222222-2222-2222-2222-222222222222',
    } })
    if (path.endsWith('/billing/arrears')) return route.fulfill({ json: {
      offset: 0, limit: 20, total: 1, asOfDate: '2026-10-16',
      stageCounts: { days1To6: 0, days7To14: 0, days15To29: 1, days30Plus: 0 },
      items: [{ billId: BILL, billNo: 'SYN-27C', unitName: '合成房屋', ownerName: '合成业主',
        feeType: 'PROPERTY_FEE', dueDate: '2026-01-15', unpaidAmount: '100.00', arrearsDays: 30 }],
    } })
    if (path.endsWith('/collection-tasks') && method === 'POST') {
      writes.push({ body: route.request().postDataJSON(),
        idempotencyKey: route.request().headers()['idempotency-key'] })
      if (currentMode === 'conflict') {
        return route.fulfill({ status: 409, contentType: 'application/problem+json',
          json: { type: 'urn:problem:synthetic', status: 409, code: 'STATE_CONFLICT',
            title: '状态冲突', detail: '该账单已存在有效催缴任务' } })
      }
      if (currentMode === 'failure') {
        return route.fulfill({ status: 500, contentType: 'application/problem+json',
          json: { type: 'urn:problem:synthetic', status: 500, code: 'INTERNAL_ERROR',
            title: '合成服务故障', detail: '合成服务故障' } })
      }
      if (currentMode === 'method-not-allowed') {
        // 旧后端未部署该端点时的典型响应：Spring 默认错误体，非 Problem Details
        return route.fulfill({ status: 405, contentType: 'application/json',
          json: { timestamp: '2026-10-16T00:00:00Z', status: 405, error: 'Method Not Allowed', path: '/api/v1/collection-tasks' } })
      }
      taskCreated = true
      createdCount++
      return route.fulfill({ status: 201, json: task(CREATED_TASK, 'MANUAL') })
    }
    if (path.endsWith('/collection-tasks')) return route.fulfill({ json: {
      offset: 0, limit: 20, total: 1,
      items: [task(TASK, 'SCAN'), ...(taskCreated ? [task(CREATED_TASK, 'MANUAL')] : [])],
    } })
    if (/\/collection-tasks\/[0-9a-f-]{36}$/.test(path)) return route.fulfill({ json: {
      id: CREATED_TASK, billId: BILL, status: 'ACTIVE', source: 'MANUAL', currentStage: 0,
      version: '1', reminders: [], promises: [], disputes: [],
    } })
    if (path.endsWith(`/bills/${BILL}`)) return route.fulfill({ json: {
      id: BILL, feeType: 'PROPERTY_FEE', amount: '100.00', paidAmount: '0.00', unpaidAmount: '100.00',
      dueDate: '2026-01-15',
    } })
    return route.fulfill({ json: { offset: 0, limit: 20, total: 0, items: [] } })
  })

  await page.goto('/admin/collection')
  await page.getByRole('tab', { name: '欠费清单', exact: true }).click()
  await expect(page.getByRole('cell', { name: '合成业主', exact: true })).toBeVisible()
  return { writes, creates: () => createdCount, setMode: (next: CreateMode) => { currentMode = next } }
}

async function openCreateDialog(page: Page) {
  await page.getByRole('button', { name: '建催缴任务', exact: true }).click()
  const dialog = page.locator('.el-dialog')
  await expect(dialog.getByText('新建催缴任务', { exact: true })).toBeVisible()
  return dialog
}

test('27.c 从欠费清单创建催缴任务并刷新', async ({ page }) => {
  const state = await setup(page)
  const dialog = await openCreateDialog(page)
  await expect(dialog.getByText('SYN-27C', { exact: true })).toBeVisible()
  await dialog.getByRole('button', { name: '创建催缴任务', exact: true }).click()
  await expect(page.getByText('催缴任务已创建', { exact: true })).toBeVisible()
  await expect(page.locator('.el-dialog')).toBeHidden()
  expect(state.writes).toEqual([{ body: { billId: BILL }, idempotencyKey: expect.any(String) }])
  // 创建后打开详情并展示来源
  await expect(page.locator('.el-drawer').getByText('人工创建', { exact: true })).toBeVisible()
})

test('27.c 已有有效任务时提示冲突并刷新', async ({ page }) => {
  const state = await setup(page, 'ROLE-003', 'conflict')
  const dialog = await openCreateDialog(page)
  await dialog.getByRole('button', { name: '创建催缴任务', exact: true }).click()
  await expect(page.getByText('该账单已存在有效催缴任务', { exact: true })).toBeVisible()
  await expect(page.getByText('催缴任务已创建', { exact: true })).toHaveCount(0)
  expect(state.writes).toHaveLength(1)
  await expect(page.locator('.el-dialog')).toBeHidden()
})

test('27.c 服务失败保留弹窗并可重试', async ({ page }) => {
  const state = await setup(page, 'ROLE-003', 'failure')
  const dialog = await openCreateDialog(page)
  await dialog.getByRole('button', { name: '创建催缴任务', exact: true }).click()
  await expect(dialog.getByText('系统繁忙，请稍后重试', { exact: true })).toBeVisible()
  await expect(dialog).toBeVisible()
  // 同一账单重试复用稳定幂等键
  state.setMode('success')
  await dialog.getByRole('button', { name: '创建催缴任务', exact: true }).click()
  await expect(page.getByText('催缴任务已创建', { exact: true })).toBeVisible()
  expect(state.writes).toHaveLength(2)
  expect(state.writes[1].idempotencyKey).toBe(state.writes[0].idempotencyKey)
})

test('27.c 非 Problem Details 失败也要显示 HTTP 状态', async ({ page }) => {
  const state = await setup(page, 'ROLE-003', 'method-not-allowed')
  const dialog = await openCreateDialog(page)
  await dialog.getByRole('button', { name: '创建催缴任务', exact: true }).click()
  // 旧后端 405 时不再只剩“创建催缴任务失败”，而是能看出 HTTP 405
  await expect(dialog.getByText('创建催缴任务失败（HTTP 405）', { exact: true })).toBeVisible()
  await expect(dialog).toBeVisible()
  expect(state.writes).toHaveLength(1)
})

test('27.c 经理无建催缴任务入口', async ({ page }) => {
  const state = await setup(page, 'ROLE-001')
  await expect(page.getByRole('button', { name: '建催缴任务', exact: true })).toHaveCount(0)
  await expect(page.getByRole('button', { name: '新建催缴任务', exact: true })).toHaveCount(0)
  expect(state.writes).toHaveLength(0)
})

test('27.c 页面级入口可从欠费清单选择账单创建', async ({ page }) => {
  const state = await setup(page)
  await page.getByRole('button', { name: '新建催缴任务', exact: true }).click()
  const dialog = page.locator('.el-dialog')
  await expect(dialog.getByText('选择一张已逾期且仍有未缴余额的账单；未逾期、已缴清或无主要缴费责任人的账单不会出现在此列表。', { exact: true })).toBeVisible()
  await expect(dialog.getByRole('cell', { name: 'SYN-27C', exact: true })).toBeVisible()
  await dialog.getByRole('button', { name: '选择', exact: true }).click()
  await expect(dialog.getByText('¥ 100.00', { exact: true })).toBeVisible()
  await dialog.getByRole('button', { name: '创建催缴任务', exact: true }).click()
  await expect(page.getByText('催缴任务已创建', { exact: true })).toBeVisible()
  expect(state.writes).toEqual([{ body: { billId: BILL }, idempotencyKey: expect.any(String) }])
})

test('27.c 重复提交同一账单由后端 409 判定', async ({ page }) => {
  const state = await setup(page)
  await openCreateDialog(page)
  await page.locator('.el-dialog').getByRole('button', { name: '创建催缴任务', exact: true }).click()
  await expect(page.getByText('催缴任务已创建', { exact: true })).toBeVisible()
  // 关闭创建后自动打开的详情，再次对同一账单提交：服务端返回冲突时不重复创建
  await page.locator('.el-drawer__close-btn').click()
  await expect(page.locator('.el-drawer')).toBeHidden()
  state.setMode('conflict')
  await openCreateDialog(page)
  await page.locator('.el-dialog').getByRole('button', { name: '创建催缴任务', exact: true }).click()
  await expect(page.getByText('该账单已存在有效催缴任务', { exact: true })).toBeVisible()
  expect(state.writes).toHaveLength(2)
  // 冲突不得重复创建：仅首次请求返回 201
  expect(state.creates()).toBe(1)
})
