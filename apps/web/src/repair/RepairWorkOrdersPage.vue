<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { acceptWorkOrder, addRepairProgress, completeWorkOrder, getRepairWorkOrder, listMyRepairWorkOrders, rejectAssignment, type RepairWorkOrderResponse } from '@property-agent/api-client'
import { errorMessage } from '@/shared/api/errors'

const router = useRouter()
const items = ref<RepairWorkOrderResponse[]>([])
const selected = ref<RepairWorkOrderResponse | null>(null)
const dialogVisible = ref(false)
const loading = ref(false)

async function load() {
  loading.value = true
  try { const { data } = await listMyRepairWorkOrders(); items.value = data?.items ?? [] }
  catch (error) { ElMessage.error(errorMessage(error, '加载维修工单失败')) }
  finally { loading.value = false }
}
async function open(item: RepairWorkOrderResponse) {
  try { const { data } = await getRepairWorkOrder({ path: { workOrderId: item.id } }); selected.value = data ?? item; dialogVisible.value = true }
  catch (error) { ElMessage.error(errorMessage(error, '加载工单详情失败')) }
}
async function transition(kind: 'accept' | 'reject' | 'complete') {
  if (!selected.value) return
  try {
    const input = await ElMessageBox.prompt(kind === 'reject' ? '请输入拒单原因' : kind === 'complete' ? '请输入完工摘要' : '确认接单？', kind === 'reject' ? '拒单' : kind === 'complete' ? '提交完工' : '接单', { inputValidator: value => kind === 'accept' || !!value?.trim() || '内容不能为空' })
    const options = { path: { workOrderId: selected.value.id }, headers: { 'If-Match': selected.value.version ?? '0' } }
    if (kind === 'accept') await acceptWorkOrder(options)
    else if (kind === 'reject') await rejectAssignment({ ...options, body: { reason: input.value } })
    else await completeWorkOrder({ ...options, body: { summary: input.value } })
    ElMessage.success(kind === 'accept' ? '已接单' : kind === 'reject' ? '已拒单' : '已提交完工'); await load(); await open(selected.value)
  } catch (error) { if (error instanceof Error && error.name === 'CanceledError') return; ElMessage.error(errorMessage(error, '操作失败')) }
}
async function progress() {
  if (!selected.value) return
  try { const { value } = await ElMessageBox.prompt('请输入处理记录', '新增过程记录', { inputValidator: value => !!value?.trim() || '内容不能为空' }); await addRepairProgress({ path: { workOrderId: selected.value.id }, body: { content: value } }); ElMessage.success('过程记录已保存'); await open(selected.value) }
  catch (error) { if (error instanceof Error && error.name === 'CanceledError') return; ElMessage.error(errorMessage(error, '保存失败')) }
}
onMounted(load)
</script>

<template>
  <section v-loading="loading" class="repair-page">
    <el-page-header content="我的维修工单" @back="router.push({ name: 'repair-home' })" />
    <el-empty v-if="!items.length && !loading" description="暂无分配给您的工单" />
    <el-card v-for="item in items" :key="item.id" class="order-card" @click="open(item)">
      <div class="row"><strong>{{ item.no }}</strong><el-tag>{{ item.status }}</el-tag></div>
      <div>{{ item.unitName || item.unitId }} · {{ item.category || '维修' }}</div><p>{{ item.description }}</p>
    </el-card>
    <el-dialog v-model="dialogVisible" title="维修工单详情" width="min(680px, 92vw)">
      <template v-if="selected">
        <el-descriptions :column="1" border><el-descriptions-item label="工单号">{{ selected.no }}</el-descriptions-item><el-descriptions-item label="房屋">{{ selected.unitName || selected.unitId }}</el-descriptions-item><el-descriptions-item label="联系方式">{{ selected.contactPhone }}</el-descriptions-item><el-descriptions-item label="问题">{{ selected.description }}</el-descriptions-item><el-descriptions-item label="状态">{{ selected.status }}</el-descriptions-item></el-descriptions>
        <el-timeline class="timeline"><el-timeline-item v-for="event in selected.timeline || []" :key="event.id" :timestamp="event.at">{{ event.action }} · {{ event.comment || '' }}</el-timeline-item></el-timeline>
      </template>
      <template #footer>
        <el-button v-if="selected?.status === 'PENDING_ACCEPTANCE'" type="primary" @click="transition('accept')">接单</el-button>
        <el-button v-if="selected?.status === 'PENDING_ACCEPTANCE'" type="warning" @click="transition('reject')">拒单</el-button>
        <el-button v-if="selected?.status === 'IN_PROGRESS'" @click="progress">记录进度</el-button>
        <el-button v-if="selected?.status === 'IN_PROGRESS'" type="success" @click="transition('complete')">提交完工</el-button>
      </template>
    </el-dialog>
  </section>
</template>

<style scoped>.repair-page{display:grid;gap:var(--spacing-md)}.order-card{cursor:pointer}.row{display:flex;justify-content:space-between;align-items:center}.timeline{margin-top:var(--spacing-md)}p{white-space:pre-wrap}</style>
