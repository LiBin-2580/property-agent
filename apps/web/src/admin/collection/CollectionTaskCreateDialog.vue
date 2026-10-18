<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { createCollectionTask, listArrears, type ArrearsItemResponse, type UnitResponse } from '@property-agent/api-client'
import { errorMessage, isStateOrVersionConflict } from '@/shared/api/errors'

const props = defineProps<{ modelValue: boolean; bill: ArrearsItemResponse | null; units: UnitResponse[] }>()
const emit = defineEmits<{
  'update:modelValue': [value: boolean]
  created: [taskId: string]
  conflict: []
}>()

const submitting = ref(false)
const error = ref('')
const selected = ref<ArrearsItemResponse | null>(null)
const candidates = ref<ArrearsItemResponse[]>([])
const candTotal = ref(0)
const candPage = ref(1)
const candUnitId = ref('')
const candLoading = ref(false)
const candError = ref(false)
const CAND_LIMIT = 20
let candRequestId = 0
let attempt: { billId: string; key: string } | null = null

const feeTypeLabel = (feeType: string | undefined) => (feeType === 'PARKING_FEE' ? '停车费' : '物业费')
const selectedFeeType = computed(() => feeTypeLabel(selected.value?.feeType))
const canSubmit = computed(() => !!selected.value && !submitting.value)

async function loadCandidates() {
  const requestId = ++candRequestId
  candLoading.value = true
  candError.value = false
  candidates.value = []
  candTotal.value = 0
  try {
    const { data } = await listArrears({
      query: { offset: (candPage.value - 1) * CAND_LIMIT, limit: CAND_LIMIT, ...(candUnitId.value ? { unitId: candUnitId.value } : {}) },
    })
    if (requestId !== candRequestId) return
    if (!data) throw new Error('欠费清单响应为空')
    candidates.value = data.items
    candTotal.value = data.total
  } catch {
    if (requestId !== candRequestId) return
    candidates.value = []
    candTotal.value = 0
    candError.value = true
  } finally {
    if (requestId === candRequestId) candLoading.value = false
  }
}

watch(() => props.modelValue, (open) => {
  if (!open) return
  error.value = ''
  attempt = null
  selected.value = props.bill ?? null
  candUnitId.value = ''
  candPage.value = 1
  candidates.value = []
  candTotal.value = 0
  candError.value = false
  if (!props.bill) void loadCandidates()
})

function pick(row: ArrearsItemResponse) {
  selected.value = row
  error.value = ''
}

/** 非 Problem Details 响应（如旧后端 405）也要能看出 HTTP 状态，避免只剩兜底文案。 */
function httpStatus(err: unknown): number | undefined {
  // Problem Details 与原始 Response 都带 status 字段
  const status = (err as { status?: unknown } | null)?.status
  return typeof status === 'number' ? status : undefined
}

function failureMessage(err: unknown): string {
  const status = httpStatus(err)
  const fallback = status ? `创建催缴任务失败（HTTP ${status}）` : '创建催缴任务失败'
  const serverMessage = errorMessage(err, '')
  if (serverMessage) return serverMessage
  if (!status && err instanceof Error && err.message) return `${fallback}：${err.message}`
  return fallback
}

function changeSelection() {
  selected.value = null
  candPage.value = 1
  void loadCandidates()
}

function searchCandidates() {
  candPage.value = 1
  void loadCandidates()
}

function close() {
  if (submitting.value) return
  emit('update:modelValue', false)
}

async function submit() {
  if (!selected.value || submitting.value) return
  const billId = selected.value.billId
  // 同一账单重试复用稳定幂等键，账单变化或重新打开时重新生成
  if (!attempt || attempt.billId !== billId) attempt = { billId, key: globalThis.crypto.randomUUID() }
  submitting.value = true
  error.value = ''
  try {
    const { data } = await createCollectionTask({
      body: { billId },
      headers: { 'Idempotency-Key': attempt.key },
    })
    if (!data?.id) throw new Error('创建催缴任务响应为空')
    emit('created', data.id)
    emit('update:modelValue', false)
  } catch (err) {
    if (isStateOrVersionConflict(err)) {
      emit('conflict')
      emit('update:modelValue', false)
      return
    }
    error.value = failureMessage(err)
  } finally {
    submitting.value = false
  }
}
</script>

