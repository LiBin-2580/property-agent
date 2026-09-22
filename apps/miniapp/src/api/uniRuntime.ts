import type {
  MiniappRequestOptions,
  MiniappRequestResponse,
  MiniappRequestRuntime,
} from './httpClient'

export const uniRequestRuntime: MiniappRequestRuntime = {
  request<T>(options: MiniappRequestOptions): Promise<MiniappRequestResponse<T>> {
    return new Promise((resolve, reject) => {
      uni.request({
        url: options.url,
        method: options.method,
        data: options.data as string | object | ArrayBuffer | undefined,
        header: options.header,
        timeout: options.timeout,
        success: (response) => {
          resolve({
            statusCode: response.statusCode,
            data: response.data as T,
            header: response.header as Record<string, unknown>,
            cookies: response.cookies,
          })
        },
        fail: (error) => {
          reject(new Error(error.errMsg || '网络请求失败'))
        },
      })
    })
  },
}
