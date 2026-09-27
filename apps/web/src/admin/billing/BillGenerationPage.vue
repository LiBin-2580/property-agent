<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { generateBills, listUnits, previewBills, type BillPreviewRequest, type BillPreviewResponse, type UnitResponse } from '@property-agent/api-client'
import { errorMessage } from '@/shared/api/errors'
import { buildPreviewBody } from './billingLogic'

const form = reactive({ feeType: 'PROPERTY_FEE', periodStart: '', periodEnd: '', unitIds: [] as string[] })
const preview = ref<BillPreviewResponse | null>(null)
const units = ref<UnitResponse[]>([])
const loading = ref(false)
const generating = ref(false)

async function loadUnits() {
  const loaded: UnitResponse[] = []
  for (let offset = 0; ; offset += 100) {
    const { data } = await listUnits({ query: { offset, limit: 100 } })
    if (!data) break
    loaded.push(...data.items)
    if (loaded.length >= data.total || data.items.length === 0) break
  }
  units.value = loaded
}

async function createPreview() {
  if (!form.periodStart || !form.periodEnd) { ElMessage.warning('请选择计费期间'); return }
  loading.value = true
  try {
    const body = buildPreviewBody({ feeType: form.feeType, periodStart: form.periodStart, periodEnd: form.periodEnd, unitIds: form.unitIds })
    const { data } = await previewBills({ body: body as BillPreviewRequest })
    preview.value = data || null
  } catch (err) { ElMessage.error(errorMessage(err, '生成预览失败')) }
  finally { loading.value = false }
}

async function confirmGenerate() {
  if (!preview.value || preview.value.errorCount > 0) return
  generating.value = true
  try {
    const { data } = await generateBills({ body: { previewId: preview.value.previewId }, headers: { 'Idempotency-Key': globalThis.crypto.randomUUID() } })
    ElMessage.success(`已确认生成 ${data?.length || 0} 张账单`)
    preview.value = null
  } catch (err) { ElMessage.error(errorMessage(err, '确认生成失败，请重新预览')) }
  finally { generating.value = false }
}
onMounted(() => loadUnits().catch(err => ElMessage.error(errorMessage(err, '加载房屋范围失败'))))
</script>

<template>
  <section class="generation-page">
    <header class="page-heading">
      <div>
        <span class="page-kicker">财务运营</span>
        <h1>账单生成</h1>
        <p>预览不形成正式应收，确认后才生成账单。</p>
      </div>
    </header>
    <el-card class="generation-card" shadow="never">
      <el-form class="generation-form" label-position="top">
        <el-form-item label="费用类型" class="field-type">
          <el-select v-model="form.feeType"><el-option label="物业费" value="PROPERTY_FEE" /><el-option label="停车费" value="PARKING_FEE" /></el-select>
        </el-form-item>
        <el-form-item label="房屋范围" class="field-units">
          <el-select v-model="form.unitIds" multiple collapse-tags collapse-tags-tooltip clearable placeholder="全部房屋">
            <el-option v-for="unit in units" :key="unit.id" :label="`${unit.buildingName || ''}${unit.buildingName ? ' / ' : ''}${unit.name}`" :value="unit.id" />
          </el-select>
        </el-form-item>
        <el-form-item label="开始日期" class="field-date"><el-date-picker v-model="form.periodStart" value-format="YYYY-MM-DD" /></el-form-item>
        <el-form-item label="结束日期" class="field-date"><el-date-picker v-model="form.periodEnd" value-format="YYYY-MM-DD" /></el-form-item>
        <el-form-item class="generate-action"><el-button type="primary" :loading="loading" @click="createPreview">生成预览</el-button></el-form-item>
      </el-form>
    </el-card>
    <template v-if="preview">
      <section class="preview-section" aria-labelledby="preview-heading">
        <div class="section-heading">
          <div>
            <span class="section-kicker">生成前检查</span>
            <h2 id="preview-heading">预览结果</h2>
          </div>
          <span class="section-note">确认前不会形成正式账单</span>
        </div>
        <div class="summary">
          <el-card class="summary-card" shadow="never"><span class="summary-label">房屋</span><strong>{{ preview.summary?.unitCount || 0 }}</strong></el-card>
          <el-card class="summary-card" shadow="never"><span class="summary-label">总金额</span><strong>{{ preview.summary?.totalAmount || '0' }}</strong></el-card>
          <el-card class="summary-card summary-card-warning" shadow="never"><span class="summary-label">异常项</span><strong>{{ preview.errorCount }}</strong></el-card>
        </div>
      </section>
      <el-alert v-if="preview.errorCount" title="存在异常房屋，修正后请重新预览；异常项不会形成草稿账单。" type="warning" :closable="false" />
      <div class="table-wrap">
        <el-table :data="preview.items" border stripe>
          <el-table-column prop="unitName" label="房屋" />
          <el-table-column prop="basis" label="计算依据" min-width="240" />
          <el-table-column prop="amount" label="金额" />
          <el-table-column label="结果">
            <template #default="{row}"><el-tag :type="row.ok ? 'success' : 'danger'" size="small">{{ row.ok ? '可生成' : row.errorCode }}</el-tag></template>
          </el-table-column>
          <el-table-column prop="errorMessage" label="异常说明" min-width="220" />
        </el-table>
      </div>
      <div class="preview-actions">
        <el-button type="primary" :disabled="preview.errorCount > 0" :loading="generating" @click="confirmGenerate">确认生成正式账单</el-button>
      </div>
    </template>
  </section>
