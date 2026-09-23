<script setup lang="ts">
import { computed, ref } from 'vue'
import { RouterView, useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { useAuthStore } from '@/stores/auth'

const auth = useAuthStore()
const router = useRouter()
const route = useRoute()
const loggingOut = ref(false)
const mobileMenuOpen = ref(false)
const activeMenu = computed(() => {
  if (route.path.startsWith('/admin/work-orders/')) return '/admin/work-orders'
  if (route.path.startsWith('/admin/conversations/')) return '/admin/conversations'
  return route.path
})
const roleLabels: Record<string, string> = {
  'ROLE-001': '物业经理 / 管理员',
  'ROLE-002': '客服人员',
  'ROLE-003': '财务 / 收费人员',
  'ROLE-004': '维修人员',
}
const displayName = computed(() => auth.user?.displayName || auth.user?.username || '物业人员')
const communityName = computed(() => auth.user?.communityName || '当前小区')
const roleSummary = computed(() => (auth.user?.roles ?? []).map((role) => roleLabels[role] ?? '内部人员').join(' · '))
const userInitial = computed(() => displayName.value.trim().slice(0, 1) || '物')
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

function closeMobileMenu() {
  mobileMenuOpen.value = false
}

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
    <button
      v-if="mobileMenuOpen"
      class="admin-menu-overlay"
      type="button"
      aria-label="关闭管理端导航"
      @click="closeMobileMenu"
    />
    <el-aside width="var(--layout-admin-sidebar)" class="admin-aside" :class="{ 'is-open': mobileMenuOpen }">
      <div class="admin-brand-row">
        <div class="admin-brand">
          <span class="admin-brand-mark" aria-hidden="true">PA</span>
          <span class="admin-brand-copy">
            <strong>物业 Agent</strong>
            <small>可信智能运营</small>
          </span>
        </div>
        <el-button
          link
          class="mobile-menu-close"
          aria-label="关闭管理端导航"
          @click="closeMobileMenu"
        >
          关闭
        </el-button>
      </div>
      <el-menu
        router
        :default-active="activeMenu"
        class="admin-menu"
        @select="closeMobileMenu"
      >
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
      <div class="admin-aside-footer">
        <span class="governance-tag" aria-hidden="true">L2/L3</span>
        <span>
          <strong>风险动作需人工确认</strong>
          <small>审批与接管保持可追溯</small>
        </span>
      </div>
    </el-aside>
    <el-container class="admin-content">
      <el-header class="admin-header">
        <div class="admin-header-title">
          <el-button
            class="mobile-menu-button"
            aria-label="打开管理端导航"
            @click="mobileMenuOpen = true"
          >
            菜单
          </el-button>
          <span class="admin-context">
            <small>{{ communityName }}</small>
            <strong>物业运营中心</strong>
          </span>
        </div>
        <div class="admin-user">
          <span class="admin-user-avatar" aria-hidden="true">{{ userInitial }}</span>
          <span class="admin-user-copy">
            <strong>{{ displayName }}</strong>
            <small v-if="roleSummary">{{ roleSummary }}</small>
          </span>
          <el-button link type="primary" :loading="loggingOut" @click="logout">退出登录</el-button>
        </div>
      </el-header>
      <el-main class="admin-main">
        <div class="admin-main-inner">
          <RouterView />
        </div>
      </el-main>
    </el-container>
  </el-container>
</template>

<style scoped>
.admin-layout {
  min-height: 100vh;
  color: var(--color-text-primary);
  background: var(--color-page);
}

.admin-aside {
  display: flex;
  flex-direction: column;
  width: var(--layout-admin-sidebar);
  background: var(--color-nav);
  border-right: 1px solid var(--color-text-regular);
}

.admin-brand-row,
.admin-header-title {
  display: flex;
  align-items: center;
}

.admin-brand {
  display: flex;
  align-items: center;
  gap: var(--spacing-3);
  min-width: 0;
  padding: var(--spacing-5) var(--spacing-4);
  color: var(--color-surface);
}

.admin-brand-mark {
  display: inline-flex;
  flex: none;
  align-items: center;
  justify-content: center;
  width: var(--spacing-10);
  height: var(--spacing-10);
  border-radius: var(--radius-md);
  color: var(--color-surface);
  background: var(--color-brand-600);
  box-shadow: var(--shadow-focus);
  font-weight: 800;
}

.admin-brand-copy,
.admin-context,
.admin-user-copy,
.admin-aside-footer span {
  display: flex;
  min-width: 0;
  flex-direction: column;
}

.admin-brand-copy strong {
  font-size: var(--font-size-h3);
}

.admin-brand-copy small,
.admin-aside-footer small {
  margin-top: var(--spacing-1);
  color: var(--color-text-placeholder);
  font-size: var(--font-size-secondary);
}

.admin-menu {
  flex: 1;
  overflow-y: auto;
  padding: var(--spacing-2);
  border-right: none;
  background: transparent;
}

.admin-menu :deep(.el-menu),
.admin-menu :deep(.el-sub-menu) {
  border: 0;
  background: transparent;
}

.admin-menu :deep(.el-menu-item),
.admin-menu :deep(.el-sub-menu__title) {
  position: relative;
  min-height: var(--touch-target-default);
  margin: var(--spacing-1) 0;
  border-radius: var(--radius-sm);
  color: var(--color-border-strong);
  background: transparent;
  transition: color var(--transition-fast), background-color var(--transition-fast);
}

.admin-menu :deep(.el-menu-item:hover),
.admin-menu :deep(.el-sub-menu__title:hover) {
  color: var(--color-surface);
  background: var(--color-brand-700);
}

.admin-menu :deep(.el-menu-item.is-active) {
  color: var(--color-surface);
  background: var(--color-brand-600);
  font-weight: 700;
}

.admin-menu :deep(.el-menu-item.is-active)::before {
  position: absolute;
  inset: var(--spacing-2) auto var(--spacing-2) 0;
  width: var(--spacing-1);
  border-radius: var(--radius-pill);
  background: var(--color-surface);
  content: '';
}

.admin-aside-footer {
  display: flex;
  align-items: flex-start;
  gap: var(--spacing-3);
  margin: var(--spacing-3);
  padding: var(--spacing-3);
  border: 1px solid var(--color-text-regular);
  border-radius: var(--radius-md);
  color: var(--color-border-strong);
  background: var(--color-nav);
}

.admin-aside-footer strong {
  font-size: var(--font-size-body);
}

.governance-tag {
  flex: none;
  padding: var(--spacing-1) var(--spacing-2);
  border: 1px solid var(--color-brand-500);
  border-radius: var(--radius-pill);
  color: var(--color-brand-100);
  font-size: var(--font-size-caption);
  font-weight: 800;
}

.admin-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  height: var(--layout-admin-header);
  padding: 0 var(--spacing-8);
  border-bottom: 1px solid var(--color-border);
  background: var(--color-surface);
}

