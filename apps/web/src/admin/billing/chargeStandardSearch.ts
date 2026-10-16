export type ChargeStandardSearchFilters = {
  keyword: string
  feeType: string
  status: string
}

export type ChargeStandardSearchPage<T> = {
  items: T[]
  total: number
}

export type ChargeStandardSearchState<T> = {
  draft: ChargeStandardSearchFilters
  applied: ChargeStandardSearchFilters
  page: number
  limit: number
  items: T[]
  total: number
  loading: boolean
  error: boolean
}

export function createChargeStandardSearchState<T>(): ChargeStandardSearchState<T> {
  return {
    draft: { keyword: '', feeType: '', status: '' },
    applied: { keyword: '', feeType: '', status: '' },
    page: 1,
    limit: 20,
    items: [],
    total: 0,
    loading: false,
    error: false,
  }
}

export function createChargeStandardSearch<T>(
  fetchPage: (filters: ChargeStandardSearchFilters, offset: number, limit: number) => Promise<ChargeStandardSearchPage<T>>,
  state: ChargeStandardSearchState<T> = createChargeStandardSearchState<T>(),
) {
  const emptyFilters = (): ChargeStandardSearchFilters => ({ keyword: '', feeType: '', status: '' })
  let sequence = 0
  let disposed = false
  let failedRequest: { filters: ChargeStandardSearchFilters; page: number } | null = null

  async function load(filters = state.applied, page = state.page) {
    const requestSequence = ++sequence
    const requestFilters = { ...filters }
    state.page = page
    state.items = []
    state.total = 0
    state.error = false
    state.loading = true
    try {
      const result = await fetchPage(requestFilters, (page - 1) * state.limit, state.limit)
      if (disposed || requestSequence !== sequence) return
      state.items = result.items
      state.total = result.total
      failedRequest = null
    } catch {
      if (disposed || requestSequence !== sequence) return
      failedRequest = { filters: requestFilters, page }
      state.error = true
    } finally {
      if (!disposed && requestSequence === sequence) state.loading = false
    }
  }

  function submit() {
    state.applied = { ...state.draft, keyword: state.draft.keyword.trim() }
    return load(state.applied, 1)
  }

  return {
    state,
    submit,
    reset() {
      state.draft = emptyFilters()
      state.applied = emptyFilters()
      return load(state.applied, 1)
    },
    clearKeyword() {
      state.draft.keyword = ''
      return submit()
    },
    changePage(page: number) {
      return load(state.applied, page)
    },
    retry() {
      return failedRequest ? load(failedRequest.filters, failedRequest.page) : Promise.resolve()
    },
    dispose() {
      disposed = true
      sequence++
    },
  }
}
