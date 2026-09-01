/**
 * 催缴页面权限定义（PAGE-COL-001）。
 *
 * @see docs/03-product-design.md PAGE-COL-001
 */
export const COLLECTION_ROLES = ['ROLE-001', 'ROLE-003'] as const

export function canAccessCollection(roles: string[]): boolean {
  return roles.some((r) => (COLLECTION_ROLES as readonly string[]).includes(r))
}
