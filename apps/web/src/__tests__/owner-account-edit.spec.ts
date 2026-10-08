import { describe, expect, it } from 'vitest'
import ownerAccountsSource from '@/admin/owner/OwnerAccountsPage.vue?raw'

describe('业主账号手机号编辑', () => {
  it('仅为 ROLE-001/002 提供编辑入口并调用生成 Client', () => {
    expect(ownerAccountsSource).toContain("auth.hasAnyRole(['ROLE-001', 'ROLE-002'])")
    expect(ownerAccountsSource).toContain('updateOwnerAccount({')
    expect(ownerAccountsSource).toContain('body: { phone: editPhone.value }')
    expect(ownerAccountsSource).toContain('编辑手机号')
  })

  it('表单只提交手机号，联系人只读且显示旧会话退出提示', () => {
    expect(ownerAccountsSource).toContain(':model-value="editingAccount?.contactName || \'—\'" disabled')
    expect(ownerAccountsSource).toContain('登录手机号')
    expect(ownerAccountsSource).toContain('旧手机号的登录会话将退出')
    expect(ownerAccountsSource).not.toContain('body: { contactId: editingAccount')
  })

  it('非法号码阻止提交，提交中禁用重复保存并反馈服务端冲突', () => {
    expect(ownerAccountsSource).toContain('PHONE_PATTERN.test(editPhone.value)')
    expect(ownerAccountsSource).toContain('if (!account || editSubmitting.value) return')
    expect(ownerAccountsSource).toContain(':loading="editSubmitting"')
    expect(ownerAccountsSource).toContain("errorMessage(err, '手机号更新失败，请刷新后重试')")
  })
})
