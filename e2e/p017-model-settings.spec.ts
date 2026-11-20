import { expect, test, type Page } from '@playwright/test'
import { readFileSync } from 'node:fs'

const benchmark: { models: {meteredUpperUsd: number | null}[] } = JSON.parse(readFileSync(
  new URL('../apps/web/src/admin/agent/staff-model-evaluation.json', import.meta.url), 'utf8'))

const path = '/admin/staff-assistant/model-settings'
const flash = { modelId: 'deepseek-flash', displayName: 'DeepSeek Flash' }
const pro = { modelId: 'deepseek-v4-pro', displayName: 'DeepSeek V4 Pro' }
const account = {
  accountId: '67cb8a4b-3091-483e-ae67-97ed524bf084', tenantId: 'tenant',
  communityId: 'community', communityName: '演示小区', roles: ['ROLE-001'],
  username: 'manager', displayName: '管理员',
}
const turnId = '4502cc9e-6e9d-4230-bf29-2fa779aa68fc'
const candidateId = '4502cc9e-6e9d-4230-bf29-2fa779aa68fd'

test('设置页在保存前展示影响的任务、原业务图和部署绑定状态', async ({page}) => {
  await backend(page)
  await page.goto(path)
  await expect(page.getByRole('heading',{name:'本次切换影响什么'})).toBeVisible({timeout:4000})
  await expect(page.getByText(/已排队和运行中的任务沿用原型号/)).toBeVisible()
  await expect(page.getByText(/客服、工单和催缴业务图使用部署默认型号/)).toBeVisible()
  await expect(page.getByText(/当前设置尚未绑定部署/)).toBeVisible()
})

async function backend(page: Page, options: { conflict?: boolean, retired?: boolean, staff?: boolean, candidateFailure?: boolean, textOnly?: boolean, sameModel?: boolean, drift?: boolean } = {}) {
  const candidate = options.sameModel ? flash : pro
  let model = flash.modelId
  let version = 1
  let writes = 0
  let checks = 0
  let previews = 0
  const expiresAt = new Date(Date.now() + 600000).toISOString()
  await page.route('**/api/v1/**', async route => {
    const request = route.request()
    const url = new URL(request.url()).pathname
    if (url.endsWith('/auth/internal/me')) return route.fulfill({ json: { ...account, roles: options.staff ? ['ROLE-002'] : account.roles } })
    if (url.endsWith('/auth/owner/me')) return route.fulfill({ status: 401, json: {} })
    if (url.endsWith('/admin/model-setting')) {
      if (request.method() === 'GET') return route.fulfill({ json: {
        modelId: model, modelConfigRevision: version, allowedModels: options.retired ? [pro] : [flash, pro],
        sessionContext: 'verified-login', currentDiagnosticAvailable: !options.retired || Boolean(options.textOnly),
        deploymentBound: version > 1,
      } })
      writes++
      expect(request.headers()['x-expected-staff-session']).toBe('verified-login')
      expect(request.headers()['x-expected-model-revision']).toBe(String(version))
      expect(request.postDataJSON()).toEqual({ modelId: candidate.modelId, verifiedTurnId: candidateId })
      if (options.drift) return route.fulfill({status:409,contentType:'application/problem+json',json:{type:'urn:problem:deployment_changed',status:409,title:'DEPLOYMENT_CHANGED',code:'DEPLOYMENT_CHANGED',detail:'部署已变更'}})
      version++
      if (options.conflict) return route.fulfill({ status: 409, json: { status: 409, code: 'VERSION_CONFLICT' } })
      model = candidate.modelId
      return route.fulfill({ json: { modelId: model, modelConfigRevision: version, changed: true } })
    }
    if (url.endsWith('/staff-assistant/turns')) {
      if (request.postDataJSON().purpose === 'CANDIDATE_CHECK') {
        previews++
        expect(request.postDataJSON()).toEqual({ purpose: 'CANDIDATE_CHECK', modelId: candidate.modelId })
        expect(request.headers()['x-expected-model-revision']).toBe(String(version))
        return route.fulfill({status: 202, json: {turnId: candidateId, modelId: candidate.modelId, modelConfigRevision: version, status: 'QUEUED'}})
      }
      checks++
      expect(request.postDataJSON()).toEqual({ purpose: 'MODEL_CHECK' })
      expect(request.headers()['idempotency-key']).toMatch(/^[a-f0-9]{8}-[a-f0-9]{4}-4[a-f0-9]{3}-[89ab][a-f0-9]{3}-[a-f0-9]{12}$/)
      return route.fulfill({ status: 202, json: { turnId, modelId: model, modelConfigRevision: version, status: 'QUEUED' } })
    }
    if (url.endsWith('/turns/' + candidateId)) return route.fulfill({ json: {
      turnId: candidateId, modelId: candidate.modelId, modelConfigRevision: version,
      ...(options.candidateFailure ? {status: 'FAILED', failureReason: 'PROVIDER_AUTH'} : {status: 'SUCCEEDED', verificationExpiresAt: expiresAt}),
    } })
    if (url.endsWith('/turns/' + turnId)) return route.fulfill({ json: { turnId, modelId: model, modelConfigRevision: version, status: 'SUCCEEDED' } })
    return route.fulfill({ json: { items: [], total: 0 } })
  })
  return { writes: () => writes, checks: () => checks, previews: () => previews }
}

