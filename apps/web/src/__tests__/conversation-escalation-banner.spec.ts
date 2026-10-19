import { describe, expect, it } from 'vitest'
import conversationDetailSource from '@/admin/customerservice/ConversationDetailPage.vue?raw'

describe('ConversationDetailPage Agent escalation banner', () => {
  it('shows an explicit human-handling banner only for active Agent escalations', () => {
    expect(conversationDetailSource).toContain("detail.value?.status === 'WAITING_STAFF'")
    expect(conversationDetailSource).toContain("detail.value?.controlState === 'AGENT_ACTIVE'")
    expect(conversationDetailSource).toContain('v-if="showEscalationBanner && detail.source !== \'COLLECTION_REMINDER\'"')
    expect(conversationDetailSource).toContain('title="Agent 已转人工"')
    expect(conversationDetailSource).toContain('已自动创建人工任务')
  })
})
