import { test, expect, type Page, type TestInfo } from '@playwright/test'

test.skip(process.env.P012_WEB_UAT !== '1', 'Opt-in: requires running local Java/Nginx and seeded accounts')
function env(key: string): string {
  const value = process.env[key]
  if (!value) throw new Error(`Missing ${key}`)
  return value
}
async function fit(page: Page) {
  await expect.poll(() => page.evaluate(() => document.documentElement.scrollWidth - window.innerWidth)).toBeLessThanOrEqual(1)
}
async function snapshot(page: Page, info: TestInfo, name: string) {
  await fit(page)
  const dialog = page.getByRole('dialog')
  if (await dialog.count()) {
    // visible() alone allows an opening drawer/dialog at opacity 0 or offscreen.
    await expect.poll(() => dialog.evaluate(element => {
      const rect = element.getBoundingClientRect()
      for (let node: Element | null = element; node; node = node.parentElement) {
        if (Number.parseFloat(getComputedStyle(node).opacity) < 0.99) return false
      }
      return rect.left >= 0 && rect.right <= innerWidth + 1
    })).toBe(true)
  }
  await page.screenshot({ path: `evidence/screenshots/P012-6-${info.project.name}-${name}.png`, fullPage: true })
}
function monitor(page: Page) {
  const errors: string[] = []
  page.on('pageerror', error => errors.push(error.message))
  page.on('response', response => { if (response.status() >= 500) errors.push(`${response.status()} ${new URL(response.url()).pathname}`) })
  return errors
}

test('owner Web fallback: real login, bills, repair details, conversation, logout', async ({ page }, info) => {
  const errors = monitor(page)
  await page.goto('/owner/login')
  await fit(page)
  await page.getByPlaceholder('请输入手机号').fill(env('MINIAPP_OWNER_PHONE'))
  await page.getByPlaceholder('请输入密码').fill(env('MINIAPP_OWNER_PASSWORD'))
  await page.getByRole('button', { name: '登录', exact: true }).click()
  await expect(page).toHaveURL(/\/owner$/)
  await expect(page.locator('.unit-card').first()).toBeVisible()
  await snapshot(page, info, 'owner-home')
  await page.locator('.status-card').filter({ hasText: '物业账单' }).click()
  await expect(page.locator('.bill-card').first()).toBeVisible()
  await page.locator('.bill-card').first().click()
  await expect(page.getByRole('dialog')).toBeVisible()
  await expect(page.getByRole('dialog')).toContainText('账单')
  await snapshot(page, info, 'owner-bill-detail')
  await page.getByRole('dialog').locator('.el-dialog__headerbtn, .el-drawer__close-btn').click()
  await page.locator('.owner-tabbar').getByText('报修', { exact: true }).click()
  await expect(page.locator('.work-orders .card').first()).toBeVisible()
  await page.locator('.work-orders .card').first().click()
  await expect(page.getByRole('dialog')).toContainText('报修详情')
  await snapshot(page, info, 'owner-work-order-detail')
  await page.getByRole('dialog').locator('.el-drawer__close-btn').click()
  await page.locator('.owner-tabbar').getByText('首页', { exact: true }).click()
  await page.locator('.status-card').filter({ hasText: '物业服务' }).click()
  await expect(page.locator('.conversation-card').first()).toBeVisible()
  await page.locator('.conversation-card').first().click()
  await expect(page.locator('.bubble').first()).toBeVisible()
  await snapshot(page, info, 'owner-conversation')
  await page.locator('.owner-tabbar').getByText('首页', { exact: true }).click()
  await page.getByRole('button', { name: '退出登录' }).click()
  await expect(page).toHaveURL(/\/owner\/login/)
  expect((await page.request.get('/api/v1/auth/owner/me')).status()).toBe(401)
  expect(errors).toEqual([])
})

test('repair Web fallback: real login, assigned list, detail, revoked access, logout', async ({ page }, info) => {
  const errors = monitor(page)
  await page.goto('/login')
  await fit(page)
  await page.getByPlaceholder('请输入账号').fill(env('MINIAPP_REPAIR_USERNAME'))
  await page.getByPlaceholder('请输入密码').fill(env('MINIAPP_REPAIR_PASSWORD'))
  await page.getByRole('button', { name: '登录', exact: true }).click()
  await expect(page).toHaveURL(/\/repair$/)
  await page.getByRole('button', { name: '我的维修工单' }).click()
  await expect(page.locator('.order-card').first()).toBeVisible()
  const rejected = 'WO-20260921-000008'
  await expect(page.locator('.order-card').filter({ hasText: rejected })).toHaveCount(0)
  await snapshot(page, info, 'repair-list')
  await page.locator('.order-card').filter({ hasText: 'WO-20260301-001' }).click()
  await expect(page.getByRole('dialog')).toContainText('PENDING_INSPECTION')
  await expect(page.getByRole('dialog').getByRole('button', { name: '提交完工', exact: true })).toHaveCount(0)
  await snapshot(page, info, 'repair-detail')
  await page.getByRole('dialog').locator('.el-dialog__headerbtn').click()
  expect((await page.request.get('/api/v1/repair/work-orders/e0ad1a3d-fe2c-48ac-be34-9fee91d302e3')).status()).toBe(404)
  await page.getByRole('button', { name: '退出登录' }).click()
  await expect(page).toHaveURL(/\/login$/)
  expect((await page.request.get('/api/v1/auth/internal/me')).status()).toBe(401)
  expect(errors).toEqual([])
})
