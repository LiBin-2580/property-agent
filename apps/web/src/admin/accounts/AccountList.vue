<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  createInternalAccount,
  disableInternalAccount,
  enableInternalAccount,
  listInternalAccounts,
  resetInternalPassword,
  updateInternalAccount,
  type AccountStatus,
  type InternalAccountResponse,
  type Role,
} from '@property-agent/api-client'

const ROLE_OPTIONS: { value: Role; label: string }[] = [
  { value: 'ROLE-001', label: '经理/管理员' },
  { value: 'ROLE-002', label: '客服人员' },
  { value: 'ROLE-003', label: '财务/收费' },
  { value: 'ROLE-004', label: '维修人员' },
]

const ROLE_LABEL: Record<string, string> = Object.fromEntries(
  ROLE_OPTIONS.map((o) => [o.value, o.label]),
)

const loading = ref(false)
const items = ref<InternalAccountResponse[]>([])
const total = ref(0)
const query = reactive({
  role: undefined as Role | undefined,
  status: undefined as AccountStatus | undefined,
  offset: 0,
  limit: 20,
})
const page = ref(1)

const dialogVisible = ref(false)
const editing = ref<InternalAccountResponse | null>(null)
const form = reactive({
  username: '',
  displayName: '',
  phone: '',
  password: '',
  roles: [] as Role[],
})
const submitting = ref(false)

async function load() {
  loading.value = true
  try {
    const { data } = await listInternalAccounts({
      query: {
        role: query.role,
        status: query.status,
        offset: (page.value - 1) * query.limit,
        limit: query.limit,
      },
    })
    if (data) {
      items.value = data.items
      total.value = data.total
    }
  } catch {
    ElMessage.error('加载账号列表失败')
  } finally {
    loading.value = false
  }
}

function resetForm() {
  form.username = ''
  form.displayName = ''
  form.phone = ''
  form.password = ''
  form.roles = []
}

function openCreate() {
  editing.value = null
  resetForm()
  dialogVisible.value = true
}

function openEdit(account: InternalAccountResponse) {
  editing.value = account
  form.username = account.username
  form.displayName = account.displayName
  form.phone = account.phone ?? ''
  form.password = ''
  form.roles = [...account.roles]
  dialogVisible.value = true
}

async function submitForm() {
  submitting.value = true
  try {
    if (editing.value) {
      await updateInternalAccount({
        path: { accountId: editing.value.id },
        body: {
          displayName: form.displayName,
          roles: form.roles,
          version: editing.value.version,
        },
      })
      ElMessage.success('账号已更新')
    } else {
      await createInternalAccount({
        body: {
          username: form.username,
          displayName: form.displayName,
          phone: form.phone || undefined,
          password: form.password,
          roles: form.roles,
        },
      })
      ElMessage.success('账号已创建')
    }
    dialogVisible.value = false
    await load()
  } catch {
    ElMessage.error(editing.value ? '更新失败，可能版本冲突，请刷新重试' : '创建失败，用户名可能已存在')
  } finally {
    submitting.value = false
  }
}

async function confirmDisable(account: InternalAccountResponse) {
  await ElMessageBox.confirm(`停用后「${account.displayName}」将立即退出登录，确定停用？`, '停用账号', {
    type: 'warning',
  })
  try {
    await disableInternalAccount({ path: { accountId: account.id } })
    ElMessage.success('已停用')
    await load()
  } catch {
    ElMessage.error('停用失败')
  }
}

async function confirmEnable(account: InternalAccountResponse) {
  try {
    await enableInternalAccount({ path: { accountId: account.id } })
    ElMessage.success('已启用')
    await load()
  } catch {
    ElMessage.error('启用失败')
  }
}

async function confirmReset(account: InternalAccountResponse) {
  const { value } = await ElMessageBox.prompt(
    `为「${account.displayName}」设置新密码（至少 8 位）`,
    '重置密码',
    { inputType: 'password', inputValidator: (v) => (v && v.length >= 8) || '密码至少 8 位' },
  )
  try {
    await resetInternalPassword({ path: { accountId: account.id }, body: { newPassword: value } })
    ElMessage.success('密码已重置，该账号其他会话已退出')
  } catch {
    ElMessage.error('重置失败')
  }
}

