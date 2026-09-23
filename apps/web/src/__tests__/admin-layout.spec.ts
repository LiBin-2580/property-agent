import { describe, expect, it } from 'vitest'
import adminLayoutSource from '@/layouts/AdminLayout.vue?raw'

describe('AdminLayout mobile navigation', () => {
  it('provides explicit mobile open and close controls', () => {
    expect(adminLayoutSource).toContain('aria-label="打开管理端导航"')
    expect(adminLayoutSource).toContain('aria-label="关闭管理端导航"')
  })

  it('moves the sidebar off canvas below the Element Plus sm breakpoint', () => {
    expect(adminLayoutSource).toMatch(/@media\s*\(max-width:\s*767px\)/)
    expect(adminLayoutSource).toMatch(/\.admin-aside\s*\{[^}]*position:\s*fixed[^}]*transform:\s*translateX\(-100%\)/s)
    expect(adminLayoutSource).toMatch(/\.admin-aside\.is-open\s*\{[^}]*transform:\s*translateX\(0\)/s)
  })

  it('keeps the management navigation, logout and trusted workspace hierarchy', () => {
    expect(adminLayoutSource).toContain('router :default-active="route.path"')
    expect(adminLayoutSource).toContain('@select="closeMobileMenu"')
    expect(adminLayoutSource).toContain('class="admin-logout"')
    expect(adminLayoutSource).toContain('await auth.logout()')
    expect(adminLayoutSource).toContain('var(--color-nav)')
    expect(adminLayoutSource).toContain('var(--color-page)')
    expect(adminLayoutSource).toContain('var(--shadow-focus)')
  })

  it('keeps navigation and workspace content in independent scroll containers', () => {
    expect(adminLayoutSource).toMatch(/\.admin-layout\s*\{[^}]*height:\s*100vh[^}]*overflow:\s*hidden/s)
    expect(adminLayoutSource).toMatch(/\.admin-aside\s*\{[^}]*height:\s*100vh[^}]*overflow-x:\s*hidden[^}]*overflow-y:\s*auto/s)
    expect(adminLayoutSource).toMatch(/\.admin-content\s*\{[^}]*height:\s*100vh[^}]*min-height:\s*0[^}]*overflow:\s*hidden/s)
    expect(adminLayoutSource).toMatch(/\.admin-main\s*\{[^}]*flex:\s*1[^}]*min-height:\s*0[^}]*overflow-x:\s*hidden[^}]*overflow-y:\s*auto/s)
  })
})
