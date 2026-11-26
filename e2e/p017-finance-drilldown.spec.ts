import { expect, test, type Page, type Route } from '@playwright/test'

const chatPath = '/admin/assistant/chat'
const billsPath = '/admin/billing/bills'
const api = '/api/v1/staff-assistant/finance-chat'
const uuid = (n: number) => '00000000-0000-4000-8000-' + String(n).padStart(12, '0')
const staff = { accountId: 'staff', tenantId: 'tenant', communityId: 'community', roles: ['ROLE-003'], username: 'finance', displayName: '财务' }

async function fixture(page: Page) {
  const state = { expired: false, paged: false, blockDetail: Promise.resolve(), detailReads: 0, resolves: 0, session: 'session-A', listReads: 0, trendReads: 0, chosenIds: [] as string[], payerReads: [] as number[], candidateSources: [] as string[], candidateOffsets: [] as number[] }
  const m01 = { billChoiceRef:'select-first', no:'M01', unitName:'U01', periodStart:'2026-03-01',periodEnd:'2026-03-31',dueDate:'2026-03-31',status:'PARTIALLY_PAID',amount:'120.00',paidAmount:'20.00',unpaidAmount:'100.00' }
  const m02 = {...m01,billChoiceRef:'select-second',no:'M02',unitName:'U02',dueDate:'2026-04-15',status:'CONFIRMED_UNPAID',amount:'60.00',paidAmount:'0.00',unpaidAmount:'60.00'}
  let turn = 0
  await page.route('**/api/v1/**', async route => {
    const req = route.request()
    const path = new URL(req.url()).pathname
    if (path.endsWith('/auth/internal/me')) return route.fulfill({json:staff})
    if (path.endsWith('/auth/owner/me')) return route.fulfill({status:401,json:{}})
    if (path === api+'/context') return route.fulfill({json:{sessionContext:state.session,enabled:true,canQuery:true,catalogAvailable:true,loopEnabled:true,canStartLoop:true}})
    if (path === api+'/turns') {
      const late = Boolean(turn++)
      return route.fulfill({json:{ turnId:uuid(turn),status:'SUCCEEDED',canRetry:false,
        filters:{period:'2026-03',feeType:'PROPERTY_FEE',asOfDate:'2026-04-20',minArrearsDays:late?15:null},
        result:{people:state.paged?11:2,bills:state.paged?111:late?2:3,amount:state.paged?'1760.00':late?'180.00':'240.00',unassignedBills:0,unassignedAmount:'0.00',billNos:state.paged?Array.from({length:100},(_,i)=>'B'+i):['M01'],readAt:'2026-04-20T00:00:00Z'} }})
    }
    if (path.startsWith(api+'/turns/')) {
      const parts = path.split('/')
      const source = parts.at(-2)!
      const late = source === uuid(2)
      const body = req.postDataJSON()
      expect(req.headers()['x-expected-staff-session']).toBe('session-A')
      expect(req.headers()['x-expected-overview-scope']).toBe('staff/tenant/community/ROLE-003')
      if (parts.at(-1)==='payers') {
        state.payerReads.push(body.offset)
        if (state.paged) {
          const rows=Array.from({length:11},(_,i)=>({payerGroupRef:'payer-'+i,payerName:i===0 || i===10?'张三':'合成责任人'+i,unitHint:'房屋'+i,bills:i===10?11:10,amount:'160.00'}))
          return route.fulfill({json:{items:rows.slice(body.offset,body.offset+body.limit),total:rows.length,offset:body.offset,limit:body.limit}})
        }
        return route.fulfill({json:{items:[{payerGroupRef:late?'payer-late':'payer-all',payerName:'张三',unitHint:'U01',bills:late?1:2,amount:late?'100.00':'160.00'}],total:1,offset:body.offset,limit:body.limit}})
      }
      if (parts.at(-1)==='payer-bills') {
        state.candidateOffsets.push(body.offset)
        if (state.paged) {
          expect(body.payerGroupRef).toBe('payer-10')
          const rows=Array.from({length:11},(_,i)=>i===10?m02:{...m01,billChoiceRef:'choice-'+i,no:'Q'+i,amount:'10.00',paidAmount:'0.00',unpaidAmount:'10.00',status:'CONFIRMED_UNPAID'})
          return route.fulfill({json:{items:rows.slice(body.offset,body.offset+body.limit),total:rows.length,offset:body.offset,limit:body.limit}})
        }
        expect(body.payerGroupRef).toBe(late?'payer-late':'payer-all')
        state.candidateSources.push(source)
        return route.fulfill({json:{items:late?[m01]:[m01,m02],total:late?1:2,offset:body.offset,limit:body.limit}})
      }
      if (parts.at(-1)==='bill-selection') {
        state.resolves++
        if (state.session!=='session-A') return route.fulfill({status:403,json:{status:403,detail:'会话已变更'}})
        expect(source).toBe(uuid(1))
        expect(body.billChoiceRef).toBe('select-second')
        if (state.expired) return route.fulfill({status:409,json:{status:409,detail:'请重新选择账单'}})
        return route.fulfill({json:{billId:uuid(102),version:'4'}})
      }
    }
    if (path.endsWith('/bills/'+uuid(102))) {
      state.detailReads++
      state.chosenIds.push(path)
      await state.blockDetail
      return route.fulfill({json:{...m02,id:uuid(102),ownerName:'张三',feeType:'PROPERTY_FEE',unitId:uuid(202),version:'4',payments:[],adjustments:[]}})
    }
    if (path === '/api/v1/bills') {
      state.listReads++
      return route.fulfill({json:{items:[{...m02,id:uuid(102),ownerName:'张三',feeType:'PROPERTY_FEE',version:'4'}],total:1,limit:20,offset:0}})
    }
    if (path.endsWith('/billing/stats/trend')) {
      state.trendReads++
      return route.fulfill({status:503,json:{detail:'无趋势'}})
    }
    return route.fulfill({json:{items:[],total:0}})
  })
  return state
}

