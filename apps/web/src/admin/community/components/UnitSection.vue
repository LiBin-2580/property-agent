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
import { errorMessage } from '@/shared/api/errors'

const auth = useAuthStore()
const canEdit = auth.hasAnyRole(['ROLE-001'])

/** 楼栋-房屋树节点（树形维护，P003-M2-2 Review #2）。 */
interface UnitTreeNode {
  id: string
  type: 'building' | 'unit'
  label: string
  building?: BuildingResponse
  unit?: UnitResponse
  children?: UnitTreeNode[]
  /** 楼栋节点房屋是否已加载（node-expand 懒加载，搜索模式预置）。 */
  loaded?: boolean
}

const loading = ref(false)
const searching = ref(false)
const treeData = ref<UnitTreeNode[]>([])
const keyword = ref('')
const expandedKeys = ref<string[]>([])

const dialogVisible = ref(false)
const editing = ref<UnitResponse | null>(null)
const form = reactive({ buildingId: '', name: '', area: undefined as number | undefined, remark: '' })
const submitting = ref(false)

function toUnitNode(unit: UnitResponse): UnitTreeNode {
  return {
    id: unit.id,
    type: 'unit',
    label: unit.name,
    unit,
  }
}

/** 非搜索模式：楼栋为父节点，房屋按需懒加载。 */
async function loadTree() {
  loading.value = true
  try {
    const { data } = await listBuildings()
    treeData.value = (data ?? []).map((b) => ({
      id: b.id,
      type: 'building',
      label: b.name,
      building: b,
      children: [],
    }))
  } catch (err) {
    ElMessage.error(errorMessage(err, '加载楼栋列表失败'))
  } finally {
    loading.value = false
  }
}

/** 展开楼栋节点时懒加载该楼栋房屋（单栋 ≤100 户，契约 limit 上限 100）。 */
async function onNodeExpand(node: UnitTreeNode) {
  if (node.type !== 'building' || node.loaded || searching.value) return
  node.loaded = true
  try {
    const { data } = await listUnits({ query: { buildingId: node.id, offset: 0, limit: 100 } })
    node.children = (data?.items ?? []).map(toUnitNode)
    treeData.value = [...treeData.value]
  } catch (err) {
    node.loaded = false
    ElMessage.error(errorMessage(err, '加载房屋列表失败'))
  }
}

/** 搜索模式：循环分页拉满命中房屋（小区 ≤500 户，≤5 次请求），按楼栋分组挂树。 */
async function search() {
  if (!keyword.value.trim()) {
    searching.value = false
    expandedKeys.value = []
    await loadTree()
    return
  }
  searching.value = true
  loading.value = true
  try {
    const hits: UnitResponse[] = []
    let offset = 0
    let total = Infinity
    while (offset < total) {
      const { data } = await listUnits({
        query: { keyword: keyword.value.trim(), offset, limit: 100 },
      })
      if (!data) break
      hits.push(...data.items)
      total = data.total
      offset += data.items.length
      if (data.items.length === 0) break
    }
    const byBuilding = new Map<string, UnitResponse[]>()
    for (const unit of hits) {
      const list = byBuilding.get(unit.buildingId) ?? []
      list.push(unit)
      byBuilding.set(unit.buildingId, list)
    }
    const buildings = treeData.value.map((n) => n.building).filter((b): b is BuildingResponse => !!b)
    treeData.value = [...byBuilding.entries()].map(([buildingId, units]) => {
      const building = buildings.find((b) => b.id === buildingId)
      return {
        id: buildingId,
        type: 'building',
        label: building?.name ?? units[0]?.buildingName ?? buildingId,
        building,
        loaded: true,
        children: units.map(toUnitNode),
      }
    })
    if (treeData.value.length > 0) {
      expandedKeys.value = treeData.value.map((n) => n.id)
    }
  } catch (err) {
    ElMessage.error(errorMessage(err, '搜索房屋失败'))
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
    if (searching.value) {
      await search()
    } else {
      await loadTree()
    }
  } catch (err) {
    ElMessage.error(errorMessage(err, editing.value ? '更新房屋失败' : '创建房屋失败'))
  } finally {
    submitting.value = false
  }
}

onMounted(loadTree)
</script>

