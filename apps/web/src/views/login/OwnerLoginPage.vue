<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { useAuthStore } from '@/stores/auth'
import { useOwnerAuthStore } from '@/stores/ownerAuth'

const router = useRouter()
const route = useRoute()
const ownerAuth = useOwnerAuthStore()
const internalAuth = useAuthStore()

const form = reactive({ phone: '', password: '' })
const submitting = ref(false)
/** 双身份互斥（假设 9）：已登录内部账号时禁用业主登录，需先退出内部账号。 */
const conflict = ref(false)

onMounted(async () => {
  // 静默探测内部账号登录态（401 时 fetchMe 内部已清空，状态回 idle）
  if (internalAuth.status === 'idle') {
    await internalAuth.fetchMe()
  }
  conflict.value = internalAuth.status === 'authenticated' && internalAuth.user !== null
})

async function submit() {
  if (conflict.value) return
  if (!/^1[3-9]\d{9}$/.test(form.phone) || !form.password) {
    ElMessage.warning('请输入正确的手机号和密码')
    return
  }
  submitting.value = true
  try {
    await ownerAuth.login(form.phone, form.password)
    const redirect = typeof route.query.redirect === 'string' ? route.query.redirect : null
    await router.replace(redirect ?? { name: 'owner-home' })
  } catch {
    ElMessage.error('手机号或密码错误')
  } finally {
    submitting.value = false
  }
}

function goInternalLogin() {
  router.replace({ name: 'login' })
}
</script>

<template>
  <div class="login-page">
    <el-card class="login-card">
      <template #header>
        <h1 class="login-title">业主服务</h1>
        <p class="login-subtitle">业主端登录（物业 Agent）</p>
      </template>
      <el-alert
        v-if="conflict"
        type="warning"
        :closable="false"
        class="login-conflict"
        title="您已登录物业管理端账号，请先退出后再登录业主端"
      />
      <el-form :model="form" label-position="top" @submit.prevent="submit">
        <el-form-item label="手机号">
          <el-input
            v-model="form.phone"
            placeholder="请输入手机号"
            autocomplete="username"
            maxlength="11"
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
        <el-button link type="primary" @click="goInternalLogin">前往物业管理端登录</el-button>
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