async function ask(page: Page,text:string) {
  await page.getByRole('textbox',{name:'问题'}).fill(text)
  await page.getByRole('button',{name:'发送',exact:true}).click()
}
async function selectPayer(entry: ReturnType<Page['locator']>) {
  await entry.getByRole('button',{name:'查看缴费责任人'}).click()
  await entry.getByRole('button',{name:'张三',exact:true}).click()
}

test('每条回答保留自己的责任人筛选，明确选择 M02 后在原账单抽屉显示单笔金额', async ({page})=>{
  const state=await fixture(page)
  await page.goto(chatPath)
  await ask(page,'三月未缴人数')
  const all=page.locator('.exchange').nth(0)
  await selectPayer(all)
  const regular=all.getByRole('region',{name:'张三的账单'})
  await expect(regular.getByRole('button',{name:'查看 M01 详情'})).toBeVisible()
  await expect(regular.getByRole('button',{name:'查看 M02 详情'})).toBeVisible()
  const first=regular.getByRole('listitem').filter({has:page.getByRole('button',{name:'查看 M01 详情'})})
  const second=regular.getByRole('listitem').filter({has:page.getByRole('button',{name:'查看 M02 详情'})})
  for (const value of ['U01','部分缴费','120.00 元','20.00 元','2026-03-31','未收 100.00 元']) {
    await expect(first.getByText(value,{exact:true})).toBeVisible()
  }
  for (const value of ['U02','未缴','60.00 元','0.00 元','2026-04-15','未收 60.00 元']) {
    await expect(second.getByText(value,{exact:true})).toBeVisible()
  }
  await expect(all.getByText('160.00',{exact:true})).toBeVisible()
  await ask(page,'只看逾期满15天')
  const late=page.locator('.exchange').nth(1)
  await selectPayer(late)
  const filtered=late.getByRole('region',{name:'张三的账单'})
  await expect(filtered.getByRole('button',{name:'查看 M01 详情'})).toBeVisible()
  await expect(filtered.getByRole('button',{name:'查看 M02 详情'})).toHaveCount(0)
  await regular.getByRole('button',{name:'查看 M02 详情'}).click()
  await expect(page).toHaveURL(new RegExp(billsPath+'$'))
  const drawer=page.getByRole('dialog',{name:'账单详情'})
  await expect(drawer).toBeVisible()
  await expect(drawer.locator('.bill-detail-code')).toHaveText('M02')
  await expect(drawer.locator('.bill-detail-summary-card strong').first()).toContainText('60.00')
  await expect(drawer.locator('.bill-detail-summary-card strong').nth(1)).toContainText('0.00')
  await expect(drawer.locator('.bill-detail-summary-card strong').nth(2)).toContainText('60.00')
  await expect(drawer.getByRole('button',{name:'登记缴费'})).toHaveCount(0)
  expect(state.candidateSources).toEqual([uuid(1),uuid(2)])
  expect(state.chosenIds).toEqual(['/api/v1/bills/'+uuid(102)])
  expect(state.resolves).toBe(2)
  expect([state.listReads,state.trendReads]).toEqual([0,0])
  const saved=await page.evaluate(()=>JSON.stringify([location.href,history.state,sessionStorage,localStorage]))
  for (const privateValue of ['M02','select-second','payer-all',uuid(102),'160.00']) expect(saved).not.toContain(privateValue)
  await page.reload()
  await expect(page.getByRole('dialog',{name:'账单详情'})).toHaveCount(0)
  expect(state.detailReads).toBe(1)
})

