<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import { RouterLink } from 'vue-router'
import { comparePublishedKnowledgeArticles, listKnowledgeComparisonOptions,
  type KnowledgeComparison, type KnowledgeComparisonOption } from '@property-agent/api-client'
import { requireApiData, problemStatus, errorMessage } from '@/shared/api/errors'
import { staffSessionScope } from '@/shared/api/sessionScope'
import { useAuthStore } from '@/stores/auth'

type Picked = Pick<KnowledgeComparisonOption, 'id' | 'version'>
type Pair = [Picked | null, Picked | null]
const auth = useAuthStore()
const scope = computed(() => auth.user && auth.hasAnyRole(['ROLE-001','ROLE-002','ROLE-003']) ? staffSessionScope(auth.user) : '')
const term = ref('')
const keyword = ref('')
const offset = ref(0), limit = 20, total = ref(0)
const options = ref<KnowledgeComparisonOption[]>([])
const pair = ref<Pair>([null,null])
const names = ref<[string,string]>(['',''])
const comparison = ref<KnowledgeComparison>()
const error = ref(''), listError = ref('')
const reading = ref(false), listing = ref(false)
const confirmed = ref(false)
const date = new Intl.DateTimeFormat('zh-CN', {timeZone:'Asia/Shanghai',dateStyle:'short',timeStyle:'short'})
let listRequest: InstanceType<typeof window.AbortController> | undefined
let pairRequest: InstanceType<typeof window.AbortController> | undefined
let timer: number | undefined

function cacheKey() { return 'knowledge-compare:locators:' + scope.value }
function persist(keep: boolean) {
  try {
    if (keep) window.sessionStorage.setItem(cacheKey(), JSON.stringify(pair.value))
    else window.sessionStorage.removeItem(cacheKey())
  } catch { /* The comparison can still run in memory. */ }
}
function restore() {
  if (!scope.value || pair.value.some(Boolean)) return
  try {
    const raw = window.sessionStorage.getItem(cacheKey())
    if (!raw) return
    const picks: unknown = JSON.parse(raw)
    if (Array.isArray(picks) && picks.length===2 && picks.every(p=>p && typeof p.id==='string'
      && /^[a-f\d]{8}(?:-[a-f\d]{4}){3}-[a-f\d]{12}$/i.test(p.id)
      && Number.isSafeInteger(p.version) && p.version>=0) && picks[0].id!==picks[1].id) {
      pair.value=[{id:picks[0].id,version:picks[0].version},{id:picks[1].id,version:picks[1].version}]
      confirmed.value=true
    } else persist(false)
  } catch { persist(false) }
}
function suspend() {
  listRequest?.abort(); pairRequest?.abort()
  listRequest = undefined; pairRequest = undefined
  options.value=[]; comparison.value=undefined; names.value=['','']; total.value=0
  listing.value=false; reading.value=false; error.value=''; listError.value=''
}
function resetPair() {
  pair.value=[null,null]; names.value=['','']; confirmed.value=false; persist(false)
}
function config(request: InstanceType<typeof window.AbortController>) {
  return {signal:window.AbortSignal.any([request.signal,window.AbortSignal.timeout(15000)]),
    cache:'no-store' as const,throwOnError:false as const,headers:{'X-Expected-Overview-Scope':scope.value}}
}
async function list() {
  if (!scope.value || document.visibilityState==='hidden') return
  listRequest?.abort()
  const current = listRequest = new window.AbortController()
  listing.value=true; listError.value=''; options.value=[]; total.value=0
  try {
    const data=requireApiData(await listKnowledgeComparisonOptions({...config(current),query:{keyword:keyword.value || undefined,offset:offset.value,limit}}),'读取已发布制度失败')
    if (current!==listRequest) return
    options.value=data.items; total.value=data.total
    for (const side of [0, 1] as const) {
      const selected = pair.value[side]
      const match = data.items.find(row => row.id === selected?.id && row.version === selected.version)
      if (match) names.value[side] = match.title
    }
  } catch (e) {
    if (current!==listRequest) return
    if ([401,403].includes(problemStatus(e) ?? 0)) { suspend(); resetPair() }
    listError.value=errorMessage(e,'读取已发布制度失败，可重新检索。')
  } finally { if(current===listRequest) listing.value=false }
}
function choose(side: 0 | 1, item: KnowledgeComparisonOption) {
  pairRequest?.abort(); pairRequest=undefined; reading.value=false
  comparison.value=undefined; error.value=''; confirmed.value=false; persist(false)
  pair.value[side]={id:item.id,version:item.version}; names.value[side]=item.title
}
async function compare() {
  const [left,right]=pair.value
  if (!scope.value || !left || !right || left.id===right.id || document.visibilityState==='hidden') return
  pairRequest?.abort()
  const current=pairRequest=new window.AbortController()
  reading.value=true; error.value=''; comparison.value=undefined
  try {
    const data=requireApiData(await comparePublishedKnowledgeArticles({...config(current),
      query:{leftId:left.id,leftVersion:left.version,rightId:right.id,rightVersion:right.version}}),'读取两个版本失败')
    if (current!==pairRequest) return
    comparison.value=data; names.value=[data.left.title,data.right.title]; confirmed.value=true; persist(true)
  } catch (e) {
    if (current!==pairRequest) return
    const status=problemStatus(e)
    if ([401,403,404,409].includes(status ?? 0)) {
      suspend(); resetPair()
      if (status===404 || status===409) void list()
    }
    error.value=status===404 ? '至少一份制度已不可见，请重新选择。'
      : status===409 ? '制度版本已变更，请重新选择当前版本。' : errorMessage(e,'读取失败，请重新核对。')
  } finally { if(current===pairRequest) reading.value=false }
}
function refresh() {
  suspend()
  if (!scope.value || document.visibilityState==='hidden' || !document.hasFocus()) return
  restore(); void list()
  if (confirmed.value) void compare()
}
function visibility() { if(document.visibilityState==='hidden') suspend(); else refresh() }
function search() { offset.value=0; keyword.value=term.value.trim(); void list() }
function move(change: number) { offset.value+=change; void list() }
watch(scope,()=>{ pair.value=[null,null]; term.value=keyword.value=''; offset.value=0; confirmed.value=false; refresh() },{flush:'sync'})
onMounted(()=>{refresh();timer=window.setInterval(refresh,30000);window.addEventListener('blur',suspend);window.addEventListener('focus',refresh);document.addEventListener('visibilitychange',visibility)})
onUnmounted(()=>{window.clearInterval(timer);window.removeEventListener('blur',suspend);window.removeEventListener('focus',refresh);document.removeEventListener('visibilitychange',visibility);suspend()})
</script>