const asAccount = (row: unknown) => row as InternalAccountResponse

onMounted(load)
</script>

<template>
  <div class="account-page">
    <header class="page-heading">
      <div>
        <span class="page-kicker">基础管理</span>
        <h1>内部账号与角色</h1>
        <p>维护物业内部账号、角色和启停状态。</p>
      </div>
    </header>

    <div class="page-toolbar">
      <div class="filters">
        <el-select v-model="query.role" placeholder="全部角色" clearable class="filter-item" @change="load">
          <el-option v-for="o in ROLE_OPTIONS" :key="o.value" :label="o.label" :value="o.value" />
        </el-select>
        <el-select v-model="query.status" placeholder="全部状态" clearable class="filter-item" @change="load">
          <el-option label="正常" value="ACTIVE" />
          <el-option label="停用" value="DISABLED" />
        </el-select>
      </div>
      <el-button type="primary" @click="openCreate">新建账号</el-button>
    </div>

    <el-table v-loading="loading" :data="items" border stripe>
      <el-table-column prop="username" label="账号" min-width="140" />
      <el-table-column prop="displayName" label="姓名" min-width="120" />
      <el-table-column label="角色" min-width="200">
        <template #default="{ row }">
          <el-tag v-for="r in row.roles" :key="r" class="role-tag" size="small">
            {{ ROLE_LABEL[r] ?? r }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column label="状态" width="90">
        <template #default="{ row }">
          <el-tag :type="row.status === 'ACTIVE' ? 'success' : 'info'" size="small">
            {{ row.status === 'ACTIVE' ? '正常' : '停用' }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column label="操作" width="300" fixed="right">
        <template #default="{ row }">
          <el-button size="small" @click="openEdit(asAccount(row))">编辑</el-button>
          <el-button size="small" @click="confirmReset(asAccount(row))">重置密码</el-button>
          <el-button
            v-if="row.status === 'ACTIVE'"
            size="small"
            type="danger"
            plain
            @click="confirmDisable(asAccount(row))"
          >
            停用
          </el-button>
          <el-button v-else size="small" type="success" plain @click="confirmEnable(asAccount(row))">启用</el-button>
        </template>
      </el-table-column>
    </el-table>

    <el-pagination
      v-model:current-page="page"
      :page-size="query.limit"
      :total="total"
      layout="total, prev, pager, next"
      class="pager"
      @current-change="load"
    />

    <el-dialog
      v-model="dialogVisible"
      :title="editing ? '编辑账号' : '新建账号'"
      width="min(480px, calc(100vw - var(--spacing-8)))"
    >
      <el-form :model="form" label-width="90px">
        <el-form-item label="账号">
          <el-input v-model="form.username" :disabled="!!editing" placeholder="登录账号" />
        </el-form-item>
        <el-form-item label="姓名">
          <el-input v-model="form.displayName" placeholder="显示姓名" />
        </el-form-item>
        <el-form-item label="手机号">
          <el-input v-model="form.phone" placeholder="选填，11 位手机号" />
        </el-form-item>
        <el-form-item v-if="!editing" label="初始密码">
          <el-input v-model="form.password" type="password" show-password placeholder="至少 8 位" />
        </el-form-item>
        <el-form-item label="角色">
          <el-checkbox-group v-model="form.roles">
            <el-checkbox v-for="o in ROLE_OPTIONS" :key="o.value" :value="o.value">
              {{ o.label }}
            </el-checkbox>
          </el-checkbox-group>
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
.account-page {
  display: flex;
  flex-direction: column;
  gap: var(--spacing-4);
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

.role-tag {
  margin-right: var(--spacing-1);
}

.pager {
  justify-content: flex-end;
}

@media (max-width: 767px) {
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
