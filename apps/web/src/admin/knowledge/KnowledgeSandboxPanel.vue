<script setup lang="ts">
import { ref } from 'vue'
import { ElMessage } from 'element-plus'
import {
  runKnowledgeRetrievalSandbox,
  type KnowledgeRetrievalSandboxResponse,
} from '@property-agent/api-client'
import { errorMessage, problemCode, requireApiData } from '@/shared/api/errors'

const emit = defineEmits<{
  (e: 'navigate', articleId: string): void
}>()

const question = ref('')
const running = ref(false)
const error = ref('')
const result = ref<KnowledgeRetrievalSandboxResponse | null>(null)

function outcomeLabel(outcome: KnowledgeRetrievalSandboxResponse['outcome']): string {
  switch (outcome) {
    case 'ANSWERED': return '命中并生成试答'
    case 'NO_MATCH': return '目录未命中（NO_MATCH）'
    case 'INSUFFICIENT': return '依据不足（INSUFFICIENT）'
    default: return '降级/复核未通过（DEGRADED）'
  }
}

function outcomeTag(outcome: KnowledgeRetrievalSandboxResponse['outcome']): 'success' | 'warning' | 'danger' | 'info' {
  if (outcome === 'ANSWERED') return 'success'
  if (outcome === 'DEGRADED') return 'danger'
  return 'warning'
}

function catalogModeLabel(mode: KnowledgeRetrievalSandboxResponse['catalogMode']): string {
  return mode === 'CATEGORIES_REQUIRED' ? '两级分类目录' : '扁平目录'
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
    ElMessage.warning('请输入要调试的业主提问')
    return
  }
  running.value = true
  error.value = ''
  result.value = null
  try {
    result.value = requireApiData(await runKnowledgeRetrievalSandbox({
      body: { question: question.value.trim() },
      throwOnError: false,
    }), '检索调试沙盒执行失败')
  } catch (err) {
    const code = problemCode(err)
    error.value = code === 'SANDBOX_RATE_LIMIT_EXCEEDED'
      ? '触发沙盒限流（每分钟 5 次 / 每日 50 次），请稍后再试。'
      : errorMessage(err, '检索调试沙盒调用失败，请稍后重试')
  } finally {
    running.value = false
  }
}
</script>

<template>
  <section class="sandbox-panel" data-testid="knowledge-sandbox-panel">
    <div class="sandbox-header">
      <h2>检索调试沙盒（仅物业经理）</h2>
      <p>
        Phase 2 固定以 <strong>OWNER（业主客服视角）</strong> 完整演练生产两步式 LLM Wiki 导航与试答。
        本次调试不会创建会话/消息/工单或写入知识缺口，仅记录脱敏审计；受 5 次/分钟、50 次/日限流保护。
      </p>
      <p class="sandbox-notice">
        外发说明：执行时会将测试问题及命中的 OWNER 公开知识目录/章节发送至已配置模型（与在线客服对外范围一致）。
      </p>
    </div>

    <form class="sandbox-form" @submit.prevent="runSandbox">
      <el-input
        v-model="question"
        type="textarea"
        :rows="2"
        maxlength="500"
        show-word-limit
        placeholder="输入模拟业主咨询，例如：地下车位月租多少钱、装修保证金什么时候退？"
      />
      <div class="sandbox-submit">
        <el-button type="primary" native-type="submit" :loading="running">开始两步演练</el-button>
      </div>
    </form>

    <p v-if="error" class="sandbox-error" role="alert">{{ error }}</p>

    <div v-if="result" class="sandbox-result" data-testid="sandbox-result">
      <div class="result-summary">
        <el-tag :type="outcomeTag(result.outcome)">{{ outcomeLabel(result.outcome) }}</el-tag>
        <span>目录模式：<strong>{{ catalogModeLabel(result.catalogMode) }}</strong>（已发布 OWNER 页：{{ result.totalPublishedPages }}）</span>
        <span>只读 TOCTOU 复核：<strong>{{ result.evidenceGatePassed ? '通过' : '未通过/不适用' }}</strong></span>
        <span class="timings">
          耗时：总 {{ result.timingsMs.totalMs }}ms（目录 {{ result.timingsMs.indexMs }} / 导航 {{ result.timingsMs.navigateMs }} / 读章 {{ result.timingsMs.readPagesMs }} / 试答 {{ result.timingsMs.composeMs }}）
        </span>
      </div>

      <p v-if="result.failureMessage" class="sandbox-error">
        诊断信息{{ result.failureCode ? `（${result.failureCode}）` : '' }}：{{ result.failureMessage }}
      </p>

      <div class="result-grid">
        <section class="result-card">
          <h3>Step 1 · 目录导航选页</h3>
          <p v-if="result.selectedCategories.length" class="meta-line">
            两级目录所选分类：{{ result.selectedCategories.join('、') }}
          </p>
          <p v-if="result.navigationReason" class="meta-line">选页理由：{{ result.navigationReason }}</p>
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
          <p v-if="result.truncated" class="warn-line">提示：候选章节总长达到 12,000 字预算上限，已按生产口径截断。</p>
        </section>

        <section class="result-card">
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
      </div>
    </div>
  </section>
