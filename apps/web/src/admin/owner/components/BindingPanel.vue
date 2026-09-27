<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  createBinding,
  listOwnerAccounts,
  listUnitBindings,
  listUnits,
  terminateBinding,
  updateBinding,
  type BindingResponse,
  type OwnerAccountResponse,
  type UnitResponse,
} from '@property-agent/api-client'
import { useAuthStore } from '@/stores/auth'
import { errorMessage } from '@/shared/api/errors'

const auth = useAuthStore()
const canBind = auth.hasAnyRole(['ROLE-001', 'ROLE-002'])

/** 责任人变更历史（时间线视图，P003-M2-2 Review #5）。 */
const primaryHistory = computed(() =>
  [...bindings.value]
    .filter((b) => b.isPrimaryPayer)
    .sort((a, b) => a.effectiveFrom.localeCompare(b.effectiveFrom)),
)

const units = ref<UnitResponse[]>([])
const unitTotal = ref(0)
const unitPage = ref(1)
const unitQuery = ref('')
const unitLoading = ref(false)
const selectedUnit = ref<UnitResponse | null>(null)

const bindings = ref<BindingResponse[]>([])
const bindingLoading = ref(false)

const accounts = ref<OwnerAccountResponse[]>([])
const accountLoading = ref(false)
const bindVisible = ref(false)
const bindForm = ref({ ownerAccountId: '', isPrimaryPayer: false })
const bindingSubmit = ref(false)

const terminateVisible = ref(false)
const terminateForm = ref({ effectiveTo: '', reason: '' })
const terminateTarget = ref<BindingResponse | null>(null)
const terminateSubmit = ref(false)

async function loadUnits() {
  unitLoading.value = true
  try {
    const { data } = await listUnits({
      query: {
        keyword: unitQuery.value || undefined,
        offset: (unitPage.value - 1) * 10,
        limit: 10,
      },
    })
    units.value = data?.items ?? []
    unitTotal.value = data?.total ?? 0
  } catch (err) {
    ElMessage.error(errorMessage(err, '加载房屋列表失败'))
  } finally {
    unitLoading.value = false
  }
}

async function loadBindings() {
  if (!selectedUnit.value) {
    bindings.value = []
    return
  }
  bindingLoading.value = true
  try {
    const { data } = await listUnitBindings({ path: { unitId: selectedUnit.value.id } })
    bindings.value = data ?? []
  } catch (err) {
    ElMessage.error(errorMessage(err, '加载绑定关系失败'))
  } finally {
    bindingLoading.value = false
  }
}

async function loadAccounts() {
  accountLoading.value = true
  try {
    const { data } = await listOwnerAccounts({ query: { offset: 0, limit: 100 } })
    accounts.value = data?.items ?? []
  } catch (err) {
    ElMessage.error(errorMessage(err, '加载业主账号失败'))
  } finally {
    accountLoading.value = false
  }
}

function openBind() {
  if (!selectedUnit.value) return
  bindForm.value = { ownerAccountId: '', isPrimaryPayer: false }
  bindVisible.value = true
}

async function submitBind() {
  if (!selectedUnit.value || !bindForm.value.ownerAccountId) {
    ElMessage.warning('请选择业主账号')
    return
  }
  bindingSubmit.value = true
  try {
    await createBinding({
      path: { unitId: selectedUnit.value.id },
      body: {
        ownerAccountId: bindForm.value.ownerAccountId,
        isPrimaryPayer: bindForm.value.isPrimaryPayer,
      },
    })
    ElMessage.success('绑定成功')
    bindVisible.value = false
    await loadBindings()
  } catch (err) {
    ElMessage.error(errorMessage(err, '绑定失败'))
  } finally {
    bindingSubmit.value = false
  }
}

async function confirmMakePrimary(binding: BindingResponse) {
  await ElMessageBox.confirm(
    `将「${binding.ownerName || binding.ownerAccountId}」设为该房屋的主要缴费责任人？原责任人将自动结束。`,
    '切换责任人',
    { type: 'warning' },
  )
  try {
    await updateBinding({
      path: { bindingId: binding.id },
      body: { isPrimaryPayer: true },
    })
    ElMessage.success('责任人已切换')
    await loadBindings()
  } catch (err) {
    ElMessage.error(errorMessage(err, '切换失败，请重试'))
  }
}

async function confirmCancelPrimary(binding: BindingResponse) {
  try {
    await updateBinding({
      path: { bindingId: binding.id },
      body: { isPrimaryPayer: false },
    })
    ElMessage.success('已取消责任人')
    await loadBindings()
  } catch (err) {
    ElMessage.error(errorMessage(err, '操作失败，请重试'))
  }
}

