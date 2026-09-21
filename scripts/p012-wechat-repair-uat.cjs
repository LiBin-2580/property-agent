// Real WeChat simulator UAT. Requires an already enabled CLI automation socket.
// Credentials come from the local environment. Creates one labelled fixture,
// changes its version through the manager API, and exercises compiled UI events.
// This SDK/DevTools combination hangs on Page.getElements: use real render-layer
// selector queries + the event binding from built WXML, not mocked API responses.
// This covers platform rendering/events/API integration, not native physical taps.
const assert = require('node:assert/strict')
assert.equal(process.env.P012_WECHAT_UAT, '1', 'Opt-in required: P012_WECHAT_UAT=1 creates a disposable fixture')
const path = require('node:path')
const fs = require('node:fs/promises')
const automator = require(process.env.MP_AUTOMATOR_MODULE || 'miniprogram-automator')
const base = process.env.MINIAPP_API_BASE_URL || 'http://127.0.0.1:8080/api/v1'
const evidence = path.resolve(__dirname, '../evidence/screenshots')
const build = path.resolve(__dirname, '../apps/miniapp/dist/build/mp-weixin')
const pause = ms => new Promise(resolve => setTimeout(resolve, ms))
function env(key) { assert(process.env[key], `Missing ${key}`); return process.env[key] }