</template>

<style scoped>
.sandbox-panel { background: var(--color-surface); border: 1px solid var(--color-border); border-radius: var(--radius-md); padding: var(--spacing-4); display: flex; flex-direction: column; gap: 12px; }
.sandbox-header h2 { margin: 0 0 4px; font-size: var(--font-size-h3); color: var(--color-text-primary); }
.sandbox-header p { margin: 0 0 4px; font-size: 13px; color: var(--color-text-regular); }
.sandbox-notice { font-size: var(--font-size-secondary); color: var(--color-warning-text); background: var(--color-warning-soft); padding: 6px 10px; border-radius: 6px; }
.sandbox-form { display: flex; flex-direction: column; gap: 8px; }
.sandbox-submit { display: flex; justify-content: flex-end; }
.sandbox-error { margin: 0; color: var(--color-danger-text); font-size: 13px; }
.sandbox-result { display: flex; flex-direction: column; gap: 12px; border-top: 1px solid var(--color-border); padding-top: 12px; }
.result-summary { display: flex; flex-wrap: wrap; gap: 10px; align-items: center; font-size: 13px; }
.timings { color: var(--color-text-secondary); font-size: var(--font-size-secondary); }
.result-grid { display: grid; grid-template-columns: 1fr 1fr; gap: 12px; }
.result-card { border: 1px solid var(--color-border); border-radius: var(--radius-sm); padding: 12px; display: flex; flex-direction: column; gap: 8px; }
.result-card h3 { margin: 0; font-size: var(--font-size-body); color: var(--color-text-primary); }
.meta-line, .empty-line { margin: 0; font-size: 13px; color: var(--color-text-regular); }
.warn-line { margin: 0; font-size: var(--font-size-secondary); color: var(--color-warning-text); }
.candidate-list, .hints-box ul, .sources-box ul { margin: 4px 0 0; padding-left: 18px; font-size: 13px; }
.link-btn { border: none; background: none; padding: 0; color: var(--color-brand-600); cursor: pointer; text-decoration: underline; font-weight: 600; }
.sub { margin-left: 6px; font-size: var(--font-size-secondary); color: var(--color-text-secondary); }
.answer-box { background: var(--color-surface-soft); border-radius: var(--radius-sm); padding: 10px; white-space: pre-wrap; font-size: var(--font-size-body); line-height: 1.6; }
.src-head { font-weight: 600; color: var(--color-text-primary); }
.src-snippet { font-size: var(--font-size-secondary); color: var(--color-text-regular); white-space: pre-wrap; margin-top: 2px; }
@media (max-width: 900px) { .result-grid { grid-template-columns: 1fr; } }
</style>
