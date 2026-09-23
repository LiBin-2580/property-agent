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
    <header class="page-head">
      <div>
        <span class="page-kicker">基础台账</span>
        <h1 class="page-title">台账导入</h1>
        <p class="page-description">使用标准模板批量校验楼栋、房屋、联系人和绑定数据。</p>
      </div>
      <span v-if="batch" class="page-sub">批次 {{ batch.id }}</span>
    </header>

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
</template>

<style scoped>
.import-page {
  display: flex;
  flex-direction: column;
  gap: var(--spacing-6);
}

.page-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--spacing-4);
}

.page-title {
  margin: var(--spacing-1) 0 0;
  color: var(--color-text-primary);
  font-size: var(--font-size-h1);
  line-height: var(--line-height-heading);
}

.page-kicker {
  color: var(--color-brand-600);
  font-size: var(--font-size-secondary);
  font-weight: 800;
}

.page-description {
  margin: var(--spacing-2) 0 0;
  color: var(--color-text-secondary);
}

.page-sub {
  max-width: 100%;
  padding: var(--spacing-2) var(--spacing-3);
  border: 1px solid var(--color-brand-100);
  border-radius: var(--radius-pill);
  color: var(--color-text-secondary);
  background: var(--color-brand-50);
  font-size: var(--font-size-secondary);
  overflow-wrap: anywhere;
}

.polling-progress {
  width: 100%;
  max-width: 320px;
  margin-top: var(--spacing-4);
}

@media (max-width: 767px) {
  .import-page {
    gap: var(--spacing-4);
  }

  .page-head {
    flex-direction: column;
  }

  .page-title {
    font-size: var(--font-size-h2);
  }
}
</style>
