<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import {
  downloadImportTemplate,
  getImportBatch,
  uploadImport,
  type ImportBatchResponse,
} from '@property-agent/api-client'
import { ElMessage } from 'element-plus'
import { errorMessage } from '@/shared/api/errors'
import UploadStep from './components/UploadStep.vue'
import ErrorReportStep from './components/ErrorReportStep.vue'
import ConfirmStep from './components/ConfirmStep.vue'
import {
  HISTORY_PAGE_SIZE,
  loadImportHistory,
  loadingHistoryView,
  type ImportHistoryView,
} from './importHistory'
import {
  checkImportMapping,
  checkingPreviewView,
  createPreviewGate,
  idlePreviewView,
  type ImportMappingPreviewView,
} from './importMappingPreview'

/**
 * 台账导入向导（PAGE-ADM-004，FLOW-002）。
 *
 * 下载模板 → 上传（202）→ 2 秒轮询校验进度 → INVALID：错误报告（重新上传/重新校验并存）
 * → READY：摘要 + 二次确认（幂等键）→ CONFIRMED 成功页 / FAILED 失败页（终态，重新上传）。
 * 最近导入区域（10.b，FR-ADM-012）：仅 ROLE-001 白名单历史，失败呈现不可用/重试而非伪零。
 */

type Phase = 'upload' | 'polling' | 'invalid' | 'ready' | 'success' | 'failed'

const phase = ref<Phase>('upload')
const batch = ref<ImportBatchResponse | null>(null)
const pollTimer = ref<number | null>(null)

const STATUS_TEXT: Record<string, string> = {
  UPLOADED: '已上传',
  VALIDATING: '校验中',
  INVALID: '存在错误',
  READY: '可确认',
  CONFIRMED: '已确认',
  FAILED: '失败',
}

const FLOW_STEPS = [
  { title: '下载模板', note: '获取标准模板文件' },
  { title: '填写数据', note: '按模板整理台账信息' },
  { title: '上传文件', note: '选择并上传 Excel' },
  { title: '系统校验', note: '查看逐行校验结果' },
  { title: '确认导入', note: '核对摘要后整批写入' },
]

function activeStep() {
  if (phase.value === 'upload') return 1
  if (phase.value === 'polling') return 3
  if (phase.value === 'invalid') return 4
  if (phase.value === 'success') return 6
  return 5
}

function downloadTemplate() {
  downloadImportTemplate()
    .then(({ data }) => {
      if (!data) return
      const url = URL.createObjectURL(data as Blob)
      const anchor = document.createElement('a')
      anchor.href = url
      anchor.download = 'import_template_v1.xlsx'
      anchor.click()
      URL.revokeObjectURL(url)
    })
    .catch((err) => {
      ElMessage.error(errorMessage(err, '模板下载失败'))
    })
}

function stopPolling() {
  if (pollTimer.value !== null) {
    window.clearInterval(pollTimer.value)
    pollTimer.value = null
  }
}

async function refreshBatch() {
  if (!batch.value) return
  try {
    const { data } = await getImportBatch({ path: { importBatchId: batch.value.id } })
    if (!data) return
    batch.value = data
    if (data.status === 'VALIDATING' || data.status === 'UPLOADED') {
      phase.value = 'polling'
      return
    }
    stopPolling()
    if (data.status === 'INVALID') {
      phase.value = 'invalid'
    } else if (data.status === 'READY') {
      phase.value = 'ready'
    } else if (data.status === 'CONFIRMED') {
      phase.value = 'success'
    } else if (data.status === 'FAILED') {
      phase.value = 'failed'
    }
  } catch (err) {
    ElMessage.error(errorMessage(err, '批次状态获取失败'))
  }
}

function onUploaded(newBatch: ImportBatchResponse) {
  batch.value = newBatch
  phase.value = 'polling'
  stopPolling()
  // 2 秒轮询（System Design §12）
  pollTimer.value = window.setInterval(() => void refreshBatch(), 2000)
  void refreshHistory(0)
}

