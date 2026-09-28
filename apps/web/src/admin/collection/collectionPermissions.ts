/**
 * 催缴页面权限定义（PAGE-COL-001）。
 *
 * @see docs/03-product-design.md PAGE-COL-001
 */
export const COLLECTION_ROLES = ['ROLE-001', 'ROLE-003'] as const

export function canAccessCollection(roles: string[]): boolean {
  return roles.some((r) => (COLLECTION_ROLES as readonly string[]).includes(r))
}

export function canSkipCollectionReminder(roles: string[], taskStatus: string, reminderStatus: string): boolean {
  return roles.includes('ROLE-003')
    && !['COMPLETED', 'CANCELLED'].includes(taskStatus)
    && ['PENDING', 'DRAFT_LETTER'].includes(reminderStatus)
}

export function canRequestCollectionRecovery(roles: string[], taskStatus: string, disputeStatus: string): boolean {
  return roles.some((role) => role === 'ROLE-001' || role === 'ROLE-003')
    && taskStatus === 'PAUSED'
    && disputeStatus === 'SERVICE_RESOLVED'
}
