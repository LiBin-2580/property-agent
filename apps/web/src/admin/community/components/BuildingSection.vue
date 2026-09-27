<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import {
  createBuilding,
  listBuildings,
  updateBuilding,
  type BuildingResponse,
} from '@property-agent/api-client'
import { useAuthStore } from '@/stores/auth'
import { errorMessage } from '@/shared/api/errors'

const auth = useAuthStore()
const canEdit = auth.hasAnyRole(['ROLE-001'])

const loading = ref(false)
const items = ref<BuildingResponse[]>([])

const dialogVisible = ref(false)
const editing = ref<BuildingResponse | null>(null)
const form = reactive({ name: '', code: '' })
const submitting = ref(false)

async function load() {
  loading.value = true
  try {
    const { data } = await listBuildings()
    items.value = data ?? []
  } catch (err) {
    ElMessage.error(errorMessage(err, '加载楼栋列表失败'))
  } finally {
    loading.value = false
  }
}

function resetForm() {
  form.name = ''
  form.code = ''
}

function openCreate() {
  editing.value = null
  resetForm()
  dialogVisible.value = true
}

function openEdit(building: BuildingResponse) {
  editing.value = building
  form.name = building.name
  form.code = building.code ?? ''
  dialogVisible.value = true
}

async function submitForm() {
  submitting.value = true
  try {
    if (editing.value) {
      await updateBuilding({
        path: { buildingId: editing.value.id },
        body: { name: form.name, code: form.code || undefined },
      })
      ElMessage.success('楼栋已更新')
    } else {
      await createBuilding({ body: { name: form.name, code: form.code || undefined } })
      ElMessage.success('楼栋已创建')
    }
    dialogVisible.value = false
    await load()
  } catch (err) {
    ElMessage.error(errorMessage(err, editing.value ? '更新楼栋失败' : '创建楼栋失败'))
  } finally {
    submitting.value = false
  }
}

const asBuilding = (row: unknown) => row as BuildingResponse

onMounted(load)
</script>

<template>
  <div class="building-section">
    <div class="section-header">
      <div class="section-heading">
        <span class="section-kicker">空间结构</span>
        <h2 class="section-title">楼栋</h2>
      </div>
      <el-button v-if="canEdit" size="small" type="primary" @click="openCreate">新建楼栋</el-button>
    </div>
    <el-table v-loading="loading" :data="items" border stripe size="small" class="building-table">
      <el-table-column prop="name" label="楼栋名称" min-width="160" />
      <el-table-column prop="code" label="楼栋编码" min-width="120">
        <template #default="{ row }">{{ row.code || '—' }}</template>
      </el-table-column>
      <el-table-column v-if="canEdit" label="操作" width="90" fixed="right">
        <template #default="{ row }">
          <el-button size="small" @click="openEdit(asBuilding(row))">编辑</el-button>
        </template>
      </el-table-column>
    </el-table>
    <el-empty v-if="!loading && items.length === 0" description="暂无楼栋" :image-size="60" />

    <el-dialog
      v-model="dialogVisible"
      :title="editing ? '编辑楼栋' : '新建楼栋'"
      width="min(480px, calc(100vw - var(--spacing-8)))"
    >
      <el-form label-position="top">
        <el-form-item label="楼栋名称">
          <el-input v-model="form.name" maxlength="64" placeholder="如：1 号楼" />
        </el-form-item>
        <el-form-item label="楼栋编码">
          <el-input v-model="form.code" maxlength="32" placeholder="选填，如：B01" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="submitting" @click="submitForm">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.building-section {
  border: 1px solid var(--color-border);
  border-radius: var(--radius-md);
  padding: var(--spacing-6);
  background: var(--color-surface);
  box-shadow: var(--shadow-sm);
}

.section-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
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

.building-table {
  overflow-x: auto;
}

@media (max-width: 767px) {
  .building-section {
    padding: var(--spacing-4);
  }

  .section-header {
    align-items: stretch;
    flex-direction: column;
  }

  .section-header :deep(.el-button) {
    align-self: flex-start;
  }
}
</style>
