import { describe, expect, it } from 'vitest'
import conversationListSource from '@/admin/customerservice/ConversationListPage.vue?raw'
import conversationDetailSource from '@/admin/customerservice/ConversationDetailPage.vue?raw'
import ownerConversationsSource from '@/owner/conversations/OwnerConversationsPage.vue?raw'

describe('系统催缴通知会话展示（27.d-S1）', () => {
  it('客服列表展示会话来源并区分系统催缴', () => {
    expect(conversationListSource).toContain("row.source === 'COLLECTION_REMINDER'")
    expect(conversationListSource).toContain('系统催缴')
    expect(conversationListSource).toContain('SOURCE_TEXT')
  })

  it('客服详情展示系统催缴来源与 SYSTEM 消息标识', () => {
    expect(conversationDetailSource).toContain("detail.source === 'COLLECTION_REMINDER'")
    expect(conversationDetailSource).toContain("m.senderType === 'SYSTEM'")
    expect(conversationDetailSource).toContain('系统通知')
  })

  it('业主对话详情展示系统催缴来源', () => {
    expect(ownerConversationsSource).toContain("detail?.source === 'COLLECTION_REMINDER'")
    expect(ownerConversationsSource).toContain('系统催缴')
  })
})
