<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import {
  getOwnerWorkOrder,
  listOwnerWorkOrders,
  type OwnerWorkOrderDetailResponse,
  type OwnerWorkOrderResponse,
} from '@property-agent/api-client'
import { useOwnerAuthStore } from '@/stores/ownerAuth'
import { errorMessage } from '@/shared/api/errors'
import { createSubmissionKey, submitOwnerWorkOrderWithAttachments } from './workOrderSubmission'
import WorkOrderMark from '@/shared/brand/WorkOrderMark.vue'
import AttachmentGlyph from '@/shared/brand/AttachmentGlyph.vue'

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
const loadError = ref('')
const formError = ref('')
const fileError = ref('')
const lastReceipt = ref<{ id: string; message: string; tone: 'success' | 'warning' } | null>(null)
const previews = ref<Array<{ file: File; url: string }>>([])

const categoryPresets = [
  { label: '公共设施', value: '公共设施 · 电梯/井道', hint: '电梯、水泵、门禁' },
  { label: '室内维修', value: '室内维修 · 水电门窗', hint: '水暖、门窗、家电' },
  { label: '安全隐患', value: '安全隐患 · 公共区域', hint: '照明、消防、积水' },
]

const activeOrder = computed(() => items.value.find((item) => item.status !== 'CLOSED' && item.status !== 'CANCELLED') ?? null)
const journeyIndex = computed(() => {
  const status = activeOrder.value?.status
  if (status === 'PENDING_ACCEPTANCE') return 1
  if (status === 'IN_PROGRESS' || status === 'PENDING_INSPECTION') return 2
  return 0
})
const journeySteps = ['已提交', '已派单', '到场处理', '完成']
const selectedBytes = computed(() => files.value.reduce((sum, file) => sum + file.size, 0))
const selectedSize = computed(() => formatFileSize(selectedBytes.value))
const canSubmit = computed(() => !submitting.value)

const STATUS_TEXT: Record<string, string> = {
  PENDING_INFO: '待补充',
  PENDING_ASSIGNMENT: '待派单',
  PENDING_ACCEPTANCE: '待接单',
  IN_PROGRESS: '处理中',
  PENDING_INSPECTION: '待验收',
  CLOSED: '已完成',
  CANCELLED: '已取消',
  REJECTED: '已驳回',
}

function statusText(status: string): string {
  return STATUS_TEXT[status] || '处理中'
}
function statusTone(status: string): 'urgent' | 'progress' | 'done' | 'waiting' | 'neutral' {
  if (status === 'CLOSED') return 'done'
  if (status === 'CANCELLED' || status === 'REJECTED') return 'neutral'
  if (status === 'PENDING_ASSIGNMENT' || status === 'PENDING_ACCEPTANCE' || status === 'PENDING_INFO') return 'waiting'
  if (status === 'IN_PROGRESS' || status === 'PENDING_INSPECTION') return 'progress'
  return 'urgent'
}
function categoryHead(category?: string): string {
  return category?.split('·')[0]?.trim() || '物业报修'
}
function categoryTail(category?: string): string {
  return category?.split('·').slice(1).join(' · ').trim() || '现场问题'
}
function formatDate(value: string): string {
  const date = new Date(value)
  return Number.isNaN(date.getTime()) ? value : date.toLocaleString('zh-CN', { month: 'numeric', day: 'numeric', hour: '2-digit', minute: '2-digit', hour12: false })
}
function formatFileSize(size: number): string {
  if (size < 1024 * 1024) return `${Math.max(1, Math.round(size / 1024))} KB`
  return `${(size / (1024 * 1024)).toFixed(1)} MB`
}

async function load() {
  loading.value = true
  loadError.value = ''
  try {
    const { data } = await listOwnerWorkOrders({ query: { offset: 0, limit: 20 } })
    if (data) items.value = data.items
  } catch (error) {
    loadError.value = errorMessage(error, '加载报修失败')
    ElMessage.error(loadError.value)
  } finally {
    loading.value = false
  }
}

function releasePreviews(next: Array<{ file: File; url: string }>) {
  for (const preview of previews.value) URL.revokeObjectURL(preview.url)
  previews.value = next
}

function openCreate() {
  form.value = { unitId: auth.user?.units[0]?.unitId ?? '', category: '', description: '', contactPhone: auth.user?.phone ?? '' }
  files.value = []
  releasePreviews([])
  submissionKey.value = createSubmissionKey()
  formError.value = ''
  fileError.value = ''
  formVisible.value = true
}

function chooseCategory(value: string) {
  form.value.category = value
}

