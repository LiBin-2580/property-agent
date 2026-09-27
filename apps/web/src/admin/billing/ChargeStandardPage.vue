<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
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
import { errorMessage } from '@/shared/api/errors'

const auth = useAuthStore()
const canEdit = auth.hasAnyRole(['ROLE-003'])
const canDisable = auth.hasAnyRole(['ROLE-001'])
const loading = ref(false)
const items = ref<ChargeStandardResponse[]>([])
const total = ref(0)
const page = ref(1)
const query = reactive({ feeType: '', status: '', limit: 20 })
const dialog = ref(false)
const editing = ref<ChargeStandardResponse | null>(null)
const saving = ref(false)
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

async function load() {
  loading.value = true
  try {
    const { data } = await listChargeStandards({ query: {
      feeType: (query.feeType || undefined) as FeeType | undefined,
      status: (query.status || undefined) as ChargeStandardStatus | undefined,
      offset: (page.value - 1) * query.limit,
      limit: query.limit,
    } })
    if (data) { items.value = data.items; total.value = data.total }
  } catch (err) { ElMessage.error(errorMessage(err, '加载收费标准失败')) }
  finally { loading.value = false }
}

function openCreate() {
  editing.value = null
  Object.assign(form, { name: '', feeType: 'PROPERTY_FEE', unitPrice: null, billingPeriod: 'MONTH', effectiveFrom: '', effectiveTo: '' })
  dialog.value = true
}

function openEdit(row: ChargeStandardResponse) {
  editing.value = row
  Object.assign(form, { name: row.name, feeType: row.feeType, unitPrice: Number(row.unitPrice),
    billingPeriod: row.billingPeriod, effectiveFrom: row.effectiveFrom, effectiveTo: row.effectiveTo || '' })
  dialog.value = true
}

async function save() {
  if (!form.name.trim() || !form.unitPrice || !form.effectiveFrom) {
    ElMessage.warning('请填写名称、金额和生效日期')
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
  } catch (err) { ElMessage.error(errorMessage(err, '保存收费标准失败')) }
  finally { saving.value = false }
}

async function disable(row: ChargeStandardResponse) {
  try {
    await ElMessageBox.confirm(`确定停用「${row.name}」？已确认账单不会改变。`, '停用收费标准', { type: 'warning' })
    await disableChargeStandard({ path: { standardId: row.id }, headers: { 'If-Match': row.version || '0' } })
    ElMessage.success('已停用')
    await load()
  } catch (err) {
    if (err instanceof Error && err.name === 'CanceledError') return
    ElMessage.error(errorMessage(err, '停用失败'))
  }
}

const asStandard = (row: unknown) => row as ChargeStandardResponse

onMounted(load)
</script>

