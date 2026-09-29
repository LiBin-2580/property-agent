import {
  listCollectionTasks,
  listConversations,
  listOwnerAccounts,
  type AgentControlScope,
  type CollectionTaskResponse,
  type ConversationSummaryResponse,
  type OwnerAccountResponse,
} from '@property-agent/api-client'

export const SCOPE_OPTION_PAGE_SIZE = 20

export type ScopeOption = { value: string; label: string }
export type ScopeOptionPage = { items: ScopeOption[]; total: number }

export const AGENT_SCOPE_OPTIONS: ScopeOption[] = [
  { value: 'a0000000-0000-0000-0000-000000000001', label: '客服 Agent' },
  { value: 'a0000000-0000-0000-0000-000000000002', label: '维修 Agent' },
  { value: 'a0000000-0000-0000-0000-000000000003', label: '财务追缴 Agent' },
]

function shortId(id: string): string {
  return id.length > 12 ? `${id.slice(0, 8)}…` : id
}

export async function loadScopeOptionPage(
  scopeType: AgentControlScope,
  page: number,
  keyword = '',
): Promise<ScopeOptionPage> {
  if (scopeType === 'AGENT') {
    return { items: AGENT_SCOPE_OPTIONS, total: AGENT_SCOPE_OPTIONS.length }
  }

  const query = {
    offset: Math.max(0, page - 1) * SCOPE_OPTION_PAGE_SIZE,
    limit: SCOPE_OPTION_PAGE_SIZE,
  }
  if (scopeType === 'OWNER') {
    const { data } = await listOwnerAccounts({ query: { ...query, keyword: keyword || undefined } })
    return {
      items: (data?.items ?? []).map((owner: OwnerAccountResponse) => ({
        value: owner.id,
        label: `${owner.contactName || owner.phone} · ${owner.phone}`,
      })),
      total: data?.total ?? 0,
    }
  }
  if (scopeType === 'CONVERSATION') {
    const { data } = await listConversations({ query: { ...query, keyword: keyword || undefined } })
    return {
      items: (data?.items ?? []).map((conversation: ConversationSummaryResponse) => ({
        value: conversation.id,
        label: `${conversation.ownerName || '未知业主'} · ${conversation.unitName || '未绑定房屋'} · ${shortId(conversation.id)}`,
      })),
      total: data?.total ?? 0,
    }
  }

  const { data } = await listCollectionTasks({ query: { ...query, status: 'ACTIVE' } })
  return {
    items: (data?.items ?? []).map((task: CollectionTaskResponse) => ({
      value: task.id,
      label: `${task.ownerName || '未知业主'} · ${task.billNo || shortId(task.id)}`,
    })),
    total: data?.total ?? 0,
  }
}
