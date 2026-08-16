<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import {
  createUnit,
  listBuildings,
  listUnits,
  updateUnit,
  type BuildingResponse,
  type UnitResponse,
} from '@property-agent/api-client'
import { useAuthStore } from '@/stores/auth'

const auth = useAuthStore()
const canEdit = auth.hasAnyRole(['ROLE-001'])

const loading = ref(false)
const items = ref<UnitResponse[]>([])
const total = ref(0)
const buildings = ref<BuildingResponse[]>([])
const query = reactive({
  buildingId: undefined as string | undefined,
  keyword: '',
  offset: 0,
  limit: 20,
})
const page = ref(1)

const dialogVisible = ref(false)
const editing = ref<UnitResponse | null>(null)
const form = reactive({ buildingId: '', name: '', area: undefined as number | undefined, remark: '' })
const submitting = ref(false)

async function loadBuildings() {
  const { data } = await listBuildings()
  buildings.value = data ?? []
}

async function load() {
  loading.value = true
  try {
    const { data } = await listUnits({
      query: {
        buildingId: query.buildingId,
        keyword: query.keyword || undefined,
        offset: (page.value - 1) * query.limit,
        limit: query.limit,
      },
    })
    if (data) {
      items.value = data.items
      total.value = data.total
    }
  } catch {
    ElMessage.error('加载房屋列表失败')
  } finally {
    loading.value = false
  }
}

function resetForm() {
  form.buildingId = ''
  form.name = ''
  form.area = undefined
  form.remark = ''
}

function openCreate() {
  editing.value = null
  resetForm()
  dialogVisible.value = true
}

function openEdit(unit: UnitResponse) {
  editing.value = unit
  form.buildingId = unit.buildingId
  form.name = unit.name
  form.area = unit.area
  form.remark = unit.remark ?? ''
  dialogVisible.value = true
}

async function submitForm() {
  if (!form.buildingId || !form.name || form.area === undefined) {
    ElMessage.warning('请完整填写楼栋、房屋编号与面积')
    return
  }
  submitting.value = true
  try {
    if (editing.value) {
      await updateUnit({
        path: { unitId: editing.value.id },
        body: { name: form.name, area: form.area, remark: form.remark || undefined },
      })
      ElMessage.success('房屋已更新')
    } else {
      await createUnit({
        body: { buildingId: form.buildingId, name: form.name, area: form.area, remark: form.remark || undefined },
      })
      ElMessage.success('房屋已创建')
    }
    dialogVisible.value = false
    await load()
  } catch {
    ElMessage.error(editing.value ? '更新失败，编号可能已存在或版本冲突' : '创建失败，编号可能已存在')
  } finally {
    submitting.value = false
  }
}

const asUnit = (row: unknown) => row as UnitResponse

onMounted(() => {
  loadBuildings()
  load()
})
</script>

<template>
  <div class="unit-section">
    <div class="section-header">
      <h3 class="section-title">房屋</h3>
      <div class="header-actions">
        <el-select
          v-model="query.buildingId"
          placeholder="全部楼栋"
          clearable
          class="filter-item"
          @change="page = 1; load()"
        >
          <el-option v-for="b in buildings" :key="b.id" :label="b.name" :value="b.id" />
        </el-select>
        <el-input
          v-model="query.keyword"
          placeholder="房屋编号关键字"
          clearable
          class="filter-item keyword"
          @keyup.enter="page = 1; load()"
          @clear="page = 1; load()"
        />
        <el-button @click="page = 1; load()">搜索</el-button>
        <el-button v-if="canEdit" type="primary" @click="openCreate">新建房屋</el-button>
      </div>
    </div>
    <el-table v-loading="loading" :data="items" border stripe size="small">
      <el-table-column prop="name" label="房屋编号" min-width="140" />
      <el-table-column prop="buildingName" label="楼栋" min-width="120">
        <template #default="{ row }">{{ row.buildingName || '—' }}</template>
      </el-table-column>
      <el-table-column prop="area" label="面积（㎡）" width="110" />
      <el-table-column prop="remark" label="备注" min-width="160">
        <template #default="{ row }">{{ row.remark || '—' }}</template>
      </el-table-column>
      <el-table-column v-if="canEdit" label="操作" width="90" fixed="right">
        <template #default="{ row }">
          <el-button size="small" @click="openEdit(asUnit(row))">编辑</el-button>
        </template>
      </el-table-column>
    </el-table>
    <el-empty v-if="!loading && items.length === 0" description="暂无房屋" :image-size="60" />
    <el-pagination
      v-if="total > 0"
      v-model:current-page="page"
      :page-size="query.limit"
      :total="total"
      layout="total, prev, pager, next"
      class="pager"
      @current-change="load"
    />

    <el-dialog v-model="dialogVisible" :title="editing ? '编辑房屋' : '新建房屋'" width="480px">
      <el-form label-width="100px">
        <el-form-item label="所属楼栋">
          <el-select v-model="form.buildingId" :disabled="!!editing" placeholder="选择楼栋" style="width: 100%">
            <el-option v-for="b in buildings" :key="b.id" :label="b.name" :value="b.id" />
          </el-select>
        </el-form-item>
        <el-form-item label="房屋编号">
          <el-input v-model="form.name" maxlength="64" placeholder="如：1-101（Community 内唯一）" />
        </el-form-item>
        <el-form-item label="面积（㎡）">
          <el-input-number v-model="form.area" :min="0.01" :precision="2" :step="1" style="width: 100%" />
        </el-form-item>
        <el-form-item label="备注">
          <el-input v-model="form.remark" maxlength="256" type="textarea" :rows="2" />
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
.unit-section {
  border: 1px solid var(--color-border);
  border-radius: var(--radius-lg);
  padding: var(--spacing-lg);
  background: var(--color-surface);
}

.section-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: var(--spacing-md);
  gap: var(--spacing-md);
  flex-wrap: wrap;
}

.section-title {
  margin: 0;
  font-size: var(--font-size-lg);
  font-weight: 600;
}

.header-actions {
  display: flex;
  gap: var(--spacing-sm);
  align-items: center;
}

.filter-item {
  width: 150px;
}

.filter-item.keyword {
  width: 180px;
}

.pager {
  margin-top: var(--spacing-md);
  justify-content: flex-end;
}
</style>