function openTerminate(binding: BindingResponse) {
  terminateTarget.value = binding
  terminateForm.value = { effectiveTo: '', reason: '' }
  terminateVisible.value = true
}

async function submitTerminate() {
  if (!terminateTarget.value || !terminateForm.value.effectiveTo) {
    ElMessage.warning('请选择失效日期')
    return
  }
  terminateSubmit.value = true
  try {
    await terminateBinding({
      path: { bindingId: terminateTarget.value.id },
      body: {
        effectiveTo: terminateForm.value.effectiveTo,
        reason: terminateForm.value.reason || undefined,
      },
    })
    ElMessage.success('绑定已终止，历史保留')
    terminateVisible.value = false
    await loadBindings()
  } catch (err) {
    ElMessage.error(errorMessage(err, '终止失败，请重试'))
  } finally {
    terminateSubmit.value = false
  }
}

const isEffective = (b: BindingResponse) => !b.effectiveTo

watch(unitPage, loadUnits)

onMounted(() => {
  loadUnits()
  loadAccounts()
})
</script>

<template>
  <section class="binding-section">
    <div class="section-header">
      <div class="section-heading">
        <span class="section-kicker">关系与责任</span>
        <h2 class="section-title">房屋绑定</h2>
      </div>
    </div>

    <div class="unit-picker">
      <el-input
        v-model="unitQuery"
        placeholder="按房屋编号搜索"
        clearable
        class="unit-search"
        @keyup.enter="unitPage = 1; loadUnits()"
        @clear="unitPage = 1; loadUnits()"
      />
      <el-select
        v-model="selectedUnit"
        :loading="unitLoading"
        filterable
        placeholder="选择房屋查看绑定关系"
        class="unit-select"
        @change="loadBindings"
      >
        <el-option v-for="u in units" :key="u.id" :label="u.name" :value="u" />
      </el-select>
      <el-pagination
        v-if="unitTotal > 10"
        v-model:current-page="unitPage"
        :page-size="10"
        :total="unitTotal"
        layout="prev, pager, next"
        small
      />
    </div>

    <template v-if="selectedUnit">
      <div class="bind-toolbar">
        <div class="unit-context">
          <span class="field-label">当前房屋</span>
          <strong class="unit-label">{{ selectedUnit.name }}</strong>
        </div>
        <el-button v-if="canBind" size="small" type="primary" @click="openBind">绑定业主账号</el-button>
      </div>

      <el-table v-loading="bindingLoading" :data="bindings" border stripe size="small" class="binding-table">
        <el-table-column label="业主" min-width="120">
          <template #default="{ row }">{{ row.ownerName || row.ownerAccountId }}</template>
        </el-table-column>
        <el-table-column label="责任人" width="140">
          <template #default="{ row }">
            <el-tag v-if="row.isPrimaryPayer" type="danger" size="small">主要缴费责任人</el-tag>
            <span v-else class="muted">—</span>
          </template>
        </el-table-column>
        <el-table-column label="生效日期" width="110">
          <template #default="{ row }">{{ row.effectiveFrom }}</template>
        </el-table-column>
        <el-table-column label="失效日期" width="110">
          <template #default="{ row }">
            <el-tag v-if="isEffective(row as BindingResponse)" type="success" size="small">有效</el-tag>
            <span v-else class="muted">{{ row.effectiveTo }}</span>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="240" fixed="right">
          <template #default="{ row }">
            <template v-if="isEffective(row as BindingResponse) && canBind">
              <el-button v-if="!row.isPrimaryPayer" size="small" @click="confirmMakePrimary(row as BindingResponse)">
                设为责任人
              </el-button>
              <el-button v-else size="small" @click="confirmCancelPrimary(row as BindingResponse)">取消责任人</el-button>
              <el-button size="small" type="danger" plain @click="openTerminate(row as BindingResponse)">终止</el-button>
            </template>
            <span v-else class="muted">历史</span>
          </template>
        </el-table-column>
      </el-table>
      <el-empty v-if="!bindingLoading && bindings.length === 0" description="该房屋暂无绑定关系" :image-size="60" />

      <div v-if="primaryHistory.length > 0" class="history-section">
        <h4 class="history-title">责任人变更时间线</h4>
        <el-timeline class="history-timeline">
          <el-timeline-item
            v-for="(b, idx) in primaryHistory"
            :key="b.id"
            :timestamp="`${b.effectiveFrom}${b.effectiveTo ? ' ~ ' + b.effectiveTo : ' ~ 至今'}`"
            :type="idx === primaryHistory.length - 1 && isEffective(b as BindingResponse) ? 'danger' : 'primary'"
          >
            {{ b.ownerName || b.ownerAccountId }}
            <el-tag
              v-if="idx === primaryHistory.length - 1 && isEffective(b as BindingResponse)"
              type="danger"
              size="small"
              class="history-current"
            >
              当前责任人
            </el-tag>
          </el-timeline-item>
        </el-timeline>
      </div>
    </template>
    <el-empty v-else description="请先选择房屋" :image-size="60" />

    <el-dialog
      v-model="bindVisible"
      title="绑定业主账号"
      width="min(520px, calc(100vw - var(--spacing-8)))"
    >
      <el-form label-position="top">
        <el-form-item label="业主账号">
          <el-select
            v-model="bindForm.ownerAccountId"
            :loading="accountLoading"
            filterable
            placeholder="选择业主账号"
            class="form-control"
          >
            <el-option
              v-for="a in accounts"
              :key="a.id"
              :label="`${a.contactName ?? a.phone}（${a.phone}）`"
              :value="a.id"
            />
          </el-select>
        </el-form-item>
        <el-form-item label="设为责任人">
          <el-switch v-model="bindForm.isPrimaryPayer" />
          <span class="switch-hint">同一房屋同时仅一人（原责任人自动结束）</span>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="bindVisible = false">取消</el-button>
        <el-button type="primary" :loading="bindingSubmit" @click="submitBind">绑定</el-button>
      </template>
    </el-dialog>

    <el-dialog
      v-model="terminateVisible"
      title="终止绑定关系"
      width="min(520px, calc(100vw - var(--spacing-8)))"
    >
      <el-form label-position="top">
        <el-form-item label="失效日期">
          <el-date-picker
            v-model="terminateForm.effectiveTo"
            type="date"
            value-format="YYYY-MM-DD"
            class="form-control"
          />
        </el-form-item>
        <el-form-item label="原因">
          <el-input v-model="terminateForm.reason" maxlength="256" type="textarea" :rows="2" placeholder="选填" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="terminateVisible = false">取消</el-button>
        <el-button type="danger" :loading="terminateSubmit" @click="submitTerminate">确认终止</el-button>
      </template>
    </el-dialog>
  </section>
