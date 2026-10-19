import { expect, test, type Page, type Route } from '@playwright/test'
import { mkdir, writeFile } from 'node:fs/promises'

// 27.d 真实 Vue 页面功能测试；API 返回合成数据，不证明 PostgreSQL/RLS 或真实消息送达。
const TASK_IDS = Array.from({ length: 21 }, (_, index) => `cccccccc-0001-0000-0000-${String(index + 1).padStart(12, '0')}`)
const BILL = '99999999-9999-9999-9999-999999999999'
const BATCH = 'bbbbbbbb-0001-0000-0000-000000000001'
const CHILD = 'bbbbbbbb-0002-0000-0000-000000000002'
const SUBMITTED = 'bbbbbbbb-0003-0000-0000-000000000003'

function summary(id = BATCH, status = 'COMPLETED') {
  return { id, status, counts: { total: 2, sent: 1, awaitingApproval: 0, skipped: 0, failed: 1, pending: 0 },
    createdAt: '2026-10-18T08:00:00Z', createdBy: 'synthetic-finance', parentBatchId: null, completedAt: '2026-10-18T08:01:00Z' }
}

function batch(id = BATCH, status = 'COMPLETED') {
  return { ...summary(id, status), items: [
    { taskId: TASK_IDS[0], stage: 7, status: 'SENT', reasonCode: null, reminderId: null, approvalId: null, messageId: 'synthetic-message', processedAt: '2026-10-18T08:00:01Z' },
    { taskId: TASK_IDS[1], stage: 30, status: 'FAILED', reasonCode: 'MESSAGE_NOT_CREATED', reminderId: null, approvalId: null, messageId: null, processedAt: '2026-10-18T08:00:02Z' },
  ] }
}

