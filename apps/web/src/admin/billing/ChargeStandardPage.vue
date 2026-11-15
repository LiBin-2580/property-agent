<script setup lang="ts">
import { computed, onMounted, onUnmounted, reactive, ref, toRefs } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  confirmChargeStandardImport,
  createChargeStandard,
  createChargeStandardAdjustment,
  disableChargeStandard,
  getChargeStandardHistory,
  importChargeStandards,
  listChargeStandardAdjustments,
  listChargeStandards,
  updateChargeStandard,
  type ChargeStandardAdjustmentResponse,
  type ChargeStandardHistoryResponse,
  type ChargeStandardImportBatchResponse,
  type ChargeStandardResponse,
  type ChargeStandardStatus,
  type FeeType,
} from '@property-agent/api-client'
import { useAuthStore } from '@/stores/auth'
import { errorMessage, isStateOrVersionConflict, isUserCancellation } from '@/shared/api/errors'
import PrototypeStatGrid from '@/admin/components/PrototypeStatGrid.vue'
import { createChargeStandardSearch, createChargeStandardSearchState } from './chargeStandardSearch'
import { canConfirmImport, importAlertType, importStatusText, importSummaryText } from './chargeStandardImport'
import type { UploadFile } from 'element-plus'

const auth = useAuthStore()
const canEdit = auth.hasAnyRole(['ROLE-003'])
const canDisable = auth.hasAnyRole(['ROLE-001'])
const FEE_TYPE_TEXT: Record<string, string> = { PROPERTY_FEE: '物业费', PARKING_FEE: '停车费' }
const BILLING_PERIOD_TEXT: Record<string, string> = { MONTH: '月', QUARTER: '季', YEAR: '年' }
const search = reactive(createChargeStandardSearchState<ChargeStandardResponse>())
const searchController = createChargeStandardSearch<ChargeStandardResponse>(async (filters, offset, limit) => {
  const { data } = await listChargeStandards({ query: {
    keyword: filters.keyword || undefined,
    feeType: (filters.feeType || undefined) as FeeType | undefined,
    status: (filters.status || undefined) as ChargeStandardStatus | undefined,
    offset,
    limit,
  } })
  if (!data) throw new Error('收费标准查询没有返回数据')
  return { items: data.items, total: data.total }
}, search)
const { items, total, page, loading, draft } = toRefs(search)
const summaryStats = computed(() => [
  { label: '收费标准', value: loading.value ? '—' : search.error ? '不可用' : total.value, note: '当前筛选结果', tone: 'brand' as const, icon: 'document' as const },
  { label: '启用中', value: loading.value ? '—' : items.value.filter((item) => item.status === 'ACTIVE').length, note: '当前页标准', tone: 'success' as const, icon: 'chart' as const },
  { label: '已停用', value: loading.value ? '—' : items.value.filter((item) => item.status !== 'ACTIVE').length, note: '当前页标准', tone: 'warning' as const, icon: 'clock' as const },
  { label: '费用类型', value: loading.value ? '—' : new Set(items.value.map((item) => item.feeType)).size, note: '当前页覆盖类型', tone: 'ai' as const, icon: 'building' as const },
])
const feeTypeCounts = computed(() => [
  { label: '物业费', count: items.value.filter((item) => item.feeType === 'PROPERTY_FEE').length, tone: 'brand' },
  { label: '停车费', count: items.value.filter((item) => item.feeType === 'PARKING_FEE').length, tone: 'ai' },
])
const dialog = ref(false)
const editing = ref<ChargeStandardResponse | null>(null)
const saving = ref(false)
const disablePendingId = ref<string | null>(null)
const form = reactive({
  name: '', feeType: 'PROPERTY_FEE', unitPrice: null as number | null, billingPeriod: 'MONTH',
  effectiveFrom: '', effectiveTo: '',
})

const overlapWarning = computed(() => {
  if (!form.effectiveFrom) return ''
  const start = form.effectiveFrom
  const end = form.effectiveTo || '9999-12-31'
  const hit = items.value.find((item) => item.id !== editing.value?.id && item.status === 'ACTIVE'
    && item.feeType === form.feeType
    && item.effectiveFrom <= end && (item.effectiveTo || '9999-12-31') >= start)
  return hit ? `与「${hit.name}」的生效期间重叠；系统允许保存，生成时优先采用最新生效标准。` : ''
})

