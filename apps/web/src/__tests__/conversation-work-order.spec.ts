import { describe, expect, it } from 'vitest'
import type { MessageResponse } from '@property-agent/api-client'
import conversationDetailSource from '@/admin/customerservice/ConversationDetailPage.vue?raw'
import workOrderDetailSource from '@/admin/workorders/WorkOrderDetailPage.vue?raw'
import {
  canAbandonBlockedConversationWorkOrderAttempt,
  canCreateConversationWorkOrder,
  canSubmitConversationWorkOrder,
  conversationWorkOrderBody,
  eligibleSourceMessages,
  reuseOrCreateConversationWorkOrderAttempt,
} from '@/admin/customerservice/conversationWorkOrder'

const form = {
  sourceMessageId: 'message-owner',
  unitId: ' unit-1 ',
  category: '',
  categorySpecified: false,
  description: '  水管漏水  ',
  contactPhone: ' 13800000001 ',
}

function message(id: string, senderType: string): MessageResponse {
  return {
    id,
    conversationId: 'conversation-1',
    senderType: senderType as MessageResponse['senderType'],
    senderName: senderType,
    channel: 'OWNER_WEB',
    content: '报修内容',
    createdAt: '2026-10-12T00:00:00Z',
  }
}

describe('客服会话人工转单表单', () => {
  it('页面只调用生成 Client，成功后双向展示持久来源链接', () => {
    expect(conversationDetailSource).toContain('createWorkOrderFromConversation({')
    expect(conversationDetailSource).toContain("v-if=\"canOpenWorkOrderDialog\"")
    expect(conversationDetailSource).toContain('canResumeWorkOrderAttempt')
    expect(conversationDetailSource).toContain('恢复转单请求')
    expect(conversationDetailSource).toContain('detail.workOrderSources')
    expect(workOrderDetailSource).toContain('detail.source.sourceMessageId')
    expect(workOrderDetailSource).toContain('detail.source === null')
    expect(workOrderDetailSource).toContain('当前服务版本未提供来源记录')
    expect(workOrderDetailSource).toContain('openSourceConversation')
  })

  it('仅允许有客服角色的 OPEN/WAITING_STAFF 会话创建', () => {
    expect(canCreateConversationWorkOrder('OPEN', ['ROLE-002'])).toBe(true)
    expect(canCreateConversationWorkOrder('WAITING_STAFF', ['ROLE-001'])).toBe(true)
    expect(canCreateConversationWorkOrder('RESOLVED', ['ROLE-001'])).toBe(false)
    expect(canCreateConversationWorkOrder('OPEN', ['ROLE-003'])).toBe(false)
  })

  it('只选择本会话未转单的 OWNER/STAFF 人工消息', () => {
    const messages = [message('owner', 'OWNER'), message('staff', 'STAFF'), message('agent', 'AGENT'), message('system', 'SYSTEM')]
    expect(eligibleSourceMessages(messages, new Set(['owner'])).map(({ id }) => id)).toEqual(['staff'])
  })

  it('沿用 B01 trim，并区分 category 省略和显式空字符串', () => {
    expect(conversationWorkOrderBody(form)).toEqual({
      sourceMessageId: 'message-owner', unitId: 'unit-1', description: '水管漏水', contactPhone: '13800000001',
    })
    expect(conversationWorkOrderBody({ ...form, categorySpecified: true })).toEqual({
      sourceMessageId: 'message-owner', unitId: 'unit-1', category: '', description: '水管漏水', contactPhone: '13800000001',
    })
    expect(conversationWorkOrderBody({ ...form, category: '  水暖  ' })).toMatchObject({ category: '水暖' })
  })

  it('拒绝不完整字段并保留同载荷的幂等键', () => {
    expect(conversationWorkOrderBody({ ...form, description: '  ' })).toBeNull()
    expect(conversationWorkOrderBody({ ...form, contactPhone: '1380000000' })).toBeNull()
    const body = conversationWorkOrderBody(form)
    expect(body).not.toBeNull()
    if (!body) throw new Error('valid form should produce a request body')
    const first = reuseOrCreateConversationWorkOrderAttempt(body, null, () => 'key-1')
    expect(reuseOrCreateConversationWorkOrderAttempt(body, first, () => 'key-2')).toBe(first)
    expect(reuseOrCreateConversationWorkOrderAttempt({ ...body, category: '' }, first, () => 'key-2').key).toBe('key-2')
    expect(conversationDetailSource).toContain("'Idempotency-Key': workOrderAttempt.value.key")
    expect(conversationDetailSource).toContain('body: workOrderAttempt.value.body')
    expect(conversationDetailSource).toContain('重试会复用原幂等键和请求内容')
  })

  it('409后必须显式放弃旧请求，清除已关联来源后才允许选择新来源', () => {
    expect(canAbandonBlockedConversationWorkOrderAttempt('blocked', true)).toBe(true)
    expect(canAbandonBlockedConversationWorkOrderAttempt('blocked', false)).toBe(false)
    expect(canAbandonBlockedConversationWorkOrderAttempt('uncertain', true)).toBe(false)
    expect(canSubmitConversationWorkOrder('blocked', true, true, true)).toBe(false)
    expect(canSubmitConversationWorkOrder('idle', true, true, false)).toBe(true)
    expect(canSubmitConversationWorkOrder('uncertain', true, false, true)).toBe(true)
    expect(canSubmitConversationWorkOrder('uncertain', true, false, false)).toBe(false)
    expect(canSubmitConversationWorkOrder('rejected', true, true, true)).toBe(false)
    expect(conversationDetailSource).toContain('v-if="canAbandonBlockedWorkOrderAttempt"')
    expect(conversationDetailSource).toContain('workOrderAttempt.value = null')
    expect(conversationDetailSource).toContain("workOrderForm.value.sourceMessageId = ''")
  })
})