async function setup(page: Page, role = 'ROLE-003') {
  const submissions: Array<{ ids: string[]; key: string | undefined }> = []
  const retries: Array<{ url: string; key: string | undefined }> = []
  let abortFirstSubmit = false
  let heldDetail: Route | undefined
  let heldRetry: Route | undefined
  let holdNextDetail = false
  let holdNextRetry = false
  let submitBatchId = BATCH
  let submitBatchStatus = 'COMPLETED'
  let initialDetailStatus = 'COMPLETED'
  let pollSubmittedBatch = false
  let submittedDetailReads = 0
  let completeAfterPoll = false
  let includeApproval = false
  let detailReads = 0
  let listReads = 0
  let failNextRetry = false
  const taskOffsets: number[] = []
  await page.route('**/api/v1/**', async (route) => {
    const request = route.request()
    const url = new URL(request.url())
    const path = url.pathname
    if (path.endsWith('/auth/internal/me')) return route.fulfill({ json: {
      accountId: 'aaaaaaaa-0000-0000-0000-000000000001', username: 'synthetic-finance', displayName: '合成财务', roles: [role],
      tenantId: '11111111-1111-1111-1111-111111111111', communityId: '22222222-2222-2222-2222-222222222222',
    } })
    if (path.endsWith('/collection-reminder-batches') && request.method() === 'POST') {
      const body = request.postDataJSON() as { taskIds: string[] }
      submissions.push({ ids: body.taskIds, key: request.headers()['idempotency-key'] })
      if (abortFirstSubmit) { abortFirstSubmit = false; return route.abort('timedout') }
      const result = batch(submitBatchId, submitBatchStatus)
      result.counts.total = body.taskIds.length
      result.items = body.taskIds.map((taskId, index) => ({ taskId, stage: index === 0 ? 7 : 30,
        status: index === 0 ? 'SENT' : 'FAILED', reasonCode: index === 0 ? null : 'MESSAGE_NOT_CREATED',
        reminderId: null, approvalId: null, messageId: index === 0 ? 'synthetic-message' : null, processedAt: '2026-10-18T08:00:01Z' }))
      result.counts.sent = result.items.filter((item) => item.status === 'SENT').length
      result.counts.failed = result.items.filter((item) => item.status === 'FAILED').length
      return route.fulfill({ status: 202, json: result })
    }
    if (path.endsWith(`/collection-reminder-batches/${BATCH}/retry`)) {
      retries.push({ url: path, key: request.headers()['idempotency-key'] })
      if (failNextRetry) { failNextRetry = false; return route.abort('timedout') }
      if (holdNextRetry) { holdNextRetry = false; heldRetry = route; return }
      return route.fulfill({ status: 202, json: batch(CHILD) })
    }
    if (path.endsWith('/collection-reminder-batches') && request.method() === 'GET') {
      listReads++
      return route.fulfill({ json: [summary()] })
    }
    if (/\/collection-reminder-batches\/[^/]+$/.test(path)) {
      detailReads++
      if (holdNextDetail) { holdNextDetail = false; heldDetail = route; return }
      if (path.endsWith(`/${SUBMITTED}`) && pollSubmittedBatch) {
        submittedDetailReads++
        return route.fulfill({ json: batch(SUBMITTED, submittedDetailReads === 1 ? 'RUNNING' : 'COMPLETED') })
      }
      if (completeAfterPoll) return route.fulfill({ json: batch(BATCH, detailReads === 1 ? 'RUNNING' : 'COMPLETED') })
      const result = batch(path.split('/').pop() || BATCH, initialDetailStatus)
      if (includeApproval) {
        result.items.push({ taskId: TASK_IDS[2], stage: 30, status: 'AWAITING_APPROVAL', reasonCode: null,
          reminderId: null, approvalId: 'dddddddd-0001-0000-0000-000000000001', messageId: null, processedAt: null })
        result.counts.total++
        result.counts.awaitingApproval++
      }
      return route.fulfill({ json: result })
    }
    if (path.endsWith('/collection-tasks')) {
      const offset = Number(url.searchParams.get('offset') || 0)
      taskOffsets.push(offset)
      const items = TASK_IDS.slice(offset, offset + 20).map((id, index) => ({
        id, billId: BILL, billNo: `SYNTHETIC-${offset + index + 1}`, ownerName: '合成业主', unitName: `1-${offset + index + 1}`,
        status: offset === 0 && index === 1 ? 'PAUSED' : offset === 0 && index === 2 ? 'CANCELLED' : 'ACTIVE',
        currentStage: 7, createdAt: '2026-10-17T00:00:00Z',
      }))
      return route.fulfill({ json: { offset, limit: 20, total: TASK_IDS.length, items } })
    }
    if (path.endsWith(`/bills/${BILL}`)) return route.fulfill({ json: {
      id: BILL, feeType: 'PROPERTY_FEE', amount: '100.00', paidAmount: '0.00', unpaidAmount: '100.00', dueDate: '2026-10-01',
    } })
    return route.fulfill({ json: { offset: 0, limit: 20, total: 0, items: [], asOfDate: '2026-10-18',
      stageCounts: { days1To6: 0, days7To14: 0, days15To29: 0, days30Plus: 0 } } })
  })
  await page.goto('/admin/collection')
  return {
    submissions, retries,
    abortNextSubmit: () => { abortFirstSubmit = true },
    abortNextRetry: () => { failNextRetry = true },
    holdBatchDetail: () => { holdDetail = true },
    runBatchThenComplete: () => { completeAfterPoll = true },
    includeApprovalDetail: () => { includeApproval = true },
    holdBatchDetail: () => { holdNextDetail = true },
    holdRetryResponse: () => { holdNextRetry = true },
    heldRetry: () => heldRetry,
    releaseRetry: async () => { await heldRetry?.fulfill({ status: 202, json: batch(CHILD) }); heldRetry = undefined },
    setSubmitBatchId: (id: string) => { submitBatchId = id },
    setSubmitBatchStatus: (status: string) => { submitBatchStatus = status },
    setInitialDetailStatus: (status: string) => { initialDetailStatus = status },
    pollSubmittedBatch: () => { pollSubmittedBatch = true },
    submittedDetailReads: () => submittedDetailReads,
    heldDetail: () => heldDetail,
    releaseDetail: async () => { await heldDetail?.fulfill({ json: batch() }); heldDetail = undefined },
    detailReads: () => detailReads,
    listReads: () => listReads,
    taskOffsets,
  }
}

async function chooseTask(page: Page, taskId: string) {
  await page.locator('tr').filter({ hasText: taskId }).locator('.el-checkbox').click()
}