test('管理员切换型号后受理验证并查看实际绑定', async ({ page }) => {
  const calls = await backend(page)
  await page.goto(path)
  await expect(page.getByRole('button', { name: '保存型号' })).toBeDisabled()
  await page.getByLabel('新任务使用的型号').selectOption(pro.modelId)
  await expect(page.getByRole('button', { name: '保存型号' })).toBeDisabled()
  await page.getByRole('button', { name: '验证候选型号' }).click()
  await expect(page.getByRole('button', {name:'保存型号'})).toBeEnabled()
  await expect(page.getByText('演示小区 · 配置版本 1')).toBeVisible()
  expect(calls.writes()).toBe(0)
  await page.getByRole('button', { name: '保存型号' }).click()
  await expect(page.getByText('演示小区 · 配置版本 2')).toBeVisible()
  await page.getByRole('button', { name: '验证当前型号' }).click()
  await expect(page.getByText('验证成功 · deepseek-v4-pro · 版本 2')).toBeVisible()
  await page.screenshot({ path: test.info().outputPath('desktop.png'), fullPage: true })
  expect(calls.writes()).toBe(1)
  expect(calls.checks()).toBe(1)
  expect(calls.previews()).toBe(1)
})

test('窄屏当前型号退出清单时仍能选唯一替代型号；冲突后重读', async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 })
  const calls = await backend(page, { retired: true, conflict: true })
  await page.goto(path)
  await expect(page.getByText('当前型号不可用于新任务。')).toBeVisible()
  await page.getByLabel('新任务使用的型号').selectOption(pro.modelId)
  await page.getByRole('button', { name: '验证候选型号' }).click()
  await page.getByRole('button', { name: '保存型号' }).click()
  await expect(page.getByText('设置已被修改，请核对当前版本后重新选择。')).toBeVisible()
  await page.screenshot({ path: test.info().outputPath('mobile.png'), fullPage: true })
  await expect(page.getByRole('button', { name: '保存型号' })).toBeDisabled()
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBe(true)
  expect(calls.writes()).toBe(1)
})

test('客服直接打开设置路由时不可见', async ({ page }) => {
  await backend(page, { staff: true })
  await page.goto(path)
  await expect(page).not.toHaveURL(new RegExp(path + '$'))
  await expect(page.getByRole('button', { name: '保存型号' })).toHaveCount(0)
})

test('候选认证失败时给管理员操作建议且不能启用', async ({ page }) => {
  const calls = await backend(page, {candidateFailure: true})
  await page.goto(path)
  await page.getByLabel('新任务使用的型号').selectOption(pro.modelId)
  await page.getByRole('button', {name:'验证候选型号'}).click({timeout:5000})
  await expect(page.getByText(/供应商拒绝认证/)).toBeVisible()
  await expect(page.getByRole('button', {name:'保存型号'})).toBeDisabled()
  expect(calls.writes()).toBe(0)
})

test('文本型号仍可诊断，候选列表只显示支持工具的新任务型号', async ({ page }) => {
  await backend(page, {retired:true,textOnly:true})
  await page.goto(path)
  await expect(page.getByText('当前型号不可用于新任务。')).toBeVisible()
  await page.getByRole('button', {name:'验证当前型号'}).click()
  await expect(page.getByText('验证成功 · deepseek-flash · 版本 1')).toBeVisible()
  await page.getByLabel('新任务使用的型号').selectOption(pro.modelId)
  await expect(page.getByRole('button', {name:'保存型号'})).toBeDisabled()
})

test('浏览器没有 randomUUID 时仍能验证且不会锁死按钮', async ({ page }) => {
  await page.addInitScript(() => Object.defineProperty(window.crypto, 'randomUUID', { value: undefined }))
  const calls = await backend(page)
  await page.goto(path)
  await page.getByRole('button', { name: '验证当前型号' }).click()
  await expect(page.getByText('验证成功 · deepseek-flash · 版本 1')).toBeVisible()
  await expect(page.getByRole('button', { name: '验证当前型号' })).toBeEnabled()
  expect(calls.checks()).toBe(1)
})

