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

import { API_BASE_URL, httpClient, sessionCookieJar } from './authApi'
import { MiniappHttpError } from './httpClient'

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

export async function uploadOwnerWorkOrderImages(
  workOrderId: string,
  filePaths: readonly string[],
): Promise<FileReference[]> {
  const uploaded: FileReference[] = []
  const cookie = sessionCookieJar.cookieHeader()
  const xsrf = sessionCookieJar.xsrfToken()

  for (const filePath of filePaths) {
    const files = await new Promise<FileReference[]>((resolve, reject) => {
      uni.uploadFile({
        url: `${API_BASE_URL}${resource('/owner/work-orders', workOrderId)}/attachments`,
        filePath,
        name: 'files',
        header: {
          ...(cookie ? { Cookie: cookie } : {}),
          ...(xsrf ? { 'X-XSRF-TOKEN': xsrf } : {}),
        },
        success: (response) => {
          let data: unknown
          try {
            data = response.data ? JSON.parse(response.data) : []
          } catch {
            reject(new Error('附件上传响应无法解析'))
            return
          }
          if (response.statusCode < 200 || response.statusCode >= 300) {
            reject(new MiniappHttpError(response.statusCode, data))
            return
          }
          resolve(Array.isArray(data) ? data as FileReference[] : [])
        },
        fail: (error) => reject(new Error(error.errMsg || '附件上传失败')),
      })
    })
    uploaded.push(...files)
  }
  return uploaded
}
