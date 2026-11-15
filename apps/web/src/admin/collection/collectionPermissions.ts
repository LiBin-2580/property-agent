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

/**
 * 人工新建催缴任务入口（27.c）：仅财务可见。
 *
 * 欠费清单的 collectionStatus/disputeStatus 目前恒为 null（M6 遗留未接线），
 * 因此入口不据此隐藏；重复任务由后端 409 STATE_CONFLICT 判定并提示。
 */
export function canCreateCollectionTask(roles: string[]): boolean {
  return roles.includes('ROLE-003')
}

/**
 * 催缴数据导出入口（28，FR-COL-015）：仅财务可见，后端二次鉴权。
 */
export function canExportCollectionTask(roles: string[]): boolean {
  return roles.includes('ROLE-003')
}

/**
 * 催缴策略编辑入口（15.c/29，FR-COL-016）：仅财务可见；查看 ROLE-001/003 均可。
 */
export function canEditCollectionStrategy(roles: string[]): boolean {
  return roles.includes('ROLE-003')
}
