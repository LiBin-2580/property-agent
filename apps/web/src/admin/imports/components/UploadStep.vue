<script setup lang="ts">
import { ref } from 'vue'
import { ElMessage, type UploadFile } from 'element-plus'
import { downloadImportTemplate, uploadImport, type ImportBatchResponse } from '@property-agent/api-client'
import { errorMessage } from '@/shared/api/errors'

const MAX_BYTES = 10 * 1024 * 1024

const emit = defineEmits<{
  uploaded: [batch: ImportBatchResponse]
}>()

const uploading = ref(false)

function downloadTemplate() {
  downloadImportTemplate()
    .then(({ data }) => {
      if (!data) return
      const url = URL.createObjectURL(data as Blob)
      const a = document.createElement('a')
      a.href = url
      a.download = 'import_template_v1.xlsx'
      a.click()
      URL.revokeObjectURL(url)
    })
    .catch((err) => {
      ElMessage.error(errorMessage(err, '模板下载失败'))
    })
}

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
    <el-empty description="下载标准模板，填写楼栋 / 房屋 / 联系人数据后上传">
      <template #default>
        <el-button class="download-btn" @click="downloadTemplate">下载模板</el-button>
      </template>
    </el-empty>
    <div class="upload-row">
      <el-upload
        accept=".xlsx"
        :show-file-list="false"
        :auto-upload="false"
        :disabled="uploading"
        :on-change="handleUploadChange"
      >
        <el-button type="primary" :loading="uploading">选择文件并上传</el-button>
        <template #tip>
          <div class="upload-tip">单文件 ≤ 10 MiB；导入将按行校验，可先行下载错误报告修正后重新校验</div>
        </template>
      </el-upload>
    </div>
  </div>
</template>

<style scoped>
.upload-step {
  padding: var(--spacing-6) 0;
}

.download-btn {
  margin-bottom: var(--spacing-4);
}

.upload-row {
  display: flex;
  justify-content: center;
}

.upload-tip {
  max-width: 100%;
  margin-top: var(--spacing-1);
  color: var(--color-text-secondary);
  font-size: var(--font-size-secondary);
  line-height: var(--line-height-body);
}

@media (max-width: 767px) {
  .upload-step {
    padding: var(--spacing-4) 0;
  }

  .upload-row,
  .upload-row :deep(.el-upload),
  .upload-row :deep(.el-button) {
    width: 100%;
  }

  .upload-tip {
    text-align: left;
  }
}
</style>
