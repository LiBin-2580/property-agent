<script setup lang="ts">
import { onMounted, ref, computed } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { cancelWorkOrder, downloadFile, getWorkOrder, getWorkOrderTimeoutSettings, inspectWorkOrder, updateWorkOrderTimeoutSettings, rejectWorkOrder, setExpectedCompletion, uploadWorkOrderAttachments, type WorkOrderDetailResponse, type TimeoutSettingsResponse } from '@property-agent/api-client'
import { errorMessage } from '@/shared/api/errors'
import { useAuthStore } from '@/stores/auth'
import { canCancelWorkOrder, canInspectWorkOrder, canRejectWorkOrder, canSetExpectedCompletion, canManageTimeoutSettings } from './workOrderPermissions'
import { agentDecisionPath, hasAgentDecision as containsAgentDecision } from './workOrderDecision'
const route=useRoute(), router=useRouter(), detail=ref<WorkOrderDetailResponse|null>(null), loading=ref(false), fileInput=ref<{click:()=>void}|null>(null)
const timeoutSettings = ref<TimeoutSettingsResponse|null>(null), timeoutLoading = ref(false)
const auth=useAuthStore()
const hasAgentDecision = computed(() => containsAgentDecision(detail.value))
const decisionPath = computed(() => agentDecisionPath(detail.value))
const confidenceText = computed(() => detail.value?.classificationConfidence == null
  ? '未提供'
  : `${(Number(detail.value.classificationConfidence) * 100).toFixed(1)}%`)