async function load() { await searchController.changePage(page.value) }

function openCreate() {
  editing.value = null
  Object.assign(form, { name: '', feeType: 'PROPERTY_FEE', unitPrice: null, billingPeriod: 'MONTH', effectiveFrom: '', effectiveTo: '' })
  dialog.value = true
}

function searchFilters() { return searchController.submit() }

function resetFilters() { return searchController.reset() }

function openEdit(row: ChargeStandardResponse) {
  editing.value = row
  Object.assign(form, { name: row.name, feeType: row.feeType, unitPrice: Number(row.unitPrice),
    billingPeriod: row.billingPeriod, effectiveFrom: row.effectiveFrom, effectiveTo: row.effectiveTo || '' })
  dialog.value = true
}

async function save() {
  if (saving.value) return
  if (!form.name.trim() || form.unitPrice === null || form.unitPrice <= 0 || !form.effectiveFrom) {
    ElMessage.warning('请填写名称、金额和生效日期')
    return
  }
  if (form.effectiveTo && form.effectiveTo < form.effectiveFrom) {
    ElMessage.warning('结束日期不能早于生效日期')
    return
  }
  saving.value = true
  try {
    if (editing.value) {
      await updateChargeStandard({ path: { standardId: editing.value.id }, body: {
        name: form.name.trim(), unitPrice: String(form.unitPrice), billingPeriod: form.billingPeriod as 'MONTH' | 'QUARTER' | 'YEAR',
        effectiveTo: form.effectiveTo || null,
      }, headers: { 'If-Match': editing.value.version || '0' } })
    } else {
      await createChargeStandard({ body: {
        name: form.name.trim(), feeType: form.feeType as 'PROPERTY_FEE' | 'PARKING_FEE', unitPrice: String(form.unitPrice),
        billingPeriod: form.billingPeriod as 'MONTH' | 'QUARTER' | 'YEAR', effectiveFrom: form.effectiveFrom,
        effectiveTo: form.effectiveTo || null,
      } })
    }
    ElMessage.success('收费标准已保存')
    dialog.value = false
    await load()
  } catch (err) {
    ElMessage.error(errorMessage(err, '保存收费标准失败'))
    if (isStateOrVersionConflict(err)) {
      dialog.value = false
      editing.value = null
      await load()
    }
  }
  finally { saving.value = false }
}

async function disable(row: ChargeStandardResponse) {
  if (disablePendingId.value) return
  disablePendingId.value = row.id
  try {
    await ElMessageBox.confirm(`确定停用「${row.name}」？已确认账单不会改变。`, '停用收费标准', { type: 'warning' })
    await disableChargeStandard({ path: { standardId: row.id }, headers: { 'If-Match': row.version || '0' } })
    ElMessage.success('已停用')
    await load()
  } catch (err) {
    if (isUserCancellation(err)) return
    ElMessage.error(errorMessage(err, '停用失败'))
    if (isStateOrVersionConflict(err)) await load()
  } finally {
    disablePendingId.value = null
  }
}

const asStandard = (row: unknown) => row as ChargeStandardResponse

// ===== 31 批量导入（FR-BILL-016）：上传 → 报告 → 确认，两段式 =====

const importDialog = ref(false)
const importing = ref(false)
const importFile = ref<File | null>(null)
const importReport = ref<ChargeStandardImportBatchResponse | null>(null)

function openImport() {
  importFile.value = null
  importReport.value = null
  importDialog.value = true
}

function onImportFileChange(file: UploadFile) {
  importFile.value = (file.raw as File | undefined) ?? null
  importReport.value = null
}

async function uploadImport() {
  if (importing.value) return
  if (!importFile.value) {
    ElMessage.warning('请先选择 CSV 文件')
    return
  }
  importing.value = true
  try {
    const { data } = await importChargeStandards({ body: { file: importFile.value } })
    if (!data) throw new Error('导入上传没有返回数据')
    importReport.value = data
    if (data.status === 'READY') ElMessage.success(`校验通过，共 ${data.validRows} 行可导入`)
    else ElMessage.warning(`校验未通过，${data.errorCount} 行存在错误`)
  } catch (err) {
    ElMessage.error(errorMessage(err, '上传导入文件失败'))
  }
  finally { importing.value = false }
}

