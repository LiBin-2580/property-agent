<script setup lang="ts">
import { onMounted, ref, computed } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { cancelWorkOrder, confirmWorkOrderReopen, downloadFile, getWorkOrder, getWorkOrderTimeoutSettings, inspectWorkOrder, updateWorkOrderTimeoutSettings, rejectWorkOrder, setExpectedCompletion, uploadWorkOrderAttachments, type WorkOrderDetailResponse, type TimeoutSettingsResponse } from '@property-agent/api-client'
import { errorMessage } from '@/shared/api/errors'
import { useAuthStore } from '@/stores/auth'
import { canAssignWorkOrder, canCancelWorkOrder, canConfirmWorkOrderReopen, canInspectWorkOrder, canRejectWorkOrder, canSetExpectedCompletion, canManageTimeoutSettings } from './workOrderPermissions'
import { agentDecisionPath, hasAgentDecision as containsAgentDecision } from './workOrderDecision'
import { useWorkOrderAssignment } from './useWorkOrderAssignment'
import AttachmentGlyph from '@/shared/brand/AttachmentGlyph.vue'
import WorkOrderMark from '@/shared/brand/WorkOrderMark.vue'

const route=useRoute(), router=useRouter(), detail=ref<WorkOrderDetailResponse|null>(null), loading=ref(false), fileInput=ref<{click:()=>void}|null>(null)
const timeoutSettings = ref<TimeoutSettingsResponse|null>(null), timeoutLoading = ref(false)
const reopenSubmitting = ref(false)
const loadError = ref('')
const uploadState = ref<'idle' | 'uploading' | 'success' | 'error'>('idle')
const uploadMessage = ref('')
const assignment = useWorkOrderAssignment({ detail: () => detail.value, roles: () => auth.user?.roles || [],
  confirm: message => ElMessageBox.confirm(message, '确认人工派单', { type: 'warning', confirmButtonText: '提交派单请求' }),
  reload: load, success: message => ElMessage.success(message), error: message => ElMessage.error(message),
})
const { visible: assignmentVisible, status: assignmentStatus, candidates, candidateLoading, candidateError, repairerId, reason: assignmentReason, attempt: assignmentAttempt, locked: assignmentLocked, canResume: canResumeAssignment, selectedName } = assignment
const auth=useAuthStore()
const hasAgentDecision = computed(() => containsAgentDecision(detail.value))
const decisionPath = computed(() => agentDecisionPath(detail.value))
const confidenceText = computed(() => detail.value?.classificationConfidence == null
  ? '未提供'
  : `${(Number(detail.value.classificationConfidence) * 100).toFixed(1)}%`)