function formatTime(iso: string): string {
  return new Date(iso).toLocaleString('zh-CN', { hour12: false })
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
async function editTimeoutSettings(){if(!detail.value||!timeoutSettings.value)return;try{const{value}=await ElMessageBox.prompt('接单超时（分钟）','调整超时配置',{inputValue:String(timeoutSettings.value.effectiveAcceptanceTimeoutMinutes),inputValidator:v=>{const n=Number(v);return(n>0&&Number.isInteger(n))||'请输入正整数'}});const accMin=Number(value);const{value:insVal}=await ElMessageBox.prompt('验收超时（小时）','调整超时配置',{inputValue:String(timeoutSettings.value.effectiveInspectionTimeoutHours),inputValidator:v=>{const n=Number(v);return(n>0&&Number.isInteger(n))||'请输入正整数'}});const insHrs=Number(insVal);const{data}=await updateWorkOrderTimeoutSettings({path:{workOrderId:detail.value.id},headers:{'If-Match':timeoutSettings.value.version||'0'},body:{acceptanceTimeoutMinutes:accMin,inspectionTimeoutHours:insHrs}});timeoutSettings.value=data||null;ElMessage.success('超时配置已更新');await load()}catch(e){if(e instanceof Error&&e.name==='CanceledError')return;if(stateConflict(e)){await loadTimeoutSettings();ElMessage.error('配置已被其他人修改，请重试');return}ElMessage.error(errorMessage(e,'更新超时配置失败'))}}
async function action(kind:'cancel'|'reject'){if(!detail.value)return;try{const{value}=await ElMessageBox.prompt(kind==='cancel'?'请输入取消原因':'请输入驳回依据',kind==='cancel'?'取消工单':'驳回工单',{inputValidator:v=>!!v.trim()||'请输入原因'});const options={path:{workOrderId:detail.value.id},headers:{'If-Match':detail.value.version||'0'},body:{reason:value}};if(kind==='cancel')await cancelWorkOrder(options);else await rejectWorkOrder(options);ElMessage.success(kind==='cancel'?'工单已取消':'工单已驳回');await load()}catch(e){if(e instanceof Error&&e.name==='CanceledError')return;if(stateConflict(e)){await load();ElMessage.error('工单状态已变化，请重试');return}ElMessage.error(errorMessage(e,'操作失败'))}}
async function expected(){if(!detail.value)return;try{const{value}=await ElMessageBox.prompt('请输入 ISO 时间','调整预计完成时间',{inputValue:detail.value.expectedCompletionAt||''});await setExpectedCompletion({path:{workOrderId:detail.value.id},headers:{'If-Match':detail.value.version||'0'},body:{expectedCompletionAt:value}});ElMessage.success('预计完成时间已更新');await load()}catch(e){if(e instanceof Error&&e.name==='CanceledError')return;if(stateConflict(e)){await load();ElMessage.error('工单状态已变化，请重试');return}ElMessage.error(errorMessage(e,'更新失败'))}}
async function inspect(passed:boolean){if(!detail.value)return;try{const{value}=await ElMessageBox.prompt(passed?'请填写验收结论':'请填写未通过原因',passed?'验收通过':'验收不通过',{inputValidator:v=>!!v.trim()||'请填写验收意见'});await inspectWorkOrder({path:{workOrderId:detail.value.id},headers:{'If-Match':detail.value.version||'0'},body:{passed,comment:value}});ElMessage.success(passed?'工单已验收关闭':'工单已退回处理中');await load()}catch(e){if(e instanceof Error&&e.name==='CanceledError')return;if(stateConflict(e)){await load();ElMessage.error('工单状态或版本已变化，请重新验收');return}ElMessage.error(errorMessage(e,'验收失败，请重试'))}}
async function upload(event:unknown){if(!detail.value)return;const files=Array.from((event as {target?:{files?:File[]}}).target?.files||[]);if(!files.length)return;try{await uploadWorkOrderAttachments({path:{workOrderId:detail.value.id},body:{files}});ElMessage.success('附件已上传');await load()}catch(e){ElMessage.error(errorMessage(e,'附件上传失败'))}}
async function download(fileId:string,name:string){try{const{data}=await downloadFile({path:{fileId}});if(data){const url=URL.createObjectURL(data);const a=document.createElement('a');a.href=url;a.download=name;a.click();URL.revokeObjectURL(url)}}catch(e){ElMessage.error(errorMessage(e,'下载失败'))}}
onMounted(load)
</script>
<template>
  <section v-loading="loading" class="detail">
    <header class="page-heading">
      <div>
        <span class="page-kicker">服务运营 · 工单详情</span>
        <h1 class="page-title">工单详情</h1>
        <p class="page-description">查看当前状态、Agent 建议、超时配置和已发生的执行事实。</p>
      </div>
      <el-button class="back-button" @click="router.push({name:'admin-workorders'})">返回工单列表</el-button>
    </header>

    <el-empty v-if="!detail&&!loading" description="工单不存在" />

    <template v-if="detail">
      <el-alert
        v-if="isOverdue"
        class="overdue-alert"
        type="warning"
        :closable="false"
        show-icon
        title="该工单已超时"
        description="请关注并及时处理"
      />

      <div class="detail-grid">
        <el-card class="detail-card overview-card" shadow="never">
          <div class="card-heading">
            <div>
              <span class="section-kicker">业务对象</span>
              <h2>工单概览</h2>
            </div>
            <div class="status-group">
              <el-tag :type="isOverdue?'danger':undefined" size="small">
                {{ detail.status === 'PENDING_INFO' ? '待补充信息' : detail.status === 'PENDING_ASSIGNMENT' ? '待派单' : detail.status === 'PENDING_ACCEPTANCE' ? '待接单' : detail.status === 'IN_PROGRESS' ? '处理中' : detail.status === 'PENDING_INSPECTION' ? '待验收' : detail.status === 'CLOSED' ? '已关闭' : detail.status === 'CANCELLED' ? '已取消' : detail.status === 'REJECTED' ? '已驳回' : detail.status }}
              </el-tag>
              <el-tag v-if="isOverdue" type="danger" size="small">已超时</el-tag>
            </div>
          </div>

          <el-descriptions :column="2" border class="detail-descriptions">
            <el-descriptions-item label="工单号">{{ detail.no || '未提供' }}</el-descriptions-item>
            <el-descriptions-item label="房屋">{{ detail.unitName || '未提供' }}</el-descriptions-item>
            <el-descriptions-item label="业主">{{ detail.ownerName || '未提供' }}</el-descriptions-item>
            <el-descriptions-item label="风险">
              <span class="risk-label" :class="{ 'risk-label--high': detail.riskLevel === 'L3_RISK', 'risk-label--urgent': detail.riskLevel === 'EMERGENCY' }">
                {{ detail.riskLevel === 'L3_RISK' ? 'L3 高风险' : detail.riskLevel === 'EMERGENCY' ? '紧急' : detail.riskLevel === 'NORMAL' ? '普通' : detail.riskLevel }}
              </span>
            </el-descriptions-item>
            <el-descriptions-item label="版本">{{ detail.version || '未提供' }}</el-descriptions-item>
            <el-descriptions-item label="预计完成">{{ detail.expectedCompletionAt || '未设置' }}</el-descriptions-item>
            <el-descriptions-item label="问题" :span="2">{{ detail.description || '未提供' }}</el-descriptions-item>
          </el-descriptions>

          <div class="actions">
            <el-button v-if="canInspectWorkOrder(detail.status,auth.user?.roles||[])" type="success" @click="inspect(true)">验收通过</el-button>
            <el-button v-if="canInspectWorkOrder(detail.status,auth.user?.roles||[])" type="warning" @click="inspect(false)">验收不通过</el-button>
            <el-button v-if="canCancelWorkOrder(detail.status,auth.user?.roles||[])" type="danger" @click="action('cancel')">取消工单</el-button>
            <el-button v-if="canRejectWorkOrder(detail.status,auth.user?.roles||[])" type="warning" @click="action('reject')">驳回工单</el-button>
            <el-button v-if="canSetExpectedCompletion(detail.status,auth.user?.roles||[])" @click="expected">调整预计完成</el-button>
            <el-button @click="fileInput?.click()">上传附件</el-button>
            <input ref="fileInput" hidden type="file" multiple accept="image/jpeg,image/png,image/webp" @change="upload" />
          </div>
        </el-card>

        <el-card class="detail-card agent-decision-card" shadow="never">
          <div class="card-heading">
            <div>
              <span class="section-kicker">AI 分析 · 只读建议</span>
              <h2>Agent 决策</h2>
            </div>
            <span class="card-note">建议不等于已执行</span>
          </div>
          <el-empty v-if="!hasAgentDecision" description="等待 Agent 决策" :image-size="72" />
          <el-descriptions v-else :column="2" border size="small" class="detail-descriptions agent-descriptions">
            <el-descriptions-item label="分类结果">{{ detail.category || '未提供' }}</el-descriptions-item>
            <el-descriptions-item label="分类置信度">{{ confidenceText }}</el-descriptions-item>
            <el-descriptions-item label="风险等级">
              <span class="risk-label" :class="{ 'risk-label--high': detail.riskLevel === 'L3_RISK', 'risk-label--urgent': detail.riskLevel === 'EMERGENCY' }">
                {{ detail.riskLevel === 'L3_RISK' ? 'L3 高风险' : detail.riskLevel === 'EMERGENCY' ? '紧急' : detail.riskLevel === 'NORMAL' ? '普通' : detail.riskLevel }}
              </span>
            </el-descriptions-item>
            <el-descriptions-item label="决策/执行记录"><span class="decision-path">{{ decisionPath }}</span></el-descriptions-item>
            <el-descriptions-item label="推荐维修人员">{{ detail.recommendedRepairerName || '未提供' }}</el-descriptions-item>
            <el-descriptions-item label="分类时间">{{ detail.classifiedAt?formatTime(detail.classifiedAt):'未提供' }}</el-descriptions-item>
            <el-descriptions-item label="推荐理由" :span="2">{{ detail.recommendationReason || '未提供' }}</el-descriptions-item>
            <el-descriptions-item v-if="detail.l3Reason" label="L3 风险原因" :span="2"><el-tag type="danger">{{ detail.l3Reason }}</el-tag></el-descriptions-item>
          </el-descriptions>
        </el-card>

        <el-card v-if="canManageTimeoutSettings(auth.user?.roles||[])" class="detail-card timeout-card" shadow="never">
          <div class="card-heading">
            <div>
              <span class="section-kicker">时效治理</span>
              <h2>超时配置</h2>
            </div>
            <span class="card-note">仅 ROLE-001 可调整</span>
          </div>
          <div v-loading="timeoutLoading" class="timeout-content">
            <template v-if="timeoutSettings">
              <el-descriptions :column="2" border size="small" class="detail-descriptions">
                <el-descriptions-item label="接单超时">{{ timeoutSettings.effectiveAcceptanceTimeoutMinutes }} 分钟</el-descriptions-item>
                <el-descriptions-item label="验收超时">{{ timeoutSettings.effectiveInspectionTimeoutHours }} 小时</el-descriptions-item>
                <el-descriptions-item label="配置来源">{{ timeoutSettings.source==='OVERRIDE'?'单工单覆盖':'租户默认' }}</el-descriptions-item>
                <el-descriptions-item label="版本">{{ timeoutSettings.version }}</el-descriptions-item>
              </el-descriptions>
              <el-button class="timeout-adjust-button" size="small" @click="editTimeoutSettings">调整超时配置</el-button>
            </template>
            <el-empty v-else description="无法加载超时配置" />
          </div>
        </el-card>

        <el-card class="detail-card attachments-card" shadow="never">
          <div class="section-heading">
            <h2>附件</h2>
            <span class="card-note">{{ detail.attachments?.length || 0 }} 个文件</span>
          </div>
          <el-empty v-if="!detail.attachments?.length" description="暂无附件" />
          <div v-else class="attachment-list">
            <el-button v-for="file in detail.attachments" :key="file.fileId" link type="primary" @click="download(file.fileId,file.fileName||'download')">{{ file.fileName || '未命名附件' }}</el-button>
          </div>
        </el-card>

        <el-card class="detail-card timeline-card" shadow="never">
          <div class="section-heading">
            <h2>时间线</h2>
            <span class="card-note">只读执行事实</span>
          </div>
          <el-timeline>
            <el-timeline-item v-for="event in detail.timeline" :key="event.id" :timestamp="event.at">
              <b>{{ event.action }}</b> · {{ event.actorType }}/{{ event.actorName || '未提供' }}
              <div class="timeline-comment">{{ event.fromState || '—' }} → {{ event.toState || '—' }} {{ event.comment || '' }}</div>
            </el-timeline-item>
          </el-timeline>
        </el-card>
      </div>
    </template>
  </section>
</template>

<style scoped>
.detail {
  display: flex;
  flex-direction: column;
  gap: var(--spacing-6);
}

.page-heading {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--spacing-4);
}

