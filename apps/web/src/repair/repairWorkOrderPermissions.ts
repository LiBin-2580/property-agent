const terminal = new Set(['CLOSED', 'CANCELLED', 'REJECTED'])
export function canAcceptRepairWorkOrder(status: string): boolean { return status === 'PENDING_ACCEPTANCE' }
export function canRejectRepairWorkOrder(status: string): boolean { return status === 'PENDING_ACCEPTANCE' }
export function canRecordRepairProgress(status: string): boolean { return status === 'IN_PROGRESS' }
export function canCompleteRepairWorkOrder(status: string): boolean { return status === 'IN_PROGRESS' && !terminal.has(status) }
export function isRepairStateConflict(error: unknown): boolean { return typeof error === 'object' && error !== null && ['STATE_CONFLICT', 'VERSION_CONFLICT'].includes(String((error as { code?: unknown }).code)) }
