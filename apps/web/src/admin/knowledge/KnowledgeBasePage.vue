<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  createKnowledgeArticle,
  disableKnowledgeArticle,
  getKnowledgeArticle,
  publishKnowledgeArticle,
  updateKnowledgeArticle,
  type KnowledgeArticleResponse,
  type KnowledgeArticleStatus,
} from '@property-agent/api-client'
import { useAuthStore } from '@/stores/auth'
import { errorMessage } from '@/shared/api/errors'
import PrototypeStatGrid from '@/admin/components/PrototypeStatGrid.vue'
import KnowledgeDocumentImportDialog from './KnowledgeDocumentImportDialog.vue'
import { showAnalysisRegion, useKnowledgeSearch } from './knowledgeSearch'
import { canImportKnowledgeDocuments } from './knowledgeDocumentImport'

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
const canManage = canImportKnowledgeDocuments(auth.user?.roles ?? [])
const analysisVisible = showAnalysisRegion(canManage)

const {
  loading,
  statsLoaded,
  items,
  total,
  page,
  query,
  listState,
  pageCategories,
  load,
  search,
  clearFilters,
  retry,
  goToPage,
  applyCategorySuggestion,
} = useKnowledgeSearch()

const summaryStats = computed(() => [
  { label: '知识条目', value: statsLoaded.value ? total.value : '—', note: '当前筛选结果', tone: 'brand' as const, icon: 'document' as const },
  { label: '已发布', value: statsLoaded.value ? items.value.filter((item) => item.status === 'PUBLISHED').length : '—', note: '本页条目', tone: 'success' as const, icon: 'chart' as const },
  { label: '草稿', value: statsLoaded.value ? items.value.filter((item) => item.status === 'DRAFT').length : '—', note: '本页条目', tone: 'warning' as const, icon: 'clock' as const },
  { label: '分类数', value: statsLoaded.value ? new Set(items.value.map((item) => item.category).filter(Boolean)).size : '—', note: '本页覆盖分类', tone: 'ai' as const, icon: 'building' as const },
])

const dialogVisible = ref(false)
const editingId = ref('')
const editingStatus = ref<KnowledgeArticleStatus | ''>('')
const form = reactive({
  title: '',
  content: '',
  category: '',
})
const submitting = ref(false)
const importDialogVisible = ref(false)
const openingImportedDraft = ref(false)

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