.admin-context small,
.admin-user-copy small {
  color: var(--color-text-secondary);
  font-size: var(--font-size-secondary);
}

.admin-context strong,
.admin-user-copy strong {
  color: var(--color-text-primary);
}

.admin-user {
  display: flex;
  align-items: center;
  gap: var(--spacing-3);
}

.admin-user-avatar {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: var(--spacing-10);
  height: var(--spacing-10);
  border-radius: var(--radius-pill);
  color: var(--color-brand-700);
  background: var(--color-brand-50);
  font-weight: 800;
}

.admin-content {
  min-width: 0;
  background: var(--color-page);
}

.admin-main {
  padding: var(--spacing-8);
}

.admin-main-inner {
  width: 100%;
  max-width: var(--layout-content-max);
  margin: 0 auto;
}

.mobile-menu-button,
.mobile-menu-close,
.admin-menu-overlay {
  display: none;
}

@media (max-width: 767px) {
  .admin-aside {
    position: fixed;
    inset: 0 auto 0 0;
    z-index: 2001;
    overflow-y: auto;
    box-shadow: var(--shadow-md);
    transform: translateX(-100%);
    transition: transform var(--transition-fast);
  }

  .admin-aside.is-open {
    transform: translateX(0);
  }

  .admin-brand-row {
    justify-content: space-between;
  }

  .mobile-menu-button,
  .mobile-menu-close {
    display: inline-flex;
    min-height: 44px;
  }

  .mobile-menu-button {
    margin-right: var(--spacing-2);
  }

  .mobile-menu-close {
    margin-right: var(--spacing-2);
    color: var(--color-border-strong);
  }

  .admin-menu-overlay {
    display: block;
    position: fixed;
    inset: 0;
    z-index: 2000;
    padding: 0;
    border: 0;
    background: var(--color-nav);
    opacity: var(--opacity-overlay);
  }

  .admin-header {
    height: auto;
    min-height: var(--layout-admin-header);
    padding: 0 var(--spacing-4);
  }

  .admin-header-title {
    min-width: 0;
  }

  .admin-user-copy {
    display: none;
  }

  .admin-main {
    padding: var(--spacing-4);
  }
}
</style>
