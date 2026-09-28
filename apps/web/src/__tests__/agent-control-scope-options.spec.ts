import { beforeEach, describe, expect, it, vi } from 'vitest'

const api = vi.hoisted(() => ({
  listOwnerAccounts: vi.fn(),
  listConversations: vi.fn(),
  listCollectionTasks: vi.fn(),
}))

vi.mock('@property-agent/api-client', () => api)

import { loadScopeOptionPage } from '@/admin/agent/agentControlScopeOptions'

describe('Agent control scope option paging', () => {
  beforeEach(() => vi.clearAllMocks())

  it('can reach owner records after the first 100 and forwards remote search', async () => {
    api.listOwnerAccounts.mockResolvedValue({ data: {
      items: [{ id: 'owner-101', contactName: '第101位业主', phone: '13800000101' }],
      total: 205,
    } })

    const result = await loadScopeOptionPage('OWNER', 6, '第101位')

    expect(api.listOwnerAccounts).toHaveBeenCalledWith({
      query: { offset: 100, limit: 20, keyword: '第101位' },
    })
    expect(result.total).toBe(205)
    expect(result.items[0]?.value).toBe('owner-101')
  })

  it('pages collection targets instead of silently truncating them', async () => {
    api.listCollectionTasks.mockResolvedValue({ data: {
      items: [{ id: 'task-41', ownerName: '业主', billNo: 'BILL-41' }],
      total: 80,
    } })

    await loadScopeOptionPage('COLLECTION', 3)

    expect(api.listCollectionTasks).toHaveBeenCalledWith({ query: { offset: 40, limit: 20, status: 'ACTIVE' } })
  })
})