.page-kicker,
.section-kicker {
  color: var(--color-ai-600);
  font-size: var(--font-size-secondary);
  font-weight: 800;
  letter-spacing: 0.02em;
}

.page-title {
  margin: var(--spacing-1) 0 0;
  color: var(--color-text-primary);
  font-size: var(--font-size-h1);
  line-height: var(--line-height-heading);
}

.page-description {
  margin: var(--spacing-2) 0 0;
  color: var(--color-text-secondary);
  line-height: var(--line-height-body);
}

.back-button {
  flex: 0 0 auto;
}

.overdue-alert {
  margin-bottom: 0;
}

.detail-grid {
  display: grid;
  gap: var(--spacing-4);
}

.detail-card {
  border: 1px solid var(--color-border);
  border-radius: var(--radius-md);
  background: var(--color-surface);
}

.detail-card :deep(.el-card__body) {
  display: flex;
  flex-direction: column;
  gap: var(--spacing-4);
}

.card-heading,
.section-heading {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--spacing-4);
}

.card-heading h2,
.section-heading h2 {
  margin: var(--spacing-1) 0 0;
  color: var(--color-text-primary);
  font-size: var(--font-size-h2);
  line-height: var(--line-height-heading);
}

.status-group {
  display: flex;
  flex-wrap: wrap;
  justify-content: flex-end;
  gap: var(--spacing-2);
}

