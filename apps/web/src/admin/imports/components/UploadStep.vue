<script setup lang="ts">
import type { UploadFile } from 'element-plus'
import type { ImportMappingPreviewState } from '../importMappingPreview'

/**
 * 上传步骤（PAGE-ADM-004/FLOW-002）。
 *
 * <p>只负责文件选择与展示预检/上传状态：选择后由父页发起服务端映射预检，
 * 仅当预检通过（canUpload）才出现"开始导入"按钮；上传动作由父页执行。</p>
 */

defineProps<{
  /** 预检进行中或上传进行中：禁用重复选择。 */
  busy: boolean
  uploading: boolean
  canUpload: boolean
  fileName: string | null
  previewState: ImportMappingPreviewState
  previewMessage: string
}>()

const emit = defineEmits<{
  select: [file: File]
  upload: []
}>()

function handleUploadChange(file: UploadFile) {
  if (file.raw) {
    emit('select', file.raw)
  }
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
      :disabled="busy || uploading"
      :on-change="handleUploadChange"
    >
      <div class="dropzone-content">
        <span class="upload-icon" aria-hidden="true">
          <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round"><path d="M12 16V4m0 0L7 9m5-5 5 5" /><path d="M5 14v5h14v-5" /></svg>
        </span>
        <h3>点击上传或拖拽文件到此处</h3>
        <p class="upload-tip">支持 Excel 文件（.xlsx），单个文件不超过 10 MiB</p>
        <el-button type="primary" :loading="busy" :disabled="uploading">选择文件</el-button>
      </div>
    </el-upload>

    <div v-if="fileName" class="selected-file" :class="`is-${previewState}`">
      <span class="selected-file-name">{{ fileName }}</span>
      <span v-if="previewState === 'checking'" class="selected-file-message">正在预检模板字段映射…</span>
      <span v-else-if="previewMessage" class="selected-file-message">{{ previewMessage }}</span>
    </div>

    <el-button
      v-if="canUpload"
      type="primary"
      class="upload-submit"
      :loading="uploading"
      @click="emit('upload')"
    >
      开始导入
    </el-button>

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

.selected-file { display: grid; gap: var(--spacing-1); padding: var(--spacing-2) var(--spacing-3); border: 1px solid var(--color-border); border-radius: var(--radius-sm); background: var(--color-surface-soft); }
.selected-file-name { overflow: hidden; color: var(--color-text-primary); font-size: var(--font-size-secondary); text-overflow: ellipsis; white-space: nowrap; }
.selected-file-message { color: var(--color-text-secondary); font-size: var(--font-size-caption); }
.selected-file.is-supported { border-color: var(--color-success-text); }
.selected-file.is-invalid,
.selected-file.is-unsupported,
.selected-file.is-forbidden,
.selected-file.is-failed { border-color: var(--color-danger-text); }
.upload-submit { justify-self: start; }
</style>
