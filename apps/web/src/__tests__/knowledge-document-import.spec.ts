import { beforeEach, describe, expect, it, vi } from 'vitest'

const api = vi.hoisted(() => ({
  importKnowledgeDocument: vi.fn(),
}))

vi.mock('@property-agent/api-client', () => api)

import knowledgePageSource from '@/admin/knowledge/KnowledgeBasePage.vue?raw'
import importDialogSource from '@/admin/knowledge/KnowledgeDocumentImportDialog.vue?raw'
import {
  KNOWLEDGE_IMPORT_MAX_BYTES,
  canImportKnowledgeDocuments,
  knowledgeDocumentImportProblemFeedback,
  useKnowledgeDocumentImport,
  validateKnowledgeDocumentImportFile,
} from '@/admin/knowledge/knowledgeDocumentImport'

const createdKeys = ['import-key-1', 'import-key-2', 'import-key-3']

function makeFlow() {
  let keyIndex = 0
  const flow = useKnowledgeDocumentImport(() => createdKeys[keyIndex++] || `import-key-${keyIndex}`)
  flow.selectFile(new File(['%PDF-1.7'], 'source.pdf', { type: 'application/pdf' }))
  flow.setTitle('  电梯困人处理  ')
  flow.setCategory('  应急  ')
  return flow
}

function problem(status: number, code: string) {
  return { type: 'about:blank', title: 'Failure', status, code, detail: 'internal stack, SQL, and file contents' }
}

function importResponse(articleId = 'article-imported') {
  return {
    articleId,
    title: '电梯困人处理',
    category: '应急',
    status: 'DRAFT',
    sourceFormat: 'pdf',
    createdAt: '2026-10-11T00:00:00Z',
  }
}

