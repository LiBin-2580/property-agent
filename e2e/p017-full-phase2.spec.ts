import {expect,test} from '@playwright/test'

const api='/api/v1/staff-assistant/finance-chat'
const first='00000000-0000-4000-8000-000000000011'
const earlier='00000000-0000-4000-8000-000000000012'
const staff={accountId:'finance',tenantId:'demo',communityId:'demo',roles:['ROLE-003'],username:'finance',displayName:'财务'}
const context={sessionContext:'login',enabled:true,canQuery:true,loopEnabled:true,canStartLoop:true,catalogAvailable:true,
 conversationEnabled:true,historyEnabled:true,historyEgressEnabled:true}

test('会话历史分页、改名、删除沿用当前会话鉴权，保留当前草稿',async({page})=>{
 const requests:string[]=[]
 let title='三月对话',deleted=false
 await page.route('**/api/v1/**',async route=>{
  const req=route.request(),url=new URL(req.url()),path=url.pathname
  if(path.endsWith('/auth/internal/me'))return route.fulfill({json:staff})
  if(path===api+'/context')return route.fulfill({json:context})
  if(path.startsWith(api+'/conversations')){
   expect(req.headers()['x-expected-staff-session']).toBe('login')
   requests.push(req.method()+':'+path+url.search)
   if(req.method()==='PATCH'){title=req.postDataJSON().title;return route.fulfill({status:204})}
   if(req.method()==='DELETE'){deleted=true;return route.fulfill({status:204})}
   if(path.endsWith('/turns'))return route.fulfill({json:{items: [{turnId:url.search?earlier:first,
     createdAt:'2026-03-01T03:00:00Z',status:'SUCCEEDED',question:url.search?'早先问题':'后来问题'}],
     ...(!url.search?{nextCursor:'more-turns'}:{})}})
   return route.fulfill({json:{items:deleted?[]:[{conversationId:url.search?earlier:first,title:url.search?'第二段':title,
     lastAt:'2026-03-01T05:00:00Z'}],...(!url.search&&!deleted?{nextCursor:'more-sessions'}:{})}})
  }
  return route.fulfill({json:{}})
 })
 await page.goto('/admin/assistant/chat')
 const field=page.getByRole('textbox',{name:'问题',exact:true})
 await field.fill('尚未发送的输入')
 await page.getByRole('button',{name:'历史对话',exact:true}).click()
 const history=page.getByRole('region',{name:'历史对话'})
 await expect(history.getByRole('option',{name:/三月对话/})).toHaveCount(1)
 await history.getByRole('button',{name:'更多会话',exact:true}).click()
 await expect(history.getByRole('option',{name:/第二段/})).toHaveCount(1)
 const list=history.getByRole('listbox',{name:'最近保存的对话（上海时间）'})
 await list.locator(`[data-conversation-id="${first}"]`).click()
 await history.getByRole('button',{name:'读取更早问答',exact:true}).click()
 await expect(history.getByRole('region',{name:'已保存的问答'}).getByRole('listitem').first()).toContainText('早先问题')
 await history.getByRole('button',{name:'修改标题',exact:true}).click()
 await history.getByRole('textbox',{name:'对话标题'}).fill('三月已核对')
 await history.getByRole('button',{name:'保存标题',exact:true}).click()
 await expect(history.getByRole('option',{name:/三月已核对/})).toHaveCount(1)
 await list.locator(`[data-conversation-id="${first}"]`).click()
 await history.getByRole('button',{name:'删除对话',exact:true}).click()
 await history.getByRole('button',{name:'确认删除',exact:true}).click()
 await expect(history.getByText('暂无可回看的对话。')).toBeVisible()
 await expect(field).toHaveValue('尚未发送的输入')
 expect(requests.some(x=>x.includes('cursor=more-turns'))).toBe(true)
 expect(requests.filter(x=>x.startsWith('DELETE:'))).toHaveLength(1)
})

