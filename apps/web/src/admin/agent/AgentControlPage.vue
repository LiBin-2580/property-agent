<script setup lang="ts">
/**
 * PAGE-AGT-002：Agent 控制与失败任务。
 *
 * Tab 1：控制项（Agent/Owner/Conversation/Collection 暂停/恢复）
 * Tab 2：失败任务（列表、接管、重试）
 *
 * M8-6a 实现。
 */
import { ref, onMounted } from 'vue'
import { ElMessage } from 'element-plus'
import {
  listAgentControls,
  pauseAgentControl,
  resumeAgentControl,
  listFailedTasks,
  takeoverFailedTask,
  retryFailedTask,
  type AgentControlResponse,
  type AgentControlScope,
  type FailedTaskResponse,
} from '@property-agent/api-client'
import { errorMessage } from '@/shared/api/errors'

const activeTab = ref('controls')

// ==================== Controls Tab ====================
const controlsLoading = ref(false)
const controls = ref<AgentControlResponse[]>([])
const controlsTotal = ref(0)
const controlPage = ref(1)
const scopeTypeFilter = ref<AgentControlScope | ''>('')
const scopeTypes: AgentControlScope[] = ['AGENT', 'OWNER', 'CONVERSATION', 'COLLECTION']

// Pause form
const pauseDialogVisible = ref(false)
const pauseForm = ref<{ scopeType: AgentControlScope; scopeId: string; reason: string }>({ scopeType: 'AGENT', scopeId: '', reason: '' })
const pauseLoading = ref(false)

// Resume form
const resumeDialogVisible = ref(false)
const resumeForm = ref<{ scopeType: AgentControlScope; scopeId: string; reason: string }>({ scopeType: 'AGENT', scopeId: '', reason: '' })
const resumeLoading = ref(false)
const resumeVersion = ref('')

async function loadControls() {
  controlsLoading.value = true
  try {
    const { data } = await listAgentControls({
      query: {
        scopeType: scopeTypeFilter.value || undefined,
        offset: (controlPage.value - 1) * 20,
        limit: 20,
      },
    })
    if (data) {
      controls.value = data.items ?? []
      controlsTotal.value = data.total ?? 0
    }
  } catch (error) {
    ElMessage.error(errorMessage(error, '加载控制项失败'))
  } finally {
    controlsLoading.value = false
  }
}

function openPause(scopeType: AgentControlScope) {
  pauseForm.value = { scopeType, scopeId: '', reason: '' }
  pauseDialogVisible.value = true
}

async function doPause() {
  pauseLoading.value = true
  try {
    await pauseAgentControl({
      body: pauseForm.value,
      headers: { 'Idempotency-Key': `pause-${pauseForm.value.scopeType}-${pauseForm.value.scopeId}-${Date.now()}` },
    })
    ElMessage.success('暂停成功')
    pauseDialogVisible.value = false
    loadControls()
  } catch (error) {
    ElMessage.error(errorMessage(error, '暂停失败'))
  } finally {
    pauseLoading.value = false
  }
}

function openResume(control: AgentControlResponse) {
  resumeForm.value = { scopeType: control.scopeType as AgentControlScope, scopeId: control.scopeId, reason: '' }
  resumeVersion.value = String(control.version)
  resumeDialogVisible.value = true
}

async function doResume() {
  resumeLoading.value = true
  try {
    await resumeAgentControl({
      body: resumeForm.value,
      headers: {
        'Idempotency-Key': `resume-${resumeForm.value.scopeType}-${resumeForm.value.scopeId}-${Date.now()}`,
        'If-Match': resumeVersion.value,
      },
    })
    ElMessage.success('恢复成功')
    resumeDialogVisible.value = false
    loadControls()
  } catch (error) {
    ElMessage.error(errorMessage(error, '恢复失败'))
  } finally {
    resumeLoading.value = false
  }
}

// ==================== Failed Tasks Tab ====================
const failedLoading = ref(false)
const failedTasks = ref<FailedTaskResponse[]>([])
const failedTotal = ref(0)
const failedPage = ref(1)
const retryableFilter = ref<boolean | undefined>(undefined)

// Takeover
const takeoverLoading = ref<string | null>(null)

// Retry
const retryLoading = ref<string | null>(null)

