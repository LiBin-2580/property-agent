import { createRouter, createWebHistory } from 'vue-router'
import type { RouteRecordRaw } from 'vue-router'
import { useAuthStore } from '@/stores/auth'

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
        path: 'imports',
        name: 'admin-imports',
        component: () => import('@/admin/imports/ImportWizardPage.vue'),
        meta: { roles: ['ROLE-001'] },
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
 * 路由守卫（FLOW-001）：以 /auth/internal/me 为登录态唯一来源
 * （SESSION 是 HttpOnly Cookie，前端 JS 读不到，禁止用 cookie 判断）。
 */
router.beforeEach(async (to) => {
  const auth = useAuthStore()

  if (to.name === 'login') {
    // 已登录访问登录页：按角色进入对应首页
    if (auth.user) {
      return auth.user.roles.includes('ROLE-004') ? { name: 'repair-home' } : { name: 'admin-home' }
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