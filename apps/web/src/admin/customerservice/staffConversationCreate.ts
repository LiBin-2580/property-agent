import type {
  BindingResponse,
  OwnerAccountResponse,
  StaffConversationChannel,
  StaffConversationCreateRequest,
} from '@property-agent/api-client'

export const STAFF_CONVERSATION_CHANNELS: ReadonlyArray<{
  label: string
  value: StaffConversationChannel
}> = [
  { label: '电话', value: 'PHONE' },
  { label: '微信', value: 'WECHAT' },
  { label: '线下', value: 'OFFLINE' },
  { label: '其他', value: 'OTHER' },
]

export interface StaffConversationCreateForm {
  ownerAccountId: string
  unitId: string
  channel: StaffConversationChannel | ''
  content: string
}

export interface StaffConversationCreateAttempt {
  key: string
  body: StaffConversationCreateRequest
}

export function activeOwnerOptions(owners: readonly OwnerAccountResponse[]): OwnerAccountResponse[] {
  return owners.filter((owner) => owner.status === 'ACTIVE')
}

export function currentOwnerBindings(owner: OwnerAccountResponse | null): BindingResponse[] {
  return (owner?.units ?? []).filter((binding) => binding.effectiveTo == null)
}

export function staffConversationOwnerLabel(owner: OwnerAccountResponse): string {
  const name = owner.contactName?.trim() || '业主'
  const suffix = owner.phone.slice(-4)
  return suffix ? `${name} · 尾号 ${suffix}` : name
}

export function staffConversationCreateBody(
  form: StaffConversationCreateForm,
): StaffConversationCreateRequest | null {
  if (!form.ownerAccountId || !form.channel || !form.content.trim() || form.content.length > 4000) {
    return null
  }

  return {
    ownerAccountId: form.ownerAccountId,
    ...(form.unitId ? { unitId: form.unitId } : {}),
    channel: form.channel,
    content: form.content,
  }
}

export function sameStaffConversationRequest(
  left: StaffConversationCreateRequest,
  right: StaffConversationCreateRequest,
): boolean {
  return left.ownerAccountId === right.ownerAccountId
    && (left.unitId ?? '') === (right.unitId ?? '')
    && left.channel === right.channel
    && left.content === right.content
}

export function reuseOrCreateStaffConversationAttempt(
  body: StaffConversationCreateRequest,
  previous: StaffConversationCreateAttempt | null,
  createKey: () => string,
): StaffConversationCreateAttempt {
  if (previous && sameStaffConversationRequest(previous.body, body)) return previous
  return { key: createKey(), body: { ...body } }
}
