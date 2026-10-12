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
const route=useRoute(), router=useRouter(), detail=ref<WorkOrderDetailResponse|null>(null), loading=ref(false), fileInput=ref<{click:()=>void}|null>(null)
const timeoutSettings = ref<TimeoutSettingsResponse|null>(null), timeoutLoading = ref(false)
const reopenSubmitting = ref(false)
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
function formatTime(iso: string): string {
  return new Date(iso).toLocaleString('zh-CN', { hour12: false })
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
async function load(){loading.value=true;try{const{data}=await getWorkOrder({path:{workOrderId:String(route.params.workOrderId)}});detail.value=data||null;if(detail.value&&canManageTimeoutSettings(auth.user?.roles||[])){await loadTimeoutSettings()}}catch(e){ElMessage.error(errorMessage(e,'加载工单详情失败'))}finally{loading.value=false}}
async function loadTimeoutSettings(){if(!detail.value)return;timeoutLoading.value=true;try{const{data}=await getWorkOrderTimeoutSettings({path:{workOrderId:detail.value.id}});timeoutSettings.value=data||null}catch{timeoutSettings.value=null}finally{timeoutLoading.value=false}}
async function confirmReopen(){if(!detail.value||reopenSubmitting.value||!canConfirmWorkOrderReopen(detail.value.status,detail.value.reopenRequested,auth.user?.roles||[]))return;reopenSubmitting.value=true;try{await confirmWorkOrderReopen({path:{workOrderId:detail.value.id},headers:{'If-Match':detail.value.version||'0'},body:{approved:true}});ElMessage.success('工单已重开');await load()}catch(e){if(stateConflict(e)){await load();ElMessage.error('工单状态已变化，请重试');return}ElMessage.error(errorMessage(e,'操作失败'))}finally{reopenSubmitting.value=false}}
async function editTimeoutSettings(){if(!detail.value||!timeoutSettings.value)return;try{const{value}=await ElMessageBox.prompt('接单超时（分钟）','调整超时配置',{inputValue:String(timeoutSettings.value.effectiveAcceptanceTimeoutMinutes),inputValidator:v=>{const n=Number(v);return(n>0&&Number.isInteger(n))||'请输入正整数'}});const accMin=Number(value);const{value:insVal}=await ElMessageBox.prompt('验收超时（小时）','调整超时配置',{inputValue:String(timeoutSettings.value.effectiveInspectionTimeoutHours),inputValidator:v=>{const n=Number(v);return(n>0&&Number.isInteger(n))||'请输入正整数'}});const insHrs=Number(insVal);const{data}=await updateWorkOrderTimeoutSettings({path:{workOrderId:detail.value.id},headers:{'If-Match':timeoutSettings.value.version||'0'},body:{acceptanceTimeoutMinutes:accMin,inspectionTimeoutHours:insHrs}});timeoutSettings.value=data||null;ElMessage.success('超时配置已更新');await load()}catch(e){if(e instanceof Error&&e.name==='CanceledError')return;if(stateConflict(e)){await loadTimeoutSettings();ElMessage.error('配置已被其他人修改，请重试');return}ElMessage.error(errorMessage(e,'更新超时配置失败'))}}
async function action(kind:'cancel'|'reject'){if(!detail.value)return;try{const{value}=await ElMessageBox.prompt(kind==='cancel'?'请输入取消原因':'请输入驳回依据',kind==='cancel'?'取消工单':'驳回工单',{inputValidator:v=>!!v.trim()||'请输入原因'});const options={path:{workOrderId:detail.value.id},headers:{'If-Match':detail.value.version||'0'},body:{reason:value}};if(kind==='cancel')await cancelWorkOrder(options);else await rejectWorkOrder(options);ElMessage.success(kind==='cancel'?'工单已取消':'工单已驳回');await load()}catch(e){if(e instanceof Error&&e.name==='CanceledError')return;if(stateConflict(e)){await load();ElMessage.error('工单状态已变化，请重试');return}ElMessage.error(errorMessage(e,'操作失败'))}}
async function expected(){if(!detail.value)return;try{const{value}=await ElMessageBox.prompt('请输入 ISO 时间','调整预计完成时间',{inputValue:detail.value.expectedCompletionAt||''});await setExpectedCompletion({path:{workOrderId:detail.value.id},headers:{'If-Match':detail.value.version||'0'},body:{expectedCompletionAt:value}});ElMessage.success('预计完成时间已更新');await load()}catch(e){if(e instanceof Error&&e.name==='CanceledError')return;if(stateConflict(e)){await load();ElMessage.error('工单状态已变化，请重试');return}ElMessage.error(errorMessage(e,'更新失败'))}}
async function inspect(passed:boolean){if(!detail.value)return;try{const{value}=await ElMessageBox.prompt(passed?'请填写验收结论':'请填写未通过原因',passed?'验收通过':'验收不通过',{inputValidator:v=>!!v.trim()||'请填写验收意见'});await inspectWorkOrder({path:{workOrderId:detail.value.id},headers:{'If-Match':detail.value.version||'0'},body:{passed,comment:value}});ElMessage.success(passed?'工单已验收关闭':'工单已退回处理中');await load()}catch(e){if(e instanceof Error&&e.name==='CanceledError')return;if(stateConflict(e)){await load();ElMessage.error('工单状态或版本已变化，请重新验收');return}ElMessage.error(errorMessage(e,'验收失败，请重试'))}}
async function upload(event:unknown){if(!detail.value)return;const files=Array.from((event as {target?:{files?:File[]}}).target?.files||[]);if(!files.length)return;try{await uploadWorkOrderAttachments({path:{workOrderId:detail.value.id},body:{files}});ElMessage.success('附件已上传');await load()}catch(e){ElMessage.error(errorMessage(e,'附件上传失败'))}}
async function download(fileId:string,name:string){try{const{data}=await downloadFile({path:{fileId}});if(data){const url=URL.createObjectURL(data);const a=document.createElement('a');a.href=url;a.download=name;a.click();URL.revokeObjectURL(url)}}catch(e){ElMessage.error(errorMessage(e,'下载失败'))}}
const activeTab = ref('overview')
const canEditTimeout = computed(() => canManageTimeoutSettings(auth.user?.roles || []))
const recentEvents = computed(() => [...(detail.value?.timeline || [])].sort((a, b) => Date.parse(b.at) - Date.parse(a.at)).slice(0, 3))
const WORK_ORDER_STATUS_TEXT: Record<string, string> = {
  PENDING_INFO: '待补充信息', PENDING_ASSIGNMENT: '待派单', PENDING_ACCEPTANCE: '待接单',
  IN_PROGRESS: '处理中', PENDING_INSPECTION: '待验收', CLOSED: '已关闭', CANCELLED: '已取消', REJECTED: '已驳回',
}
const WORK_ORDER_RISK_TEXT: Record<string, string> = { NORMAL: '普通', EMERGENCY: '紧急', L3_RISK: '高风险 · L3' }
function statusTagType(status: string): 'success' | 'warning' | 'danger' | 'info' | 'primary' {
  if (status === 'CLOSED') return 'success'
  if (status === 'CANCELLED' || status === 'REJECTED') return 'info'
  if (status === 'PENDING_INSPECTION') return 'warning'
  return 'primary'
}
function riskTagType(risk: string): 'success' | 'warning' | 'danger' {
  if (risk === 'L3_RISK') return 'danger'
  if (risk === 'EMERGENCY') return 'warning'
  return 'success'
}
function formatBytes(size: number | undefined): string {
  if (size == null) return '文件大小未提供'
  return size < 1024 * 1024 ? `${(size / 1024).toFixed(0)} KB` : `${(size / (1024 * 1024)).toFixed(1)} MB`
}

onMounted(load)
</script>
<template>
  <section v-loading="loading" class="workorder-detail-page">
    <el-page-header content="工单详情" @back="router.push({ name: 'admin-workorders' })" />
    <el-empty v-if="!detail && !loading" description="工单不存在或已无权查看" />

    <template v-if="detail">
      <el-alert
        v-if="isOverdue"
        class="detail-overdue-alert"
        type="warning"
        :closable="false"
        show-icon
        title="该工单已超时"
        description="请关注当前处理进度并及时跟进。"
      />

      <section class="detail-hero">
        <div class="detail-hero-head">
          <div class="detail-identity">
            <span class="detail-code">{{ detail.no || detail.id }}</span>
            <h1>{{ detail.unitName || '工单详情' }}</h1>
            <p>{{ detail.ownerName || '业主未提供' }}<span v-if="detail.category"> · {{ detail.category }}</span></p>
            <div class="detail-badges">
              <el-tag :type="statusTagType(detail.status)">{{ WORK_ORDER_STATUS_TEXT[detail.status] || detail.status }}</el-tag>
              <el-tag :type="riskTagType(detail.riskLevel)">{{ WORK_ORDER_RISK_TEXT[detail.riskLevel] || detail.riskLevel }}</el-tag>
              <el-tag v-if="isOverdue" type="danger">已超时</el-tag>
              <el-tag v-if="detail.reopenRequested" type="warning">业主申请重开</el-tag>
              <el-tag v-if="detail.cancelRequested" type="warning">待处理取消申请</el-tag>
            </div>
          </div>

          <div class="detail-actions" aria-label="工单操作">
            <el-button v-if="canAssignWorkOrder(detail.status, auth.user?.roles || []) || canResumeAssignment" type="primary" :loading="assignmentStatus === 'loading'" :disabled="assignmentStatus === 'loading'" @click="assignment.open">{{ assignmentAttempt ? '安全重试派单' : '人工派单' }}</el-button>
            <el-button v-if="canConfirmWorkOrderReopen(detail.status, detail.reopenRequested, auth.user?.roles || [])" type="primary" :loading="reopenSubmitting" :disabled="reopenSubmitting" @click="confirmReopen">确认重开</el-button>
            <el-button v-if="canSetExpectedCompletion(detail.status, auth.user?.roles || [])" @click="expected">调整预计完成</el-button>
            <el-button v-if="canRejectWorkOrder(detail.status, auth.user?.roles || [])" type="warning" plain @click="action('reject')">驳回工单</el-button>
            <el-button v-if="canCancelWorkOrder(detail.status, auth.user?.roles || [])" type="danger" plain @click="action('cancel')">取消工单</el-button>
            <el-button v-if="canInspectWorkOrder(detail.status, auth.user?.roles || [])" type="warning" @click="inspect(false)">验收不通过</el-button>
            <el-button v-if="canInspectWorkOrder(detail.status, auth.user?.roles || [])" type="primary" @click="inspect(true)">验收通过</el-button>
          </div>
        </div>

        <div class="detail-summary-grid">
          <article class="detail-summary-card">
            <span>当前状态</span>
            <strong>{{ WORK_ORDER_STATUS_TEXT[detail.status] || detail.status }}</strong>
            <small>版本 {{ detail.version || '—' }}</small>
          </article>
          <article class="detail-summary-card">
            <span>房屋与业主</span>
            <strong>{{ detail.unitName || '房屋信息未提供' }}</strong>
            <small>{{ detail.ownerName || '业主信息未提供' }}</small>
          </article>
          <article class="detail-summary-card">
            <span>维修人员</span>
            <strong>{{ detail.assignedRepairerName || '尚未分派' }}</strong>
            <small v-if="detail.recommendedRepairerName">Agent 推荐：{{ detail.recommendedRepairerName }}</small>
            <small v-else>按工单当前分派记录展示</small>
          </article>
          <article class="detail-summary-card">
            <span>预计完成</span>
            <strong>{{ detail.expectedCompletionAt ? formatTime(detail.expectedCompletionAt) : '未设置' }}</strong>
            <small>创建于 {{ formatTime(detail.createdAt) }}</small>
          </article>
        </div>
      </section>

      <el-tabs v-model="activeTab" class="detail-tabs">
        <el-tab-pane label="工单概览" name="overview">
          <div class="detail-content-grid">
            <section class="detail-section-card">
              <div class="detail-section-head">
                <div><h2>问题与现场信息</h2><p>工单基础字段</p></div>
              </div>
              <dl class="detail-kv-grid">
                <div><dt>工单编号</dt><dd>{{ detail.no || detail.id }}</dd></div>
                <div><dt>风险等级</dt><dd><el-tag size="small" :type="riskTagType(detail.riskLevel)">{{ WORK_ORDER_RISK_TEXT[detail.riskLevel] || detail.riskLevel }}</el-tag></dd></div>
                <div><dt>房屋</dt><dd>{{ detail.unitName || '未提供' }}</dd></div>
                <div><dt>业主</dt><dd>{{ detail.ownerName || '未提供' }}</dd></div>
                <div><dt>问题分类</dt><dd>{{ detail.category || '尚未分类' }}</dd></div>
                <div><dt>预计完成</dt><dd>{{ detail.expectedCompletionAt ? formatTime(detail.expectedCompletionAt) : '未设置' }}</dd></div>
                <div class="detail-kv-item-full"><dt>问题描述</dt><dd>{{ detail.description || '未提供问题描述' }}</dd></div>
              </dl>
              <el-alert v-if="detail.cancelRequestReason" class="detail-note" type="warning" :closable="false" title="取消申请说明" :description="detail.cancelRequestReason" />
              <el-alert v-if="detail.rejectReason" class="detail-note" type="info" :closable="false" title="驳回依据" :description="detail.rejectReason" />
              <el-alert v-if="detail.ownerFeedback" class="detail-note" type="info" :closable="false" title="业主反馈" :description="detail.ownerFeedback" />
              <el-alert v-if="detail.closedWithoutOwnerConfirmation" class="detail-note" type="info" :closable="false" title="关闭说明" description="工单已在未获得业主确认的情况下关闭。" />
              <div class="detail-note source-reference" aria-label="工单来源">
                <strong>来源会话</strong>
                <template v-if="detail.source">
                  <span>来源消息 {{ detail.source.sourceMessageId }}</span>
                  <el-button link type="primary" @click="openSourceConversation">打开会话并定位来源消息</el-button>
                </template>
                <span v-else-if="detail.source === null">该工单没有会话来源记录</span>
                <span v-else>当前服务版本未提供来源记录</span>
              </div>
            </section>

            <section class="detail-section-card">
              <div class="detail-section-head">
                <div><h2>最近服务进展</h2><p>按工单已记录的事件展示</p></div>
                <el-button v-if="detail.timeline.length" link type="primary" @click="activeTab = 'timeline'">查看完整时间线</el-button>
              </div>
              <el-empty v-if="!recentEvents.length" description="暂无处理记录" :image-size="58" />
              <ol v-else class="detail-timeline">
                <li v-for="event in recentEvents" :key="event.id">
                  <span class="timeline-dot" />
                  <div class="timeline-event-copy">
                    <strong>{{ event.action }}</strong>
                    <span>{{ event.actorName || event.actorType }} · {{ formatTime(event.at) }}</span>
                    <small v-if="event.comment">{{ event.comment }}</small>
                  </div>
                </li>
              </ol>
            </section>
          </div>

          <section v-if="detail.assignmentHistory?.length" class="detail-section-card assignment-history-card">
            <div class="detail-section-head"><div><h2>维修人员分派记录</h2><p>保留服务端返回的历次指派和响应状态</p></div></div>
            <el-table :data="detail.assignmentHistory" border>
              <el-table-column prop="repairerName" label="维修人员" min-width="140" />
              <el-table-column prop="status" label="分派状态" width="120" />
              <el-table-column prop="assignedAt" label="分派时间" min-width="180"><template #default="{ row }">{{ formatTime(row.assignedAt) }}</template></el-table-column>
              <el-table-column prop="acceptedAt" label="接单时间" min-width="180"><template #default="{ row }">{{ row.acceptedAt ? formatTime(row.acceptedAt) : '—' }}</template></el-table-column>
              <el-table-column prop="rejectReason" label="拒绝原因" min-width="180"><template #default="{ row }">{{ row.rejectReason || '—' }}</template></el-table-column>
            </el-table>
          </section>
        </el-tab-pane>

        <el-tab-pane label="Agent 决策" name="agent">
          <section class="detail-section-card">
            <div class="detail-section-head">
              <div><h2>维修 Agent 决策</h2><p>展示已经落库的分类与派单事实</p></div>
              <el-tag type="success">可信决策</el-tag>
            </div>
            <el-empty v-if="!hasAgentDecision" description="等待 Agent 决策；当前没有可展示的已落库结果" :image-size="72" />
            <dl v-else class="detail-kv-grid">
              <div><dt>分类结果</dt><dd>{{ detail.category || '未提供' }}</dd></div>
              <div><dt>分类置信度</dt><dd>{{ confidenceText }}</dd></div>
              <div><dt>风险等级</dt><dd><el-tag size="small" :type="riskTagType(detail.riskLevel)">{{ WORK_ORDER_RISK_TEXT[detail.riskLevel] || detail.riskLevel }}</el-tag></dd></div>
              <div><dt>决策/执行记录</dt><dd>{{ decisionPath }}</dd></div>
              <div><dt>推荐维修人员</dt><dd>{{ detail.recommendedRepairerName || '未提供' }}</dd></div>
              <div><dt>分类时间</dt><dd>{{ detail.classifiedAt ? formatTime(detail.classifiedAt) : '未提供' }}</dd></div>
              <div class="detail-kv-item-full"><dt>推荐理由</dt><dd>{{ detail.recommendationReason || '未提供' }}</dd></div>
              <div v-if="detail.l3Reason" class="detail-kv-item-full"><dt>L3 风险原因</dt><dd><el-tag type="danger">{{ detail.l3Reason }}</el-tag></dd></div>
            </dl>
            <el-alert class="detail-note" type="info" :closable="false" title="决策信息边界" description="页面只展示已记录的决策字段，不推演模型思路或补写推荐依据。" />
          </section>
        </el-tab-pane>

        <el-tab-pane v-if="canEditTimeout" label="超时配置" name="timeout">
          <section class="detail-section-card">
            <div class="detail-section-head">
              <div><h2>工单超时配置</h2><p>当前生效的接单与验收时限</p></div>
              <el-button v-if="timeoutSettings" @click="editTimeoutSettings">调整配置</el-button>
            </div>
            <div v-loading="timeoutLoading">
              <el-empty v-if="!timeoutSettings && !timeoutLoading" description="无法加载超时配置" :image-size="58" />
              <dl v-else-if="timeoutSettings" class="detail-kv-grid">
                <div><dt>接单超时</dt><dd>{{ timeoutSettings.effectiveAcceptanceTimeoutMinutes }} 分钟</dd></div>
                <div><dt>验收超时</dt><dd>{{ timeoutSettings.effectiveInspectionTimeoutHours }} 小时</dd></div>
                <div><dt>配置来源</dt><dd>{{ timeoutSettings.source === 'OVERRIDE' ? '单工单覆盖' : '租户默认' }}</dd></div>
                <div><dt>配置版本</dt><dd>{{ timeoutSettings.version }}</dd></div>
              </dl>
            </div>
          </section>
        </el-tab-pane>

        <el-tab-pane label="附件" name="attachments">
          <section class="detail-section-card">
            <div class="detail-section-head">
              <div><h2>现场与处理附件</h2><p>支持图片与 PDF 等当前上传接口允许的文件</p></div>
              <el-button type="primary" @click="fileInput?.click()">上传附件</el-button>
              <input ref="fileInput" hidden type="file" multiple accept="image/jpeg,image/png,image/webp" @change="upload" />
            </div>
            <el-empty v-if="!detail.attachments?.length" description="暂无附件" :image-size="72" />
            <div v-else class="attachment-grid">
              <button v-for="file in detail.attachments" :key="file.fileId" class="attachment-card" type="button" @click="download(file.fileId, file.fileName || 'download')">
                <span class="attachment-icon">{{ file.mimeType?.startsWith('image/') ? '图' : '文' }}</span>
                <strong>{{ file.fileName || '未命名附件' }}</strong>
                <small>{{ formatBytes(file.sizeBytes) }}</small>
              </button>
            </div>
          </section>
        </el-tab-pane>

        <el-tab-pane label="完整时间线" name="timeline">
          <section class="detail-section-card">
            <div class="detail-section-head"><div><h2>工单处理时间线</h2><p>状态变化与处理说明来自同一工单事件记录</p></div></div>
            <el-empty v-if="!detail.timeline.length" description="暂无工单事件" :image-size="58" />
            <el-timeline v-else>
              <el-timeline-item v-for="event in [...detail.timeline].reverse()" :key="event.id" :timestamp="formatTime(event.at)">
                <div class="timeline-detail-title">{{ event.action }}<span>{{ event.actorName || event.actorType }}</span></div>
                <p v-if="event.fromState || event.toState" class="timeline-state">{{ event.fromState || '—' }} → {{ event.toState || '—' }}</p>
                <p v-if="event.comment" class="timeline-comment">{{ event.comment }}</p>
                <small v-if="event.approvalRequestId" class="timeline-approval">关联审批 {{ event.approvalRequestId }}</small>
              </el-timeline-item>
            </el-timeline>
          </section>
        </el-tab-pane>
      </el-tabs>
    </template>
    <el-dialog v-model="assignmentVisible" title="人工派单" width="min(560px, 94vw)" :close-on-click-modal="false" :close-on-press-escape="assignmentStatus !== 'loading'" :show-close="assignmentStatus !== 'loading'">
      <p>Agent 推荐：{{ detail?.recommendedRepairerName || '暂无推荐，可直接选择维修人员' }}</p>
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
      <p>本次选择：{{ selectedName || '尚未选择' }}。紧急工单仍需审批，高风险工单仍转人工处理。</p>
      <template #footer>
        <el-button :disabled="assignmentStatus === 'loading'" @click="assignmentVisible = false">取消</el-button>
        <el-button type="primary" :loading="assignmentStatus === 'loading'" :disabled="assignmentStatus === 'loading' || (!assignmentAttempt && (candidateLoading || !!candidateError || !selectedName || !assignmentReason.trim()))" @click="assignment.submit">{{ assignmentAttempt ? '使用原请求安全重试' : '确认人员和原因' }}</el-button>
      </template>
    </el-dialog>
  </section>
</template>

<style scoped>
.workorder-detail-page { display: grid; gap: var(--spacing-4); min-width: 0; }
.detail-overdue-alert { margin-bottom: 0; }
.detail-hero { padding: var(--spacing-5); border: 1px solid var(--color-border); border-radius: var(--radius-md); background: linear-gradient(135deg, var(--color-surface) 0%, var(--color-surface-soft) 100%); box-shadow: var(--shadow-sm); }
.detail-hero-head { display: flex; align-items: flex-start; justify-content: space-between; gap: var(--spacing-5); }
.detail-identity { min-width: 0; }
.detail-code { display: inline-flex; padding: 4px 8px; border: 1px solid var(--color-border); border-radius: var(--radius-sm); background: var(--color-surface); color: var(--color-brand-700); font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace; font-size: var(--font-size-secondary); }
.detail-identity h1 { margin: var(--spacing-2) 0 0; color: var(--color-text-primary); font-size: var(--font-size-h1); line-height: var(--line-height-h1); }
.detail-identity p { margin: var(--spacing-1) 0 0; color: var(--color-text-secondary); }
.detail-badges { display: flex; flex-wrap: wrap; gap: var(--spacing-2); margin-top: var(--spacing-3); }
.detail-actions { display: flex; flex-wrap: wrap; justify-content: flex-end; gap: var(--spacing-2); }
.detail-summary-grid { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); gap: var(--spacing-3); margin-top: var(--spacing-5); }
.detail-summary-card { display: grid; min-width: 0; gap: var(--spacing-1); padding: var(--spacing-3); border: 1px solid var(--color-border); border-radius: var(--radius-sm); background: var(--color-surface-soft); }
.detail-summary-card span, .detail-summary-card small { color: var(--color-text-secondary); font-size: var(--font-size-secondary); }
.detail-summary-card strong { overflow-wrap: anywhere; color: var(--color-text-primary); font-size: var(--font-size-body); }
.detail-tabs { min-width: 0; padding: 0 var(--spacing-4) var(--spacing-4); border: 1px solid var(--color-border); border-radius: var(--radius-md); background: var(--color-surface); }
.detail-tabs :deep(.el-tabs__header) { position: sticky; top: 0; z-index: 2; margin-bottom: var(--spacing-4); background: var(--color-surface); }
.detail-tabs :deep(.el-tabs__content) { overflow: visible; }
.detail-content-grid { display: grid; grid-template-columns: minmax(0, 1.2fr) minmax(300px, .8fr); gap: var(--spacing-4); align-items: start; }
.detail-section-card { min-width: 0; padding: var(--spacing-5); border: 1px solid var(--color-border); border-radius: var(--radius-md); background: var(--color-surface); }
.detail-section-head { display: flex; align-items: flex-start; justify-content: space-between; gap: var(--spacing-3); margin-bottom: var(--spacing-4); }
.detail-section-head h2 { margin: 0; color: var(--color-text-primary); font-size: var(--font-size-h3); }
.detail-section-head h2::before { display: inline-block; width: 3px; height: 18px; margin-right: var(--spacing-2); border-radius: var(--radius-pill); background: var(--color-brand-600); content: ''; vertical-align: -3px; }
.detail-section-head p { margin: var(--spacing-1) 0 0; color: var(--color-text-secondary); font-size: var(--font-size-secondary); }
.detail-kv-grid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); margin: 0; border-top: 1px solid var(--color-border); border-left: 1px solid var(--color-border); }
.detail-kv-grid > div { min-width: 0; padding: var(--spacing-3); border-right: 1px solid var(--color-border); border-bottom: 1px solid var(--color-border); }
.detail-kv-grid dt { color: var(--color-text-secondary); font-size: var(--font-size-secondary); }
.detail-kv-grid dd { margin: var(--spacing-1) 0 0; overflow-wrap: anywhere; color: var(--color-text-primary); }
.detail-kv-item-full { grid-column: 1 / -1; }
.detail-note { margin-top: var(--spacing-3); }
.assignment-repairer-select { width: 100%; }
.source-reference { display: flex; align-items: center; flex-wrap: wrap; gap: var(--spacing-2); padding: var(--spacing-3); border-radius: var(--radius-sm); background: var(--color-surface-soft); }
.source-reference span { color: var(--color-text-secondary); overflow-wrap: anywhere; }
.detail-timeline { display: grid; gap: var(--spacing-4); margin: 0; padding: 0; list-style: none; }
.detail-timeline li { display: grid; grid-template-columns: 12px minmax(0, 1fr); gap: var(--spacing-3); }
.timeline-dot { width: 9px; height: 9px; margin-top: 5px; border: 2px solid var(--color-brand-600); border-radius: 50%; background: var(--color-surface); }
.timeline-event-copy { display: grid; min-width: 0; gap: var(--spacing-1); }
.timeline-event-copy strong { color: var(--color-text-primary); font-size: var(--font-size-secondary); }
.timeline-event-copy span, .timeline-event-copy small { color: var(--color-text-secondary); font-size: var(--font-size-secondary); overflow-wrap: anywhere; }
.assignment-history-card { margin-top: var(--spacing-4); }
.attachment-grid { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: var(--spacing-3); }
.attachment-card { display: grid; justify-items: start; gap: var(--spacing-2); min-width: 0; padding: var(--spacing-4); border: 1px solid var(--color-border); border-radius: var(--radius-sm); background: var(--color-surface-soft); color: inherit; text-align: left; cursor: pointer; }
.attachment-card:hover { border-color: var(--color-brand-300); background: var(--color-brand-50); }
.attachment-card strong { max-width: 100%; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.attachment-card small { color: var(--color-text-secondary); }
.attachment-icon { display: grid; width: 38px; height: 38px; place-items: center; border-radius: var(--radius-sm); background: var(--color-brand-50); color: var(--color-brand-700); font-weight: 700; }
.timeline-detail-title { display: flex; justify-content: space-between; gap: var(--spacing-3); color: var(--color-text-primary); font-weight: 600; }
.timeline-detail-title span, .timeline-state, .timeline-comment, .timeline-approval { color: var(--color-text-secondary); font-size: var(--font-size-secondary); }
.timeline-state, .timeline-comment { margin: var(--spacing-1) 0 0; }
@media (max-width: 1050px) { .detail-hero-head { flex-direction: column; } .detail-actions { justify-content: flex-start; } .detail-summary-grid { grid-template-columns: repeat(2, minmax(0, 1fr)); } }
@media (max-width: 720px) { .detail-content-grid { grid-template-columns: 1fr; } .detail-kv-grid { grid-template-columns: 1fr; } .detail-kv-item-full { grid-column: auto; } .attachment-grid { grid-template-columns: repeat(2, minmax(0, 1fr)); } }
</style>
