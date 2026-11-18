<script setup lang="ts">
import { computed, onUnmounted, ref, watch } from 'vue'
import { getTaskRuntimeStatus, type AgentRunState, type TaskRuntimeStatusResponse } from '@property-agent/api-client'
import { errorMessage } from '@/shared/api/errors'
import { useAuthStore } from '@/stores/auth'

const runId = defineModel<string | null>({ required: true })
const auth = useAuthStore()
const identity = computed(() => {
  const user = auth.user
  return user ? JSON.stringify([user.accountId, user.tenantId, user.communityId, ...[...user.roles].sort()]) : null
})
const data = ref<TaskRuntimeStatusResponse | null>(null)
const error = ref('')
const loading = ref(false)
const snapshot = computed(() => data.value?.availability === 'AVAILABLE' ? data.value.snapshot : null)
const statusText: Record<AgentRunState, string> = {
  QUEUED: '排队中',
  RUNNING: '运行中',
  WAITING_APPROVAL: '待审批',
  WAITING_HUMAN: '待人工',
  SUCCEEDED: '已成功',
  FAILED: '已失败',
  CANCELLED: '已取消',
}
const shanghaiTime = new Intl.DateTimeFormat('zh-CN', {
  timeZone: 'Asia/Shanghai', dateStyle: 'medium', timeStyle: 'medium',
})

let request: InstanceType<typeof window.AbortController> | undefined

function reset() {
  request?.abort()
  request = undefined
  data.value = null
  error.value = ''
  loading.value = false
}

async function load() {
  const id = runId.value
  if (!id || !identity.value || request) return
  const pending = new window.AbortController()
  request = pending
  loading.value = true
  error.value = ''
  try {
    const result = await getTaskRuntimeStatus({ path: { taskId: id }, signal: pending.signal, throwOnError: true })
    if (request !== pending) return
    data.value = result.data ?? null
    if (!result.data || (result.data.availability === 'AVAILABLE' && !result.data.snapshot)) {
      error.value = '运行详情暂不可用'
    }
  } catch (cause) {
    if (request !== pending) return
    data.value = null
    error.value = errorMessage(cause, '运行详情暂不可用')
  } finally {
    if (request === pending) {
      request = undefined
      loading.value = false
    }
  }
}

watch(runId, () => {
  reset()
  void load()
})
watch(identity, () => {
  runId.value = null
  reset()
})
onUnmounted(reset)
</script>

<template>
  <el-dialog
    :model-value="Boolean(runId)"
    title="Runtime 运行详情"
    width="min(460px, calc(100vw - 2rem))"
    @update:model-value="(open) => { if (!open) runId = null }"
  >
    <p v-if="loading" class="runtime-note" role="status">正在读取运行详情…</p>
    <div v-else-if="error || data?.availability === 'UNAVAILABLE'" role="alert">
      <p class="runtime-note">{{ error || 'Runtime 状态暂不可用' }}</p>
      <el-button link type="primary" @click="load">重试</el-button>
    </div>
    <p v-else-if="data?.availability === 'NOT_RECORDED'" class="runtime-note" role="status">
      Runtime 暂无这次运行的记录。
    </p>
    <dl v-else-if="snapshot" class="runtime-status">
      <div><dt>状态</dt><dd>{{ statusText[snapshot.status] }}</dd></div>
      <div><dt>创建时间</dt><dd><time :datetime="snapshot.createdAt">{{ shanghaiTime.format(new Date(snapshot.createdAt)) }}</time></dd></div>
      <div><dt>更新时间</dt><dd><time :datetime="snapshot.updatedAt">{{ shanghaiTime.format(new Date(snapshot.updatedAt)) }}</time></dd></div>
      <div><dt>采样时间</dt><dd><time :datetime="snapshot.observedAt">{{ shanghaiTime.format(new Date(snapshot.observedAt)) }}</time></dd></div>
    </dl>
    <template #footer>
      <span v-if="snapshot" class="runtime-note">上海时间</span>
      <el-button @click="runId = null">关闭</el-button>
    </template>
  </el-dialog>
</template>

<style scoped>
.runtime-note {
  margin: 0;
  color: var(--color-text-secondary);
}

.runtime-status { margin: 0; }
.runtime-status > div {
  display: grid;
  grid-template-columns: 5rem minmax(0, 1fr);
  gap: var(--spacing-3);
  padding: var(--spacing-2) 0;
  border-bottom: 1px solid var(--color-border);
}

.runtime-status dt { color: var(--color-text-secondary); }
.runtime-status dd { margin: 0; color: var(--color-text-primary); overflow-wrap: anywhere; }
.runtime-note + :deep(.el-button) { margin-left: var(--spacing-3); }
</style>
