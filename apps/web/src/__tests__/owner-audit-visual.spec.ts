import { describe, expect, it } from 'vitest'
import auditEventSource from '@/admin/audit/AuditEventPage.vue?raw'
import bindingPanelSource from '@/admin/owner/components/BindingPanel.vue?raw'
import contactListSource from '@/admin/owner/components/ContactList.vue?raw'
import ownerAccountsSource from '@/admin/owner/OwnerAccountsPage.vue?raw'
import ownerContactPageSource from '@/admin/owner/OwnerContactPage.vue?raw'

const productionSources = {
  OwnerContactPage: ownerContactPageSource,
  ContactList: contactListSource,
  BindingPanel: bindingPanelSource,
  OwnerAccountsPage: ownerAccountsSource,
  AuditEventPage: auditEventSource,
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
const viewportSize = /(?:width|size)="min\(\d+px,\s*(?:calc\(100vw - var\(--spacing-\d+\)\)|100vw)\)"/i

function expectToContainAll(source: string, snippets: string[]) {
  for (const snippet of snippets) expect(source).toContain(snippet)
}

describe('P012 UI-6 owner and audit visual contract', () => {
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

  it('preserves owner contact composition, CRUD, roles and read-only ROLE-003 behavior', () => {
    expectToContainAll(ownerContactPageSource, ['ContactList', 'BindingPanel', '<ContactList />', '<BindingPanel />'])
    expectToContainAll(contactListSource, [
      'createOwnerContact', 'listOwnerContacts', 'listUnits', 'updateOwnerContact',
      "const canCreate = auth.hasAnyRole(['ROLE-001', 'ROLE-002'])",
      "const canEdit = auth.hasAnyRole(['ROLE-001', 'ROLE-002'])",
      'async function load()', 'async function loadUnitOptions()', 'function openCreate()',
      'function openEdit(contact: OwnerContactResponse)', 'async function submitForm()',
      'keyword: query.keyword || undefined', 'offset: (page.value - 1) * query.limit', 'limit: query.limit',
      'body: { name: form.name, phone: form.phone }',
      'unitIds: form.unitIds.length > 0 ? form.unitIds : undefined',
      '@keyup.enter="page = 1; load()"', '@click="page = 1; load()"',
      '@click="openCreate"', '@click="openEdit(asContact(row))"', '@click="submitForm"',
    ])
    expect(contactListSource).not.toContain("hasAnyRole(['ROLE-003'])")
    expect(contactListSource).toMatch(viewportSize)
    expect(contactListSource).toMatch(/overflow-x\s*:\s*auto/i)
  })

  it('preserves binding, primary-payer history, effective dates and write role gate', () => {
    expectToContainAll(bindingPanelSource, [
      'createBinding', 'listOwnerAccounts', 'listUnitBindings', 'listUnits', 'terminateBinding', 'updateBinding',
      "const canBind = auth.hasAnyRole(['ROLE-001', 'ROLE-002'])",
      'const primaryHistory = computed(', 'async function loadUnits()', 'async function loadBindings()', 'async function loadAccounts()',
      'function openBind()', 'async function submitBind()', 'async function confirmMakePrimary(binding: BindingResponse)',
      'async function confirmCancelPrimary(binding: BindingResponse)', 'function openTerminate(binding: BindingResponse)', 'async function submitTerminate()',
      'path: { unitId: selectedUnit.value.id }', 'path: { bindingId: binding.id }', 'path: { bindingId: terminateTarget.value.id }',
      'ownerAccountId: bindForm.value.ownerAccountId', 'isPrimaryPayer: bindForm.value.isPrimaryPayer',
      'effectiveTo: terminateForm.value.effectiveTo', 'reason: terminateForm.value.reason || undefined',
      'const isEffective = (b: BindingResponse) => !b.effectiveTo', 'v-for="(b, idx) in primaryHistory"',
      '当前责任人', '历史', '@click="openBind"', '@click="confirmMakePrimary(row as BindingResponse)"',
      '@click="confirmCancelPrimary(row as BindingResponse)"', '@click="openTerminate(row as BindingResponse)"',
    ])
    expect(bindingPanelSource).toMatch(/keyword:\s*unitQuery\.value\s*\|\|\s*undefined/)
    expect(bindingPanelSource).toMatch(/offset:\s*\(unitPage\.value - 1\) \* 10[\s\S]*?limit:\s*10/)
    expect(bindingPanelSource).not.toContain("hasAnyRole(['ROLE-003'])")
    expect(bindingPanelSource).toMatch(new RegExp(viewportSize.source, 'i'))
    expect(bindingPanelSource).toMatch(/overflow-x\s*:\s*auto/i)
  })

  it('preserves owner-account creation, debounce duplicate guard, password gate and ROLE-001 operations', () => {
    expectToContainAll(ownerAccountsSource, [
      'createOwnerAccount', 'disableOwnerAccount', 'enableOwnerAccount', 'listOwnerAccounts', 'listOwnerContacts', 'resetOwnerPassword',
      "const canManage = auth.hasAnyRole(['ROLE-001'])",
      'const PHONE_PATTERN = /^1[3-9]\\d{9}$/', 'let contactSearchTimer',
      'async function load()', 'function search()', 'async function loadContacts(keyword: string)', 'function searchContacts(keyword: string)',
      'window.clearTimeout(contactSearchTimer)', 'window.setTimeout(() => loadContacts(keyword), 300)',
      'async function openCreate()', 'async function onContactSelected(contactId: string)', 'async function submitForm()',
      'const duplicated = data?.items.some((a) => a.contactId === contactId)',
      '初始密码至少 8 位', 'contactId: form.contactId, phone: form.phone, password: form.password',
      'async function confirmDisable(account: OwnerAccountResponse)', 'async function confirmEnable(account: OwnerAccountResponse)',
      'async function confirmReset(account: OwnerAccountResponse)',
      'v-if="canManage"', '@click="confirmReset(asAccount(row))"', '@click="confirmDisable(asAccount(row))"', '@click="confirmEnable(asAccount(row))"',
      '@click="openCreate"', '@change="onContactSelected"', '@click="submitForm"',
    ])
    expect(ownerAccountsSource).toMatch(viewportSize)
    expect(ownerAccountsSource).toMatch(/overflow-x\s*:\s*auto/i)
  })

  it('preserves audit filters, role-domain query wiring, failure fallback, redacted context and object routes', () => {
    expectToContainAll(auditEventSource, [
      'listAuditEvents', 'getAuditEvent', 'useRouter', 'buildObjectRoute',
      "const domains: BusinessDomain[] = [", "'IDENTITY', 'PROPERTY', 'CUSTOMER_SERVICE', 'WORK_ORDER'",
      "'BILLING', 'COLLECTION', 'APPROVAL', 'AGENT', 'OPERATIONS', 'SECURITY'",
      "const actorTypes: AuditActorType[] = ['STAFF', 'OWNER', 'AGENT', 'SYSTEM', 'WORKER']",
      "const riskLevels: RiskLevel[] = ['L1', 'L2', 'L3']",
      "const results = ['SUCCESS', 'FAILURE', 'REJECTED'] as const",
      'async function load()', 'function onFilterChange()', 'function resetFilters()', 'async function openDetail(event: AuditEventResponse)',
      'function navigateToObject(event: AuditEventResponse)', 'function resultTagType(result: string)', 'function riskTagType(risk: string | undefined)',
      'businessDomain: (filters.value.businessDomain || undefined)', 'actorType: (filters.value.actorType || undefined)',
      'actorId: filters.value.actorId || undefined', 'action: filters.value.action || undefined',
      'objectType: filters.value.objectType || undefined', 'objectId: filters.value.objectId || undefined',
      'riskLevel: (filters.value.riskLevel || undefined)', 'result: (filters.value.result || undefined)',
      'correlationId: filters.value.correlationId || undefined', 'from: filters.value.from || undefined', 'to: filters.value.to || undefined',
      'selectedEvent.value = null', 'selectedEvent.value = data ?? event', 'drawerError.value = errorMessage(error, \'加载详情失败\')',
      'selectedEvent.value = event', 'const route = buildObjectRoute(objectType, objectId)', '对象类型 ${objectType} 暂不支持跳转',
      'JSON.stringify(selectedEvent.context, null, 2)', 'context-json',
    ])
    expect(auditEventSource).toMatch(/size="min\(\d+px,\s*(?:calc\(100vw - var\(--spacing-\d+\)\)|100vw)\)"/)
    expect(auditEventSource).toMatch(/overflow-x\s*:\s*auto/i)
  })
})
