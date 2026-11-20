<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import { RouterLink } from 'vue-router'
import { getCurrentDispatchQueue, type DispatchQueueSnapshot } from '@property-agent/api-client'
import { errorMessage, requireApiData } from '@/shared/api/errors'
import { staffSessionScope } from '@/shared/api/sessionScope'
import { useAuthStore } from '@/stores/auth'
import { assistantRequest } from './assistantRequests'

const auth = useAuthStore()
const scope = computed(() => auth.user && auth.hasAnyRole(['ROLE-001','ROLE-002']) ? staffSessionScope(auth.user) : '')
const result = ref<DispatchQueueSnapshot>()
const busy = ref(false)
const problem = ref('')
const expired = ref(false)
const time = new Intl.DateTimeFormat('zh-CN', { timeZone:'Asia/Shanghai', dateStyle:'short',timeStyle:'medium' })
let request: InstanceType<typeof window.AbortController> | undefined
let expiry: number | undefined
function clear() {
  request?.abort()
  request = undefined
  window.clearTimeout(expiry)
  result.value = undefined
  busy.value = false
  expired.value = false
  problem.value = ''
}
async function query() {
  if (busy.value || !scope.value || document.visibilityState === 'hidden') return
  clear()
  const current = new window.AbortController()
  request = current
  busy.value = true
  try {
    const data = requireApiData(await getCurrentDispatchQueue({
      ...assistantRequest(current.signal), headers:{ 'X-Expected-Overview-Scope':scope.value },
    }), '暂时无法查询待派工单')
    if (current !== request) return
    result.value = data
    expiry = window.setTimeout(() => { clear(); expired.value = true }, 30000)
  } catch (err) {
    if (current === request) problem.value = errorMessage(err, '查询失败，请重试。')
  } finally {
    if (current === request) busy.value = false
  }
}
function visibility() { if (document.visibilityState === 'hidden') clear() }
watch(scope, clear, { flush:'sync' })
onMounted(() => { window.addEventListener('blur', clear); document.addEventListener('visibilitychange',visibility) })
onUnmounted(() => { window.removeEventListener('blur',clear); document.removeEventListener('visibilitychange',visibility); clear() })
</script>

<template>
  <main class="queue-page">
    <header class="page-heading"><div><p>工单管理</p><h1>待派工单与候选查询</h1></div></header>
    <section class="queue-panel">
      <p>查询本小区的待派工单。有待派工单时，同时列出具备维修资格的人员。</p>
      <el-button type="primary" :disabled="busy || !scope" @click="query">{{ busy ? '正在查询…' : '查询待派工单与候选人' }}</el-button>
      <p v-if="problem" role="alert">{{ problem }}</p>
      <p v-if="expired" role="status">上次结果已过展示时限，可重新查询。</p>
      <section v-if="result" aria-live="polite" class="queue-result">
        <h2>{{ result.hasPendingAssignment ? '当前有待派工单' : '当前没有待派工单。' }}</h2>
        <template v-if="result.hasPendingAssignment">
          <h3>具备维修资格的人员</h3>
          <ul v-if="result.candidateNames.length"><li v-for="(name,index) in result.candidateNames" :key="index">{{ name }}</li></ul>
          <p v-else>当前没有符合条件的维修人员。</p>
        </template>
        <RouterLink :to="{ path:'/admin/work-orders', query:{ status:'PENDING_ASSIGNMENT' } }">查看待派工单</RouterLink>
        <p class="stamp">查询时间 {{ time.format(new Date(result.readAt)) }}（上海）</p>
      </section>
    </section>
    <p class="verification-link"><RouterLink to="/admin/staff-assistant/dispatch-advice/verification">模型流程验证</RouterLink></p>
  </main>
</template>

<style scoped>
.queue-page { max-width:48rem; }
.queue-panel { padding:clamp(16px,3vw,32px); background:white; border:1px solid var(--color-border); border-radius:10px; }
.queue-panel > p:first-child { margin-top:0; }
.queue-result { margin-top:24px; border-top:1px solid var(--color-border); padding-top:16px; }
h2 { margin:0 0 12px; font-size:1.16rem; }
h3 { font-size:1rem; }
p,li { line-height:1.6; }
.stamp { color:var(--color-text-secondary); font-size:.9rem; }
.verification-link { margin-top:1rem; font-size:.9rem; }
</style>