async function openImportedDraft(articleId: string) {
  if (!canManage || openingImportedDraft.value) return
  openingImportedDraft.value = true
  try {
    const { data } = await getKnowledgeArticle({ path: { articleId } })
    if (!data) {
      ElMessage.error('草稿详情暂不可用，请稍后重试')
      return
    }
    importDialogVisible.value = false
    openEdit(data)
  } catch (err) {
    ElMessage.error(errorMessage(err, '加载草稿详情失败，请稍后重试'))
  } finally {
    openingImportedDraft.value = false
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
        <p>整理物业服务 SOP、常见问题及应答素材，提升客服效率与服务质量。</p>
      </div>
      <RouterLink to="/admin/knowledge/compare">对照已发布制度</RouterLink>
    </header>

    <PrototypeStatGrid :items="summaryStats" />

    <div class="knowledge-content">
      <div class="knowledge-main">
        <section class="knowledge-panel category-panel" aria-labelledby="category-title">
          <div class="panel-heading">
            <h2 id="category-title">当前页分类</h2>
            <span class="panel-caption">按当前结果汇总</span>
          </div>
          <p v-if="loading" class="panel-empty">正在加载当前页分类…</p>
          <p v-else-if="!pageCategories.length" class="panel-empty">当前页没有知识条目。</p>
          <ul v-else class="category-list">
            <li v-for="category in pageCategories" :key="category.label + (category.selectable ? '' : '-placeholder')">
              <button
                type="button"
                class="category-suggestion"
                :disabled="!category.selectable"
                :title="category.selectable ? '按该分类精确筛选' : '未分类占位不可筛选'"
                @click="applyCategorySuggestion(category)"
              >
                <span>{{ category.label }}</span><strong>{{ category.count }}</strong>
              </button>
            </li>
          </ul>
          <p class="panel-caption category-note">建议仅来自当前页结果，点击可按该分类精确筛选；完整分类需手动输入。</p>
        </section>

        <section class="knowledge-panel" aria-labelledby="knowledge-list-title">
          <div class="panel-heading">
            <h2 id="knowledge-list-title">知识列表 <span class="panel-caption">当前筛选结果共 {{ statsLoaded ? total : '—' }} 条</span></h2>
          </div>
          <div class="page-toolbar">
            <div class="filters">
              <el-input
                v-model="query.keyword"
                placeholder="搜索标题或正文"
                clearable
                class="keyword-input"
                @keyup.enter="search"
                @clear="search"
              />
              <el-input
                v-model="query.category"
                placeholder="分类精确匹配"
                clearable
                class="category-input"
                @keyup.enter="search"
                @clear="search"
              />
              <el-select v-model="query.status" placeholder="全部状态" clearable class="status-select" @change="search">
                <el-option label="草稿" value="DRAFT" />
                <el-option label="已发布" value="PUBLISHED" />
                <el-option label="已停用" value="DISABLED" />
              </el-select>
              <el-button type="primary" plain @click="search">搜索</el-button>
              <el-button @click="clearFilters">清空</el-button>
            </div>
            <div v-if="canManage" class="knowledge-actions">
              <el-button type="primary" plain @click="importDialogVisible = true">导入文档</el-button>
              <el-button type="primary" @click="openCreate">新建知识条目</el-button>
            </div>
          </div>

          <p v-if="listState === 'loading'" class="panel-empty list-state">正在加载知识列表…</p>

          <el-table v-if="listState === 'ready'" v-loading="loading" :data="items" border stripe>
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

          <p v-if="listState === 'error'" class="panel-empty list-state">
            加载失败，已不显示过期结果，请重试。
            <el-button size="small" @click="retry">重试</el-button>
          </p>
          <p v-else-if="listState === 'empty'" class="panel-empty list-state">当前筛选条件没有匹配的知识条目。</p>

          <el-pagination
            v-model:current-page="page"
            :page-size="query.limit"
            :total="total"
            layout="total, prev, pager, next"
            class="pager"
            @current-change="goToPage"
          />
        </section>
      </div>
      <aside v-if="analysisVisible" class="knowledge-aside">
        <section class="knowledge-panel" aria-labelledby="popular-analysis-title">
          <div class="panel-heading"><h2 id="popular-analysis-title">热门分析</h2></div>
          <div class="unavailable-state">
            <span aria-hidden="true">≋</span>
            <p>热门分析暂不可用：来源引用完整性尚未核实</p>
            <small>引用来源覆盖与发布时态核实完成后才会提供排行数据。</small>
          </div>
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

    <KnowledgeDocumentImportDialog
      v-if="canManage"
      v-model="importDialogVisible"
      @imported="() => load()"
      @edit-draft="openImportedDraft"
    />
  </div>
</template>

<style scoped>
.knowledge-content {
  display: grid;
  grid-template-columns: minmax(0, 2.2fr) minmax(280px, 0.9fr);
  align-items: start;
  gap: var(--spacing-3);
  min-width: 0;
}

.knowledge-main, .knowledge-aside { display: grid; gap: var(--spacing-3); min-width: 0; }
.knowledge-panel { min-width: 0; padding: var(--spacing-4); border: 1px solid var(--color-border); border-radius: var(--radius-md); background: var(--color-surface); box-shadow: var(--shadow-sm); }
.panel-heading { display: flex; align-items: center; justify-content: space-between; gap: var(--spacing-3); padding-bottom: var(--spacing-3); border-bottom: 1px solid var(--color-border); }
.knowledge-panel h2 { margin: 0; color: var(--color-text-primary); font-size: var(--font-size-h3); }
.panel-caption, .panel-empty { color: var(--color-text-secondary); font-size: var(--font-size-secondary); }
.category-list { display: flex; flex-wrap: wrap; gap: var(--spacing-2); margin: var(--spacing-3) 0 0; padding: 0; list-style: none; }
.category-list li { display: flex; }
.category-list strong { color: var(--color-brand-700); font-weight: 600; }
.category-note { margin: var(--spacing-3) 0 0; }
.unavailable-state { display: flex; min-height: 144px; flex-direction: column; align-items: center; justify-content: center; text-align: center; }
.unavailable-state > span { color: var(--color-text-placeholder); font-size: 26px; line-height: 1; }
.unavailable-state p { margin: var(--spacing-2) 0 var(--spacing-1); color: var(--color-text-regular); font-size: var(--font-size-body); }
.unavailable-state small { max-width: 250px; color: var(--color-text-secondary); font-size: var(--font-size-secondary); line-height: var(--line-height-secondary); }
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
  flex-wrap: wrap;
  justify-content: space-between;
  align-items: center;
  margin-bottom: var(--spacing-4);
}

.knowledge-actions { display: flex; flex-wrap: wrap; justify-content: flex-end; gap: var(--spacing-2); }

.filters {
  display: flex;
  flex-wrap: wrap;
  gap: var(--spacing-2);
}

.status-select {
  width: 140px;
}

.keyword-input {
  width: 220px;
}

.category-input {
  width: 180px;
}

@media (max-width: 900px) {
  .page-toolbar { align-items: stretch; flex-direction: column; gap: var(--spacing-3); }
  .filters { flex-wrap: wrap; }
  .knowledge-actions { justify-content: flex-start; }
}

@media (max-width: 520px) {
  .filters > * { flex: 1 1 140px; }
  .keyword-input, .category-input, .status-select { width: auto; }
}

.category-suggestion {
  display: flex;
  align-items: center;
  gap: var(--spacing-2);
  padding: var(--spacing-1) var(--spacing-3);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-pill);
  background: transparent;
  color: var(--color-text-regular);
  font-size: var(--font-size-secondary);
  cursor: pointer;
}

.category-suggestion:hover {
  border-color: var(--color-brand-700);
  color: var(--color-brand-700);
}

.category-suggestion:disabled {
  cursor: not-allowed;
  opacity: 0.55;
}

.category-suggestion:disabled:hover {
  border-color: var(--color-border);
  color: var(--color-text-regular);
}

.list-state {
  display: flex;
  align-items: center;
  gap: var(--spacing-3);
  margin: var(--spacing-3) 0 0;
}

.pager {
  margin-top: var(--spacing-4);
  justify-content: flex-end;
}
</style>