function client() {
  const cookies = new Map()
  return async function request(url, method = 'GET', body, headers = {}) {
    const response = await fetch(base + url, {
      method, headers: { 'Content-Type': 'application/json',
        Cookie: [...cookies].map(([key, value]) => `${key}=${value}`).join('; '),
        ...(cookies.has('XSRF-TOKEN') ? { 'X-XSRF-TOKEN': cookies.get('XSRF-TOKEN') } : {}), ...headers },
      body: body === undefined ? undefined : JSON.stringify(body), signal: AbortSignal.timeout(15000),
    })
    for (const cookie of response.headers.getSetCookie()) {
      const [pair] = cookie.split(';'); const split = pair.indexOf('=')
      cookies.set(pair.slice(0, split), pair.slice(split + 1))
    }
    const text = await response.text()
    const data = text ? JSON.parse(text) : null
    if (!response.ok) throw new Error(`${method} ${url}: ${response.status} ${data?.code || data?.title}`)
    return data
  }
}
async function until(fn, label) {
  const deadline = Date.now() + 20000
  while (Date.now() < deadline) { if (await fn()) return; await pause(200) }
  throw new Error(`Timed out: ${label}`)
}
async function bounded(promise, label) {
  let timer
  try { return await Promise.race([promise, new Promise((_, reject) => { timer = setTimeout(() => reject(new Error(`Timeout: ${label}`)), 12000) })]) }
  finally { clearTimeout(timer) }
}
async function visible(mini, selector) {
  return mini.evaluate(selector => new Promise(resolve => {
    wx.createSelectorQuery().selectAll(selector).boundingClientRect(items => resolve(items.filter(item => item.width > 0 && item.height > 0))).exec()
  }), selector)
}
async function event(mini, selector, type = 'tap', value, index = 0) {
  console.log(`UI_EVENT ${type} ${selector} index=${index}`)
  await until(async () => (await visible(mini, selector)).length > index, `rendered ${selector}`)
  const page = await mini.currentPage()
  const wxml = await fs.readFile(path.join(build, `${page.path}.wxml`), 'utf8')
  const tags = [...wxml.matchAll(/<[^>]+class="[^"]+"[^>]*>/g)].map(match => match[0])
    .filter(tag => tag.match(/class="([^"]+)"/)[1].includes(selector.slice(1)))
  const binding = tags[index]?.match(new RegExp(`bind${type}="\\{\\{(\\w+)\\}\\}"`))?.[1]
  assert(binding, `Missing compiled ${type} binding for ${selector}`)
  await mini.evaluate((binding, type, value) => {
    const page = getCurrentPages().slice(-1)[0]
    const handler = page[page.data[binding]]
    if (typeof handler !== 'function') throw new Error('Missing current compiled event handler')
    handler.call(page, { type, timeStamp: Date.now(), target: { dataset: {} }, currentTarget: { dataset: {} }, detail: type === 'input' ? { value, cursor: value.length } : {} })
    return true
  }, binding, type, value)
  await pause(100)
}
async function rendered(mini, key) {
  return mini.evaluate(key => getCurrentPages().slice(-1)[0].data[key], key)
}
async function navigate(mini, method, url) {
  const result = await mini.evaluate((method, url) => new Promise(resolve => {
    wx[method]({ url, success: () => resolve({ ok: true }), fail: error => resolve({ ok: false, message: error.errMsg }) })
  }), method, url)
  assert(result.ok, result.message)
  await until(async () => (await mini.currentPage())?.path === url.split('?')[0].replace(/^\//, ''), 'navigation completes')
  await pause(500)
}

;(async () => {
  const manager = client()
  const owner = client()
  let mini
  let sampleId
  try {
    await manager('/auth/internal/login', 'POST', { username: env('MINIAPP_MANAGER_USERNAME'), password: env('MINIAPP_MANAGER_PASSWORD') })
    const ownerMe = await owner('/auth/owner/login', 'POST', { phone: env('MINIAPP_OWNER_PHONE'), password: env('MINIAPP_OWNER_PASSWORD') })
    const accounts = await manager('/admin/accounts?offset=0&limit=100')
    const repairer = accounts.items.find(item => item.username === env('MINIAPP_REPAIR_USERNAME'))
    assert(repairer)
    const key = `p012-wechat-uat-${Date.now()}`
    const created = process.env.MP_SAMPLE_ID ? await manager(`/work-orders/${process.env.MP_SAMPLE_ID}`) : await manager('/work-orders', 'POST', {
      unitId: ownerMe.units[0].unitId, category: '水管维修',
      description: `P012 微信拒单/冲突验收 ${key}`, contactPhone: ownerMe.phone,
    }, { 'Idempotency-Key': key })
    sampleId = created.id
    assert(created.description.startsWith('P012 微信拒单/冲突验收 '), 'Only use a labelled disposable fixture')
    if (process.env.MP_SAMPLE_ID) assert.equal(created.status, 'PENDING_ACCEPTANCE', 'Never reassign an already rejected evidence fixture')
    const assigned = created.status === 'PENDING_ACCEPTANCE' ? created : await manager(`/work-orders/${sampleId}/assignments`, 'POST', {
      repairerId: repairer.id, reason: 'P012 微信平台拒单/冲突验收',
    }, { 'If-Match': created.version, 'Idempotency-Key': `${key}-assign` })
    assert.equal(assigned.status, 'PENDING_ACCEPTANCE')
    console.log(`UAT_SAMPLE id=${sampleId} no=${created.no} version=${assigned.version}`)

    mini = await automator.connect({ wsEndpoint: process.env.MP_WS_ENDPOINT || 'ws://127.0.0.1:9420' })
    console.log('AUTOMATOR_CONNECTED')
    const send = mini.connection.send.bind(mini.connection)
    mini.connection.send = (method, params) => bounded(send(method, params), method).catch(error => { throw new Error(`${method}: ${error.message}`) })
    await fs.mkdir(evidence, { recursive: true })
    await navigate(mini, 'reLaunch', '/pages/login/index')
    console.log('LOGIN_PAGE_READY')
    await event(mini, '.identity-button', 'tap', undefined, 1)
    await event(mini, '.field-input', 'input', env('MINIAPP_REPAIR_USERNAME'), 0)
    await event(mini, '.field-input', 'input', env('MINIAPP_REPAIR_PASSWORD'), 1)
    await event(mini, '.login-button')
    await until(async () => (await mini.currentPage())?.path === 'pages-repair/home/index', 'repair login')
    console.log('REPAIR_LOGIN_OK')
    await navigate(mini, 'reLaunch', '/pages-repair/work-orders/index')
    console.log('REPAIR_LIST_READY')
    await until(async () => (await rendered(mini, 'i'))?.some(item => item.a === created.no), 'sample present in initial list')
    console.log('SAMPLE_IN_LIST')
    await navigate(mini, 'navigateTo', `/pages-repair/work-orders/detail?id=${sampleId}`)
    console.log('DETAIL_READY')
    await until(async () => (await visible(mini, '.warning-action')).length === 1, 'reject action visible')
    assert.equal(await rendered(mini, 'h'), '待接单')
    console.log('WECHAT_LOGIN_AND_DETAIL_PASS')
    await mini.screenshot({ path: path.join(evidence, 'P012-5-wechat-reject-before-20260921.png') })
    await event(mini, '.warning-action')
    await event(mini, '.textarea', 'input', 'P012：该类型需重新派单')

    // Change the version using the public manager API while this page is stale.
    const updated = await manager(`/work-orders/${sampleId}/expected-completion`, 'PUT', {
      expectedCompletionAt: new Date(Date.now() + 86400000).toISOString(), reason: 'P012 并发版本冲突验证',
    }, { 'If-Match': assigned.version })
    assert.notEqual(updated.version, assigned.version)
    await event(mini, '.submit-action')
    await until(async () => !(await visible(mini, '.action-form')).length && (await visible(mini, '.expected')).length === 1, 'obsolete form closes and refreshed expected completion appears after 409')
    await mini.screenshot({ path: path.join(evidence, 'P012-5-wechat-version-conflict-20260921.png') })
    const afterConflict = await manager(`/work-orders/${sampleId}`)
    assert.equal(afterConflict.status, 'PENDING_ACCEPTANCE')
    assert.equal(afterConflict.version, updated.version)
    assert(!afterConflict.timeline.some(event => event.action === 'ASSIGNMENT_REJECTED'))
    assert.equal((await visible(mini, '.warning-action')).length, 1)
    assert.equal((await visible(mini, '.expected')).length, 1)
    console.log('WECHAT_CONFLICT_PASS refreshed_form_closed=true no_reject_side_effect=true')

    await event(mini, '.warning-action')
    await event(mini, '.textarea', 'input', 'P012 微信验收：该类型需重新派单')
    await event(mini, '.submit-action')
    await until(async () => (await mini.currentPage())?.path === 'pages-repair/work-orders/index', 'return to list after reject')
    await until(async () => !(await rendered(mini, 'b')) && !(await rendered(mini, 'd')) && !(await rendered(mini, 'i'))?.some(item => item.a === created.no), 'repair list refresh and removes sample')
    await mini.screenshot({ path: path.join(evidence, 'P012-5-wechat-reject-after-20260921.png') })
    const final = await manager(`/work-orders/${sampleId}`)
    assert.equal(final.status, 'PENDING_ASSIGNMENT')
    assert.equal(final.assignedRepairerId, null)
    assert.equal(final.timeline.filter(event => event.action === 'ASSIGNMENT_REJECTED').length, 1)
    assert(final.assignmentHistory.some(item => item.rejectReason === 'P012 微信验收：该类型需重新派单'))
    console.log(`WECHAT_REJECT_PASS no=${created.no} final=PENDING_ASSIGNMENT removed_from_list=true reason_preserved=true`)
  } catch (error) {
    console.error(`WECHAT_UAT_FAILED sample=${sampleId || 'none'} ${error.message}`)
    if (mini) {
      await fs.mkdir(evidence, { recursive: true })
      await mini.screenshot({ path: path.join(evidence, 'P012-5-wechat-uat-diagnostic.png') }).catch(() => {})
    }
    process.exitCode = 1
  } finally {
    if (mini) mini.disconnect()
    await Promise.allSettled([manager('/auth/internal/logout', 'POST'), owner('/auth/owner/logout', 'POST')])
  }
})()
