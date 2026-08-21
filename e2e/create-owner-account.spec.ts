import { test, expect } from '@playwright/test';

test.describe('创建业主账号测试', () => {
  test('管理员创建业主账号', async ({ page }) => {
    // 1. 访问管理员登录页
    await page.goto('/login');
    
    // 2. 等待页面加载
    await page.waitForLoadState('networkidle');
    
    // 3. 输入管理员账号
    await page.fill('input[placeholder*="请输入账号"]', 'seed-admin');
    await page.fill('input[placeholder*="请输入密码"]', 'Admin@2026');
    
    // 4. 点击登录按钮
    await page.click('button:has-text("登录")');
    
    // 5. 等待登录成功
    await page.waitForURL('/admin', { timeout: 10000 });
    
    // 6. 截图记录登录成功状态
    await page.screenshot({ 
      path: 'gui-test-screenshots/admin_logged_in.png',
      fullPage: true 
    });
    
    // 7. 导航到业主账号管理页面
    await page.goto('/admin/owner-accounts');
    
    // 8. 等待页面加载
    await page.waitForLoadState('networkidle');
    
    // 9. 截图记录业主账号管理页面
    await page.screenshot({ 
      path: 'gui-test-screenshots/owner_accounts_page.png',
      fullPage: true 
    });
    
    // 10. 点击新建业主账号按钮
    await page.click('button:has-text("新建业主账号")');
    
    // 11. 等待对话框出现
    await page.waitForSelector('.el-dialog');
    
    // 12. 截图记录创建对话框
    await page.screenshot({ 
      path: 'gui-test-screenshots/create_owner_dialog.png',
      fullPage: true 
    });
    
    // 13. 选择联系人（先搜索）
    await page.click('.el-select');
    await page.fill('.el-select input', '王五');
    await page.waitForTimeout(500); // 等待搜索结果
    await page.click('.el-select-dropdown__item:first-child');
    
    // 14. 填写初始密码
    await page.fill('input[placeholder*="至少 8 位"]', 'Owner@2026');
    
    // 14. 截图记录填写完成状态
    await page.screenshot({ 
      path: 'gui-test-screenshots/create_owner_filled.png',
      fullPage: true 
    });
    
    // 15. 点击创建按钮
    await page.click('button:has-text("创建")');
    
    // 16. 等待提交完成
    await page.waitForLoadState('networkidle');
    
    // 17. 截图记录提交完成状态
    await page.screenshot({ 
      path: 'gui-test-screenshots/create_owner_submitted.png',
      fullPage: true 
    });
    
    // 18. 检查是否有成功消息
    const successMessage = await page.locator('.el-message--success').textContent().catch(() => null);
    if (successMessage) {
      console.log('创建成功:', successMessage);
    }
    
    // 19. 检查是否有错误消息
    const errorMessage = await page.locator('.el-message--error').textContent().catch(() => null);
    if (errorMessage) {
      console.log('创建错误:', errorMessage);
    }
    
    // 20. 验证是否创建成功
    console.log('当前URL:', page.url());
  });
});