import type { FileReference } from '@property-agent/api-client'

import { API_BASE_URL, sessionCookieJar } from './authApi'
import { MiniappHttpError } from './httpClient'

// Native paths from the camera or album may have no upload-ready image filename.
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

export async function uploadWorkOrderImages(
  resourcePath: string,
  filePaths: readonly string[],
): Promise<FileReference[]> {
  const uploaded: FileReference[] = []
  const cookie = sessionCookieJar.cookieHeader()
  const xsrf = sessionCookieJar.xsrfToken()

  for (const filePath of filePaths) {
    const normalizedPath = await normalizeImageForUpload(filePath)
    const files = await new Promise<FileReference[]>((resolve, reject) => {
      uni.uploadFile({
        url: `${API_BASE_URL}${resourcePath}/attachments`,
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
