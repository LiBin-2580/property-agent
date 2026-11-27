import { describe, expect, it } from 'vitest'
// @ts-expect-error Node fs is available in Vitest's Node runtime, not in the browser app.
import { readFileSync } from 'node:fs'
import accountListSource from '@/admin/accounts/AccountList.vue?raw'
import agentControlSource from '@/admin/agent/AgentControlPage.vue?raw'
import approvalQueueSource from '@/admin/agent/ApprovalQueuePage.vue?raw'
import auditEventSource from '@/admin/audit/AuditEventPage.vue?raw'
import adminHomeSource from '@/admin/AdminHome.vue?raw'
import billGenerationSource from '@/admin/billing/BillGenerationPage.vue?raw'
import billsSource from '@/admin/billing/BillsPage.vue?raw'
import chargeStandardSource from '@/admin/billing/ChargeStandardPage.vue?raw'
import communityLedgerSource from '@/admin/community/CommunityLedgerPage.vue?raw'
import buildingSectionSource from '@/admin/community/components/BuildingSection.vue?raw'
import unitSectionSource from '@/admin/community/components/UnitSection.vue?raw'
import collectionTasksSource from '@/admin/collection/CollectionTasksPage.vue?raw'
import importWizardSource from '@/admin/imports/ImportWizardPage.vue?raw'
import uploadStepSource from '@/admin/imports/components/UploadStep.vue?raw'
import confirmStepSource from '@/admin/imports/components/ConfirmStep.vue?raw'
import errorReportStepSource from '@/admin/imports/components/ErrorReportStep.vue?raw'
import knowledgeBaseSource from '@/admin/knowledge/KnowledgeBasePage.vue?raw'
import ownerAccountsSource from '@/admin/owner/OwnerAccountsPage.vue?raw'
import ownerContactSource from '@/admin/owner/OwnerContactPage.vue?raw'
import bindingPanelSource from '@/admin/owner/components/BindingPanel.vue?raw'
import contactListSource from '@/admin/owner/components/ContactList.vue?raw'
import conversationDetailSource from '@/admin/customerservice/ConversationDetailPage.vue?raw'
import conversationListSource from '@/admin/customerservice/ConversationListPage.vue?raw'
import billSummarySource from '@/admin/customerservice/components/BillSummaryCard.vue?raw'
import workOrderDetailSource from '@/admin/workorders/WorkOrderDetailPage.vue?raw'
import workOrderListSource from '@/admin/workorders/WorkOrderListPage.vue?raw'
import adminLayoutSource from '@/layouts/AdminLayout.vue?raw'

const adminVueModules = import.meta.glob('../admin/**/*.vue', {
  eager: true,
  query: '?raw',
  import: 'default',
}) as Record<string, string>

const productionModules = import.meta.glob('../**/*.{css,ts,vue}', {
  eager: true,
  query: '?raw',
  import: 'default',
}) as Record<string, string>

const productionSource = Object.entries(productionModules)
  .filter(([path]) => !path.includes('/__tests__/'))
  .map(([, source]) => source)
  .join('\n')
const themeSource = readFileSync(new URL('../shared/styles/theme.css', import.meta.url), 'utf8')
const tokensSource = readFileSync(new URL('../shared/styles/tokens.css', import.meta.url), 'utf8')

const governanceSource = [
  accountListSource,
  agentControlSource,
  approvalQueueSource,
  auditEventSource,
  collectionTasksSource,
].join('\n')

const billingSource = [
  billGenerationSource,
  billsSource,
  chargeStandardSource,
  knowledgeBaseSource,
  workOrderListSource,
].join('\n')

const communityImportSource = [
  communityLedgerSource,
  buildingSectionSource,
  unitSectionSource,
  importWizardSource,
  uploadStepSource,
].join('\n')

const ownerImportResultSource = [
  confirmStepSource,
  errorReportStepSource,
  ownerAccountsSource,
  ownerContactSource,
  bindingPanelSource,
].join('\n')

const serviceDetailSource = [
  contactListSource,
  conversationDetailSource,
  conversationListSource,
  billSummarySource,
  workOrderDetailSource,
].join('\n')

