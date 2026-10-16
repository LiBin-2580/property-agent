<script setup lang="ts">
import { computed, onMounted, onUnmounted, reactive, ref, toRefs } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  createChargeStandard,
  disableChargeStandard,
  listChargeStandards,
  updateChargeStandard,
  type ChargeStandardResponse,
  type ChargeStandardStatus,
  type FeeType,
} from '@property-agent/api-client'
import { useAuthStore } from '@/stores/auth'
import { errorMessage, isStateOrVersionConflict, isUserCancellation } from '@/shared/api/errors'
import PrototypeStatGrid from '@/admin/components/PrototypeStatGrid.vue'
import { createChargeStandardSearch, createChargeStandardSearchState } from './chargeStandardSearch'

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
        <el-tooltip content="批量导入将在后续版本接入" placement="top">
          <span class="disabled-action-wrap">
            <el-button disabled title="批量导入将在后续版本接入">
              <svg viewBox="0 0 24 24" aria-hidden="true"><path d="M12 15V3m0 0L7 8m5-5 5 5M4 15v5h16v-5" /></svg>
              批量导入
            </el-button>
          </span>
        </el-tooltip>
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
        <el-table-column label="操作" width="170"><template #default="{row}"><el-button v-if="canEdit" link type="primary" @click="openEdit(asStandard(row))">编辑</el-button><el-button v-if="canDisable&&row.status==='ACTIVE'" link type="danger" :loading="disablePendingId === row.id" :disabled="disablePendingId !== null" @click="disable(asStandard(row))">停用</el-button></template></el-table-column>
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
  </section>
</template>

<style scoped>
.billing-page { display: grid; gap: var(--spacing-5); }
.page-header { display: flex; align-items: flex-end; justify-content: space-between; gap: var(--spacing-4); }
.page-actions { display: flex; align-items: center; justify-content: flex-end; gap: var(--spacing-2); flex-wrap: wrap; }
.page-actions :deep(.el-button) { min-height: 40px; }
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