test('27.d 财务跨页明确选择、禁选不可操作任务、确认后提交并显示部分结果', async ({ page }) => {
  await page.setViewportSize({ width: 1440, height: 900 })
  const state = await setup(page)
  const table = page.locator('.el-tabs__content')
  await expect(table.getByText(TASK_IDS[1], { exact: true })).toBeVisible()
  const pausedRow = page.locator('tr').filter({ hasText: TASK_IDS[1] })
  await expect(pausedRow.locator('.el-checkbox__input')).toHaveClass(/is-disabled/)
  await chooseTask(page, TASK_IDS[0])
  await page.getByRole('tabpanel', { name: '催缴任务' }).getByRole('button', { name: 'Go to next page' }).click()
  await expect.poll(() => state.taskOffsets.at(-1)).toBe(20)
  await expect(page.getByRole('button', { name: TASK_IDS[20], exact: true })).toBeVisible()
  await chooseTask(page, TASK_IDS[20])
  await expect(page.getByText('已选 2 / 100 个任务')).toBeVisible()
  await page.getByRole('button', { name: '确认批量触达' }).click()
  const confirm = page.locator('.el-message-box')
  await expect(confirm).toContainText('OWNER_WEB')
  await expect(confirm).toContainText('30 天任务只创建催缴函草稿')
  await confirm.getByRole('button', { name: '确认提交' }).click()
  await expect(page.getByRole('region', { name: '批量触达结果' })).toBeVisible()
  await expect(page.getByText('已创建站内消息', { exact: true })).toBeVisible()
  await expect(page.getByText('未创建站内消息，请核对对应房屋对话后重试', { exact: true })).toBeVisible()
  expect(state.submissions).toHaveLength(1)
  expect(state.submissions[0].ids).toEqual([TASK_IDS[0], TASK_IDS[20]].sort())
  await mkdir('temp/P016-B05-27d', { recursive: true })
  await page.screenshot({ path: 'temp/P016-B05-27d/collection-batch-1440x900.png', fullPage: true })
  await page.setViewportSize({ width: 390, height: 844 })
  const navigationOverlay = page.locator('.admin-menu-overlay')
  if (await navigationOverlay.isVisible()) {
    await navigationOverlay.click({ position: { x: 300, y: 100 } })
    await expect(navigationOverlay).toHaveCount(0)
  }
  const aside = page.locator('.admin-aside')
  await expect(aside).not.toHaveClass(/is-open/)
  try {
    await expect.poll(async () => {
      const box = await aside.boundingBox()
      return box ? box.x + box.width : null
    }).toBeLessThanOrEqual(0)
  } catch (error) {
    const diagnostics = await aside.evaluate((element) => {
      const style = getComputedStyle(element)
      return {
        width: style.width,
        transform: style.transform,
        isOpen: element.classList.contains('is-open'),
        rect: element.getBoundingClientRect().toJSON(),
        bodyClientWidth: document.body.clientWidth,
        documentClientWidth: document.documentElement.clientWidth,
        viewport: { width: innerWidth, height: innerHeight },
      }
    })
    await writeFile('temp/P016-B05-27d/mobile-aside-diagnostics.json', JSON.stringify(diagnostics, null, 2))
    throw error
  }
  await expect(page.getByRole('region', { name: '催缴批量触达' })).toBeVisible()
  const refreshBatch = page.getByRole('button', { name: '刷新批次' })
  await refreshBatch.click({ trial: true })
  await page.screenshot({ path: 'temp/P016-B05-27d/collection-batch-mobile.png', fullPage: true, animations: 'disabled' })
})

test('27.d 非财务角色看不到批次操作且不会读取批次 API', async ({ page }) => {
  const state = await setup(page, 'ROLE-001')
  await expect(page.getByRole('region', { name: '催缴批量触达' })).toHaveCount(0)
  await expect(page.getByRole('button', { name: '确认批量触达' })).toHaveCount(0)
  expect(state.listReads()).toBe(0)
})

test('27.d 网络结果不明沿用幂等键；最近批次恢复、失败项重试生成新批', async ({ page }) => {
  const state = await setup(page)
  state.abortNextSubmit()
  await chooseTask(page, TASK_IDS[0])
  await page.getByRole('button', { name: '确认批量触达' }).click()
  await page.locator('.el-message-box').getByRole('button', { name: '确认提交' }).click()
  await expect(page.getByText('上次请求结果待确认', { exact: true })).toBeVisible()
  await chooseTask(page, TASK_IDS[3])
  await page.getByRole('button', { name: '安全重试原请求' }).click()
  await expect(page.locator('.el-message-box')).toBeHidden()
  expect(state.submissions).toHaveLength(2)
  expect(state.submissions[0].ids).toEqual([TASK_IDS[0]])
  expect(state.submissions[1].ids).toEqual([TASK_IDS[0]])
  expect(state.submissions[0].key).toBeTruthy()
  expect(state.submissions[1].key).toBe(state.submissions[0].key)
  await expect(page.getByText('已选 2 / 100 个任务')).toBeVisible()
  await page.getByRole('button', { name: `查看批次 ${BATCH}` }).click()
  await expect(page.getByRole('region', { name: '批量触达结果' })).toBeVisible()
  state.abortNextRetry()
  await page.getByRole('button', { name: '仅重试失败/中断项' }).click()
  await expect(page.getByRole('button', { name: '安全重试原重试请求' })).toBeVisible()
  expect(state.retries).toHaveLength(1)
  await page.getByRole('button', { name: '安全重试原重试请求' }).click()
  await expect(page.locator('.batch-detail')).toContainText(CHILD)
  expect(state.retries).toHaveLength(2)
  expect(state.retries[0].url).toContain(`${BATCH}/retry`)
  expect(state.retries[0].key).toBeTruthy()
  expect(state.retries[1].key).toBe(state.retries[0].key)
})

