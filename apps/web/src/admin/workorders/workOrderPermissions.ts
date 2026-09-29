const TERMINAL = new Set(['CLOSED', 'CANCELLED', 'REJECTED'])
const CANCELABLE = new Set(['PENDING_INFO', 'PENDING_ASSIGNMENT', 'PENDING_ACCEPTANCE', 'IN_PROGRESS', 'PENDING_INSPECTION'])
const REJECTABLE = new Set(['PENDING_INFO', 'PENDING_ASSIGNMENT'])

export function canBatchAssignWorkOrders(roles: readonly string[]): boolean {
  return roles.includes('ROLE-001')
}

export function canAssignWorkOrder(status: string, roles: readonly string[]): boolean {
  return status === 'PENDING_ASSIGNMENT' && (roles.includes('ROLE-001') || roles.includes('ROLE-002'))
}

export function canCancelWorkOrder(status: string, roles: readonly string[]): boolean {
  if (!CANCELABLE.has(status) || TERMINAL.has(status)) return false
  if (status === 'IN_PROGRESS' || status === 'PENDING_INSPECTION') return roles.includes('ROLE-001')
  return roles.includes('ROLE-001') || roles.includes('ROLE-002')
}

export function canRejectWorkOrder(status: string, roles: readonly string[]): boolean {
  return REJECTABLE.has(status) && (roles.includes('ROLE-001') || roles.includes('ROLE-002'))
}

export function canSetExpectedCompletion(status: string, roles: readonly string[]): boolean {
  return CANCELABLE.has(status) && roles.includes('ROLE-001')
}

export function canInspectWorkOrder(status: string, roles: readonly string[]): boolean {
  return status === 'PENDING_INSPECTION' && (roles.includes('ROLE-001') || roles.includes('ROLE-002'))
}

export function canConfirmWorkOrderReopen(status: string, reopenRequested: boolean | null | undefined, roles: readonly string[]): boolean {
  return status === 'CLOSED' && reopenRequested === true && (roles.includes('ROLE-001') || roles.includes('ROLE-002'))
}

export function canViewTimeoutSettings(roles: readonly string[]): boolean {
  return roles.includes('ROLE-001')
}

export function canManageTimeoutSettings(roles: readonly string[]): boolean {
  return roles.includes('ROLE-001')
}