test('等待详情期间账单退出原条件，页面不呈现已返回的旧金额', async ({page})=>{
  const state=await fixture(page)
  let release!:()=>void
  state.blockDetail = new Promise<void>(done=>{release=done})
  await page.goto(chatPath)
  await ask(page,'三月未缴人数')
  const all=page.locator('.exchange').first()
  await selectPayer(all)
  await all.getByRole('button',{name:'查看 M02 详情'}).click()
  await expect.poll(()=>state.detailReads).toBe(1)
  state.expired=true
  release()
  await expect(page.getByRole('alert').filter({hasText:/重新选择/})).toBeVisible()
  await expect(page.getByRole('dialog',{name:'账单详情'})).toHaveCount(0)
  expect(state.resolves).toBe(2)
})

test('依照服务器页码选中同名责任人，下一页账单可单独打开', async ({page}) => {
  const state=await fixture(page)
  state.paged=true
  await page.setViewportSize({width:390,height:844})
  await page.goto(chatPath)
  await ask(page,'三月未缴人数')
  const entry=page.locator('.exchange').first()
  await expect(entry.getByText(/汇总包含全部 111 张账单/)).toBeVisible()
  await entry.getByRole('button',{name:'查看缴费责任人'}).click()
  await entry.getByRole('button',{name:'下一页责任人'}).click()
  await entry.getByRole('row').filter({hasText:'房屋10'}).getByRole('button',{name:'张三',exact:true}).click()
  await entry.getByRole('button',{name:'下一页账单'}).click()
  await entry.getByRole('button',{name:'查看 M02 详情'}).click()
  const drawer=page.getByRole('dialog',{name:'账单详情'})
  await expect(drawer.locator('.bill-detail-code')).toHaveText('M02')
  expect(state.payerReads).toEqual([0,10])
  expect(state.candidateOffsets).toEqual([0,10])
  expect(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth)).toBe(true)
  await page.evaluate(()=>window.dispatchEvent(new Event('blur')))
  await expect(drawer).toBeHidden()
  await page.evaluate(()=>window.dispatchEvent(new Event('focus')))
  await expect(page.locator('.bill-detail-code')).toHaveCount(0)
  await expect(page.getByText(/张三|M02|60\.00/)).toHaveCount(0)
  expect([state.listReads,state.trendReads]).toEqual([0,0])
})

