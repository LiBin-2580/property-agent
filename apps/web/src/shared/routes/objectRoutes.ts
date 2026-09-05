/**
 * 审计事件对象类型 → 前端路由映射。
 */
export interface ObjectRoute {
  name: string
  paramKey?: string
}

export const OBJECT_ROUTE_MAP: Record<string, ObjectRoute> = {
  conversation: { name: 'admin-conversation-detail', paramKey: 'id' },
  work_order: { name: 'admin-workorder-detail', paramKey: 'workOrderId' },
  agent_control: { name: 'admin-agent-controls' },
  failed_task: { name: 'admin-agent-controls' },
  work_item: { name: 'admin-agent-controls' },
}

export function buildObjectRoute(objectType: string, objectId: string): { name: string; params?: Record<string, string> } | null {
  const route = OBJECT_ROUTE_MAP[objectType]
  if (!route) return null
  const params = route.paramKey ? { [route.paramKey]: objectId } : undefined
  return { name: route.name, params }
}
