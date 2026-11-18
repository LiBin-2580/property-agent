import { expect, test, type Page, type Route } from '@playwright/test'

const actor = {
  accountId: 'aaaaaaaa-0000-0000-0000-000000000001',
  username: 'synthetic-manager',
  displayName: '合成经理',
  roles: ['ROLE-001'],
  tenantId: '11111111-1111-1111-1111-111111111111',
  communityId: '22222222-2222-2222-2222-222222222222',
}
const observedAt = '2026-11-16T08:00:00Z'
const runtimeDays = Array.from({ length: 7 }, (_, index) => ({ date: `2026-11-${10 + index}`, count: 0 }))
const emptyPage = { items: [], total: 0, offset: 0, limit: 20 }

function problem(route: Route, status: number, code: string) {
  return route.fulfill({ status, contentType: 'application/problem+json', json: {
    type: 'about:blank', title: code, status, code,
  } })
}

async function mockAdmin(page: Page, handlers: Record<string, (route: Route) => unknown>) {
  await page.route('**/api/v1/**', async (route) => {
    const path = new URL(route.request().url()).pathname.replace(/^\/api\/v1/, '')
    if (path in handlers) {
      await handlers[path]!(route)
    } else if (path === '/auth/internal/me') {
      await route.fulfill({ json: actor })
    } else if (path === '/dashboard/summary') {
      await route.fulfill({ json: {
        pendingWorkItems: 0, overdueWorkOrders: 0, pendingApprovals: 0, activeDisputes: 0,
        pausedAgents: [], arrearsSummary: { count: 0, amount: '0.00' },
      } })
    } else {
      await route.fulfill({ json: emptyPage })
    }
  })
}

test('Runtime 概览请求超时后恢复轮询，短暂失败保留上次采样', async ({ page }) => {
  await page.clock.install()
  let requests = 0
  let firstRequest: Route | undefined
  await mockAdmin(page, {
    '/agent-controls/runtime-overview': (route) => {
      requests++
      if (requests === 1) {
        firstRequest = route
        return
      }
      if (requests === 3) return problem(route, 503, 'INFRASTRUCTURE_UNAVAILABLE')
      return route.fulfill({ json: {
        availability: 'AVAILABLE', alerts: [],
        thresholds: { failureWindowMinutes: 10, failureCountThreshold: 3, runningAgeSeconds: 100 },
        snapshot: {
          observedAt, agentTypes: ['WORK_ORDER'], dailyRuns: runtimeDays,
          activeRuns: { queued: 2, running: 1, waitingApproval: 0, waitingHuman: 0 },
          recentFailures: 0, longRunning: 0,
        },
      } })
    },
  })

  await page.goto('/admin/agent-controls')
  const overview = page.getByRole('region', { name: 'Runtime 运行概览' })
  await expect(overview.getByRole('status')).toContainText('正在读取 Runtime 状态')
  await expect.poll(() => requests).toBe(1)
  await page.clock.runFor(15_001)
  await expect(overview.getByText('Runtime 数据暂不可用', { exact: true })).toBeVisible({ timeout: 3000 })
  await expect(overview.getByRole('button', { name: '刷新', exact: true })).toBeEnabled()

  await page.clock.runFor(15_000)
  await expect(overview.getByRole('heading', { name: '阈值告警' })).toBeVisible()
  expect(requests).toBe(2)
  await firstRequest?.abort().catch(() => {})

  await overview.getByRole('button', { name: '刷新', exact: true }).click()
  await expect(overview.getByText('Runtime 刷新失败', { exact: true })).toBeVisible()
  await expect(overview.getByRole('heading', { name: '阈值告警' })).toBeVisible()
  await expect(overview.locator('time').first()).toHaveAttribute('datetime', observedAt)
  expect(requests).toBe(3)
})

test('运营概览区分首次失败、保留快照和权限撤销', async ({ page }) => {
  let requests = 0
  await mockAdmin(page, {
    '/dashboard/operations': (route) => {
      requests++
      if (requests === 1 || requests === 3) return problem(route, 503, 'INFRASTRUCTURE_UNAVAILABLE')
      if (requests === 4) return problem(route, 403, 'FORBIDDEN')
      return route.fulfill({ json: {
        asOf: observedAt, health: 'NO_ALERT',
        facts: [{ metric: 'OVERDUE_WORK_ORDERS', count: 8 }],
        activity: { status: 'AVAILABLE', items: [] },
      } })
    },
  })

  await page.goto('/admin')
  const overview = page.getByRole('region', { name: '运营概览', exact: true })
  const refresh = overview.getByRole('button', { name: '刷新概览' })
  await expect(overview.getByRole('alert')).toContainText('运营概览暂不可用')
  await refresh.click()
  await expect(overview.getByRole('heading', { name: '事实摘要' })).toBeVisible()
  await refresh.click()
  await expect(overview.getByRole('alert')).toContainText('以下为上次更新的数据')
  await expect(overview.getByRole('heading', { name: '事实摘要' })).toBeVisible()
  await expect(overview.locator('time').first()).toHaveAttribute('datetime', observedAt)
  await refresh.click()
  await expect(overview.getByRole('alert')).toContainText('运营概览暂不可用')
  await expect(overview.getByRole('heading', { name: '事实摘要' })).toHaveCount(0)
})

test('审批列表区分参数、权限和可重试的服务错误', async ({ page }) => {
  let requests = 0
  await mockAdmin(page, {
    '/approval-requests': (route) => {
      requests++
      if (requests === 1) return problem(route, 400, 'VALIDATION_FAILED')
      if (requests === 2) return problem(route, 403, 'FORBIDDEN')
      if (requests === 3) return problem(route, 503, 'INFRASTRUCTURE_UNAVAILABLE')
      return route.fulfill({ json: { ...emptyPage, riskCounts: { L1: 0, L2: 0, L3: 0 } } })
    },
  })

  await page.goto('/admin/approvals')
  const list = page.getByRole('region', { name: '审批列表' })
  const alert = list.getByRole('alert')
  const submit = list.getByRole('button', { name: '筛选', exact: true })
  const retry = alert.getByRole('button', { name: '重试' })
  await expect(alert).toContainText('输入校验失败')
  await expect(retry).toHaveCount(0)
  await submit.click()
  await expect(alert).toContainText('当前账号无权')
  await expect(retry).toHaveCount(0)
  await submit.click()
  await expect(alert).toContainText('审批列表暂不可用')
  await retry.click()
  await expect(list.getByText('当前范围暂无审批事项')).toBeVisible()
  const summary = page.getByRole('region', { name: '页面摘要' })
  await expect(summary.getByText('审批队列仅含 L2')).toBeVisible()
  await expect(summary.getByText('L1 自动执行')).toHaveCount(0)
  await expect(summary.getByText('L3 人工处理')).toHaveCount(0)
})

