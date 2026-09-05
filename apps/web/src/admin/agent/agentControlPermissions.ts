import type { AgentControlScope } from '@property-agent/api-client'

/**
 * Agent 控制权限矩阵：角色 → 可暂停/恢复的 scopeType。
 *
 * ROLE-001: AGENT, OWNER, CONVERSATION, COLLECTION
 * ROLE-002: CONVERSATION
 * ROLE-003: COLLECTION
 */
const SCOPE_ROLE_MAP: Record<string, AgentControlScope[]> = {
  'ROLE-001': ['AGENT', 'OWNER', 'CONVERSATION', 'COLLECTION'],
  'ROLE-002': ['CONVERSATION'],
  'ROLE-003': ['COLLECTION'],
}

export function getAllowedScopes(roles: string[]): AgentControlScope[] {
  const scopes = new Set<AgentControlScope>()
  for (const role of roles) {
    for (const s of SCOPE_ROLE_MAP[role] ?? []) scopes.add(s)
  }
  return [...scopes]
}

export function canPauseScope(roles: string[], scopeType: string): boolean {
  return getAllowedScopes(roles).includes(scopeType as AgentControlScope)
}