describe('21.b 知识文档导入交互', () => {
  beforeEach(() => vi.resetAllMocks())

  it('前端仅接受 PDF/DOCX 扩展名，允许 10 MiB 并拒绝空文件、超限和其他格式', () => {
    expect(validateKnowledgeDocumentImportFile({ name: 'guide.PDF', size: KNOWLEDGE_IMPORT_MAX_BYTES })).toBeNull()
    expect(validateKnowledgeDocumentImportFile({ name: 'guide.docx', size: 1 })).toBeNull()
    expect(validateKnowledgeDocumentImportFile({ name: 'empty.pdf', size: 0 })).toBe('INVALID_FILE')
    expect(validateKnowledgeDocumentImportFile({ name: 'large.docx', size: KNOWLEDGE_IMPORT_MAX_BYTES + 1 })).toBe('FILE_TOO_LARGE')
    expect(validateKnowledgeDocumentImportFile({ name: 'guide.doc', size: 1 })).toBe('UNSUPPORTED_FORMAT')
  })

  it('标题必填、最多 200 字符，分类最多 64 字符；未通过前不调用 API', async () => {
    const flow = makeFlow()
    flow.setTitle('   ')
    await flow.submit()
    expect(api.importKnowledgeDocument).not.toHaveBeenCalled()

    flow.setTitle('x'.repeat(201))
    await flow.submit()
    expect(api.importKnowledgeDocument).not.toHaveBeenCalled()

    flow.setTitle('有效标题')
    flow.setCategory('x'.repeat(65))
    await flow.submit()
    expect(api.importKnowledgeDocument).not.toHaveBeenCalled()
    expect(flow.canSubmit.value).toBe(false)
  })

  it('首次提交通过生成 SDK 发送 multipart 字段和独立 Idempotency-Key', async () => {
    api.importKnowledgeDocument.mockResolvedValue({ data: importResponse() })
    const flow = makeFlow()
    const file = flow.file.value

    await flow.submit()

    expect(api.importKnowledgeDocument).toHaveBeenCalledWith({
      body: { file, title: '电梯困人处理', category: '应急' },
      headers: { 'Idempotency-Key': 'import-key-1' },
    })
    expect(flow.state.value).toBe('success')
    expect(flow.result.value?.status).toBe('DRAFT')
  })

  it('重复点击在上传期间不会并发提交', async () => {
    let resolveRequest!: (value: { data: ReturnType<typeof importResponse> }) => void
    api.importKnowledgeDocument.mockReturnValue(new Promise((resolve) => { resolveRequest = resolve }))
    const flow = makeFlow()

    const first = flow.submit()
    await flow.submit()
    expect(flow.state.value).toBe('uploading')
    expect(api.importKnowledgeDocument).toHaveBeenCalledTimes(1)

    resolveRequest({ data: importResponse() })
    await first
    expect(flow.state.value).toBe('success')
  })

  it('网络结果未知时进入 recovering，手动重试复用原 Key 和原请求字段', async () => {
    api.importKnowledgeDocument
      .mockRejectedValueOnce(new TypeError('Network Error'))
      .mockResolvedValueOnce({ data: importResponse() })
    const flow = makeFlow()
    const originalFile = flow.file.value

    await flow.submit()
    expect(flow.state.value).toBe('recovering')
    expect(flow.idempotencyKey.value).toBe('import-key-1')
    await flow.submit()
    expect(api.importKnowledgeDocument).toHaveBeenCalledTimes(1)

    await flow.retrySameKey()
    expect(api.importKnowledgeDocument).toHaveBeenNthCalledWith(2, {
      body: { file: originalFile, title: '电梯困人处理', category: '应急' },
      headers: { 'Idempotency-Key': 'import-key-1' },
    })
    expect(flow.state.value).toBe('success')
  })

  it.each(['TASK_IN_PROGRESS', 'IMPORT_RECOVERING'])('%s 保留原 Key，等待用户手动同 Key 重试', async (code) => {
    api.importKnowledgeDocument.mockRejectedValueOnce(problem(409, code))
    const flow = makeFlow()

    await flow.submit()
    expect(flow.state.value).toBe('recovering')
    expect(flow.idempotencyKey.value).toBe('import-key-1')
    expect(flow.message.value).toContain(code === 'TASK_IN_PROGRESS' ? '仍在处理中' : '正在恢复或对账')
    await flow.retryWithNewKey()
    expect(api.importKnowledgeDocument).toHaveBeenCalledTimes(1)
  })

  it('明确业务失败不自动重试，用户选择新尝试时生成新 Key', async () => {
    api.importKnowledgeDocument
      .mockRejectedValueOnce(problem(400, 'ENCRYPTED_FILE'))
      .mockResolvedValueOnce({ data: importResponse() })
    const flow = makeFlow()

    await flow.submit()
    expect(flow.state.value).toBe('error')
    expect(api.importKnowledgeDocument).toHaveBeenCalledTimes(1)
    expect(flow.message.value).toContain('密码保护')

    await flow.retryWithNewKey()
    expect(api.importKnowledgeDocument).toHaveBeenCalledTimes(2)
    expect(api.importKnowledgeDocument.mock.calls[0]?.[0].headers['Idempotency-Key']).toBe('import-key-1')
    expect(api.importKnowledgeDocument.mock.calls[1]?.[0].headers['Idempotency-Key']).toBe('import-key-2')
  })

  it.each([
    ['INVALID_FILE', 400],
    ['FILE_TOO_LARGE', 400],
    ['UNSUPPORTED_FORMAT', 400],
    ['ENCRYPTED_FILE', 400],
    ['NO_TEXT_EXTRACTED', 400],
    ['PARSE_TIMEOUT', 409],
    ['PARSE_RESOURCE_LIMIT', 400],
    ['IMPORT_BUSY', 409],
    ['IDEMPOTENCY_CONFLICT', 409],
    ['IMPORT_STORAGE_FAILED', 500],
    ['IMPORT_INTERRUPTED', 500],
    ['VALIDATION_FAILED', 400],
  ])('稳定问题码 %s 映射为安全中文提示', (code, status) => {
    const feedback = knowledgeDocumentImportProblemFeedback(problem(status, code))
    expect(feedback.message).toMatch(/[\u4e00-\u9fa5]/)
    expect(feedback.message).not.toContain('internal stack')
    expect(feedback.message).not.toContain('SQL')
    expect(feedback.recovering).toBe(false)
  })

  it.each([[401, '登录已过期'], [403, '没有导入'], [503, '服务暂不可用']])('HTTP %i 显示安全提示', (status, expected) => {
    const feedback = knowledgeDocumentImportProblemFeedback(problem(status, 'UNKNOWN'))
    expect(feedback.message).toContain(expected)
    expect(feedback.recovering).toBe(status === 503)
  })

  it('管理页仅 ROLE-001 显示入口，并按 articleId 取详情接入现有编辑弹窗', () => {
    expect(knowledgePageSource).toContain('canImportKnowledgeDocuments(auth.user?.roles ?? [])')
    expect(knowledgePageSource).toContain('<div v-if="canManage" class="knowledge-actions">')
    expect(knowledgePageSource).toContain('<KnowledgeDocumentImportDialog\n      v-if="canManage"')
    expect(knowledgePageSource).toContain('getKnowledgeArticle({ path: { articleId }, throwOnError: false })')
    expect(knowledgePageSource).toContain('openEdit(data)')
    expect(knowledgePageSource).toContain('@imported="() => load()"')
    expect(importDialogSource).toContain("emit('editDraft', articleId)")
    expect(importDialogSource).toContain('未执行恶意软件扫描')
    expect(importDialogSource).toContain('当前页分类建议不是完整目录')
    expect(importDialogSource).toContain('草稿 · 待人工审核')
    expect(importDialogSource).not.toContain('publishKnowledgeArticle')
    expect(knowledgePageSource).toContain('createKnowledgeArticle')
    expect(knowledgePageSource).toContain('publishKnowledgeArticle')
    expect(knowledgePageSource).toContain('disableKnowledgeArticle')
  })

  it('导入权限仅授予 ROLE-001', () => {
    expect(canImportKnowledgeDocuments(['ROLE-001'])).toBe(true)
    expect(canImportKnowledgeDocuments(['ROLE-002'])).toBe(false)
    expect(canImportKnowledgeDocuments(['ROLE-003'])).toBe(false)
    expect(canImportKnowledgeDocuments(['ROLE-002', 'ROLE-003'])).toBe(false)
  })
})
