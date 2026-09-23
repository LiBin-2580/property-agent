<script setup lang="ts">
import { ref } from 'vue'
import { ElMessage } from 'element-plus'
import { confirmImport, type ImportBatchResponse } from '@property-agent/api-client'
import { errorMessage } from '@/shared/api/errors'

const props = defineProps<{
  batch: ImportBatchResponse
}>()

const emit = defineEmits<{
  confirmed: [batch: ImportBatchResponse]
}>()

const dialogVisible = ref(false)
const confirming = ref(false)

function openConfirm() {
  dialogVisible.value = true
}

async function doConfirm() {
  confirming.value = true
  try {
    // 幂等键：confirm:{batchId} 批次稳定键（双击/网络重试同键同载荷重放首次结果，
    // 跨批次天然隔离，假设 5）
    const idempotencyKey = `confirm:${props.batch.id}`
    const { data } = await confirmImport({
      path: { importBatchId: props.batch.id },
      headers: { 'Idempotency-Key': idempotencyKey },
    })
    if (data) {
      dialogVisible.value = false
      emit('confirmed', data)
    }
  } catch (err) {
    ElMessage.error(errorMessage(err, '确认失败'))
  } finally {
    confirming.value = false
  }
}
</script>

<template>
  <div class="confirm-step">
    <el-alert type="success" :closable="false" show-icon title="校验全部通过，可确认写入台账" />

    <el-descriptions :column="2" border class="summary">
      <el-descriptions-item label="批次号">{{ props.batch.id }}</el-descriptions-item>
      <el-descriptions-item label="文件名">{{ props.batch.fileName }}</el-descriptions-item>
      <el-descriptions-item label="总行数">{{ props.batch.totalRows }}</el-descriptions-item>
      <el-descriptions-item label="有效行数">{{ props.batch.validRows ?? 0 }}</el-descriptions-item>
      <el-descriptions-item label="新增房屋">{{ props.batch.summary?.created ?? 0 }}</el-descriptions-item>
      <el-descriptions-item label="更新房屋">{{ props.batch.summary?.updated ?? 0 }}</el-descriptions-item>
      <el-descriptions-item label="冲突数">{{ props.batch.summary?.conflicts ?? 0 }}</el-descriptions-item>
    </el-descriptions>

    <el-alert
      type="warning" :closable="false" class="hint"
      title="确认后整批写入：楼栋 / 房屋 / 联系人 / 业主账号（初始密码不可登录，重置后可用）与缴费责任人绑定；写入失败将整批回滚且无部分数据"
    />

    <div class="actions">
      <el-button type="primary" @click="openConfirm">确认写入台账</el-button>
    </div>

    <el-dialog
      v-model="dialogVisible"
      title="确认写入台账"
      width="min(480px, calc(100vw - var(--spacing-8)))"
    >
      <p>
        将写入 {{ props.batch.totalRows }} 行数据（新增 {{ props.batch.summary?.created ?? 0 }}，更新
        {{ props.batch.summary?.updated ?? 0 }}）。此操作不可撤销，确认继续？
      </p>
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="confirming" @click="doConfirm">确认写入</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.confirm-step {
  display: flex;
  flex-direction: column;
  gap: var(--spacing-4);
}

.summary {
  margin-top: var(--spacing-1);
}

.summary :deep(.el-descriptions__content) {
  overflow-wrap: anywhere;
}

.actions {
  display: flex;
  flex-wrap: wrap;
  justify-content: flex-end;
}

@media (max-width: 767px) {
  .actions .el-button {
    width: 100%;
  }
}
</style>
