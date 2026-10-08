import { previewImportMapping, type ImportMappingPreviewResponse } from '@property-agent/api-client'

/**
 * 导入模板映射预检逻辑（10.c，FR-ADM-007/AC-046，PAGE-ADM-004/FLOW-002）。
 *
 * <p>纯逻辑模块（编码约定：可测试的数据装配），页面只负责渲染与请求序号。
 * 只消费服务端返回的固定列匹配状态；绝不展示原始表头或数据行。
 * 本地扩展名/大小/空文件在发请求前拦截；400 视为非法文件、403 视为无权限。</p>
 */

export type ImportMappingPreviewState =
  | 'idle'
  | 'checking'
  | 'supported'
  | 'unsupported'
  | 'invalid'
  | 'forbidden'
  | 'failed'

export interface ImportMappingPreviewView {
  state: ImportMappingPreviewState
  /** 服务端响应；仅 supported/unsupported 态非空。 */
  result: ImportMappingPreviewResponse | null
  message: string
}

export const MAX_UPLOAD_BYTES = 10 * 1024 * 1024

export function idlePreviewView(): ImportMappingPreviewView {
  return { state: 'idle', result: null, message: '' }
}

export function checkingPreviewView(): ImportMappingPreviewView {
  return { state: 'checking', result: null, message: '' }
}

/**
 * 请求序号守卫：每次文件选择取新序号；响应回来时用 isCurrent 判断是否仍是最新文件，
 * 旧响应（或已失效状态）不得覆盖新文件。invalidate 用于重置/离开上传态。
 */
export function createPreviewGate() {
  let current = 0
  return {
    next(): number {
      current += 1
      return current
    },
    isCurrent(seq: number): boolean {
      return seq === current
    },
    invalidate(): void {
      current += 1
    },
  }
}

function statusOf(err: unknown): number | null {
  if (err && typeof err === 'object') {
    const candidate = err as { status?: unknown }
    if (typeof candidate.status === 'number') {
      return candidate.status
    }
  }
  return null
}

/** 本地预校验：空文件/非 .xlsx/超 10 MiB 直接判 invalid，不发请求。 */
export function localFileGuard(file: File): ImportMappingPreviewView | null {
  if (file.size === 0) {
    return { state: 'invalid', result: null, message: '文件为空，请选择填写好的标准模板。' }
  }
  if (!file.name.toLowerCase().endsWith('.xlsx')) {
    return { state: 'invalid', result: null, message: '仅支持 .xlsx 文件。' }
  }
  if (file.size > MAX_UPLOAD_BYTES) {
    return { state: 'invalid', result: null, message: '文件超过 10 MiB 上限。' }
  }
  return null
}

/** 调用服务端预检并归一化为可渲染状态；不抛异常。 */
export async function checkImportMapping(file: File): Promise<ImportMappingPreviewView> {  const guard = localFileGuard(file)
  if (guard) {
    return guard
  }
  try {
    const { data } = await previewImportMapping({ body: { file } })
    if (!data) {
      return { state: 'failed', result: null, message: '预检暂不可用，请重试。' }
    }
    if (data.supported) {
      return { state: 'supported', result: data, message: '模板与 V1 固定列匹配，可以开始导入。' }
    }
    return {
      state: 'unsupported',
      result: data,
      message: '模板版本或列头不符合 V1 固定模板，请重新下载模板后填写。',
    }
  } catch (err) {
    const status = statusOf(err)
    if (status === 403) {
      return { state: 'forbidden', result: null, message: '当前账号无权执行导入预检（仅系统管理员可用）。' }
    }
    if (status === 400) {
      return { state: 'invalid', result: null, message: '文件无法解析或不符合限制（.xlsx、不超过 10 MiB）。' }
    }
    return { state: 'failed', result: null, message: '预检暂不可用，请重试。' }
  }
}