async function loadFailedTasks() {
  failedLoading.value = true
  try {
    const { data } = await listFailedTasks({
      query: {
        retryable: retryableFilter.value,
        offset: (failedPage.value - 1) * 20,
        limit: 20,
      },
    })
    if (data) {
      failedTasks.value = data.items ?? []
      failedTotal.value = data.total ?? 0
    }
  } catch (error) {
    ElMessage.error(errorMessage(error, '加载失败任务失败'))
  } finally {
    failedLoading.value = false
  }
}

async function doTakeover(task: FailedTaskResponse) {
  takeoverLoading.value = task.id
  try {
    await takeoverFailedTask({
      path: { taskId: task.id },
      headers: {
        'Idempotency-Key': `takeover-${task.id}-${Date.now()}`,
        'If-Match': String(task.version),
      },
    })
    ElMessage.success('接管成功')
    loadFailedTasks()
  } catch (error) {
    ElMessage.error(errorMessage(error, '接管失败'))
  } finally {
    takeoverLoading.value = null
  }
}

async function doRetry(task: FailedTaskResponse) {
  retryLoading.value = task.id
  try {
    await retryFailedTask({
      path: { taskId: task.id },
      headers: {
        'Idempotency-Key': `retry-${task.id}-${Date.now()}`,
        'If-Match': String(task.version),
      },
    })
    ElMessage.success('重试已提交')
    loadFailedTasks()
  } catch (error) {
    ElMessage.error(errorMessage(error, '重试失败'))
  } finally {
    retryLoading.value = null
  }
}

function statusTagType(status: string): 'success' | 'info' | 'warning' | 'danger' | undefined {
  if (status === 'RECOVERED') return 'success'
  if (status === 'RETRY_SUBMITTED') return 'warning'
  if (status === 'TAKEN_OVER') return 'info'
  return 'danger'
}

function canTakeover(task: FailedTaskResponse): boolean {
  return task.status === 'FAILED'
}

function canRetry(task: FailedTaskResponse): boolean {
  return (task.status === 'FAILED' || task.status === 'TAKEN_OVER') && task.retryable
}

onMounted(() => {
  loadControls()
  loadFailedTasks()
})
</script>

