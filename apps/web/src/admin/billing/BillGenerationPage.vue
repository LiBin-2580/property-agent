<script setup lang="ts">
import { onMounted, reactive, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { generateBills, listUnits, previewBills, type BillPreviewRequest, type BillPreviewResponse, type UnitResponse } from '@property-agent/api-client'
import { errorMessage, hasProblemCode } from '@/shared/api/errors'
import { buildPreviewBody } from './billingLogic'

const form = reactive({ feeType: 'PROPERTY_FEE', periodStart: '', periodEnd: '', unitIds: [] as string[] })
const preview = ref<BillPreviewResponse | null>(null)
const units = ref<UnitResponse[]>([])
const loading = ref(false)
const generating = ref(false)
const generationSubmissionKey = ref('')

watch(form, () => {
  preview.value = null
  generationSubmissionKey.value = ''
}, { deep: true })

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
  if (loading.value || generating.value) return
  if (!form.periodStart || !form.periodEnd) { ElMessage.warning('请选择计费期间'); return }
  if (form.periodStart > form.periodEnd) { ElMessage.warning('开始日期不能晚于结束日期'); return }
  preview.value = null
  generationSubmissionKey.value = ''
  loading.value = true
  try {
    const body = buildPreviewBody({ feeType: form.feeType, periodStart: form.periodStart, periodEnd: form.periodEnd, unitIds: form.unitIds })
    const { data } = await previewBills({ body: body as BillPreviewRequest })
    preview.value = data || null
    if (data) generationSubmissionKey.value = globalThis.crypto.randomUUID()
  } catch (err) { ElMessage.error(errorMessage(err, '生成预览失败')) }
  finally { loading.value = false }
}

async function confirmGenerate() {
  if (generating.value) return
  if (!preview.value || preview.value.errorCount > 0) return
  if (Date.parse(preview.value.expiresAt) <= Date.now()) {
    ElMessage.error('账单预览已过期，请重新预览')
    preview.value = null
    generationSubmissionKey.value = ''
    return
  }
  if (!generationSubmissionKey.value) generationSubmissionKey.value = globalThis.crypto.randomUUID()
  const previewId = preview.value.previewId
  generating.value = true
  try {
    const { data } = await generateBills({ body: { previewId }, headers: { 'Idempotency-Key': generationSubmissionKey.value } })
    ElMessage.success(`已确认生成 ${data?.length || 0} 张账单`)
    preview.value = null
    generationSubmissionKey.value = ''
  } catch (err) {
    ElMessage.error(errorMessage(err, '确认生成失败，请重新预览'))
    if (hasProblemCode(err, ['BILL_GENERATION_CONFLICT', 'PREVIEW_EXPIRED'])) {
      preview.value = null
      generationSubmissionKey.value = ''
    }
  }
  finally { generating.value = false }
}
onMounted(() => loadUnits().catch(err => ElMessage.error(errorMessage(err, '加载房屋范围失败'))))
</script>

<template>
  <section class="generation-page">
    <header><h2>账单生成</h2><p>预览不形成正式应收，确认后才生成账单。</p></header>
    <el-card>
      <el-form :inline="true" :disabled="loading || generating">
        <el-form-item label="费用类型"><el-select v-model="form.feeType" class="generation-select" placeholder="请选择费用类型"><el-option label="物业费" value="PROPERTY_FEE" /><el-option label="停车费" value="PARKING_FEE" /></el-select></el-form-item>
        <el-form-item label="房屋范围"><el-select v-model="form.unitIds" class="generation-select is-wide" multiple collapse-tags collapse-tags-tooltip clearable placeholder="全部房屋"><el-option v-for="unit in units" :key="unit.id" :label="`${unit.buildingName || ''}${unit.buildingName ? ' / ' : ''}${unit.name}`" :value="unit.id" /></el-select></el-form-item>
        <el-form-item label="开始日期"><el-date-picker v-model="form.periodStart" value-format="YYYY-MM-DD" /></el-form-item><el-form-item label="结束日期"><el-date-picker v-model="form.periodEnd" value-format="YYYY-MM-DD" /></el-form-item>
        <el-form-item><el-button type="primary" :loading="loading" :disabled="loading || generating" @click="createPreview">生成预览</el-button></el-form-item>
      </el-form>
    </el-card>
    <template v-if="preview">
      <div class="summary"><el-card><b>{{ preview.summary?.unitCount || 0 }}</b><span>房屋</span></el-card><el-card><b>{{ preview.summary?.totalAmount || '0' }}</b><span>总金额</span></el-card><el-card><b>{{ preview.errorCount }}</b><span>异常项</span></el-card></div>
      <el-alert v-if="preview.errorCount" title="存在异常房屋，修正后请重新预览；异常项不会形成草稿账单。" type="warning" :closable="false" />
      <el-table :data="preview.items" border><el-table-column prop="unitName" label="房屋" /><el-table-column prop="basis" label="计算依据" min-width="240" /><el-table-column prop="amount" label="金额" /><el-table-column label="结果"><template #default="{row}"><el-tag :type="row.ok?'success':'danger'">{{ row.ok?'可生成':row.errorCode }}</el-tag></template></el-table-column><el-table-column prop="errorMessage" label="异常说明" min-width="220" /></el-table>
      <el-button type="primary" :disabled="preview.errorCount > 0 || generating" :loading="generating" @click="confirmGenerate">确认生成正式账单</el-button>
    </template>
  </section>
</template>
<style scoped>
.generation-page { display: grid; gap: var(--spacing-4); }
header h2 { margin: 0; color: var(--color-text-primary); font-size: var(--font-size-h2); line-height: var(--line-height-h2); }
header p { margin: var(--spacing-2) 0 0; color: var(--color-text-secondary); }
.summary { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: var(--spacing-2); }
.summary :deep(.el-card__body) { display: flex; justify-content: space-between; align-items: center; }
.summary b { color: var(--color-text-primary); font-size: var(--font-size-h2); line-height: var(--line-height-h2); }

.generation-select {
  width: 190px;
  min-width: 190px;
}

.generation-select.is-wide {
  width: 260px;
  min-width: 260px;
}

@media (max-width: 767px) {
  .generation-page :deep(.el-form--inline .el-form-item) {
    display: flex;
    width: 100%;
    margin-right: 0;
  }

  .generation-page :deep(.el-form--inline .el-form-item__content) {
    min-width: 0;
    flex: 1;
  }

  .generation-select,
  .generation-select.is-wide {
    width: 100%;
    min-width: 0;
  }
}
</style>
