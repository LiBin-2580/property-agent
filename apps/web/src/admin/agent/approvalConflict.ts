const REFRESH_CONFLICT_CODES = new Set(['STATE_CONFLICT', 'VERSION_CONFLICT'])

/** 审批对象或快照版本变化后必须重新读取列表和详情，禁止继续使用旧快照。 */
export function isApprovalRefreshConflict(error: unknown): boolean {
  if (!error || typeof error !== 'object') return false
  const code = (error as { code?: unknown }).code
  return typeof code === 'string' && REFRESH_CONFLICT_CODES.has(code)
}
