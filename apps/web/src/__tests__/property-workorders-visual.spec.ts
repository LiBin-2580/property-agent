import { describe, expect, it } from 'vitest'
import buildingSectionSource from '@/admin/community/components/BuildingSection.vue?raw'
import unitSectionSource from '@/admin/community/components/UnitSection.vue?raw'
import communityLedgerSource from '@/admin/community/CommunityLedgerPage.vue?raw'
import workOrderDetailSource from '@/admin/workorders/WorkOrderDetailPage.vue?raw'
import workOrderListSource from '@/admin/workorders/WorkOrderListPage.vue?raw'

const productionSources = {
  CommunityLedgerPage: communityLedgerSource,
  BuildingSection: buildingSectionSource,
  UnitSection: unitSectionSource,
  WorkOrderListPage: workOrderListSource,
  WorkOrderDetailPage: workOrderDetailSource,
}

// Keep the exact-token boundary: --color-text-primary/regular/secondary are
// active tokens and must not be mistaken for the --color-text alias.
const legacyToken = /--(?:color-(?:primary(?:-dark)?|bg(?:-page)?|surface-alt|text(?:-muted)?(?!-[a-z]))|spacing-(?:xs|sm|md|lg|xl|2xl|3xl)|font-size-(?:xs|sm|base|md|lg|xl|xxl))\b/i
const hardCodedColor = /#[0-9a-f]{3,8}\b/i
const hardCodedFont = /font-size\s*:\s*[^;}\n]*(?:\d+px|rem|em)/i
const hardCodedShadow = /box-shadow\s*:\s*[^;}\n]*(?:\d+px|rgba?\(|#)/i
const hardCodedRadius = /border-radius\s*:\s*[^;}\n]*(?:\d+px|rem|em)/i
const hardCodedSpacing = /(?:margin|padding|gap)(?:-(?:top|right|bottom|left))?\s*:\s*[^;}\n]*(?:\d+px|rem|em)/i
const inlineSpacing = /style\s*=\s*["'][^"']*(?:margin|padding|gap|width|height)\s*:/i

function expectToContainAll(source: string, snippets: string[]) {
  for (const snippet of snippets) expect(source).toContain(snippet)
}

describe('P012 UI-5 property and work-order visual contract', () => {
  it('uses active visual tokens without local literals or inline spacing', () => {
    expect('--color-text').toMatch(legacyToken)
    expect('--color-text-primary').not.toMatch(legacyToken)
    expect('--color-text-regular').not.toMatch(legacyToken)
    expect('--color-text-secondary').not.toMatch(legacyToken)

    for (const [name, source] of Object.entries(productionSources)) {
      expect(source, `${name} contains a Legacy compatibility token`).not.toMatch(legacyToken)
      expect(source, `${name} contains a hard-coded color`).not.toMatch(hardCodedColor)
      expect(source, `${name} contains a hard-coded font declaration`).not.toMatch(hardCodedFont)
      expect(source, `${name} contains a non-token shadow`).not.toMatch(hardCodedShadow)
      expect(source, `${name} contains a hard-coded radius`).not.toMatch(hardCodedRadius)
      expect(source, `${name} contains a hard-coded spacing declaration`).not.toMatch(hardCodedSpacing)
      expect(source, `${name} contains inline spacing`).not.toMatch(inlineSpacing)
    }
  })

  it('preserves community loading, edit permissions and current update contract', () => {
    expectToContainAll(communityLedgerSource, [
      'getCommunity', 'updateCommunity', 'BuildingSection', 'UnitSection',
      "const canEdit = auth.hasAnyRole(['ROLE-001'])",
      'async function load()', 'function openEdit()', 'async function submitEdit()', 'onMounted(load)',
      'v-if="canEdit"', '@click="openEdit"', '@click="submitEdit"',
      'body: { name: form.value.name, address: form.value.address || undefined }',
    ])
    expect(communityLedgerSource).toMatch(/width="min\(480px,\s*calc\(100vw - var\(--spacing-\d+\)\)\)"/)
  })

  it('preserves building CRUD APIs, role gate, handlers and responsive table/dialog', () => {
    expectToContainAll(buildingSectionSource, [
      'createBuilding', 'listBuildings', 'updateBuilding',
      "const canEdit = auth.hasAnyRole(['ROLE-001'])",
      'async function load()', 'function openCreate()', 'function openEdit(building: BuildingResponse)', 'async function submitForm()',
      '@click="openCreate"', '@click="openEdit(asBuilding(row))"', '@click="submitForm"',
      'path: { buildingId: editing.value.id }',
      "body: { name: form.name, code: form.code || undefined }",
    ])
    expect(buildingSectionSource).toMatch(/width="min\((?:420|480)px,\s*calc\(100vw - var\(--spacing-\d+\)\)\)"/)
    expect(buildingSectionSource).toMatch(/overflow-x\s*:\s*auto/i)
  })

  it('preserves unit tree lazy loading, paged search, CRUD and role gate', () => {
    expectToContainAll(unitSectionSource, [
      'createUnit', 'listBuildings', 'listUnits', 'updateUnit',
      "const canEdit = auth.hasAnyRole(['ROLE-001'])",
      'async function loadTree()', 'async function onNodeExpand(node: UnitTreeNode)', 'async function search()',
      'function openCreate()', 'function openEdit(unit: UnitResponse)', 'async function submitForm()',
      'query: { buildingId: node.id, offset: 0, limit: 100 }',
      'query: { keyword: keyword.value.trim(), offset, limit: 100 }',
      'while (offset < total)', '@node-expand="onNodeExpand"', '@click="search()"', '@click="openCreate"',
      '@click.stop="openEdit(node.unit!)"',
      'body: { buildingId: form.buildingId, name: form.name, area: form.area, remark: form.remark || undefined }',
    ])
    expect(unitSectionSource).toMatch(/width="min\((?:480|520)px,\s*calc\(100vw - var\(--spacing-\d+\)\)\)"/)
  })

  it('preserves work-order list filters, query shape and named detail route', () => {
    expectToContainAll(workOrderListSource, [
      'useRouter', 'listWorkOrders', 'const filters = ref({ status: \'\', riskLevel: \'\', buildingId: \'\', keyword: \'\' })',
      'const statuses = [', 'PENDING_INFO', 'PENDING_ASSIGNMENT', 'PENDING_ACCEPTANCE', 'IN_PROGRESS',
      'PENDING_INSPECTION', 'CLOSED', 'CANCELLED', 'REJECTED',
      'status: (filters.value.status || undefined)', 'riskLevel: (filters.value.riskLevel || undefined)',
      'buildingId: filters.value.buildingId || undefined', 'keyword: filters.value.keyword || undefined',
      'offset: (page.value - 1) * 20', 'limit: 20',
      '@submit.prevent="load"', '@keyup.enter="load"', '@click="page=1;load()"', '@current-change="load"',
      "router.push({ name:'admin-workorder-detail', params:{ workOrderId: row.id } })",
    ])
    expect(workOrderListSource).toMatch(/overflow-x\s*:\s*auto/i)
  })

  it('preserves detail permissions, If-Match writes, attachments, timeout and Agent decision facts', () => {
    expectToContainAll(workOrderDetailSource, [
      'cancelWorkOrder', 'downloadFile', 'getWorkOrder', 'getWorkOrderTimeoutSettings', 'inspectWorkOrder',
      'updateWorkOrderTimeoutSettings', 'rejectWorkOrder', 'setExpectedCompletion', 'uploadWorkOrderAttachments',
      'canCancelWorkOrder', 'canInspectWorkOrder', 'canRejectWorkOrder', 'canSetExpectedCompletion', 'canManageTimeoutSettings',
      'agentDecisionPath', 'hasAgentDecision as containsAgentDecision',
      'async function load()', 'async function loadTimeoutSettings()', 'async function editTimeoutSettings()',
      "async function action(kind:'cancel'|'reject')", 'async function expected()', 'async function inspect(passed:boolean)',
      'async function upload(event:unknown)', 'async function download(fileId:string,name:string)',
      'stateConflict(e)', 'CanceledError',
      "headers:{'If-Match':timeoutSettings.value.version||'0'}",
      "headers:{'If-Match':detail.value.version||'0'}",
      'multiple accept="image/jpeg,image/png,image/webp"', '@change="upload"',
      'label="分类结果"', 'label="分类置信度"', 'label="风险等级"', 'label="决策/执行记录"',
      'label="推荐维修人员"', 'label="推荐理由"', 'label="分类时间"', 'label="L3 风险原因"',
      'v-if="!hasAgentDecision"', 'v-else', '等待 Agent 决策',
      '调整超时配置',
    ])
    expect(workOrderDetailSource).toMatch(/\{\{\s*decisionPath\s*\}\}/)
    expect(workOrderDetailSource).toMatch(/detail\.recommendedRepairerName/)
    expect(workOrderDetailSource).toMatch(/detail\.recommendationReason/)
    expect(workOrderDetailSource).toMatch(/v-if="canManageTimeoutSettings\(auth\.user\?\.roles\s*\|\|\s*\[\]\)"/)
    expect(workOrderDetailSource).toMatch(/router\.push\(\{\s*name:\s*['"]admin-workorders['"]\s*\}\)/)
    expect((workOrderDetailSource.match(/If-Match/g) ?? []).length).toBeGreaterThanOrEqual(4)
    expect(workOrderDetailSource).toMatch(/overflow-x\s*:\s*auto/i)
  })
})
