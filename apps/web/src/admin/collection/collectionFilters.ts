import type {
  CollectionTaskStatus,
  ListArrearsData,
  ListCollectionTasksData,
} from '@property-agent/api-client'

export interface TaskFilters {
  status: CollectionTaskStatus | ''
  unitId: string
  createdFrom: string
  createdTo: string
  keyword: string
  limit: number
}

export interface ArrearsFilters {
  feeType: '' | 'PROPERTY_FEE' | 'PARKING_FEE'
  arrearsUnitId: string
  ownerAccountId: string
  periodStart: string
  periodEnd: string
  arrearsDaysMin: number | undefined
  arrearsDaysMax: number | undefined
  limit: number
}

export function validTaskDateRange(filters: TaskFilters): boolean {
  return !filters.createdFrom || !filters.createdTo || filters.createdFrom <= filters.createdTo
}

export function validArrearsRange(filters: ArrearsFilters): boolean {
  return (!filters.periodStart || !filters.periodEnd || filters.periodStart <= filters.periodEnd)
    && (filters.arrearsDaysMin === undefined || filters.arrearsDaysMax === undefined
      || filters.arrearsDaysMin <= filters.arrearsDaysMax)
}

export function buildTaskQuery(filters: TaskFilters, page: number): NonNullable<ListCollectionTasksData['query']> {
  const query: NonNullable<ListCollectionTasksData['query']> = {
    offset: (page - 1) * filters.limit,
    limit: filters.limit,
  }
  if (filters.status) query.status = filters.status
  if (filters.unitId) query.unitId = filters.unitId
  if (filters.createdFrom) query.createdFrom = filters.createdFrom
  if (filters.createdTo) query.createdTo = filters.createdTo
  const keyword = filters.keyword.trim()
  if (keyword) query.keyword = keyword
  return query
}

export function buildArrearsQuery(filters: ArrearsFilters, page: number): NonNullable<ListArrearsData['query']> {
  const query: NonNullable<ListArrearsData['query']> = {
    offset: (page - 1) * filters.limit,
    limit: filters.limit,
  }
  if (filters.feeType) query.feeType = filters.feeType
  if (filters.arrearsUnitId) query.unitId = filters.arrearsUnitId
  if (filters.ownerAccountId) query.ownerAccountId = filters.ownerAccountId
  if (filters.periodStart) query.periodStart = filters.periodStart
  if (filters.periodEnd) query.periodEnd = filters.periodEnd
  if (filters.arrearsDaysMin !== undefined) query.minArrearsDays = filters.arrearsDaysMin
  if (filters.arrearsDaysMax !== undefined) query.maxArrearsDays = filters.arrearsDaysMax
  return query
}
