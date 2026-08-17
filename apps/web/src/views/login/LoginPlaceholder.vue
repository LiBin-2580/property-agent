<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { useAuthStore } from '@/stores/auth'
import { useOwnerAuthStore } from '@/stores/ownerAuth'

const router = useRouter()
const route = useRoute()
const auth = useAuthStore()
const ownerAuth = useOwnerAuthStore()

const form = reactive({ username: '', password: '' })
const submitting = ref(false)
/** 双身份互斥（假设 9）：已登录业主账号时禁用内部登录，需先退出业主端。 */
const conflict = ref(false)

onMounted(async () => {
  // 静默探测业主登录态（401 时 fetchMe 内部已清空，状态回 idle）
  if (ownerAuth.status === 'idle') {
    await ownerAuth.fetchMe()
  }
  conflict.value = ownerAuth.status === 'authenticated' && ownerAuth.user !== null
})

async function submit() {
  if (conflict.value) return
  if (!form.username || !form.password) {
    ElMessage.warning('请输入账号和密码')
    return
  }
  submitting.value = true
  try {
    await auth.login(form.username, form.password)
    const redirect = typeof route.query.redirect === 'string' ? route.query.redirect : null
    const home = auth.user?.roles.includes('ROLE-004') ? { name: 'repair-home' } : { name: 'admin-home' }
    await router.replace(redirect ?? home)
  } catch {
    ElMessage.error('账号或密码错误')
  } finally {
    submitting.value = false
  }
}

function goOwnerLogin() {
  router.replace({ name: 'owner-login' })
}
</script>

<template>
  <div class="login-page">
    <el-card class="login-card">
      <template #header>
        <h1 class="login-title">物业 Agent</h1>
        <p class="login-subtitle">物业管理端 / 维修端登录</p>
      </template>
      <el-alert
        v-if="conflict"
        type="warning"
        :closable="false"
        class="login-conflict"
        title="您已登录业主端账号，请先退出后再登录物业管理端"
      />
      <el-form :model="form" label-position="top" @submit.prevent="submit">
        <el-form-item label="账号">
          <el-input
            v-model="form.username"
            placeholder="请输入账号"
            autocomplete="username"
            @keyup.enter="submit"
          />
        </el-form-item>
        <el-form-item label="密码">
          <el-input
            v-model="form.password"
            type="password"
            placeholder="请输入密码"
            autocomplete="current-password"
            show-password
            @keyup.enter="submit"
          />
        </el-form-item>
        <el-button
          type="primary"
          class="login-submit"
          :loading="submitting"
          :disabled="conflict"
          native-type="submit"
        >
          登录
        </el-button>
      </el-form>
      <div class="login-switch">
        <el-button link type="primary" @click="goOwnerLogin">前往业主端登录</el-button>
      </div>
    </el-card>
  </div>
</template>

<style scoped>
.login-page {
  display: flex;
  align-items: center;
  justify-content: center;
  min-height: 100vh;
  background: var(--color-bg);
}

.login-card {
  width: 380px;
}

.login-title {
  margin: 0;
  font-size: var(--font-size-xl);
}

.login-subtitle {
  margin: var(--spacing-xs) 0 0;
  color: var(--color-text-secondary);
}

.login-conflict {
  margin-bottom: var(--spacing-sm);
}

.login-submit {
  width: 100%;
  margin-top: var(--spacing-sm);
}

.login-switch {
  margin-top: var(--spacing-sm);
  text-align: center;
}
</style>