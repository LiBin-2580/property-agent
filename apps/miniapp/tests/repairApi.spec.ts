import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

const request = vi.hoisted(() => vi.fn())
vi.mock('@/api/authApi', () => ({
  API_BASE_URL: 'http://localhost/api/v1', httpClient: { request },
  sessionCookieJar: { cookieHeader: () => 'SESSION=test', xsrfToken: () => 'csrf-test' },
}))
import { uploadOwnerWorkOrderImages } from '@/api/ownerApi'
import { acceptRepairWorkOrder, completeRepairWorkOrder, rejectRepairWorkOrder, uploadRepairWorkOrderImages } from '@/api/repairApi'

const upload = vi.fn()
beforeEach(() => {
  vi.clearAllMocks()
  vi.stubGlobal('uni', {
    compressImage: (options: UniApp.CompressImageOptions) => options.success?.({ tempFilePath: 'normalized.jpg', errMsg: 'ok' }),
    uploadFile: upload,
  })
})
afterEach(() => vi.unstubAllGlobals())

describe('repair API transport', () => {
  it('carries the exact version and body on state transitions', async () => {
    await acceptRepairWorkOrder('wo/1', '2')
    await rejectRepairWorkOrder('wo/1', '3', { reason: '无法处理' })
    await completeRepairWorkOrder('wo/1', '4', { summary: '完成', attachmentIds: ['f1'] })
    expect(request).toHaveBeenNthCalledWith(1, '/repair/work-orders/wo%2F1/accept', { method: 'POST', headers: { 'If-Match': '2' } })
    expect(request).toHaveBeenNthCalledWith(2, '/repair/work-orders/wo%2F1/reject', { method: 'POST', headers: { 'If-Match': '3' }, body: { reason: '无法处理' } })
    expect(request).toHaveBeenNthCalledWith(3, '/repair/work-orders/wo%2F1/complete', { method: 'POST', headers: { 'If-Match': '4' }, body: { summary: '完成', attachmentIds: ['f1'] } })
  })

  it('uploads the normalized image with Session and CSRF and returns its id', async () => {
    upload.mockImplementation((options: UniApp.UploadFileOption) => {
      expect(options.filePath).toBe('normalized.jpg')
      expect(options.name).toBe('files')
      expect(options.header).toEqual({ Cookie: 'SESSION=test', 'X-XSRF-TOKEN': 'csrf-test' })
      options.success?.({ statusCode: 201, data: '[{"fileId":"f1"}]', errMsg: 'ok' })
    })
    await expect(uploadRepairWorkOrderImages('wo1', ['original.jpg'])).resolves.toEqual([{ fileId: 'f1' }])
  })

  it('preserves the server error code and rejects malformed success responses', async () => {
    upload.mockImplementationOnce((options: UniApp.UploadFileOption) => options.success?.({
      statusCode: 400, data: '{"code":"INVALID_FILE","detail":"附件大小超过限制"}', errMsg: 'ok',
    })).mockImplementationOnce((options: UniApp.UploadFileOption) => options.success?.({
      statusCode: 201, data: '{}', errMsg: 'ok',
    }))
    await expect(uploadRepairWorkOrderImages('wo1', ['a.jpg'])).rejects.toMatchObject({ statusCode: 400, problem: { code: 'INVALID_FILE' } })
    await expect(uploadRepairWorkOrderImages('wo1', ['a.jpg'])).rejects.toThrow('附件上传响应缺少文件 ID')
  })
})

describe('owner image transport', () => {
  it('uploads a native temporary path after image normalization to the owner attachment route', async () => {
    upload.mockImplementation((options: UniApp.UploadFileOption) => {
      expect(options.url).toBe('http://localhost/api/v1/owner/work-orders/wo%2F1/attachments')
      expect(options.filePath).toBe('normalized.jpg')
      expect(options.name).toBe('files')
      expect(options.header).toEqual({ Cookie: 'SESSION=test', 'X-XSRF-TOKEN': 'csrf-test' })
      options.success?.({ statusCode: 201, data: '[{"fileId":"owner-photo"}]', errMsg: 'ok' })
    })
    await expect(uploadOwnerWorkOrderImages('wo/1', ['wxfile://tmp/native-photo'])).resolves.toEqual([{ fileId: 'owner-photo' }])
  })

  it('reports a rejected upload rather than treating it as a valid photo', async () => {
    upload.mockImplementation((options: UniApp.UploadFileOption) => options.success?.({
      statusCode: 400, data: '{"code":"INVALID_FILE","detail":"附件无效"}', errMsg: 'ok',
    }))
    await expect(uploadOwnerWorkOrderImages('wo1', ['wxfile://tmp/native-photo']))
      .rejects.toMatchObject({ statusCode: 400, problem: { code: 'INVALID_FILE' } })
  })
})