test('审批动态发现状态变化后保留详情，重新确认前禁止写操作', async ({ page }) => {
  const id = 'bbbbbbbb-0000-0000-0000-000000000001'
  const item = {
    id, status: 'PENDING', riskLevel: 'L2', actionType: 'WORK_ORDER_ASSIGNMENT',
    targetSummary: '合成工单快照', targetVersion: '0', version: '0', createdAt: observedAt,
    requesterId: actor.accountId, requesterName: actor.displayName, requiresRole003: false,
  }
  let detailReads = 0
  let activityReads = 0
  await mockAdmin(page, {
    '/approval-requests': (route) => route.fulfill({
      json: { ...emptyPage, total: 1, items: [item], riskCounts: { L1: 0, L2: 1, L3: 0 } },
    }),
    [`/approval-requests/${id}`]: (route) => {
      detailReads++
      if (detailReads === 2) return problem(route, 503, 'INFRASTRUCTURE_UNAVAILABLE')
      return route.fulfill({ json: detailReads === 1 ? item : { ...item, status: 'APPROVED' } })
    },
    [`/approval-requests/${id}/activity`]: (route) => {
      activityReads++
      return route.fulfill({ json: {
        items: [{ type: 'CREATED', occurredAt: observedAt }, { type: 'APPROVED', occurredAt: observedAt }],
      } })
    },
  })

  await page.goto('/admin/approvals')
  const detail = page.getByRole('complementary', { name: '审批详情' })
  const approve = detail.getByRole('button', { name: '批准', exact: true })
  await expect(detail.getByRole('alert')).toContainText('审批状态已变化')
  await expect(detail.getByText('合成工单快照')).toBeVisible()
  await expect(approve).toBeDisabled()
  await detail.getByRole('button', { name: '重试' }).click()
  await expect(detail.getByRole('region', { name: '审批动态' }).getByText('已批准', { exact: true })).toBeVisible()
  await expect(approve).toHaveCount(0)
  expect(detailReads).toBe(3)
  expect(activityReads).toBe(1)
})

test('简报导出阻止重复提交，失败后可重试并下载 CSV', async ({ page }) => {
  let requests = 0
  let firstRequest: Route | undefined
  await mockAdmin(page, {
    '/dashboard/operations': (route) => route.fulfill({ json: {
      asOf: observedAt, health: 'NO_ALERT', facts: [], activity: { status: 'AVAILABLE', items: [] },
    } }),
    '/dashboard/summary/export': (route) => {
      requests++
      if (requests === 1) {
        firstRequest = route
        return
      }
      return route.fulfill({
        contentType: 'text/csv; charset=UTF-8', body: '指标,值\n欠费账单,不可用\n',
        headers: { 'Content-Disposition': 'attachment; filename="dashboard-briefing-20261116160000.csv"' },
      })
    },
  })

  await page.goto('/admin')
  const exportButton = page.getByRole('button', { name: '导出简报' })
  await exportButton.click()
  await expect.poll(() => requests).toBe(1)
  await exportButton.dispatchEvent('click')
  await expect(exportButton).toBeDisabled()
  await problem(firstRequest!, 503, 'INFRASTRUCTURE_UNAVAILABLE')
  await expect(page.getByText('导出简报失败', { exact: true })).toBeVisible()
  expect(requests).toBe(1)

  const downloaded = page.waitForEvent('download')
  await exportButton.click()
  const file = await downloaded
  expect(file.suggestedFilename()).toBe('dashboard-briefing-20261116160000.csv')
  expect(await file.failure()).toBeNull()
  expect(requests).toBe(2)
})

const forbidden = (route: Route) => route.fulfill({
  status: 403, contentType: 'text/html', body: '<p>Forbidden</p>',
})

test('非 JSON 的 HTTP 403 清除两个概览的快照，审批列表不提供重试', async ({ page }) => {
  let dashboardReads = 0
  let runtimeReads = 0
  await mockAdmin(page, {
    '/dashboard/operations': (route) => ++dashboardReads === 1
      ? route.fulfill({ json: {
        asOf: observedAt, health: 'NO_ALERT', facts: [{ metric: 'OVERDUE_WORK_ORDERS', count: 8 }],
        activity: { status: 'AVAILABLE', items: [] },
      } })
      : forbidden(route),
    '/agent-controls/runtime-overview': (route) => ++runtimeReads === 1
      ? route.fulfill({ json: {
        availability: 'AVAILABLE', alerts: [],
        thresholds: { failureWindowMinutes: 10, failureCountThreshold: 3, runningAgeSeconds: 100 },
        snapshot: {
          observedAt, agentTypes: ['WORK_ORDER'], dailyRuns: runtimeDays,
          activeRuns: { queued: 2, running: 1, waitingApproval: 0, waitingHuman: 0 },
          recentFailures: 0, longRunning: 0,
        },
      } })
      : forbidden(route),
    '/approval-requests': forbidden,
  })

  await page.goto('/admin')
  const dashboard = page.getByRole('region', { name: '运营概览', exact: true })
  await expect(dashboard.getByRole('heading', { name: '事实摘要' })).toBeVisible()
  await dashboard.getByRole('button', { name: '刷新概览' }).click()
  await expect(dashboard.getByRole('alert')).toContainText('运营概览暂不可用')
  await expect(dashboard.getByRole('heading', { name: '事实摘要' })).toHaveCount(0)

  await page.goto('/admin/agent-controls')
  const runtime = page.getByRole('region', { name: 'Runtime 运行概览' })
  await expect(runtime.getByRole('heading', { name: '阈值告警' })).toBeVisible()
  await runtime.getByRole('button', { name: '刷新', exact: true }).click()
  await expect(runtime.getByText('Runtime 数据暂不可用', { exact: true })).toBeVisible()
  await expect(runtime.getByRole('heading', { name: '阈值告警' })).toHaveCount(0)

  await page.goto('/admin/approvals')
  const list = page.getByRole('region', { name: '审批列表' })
  await expect(list.getByRole('alert')).toContainText('当前账号无权查看审批列表')
  await expect(list.getByRole('button', { name: '重试' })).toHaveCount(0)
})