async function confirmImport() {
  if (importing.value || !importReport.value || !canConfirmImport(importReport.value)) return
  importing.value = true
  try {
    const { data } = await confirmChargeStandardImport({
      path: { batchId: importReport.value.id },
      headers: {
        'Idempotency-Key': globalThis.crypto.randomUUID(),
        'If-Match': importReport.value.version || '0',
      },
    })
    if (!data) throw new Error('导入确认没有返回数据')
    importReport.value = data
    ElMessage.success(`已导入 ${data.validRows} 个收费标准`)
    await load()
  } catch (err) {
    ElMessage.error(errorMessage(err, '确认导入失败'))
    if (isStateOrVersionConflict(err)) {
      importDialog.value = false
      await load()
    }
  }
  finally { importing.value = false }
}

function onImportDialogClosed() {
  importFile.value = null
  importReport.value = null
}

// ===== 16.d 收费标准调价申请与生效历史（FR-BILL-017）=====

const ADJUSTMENT_STATUS_TEXT: Record<string, string> = {
  PENDING: '待审批', APPROVED: '已批准', REJECTED: '已拒绝', EXPIRED: '已过期',
}
const adjustDialog = ref(false)
const adjusting = ref(false)
const adjustTarget = ref<ChargeStandardResponse | null>(null)
const adjustForm = reactive({ newUnitPrice: null as number | null, effectiveFrom: '' })
const adjustmentsDialog = ref(false)
const adjustmentsLoading = ref(false)
const adjustments = ref<ChargeStandardAdjustmentResponse[]>([])
const adjustmentsTotal = ref(0)
const adjustmentsOffset = ref(0)
const historyDialog = ref(false)
const historyLoading = ref(false)
const historyRows = ref<ChargeStandardHistoryResponse[]>([])
const historyTarget = ref<ChargeStandardResponse | null>(null)

function openAdjust(row: ChargeStandardResponse) {
  adjustTarget.value = row
  adjustForm.newUnitPrice = Number(row.unitPrice)
  adjustForm.effectiveFrom = ''
  adjustDialog.value = true
}

async function submitAdjustment() {
  if (adjusting.value || !adjustTarget.value) return
  if (adjustForm.newUnitPrice === null || adjustForm.newUnitPrice < 0 || !adjustForm.effectiveFrom) {
    ElMessage.warning('请填写新单价与生效日期')
    return
  }
  if (adjustForm.newUnitPrice !== null && Number(adjustTarget.value.unitPrice) === adjustForm.newUnitPrice) {
    ElMessage.warning('新单价与当前单价相同')
    return
  }
  adjusting.value = true
  try {
    await createChargeStandardAdjustment({ body: {
      standardId: adjustTarget.value.id,
      newUnitPrice: String(adjustForm.newUnitPrice),
      effectiveFrom: adjustForm.effectiveFrom,
    } })
    ElMessage.success('已提交审批，批准后按生效日期自动调整')
    adjustDialog.value = false
  } catch (err) {
    ElMessage.error(errorMessage(err, '提交调价申请失败'))
    if (isStateOrVersionConflict(err)) adjustDialog.value = false
  }
  finally { adjusting.value = false }
}

async function openAdjustments() {
  adjustmentsDialog.value = true
  adjustmentsOffset.value = 0
  await loadAdjustments()
}

async function loadAdjustments() {
  adjustmentsLoading.value = true
  try {
    const { data } = await listChargeStandardAdjustments({
      query: { offset: adjustmentsOffset.value, limit: 10 },
    })
    if (!data) throw new Error('调整申请查询没有返回数据')
    adjustments.value = data.items
    adjustmentsTotal.value = data.total
  } catch (err) {
    ElMessage.error(errorMessage(err, '调整申请查询失败'))
  }
  finally { adjustmentsLoading.value = false }
}

async function openHistory(row: ChargeStandardResponse) {
  historyTarget.value = row
  historyDialog.value = true
  historyLoading.value = true
  try {
    const { data } = await getChargeStandardHistory({
      path: { standardId: row.id }, query: { offset: 0, limit: 20 },
    })
    if (!data) throw new Error('生效历史查询没有返回数据')
    historyRows.value = data.items
  } catch (err) {
    ElMessage.error(errorMessage(err, '生效历史查询失败'))
  }
  finally { historyLoading.value = false }
}

onMounted(() => { void load() })
onUnmounted(() => searchController.dispose())
</script>

