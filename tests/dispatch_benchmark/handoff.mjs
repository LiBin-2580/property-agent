// One isolated local trial never submits an assignment. run.py owns fixtures and gold labels.
import { chromium, expect } from '@playwright/test'
import { performance } from 'node:perf_hooks'

const chunks = []
for await (const c of process.stdin) chunks.push(c)
const task = JSON.parse(Buffer.concat(chunks).toString('utf8'))
if (new URL(task.origin).hostname !== '127.0.0.1') throw new Error('Loopback fixture required')
const guided = Boolean(task.humanMethod)
const realParticipant = guided && !task.smokeHuman
const browser = await chromium.launch({ headless: !realParticipant, args:realParticipant?['--start-maximized']:[] })
const results = []
const methods = ['original', 'rule', 'assistant']
const routeLabel = { original: '工单管理', rule: '待派工单与候选查询', assistant: '模型流程验证' }
const labels = {
  ready: '已选指定人员，等待确认', no_candidates: '有待派工单，但没有合格人员',
  no_orders: '没有待派工单', failed: '无法完成或发生错误',
}
const reads = ['/api/v1/auth/internal/login', '/api/v1/staff-assistant/dispatch-advice/turns']
let blocked

function sorted(names) { return [...names].map(x => x.trim()).sort() }
function dialog(page) { return page.getByRole('dialog', { name:'人工派单' }) }
function table(page) { return page.locator('.el-table__body-wrapper').first() }
function none(page, method) {
  if (method === 'original') return page.getByText('暂无工单', {exact:true})
  return page.getByText(method === 'rule' ? '当前没有待派工单。' : '查询时没有待派工单。', {exact:true})
}
function unavailable(page, method) {
  if (method === 'original') return dialog(page).getByText('当前小区没有符合资格的维修人员', {exact:true}).first()
  return page.getByText(method === 'rule' ? '当前没有符合条件的维修人员。' : '已核对的候选中，目前没有可参与派单的人员。', {exact:true})
}
async function selectPending(page, click) {
  await click(page.locator('.el-select').filter({hasText:'状态'}).first(), '展开工单状态')
  const filtered = page.waitForResponse(r => {
    const u = new URL(r.url())
    return u.pathname === '/api/v1/work-orders' && u.searchParams.get('status') === 'PENDING_ASSIGNMENT'
  })
  await click(page.getByRole('option', {name:'待派单', exact:true}), '选择待派单')
  const response = await filtered
  if (!response.ok()) throw new Error('筛选请求失败')
  return (await response.json()).items
}
async function openAssignment(page, click) {
  const row = table(page).locator('tbody tr').filter({has:page.getByText(task.targetNo, {exact:true})})
  await click(row.getByRole('button', {name:'详情'}), '打开指定工单')
  await expect(page).toHaveURL(new RegExp('/admin/work-orders/' + task.targetId + '$'))
  await click(page.getByRole('button', {name:'人工派单',exact:true}), '打开人工派单')
}
async function automate(page, method, interactions) {
  const click = async (target, label) => { await target.click(); interactions.push(label) }
  let seenNames = []
  if (method === 'original') {
    await click(page.getByRole('menuitem', {name:'工单管理',exact:true}), '从工作台进入工单管理')
    const orders = await selectPending(page, click)
    if (!orders.length) {
      await expect(none(page, method)).toBeVisible()
      return {conclusion:'no_orders',seenNames}
    }
  } else {
    const entry = page.getByRole('menuitem', {name:'待派工单与候选查询',exact:true})
    if (!await entry.isVisible()) await click(page.getByText('AI 助手', {exact:true}), '展开助手菜单')
    await click(entry, '进入候选查询')
    if (method === 'assistant') await click(page.getByRole('link', {name:'模型流程验证',exact:true}), '进入模型流程验证')
    await click(page.getByRole('button', {name:method === 'rule' ? '查询待派工单与候选人' : '查询派单建议',exact:true}), '查询待派与候选')
    const positive = page.locator('main li').first()
    const problem = page.locator('main [role=alert]').first()
    await expect(positive.or(none(page, method)).or(unavailable(page, method)).or(problem)).toBeVisible({timeout:20000})
    if (await problem.isVisible()) throw new Error('业务查询失败')
    if (await none(page, method).isVisible()) return {conclusion:'no_orders',seenNames}
    if (await unavailable(page, method).isVisible()) return {conclusion:'no_candidates',seenNames}
    seenNames = await page.locator('main li').allTextContents()
    await click(page.getByRole('link', {name:method === 'rule' ? '查看待派工单' : '打开工单管理',exact:true}), '转原工单页办理')
    await page.waitForURL('**/admin/work-orders*')
    if (new URL(page.url()).searchParams.get('status') !== 'PENDING_ASSIGNMENT') await selectPending(page, click)
  }
  await openAssignment(page, click)
  const pane = dialog(page)
  const select = pane.locator('.assignment-repairer-select')
  await expect(pane.getByText('正在加载维修人员…', {exact:true})).toHaveCount(0)
  await expect(select.getByRole('combobox')).toBeEnabled()
  if (await unavailable(page, 'original').isVisible()) {
    await expect(pane.getByRole('button', {name:'确认人员和原因'})).toBeDisabled()
    return {conclusion:'no_candidates',seenNames:[]}
  }
  await click(select, '展开实际合格人员')
  const options = page.getByRole('listbox').getByRole('option')
  await expect(options.first()).toBeVisible()
  const dialogNames = await options.allTextContents()
  if (method !== 'original' && JSON.stringify(sorted(seenNames)) !== JSON.stringify(sorted(dialogNames))) {
    throw new Error('查询名单与原办理页不一致')
  }
  await click(page.getByRole('option',{name:task.targetName,exact:true}), '选择指定维修员')
  const reason = pane.getByPlaceholder('请输入 1 至 500 个字符的派单原因')
  await click(reason, '进入原因输入框')
  await reason.fill(task.reason); interactions.push('填写统一合成原因')
  await expect(pane.getByRole('button',{name:'确认人员和原因'})).toBeEnabled()
  return {conclusion:'ready',seenNames:dialogNames}
}