test('审批详情返回 404 时收起旧快照并退出重试', async ({ page }) => {
  const id = 'bbbbbbbb-0000-0000-0000-000000000002'
  const item = {
    id, status: 'PENDING', riskLevel: 'L2', actionType: 'WORK_ORDER_ASSIGNMENT',
    targetSummary: '合成工单快照', targetVersion: '0', version: '0', createdAt: observedAt,
    requesterId: actor.accountId, requesterName: actor.displayName, requiresRole003: false,
  }
  let detailReads = 0
  await mockAdmin(page, {
    '/approval-requests': (route) => route.fulfill({
      json: { ...emptyPage, total: 1, items: [item], riskCounts: { L1: 0, L2: 1, L3: 0 } },
    }),
    ['/approval-requests/' + id]: (route) => ++detailReads === 1
      ? route.fulfill({ json: item })
      : problem(route, 404, 'NOT_FOUND'),
    ['/approval-requests/' + id + '/activity']: (route) => route.fulfill({ json: {
      items: [{ type: 'CREATED', occurredAt: observedAt }, { type: 'APPROVED', occurredAt: observedAt }],
    } }),
  })
  await page.goto('/admin/approvals')
  const detail = page.getByRole('complementary', { name: '审批详情' })
  await expect(detail.getByRole('alert')).toContainText('审批事项不存在或已不可查看')
  await expect(detail.getByText('合成工单快照')).toHaveCount(0)
  await expect(detail.getByRole('button', { name: '重试' })).toHaveCount(0)
  expect(detailReads).toBe(2)
})

test('跨标签共享会话更换后两个概览清除旧账号快照', async ({ page, baseURL }) => {
  const context = page.context()
  const runtimePage = await context.newPage()
  let newSessionChecks = 0
  let newSessionMetricReads = 0
  const isNewSession = (route: Route) => route.request().headers().cookie?.includes('SESSION=synthetic-cs')
  await context.addCookies([{ url: baseURL!, name: 'SESSION', value: 'synthetic-manager', httpOnly: true }])

  for (const tab of [page, runtimePage]) {
    await mockAdmin(tab, {
      '/auth/internal/me': (route) => {
        if (!isNewSession(route)) return route.fulfill({ json: actor })
        newSessionChecks++
        return route.fulfill({ json: { ...actor, accountId: 'aaaaaaaa-0000-0000-0000-000000000002',
          displayName: '合成客服', roles: ['ROLE-002'] } })
      },
      '/dashboard/operations': (route) => {
        if (isNewSession(route)) {
          newSessionMetricReads++
          return problem(route, 503, 'INFRASTRUCTURE_UNAVAILABLE')
        }
        return route.fulfill({ json: {
          asOf: observedAt, health: 'NO_ALERT', facts: [{ metric: 'PAUSED_AGENTS', count: 8 }],
          activity: { status: 'AVAILABLE', items: [] },
        } })
      },
      '/agent-controls/runtime-overview': (route) => {
        const thresholds = { failureWindowMinutes: 10, failureCountThreshold: 3, runningAgeSeconds: 100 }
        if (isNewSession(route)) {
          newSessionMetricReads++
          return route.fulfill({ json: { availability: 'UNAVAILABLE', thresholds, snapshot: null, alerts: ['RUNTIME_UNAVAILABLE'] } })
        }
        return route.fulfill({ json: {
          availability: 'AVAILABLE', alerts: [], thresholds,
          snapshot: { observedAt, agentTypes: ['COLLECTION'], dailyRuns: runtimeDays,
            activeRuns: { queued: 2, running: 1, waitingApproval: 0, waitingHuman: 0 },
            recentFailures: 0, longRunning: 0 },
        } })
      },
    })
  }

  await page.goto('/admin')
  const dashboard = page.getByRole('region', { name: '运营概览', exact: true })
  await expect(dashboard.getByText('暂停范围', { exact: true })).toBeVisible()
  await runtimePage.goto('/admin/agent-controls')
  const runtime = runtimePage.getByRole('region', { name: 'Runtime 运行概览' })
  await expect(runtime.getByText('催缴 Agent', { exact: true })).toBeVisible()
  await context.addCookies([{ url: baseURL!, name: 'SESSION', value: 'synthetic-cs', httpOnly: true }])

  await page.bringToFront()
  await dashboard.getByRole('button', { name: '刷新概览' }).click()
  await expect(dashboard.getByRole('alert')).toContainText('会话已变更，请重新加载页面')
  await expect(dashboard.getByText('暂停范围', { exact: true })).toHaveCount(0)

  await runtimePage.bringToFront()
  await runtime.getByRole('button', { name: '刷新', exact: true }).click()
  await expect(runtime.getByText('会话已变更，请重新加载页面。', { exact: true })).toBeVisible()
  await expect(runtime.getByText('催缴 Agent', { exact: true })).toHaveCount(0)
  expect(newSessionChecks).toBeGreaterThanOrEqual(2)
  expect(newSessionMetricReads).toBe(0)
})

test('确认意见时检测到审批已结束，不提交旧版本', async ({ page }) => {
  const id = 'bbbbbbbb-0000-0000-0000-000000000003'
  const item = {
    id, status: 'PENDING', riskLevel: 'L2', actionType: 'WORK_ORDER_ASSIGNMENT',
    targetSummary: '合成工单快照', targetVersion: '0', version: '0', createdAt: observedAt,
    requesterId: actor.accountId, requesterName: actor.displayName, requiresRole003: false,
  }
  let activity: Route | undefined
  let writeRequests = 0
  await mockAdmin(page, {
    '/approval-requests': (route) => route.fulfill({
      json: { ...emptyPage, total: 1, items: [item], riskCounts: { L1: 0, L2: 1, L3: 0 } },
    }),
    ['/approval-requests/' + id]: (route) => route.fulfill({ json: !activity
      ? item : { ...item, status: 'APPROVED', version: '1' } }),
    ['/approval-requests/' + id + '/activity']: (route) => { activity = route },
    ['/approval-requests/' + id + '/approve']: (route) => {
      writeRequests++
      return problem(route, 409, 'VERSION_CONFLICT')
    },
  })
  await page.goto('/admin/approvals')
  const detail = page.getByRole('complementary', { name: '审批详情' })
  await expect.poll(() => !!activity).toBe(true)
  await detail.getByRole('button', { name: '批准', exact: true }).click()
  const prompt = page.getByRole('dialog', { name: '审批操作' })
  await prompt.getByRole('textbox').fill('合成审批意见')
  await activity!.fulfill({ json: {
    items: [{ type: 'CREATED', occurredAt: observedAt }, { type: 'APPROVED', occurredAt: observedAt }],
  } })
  await expect(detail.getByRole('region', { name: '审批动态' }).getByText('已批准', { exact: true })).toBeVisible()
  await prompt.getByRole('button', { name: 'OK', exact: true }).click()
  await expect(page.getByText('审批状态或权限已变化，本次操作未提交')).toBeVisible()
  expect(writeRequests).toBe(0)
})