describe('管理端视觉系统静态契约', () => {
  it('Element Plus 主题映射优先于组件基础样式的默认主色', () => {
    expect(themeSource).toContain('html:root {')
    expect(themeSource).toContain('--el-color-primary: var(--color-brand-600)')
    expect(themeSource).toContain('--el-input-focus-border-color: var(--color-brand-600)')
    expect(themeSource).toContain('--el-text-color-placeholder: var(--color-text-secondary)')
    expect(themeSource).toContain('--el-text-color-disabled: var(--color-text-placeholder)')
    expect(tokensSource).toContain('--shadow-focus: 0 0 0 3px var(--color-brand-600)')
  })

  it('工作台待审批指标标明当前账号可见范围', () => {
    expect(adminHomeSource).toContain("label: '当前账号待审批'")
  })

  it('管理端壳层和工作台不引用迁移别名或硬编码色值', () => {
    const source = `${adminLayoutSource}\n${adminHomeSource}`

    expect(source).not.toMatch(/--color-(primary|bg|surface-alt)\b/)
    expect(source).not.toMatch(/--spacing-(xs|sm|md|lg|xl|2xl|3xl)\b/)
    expect(source).not.toMatch(/--font-size-(xs|sm|base|md|lg|xl|xxl)\b/)
    expect(source).not.toContain('--font-family-display')
    expect(source).not.toMatch(/#[0-9a-f]{3,8}\b/i)
    expect(source).not.toMatch(/rgba?\s*\(/i)
    expect(source).not.toContain('物业管理端（骨架）')
  })

  it('生产前端不回流 Legacy 色板或 Inter Tight 字体', () => {
    const legacyColors = [
      '#409eff',
      '#67c23a',
      '#e6a23c',
      '#f56c6c',
      '#909399',
      '#303133',
      '#606266',
      '#c0c4cc',
      '#dcdfe6',
      '#ebeef5',
      '#f5f7fa',
    ]

    for (const color of legacyColors) {
      expect(productionSource.toLowerCase()).not.toContain(color)
    }
    expect(productionSource.toLowerCase()).not.toContain('inter tight')
    expect(productionSource.toLowerCase()).not.toContain('inter-tight')
  })

  it('管理端保留可见的 AI 状态和键盘工作入口', () => {
    expect(adminHomeSource).toContain('AI 服务已接入')
    expect(adminHomeSource).toContain('goApprovals')
    expect(adminHomeSource).toContain('业务动态')
    expect(adminHomeSource).toContain('待我审批')
  })

  it('治理运营页面不回流 Legacy Token 或页面级硬编码视觉值', () => {
    expect(governanceSource).not.toMatch(/--color-(primary|bg|surface-alt)\b/)
    expect(governanceSource).not.toMatch(/--spacing-(xs|sm|md|lg|xl|2xl|3xl)\b/)
    expect(governanceSource).not.toMatch(/--font-size-(xs|sm|base|md|lg|xl|xxl)\b/)
    expect(governanceSource).not.toContain('--font-family-display')
    expect(governanceSource).not.toMatch(/#[0-9a-f]{3,8}\b/i)
    expect(governanceSource).not.toMatch(/rgba?\s*\(/i)
    expect(governanceSource).not.toMatch(/\sstyle\s*=/i)
    expect(governanceSource).toContain('L2 人工审批')
    expect(governanceSource).toContain('L3 人工处理')
    expect(governanceSource).toContain('已暂停')
  })

  it('收费、知识库与工单列表页面保持 v2 Token 和中文状态层级', () => {
    expect(billingSource).not.toMatch(/--color-(primary|bg|surface-alt)\b/)
    expect(billingSource).not.toMatch(/--spacing-(xs|sm|md|lg|xl|2xl|3xl)\b/)
    expect(billingSource).not.toMatch(/--font-size-(xs|sm|base|md|lg|xl|xxl)\b/)
    expect(billingSource).not.toContain('--font-family-display')
    expect(billingSource).not.toMatch(/#[0-9a-f]{3,8}\b/i)
    expect(billingSource).not.toMatch(/rgba?\s*\(/i)
    expect(billingSource).not.toMatch(/\sstyle\s*=/i)
    expect(billingSource).toContain('L3 高风险')
    expect(billingSource).toContain('可生成')
  })

  it('台账与导入页面不回流旧 Token 或页面魔法样式', () => {
    expect(communityImportSource).not.toMatch(/--color-(primary|bg|surface-alt)\b/)
    expect(communityImportSource).not.toMatch(/--spacing-(xs|sm|md|lg|xl|2xl|3xl)\b/)
    expect(communityImportSource).not.toMatch(/--font-size-(xs|sm|base|md|lg|xl|xxl)\b/)
    expect(communityImportSource).not.toContain('--font-family-display')
    expect(communityImportSource).not.toMatch(/#[0-9a-f]{3,8}\b/i)
    expect(communityImportSource).not.toMatch(/rgba?\s*\(/i)
    expect(communityImportSource).not.toMatch(/\sstyle\s*=/i)
    expect(communityImportSource).toContain('上传')
    expect(communityImportSource).toContain('full-width')
  })

  it('导入结果与业主管理页面保持 v2 Token 和状态文字', () => {
    expect(ownerImportResultSource).not.toMatch(/--color-(primary|bg|surface-alt)\b/)
    expect(ownerImportResultSource).not.toMatch(/--spacing-(xs|sm|md|lg|xl|2xl|3xl)\b/)
    expect(ownerImportResultSource).not.toMatch(/--font-size-(xs|sm|base|md|lg|xl|xxl)\b/)
    expect(ownerImportResultSource).not.toContain('--font-family-display')
    expect(ownerImportResultSource).not.toMatch(/#[0-9a-f]{3,8}\b/i)
    expect(ownerImportResultSource).not.toMatch(/rgba?\s*\(/i)
    expect(ownerImportResultSource).not.toMatch(/\sstyle\s*=/i)
    expect(ownerImportResultSource).toContain('full-width')
    expect(ownerImportResultSource).toContain('绑定业主账号')
    expect(ownerImportResultSource).toContain('错误')
  })

  it('客服与工单详情保持 AI 语义分区并阻止 Legacy 回流', () => {
    expect(serviceDetailSource).not.toMatch(/--color-(primary|bg|surface-alt)\b/)
    expect(serviceDetailSource).not.toMatch(/--spacing-(xs|sm|md|lg|xl|2xl|3xl)\b/)
    expect(serviceDetailSource).not.toMatch(/--font-size-(xs|sm|base|md|lg|xl|xxl)\b/)
    expect(serviceDetailSource).not.toContain('--font-family-display')
    expect(serviceDetailSource).not.toMatch(/#[0-9a-f]{3,8}\b/i)
    expect(serviceDetailSource).not.toMatch(/rgba?\s*\(/i)
    expect(serviceDetailSource).not.toMatch(/\sstyle\s*=/i)
    expect(serviceDetailSource).toContain('var(--color-ai-50)')
    expect(serviceDetailSource).toContain('Agent 决策')
    expect(serviceDetailSource).toContain('引用依据')
  })

  it('管理端全部 Vue 组件自动拦截硬编码视觉值、<12px 字号与 v-html', () => {
    // 仅允许既有一处待迁移页面保留旧 spacing/font 别名；所有新组件和所有硬编码/XSS 规则零豁免。
    const legacyAliasAllowlist = new Set(['../admin/owner/OwnerNotificationBatchesPage.vue'])
    const entries = Object.entries(adminVueModules)
    expect(entries.length).toBeGreaterThan(20)
    for (const [filePath, source] of entries) {
      expect(source, `${filePath} legacy color token`).not.toMatch(/--color-(primary|bg|surface-alt)\b/)
      if (!legacyAliasAllowlist.has(filePath)) {
        expect(source, `${filePath} legacy spacing token`).not.toMatch(/--spacing-(xs|sm|md|lg|xl|2xl|3xl)\b/)
        expect(source, `${filePath} legacy font token`).not.toMatch(/--font-size-(xs|sm|base|md|lg|xl|xxl)\b/)
      }
      expect(source, `${filePath} legacy display font`).not.toContain('--font-family-display')
      expect(source, `${filePath} hardcoded hex color`).not.toMatch(/#[0-9a-f]{3,8}\b/i)
      expect(source, `${filePath} hardcoded rgb/rgba`).not.toMatch(/rgba?\s*\(/i)
      expect(source, `${filePath} inline style`).not.toMatch(/\sstyle\s*=/i)
      expect(source, `${filePath} font-size < 12px`).not.toMatch(/font-size\s*:\s*(?:[0-9]|1[01])px\b/i)
      expect(source, `${filePath} v-html`).not.toContain('v-html')
    }
  })
})
