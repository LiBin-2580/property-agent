import { expect, test, type Page } from '@playwright/test'

const base = '/api/v1/staff-assistant/finance-chat'
const conversation = '00000000-0000-4000-8000-000000000011'
const ids = ['00000000-0000-4000-8000-000000000021', '00000000-0000-4000-8000-000000000022']
const staff = {accountId:'a', tenantId:'t', communityId:'c', roles:['ROLE-003'], username:'finance', displayName:'财务'}
const card = {field:'period', question:'要查哪个月的未缴物业费？', options:['2026-03','2026-02'], allowFreeText:true}

async function simulatedChat(page: Page, clarify = false, loseReceipt = false) {
  const posts: Record<string,unknown>[] = []
  const reads: string[] = []
  const keys = new Map<string, string>()
  let session = 'first-login'
  let history = true
  let expired = false
  const first = clarify ? '帮我查未缴' : '3月还有谁没交物业费？'
  const follow = clarify ? '2026-03' : '这些账单有催缴吗？'
  await page.route('**/api/v1/**', async route => {
    const req = route.request(), path = new URL(req.url()).pathname
    if (path.endsWith('/auth/internal/me')) return route.fulfill({json:staff})
    if (path === base+'/context') return route.fulfill({json:{
      sessionContext:session, enabled:true, loopEnabled:true, catalogAvailable:true, canQuery:true, canStartLoop:true,
      availableTools:['fin.bills.unpaid_query','fin.bills.collection_summary','fin.collection.tasks','ops.approval.query'],
      conversationEnabled:true, historyEnabled:history, historyEgressEnabled:history,
    }})
    if (path === base+'/turns' && req.method()==='POST') {
      const id = ids[posts.length]
      posts.push(req.postDataJSON()); keys.set(req.headers()['idempotency-key'], id)
      if (loseReceipt && posts.length===1) return route.fulfill({status:503,json:{code:'SERVICE_UNAVAILABLE'}})
      return route.fulfill({status:202,json:{turnId:id, conversationId:conversation, engine:'LOOP',status:'SUBMITTED',canRetry:false}})
    }
    if (path.startsWith(base+'/turn-receipts/')) {
      const id = keys.get(path.split('/').pop()!)
      return route.fulfill({status:id?200:404,json:id?{turnId:id}:{code:'NOT_FOUND'}})
    }
    if (path.startsWith(base+'/turns/')) {
      const id = path.split('/').pop()!
      reads.push(id)
      if (session!=='first-login' || expired || !ids.includes(id)) return route.fulfill({status:404,json:{code:'NOT_FOUND'}})
      const isFirst = id===ids[0]
      const answer = isFirst ? (clarify?card.question:'3月未缴共2人、3张、240.00元。') : (clarify?'已查询3月物业费。':'刚才三张账单中，M01 有一条催缴任务。')
      return route.fulfill({json:{turnId:id, conversationId:conversation,engine:'LOOP',
        status:isFirst&&clarify?'CLARIFY':'SUCCEEDED',canRetry:false,displayAvailable:history,
        ...(history?{displayQuestion:isFirst?first:follow,displayContent:answer}:{}),...(isFirst&&clarify?{clarification:card}:{answer}),
      }})
    }
    return route.fulfill({json:{}})
  })
  await page.goto('/admin/assistant/chat')
  return {posts,reads,first,follow,changeSession:()=>{session='second-login'}, expire:()=>{expired=true}, revokeHistory:()=>{history=false}}
}

async function ask(page: Page, question: string) {
  await page.getByRole('textbox',{name:'问题',exact:true}).fill(question)
  await page.getByRole('button',{name:'发送',exact:true}).click()
}

test('实收示例填入按收款登记日期汇总全部费种的问题', async ({ page }) => {
  const app = await simulatedChat(page)
  await page.getByRole('button', { name: /实收统计/ }).click()
  await expect(page.getByRole('textbox', { name: '问题', exact: true }))
    .toHaveValue('按收款登记日期，3 月全部费种实收多少？')
  expect(app.posts).toHaveLength(0)
})

