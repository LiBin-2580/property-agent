<script setup lang="ts">
import { RouterView } from 'vue-router'
import { ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { useAuthStore } from '@/stores/auth'

const auth = useAuthStore()
const router = useRouter()
const loggingOut = ref(false)
const showAccounts = auth.hasAnyRole(['ROLE-001'])
const showCommunity = auth.hasAnyRole(['ROLE-001', 'ROLE-002'])
const showOwnerContacts = auth.hasAnyRole(['ROLE-001', 'ROLE-002', 'ROLE-003'])
const showOwnerAccounts = auth.hasAnyRole(['ROLE-001', 'ROLE-002'])
const showImports = auth.hasAnyRole(['ROLE-001'])
const showKnowledge = auth.hasAnyRole(['ROLE-001', 'ROLE-002', 'ROLE-003'])
const showConversations = auth.hasAnyRole(['ROLE-001', 'ROLE-002'])
const showAgentControls = auth.hasAnyRole(['ROLE-001', 'ROLE-002', 'ROLE-003'])
const showBilling = auth.hasAnyRole(['ROLE-001', 'ROLE-003'])
const showBillGeneration = auth.hasAnyRole(['ROLE-003'])
const showWorkOrders = auth.hasAnyRole(['ROLE-001', 'ROLE-002'])
const showCollection = auth.hasAnyRole(['ROLE-001', 'ROLE-003'])
const showAuditEvents = auth.hasAnyRole(['ROLE-001', 'ROLE-002', 'ROLE-003', 'ROLE-004'])

async function logout() {
  loggingOut.value = true
  try {
    await auth.logout()
    await router.replace('/login')
  } catch {
    ElMessage.error('退出登录失败，请重试')
  } finally {
    loggingOut.value = false
  }
}
</script>

<template>
  <el-container class="admin-layout">
    <el-aside width="220px" class="admin-aside">
      <div class="admin-brand">物业 Agent 管理端</div>
      <el-menu router default-active="admin-home" class="admin-menu">
        <el-menu-item index="/admin">工作台</el-menu-item>
        <el-menu-item v-if="showAccounts" index="/admin/accounts">账号管理</el-menu-item>
        <el-menu-item v-if="showCommunity" index="/admin/community">小区台账</el-menu-item>
        <el-menu-item v-if="showOwnerContacts" index="/admin/owner-contacts">业主联系人</el-menu-item>
        <el-menu-item v-if="showOwnerAccounts" index="/admin/owner-accounts">业主账号</el-menu-item>
        <el-menu-item v-if="showImports" index="/admin/imports">台账导入</el-menu-item>
        <el-menu-item v-if="showKnowledge" index="/admin/knowledge">知识库</el-menu-item>
        <el-menu-item v-if="showWorkOrders" index="/admin/work-orders">工单管理</el-menu-item>
        <el-sub-menu v-if="showConversations" index="customerservice">
          <template #title>客服中心</template>
          <el-menu-item index="/admin/conversations">对话列表</el-menu-item>
        </el-sub-menu>
        <el-sub-menu v-if="showAgentControls" index="agent">
          <template #title>Agent 中心</template>
          <el-menu-item index="/admin/agent-controls">控制与失败任务</el-menu-item>
          <el-menu-item index="/admin/approvals">审批队列</el-menu-item>
        </el-sub-menu>
        <el-sub-menu v-if="showBilling" index="billing">
          <template #title>收费管理</template>
          <el-menu-item index="/admin/billing/standards">收费标准</el-menu-item>
          <el-menu-item v-if="showBillGeneration" index="/admin/billing/generate">账单生成</el-menu-item>
          <el-menu-item index="/admin/billing/bills">账单与缴费</el-menu-item>
        </el-sub-menu>
        <el-menu-item v-if="showCollection" index="/admin/collection">催缴管理</el-menu-item>
        <el-menu-item v-if="showAuditEvents" index="/admin/audit-events">审计查询</el-menu-item>
      </el-menu>
    </el-aside>
    <el-container>
      <el-header class="admin-header">
        <span>物业管理端（骨架）</span>
        <el-button link type="primary" :loading="loggingOut" @click="logout">退出登录</el-button>
      </el-header>
      <el-main>
        <RouterView />
      </el-main>
    </el-container>
  </el-container>
</template>

<style scoped>
.admin-layout {
  min-height: 100vh;
}

.admin-aside {
  background: var(--color-surface);
  border-right: 1px solid var(--color-border);
}

.admin-brand {
  padding: var(--spacing-md);
  font-weight: 600;
}

.admin-menu {
  border-right: none;
}

.admin-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  border-bottom: 1px solid var(--color-border);
  background: var(--color-surface);
}
</style>