test('生成任务编号失败时恢复按钮并可重新验证', async ({ page }) => {
  await page.addInitScript(() => {
    const generate = window.crypto.randomUUID.bind(window.crypto)
    let failOnce = true
    Object.defineProperty(window.crypto, 'randomUUID', { value: () => {
      if (failOnce) { failOnce = false; throw new Error('random source unavailable') }
      return generate()
    } })
  })
  const calls = await backend(page)
  await page.goto(path)
  const button = page.getByRole('button', { name: '验证当前型号' })
  await button.click()
  await expect(page.getByText('浏览器未能生成验证任务编号，请重试。')).toBeVisible()
  expect(calls.checks()).toBe(0)
  await button.click()
  await expect(page.getByText('验证成功 · deepseek-flash · 版本 1')).toBeVisible()
})

test('丢失受理回执后即使型号停用仍能按原键找回已受理任务', async ({ page }) => {
  const fixture = { retired: false }
  await backend(page, fixture)
  const keys: string[] = []
  await page.route('**/api/v1/staff-assistant/turns', async route => {
    keys.push(route.request().headers()['idempotency-key']!)
    if (keys.length === 1) {
      fixture.retired = true
      await route.abort('failed')
    } else {
      await route.fulfill({ status: 202, json: { turnId, modelId: flash.modelId, modelConfigRevision: 1, status: 'SUCCEEDED' } })
    }
  })
  await page.goto(path)
  await page.getByRole('button', { name: '验证当前型号' }).click()
  await page.getByRole('button', { name: '刷新状态' }).click()
  await expect(page.getByText('当前型号不可用于新任务。')).toBeVisible()
  await page.getByRole('button', { name: '找回上次验证' }).click()
  await expect(page.getByText('验证成功 · deepseek-flash · 版本 1')).toBeVisible()
  expect(keys).toHaveLength(2)
  expect(keys[1]).toBe(keys[0])
})

test('同型号重新验证部署后能重新绑定，查看基准不会发起收费请求', async ({ page }) => {
  const calls = await backend(page, { sameModel: true })
  await page.goto(path)
  await page.getByText('比较型号表现 · 收费与工具决策').click()
  await expect(page.getByRole('table', { name: '十道题的测试结果' })).toBeVisible()
  for (const model of benchmark.models) {
    if (model.meteredUpperUsd === null) continue
    await expect(page.getByRole('cell', {name:model.meteredUpperUsd.toFixed(8), exact:true})).toBeVisible()
  }
  await expect(page.getByRole('table',{name:'错误次数 / 有可判定回答的相关题数'})).toBeVisible()
  await page.getByRole('radio',{name:'派单工具决策'}).check()
  await expect(page.getByRole('table',{name:/工具选择错误/})).toBeVisible()
  expect(calls.previews()).toBe(0)
  await expect(page.getByRole('button', {name:'保存型号'})).toBeDisabled()
  await page.getByRole('button', {name:'重新验证当前部署'}).click()
  await page.getByRole('button', {name:'保存型号'}).click()
  await expect(page.getByText('演示小区 · 配置版本 2')).toBeVisible()
  expect(calls.writes()).toBe(1)
})

test('预验后部署改变时明确提示且失效回执无法再次提交', async ({page}) => {
  const calls = await backend(page, { drift: true })
  await page.goto(path)
  await page.getByLabel('新任务使用的型号').selectOption(pro.modelId)
  await page.getByRole('button', {name:'验证候选型号'}).click()
  await page.getByRole('button', {name:'保存型号'}).click()
  await expect(page.getByText('部署或型号能力已变更，请重新验证后再保存。')).toBeVisible()
  await expect(page.getByRole('button', {name:'保存型号'})).toBeDisabled()
  expect(calls.writes()).toBe(1)
})

test('受理回包丢失后整页刷新，只读找回原验证，不再 POST', async ({page}) => {
  await backend(page)
  let key='', posts=0, finds=0
  await page.route('**/api/v1/staff-assistant/turns',async route=>{
    posts++; key=route.request().headers()['idempotency-key']!
    await route.abort('failed')
  })
  await page.route('**/api/v1/staff-assistant/turn-receipts/*',async route=>{
    expect(route.request().method()).toBe('GET')
    expect(new URL(route.request().url()).pathname.endsWith('/'+key)).toBe(true)
    finds++; await route.fulfill({json:{turnId}})
  })
  await page.goto(path)
  await page.getByRole('button',{name:'验证当前型号'}).click()
  await expect(page.getByRole('button',{name:'找回上次验证'})).toBeVisible()
  const saved=await page.evaluate(()=>JSON.stringify(window.sessionStorage))
  expect(saved).toContain(key); expect(saved).not.toContain('verified-login')
  await page.reload()
  await expect(page.getByText('验证成功 · deepseek-flash · 版本 1')).toBeVisible()
  expect(posts).toBe(1); expect(finds).toBe(1)
})

