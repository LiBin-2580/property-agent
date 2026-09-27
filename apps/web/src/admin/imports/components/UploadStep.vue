<script setup lang="ts">
import { ref } from 'vue'
import { ElMessage, type UploadFile } from 'element-plus'
import { uploadImport, type ImportBatchResponse } from '@property-agent/api-client'
import { errorMessage } from '@/shared/api/errors'

const MAX_BYTES = 10 * 1024 * 1024

const emit = defineEmits<{
  uploaded: [batch: ImportBatchResponse]
  downloadTemplate: []
}>()

const uploading = ref(false)

async function handleFile(file: File) {
  if (!file.name.toLowerCase().endsWith('.xlsx')) {
    ElMessage.error('仅支持 .xlsx 文件')
    return
  }
  if (file.size > MAX_BYTES) {
    ElMessage.error('文件超过 10 MiB 上限')
    return
  }
  // loading 防抖：防止双击重复上传生成两个批次（P003-M2-3 步骤 7）
  if (uploading.value) return
  uploading.value = true
  try {
    const { data } = await uploadImport({ body: { file } })
    if (data) {
      ElMessage.success('文件已上传，开始校验')
      emit('uploaded', data)
    }
  } catch (err) {
    ElMessage.error(errorMessage(err, '上传失败'))
  } finally {
    uploading.value = false
  }
}

function handleUploadChange(file: UploadFile) {
  if (file.raw) void handleFile(file.raw)
}
</script>

<template>
  <div class="upload-step">
    <el-upload
      class="upload-dropzone"
      drag
      accept=".xlsx"
      :show-file-list="false"
      :auto-upload="false"
      :disabled="uploading"
      :on-change="handleUploadChange"
    >
      <div class="dropzone-content">
        <span class="upload-icon" aria-hidden="true">
          <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round"><path d="M12 16V4m0 0L7 9m5-5 5 5" /><path d="M5 14v5h14v-5" /></svg>
        </span>
        <h3>点击上传或拖拽文件到此处</h3>
        <p class="upload-tip">支持 Excel 文件（.xlsx），单个文件不超过 10 MiB</p>
        <el-button type="primary" :loading="uploading">选择文件并上传</el-button>
      </div>
    </el-upload>
    <p class="upload-note">上传后系统按行校验；存在错误时可下载报告、修正后重新校验。</p>
  </div>
</template>

<style scoped>
.upload-step {
  display: grid;
  gap: var(--spacing-2);
}

.upload-dropzone { display: block; width: 100%; }

.upload-dropzone :deep(.el-upload-dragger) {
  width: 100%;
  display: grid;
  min-height: 218px;
  align-content: center;
  justify-items: center;
  padding: var(--spacing-5);
  border: 1px dashed var(--color-brand-200);
  border-radius: var(--radius-md);
  background: color-mix(in srgb, var(--color-brand-50) 38%, var(--color-surface));
}

.upload-dropzone :deep(.el-upload-dragger:hover) {
  border-color: var(--color-brand-500);
}

.dropzone-content { display: grid; justify-items: center; gap: var(--spacing-2); }
.upload-icon {
  display: grid;
  width: 58px;
  height: 58px;
  place-items: center;
  border-radius: var(--radius-md);
  background: var(--color-brand-50);
  color: var(--color-brand-600);
}
.upload-icon svg { width: 30px; height: 30px; }
.dropzone-content h3 { margin: 0; color: var(--color-text-primary); font-size: var(--font-size-h3); }
.upload-tip, .upload-note { margin: 0; color: var(--color-text-secondary); font-size: var(--font-size-secondary); }
.upload-note { line-height: var(--line-height-secondary); }

@media (max-width: 760px) {
  .upload-dropzone :deep(.el-upload-dragger) { min-height: 190px; padding: var(--spacing-3); }
  .dropzone-content h3 { font-size: var(--font-size-body); }
}
</style>
