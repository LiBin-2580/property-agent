import { expect, test, type Page } from '@playwright/test'

const base = '/api/v1/staff-assistant/finance-chat'
const turnId = '00000000-0000-4000-8000-000000000031'
const staff = { accountId: 'finance', tenantId: 'demo', communityId: 'demo', roles: ['ROLE-003'], username: 'finance', displayName: '财务' }
const context = { sessionContext: 'login', enabled: true, canQuery: true, canStartLoop: true, catalogAvailable: true,
  loopEnabled: true, conversationEnabled: true, historyEnabled: true, historyEgressEnabled: true, turnInsightsEnabled: true }
const trace = {
  turnId, modelId: 'deepseek-v4-pro', modelCalls: 3,
  calls: [
    { callNo: 1, modelId: 'deepseek-flash', promptVersion: 'staff-query-loop-summary-v1', purpose: 'SUMMARY', startedOffsetMs: 0,
      latencyMs: 120, inputTokens: 150, outputTokens: 22, estimatedCostMicrosCny: 160, invalidOutput: false },
    { callNo: 2, modelId: 'deepseek-v4-pro', promptVersion: 'staff-query-loop-v1', latencyMs: 68, invalidOutput: false },
  ],
  steps: [{ stepNo: 1, toolId: 'fin.bills.unpaid_query', status: 'OK', durationMs: 45, startedOffsetMs: 170,
    promptVersion: 'staff-query-loop-v1', argsDigest: 'a'.repeat(64) }],
}

async function ask(page: Page) {
  await page.goto('/admin/assistant/chat')
  await page.getByRole('textbox', { name: '问题', exact: true }).fill('查询三月账单')
  await page.getByRole('button', { name: '发送', exact: true }).click()
  await expect(page.getByText('已查到三月账单。')).toBeVisible()
}

test('显示真实时间线与缺失用量，反馈失败可重试且没有新查询', async ({ page }) => {
  let submits = 0
  const feedback: unknown[] = []
  await page.route('**/api/v1/**', async route => {
    const req = route.request()
    const path = new URL(req.url()).pathname
    if (path.endsWith('/auth/internal/me')) return route.fulfill({ json: staff })
    if (path === base + '/context') return route.fulfill({ json: context })
    if (path === base + '/turns' && req.method() === 'POST') {
      submits++
      return route.fulfill({ json: { turnId, conversationId: turnId, status: 'SUCCEEDED', canRetry: false, answer: '已查到三月账单。' } })
    }
    if (path === base + '/turns/' + turnId + '/trace') {
      expect(req.headers()['x-expected-staff-session']).toBe('login')
      expect(req.headers()['x-expected-overview-scope']).toBeTruthy()
      return route.fulfill({ json: trace })
    }
    if (path === base + '/turns/' + turnId + '/feedback') {
      expect(req.headers()['x-expected-staff-session']).toBe('login')
      feedback.push(req.postDataJSON())
      return feedback.length === 1
        ? route.fulfill({ status: 503, contentType: 'application/problem+json',
          json: { type: 'about:blank', title: 'Service Unavailable', status: 503, detail: '反馈暂时不可用。' } })
        : route.fulfill({ status: 204 })
    }
    return route.fulfill({ json: {} })
  })
  await ask(page)
  await page.getByRole('button', { name: '执行时间线', exact: true }).click()
  const panel = page.getByRole('region', { name: '执行时间线' })
  await expect(panel.getByText('摘要模型 · deepseek-flash')).toBeVisible()
  await expect(panel.getByText('170 ms 起 · 45 ms')).toBeVisible()
  await expect(panel.getByText('起点未记录 · 68 ms')).toBeVisible()
  await expect(panel.getByText(/费用估算.*部分调用未记录/)).toBeVisible()
  await expect(panel.getByText(/模型调用尝试 3 次/)).toBeVisible()
  await expect(panel.getByText(/已记录 2 次调用/)).toBeVisible()
  await expect(panel.getByText('a'.repeat(64))).toHaveCount(0)
  await page.getByRole('group', { name: '快捷评价' }).getByRole('button', { name: '需改进', exact: true }).click()
  const feedbackPanel = page.getByRole('region', { name: '答复反馈' })
  const reason = feedbackPanel.getByRole('textbox', { name: '反馈原因（可选）' })
  await reason.fill('希望说明统计口径')
  await feedbackPanel.getByRole('button', { name: '保存反馈' }).click()
  await expect(feedbackPanel.getByRole('alert')).toContainText('反馈暂时不可用')
  await expect(reason).toHaveValue('希望说明统计口径')
  await feedbackPanel.getByRole('button', { name: '保存反馈' }).click()
  await expect(feedbackPanel.getByText('已保存反馈。')).toBeVisible()
  expect(feedback).toEqual(Array(2).fill({ helpful: false, reason: '希望说明统计口径' }))
  expect(submits).toBe(1)
})

test('收到时间线后再次核对登录，会话变化时旧轨迹不会显示', async ({ page }) => {
  let changed = false
  let loaded = 0
  await page.route('**/api/v1/**', async route => {
    const req = route.request()
    const path = new URL(req.url()).pathname
    if (path.endsWith('/auth/internal/me')) return route.fulfill({ json: staff })
    if (path === base + '/context') return route.fulfill({ json: { ...context, sessionContext: changed ? 'other-login' : 'login' } })
    if (path === base + '/turns' && req.method() === 'POST') {
      return route.fulfill({ json: { turnId, conversationId: turnId, status: 'SUCCEEDED', canRetry: false, answer: '已查到三月账单。' } })
    }
    if (path.endsWith('/trace')) {
      loaded++
      changed = true
      return route.fulfill({ json: trace })
    }
    return route.fulfill({ json: {} })
  })
  await ask(page)
  await page.getByRole('button', { name: '执行时间线', exact: true }).click()
  await expect.poll(() => loaded).toBe(1)
  await expect(page.getByText('已查到三月账单。')).toHaveCount(0)
  await expect(page.getByRole('region', { name: '执行时间线' })).toHaveCount(0)
  await expect(page.getByText('摘要模型 · deepseek-flash')).toHaveCount(0)
})

test('同一会话的实时角色改变后，不能继续显示旧角色轨迹与反馈', async ({ page }) => {
  let roleScopeRevision = 'b'.repeat(64)
  await page.clock.install()
  await page.route('**/api/v1/**', async route => {
    const req = route.request()
    const path = new URL(req.url()).pathname
    if (path.endsWith('/auth/internal/me')) return route.fulfill({ json: staff })
    if (path === base + '/context') return route.fulfill({ json: { ...context, roleScopeRevision } })
    if (path === base + '/turns' && req.method() === 'POST') {
      return route.fulfill({ json: { turnId, conversationId: turnId, status: 'SUCCEEDED', canRetry: false, answer: '已查到三月账单。' } })
    }
    if (path.endsWith('/trace')) {
      return route.fulfill({ json: { ...trace, feedback: { helpful: true, reason: '旧角色保存的反馈' } } })
    }
    return route.fulfill({ json: {} })
  })
  await ask(page)
  await page.getByRole('group', { name: '快捷评价' }).getByRole('button', { name: '有用', exact: true }).click()
  await expect(page.getByRole('textbox', { name: '反馈原因（可选）' })).toHaveValue('旧角色保存的反馈')
  roleScopeRevision = 'c'.repeat(64)
  await page.clock.fastForward(21000)
  await expect(page.getByText('已查到三月账单。')).toHaveCount(0)
  await expect(page.getByRole('region', { name: '答复反馈' })).toHaveCount(0)
})
