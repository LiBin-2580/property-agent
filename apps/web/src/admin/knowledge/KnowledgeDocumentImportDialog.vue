<script setup lang="ts">
import { computed, watch } from 'vue'
import { useKnowledgeDocumentImport, formatKnowledgeImportFileSize } from './knowledgeDocumentImport'

const props = defineProps<{ modelValue: boolean }>()
const emit = defineEmits<{
  'update:modelValue': [value: boolean]
  imported: [articleId: string]
  editDraft: [articleId: string]
}>()

const flow = useKnowledgeDocumentImport()
const locked = flow.locked
const selectedFile = flow.file
const result = flow.result
const fileSize = computed(() => selectedFile.value ? formatKnowledgeImportFileSize(selectedFile.value.size) : '')

watch(() => props.modelValue, (visible) => {
  // 未确认的请求必须跨弹窗关闭/重开保留原文件和 Idempotency-Key。
  if (visible && flow.state.value !== 'recovering') flow.reset()
})

function onVisibleChange(visible: boolean) {
  if (!visible && flow.state.value === 'uploading') return
  if (!visible && flow.state.value !== 'recovering') flow.reset()
  emit('update:modelValue', visible)
}

function cancel() {
  if (flow.state.value === 'uploading') return
  if (flow.state.value !== 'recovering') flow.reset()
  emit('update:modelValue', false)
}

function onFileSelected(event: unknown) {
  const target = (event as { target?: { files?: ArrayLike<File> | null; value?: string } }).target
  const nextFile = target?.files?.[0]
  if (nextFile) flow.selectFile(nextFile)
  if (target) target.value = ''
}

async function submit() {
  await flow.submit()
  if (flow.state.value === 'success' && flow.result.value) {
    emit('imported', flow.result.value.articleId)
  }
}

function editDraft() {
  const articleId = result.value?.articleId
  if (articleId) emit('editDraft', articleId)
}
</script>

<template>
  <el-dialog
    :model-value="modelValue"
    title="导入知识文档"
    width="min(620px, calc(100vw - 32px))"
    :close-on-click-modal="false"
    :close-on-press-escape="flow.state.value !== 'uploading'"
    :show-close="flow.state.value !== 'uploading'"
    @update:model-value="onVisibleChange"
  >
    <template v-if="flow.state.value !== 'success'">
      <el-form label-position="top" class="import-form" @submit.prevent="submit">
        <el-form-item label="文档文件" required>
          <input
            class="file-input"
            type="file"
            accept=".pdf,.docx,application/pdf,application/vnd.openxmlformats-officedocument.wordprocessingml.document"
            :disabled="locked"
            aria-label="选择 PDF 或 DOCX 文档"
            @change="onFileSelected"
          >
          <div v-if="selectedFile" class="file-preview" aria-live="polite">
            <strong>{{ selectedFile.name }}</strong>
            <span>{{ fileSize }}</span>
          </div>
          <p class="form-help">仅支持单个 PDF/DOCX 文件，最大 10 MiB。前端仅检查扩展名和大小，服务端会继续检查真实格式与结构。</p>
        </el-form-item>

        <el-form-item label="知识标题" required>
          <el-input
            :model-value="flow.title.value"
            maxlength="200"
            show-word-limit
            :disabled="locked"
            placeholder="手工输入知识标题，不会使用文件名"
            @update:model-value="flow.setTitle"
          />
        </el-form-item>

        <el-form-item label="分类">
          <el-input
            :model-value="flow.category.value"
            maxlength="64"
            :disabled="locked"
            placeholder="输入已有分类；可留空"
            @update:model-value="flow.setCategory"
          />
          <p class="form-help">分类必须是系统中已有的值。当前页分类建议不是完整目录，最终由服务端校验；不确定时可留空。</p>
        </el-form-item>

        <el-alert
          title="仅限受信任的演示文件"
          type="warning"
          :closable="false"
          show-icon
        >
          <template #default>
            本功能未执行恶意软件扫描。请勿上传来源不可信或含敏感信息的文件。
          </template>
        </el-alert>

        <p v-if="flow.state.value === 'uploading'" class="import-state" role="status" aria-live="polite">
          正在校验并提取文档内容…
        </p>
        <el-alert
          v-else-if="flow.state.value === 'recovering'"
          :title="flow.message.value"
          type="warning"
          :closable="false"
          show-icon
          role="status"
        />
        <p v-if="flow.state.value === 'recovering'" class="form-help">
          可以关闭此窗口，当前文件和请求标识会保留在本页。重新打开后请使用原请求标识重试；刷新或离开本页会丢失本地恢复信息。
        </p>
        <el-alert
          v-else-if="flow.state.value === 'error'"
          :title="flow.message.value"
          type="error"
          :closable="false"
          show-icon
          role="alert"
        />
      </el-form>
    </template>

    <section v-else class="import-success" role="status" aria-live="polite">
      <el-result icon="success" title="已生成知识草稿" :sub-title="result?.title">
        <template #extra>
          <el-tag type="warning">草稿 · 待人工审核</el-tag>
          <p class="form-help">草稿未发布，需由有权限的人员审核后手动发布。</p>
        </template>
      </el-result>
    </section>

    <template #footer>
      <div class="import-footer">
        <el-button :disabled="flow.state.value === 'uploading'" @click="cancel">{{ flow.state.value === 'recovering' ? '关闭并保留恢复状态' : flow.state.value === 'success' ? '关闭' : '取消' }}</el-button>
        <el-button
          v-if="flow.state.value === 'recovering'"
          type="primary"
          @click="flow.retrySameKey"
        >
          使用原请求标识重试
        </el-button>
        <el-button
          v-else-if="flow.state.value === 'error' && flow.canRetryNew.value"
          type="primary"
          @click="flow.retryWithNewKey"
        >
          使用新请求标识重新尝试
        </el-button>
        <el-button
          v-else-if="flow.state.value === 'success'"
          type="primary"
          @click="editDraft"
        >
          查看 / 编辑草稿
        </el-button>
        <el-button
          v-else
          type="primary"
          :disabled="!flow.canSubmit.value"
          :loading="locked"
          @click="submit"
        >
          导入并生成草稿
        </el-button>
      </div>
    </template>
  </el-dialog>
</template>

<style scoped>
.import-form { display: grid; gap: var(--spacing-2); }
.file-input { box-sizing: border-box; width: 100%; min-height: 40px; padding: var(--spacing-2); border: 1px dashed var(--color-border); border-radius: var(--radius-md); background: var(--color-surface); color: var(--color-text-primary); }
.file-preview { display: flex; justify-content: space-between; gap: var(--spacing-3); min-width: 0; margin-top: var(--spacing-2); color: var(--color-text-primary); }
.file-preview strong { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.file-preview span, .form-help { color: var(--color-text-secondary); font-size: var(--font-size-secondary); line-height: var(--line-height-secondary); }
.form-help { margin: var(--spacing-2) 0 0; }
.import-state { color: var(--color-text-secondary); }
.import-success .form-help { margin-top: var(--spacing-3); }
.import-footer { display: flex; justify-content: flex-end; gap: var(--spacing-2); flex-wrap: wrap; }
@media (max-width: 520px) {
  .import-footer :deep(.el-button) { flex: 1 1 auto; }
  .file-preview { align-items: flex-start; flex-direction: column; gap: var(--spacing-1); }
}
</style>
