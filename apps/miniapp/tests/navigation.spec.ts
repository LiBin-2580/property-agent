import { describe, expect, it } from 'vitest'

import {
  getHomeRoute,
  getNavigationItems,
  isRepairRole,
} from '@/shared/navigation'

describe('miniapp identity navigation', () => {
  it('provides four owner navigation destinations', () => {
    expect(getNavigationItems('owner')).toEqual([
      expect.objectContaining({ key: 'home', path: '/pages-owner/home/index' }),
      expect.objectContaining({ key: 'work-orders', path: '/pages-owner/work-orders/index' }),
      expect.objectContaining({ key: 'bills', path: '/pages-owner/bills/index' }),
      expect.objectContaining({ key: 'conversations', path: '/pages-owner/conversations/index' }),
    ])
  })

  it('keeps repair navigation separate from owner pages', () => {
    const items = getNavigationItems('repair')
    expect(items.map((item) => item.path)).toEqual([
      '/pages-repair/home/index',
      '/pages-repair/work-orders/index',
      '/pages-repair/profile/index',
    ])
    expect(items.some((item) => item.path.includes('pages-owner'))).toBe(false)
  })

  it('selects a role-specific home route', () => {
    expect(getHomeRoute('owner')).toBe('/pages-owner/home/index')
    expect(getHomeRoute('repair')).toBe('/pages-repair/home/index')
  })

  it('accepts only ROLE-004 as a repair identity', () => {
    expect(isRepairRole(['ROLE-004'])).toBe(true)
    expect(isRepairRole(['ROLE-001', 'ROLE-003'])).toBe(false)
  })
})
