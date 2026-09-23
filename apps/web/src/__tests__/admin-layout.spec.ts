import { describe, expect, it } from 'vitest'
import adminLayoutSource from '@/layouts/AdminLayout.vue?raw'
import adminHomeSource from '@/admin/AdminHome.vue?raw'

type DirectoryEntry = {
  name: string
  isDirectory: () => boolean
}
type FileSystem = {
  readdirSync: (path: URL, options: { withFileTypes: true }) => DirectoryEntry[]
  readFileSync: (path: URL, encoding: 'utf8') => string
}

const nodeProcess = (globalThis as unknown as {
  process: { getBuiltinModule: (name: string) => unknown }
}).process
const { readdirSync, readFileSync } = nodeProcess.getBuiltinModule('node:fs') as FileSystem
const sourceRoot = new URL('..', import.meta.url)
const tokenSource = readFileSync(new URL('../shared/styles/tokens.css', import.meta.url), 'utf8')
const themeSource = readFileSync(new URL('../shared/styles/theme.css', import.meta.url), 'utf8')
const webPackageSource = readFileSync(new URL('../../package.json', import.meta.url), 'utf8')
const lockfileSource = readFileSync(new URL('../../../../package-lock.json', import.meta.url), 'utf8')

function readProductionSources(directory: URL): string[] {
  const sources: string[] = []
  for (const entry of readdirSync(directory, { withFileTypes: true })) {
    if (entry.name === '__tests__' || entry.name.endsWith('.spec.ts')) continue
    const entryUrl = new URL(entry.isDirectory() ? `${entry.name}/` : entry.name, directory)
    if (entry.isDirectory()) {
      sources.push(...readProductionSources(entryUrl))
    } else if (/\.(?:css|js|ts|tsx|vue)$/.test(entry.name)) {
      sources.push(readFileSync(entryUrl, 'utf8'))
    }
  }
  return sources
}

describe('AdminLayout mobile navigation', () => {
  it('provides explicit mobile open and close controls', () => {
    expect(adminLayoutSource).toContain('aria-label="打开管理端导航"')
    expect(adminLayoutSource).toContain('aria-label="关闭管理端导航"')
  })

  it('preserves authorized navigation routes and logout behavior', () => {
    for (const [guard, path] of [
      ['showAccounts', '/admin/accounts'], ['showCommunity', '/admin/community'],
      ['showOwnerContacts', '/admin/owner-contacts'], ['showOwnerAccounts', '/admin/owner-accounts'],
      ['showImports', '/admin/imports'], ['showKnowledge', '/admin/knowledge'],
      ['showWorkOrders', '/admin/work-orders'], ['showCollection', '/admin/collection'],
      ['showAuditEvents', '/admin/audit-events'],
    ]) expect(adminLayoutSource).toContain(`v-if="${guard}" index="${path}"`)
    expect(adminLayoutSource).toContain('v-if="showConversations" index="customerservice"')
    expect(adminLayoutSource).toContain('v-if="showAgentControls" index="agent"')
    expect(adminLayoutSource).toContain('v-if="showBilling" index="billing"')
    expect(adminLayoutSource).toContain('v-if="showBillGeneration" index="/admin/billing/generate"')
    for (const guard of [
      "const showAccounts = auth.hasAnyRole(['ROLE-001'])",
      "const showCommunity = auth.hasAnyRole(['ROLE-001', 'ROLE-002'])",
      "const showOwnerContacts = auth.hasAnyRole(['ROLE-001', 'ROLE-002', 'ROLE-003'])",
      "const showOwnerAccounts = auth.hasAnyRole(['ROLE-001', 'ROLE-002'])",
      "const showImports = auth.hasAnyRole(['ROLE-001'])",
      "const showKnowledge = auth.hasAnyRole(['ROLE-001', 'ROLE-002', 'ROLE-003'])",
      "const showConversations = auth.hasAnyRole(['ROLE-001', 'ROLE-002'])",
      "const showAgentControls = auth.hasAnyRole(['ROLE-001', 'ROLE-002', 'ROLE-003'])",
      "const showBilling = auth.hasAnyRole(['ROLE-001', 'ROLE-003'])",
      "const showBillGeneration = auth.hasAnyRole(['ROLE-003'])",
      "const showWorkOrders = auth.hasAnyRole(['ROLE-001', 'ROLE-002'])",
      "const showCollection = auth.hasAnyRole(['ROLE-001', 'ROLE-003'])",
      "const showAuditEvents = auth.hasAnyRole(['ROLE-001', 'ROLE-002', 'ROLE-003', 'ROLE-004'])",
    ]) expect(adminLayoutSource).toContain(guard)
    expect(adminLayoutSource).toContain('await auth.logout()')
    expect(adminLayoutSource).toContain("await router.replace('/login')")
    expect(adminLayoutSource).toContain("ElMessage.error('退出登录失败，请重试')")
  })

  it('moves the sidebar off canvas below the Element Plus sm breakpoint', () => {
    expect(adminLayoutSource).toMatch(/@media\s*\(max-width:\s*767px\)/)
    expect(adminLayoutSource).toMatch(/\.admin-aside\s*\{[^}]*position:\s*fixed[^}]*transform:\s*translateX\(-100%\)/s)
    expect(adminLayoutSource).toMatch(/\.admin-aside\.is-open\s*\{[^}]*transform:\s*translateX\(0\)/s)
  })

  it('uses the trusted operations shell without changing menu expansion behavior', () => {
    expect(adminLayoutSource).toContain('var(--color-nav)')
    expect(adminLayoutSource).toContain('可信智能运营')
    expect(adminLayoutSource).toContain('风险动作需人工确认')
    expect(adminLayoutSource).not.toContain('运营系统在线')
    expect(adminLayoutSource).not.toContain('unique-opened')
    expect(adminLayoutSource).not.toContain('（骨架）')
    expect(adminLayoutSource).toMatch(/\.el-menu-item\.is-active\)::before/)
  })

  it('highlights the parent navigation item on detail routes', () => {
    expect(adminLayoutSource).toContain("route.path.startsWith('/admin/work-orders/')")
    expect(adminLayoutSource).toContain("route.path.startsWith('/admin/conversations/')")
    expect(adminLayoutSource).toContain(':default-active="activeMenu"')
  })

  it('presents internal roles as readable labels', () => {
    expect(adminLayoutSource).toContain("'ROLE-001': '物业经理 / 管理员'")
    expect(adminLayoutSource).toContain("'ROLE-002': '客服人员'")
    expect(adminLayoutSource).toContain("'ROLE-003': '财务 / 收费人员'")
    expect(adminLayoutSource).not.toContain("(auth.user?.roles ?? []).join")
    expect(adminHomeSource).toContain("'ROLE-004': '维修人员'")
    expect(adminHomeSource).not.toContain("(auth.user?.roles ?? []).join")
  })

  it('keeps the full-height reset in the globally loaded theme', () => {
    expect(themeSource).toMatch(/html,\s*body,\s*#app\s*\{[^}]*min-height:\s*100%[^}]*margin:\s*0/s)
    expect(themeSource).toMatch(/body\s*\{[^}]*font-family:\s*var\(--font-family-base\)[^}]*font-size:\s*var\(--font-size-body\)[^}]*line-height:\s*var\(--line-height-body\)/s)
    expect(themeSource).toMatch(/@media\s*\(prefers-reduced-motion:\s*reduce\)/)
    expect(adminLayoutSource).not.toContain(':global(body)')
  })
})

