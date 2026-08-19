<script setup lang="ts">
import { computed } from 'vue'
import { useRouter } from 'vue-router'
import { useAuthStore } from '@/stores/auth'

const auth = useAuthStore()
const router = useRouter()

const displayName = computed(() => auth.user?.displayName || auth.user?.username || '物业人员')
const roles = computed(() => (auth.user?.roles ?? []).join(' / '))

// 授权导航分区（角色过滤复用 AdminLayout.hasAnyRole 逻辑，PAGE-HOME-001）
const entries = computed(() =>
  [
    { path: '/admin/accounts', title: '账号管理', desc: '内部账号与角色分配', roles: ['ROLE-001'] },
    { path: '/admin/community', title: '小区台账', desc: '楼栋、房屋与小区设置', roles: ['ROLE-001', 'ROLE-002'] },
    { path: '/admin/owner-contacts', title: '业主联系人', desc: '联系人信息维护', roles: ['ROLE-001', 'ROLE-002', 'ROLE-003'] },
    { path: '/admin/owner-accounts', title: '业主账号', desc: '业主登录账号与密码', roles: ['ROLE-001', 'ROLE-002'] },
    { path: '/admin/imports', title: '台账导入', desc: 'Excel 批量导入与确认', roles: ['ROLE-001'] },
  ].filter((entry) => auth.hasAnyRole(entry.roles)),
)
</script>

<template>
  <div class="admin-home">
    <section class="welcome">
      <h2>{{ displayName }}，欢迎使用物业 Agent 管理端</h2>
      <p v-if="roles" class="roles">{{ roles }}</p>
    </section>

    <section class="entry-grid">
      <el-card
        v-for="entry in entries"
        :key="entry.path"
        class="entry-card"
        shadow="hover"
        @click="router.push(entry.path)"
      >
        <h3>{{ entry.title }}</h3>
        <p>{{ entry.desc }}</p>
      </el-card>
    </section>

    <!-- 数据摘要占位：M8 接线（接入各业务模块汇总数据后替换占位文案） -->
    <section class="summary-grid">
      <el-card class="summary-card" shadow="never">
        <h3>业务概览</h3>
        <p class="placeholder">-- 数据摘要 M8 接线 --</p>
      </el-card>
    </section>
  </div>
</template>

<style scoped>
.admin-home {
  padding: var(--spacing-lg);
  display: flex;
  flex-direction: column;
  gap: var(--spacing-lg);
}

.welcome h2 {
  margin: 0 0 var(--spacing-xs);
}

.roles {
  color: var(--color-text-secondary);
  font-size: var(--font-size-sm);
}

.entry-grid,
.summary-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(240px, 1fr));
  gap: var(--spacing-md);
}

.entry-card {
  cursor: pointer;
}

.entry-card h3 {
  margin: 0 0 var(--spacing-xs);
}

.entry-card p,
.placeholder {
  margin: 0;
  color: var(--color-text-secondary);
  font-size: var(--font-size-sm);
}
</style>
