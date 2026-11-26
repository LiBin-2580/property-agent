import { expect, test } from '@playwright/test'

test('制度对照重读两个版本：24h和48h同时展示，撤稿后旧正文消失', async ({ page }) => {
  const me = {accountId:'staff',tenantId:'tenant',communityId:'community',roles:['ROLE-002'],username:'fixture',displayName:'合成客服'}
  const left = {id:'00000000-0000-4000-8000-000000000001',title:'报修受理制度 A',category:'报修',version:2,publishedAt:null}
  const right = {...left,id:'00000000-0000-4000-8000-000000000002',title:'报修受理制度 B',version:3,publishedAt:'2026-11-18T08:00:00Z'}
  let revoked=false, reads=0
  await page.route('**/api/v1/**', async route => {
    const url=new URL(route.request().url())
    if (url.pathname.endsWith('/auth/internal/me')) return route.fulfill({json:me})
    if (url.pathname.endsWith('/knowledge/articles/compare-options')) return route.fulfill({json:{items:revoked?[right]:[left,right],total:revoked?1:2,offset:0,limit:20}})
    if (url.pathname.endsWith('/knowledge/articles/compare')) {
      expect(route.request().headers()['x-expected-overview-scope']).toContain('staff/')
      expect(url.searchParams.get('leftVersion')).toBe('2')
      expect(url.searchParams.get('rightVersion')).toBe('3')
      reads++
      if(revoked) return route.fulfill({status:404,contentType:'application/problem+json',json:{type:'about:blank',title:'NOT_FOUND',status:404,code:'NOT_FOUND'}})
      return route.fulfill({json:{left:{...left,content:'完成时限为24小时。'},right:{...right,content:'完成时限为48小时。'},readAt:'2026-11-20T01:00:00Z',determination:'MANUAL_CONFIRMATION_REQUIRED'}})
    }
    return route.fulfill({status:401,json:{}})
  })
  await page.goto('/admin/knowledge/compare')
  await page.getByRole('row').filter({hasText:left.title}).getByRole('button',{name:'选为第一份'}).click({timeout:4000})
  await page.getByRole('row').filter({hasText:right.title}).getByRole('button',{name:'选为第二份'}).click()
  await page.getByRole('button',{name:'对照两个版本'}).click()
  await expect(page.getByText('完成时限为24小时。')).toBeVisible()
  await expect(page.getByText('完成时限为48小时。')).toBeVisible()
  await expect(page.getByText(/请知识负责人确认/)).toBeVisible()
  const stored=await page.evaluate(()=>JSON.stringify(window.sessionStorage))
  expect(stored).not.toContain('完成时限')
  expect(stored).not.toContain(left.title)
  await page.reload()
  await expect(page.getByText('完成时限为24小时。')).toBeVisible()
  revoked=true
  await page.reload()
  await expect(page.getByText(/至少一份制度已不可见/)).toBeVisible()
  await expect(page.getByText('完成时限为24小时。')).toHaveCount(0)
  await expect(page.getByText('完成时限为48小时。')).toHaveCount(0)
  expect(reads).toBeGreaterThanOrEqual(3)
})