<template>
  <section class="billing-page">
    <header class="page-header">
      <div><p class="page-path">收费管理 / 收费标准</p><h1>收费标准</h1><p>统一维护收费项目、计费周期和生效日期，保证标准清晰可追溯。</p></div>
      <div class="page-actions" aria-label="收费标准操作">
        <el-button v-if="canEdit" type="primary" @click="openCreate">
          <svg viewBox="0 0 24 24" aria-hidden="true"><path d="M12 5v14M5 12h14" /></svg>
          新建收费标准
        </el-button>
        <el-button v-if="canEdit" type="primary" plain @click="openImport">
          <svg viewBox="0 0 24 24" aria-hidden="true"><path d="M12 15V3m0 0L7 8m5-5 5 5M4 15v5h16v-5" /></svg>
          批量导入
        </el-button>
        <el-button plain @click="openAdjustments">调整申请记录</el-button>
        <el-tooltip content="导出数据将在后续版本接入" placement="top">
          <span class="disabled-action-wrap">
            <el-button disabled title="导出数据将在后续版本接入">
              <svg viewBox="0 0 24 24" aria-hidden="true"><path d="M12 9v12m0 0 5-5m-5 5-5-5M4 9V4h16v5" /></svg>
              导出数据
            </el-button>
          </span>
        </el-tooltip>
      </div>
    </header>
    <PrototypeStatGrid :items="summaryStats" />
    <section class="standard-panel" aria-label="收费标准列表">
      <div class="panel-heading"><h2>收费标准列表</h2><span>当前筛选共 {{ loading ? '加载中' : search.error ? '不可用' : `${total} 项` }}</span></div>
      <div class="toolbar">
        <el-input v-model="draft.keyword" maxlength="64" show-word-limit clearable placeholder="按收费标准名称搜索" @clear="searchController.clearKeyword" @keyup.enter="searchFilters" />
        <el-select v-model="draft.feeType" clearable placeholder="全部费用类型"><el-option label="物业费" value="PROPERTY_FEE" /><el-option label="停车费" value="PARKING_FEE" /></el-select>
        <el-select v-model="draft.status" clearable placeholder="全部状态"><el-option label="启用" value="ACTIVE" /><el-option label="停用" value="DISABLED" /></el-select>
        <el-button type="primary" @click="searchFilters">查询</el-button>
        <el-button @click="resetFilters">重置</el-button>
      </div>
      <el-alert v-if="search.error" title="收费标准暂不可用，请重试。" type="error" :closable="false" show-icon>
        <template #default><el-button link type="primary" @click="searchController.retry">重试</el-button></template>
      </el-alert>
      <el-table v-if="!search.error" v-loading="loading" :data="items" border>
        <el-table-column prop="name" label="名称" min-width="140" /><el-table-column label="费用类型" width="110"><template #default="{ row }">{{ FEE_TYPE_TEXT[row.feeType] ?? row.feeType }}</template></el-table-column>
        <el-table-column prop="unitPrice" label="金额" width="110" /><el-table-column label="周期" width="90"><template #default="{ row }">{{ BILLING_PERIOD_TEXT[row.billingPeriod] ?? row.billingPeriod }}</template></el-table-column>
        <el-table-column label="生效期间" min-width="200"><template #default="{row}">{{ row.effectiveFrom }} 至 {{ row.effectiveTo || '长期' }}</template></el-table-column>
        <el-table-column label="状态" width="90"><template #default="{row}"><el-tag :type="row.status==='ACTIVE'?'success':'info'">{{ row.status==='ACTIVE'?'启用':'停用' }}</el-tag></template></el-table-column>
        <el-table-column label="操作" width="220"><template #default="{row}"><el-button v-if="canEdit" link type="primary" @click="openEdit(asStandard(row))">编辑</el-button><el-button v-if="canEdit&&row.status==='ACTIVE'" link type="primary" @click="openAdjust(asStandard(row))">调价</el-button><el-button link type="primary" @click="openHistory(asStandard(row))">历史</el-button><el-button v-if="canDisable&&row.status==='ACTIVE'" link type="danger" :loading="disablePendingId === row.id" :disabled="disablePendingId !== null" @click="disable(asStandard(row))">停用</el-button></template></el-table-column>
      </el-table>
      <el-empty v-if="!loading && !search.error && items.length === 0" description="没有符合条件的收费标准" />
      <el-pagination v-if="!search.error && !loading" v-model:current-page="page" :page-size="search.limit" :total="total" layout="total,prev,pager,next" @current-change="searchController.changePage" />
    </section>
    <section class="standard-support-grid" aria-label="收费标准辅助信息">
      <article class="standard-support-panel">
        <div class="panel-heading"><h2>收费项目分布</h2><span>本页 {{ items.length }} 项</span></div>
        <el-empty v-if="!items.length" description="当前页暂无项目" :image-size="54" />
        <div v-for="entry in feeTypeCounts" :key="entry.label" class="fee-type-row">
          <span class="fee-type-dot" :class="`fee-type-${entry.tone}`" />
          <span>{{ entry.label }}</span>
          <strong>{{ entry.count }}</strong>
          <small>{{ items.length ? `${Math.round(entry.count / items.length * 100)}%` : '—' }}</small>
        </div>
      </article>
      <article class="standard-support-panel">
        <div class="panel-heading"><h2>生效中的标准</h2><span>{{ items.filter((item) => item.status === 'ACTIVE').length }} 项</span></div>
        <el-empty v-if="!items.some((item) => item.status === 'ACTIVE')" description="当前页没有启用标准" :image-size="54" />
        <div v-for="item in items.filter((entry) => entry.status === 'ACTIVE').slice(0, 4)" :key="item.id" class="effective-standard-row">
          <strong>{{ item.name }}</strong>
          <span>{{ FEE_TYPE_TEXT[item.feeType] ?? item.feeType }} · {{ item.unitPrice }} / {{ BILLING_PERIOD_TEXT[item.billingPeriod] ?? item.billingPeriod }}</span>
          <small>{{ item.effectiveFrom }} 至 {{ item.effectiveTo || '长期' }}</small>
        </div>
      </article>
      <article class="standard-support-panel">
        <div class="panel-heading"><h2>版本与调整记录</h2></div>
        <el-empty description="当前收费标准接口未返回历史调整记录" :image-size="54" />
      </article>
    </section>
    <el-dialog v-model="dialog" :title="editing?'编辑收费标准':'新建收费标准'" width="560px">
      <el-form label-width="100px">
        <el-form-item label="名称"><el-input v-model="form.name" maxlength="64" /></el-form-item>
        <el-form-item label="费用类型"><el-select v-model="form.feeType" :disabled="!!editing"><el-option label="物业费" value="PROPERTY_FEE" /><el-option label="停车费" value="PARKING_FEE" /></el-select></el-form-item>
        <el-form-item label="金额"><el-input-number v-model="form.unitPrice" :min="0.01" :precision="2" :controls="false" /></el-form-item>
        <el-form-item label="收费周期"><el-select v-model="form.billingPeriod"><el-option label="月" value="MONTH" /><el-option label="季" value="QUARTER" /><el-option label="年" value="YEAR" /></el-select></el-form-item>
        <el-form-item label="生效日期"><el-date-picker v-model="form.effectiveFrom" value-format="YYYY-MM-DD" :disabled="!!editing" /></el-form-item>
        <el-form-item label="结束日期"><el-date-picker v-model="form.effectiveTo" value-format="YYYY-MM-DD" clearable /></el-form-item>
        <el-alert v-if="overlapWarning" :title="overlapWarning" type="warning" :closable="false" />
      </el-form><template #footer><el-button :disabled="saving" @click="dialog=false">取消</el-button><el-button type="primary" :loading="saving" :disabled="saving" @click="save">保存</el-button></template>
    </el-dialog>
    <el-dialog v-model="importDialog" title="批量导入收费标准" width="680px" @closed="onImportDialogClosed">
      <el-upload
        drag
        accept=".csv"
        :auto-upload="false"
        :limit="1"
        :show-file-list="true"
        :on-change="onImportFileChange"
        :disabled="importing"
      >
        <div class="import-upload-hint">
          <strong>选择或拖入 CSV 文件</strong>
          <small>列：name, feeType, billingPeriod, unitPrice, effectiveFrom, effectiveTo(可选)；UTF-8，≤500 行，≤2 MiB</small>
        </div>
      </el-upload>
      <div class="import-upload-actions">
        <el-button :loading="importing" :disabled="!importFile || importing" @click="uploadImport">上传并校验</el-button>
      </div>
      <template v-if="importReport">
        <el-alert
          :title="importStatusText(importReport)"
          :description="importSummaryText(importReport)"
          :type="importAlertType(importReport)"
          :closable="false"
          show-icon
        />
        <el-table v-if="importReport.errors.length" :data="importReport.errors" border size="small" class="import-error-table">
          <el-table-column prop="rowNo" label="行号" width="70" />
          <el-table-column prop="field" label="字段" width="120" />
          <el-table-column prop="errorCode" label="错误码" width="200" />
          <el-table-column prop="message" label="原因" min-width="160" />
          <el-table-column prop="suggestion" label="建议" min-width="160"><template #default="{ row }">{{ row.suggestion || '—' }}</template></el-table-column>
        </el-table>
      </template>
      <template #footer>
        <el-button :disabled="importing" @click="importDialog=false">关闭</el-button>
        <el-button
          type="primary"
          :loading="importing"
          :disabled="importing || !importReport || !canConfirmImport(importReport)"
          @click="confirmImport"
        >确认导入</el-button>
      </template>
    </el-dialog>
    <el-dialog v-model="adjustDialog" :title="`调价：${adjustTarget?.name || ''}`" width="520px">
      <el-form label-width="110px">
        <el-form-item label="当前单价"><span>{{ adjustTarget?.unitPrice }} 元 / {{ BILLING_PERIOD_TEXT[adjustTarget?.billingPeriod || 'MONTH'] }}</span></el-form-item>
        <el-form-item label="新单价"><el-input-number v-model="adjustForm.newUnitPrice" :min="0" :precision="2" :controls="false" /></el-form-item>
        <el-form-item label="生效日期"><el-date-picker v-model="adjustForm.effectiveFrom" value-format="YYYY-MM-DD" /></el-form-item>
        <el-alert title="批准后按生效日期原子调整；调整不回算历史账单。" type="info" :closable="false" />
      </el-form>
      <template #footer>
        <el-button :disabled="adjusting" @click="adjustDialog=false">取消</el-button>
        <el-button type="primary" :loading="adjusting" :disabled="adjusting" @click="submitAdjustment">提交审批</el-button>
      </template>
    </el-dialog>
    <el-dialog v-model="adjustmentsDialog" title="调整申请记录" width="720px">
      <el-table v-loading="adjustmentsLoading" :data="adjustments" border size="small">
        <el-table-column prop="standardName" label="标准" min-width="120" />
        <el-table-column label="单价变化" min-width="130"><template #default="{ row }">{{ row.oldUnitPrice }} → {{ row.newUnitPrice }}</template></el-table-column>
        <el-table-column prop="effectiveFrom" label="生效日期" width="110" />
        <el-table-column label="状态" width="90"><template #default="{ row }">{{ ADJUSTMENT_STATUS_TEXT[row.status] ?? row.status }}</template></el-table-column>
        <el-table-column label="审批" min-width="120"><template #default="{ row }"><span v-if="row.approvalId">审批单 {{ row.approvalId.slice(0, 8) }}…</span><span v-else>—</span></template></el-table-column>
      </el-table>
      <el-pagination
        v-if="adjustmentsTotal > 10"
        layout="prev, pager, next"
        :page-size="10"
        :total="adjustmentsTotal"
        :current-page="Math.floor(adjustmentsOffset / 10) + 1"
        @current-change="(p: number) => { adjustmentsOffset = (p - 1) * 10; loadAdjustments() }"
      />
      <el-empty v-if="!adjustmentsLoading && adjustments.length === 0" description="暂无调整申请" :image-size="54" />
    </el-dialog>
    <el-dialog v-model="historyDialog" :title="`生效历史：${historyTarget?.name || ''}`" width="720px">
      <el-table v-loading="historyLoading" :data="historyRows" border size="small">
        <el-table-column label="单价变化" min-width="130"><template #default="{ row }">{{ row.oldUnitPrice ?? '—' }} → {{ row.newUnitPrice }}</template></el-table-column>
        <el-table-column prop="effectiveFrom" label="生效日期" width="110" />
        <el-table-column prop="createdAt" label="记录时间" min-width="160"><template #default="{ row }">{{ row.createdAt?.replace('T', ' ').slice(0, 19) }}</template></el-table-column>
      </el-table>
      <el-empty v-if="!historyLoading && historyRows.length === 0" description="暂无调价生效记录" :image-size="54" />
      <el-alert title="历史账单不回算；生效前账单金额保持不变。" type="info" :closable="false" />
    </el-dialog>
  </section>