.card-note {
  color: var(--color-text-secondary);
  font-size: var(--font-size-secondary);
  line-height: var(--line-height-secondary);
  text-align: right;
}

.detail-descriptions {
  width: 100%;
  overflow-x: auto;
}

.detail-descriptions :deep(.el-descriptions__cell) {
  overflow-wrap: anywhere;
}

.risk-label {
  color: var(--color-text-regular);
  font-weight: 700;
}

.risk-label--urgent {
  color: var(--color-warning-text);
}

.risk-label--high {
  color: var(--color-danger-text);
}

.actions {
  display: flex;
  flex-wrap: wrap;
  gap: var(--spacing-2);
  padding-top: var(--spacing-3);
  border-top: 1px solid var(--color-border);
}

.agent-decision-card {
  border-color: var(--color-ai-100);
  background: var(--color-ai-50);
}

.agent-decision-card :deep(.el-card__body) {
  background: var(--color-ai-50);
}

.agent-descriptions :deep(.el-descriptions__body) {
  background: var(--color-surface);
}

.decision-path {
  color: var(--color-ai-600);
  font-weight: 700;
}

.timeout-card {
  background: var(--color-surface-soft);
}

.timeout-content {
  min-height: var(--spacing-10);
}

.timeout-adjust-button {
  align-self: flex-start;
}

.attachment-list {
  display: flex;
  flex-wrap: wrap;
  gap: var(--spacing-2);
}

.timeline-comment {
  margin-top: var(--spacing-1);
  color: var(--color-text-regular);
  line-height: var(--line-height-body);
  overflow-wrap: anywhere;
}

@media (max-width: 767px) {
  .detail {
    gap: var(--spacing-4);
  }

  .page-heading,
  .card-heading,
  .section-heading {
    flex-direction: column;
    align-items: stretch;
  }

  .page-title {
    font-size: var(--font-size-h2);
  }

  .back-button {
    align-self: flex-start;
  }

  .status-group {
    justify-content: flex-start;
  }

  .card-note {
    text-align: left;
  }

  .detail-descriptions :deep(.el-descriptions__table) {
    table-layout: fixed;
  }

  .detail-descriptions :deep(.el-descriptions__label),
  .detail-descriptions :deep(.el-descriptions__content) {
    word-break: break-word;
  }

  .actions :deep(.el-button) {
    flex: 1 1 calc(50% - var(--spacing-2));
    margin-left: 0;
  }
}
</style>