<template>
  <div class="agent-control-page">
    <div class="page-header">
      <h3 class="page-title">Agent 控制与失败任务</h3>
    </div>

    <el-tabs v-model="activeTab">
      <!-- Controls Tab -->
      <el-tab-pane label="控制项" name="controls">
        <div class="tab-toolbar">
          <el-select v-model="scopeTypeFilter" clearable placeholder="范围类型" @change="loadControls">
            <el-option v-for="t in scopeTypes" :key="t" :label="t" :value="t" />
          </el-select>
          <el-button-group>
            <el-button v-for="t in scopeTypes" :key="t" size="small" @click="openPause(t)">
              暂停 {{ t }}
            </el-button>
          </el-button-group>
        </div>

        <el-table v-loading="controlsLoading" :data="controls" border>
          <el-table-column prop="scopeType" label="范围" width="140" />
          <el-table-column prop="scopeName" label="名称" min-width="200" />
          <el-table-column label="状态" width="100">
            <template #default="{ row }">
              <el-tag :type="row.state === 'PAUSED' ? 'danger' : 'success'" size="small">
                {{ row.state }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column prop="reason" label="原因" min-width="200" show-overflow-tooltip />
          <el-table-column prop="operatedByName" label="操作者" width="120" />
          <el-table-column prop="operatedAt" label="操作时间" width="180">
            <template #default="{ row }">
              {{ row.operatedAt ? new Date(row.operatedAt).toLocaleString() : '-' }}
            </template>
          </el-table-column>
          <el-table-column label="操作" width="100">
            <template #default="{ row }">
              <el-button
                v-if="row.state === 'PAUSED'"
                link type="primary" size="small"
                @click="openResume(row as AgentControlResponse)"
              >
                恢复
              </el-button>
            </template>
          </el-table-column>
        </el-table>
        <el-empty v-if="!controlsLoading && !controls.length" description="暂无控制项" />
        <el-pagination
          v-model:current-page="controlPage"
          :page-size="20" :total="controlsTotal"
          layout="total,prev,pager,next"
          @current-change="loadControls"
        />
      </el-tab-pane>

      <!-- Failed Tasks Tab -->
      <el-tab-pane label="失败任务" name="failed">
        <div class="tab-toolbar">
          <el-select v-model="retryableFilter" clearable placeholder="可重试" @change="loadFailedTasks">
            <el-option label="可重试" :value="true" />
            <el-option label="不可重试" :value="false" />
          </el-select>
        </div>

        <el-table v-loading="failedLoading" :data="failedTasks" border>
          <el-table-column prop="sourceType" label="来源" width="120" />
          <el-table-column label="状态" width="140">
            <template #default="{ row }">
              <el-tag :type="statusTagType(row.status)" size="small">{{ row.status }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column prop="taskType" label="类型" width="140" />
          <el-table-column prop="businessDomain" label="业务域" width="140" />
          <el-table-column label="尝试" width="80">
            <template #default="{ row }">{{ row.attempts }}/{{ row.maxAttempts }}</template>
          </el-table-column>
          <el-table-column prop="lastErrorCode" label="错误码" width="120" show-overflow-tooltip />
          <el-table-column prop="lastErrorMessage" label="错误信息" min-width="200" show-overflow-tooltip />
          <el-table-column label="可重试" width="80">
            <template #default="{ row }">
              <el-tag :type="row.retryable ? 'success' : 'info'" size="small">
                {{ row.retryable ? '是' : '否' }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column label="操作" width="160">
            <template #default="{ row }">
              <el-button
                v-if="canTakeover(row as FailedTaskResponse)"
                link type="primary" size="small"
                :loading="takeoverLoading === row.id"
                @click="doTakeover(row as FailedTaskResponse)"
              >
                接管
              </el-button>
              <el-button
                v-if="canRetry(row as FailedTaskResponse)"
                link type="warning" size="small"
                :loading="retryLoading === row.id"
                @click="doRetry(row as FailedTaskResponse)"
              >
                重试
              </el-button>
              <span v-if="!canTakeover(row as FailedTaskResponse) && !canRetry(row as FailedTaskResponse)" class="text-muted">-</span>
            </template>
          </el-table-column>
        </el-table>
        <el-empty v-if="!failedLoading && !failedTasks.length" description="暂无失败任务" />
        <el-pagination
          v-model:current-page="failedPage"
          :page-size="20" :total="failedTotal"
          layout="total,prev,pager,next"
          @current-change="loadFailedTasks"
        />
      </el-tab-pane>
    </el-tabs>

    <!-- Pause Dialog -->
    <el-dialog v-model="pauseDialogVisible" title="暂停控制" width="480px">
      <el-form label-width="80px">
        <el-form-item label="范围类型">
          <el-input :model-value="pauseForm.scopeType" disabled />
        </el-form-item>
        <el-form-item label="范围 ID">
          <el-input v-model="pauseForm.scopeId" placeholder="输入对象 UUID" />
        </el-form-item>
        <el-form-item label="原因">
          <el-input v-model="pauseForm.reason" type="textarea" placeholder="暂停原因（最多500字）" maxlength="500" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="pauseDialogVisible = false">取消</el-button>
        <el-button type="danger" :loading="pauseLoading" @click="doPause">确认暂停</el-button>
      </template>
    </el-dialog>

    <!-- Resume Dialog -->
    <el-dialog v-model="resumeDialogVisible" title="恢复控制" width="480px">
      <el-form label-width="80px">
        <el-form-item label="范围类型">
          <el-input :model-value="resumeForm.scopeType" disabled />
        </el-form-item>
        <el-form-item label="范围 ID">
          <el-input :model-value="resumeForm.scopeId" disabled />
        </el-form-item>
        <el-form-item label="原因">
          <el-input v-model="resumeForm.reason" type="textarea" placeholder="恢复原因（可选）" maxlength="500" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="resumeDialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="resumeLoading" @click="doResume">确认恢复</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.agent-control-page {
  padding: var(--spacing-md);
}

.page-header {
  margin-bottom: var(--spacing-lg);
}

.page-title {
  margin: 0;
  font-size: var(--font-size-lg);
}

.tab-toolbar {
  display: flex;
  gap: var(--spacing-sm);
  margin-bottom: var(--spacing-md);
  flex-wrap: wrap;
}

.text-muted {
  color: var(--color-text-muted);
  font-size: var(--font-size-sm);
}

.el-pagination {
  margin-top: var(--spacing-md);
  justify-content: flex-end;
}
</style>