<template>
  <main class="sop-compare">
    <header class="page-heading"><div><p><RouterLink to="/admin/knowledge">知识库</RouterLink></p><h1>制度版本对照</h1></div></header>
    <section class="panel">
      <h2>选择两份已发布制度</h2>
      <form @submit.prevent="search">
        <label for="sop-keyword">按标题检索</label>
        <input id="sop-keyword" v-model="term" maxlength="200"><el-button native-type="submit">检索</el-button>
      </form>
      <p v-if="listError" role="alert">{{ listError }}</p>
      <p v-else-if="listing" role="status">正在读取已发布制度…</p>
      <p v-else-if="!options.length">没有匹配的已发布制度。</p>
      <template v-else>
        <div class="table-wrap">
          <table>
            <thead><tr><th>标题</th><th>版本</th><th>选择位置</th></tr></thead>
            <tbody>
              <tr v-for="row in options" :key="row.id">
                <th scope="row">{{ row.title }}</th><td>{{ row.version }}</td>
                <td>
                  <el-button link :disabled="row.id===pair[1]?.id" @click="choose(0,row)">选为第一份</el-button>
                  <el-button link :disabled="row.id===pair[0]?.id" @click="choose(1,row)">选为第二份</el-button>
                </td>
              </tr>
            </tbody>
          </table>
        </div>
      </template>
      <div v-if="offset || total>limit">
        <el-button :disabled="listing || !offset" @click="move(-limit)">上一页</el-button>
        <el-button :disabled="listing || offset+limit>=total" @click="move(limit)">下一页</el-button>
      </div>
      <p>第一份：{{ names[0] || (pair[0] ? '已选版本 '+pair[0].version : '待选择') }} · 第二份：{{ names[1] || (pair[1] ? '已选版本 '+pair[1].version : '待选择') }}</p>
      <el-button type="primary" :disabled="reading || !pair[0] || !pair[1]" @click="compare">对照两个版本</el-button>
      <p v-if="error" role="alert">{{ error }}</p>
    </section>
    <section v-if="comparison" class="panel" aria-live="polite">
      <h2>依据对照</h2><p>核对时间 {{ date.format(new Date(comparison.readAt)) }}（上海）</p><p>现有记录未提供适用范围和版本替代关系。办理时限有分歧时，请知识负责人确认。</p>
      <div class="sources">
        <article v-for="source in [comparison.left,comparison.right]" :key="source.id">
          <h3>{{ source.title }}</h3><p>版本 {{ source.version }} · {{ source.category || '未分类' }}</p>
          <p>{{ source.publishedAt ? '发布时间 '+date.format(new Date(source.publishedAt))+'（上海）' : '未记录发布时间' }}</p>
          <p class="source-text">{{ source.content }}</p>
        </article>
      </div>
    </section>
  </main>
</template>

<style scoped>
.sop-compare { max-width:70rem; }.panel { padding:clamp(16px,3vw,28px); background:white; border:1px solid var(--color-border); border-radius:10px; margin-bottom:18px; }
h2,h3 { margin:0 0 12px; }h2 {font-size:1.15rem;}h3{font-size:1.05rem;}form { display:flex; align-items:center; flex-wrap:wrap; gap:10px; margin:16px 0; }
input {border:1px solid var(--color-border-strong);border-radius:4px;padding:9px;max-width:100%;font:inherit;}
.table-wrap {overflow-x:auto;}table{width:100%;border-collapse:collapse;}th,td{text-align:left;padding:8px;border-bottom:1px solid var(--color-border);}
.sources {display:grid;grid-template-columns:repeat(2,minmax(0,1fr));gap:24px;margin-top:18px;}.sources article{border-top:2px solid var(--color-brand-500);padding-top:14px;}
.source-text{white-space:pre-wrap;overflow-wrap:anywhere;line-height:1.7;}@media(max-width:680px){.sources{grid-template-columns:1fr;}}
thead th { white-space: nowrap; }
@media (max-width: 680px) {
  .table-wrap td:last-child { min-width: 6.3rem; }
  .table-wrap td:last-child .el-button { display: block; margin: 0; }
}
</style>
