import { describe, expect, it } from 'vitest'
import conversationListSource from '@/admin/customerservice/ConversationListPage.vue?raw'
import createDialogSource from '@/admin/customerservice/StaffConversationCreateDialog.vue?raw'
import {
  activeOwnerOptions,
  currentOwnerBindings,
  reuseOrCreateStaffConversationAttempt,
  staffConversationCreateBody,
  staffConversationOwnerLabel,
  STAFF_CONVERSATION_CHANNELS,
} from '@/admin/customerservice/staffConversationCreate'
import type { OwnerAccountResponse } from '@property-agent/api-client'

const activeOwner: OwnerAccountResponse = {
  id: 'owner-1', contactId: 'contact-1', contactName: '张三', phone: '13800000001', status: 'ACTIVE',
  units: [
    { id: 'binding-active', unitId: 'unit-1', unitName: '1栋 101', ownerAccountId: 'owner-1', ownerName: '张三', isPrimaryPayer: true, effectiveFrom: '2026-01-01', effectiveTo: null },
    { id: 'binding-ended', unitId: 'unit-2', unitName: '1栋 102', ownerAccountId: 'owner-1', ownerName: '张三', isPrimaryPayer: false, effectiveFrom: '2025-01-01', effectiveTo: '2025-12-31' },
  ],
}

describe('员工新建客服会话', () => {
  it('只给 ROLE-001/002 显示入口，并成功后打开创建的详情', () => {
    expect(conversationListSource).toContain("auth.hasAnyRole(['ROLE-001', 'ROLE-002'])")
    expect(conversationListSource).toContain('v-if="canCreateStaffConversation"')
    expect(conversationListSource).toContain('@created="openDetail"')
  })

  it('只展示 ACTIVE 业主和仍有效的房屋绑定，电话仅显示尾号', () => {
    expect(activeOwnerOptions([activeOwner, { ...activeOwner, id: 'owner-2', status: 'DISABLED' }])).toEqual([activeOwner])
    expect(currentOwnerBindings(activeOwner).map((binding) => binding.unitId)).toEqual(['unit-1'])
    expect(staffConversationOwnerLabel(activeOwner)).toBe('张三 · 尾号 0001')
  })

  it('表单不暴露 Tenant/Community/senderId，渠道限于员工来源', () => {
    expect(createDialogSource).toContain('STAFF_CONVERSATION_CHANNELS')
    expect(createDialogSource).not.toContain('tenantId')
    expect(createDialogSource).not.toContain('communityId')
    expect(createDialogSource).not.toContain('senderId')
    expect(STAFF_CONVERSATION_CHANNELS.map((option) => option.value)).toEqual(['PHONE', 'WECHAT', 'OFFLINE', 'OTHER'])
  })

  it('请求保留正文原文，忽略空房屋，拒绝空白或超长正文', () => {
    const form = { ownerAccountId: 'owner-1', unitId: '', channel: 'PHONE' as const, content: '  水管漏水  ' }
    expect(staffConversationCreateBody(form)).toEqual({ ownerAccountId: 'owner-1', channel: 'PHONE', content: '  水管漏水  ' })
    expect(staffConversationCreateBody({ ...form, content: '   ' })).toBeNull()
    expect(staffConversationCreateBody({ ...form, content: 'x'.repeat(4001) })).toBeNull()
  })

  it('相同载荷重用同一幂等键，改载荷生成新键', () => {
    const body = { ownerAccountId: 'owner-1', channel: 'PHONE' as const, content: '水管漏水' }
    const first = reuseOrCreateStaffConversationAttempt(body, null, () => 'key-1')
    expect(reuseOrCreateStaffConversationAttempt(body, first, () => 'key-2')).toBe(first)
    expect(reuseOrCreateStaffConversationAttempt({ ...body, content: '电梯故障' }, first, () => 'key-2').key).toBe('key-2')
  })

  it('失败保留输入和相同请求重试，防重复点击，并跳转详情', () => {
    expect(createDialogSource).toContain("'Idempotency-Key': attempt.value.key")
    expect(createDialogSource).toContain('body: attempt.value.body')
    expect(createDialogSource).toContain("if (submitting.value) return")
    expect(createDialogSource).toContain('使用相同请求重试')
    expect(createDialogSource).toContain('emit(\'created\', conversationId)')
    expect(createDialogSource).toContain('submitError.value = errorMessage(error')
  })
})