const confidenceClass = computed(() => {
  const value = Number(detail.value?.classificationConfidence ?? 0)
  if (value >= 0.9) return 'confidence-full'
  if (value >= 0.7) return 'confidence-high'
  if (value >= 0.4) return 'confidence-mid'
  return 'confidence-low'
})
const activeTab = ref('overview')
const canEditTimeout = computed(() => canManageTimeoutSettings(auth.user?.roles || []))
const recentEvents = computed(() => [...(detail.value?.timeline || [])].sort((a, b) => Date.parse(b.at) - Date.parse(a.at)).slice(0, 4))
const fullTimeline = computed(() => [...(detail.value?.timeline || [])].sort((a, b) => Date.parse(b.at) - Date.parse(a.at)))
const recordTabs = computed(() => {
  const items = [
    { id: 'overview', label: '现场' },
    { id: 'agent', label: 'Agent 决策' },
    { id: 'attachments', label: `附件 ${detail.value?.attachments?.length ?? 0}` },
    { id: 'timeline', label: `时间线 ${detail.value?.timeline.length ?? 0}` },
  ]
  if (canEditTimeout.value) items.push({ id: 'timeout', label: '时限' })
  return items
})
const categoryHead = computed(() => {
  const value = detail.value?.category?.trim()
  if (!value) return '尚未分类'
  return value.split('·')[0]?.trim() || value
})
const categoryTail = computed(() => {
  const value = detail.value?.category?.trim()
  if (!value) return '等待 Agent 给出分类'
  return value.split('·').slice(1).join(' · ').trim() || '现场报修'
})
const markTone = computed<'urgent' | 'progress' | 'done' | 'waiting' | 'neutral'>(() => {
  const status = detail.value?.status
  if (status === 'CLOSED') return 'done'
  if (status === 'CANCELLED' || status === 'REJECTED') return 'neutral'
  if (status === 'IN_PROGRESS' || status === 'PENDING_INSPECTION') return 'progress'
  return 'waiting'
})
const heroTone = computed(() => detail.value?.riskLevel === 'L3_RISK' ? 'danger' : detail.value?.riskLevel === 'EMERGENCY' ? 'accent' : 'neutral')
const communityName = computed(() => auth.user?.communityName || '当前小区')
const categoryPercent = computed(() => detail.value?.classificationConfidence == null ? '—' : confidenceText.value)
const uploadHint = computed(() => uploadState.value === 'uploading' ? '正在上传，请保持此页打开…' : uploadState.value === 'success' ? '附件已写入工单记录' : '')
const WORK_ORDER_STATUS_TEXT: Record<string, string> = {
  PENDING_INFO: '待补充信息', PENDING_ASSIGNMENT: '待派单', PENDING_ACCEPTANCE: '待接单',
  IN_PROGRESS: '处理中', PENDING_INSPECTION: '待验收', CLOSED: '已关闭', CANCELLED: '已取消', REJECTED: '已驳回',
}
const WORK_ORDER_RISK_TEXT: Record<string, string> = { NORMAL: '普通', EMERGENCY: '紧急', L3_RISK: '高风险 · L3' }
const ACTOR_TONE: Record<string, string> = { OWNER: 'accent', AGENT: 'info', STAFF: 'success', SYSTEM: 'waiting' }
const ACTION_TEXT: Record<string, string> = {
  ASSIGNED: '完成派单', ACCEPTED: '维修人员接单', STARTED: '开始处理', COMPLETED: '完工', INSPECTED: '验收',
  CLOSED: '关闭工单', REOPENED: '重开工单', CANCELLED: '取消工单', REJECTED: '驳回工单',
}
function formatTime(iso: string): string {
  return new Date(iso).toLocaleString('zh-CN', { hour12: false })
}
function formatEventTime(iso: string): string {
  const date = new Date(iso)
  return Number.isNaN(date.getTime()) ? iso : date.toLocaleString('zh-CN', { month: 'numeric', day: 'numeric', hour: '2-digit', minute: '2-digit', hour12: false })
}
function statusText(status?: string): string {
  return WORK_ORDER_STATUS_TEXT[status || ''] || status || '未提供'
}
function riskText(risk?: string): string {
  return WORK_ORDER_RISK_TEXT[risk || ''] || risk || '未提供'
}
function actionText(action: string): string {
  return ACTION_TEXT[action] || action
}
function actorTone(actorType?: string): string {
  return ACTOR_TONE[actorType || ''] || 'waiting'
}
function expectedText(): string {
  if (!detail.value?.expectedCompletionAt) return '未设置'
  return formatTime(detail.value.expectedCompletionAt)
}
function expectedHint(): string {
  if (!detail.value?.expectedCompletionAt) return '等待经理设置承诺时间'
  const diff = Date.parse(detail.value.expectedCompletionAt) - Date.now()
  if (!Number.isFinite(diff)) return '承诺时间待核对'
  if (diff <= 0) return '已超过承诺时间'
  const hours = Math.floor(diff / 3_600_000)
  const minutes = Math.floor((diff % 3_600_000) / 60_000)
  return `距承诺完成 ${hours} 小时 ${minutes} 分`
}
function openSourceConversation() {
  const source = detail.value?.source
  if (!source) return
  void router.push({
    name: 'admin-conversation-detail',
    params: { id: source.conversationId },
    hash: `#message-${source.sourceMessageId}`,
  })
}
const isOverdue = computed(() => {
  if (!detail.value) return false
  const s = detail.value.status
  const t = detail.value.timeline
  if (s === 'PENDING_ACCEPTANCE' && timeoutSettings.value) {
    const assigned = t.find(e => e.action === 'ASSIGNED')
    if (assigned?.at) {
      const deadline = new Date(assigned.at).getTime() + timeoutSettings.value.effectiveAcceptanceTimeoutMinutes * 60_000
      return Date.now() > deadline
    }
  }
  if (s === 'IN_PROGRESS' && detail.value.expectedCompletionAt) {
    return Date.now() > new Date(detail.value.expectedCompletionAt).getTime()
  }
  if (s === 'PENDING_INSPECTION' && timeoutSettings.value) {
    const completed = t.find(e => e.action === 'COMPLETED')
    if (completed?.at) {
      const deadline = new Date(completed.at).getTime() + timeoutSettings.value.effectiveInspectionTimeoutHours * 3_600_000
      return Date.now() > deadline
    }
  }
  return false
})
function stateConflict(error: unknown): boolean { return typeof error === 'object' && error !== null && ['STATE_CONFLICT','VERSION_CONFLICT'].includes(String((error as {code?:unknown}).code)) }
async function load(){loading.value=true;loadError.value='';try{const{data}=await getWorkOrder({path:{workOrderId:String(route.params.workOrderId)}});detail.value=data||null;if(detail.value&&canManageTimeoutSettings(auth.user?.roles||[])){await loadTimeoutSettings()}}catch(e){loadError.value=errorMessage(e,'加载工单详情失败');ElMessage.error(loadError.value)}finally{loading.value=false}}
async function loadTimeoutSettings(){if(!detail.value)return;timeoutLoading.value=true;try{const{data}=await getWorkOrderTimeoutSettings({path:{workOrderId:detail.value.id}});timeoutSettings.value=data||null}catch{timeoutSettings.value=null}finally{timeoutLoading.value=false}}
async function confirmReopen(){if(!detail.value||reopenSubmitting.value||!canConfirmWorkOrderReopen(detail.value.status,detail.value.reopenRequested,auth.user?.roles||[]))return;reopenSubmitting.value=true;try{await confirmWorkOrderReopen({path:{workOrderId:detail.value.id},headers:{'If-Match':detail.value.version||'0'},body:{approved:true}});ElMessage.success('工单已重开');await load()}catch(e){if(stateConflict(e)){await load();ElMessage.error('工单状态已变化，请重试');return}ElMessage.error(errorMessage(e,'操作失败'))}finally{reopenSubmitting.value=false}}
async function editTimeoutSettings(){if(!detail.value||!timeoutSettings.value)return;try{const{value}=await ElMessageBox.prompt('接单超时（分钟）','调整超时配置',{inputValue:String(timeoutSettings.value.effectiveAcceptanceTimeoutMinutes),inputValidator:v=>{const n=Number(v);return(n>0&&Number.isInteger(n))||'请输入正整数'}});const accMin=Number(value);const{value:insVal}=await ElMessageBox.prompt('验收超时（小时）','调整超时配置',{inputValue:String(timeoutSettings.value.effectiveInspectionTimeoutHours),inputValidator:v=>{const n=Number(v);return(n>0&&Number.isInteger(n))||'请输入正整数'}});const insHrs=Number(insVal);const{data}=await updateWorkOrderTimeoutSettings({path:{workOrderId:detail.value.id},headers:{'If-Match':timeoutSettings.value.version||'0'},body:{acceptanceTimeoutMinutes:accMin,inspectionTimeoutHours:insHrs}});timeoutSettings.value=data||null;ElMessage.success('超时配置已更新');await load()}catch(e){if(e instanceof Error&&e.name==='CanceledError')return;if(stateConflict(e)){await loadTimeoutSettings();ElMessage.error('配置已被其他人修改，请重试');return}ElMessage.error(errorMessage(e,'更新超时配置失败'))}}
async function action(kind:'cancel'|'reject'){if(!detail.value)return;try{const{value}=await ElMessageBox.prompt(kind==='cancel'?'请输入取消原因':'请输入驳回依据',kind==='cancel'?'取消工单':'驳回工单',{inputValidator:v=>!!v.trim()||'请输入原因'});const options={path:{workOrderId:detail.value.id},headers:{'If-Match':detail.value.version||'0'},body:{reason:value}};if(kind==='cancel')await cancelWorkOrder(options);else await rejectWorkOrder(options);ElMessage.success(kind==='cancel'?'工单已取消':'工单已驳回');await load()}catch(e){if(e instanceof Error&&e.name==='CanceledError')return;if(stateConflict(e)){await load();ElMessage.error('工单状态已变化，请重试');return}ElMessage.error(errorMessage(e,'操作失败'))}}
async function expected(){if(!detail.value)return;try{const{value}=await ElMessageBox.prompt('请输入 ISO 时间','调整预计完成时间',{inputValue:detail.value.expectedCompletionAt||''});await setExpectedCompletion({path:{workOrderId:detail.value.id},headers:{'If-Match':detail.value.version||'0'},body:{expectedCompletionAt:value}});ElMessage.success('预计完成时间已更新');await load()}catch(e){if(e instanceof Error&&e.name==='CanceledError')return;if(stateConflict(e)){await load();ElMessage.error('工单状态已变化，请重试');return}ElMessage.error(errorMessage(e,'更新失败'))}}
async function inspect(passed:boolean){if(!detail.value)return;try{const{value}=await ElMessageBox.prompt(passed?'请填写验收结论':'请填写未通过原因',passed?'验收通过':'验收不通过',{inputValidator:v=>!!v.trim()||'请填写验收意见'});await inspectWorkOrder({path:{workOrderId:detail.value.id},headers:{'If-Match':detail.value.version||'0'},body:{passed,comment:value}});ElMessage.success(passed?'工单已验收关闭':'工单已退回处理中');await load()}catch(e){if(e instanceof Error&&e.name==='CanceledError')return;if(stateConflict(e)){await load();ElMessage.error('工单状态或版本已变化，请重新验收');return}ElMessage.error(errorMessage(e,'验收失败，请重试'))}}
async function upload(event:unknown){if(!detail.value)return;const input=event as {target?:{files?:File[];value?:string}};const files=Array.from(input.target?.files||[]);if(!files.length)return;if(files.length>9||files.some(file=>file.size>10*1024*1024)){uploadState.value='error';uploadMessage.value='附件最多 9 张，单张不超过 10 MiB';return}uploadState.value='uploading';uploadMessage.value=`正在上传 ${files.length} 个附件…`;try{await uploadWorkOrderAttachments({path:{workOrderId:detail.value.id},body:{files}});uploadState.value='success';uploadMessage.value=`已上传 ${files.length} 个附件`;ElMessage.success('附件已上传');await load()}catch(e){uploadState.value='error';uploadMessage.value=errorMessage(e,'附件上传失败');ElMessage.error(uploadMessage.value)}finally{if(input.target)input.target.value=''}}
async function download(fileId:string,name:string){try{const{data}=await downloadFile({path:{fileId}});if(data){const url=URL.createObjectURL(data);const a=document.createElement('a');a.href=url;a.download=name;a.click();URL.revokeObjectURL(url)}}catch(e){ElMessage.error(errorMessage(e,'下载失败'))}}
function formatBytes(size: number | undefined): string {
  if (size == null) return '文件大小未提供'
  return size < 1024 * 1024 ? `${(size / 1024).toFixed(0)} KB` : `${(size / (1024 * 1024)).toFixed(1)} MB`
}
function moveTab(event: { key: string; preventDefault: () => void; target: unknown }) {
  const keys = ['ArrowLeft', 'ArrowRight', 'Home', 'End']
  if (!keys.includes(event.key)) return
  event.preventDefault()
  const eventTarget = event.target as { id?: string } | null
  const focusedIndex = recordTabs.value.findIndex((tab) => `record-tab-${tab.id}` === eventTarget?.id)
  const current = focusedIndex >= 0 ? focusedIndex : recordTabs.value.findIndex((tab) => tab.id === activeTab.value)
  let next = current
  if (event.key === 'ArrowRight') next = (current + 1) % recordTabs.value.length
  if (event.key === 'ArrowLeft') next = (current - 1 + recordTabs.value.length) % recordTabs.value.length
  if (event.key === 'Home') next = 0
  if (event.key === 'End') next = recordTabs.value.length - 1
  const target = recordTabs.value[next]
  if (target) activeTab.value = target.id
}

