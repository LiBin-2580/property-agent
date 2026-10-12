import type {
  ConversationStatus,
  MessageResponse,
  WorkOrderFromConversationCreateRequest,
} from '@property-agent/api-client'

export interface ConversationWorkOrderForm {
  sourceMessageId: string
  unitId: string
  category: string
  categorySpecified: boolean
  description: string
  contactPhone: string
}

export interface ConversationWorkOrderAttempt {
  key: string
  body: WorkOrderFromConversationCreateRequest
}

export type ConversationWorkOrderSubmitState =
  | 'idle'
  | 'loading'
  | 'uncertain'
  | 'blocked'
  | 'rejected'

export function canAbandonBlockedConversationWorkOrderAttempt(
  state: ConversationWorkOrderSubmitState,
  canCreateNewRequest: boolean,
): boolean {
  return state === 'blocked' && canCreateNewRequest
}

export function canSubmitConversationWorkOrder(
  state: ConversationWorkOrderSubmitState,
  hasValidBody: boolean,
  canCreateNewRequest: boolean,
  hasAttempt: boolean,
): boolean {
  if (!hasValidBody || state === 'loading' || state === 'blocked' || state === 'rejected') return false
  return (state === 'uncertain' && hasAttempt) || canCreateNewRequest
}

export function canCreateConversationWorkOrder(
  status: ConversationStatus | undefined,
  roles: readonly string[],
): boolean {
  return (status === 'OPEN' || status === 'WAITING_STAFF')
    && roles.some((role) => role === 'ROLE-001' || role === 'ROLE-002')
}

export function eligibleSourceMessages(
  messages: readonly MessageResponse[],
  linkedMessageIds: ReadonlySet<string>,
): MessageResponse[] {
  return messages.filter((message) =>
    (message.senderType === 'OWNER' || message.senderType === 'STAFF')
      && !linkedMessageIds.has(message.id))
}

export function conversationWorkOrderBody(
  form: ConversationWorkOrderForm,
): WorkOrderFromConversationCreateRequest | null {
  const unitId = form.unitId.trim()
  const description = form.description.trim()
  const contactPhone = form.contactPhone.trim()
  const category = form.category.trim()
  const includeCategory = form.categorySpecified || category.length > 0

  if (!form.sourceMessageId || !unitId || !description || description.length > 2000
    || !/^1[3-9]\d{9}$/.test(contactPhone)
    || (includeCategory && category.length > 64)) return null

  return {
    sourceMessageId: form.sourceMessageId,
    unitId,
    ...(includeCategory ? { category } : {}),
    description,
    contactPhone,
  }
}

export function sameConversationWorkOrderRequest(
  left: WorkOrderFromConversationCreateRequest,
  right: WorkOrderFromConversationCreateRequest,
): boolean {
  return left.sourceMessageId === right.sourceMessageId
    && left.unitId === right.unitId
    && (left.category ?? '\u0000') === (right.category ?? '\u0000')
    && left.description === right.description
    && left.contactPhone === right.contactPhone
}

export function reuseOrCreateConversationWorkOrderAttempt(
  body: WorkOrderFromConversationCreateRequest,
  previous: ConversationWorkOrderAttempt | null,
  createKey: () => string,
): ConversationWorkOrderAttempt {
  if (previous && sameConversationWorkOrderRequest(previous.body, body)) return previous
  return { key: createKey(), body: { ...body } }
}