function onRevalidated(newBatch: ImportBatchResponse) {
  batch.value = newBatch
  phase.value = 'polling'
  stopPolling()
  pollTimer.value = window.setInterval(() => void refreshBatch(), 2000)
  void refreshHistory(0)
}

function onReuploaded() {
  stopPolling()
  batch.value = null
  phase.value = 'upload'
  resetPreview()
  void refreshHistory(0)
}

function onConfirmed(newBatch: ImportBatchResponse) {
  batch.value = newBatch
  phase.value = 'success'
  void refreshHistory(0)
}

function restart() {
  stopPolling()
  batch.value = null
  phase.value = 'upload'
  resetPreview()
}

// ---------- 上传与模板映射预检（10.c，FR-ADM-007/AC-046） ----------

const selectedFile = ref<File | null>(null)
const preview = ref<ImportMappingPreviewView>(idlePreviewView())
const uploading = ref(false)
/** 请求序号守卫：文件替换后旧预检响应不得覆盖新文件状态。 */
const previewGate = createPreviewGate()

const previewBusy = computed(() => preview.value.state === 'checking')
const canUpload = computed(
  () => preview.value.state === 'supported' && !!selectedFile.value && !uploading.value,
)
const selectedFileName = computed(() => selectedFile.value?.name ?? null)

const PREVIEW_ISSUE_TEXT: Record<string, string> = {
  TEMPLATE_VERSION_UNSUPPORTED: '模板版本不是 v1',
  HEADERS_MISMATCH: '列头缺失、改名、重排、重复或存在额外列',
}

function issueText(code: string): string {
  return PREVIEW_ISSUE_TEXT[code] ?? code
}

/** 选择文件：立即清空旧预检结果并绑定新文件，再用请求序号防止旧响应覆盖。 */
async function onSelectFile(file: File) {
  if (previewBusy.value || uploading.value) return
  const seq = previewGate.next()
  selectedFile.value = file
  preview.value = checkingPreviewView()
  const view = await checkImportMapping(file)
  if (!previewGate.isCurrent(seq)) return
  preview.value = view
}

function resetPreview() {
  previewGate.invalidate()
  selectedFile.value = null
  preview.value = idlePreviewView()
}

/** 仅 supported 且非 busy 时可正式上传（服务端仍会独立复验结构）。 */
async function onStartUpload() {
  if (!canUpload.value || !selectedFile.value) return
  uploading.value = true
  try {
    const { data } = await uploadImport({ body: { file: selectedFile.value } })
    if (data) {
      ElMessage.success('文件已上传，开始校验')
      onUploaded(data)
    }
  } catch (err) {
    ElMessage.error(errorMessage(err, '上传失败'))
  } finally {
    uploading.value = false
  }
}

// ---------- 最近导入（10.b 历史列表） ----------

const history = ref<ImportHistoryView>(loadingHistoryView())

/** 上传后新批次进入 VALIDATING，历史里直接反映为"校验中"。 */
const historyCountSummary = computed(() => {
  const counts = history.value.page?.statusCounts
  if (!counts) return ''
  return `已确认 ${counts.CONFIRMED} · 可确认 ${counts.READY} · 存在错误 ${counts.INVALID} · 失败 ${counts.FAILED} · 校验中 ${counts.VALIDATING}`
})

function historyTime(value: string | null | undefined): string {
  return value ? new Date(value).toLocaleString('zh-CN', { hour12: false }) : '—'
}

async function refreshHistory(offset = 0) {
  history.value = await loadImportHistory(offset)
}

function historyPrev() {
  void refreshHistory(Math.max(0, history.value.offset - HISTORY_PAGE_SIZE))
}

function historyNext() {
  void refreshHistory(history.value.offset + HISTORY_PAGE_SIZE)
}

function historyRowTagType(status: string): 'success' | 'danger' | 'warning' | 'info' {
  if (status === 'CONFIRMED') return 'success'
  if (status === 'FAILED') return 'danger'
  if (status === 'INVALID') return 'warning'
  return 'info'
}

onMounted(() => {
  void refreshHistory(0)
})

onBeforeUnmount(stopPolling)
</script>

