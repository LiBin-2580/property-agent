<script setup lang="ts">
import { onBeforeUnmount, ref } from 'vue'
import { downloadImportTemplate, getImportBatch, type ImportBatchResponse } from '@property-agent/api-client'
import { ElMessage } from 'element-plus'
import { errorMessage } from '@/shared/api/errors'
import UploadStep from './components/UploadStep.vue'
import ErrorReportStep from './components/ErrorReportStep.vue'
import ConfirmStep from './components/ConfirmStep.vue'

/**
 * 台账导入向导（PAGE-ADM-004，FLOW-002）。
 *
 * 下载模板 → 上传（202）→ 2 秒轮询校验进度 → INVALID：错误报告（重新上传/重新校验并存）
 * → READY：摘要 + 二次确认（幂等键）→ CONFIRMED 成功页 / FAILED 失败页（终态，重新上传）。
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
}

function onRevalidated(newBatch: ImportBatchResponse) {
  batch.value = newBatch
  phase.value = 'polling'
  stopPolling()
  pollTimer.value = window.setInterval(() => void refreshBatch(), 2000)
}

function onReuploaded() {
  stopPolling()
  batch.value = null
  phase.value = 'upload'
}

function onConfirmed(newBatch: ImportBatchResponse) {
  batch.value = newBatch
  phase.value = 'success'
}

function restart() {
  stopPolling()
  batch.value = null
  phase.value = 'upload'
}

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
        <UploadStep v-if="phase === 'upload'" @uploaded="onUploaded" @download-template="downloadTemplate" />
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
        <div class="mapping-empty">
          <p>当前接口未提供上传前的字段映射预览。</p>
          <span>请以下载的标准模板和上传后的校验结果为准。</span>
        </div>
      </section>
      <section class="import-panel" aria-labelledby="import-history-title">
        <div class="panel-title">
          <h2 id="import-history-title">最近导入记录</h2>
          <span v-if="batch" class="panel-caption">当前批次</span>
        </div>
        <div v-if="batch" class="current-batch-row">
          <span>{{ batch.id }}</span>
          <el-tag size="small" :type="batch.status === 'CONFIRMED' ? 'success' : batch.status === 'FAILED' ? 'danger' : 'info'">
            {{ STATUS_TEXT[batch.status] ?? batch.status }}
          </el-tag>
        </div>
        <div v-else class="mapping-empty">
          <p>当前接口未提供导入历史列表。</p>
          <span>本次导入状态会在上传后显示。</span>
        </div>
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
.current-batch-row { display: flex; align-items: center; justify-content: space-between; gap: var(--spacing-3); min-height: 48px; color: var(--color-text-regular); font-size: var(--font-size-secondary); }
.current-batch-row > span { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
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
