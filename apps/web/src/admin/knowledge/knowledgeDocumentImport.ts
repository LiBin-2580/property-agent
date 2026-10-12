import { computed, ref } from 'vue'
import {
  importKnowledgeDocument,
  type KnowledgeDocumentImportResponse,
} from '@property-agent/api-client'

export const KNOWLEDGE_IMPORT_MAX_BYTES = 10 * 1024 * 1024

export type KnowledgeDocumentImportState = 'idle' | 'ready' | 'uploading' | 'success' | 'error' | 'recovering'

export interface KnowledgeDocumentImportProblemFeedback {
  message: string
  code?: string
  recovering: boolean
}

export function canImportKnowledgeDocuments(roles: readonly string[]): boolean {
  return roles.includes('ROLE-001')
}

const IMPORT_ERROR_MESSAGES: Record<string, string> = {
  INVALID_FILE: '文件无效或结构无法读取，请选择有效的 PDF/DOCX 文件。',
  FILE_TOO_LARGE: '文件超过 10 MiB，请压缩或选择较小的文件。',
  UNSUPPORTED_FORMAT: '仅支持 PDF 或 DOCX 文件。',
  ENCRYPTED_FILE: '文件受密码保护，暂不支持导入。',
  NO_TEXT_EXTRACTED: '未提取到可用文本，请选择包含文本内容的 PDF/DOCX。',
  PARSE_TIMEOUT: '文档解析超时，本次未生成草稿；可使用新请求标识重新尝试。',
  PARSE_RESOURCE_LIMIT: '文档超出安全处理限制，请缩小文档后使用新请求标识重试。',
  IMPORT_BUSY: '解析服务当前繁忙，本次未完成；稍后可使用新请求标识重新尝试。',
  TASK_IN_PROGRESS: '本次导入仍在处理中。请稍后使用原请求标识重试，不要新建请求。',
  IMPORT_RECOVERING: '本次导入正在恢复或对账。请稍后使用原请求标识重试，不要新建请求。',
  IDEMPOTENCY_CONFLICT: '该请求标识已用于不同内容。核对当前导入后，可使用新请求标识重新发起。',
  IMPORT_STORAGE_FAILED: '原件存储失败，本次导入未完成；确认内容后可使用新请求标识重试。',
  IMPORT_INTERRUPTED: '本次导入已中断且未生成草稿，可使用新请求标识再次导入。',
  VALIDATION_FAILED: '标题或分类未通过校验，请检查输入内容及已有分类。',
  UNAUTHENTICATED: '登录已过期，请重新登录后再导入。',
  FORBIDDEN: '当前账号没有导入知识文档的权限。',
}

function readProblem(error: unknown): { status?: number; code?: string } | null {
  if (!error || typeof error !== 'object') return null
  const problem = error as { status?: unknown; code?: unknown }
  if (typeof problem.status !== 'number' && typeof problem.code !== 'string') return null
  return {
    ...(typeof problem.status === 'number' ? { status: problem.status } : {}),
    ...(typeof problem.code === 'string' ? { code: problem.code } : {}),
  }
}

/** 只使用稳定问题码和 HTTP 状态生成安全提示，不展示服务端 detail 或原始异常。 */
export function knowledgeDocumentImportProblemFeedback(error: unknown): KnowledgeDocumentImportProblemFeedback {
  const problem = readProblem(error)
  if (!problem) {
    return {
      message: '未收到服务器的明确结果。请保留当前表单，稍后使用原请求标识重试，以免重复生成草稿。',
      recovering: true,
    }
  }

  if (problem.code === 'TASK_IN_PROGRESS' || problem.code === 'IMPORT_RECOVERING' || problem.status === 503) {
    return {
      message: problem.code
        ? IMPORT_ERROR_MESSAGES[problem.code] ?? '服务暂不可用，尚不能确认本次结果。请稍后使用原请求标识重试。'
        : '服务暂不可用，尚不能确认本次结果。请稍后使用原请求标识重试。',
      code: problem.code,
      recovering: true,
    }
  }

  if (problem.status === 401) {
    return { message: IMPORT_ERROR_MESSAGES.UNAUTHENTICATED ?? '登录已过期，请重新登录。', code: problem.code, recovering: false }
  }
  if (problem.status === 403) {
    return { message: IMPORT_ERROR_MESSAGES.FORBIDDEN ?? '当前账号没有导入权限。', code: problem.code, recovering: false }
  }

  return {
    message: problem.code
      ? IMPORT_ERROR_MESSAGES[problem.code] ?? '导入未成功，请检查表单后使用新请求标识重新尝试。'
      : '导入未成功，请检查表单后使用新请求标识重新尝试。',
    code: problem.code,
    recovering: false,
  }
}