<template>
  <div class="import-page">
    <header class="page-heading">
      <div>
        <p class="page-path">业主与房屋 / 台账导入</p>
        <h1>台账导入</h1>
        <p>批量导入楼栋、房屋与联系人台账，系统逐行校验后由你确认整批写入。</p>
      </div>
    </header>

    <div class="page-head">
      <h2 class="page-title">导入向导</h2>
      <span v-if="batch" class="page-sub">批次 {{ batch.id }}</span>
    </div>

    <div class="import-primary-grid">
      <section class="import-panel upload-panel" aria-labelledby="upload-title">
        <div class="panel-title"><h2 id="upload-title">上传文件</h2></div>
        <UploadStep
          v-if="phase === 'upload'"
          :busy="previewBusy"
          :uploading="uploading"
          :can-upload="canUpload"
          :file-name="selectedFileName"
          :preview-state="preview.state"
          :preview-message="preview.message"
          @select="onSelectFile"
          @upload="onStartUpload"
        />
        <div v-else-if="phase === 'polling'" class="phase-panel">
          <el-empty :description="`校验处理中（${STATUS_TEXT[batch?.status ?? ''] ?? batch?.status}）`">
            <template #default>
              <el-progress :percentage="60" :indeterminate="true" class="polling-progress" />
            </template>
          </el-empty>
        </div>
        <div v-else-if="phase === 'invalid' && batch" class="phase-panel">
          <ErrorReportStep
            :batch="batch"
            @revalidated="onRevalidated"
            @reuploaded="onReuploaded"
          />
        </div>
        <div v-else-if="phase === 'ready' && batch" class="phase-panel">
          <ConfirmStep :batch="batch" @confirmed="onConfirmed" />
        </div>
        <div v-else-if="phase === 'success' && batch" class="phase-panel">
          <el-result icon="success" title="导入完成">
            <template #sub-title>
              <p>
                批次 {{ batch.id }} 已确认写入台账（新增 {{ batch.summary?.created ?? 0 }}，更新
                {{ batch.summary?.updated ?? 0 }}）。
              </p>
            </template>
            <template #extra>
              <el-button type="primary" @click="restart">继续导入</el-button>
            </template>
          </el-result>
        </div>
        <div v-else-if="phase === 'failed' && batch" class="phase-panel">
          <el-result icon="error" title="导入失败">
            <template #sub-title>
              <p>整批写入未完成，未写入任何数据。请修正数据后重新上传（FAILED 为终态）。</p>
            </template>
            <template #extra>
              <el-button type="primary" @click="restart">重新上传</el-button>
            </template>
          </el-result>
        </div>
        <div v-if="batch" class="batch-id">当前批次：{{ batch.id }}</div>
      </section>

      <section class="import-panel template-panel" aria-labelledby="template-title">
        <div class="panel-title"><h2 id="template-title">导入模板</h2></div>
        <p class="template-intro">请使用标准模板填写数据，确保字段格式正确。</p>
        <div class="template-file">
          <span class="template-file-icon" aria-hidden="true">X</span>
          <div class="template-file-copy">
            <strong>台账导入模板.xlsx</strong>
            <span>包含楼栋、房屋与联系人字段说明</span>
          </div>
          <el-button class="download-btn" @click="downloadTemplate">下载模板</el-button>
        </div>
        <div class="template-note">
          <strong>填写提示</strong>
          <ul>
            <li>请使用下载的标准模板，并保留模板表头。</li>
            <li>上传后系统会逐行校验，错误可下载报告修正。</li>
            <li>确认前可查看新增、更新和冲突摘要。</li>
          </ul>
        </div>
      </section>
    </div>

    <section class="import-panel flow-panel" aria-labelledby="import-flow-title">
      <div class="panel-title"><h2 id="import-flow-title">导入流程</h2></div>
      <ol class="flow-steps">
        <li v-for="(step, index) in FLOW_STEPS" :key="step.title" class="flow-step" :class="{ 'is-active': index + 1 === activeStep(), 'is-complete': index + 1 < activeStep() }">
          <span class="step-number">{{ index + 1 }}</span>
          <strong>{{ step.title }}</strong>
          <span class="step-note">{{ step.note }}</span>
        </li>
      </ol>
    </section>

    <div class="import-bottom-grid">
      <section class="import-panel" aria-labelledby="mapping-preview-title">
        <div class="panel-title"><h2 id="mapping-preview-title">字段映射预览</h2></div>

        <div v-if="preview.state === 'idle'" class="mapping-empty">
          <p>选择文件后自动预检 V1 固定模板。</p>
          <span>只显示固定列的匹配状态，不显示表头或数据行。</span>
        </div>

        <div v-else-if="preview.state === 'checking'" class="mapping-state">
          <el-skeleton :rows="3" animated />
        </div>

        <div
          v-else-if="preview.state === 'invalid' || preview.state === 'failed' || preview.state === 'forbidden'"
          class="mapping-state"
        >
          <p class="mapping-message is-error">{{ preview.message }}</p>
        </div>

        <template v-else-if="preview.result">
          <p class="mapping-message" :class="preview.state === 'supported' ? 'is-ok' : 'is-error'">
            {{ preview.message }}
          </p>
          <ul class="mapping-columns">
            <li v-for="col in preview.result.columns" :key="col.index" class="mapping-column">
              <span class="mapping-index">{{ col.index }}</span>
              <span class="mapping-header">{{ col.expectedHeader }}</span>
              <el-tag size="small" :type="col.matched ? 'success' : 'danger'">
                {{ col.matched ? '匹配' : '不匹配' }}
              </el-tag>
            </li>
          </ul>
          <ul v-if="preview.result.issues.length" class="mapping-issues">
            <li v-for="code in preview.result.issues" :key="code">{{ issueText(code) }}</li>
          </ul>
        </template>
      </section>
      <section class="import-panel" aria-labelledby="import-history-title">
        <div class="panel-title">
          <h2 id="import-history-title">最近导入记录</h2>
          <span v-if="history.state === 'ready' && history.page" class="panel-caption">
            共 {{ history.page.total }} 批 · {{ historyCountSummary }}
          </span>
          <el-button
            v-if="history.state === 'ready'"
            size="small"
            text
            type="primary"
            class="history-refresh"
            @click="refreshHistory(history.offset)"
          >
            刷新
          </el-button>
        </div>

        <div v-if="history.state === 'loading'" class="history-state">
          <el-skeleton :rows="3" animated />
        </div>

        <div v-else-if="history.state === 'unavailable'" class="history-state">
          <p class="history-unavailable">导入历史暂不可用，未显示任何计数。</p>
          <el-button v-if="history.canRetry" size="small" type="primary" plain @click="refreshHistory(history.offset)">重试</el-button>
        </div>

        <div v-else-if="history.state === 'forbidden'" class="history-state">
          <p class="history-unavailable">当前账号无权查看导入历史（仅系统管理员可用）。</p>
        </div>

        <template v-else-if="history.state === 'ready' && history.page">
          <div v-if="history.page.items.length === 0" class="history-state">
            <p class="history-unavailable">暂无导入记录，上传第一批台账后这里会显示历史。</p>
          </div>
          <template v-else>
            <ul class="history-list">
              <li v-for="item in history.page.items" :key="item.id" class="history-row">
                <div class="history-row-main">
                  <el-tag size="small" :type="historyRowTagType(item.status)">
                    {{ STATUS_TEXT[item.status] ?? item.status }}
                  </el-tag>
                  <span class="history-meta">模板 {{ item.templateVersion }} · 共 {{ item.totalRows }} 行</span>
                </div>
                <div class="history-row-sub">
                  <span>{{ historyTime(item.createdAt) }}</span>
                  <span v-if="item.status === 'CONFIRMED'">
                    新增 {{ item.summary?.created ?? 0 }} · 更新 {{ item.summary?.updated ?? 0 }} · 冲突 {{ item.summary?.conflicts ?? 0 }}
                  </span>
                  <span v-else-if="item.errorCount > 0">{{ item.errorCount }} 个错误</span>
                </div>
              </li>
            </ul>
            <div class="history-pager">
              <el-button size="small" :disabled="!history.canPrev" @click="historyPrev">上一页</el-button>
              <span class="pager-caption">第 {{ history.offset + 1 }}–{{ Math.min(history.offset + history.page.items.length, history.page.total) }} 批</span>
              <el-button size="small" :disabled="!history.canNext" @click="historyNext">下一页</el-button>
            </div>
          </template>
        </template>
      </section>
    </div>
  </div>
