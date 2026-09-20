import type {
  MessageResponse,
  OwnerConversationCreateRequest,
  OwnerConversationPage,
  OwnerConversationResponse,
  OwnerMessageCreateRequest,
} from '@property-agent/api-client'

import { httpClient } from './authApi'

function resource(id: string): string {
  return `/owner/conversations/${encodeURIComponent(id)}`
}

export function listOwnerConversations(offset = 0, limit = 20): Promise<OwnerConversationPage> {
  return httpClient.request(`/owner/conversations?offset=${offset}&limit=${limit}`)
}

export function getOwnerConversation(id: string): Promise<OwnerConversationResponse> {
  return httpClient.request(resource(id))
}

export function createOwnerConversation(body: OwnerConversationCreateRequest): Promise<OwnerConversationResponse> {
  return httpClient.request('/owner/conversations', { method: 'POST', body })
}

export function createOwnerMessage(
  conversationId: string,
  body: OwnerMessageCreateRequest,
  idempotencyKey: string,
): Promise<MessageResponse> {
  return httpClient.request(`${resource(conversationId)}/messages`, {
    method: 'POST',
    body,
    headers: { 'Idempotency-Key': idempotencyKey },
  })
}
