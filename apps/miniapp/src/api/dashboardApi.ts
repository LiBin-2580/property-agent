import type {
  OwnerDashboardSummary,
  RepairWorkOrderPage,
} from '@property-agent/api-client'

import { httpClient } from './authApi'

export function getOwnerDashboard(): Promise<OwnerDashboardSummary> {
  return httpClient.request('/owner/dashboard-summary')
}

export function getRepairWorkOrdersOverview(): Promise<RepairWorkOrderPage> {
  return httpClient.request('/repair/work-orders?offset=0&limit=100')
}
