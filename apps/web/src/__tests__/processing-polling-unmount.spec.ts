import { createRenderer } from 'vue'
import { expect, it, vi } from 'vitest'
import { useProcessingPolling } from '@/shared/composables/useProcessingPolling'

it('does not restart polling or fetch again when a refresh completes after unmount', async () => {
  vi.useFakeTimers()
  vi.stubGlobal('document', { addEventListener: vi.fn(), removeEventListener: vi.fn() })
  try {
    const renderer = createRenderer({
      createComment: () => ({}),
      createElement: () => ({}),
      createText: () => ({}),
      insert: () => {},
      nextSibling: () => null,
      parentNode: () => null,
      patchProp: () => {},
      remove: () => {},
      setElementText: () => {},
      setText: () => {},
    })
    let completeLoad!: () => void
    const pending = new Promise<void>((resolve) => { completeLoad = resolve })
    let state: 'PROCESSING' | undefined
    const load = vi.fn(async () => {
      await pending
      state = 'PROCESSING'
    })
    let poller!: ReturnType<typeof useProcessingPolling>
    const app = renderer.createApp({
      setup() {
        poller = useProcessingPolling(load, () => state)
        return () => null
      },
    })
    app.mount({})

    const refresh = poller.loadAndEvaluate()
    expect(load).toHaveBeenCalledTimes(1)
    app.unmount()
    completeLoad()
    await refresh

    expect(poller.polling.value).toBe(false)
    await vi.advanceTimersByTimeAsync(4000)
    await poller.startPollingAfterSend()
    expect(load).toHaveBeenCalledTimes(1)
  } finally {
    vi.clearAllTimers()
    vi.useRealTimers()
    vi.unstubAllGlobals()
  }
})
