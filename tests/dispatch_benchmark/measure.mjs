// Invoked only by run.py against its fresh loopback fixture.
import { chromium, expect } from '@playwright/test'
import { performance } from 'node:perf_hooks'

const chunks = []
for await (const chunk of process.stdin) chunks.push(chunk)
const input = JSON.parse(Buffer.concat(chunks).toString('utf8'))
if (new URL(input.origin).hostname !== '127.0.0.1') throw new Error('Loopback fixture required')
const browser = await chromium.launch()
const rows = []
try {
  const context = await browser.newContext({ viewport: { width: 1440, height: 900 } })
  const blocked = []
  await context.route('**/*', route => {
    const req = route.request()
    const url = new URL(req.url())
    if (url.origin !== input.origin || (!['GET', 'HEAD'].includes(req.method()) &&
        !['/api/v1/auth/internal/login', '/api/v1/staff-assistant/dispatch-advice/turns'].includes(url.pathname))) {
      blocked.push(req.method() + ' ' + url.pathname)
      return route.abort('blockedbyclient')
    }
    return route.continue()
  })
  const login = await context.newPage()
  await login.goto(input.origin + '/login')
  await login.getByPlaceholder(/请输入账号/).fill('compare-csr')
  await login.getByPlaceholder(/请输入密码/).fill(input.password)
  await login.getByRole('button', { name: '登录', exact: true }).click()
  await login.waitForURL('**/admin')
  await login.close()

  const names = values => values.map(v => v.trim()).sort()
  for (let round = -1; round < input.repetitions; round++) {
    const methods = ['original', 'rule', 'assistant']
    const offset = Math.max(0, round) % methods.length
    for (const method of [...methods.slice(offset), ...methods.slice(0, offset)]) {
      const page = await context.newPage() // no previous turn locator from sessionStorage
      const api = []
      page.on('request', req => {
        const url = new URL(req.url())
        if (url.pathname.startsWith('/api/')) api.push(req.method() + ' ' + url.pathname)
      })
      let clicks = 0
      const click = async locator => { await locator.click(); clicks++ }
      const oldRule = input.beforeRule && method === 'rule'
      const taskPath = method === 'original' || oldRule ? '/admin/work-orders' :
        method === 'assistant' && !input.beforeRule ? '/admin/staff-assistant/dispatch-advice/verification' :
          '/admin/staff-assistant/dispatch-advice'
      await page.goto(input.origin + taskPath)
      if (method === 'original' || oldRule) {
        await expect(page.locator('.el-table__body-wrapper').first().getByText('BENCH-PRIVATE-', { exact: false }).first()).toBeVisible()
      } else {
        await expect(page.getByRole('button', { name: method === 'assistant' ? '查询派单建议' : '查询待派工单与候选人', exact: true })).toBeEnabled()
      }
      // All arms start with a signed-in, loaded task page. Login, navigation and warm-up are excluded.
      const before = await (await context.request.get(input.origin + '/__benchmark_calls')).json()
      api.length = 0
      const started = performance.now()
      let observed = []
      let pending
      let failure
      try {
        if (method === 'original') {
          await click(page.locator('.el-select').filter({ hasText: '状态' }).first())
          const filtered = page.waitForResponse(response => {
            const u = new URL(response.url())
            return u.pathname === '/api/v1/work-orders' && u.searchParams.get('status') === 'PENDING_ASSIGNMENT'
          })
          await click(page.getByRole('option', { name: '待派单', exact: true }))
          const response = await filtered
          if (!response.ok()) throw new Error('Work order list failed')
          const filteredOrders = (await response.json()).items
          const table = page.locator('.el-table__body-wrapper').first()
          if (filteredOrders.length === 0) {
            await expect(table.locator('tbody tr')).toHaveCount(0)
            await expect(page.getByText('暂无工单', { exact: true })).toBeVisible()
            pending = false
          } else {
            const row = table.locator('tbody tr').filter({ hasText: '待派单' }).first()
            await click(row.getByRole('button', { name: '详情' }))
            await click(page.getByRole('button', { name: '人工派单', exact: true }))
            const dialog = page.getByRole('dialog', { name: '人工派单' })
            await expect(dialog.locator('.assignment-repairer-select').getByRole('combobox')).toBeEnabled()
            const noStaff = dialog.getByText('当前小区没有符合资格的维修人员', { exact:true })
            if (await noStaff.isVisible()) {
              await expect(dialog.getByRole('button', {name:'确认人员和原因'})).toBeDisabled()
            } else {
              await click(dialog.locator('.assignment-repairer-select'))
              const opts = page.getByRole('listbox').getByRole('option')
              await expect(opts.first()).toBeVisible()
              observed = await opts.allTextContents()
            }
            pending = true
          }
        } else if (oldRule) {
          const result = await page.evaluate(async () => {
            const get = async path => {
              const response = await fetch('/api/v1' + path, { credentials: 'same-origin', cache: 'no-store' })
              if (!response.ok) throw new Error('Rule domain read failed: ' + response.status)
              return response.json()
            }
            const orders = await get('/work-orders?status=PENDING_ASSIGNMENT&limit=1')
            if (!orders.items.length) return { pending: false, names: [] }
            const staff = await get('/work-orders/repairer-candidates')
            return { pending: true, names: staff.map(person => person.name) }
          })
          pending = result.pending
          observed = result.names
        } else {
          await click(page.getByRole('button', { name: method === 'assistant' ? '查询派单建议' : '查询待派工单与候选人', exact: true }))
          // Read the rendered outcome. A timeout, API error or missing list cannot be scored as an empty queue.
          const positive = page.locator('main li').first()
          const noCandidates = page.getByText(method === 'assistant' ? '已核对的候选中，目前没有可参与派单的人员。' : '当前没有符合条件的维修人员。', {exact:true})
          const empty = page.getByText(method === 'assistant' ? '查询时没有待派工单。' : '当前没有待派工单。', { exact: true })
          const problem = page.locator('main [role="alert"]').first()
          await expect(positive.or(empty).or(noCandidates).or(problem)).toBeVisible({ timeout: 20000 })
          if (await problem.isVisible()) throw new Error('Visible task failure: ' + await problem.innerText())
          pending = await positive.isVisible() || await noCandidates.isVisible()
          if (pending) observed = await page.locator('main li').allTextContents()
        }
      } catch (error) {
        // Retain failed attempts and partial usage. Never reinterpret a missing response as "empty".
        failure = String(error.message || error).split('\n')[0].slice(0, 240)
      }
      const elapsedMs = Math.round((performance.now() - started) * 10) / 10
      const businessRequests = [...api]
      const after = await (await context.request.get(input.origin + '/__benchmark_calls')).json()
      rows.push({
        route: method, surface: oldRule ? 'business_api_no_ui' : 'browser', warmup: round < 0, round: round + 1,
        has_work: input.hasWork, observed_pending: pending, names: names(observed),
        correct: !failure && pending === input.hasWork && JSON.stringify(names(observed)) === JSON.stringify(names(input.names)),
        ...(failure ? { failure } : {}),
        elapsed_ms: elapsedMs, clicks: oldRule ? null : clicks, api_requests: businessRequests.length,
        supplier_actions: after.slice(before.length),
      })
      await page.close()
    }
  }
  if (blocked.length) throw new Error('Unexpected network access: ' + blocked.join(', '))
  process.stdout.write(JSON.stringify(rows))
} finally {
  await browser.close()
}
