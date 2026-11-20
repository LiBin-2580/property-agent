import { expect, test } from '@playwright/test'

test('客服从一次规则查询得到名单并打开已筛选的待派工单', async ({ page }) => {
  const staff = { accountId:'staff',tenantId:'tenant',communityId:'community', roles:['ROLE-002'],username:'fixture',displayName:'测试客服' }
  const seen: URL[] = []
  let reads = 0
  await page.route('**/api/v1/**', async route => {
    const url = new URL(route.request().url())
    if (url.pathname.endsWith('/auth/internal/me')) return route.fulfill({json:staff})
    if (url.pathname.endsWith('/auth/owner/me')) return route.fulfill({status:401,json:{}})
    if (url.pathname.endsWith('/dispatch-advice/current')) {
      reads++
      expect(route.request().headers()['x-expected-overview-scope']).toContain('staff/')
      return route.fulfill({json:{readAt:'2026-11-20T09:00:00Z',hasPendingAssignment:true,candidateNames:['合成维修员']}})
    }
    if (url.pathname.endsWith('/work-orders/statistics')) return route.fulfill({status:503,json:{status:503,code:'SERVICE_UNAVAILABLE'}})
    if (url.pathname.endsWith('/work-orders')) seen.push(url)
    expect(url.pathname).not.toMatch(/dispatch-advice\/turns|\/internal\/runtime/)
    return route.fulfill({json:{items:[],total:0}})
  })
  await page.goto('/admin/staff-assistant/dispatch-advice')
  await page.getByRole('button',{name:'查询待派工单与候选人'}).click({timeout:4000})
  await expect(page.getByText('合成维修员',{exact:true})).toBeVisible()
  await page.getByRole('link',{name:'查看待派工单'}).click()
  await expect(page).toHaveURL(/work-orders\?status=PENDING_ASSIGNMENT$/)
  await expect.poll(()=>seen.some(url=>url.searchParams.get('status')==='PENDING_ASSIGNMENT')).toBe(true)
  expect(reads).toBe(1)
})

test('清除深链过滤后，迟到的待派列表不能覆盖新的全部结果', async ({page}) => {
  let pendingSeen = false
  let release!: () => void
  const gate = new Promise<void>(resolve => { release = resolve })
  const row = (no: string) => ({ id:no,no,unitName:'合成房屋',status:'PENDING_ASSIGNMENT',riskLevel:'NORMAL' })
  await page.route('**/api/v1/**', async route => {
    const url = new URL(route.request().url())
    if (url.pathname.endsWith('/auth/internal/me')) return route.fulfill({json:{
      accountId:'staff',tenantId:'tenant',communityId:'community',roles:['ROLE-002'],username:'fixture',displayName:'测试客服',
    }})
    if (url.pathname.endsWith('/work-orders/statistics')) return route.fulfill({status:503,json:{status:503}})
    if (url.pathname.endsWith('/work-orders')) {
      const filtered = url.searchParams.has('status')
      if (filtered) { pendingSeen = true; await gate }
      return route.fulfill({json:{total:1,items:[row(filtered ? '旧的筛选结果' : '新的全部结果')]}})
    }
    return route.fulfill({status:401,json:{}})
  })
  await page.goto('/admin/work-orders?status=PENDING_ASSIGNMENT')
  await expect.poll(()=>pendingSeen).toBe(true)
  await page.getByRole('menuitem',{name:'工单管理',exact:true}).click()
  await expect(page.getByText('新的全部结果',{exact:true}).first()).toBeVisible()
  const late=page.waitForResponse(resp=>resp.url().includes('/api/v1/work-orders?status='))
  release()
  await late
  await page.evaluate(()=>new Promise<void>(done=>requestAnimationFrame(()=>requestAnimationFrame(()=>done()))))
  await expect(page.getByText('旧的筛选结果',{exact:true})).toHaveCount(0)
  await expect(page.getByText('新的全部结果',{exact:true}).first()).toBeVisible()
})