test('概览请求返回前权限变化时丢弃结果，身份服务不可用时也不展示旧快照', async ({ page }) => {
  let checksUnavailable = false
  let roles = actor.roles
  let delayed: Route | undefined
  let delayNext = false
  const overview = {
    asOf: observedAt, health: 'NO_ALERT',
    facts: [{ metric: 'PAUSED_AGENTS', count: 8 }],
    activity: { status: 'AVAILABLE', items: [] },
  }
  await mockAdmin(page, {
    '/auth/internal/me': (route) => checksUnavailable
      ? problem(route, 503, 'INFRASTRUCTURE_UNAVAILABLE')
      : route.fulfill({ json: { ...actor, roles } }),
    '/dashboard/operations': (route) => {
      if (delayNext) {
        delayNext = false
        delayed = route
        return
      }
      return route.fulfill({ json: overview })
    },
  })

  await page.goto('/admin')
  const panel = page.getByRole('region', { name: '运营概览', exact: true })
  const refresh = panel.getByRole('button', { name: '刷新概览' })
  const metric = panel.getByText('暂停范围', { exact: true })
  await expect(metric).toBeVisible()
  delayNext = true
  await refresh.click()
  await expect.poll(() => !!delayed).toBe(true)
  roles = ['ROLE-002']
  await delayed!.fulfill({ json: overview })
  await expect(panel.getByRole('alert')).toContainText('会话已变更')
  await expect(metric).toHaveCount(0)

  roles = actor.roles
  await refresh.click()
  await expect(metric).toBeVisible()
  checksUnavailable = true
  await refresh.click()
  await expect(panel.getByRole('alert')).toContainText('运营概览暂不可用')
  await expect(metric).toHaveCount(0)
})

test('概览携带预期会话范围，空响应保留旧快照，范围拒绝则清除快照', async ({ page }) => {
  const user = { ...actor, roles: ['ROLE-002'] }
  const expected = [user.accountId, user.tenantId, user.communityId, 'ROLE-002'].join('/')
  let reads = 0
  const scopes: string[] = []
  await mockAdmin(page, {
    '/auth/internal/me': (route) => route.fulfill({ json: user }),
    '/dashboard/operations': async (route) => {
      reads++
      scopes.push(await route.request().headerValue('X-Expected-Overview-Scope') ?? '')
      if (reads === 2) return route.fulfill({ status: 204 })
      if (reads === 3) return problem(route, 403, 'FORBIDDEN')
      return route.fulfill({ json: {
        asOf: observedAt, health: 'NO_ALERT', facts: [{ metric: 'PENDING_WORK_ITEMS', count: 2 }],
        activity: { status: 'AVAILABLE', items: [] },
      } })
    },
  })

  await page.goto('/admin')
  const panel = page.getByRole('region', { name: '运营概览', exact: true })
  const refresh = panel.getByRole('button', { name: '刷新概览' })
  const facts = panel.getByRole('heading', { name: '事实摘要' })
  await expect(facts).toBeVisible()
  await refresh.click()
  await expect(panel.getByRole('alert')).toContainText('以下为上次更新的数据')
  await expect(facts).toBeVisible()
  await refresh.click()
  await expect(panel.getByRole('alert')).toContainText('运营概览暂不可用')
  await expect(facts).toHaveCount(0)
  expect(scopes).toEqual([expected, expected, expected])
})

const approvalId = 'bbbbbbbb-0000-0000-0000-000000000006'
const approvalPath = '/approval-requests/' + approvalId
const pendingApproval = {
  id: approvalId, status: 'PENDING', riskLevel: 'L2', actionType: 'WORK_ORDER_ASSIGNMENT',
  targetSummary: '合成待审批工单', targetVersion: '0', version: '0', createdAt: observedAt,
  requesterId: actor.accountId, requesterName: actor.displayName, requiresRole003: false,
}
const approvalReads = {
  '/approval-requests': (route: Route) => route.fulfill({ json: {
    ...emptyPage, total: 1, items: [pendingApproval], riskCounts: { L1: 0, L2: 1, L3: 0 },
  } }),
  [approvalPath]: (route: Route) => route.fulfill({ json: pendingApproval }),
  [approvalPath + '/activity']: (route: Route) => route.fulfill({ json: {
    items: [{ type: 'CREATED', occurredAt: observedAt }],
  } }),
}

for (const reply of ['新账号', '身份查询拒绝', '身份查询暂时不可用'] as const) {
  test(`审批确认时共享会话已切换，${reply}时清除旧审批且不发送写请求`, async ({ page, baseURL }) => {
    const context = page.context()
    const setSession = (value: string) => context.addCookies([{ url: baseURL!, name: 'SESSION', value, httpOnly: true }])
    await setSession('synthetic-manager-a')
    let writeActor = ''
    let newActorChecks = 0
    const anotherManager = { ...actor, accountId: 'aaaaaaaa-0000-0000-0000-000000000009', displayName: '合成经理乙' }
    await mockAdmin(page, {
      ...approvalReads,
      '/auth/internal/me': async (route) => {
        const changed = (await route.request().headerValue('cookie'))?.includes('SESSION=synthetic-manager-b')
        if (changed) newActorChecks++
        if (changed && reply === '身份查询拒绝') return problem(route, 403, 'FORBIDDEN')
        if (changed && reply === '身份查询暂时不可用') return problem(route, 503, 'INFRASTRUCTURE_UNAVAILABLE')
        await route.fulfill({ json: changed ? anotherManager : actor })
      },
      [approvalPath + '/approve']: async (route) => {
        writeActor = (await route.request().headerValue('cookie')) ?? ''
        await route.fulfill({ json: { ...pendingApproval, status: 'APPROVED', version: '1' } })
      },
    })

    await page.goto('/admin/approvals')
    const detail = page.getByRole('complementary', { name: '审批详情' })
    await expect(detail.getByText('提交申请', { exact: true })).toBeVisible()
    await detail.getByRole('button', { name: '批准', exact: true }).click()
    const prompt = page.getByRole('dialog', { name: '审批操作' })
    await prompt.getByRole('textbox').fill('合成操作')
    await setSession('synthetic-manager-b')
    await prompt.getByRole('button', { name: 'OK', exact: true }).click()
    await expect(page.getByRole('region', { name: '审批列表' }).getByRole('alert')).toContainText(
      reply === '身份查询暂时不可用' ? '无法确认当前会话' : '会话已变更，请重新加载页面',
    )
    await expect(detail.getByText('合成待审批工单')).toHaveCount(0)
    expect(newActorChecks).toBeGreaterThan(0)
    expect(writeActor).toBe('')
  })
}