async function submit() {
  formError.value = ''
  fileError.value = ''
  if (!form.value.unitId || !form.value.description.trim() || !/^1[3-9]\d{9}$/.test(form.value.contactPhone)) {
    formError.value = '请选择房屋，填写问题和有效手机号。'
    return
  }
  if (files.value.length > 9 || files.value.some(file => file.size > 10 * 1024 * 1024)) {
    fileError.value = '附件最多 9 张，单张不超过 10 MiB。'
    return
  }
  submitting.value = true
  try {
    const result = await submitOwnerWorkOrderWithAttachments(form.value, submissionKey.value, files.value)
    formVisible.value = false
    submissionKey.value = ''
    const uploaded = files.value.length
    if (result.attachmentFailed) {
      lastReceipt.value = { id: result.id, message: `报修已创建，但 ${uploaded} 张照片未能全部上传；可以稍后在详情里补充。`, tone: 'warning' }
      await load()
      ElMessage.error('工单已创建，附件上传失败')
      return
    }
    if (result.attachmentCompletionFailed) {
      lastReceipt.value = { id: result.id, message: `报修已创建，${uploaded} 张照片状态待系统确认；不会要求你重复上传。`, tone: 'warning' }
      ElMessage.warning('报修已创建，附件状态未确认，系统稍后处理')
    } else {
      lastReceipt.value = { id: result.id, message: uploaded ? `报修已提交，${uploaded} 张现场照片已随工单上传。` : '报修已提交，物业会尽快接单。', tone: 'success' }
      ElMessage.success('报修已提交')
    }
    files.value = []
    releasePreviews([])
    await load()
  } catch (error) {
    formError.value = errorMessage(error, '提交报修失败')
    ElMessage.error(formError.value)
  } finally {
    submitting.value = false
  }
}

async function openDetail(item: OwnerWorkOrderResponse) {
  try {
    const { data } = await getOwnerWorkOrder({ path: { workOrderId: item.id } })
    if (data) { detail.value = data; detailVisible.value = true }
  } catch (error) { ElMessage.error(errorMessage(error, '加载报修详情失败')) }
}

function selectFiles(event: unknown) {
  const target = (event as { target?: { files?: File[]; value?: string } }).target
  const selected = target?.files ? Array.from(target.files) : []
  fileError.value = ''
  if (!selected.length) return
  const accepted: File[] = []
  for (const file of selected) {
    if (files.value.length + accepted.length >= 9) {
      fileError.value = '最多添加 9 张照片。'
      break
    }
    if (!file.type.startsWith('image/')) {
      fileError.value = '只支持 JPG、PNG、WebP 图片。'
      continue
    }
    if (file.size > 10 * 1024 * 1024) {
      fileError.value = `${file.name} 超过 10 MiB，未加入上传。`
      continue
    }
    accepted.push(file)
  }
  files.value = [...files.value, ...accepted]
  previews.value = [...previews.value, ...accepted.map((file) => ({ file, url: URL.createObjectURL(file) }))]
  if (target) target.value = ''
}

function removeFile(index: number) {
  const removed = previews.value[index]
  if (removed) URL.revokeObjectURL(removed.url)
  files.value = files.value.filter((_, current) => current !== index)
  previews.value = previews.value.filter((_, current) => current !== index)
}

function dismissReceipt() {
  lastReceipt.value = null
}

onMounted(load)
onUnmounted(() => releasePreviews([]))
</script>

