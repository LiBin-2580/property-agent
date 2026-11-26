import type { ProblemDetails } from '@property-agent/api-client'

/**
 * 后端错误码 → 展示文案映射（编码约定 §3.4：错误提示统一走错误码映射，禁止组件内硬编码）。
 *
 * <p>api-client 配置 throwOnError 后，非 2xx 响应直接抛出解析后的
 * ProblemDetails JSON（client.gen.ts），此处按稳定业务错误码取文案；
 * 未登记的错误码回退 detail（服务端安全中文提示），再回退调用方 fallback。</p>
 */
const CODE_MESSAGES: Record<string, string> = {
  VALIDATION_FAILED: '输入校验失败，请检查填写内容',
  UNAUTHENTICATED: '登录已过期，请重新登录',
  FORBIDDEN: '当前账号无权执行此操作',
  NOT_FOUND: '对象不存在或已被删除',
  VERSION_CONFLICT: '数据已被他人修改，请刷新后重试',
  STATE_CONFLICT: '当前状态不允许此操作',
  IDEMPOTENCY_CONFLICT: '重复请求，请勿重复提交',
  TASK_IN_PROGRESS: '任务处理中，请稍后重试',
  DUPLICATE_KEY: '重复数据：名称、编号或手机号已存在',
  CONTACT_ACCOUNT_EXISTS: '该联系人已存在业主账号',
  INVALID_FILE: '文件无效，请检查格式后重试',
  INVALID_PHONE: '手机号格式不正确',
  INVALID_AREA: '面积格式不正确（正数、最多 2 位小数）',
  INVALID_FORMAT: '字段格式不正确',
  DUPLICATE_UNIT: '房屋编号重复',
  DUPLICATE_ACCOUNT: '手机号已存在业主账号',
  DUPLICATE_BUILDING_CODE: '楼栋编码已被其他楼栋使用',
  TEMPLATE_VERSION_UNSUPPORTED: '模板版本不受支持，请下载最新模板',
  INVALID_VERSION: '版本号格式不正确',
  FILE_READ_FAILED: '读取文件失败，请稍后重试',
  INVALID_OLD_PASSWORD: '原密码错误',
  ALLOCATION_MISMATCH: '分配金额与账单不匹配',
  BILL_GENERATION_CONFLICT: '账单生成冲突，请检查重复项',
  PREVIEW_EXPIRED: '账单预览已过期，请重新预览',
  BILL_CANNOT_CANCEL: '该账单已有缴费轨迹或状态不允许取消',
  ADJUSTMENT_EXCEEDS_PAID: '冲销或更正金额超过可调整实缴金额',
  INVALID_FEE_TYPE: '费用类型无效',
  INVALID_BILLING_PERIOD: '收费周期无效',
  INVALID_PAYMENT_METHOD: '收款方式无效',
  INVALID_ADJUSTMENT_TYPE: '冲销或更正类型无效',
  INVALID_PERIOD: '日期区间无效',
  INVALID_EXPORT_RANGE: '导出时间范围无效，请检查起止时间和 31 天限制',
  EXPORT_LIMIT_EXCEEDED: '匹配记录超过 10,000 条，请缩短时间范围或增加筛选条件',
  PRIMARY_PAYER_CONFLICT: '该房屋已存在有效的主要缴费责任人',
  RATE_LIMITED: '操作过于频繁，请稍后重试',
  INTERNAL_ERROR: '系统繁忙，请稍后重试',
  WORKING_REVISION_IN_REVIEW: '该页存在待审修订版，请先在待审列表中审核处理',
  OWNER_EXPOSURE_CONFIRMATION_REQUIRED: '受众扩大需要二次确认，请重新勾选确认后保存',
  UNVERIFIED_CITATION: '存在未落地的来源引用，请修正或删除后再发布',
  CANNOT_DISCARD_ONLY_DRAFT: '从未发布的知识页不可丢弃唯一草稿',
  EXTERNAL_SEND_DISABLED: '策展外发开关未开启，请先开启后重试',
  CURATION_DAILY_LIMIT_EXCEEDED: '今日策展作业已达上限，请明日再试',
}

class ApiResponseError extends Error {
  constructor(readonly status: number, readonly body: unknown, message: string) {
    super(message)
  }
}

export interface ApiDataResult<T> {
  data?: T
  error?: unknown
  response?: Pick<Response, 'ok' | 'status'>
}

/** 用生成 Client 的完整响应读取数据，保留 HTTP 状态和结构化错误正文。 */
export function requireApiData<T>(
  result: ApiDataResult<T>,
  fallback: string,
): T {
  if (result.response && !result.response.ok) {
    throw new ApiResponseError(result.response.status, result.error, fallback)
  }
  if (result.data == null) throw result.error ?? new Error(fallback)
  return result.data
}

/** 从抛出的错误或生成 Client 的失败响应中提取 ProblemDetails。 */
function toProblemDetails(err: unknown): ProblemDetails | null {
  const body = err instanceof ApiResponseError ? err.body : err
  if (body && typeof body === 'object') {
    const candidate = body as Partial<ProblemDetails>
    // 真实 ProblemDetails 必带 type；测试替身/部分错误体可能只有 status + code，按稳定码同样处理
    if (typeof candidate.status === 'number'
      && (typeof candidate.type === 'string' || typeof candidate.code === 'string')) {
      return candidate as ProblemDetails
    }
  }
  return null
}

/**
 * 错误提示文案：优先错误码映射 → 服务端 detail → fallback。
 *
 * @example
 * catch (err) {
 *   ElMessage.error(errorMessage(err, '加载失败'))
 * }
 */
export function errorMessage(err: unknown, fallback: string): string {
  const problem = toProblemDetails(err)
  if (!problem) return fallback
  if (problem.code) {
    return CODE_MESSAGES[problem.code] ?? (problem.detail || fallback)
  }
  return problem.detail || fallback
}

export function problemStatus(err: unknown): number | undefined {
  return err instanceof ApiResponseError ? err.status : toProblemDetails(err)?.status
}

/** 稳定业务错误码（非 2xx 响应或抛出的 ProblemDetails）；无则 undefined。 */
export function problemCode(err: unknown): string | undefined {
  return toProblemDetails(err)?.code
}

export function isStateOrVersionConflict(err: unknown): boolean {
  const problem = toProblemDetails(err)
  return problem?.code === 'STATE_CONFLICT' || problem?.code === 'VERSION_CONFLICT'
}

export function hasProblemCode(err: unknown, codes: readonly string[]): boolean {
  const problem = toProblemDetails(err)
  return typeof problem?.code === 'string' && codes.includes(problem.code)
}

export function isUserCancellation(err: unknown): boolean {
  return err === 'cancel' || err === 'close' || (err instanceof Error && err.name === 'CanceledError')
}
