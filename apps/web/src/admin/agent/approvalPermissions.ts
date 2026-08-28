export function canApproveApproval(roles: string[], item: { requiresRole003?: boolean; status?: string }) {
  return item.status === 'PENDING' && ((item.requiresRole003 && roles.includes('ROLE-003')) || (!item.requiresRole003 && roles.includes('ROLE-001')))
}

export function canWithdrawApproval(roles: string[], item: { requesterId?: string; status?: string }, operatorId: string) {
  return roles.some((role) => ['ROLE-001', 'ROLE-002', 'ROLE-003'].includes(role)) && item.status === 'PENDING' && item.requesterId === operatorId
}
