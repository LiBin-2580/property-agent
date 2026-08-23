/**
 * processingState 轮询 composable（M4-5）。
 *
 * Spec §5.3 轮询契约：
 * - 进入页面立即查询一次
 * - processingState === 'PROCESSING' 时每 2 秒轮询一次
 * - 非 PROCESSING 停止轮询
 * - 页面重新激活（visibilitychange → visible）时重新查询一次并重新评估
 * - 并发防护：上一次请求未返回不发下一次
 * - 组件卸载清理定时器
 */

import { onBeforeUnmount, onMounted, ref } from 'vue'

const POLL_INTERVAL_MS = 2000

type ProcessingState = 'PROCESSING' | 'RESULT' | 'WAITING_HUMAN' | 'DEGRADED' | 'FAILED' | undefined

/**
 * @param loadFn 加载数据的异步函数（如 getConversation / getOwnerConversation）
 * @param getState 从最新数据中提取 processingState 的函数
 */
export function useProcessingPolling(
  loadFn: () => Promise<void>,
  getState: () => ProcessingState,
) {
  const polling = ref(false)
  let timer: ReturnType<typeof setInterval> | null = null
  let fetching = false

  async function doLoad() {
    if (fetching) return
    fetching = true
    try {
      await loadFn()
    } finally {
      fetching = false
    }
  }

  function startPolling() {
    stopPolling()
    polling.value = true
    timer = setInterval(async () => {
      if (getState() !== 'PROCESSING') {
        stopPolling()
        return
      }
      await doLoad()
    }, POLL_INTERVAL_MS)
  }

  function stopPolling() {
    if (timer !== null) {
      clearInterval(timer)
      timer = null
    }
    polling.value = false
  }

  function evaluateAndPoll() {
    if (getState() === 'PROCESSING') {
      startPolling()
    } else {
      stopPolling()
    }
  }

  async function refreshAndEvaluate() {
    await doLoad()
    evaluateAndPoll()
  }

  // visibilitychange：页面重新可见时重新查询
  function onVisibilityChange() {
    if (document.visibilityState === 'visible') {
      refreshAndEvaluate()
    }
  }

  onMounted(() => {
    document.addEventListener('visibilitychange', onVisibilityChange)
  })

  onBeforeUnmount(() => {
    stopPolling()
    document.removeEventListener('visibilitychange', onVisibilityChange)
  })

  return {
    polling,
    /** 首次加载并启动轮询评估 */
    loadAndEvaluate: refreshAndEvaluate,
    /** 手动停止轮询 */
    stopPolling,
    /** 发送消息后启动轮询（预期 processingState 变为 PROCESSING） */
    startPollingAfterSend: async () => {
      await doLoad()
      evaluateAndPoll()
    },
  }
}