test('选择时的财务会话已换，已返回的详情不再展示', async ({page})=>{
  const state=await fixture(page)
  let release!:()=>void
  state.blockDetail=new Promise<void>(done=>{release=done})
  await page.goto(chatPath)
  await ask(page,'三月未缴人数')
  const entry=page.locator('.exchange').first()
  await selectPayer(entry)
  await entry.getByRole('button',{name:'查看 M02 详情'}).click()
  await expect.poll(()=>state.detailReads).toBe(1)
  state.session='session-B'
  release()
  await expect(page.getByRole('alert').filter({hasText:/重新选择/})).toBeVisible()
  await expect(page.locator('.bill-detail-code')).toHaveCount(0)
  await expect(page.getByText(/张三|M02|60\.00/)).toHaveCount(0)
  expect([state.listReads,state.trendReads]).toEqual([0,0])
})

test('从原账单列表仍可打开正常详情和业务操作', async ({page})=>{
  const state=await fixture(page)
  await page.goto(billsPath)
  await page.getByRole('row').filter({hasText:'M02'}).getByRole('button',{name:'详情',exact:true}).click()
  const drawer=page.getByRole('dialog',{name:'账单详情'})
  await expect(drawer.locator('.bill-detail-code')).toHaveText('M02')
  await expect(drawer.getByRole('button',{name:'登记缴费'})).toBeVisible()
  expect(state.listReads).toBeGreaterThan(0)
  expect(state.resolves).toBe(0)
})

test('懒加载转场时失焦仍进入受限空态，不加载普通账单列表', async ({page})=>{
  const state = await fixture(page)
  await page.goto(chatPath)
  await ask(page, '三月未缴人数')
  const entry = page.locator('.exchange').first()
  await selectPayer(entry)
  let intercepted!: () => void
  let release!: () => void
  const started = new Promise<void>(done => { intercepted = done })
  const hold = new Promise<void>(done => { release = done })
  await page.route(/\/BillsPage(?:-[^/]+\.js|\.vue)(?:\?|$)/, async route => {
    intercepted()
    await hold
    await route.continue()
  })
  const click = entry.getByRole('button', { name: '查看 M02 详情' }).click()
  try {
    await started
    await page.evaluate(() => window.dispatchEvent(new Event('blur')))
  } finally { release() }
  await click
  await expect(page).toHaveURL(new RegExp(billsPath+'$'))
  await expect(page.getByRole('region', {name:'工作对话账单'})).toBeVisible()
  await expect(page.getByRole('region', {name:'账单与缴费记录'})).toHaveCount(0)
  await expect(page.getByRole('link', {name:'返回工作对话'})).toBeVisible()
  expect([state.listReads,state.trendReads,state.resolves,state.detailReads]).toEqual([0,0,0,0])
})

test('账单撤权响应优先于并发读取，权限恢复后可重新查询', async ({ page }) => {
  await fixture(page)
  await page.goto(billsPath)
  const list = page.getByRole('region', { name: '账单与缴费记录' })
  const query = list.getByRole('button', { name: '查询', exact: true })
  const bill = list.getByRole('row').filter({ hasText: 'M02' })
  const summary = page.getByRole('region', { name: '页面摘要' })
  await expect(bill).toHaveCount(1)

  const match = (url: URL) => url.pathname === '/api/v1/bills'
  const pending: Route[] = []
  await page.route(match, route => { pending.push(route) })
  await query.click()
  await expect.poll(() => pending.length).toBe(1)
  await query.click()
  await expect.poll(() => pending.length).toBe(2)

  await pending[0]!.fulfill({
    status: 403, json: { type: 'about:blank', status: 403, code: 'FORBIDDEN' },
  })
  await pending[1]!.fallback()
  await expect(list.getByRole('alert')).toContainText('无权')
  await expect(bill).toHaveCount(0)
  await expect(summary).toHaveCount(0)

  await page.unroute(match)
  await query.click()
  await expect(bill).toHaveCount(1)
  await expect(summary).toContainText('¥60.00')
  await expect(list.getByRole('alert')).toHaveCount(0)
})
