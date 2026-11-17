import type { SessionUser } from '@/stores/auth'

export function staffSessionScope(user: Pick<SessionUser, 'accountId' | 'tenantId' | 'communityId' | 'roles'>): string {
  return [user.accountId, user.tenantId, user.communityId, [...new Set(user.roles)].sort().join(',')].join('/')
}