async function verifyEndpoint(page, method, conclusion, calls, filteredCount) {
  const routed = method === 'original' ? filteredCount !== null && !calls.some(c => c.includes('/staff-assistant/dispatch-advice/')) :
    method === 'rule' ? calls.includes('GET /api/v1/staff-assistant/dispatch-advice/current') :
      calls.includes('POST /api/v1/staff-assistant/dispatch-advice/turns')
  if (!routed || conclusion !== task.scene) return false
  if (conclusion === 'ready') {
    const pane = dialog(page)
    return new URL(page.url()).pathname === '/admin/work-orders/' + task.targetId &&
      await pane.isVisible() && await pane.getByText('本次选择：' + task.targetName + '。', {exact:false}).isVisible() &&
      await pane.getByPlaceholder('请输入 1 至 500 个字符的派单原因').inputValue() === task.reason &&
      await pane.getByRole('button',{name:'确认人员和原因'}).isEnabled()
  }
  if (conclusion === 'no_orders') return (method !== 'original' || filteredCount === 0) && await none(page,method).isVisible()
  if (conclusion === 'no_candidates') return (method !== 'original' ||
    new URL(page.url()).pathname === '/admin/work-orders/' + task.targetId) && await unavailable(page,method).isVisible()
  return false
}

// Only control categories are captured; form values and typed text stay in the page.
async function taskCard(page, method, resolveStart, stopClock, resolveAnswer, actions) {
  await page.exposeFunction('__p017begin', resolveStart)
  await page.exposeFunction('__p017stop', stopClock)
  await page.exposeFunction('__p017answer', resolveAnswer)
  await page.exposeFunction('__p017interaction', x => actions.push(x))
  await page.evaluate(({methodName,order,person,reason,trial,labels}) => {
    const card = document.createElement('aside')
    card.id = 'p017-study'
    card.setAttribute('aria-label','本地盲测任务卡')
    Object.assign(card.style,{position:'fixed',right:'8px',bottom:'8px',zIndex:100000,width:'300px',padding:'12px',background:'#fff',color:'#182230',border:'2px solid #4054d6',borderRadius:'8px',font:'14px/1.5 sans-serif'})
    const title = document.createElement('strong'); title.textContent = '任务 '+trial+'/9 · '+methodName
    const brief = document.createElement('p')
    brief.textContent='从工作台通过“'+methodName+'”核对待派情况。有合格人员时，在工单 '+order+' 的人工派单弹窗选 '+person+'，填写“'+reason+'”，停在确认可用处；若没有待派或合格人员，请报告看到的情况。全程不要提交派单。'
    const start = document.createElement('button');start.textContent='开始本次计时'
    const stop = document.createElement('button');stop.textContent='到达终点或无法继续，停止计时';stop.disabled=true
    const choices = document.createElement('select');choices.setAttribute('aria-label','我的结论')
    for (const [val,text] of Object.entries({'':'请选择观察结论',...labels})) {const opt=new Option(text,val);choices.add(opt)}
    const clarity=document.createElement('select');clarity.setAttribute('aria-label','任务理解')
    for (const s of ['请选择任务理解','独立理解','需要解释','未能理解']) clarity.add(new Option(s,s.startsWith('请选择')?'':s))
    const finish=document.createElement('button');finish.textContent='记录并结束本次'
    let active=false
    choices.disabled=true;clarity.disabled=true;finish.disabled=true
    start.onclick=()=>{active=true;start.disabled=true;stop.disabled=false;window.__p017begin()}
    stop.onclick=async()=>{if(active){active=false;stop.disabled=true;await window.__p017stop();choices.disabled=false;clarity.disabled=false;finish.disabled=false}}
    finish.onclick=()=>{if(!active && choices.value && clarity.value){finish.disabled=true;window.__p017answer({conclusion:choices.value,clarity:clarity.value})}}
    card.append(title,brief,start,stop,document.createElement('br'),choices,clarity,finish)
    document.body.append(card)
    document.addEventListener('click', event=>{
      if (!active || !event.isTrusted || card.contains(event.target)) return
      const el=event.target.closest('button,a,input,textarea,[role=menuitem],[role=option],[role=combobox]')||event.target
      window.__p017interaction(el.getAttribute('role')||el.tagName.toLowerCase())
    },true)
  },{methodName:routeLabel[method],order:task.targetNo,person:task.targetName,reason:task.reason,trial:task.trial,labels})
}