export function validateKnowledgeDocumentImportFile(file: Pick<File, 'name' | 'size'>): string | null {
  if (file.size <= 0) return 'INVALID_FILE'
  if (file.size > KNOWLEDGE_IMPORT_MAX_BYTES) return 'FILE_TOO_LARGE'
  if (!/\.(pdf|docx)$/i.test(file.name)) return 'UNSUPPORTED_FORMAT'
  return null
}

export function formatKnowledgeImportFileSize(size: number): string {
  if (size < 1024) return `${size} B`
  if (size < 1024 * 1024) return `${(size / 1024).toFixed(1)} KiB`
  return `${(size / (1024 * 1024)).toFixed(2)} MiB`
}

export interface KnowledgeDocumentImportRequest {
  file: File
  title: string
  category?: string
  idempotencyKey: string
}

export function useKnowledgeDocumentImport(createKey: () => string = () => globalThis.crypto.randomUUID()) {
  const file = ref<File | null>(null)
  const title = ref('')
  const category = ref('')
  const state = ref<KnowledgeDocumentImportState>('idle')
  const message = ref('')
  const problemCode = ref<string | undefined>()
  const result = ref<KnowledgeDocumentImportResponse | null>(null)
  const idempotencyKey = ref<string | null>(null)

  const locked = computed(() => state.value === 'uploading' || state.value === 'recovering')
  const formValid = computed(() => Boolean(
    file.value
      && title.value.trim().length > 0
      && title.value.trim().length <= 200
      && category.value.trim().length <= 64,
  ))
  const canSubmit = computed(() => state.value === 'ready' && formValid.value)
  const canRetryNew = computed(() => state.value === 'error' && formValid.value)

  function clearFeedback() {
    message.value = ''
    problemCode.value = undefined
    result.value = null
    idempotencyKey.value = null
  }

  function updateFormState() {
    if (locked.value || state.value === 'success') return
    clearFeedback()
    state.value = file.value ? 'ready' : 'idle'
  }

  function selectFile(nextFile: File): void {
    if (locked.value || state.value === 'success') return
    idempotencyKey.value = null
    result.value = null
    const validationCode = validateKnowledgeDocumentImportFile(nextFile)
    if (validationCode) {
      file.value = null
      state.value = 'error'
      problemCode.value = validationCode
      message.value = IMPORT_ERROR_MESSAGES[validationCode] ?? '文件校验失败，请选择有效的 PDF/DOCX。'
      return
    }
    file.value = nextFile
    state.value = 'ready'
    message.value = ''
    problemCode.value = undefined
  }

  function setTitle(value: string): void {
    if (locked.value || state.value === 'success') return
    title.value = value
    updateFormState()
  }

  function setCategory(value: string): void {
    if (locked.value || state.value === 'success') return
    category.value = value
    updateFormState()
  }

  async function performSubmit(key: string): Promise<void> {
    const selectedFile = file.value
    if (!selectedFile) return
    const request: KnowledgeDocumentImportRequest = {
      file: selectedFile,
      title: title.value.trim(),
      ...(category.value.trim() ? { category: category.value.trim() } : {}),
      idempotencyKey: key,
    }
    idempotencyKey.value = key
    message.value = ''
    problemCode.value = undefined
    state.value = 'uploading'

    try {
      const { data } = await importKnowledgeDocument({
        body: {
          file: request.file,
          title: request.title,
          ...(request.category ? { category: request.category } : {}),
        },
        headers: { 'Idempotency-Key': request.idempotencyKey },
      })
      if (!data) throw new Error('导入响应缺少结果')
      if (data.status !== 'DRAFT') throw new Error('导入响应状态不是草稿')
      result.value = data
      state.value = 'success'
      message.value = '已生成知识草稿'
    } catch (error) {
      const feedback = knowledgeDocumentImportProblemFeedback(error)
      message.value = feedback.message
      problemCode.value = feedback.code
      state.value = feedback.recovering ? 'recovering' : 'error'
    }
  }

  async function submit(): Promise<void> {
    if (state.value !== 'ready' || locked.value || !formValid.value) return
    await performSubmit(createKey())
  }

  async function retrySameKey(): Promise<void> {
    if (state.value !== 'recovering' || !idempotencyKey.value) return
    await performSubmit(idempotencyKey.value)
  }

  async function retryWithNewKey(): Promise<void> {
    if (!canRetryNew.value || locked.value) return
    await performSubmit(createKey())
  }

  function reset(): void {
    file.value = null
    title.value = ''
    category.value = ''
    state.value = 'idle'
    message.value = ''
    problemCode.value = undefined
    result.value = null
    idempotencyKey.value = null
  }

  return {
    file,
    title,
    category,
    state,
    message,
    problemCode,
    result,
    idempotencyKey,
    locked,
    canSubmit,
    canRetryNew,
    selectFile,
    setTitle,
    setCategory,
    submit,
    retrySameKey,
    retryWithNewKey,
    reset,
  }
}
