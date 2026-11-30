import { beforeEach, describe, expect, it, vi } from 'vitest'

const { completeOwnerWorkOrderAttachments, createOwnerWorkOrder, uploadOwnerWorkOrderAttachments } = vi.hoisted(() => ({
  completeOwnerWorkOrderAttachments: vi.fn(),
  createOwnerWorkOrder: vi.fn(),
  uploadOwnerWorkOrderAttachments: vi.fn(),
}))
vi.mock('@property-agent/api-client', () => ({ completeOwnerWorkOrderAttachments, createOwnerWorkOrder, uploadOwnerWorkOrderAttachments }))

import { createSubmissionKey, submitOwnerWorkOrderWithAttachments } from '@/owner/work-orders/workOrderSubmission'

describe('work-order submission reliability', () => {
  beforeEach(() => { vi.resetAllMocks() })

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
    expect(completeOwnerWorkOrderAttachments).toHaveBeenCalledWith({ path: { workOrderId: 'wo-1' }, body: { attachmentIds: [] } })
  })

  it('signals readiness with only the uploaded attachment IDs', async () => {
    createOwnerWorkOrder.mockResolvedValue({ data: { id: 'wo-1' } })
    uploadOwnerWorkOrderAttachments.mockResolvedValue({ data: [{ fileId: 'file-1' }] })
    await submitOwnerWorkOrderWithAttachments(
      { unitId: 'unit-1', description: '现场问题', contactPhone: '13800000001' },
      'key-1', [new File(['x'], 'a.png', { type: 'image/png' })],
    )
    expect(createOwnerWorkOrder).toHaveBeenCalledWith(expect.objectContaining({
      body: expect.objectContaining({ attachmentsPending: true }),
    }))
    expect(completeOwnerWorkOrderAttachments).toHaveBeenCalledWith({
      path: { workOrderId: 'wo-1' }, body: { attachmentIds: ['file-1'] },
    })
  })

})