onMounted(load)
</script>

<template>
  <section v-loading="loading" class="workorder-detail-page p018-workorder-detail">
    <header class="record-command p018-glass">
      <div class="command-left">
        <button class="p018-icon-btn command-back" type="button" aria-label="返回工单列表" @click="router.push({ name: 'admin-workorders' })">
          <svg viewBox="0 0 20 20" fill="none" aria-hidden="true"><path d="M15 10H5m5-5-5 5 5 5" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round" /></svg>
        </button>
        <div class="command-title">
          <span class="p018-eyebrow">工单详情</span>
          <strong>{{ detail?.no || detail?.id || '读取中' }}</strong>
        </div>
      </div>
      <div v-if="detail" class="command-actions" aria-label="工单操作">
        <el-button v-if="canAssignWorkOrder(detail.status, auth.user?.roles || []) || canResumeAssignment" type="primary" :loading="assignmentStatus === 'loading'" :disabled="assignmentStatus === 'loading'" @click="assignment.open">{{ assignmentAttempt ? '安全重试派单' : '人工派单' }}</el-button>
        <el-button v-if="canConfirmWorkOrderReopen(detail.status, detail.reopenRequested, auth.user?.roles || [])" type="primary" :loading="reopenSubmitting" :disabled="reopenSubmitting" @click="confirmReopen">确认重开</el-button>
        <el-button v-if="canSetExpectedCompletion(detail.status, auth.user?.roles || [])" @click="expected">调整预计完成</el-button>
        <el-button v-if="canRejectWorkOrder(detail.status, auth.user?.roles || [])" type="warning" plain @click="action('reject')">驳回工单</el-button>
        <el-button v-if="canCancelWorkOrder(detail.status, auth.user?.roles || [])" type="danger" plain @click="action('cancel')">取消工单</el-button>
        <el-button v-if="canInspectWorkOrder(detail.status, auth.user?.roles || [])" type="warning" @click="inspect(false)">验收不通过</el-button>
        <el-button v-if="canInspectWorkOrder(detail.status, auth.user?.roles || [])" type="primary" @click="inspect(true)">验收通过</el-button>
      </div>
    </header>

    <div v-if="loading && !detail" class="record-skeleton" aria-busy="true">
      <div class="p018-skeleton skeleton-hero" />
      <div class="skeleton-line-row">
        <span class="p018-skeleton skeleton-line" />
        <span class="p018-skeleton skeleton-line short" />
      </div>
      <div class="skeleton-grid">
        <div class="p018-skeleton skeleton-block" />
        <div class="p018-skeleton skeleton-block" />
      </div>
    </div>

    <div v-else-if="loadError && !detail" class="record-state" role="alert">
      <span class="state-mark" aria-hidden="true"><WorkOrderMark tone="urgent" size="md" /></span>
      <div>
        <p class="p018-eyebrow">Record unavailable</p>
        <h1>这张工单暂时没有接上</h1>
        <p>{{ loadError }}。如果持续失败，把工单编号和当前页面地址发给值班经理。</p>
      </div>
      <button class="p018-btn p018-btn-primary" type="button" @click="load">重新读取</button>
    </div>

    <div v-else-if="!detail" class="record-state">
      <span class="state-mark" aria-hidden="true"><WorkOrderMark tone="neutral" size="md" /></span>
      <div>
        <p class="p018-eyebrow">Not found</p>
        <h1>工单不存在或已无权查看</h1>
        <p>这张工单可能已归档，或不在当前账号的可见范围内。</p>
      </div>
      <button class="p018-btn p018-btn-quiet" type="button" @click="router.push({ name: 'admin-workorders' })">返回工单列表</button>
    </div>

    <template v-if="detail">
      <section class="record-hero" :class="`hero-${heroTone}`">
        <div class="hero-copy">
          <div class="hero-kicker">
            <span class="hero-code p018-mono">{{ detail.no || detail.id }}</span>
            <span class="hero-category">{{ categoryHead }}</span>
            <span v-if="isOverdue" class="p018-pill p018-pill-danger">已超时</span>
            <span v-if="detail.reopenRequested" class="p018-pill p018-pill-warning">业主申请重开</span>
            <span v-if="detail.cancelRequested" class="p018-pill p018-pill-warning">待处理取消申请</span>
          </div>
          <div class="hero-headline">
            <span class="hero-mark"><WorkOrderMark :tone="markTone" size="lg" /></span>
            <div>
              <p class="hero-address">{{ communityName }} · {{ detail.unitName || '房屋信息未提供' }}</p>
              <h1>{{ detail.unitName || '工单详情' }}</h1>
              <p class="hero-owner">{{ detail.ownerName || '业主未提供' }}<span v-if="detail.category"> · {{ detail.category }}</span></p>
            </div>
          </div>
          <div class="hero-badges">
            <span class="p018-pill p018-pill-info">{{ statusText(detail.status) }}</span>
            <span class="p018-pill" :class="detail.riskLevel === 'EMERGENCY' || detail.riskLevel === 'L3_RISK' ? 'p018-pill-danger' : 'p018-pill-success'">{{ riskText(detail.riskLevel) }}</span>
            <span class="p018-pill">版本 {{ detail.version || '—' }}</span>
          </div>
        </div>
        <aside class="hero-snapshot" aria-label="工单摘要">
          <p class="p018-eyebrow">工单摘要</p>
          <dl class="hero-facts">
            <div>
              <dt>分类</dt>
              <dd>{{ categoryHead }}</dd>
              <span>{{ categoryTail }}</span>
            </div>
            <div>
              <dt>维修人员</dt>
              <dd>{{ detail.assignedRepairerName || '尚未分派' }}</dd>
              <span v-if="detail.recommendedRepairerName">Agent 推荐：{{ detail.recommendedRepairerName }}</span>
              <span v-else>按当前分派记录展示</span>
            </div>
            <div>
              <dt>承诺完成</dt>
              <dd>{{ detail.expectedCompletionAt ? formatEventTime(detail.expectedCompletionAt) : '未设置' }}</dd>
              <span>{{ expectedHint() }}</span>
            </div>
            <div>
              <dt>进入时间</dt>
              <dd>{{ formatEventTime(detail.createdAt) }}</dd>
              <span>{{ detail.timeline.length }} 条已记录事件</span>
            </div>
          </dl>
        </aside>
      </section>

      <nav class="record-tabs p018-glass" role="tablist" aria-label="工单详情分区" @keydown="moveTab">
        <button
          v-for="tab in recordTabs"
          :id="`record-tab-${tab.id}`"
          :key="tab.id"
          type="button"
          role="tab"
          :aria-selected="activeTab === tab.id"
          :aria-controls="`record-panel-${tab.id}`"
          :tabindex="activeTab === tab.id ? 0 : -1"
          :class="{ 'is-active': activeTab === tab.id }"
          @click="activeTab = tab.id"
        >
          <span>{{ tab.label }}</span>
        </button>
      </nav>

      <div :id="`record-panel-${activeTab}`" class="record-panel" role="tabpanel" :aria-labelledby="`record-tab-${activeTab}`">
        <template v-if="activeTab === 'overview'">
          <div class="record-columns">
            <div class="record-main">
              <section class="paper-block">
                <header class="block-head">
                  <div>
                    <p class="p018-eyebrow">现场与分类</p>
                    <h2>问题与现场</h2>
                  </div>
                  <span class="block-caption">工单基础字段</span>
                </header>
                <div class="category-banner">
                  <div class="category-main">
                    <span class="category-label">分类</span>
                    <strong>{{ categoryHead }}</strong>
                    <p>{{ categoryTail }}</p>
                  </div>
                  <div class="confidence-block">
                    <span>Agent 置信度</span>
                    <strong>{{ categoryPercent }}</strong>
                    <div class="confidence-track" aria-hidden="true"><i :class="confidenceClass" /></div>
                    <small>{{ detail.classifiedAt ? formatEventTime(detail.classifiedAt) + ' 已分类' : '分类时间未提供' }}</small>
                  </div>
                </div>
                <p class="record-description">{{ detail.description || '未提供问题描述' }}</p>
                <dl class="fact-grid">
                  <div><dt>工单编号</dt><dd class="p018-mono">{{ detail.no || detail.id }}</dd></div>
                  <div><dt>风险等级</dt><dd>{{ riskText(detail.riskLevel) }}</dd></div>
                  <div><dt>房屋</dt><dd>{{ detail.unitName || '未提供' }}</dd></div>
                  <div><dt>业主</dt><dd>{{ detail.ownerName || '未提供' }}</dd></div>
                  <div><dt>预计完成</dt><dd>{{ expectedText() }}</dd></div>
                  <div><dt>当前状态</dt><dd>{{ statusText(detail.status) }}</dd></div>
                </dl>
                <div v-if="detail.cancelRequestReason" class="record-note note-warning"><strong>取消申请说明</strong><span>{{ detail.cancelRequestReason }}</span></div>
                <div v-if="detail.rejectReason" class="record-note"><strong>驳回依据</strong><span>{{ detail.rejectReason }}</span></div>
                <div v-if="detail.ownerFeedback" class="record-note"><strong>业主反馈</strong><span>{{ detail.ownerFeedback }}</span></div>
                <div v-if="detail.closedWithoutOwnerConfirmation" class="record-note note-warning"><strong>关闭说明</strong><span>工单已在未获得业主确认的情况下关闭。</span></div>
                <div class="source-card" aria-label="工单来源">
                  <span class="source-icon" aria-hidden="true"><WorkOrderMark tone="progress" size="sm" /></span>
                  <div class="source-copy">
                    <strong>来源会话</strong>
                    <template v-if="detail.source">
                      <span>来源消息 <span class="p018-mono">{{ detail.source.sourceMessageId }}</span></span>
                      <button type="button" class="source-link" @click="openSourceConversation">打开会话并定位来源消息 →</button>
                    </template>
                    <span v-else-if="detail.source === null">该工单没有会话来源记录</span>
                    <span v-else>当前服务版本未提供来源记录</span>
                  </div>
                </div>
              </section>

              <section class="paper-block attachment-block">
                <header class="block-head">
                  <div>
                    <p class="p018-eyebrow">现场材料</p>
                    <h2>附件</h2>
                  </div>
                  <button class="p018-btn p018-btn-quiet" type="button" @click="fileInput?.click()">上传附件</button>
                  <input ref="fileInput" hidden type="file" multiple accept="image/jpeg,image/png,image/webp" @change="upload" />
                </header>
                <div v-if="detail.attachments?.length" class="attachment-strip">
                  <button v-for="(file, index) in detail.attachments" :key="file.fileId" class="attachment-card" type="button" @click="download(file.fileId, file.fileName || 'download')">
                    <AttachmentGlyph :index="index + 1" :image="file.mimeType?.startsWith('image/')" />
                    <span class="attachment-copy">
                      <strong>{{ file.fileName || '未命名附件' }}</strong>
                      <small>{{ formatBytes(file.sizeBytes) }} · {{ file.mimeType || '类型未提供' }}</small>
                    </span>
                  </button>
                </div>
                <div v-else class="inline-empty">
                  <span>现场还没有附件。</span>
                  <button type="button" class="source-link" @click="fileInput?.click()">添加第一张现场照片 →</button>
                </div>
                <div v-if="uploadState !== 'idle'" class="upload-feedback" :class="`upload-${uploadState}`" :role="uploadState === 'error' ? 'alert' : 'status'">
                  <span class="upload-dot" aria-hidden="true" />
                  <div>
                    <strong>{{ uploadMessage }}</strong>
                    <small v-if="uploadHint">{{ uploadHint }}</small>
                  </div>
                  <button v-if="uploadState === 'error'" type="button" class="source-link" @click="fileInput?.click()">重新选择</button>
                </div>
              </section>
            </div>

            <aside class="record-side">
              <section class="paper-block timeline-block">
                <header class="block-head">
                  <div>
                    <p class="p018-eyebrow">处理记录</p>
                    <h2>最近时间线</h2>
                  </div>
                  <button class="source-link" type="button" @click="activeTab = 'timeline'">完整时间线 →</button>
                </header>
                <ol v-if="recentEvents.length" class="timeline-list">
                  <li v-for="event in recentEvents" :key="event.id" class="timeline-item" :class="`actor-${actorTone(event.actorType)}`">
                    <span class="timeline-node" aria-hidden="true" />
                    <div class="timeline-copy">
                      <div class="timeline-head"><strong>{{ actionText(event.action) }}</strong><time :datetime="event.at">{{ formatEventTime(event.at) }}</time></div>
                      <span class="timeline-actor">{{ event.actorName || event.actorType }}</span>
                      <p v-if="event.comment">{{ event.comment }}</p>
                    </div>
                  </li>
                </ol>
                <div v-else class="inline-empty">暂无处理记录。</div>
              </section>

              <section v-if="detail.assignmentHistory?.length" class="paper-block assignment-block">
                <header class="block-head">
                  <div>
                    <p class="p018-eyebrow">Assignments</p>
                    <h2>分派记录</h2>
                  </div>
                </header>
                <ol class="assignment-list">
                  <li v-for="(item, index) in detail.assignmentHistory" :key="`${item.id}-${index}`">
                    <div>
                      <strong>{{ item.repairerName }}</strong>
                      <span>{{ item.status }} · {{ formatEventTime(item.assignedAt) }}</span>
                      <small v-if="item.acceptedAt">接单 {{ formatEventTime(item.acceptedAt) }}</small>
                      <small v-if="item.rejectReason">{{ item.rejectReason }}</small>
                    </div>
                  </li>
                </ol>
              </section>
            </aside>
          </div>
        </template>

        <template v-else-if="activeTab === 'agent'">
          <section class="paper-block decision-block">
            <header class="block-head">
              <div>
                <p class="p018-eyebrow">分类依据</p>
                <h2>维修 Agent 决策</h2>
              </div>
              <span class="p018-pill p018-pill-success">可信决策</span>
            </header>
            <div v-if="!hasAgentDecision" class="inline-empty">等待 Agent 决策；当前没有可展示的已落库结果。</div>
            <div v-else class="decision-grid">
              <article class="decision-card decision-primary">
                <span class="decision-label">分类结果</span>
                <strong>{{ detail.category || '未提供' }}</strong>
                <div class="confidence-inline"><span>置信度</span><strong>{{ confidenceText }}</strong><div class="confidence-track"><i :class="confidenceClass" /></div></div>
              </article>
              <article class="decision-card">
                <span class="decision-label">风险等级</span>
                <strong>{{ riskText(detail.riskLevel) }}</strong>
                <small v-if="detail.l3Reason">{{ detail.l3Reason }}</small>
              </article>
              <article class="decision-card">
                <span class="decision-label">推荐维修人员</span>
                <strong>{{ detail.recommendedRepairerName || '未提供' }}</strong>
                <small>{{ detail.recommendedRepairerId || '无推荐 ID' }}</small>
              </article>
              <article class="decision-card">
                <span class="decision-label">分类时间</span>
                <strong>{{ detail.classifiedAt ? formatEventTime(detail.classifiedAt) : '未提供' }}</strong>
                <small>来自已落库决策字段</small>
              </article>
            </div>
            <dl v-if="hasAgentDecision" class="decision-kv">
              <div><dt>决策/执行记录</dt><dd>{{ decisionPath }}</dd></div>
              <div class="decision-full"><dt>推荐理由</dt><dd>{{ detail.recommendationReason || '未提供' }}</dd></div>
            </dl>
            <div class="ai-note">
              <span class="ai-note-mark" aria-hidden="true"><WorkOrderMark tone="progress" size="sm" /></span>
              <div>
                <strong>引用依据与边界</strong>
                <p>页面只展示已经落库的分类、推荐和执行事实，不推演模型思路，也不补写推荐依据。Agent 的原始推理不会出现在这里。</p>
              </div>
            </div>
          </section>
        </template>

        <template v-else-if="activeTab === 'attachments'">
          <section class="paper-block">
            <header class="block-head">
              <div>
                <p class="p018-eyebrow">现场材料</p>
                <h2>现场与处理附件</h2>
              </div>
              <button class="p018-btn p018-btn-primary" type="button" @click="fileInput?.click()">上传附件</button>
              <input ref="fileInput" hidden type="file" multiple accept="image/jpeg,image/png,image/webp" @change="upload" />
            </header>
            <div v-if="detail.attachments?.length" class="attachment-wall">
              <button v-for="(file, index) in detail.attachments" :key="file.fileId" class="attachment-tile" type="button" @click="download(file.fileId, file.fileName || 'download')">
                <AttachmentGlyph :index="index + 1" :image="file.mimeType?.startsWith('image/')" />
                <strong>{{ file.fileName || '未命名附件' }}</strong>
                <small>{{ formatBytes(file.sizeBytes) }} · {{ file.mimeType || '类型未提供' }}</small>
              </button>
            </div>
            <div v-else class="inline-empty">暂无附件。支持 JPEG/PNG/WebP，单张 ≤10 MiB、最多 9 张。</div>
            <div v-if="uploadState !== 'idle'" class="upload-feedback" :class="`upload-${uploadState}`" :role="uploadState === 'error' ? 'alert' : 'status'">
              <span class="upload-dot" aria-hidden="true" />
              <div><strong>{{ uploadMessage }}</strong><small v-if="uploadHint">{{ uploadHint }}</small></div>
              <button v-if="uploadState === 'error'" type="button" class="source-link" @click="fileInput?.click()">重新选择</button>
            </div>
          </section>
        </template>

        <template v-else-if="activeTab === 'timeline'">
          <section class="paper-block">
            <header class="block-head">
              <div>
                <p class="p018-eyebrow">处理记录</p>
                <h2>完整时间线</h2>
              </div>
              <span class="block-caption">状态变化与处理说明来自同一工单事件记录</span>
            </header>
            <div v-if="!fullTimeline.length" class="inline-empty">暂无工单事件。</div>
            <ol v-else class="timeline-list timeline-full">
              <li v-for="event in fullTimeline" :key="event.id" class="timeline-item" :class="`actor-${actorTone(event.actorType)}`">
                <span class="timeline-node" aria-hidden="true" />
                <div class="timeline-copy">
                  <div class="timeline-head"><strong>{{ actionText(event.action) }}</strong><time :datetime="event.at">{{ formatTime(event.at) }}</time></div>
                  <span class="timeline-actor">{{ event.actorName || event.actorType }}</span>
                  <p v-if="event.fromState || event.toState" class="timeline-state">{{ statusText(event.fromState) }} → {{ statusText(event.toState) }}</p>
                  <p v-if="event.comment">{{ event.comment }}</p>
                  <small v-if="event.approvalRequestId" class="timeline-approval">关联审批 {{ event.approvalRequestId }}</small>
                </div>
              </li>
            </ol>
          </section>
        </template>

        <template v-else-if="activeTab === 'timeout' && canEditTimeout">
          <section class="paper-block">
            <header class="block-head">
              <div>
                <p class="p018-eyebrow">时限配置</p>
                <h2>工单超时配置</h2>
              </div>
              <el-button v-if="timeoutSettings" @click="editTimeoutSettings">调整配置</el-button>
            </header>
            <div v-loading="timeoutLoading">
              <div v-if="!timeoutSettings && !timeoutLoading" class="inline-empty">无法加载超时配置。</div>
              <dl v-else-if="timeoutSettings" class="timeout-grid">
                <div><dt>接单超时</dt><dd>{{ timeoutSettings.effectiveAcceptanceTimeoutMinutes }} <small>分钟</small></dd></div>
                <div><dt>验收超时</dt><dd>{{ timeoutSettings.effectiveInspectionTimeoutHours }} <small>小时</small></dd></div>
                <div><dt>配置来源</dt><dd>{{ timeoutSettings.source === 'OVERRIDE' ? '单工单覆盖' : '租户默认' }}</dd></div>
                <div><dt>配置版本</dt><dd class="p018-mono">{{ timeoutSettings.version }}</dd></div>
              </dl>
            </div>
          </section>
        </template>
      </div>
    </template>

    <el-dialog v-model="assignmentVisible" class="p018-dialog" modal-class="p018-overlay" title="人工派单" width="min(560px, 94vw)" append-to-body :close-on-click-modal="false" :close-on-press-escape="assignmentStatus !== 'loading'" :show-close="assignmentStatus !== 'loading'">
      <div class="dialog-intro">
        <span class="dialog-mark" aria-hidden="true"><WorkOrderMark tone="waiting" size="md" /></span>
        <div>
          <p class="p018-eyebrow">Manual dispatch</p>
          <p>Agent 推荐：{{ detail?.recommendedRepairerName || '暂无推荐，可直接选择维修人员' }}</p>
        </div>
      </div>
      <el-alert v-if="assignmentAttempt" type="warning" :closable="false" title="上次请求结果未确认，人员和原因已锁定；安全重试将复用完整原请求。" />
      <el-form label-position="top">
        <el-form-item label="维修人员" required>
          <el-input v-if="assignmentAttempt" :model-value="selectedName" disabled />
          <el-select v-else v-model="repairerId" class="assignment-repairer-select" filterable :loading="candidateLoading" :disabled="assignmentLocked || candidateLoading || !!candidateError" placeholder="搜索并选择维修人员" no-match-text="没有匹配的维修人员" no-data-text="当前小区没有符合资格的维修人员">
            <el-option v-for="candidate in candidates" :key="candidate.id" :value="candidate.id" :label="candidate.name" />
          </el-select>
        </el-form-item>
        <p v-if="candidateLoading && !assignmentAttempt" role="status">正在加载维修人员…</p>
        <el-alert v-if="candidateError && !assignmentAttempt" type="error" :closable="false" :title="candidateError" />
        <el-button v-if="candidateError && !assignmentAttempt" @click="assignment.loadCandidates">重新查询</el-button>
        <el-empty v-if="!candidateLoading && !candidateError && !candidates.length && !assignmentAttempt" description="当前小区没有符合资格的维修人员" :image-size="58" />
        <el-form-item label="派单原因" required>
          <el-input v-model="assignmentReason" type="textarea" :rows="3" maxlength="500" show-word-limit :disabled="assignmentLocked" placeholder="请输入 1 至 500 个字符的派单原因" />
        </el-form-item>
      </el-form>
      <p class="dialog-note">本次选择：{{ selectedName || '尚未选择' }}。紧急工单仍需审批，高风险工单仍转人工处理。</p>
      <template #footer>
        <el-button :disabled="assignmentStatus === 'loading'" @click="assignmentVisible = false">取消</el-button>
        <el-button type="primary" :loading="assignmentStatus === 'loading'" :disabled="assignmentStatus === 'loading' || (!assignmentAttempt && (candidateLoading || !!candidateError || !selectedName || !assignmentReason.trim()))" @click="assignment.submit">{{ assignmentAttempt ? '使用原请求安全重试' : '确认人员和原因' }}</el-button>
      </template>
    </el-dialog>
  </section>
