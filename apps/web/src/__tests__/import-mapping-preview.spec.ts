import { beforeEach, describe, expect, it, vi } from 'vitest'

const api = vi.hoisted(() => ({
  previewImportMapping: vi.fn(),
  uploadImport: vi.fn(),
}))

vi.mock('@property-agent/api-client', () => api)

import wizardSource from '@/admin/imports/ImportWizardPage.vue?raw'
import uploadSource from '@/admin/imports/components/UploadStep.vue?raw'
import {
  MAX_UPLOAD_BYTES,
  checkImportMapping,
  createPreviewGate,
  idlePreviewView,
  localFileGuard,
} from '@/admin/imports/importMappingPreview'

/** 预检只使用 name/size，用轻量替身避免依赖运行时 File 语义。 */
function fakeFile(name: string, size: number): File {
  return { name, size } as unknown as File
}

function supportedResponse() {
  return {
    supported: true,
    templateVersion: 'v1',
    columns: Array.from({ length: 8 }, (_, i) => ({
      index: i + 1,
      expectedHeader: `列${i + 1}`,
      matched: true,
    })),
    issues: [],
  }
}

function unsupportedResponse() {
  return {
    supported: false,
    templateVersion: 'v1',
    columns: Array.from({ length: 8 }, (_, i) => ({
      index: i + 1,
      expectedHeader: '楼栋名称*',
      matched: i === 0,
    })),
    issues: ['HEADERS_MISMATCH'],
  }
}

describe('导入模板映射预检逻辑（10.c，FR-ADM-007/AC-046）', () => {
  beforeEach(() => vi.clearAllMocks())

  it('空文件/非 xlsx/超 10 MiB 在本地拦截且不发起请求', async () => {
    expect(localFileGuard(fakeFile('empty.xlsx', 0))?.state).toBe('invalid')
    expect(localFileGuard(fakeFile('a.txt', 8))?.state).toBe('invalid')
    expect(localFileGuard(fakeFile('big.xlsx', MAX_UPLOAD_BYTES + 1))?.state).toBe('invalid')

    const view = await checkImportMapping(fakeFile('a.txt', 8))
    expect(view.state).toBe('invalid')
    expect(view.result).toBeNull()
    expect(api.previewImportMapping).not.toHaveBeenCalled()
  })

  it('精确模板返回 supported 且透传固定 8 列与空问题码', async () => {
    api.previewImportMapping.mockResolvedValue({ data: supportedResponse() })

    const view = await checkImportMapping(fakeFile('template.xlsx', 2048))

    expect(api.previewImportMapping).toHaveBeenCalledTimes(1)
    expect(api.previewImportMapping).toHaveBeenCalledWith({
      body: { file: { name: 'template.xlsx', size: 2048 } },
    })
    expect(view.state).toBe('supported')
    expect(view.result?.columns).toHaveLength(8)
    expect(view.result?.issues).toHaveLength(0)
  })

  it('版本/列头不符返回 unsupported 与稳定问题码（禁止继续上传）', async () => {
    api.previewImportMapping.mockResolvedValue({ data: unsupportedResponse() })

    const view = await checkImportMapping(fakeFile('template.xlsx', 2048))

    expect(view.state).toBe('unsupported')
    expect(view.result?.supported).toBe(false)
    expect(view.result?.issues).toContain('HEADERS_MISMATCH')
  })

  it('400 视为非法文件、403 视为无权限、其他为暂不可用', async () => {
    api.previewImportMapping.mockRejectedValueOnce({ status: 400 })
    expect((await checkImportMapping(fakeFile('x.xlsx', 10))).state).toBe('invalid')

    api.previewImportMapping.mockRejectedValueOnce({ status: 403 })
    expect((await checkImportMapping(fakeFile('x.xlsx', 10))).state).toBe('forbidden')

    api.previewImportMapping.mockRejectedValueOnce({ status: 500 })
    expect((await checkImportMapping(fakeFile('x.xlsx', 10))).state).toBe('failed')
  })

  it('请求序号守卫：文件替换后旧响应失效，invalidate 使在途响应全部失效', () => {
    const gate = createPreviewGate()
    const first = gate.next()
    const second = gate.next()
    expect(gate.isCurrent(first)).toBe(false)
    expect(gate.isCurrent(second)).toBe(true)

    gate.invalidate()
    expect(gate.isCurrent(second)).toBe(false)
  })

  it('idle 初始态不携带任何结果', () => {
    const view = idlePreviewView()
    expect(view.state).toBe('idle')
    expect(view.result).toBeNull()
    expect(view.message).toBe('')
  })
})

describe('导入向导预检接线（源码断言）', () => {
  it('先预检再上传：仅 supported 可上传，且带请求序号防乱序与 reset 失效', () => {
    expect(wizardSource).toContain('checkImportMapping')
    expect(wizardSource).toContain('createPreviewGate')
    expect(wizardSource).toContain("preview.value.state === 'supported'")
    expect(wizardSource).toContain('if (!canUpload.value || !selectedFile.value) return')
    expect(wizardSource).toContain('resetPreview')
    expect(wizardSource).not.toContain('当前接口未提供上传前的字段映射预览')
  })

  it('busy 时阻止重复预检/上传', () => {
    expect(wizardSource).toContain('if (previewBusy.value || uploading.value) return')
    expect(uploadSource).toContain(':disabled="busy || uploading"')
  })

  it('映射面板只渲染预期列与服务端结果，不渲染原始表头或数据行', () => {
    expect(wizardSource).toContain('preview.result.columns')
    expect(wizardSource).toContain('col.expectedHeader')
    expect(wizardSource).toContain('preview.result.issues')
    expect(wizardSource).toContain("col.matched ? 'success' : 'danger'")
    expect(wizardSource).not.toContain('原始表头：')
  })

  it('上传组件不再直接上传，改为上报文件并展示门禁状态', () => {
    expect(uploadSource).not.toContain('uploadImport')
    expect(uploadSource).toContain("emit('select'")
    expect(uploadSource).toContain('canUpload')
  })
})