test('审批写请求收到纯文本 401 后清空旧详情和列表', async ({ page }) => {
  let writes = 0
  await mockAdmin(page, {
    ...approvalReads,
    [approvalPath + '/approve']: async (route) => {
      writes++
      await route.fulfill({ status: 401, contentType: 'text/plain', body: 'Unauthorized' })
    },
  })
  await page.goto('/admin/approvals')
  const detail = page.getByRole('complementary', { name: '审批详情' })
  const approve = detail.getByRole('button', { name: '批准', exact: true })
  await approve.click()
  const prompt = page.getByRole('dialog', { name: '审批操作' })
  await prompt.getByRole('textbox').fill('合成意见')
  await prompt.getByRole('button', { name: 'OK', exact: true }).click()
  const list = page.getByRole('region', { name: '审批列表' })
  await expect(list.getByRole('alert')).toContainText('登录已过期，请重新登录')
  await expect(detail.getByText('合成待审批工单')).toHaveCount(0)
  await expect(approve).toHaveCount(0)
  await expect(list.getByText(approvalId, { exact: true })).toHaveCount(0)
  await expect(list.getByRole('button', { name: '重试' })).toHaveCount(0)
  expect(writes).toBe(1)
})

for (const code of ['APPROVAL_SESSION_CHANGED', 'FORBIDDEN'] as const) {
  test(`核对会话后发生切换时，审批仍携带原范围并处理 ${code} 拒绝`, async ({ page, baseURL }) => {
    const setSession = (value: string) => page.context().addCookies([
      { url: baseURL!, name: 'SESSION', value, httpOnly: true },
    ])
    await setSession('synthetic-manager-a')
    let changeDuringCheck = false
    let submittedScope: string | null = null
    let submittedCookie: string | null = null
    await mockAdmin(page, {
      ...approvalReads,
      '/auth/internal/me': async (route) => {
        if (changeDuringCheck) {
          changeDuringCheck = false
          await setSession('synthetic-manager-b')
        } else if (submittedCookie?.includes('SESSION=synthetic-manager-b')) {
          return problem(route, 403, 'FORBIDDEN')
        }
        await route.fulfill({ json: actor })
      },
      [approvalPath + '/approve']: async (route) => {
        submittedScope = await route.request().headerValue('X-Expected-Approval-Scope')
        submittedCookie = await route.request().headerValue('cookie')
        await problem(route, 403, code)
      },
    })

    await page.goto('/admin/approvals')
    const detail = page.getByRole('complementary', { name: '审批详情' })
    await expect(detail.getByText('提交申请', { exact: true })).toBeVisible()
    await detail.getByRole('button', { name: '批准', exact: true }).click()
    const prompt = page.getByRole('dialog', { name: '审批操作' })
    await prompt.getByRole('textbox').fill('合成意见')
    changeDuringCheck = true
    await prompt.getByRole('button', { name: 'OK', exact: true }).click()
    const list = page.getByRole('region', { name: '审批列表' })
    await expect(list.getByRole('alert')).toContainText('会话已变更，请重新加载页面')
    await expect(detail.getByText('合成待审批工单')).toHaveCount(0)
    expect(submittedScope).toBe([actor.accountId, actor.tenantId, actor.communityId, actor.roles[0]].join('/'))
    expect(submittedCookie).toContain('SESSION=synthetic-manager-b')
  })
}

test('Runtime 快照字段缺失时保留上次采样，后续正常响应恢复', async ({ page }) => {
  let reads = 0
  const errors: string[] = []
  page.on('pageerror', (error) => errors.push(error.message))
  await mockAdmin(page, {
    '/agent-controls/runtime-overview': (route) => {
      reads++
      return route.fulfill({ json: {
        availability: 'AVAILABLE', alerts: [],
        thresholds: { failureWindowMinutes: 10, failureCountThreshold: 3, runningAgeSeconds: 100 },
        snapshot: {
          observedAt, agentTypes: ['WORK_ORDER'], dailyRuns: runtimeDays,
          ...(reads !== 2 ? { activeRuns: { queued: reads === 3 ? 4 : 2, running: 1, waitingApproval: 0, waitingHuman: 0 } } : {}),
          recentFailures: 0, longRunning: 0,
        },
      } })
    },
  })
  await page.goto('/admin/agent-controls')
  const panel = page.getByRole('region', { name: 'Runtime 运行概览' })
  await expect(panel.getByRole('heading', { name: '阈值告警' })).toBeVisible()
  await panel.getByRole('button', { name: '刷新', exact: true }).click()
  await expect(panel.getByText('Runtime 刷新失败', { exact: true })).toBeVisible()
  const currentRuns = panel.getByRole('definition').first()
  await expect(currentRuns).toHaveText('2')
  await panel.getByRole('button', { name: '刷新', exact: true }).click()
  await expect(currentRuns).toHaveText('4')
  await expect(panel.getByText('Runtime 刷新失败', { exact: true })).toHaveCount(0)
  expect(errors).toEqual([])
})

const approvalScope = [actor.accountId, actor.tenantId, actor.communityId, actor.roles[0]].join('/')
const replacementActor = { ...actor, accountId: 'aaaaaaaa-0000-0000-0000-000000000009', displayName: '合成经理乙' }

function setApprovalSession(page: Page, baseURL: string, value: string) {
  return page.context().addCookies([{ url: baseURL, name: 'SESSION', value, httpOnly: true }])
}

async function isReplacementSession(route: Route) {
  return (await route.request().headerValue('cookie'))?.includes('SESSION=synthetic-manager-b') === true
}

