<script setup lang="ts">
import { onMounted, ref, computed } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { cancelWorkOrder, downloadFile, getWorkOrder, getWorkOrderTimeoutSettings, updateWorkOrderTimeoutSettings, rejectWorkOrder, setExpectedCompletion, uploadWorkOrderAttachments, type WorkOrderDetailResponse, type TimeoutSettingsResponse } from '@property-agent/api-client'
import { errorMessage } from '@/shared/api/errors'
import { useAuthStore } from '@/stores/auth'
import { canCancelWorkOrder, canRejectWorkOrder, canSetExpectedCompletion, canManageTimeoutSettings } from './workOrderPermissions'
const route=useRoute(), router=useRouter(), detail=ref<WorkOrderDetailResponse|null>(null), loading=ref(false), fileInput=ref<{click:()=>void}|null>(null)
const timeoutSettings = ref<TimeoutSettingsResponse|null>(null), timeoutLoading = ref(false)
const auth=useAuthStore()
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
async function upload(event:unknown){if(!detail.value)return;const files=Array.from((event as {target?:{files?:File[]}}).target?.files||[]);if(!files.length)return;try{await uploadWorkOrderAttachments({path:{workOrderId:detail.value.id},body:{files}});ElMessage.success('附件已上传');await load()}catch(e){ElMessage.error(errorMessage(e,'附件上传失败'))}}
async function download(fileId:string,name:string){try{const{data}=await downloadFile({path:{fileId}});if(data){const url=URL.createObjectURL(data);const a=document.createElement('a');a.href=url;a.download=name;a.click();URL.revokeObjectURL(url)}}catch(e){ElMessage.error(errorMessage(e,'下载失败'))}}
onMounted(load)
</script>
<template><section v-loading="loading" class="detail"><el-page-header @back="router.push({name:'admin-workorders'})" content="工单详情" /><el-empty v-if="!detail&&!loading" description="工单不存在" /><template v-if="detail"><el-alert v-if="isOverdue" type="warning" :closable="false" show-icon title="该工单已超时" description="请关注并及时处理" /><el-card><el-descriptions :column="2" border><el-descriptions-item label="工单号">{{detail.no}}</el-descriptions-item><el-descriptions-item label="状态"><el-tag :type="isOverdue?'danger':undefined">{{detail.status}}</el-tag><el-tag v-if="isOverdue" type="danger" size="small" style="margin-left:4px">已超时</el-tag></el-descriptions-item><el-descriptions-item label="房屋">{{detail.unitName}}</el-descriptions-item><el-descriptions-item label="业主">{{detail.ownerName}}</el-descriptions-item><el-descriptions-item label="风险">{{detail.riskLevel}}</el-descriptions-item><el-descriptions-item label="版本">{{detail.version}}</el-descriptions-item><el-descriptions-item label="问题" :span="2">{{detail.description}}</el-descriptions-item><el-descriptions-item label="预计完成">{{detail.expectedCompletionAt||'未设置'}}</el-descriptions-item></el-descriptions><div class="actions"><el-button v-if="canCancelWorkOrder(detail.status,auth.user?.roles||[])" type="danger" @click="action('cancel')">取消</el-button><el-button v-if="canRejectWorkOrder(detail.status,auth.user?.roles||[])" type="warning" @click="action('reject')">驳回</el-button><el-button v-if="canSetExpectedCompletion(detail.status,auth.user?.roles||[])" @click="expected">预计完成时间</el-button><el-button @click="fileInput?.click()">上传附件</el-button><input ref="fileInput" hidden type="file" multiple accept="image/jpeg,image/png,image/webp" @change="upload" /></div></el-card><el-card v-if="canManageTimeoutSettings(auth.user?.roles||[])"><h3>超时配置</h3><div v-loading="timeoutLoading"><template v-if="timeoutSettings"><el-descriptions :column="2" border size="small"><el-descriptions-item label="接单超时">{{timeoutSettings.effectiveAcceptanceTimeoutMinutes}} 分钟</el-descriptions-item><el-descriptions-item label="验收超时">{{timeoutSettings.effectiveInspectionTimeoutHours}} 小时</el-descriptions-item><el-descriptions-item label="配置来源">{{timeoutSettings.source==='OVERRIDE'?'单工单覆盖':'租户默认'}}</el-descriptions-item><el-descriptions-item label="版本">{{timeoutSettings.version}}</el-descriptions-item></el-descriptions><el-button style="margin-top:8px" size="small" @click="editTimeoutSettings">调整超时配置</el-button></template><el-empty v-else description="无法加载超时配置" /></div></el-card><el-card><h3>附件</h3><el-empty v-if="!detail.attachments?.length" description="暂无附件" /><el-button v-for="file in detail.attachments" v-else :key="file.fileId" link type="primary" @click="download(file.fileId,file.fileName||'download')">{{file.fileName}}</el-button></el-card><el-card><h3>时间线</h3><el-timeline><el-timeline-item v-for="event in detail.timeline" :key="event.id" :timestamp="event.at"><b>{{event.action}}</b> · {{event.actorType}}/{{event.actorName}}<div>{{event.fromState}} → {{event.toState}} {{event.comment}}</div></el-timeline-item></el-timeline></el-card></template></section></template>
<style scoped>.detail{display:grid;gap:var(--spacing-md)}.actions{display:flex;gap:var(--spacing-sm);margin-top:var(--spacing-md)}h3{margin-top:0}</style>
