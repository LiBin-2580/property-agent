<script setup lang="ts">
import { computed, ref } from 'vue'
import { ElMessage } from 'element-plus'
import {
  runKnowledgeRetrievalSandbox,
  type KnowledgeRetrievalSandboxRequest,
  type KnowledgeRetrievalSandboxResponse,
} from '@property-agent/api-client'
import { errorMessage, problemCode, requireApiData } from '@/shared/api/errors'

const emit = defineEmits<{
  (e: 'navigate', articleId: string): void
  (e: 'open-outbound'): void
}>()

type SandboxAudience = NonNullable<KnowledgeRetrievalSandboxRequest['audience']>
type SimulateRole = NonNullable<KnowledgeRetrievalSandboxRequest['simulateRole']>

const AUDIENCE_OPTIONS: Array<{ value: SandboxAudience; label: string }> = [
  { value: 'OWNER', label: 'OWNER · 业主客服视角' },
  { value: 'STAFF', label: 'STAFF · 员工助手视角' },
  { value: 'REPAIR', label: 'REPAIR · 维修 Agent 视角' },
  { value: 'COLLECTION', label: 'COLLECTION · 追缴 Agent 视角' },
]

const SIMULATE_ROLE_OPTIONS: Array<{ value: SimulateRole; label: string }> = [
  { value: 'ROLE-001', label: 'ROLE-001 · 物业经理' },
  { value: 'ROLE-002', label: 'ROLE-002 · 客服' },
  { value: 'ROLE-003', label: 'ROLE-003 · 财务' },
]

const question = ref('')
const audience = ref<SandboxAudience>('OWNER')
const simulateRole = ref<SimulateRole>('ROLE-001')
const running = ref(false)
const error = ref('')
const outboundBlocked = ref(false)
const result = ref<KnowledgeRetrievalSandboxResponse | null>(null)

const questionPlaceholder = computed(() => {
  switch (audience.value) {
    case 'STAFF':
      return '输入模拟员工提问，例如：装修押金退还规定是什么？'
    case 'REPAIR':
      return '输入模拟报修工单描述，例如：3号楼电梯运行异响伴随卡顿'
    case 'COLLECTION':
      return '输入模拟催缴/异议场景，例如：漏水工单还没修好先不交物业费'
    default:
      return '输入模拟业主咨询，例如：地下车位月租多少钱、装修保证金什么时候退？'
  }
})

function audienceLabel(value: string): string {
  return AUDIENCE_OPTIONS.find(o => o.value === value)?.label ?? value
}

function outcomeLabel(outcome: KnowledgeRetrievalSandboxResponse['outcome']): string {
  switch (outcome) {
    case 'ANSWERED': return '命中并生成试答'
    case 'MATCHED': return '检索命中（已返回注入预览）'
    case 'NO_MATCH': return '未命中（NO_MATCH）'
    case 'INSUFFICIENT': return '依据不足（INSUFFICIENT）'
    default: return '降级/复核未通过（DEGRADED）'
  }
}

function outcomeTag(outcome: KnowledgeRetrievalSandboxResponse['outcome']): 'success' | 'warning' | 'danger' | 'info' {
  if (outcome === 'ANSWERED' || outcome === 'MATCHED') return 'success'
  if (outcome === 'DEGRADED') return 'danger'
  return 'warning'
}

function catalogModeLabel(mode: KnowledgeRetrievalSandboxResponse['catalogMode']): string {
  switch (mode) {
    case 'CATEGORIES_REQUIRED': return '两级分类目录'
    case 'STAFF_SEARCH': return '员工修订版章节检索（零模型）'
    case 'BUDGET_EXCEEDED': return '单步目录超预算'
    case 'SKIPPED': return '内部外发关闭跳过'
    default: return '扁平目录'
  }
}

function relationLabel(relation: string): string {
  switch (relation) {
    case 'SUPERSEDES': return '替代旧版'
    case 'PREREQUISITE': return '前置背景'
    case 'SEE_ALSO': return '延伸阅读'
    default: return '相关关联'
  }
}