<template>
  <section class="work-orders p018-owner-orders">
    <header class="owner-page-head">
      <div class="owner-heading-copy">
        <p class="p018-eyebrow">业主报修</p>
        <h1>报修</h1>
        <p>提交问题、联系方式和现场照片。</p>
      </div>
      <button class="p018-btn p018-btn-primary new-order" type="button" @click="openCreate">
        <svg viewBox="0 0 20 20" fill="none" aria-hidden="true"><path d="M10 4v12M4 10h12" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" /></svg>
        新建报修
      </button>
    </header>

    <div v-if="lastReceipt" class="receipt-banner" :class="`receipt-${lastReceipt.tone}`" role="status">
      <span class="receipt-mark" aria-hidden="true"><WorkOrderMark :tone="lastReceipt.tone === 'success' ? 'done' : 'waiting'" size="sm" /></span>
      <div>
        <strong>{{ lastReceipt.message }}</strong>
        <span>工单编号 <span class="p018-mono">{{ lastReceipt.id }}</span></span>
      </div>
      <button type="button" class="receipt-close" aria-label="关闭提交提示" @click="dismissReceipt">×</button>
    </div>

    <section v-if="activeOrder" class="journey-card" aria-label="当前报修进度">
      <div class="journey-head">
        <div>
          <p class="p018-eyebrow">当前报修进度</p>
          <strong>{{ activeOrder.no || activeOrder.id }}</strong>
        </div>
        <span class="journey-status">{{ statusText(activeOrder.status) }}</span>
      </div>
      <ol class="journey">
        <li v-for="(step, index) in journeySteps" :key="step" :class="{ 'is-done': index < journeyIndex, 'is-now': index === journeyIndex }">
          <span class="journey-node" aria-hidden="true" />
          <span>{{ step }}</span>
        </li>
      </ol>
      <p class="journey-note">{{ activeOrder.description }}</p>
    </section>

    <section class="owner-list" aria-labelledby="owner-list-heading">
      <header class="list-head">
        <div>
          <p class="p018-eyebrow">报修记录</p>
          <h2 id="owner-list-heading">我的报修</h2>
        </div>
        <span class="list-count">{{ items.length }} 条</span>
      </header>

      <div v-if="loading" class="owner-loading" aria-busy="true">
        <div v-for="index in 3" :key="index" class="owner-skeleton">
          <span class="p018-skeleton skeleton-mark" />
          <div>
            <span class="p018-skeleton skeleton-title" />
            <span class="p018-skeleton skeleton-text" />
          </div>
        </div>
      </div>

      <div v-else-if="loadError" class="owner-state" role="alert">
        <span class="state-mark" aria-hidden="true"><WorkOrderMark tone="urgent" size="md" /></span>
        <strong>报修列表暂时没接上</strong>
        <p>{{ loadError }}</p>
        <button type="button" class="p018-btn p018-btn-quiet" @click="load">重新加载</button>
      </div>

      <div v-else-if="!items.length" class="owner-state">
        <span class="state-mark" aria-hidden="true"><WorkOrderMark tone="neutral" size="md" /></span>
        <strong>还没有报修记录</strong>
        <p>提交第一条报修后，这里会显示处理进度和现场材料。</p>
        <button type="button" class="p018-btn p018-btn-primary" @click="openCreate">提交第一条报修</button>
      </div>

      <div v-else class="owner-cards">
        <button v-for="item in items" :key="item.id" class="owner-card card" type="button" @click="openDetail(item)">
          <div class="card-head">
            <WorkOrderMark :tone="statusTone(item.status)" size="md" />
            <div class="card-title">
              <h3>{{ categoryHead(item.category) }}</h3>
              <p>{{ categoryTail(item.category) }}</p>
            </div>
            <span class="card-status" :class="`status-${statusTone(item.status)}`">{{ statusText(item.status) }}</span>
          </div>
          <p class="card-description">{{ item.description || '暂无问题描述' }}</p>
          <div class="card-foot">
            <span class="p018-mono">{{ item.no || item.id }}</span>
            <span>{{ formatDate(item.createdAt) }}</span>
            <span class="card-enter" aria-hidden="true">→</span>
          </div>
        </button>
      </div>
    </section>

    <el-dialog v-model="formVisible" class="p018-dialog owner-create-dialog" modal-class="p018-overlay" title="新建报修" width="min(520px, 92vw)" append-to-body :close-on-click-modal="false">
      <div class="dialog-intro">
        <span class="dialog-mark" aria-hidden="true"><WorkOrderMark tone="waiting" size="md" /></span>
        <div>
          <p class="p018-eyebrow">填写报修信息</p>
          <p>选择房屋、描述问题，可同时上传现场照片。</p>
        </div>
      </div>

      <div v-if="formError" class="form-error" role="alert">{{ formError }}</div>

      <el-form label-position="top" class="owner-form">
        <el-form-item label="房屋">
          <el-select v-model="form.unitId" placeholder="请选择本人绑定房屋">
            <el-option v-for="unit in auth.user?.units ?? []" :key="unit.unitId" :label="unit.unitName" :value="unit.unitId" />
          </el-select>
        </el-form-item>

        <div class="form-field">
          <span class="field-label">分类 <small>选一个最接近的，稍后由物业复核</small></span>
          <div class="category-chips" role="group" aria-label="报修分类">
            <button
              v-for="preset in categoryPresets"
              :key="preset.value"
              type="button"
              :aria-pressed="form.category === preset.value"
              @click="chooseCategory(preset.value)"
            >
              <strong>{{ preset.label }}</strong>
              <span>{{ preset.hint }}</span>
            </button>
          </div>
          <el-input v-model="form.category" maxlength="64" placeholder="可点选上方分类，也可自行填写" />
        </div>

        <el-form-item label="问题描述" required>
          <el-input v-model="form.description" type="textarea" :rows="4" maxlength="2000" show-word-limit placeholder="发生了什么、从哪里开始、现在还能不能用" />
        </el-form-item>

        <el-form-item label="联系电话" required>
          <el-input v-model="form.contactPhone" inputmode="tel" maxlength="11" placeholder="物业到场前会先联系你" />
        </el-form-item>

        <div class="form-field">
          <span class="field-label">现场照片 <small>可选，最多 9 张</small></span>
          <label class="upload-zone" for="owner-file-input">
            <span class="upload-icon" aria-hidden="true"><svg viewBox="0 0 32 32" fill="none"><path d="M16 22V8m0 0-5 5m5-5 5 5M5 23v3h22v-3" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round" /></svg></span>
            <span class="upload-copy">
              <strong>{{ files.length ? `已选 ${files.length} 张 · ${selectedSize}` : '添加现场照片' }}</strong>
              <small>JPG / PNG / WebP，单张 ≤10 MiB</small>
            </span>
            <span class="upload-add" aria-hidden="true">+</span>
          </label>
          <input id="owner-file-input" class="file-input" type="file" accept="image/jpeg,image/png,image/webp" multiple @change="selectFiles" />

          <div v-if="previews.length" class="file-previews">
            <figure v-for="(preview, index) in previews" :key="preview.url" class="file-preview">
              <img :src="preview.url" :alt="preview.file.name" />
              <figcaption>
                <strong>{{ preview.file.name }}</strong>
                <span>{{ formatFileSize(preview.file.size) }}</span>
              </figcaption>
              <button type="button" class="remove-file" :aria-label="`移除 ${preview.file.name}`" @click="removeFile(index)">×</button>
            </figure>
          </div>
          <p v-if="fileError" class="file-error" role="alert">{{ fileError }}</p>
        </div>
      </el-form>

      <div v-if="submitting" class="submit-progress" role="status">
        <span class="progress-dot" aria-hidden="true" />
        <div>
          <strong>{{ files.length ? `正在创建工单并上传 ${files.length} 张照片…` : '正在提交报修…' }}</strong>
          <span>请保持此页打开，完成后会在这里告诉你结果。</span>
        </div>
      </div>

      <template #footer>
        <el-button :disabled="submitting" @click="formVisible = false">先不提交</el-button>
        <el-button type="primary" :loading="submitting" :disabled="!canSubmit" @click="submit">
          {{ submitting ? '正在提交' : files.length ? `提交并上传 ${files.length} 张` : '提交报修' }}
        </el-button>
      </template>
    </el-dialog>

    <el-drawer v-model="detailVisible" class="p018-drawer" modal-class="p018-overlay" title="报修详情" size="min(520px, 92vw)" append-to-body>
      <div v-if="detail" class="owner-detail">
        <div class="detail-head">
          <span class="detail-mark" aria-hidden="true"><WorkOrderMark :tone="statusTone(detail.status)" size="lg" /></span>
          <div>
            <p class="p018-eyebrow">{{ detail.no || detail.id }}</p>
            <h3>{{ categoryHead(detail.category) }}</h3>
            <span class="card-status" :class="`status-${statusTone(detail.status)}`">{{ statusText(detail.status) }}</span>
          </div>
        </div>
        <p class="detail-description">{{ detail.description }}</p>
        <dl class="detail-facts">
          <div><dt>房屋</dt><dd>{{ detail.unitName || '未提供' }}</dd></div>
          <div><dt>提交时间</dt><dd>{{ formatDate(detail.createdAt) }}</dd></div>
          <div v-if="detail.repairerNote"><dt>处理记录</dt><dd>{{ detail.repairerNote }}</dd></div>
        </dl>
        <h4>时间线</h4>
        <ol class="detail-timeline">
          <li v-for="event in detail.timeline" :key="event.id">
            <span class="detail-node" aria-hidden="true" />
            <div><strong>{{ event.action }}</strong><span>{{ formatDate(event.at) }} · {{ event.actorName || event.actorType }}</span><p v-if="event.comment">{{ event.comment }}</p></div>
          </li>
        </ol>
        <h4>附件</h4>
        <div v-if="detail.attachments?.length" class="detail-attachments">
          <button v-for="(file, index) in detail.attachments" :key="file.fileId" type="button" class="detail-file">
            <AttachmentGlyph :index="index + 1" :image="file.mimeType?.startsWith('image/')" />
            <span>{{ file.fileName }}</span>
          </button>
        </div>
        <p v-else class="detail-empty">暂无附件。</p>
      </div>
    </el-drawer>
  </section>
