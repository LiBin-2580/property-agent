export type MiniappIdentity = 'owner' | 'repair'

export interface NavigationItem {
  key: string
  label: string
  icon: string
  iconPath: string
  path: string
}

const OWNER_ITEMS: NavigationItem[] = [
  { key: 'home', label: '首页', icon: '⌂', iconPath: '/static/icons/home.svg', path: '/pages-owner/home/index' },
  { key: 'work-orders', label: '报修', icon: '⌕', iconPath: '/static/icons/wrench.svg', path: '/pages-owner/work-orders/index' },
  { key: 'bills', label: '账单', icon: '¥', iconPath: '/static/icons/bill.svg', path: '/pages-owner/bills/index' },
  { key: 'conversations', label: '物业服务', icon: '◌', iconPath: '/static/icons/chat.svg', path: '/pages-owner/conversations/index' },
]

const REPAIR_ITEMS: NavigationItem[] = [
  { key: 'home', label: '工作台', icon: '⌂', iconPath: '/static/icons/home.svg', path: '/pages-repair/home/index' },
  { key: 'work-orders', label: '工单', icon: '⌕', iconPath: '/static/icons/wrench.svg', path: '/pages-repair/work-orders/index' },
  { key: 'profile', label: '我的', icon: '○', iconPath: '/static/icons/user.svg', path: '/pages-repair/profile/index' },
]

export function getNavigationItems(identity: MiniappIdentity): NavigationItem[] {
  return identity === 'owner' ? OWNER_ITEMS : REPAIR_ITEMS
}

export function getHomeRoute(identity: MiniappIdentity): string {
  return getNavigationItems(identity)[0].path
}

export function isRepairRole(roles: readonly string[]): boolean {
  return roles.includes('ROLE-004')
}
