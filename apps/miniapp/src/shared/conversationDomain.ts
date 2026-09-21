import type {
  ConversationStatus,
  OwnerConversationResponse,
} from '@property-agent/api-client'

type ProcessingState = OwnerConversationResponse['processingState']
type ControlState = OwnerConversationResponse['controlState']

export function lastItem<T>(items: readonly T[]): T | undefined {
  return items.length > 0 ? items[items.length - 1] : undefined
}

export function conversationStatusLabel(status: ConversationStatus): string {
  const labels: Record<ConversationStatus, string> = {
    OPEN: '待处理',
    WAITING_OWNER: '等待业主',
    WAITING_STAFF: '客服处理中',
    RESOLVED: '已解决',
  }
  return labels[status]
}

export function processingStateMessage(state: ProcessingState): string {
  const messages: Partial<Record<NonNullable<ProcessingState>, string>> = {
    PROCESSING: 'Agent 正在处理，请稍候…',
    WAITING_HUMAN: 'Agent 已转人工，物业人员将继续处理',
    DEGRADED: 'Agent 服务暂时降级，已保留消息等待处理',
    FAILED: 'Agent 处理失败，物业人员可继续处理',
  }
  return state ? messages[state] ?? '' : ''
}

export function conversationStateMessage(
  status: ConversationStatus,
  controlState: ControlState,
  processingState: ProcessingState,
): string {
  const processingMessage = processingStateMessage(processingState)
  if (processingMessage) return processingMessage
  if (status === 'WAITING_STAFF' && controlState === 'AGENT_ACTIVE') {
    return 'Agent 已转人工，物业人员将继续处理'
  }
  return ''
}

export function shouldContinueProcessingPolling(state: ProcessingState, loaded: boolean): boolean {
  if (!loaded) return true
  return state === 'PROCESSING'
}

export function conversationPreview(conversation: OwnerConversationResponse): string {
  return lastItem(conversation.messages)?.content || '暂无消息'
}

export function isAgentMessage(senderType: string): boolean {
  return senderType === 'AGENT'
}
