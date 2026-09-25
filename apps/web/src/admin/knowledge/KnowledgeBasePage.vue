<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  createKnowledgeArticle,
  disableKnowledgeArticle,
  listKnowledgeArticles,
  publishKnowledgeArticle,
  updateKnowledgeArticle,
  type KnowledgeArticleResponse,
  type KnowledgeArticleStatus,
} from '@property-agent/api-client'
import { useAuthStore } from '@/stores/auth'
import { errorMessage } from '@/shared/api/errors'
import PrototypeStatGrid from '@/admin/components/PrototypeStatGrid.vue'

const STATUS_TEXT: Record<string, string> = {
  DRAFT: '草稿',
  PUBLISHED: '已发布',
  DISABLED: '已停用',
}

const STATUS_TAG: Record<string, 'warning' | 'success' | 'info'> = {
  DRAFT: 'warning',
  PUBLISHED: 'success',
  DISABLED: 'info',
}

const auth = useAuthStore()
const canManage = auth.hasAnyRole(['ROLE-001'])

const loading = ref(false)
const items = ref<KnowledgeArticleResponse[]>([])
const total = ref(0)
const query = reactive({
  status: '' as KnowledgeArticleStatus | '',
  offset: 0,
  limit: 20,
})
const page = ref(1)

const summaryStats = computed(() => [
  { label: '知识条目', value: total.value, note: '当前筛选结果', tone: 'brand' as const, icon: 'document' as const },
  { label: '已发布', value: items.value.filter((item) => item.status === 'PUBLISHED').length, note: '本页条目', tone: 'success' as const, icon: 'chart' as const },
  { label: '草稿', value: items.value.filter((item) => item.status === 'DRAFT').length, note: '本页条目', tone: 'warning' as const, icon: 'clock' as const },
  { label: '分类数', value: new Set(items.value.map((item) => item.category).filter(Boolean)).size, note: '本页覆盖分类', tone: 'ai' as const, icon: 'building' as const },
])
const pageCategories = computed(() => {
  const counts = new Map<string, number>()
  for (const article of items.value) {
    const category = article.category || '未分类'
    counts.set(category, (counts.get(category) ?? 0) + 1)
  }
  return [...counts.entries()].map(([label, count]) => ({ label, count }))
})

const dialogVisible = ref(false)
const editingId = ref('')
const editingStatus = ref<KnowledgeArticleStatus | ''>('')
const form = reactive({
  title: '',
  content: '',
  category: '',
})
const submitting = ref(false)

async function load() {
  loading.value = true
  try {
    const { data } = await listKnowledgeArticles({
      query: {
        status: query.status || undefined,
        offset: (page.value - 1) * query.limit,
        limit: query.limit,
      },
    })
    if (data) {
      items.value = data.items
      total.value = data.total
    }
  } catch (err) {
    ElMessage.error(errorMessage(err, '加载知识库失败'))
  } finally {
    loading.value = false
  }
}

function search() {
  page.value = 1
  load()
}

function resetForm() {
  editingId.value = ''
  editingStatus.value = ''
  form.title = ''
  form.content = ''
  form.category = ''
}

function openCreate() {
  resetForm()
  dialogVisible.value = true
}

function openEdit(row: KnowledgeArticleResponse) {
  resetForm()
  editingId.value = row.id
  editingStatus.value = row.status
  form.title = row.title
  form.content = row.content
  form.category = row.category || ''
  if (row.status === 'PUBLISHED') {
    ElMessage.info('已发布条目编辑后将回到草稿，需重新发布才能生效')
  }
  dialogVisible.value = true
}

async function submitForm() {
  if (!form.title.trim()) {
    ElMessage.warning('请输入标题')
    return
  }
  if (form.title.length > 200) {
    ElMessage.warning('标题最长 200 字')
    return
  }
  if (!form.content.trim()) {
    ElMessage.warning('请输入内容')
    return
  }
  if (form.category && form.category.length > 64) {
    ElMessage.warning('分类最长 64 字')
    return
  }
  submitting.value = true
  try {
    if (editingId.value) {
      await updateKnowledgeArticle({
        path: { articleId: editingId.value },
        body: {
          title: form.title.trim(),
          content: form.content.trim(),
          category: form.category.trim() || undefined,
        },
      })
      ElMessage.success(editingStatus.value === 'PUBLISHED' ? '已保存，条目回到草稿待重新发布' : '已保存')
    } else {
      await createKnowledgeArticle({
        body: {
          title: form.title.trim(),
          content: form.content.trim(),
          category: form.category.trim() || undefined,
        },
      })
      ElMessage.success('知识条目已创建（草稿）')
    }
    dialogVisible.value = false
    await load()
  } catch (err) {
    ElMessage.error(errorMessage(err, '保存失败，请检查输入'))
  } finally {
    submitting.value = false
  }
}

