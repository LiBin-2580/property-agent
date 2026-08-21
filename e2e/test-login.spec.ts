import { test, expect } from '@playwright/test';

test.describe('登录测试', () => {
  test('管理员登录测试', async ({ page }) => {
    // 1. 访问管理员登录页
    await page.goto('/login');
    
    // 2. 等待页面加载
    await page.waitForLoadState('networkidle');
    
    // 3. 截图记录初始状态
    await page.screenshot({ 
      path: 'gui-test-screenshots/admin_login_page.png',
      fullPage: true 
    });
    
    // 4. 输入账号
    await page.fill('input[placeholder*="请输入账号"]', 'seed-admin');
    
    // 5. 输入密码
    await page.fill('input[placeholder*="请输入密码"]', 'Admin@2026');
    
    // 6. 截图记录输入完成状态
    await page.screenshot({ 
      path: 'gui-test-screenshots/admin_login_filled.png',
      fullPage: true 
    });
    
    // 7. 点击登录按钮
    await page.click('button:has-text("登录")');
    
    // 8. 等待登录请求完成
    await page.waitForLoadState('networkidle');
    
    // 9. 等待一段时间，让页面跳转
    await page.waitForTimeout(2000);
    
    // 10. 截图记录登录后的状态
    await page.screenshot({ 
      path: 'gui-test-screenshots/admin_after_login.png',
      fullPage: true 
    });
    
    // 11. 检查是否有错误消息
    const errorMessage = await page.locator('.el-message--error').textContent().catch(() => null);
    if (errorMessage) {
      console.log('登录错误:', errorMessage);
    }
    
    // 12. 检查当前URL
    console.log('当前URL:', page.url());
    
    // 13. 验证是否登录成功
    if (page.url().includes('/admin')) {
      console.log('管理员登录成功');
    } else {
      console.log('管理员登录失败');
    }
  });
});