test('首问受理才建会话，续问携带原轮，刷新回读且浏览器只保存定位', async ({page})=>{
  const app=await simulatedChat(page)
  expect(app.posts).toHaveLength(0)
  await ask(page,app.first)
  await expect(page.getByText('3月未缴共2人、3张、240.00元。',{exact:true})).toBeVisible()
  expect(app.posts[0]).toEqual({mode:'ASK',question:app.first,startConversation:true})
  await ask(page,app.follow)
  await expect(page.getByText('刚才三张账单中，M01 有一条催缴任务。',{exact:true})).toBeVisible()
  expect(app.posts[1]).toEqual({mode:'ASK',question:app.follow,conversationId:conversation,sourceTurnId:ids[0]})
  const saved=await page.evaluate(()=>JSON.stringify(sessionStorage))
  expect(saved).not.toContain(app.first); expect(saved).not.toContain('M01'); expect(saved).not.toContain('240.00')
  const before=app.reads.length
  await page.reload()
  await expect(page.locator('.exchange')).toHaveCount(2)
  await expect(page.locator('.exchange').first()).toContainText(app.first)
  await expect(page.locator('.exchange').last()).toContainText('M01 有一条催缴任务')
  expect(app.reads.slice(before)).toEqual(ids)
  await page.getByRole('button',{name:'新对话',exact:true}).click()
  await page.reload()
  await expect(page.getByRole('textbox',{name:'问题',exact:true})).toBeVisible()
  await expect(page.locator('.exchange')).toHaveCount(0); expect(app.posts).toHaveLength(2)
})

test('首次响应丢失按原键找回同一张澄清卡，选择账期开关联新轮',async({page})=>{
  const app=await simulatedChat(page,true,true)
  await ask(page,app.first)
  await expect(page.getByRole('button',{name:'查找原请求',exact:true})).toBeVisible()
  await page.reload()
  const choice=page.getByRole('button',{name:'2026-03',exact:true})
  await expect(choice).toBeVisible()
  await choice.focus(); await page.keyboard.press('Enter')
  await expect(page.getByText('已查询3月物业费。',{exact:true})).toBeVisible()
  expect(app.posts).toEqual([{mode:'ASK',question:app.first,startConversation:true},
    {mode:'ASK',conversationId:conversation,sourceTurnId:ids[0],clarificationAnswer:'2026-03'}])
})

test('在聊天输入框直接回答“三月”也接续原澄清轮',async({page})=>{
  const app=await simulatedChat(page,true)
  await ask(page,app.first)
  await expect(page.getByRole('button',{name:'2026-03',exact:true})).toBeVisible()
  await ask(page,'三月')
  await expect(page.getByText('已查询3月物业费。',{exact:true})).toBeVisible()
  expect(app.posts[1]).toEqual({mode:'ASK',conversationId:conversation,sourceTurnId:ids[0],clarificationAnswer:'3月'})
})

test('同账号新登录不读取前次会话的定位',async({page})=>{
  const app=await simulatedChat(page)
  await ask(page,app.first)
  await expect(page.getByText('3月未缴共2人、3张、240.00元。',{exact:true})).toBeVisible()
  const count=app.reads.length
  app.changeSession()
  await page.reload()
  await expect(page.getByRole('textbox',{name:'问题',exact:true})).toBeVisible()
  expect(app.reads).toHaveLength(count); await expect(page.locator('.exchange')).toHaveCount(0)
  expect(await page.evaluate(()=>JSON.stringify(sessionStorage))).not.toContain(conversation)
})

test('历史来源全部过期后下次提问重新受理新会话',async({page})=>{
  const app=await simulatedChat(page)
  await ask(page,app.first)
  await expect(page.getByText('3月未缴共2人、3张、240.00元。',{exact:true})).toBeVisible()
  app.expire()
  await page.reload()
  await expect(page.getByRole('textbox',{name:'问题',exact:true})).toBeVisible()
  await expect(page.locator('.exchange')).toHaveCount(0)
  await ask(page,app.first)
  await expect.poll(()=>app.posts.length).toBe(2)
  expect(app.posts[1]).toEqual({mode:'ASK',question:app.first,startConversation:true})
})

