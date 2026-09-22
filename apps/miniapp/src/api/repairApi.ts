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

import { API_BASE_URL, httpClient, sessionCookieJar } from './authApi'
import { MiniappHttpError } from './httpClient'

function resource(id: string): string {
  return `/repair/work-orders/${encodeURIComponent(id)}`
}

function pageQuery(offset: number, limit: number, status?: WorkOrderStatus): string {
  const values = [`offset=${offset}`, `limit=${limit}`]
  if (status) values.push(`status=${encodeURIComponent(status)}`)
  return values.join('&')
}

function normalizeImageForUpload(filePath: string): Promise<string> {
  return new Promise((resolve, reject) => {
    uni.compressImage({
      src: filePath,
      quality: 90,
      success: (result) => resolve(result.tempFilePath),
      fail: (error) => reject(new Error(error.errMsg || '图片处理失败')),
    })
  })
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

export async function uploadRepairWorkOrderImages(
  workOrderId: string,
  filePaths: readonly string[],
): Promise<FileReference[]> {
  const uploaded: FileReference[] = []
  const cookie = sessionCookieJar.cookieHeader()
  const xsrf = sessionCookieJar.xsrfToken()

  for (const filePath of filePaths) {
    const normalizedPath = await normalizeImageForUpload(filePath)
    const files = await new Promise<FileReference[]>((resolve, reject) => {
      uni.uploadFile({
        url: `${API_BASE_URL}${resource(workOrderId)}/attachments`,
        filePath: normalizedPath,
        name: 'files',
        timeout: 30_000,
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
          if (!Array.isArray(data) || data.length === 0 || data.some(file => !file || typeof file.fileId !== 'string' || !file.fileId.trim())) {
            reject(new Error('附件上传响应缺少文件 ID，请刷新确认'))
            return
          }
          resolve(data as FileReference[])
        },
        fail: (error) => reject(new Error(error.errMsg || '附件上传失败')),
      })
    })
    uploaded.push(...files)
  }
  return uploaded
}
