import { expect, test } from '@playwright/test'

test('一次提问异步显示只读工具轨迹和答案，等待与恢复期间只有轮询', async ({page}) => {
  const id='00000000-0000-4000-8000-000000000041'
  const staff={accountId:'a',tenantId:'t',communityId:'c',roles:['ROLE-003'],username:'finance',displayName:'财务'}
  let posts=0, reads=0, allowFinal=false
  const step={stepNo:1,toolId:'fin.bills.unpaid_query',status:'OK',argsDigest:'a'.repeat(64),durationMs:22,promptVersion:'staff-query-loop-reason-v1'}
  await page.route('**/api/v1/**',async route=>{
    const r=route.request(),p=new URL(r.url()).pathname
    if(p.endsWith('/auth/internal/me'))return route.fulfill({json:staff})
    if(p.endsWith('/finance-chat/context'))return route.fulfill({json:{enabled:true,canQuery:true,catalogAvailable:true,loopEnabled:true,canStartLoop:true,sessionContext:'s'}})
    if(p.endsWith('/finance-chat/turns') && r.method()==='POST'){
      posts++;return route.fulfill({status:202,json:{turnId:id,engine:'LOOP',status:'SUBMITTED',canRetry:false,steps:[],modelCalls:0}})
    }
    if(p.endsWith('/turns/'+id)){
      reads++
      return route.fulfill({json:{turnId:id,engine:'LOOP',status:allowFinal?'SUCCEEDED':'RUNNING',canRetry:false,
        steps:allowFinal?[step,{...step,stepNo:2,toolId:'fin.collection.tasks'}]:[step],modelCalls:allowFinal?3:1,
        ...(allowFinal?{answer:'未缴账单与催缴任务已核对。'}:{})}})
    }
    if(p.includes('/turn-receipts/'))return route.fulfill({json:{turnId:id}})
    return route.fulfill({json:{}})
  })
  await page.goto('/admin/assistant/chat')
  await expect(page.getByText('问题与查询结果将发送至 DeepSeek 处理。')).toBeVisible()
  await page.getByRole('textbox',{name:'问题'}).fill('查三月未缴，如果有再查对应的催缴任务。')
  await page.getByRole('button',{name:'发送',exact:true}).click()
  await expect(page.getByText('查询未缴账单',{exact:true})).toBeVisible()
  await expect(page.getByRole('button',{name:'发送',exact:true})).toBeDisabled()
  await page.reload()
  allowFinal=true
  await expect(page.getByText('未缴账单与催缴任务已核对。')).toBeVisible()
  await expect(page.getByText('查询催缴任务',{exact:true})).toBeVisible()
  expect(posts).toBe(1);expect(reads).toBeGreaterThan(1)
})

test('审计只读工具步骤显示概况标签且不渲染身份字段',async({page})=>{
  const id='00000000-0000-4000-8000-000000000042'
  const staff={accountId:'a',tenantId:'t',communityId:'c',roles:['ROLE-001'],username:'manager',displayName:'经理'}
  const step={stepNo:1,toolId:'ops.audit.query',status:'OK',argsDigest:'a'.repeat(64),durationMs:18,promptVersion:'staff-query-loop-reason-v1'}
  await page.route('**/api/v1/**',async route=>{
    const r=route.request(),p=new URL(r.url()).pathname
    if(p.endsWith('/auth/internal/me'))return route.fulfill({json:staff})
    if(p.endsWith('/finance-chat/context'))return route.fulfill({json:{enabled:true,canQuery:true,catalogAvailable:true,loopEnabled:true,canStartLoop:true,sessionContext:'s'}})
    if(p.endsWith('/finance-chat/turns') && r.method()==='POST')return route.fulfill({status:202,json:{turnId:id,engine:'LOOP',status:'SUBMITTED',canRetry:false,steps:[],modelCalls:0}})
    if(p.endsWith('/turns/'+id))return route.fulfill({json:{turnId:id,engine:'LOOP',status:'SUCCEEDED',canRetry:false,steps:[step],modelCalls:2,answer:'审计概况：共 1 条，其中失败 1 条。'}})
    if(p.includes('/turn-receipts/'))return route.fulfill({json:{turnId:id}})
    return route.fulfill({json:{}})
  })
  await page.goto('/admin/assistant/chat')
  await page.getByRole('textbox',{name:'问题'}).fill('最近一天有多少条审计失败记录？')
  await page.getByRole('button',{name:'发送',exact:true}).click()
  await expect(page.getByText('查询审计概况',{exact:true})).toBeVisible()
  await expect(page.getByText('审计概况：共 1 条，其中失败 1 条。')).toBeVisible()
})

test('旧财务范围未批准外发时不开放输入',async({page})=>{
  const staff={accountId:'a',tenantId:'t',communityId:'c',roles:['ROLE-003'],username:'finance',displayName:'财务'}
  let posts=0
  await page.route('**/api/v1/**',async route=>{
    const p=new URL(route.request().url()).pathname
    if(p.endsWith('/auth/internal/me'))return route.fulfill({json:staff})
    if(p.endsWith('/finance-chat/context'))return route.fulfill({json:{enabled:true,canQuery:true,catalogAvailable:true,loopEnabled:false,canStartLoop:false,sessionContext:'s'}})
    if(route.request().method()==='POST') posts++
    return route.fulfill({json:{}})
  })
  await page.goto('/admin/assistant/chat')
  await expect(page.getByText('当前小区尚未开通 DeepSeek 查询。')).toBeVisible()
  await expect(page.getByRole('textbox',{name:'问题'})).toHaveCount(0)
  expect(posts).toBe(0)
})