describe('AdminHome trusted operations hierarchy', () => {
  it('separates overview, AI governance and grouped business workspaces', () => {
    expect(adminHomeSource).toContain('运营总览')
    expect(adminHomeSource).toContain('Agent 治理与人工门禁')
    expect(adminHomeSource).toContain('业务工作区')
    expect(adminHomeSource).toContain('L1 自动执行')
    expect(adminHomeSource).toContain('L2 人工审批')
    expect(adminHomeSource).toContain('L3 人工处理')
    for (const label of ['我的待办', '超时工单', '待审批', '服务争议', '暂停 Agent', '欠费账单']) {
      expect(adminHomeSource).toContain(`label: '${label}'`)
    }
  })

  it('keeps role filtering and keyboard-reachable navigation', () => {
    expect(adminHomeSource).toContain('auth.hasAnyRole(entry.roles)')
    expect(adminHomeSource).toContain("auth.hasAnyRole(['ROLE-001', 'ROLE-002', 'ROLE-003'])")
    expect(adminHomeSource).toContain('v-if="canViewAgentControls"')
    expect(adminHomeSource).toMatch(/type="button"[\s\S]*?class="entry-row"/)
    expect(adminHomeSource).not.toContain('@click="router.push(metric.path)"')
  })

  it('provides explicit failure recovery and uses only shared visual tokens', () => {
    expect(adminHomeSource).toContain('运营总览加载失败')
    expect(adminHomeSource).toContain('重新加载')
    expect(adminHomeSource).not.toMatch(/#[0-9a-f]{3,8}/i)
    expect(adminLayoutSource).not.toMatch(/#[0-9a-f]{3,8}/i)
  })

  it('keeps the shared layout contract in the global token source', () => {
    expect(adminLayoutSource).toContain('var(--layout-admin-sidebar)')
    expect(adminLayoutSource).toContain('var(--layout-admin-header)')
    expect(adminLayoutSource).toContain('var(--touch-target-default)')
    const usedTokens = new Set(
      [...adminLayoutSource.matchAll(/var\((--[a-z0-9-]+)/gi), ...adminHomeSource.matchAll(/var\((--[a-z0-9-]+)/gi)]
        .map((match) => match[1]),
    )
    const definedTokens = new Set([...tokenSource.matchAll(/(--[a-z0-9-]+)\s*:/gi)].map((match) => match[1]))
    expect([...usedTokens].filter((token) => !definedTokens.has(token))).toEqual([])
  })

  it('blocks legacy colors, fonts and compatibility tokens from returning', () => {
    const productionSource = [...readProductionSources(sourceRoot), webPackageSource, lockfileSource].join('\n')
    expect(productionSource).not.toMatch(/#ff4f00|#cc3f00|#fffefb|#201515|#36342e|#939084|#c5c0b1|#eceae3|Inter Tight|inter-tight/i)
    expect(`${adminLayoutSource}\n${adminHomeSource}`).not.toMatch(
      /--(?:color-primary(?:-dark)?|color-bg|color-surface-alt|spacing-(?:xs|sm|md|lg|xl|2xl|3xl))\b/i,
    )
  })
})
