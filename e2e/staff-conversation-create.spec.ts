import { test, expect, type Page } from '@playwright/test'

/**
 * P016-B04 23.b 浏览器 E2E：管理端"新建客服会话"对话框的真实组件交互。
 *
 * 覆盖 M4 Review 要求的五项：远程搜索乱序不覆盖、失败后同 Key 重试、
 * 409 冲突后新 Key、提交中禁止关闭、成功后跳转详情页。
 * 依赖真实后端（隔离 PostgreSQL + 真实进程，登录 seed-admin/Admin@2026；
 * 隔离库须预置 ACTIVE 业主"张三"）。
 */

const OWNER_SEARCH_URL = '**/api/v1/owner-accounts*'
const CREATE_URL = '**/api/v1/conversations'
const DETAIL_URL = /\/admin\/conversations\/[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/

const problem = (status: number, code: string, detail: string) => JSON.stringify({
  type: 'about:blank',
  title: 'Problem',
  status,
  detail,
  code,
})

async function login(page: Page): Promise<void> {
  await page.goto('/login')
  await page.waitForLoadState('networkidle')
  await page.fill('input[placeholder*="请输入账号"]', 'seed-admin')
  await page.fill('input[placeholder*="请输入密码"]', 'Admin@2026')
  await page.click('button:has-text("登录")')
  await page.waitForURL('**/admin', { timeout: 15000 })
}

async function openCreateDialog(page: Page): Promise<void> {
  await page.goto('/admin/conversations')
  await page.waitForLoadState('networkidle')
  await page.click('button:has-text("新建会话")')
  await expect(page.locator('.el-dialog')).toBeVisible()
}

async function pickActiveOwner(page: Page, keyword: string, name: string): Promise<void> {
  const ownerInput = page.getByRole('combobox', { name: /业主账号/ })
  await ownerInput.click()
  await ownerInput.fill(keyword)
  await expect(page.locator('.el-select-dropdown__item', { hasText: name }).first())
    .toBeVisible({ timeout: 10000 })
  await page.locator('.el-select-dropdown__item', { hasText: name }).first().click()
}

async function pickChannel(page: Page, label: string): Promise<void> {
  await page.locator('.el-dialog .el-form-item:has-text("诉求来源") .el-select').click()
  await page.locator('.el-select-dropdown__item', { hasText: label }).first().click()
}

async function fillContent(page: Page, content: string): Promise<void> {
  await page.fill('textarea[placeholder*="记录物业实际收到"]', content)
}

test.describe('员工新建客服会话交互', () => {
  test('远程搜索乱序返回不覆盖新结果', async ({ page }) => {
    const owner = (id: string, name: string, phone: string) => ({
      id, contactId: `c-${id}`, contactName: name, phone,
      status: 'ACTIVE', units: [],
    })
    // 关键词"张"的响应延迟 3 秒返回，关键词"李"立即返回：旧响应必须在到达后被丢弃
    await page.route(OWNER_SEARCH_URL, async (route) => {
      const keyword = new URL(route.request().url()).searchParams.get('keyword') ?? ''
      if (keyword === '张') {
        await new Promise((resolve) => setTimeout(resolve, 3000))
        return route.fulfill({ status: 200, contentType: 'application/json',
          body: JSON.stringify({ items: [owner('owner-zhang', '张三', '13800000001')], total: 1 }) })
      }
      return route.fulfill({ status: 200, contentType: 'application/json',
        body: JSON.stringify({ items: [owner('owner-li', '李四', '13800000002')], total: 1 }) })
    })
    await login(page)
    await openCreateDialog(page)

    const ownerInput = page.getByRole('combobox', { name: /业主账号/ })
    await ownerInput.click()
    await ownerInput.fill('张')
    await ownerInput.fill('李')
    // 新结果（李四）先呈现
    await expect(page.locator('.el-select-dropdown__item', { hasText: '李四' }).first())
      .toBeVisible({ timeout: 5000 })
    // 等待慢响应（张三）到达后，列表仍必须是李四，不得被旧响应覆盖
    await page.waitForTimeout(3500)
    await expect(page.locator('.el-select-dropdown__item', { hasText: '李四' })).toHaveCount(1)
    await expect(page.locator('.el-select-dropdown__item', { hasText: '张三' })).toHaveCount(0)
  })

  test('失败后使用相同幂等键重试并成功跳转详情', async ({ page }) => {
    const keys: string[] = []
    let failFirst = true
    await page.route(CREATE_URL, async (route) => {
      if (route.request().method() !== 'POST') return route.continue()
      keys.push(route.request().headers()['idempotency-key'] ?? '')
      if (failFirst) {
        failFirst = false
        return route.fulfill({ status: 500, contentType: 'application/problem+json',
          body: problem(500, 'INTERNAL_ERROR', '系统繁忙，请稍后重试') })
      }
      return route.continue()
    })
    await login(page)
    await openCreateDialog(page)
    await pickActiveOwner(page, '张', '张三')
    await pickChannel(page, '电话')
    const content = `电梯报修-${Date.now()}`
    await fillContent(page, content)

    await page.click('.el-dialog button:has-text("创建会话")')
    await expect(page.locator('.el-dialog [role="alert"]')).toContainText('系统繁忙，请稍后重试', { timeout: 10000 })
    // 重试按钮出现（同请求复用同一幂等键）
    await expect(page.locator('.el-dialog button:has-text("使用相同请求重试")')).toBeVisible()
    await page.click('.el-dialog button:has-text("使用相同请求重试")')
    await page.waitForURL(DETAIL_URL, { timeout: 20000 })

    expect(keys.length).toBe(2)
    expect(keys[0]).toBeTruthy()
    expect(keys[1]).toBe(keys[0])
  })

  test('409 冲突后修改内容提交使用新幂等键并成功跳转', async ({ page }) => {
    const keys: string[] = []
    let conflictFirst = true
    await page.route(CREATE_URL, async (route) => {
      if (route.request().method() !== 'POST') return route.continue()
      keys.push(route.request().headers()['idempotency-key'] ?? '')
      if (conflictFirst) {
        conflictFirst = false
        return route.fulfill({ status: 409, contentType: 'application/problem+json',
          body: problem(409, 'IDEMPOTENCY_CONFLICT', '相同幂等键对应了不同请求') })
      }
      return route.continue()
    })
    await login(page)
    await openCreateDialog(page)
    await pickActiveOwner(page, '张', '张三')
    await pickChannel(page, '微信')
    await fillContent(page, `门禁卡补办-${Date.now()}`)
    await page.click('.el-dialog button:has-text("创建会话")')
    await expect(page.locator('.el-dialog [role="alert"]')).toContainText('请求标识与已记录内容冲突', { timeout: 10000 })
    // 冲突后输入保留、attempt 已清空；修改内容再次提交 → 新幂等键
    await fillContent(page, `门禁卡补办改期-${Date.now()}`)
    await page.click('.el-dialog button:has-text("创建会话")')
    await page.waitForURL(DETAIL_URL, { timeout: 20000 })

    expect(keys.length).toBe(2)
    expect(keys[0]).toBeTruthy()
    expect(keys[1]).not.toBe(keys[0])
  })

  test('提交过程中禁止关闭对话框，成功后正常跳转', async ({ page }) => {
    let holdOnce = true
    await page.route(CREATE_URL, async (route) => {
      if (route.request().method() !== 'POST') return route.continue()
      if (holdOnce) {
        holdOnce = false
        await new Promise((resolve) => setTimeout(resolve, 4000))
      }
      return route.continue()
    })
    await login(page)
    await openCreateDialog(page)
    await pickActiveOwner(page, '张', '张三')
    await pickChannel(page, '线下')
    await fillContent(page, `线下登记-${Date.now()}`)
    await page.click('.el-dialog button:has-text("创建会话")')

    // 提交中：取消按钮禁用、ESC 不关闭、点击遮罩不关闭、X 不关闭
    await expect(page.locator('.el-dialog button:has-text("取消")')).toBeDisabled()
    await page.keyboard.press('Escape')
    await expect(page.locator('.el-dialog')).toBeVisible()
    await page.mouse.click(20, 20)
    await expect(page.locator('.el-dialog')).toBeVisible()
    await page.locator('.el-dialog__headerbtn').click().catch(() => undefined)
    await expect(page.locator('.el-dialog')).toBeVisible()
    // 提交完成后自动跳转详情
    await page.waitForURL(DETAIL_URL, { timeout: 25000 })
  })

  test('首次提交成功即跳转详情页并打开真实会话', async ({ page }) => {
    await login(page)
    await openCreateDialog(page)
    await pickActiveOwner(page, '张', '张三')
    await pickChannel(page, '其他')
    await fillContent(page, `人工记录-${Date.now()}`)
    await page.click('.el-dialog button:has-text("创建会话")')
    await page.waitForURL(DETAIL_URL, { timeout: 20000 })
    // 详情页真实渲染该会话（详情主体加载完成）
    await expect(page.locator('.conversation-detail-page .conversation-loaded')).toBeVisible({ timeout: 10000 })
  })
})


