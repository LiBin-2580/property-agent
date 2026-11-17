import { computed, onMounted, onUnmounted, ref, shallowRef, watch } from 'vue'
import { internalMe } from '@property-agent/api-client'
import { problemStatus, requireApiData } from '@/shared/api/errors'
import { staffSessionScope } from '@/shared/api/sessionScope'
import { useAuthStore } from '@/stores/auth'

const REFRESH_INTERVAL_MS = 30_000
const QUERY_TIMEOUT_MS = 15_000

async function readWithTimeout<T>(refresh: AbortController, read: (signal: AbortSignal) => Promise<T>) {
  const request = new window.AbortController()
  const abort = () => request.abort()
  refresh.signal.addEventListener('abort', abort, { once: true })
  const timeout = window.setTimeout(abort, QUERY_TIMEOUT_MS)
  try {
    return await read(request.signal)
  } finally {
    window.clearTimeout(timeout)
    refresh.signal.removeEventListener('abort', abort)
  }
}

export function useScopedOverview<T>(readOverview: (signal: AbortSignal, expectedScope: string) => Promise<T | null>) {
  const auth = useAuthStore()
  const scope = computed(() => auth.user ? staffSessionScope(auth.user) : null)
  const lastSample = shallowRef<T | null>(null)
  const confirmed = ref(false)
  const loading = ref(false)
  const failed = ref(false)
  const sessionChanged = ref(false)
  const overview = computed<T | null>(() => confirmed.value ? lastSample.value : null)
  let pending: AbortController | undefined
  let pollTimer: number | undefined

  function cancel() {
    pending?.abort()
    pending = undefined
    loading.value = false
    confirmed.value = false
  }

  async function confirmScope(expected: string, request: AbortController) {
    const user = await readWithTimeout(request, async (signal) =>
      requireApiData(await internalMe({ signal, cache: 'no-store', throwOnError: false }), '账号校验响应为空'))
    if (pending !== request) return false
    if (staffSessionScope(user) === expected) return true
    sessionChanged.value = true
    lastSample.value = null
    confirmed.value = false
    failed.value = true
    return false
  }

  async function refresh() {
    const expected = scope.value
    if (!expected || pending) return
    const request = new window.AbortController()
    pending = request
    loading.value = true
    sessionChanged.value = false
    try {
      if (!await confirmScope(expected, request)) return
      let sample: T | null = null
      try {
        sample = await readWithTimeout(request, (signal) => readOverview(signal, expected))
      } catch (error) {
        const status = problemStatus(error)
        if (status !== undefined && status !== 408 && status !== 429 && status < 500) throw error
      }
      if (pending !== request) return
      if ((sample !== null || lastSample.value !== null) && !await confirmScope(expected, request)) return
      if (pending !== request) return
      if (sample !== null) lastSample.value = sample
      confirmed.value = true
      failed.value = sample === null
    } catch {
      if (pending !== request) return
      lastSample.value = null
      confirmed.value = false
      failed.value = true
    } finally {
      if (pending === request) {
        pending = undefined
        loading.value = false
      }
    }
  }

  function refreshWhenVisible() {
    if (document.visibilityState === 'visible') void refresh()
  }

  function onVisibilityChange() {
    if (document.visibilityState === 'hidden') cancel()
    else refreshWhenVisible()
  }

  watch(scope, () => {
    cancel()
    lastSample.value = null
    failed.value = false
    sessionChanged.value = false
    refreshWhenVisible()
  }, { flush: 'sync' })

  onMounted(() => {
    refreshWhenVisible()
    pollTimer = window.setInterval(refreshWhenVisible, REFRESH_INTERVAL_MS)
    document.addEventListener('visibilitychange', onVisibilityChange)
  })

  onUnmounted(() => {
    window.clearInterval(pollTimer)
    document.removeEventListener('visibilitychange', onVisibilityChange)
    cancel()
  })

  return { overview, loading, failed, sessionChanged, refresh }
}