</template>

<style scoped>
.work-orders {
  display: grid;
  gap: 18px;
  min-width: 0;
  animation: p018-reveal 380ms var(--p018-ease-out) both;
}

.owner-page-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 14px;
}

.owner-heading-copy {
  min-width: 0;
}

.owner-heading-copy h1 {
  margin: 4px 0 0;
  color: var(--p018-ink);
  font-family: var(--p018-font-display);
  font-size: 34px;
  font-weight: 600;
  letter-spacing: 0.01em;
  line-height: 1.25;
}

.owner-heading-copy > p:last-child {
  max-width: 320px;
  margin: 7px 0 0;
  color: var(--p018-ink-muted);
  font-size: 13px;
  line-height: 1.55;
}

.new-order {
  min-height: 46px;
  flex: 0 0 auto;
  padding: 0 15px;
  font-size: 13px;
}

.new-order svg {
  width: 17px;
  height: 17px;
}

.receipt-banner {
  display: flex;
  align-items: flex-start;
  gap: 10px;
  padding: 12px;
  border: 1px solid var(--p018-success-soft);
  border-radius: var(--p018-radius-sm);
  background: var(--p018-success-soft);
  color: var(--p018-success);
}

.receipt-warning {
  border-color: var(--p018-warning-soft);
  background: var(--p018-warning-soft);
  color: var(--p018-warning);
}