</template>

<style scoped>
.binding-section {
  border: 1px solid var(--color-border);
  border-radius: var(--radius-md);
  padding: var(--spacing-6);
  background: var(--color-surface);
  box-shadow: var(--shadow-sm);
}

.section-header {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--spacing-4);
  margin-bottom: var(--spacing-4);
}

.section-heading {
  min-width: 0;
}

.section-kicker {
  color: var(--color-ai-600);
  font-size: var(--font-size-secondary);
  font-weight: 800;
  letter-spacing: 0.02em;
}

.section-title {
  margin: var(--spacing-1) 0 0;
  color: var(--color-text-primary);
  font-size: var(--font-size-h2);
  line-height: var(--line-height-heading);
}

.unit-picker {
  display: flex;
  gap: var(--spacing-2);
  align-items: center;
  margin-bottom: var(--spacing-4);
  flex-wrap: wrap;
}

.unit-search {
  width: 220px;
}

.bind-toolbar {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: var(--spacing-4);
  margin-bottom: var(--spacing-4);
  flex-wrap: wrap;
}

.unit-context {
  display: flex;
  align-items: baseline;
  gap: var(--spacing-2);
  min-width: 0;
  flex-wrap: wrap;
}

.field-label {
  color: var(--color-text-secondary);
  font-size: var(--font-size-secondary);
  font-weight: 700;
}

.unit-label {
  min-width: 0;
  color: var(--color-text-primary);
  overflow-wrap: anywhere;
}

.muted {
  color: var(--color-text-secondary);
}

.switch-hint {
  margin-left: var(--spacing-2);
  color: var(--color-text-secondary);
  font-size: var(--font-size-secondary);
  line-height: var(--line-height-body);
}

.history-section {
  margin-top: var(--spacing-6);
  padding-top: var(--spacing-4);
  border-top: 1px dashed var(--color-border);
}

.history-title {
  margin: 0 0 var(--spacing-3);
  color: var(--color-text-primary);
  font-size: var(--font-size-h3);
  line-height: var(--line-height-heading);
}

.history-timeline {
  padding-left: var(--spacing-2);
}

.history-current {
  margin-left: var(--spacing-2);
}

.unit-select {
  width: 280px;
}

.form-control {
  width: 100%;
}

.binding-table {
  overflow-x: auto;
}

@media (max-width: 767px) {
  .binding-section {
    padding: var(--spacing-4);
  }

  .unit-picker,
  .bind-toolbar {
    align-items: stretch;
    flex-direction: column;
  }

  .unit-search,
  .unit-select,
  .bind-toolbar :deep(.el-button) {
    width: 100%;
  }

  .unit-context {
    align-items: flex-start;
    flex-direction: column;
    gap: var(--spacing-1);
  }

  .unit-picker :deep(.el-pagination) {
    align-self: center;
  }
}
</style>