</template>

<style scoped>
.billing-page { display: grid; gap: var(--spacing-5); }
.page-header { display: flex; align-items: flex-end; justify-content: space-between; gap: var(--spacing-4); }
.page-actions { display: flex; align-items: center; justify-content: flex-end; gap: var(--spacing-2); flex-wrap: wrap; }
.page-actions :deep(.el-button) { min-height: 40px; }
.import-upload-hint { display: grid; gap: var(--spacing-1); justify-items: center; }
.import-upload-hint small { color: var(--color-text-secondary); }
.import-upload-actions { display: flex; justify-content: flex-end; margin-top: var(--spacing-3); }
.import-error-table { margin-top: var(--spacing-3); }
.page-actions svg { width: 16px; height: 16px; margin-right: var(--spacing-1); fill: none; stroke: currentColor; stroke-linecap: round; stroke-linejoin: round; stroke-width: 1.8; }
.disabled-action-wrap { display: inline-flex; }
.page-path { margin: 0; color: var(--color-text-secondary); font-size: var(--font-size-secondary); }
.page-header h1 { margin: var(--spacing-1) 0; font-size: var(--font-size-h1); }
.page-header p:last-child { margin: 0; color: var(--color-text-secondary); }
.standard-panel { min-width: 0; padding: var(--spacing-5); border: 1px solid var(--color-border); border-radius: var(--radius-md); background: var(--color-surface); }
.panel-heading { display: flex; align-items: center; justify-content: space-between; gap: var(--spacing-3); margin-bottom: var(--spacing-4); }
.panel-heading h2 { margin: 0; font-size: var(--font-size-h3); }
.panel-heading h2::before { display: inline-block; width: 3px; height: 18px; margin-right: var(--spacing-2); border-radius: var(--radius-full); background: var(--color-brand-600); content: ''; vertical-align: -3px; }
.panel-heading span { color: var(--color-text-secondary); font-size: var(--font-size-secondary); }
.standard-panel :deep(.el-table th.el-table__cell) { background: var(--color-surface-soft); }
.standard-panel :deep(.el-pagination) { justify-content: flex-end; margin-top: var(--spacing-4); }
.standard-support-grid { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: var(--spacing-4); }
.standard-support-panel { min-width: 0; padding: var(--spacing-4); border: 1px solid var(--color-border); border-radius: var(--radius-md); background: var(--color-surface); }
.standard-support-panel .panel-heading { margin-bottom: var(--spacing-3); }
.fee-type-row { display: grid; grid-template-columns: auto 1fr auto auto; align-items: center; gap: var(--spacing-2); min-height: 42px; border-bottom: 1px solid var(--color-border); }
.fee-type-row:last-child { border-bottom: 0; }
.fee-type-row small, .effective-standard-row span, .effective-standard-row small { color: var(--color-text-secondary); font-size: var(--font-size-secondary); }
.fee-type-dot { width: 10px; height: 10px; border-radius: 50%; background: var(--color-brand-600); }
.fee-type-dot.fee-type-ai { background: var(--color-ai-600); }
.effective-standard-row { display: grid; gap: var(--spacing-1); padding: var(--spacing-2) 0; border-bottom: 1px solid var(--color-border); }
.effective-standard-row:last-child { border-bottom: 0; }
.page-header { display: flex; justify-content: space-between; align-items: flex-start; }
.page-header h2 { margin: 0; color: var(--color-text-primary); font-size: var(--font-size-h2); line-height: var(--line-height-h2); }
.page-header p { margin: var(--spacing-2) 0 0; color: var(--color-text-secondary); }
.toolbar { display: flex; align-items: center; gap: var(--spacing-2); flex-wrap: wrap; margin-bottom: var(--spacing-4); }
.toolbar :deep(.el-select) { width: calc(var(--spacing-12) * 4); flex: 0 0 auto; }
@media (max-width: 900px) { .standard-support-grid { grid-template-columns: repeat(2, minmax(0, 1fr)); } }
@media (max-width: 600px) { .standard-support-grid { grid-template-columns: 1fr; } }
@media (max-width: 720px) { .page-header { flex-direction: column; align-items: stretch; } .page-actions { justify-content: flex-start; } }
</style>