.receipt-mark {
  flex: 0 0 auto;
}

.receipt-banner > div {
  display: grid;
  min-width: 0;
  flex: 1;
  gap: 2px;
}

.receipt-banner strong {
  font-size: 12px;
  line-height: 1.5;
}

.receipt-banner span {
  color: var(--p018-ink-muted);
  font-size: 12px;
}

.receipt-close {
  width: 28px;
  height: 28px;
  flex: 0 0 auto;
  padding: 0;
  border: 0;
  border-radius: 50%;
  background: transparent;
  color: currentColor;
  font-size: 20px;
  line-height: 1;
  cursor: pointer;
}

.journey-card {
  overflow: hidden;
  padding: 16px;
  border: 1px solid var(--p018-glass-border-dark);
  border-radius: var(--p018-radius-md);
  background:
    radial-gradient(circle at 88% 10%, var(--p018-glass-border-dark), transparent 34%),
    var(--p018-ridge);
  color: var(--p018-paper-raised);
  box-shadow: var(--p018-shadow-glass);
}

.journey-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
}

.journey-head .p018-eyebrow {
  color: var(--p018-brass);
}

.journey-head strong {
  display: block;
  margin-top: 2px;
  color: var(--p018-paper-raised);
  font-family: var(--p018-font-mono);
  font-size: 13px;
  font-weight: 500;
  letter-spacing: 0;
  line-height: 1.5;
}

.journey-status {
  min-height: 26px;
  flex: 0 0 auto;
  padding: 0 9px;
  border: 1px solid var(--p018-glass-border-dark);
  border-radius: 999px;
  color: var(--p018-brass-soft);
  font-size: 12px;
  line-height: 24px;
  white-space: nowrap;
}

.journey {
  position: relative;
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 4px;
  margin: 18px 0 0;
  padding: 0;
  list-style: none;
}

.journey::before {
  position: absolute;
  top: 7px;
  right: 12%;
  left: 12%;
  height: 1px;
  background: var(--p018-glass-border-dark);
  content: '';
}

.journey li {
  position: relative;
  z-index: 1;
  display: grid;
  justify-items: center;
  gap: 7px;
  color: color-mix(in srgb, var(--p018-paper-raised) 46%, transparent);
  font-size: 12px;
  text-align: center;
}

.journey-node {
  width: 13px;
  height: 13px;
  border: 2px solid var(--p018-ridge-soft);
  border-radius: 50%;
  background: var(--p018-ridge);
}

.journey li.is-done,
.journey li.is-now {
  color: var(--p018-paper-raised);
}

.journey li.is-done .journey-node {
  border-color: var(--p018-brass);
  background: var(--p018-brass);
}

.journey li.is-now .journey-node {
  border-color: var(--p018-brass-soft);
  background: var(--p018-accent);
  box-shadow: 0 0 0 4px color-mix(in srgb, var(--p018-accent) 28%, transparent);
}

.journey-note {
  margin: 14px 0 0;
  padding-top: 12px;
  border-top: 1px solid var(--p018-glass-border-dark);
  color: color-mix(in srgb, var(--p018-paper-raised) 72%, transparent);
  font-size: 12px;
  line-height: 1.6;
}

.owner-list {
  display: grid;
  gap: 10px;
}