async function submitApproval(page: Page) {
  const detail = page.getByRole('complementary', { name: '审批详情' })
  await detail.getByRole('button', { name: '批准', exact: true }).click()
  const prompt = page.getByRole('dialog', { name: '审批操作' })
  await prompt.getByRole('textbox').fill('合成审批意见')
  await prompt.getByRole('button', { name: 'OK', exact: true }).click()
}

test('审批成功后会话被更换，后续读取携带原范围并拒绝刷新', async ({ page, baseURL }) => {
  await setApprovalSession(page, baseURL!, 'synthetic-manager-a')
  const reads = new Map<string, string | null>()
  let replacementListReads = 0
  let wroteWithOriginalSession = false
  await mockAdmin(page, {
    '/auth/internal/me': async (route) => route.fulfill({ json: await isReplacementSession(route) ? replacementActor : actor }),
    ...Object.fromEntries(Object.entries(approvalReads).map(([path, respond]) => [path, async (route: Route) => {
      const scope = await route.request().headerValue('X-Expected-Approval-Scope')
      reads.set(path, scope)
      if (await isReplacementSession(route)) {
        if (path === '/approval-requests') replacementListReads++
        if (scope === approvalScope) return problem(route, 403, 'APPROVAL_SESSION_CHANGED')
        const replacement = { ...pendingApproval, targetSummary: '合成乙账号详情' }
        if (path === '/approval-requests') {
          return route.fulfill({ json: { ...emptyPage, total: 1, items: [replacement] } })
        }
        if (path === approvalPath) return route.fulfill({ json: replacement })
      }
      return respond(route)
    }])),
    '/admin/accounts': async (route) => {
      reads.set('/admin/accounts', await route.request().headerValue('X-Expected-Approval-Scope'))
      await route.fulfill({ json: emptyPage })
    },
    [approvalPath + '/approve']: async (route) => {
      wroteWithOriginalSession = !(await isReplacementSession(route))
        && await route.request().headerValue('X-Expected-Approval-Scope') === approvalScope
      await setApprovalSession(page, baseURL!, 'synthetic-manager-b')
      await route.fulfill({ json: { ...pendingApproval, status: 'APPROVED', version: '1' } })
    },
  })

  await page.goto('/admin/approvals')
  await expect(page.getByText('提交申请', { exact: true })).toBeVisible()
  await submitApproval(page)
  const list = page.getByRole('region', { name: '审批列表' })
  await expect(list.getByRole('alert')).toContainText('会话已变更，请重新加载页面')
  await expect(page.getByText('合成乙账号详情')).toHaveCount(0)
  await expect(page.getByText('合成待审批工单')).toHaveCount(0)
  expect(wroteWithOriginalSession).toBe(true)
  expect(replacementListReads).toBe(1)
  expect([...reads.keys()].sort()).toEqual(['/admin/accounts', ...Object.keys(approvalReads)].sort())
  expect([...reads.values()].every((scope) => scope === approvalScope)).toBe(true)
})

for (const notFound of [false, true]) {
  test(`审批详情请求发出后会话被更换，丢弃原会话的迟到 ${notFound ? '404' : '200'}`, async ({ page, baseURL }) => {
    await setApprovalSession(page, baseURL!, 'synthetic-manager-a')
    let delayed: Route | undefined
    await mockAdmin(page, {
      ...approvalReads,
      '/auth/internal/me': async (route) => route.fulfill({ json: await isReplacementSession(route) ? replacementActor : actor }),
      [approvalPath]: (route) => { delayed = route },
    })

    await page.goto('/admin/approvals')
    await expect.poll(() => !!delayed).toBe(true)
    expect(await delayed!.request().headerValue('X-Expected-Approval-Scope')).toBe(approvalScope)
    await setApprovalSession(page, baseURL!, 'synthetic-manager-b')
    if (notFound) await problem(delayed!, 404, 'NOT_FOUND')
    else await delayed!.fulfill({ json: pendingApproval })
    await expect(page.getByRole('region', { name: '审批列表' }).getByRole('alert')).toContainText('会话已变更')
    await expect(page.getByText('合成待审批工单')).toHaveCount(0)
  })
}

test('审批写请求返回 404 后收起详情并移除不可操作记录', async ({ page }) => {
  await mockAdmin(page, {
    ...approvalReads,
    [approvalPath + '/approve']: (route) => problem(route, 404, 'NOT_FOUND'),
  })
  await page.goto('/admin/approvals')
  await submitApproval(page)
  const detail = page.getByRole('complementary', { name: '审批详情' })
  await expect(detail.getByRole('alert')).toContainText('审批事项不存在或已不可查看')
  await expect(detail.getByText('合成待审批工单')).toHaveCount(0)
  await expect(detail.getByRole('button', { name: '批准', exact: true })).toHaveCount(0)
  const list = page.getByRole('region', { name: '审批列表' })
  await expect(list.getByText(approvalId, { exact: true })).toHaveCount(0)
})

test('从后台返回审批页时先隐藏旧详情，确认会话切换后清理', async ({ page, baseURL }) => {
  await setApprovalSession(page, baseURL!, 'synthetic-manager-a')
  await mockAdmin(page, {
    ...approvalReads,
    '/auth/internal/me': async (route) => route.fulfill({ json: await isReplacementSession(route) ? replacementActor : actor }),
  })
  const changeVisibility = (visibility: 'hidden' | 'visible') => page.evaluate((state) => {
    Object.defineProperty(document, 'visibilityState', { configurable: true, value: state })
    document.dispatchEvent(new Event('visibilitychange'))
  }, visibility)

  await page.goto('/admin/approvals')
  await expect(page.getByText('合成待审批工单')).toBeVisible()
  await changeVisibility('hidden')
  await expect(page.getByText('合成待审批工单')).toHaveCount(0)
  await setApprovalSession(page, baseURL!, 'synthetic-manager-b')
  await changeVisibility('visible')
  await expect(page.getByRole('region', { name: '审批列表' }).getByRole('alert')).toContainText('会话已变更')
  await expect(page.getByText('合成待审批工单')).toHaveCount(0)
})