function sufficiencyLabel(val: string | null | undefined): string {
  if (val === 'SUFFICIENT') return '依据充分'
  if (val === 'INSUFFICIENT') return '依据不足'
  return '未进入试答'
}

async function runSandbox(): Promise<void> {
  if (running.value) return
  if (!question.value.trim()) {
    ElMessage.warning('请输入要调试的测试问题')
    return
  }
  running.value = true
  error.value = ''
  outboundBlocked.value = false
  result.value = null
  try {
    const body: KnowledgeRetrievalSandboxRequest = {
      question: question.value.trim(),
      audience: audience.value,
      ...(audience.value === 'STAFF' ? { simulateRole: simulateRole.value } : {}),
    }
    result.value = requireApiData(await runKnowledgeRetrievalSandbox({
      body,
      throwOnError: false,
    }), '检索调试沙盒执行失败')
  } catch (err) {
    const code = problemCode(err)
    if (code === 'EXTERNAL_SEND_DISABLED') {
      outboundBlocked.value = true
      error.value = '当前小区未开启「内部 Wiki 外发」，无法调试非 OWNER 受众检索。'
    } else if (code === 'SANDBOX_RATE_LIMIT_EXCEEDED') {
      error.value = '触发沙盒限流（每分钟 5 次 / 每日 50 次），请稍后再试。'
    } else {
      error.value = errorMessage(err, '检索调试沙盒调用失败，请稍后重试')
    }
  } finally {
    running.value = false
  }
}
</script>

