import type {
  BillStatus,
  FileReference,
  OwnerBillDetailResponse,
  OwnerBillPage,
  OwnerCancelRequest,
  OwnerFeedbackRequest,
  OwnerWorkOrderAttachmentsCompleteRequest,
  OwnerWorkOrderCreateRequest,
  OwnerWorkOrderDetailResponse,
  OwnerWorkOrderPage,
  OwnerWorkOrderResponse,
  WorkOrderStatus,
} from '@property-agent/api-client'

import { httpClient } from './authApi'
import { uploadWorkOrderImages } from './workOrderUpload'

function pageQuery(offset: number, limit: number, status?: string): string {
  const values = [`offset=${offset}`, `limit=${limit}`]
  if (status) values.push(`status=${encodeURIComponent(status)}`)
  return values.join('&')
}

function resource(path: string, id: string): string {
  return `${path}/${encodeURIComponent(id)}`
}

export function listOwnerBills(offset = 0, limit = 20, status?: BillStatus): Promise<OwnerBillPage> {
  return httpClient.request(`/owner/bills?${pageQuery(offset, limit, status)}`)
}

export function getOwnerBill(id: string): Promise<OwnerBillDetailResponse> {
  return httpClient.request(resource('/owner/bills', id))
}

export function listOwnerWorkOrders(offset = 0, limit = 20, status?: WorkOrderStatus): Promise<OwnerWorkOrderPage> {
  return httpClient.request(`/owner/work-orders?${pageQuery(offset, limit, status)}`)
}

export function getOwnerWorkOrder(id: string): Promise<OwnerWorkOrderDetailResponse> {
  return httpClient.request(resource('/owner/work-orders', id))
}

export function createOwnerWorkOrder(
  body: OwnerWorkOrderCreateRequest,
  idempotencyKey: string,
): Promise<OwnerWorkOrderResponse> {
  return httpClient.request('/owner/work-orders', {
    method: 'POST',
    body,
    headers: { 'Idempotency-Key': idempotencyKey },
  })
}

export function requestOwnerWorkOrderCancel(
  id: string,
  version: string,
  body: OwnerCancelRequest,
): Promise<OwnerWorkOrderResponse> {
  return httpClient.request(`${resource('/owner/work-orders', id)}/cancel-request`, {
    method: 'POST',
    body,
    headers: { 'If-Match': version },
  })
}

export function submitOwnerWorkOrderFeedback(
  id: string,
  version: string,
  body: OwnerFeedbackRequest,
): Promise<OwnerWorkOrderResponse> {
  return httpClient.request(`${resource('/owner/work-orders', id)}/feedback`, {
    method: 'POST',
    body,
    headers: { 'If-Match': version },
  })
}

export function completeOwnerWorkOrderAttachments(
  workOrderId: string,
  body: OwnerWorkOrderAttachmentsCompleteRequest,
): Promise<void> {
  return httpClient.request(`${resource('/owner/work-orders', workOrderId)}/attachments/complete`, {
    method: 'POST',
    body,
  })
}

export function uploadOwnerWorkOrderImages(
  workOrderId: string,
  filePaths: readonly string[],
): Promise<FileReference[]> {
  return uploadWorkOrderImages(resource('/owner/work-orders', workOrderId), filePaths)
}