test('运营概览丢弃畸形指标和无效动态时间，正常响应后恢复', async ({ page }) => {
  let reads = 0
  const errors: string[] = []
  page.on('pageerror', (error) => errors.push(error.message))
  await mockAdmin(page, {
    '/dashboard/operations': (route) => {
      reads++
      return route.fulfill({ json: {
        asOf: observedAt, health: 'NO_ALERT',
        facts: reads === 2 ? [null] : [{ metric: 'OVERDUE_WORK_ORDERS', count: reads === 4 ? 6 : 2 }],
        activity: { status: 'AVAILABLE', items: reads === 3
          ? [{ type: 'AGENT_CONTROL_PAUSED', occurredAt: 'invalid-timestamp' }] : [] },
      } })
    },
  })
  await page.goto('/admin')
  const panel = page.getByRole('region', { name: '运营概览', exact: true })
  const button = panel.getByRole('button', { name: '刷新概览' })
  const count = panel.locator('.metric-list dd').first()
  await expect(count).toHaveText('2')
  for (const expectedReads of [2, 3]) {
    await button.click()
    await expect.poll(() => reads).toBe(expectedReads)
    await expect(button).toBeEnabled()
    await expect(panel.getByRole('alert')).toContainText('以下为上次更新的数据')
    await expect(count).toHaveText('2')
  }
  await button.click()
  await expect(count).toHaveText('6')
  await expect(panel.getByRole('alert')).toHaveCount(0)
  expect(errors).toEqual([])
})

for (const stage of ['确认前', '确认后', '下载前'] as const) {
  test(`导出简报在${stage}切换会话时不下载文件`, async ({ page, baseURL }) => {
    await setApprovalSession(page, baseURL!, 'synthetic-manager-a')
    let swapOnConfirmation = false
    let exportRequests = 0
    let downloads = 0
    let submittedScope: string | null = null
    page.on('download', () => { downloads++ })
    await mockAdmin(page, {
      '/auth/internal/me': async (route) => {
        const current = await isReplacementSession(route) ? replacementActor : actor
        if (swapOnConfirmation) {
          swapOnConfirmation = false
          await setApprovalSession(page, baseURL!, 'synthetic-manager-b')
        }
        await route.fulfill({ json: current })
      },
      '/dashboard/operations': (route) => route.fulfill({ json: {
        asOf: observedAt, health: 'NO_ALERT', facts: [],
        activity: { status: 'AVAILABLE', items: [] },
      } }),
      '/dashboard/summary/export': async (route) => {
        exportRequests++
        submittedScope = await route.request().headerValue('X-Expected-Overview-Scope')
        if (await isReplacementSession(route) && submittedScope === approvalScope) {
          return problem(route, 403, 'DASHBOARD_SESSION_CHANGED')
        }
        if (stage === '下载前') await setApprovalSession(page, baseURL!, 'synthetic-manager-b')
        await route.fulfill({
          contentType: 'text/csv; charset=UTF-8', body: '指标,数值\n我的待办,17\n',
          headers: { 'Content-Disposition': 'attachment; filename="dashboard-briefing-20261116160000.csv"' },
        })
      },
    })

    await page.goto('/admin')
    await expect(page.getByRole('heading', { name: '事实摘要' })).toBeVisible()
    if (stage === '确认前') await setApprovalSession(page, baseURL!, 'synthetic-manager-b')
    if (stage === '确认后') swapOnConfirmation = true
    const button = page.getByRole('button', { name: '导出简报' })
    await button.click()
    await expect(page.getByText('会话已变更，请重新加载页面', { exact: true })).toBeVisible()
    await expect(button).toBeEnabled()
    expect(exportRequests).toBe(stage === '确认前' ? 0 : 1)
    if (stage !== '确认前') expect(submittedScope).toBe(approvalScope)
    expect(downloads).toBe(0)
  })
}

for (const changed of [false, true]) {
  test(`核验会话期间隐藏审批意见，${changed ? '换账号后丢弃' : '同账号恢复'}草稿`, async ({ page, baseURL }) => {
    await setApprovalSession(page, baseURL!, 'synthetic-manager-a')
    let holdIdentity = false
    let delayed: Route | undefined
    await mockAdmin(page, {
      ...approvalReads,
      '/auth/internal/me': async (route) => {
        if (holdIdentity) {
          holdIdentity = false
          delayed = route
          return
        }
        await route.fulfill({ json: actor })
      },
    })
    const changeVisibility = (visibility: 'hidden' | 'visible') => page.evaluate((state) => {
      Object.defineProperty(document, 'visibilityState', { configurable: true, value: state })
      document.dispatchEvent(new Event('visibilitychange'))
    }, visibility)

    await page.goto('/admin/approvals')
    const detail = page.getByRole('complementary', { name: '审批详情' })
    await expect(detail.getByText('提交申请', { exact: true })).toBeVisible()
    await detail.getByRole('button', { name: '批准', exact: true }).click()
    const draft = page.getByRole('dialog', { name: '审批操作' }).getByRole('textbox')
    await draft.fill('合成待确认意见')
    await changeVisibility('hidden')
    if (changed) await setApprovalSession(page, baseURL!, 'synthetic-manager-b')
    holdIdentity = true
    await changeVisibility('visible')
    await expect.poll(() => !!delayed).toBe(true)
    await expect(page.getByText('正在核对当前会话…', { exact: true })).toBeVisible()
    await expect(draft).toBeHidden()
    await delayed!.fulfill({ json: changed ? replacementActor : actor })
    if (changed) {
      await expect(page.getByRole('region', { name: '审批列表' }).getByRole('alert')).toContainText('会话已变更')
      await expect(draft).toHaveCount(0)
    } else {
      await expect(draft).toBeVisible()
      await expect(draft).toHaveValue('合成待确认意见')
      await expect(draft).toBeFocused()
    }
  })
}

test('简报下载前的身份核验仍在途时切出页面，取消本次下载', async ({ page, baseURL }) => {
  await setApprovalSession(page, baseURL!, 'synthetic-manager-a')
  let holdNextIdentity = false
  let delayed: Route | undefined
  let downloads = 0
  page.on('download', () => { downloads++ })
  await mockAdmin(page, {
    '/auth/internal/me': async (route) => {
      if (holdNextIdentity) {
        holdNextIdentity = false
        delayed = route
        return
      }
      await route.fulfill({ json: await isReplacementSession(route) ? replacementActor : actor })
    },
    '/dashboard/operations': (route) => route.fulfill({ json: {
      asOf: observedAt, health: 'NO_ALERT', facts: [], activity: { status: 'AVAILABLE', items: [] },
    } }),
    '/dashboard/summary/export': (route) => {
      holdNextIdentity = true
      return route.fulfill({ contentType: 'text/csv; charset=UTF-8', body: '指标,数值\n我的待办,17\n' })
    },
  })

  await page.goto('/admin')
  await expect(page.getByRole('heading', { name: '事实摘要' })).toBeVisible()
  const button = page.getByRole('button', { name: '导出简报' })
  await button.click()
  await expect.poll(() => !!delayed).toBe(true)
  const canceled = page.waitForEvent('requestfailed', (request) => request === delayed!.request())
  await page.evaluate(() => {
    Object.defineProperty(document, 'visibilityState', { configurable: true, value: 'hidden' })
    document.dispatchEvent(new Event('visibilitychange'))
  })
  await setApprovalSession(page, baseURL!, 'synthetic-manager-b')
  expect((await canceled).failure()?.errorText).toContain('ABORTED')
  await expect(button).toBeEnabled()
  expect(downloads).toBe(0)
})