<template>
  <section class="sandbox-panel" data-testid="knowledge-sandbox-panel">
    <div class="sandbox-header">
      <h2>多受众检索调试沙盒（仅物业经理）</h2>
      <p>
        按各受众生产真实检索链路执行无状态演练：<strong>OWNER</strong> 走完整两步导航与试答复核，
        <strong>REPAIR / COLLECTION</strong> 走 3 秒单步轻量选页与 ≤4,000 字章节预览（不套用客服试答），
        <strong>STAFF</strong> 按模拟角色直查修订版与章节（零模型调用）。
        物理零业务表写入，仅记录脱敏审计，受 5 次/分钟、50 次/日限流保护。
      </p>
      <p class="sandbox-notice">
        外发说明：OWNER 视角仅发送对外公开知识；选择 STAFF / REPAIR / COLLECTION 时需先开启「内部 Wiki 外发」开关。
      </p>
    </div>

    <form class="sandbox-form" @submit.prevent="runSandbox">
      <div class="sandbox-controls">
        <label class="control-item">
          <span>演练受众</span>
          <el-select v-model="audience" data-testid="sandbox-audience-select" class="control-select">
            <el-option
              v-for="item in AUDIENCE_OPTIONS"
              :key="item.value"
              :label="item.label"
              :value="item.value"
            />
          </el-select>
        </label>
        <label v-if="audience === 'STAFF'" class="control-item">
          <span>模拟活角色</span>
          <el-select v-model="simulateRole" data-testid="sandbox-role-select" class="control-select">
            <el-option
              v-for="item in SIMULATE_ROLE_OPTIONS"
              :key="item.value"
              :label="item.label"
              :value="item.value"
            />
          </el-select>
        </label>
      </div>
      <el-input
        v-model="question"
        type="textarea"
        :rows="2"
        maxlength="500"
        show-word-limit
        :placeholder="questionPlaceholder"
      />
      <div class="sandbox-submit">
        <el-button type="primary" native-type="submit" :loading="running">开始演练</el-button>
      </div>
    </form>

    <div v-if="error" class="sandbox-error-row" role="alert">
      <p class="sandbox-error">{{ error }}</p>
      <el-button
        v-if="outboundBlocked"
        size="small"
        type="warning"
        plain
        data-testid="sandbox-open-outbound"
        @click="emit('open-outbound')"
      >
        前往外发安全开关
      </el-button>
    </div>

    <div v-if="result" class="sandbox-result" data-testid="sandbox-result">
      <div class="result-summary">
        <el-tag :type="outcomeTag(result.outcome)">{{ outcomeLabel(result.outcome) }}</el-tag>
        <span>视角：<strong>{{ audienceLabel(result.audience) }}</strong><template v-if="result.simulateRole">（{{ result.simulateRole }}）</template></span>
        <span>目录模式：<strong>{{ catalogModeLabel(result.catalogMode) }}</strong>（已发布命中/基数：{{ result.totalPublishedPages }}）</span>
        <span v-if="result.audience === 'OWNER'">
          只读 TOCTOU 复核：<strong>{{ result.evidenceGatePassed ? '通过' : '未通过/不适用' }}</strong>
        </span>
        <span class="timings">
          耗时：总 {{ result.timingsMs.totalMs }}ms（检索/目录 {{ result.timingsMs.indexMs }} / 导航 {{ result.timingsMs.navigateMs }} / 读章 {{ result.timingsMs.readPagesMs }} / 试答 {{ result.timingsMs.composeMs }}）
        </span>
      </div>

      <p v-if="result.failureMessage" class="sandbox-error">
        诊断信息{{ result.failureCode ? `（${result.failureCode}）` : '' }}：{{ result.failureMessage }}
      </p>

      <div class="result-grid">
        <section class="result-card">
          <h3>{{ result.audience === 'STAFF' ? 'Step 1 · 活角色检索命中页' : 'Step 1 · 目录导航选页' }}</h3>
          <p v-if="result.selectedCategories.length" class="meta-line">
            两级目录所选分类：{{ result.selectedCategories.join('、') }}
          </p>
          <p v-if="result.navigationReason" class="meta-line">诊断说明：{{ result.navigationReason }}</p>
          <p v-if="!result.candidatePages.length" class="empty-line">未命中候选知识页。</p>
          <ul v-else class="candidate-list">
            <li v-for="page in result.candidatePages" :key="page.pageId">
              <button type="button" class="link-btn" @click="emit('navigate', page.pageId)">{{ page.title }}</button>
              <span class="sub">{{ page.category || '未分类' }}</span>
            </li>
          </ul>
          <div v-if="result.linkedHints.length" class="hints-box">
            <strong>1 跳关联提示：</strong>
            <ul>
              <li v-for="(hint, idx) in result.linkedHints" :key="idx">
                [{{ relationLabel(hint.relation) }}] {{ hint.targetTitle }}：{{ hint.summary || '无摘要' }}
              </li>
            </ul>
          </div>
          <p v-if="result.truncated" class="warn-line">
            提示：候选章节总长达到{{ result.audience === 'OWNER' ? ' 12,000 ' : ' 4,000 ' }}字预算上限，已按生产口径截断。
          </p>
        </section>

        <section v-if="result.audience === 'OWNER'" class="result-card">
          <h3>Step 2 · 试答与真实章节引用</h3>
          <p class="meta-line">依据判定：<strong>{{ sufficiencyLabel(result.evidenceSufficiency) }}</strong></p>
          <div v-if="result.answerPreview" class="answer-box">{{ result.answerPreview }}</div>
          <p v-else class="empty-line">无自动试答（生产环境将转人工处理）。</p>
          <div v-if="result.sources.length" class="sources-box">
            <strong>系统原样截取引用（{{ result.sources.length }} 条）：</strong>
            <ul>
              <li v-for="(src, idx) in result.sources" :key="idx">
                <div class="src-head">{{ src.title }} · <code>{{ src.reference }}</code></div>
                <div class="src-snippet">{{ src.snippet }}</div>
              </li>
            </ul>
          </div>
        </section>

        <section v-else class="result-card" data-testid="sandbox-internal-sections">
          <h3>
            {{
              result.audience === 'STAFF'
                ? 'Step 2 · 员工修订版与章节摘要预览'
                : 'Step 2 · 注入主决策的内部章节预览'
            }}
          </h3>
          <p class="meta-line">
            {{
              result.audience === 'STAFF'
                ? '员工助手直接基于已发布知识修订版与章节摘要作答（零模型嵌套调用，非实时业务数据）。'
                : '维修/追缴仅注入参考 SOP 章节辅助内部决策，不套用客服业主话术试答，且永不覆盖 L3/L2 红线。'
            }}
          </p>
          <p v-if="!result.matchedSections.length" class="empty-line">无可注入的已发布章节。</p>
          <div v-else class="sources-box">
            <ul>
              <li v-for="(sec, idx) in result.matchedSections" :key="sec.sectionId ?? `${sec.pageId}-${sec.anchor ?? idx}`">
                <div class="src-head">
                  {{ sec.title }}
                  <span v-if="sec.revisionNo" class="sub">v{{ sec.revisionNo }}</span>
                  <span v-if="sec.heading" class="sub">· {{ sec.heading }}</span>
                  <code v-if="sec.anchor"> #{{ sec.anchor }}</code>
                </div>
                <div class="src-snippet">{{ sec.snippet }}</div>
              </li>
            </ul>
          </div>
        </section>
      </div>
    </div>
  </section>
