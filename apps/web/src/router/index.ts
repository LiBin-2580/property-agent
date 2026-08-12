import { createRouter, createWebHistory } from 'vue-router'
import type { RouteRecordRaw } from 'vue-router'

const routes: RouteRecordRaw[] = [
  {
    path: '/login',
    name: 'login',
    component: () => import('@/views/login/LoginPlaceholder.vue'),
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

export default router