test('窗口失焦但仍可见时取消下载，重新聚焦后确认账号已切换', async ({ page, baseURL }) => {
  await setApprovalSession(page, baseURL!, 'synthetic-manager-a')
  let holdNextIdentity = false
  let delayed: Route | undefined
  let replacementChecks = 0
  let exports = 0
  let downloads = 0
  page.on('download', () => { downloads++ })
  await mockAdmin(page, {
    '/auth/internal/me': async (route) => {
      if (holdNextIdentity) {
        holdNextIdentity = false
        delayed = route
        return
      }
      if (await isReplacementSession(route)) {
        replacementChecks++
        return route.fulfill({ json: replacementActor })
      }
      await route.fulfill({ json: actor })
    },
    '/dashboard/operations': (route) => route.fulfill({ json: {
      asOf: observedAt, health: 'NO_ALERT', facts: [], activity: { status: 'AVAILABLE', items: [] },
    } }),
    '/dashboard/summary/export': (route) => {
      exports++
      holdNextIdentity = true
      return route.fulfill({ contentType: 'text/csv; charset=UTF-8', body: '指标,数值\n我的待办,17\n' })
    },
  })

  await page.goto('/admin')
  await expect(page.getByRole('heading', { name: '事实摘要' })).toBeVisible()
  await page.getByRole('button', { name: '导出简报' }).click()
  await expect.poll(() => !!delayed).toBe(true)
  const canceled = page.waitForEvent('requestfailed', (request) => request === delayed!.request())
  expect(await page.evaluate(() => {
    window.dispatchEvent(new Event('blur'))
    return document.visibilityState
  })).toBe('visible')
  expect((await canceled).failure()?.errorText).toContain('ABORTED')
  await setApprovalSession(page, baseURL!, 'synthetic-manager-b')
  expect(replacementChecks).toBe(0)
  await page.evaluate(() => window.dispatchEvent(new Event('focus')))
  await expect(page.getByText('会话已变更，请重新加载页面', { exact: true })).toBeVisible()
  expect(replacementChecks).toBeGreaterThan(0)
  expect(exports).toBe(1)
  expect(downloads).toBe(0)
})

for (const changed of [false, true]) {
  test(`窗口失焦隐藏审批意见，核验期间按 Esc 后${changed ? '旧会话清空' : '同会话恢复并可提交'}`, async ({ page, baseURL }) => {
    await setApprovalSession(page, baseURL!, 'synthetic-manager-a')
    let holdIdentity = false
    let delayed: Route | undefined
    let approved = false
    let submissions = 0
    let submittedComment: string | undefined
    let submittedScope: string | null = null
    await mockAdmin(page, {
      ...approvalReads,
      '/auth/internal/me': async (route) => {
        if (holdIdentity) {
          holdIdentity = false
          delayed = route
          return
        }
        await route.fulfill({ json: await isReplacementSession(route) ? replacementActor : actor })
      },
      [approvalPath]: (route) => route.fulfill({ json: approved
        ? { ...pendingApproval, status: 'APPROVED', version: '1' } : pendingApproval }),
      [approvalPath + '/activity']: (route) => route.fulfill({ json: {
        items: [{ type: 'CREATED', occurredAt: observedAt },
          ...(approved ? [{ type: 'APPROVED', occurredAt: observedAt }] : [])],
      } }),
      [approvalPath + '/approve']: async (route) => {
        submissions++
        submittedComment = route.request().postDataJSON().comment
        submittedScope = await route.request().headerValue('X-Expected-Approval-Scope')
        approved = true
        await route.fulfill({ json: { ...pendingApproval, status: 'APPROVED', version: '1' } })
      },
    })

    await page.goto('/admin/approvals')
    const detail = page.getByRole('complementary', { name: '审批详情' })
    await expect(detail.getByText('提交申请', { exact: true })).toBeVisible()
    await detail.getByRole('button', { name: '批准', exact: true }).click()
    const prompt = page.getByRole('dialog', { name: '审批操作' })
    const draft = prompt.getByRole('textbox')
    const mountedDraft = page.locator('.approval-prompt-host input')
    await draft.fill('合成待恢复意见')
    expect(await page.evaluate(() => {
      window.dispatchEvent(new Event('blur'))
      return document.visibilityState
    })).toBe('visible')
    await expect(draft).toBeHidden()
    if (changed) await setApprovalSession(page, baseURL!, 'synthetic-manager-b')
    holdIdentity = true
    await page.evaluate(() => {
      window.dispatchEvent(new Event('focus'))
      document.dispatchEvent(new Event('visibilitychange'))
    })
    await expect.poll(() => !!delayed).toBe(true)
    await expect(page.getByText('正在核对当前会话…', { exact: true })).toBeVisible()
    await expect(draft).toBeHidden()
    await page.keyboard.press('Escape')
    await expect(mountedDraft).toHaveValue('合成待恢复意见')
    expect(submissions).toBe(0)
    await delayed!.fulfill({ json: changed ? replacementActor : actor })

    if (changed) {
      await expect(page.getByRole('region', { name: '审批列表' }).getByRole('alert')).toContainText('会话已变更')
      await expect(mountedDraft).toHaveCount(0)
      expect(submissions).toBe(0)
    } else {
      await expect(draft).toHaveValue('合成待恢复意见')
      await expect(draft).toBeFocused()
      await prompt.getByRole('button', { name: 'OK', exact: true }).click()
      await expect(detail.getByRole('region', { name: '审批动态' }).getByText('已批准', { exact: true })).toBeVisible()
      expect(submissions).toBe(1)
      expect(submittedComment).toBe('合成待恢复意见')
      expect(submittedScope).toBe(approvalScope)
    }
  })
}