test('候选验证在多次刷新后仍可保存，保存后清除证明定位', async ({page}) => {
  const calls = await backend(page)
  await page.route('**/turn-receipts/*', route => route.fulfill({json:{turnId:candidateId}}))
  await page.goto(path)
  await page.getByLabel('新任务使用的型号').selectOption(pro.modelId)
  await page.getByRole('button', {name:'验证候选型号'}).click()
  const save = page.getByRole('button', {name:'保存型号'})
  await expect(save).toBeEnabled()
  for (let i = 0; i < 2; i++) {
    await page.reload()
    await expect(save).toBeEnabled({timeout:3500})
    await expect(page.getByLabel('新任务使用的型号')).toHaveValue(pro.modelId)
  }
  await save.click()
  await expect(page.getByText('演示小区 · 配置版本 2')).toBeVisible()
  await page.reload()
  await expect(save).toBeDisabled()
  expect(calls.previews()).toBe(1)
  expect(calls.writes()).toBe(1)
})

test('候选证明到期后再刷新无法启用，定位符已清理', async ({page}) => {
  const calls = await backend(page)
  await page.clock.install()
  await page.goto(path)
  await page.getByLabel('新任务使用的型号').selectOption(pro.modelId)
  await page.getByRole('button', {name:'验证候选型号'}).click()
  const save = page.getByRole('button', {name:'保存型号'})
  await expect(save).toBeEnabled()
  await page.clock.fastForward(601_000)
  await expect(save).toBeDisabled()
  await page.reload()
  await expect(page.getByLabel('新任务使用的型号')).toHaveValue(flash.modelId)
  expect(calls.previews()).toBe(1)
})

test('换账号跳过原证明，切回时重新核验服务器有效期', async ({page}) => {
  const calls=await backend(page)
  let switched=false, expired=false, proofReads=0
  await page.route('**/auth/internal/me',route=>route.fulfill({json:{
    ...account,accountId:switched?'00000000-0000-4000-8000-000000000002':account.accountId,
  }}))
  await page.route('**/staff-assistant/turns/'+candidateId,route=>{
    proofReads++
    return route.fulfill({json:{turnId:candidateId,modelId:pro.modelId,modelConfigRevision:1,status:'SUCCEEDED',
      verificationExpiresAt:new Date(Date.now()+(expired?-1000:600000)).toISOString()}})
  })
  await page.goto(path)
  await page.getByLabel('新任务使用的型号').selectOption(pro.modelId)
  await page.getByRole('button',{name:'验证候选型号'}).click()
  const save=page.getByRole('button',{name:'保存型号'})
  await expect(save).toBeEnabled()
  switched=true
  await page.reload()
  await expect(page.getByLabel('新任务使用的型号')).toHaveValue(flash.modelId)
  await expect(save).toBeDisabled()
  expect(proofReads).toBe(1)
  switched=false; expired=true
  await page.reload()
  await expect(page.getByLabel('新任务使用的型号')).toHaveValue(flash.modelId)
  await expect(save).toBeDisabled()
  expect(proofReads).toBe(2)
  await page.reload()
  await expect(page.getByLabel('新任务使用的型号')).toHaveValue(flash.modelId)
  expect(proofReads).toBe(2)
  expect(calls.previews()).toBe(1)
})

test('验证回执读取暂时失败只允许重查，明确未找到后才能放弃', async ({page}) => {
  await backend(page)
  let status=503, posts=0
  await page.route('**/staff-assistant/turns', route => { posts++; return route.abort('failed') })
  await page.route('**/turn-receipts/*', route => route.fulfill({status,json:{}}))
  await page.goto(path)
  await page.getByRole('button', {name:'验证当前型号'}).click()
  await expect(page.getByRole('button', {name:'找回上次验证'})).toBeVisible()
  await page.reload()
  await expect(page.getByRole('alert')).toContainText('暂时无法找回')
  const abandon=page.getByRole('button',{name:'结束查找并允许新任务'})
  await expect(abandon).toHaveCount(0)
  await expect(page.getByRole('button',{name:'验证当前型号'})).toBeDisabled()
  status=404
  await page.getByRole('button',{name:'刷新状态'}).click()
  await expect(abandon).toBeVisible()
  await abandon.click()
  await expect(page.getByRole('button',{name:'验证当前型号'})).toBeEnabled()
  expect(posts).toBe(1)
})
