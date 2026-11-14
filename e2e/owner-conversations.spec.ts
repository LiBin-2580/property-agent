import { test, expect } from '@playwright/test';

// 测试数据
const TEST_OWNER = {
  phone: '13900001111', // 使用新创建的测试账号
  password: 'Owner@2026', // 创建时设置的密码
};

// 管理员账号
const ADMIN_USER = {
  username: 'seed-admin',
  password: 'Admin@2026',
};

test.describe('M3-2 业主消息页测试', () => {
  test.beforeEach(async ({ page }) => {
    // 1. 访问业主登录页
    await page.goto('/owner/login');
    
    // 2. 等待页面加载
    await page.waitForLoadState('networkidle');
    
    // 3. 截图记录初始状态
    await page.screenshot({ 
      path: 'gui-test-screenshots/t1_login_page.png',
      fullPage: true 
    });
  });

  // 辅助函数：登录业主账号
  async function loginOwner(page: any, phone: string, password: string) {
    // 等待登录表单加载
    await page.waitForSelector('input[placeholder*="手机号"]', { timeout: 10000 });
    
    // 输入手机号
    await page.fill('input[placeholder*="手机号"]', phone);
    
    // 输入密码
    await page.fill('input[placeholder*="密码"]', password);
    
    // 截图记录输入完成状态
    await page.screenshot({ 
      path: 'gui-test-screenshots/t1_login_filled.png',
      fullPage: true 
    });
    
    // 点击登录按钮
    await page.click('button:has-text("登录")');
    
    // 等待登录请求完成
    await page.waitForLoadState('networkidle');
    
    // 等待一段时间，让页面跳转
    await page.waitForTimeout(2000);
    
    // 截图记录登录后的状态
    await page.screenshot({ 
      path: 'gui-test-screenshots/t2_after_login.png',
      fullPage: true 
    });
    
    // 检查是否有错误消息
    const errorMessage = await page.locator('.el-message--error').textContent().catch(() => null);
    if (errorMessage) {
      console.log('登录错误:', errorMessage);
    }
    
    // 检查当前URL
    console.log('当前URL:', page.url());
  }

  test('P0-1: 业主登录后查看对话列表', async ({ page }) => {
    // 1. 登录业主账号
    await loginOwner(page, TEST_OWNER.phone, TEST_OWNER.password);
    
    // 2. 截图记录登录成功状态
    await page.screenshot({ 
      path: 'gui-test-screenshots/t2_owner_home.png',
      fullPage: true 
    });
    
    // 3. 点击消息卡片进入对话页
    await page.getByRole('link', { name: /物业 AI 助手/ }).click();
    
    // 4. 等待对话页加载
    await page.waitForLoadState('networkidle');
    
    // 5. 截图记录对话列表页
    await page.screenshot({ 
      path: 'gui-test-screenshots/t3_conversation_list.png',
      fullPage: true 
    });
    
    // 6. 验证页面标题
    await expect(page.getByRole('heading', { name: '物业 AI 助手' })).toBeVisible();
    
    // 7. 验证"发起诉求"按钮存在
    await expect(page.locator('button:has-text("发起诉求")')).toBeVisible();
    await page.getByRole('link', { name: '我要报修' }).click();
    await expect(page).toHaveURL('/owner/work-orders');
    await expect(page.getByRole('heading', { name: '我的报修' })).toBeVisible();
  });

  test('P0-2: 新建对话', async ({ page }) => {
    // 先登录
    await loginOwner(page, TEST_OWNER.phone, TEST_OWNER.password);
    await page.waitForURL('/owner', { timeout: 10000 });
    
    // 进入对话页
    await page.getByRole('link', { name: /物业 AI 助手/ }).click();
    await page.waitForURL('/owner/conversations');
    await page.waitForLoadState('networkidle');
    
    // 1. 点击"发起诉求"按钮
    await page.click('button:has-text("发起诉求")');
    
    // 2. 等待对话框出现
    await page.waitForSelector('.el-dialog');
    
    // 3. 截图记录新建对话对话框
    await page.screenshot({ 
      path: 'gui-test-screenshots/t4_create_dialog.png',
      fullPage: true 
    });
    
    // 4. 输入诉求内容
    await page.fill('textarea[placeholder*="请描述您的诉求"]', '测试诉求：水管漏水需要维修');
    
    // 5. 截图记录输入内容后的状态
    await page.screenshot({ 
      path: 'gui-test-screenshots/t5_create_filled.png',
      fullPage: true 
    });
    
    // 6. 点击提交按钮
    await page.click('button:has-text("提交")');
    
    // 7. 等待提交完成，进入对话详情
    await page.waitForSelector('.detail-view');
    
    // 8. 截图记录新建对话成功后的详情页
    await page.screenshot({ 
      path: 'gui-test-screenshots/t6_conversation_detail.png',
      fullPage: true 
    });
    
    // 9. 验证消息内容显示正确
    await expect(page.locator('.bubble-text')).toContainText('测试诉求：水管漏水需要维修');
  });

  test('P0-3: 发送消息', async ({ page }) => {
    // 先登录
    await loginOwner(page, TEST_OWNER.phone, TEST_OWNER.password);
    
    // 进入对话页
    await page.getByRole('link', { name: /物业 AI 助手/ }).click();
    await page.waitForLoadState('networkidle');
    
    // 先创建一个对话
    await page.click('button:has-text("发起诉求")');
    await page.waitForSelector('.el-dialog');
    await page.fill('textarea[placeholder*="请描述您的诉求"]', '测试对话：用于发送消息测试');
    await page.click('button:has-text("提交")');
    await page.waitForSelector('.detail-view');
    
    // 返回列表
    await page.click('button:has-text("返回列表")');
    await page.waitForSelector('.conversation-list');
    
    // 点击第一个对话进入详情
    await page.click('.conversation-card:first-child');
    await page.waitForSelector('.detail-view');
    
    // 1. 截图记录进入详情页的状态
    await page.screenshot({ 
      path: 'gui-test-screenshots/t7_before_send.png',
      fullPage: true 
    });
    
    // 2. 输入消息内容
    await page.fill('textarea[placeholder*="请输入消息内容"]', '这是测试消息');
    
    // 3. 截图记录输入消息后的状态
    await page.screenshot({ 
      path: 'gui-test-screenshots/t8_message_input.png',
      fullPage: true 
    });
    
    // 4. 点击发送按钮
    await page.click('button:has-text("发送")');
    
    // 5. 等待发送完成
    await page.waitForSelector('.message-row.mine:last-child');
    
    // 6. 截图记录发送成功后的状态
    await page.screenshot({ 
      path: 'gui-test-screenshots/t9_message_sent.png',
      fullPage: true 
    });
    
    // 7. 验证新消息显示在右侧（业主消息）
    const lastMessage = page.locator('.message-row.mine:last-child .bubble-text');
    await expect(lastMessage).toContainText('这是测试消息');
  });

  test('P1-1: 空消息发送验证', async ({ page }) => {
    // 先登录
    await loginOwner(page, TEST_OWNER.phone, TEST_OWNER.password);
    
    // 进入对话页
    await page.getByRole('link', { name: /物业 AI 助手/ }).click();
    await page.waitForLoadState('networkidle');
    
    // 先创建一个对话
    await page.click('button:has-text("发起诉求")');
    await page.waitForSelector('.el-dialog');
    await page.fill('textarea[placeholder*="请描述您的诉求"]', '测试对话：用于空消息验证');
    await page.click('button:has-text("提交")');
    await page.waitForSelector('.detail-view');
    
    // 返回列表
    await page.click('button:has-text("返回列表")');
    await page.waitForSelector('.conversation-list');
    
    // 点击第一个对话进入详情
    await page.click('.conversation-card:first-child');
    await page.waitForSelector('.detail-view');
    
    // 1. 截图记录空消息状态
    await page.screenshot({ 
      path: 'gui-test-screenshots/t10_empty_message.png',
      fullPage: true 
    });
    
    // 2. 验证发送按钮应该被禁用（空消息时）
    await expect(page.locator('button:has-text("发送")')).toBeDisabled();
  });

  test('P1-2: 返回列表功能', async ({ page }) => {
    // 先登录
    await loginOwner(page, TEST_OWNER.phone, TEST_OWNER.password);
    
    // 进入对话页
    await page.getByRole('link', { name: /物业 AI 助手/ }).click();
    await page.waitForLoadState('networkidle');
    
    // 先创建一个对话
    await page.click('button:has-text("发起诉求")');
    await page.waitForSelector('.el-dialog');
    await page.fill('textarea[placeholder*="请描述您的诉求"]', '测试对话：用于返回列表测试');
    await page.click('button:has-text("提交")');
    await page.waitForSelector('.detail-view');
    
    // 返回列表
    await page.click('button:has-text("返回列表")');
    await page.waitForSelector('.conversation-list');
    
    // 点击第一个对话进入详情
    await page.click('.conversation-card:first-child');
    await page.waitForSelector('.detail-view');
    
    // 1. 截图记录详情页状态
    await page.screenshot({ 
      path: 'gui-test-screenshots/t11_detail_before_back.png',
      fullPage: true 
    });
    
    // 2. 点击返回按钮
    await page.click('button:has-text("返回列表")');
    
    // 3. 等待返回列表页
    await page.waitForSelector('.conversation-list');
    
    // 4. 截图记录返回列表后的状态
    await page.screenshot({ 
      path: 'gui-test-screenshots/t12_back_to_list.png',
      fullPage: true 
    });
    
    // 5. 验证返回成功
    await expect(page.getByRole('button', { name: '发起诉求', exact: true })).toBeVisible();
    await expect(page.getByRole('button', { name: /返回列表/ })).toBeHidden();
  });

  test('P2-1: 超长消息输入验证', async ({ page }) => {
    // 先登录
    await loginOwner(page, TEST_OWNER.phone, TEST_OWNER.password);
    
    // 进入对话页
    await page.getByRole('link', { name: /物业 AI 助手/ }).click();
    await page.waitForLoadState('networkidle');
    
    // 先创建一个对话
    await page.click('button:has-text("发起诉求")');
    await page.waitForSelector('.el-dialog');
    await page.fill('textarea[placeholder*="请描述您的诉求"]', '测试对话：用于超长消息测试');
    await page.click('button:has-text("提交")');
    await page.waitForSelector('.detail-view');
    
    // 返回列表
    await page.click('button:has-text("返回列表")');
    await page.waitForSelector('.conversation-list');
    
    // 点击第一个对话进入详情
    await page.click('.conversation-card:first-child');
    await page.waitForSelector('.detail-view');
    
    // 1. 输入超长消息（超过4000字）
    const longMessage = 'A'.repeat(4001);
    await page.fill('textarea[placeholder*="请输入消息内容"]', longMessage);
    
    // 2. 截图记录超长消息输入状态
    await page.screenshot({ 
      path: 'gui-test-screenshots/t13_long_message.png',
      fullPage: true 
    });
    
    // 3. 验证输入框有maxlength属性限制
    const textarea = page.locator('textarea[placeholder*="请输入消息内容"]');
    await expect(textarea).toHaveAttribute('maxlength', '4000');
  });

  test('P3-1: 消息气泡对齐验证', async ({ page }) => {
    // 先登录
    await loginOwner(page, TEST_OWNER.phone, TEST_OWNER.password);
    
    // 进入对话页
    await page.getByRole('link', { name: /物业 AI 助手/ }).click();
    await page.waitForLoadState('networkidle');
    
    // 先创建一个对话
    await page.click('button:has-text("发起诉求")');
    await page.waitForSelector('.el-dialog');
    await page.fill('textarea[placeholder*="请描述您的诉求"]', '测试对话：用于气泡对齐测试');
    await page.click('button:has-text("提交")');
    await page.waitForSelector('.detail-view');
    
    // 返回列表
    await page.click('button:has-text("返回列表")');
    await page.waitForSelector('.conversation-list');
    
    // 点击第一个对话进入详情
    await page.click('.conversation-card:first-child');
    await page.waitForSelector('.detail-view');
    
    // 1. 截图记录消息气泡布局
    await page.screenshot({ 
      path: 'gui-test-screenshots/t15_bubble_layout.png',
      fullPage: true 
    });
    
    // 2. 验证业主消息在右侧
    const mineMessages = page.locator('.message-row.mine');
    const mineCount = await mineMessages.count();
    
    if (mineCount > 0) {
      // 验证业主消息的样式
      for (let i = 0; i < mineCount; i++) {
        const message = mineMessages.nth(i);
        await expect(message).toHaveCSS('justify-content', 'flex-end');
      }
    }
    
    // 3. 验证客服消息在左侧
    const theirMessages = page.locator('.message-row.theirs');
    const theirCount = await theirMessages.count();
    
    if (theirCount > 0) {
      // 验证客服消息的样式
      for (let i = 0; i < theirCount; i++) {
        const message = theirMessages.nth(i);
        await expect(message).toHaveCSS('justify-content', 'flex-start');
      }
    }
  });
});
