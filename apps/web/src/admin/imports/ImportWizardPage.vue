<script setup lang="ts">
import { onBeforeUnmount, ref } from 'vue'
import { getImportBatch, type ImportBatchResponse } from '@property-agent/api-client'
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
        <p>下载模板、上传 Excel，按行校验并二次确认后整批写入，失败不会留下部分数据。</p>
      </div>
    </header>

    <div class="page-head">
      <h2 class="page-title">导入向导</h2>
      <span v-if="batch" class="page-sub">批次 {{ batch.id }}</span>
    </div>

    <div class="import-content">
      <div class="import-main">
        <el-card v-if="phase === 'upload'">
          <UploadStep @uploaded="onUploaded" />
        </el-card>

        <el-card v-else-if="phase === 'polling'">
          <el-empty :description="`校验处理中（${STATUS_TEXT[batch?.status ?? ''] ?? batch?.status}）`">
            <template #default>
              <el-progress :percentage="60" :indeterminate="true" class="polling-progress" />
            </template>
          </el-empty>
        </el-card>

        <el-card v-else-if="phase === 'invalid' && batch">
          <ErrorReportStep
            :batch="batch"
            @revalidated="onRevalidated"
            @reuploaded="onReuploaded"
          />
        </el-card>

        <el-card v-else-if="phase === 'ready' && batch">
          <ConfirmStep :batch="batch" @confirmed="onConfirmed" />
        </el-card>

        <el-card v-else-if="phase === 'success' && batch">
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
        </el-card>

        <el-card v-else-if="phase === 'failed' && batch">
          <el-result icon="error" title="导入失败">
            <template #sub-title>
              <p>整批写入未完成，未写入任何数据。请修正数据后重新上传（FAILED 为终态）。</p>
            </template>
            <template #extra>
              <el-button type="primary" @click="restart">重新上传</el-button>
            </template>
          </el-result>
        </el-card>
      </div>
      <aside class="import-aside">
        <section class="import-panel" aria-labelledby="import-flow-title">
          <h2 id="import-flow-title">导入流程</h2>
          <ol class="flow-list">
            <li>下载模板，填写楼栋、房屋与联系人信息</li>
            <li>上传 Excel，等待逐行校验</li>
            <li>修正错误后重新校验，确认摘要再整批写入</li>
          </ol>
        </section>
        <section class="import-panel" aria-labelledby="mapping-preview-title">
          <h2 id="mapping-preview-title">字段映射预览</h2>
          <p class="panel-empty">当前接口未提供上传前的字段映射预览；请以下载模板和校验结果为准。</p>
        </section>
        <section class="import-panel" aria-labelledby="import-history-title">
          <h2 id="import-history-title">最近导入记录</h2>
          <p v-if="batch" class="panel-empty">当前批次：{{ batch.id }} · {{ STATUS_TEXT[batch.status] ?? batch.status }}</p>
          <p v-else class="panel-empty">当前接口未提供导入历史列表。</p>
        </section>
      </aside>
    </div>
  </div>
</template>

<style scoped>
.import-content { display: grid; grid-template-columns: minmax(0, 1fr) minmax(280px, 300px); align-items: start; gap: var(--spacing-4); min-width: 0; }
.import-main, .import-aside { display: grid; gap: var(--spacing-4); min-width: 0; }
.import-panel { min-width: 0; padding: var(--spacing-5); border: 1px solid var(--color-border); border-radius: var(--radius-lg); background: var(--color-surface); }
.import-panel h2 { margin: 0 0 var(--spacing-4); color: var(--color-text-primary); font-size: var(--font-size-h3); }
.flow-list { display: grid; gap: var(--spacing-4); margin: 0; padding-left: var(--spacing-5); color: var(--color-text-regular); }
.panel-empty { color: var(--color-text-secondary); font-size: var(--font-size-secondary); }
@media (max-width: 1100px) { .import-content { grid-template-columns: minmax(0, 1fr); } .import-aside { grid-template-columns: repeat(3, minmax(0, 1fr)); } }
@media (max-width: 700px) { .import-aside { grid-template-columns: minmax(0, 1fr); } }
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
  gap: var(--spacing-4);
}

.page-head {
  display: flex;
  align-items: baseline;
  gap: var(--spacing-2);
}

.page-title {
  margin: 0;
  color: var(--color-text-primary);
  font-size: var(--font-size-h2);
  line-height: var(--line-height-h2);
}

.page-sub {
  color: var(--color-text-secondary);
  font-size: var(--font-size-secondary);
}

.polling-progress {
  width: 320px;
  margin-top: var(--spacing-4);
}
</style>