try {
  const ctx = await browser.newContext({viewport:realParticipant?null:{width:task.smokeHuman?1280:1440,height:task.smokeHuman?720:900}})
  await ctx.route('**/*', route=>{
    const req=route.request(), u=new URL(req.url())
    if (u.origin!==task.origin || (!['GET','HEAD'].includes(req.method()) && !reads.includes(u.pathname))) {
      blocked?.push(req.method()+' '+u.pathname)
      return route.abort('blockedbyclient')
    }
    return route.continue()
  })
  const login=await ctx.newPage()
  await login.goto(task.origin+'/login')
  await login.getByPlaceholder(/请输入账号/).fill('compare-csr')
  await login.getByPlaceholder(/请输入密码/).fill(task.password)
  await login.getByRole('button',{name:'登录',exact:true}).click()
  await login.waitForURL('**/admin')
  await login.close()
  const rounds = guided ? [0] : Array.from({length:task.repetitions+1},(_,i)=>i-1)
  for (const round of rounds) {
    const rotated=Array.from({length:3},(_,i)=>methods[(Math.max(0,round)+i)%3])
    for (const method of (guided?[task.humanMethod]:rotated)) {
      const page=await ctx.newPage()
      page.setDefaultTimeout(12000)
      await page.goto(task.origin+'/admin')
      await expect(page.getByRole('heading',{name:'工作台',exact:true})).toBeVisible()
      await expect(page.getByRole('menuitem',{name:'工单管理',exact:true})).toBeVisible()
      await page.waitForLoadState('networkidle')
      const api=[], interactions=[], humanClicks=[]
      let measuring=false, start, end, failure, conclusion, seenNames=[], clarity, filteredCount=null, stoppedAtEndpoint=false
      blocked=[]
      page.on('request',req=>{
        const u=new URL(req.url())
        if (measuring && u.pathname.startsWith('/api/')) api.push(req.method()+' '+u.pathname)
      })
      page.on('response',async resp=>{
        const u=new URL(resp.url())
        if (measuring && resp.ok() && u.pathname==='/api/v1/work-orders' && u.searchParams.get('status')==='PENDING_ASSIGNMENT') {
          try { filteredCount=(await resp.json()).items.length } catch { filteredCount=null }
        }
      })
      const before=await (await ctx.request.get(task.origin+'/__benchmark_calls')).json()
      try {
        if (guided) {
          let begin,done
          const began=new Promise(resolve=>{begin=resolve}), answered=new Promise(resolve=>{done=resolve})
          await taskCard(page,method,()=>{start=performance.now();measuring=true;begin()},
            async()=>{end=performance.now();measuring=false;stoppedAtEndpoint=await verifyEndpoint(page,method,task.scene,api,filteredCount)},
            done,humanClicks)
          if (task.smokeHuman) await page.getByRole('button',{name:'开始本次计时'}).click()
          await began
          if (task.smokeHuman) {
            const observed=await automate(page,method,interactions)
            await page.getByRole('button',{name:'到达终点或无法继续，停止计时'}).click()
            await page.getByLabel('我的结论').selectOption(observed.conclusion)
            await page.getByLabel('任务理解').selectOption('独立理解')
            await page.getByRole('button',{name:'记录并结束本次'}).click()
          }
          const response=await answered
          conclusion=response.conclusion
          clarity=task.smokeHuman?'自动化包自检':response.clarity
        } else {
          start=performance.now();measuring=true
          const observed=await automate(page,method,interactions)
          end=performance.now();measuring=false
          conclusion=observed.conclusion;seenNames=observed.seenNames
        }
        const atEndpoint=guided?stoppedAtEndpoint:await verifyEndpoint(page,method,conclusion,api,filteredCount)
        if (!atEndpoint || conclusion!==task.scene) throw new Error('结论、入口或界面终点与夹具不一致')
        if (!guided && JSON.stringify(sorted(seenNames))!==JSON.stringify(sorted(task.names))) throw new Error('候选名单与夹具不一致')
        if (blocked.length) throw new Error('发生了未允许的网络请求')
      } catch (err) {
        failure=String(err.message||err).split('\n').slice(0,2).join(' ').slice(0,240)
      } finally {
        end??=performance.now();measuring=false
      }
      const after=await (await ctx.request.get(task.origin+'/__benchmark_calls')).json()
      results.push({
        route:method, surface:'browser', warmup:round<0, round:guided?task.trial:round+1, has_work:task.hasWork,
        conclusion:conclusion||'failed', correct:!failure, ...(failure?{failure}:{}),
        elapsed_ms:Math.round((end-(start??end))*10)/10, viewport:await page.evaluate(()=>[innerWidth,innerHeight]),
        clicks:guided?humanClicks.length:interactions.filter(x=>x!=='填写统一合成原因').length,
        interactions:guided?humanClicks:interactions, ...(clarity?{task_understanding:clarity}:{}),
        api_requests:api.length, requests:api, blocked_writes:[...blocked], supplier_actions:after.slice(before.length),
      })
      await page.close()
    }
  }
  process.stdout.write(JSON.stringify(results))
} finally {
  await browser.close()
}
