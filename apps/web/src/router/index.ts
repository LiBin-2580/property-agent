import { createRouter, createWebHistory } from 'vue-router'
import type { RouteRecordRaw } from 'vue-router'
import { useAuthStore } from '@/stores/auth'
import { useOwnerAuthStore } from '@/stores/ownerAuth'

declare module 'vue-router' {
  interface RouteMeta {
    /** 允许访问的角色并集（FLOW-001 第 4 步；缺省 = 已登录即可）。 */
    roles?: string[]
  }
}

const routes: RouteRecordRaw[] = [
  {
    path: '/login',
    name: 'login',
    component: () => import('@/views/login/LoginPlaceholder.vue'),
  },
  {
    path: '/owner/login',
    name: 'owner-login',
    component: () => import('@/views/login/OwnerLoginPage.vue'),
  },
  {
    path: '/forbidden',
    name: 'forbidden',
    component: () => import('@/views/error/ForbiddenPage.vue'),
  },
  {
    path: '/admin',
    component: () => import('@/layouts/AdminLayout.vue'),
    children: [
      {
        path: '',
        name: 'admin-home',
        component: () => import('@/admin/AdminHome.vue'),
      },
      {
        path: 'accounts',
        name: 'admin-accounts',
        component: () => import('@/admin/accounts/AccountList.vue'),
        meta: { roles: ['ROLE-001'] },
      },
      {
        path: 'community',
        name: 'admin-community',
        component: () => import('@/admin/community/CommunityLedgerPage.vue'),
        meta: { roles: ['ROLE-001', 'ROLE-002'] },
      },
      {
        path: 'owner-contacts',
        name: 'admin-owner-contacts',
        component: () => import('@/admin/owner/OwnerContactPage.vue'),
        meta: { roles: ['ROLE-001', 'ROLE-002', 'ROLE-003'] },
      },
      {
        path: 'owner-accounts',
        name: 'admin-owner-accounts',
        component: () => import('@/admin/owner/OwnerAccountsPage.vue'),
        meta: { roles: ['ROLE-001', 'ROLE-002'] },
      },
      {
        path: 'owner-notifications',
        name: 'admin-owner-notifications',
        component: () => import('@/admin/owner/OwnerNotificationBatchesPage.vue'),
        meta: { roles: ['ROLE-001'] },
      },
      {
        path: 'imports',
        name: 'admin-imports',
        component: () => import('@/admin/imports/ImportWizardPage.vue'),
        meta: { roles: ['ROLE-001'] },
      },
      {
        path: 'knowledge/compare',
        name: 'admin-knowledge-compare',
        component: () => import('@/admin/knowledge/KnowledgeComparePage.vue'),
        meta: { roles: ['ROLE-001', 'ROLE-002', 'ROLE-003'] },
      },
      {
        path: 'knowledge',
        name: 'admin-knowledge',
        component: () => import('@/admin/knowledge/KnowledgeBasePage.vue'),
        meta: { roles: ['ROLE-001', 'ROLE-002', 'ROLE-003'] },
      },
      {
        path: 'conversations',
        name: 'admin-conversations',
        component: () => import('@/admin/customerservice/ConversationListPage.vue'),
        meta: { roles: ['ROLE-001', 'ROLE-002'] },
      },
      {
        path: 'conversations/:id',
        name: 'admin-conversation-detail',
        component: () => import('@/admin/customerservice/ConversationDetailPage.vue'),
        meta: { roles: ['ROLE-001', 'ROLE-002'] },
      },
      {
          path: 'assistant/chat',
          name: 'admin-assistant-chat',
          component: () => import('@/admin/agent/StaffFinanceChatPage.vue'),
          meta: { roles: ['ROLE-001', 'ROLE-002', 'ROLE-003'] },
        },
        {
        path: 'staff-assistant/dispatch-advice',
        name: 'admin-dispatch-advice',
        component: () => import('@/admin/agent/CurrentDispatchQueuePage.vue'),
        meta: { roles: ['ROLE-001', 'ROLE-002'] },
      },
      {
        path: 'staff-assistant/dispatch-advice/verification',
        name: 'admin-dispatch-advice-verification',
        component: () => import('@/admin/agent/DispatchAdvicePage.vue'),
        meta: { roles: ['ROLE-001', 'ROLE-002'] },
      },
      {
        path: 'staff-assistant/model-settings',
        name: 'admin-assistant-model-settings',
        component: () => import('@/admin/agent/AssistantModelSettingsPage.vue'),
        meta: { roles: ['ROLE-001'] },
      },
      {
        path: 'agent-controls',
        name: 'admin-agent-controls',
        component: () => import('@/admin/agent/AgentControlPage.vue'),
        meta: { roles: ['ROLE-001', 'ROLE-002', 'ROLE-003'] },
      },
      {
        path: 'audit-events',
        name: 'admin-audit-events',
        component: () => import('@/admin/audit/AuditEventPage.vue'),
        meta: { roles: ['ROLE-001', 'ROLE-002', 'ROLE-003', 'ROLE-004'] },
      },
      {
        path: 'audit-exceptions',
        name: 'admin-audit-exceptions',
        component: () => import('@/admin/audit/AuditExceptionCasesPage.vue'),
        meta: { roles: ['ROLE-001'] },
      },
      {
        path: 'approvals',
        name: 'admin-approvals',
        component: () => import('@/admin/agent/ApprovalQueuePage.vue'),
        meta: { roles: ['ROLE-001', 'ROLE-002', 'ROLE-003'] },
      },
      {
        path: 'work-orders',
        name: 'admin-workorders',
        component: () => import('@/admin/workorders/WorkOrderListPage.vue'),
        meta: { roles: ['ROLE-001', 'ROLE-002'] },
      },
      {
        path: 'work-orders/:workOrderId',
        name: 'admin-workorder-detail',
        component: () => import('@/admin/workorders/WorkOrderDetailPage.vue'),
        meta: { roles: ['ROLE-001', 'ROLE-002'] },
      },
      {
        path: 'billing/standards',
        name: 'admin-billing-standards',
        component: () => import('@/admin/billing/ChargeStandardPage.vue'),
        meta: { roles: ['ROLE-001', 'ROLE-003'] },
      },
      {
        path: 'billing/generate',
        name: 'admin-billing-generate',
        component: () => import('@/admin/billing/BillGenerationPage.vue'),
        meta: { roles: ['ROLE-003'] },
      },
      {
        path: 'billing/bills',
        name: 'admin-billing-bills',
        component: () => import('@/admin/billing/BillsPage.vue'),
        meta: { roles: ['ROLE-001', 'ROLE-003'] },
      },
      {
        path: 'collection',
        name: 'admin-collection',
        component: () => import('@/admin/collection/CollectionTasksPage.vue'),
        meta: { roles: ['ROLE-001', 'ROLE-003'] },
      },
    ],
  },
  {
    path: '/repair',
    component: () => import('@/layouts/RepairLayout.vue'),
    children: [
      {
        path: '',
        name: 'repair-home',
        component: () => import('@/repair/RepairHome.vue'),
        meta: { roles: ['ROLE-004'] },
      },
      {
        path: 'work-orders',
        name: 'repair-work-orders',
        component: () => import('@/repair/RepairWorkOrdersPage.vue'),
        meta: { roles: ['ROLE-004'] },
      },
    ],
  },
  {
    path: '/owner',
    component: () => import('@/layouts/OwnerLayout.vue'),
    children: [
      {
        path: '',
        name: 'owner-home',
        component: () => import('@/owner/OwnerHome.vue'),
        meta: { roles: ['ROLE-005'] },
      },
      {
        path: 'conversations',
        name: 'owner-conversations',
        component: () => import('@/owner/conversations/OwnerConversationsPage.vue'),
        meta: { roles: ['ROLE-005'] },
      },
      {
        path: 'bills',
        name: 'owner-bills',
        component: () => import('@/owner/bills/OwnerBillsPage.vue'),
        meta: { roles: ['ROLE-005'] },
      },
      {
        path: 'work-orders',
        name: 'owner-work-orders',
        component: () => import('@/owner/work-orders/OwnerWorkOrdersPage.vue'),
        meta: { roles: ['ROLE-005'] },
      },
    ],
  },
  {
    path: '/',
    redirect: '/login',
  },
  {
    path: '/:pathMatch(.*)*',
    redirect: '/login',
  },
]

