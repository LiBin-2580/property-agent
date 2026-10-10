import { describe, expect, it } from 'vitest'
import {
  conversationStateMessage,
  processingStateMessage,
  shouldContinueProcessingPolling,
} from '../src/shared/conversationDomain'

describe('业主端人工等待状态文案', () => {
  it('WAITING_HUMAN 使用不暗示 Agent 已转交的中性文案', () => {
    expect(processingStateMessage('WAITING_HUMAN')).toBe('等待物业人员处理')
    expect(conversationStateMessage('WAITING_STAFF', 'HUMAN_TAKEOVER', 'WAITING_HUMAN')).toBe('等待物业人员处理')
  })

  it('人工等待不继续 Agent 处理中轮询，PROCESSING 仍继续轮询', () => {
    expect(shouldContinueProcessingPolling('WAITING_HUMAN', true)).toBe(false)
    expect(shouldContinueProcessingPolling('PROCESSING', true)).toBe(true)
  })
})