<template>
  <section class="billing-page">
    <header class="page-heading">
      <div>
        <span class="page-kicker">财务运营</span>
        <h1>收费标准</h1>
        <p>维护物业费单价与停车费周期固定金额。</p>
      </div>
    </header>
    <div class="page-toolbar">
      <div class="filters">
        <el-select v-model="query.feeType" clearable placeholder="全部费用" class="filter-item" @change="load">
          <el-option label="物业费" value="PROPERTY_FEE" />
          <el-option label="停车费" value="PARKING_FEE" />
        </el-select>
        <el-select v-model="query.status" clearable placeholder="全部状态" class="filter-item" @change="load">
          <el-option label="启用" value="ACTIVE" />
          <el-option label="停用" value="DISABLED" />
        </el-select>
        <el-button @click="load">刷新</el-button>
      </div>
      <el-button v-if="canEdit" type="primary" @click="openCreate">新建标准</el-button>
    </div>
    <div class="table-wrap">
      <el-table v-loading="loading" :data="items" border stripe>
        <el-table-column prop="name" label="名称" min-width="140" />
        <el-table-column prop="feeType" label="费用类型" width="110" />
        <el-table-column prop="unitPrice" label="金额" width="110" />
        <el-table-column prop="billingPeriod" label="周期" width="90" />
        <el-table-column label="生效期间" min-width="200">
          <template #default="{row}">{{ row.effectiveFrom }} 至 {{ row.effectiveTo || '长期' }}</template>
        </el-table-column>
        <el-table-column label="状态" width="90">
          <template #default="{row}">
            <el-tag :type="row.status === 'ACTIVE' ? 'success' : 'info'" size="small">
              {{ row.status === 'ACTIVE' ? '启用' : '停用' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="170" fixed="right">
          <template #default="{row}">
            <el-button v-if="canEdit" link type="primary" @click="openEdit(asStandard(row))">编辑</el-button>
            <el-button v-if="canDisable && row.status === 'ACTIVE'" link type="danger" @click="disable(asStandard(row))">停用</el-button>
          </template>
        </el-table-column>
      </el-table>
    </div>
    <el-pagination
      v-model:current-page="page"
      :page-size="query.limit"
      :total="total"
      layout="total, prev, pager, next"
      class="pager"
      @current-change="load"
    />
    <el-dialog
      v-model="dialog"
      :title="editing ? '编辑收费标准' : '新建收费标准'"
      width="min(560px, calc(100vw - var(--spacing-8)))"
    >
      <el-form class="standard-form" label-position="top">
        <el-form-item label="名称"><el-input v-model="form.name" maxlength="64" /></el-form-item>
        <el-form-item label="费用类型">
          <el-select v-model="form.feeType" :disabled="!!editing">
            <el-option label="物业费" value="PROPERTY_FEE" /><el-option label="停车费" value="PARKING_FEE" />
          </el-select>
        </el-form-item>
        <el-form-item label="金额"><el-input-number v-model="form.unitPrice" :min="0" :precision="2" :controls="false" /></el-form-item>
        <el-form-item label="收费周期">
          <el-select v-model="form.billingPeriod">
            <el-option label="月" value="MONTH" /><el-option label="季" value="QUARTER" /><el-option label="年" value="YEAR" />
          </el-select>
        </el-form-item>
        <el-form-item label="生效日期"><el-date-picker v-model="form.effectiveFrom" value-format="YYYY-MM-DD" :disabled="!!editing" /></el-form-item>
        <el-form-item label="结束日期"><el-date-picker v-model="form.effectiveTo" value-format="YYYY-MM-DD" clearable /></el-form-item>
        <el-alert v-if="overlapWarning" :title="overlapWarning" type="warning" :closable="false" />
      </el-form><template #footer><el-button @click="dialog=false">取消</el-button><el-button type="primary" :loading="saving" @click="save">保存</el-button></template>
    </el-dialog>
  </section>
</template>

<style scoped>
.billing-page {
  display: flex;
  flex-direction: column;
  gap: var(--spacing-6);
}

.page-heading h1 {
  margin: var(--spacing-1) 0 0;
  color: var(--color-text-primary);
  font-size: var(--font-size-h1);
  line-height: var(--line-height-heading);
}

.page-heading p {
  margin: var(--spacing-2) 0 0;
  color: var(--color-text-secondary);
}

.page-kicker {
  color: var(--color-brand-600);
  font-size: var(--font-size-secondary);
  font-weight: 800;
}

.page-toolbar {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: var(--spacing-4);
  padding: var(--spacing-4);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-md);
  background: var(--color-surface);
}

.filters {
  display: flex;
  flex-wrap: wrap;
  gap: var(--spacing-2);
}

.filter-item {
  width: 160px;
}

.table-wrap {
  min-width: 0;
  overflow-x: auto;
}

.pager {
  justify-content: flex-end;
}

.standard-form :deep(.el-select),
.standard-form :deep(.el-input-number),
.standard-form :deep(.el-date-editor) {
  width: 100%;
}

@media (max-width: 767px) {
  .billing-page {
    gap: var(--spacing-4);
  }

  .page-heading h1 {
    font-size: var(--font-size-h2);
  }

  .page-toolbar,
  .filters {
    align-items: stretch;
    flex-direction: column;
  }

  .filter-item,
  .page-toolbar > .el-button {
    width: 100%;
  }

  .pager {
    justify-content: center;
  }

}
</style>