const router = createRouter({
  history: createWebHistory(),
  routes,
})

/**
 * 路由守卫（FLOW-001）：内部账号分区以 /auth/internal/me、业主分区以 /auth/owner/me
 * 为登录态唯一来源（SESSION 是 HttpOnly Cookie，前端 JS 读不到，禁止用 cookie 判断）；
 * 双身份共用 SESSION Cookie 互斥（假设 9）：已登录访问错误分区登录页 → 跳本分区首页，
 * 不做隐式切换。
 */
router.beforeEach(async (to) => {
  const auth = useAuthStore()
  const ownerAuth = useOwnerAuthStore()

  // ---- 业主分区 ----
  if (to.name === 'owner-login') {
    if (ownerAuth.status === 'idle' ? await ownerAuth.fetchMe() : ownerAuth.user) {
      return { name: 'owner-home' }
    }
    if (auth.status === 'idle' ? await auth.fetchMe() : auth.user) {
      return auth.user?.roles.includes('ROLE-004') ? { name: 'repair-home' } : { name: 'admin-home' }
    }
    return true
  }
  if (to.path.startsWith('/owner')) {
    if (ownerAuth.status === 'idle' ? await ownerAuth.fetchMe() : ownerAuth.user) {
      return true
    }
    return { name: 'owner-login', query: { redirect: to.fullPath } }
  }

  // ---- 内部账号分区 ----
  if (to.name === 'login') {
    if (auth.status === 'idle' ? await auth.fetchMe() : auth.user) {
      return auth.user?.roles.includes('ROLE-004') ? { name: 'repair-home' } : { name: 'admin-home' }
    }
    if (ownerAuth.status === 'idle' ? await ownerAuth.fetchMe() : ownerAuth.user) {
      return { name: 'owner-home' }
    }
    return true
  }

  if (auth.status === 'idle') {
    const ok = await auth.fetchMe()
    if (!ok) {
      return { name: 'login', query: { redirect: to.fullPath } }
    }
  }

  const required = to.meta.roles
  if (required && !auth.hasAnyRole(required)) {
    return { name: 'forbidden' }
  }
  return true
})

export default router