async function confirmPublish(row: KnowledgeArticleResponse) {
  try {
    await ElMessageBox.confirm(
      `发布后「${row.title}」将作为客服 Agent 自动回答的依据，确定发布？`,
      '发布知识条目',
      { type: 'warning' },
    )
    await publishKnowledgeArticle({ path: { articleId: row.id } })
    ElMessage.success('已发布')
    await load()
  } catch (err) {
    if (err instanceof Error && err.name === 'CanceledError') {
      return
    }
    ElMessage.error(errorMessage(err, '发布失败，请重试'))
  }
}

async function confirmDisable(row: KnowledgeArticleResponse) {
  try {
    await ElMessageBox.confirm(
      `停用后「${row.title}」将不再作为客服 Agent 自动回答的依据，确定停用？`,
      '停用知识条目',
      { type: 'warning' },
    )
    await disableKnowledgeArticle({ path: { articleId: row.id } })
    ElMessage.success('已停用')
    await load()
  } catch (err) {
    if (err instanceof Error && err.name === 'CanceledError') {
      return
    }
    ElMessage.error(errorMessage(err, '停用失败，请重试'))
  }
}

const asArticle = (row: unknown) => row as KnowledgeArticleResponse

onMounted(load)
</script>

<template>
  <div class="knowledge-page">
    <header class="page-heading">
      <div>
        <p class="page-path">客服中心 / 知识库</p>
        <h1>知识库</h1>
        <p>维护客服 Agent 自动回答的依据条目，发布后立即生效。</p>
      </div>
    </header>

    <PrototypeStatGrid :items="summaryStats" />

    <div class="knowledge-content">
      <section class="knowledge-panel" aria-labelledby="knowledge-list-title">
        <h2 id="knowledge-list-title">知识列表</h2>
        <div class="page-toolbar">
          <div class="filters">
            <el-select v-model="query.status" placeholder="全部状态" clearable class="status-select" @change="search">
              <el-option label="草稿" value="DRAFT" />
              <el-option label="已发布" value="PUBLISHED" />
              <el-option label="已停用" value="DISABLED" />
            </el-select>
            <el-button @click="search">刷新</el-button>
          </div>
          <el-button v-if="canManage" type="primary" @click="openCreate">新建知识条目</el-button>
        </div>

        <el-table v-loading="loading" :data="items" border stripe>
          <el-table-column prop="title" label="标题" min-width="220" show-overflow-tooltip />
          <el-table-column prop="content" label="内容" min-width="280" show-overflow-tooltip />
          <el-table-column prop="category" label="分类" min-width="100">
            <template #default="{ row }">{{ row.category || '—' }}</template>
          </el-table-column>
          <el-table-column label="状态" width="100">
            <template #default="{ row }">
              <el-tag :type="STATUS_TAG[row.status]" size="small">{{ STATUS_TEXT[row.status] }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column label="发布时间" min-width="160">
            <template #default="{ row }">
              {{ row.publishedAt ? new Date(row.publishedAt).toLocaleString() : '—' }}
            </template>
          </el-table-column>
          <el-table-column v-if="canManage" label="操作" width="220" fixed="right">
            <template #default="{ row }">
              <el-button size="small" @click="openEdit(asArticle(row))">编辑</el-button>
              <el-button
                v-if="row.status === 'DRAFT' || row.status === 'DISABLED'"
                size="small"
                type="success"
                plain
                @click="confirmPublish(asArticle(row))"
              >
                发布
              </el-button>
              <el-button
                v-if="row.status === 'PUBLISHED'"
                size="small"
                type="danger"
                plain
                @click="confirmDisable(asArticle(row))"
              >
                停用
              </el-button>
            </template>
          </el-table-column>
        </el-table>

        <el-pagination
          v-model:current-page="page"
          :page-size="query.limit"
          :total="total"
          layout="total, prev, pager, next"
          class="pager"
          @current-change="load"
        />
      </section>
      <aside class="knowledge-aside">
        <section class="knowledge-panel" aria-labelledby="category-title">
          <h2 id="category-title">搜索与分类</h2>
          <p class="panel-caption">当前筛选页 · 仅展示已有分类</p>
          <p v-if="!pageCategories.length" class="panel-empty">当前页没有知识条目。</p>
          <ul v-else class="category-list">
            <li v-for="category in pageCategories" :key="category.label">
              <span>{{ category.label }}</span><strong>{{ category.count }}</strong>
            </li>
          </ul>
        </section>
        <section class="knowledge-panel" aria-labelledby="knowledge-hit-title">
          <h2 id="knowledge-hit-title">知识命中率</h2>
          <p class="panel-empty">当前接口没有知识命中统计口径，暂无法展示。</p>
        </section>
        <section class="knowledge-panel" aria-labelledby="popular-questions-title">
          <h2 id="popular-questions-title">热门问答</h2>
          <p class="panel-empty">当前接口没有问答排行，暂无法展示。</p>
        </section>
      </aside>
    </div>

    <el-dialog v-model="dialogVisible" :title="editingId ? '编辑知识条目' : '新建知识条目'" width="560px">
      <el-form :model="form" label-width="80px">
        <el-form-item label="标题">
          <el-input v-model="form.title" maxlength="200" show-word-limit placeholder="如：电梯困人处理流程" />
        </el-form-item>
        <el-form-item label="内容">
          <el-input
            v-model="form.content"
            type="textarea"
            :rows="8"
            placeholder="客服 Agent 自动回答将以此为依据，请描述完整、准确"
          />
        </el-form-item>
        <el-form-item label="分类">
          <el-input v-model="form.category" maxlength="64" placeholder="如：应急 / 缴费 / 管理（可选）" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="submitting" @click="submitForm">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.knowledge-content {
  display: grid;
  grid-template-columns: minmax(0, 1fr) minmax(280px, 300px);
  align-items: start;
  gap: var(--spacing-4);
  min-width: 0;
}

.knowledge-aside { display: grid; gap: var(--spacing-4); min-width: 0; }
.knowledge-panel { min-width: 0; padding: var(--spacing-5); border: 1px solid var(--color-border); border-radius: var(--radius-lg); background: var(--color-surface); box-shadow: var(--shadow-sm); }
.knowledge-panel h2 { margin: 0 0 var(--spacing-4); color: var(--color-text-primary); font-size: var(--font-size-h3); }
.panel-caption, .panel-empty { color: var(--color-text-secondary); font-size: var(--font-size-secondary); }
.category-list { display: grid; gap: var(--spacing-3); margin: var(--spacing-4) 0 0; padding: 0; list-style: none; }
.category-list li { display: flex; justify-content: space-between; gap: var(--spacing-3); padding-bottom: var(--spacing-2); border-bottom: 1px solid var(--color-border); }
@media (max-width: 1100px) { .knowledge-content { grid-template-columns: minmax(0, 1fr); } .knowledge-aside { grid-template-columns: repeat(3, minmax(0, 1fr)); } }
@media (max-width: 700px) { .knowledge-aside { grid-template-columns: minmax(0, 1fr); } }
.page-heading {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--spacing-4);
}

.page-heading h1 {
  margin: var(--spacing-1) 0;
  color: var(--color-text-primary);
  font-size: var(--font-size-h1);
  line-height: var(--line-height-h1);
}

.page-heading p {
  margin: var(--spacing-1) 0 0;
  color: var(--color-text-secondary);
}

.page-path {
  font-size: var(--font-size-secondary);
}

.knowledge-page {
  display: grid;
  gap: var(--spacing-4);
}

.page-toolbar {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: var(--spacing-4);
}

.filters {
  display: flex;
  gap: var(--spacing-2);
}

.status-select {
  width: 140px;
}

.pager {
  margin-top: var(--spacing-4);
  justify-content: flex-end;
}
</style>
