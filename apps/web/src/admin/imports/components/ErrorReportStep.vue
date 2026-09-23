<script setup lang="ts">
import { ref } from 'vue'
import { ElMessage } from 'element-plus'
import {
  downloadImportErrorReport,
  listImportErrors,
  revalidateImport,
  type ImportBatchResponse,
  type ImportErrorItem,
} from '@property-agent/api-client'
import { errorMessage } from '@/shared/api/errors'

const props = defineProps<{
  batch: ImportBatchResponse
}>()

const emit = defineEmits<{
  revalidated: [batch: ImportBatchResponse]
  reuploaded: []
}>()

const loading = ref(false)
const revalidating = ref(false)
const items = ref<ImportErrorItem[]>([])
const total = ref(0)

async function loadErrors() {
  loading.value = true
  try {
    const { data } = await listImportErrors({
      path: { importBatchId: props.batch.id },
      query: { offset: 0, limit: 100 },
    })
    if (data) {
      items.value = data.items
      total.value = data.total
    }
  } catch {
    ElMessage.error('错误列表加载失败')
  } finally {
    loading.value = false
  }
}

async function downloadReport() {
  try {
    const { data } = await downloadImportErrorReport({
      path: { importBatchId: props.batch.id },
    })
    if (!data) return
    const url = URL.createObjectURL(data as Blob)
    const a = document.createElement('a')
    a.href = url
    a.download = `import_errors_${props.batch.id}.xlsx`
    a.click()
    URL.revokeObjectURL(url)
  } catch (err) {
    ElMessage.error(errorMessage(err, '报告下载失败'))
  }
}

async function revalidate() {
  revalidating.value = true
  try {
    const { data } = await revalidateImport({
      path: { importBatchId: props.batch.id },
    })
    if (data) {
      ElMessage.success('已提交重新校验')
      emit('revalidated', data)
    }
  } catch (err) {
    ElMessage.error(errorMessage(err, '重新校验提交失败'))
  } finally {
    revalidating.value = false
  }
}

defineExpose({ loadErrors })
</script>

<template>
  <div class="error-step">
    <el-alert type="error" :closable="false" show-icon>
      <template #title>
        校验未通过：{{ total }} 处错误（{{ props.batch.errorCount ?? 0 }} 行受影响）。请修正后重新校验；
        确认需在全部错误清零后进行。
      </template>
    </el-alert>

    <div class="toolbar">
      <el-button :loading="loading" @click="loadErrors">刷新错误</el-button>
      <el-button @click="downloadReport">下载错误报告</el-button>
      <el-button @click="emit('reuploaded')">重新上传</el-button>
      <el-button type="primary" :loading="revalidating" @click="revalidate">重新校验</el-button>
    </div>

    <el-table v-loading="loading" :data="items" border stripe max-height="420">
      <el-table-column prop="rowNumber" label="行号" width="80" />
      <el-table-column prop="field" label="字段" width="140" />
      <el-table-column prop="code" label="错误码" width="200" />
      <el-table-column prop="message" label="消息" min-width="260" />
      <el-table-column prop="suggestion" label="修复建议" min-width="200" />
    </el-table>
  </div>
</template>

<style scoped>
.error-step {
  display: flex;
  flex-direction: column;
  gap: var(--spacing-4);
}

.toolbar {
  display: flex;
  flex-wrap: wrap;
  gap: var(--spacing-2);
}

.toolbar :deep(.el-button + .el-button) {
  margin-left: 0;
}

@media (max-width: 767px) {
  .toolbar :deep(.el-button) {
    flex: 1 1 auto;
  }
}
</style>
