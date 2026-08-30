import { createOwnerWorkOrder, uploadOwnerWorkOrderAttachments } from '@property-agent/api-client'
import type { OwnerWorkOrderCreateRequest } from '@property-agent/api-client'

export function createSubmissionKey(): string {
  return globalThis.crypto.randomUUID()
}

export async function submitOwnerWorkOrderWithAttachments(
  body: OwnerWorkOrderCreateRequest,
  submissionKey: string,
  files: File[],
): Promise<{ id: string; attachmentFailed: boolean }> {
  const { data } = await createOwnerWorkOrder({ headers: { 'Idempotency-Key': submissionKey }, body })
  if (!data) throw new Error('创建报修响应为空')
  if (!files.length) return { id: data.id, attachmentFailed: false }
  try {
    await uploadOwnerWorkOrderAttachments({ path: { workOrderId: data.id }, body: { files } })
    return { id: data.id, attachmentFailed: false }
  } catch {
    return { id: data.id, attachmentFailed: true }
  }
}