.list-head {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  gap: 10px;
}

.list-head h2 {
  margin: 3px 0 0;
  color: var(--p018-ink);
  font-family: var(--p018-font-display);
  font-size: 22px;
  font-weight: 600;
  letter-spacing: 0.01em;
  line-height: 1.3;
}

.list-count {
  color: var(--p018-ink-muted);
  font-family: var(--p018-font-mono);
  font-size: 12px;
}

.owner-cards,
.owner-loading {
  display: grid;
  gap: 8px;
}

.owner-card {
  display: grid;
  gap: 10px;
  width: 100%;
  padding: 14px;
  border: 1px solid var(--p018-border);
  border-radius: var(--p018-radius-md);
  background: var(--p018-paper-raised);
  color: inherit;
  font: inherit;
  text-align: left;
  cursor: pointer;
  box-shadow: 0 2px 0 transparent;
  transition: transform var(--p018-press) var(--p018-ease-press), border-color var(--p018-quick) ease, box-shadow var(--p018-quick) ease;
}

.owner-card:hover {
  border-color: var(--p018-border-strong);
  box-shadow: var(--p018-shadow-soft);
  transform: translateY(-1px);
}

.owner-card:active {
  transform: scale(0.992);
}

.card-head {
  display: flex;
  align-items: flex-start;
  gap: 10px;
}

.card-title {
  min-width: 0;
  flex: 1;
}

.card-title h3 {
  margin: 1px 0 0;
  color: var(--p018-ink);
  font-size: 15px;
  font-weight: 600;
  line-height: 1.35;
}

.card-title p {
  margin: 2px 0 0;
  color: var(--p018-ink-muted);
  font-size: 12px;
}

.card-status {
  display: inline-flex;
  min-height: 24px;
  align-items: center;
  padding: 0 8px;
  border: 1px solid var(--p018-border);
  border-radius: 999px;
  background: var(--p018-paper-sunk);
  color: var(--p018-ink-muted);
  font-size: 12px;
  font-weight: 600;
  white-space: nowrap;
}

.status-progress {
  border-color: var(--p018-info-soft);
  background: var(--p018-info-soft);
  color: var(--p018-info);
}

.status-done {
  border-color: var(--p018-success-soft);
  background: var(--p018-success-soft);
  color: var(--p018-success);
}

.status-waiting {
  border-color: var(--p018-warning-soft);
  background: var(--p018-warning-soft);
  color: var(--p018-warning);
}

.status-urgent {
  border-color: var(--p018-accent-soft);
  background: var(--p018-accent-soft);
  color: var(--p018-accent-deep);
}

.card-description {
  display: -webkit-box;
  overflow: hidden;
  margin: 0;
  color: var(--p018-ink-soft);
  font-size: 13px;
  line-height: 1.6;
  overflow-wrap: anywhere;
  -webkit-box-orient: vertical;
  -webkit-line-clamp: 2;
}

.card-foot {
  display: flex;
  align-items: center;
  gap: 8px;
  color: var(--p018-ink-muted);
  font-size: 12px;
}

.card-foot span:first-child {
  color: var(--p018-ink-soft);
}

.card-enter {
  margin-left: auto;
  color: var(--p018-accent-deep);
  font-size: 16px;
}

.owner-loading {
  padding: 4px 0;
}

.owner-skeleton {
  display: flex;
  gap: 10px;
  padding: 14px;
  border: 1px solid var(--p018-border);
  border-radius: var(--p018-radius-md);
  background: var(--p018-paper-raised);
}

.skeleton-mark {
  width: 36px;
  height: 36px;
  flex: 0 0 auto;
  border-radius: 12px;
}

.owner-skeleton div {
  display: grid;
  flex: 1;
  align-content: center;
  gap: 7px;
}

.skeleton-title {
  width: 42%;
  height: 12px;
}

.skeleton-text {
  width: 78%;
  height: 10px;
}

.owner-state {
  display: grid;
  justify-items: center;
  gap: 6px;
  padding: 28px 18px;
  border: 1px dashed var(--p018-border-strong);
  border-radius: var(--p018-radius-md);
  background: color-mix(in srgb, var(--p018-paper-raised) 56%, transparent);
  text-align: center;
}

.owner-state strong {
  color: var(--p018-ink);
  font-family: var(--p018-font-display);
  font-size: 18px;
  font-weight: 600;
  line-height: 1.4;
}

.owner-state p {
  max-width: 300px;
  margin: 0;
  color: var(--p018-ink-muted);
  font-size: 12px;
  line-height: 1.6;
}

.owner-state .p018-btn {
  margin-top: 8px;
}

