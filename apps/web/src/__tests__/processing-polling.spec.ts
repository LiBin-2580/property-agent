import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

vi.mock('vue', async (importOriginal) => {
  const actual = await importOriginal<typeof import('vue')>()
  return { ...actual, onMounted: vi.fn(), onBeforeUnmount: vi.fn() }
})

import { useProcessingPolling } from '@/shared/composables/useProcessingPolling'

describe('processing state polling', () => {
  beforeEach(() => vi.useFakeTimers())
  afterEach(() => {
    vi.clearAllTimers()
    vi.useRealTimers()
  })

  it('performs one final load before stopping when state becomes terminal between ticks', async () => {
    let state: 'PROCESSING' | 'RESULT' = 'PROCESSING'
    const load = vi.fn(async () => undefined)
    const poller = useProcessingPolling(load, () => state)

    await poller.startPollingAfterSend()
    expect(load).toHaveBeenCalledTimes(1)
    expect(poller.polling.value).toBe(true)

    state = 'RESULT'
    await vi.advanceTimersByTimeAsync(2000)

    expect(load).toHaveBeenCalledTimes(2)
    expect(poller.polling.value).toBe(false)
    await vi.advanceTimersByTimeAsync(4000)
    expect(load).toHaveBeenCalledTimes(2)
  })

  it('stops after the load that observes the terminal state', async () => {
    let state: 'PROCESSING' | 'RESULT' = 'PROCESSING'
    const load = vi.fn(async () => {
      if (load.mock.calls.length === 2) state = 'RESULT'
    })
    const poller = useProcessingPolling(load, () => state)

    await poller.startPollingAfterSend()
    await vi.advanceTimersByTimeAsync(2000)

    expect(load).toHaveBeenCalledTimes(2)
    expect(poller.polling.value).toBe(false)
  })

  it('keeps polling when the final refresh reports failure', async () => {
    let state: 'PROCESSING' | 'RESULT' = 'PROCESSING'
    const load = vi.fn(async () => load.mock.calls.length !== 2)
    const poller = useProcessingPolling(load, () => state)

    await poller.startPollingAfterSend()
    state = 'RESULT'
    await vi.advanceTimersByTimeAsync(2000)

    expect(load).toHaveBeenCalledTimes(2)
    expect(poller.polling.value).toBe(true)

    await vi.advanceTimersByTimeAsync(2000)
    expect(load).toHaveBeenCalledTimes(3)
    expect(poller.polling.value).toBe(false)
  })

  it('retries after a thrown polling request instead of stopping or leaking rejection', async () => {
    let state: 'PROCESSING' | 'RESULT' = 'PROCESSING'
    const load = vi.fn(async () => {
      if (load.mock.calls.length === 2) throw new Error('temporary network error')
    })
    const poller = useProcessingPolling(load, () => state)

    await poller.startPollingAfterSend()
    state = 'RESULT'
    await vi.advanceTimersByTimeAsync(2000)
    expect(poller.polling.value).toBe(true)

    await vi.advanceTimersByTimeAsync(2000)
    expect(load).toHaveBeenCalledTimes(3)
    expect(poller.polling.value).toBe(false)
  })
})
