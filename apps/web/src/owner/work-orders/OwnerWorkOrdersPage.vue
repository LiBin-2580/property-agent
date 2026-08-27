<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import {
  createOwnerWorkOrder,
  getOwnerWorkOrder,
  listOwnerWorkOrders,
  uploadOwnerWorkOrderAttachments,
  type OwnerWorkOrderDetailResponse,
  type OwnerWorkOrderResponse,
} from '@property-agent/api-client'
import { useOwnerAuthStore } from '@/stores/ownerAuth'
import { errorMessage } from '@/shared/api/errors'

const auth = useOwnerAuthStore()
const loading = ref(false)
const submitting = ref(false)
const items = ref<OwnerWorkOrderResponse[]>([])
const detail = ref<OwnerWorkOrderDetailResponse | null>(null)
const detailVisible = ref(false)
const formVisible = ref(false)
const form = ref({ unitId: '', category: '', description: '', contactPhone: '' })
const files = ref<File[]>([])
const submissionKey = ref('')

async function load() {
  loading.value = true
  try {
    const { data } = await listOwnerWorkOrders({ query: { offset: 0, limit: 20 } })
    if (data) items.value = data.items
  } catch (error) { ElMessage.error(errorMessage(error, '加载报修失败')) } finally { loading.value = false }
}

function openCreate() {
  form.value = { unitId: auth.user?.units[0]?.unitId ?? '', category: '', description: '', contactPhone: auth.user?.phone ?? '' }
  files.value = []
  submissionKey.value = globalThis.crypto.randomUUID()
  formVisible.value = true
}

async function submit() {
  if (!form.value.unitId || !form.value.description.trim() || !/^1[3-9]\d{9}$/.test(form.value.contactPhone)) {
    ElMessage.warning('请选择房屋并填写问题和有效手机号'); return
  }
  if (files.value.length > 9 || files.value.some(file => file.size > 10 * 1024 * 1024)) {
    ElMessage.warning('附件最多 9 张，单张不超过 10 MiB'); return
  }
  submitting.value = true
  try {
    const { data } = await createOwnerWorkOrder({
      headers: { 'Idempotency-Key': submissionKey.value },
      body: form.value,
    })
    if (data && files.value.length) {
      try {
        await uploadOwnerWorkOrderAttachments({ path: { workOrderId: data.id }, body: { files: files.value } })
      } catch (error) {
        formVisible.value = false
        submissionKey.value = ''
        await load()
        ElMessage.error(errorMessage(error, '工单已创建，附件上传失败'))
        return
      }
    }
    formVisible.value = false
    submissionKey.value = ''
    ElMessage.success('报修已提交')
    await load()
  } catch (error) { ElMessage.error(errorMessage(error, '提交报修失败')) } finally { submitting.value = false }
}

async function openDetail(item: OwnerWorkOrderResponse) {
  try {
    const { data } = await getOwnerWorkOrder({ path: { workOrderId: item.id } })
    if (data) { detail.value = data; detailVisible.value = true }
  } catch (error) { ElMessage.error(errorMessage(error, '加载报修详情失败')) }
}

function selectFiles(event: unknown) {
  const target = (event as { target?: { files?: File[] } }).target
  files.value = target?.files ? Array.from(target.files) : []
}
onMounted(load)
</script>

<template>
  <section class="work-orders">
    <header class="toolbar"><div><h2>我的报修</h2><p>提交报修后可在这里查看处理进度和时间线。</p></div><el-button type="primary" @click="openCreate">新建报修</el-button></header>
    <el-skeleton v-if="loading" :rows="5" animated />
    <el-empty v-else-if="!items.length" description="暂无报修记录"><el-button type="primary" @click="openCreate">提交第一条报修</el-button></el-empty>
    <div v-else class="cards"><el-card v-for="item in items" :key="item.id" class="card" @click="openDetail(item)"><div class="row"><b>{{ item.category || '物业报修' }}</b><el-tag>{{ item.status }}</el-tag></div><p>{{ item.description }}</p><small>{{ item.no }} · {{ new Date(item.createdAt).toLocaleString() }}</small></el-card></div>
    <el-dialog v-model="formVisible" title="新建报修" width="min(520px, 92vw)"><el-form label-position="top"><el-form-item label="房屋"><el-select v-model="form.unitId" placeholder="请选择本人绑定房屋"><el-option v-for="unit in auth.user?.units ?? []" :key="unit.unitId" :label="unit.unitName" :value="unit.unitId" /></el-select></el-form-item><el-form-item label="分类"><el-input v-model="form.category" maxlength="64" /></el-form-item><el-form-item label="问题描述" required><el-input v-model="form.description" type="textarea" maxlength="2000" show-word-limit /></el-form-item><el-form-item label="联系电话" required><el-input v-model="form.contactPhone" /></el-form-item><el-form-item label="附件（可选，创建成功后上传）"><input type="file" accept="image/jpeg,image/png,image/webp" multiple @change="selectFiles" /></el-form-item></el-form><template #footer><el-button @click="formVisible = false">取消</el-button><el-button type="primary" :loading="submitting" @click="submit">提交</el-button></template></el-dialog>
    <el-drawer v-model="detailVisible" title="报修详情" size="90%"><template v-if="detail"><el-descriptions :column="1" border><el-descriptions-item label="工单号">{{ detail.no }}</el-descriptions-item><el-descriptions-item label="状态">{{ detail.status }}</el-descriptions-item><el-descriptions-item label="问题">{{ detail.description }}</el-descriptions-item><el-descriptions-item v-if="detail.repairerNote" label="处理记录">{{ detail.repairerNote }}</el-descriptions-item></el-descriptions><h3>时间线</h3><el-timeline><el-timeline-item v-for="event in detail.timeline" :key="event.id" :timestamp="new Date(event.at).toLocaleString()"><b>{{ event.action }}</b> · {{ event.actorName }}<div>{{ event.comment }}</div></el-timeline-item></el-timeline><h3>附件</h3><el-empty v-if="!detail.attachments?.length" description="暂无附件" /><ul v-else><li v-for="file in detail.attachments" :key="file.fileId">{{ file.fileName }}（{{ file.mimeType }}，{{ file.sizeBytes }} bytes）</li></ul></template></el-drawer>
  </section>
</template>

<style scoped>.work-orders{display:grid;gap:var(--spacing-md)}.toolbar,.row{display:flex;justify-content:space-between;gap:var(--spacing-sm);align-items:flex-start}.toolbar h2{margin:0}.toolbar p,small{color:var(--color-text-secondary)}.cards{display:grid;gap:var(--spacing-sm)}.card{cursor:pointer}.card p{margin:var(--spacing-sm) 0}</style>