</template>

<style scoped>
.workorder-detail-page {
  display: grid;
  gap: var(--spacing-3);
  min-width: 0;
}

.record-command {
  position: sticky;
  top: 0;
  z-index: 20;
  display: flex;
  min-height: 64px;
  align-items: center;
  justify-content: space-between;
  gap: var(--spacing-4);
  padding: 10px 14px;
  border-radius: var(--p018-radius-md);
}

.command-left,
.command-title,
.hero-headline,
.block-head,
.timeline-head,
.dialog-intro {
  display: flex;
  align-items: center;
}

.command-left {
  min-width: 0;
  gap: var(--spacing-3);
}

.command-back svg {
  width: 19px;
  height: 19px;
}

.command-title {
  min-width: 0;
  flex-direction: column;
  align-items: flex-start;
  gap: 1px;
}

.command-title strong {
  overflow: hidden;
  color: var(--p018-ink);
  font-family: var(--p018-font-mono);
  font-size: 13px;
  font-weight: 600;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.command-actions {
  display: flex;
  flex-wrap: wrap;
  justify-content: flex-end;
  gap: 6px;
}

.command-actions :deep(.el-button) {
  min-height: 34px;
  padding: 0 13px;
  font-size: 12px;
}

.record-skeleton,
.record-state {
  min-height: 520px;
  padding: var(--spacing-6);
  border: 1px solid var(--p018-border);
  border-radius: var(--p018-radius-md);
  background: var(--p018-paper-raised);
}

.record-skeleton {
  display: grid;
  align-content: start;
  gap: var(--spacing-4);
}

.skeleton-hero {
  height: 220px;
  border-radius: var(--p018-radius-md);
}

.skeleton-line-row {
  display: flex;
  gap: var(--spacing-3);
}

.skeleton-line {
  width: 36%;
  height: 16px;
}

.skeleton-line.short {
  width: 18%;
}

.skeleton-grid {
  display: grid;
  grid-template-columns: 1.2fr 0.8fr;
  gap: var(--spacing-4);
}

.skeleton-block {
  height: 180px;
  border-radius: var(--p018-radius-md);
}

.record-state {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  justify-content: center;
  gap: var(--spacing-4);
}

.record-state h1 {
  margin: 4px 0 0;
  color: var(--p018-ink);
  font-family: var(--p018-font-display);
  font-size: 28px;
  font-weight: 600;
  letter-spacing: 0.01em;
  line-height: 1.3;
}

.record-state p:last-child {
  max-width: 520px;
  margin: 8px 0 0;
  color: var(--p018-ink-muted);
  line-height: 1.65;
}

.state-mark {
  width: 52px;
  height: 52px;
}

.record-hero {
  display: grid;
  grid-template-columns: minmax(0, 1.25fr) minmax(360px, 0.75fr);
  overflow: hidden;
  border: 1px solid var(--p018-border);
  border-radius: var(--p018-radius-md);
  background:
    radial-gradient(circle at 88% 4%, var(--p018-brass-soft), transparent 38%),
    linear-gradient(135deg, var(--p018-paper-raised), var(--p018-paper-sunk));
  box-shadow: var(--p018-shadow-soft);
}

.hero-accent {
  border-top: 3px solid var(--p018-accent);
}

.hero-danger {
  border-top: 3px solid var(--p018-danger);
}

.hero-processing {
  border-top: 3px solid var(--p018-info);
}

.hero-copy {
  display: flex;
  flex-direction: column;
  justify-content: center;
  padding: 20px 22px;
}

.hero-snapshot {
  display: flex;
  flex-direction: column;
  justify-content: center;
  padding: 20px;
  border-left: 1px solid var(--p018-border);
  background: color-mix(in srgb, var(--p018-paper-sunk) 58%, transparent);
}

.hero-kicker {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
}

.hero-code {
  display: inline-flex;
  min-height: 26px;
  align-items: center;
  padding: 0 9px;
  border: 1px solid var(--p018-border);
  border-radius: var(--p018-radius-xs);
  background: color-mix(in srgb, var(--p018-paper-raised) 74%, transparent);
  color: var(--p018-accent-deep);
  font-size: 12px;
}

.hero-category {
  color: var(--p018-ink-muted);
  font-size: 12px;
}

.hero-headline {
  align-items: flex-start;
  gap: var(--spacing-3);
  margin-top: 14px;
}

.hero-mark {
  margin-top: 2px;
}

.hero-address {
  margin: 0;
  color: var(--p018-ink-muted);
  font-size: 12px;
}

.hero-headline h1 {
  margin: 2px 0 0;
  color: var(--p018-ink);
  font-family: var(--p018-font-display);
  font-size: 31px;
  font-weight: 600;
  letter-spacing: 0.01em;
  line-height: 1.28;
}

.hero-owner {
  margin: 4px 0 0;
  color: var(--p018-ink-muted);
  font-size: 13px;
  line-height: 1.6;
}

.hero-badges {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  margin-top: 12px;
}

.hero-facts {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 12px 18px;
  margin: 10px 0 0;
  padding-top: 12px;
  border-top: 1px solid var(--p018-border);
}

.hero-facts div {
  display: grid;
  min-width: 0;
  gap: 2px;
}

.hero-facts dt {
  color: var(--p018-ink-muted);
  font-size: 12px;
}

.hero-facts dd {
  overflow: hidden;
  margin: 0;
  color: var(--p018-ink);
  font-size: 13px;
  font-weight: 600;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.hero-facts span {
  overflow: hidden;
  color: var(--p018-ink-muted);
  font-size: 12px;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.record-tabs {
  position: sticky;
  top: 70px;
  z-index: 12;
  display: flex;
  gap: 2px;
  overflow-x: auto;
  padding: 4px;
  border-radius: 999px;
  scrollbar-width: none;
}

.record-tabs::-webkit-scrollbar {
  display: none;
}

.record-tabs button {
  display: inline-flex;
  min-height: 38px;
  align-items: center;
  gap: 7px;
  padding: 0 14px;
  border: 0;
  border-radius: 999px;
  background: transparent;
  color: var(--p018-ink-muted);
  font: inherit;
  font-size: 12px;
  font-weight: 600;
  white-space: nowrap;
  cursor: pointer;
  transition: background-color var(--p018-quick) ease, color var(--p018-quick) ease, transform var(--p018-press) var(--p018-ease-press);
}

.record-tabs button:hover {
  color: var(--p018-ink);
}

.record-tabs button:active {
  transform: scale(0.98);
}

.record-tabs button.is-active {
  background: var(--p018-paper-raised);
  color: var(--p018-ink);
  box-shadow: 0 2px 8px color-mix(in srgb, var(--p018-ridge) 12%, transparent), inset 0 1px 0 var(--p018-specular);
}

.record-panel {
  min-width: 0;
  animation: p018-reveal 220ms var(--p018-ease-out) both;
}

.record-columns {
  display: grid;
  grid-template-columns: minmax(0, 1.35fr) minmax(300px, 0.65fr);
  gap: var(--spacing-3);
  align-items: start;
}

.record-main,
.record-side {
  display: grid;
  gap: var(--spacing-3);
  min-width: 0;
}

.paper-block {
  min-width: 0;
  padding: 18px;
  border: 1px solid var(--p018-border);
  border-radius: var(--p018-radius-md);
  background: var(--p018-paper-raised);
  box-shadow: var(--p018-shadow-soft);
}

.block-head {
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--spacing-3);
  margin-bottom: 14px;
}

.block-head h2 {
  margin: 3px 0 0;
  color: var(--p018-ink);
  font-family: var(--p018-font-display);
  font-size: 21px;
  font-weight: 600;
  letter-spacing: 0.01em;
  line-height: 1.3;
}

.block-caption {
  align-self: flex-end;
  color: var(--p018-ink-muted);
  font-size: 12px;
}

.category-banner {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 190px;
  gap: var(--spacing-3);
  padding: 14px;
  border: 1px solid var(--p018-border);
  border-radius: var(--p018-radius-sm);
  background: var(--p018-paper-sunk);
}

.category-main {
  min-width: 0;
}

.category-label {
  color: var(--p018-ink-muted);
  font-size: 12px;
}

.category-main strong {
  display: block;
  margin-top: 2px;
  color: var(--p018-ink);
  font-size: 18px;
  line-height: 1.35;
}

.category-main p {
  margin: 3px 0 0;
  color: var(--p018-ink-muted);
  font-size: 12px;
}

.confidence-block {
  display: grid;
  align-content: center;
  gap: 3px;
  padding-left: 14px;
  border-left: 1px solid var(--p018-border);
}

.confidence-block > span,
.confidence-block small {
  color: var(--p018-ink-muted);
  font-size: 12px;
}

.confidence-block strong {
  color: var(--p018-ink);
  font-family: var(--p018-font-mono);
  font-size: 19px;
  font-variant-numeric: tabular-nums;
}

.confidence-track {
  position: relative;
  height: 5px;
  overflow: hidden;
  border-radius: 999px;
  background: var(--p018-paper-deep);
}

.confidence-track i {
  display: block;
  height: 100%;
  border-radius: inherit;
  background: var(--p018-success);
}

.confidence-full { width: 94%; }
.confidence-high { width: 78%; }
.confidence-mid { width: 56%; }
.confidence-low { width: 28%; background: var(--p018-warning); }

.record-description {
  margin: 14px 0 0;
  color: var(--p018-ink-soft);
  font-size: 14px;
  line-height: 1.75;
  overflow-wrap: anywhere;
}

.fact-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 1px;
  overflow: hidden;
  margin: 14px 0 0;
  border: 1px solid var(--p018-border);
  border-radius: var(--p018-radius-sm);
  background: var(--p018-border);
}

.fact-grid div {
  min-width: 0;
  padding: 10px 12px;
  background: var(--p018-paper-raised);
}

.fact-grid dt {
  color: var(--p018-ink-muted);
  font-size: 12px;
}

.fact-grid dd {
  margin: 3px 0 0;
  overflow-wrap: anywhere;
  color: var(--p018-ink);
  font-size: 13px;
}

.record-note {
  display: grid;
  gap: 2px;
  margin-top: 10px;
  padding: 10px 12px;
  border: 1px solid var(--p018-border);
  border-radius: var(--p018-radius-xs);
  background: var(--p018-paper-sunk);
}

.record-note strong {
  color: var(--p018-ink);
  font-size: 12px;
}

.record-note span {
  color: var(--p018-ink-muted);
  font-size: 12px;
  line-height: 1.6;
}

.note-warning {
  border-color: var(--p018-warning-soft);
  background: var(--p018-warning-soft);
}

.source-card {
  display: flex;
  align-items: flex-start;
  gap: var(--spacing-3);
  margin-top: 12px;
  padding: 10px 12px;
  border: 1px solid var(--p018-border);
  border-radius: var(--p018-radius-sm);
  background: var(--p018-paper-sunk);
}

.source-icon {
  flex: 0 0 auto;
}

.source-copy {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 4px 10px;
  min-width: 0;
}

.source-copy strong {
  color: var(--p018-ink);
  font-size: 12px;
}

.source-copy span {
  overflow-wrap: anywhere;
  color: var(--p018-ink-muted);
  font-size: 12px;
}

.source-link {
  padding: 0;
  border: 0;
  background: transparent;
  color: var(--p018-accent-deep);
  font: inherit;
  font-size: 12px;
  font-weight: 600;
  text-align: left;
  text-decoration: underline;
  text-underline-offset: 0.18em;
  cursor: pointer;
}

.attachment-strip {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: var(--spacing-2);
}

.attachment-card,
.attachment-tile {
  display: grid;
  min-width: 0;
  justify-items: start;
  gap: 6px;
  padding: 9px;
  border: 1px solid var(--p018-border);
  border-radius: var(--p018-radius-sm);
  background: var(--p018-paper-sunk);
  color: inherit;
  font: inherit;
  text-align: left;
  cursor: pointer;
  transition: transform var(--p018-press) var(--p018-ease-press), border-color var(--p018-quick) ease, background-color var(--p018-quick) ease;
}

.attachment-card:hover,
.attachment-tile:hover {
  border-color: var(--p018-border-strong);
  background: var(--p018-brass-soft);
}

.attachment-card:active,
.attachment-tile:active {
  transform: scale(0.985);
}

.attachment-card :deep(.attachment-glyph) {
  width: 100%;
}

.attachment-copy {
  display: grid;
  min-width: 0;
  gap: 1px;
}

.attachment-copy strong,
.attachment-tile strong {
  overflow: hidden;
  width: 100%;
  color: var(--p018-ink);
  font-size: 12px;
  font-weight: 600;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.attachment-copy small,
.attachment-tile small {
  overflow: hidden;
  width: 100%;
  color: var(--p018-ink-muted);
  font-size: 12px;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.attachment-wall {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: var(--spacing-3);
}

.attachment-tile {
  padding: 14px;
}

.upload-feedback {
  display: flex;
  align-items: center;
  gap: var(--spacing-3);
  margin-top: 12px;
  padding: 10px 12px;
  border: 1px solid var(--p018-info-soft);
  border-radius: var(--p018-radius-sm);
  background: var(--p018-info-soft);
  color: var(--p018-info);
}

.upload-feedback > div {
  display: grid;
  min-width: 0;
  flex: 1;
  gap: 1px;
}

.upload-feedback strong {
  font-size: 12px;
}

.upload-feedback small {
  color: var(--p018-ink-muted);
  font-size: 12px;
}

.upload-dot {
  width: 8px;
  height: 8px;
  flex: 0 0 auto;
  border-radius: 50%;
  background: var(--p018-info);
}

.upload-uploading .upload-dot {
  animation: upload-pulse 900ms ease-in-out infinite;
}

.upload-success {
  border-color: var(--p018-success-soft);
  background: var(--p018-success-soft);
  color: var(--p018-success);
}

.upload-success .upload-dot {
  background: var(--p018-success);
}

.upload-error {
  border-color: var(--p018-danger-soft);
  background: var(--p018-danger-soft);
  color: var(--p018-danger);
}

.upload-error .upload-dot {
  background: var(--p018-danger);
}

@keyframes upload-pulse {
  0%, 100% { opacity: 0.45; transform: scale(0.8); }
  50% { opacity: 1; transform: scale(1.15); }
}

.timeline-list {
  display: grid;
  gap: 0;
  margin: 0;
  padding: 0;
  list-style: none;
}

.timeline-item {
  position: relative;
  display: grid;
  grid-template-columns: 18px minmax(0, 1fr);
  gap: 10px;
  padding-bottom: 16px;
}

.timeline-item:not(:last-child)::before {
  position: absolute;
  top: 13px;
  bottom: 0;
  left: 5px;
  width: 1px;
  background: var(--p018-border);
  content: '';
}

.timeline-node {
  position: relative;
  z-index: 1;
  width: 11px;
  height: 11px;
  margin-top: 4px;
  border: 2px solid var(--p018-paper-raised);
  border-radius: 50%;
  background: var(--p018-stone);
  box-shadow: 0 0 0 1px var(--p018-border-strong);
}

.actor-accent .timeline-node { background: var(--p018-accent); }
.actor-info .timeline-node { background: var(--p018-info); }
.actor-success .timeline-node { background: var(--p018-success); }
.actor-waiting .timeline-node { background: var(--p018-warning); }

.timeline-copy {
  display: grid;
  min-width: 0;
  gap: 1px;
}

.timeline-head {
  align-items: baseline;
  justify-content: space-between;
  gap: var(--spacing-2);
}

.timeline-head strong {
  color: var(--p018-ink);
  font-size: 12px;
  font-weight: 600;
}

.timeline-head time {
  flex: 0 0 auto;
  color: var(--p018-ink-muted);
  font-family: var(--p018-font-mono);
  font-size: 12px;
  font-variant-numeric: tabular-nums;
}

.timeline-actor {
  color: var(--p018-ink-muted);
  font-size: 12px;
}

.timeline-copy p {
  margin: 3px 0 0;
  color: var(--p018-ink-muted);
  font-size: 12px;
  line-height: 1.6;
  overflow-wrap: anywhere;
}

.timeline-state {
  color: var(--p018-info) !important;
}

.timeline-approval {
  margin-top: 2px;
  color: var(--p018-accent-deep);
  font-size: 12px;
}

.timeline-full {
  padding-top: 4px;
}

.timeline-full .timeline-item {
  padding-bottom: 20px;
}

.assignment-list {
  display: grid;
  gap: var(--spacing-2);
  margin: 0;
  padding: 0;
  list-style: none;
}

.assignment-list li {
  display: flex;
  gap: var(--spacing-3);
  padding: 10px;
  border: 1px solid var(--p018-border);
  border-radius: var(--p018-radius-xs);
  background: var(--p018-paper-sunk);
}

.assignment-list div {
  display: grid;
  gap: 1px;
}

.assignment-list strong {
  color: var(--p018-ink);
  font-size: 12px;
}

.assignment-list span,
.assignment-list small {
  color: var(--p018-ink-muted);
  font-size: 12px;
}

.inline-empty {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: var(--spacing-2) var(--spacing-3);
  padding: 18px;
  border: 1px dashed var(--p018-border-strong);
  border-radius: var(--p018-radius-sm);
  color: var(--p018-ink-muted);
  font-size: 12px;
}

.decision-block {
  max-width: 100%;
}

.decision-grid {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: var(--spacing-2);
}

.decision-card {
  display: grid;
  align-content: start;
  gap: 4px;
  min-width: 0;
  padding: 14px;
  border: 1px solid var(--p018-border);
  border-radius: var(--p018-radius-sm);
  background: var(--p018-paper-sunk);
}

.decision-primary {
  background: var(--p018-brass-soft);
}

.decision-label {
  color: var(--p018-ink-muted);
  font-size: 12px;
}

.decision-card strong {
  overflow-wrap: anywhere;
  color: var(--p018-ink);
  font-size: 15px;
  line-height: 1.4;
}

.decision-card small {
  color: var(--p018-ink-muted);
  font-size: 12px;
}

.confidence-inline {
  display: grid;
  gap: 3px;
  margin-top: 4px;
}

.confidence-inline > span {
  color: var(--p018-ink-muted);
  font-size: 12px;
}

.confidence-inline > strong {
  font-family: var(--p018-font-mono);
  font-size: 14px;
}

.decision-kv {
  display: grid;
  gap: 1px;
  overflow: hidden;
  margin: 12px 0 0;
  border: 1px solid var(--p018-border);
  border-radius: var(--p018-radius-sm);
  background: var(--p018-border);
}

.decision-kv div {
  min-width: 0;
  padding: 10px 12px;
  background: var(--p018-paper-raised);
}

.decision-kv dt {
  color: var(--p018-ink-muted);
  font-size: 12px;
}

.decision-kv dd {
  margin: 3px 0 0;
  overflow-wrap: anywhere;
  color: var(--p018-ink);
  font-size: 13px;
}

.ai-note {
  display: flex;
  align-items: flex-start;
  gap: var(--spacing-3);
  margin-top: 12px;
  padding: 12px;
  border: 1px solid var(--p018-info-soft);
  border-radius: var(--p018-radius-sm);
  background: var(--p018-info-soft);
}

.ai-note-mark {
  flex: 0 0 auto;
}

.ai-note strong {
  color: var(--p018-info);
  font-size: 12px;
}

.ai-note p {
  margin: 3px 0 0;
  color: var(--p018-ink-soft);
  font-size: 12px;
  line-height: 1.6;
}

.timeout-grid {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 1px;
  overflow: hidden;
  margin: 0;
  border: 1px solid var(--p018-border);
  border-radius: var(--p018-radius-sm);
  background: var(--p018-border);
}

.timeout-grid div {
  min-width: 0;
  padding: 14px;
  background: var(--p018-paper-raised);
}

.timeout-grid dt {
  color: var(--p018-ink-muted);
  font-size: 12px;
}

.timeout-grid dd {
  margin: 4px 0 0;
  color: var(--p018-ink);
  font-family: var(--p018-font-display);
  font-size: 21px;
  font-weight: 600;
  line-height: 1.3;
}

.timeout-grid small {
  color: var(--p018-ink-muted);
  font-family: var(--font-family-base);
  font-size: 12px;
}

.dialog-intro {
  gap: var(--spacing-3);
  margin-bottom: 12px;
}

.dialog-mark {
  flex: 0 0 auto;
}

.dialog-intro p:last-child {
  margin: 2px 0 0;
  color: var(--p018-ink-muted);
  font-size: 12px;
}

.dialog-note {
  margin: 6px 0 0;
  color: var(--p018-ink-muted);
  font-size: 12px;
  line-height: 1.6;
}

@media (max-width: 1180px) {
  .record-hero {
    grid-template-columns: minmax(0, 1fr);
  }

  .hero-snapshot {
    border-top: 1px solid var(--p018-border);
    border-left: 0;
  }

  .record-columns {
    grid-template-columns: minmax(0, 1.2fr) minmax(280px, 0.8fr);
  }

  .decision-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}

@media (max-width: 900px) {
  .record-columns {
    grid-template-columns: minmax(0, 1fr);
  }

  .record-command {
    align-items: flex-start;
    flex-direction: column;
  }

  .command-actions {
    width: 100%;
    justify-content: flex-start;
  }

  .hero-facts {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}

@media (max-width: 720px) {
  .record-command {
    position: relative;
    top: auto;
  }

  .record-tabs {
    top: 0;
  }

  .hero-headline h1 {
    font-size: 24px;
  }

  .category-banner {
    grid-template-columns: minmax(0, 1fr);
  }

  .confidence-block {
    padding-top: 10px;
    padding-left: 0;
    border-top: 1px solid var(--p018-border);
    border-left: 0;
  }

  .fact-grid {
    grid-template-columns: minmax(0, 1fr);
  }

  .attachment-strip,
  .attachment-wall {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }

  .decision-grid,
  .timeout-grid {
    grid-template-columns: minmax(0, 1fr);
  }

  .paper-block {
    padding: 14px;
  }

  .record-hero {
    border-radius: var(--p018-radius-sm);
  }
}
</style>