</template>

<style scoped>
.import-primary-grid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: var(--spacing-3); min-width: 0; }
.import-panel { min-width: 0; padding: var(--admin-panel-padding); border: 1px solid var(--color-border); border-radius: var(--radius-md); background: var(--color-surface); box-shadow: var(--shadow-sm); }
.panel-title { display: flex; align-items: center; justify-content: space-between; gap: var(--spacing-3); margin-bottom: var(--spacing-3); }
.panel-title h2 { display: inline-flex; align-items: center; margin: 0; color: var(--color-text-primary); font-size: var(--admin-panel-heading-size); }
.panel-title h2::before { width: var(--spacing-1); height: 23px; margin-right: var(--spacing-2); border-radius: var(--radius-sm); background: var(--color-brand-600); content: ''; }
.template-intro { margin: 0 0 var(--spacing-3); color: var(--color-text-secondary); font-size: var(--font-size-secondary); }
.template-file { display: flex; align-items: center; gap: var(--spacing-3); padding: var(--spacing-3); border-radius: var(--radius-sm); background: var(--color-surface-soft); }
.template-file-icon { display: grid; width: 48px; height: 48px; flex: 0 0 auto; place-items: center; border-radius: var(--radius-sm); background: var(--color-success-soft); color: var(--color-success-text); font-weight: 800; }
.template-file-copy { display: grid; min-width: 0; flex: 1; gap: var(--spacing-1); }
.template-file-copy strong { color: var(--color-text-primary); font-size: var(--font-size-secondary); }
.template-file-copy span, .template-note li, .mapping-empty span { color: var(--color-text-secondary); font-size: var(--font-size-secondary); }
.template-note { margin-top: var(--spacing-3); padding: var(--spacing-3); border: 1px solid var(--color-brand-100); border-radius: var(--radius-sm); background: var(--color-brand-50); }
.template-note strong { color: var(--color-brand-700); font-size: var(--font-size-secondary); }
.template-note ul { display: grid; gap: var(--spacing-1); margin: var(--spacing-2) 0 0; padding-left: var(--spacing-5); }
.flow-steps { display: grid; grid-template-columns: repeat(5, minmax(0, 1fr)); gap: var(--spacing-2); margin: 0; padding: 0; list-style: none; }
.flow-step { position: relative; display: grid; justify-items: center; gap: var(--spacing-1); padding: var(--spacing-2); text-align: center; }
.flow-step:not(:last-child)::after { position: absolute; top: 21px; right: -8px; color: var(--color-text-secondary); content: '→'; }
.step-number { display: grid; width: 38px; height: 38px; place-items: center; border-radius: var(--radius-pill); background: var(--color-surface-soft); color: var(--color-text-secondary); font-weight: 700; }
.flow-step.is-active .step-number, .flow-step.is-complete .step-number { background: var(--color-brand-600); color: var(--color-surface); }
.flow-step strong { color: var(--color-text-primary); font-size: var(--font-size-secondary); }
.step-note { color: var(--color-text-secondary); font-size: var(--font-size-caption); }
.import-bottom-grid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: var(--spacing-3); }
.mapping-empty { display: grid; align-content: center; min-height: 112px; gap: var(--spacing-1); }
.mapping-empty p { margin: 0; color: var(--color-text-regular); font-size: var(--font-size-secondary); }
.mapping-state { display: grid; align-content: center; min-height: 112px; }
.mapping-message { margin: 0 0 var(--spacing-2); font-size: var(--font-size-secondary); }
.mapping-message.is-ok { color: var(--color-success-text); }
.mapping-message.is-error { color: var(--color-danger-text); }
.mapping-columns { display: grid; gap: var(--spacing-1); margin: 0; padding: 0; list-style: none; }
.mapping-column { display: grid; grid-template-columns: 24px minmax(0, 1fr) auto; align-items: center; gap: var(--spacing-2); padding: var(--spacing-1) var(--spacing-2); border-radius: var(--radius-sm); background: var(--color-surface-soft); }
.mapping-index { color: var(--color-text-secondary); font-size: var(--font-size-caption); font-variant-numeric: tabular-nums; }
.mapping-header { overflow: hidden; color: var(--color-text-regular); font-size: var(--font-size-secondary); text-overflow: ellipsis; white-space: nowrap; }
.mapping-issues { display: grid; gap: var(--spacing-1); margin: var(--spacing-2) 0 0; padding-left: var(--spacing-5); color: var(--color-danger-text); font-size: var(--font-size-caption); }
.current-batch-row { display: flex; align-items: center; justify-content: space-between; gap: var(--spacing-3); min-height: 48px; color: var(--color-text-regular); font-size: var(--font-size-secondary); }
.current-batch-row > span { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.history-state { display: grid; gap: var(--spacing-2); justify-items: start; min-height: 112px; align-content: center; }
.history-state .history-unavailable { margin: 0; color: var(--color-text-secondary); font-size: var(--font-size-secondary); }
.history-list { display: grid; gap: var(--spacing-2); margin: 0; padding: 0; list-style: none; }
.history-row { display: grid; gap: var(--spacing-1); padding: var(--spacing-2); border: 1px solid var(--color-border); border-radius: var(--radius-sm); background: var(--color-surface-soft); }
.history-row-main { display: flex; align-items: center; gap: var(--spacing-2); }
.history-meta { color: var(--color-text-regular); font-size: var(--font-size-secondary); }
.history-row-sub { display: flex; flex-wrap: wrap; gap: var(--spacing-1) var(--spacing-3); color: var(--color-text-secondary); font-size: var(--font-size-caption); }
.history-pager { display: flex; align-items: center; justify-content: flex-end; gap: var(--spacing-2); margin-top: var(--spacing-2); }
.pager-caption { color: var(--color-text-secondary); font-size: var(--font-size-caption); }
.history-refresh { flex: 0 0 auto; }
.panel-caption, .batch-id { color: var(--color-text-secondary); font-size: var(--font-size-secondary); }
.batch-id { margin-top: var(--spacing-3); }
.phase-panel { min-height: 230px; display: grid; align-content: center; }
.polling-progress { width: min(320px, 80%); margin-top: var(--spacing-4); }
.page-head { display: flex; align-items: baseline; gap: var(--spacing-2); }
.page-title { margin: 0; color: var(--color-text-primary); font-size: var(--font-size-h2); line-height: var(--line-height-h2); }
.page-sub { color: var(--color-text-secondary); font-size: var(--font-size-secondary); }
@media (max-width: 1100px) { .import-primary-grid { grid-template-columns: minmax(0, 1fr); } }
@media (max-width: 760px) { .import-bottom-grid { grid-template-columns: minmax(0, 1fr); } .flow-steps { grid-template-columns: 1fr; justify-items: stretch; } .flow-step { grid-template-columns: auto 1fr; justify-items: start; text-align: left; } .step-number { grid-row: span 2; } .flow-step:not(:last-child)::after { display: none; } }
.page-heading {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--spacing-4);
}

.page-heading h1 {
  margin: var(--spacing-1) 0;
  color: var(--color-text-primary);
  font-size: var(--font-size-h1);
  line-height: var(--line-height-h1);
}

.page-heading p {
  margin: var(--spacing-1) 0 0;
  color: var(--color-text-secondary);
}

.page-path {
  font-size: var(--font-size-secondary);
}

.import-page {
  display: flex;
  flex-direction: column;
  gap: var(--spacing-3);
}

.polling-progress {
  width: 320px;
  margin-top: var(--spacing-4);
}
</style>