.state-mark {
  width: 44px;
  height: 44px;
}

.dialog-intro {
  display: flex;
  align-items: flex-start;
  gap: 10px;
  margin-bottom: 14px;
}

.dialog-mark {
  flex: 0 0 auto;
}

.dialog-intro p:last-child {
  margin: 3px 0 0;
  color: var(--p018-ink-muted);
  font-size: 12px;
  line-height: 1.6;
}

.form-error,
.file-error {
  margin: 0 0 10px;
  padding: 9px 11px;
  border: 1px solid var(--p018-danger-soft);
  border-radius: var(--p018-radius-xs);
  background: var(--p018-danger-soft);
  color: var(--p018-danger);
  font-size: 12px;
  line-height: 1.5;
}

.owner-form :deep(.el-form-item) {
  margin-bottom: 14px;
}

.owner-form :deep(.el-select) {
  width: 100%;
}

.form-field {
  display: grid;
  gap: 7px;
  margin-bottom: 14px;
}

.field-label {
  display: flex;
  flex-wrap: wrap;
  align-items: baseline;
  gap: 6px;
  color: var(--p018-ink-soft);
  font-size: 14px;
  font-weight: 600;
}

.field-label small {
  color: var(--p018-ink-muted);
  font-size: 12px;
  font-weight: 400;
}

.category-chips {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 6px;
}

.category-chips button {
  display: grid;
  gap: 2px;
  min-height: 54px;
  padding: 8px 10px;
  border: 1px solid var(--p018-border);
  border-radius: var(--p018-radius-sm);
  background: var(--p018-paper-raised);
  color: var(--p018-ink-soft);
  font: inherit;
  text-align: left;
  cursor: pointer;
  transition: background-color var(--p018-quick) ease, border-color var(--p018-quick) ease, transform var(--p018-press) var(--p018-ease-press);
}

.category-chips button strong {
  color: var(--p018-ink);
  font-size: 12px;
  font-weight: 600;
}

.category-chips button span {
  color: var(--p018-ink-muted);
  font-size: 12px;
}

.category-chips button[aria-pressed='true'] {
  border-color: var(--p018-accent);
  background: var(--p018-accent-soft);
}

.category-chips button:active {
  transform: scale(0.985);
}

.upload-zone {
  display: flex;
  min-height: 76px;
  align-items: center;
  gap: 10px;
  padding: 10px 12px;
  border: 1px dashed var(--p018-border-strong);
  border-radius: var(--p018-radius-sm);
  background: var(--p018-paper-sunk);
  cursor: pointer;
  transition: border-color var(--p018-quick) ease, background-color var(--p018-quick) ease;
}

.upload-zone:hover {
  border-color: var(--p018-accent);
  background: var(--p018-brass-soft);
}

.upload-icon {
  display: inline-grid;
  width: 38px;
  height: 38px;
  flex: 0 0 auto;
  place-items: center;
  border: 1px solid var(--p018-border);
  border-radius: 12px;
  background: var(--p018-paper-raised);
  color: var(--p018-accent-deep);
}

.upload-icon svg {
  width: 22px;
  height: 22px;
}

.upload-copy {
  display: grid;
  min-width: 0;
  flex: 1;
  gap: 2px;
}

.upload-copy strong {
  color: var(--p018-ink);
  font-size: 12px;
}

.upload-copy small {
  color: var(--p018-ink-muted);
  font-size: 12px;
}

.upload-add {
  color: var(--p018-accent-deep);
  font-size: 24px;
  line-height: 1;
}

.file-input {
  position: absolute;
  width: 1px;
  height: 1px;
  overflow: hidden;
  clip: rect(0 0 0 0);
  clip-path: inset(50%);
  white-space: nowrap;
}

.file-previews {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 6px;
}

.file-preview {
  position: relative;
  display: grid;
  gap: 4px;
  margin: 0;
  padding: 5px;
  border: 1px solid var(--p018-border);
  border-radius: var(--p018-radius-xs);
  background: var(--p018-paper-raised);
}

.file-preview img {
  width: 100%;
  aspect-ratio: 1;
  border-radius: 5px;
  object-fit: cover;
  background: var(--p018-paper-sunk);
}

.file-preview figcaption {
  display: grid;
  min-width: 0;
  gap: 1px;
}

