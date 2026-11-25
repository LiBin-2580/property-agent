import { completeOwnerWorkOrderAttachments, createOwnerWorkOrder, uploadOwnerWorkOrderAttachments } from '@property-agent/api-client'
import type { OwnerWorkOrderCreateRequest } from '@property-agent/api-client'

export function createSubmissionKey(): string {
  return globalThis.crypto.randomUUID()
}

export async function submitOwnerWorkOrderWithAttachments(
  body: OwnerWorkOrderCreateRequest,
  submissionKey: string,
  files: File[],
): Promise<{ id: string; attachmentFailed: boolean; attachmentCompletionFailed?: boolean }> {
  const { data } = await createOwnerWorkOrder({
    headers: { 'Idempotency-Key': submissionKey },
    body: { ...body, attachmentsPending: files.length > 0 || undefined },
  })
  if (!data) throw new Error('创建报修响应为空')
  if (!files.length) return { id: data.id, attachmentFailed: false }
  let attachmentIds: string[] = []
  try {
    const { data: attachments } = await uploadOwnerWorkOrderAttachments({
      path: { workOrderId: data.id }, body: { files },
    })
    attachmentIds = attachments?.map((file) => file.fileId) ?? []
  } catch {
    // Finish the upload phase with no attachments so classification can start.
  }
  const attachmentFailed = attachmentIds.length !== files.length
  try {
    await completeOwnerWorkOrderAttachments({ path: { workOrderId: data.id }, body: { attachmentIds } })
  } catch {
    return { id: data.id, attachmentFailed, attachmentCompletionFailed: true }
  }
  return { id: data.id, attachmentFailed }
}