test('撤销历史展示后刷新不会把短时结果当作历史重新显示',async({page})=>{
  const app=await simulatedChat(page)
  await ask(page,app.first)
  const old=page.getByText('3月未缴共2人、3张、240.00元。',{exact:true})
  await expect(old).toBeVisible()
  app.revokeHistory()
  await page.reload()
  await expect(page.getByRole('textbox',{name:'问题',exact:true})).toBeVisible()
  await expect(old).toHaveCount(0)
  expect(app.posts).toHaveLength(1)
})

test('升级前遗留回执仅在员工显式核对后读取原轮，不重新发送',async({page})=>{
  const token='00000000-0000-4000-8000-000000000099'
  const user={...staff,accountId:'older',tenantId:'test-t',communityId:'test-c'}
  let receipts=0,posts=0
  await page.addInitScript(({key,token})=>sessionStorage.setItem(key,token), {key:'finance-chat:pending:older/test-t/test-c/ROLE-003',token})
  await page.route('**/api/v1/**',async route=>{
    const path=new URL(route.request().url()).pathname
    if (path.endsWith('/auth/internal/me'))return route.fulfill({json:user})
    if (path===base+'/context')return route.fulfill({json:{sessionContext:'active-legacy',enabled:true,loopEnabled:true,catalogAvailable:true,canQuery:true,canStartLoop:true}})
    if (path===base+'/turn-receipts/'+token){receipts++;return route.fulfill({json:{turnId:ids[0]}})}
    if (path===base+'/turns/'+ids[0])return route.fulfill({json:{turnId:ids[0],engine:'LOOP',canRetry:false,status:'SUCCEEDED',answer:'原请求已完成'}})
    if (route.request().method()==='POST')posts++
    return route.fulfill({json:{}})
  })
  await page.goto('/admin/assistant/chat')
  const button=page.getByRole('button',{name:'查找原请求',exact:true})
  await expect(button).toBeVisible()
  expect(receipts).toBe(0)
  await button.click()
  await expect(page.getByText('原请求已完成',{exact:true})).toBeVisible()
  expect(receipts).toBe(1);expect(posts).toBe(0)
})

test('首问已受理后仅撤销历史许可，仍用原键核验在途请求',async({page})=>{
  let posts=0, receipts=0
  await page.route('**/api/v1/**',async route=>{
    const path=new URL(route.request().url()).pathname
    if(path.endsWith('/auth/internal/me')) return route.fulfill({json:staff})
    if(path===base+'/context') return route.fulfill({json:{sessionContext:'same-login',enabled:true,loopEnabled:true,
      canQuery:true,canStartLoop:true,catalogAvailable:true,conversationEnabled:true,historyEnabled:posts===0,historyEgressEnabled:posts===0}})
    if(path===base+'/turns' && route.request().method()==='POST') {
      posts++
      return route.fulfill({status:202,json:{turnId:ids[0],conversationId:conversation,engine:'LOOP',status:'SUBMITTED',canRetry:false}})
    }
    if(path.startsWith(base+'/turn-receipts/')) { receipts++; return route.fulfill({json:{turnId:ids[0]}}) }
    if(path===base+'/turns/'+ids[0]) return route.fulfill({json:{turnId:ids[0],conversationId:conversation,engine:'LOOP',
      status:'SUCCEEDED',canRetry:false,displayAvailable:false}})
    return route.fulfill({json:{}})
  })
  await page.goto('/admin/assistant/chat')
  await ask(page,'3 月未缴')
  await expect.poll(()=>receipts).toBe(1)
  await expect(page.getByText('本轮只保留查询状态。')).toBeVisible()
  expect(posts).toBe(1)
})