</template>

<style scoped>
.generation-page {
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

.page-kicker,
.section-kicker {
  color: var(--color-brand-600);
  font-size: var(--font-size-secondary);
  font-weight: 800;
}

.generation-card {
  border: 1px solid var(--color-border);
  border-radius: var(--radius-md);
  background: var(--color-surface);
}

.generation-form {
  display: grid;
  grid-template-columns: minmax(9rem, 0.8fr) minmax(16rem, 1.5fr) minmax(10rem, 1fr) minmax(10rem, 1fr) auto;
  align-items: end;
  gap: var(--spacing-4);
}

.generation-form :deep(.el-form-item) {
  min-width: 0;
  margin-bottom: 0;
}

.generation-form :deep(.el-select),
.generation-form :deep(.el-date-editor) {
  width: 100%;
}

.generation-form :deep(.el-form-item__content) {
  min-width: 0;
}

.generate-action {
  white-space: nowrap;
}

.preview-section {
  display: flex;
  flex-direction: column;
  gap: var(--spacing-4);
}

.section-heading {
  display: flex;
  justify-content: space-between;
  align-items: flex-end;
  gap: var(--spacing-4);
}

.section-heading h2 {
  margin: var(--spacing-1) 0 0;
  color: var(--color-text-primary);
  font-size: var(--font-size-h2);
  line-height: var(--line-height-heading);
}

.section-note {
  color: var(--color-text-secondary);
  font-size: var(--font-size-secondary);
}

.summary {
  display: grid;
  grid-template-columns: repeat(3, 1fr);
  gap: var(--spacing-4);
}

.summary-card {
  border: 1px solid var(--color-border);
  border-radius: var(--radius-md);
  background: var(--color-surface);
}

.summary-card :deep(.el-card__body) {
  display: flex;
  flex-direction: column;
  gap: var(--spacing-2);
  min-height: var(--spacing-10);
  justify-content: center;
}

.summary-label {
  color: var(--color-text-secondary);
  font-size: var(--font-size-secondary);
}

.summary-card strong {
  color: var(--color-text-primary);
  font-size: var(--font-size-h2);
  line-height: var(--line-height-heading);
}

.summary-card-warning {
  border-color: var(--color-warning);
  background: var(--color-warning-soft);
}

.summary-card-warning strong {
  color: var(--color-warning-text);
}

.table-wrap {
  min-width: 0;
  overflow-x: auto;
}

.preview-actions {
  display: flex;
  justify-content: flex-end;
}

@media (max-width: 1279px) {
  .generation-form {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }

  .field-units {
    grid-column: span 2;
  }
}

@media (max-width: 767px) {
  .generation-page {
    gap: var(--spacing-4);
  }

  .page-heading h1 {
    font-size: var(--font-size-h2);
  }

  .generation-form {
    grid-template-columns: 1fr;
    gap: var(--spacing-3);
  }

  .field-units {
    grid-column: auto;
  }

  .section-heading {
    align-items: flex-start;
    flex-direction: column;
    gap: var(--spacing-2);
  }

  .summary {
    grid-template-columns: 1fr;
  }

  .preview-actions {
    justify-content: stretch;
  }

  .preview-actions .el-button {
    width: 100%;
  }
}
</style>