<template>
  <el-dialog
    :model-value="modelValue"
    title="新建催缴任务"
    width="min(720px, 94vw)"
    :close-on-click-modal="false"
    :close-on-press-escape="!submitting"
    :show-close="!submitting"
    @update:model-value="close"
  >
    <template v-if="selected">
      <p class="create-hint">将以该账单为对象创建催缴任务，来源标记为“人工”。创建后不立即发送提醒，后续节点由每日扫描按既有规则处理。</p>
      <dl class="create-kv">
        <div><dt>账单编号</dt><dd>{{ selected.billNo || selected.billId }}</dd></div>
        <div><dt>房屋</dt><dd>{{ selected.unitName || '—' }}</dd></div>
        <div><dt>业主</dt><dd>{{ selected.ownerName || '—' }}</dd></div>
        <div><dt>费用类型</dt><dd>{{ selectedFeeType }}</dd></div>
        <div><dt>未缴金额</dt><dd>¥ {{ selected.unpaidAmount }}</dd></div>
        <div><dt>到期日</dt><dd>{{ selected.dueDate }}</dd></div>
        <div><dt>逾期天数</dt><dd>{{ selected.arrearsDays }} 天</dd></div>
      </dl>
      <el-alert
        class="create-note"
        type="info"
        :closable="false"
        title="争议暂停与重复任务"
        description="该房屋存在未关闭服务争议时，任务将以“已暂停（争议）”创建，争议解决后仍需财务批准恢复；该账单已有有效任务时不会重复创建。"
      />
      <el-button v-if="!submitting" class="create-note" link type="primary" @click="changeSelection">重新选择账单</el-button>
    </template>

    <template v-else>
      <p class="create-hint">选择一张已逾期且仍有未缴余额的账单；未逾期、已缴清或无主要缴费责任人的账单不会出现在此列表。</p>
      <div class="toolbar">
        <el-select v-model="candUnitId" clearable filterable placeholder="全部房屋">
          <el-option v-for="unit in units" :key="unit.id" :label="`${unit.buildingName || ''} ${unit.name}`" :value="unit.id" />
        </el-select>
        <el-button type="primary" @click="searchCandidates">查询</el-button>
      </div>
      <el-alert v-if="candError" type="error" :closable="false" title="欠费清单暂不可用">
        <el-button link @click="loadCandidates">重试</el-button>
      </el-alert>
      <el-table v-loading="candLoading" :data="candidates" border>
        <el-table-column label="账单编号" min-width="150"><template #default="{ row }">{{ row.billNo || row.billId }}</template></el-table-column>
        <el-table-column prop="unitName" label="房屋" min-width="110" />
        <el-table-column prop="ownerName" label="业主" min-width="100" />
        <el-table-column label="费用类型" width="95"><template #default="{ row }">{{ feeTypeLabel(row.feeType) }}</template></el-table-column>
        <el-table-column prop="unpaidAmount" label="未缴金额" width="110" />
        <el-table-column prop="dueDate" label="到期日" width="115" />
        <el-table-column prop="arrearsDays" label="逾期天数" width="95" />
        <el-table-column label="操作" width="90">
          <template #default="{ row }">
            <el-button link type="primary" @click="pick(row as ArrearsItemResponse)">选择</el-button>
          </template>
        </el-table-column>
      </el-table>
      <el-empty v-if="!candLoading && !candError && candTotal === 0" description="当前筛选没有可催缴的欠费账单" :image-size="60" />
      <el-pagination
        v-if="!candError && candTotal > CAND_LIMIT"
        :current-page="candPage"
        :page-size="CAND_LIMIT"
        :total="candTotal"
        layout="total,prev,pager,next"
        @current-change="(next: number) => { candPage = next; loadCandidates() }"
      />
    </template>

    <el-alert v-if="error" class="create-note" type="error" :closable="false" :title="error" />

    <template #footer>
      <el-button :disabled="submitting" @click="close">取消</el-button>
      <el-button type="primary" :loading="submitting" :disabled="!canSubmit" @click="submit">创建催缴任务</el-button>
    </template>
  </el-dialog>
</template>

<style scoped>
.create-hint { margin: 0 0 var(--spacing-3); color: var(--color-text-secondary); font-size: var(--font-size-secondary); }
.create-kv { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); margin: 0; border-top: 1px solid var(--color-border); border-left: 1px solid var(--color-border); }
.create-kv > div { min-width: 0; padding: var(--spacing-3); border-right: 1px solid var(--color-border); border-bottom: 1px solid var(--color-border); }
.create-kv dt { color: var(--color-text-secondary); font-size: var(--font-size-secondary); }
.create-kv dd { margin: var(--spacing-1) 0 0; overflow-wrap: anywhere; color: var(--color-text-primary); }
.create-note { margin-top: var(--spacing-4); }
.toolbar { display: flex; align-items: center; gap: var(--spacing-2); flex-wrap: wrap; margin-bottom: var(--spacing-3); }
.toolbar :deep(.el-select) { width: calc(var(--spacing-12) * 4); flex: 0 0 auto; }
</style>