test('27.d 详情迟到响应在离开页面后不回填', async ({ page }) => {
  const state = await setup(page)
  state.holdBatchDetail()
  await page.getByRole('button', { name: `查看批次 ${BATCH}` }).click()
  await expect.poll(() => !!state.heldDetail()).toBe(true)
  await page.goto('/admin')
  await state.releaseDetail()
  await expect(page.getByRole('region', { name: '批量触达结果' })).toHaveCount(0)
})

test('27.d 成功提交的新批次不被旧详情迟到响应覆盖', async ({ page }) => {
  const state = await setup(page)
  await page.getByRole('button', { name: `查看批次 ${BATCH}` }).click()
  await expect(page.locator('.batch-detail')).toContainText(BATCH)
  state.holdBatchDetail()
  await page.getByRole('button', { name: '刷新此批次' }).click()
  await expect.poll(() => !!state.heldDetail()).toBe(true)
  state.setSubmitBatchId(SUBMITTED)
  await chooseTask(page, TASK_IDS[0])
  await page.getByRole('button', { name: '确认批量触达' }).click()
  await page.locator('.el-message-box').getByRole('button', { name: '确认提交' }).click()
  await expect(page.locator('.batch-detail')).toContainText(SUBMITTED)
  const refreshButton = page.getByRole('button', { name: '刷新批次' })
  await expect(refreshButton).not.toHaveClass(/is-loading/)
  await refreshButton.click({ trial: true })
  await state.releaseDetail()
  await expect(page.locator('.batch-detail')).toContainText(SUBMITTED)
  await expect(page.locator('.batch-detail')).not.toContainText(BATCH)
})

test('27.d 成功重试的新批次不被旧详情迟到响应覆盖', async ({ page }) => {
  const state = await setup(page)
  await page.getByRole('button', { name: `查看批次 ${BATCH}` }).click()
  await expect(page.locator('.batch-detail')).toContainText(BATCH)
  state.holdRetryResponse()
  await page.getByRole('button', { name: '仅重试失败/中断项' }).click()
  await expect.poll(() => !!state.heldRetry()).toBe(true)
  state.holdBatchDetail()
  await page.getByRole('button', { name: '刷新此批次' }).click()
  await expect.poll(() => !!state.heldDetail()).toBe(true)
  await state.releaseRetry()
  await expect(page.locator('.batch-detail')).toContainText(CHILD)
  const refreshButton = page.getByRole('button', { name: '刷新批次' })
  await expect(refreshButton).not.toHaveClass(/is-loading/)
  await refreshButton.click({ trial: true })
  await state.releaseDetail()
  await expect(page.locator('.batch-detail')).toContainText(CHILD)
  await expect(page.locator('.batch-detail')).not.toContainText(BATCH)
})

test('27.d 同为处理中时新受理批次仍重启轮询', async ({ page }) => {
  const state = await setup(page)
  state.setInitialDetailStatus('RUNNING')
  await page.getByRole('button', { name: `查看批次 ${BATCH}` }).click()
  await expect(page.locator('.batch-detail')).toContainText('处理中')
  state.setSubmitBatchId(SUBMITTED)
  state.setSubmitBatchStatus('RUNNING')
  state.pollSubmittedBatch()
  await chooseTask(page, TASK_IDS[0])
  await page.getByRole('button', { name: '确认批量触达' }).click()
  await page.locator('.el-message-box').getByRole('button', { name: '确认提交' }).click()
  await expect(page.locator('.batch-detail')).toContainText(SUBMITTED)
  await expect(page.locator('.batch-detail')).toContainText('处理中')
  await expect.poll(() => state.submittedDetailReads(), { timeout: 6000 }).toBeGreaterThan(0)
})

test('27.d 待审批结果可导航到现有审批队列', async ({ page }) => {
  const state = await setup(page)
  state.includeApprovalDetail()
  await page.getByRole('button', { name: `查看批次 ${BATCH}` }).click()
  await page.getByRole('button', { name: '查看审批' }).click()
  await expect(page).toHaveURL(/\/admin\/approvals$/)
})

test('27.d 运行中的批次定时刷新，1440 和窄屏下批次区仍可见', async ({ page }) => {
  await page.setViewportSize({ width: 1440, height: 900 })
  const state = await setup(page)
  state.runBatchThenComplete()
  const summaryButton = page.getByRole('button', { name: `查看批次 ${BATCH}` })
  await summaryButton.focus()
  await page.keyboard.press('Enter')
  await expect(page.getByText('处理中', { exact: true })).toBeVisible()
  await expect.poll(() => state.detailReads(), { timeout: 6000 }).toBeGreaterThanOrEqual(2)
  await expect(page.getByRole('region', { name: '批量触达结果' }).getByText('已处理', { exact: true })).toBeVisible()
  await page.setViewportSize({ width: 390, height: 844 })
  await expect(page.getByRole('region', { name: '催缴批量触达' })).toBeVisible()
})