</template>

<style scoped>
.sandbox-panel { background: var(--color-surface); border: 1px solid var(--color-border); border-radius: var(--radius-md); padding: var(--spacing-4); display: flex; flex-direction: column; gap: var(--spacing-3); }
.sandbox-header h2 { margin: 0 0 var(--spacing-1); font-size: var(--font-size-h3); color: var(--color-text-primary); }
.sandbox-header p { margin: 0 0 var(--spacing-1); font-size: var(--font-size-body); color: var(--color-text-regular); }
.sandbox-notice { font-size: var(--font-size-secondary); color: var(--color-warning-text); background: var(--color-warning-soft); padding: var(--spacing-2) var(--spacing-3); border-radius: var(--radius-sm); }
.sandbox-form { display: flex; flex-direction: column; gap: var(--spacing-2); }
.sandbox-controls { display: flex; flex-wrap: wrap; gap: var(--spacing-3); align-items: center; }
.control-item { display: inline-flex; align-items: center; gap: var(--spacing-2); font-size: var(--font-size-body); color: var(--color-text-primary); }
.control-select { width: 240px; }
.sandbox-submit { display: flex; justify-content: flex-end; }
.sandbox-error-row { display: flex; flex-wrap: wrap; align-items: center; gap: var(--spacing-3); }
.sandbox-error { margin: 0; color: var(--color-danger-text); font-size: var(--font-size-body); }
.sandbox-result { display: flex; flex-direction: column; gap: var(--spacing-3); border-top: 1px solid var(--color-border); padding-top: var(--spacing-3); }
.result-summary { display: flex; flex-wrap: wrap; gap: var(--spacing-3); align-items: center; font-size: var(--font-size-body); }
.timings { color: var(--color-text-secondary); font-size: var(--font-size-secondary); }
.result-grid { display: grid; grid-template-columns: 1fr 1fr; gap: var(--spacing-3); }
.result-card { border: 1px solid var(--color-border); border-radius: var(--radius-sm); padding: var(--spacing-3); display: flex; flex-direction: column; gap: var(--spacing-2); }
.result-card h3 { margin: 0; font-size: var(--font-size-body); color: var(--color-text-primary); }
.meta-line, .empty-line { margin: 0; font-size: var(--font-size-body); color: var(--color-text-regular); }
.warn-line { margin: 0; font-size: var(--font-size-secondary); color: var(--color-warning-text); }
.candidate-list, .hints-box ul, .sources-box ul { margin: var(--spacing-1) 0 0; padding-left: var(--spacing-5); font-size: var(--font-size-body); }
.link-btn { border: none; background: none; padding: 0; color: var(--color-brand-600); cursor: pointer; text-decoration: underline; font-weight: 600; }
.sub { margin-left: var(--spacing-2); font-size: var(--font-size-secondary); color: var(--color-text-secondary); }
.answer-box { background: var(--color-surface-soft); border-radius: var(--radius-sm); padding: var(--spacing-3); white-space: pre-wrap; font-size: var(--font-size-body); line-height: var(--line-height-body); }
.src-head { font-weight: 600; color: var(--color-text-primary); }
.src-snippet { font-size: var(--font-size-secondary); color: var(--color-text-regular); white-space: pre-wrap; margin-top: var(--spacing-1); }
@media (max-width: 900px) { .result-grid { grid-template-columns: 1fr; } }
</style>