<template>
  <div class="unit-section">
    <div class="section-header">
      <div class="section-heading">
        <span class="section-kicker">空间结构</span>
        <h2 class="section-title">房屋（楼栋-房屋树）</h2>
      </div>
      <div class="header-actions">
        <el-input
          v-model="keyword"
          placeholder="房屋编号关键字"
          clearable
          class="filter-item unit-search"
          @keyup.enter="search()"
          @clear="search()"
        />
        <el-button :loading="loading" @click="search()">搜索</el-button>
        <el-button v-if="canEdit" type="primary" @click="openCreate">新建房屋</el-button>
      </div>
    </div>

    <el-tree
      v-loading="loading"
      :data="treeData"
      :props="{ children: 'children', label: 'label' }"
      :expand-on-click-node="false"
      node-key="id"
      class="unit-tree"
      @node-expand="onNodeExpand"
    >
      <template #default="{ data: node }">
        <div class="tree-node" :class="`tree-node-${node.type}`">
          <template v-if="node.type === 'building'">
            <span class="node-label">{{ node.label }}</span>
            <span v-if="node.building?.code" class="node-meta">{{ node.building.code }}</span>
            <span v-if="node.children?.length" class="node-meta">{{ node.children.length }} 户</span>
          </template>
          <template v-else>
            <span class="node-label">{{ node.label }}</span>
            <span class="node-meta">{{ node.unit?.area }} ㎡</span>
            <span v-if="node.unit?.remark" class="node-meta muted">{{ node.unit.remark }}</span>
            <el-button
              v-if="canEdit"
              size="small"
              text
              type="primary"
              @click.stop="openEdit(node.unit!)"
            >
              编辑
            </el-button>
          </template>
        </div>
      </template>
    </el-tree>
    <el-empty
      v-if="!loading && treeData.length === 0"
      :description="searching ? '未找到匹配的房屋' : '暂无房屋'"
      :image-size="60"
    />

    <el-dialog
      v-model="dialogVisible"
      :title="editing ? '编辑房屋' : '新建房屋'"
      width="min(520px, calc(100vw - var(--spacing-8)))"
    >
      <el-form label-position="top">
        <el-form-item label="所属楼栋">
          <el-select
            v-model="form.buildingId"
            :disabled="!!editing"
            placeholder="选择楼栋"
            class="form-control"
          >
            <el-option
              v-for="b in treeData"
              :key="b.id"
              :label="b.label"
              :value="b.id"
            />
          </el-select>
        </el-form-item>
        <el-form-item label="房屋编号">
          <el-input v-model="form.name" maxlength="64" placeholder="如：1-101（Community 内唯一）" />
        </el-form-item>
        <el-form-item label="面积（㎡）">
          <el-input-number
            v-model="form.area"
            :min="0.01"
            :precision="2"
            :step="1"
            class="form-control"
          />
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
  border-radius: var(--radius-md);
  padding: var(--spacing-6);
  background: var(--color-surface);
  box-shadow: var(--shadow-sm);
}

.section-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: var(--spacing-4);
  gap: var(--spacing-4);
  flex-wrap: wrap;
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

.header-actions {
  display: flex;
  gap: var(--spacing-2);
  align-items: center;
  flex-wrap: wrap;
  justify-content: flex-end;
}

.filter-item {
  width: 220px;
}

.form-control {
  width: 100%;
}

.unit-tree {
  background: transparent;
}

.unit-tree :deep(.el-tree-node__content) {
  min-height: var(--touch-target-default);
  padding: var(--spacing-2) var(--spacing-3);
  border-radius: var(--radius-sm);
}

.unit-tree :deep(.el-tree-node__content:hover) {
  background: var(--color-brand-50);
}

.tree-node {
  display: flex;
  align-items: center;
  gap: var(--spacing-2);
  width: 100%;
  min-width: 0;
  flex-wrap: wrap;
}

.tree-node-unit {
  padding-right: var(--spacing-2);
}

.node-label {
  min-width: 0;
  max-width: min(320px, 45vw);
  overflow-wrap: anywhere;
  color: var(--color-text-primary);
  font-weight: 500;
}

.node-meta {
  color: var(--color-text-secondary);
  font-size: var(--font-size-secondary);
}

.node-meta.muted {
  max-width: min(220px, 35vw);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

@media (max-width: 767px) {
  .unit-section {
    padding: var(--spacing-4);
  }

  .section-header {
    align-items: stretch;
    flex-direction: column;
  }

  .header-actions {
    align-items: stretch;
    flex-direction: column;
  }

  .filter-item,
  .header-actions :deep(.el-button) {
    width: 100%;
  }

  .node-label {
    max-width: 100%;
  }

  .node-meta.muted {
    max-width: 100%;
  }
}
</style>
