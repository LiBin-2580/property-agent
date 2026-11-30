import type {
  FileReference,
  RepairCompleteRequest,
  RepairProgressRequest,
  RepairProgressResponse,
  RepairRejectRequest,
  RepairWorkOrderPage,
  RepairWorkOrderResponse,
  WorkOrderStatus,
} from '@property-agent/api-client'

import { httpClient } from './authApi'
import { uploadWorkOrderImages } from './workOrderUpload'

function resource(id: string): string {
  return `/repair/work-orders/${encodeURIComponent(id)}`
}

function pageQuery(offset: number, limit: number, status?: WorkOrderStatus): string {
  const values = [`offset=${offset}`, `limit=${limit}`]
  if (status) values.push(`status=${encodeURIComponent(status)}`)
  return values.join('&')
}

export function listRepairWorkOrders(
  offset = 0,
  limit = 20,
  status?: WorkOrderStatus,
): Promise<RepairWorkOrderPage> {
  return httpClient.request(`/repair/work-orders?${pageQuery(offset, limit, status)}`)
}

export function getRepairWorkOrder(id: string): Promise<RepairWorkOrderResponse> {
  return httpClient.request(resource(id))
}

export function acceptRepairWorkOrder(id: string, version: string): Promise<RepairWorkOrderResponse> {
  return httpClient.request(`${resource(id)}/accept`, {
    method: 'POST',
    headers: { 'If-Match': version },
  })
}

export function rejectRepairWorkOrder(
  id: string,
  version: string,
  body: RepairRejectRequest,
): Promise<RepairWorkOrderResponse> {
  return httpClient.request(`${resource(id)}/reject`, {
    method: 'POST',
    body,
    headers: { 'If-Match': version },
  })
}

export function addRepairProgress(
  id: string,
  body: RepairProgressRequest,
): Promise<RepairProgressResponse> {
  return httpClient.request(`${resource(id)}/progress`, { method: 'POST', body })
}

export function completeRepairWorkOrder(
  id: string,
  version: string,
  body: RepairCompleteRequest,
): Promise<RepairWorkOrderResponse> {
  return httpClient.request(`${resource(id)}/complete`, {
    method: 'POST',
    body,
    headers: { 'If-Match': version },
  })
}

export function uploadRepairWorkOrderImages(
  workOrderId: string,
  filePaths: readonly string[],
): Promise<FileReference[]> {
  return uploadWorkOrderImages(resource(workOrderId), filePaths)
}
