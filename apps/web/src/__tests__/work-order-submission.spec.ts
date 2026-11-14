import { beforeEach, describe, expect, it, vi } from 'vitest'

const { createOwnerWorkOrder, uploadOwnerWorkOrderAttachments } = vi.hoisted(() => ({
  createOwnerWorkOrder: vi.fn(),
  uploadOwnerWorkOrderAttachments: vi.fn(),
}))
vi.mock('@property-agent/api-client', () => ({ createOwnerWorkOrder, uploadOwnerWorkOrderAttachments }))

import { createSubmissionKey, submitOwnerWorkOrderWithAttachments } from '@/owner/work-orders/workOrderSubmission'

describe('work-order submission reliability', () => {
  beforeEach(() => { createOwnerWorkOrder.mockReset(); uploadOwnerWorkOrderAttachments.mockReset() })

  it('can start a repair on a browser origin that exposes random bytes but not randomUUID', () => {
    const getRandomValues = globalThis.crypto.getRandomValues.bind(globalThis.crypto)
    vi.stubGlobal('crypto', { getRandomValues })
    try {
      expect(createSubmissionKey()).toMatch(/^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/)
    } finally {
      vi.unstubAllGlobals()
    }
  })

  it('reuses the same key when the same form is retried', async () => {
    createOwnerWorkOrder.mockResolvedValue({ data: { id: 'wo-1' } })
    const key = createSubmissionKey()
    await submitOwnerWorkOrderWithAttachments({ unitId: 'unit-1', description: '漏水', contactPhone: '13800000001' }, key, [])
    await submitOwnerWorkOrderWithAttachments({ unitId: 'unit-1', description: '漏水', contactPhone: '13800000001' }, key, [])
    expect(createOwnerWorkOrder).toHaveBeenNthCalledWith(1, expect.objectContaining({ headers: { 'Idempotency-Key': key } }))
    expect(createOwnerWorkOrder).toHaveBeenNthCalledWith(2, expect.objectContaining({ headers: { 'Idempotency-Key': key } }))
  })

  it('does not create a second order when attachment upload fails', async () => {
    createOwnerWorkOrder.mockResolvedValue({ data: { id: 'wo-1' } })
    uploadOwnerWorkOrderAttachments.mockRejectedValue(new Error('MinIO down'))
    const result = await submitOwnerWorkOrderWithAttachments({ unitId: 'unit-1', description: '漏水', contactPhone: '13800000001' }, 'key-1', [new File(['x'], 'a.png', { type: 'image/png' })])
    expect(result).toEqual({ id: 'wo-1', attachmentFailed: true })
    expect(createOwnerWorkOrder).toHaveBeenCalledTimes(1)
    expect(uploadOwnerWorkOrderAttachments).toHaveBeenCalledTimes(1)
  })
})
