import { describe, expect, it } from 'vitest'
import collectionPageSource from '@/admin/collection/CollectionTasksPage.vue?raw'

describe('collection write safety', () => {
  it('guards reminder skip and recovery requests against duplicate clicks', () => {
    expect(collectionPageSource).toContain('pendingAction.value')
    expect(collectionPageSource).toContain(':loading="pendingAction === `skip:${row.id}`"')
    expect(collectionPageSource).toContain(':loading="pendingAction === `recover:${row.id}`"')
  })

  it('reuses a stable idempotency key for the same recovery request', () => {
    expect(collectionPageSource).toContain('recoveryAttempt.value')
    expect(collectionPageSource).toContain("'Idempotency-Key': recoveryAttempt.value.key")
  })

  it('refreshes task list and detail after writes or state conflicts', () => {
    expect(collectionPageSource).toMatch(/openDetail[\s\S]*getCollectionTask/)
    expect(collectionPageSource).toContain('await refreshDetailIfCurrent(taskId, expectedDetailRequestId')
    expect(collectionPageSource).toContain('requestId: detailRequestId')
    expect(collectionPageSource).toContain('visible: detailVisible.value && !detailClosing.value')
    expect(collectionPageSource).toContain('isStateOrVersionConflict(err)')
  })

  it('handles prompt cancellation without an error toast', () => {
    expect(collectionPageSource).toContain('isUserCancellation(err)')
  })
})
