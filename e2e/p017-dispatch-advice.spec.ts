import { expect, test } from '@playwright/test'

const url = '/admin/staff-assistant/dispatch-advice/verification'
const employee = { accountId: '00000000-0000-4000-a000-000000000001', tenantId: 'tenant',
  communityId: 'community', communityName: '演示小区', username: 'customer-service', displayName: '测试客服', roles: ['ROLE-002'] }
const turnId = '4502cc9e-6e9d-4230-bf29-2fa779aa68fc'

test('派单验证的202丢失后刷新只查原回执，暂未命中也不重发',async({page})=>{
  let posts=0, receiptStatus=503, key=''
  await page.route('**/api/v1/**', async route => {
    const p=new URL(route.request().url()).pathname
    if(p.endsWith('/auth/internal/me')) return route.fulfill({json:employee})
    if(p.endsWith('/dispatch-advice/context'))return route.fulfill({json:{sessionContext:'verified',enabled:true}})
    if(p.endsWith('/dispatch-advice/turns')){posts++;key=route.request().headers()['idempotency-key']!;return route.abort('failed')}
    if(p.endsWith('/turn-receipts/'+key))return receiptStatus===200 ? route.fulfill({json:{turnId}}) : route.fulfill({status:receiptStatus,json:{}})
    if(p.endsWith('/turns/'+turnId))return route.fulfill({json:{turnId,modelId:'deepseek-flash',modelConfigRevision:1,phase:'DONE',status:'SUCCEEDED',hasPendingAssignment:false,currentHasPendingAssignment:false}})
    return route.fulfill({status:401,json:{}})
  })
  await page.goto(url)
  await page.getByRole('button',{name:'查询派单建议'}).click()
  await expect(page.getByRole('button',{name:'找回本次查询'})).toBeVisible()
  await page.reload()
  await expect(page.getByText(/暂时无法找回上次查询/)).toBeVisible()
  await expect(page.getByRole('button',{name:'结束查找并允许新任务'})).toHaveCount(0)
  await expect(page.getByRole('button',{name:'查询派单建议'})).toBeDisabled()
  receiptStatus=404
  await page.getByRole('button',{name:'刷新状态'}).click()
  await expect(page.getByText(/尚未找到上次查询回执/)).toBeVisible()
  await expect(page.getByRole('button',{name:'查询派单建议'})).toBeDisabled()
  await expect(page.getByRole('button',{name:'结束查找并允许新任务'})).toBeVisible()
  receiptStatus=200
  await page.getByRole('button',{name:'刷新状态'}).click()
  await expect(page.getByText('查询时没有待派工单。')).toBeVisible()
  expect(posts).toBe(1)
})

for (const pending of [true, false]) {
  test(`客服查询待派工单：${pending ? '有工单显示候选' : '空队列结束'}`, async ({ page }) => {
    await page.setViewportSize({ width: pending ? 1440 : 390, height: pending ? 900 : 844 })
    let accepted = 0
    const base = { turnId, modelId: 'deepseek-flash', modelConfigRevision: 1 }
    await page.route('**/api/v1/**', async route => {
      const path = new URL(route.request().url()).pathname
      if (path.endsWith('/auth/internal/me')) return route.fulfill({ json: employee })
      if (path.endsWith('/auth/owner/me')) return route.fulfill({ status: 401, json: {} })
      if (path.endsWith('/dispatch-advice/context')) return route.fulfill({ json: { sessionContext: 'verified', enabled: true } })
      if (path.endsWith('/dispatch-advice/turns')) {
        expect(route.request().headers()['x-expected-staff-session']).toBe('verified')
        expect(route.request().headers()['idempotency-key']).toMatch(/^[a-f0-9-]{36}$/)
        expect(route.request().postData()).toBeNull()
        accepted++
        return route.fulfill({ status: 202, json: { ...base, status: 'QUEUED', phase: 'CHECK_PENDING' } })
      }
      if (path.endsWith('/turns/' + turnId)) return route.fulfill({ json: {
        ...base, status: 'SUCCEEDED', phase: 'DONE', hasPendingAssignment: pending, currentHasPendingAssignment: pending,
        ...(pending ? { candidateNames: ['合成维修员甲'] } : {}),
      } })
      return route.fulfill({ json: { items: [], total: 0 } })
    })
    await page.goto(url)
    await page.getByRole('button', { name: '查询派单建议' }).click({ timeout: 5000 })
    if (pending) {
      await expect(page.getByText('合成维修员甲', { exact: true })).toBeVisible()
      await expect(page.getByRole('link', { name: '打开工单管理' })).toHaveAttribute('href', '/admin/work-orders')
    } else {
      await expect(page.getByText('查询时没有待派工单。')).toBeVisible()
      await expect(page.getByText('合成维修员甲')).toHaveCount(0)
    }
    expect(accepted).toBe(1)
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true)
  })
}

test('待派队列先清空再出现时解释历史跳过原因，刷新不自动重新查询', async ({ page }) => {
  let accepts = 0
  await page.route('**/api/v1/**', async route => {
    const path = new URL(route.request().url()).pathname
    if (path.endsWith('/auth/internal/me')) return route.fulfill({json: employee})
    if (path.endsWith('/dispatch-advice/context')) return route.fulfill({json:{sessionContext:'session',enabled:true}})
    if (path.endsWith('/dispatch-advice/turns')) accepts++
    return route.fulfill({status: path.endsWith('/dispatch-advice/turns') ? 202 : 200, json: {
      turnId, modelId:'deepseek-flash', modelConfigRevision:1, status:'SUCCEEDED',phase:'DONE',
      hasPendingAssignment:true,currentHasPendingAssignment:true,candidateLookupStatus:'SKIPPED_QUEUE_CLEARED',
    }})
  })
  await page.goto(url)
  await page.getByRole('button',{name:'查询派单建议'}).click()
  const feedback = page.getByText('读取候选前待派工单已清空，现在又有新的待派工单。请重新查询。')
  await expect(feedback).toBeVisible()
  await page.reload()
  await expect(feedback).toBeVisible()
  await expect(page.getByRole('heading',{name:'当前可参与派单的人员'})).toHaveCount(0)
  expect(accepts).toBe(1)
})
