import {expect, test} from '@playwright/test'

const api = '/api/v1/staff-assistant/finance-chat'
const turnId = '00000000-0000-4000-8000-000000000011'
const staff = {accountId:'finance',tenantId:'demo',communityId:'demo',roles:['ROLE-003'],username:'finance',displayName:'财务'}
const context = {sessionContext:'login',enabled:true,canQuery:true,loopEnabled:true,canStartLoop:true,catalogAvailable:true,
  conversationEnabled:true,historyEnabled:true,historyEgressEnabled:true}

test('逾期下限澄清可以选按钮和按字段继续原轮',async({page})=>{
  const posts: Record<string,unknown>[] = []
  await page.route('**/api/v1/**',async route=>{
    const request=route.request(),path=new URL(request.url()).pathname
    if(path.endsWith('/auth/internal/me'))return route.fulfill({json:staff})
    if(path===api+'/context')return route.fulfill({json:context})
    if(path===api+'/turns' && request.method()==='POST'){
      posts.push(request.postDataJSON())
      return route.fulfill({json: posts.length===1 ? {turnId,conversationId:turnId,status:'CLARIFY',canRetry:false,
        clarification:{field:'minArrearsDays',question:'要看至少逾期多少天的账单？',options:['15','30'],allowFreeText:true}}
        :{turnId:'00000000-0000-4000-8000-000000000022',conversationId:turnId,status:'SUCCEEDED',canRetry:false,answer:'已按逾期 15 天查询。'}})
    }
    return route.fulfill({json:{}})
  })
  await page.goto('/admin/assistant/chat')
  await page.getByRole('textbox',{name:'问题',exact:true}).fill('只看逾期的账单')
  await page.getByRole('button',{name:'发送',exact:true}).click()
  const option=page.getByRole('button',{name:'15 天',exact:true})
  await expect(option).toBeVisible()
  await option.focus()
  await page.keyboard.press('Enter')
  await expect(page.getByText('已按逾期 15 天查询。',{exact:true})).toBeVisible()
  expect(posts[1]).toEqual({mode:'ASK',conversationId:turnId,sourceTurnId:turnId,clarificationAnswer:'15'})
})

test('明确限额拒绝保留提问，不进入待确认回执',async({page})=>{
  let lookups=0
  await page.route('**/api/v1/**',async route=>{
    const request=route.request(),path=new URL(request.url()).pathname
    if(path.endsWith('/auth/internal/me'))return route.fulfill({json:staff})
    if(path===api+'/context')return route.fulfill({json:context})
    if(path===api+'/turns'&&request.method()==='POST'){
      return route.fulfill({status:429,headers:{'Retry-After':'32'},json:{type:'urn:problem:rate_limited',status:429,code:'RATE_LIMITED'}})
    }
    if(path.includes('turn-receipts'))lookups++
    return route.fulfill({json:{}})
  })
  await page.goto('/admin/assistant/chat')
  const field=page.getByRole('textbox',{name:'问题',exact:true})
  await field.fill('查三月未缴')
  await page.getByRole('button',{name:'发送',exact:true}).click()
  await expect(page.getByRole('alert')).toContainText('32 秒')
  await expect(field).toHaveValue('查三月未缴')
  await expect(page.getByRole('button',{name:'查找原请求',exact:true})).toHaveCount(0)
  expect(lookups).toBe(0)
})