test('已受理轮用实时步骤显示，主动停止沿用同一轮不重发',async({page})=>{
 let submits=0,streams=0,stops=0
 await page.route('**/api/v1/**',async route=>{
  const req=route.request(),path=new URL(req.url()).pathname
  if(path.endsWith('/auth/internal/me'))return route.fulfill({json:staff})
  if(path===api+'/context')return route.fulfill({json:{...context,streamEnabled:true}})
  if(path===api+'/turns'&&req.method()==='POST'){
   submits++;return route.fulfill({status:202,json:{turnId:first,conversationId:first,status:'SUBMITTED',canRetry:false}})
  }
  if(path.endsWith('/stream')){
   streams++
   expect(req.headers()['x-expected-staff-session']).toBe('login')
   return route.fulfill({contentType:'text/event-stream',body:'id: 1\nevent: snapshot\ndata: '+
    JSON.stringify({turnId:first,conversationId:first,status:'RUNNING',canRetry:false,activeTool:{stepNo:1,toolId:'fin.bills.unpaid_query'}})+'\n\n'})
  }
  if(path.endsWith('/stop')){
   stops++;expect(req.headers()['x-expected-staff-session']).toBe('login')
   return route.fulfill({json:{turnId:first,conversationId:first,status:'CANCELLED',canRetry:false}})
  }
  if(path===api+'/turns/'+first)return route.fulfill({json:{turnId:first,conversationId:first,status:'RUNNING',canRetry:false}})
  return route.fulfill({json:{}})
 })
 await page.goto('/admin/assistant/chat')
 await page.getByRole('textbox',{name:'问题',exact:true}).fill('查三月未缴')
 await page.getByRole('button',{name:'发送',exact:true}).click()
 await expect(page.getByText('正在执行：查询未缴账单',{exact:true})).toBeVisible()
 await page.getByRole('button',{name:'停止查询',exact:true}).click()
 await expect(page.getByText('本轮已停止。',{exact:true})).toBeVisible()
 expect([submits,stops]).toEqual([1,1])
 expect(streams).toBeGreaterThanOrEqual(1)
})

test('停止确认后，到达较晚的轮询状态不能覆盖已停止',async({page})=>{
 let release:()=>void=()=>{}
 const held=new Promise<void>(resolve=>{release=resolve})
 let requested:()=>void=()=>{}
 const pollStarted=new Promise<void>(resolve=>{requested=resolve})
 let gotLate=false
 await page.route('**/api/v1/**',async route=>{
  const req=route.request(),path=new URL(req.url()).pathname
  if(path.endsWith('/auth/internal/me'))return route.fulfill({json:staff})
  if(path===api+'/context')return route.fulfill({json:{...context,streamEnabled:true}})
  if(path===api+'/turns'&&req.method()==='POST')
   return route.fulfill({status:202,json:{turnId:first,conversationId:first,status:'SUBMITTED',canRetry:false}})
  if(path.endsWith('/stream'))return route.fulfill({status:503,json:{code:'SERVICE_UNAVAILABLE'}})
  if(path.endsWith('/stop'))return route.fulfill({json:{turnId:first,conversationId:first,status:'CANCELLED',canRetry:false}})
  if(path===api+'/turns/'+first){
    requested()
    await held
    await route.fulfill({json:{turnId:first,conversationId:first,status:'RUNNING',canRetry:false}})
    gotLate=true
    return
  }
  return route.fulfill({json:{}})
 })
 await page.goto('/admin/assistant/chat')
 await page.getByRole('textbox',{name:'问题',exact:true}).fill('查三月未缴')
 await page.getByRole('button',{name:'发送',exact:true}).click()
 try {
  await pollStarted
  await page.getByRole('button',{name:'停止查询',exact:true}).click()
  await expect(page.getByText('本轮已停止。',{exact:true})).toBeVisible()
 } finally {release()}
 await expect.poll(()=>gotLate).toBe(true)
 await expect(page.getByRole('button',{name:'停止查询',exact:true})).toHaveCount(0)
 await expect(page.getByText('本轮已停止。',{exact:true})).toBeVisible()
})
