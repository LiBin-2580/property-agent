import { describe, expect, it } from 'vitest'

import type { OwnerConversationResponse } from '@property-agent/api-client'

import {
  conversationPreview,
  conversationStateMessage,
  conversationStatusLabel,
  lastItem,
  processingStateMessage,
  shouldContinueProcessingPolling,
} from '@/shared/conversationDomain'

describe('owner conversation presentation', () => {
  it('maps conversation and processing states', () => {
    expect(conversationStatusLabel('WAITING_STAFF')).toBe('客服处理中')
    // 23.b D33：WAITING_HUMAN 使用不暗示 Agent 已转交的中性文案（既有断言随实现同步）
    expect(processingStateMessage('WAITING_HUMAN')).toBe('等待物业人员处理')
  })

  it('keeps the transfer-to-human explanation visible after processing reaches RESULT', () => {
    expect(conversationStateMessage('WAITING_STAFF', 'AGENT_ACTIVE', 'RESULT'))
      .toBe('Agent 已转人工，物业人员将继续处理')
    expect(conversationStateMessage('WAITING_OWNER', 'AGENT_ACTIVE', 'RESULT')).toBe('')
  })

  it('polls only while processing and only after a successful load', () => {
    expect(shouldContinueProcessingPolling('PROCESSING', true)).toBe(true)
    expect(shouldContinueProcessingPolling('RESULT', true)).toBe(false)
    expect(shouldContinueProcessingPolling('RESULT', false)).toBe(true)
  })

  it('uses the latest message as list preview', () => {
    const conversation = {
      id: 'c1',
      status: 'OPEN',
      controlState: 'AGENT_ACTIVE',
      messages: [
        { id: 'm1', conversationId: 'c1', senderType: 'OWNER', channel: 'OWNER_WEB', content: '第一条', createdAt: '2026-09-20T00:00:00Z' },
        { id: 'm2', conversationId: 'c1', senderType: 'AGENT', channel: 'OWNER_WEB', content: '最新回复', createdAt: '2026-09-20T00:00:01Z' },
      ],
    } satisfies OwnerConversationResponse
    expect(conversationPreview(conversation)).toBe('最新回复')
  })

  it('reads the final item without relying on Array.prototype.at', () => {
    expect(lastItem(['first', 'last'])).toBe('last')
    expect(lastItem([])).toBeUndefined()
  })
})