.file-preview figcaption strong {
  overflow: hidden;
  color: var(--p018-ink);
  font-size: 12px;
  font-weight: 600;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.file-preview figcaption span {
  color: var(--p018-ink-muted);
  font-size: 12px;
}

.remove-file {
  position: absolute;
  top: 2px;
  right: 2px;
  display: inline-grid;
  width: 24px;
  height: 24px;
  place-items: center;
  padding: 0;
  border: 1px solid var(--p018-glass-border-light);
  border-radius: 50%;
  background: color-mix(in srgb, var(--p018-ridge) 64%, transparent);
  color: var(--p018-paper-raised);
  font-size: 16px;
  line-height: 1;
  cursor: pointer;
}

.submit-progress {
  display: flex;
  align-items: flex-start;
  gap: 10px;
  margin-top: 4px;
  padding: 10px 12px;
  border: 1px solid var(--p018-info-soft);
  border-radius: var(--p018-radius-sm);
  background: var(--p018-info-soft);
}

.progress-dot {
  width: 9px;
  height: 9px;
  margin-top: 3px;
  flex: 0 0 auto;
  border-radius: 50%;
  background: var(--p018-info);
  animation: submit-pulse 900ms ease-in-out infinite;
}

.submit-progress div {
  display: grid;
  gap: 2px;
}

.submit-progress strong {
  color: var(--p018-info);
  font-size: 12px;
}

.submit-progress span {
  color: var(--p018-ink-muted);
  font-size: 12px;
}

@keyframes submit-pulse {
  0%, 100% { opacity: 0.45; transform: scale(0.82); }
  50% { opacity: 1; transform: scale(1.12); }
}

.owner-detail {
  display: grid;
  gap: 14px;
}

.detail-head {
  display: flex;
  align-items: flex-start;
  gap: 12px;
}

.detail-mark {
  flex: 0 0 auto;
}

.detail-head h3 {
  margin: 2px 0 4px;
  color: var(--p018-ink);
  font-family: var(--p018-font-display);
  font-size: 22px;
  font-weight: 600;
  letter-spacing: 0.01em;
  line-height: 1.3;
}

.detail-description {
  margin: 0;
  color: var(--p018-ink-soft);
  font-size: 14px;
  line-height: 1.7;
}

.detail-facts {
  display: grid;
  gap: 1px;
  overflow: hidden;
  margin: 0;
  border: 1px solid var(--p018-border);
  border-radius: var(--p018-radius-sm);
  background: var(--p018-border);
}

.detail-facts div {
  padding: 10px 12px;
  background: var(--p018-paper-raised);
}

.detail-facts dt {
  color: var(--p018-ink-muted);
  font-size: 12px;
}

.detail-facts dd {
  margin: 2px 0 0;
  color: var(--p018-ink);
  font-size: 13px;
  line-height: 1.6;
}

.owner-detail h4 {
  margin: 4px 0 0;
  color: var(--p018-ink);
  font-family: var(--p018-font-display);
  font-size: 19px;
  font-weight: 600;
  letter-spacing: 0.01em;
  line-height: 1.35;
}

.detail-timeline {
  display: grid;
  gap: 0;
  margin: 0;
  padding: 0;
  list-style: none;
}

.detail-timeline li {
  position: relative;
  display: grid;
  grid-template-columns: 12px minmax(0, 1fr);
  gap: 9px;
  padding-bottom: 14px;
}

.detail-node {
  width: 10px;
  height: 10px;
  margin-top: 3px;
  border: 2px solid var(--p018-paper-raised);
  border-radius: 50%;
  background: var(--p018-info);
  box-shadow: 0 0 0 1px var(--p018-border-strong);
}

.detail-timeline div {
  display: grid;
  gap: 1px;
}

.detail-timeline strong {
  color: var(--p018-ink);
  font-size: 12px;
}

.detail-timeline span {
  color: var(--p018-ink-muted);
  font-size: 12px;
}

.detail-timeline p {
  margin: 3px 0 0;
  color: var(--p018-ink-muted);
  font-size: 12px;
  line-height: 1.6;
}

.detail-attachments {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 8px;
}

.detail-file {
  display: grid;
  gap: 4px;
  padding: 8px;
  border: 1px solid var(--p018-border);
  border-radius: var(--p018-radius-sm);
  background: var(--p018-paper-sunk);
  color: var(--p018-ink);
  font: inherit;
  font-size: 12px;
  text-align: left;
}

.detail-empty {
  margin: 0;
  color: var(--p018-ink-muted);
  font-size: 12px;
}

@media (max-width: 430px) {
  .owner-page-head {
    flex-direction: column;
    align-items: stretch;
  }

  .new-order {
    align-self: flex-start;
  }

  .owner-heading-copy h1 {
    font-size: 30px;
  }

  .file-previews {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}

@media (prefers-reduced-motion: reduce) {
  .progress-dot {
    animation: none;
  }
}
</style>
