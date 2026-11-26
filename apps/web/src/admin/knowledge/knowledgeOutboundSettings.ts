import { computed, ref } from 'vue'
import {
  getKnowledgeOutboundSettings,
  updateKnowledgeOutboundSettings,
  type KnowledgeOutboundSettingsResponse,
} from '@property-agent/api-client'
import { hasProblemCode, problemStatus, requireApiData } from '@/shared/api/errors'

/**
 * 小区级知识外发安全开关（P018 §4.1/§7，PAGE-KB-001 Phase 1）。
 *
 * 仅 ROLE-001 可见可改。默认双关闭；保存必须带乐观锁 `version`，
 * 服务端 409 时重新加载最新版本并由页面提示“已刷新、请重新确认后保存”。
 * 请求序号保护迟到响应：切换页面/卸载后旧响应不得回填。
 */

const VERSION_CONFLICT_CODES = ['VERSION_CONFLICT', 'STATE_CONFLICT'] as const

export interface KnowledgeOutboundSettingsApi {
  getKnowledgeOutboundSettings: typeof getKnowledgeOutboundSettings
  updateKnowledgeOutboundSettings: typeof updateKnowledgeOutboundSettings
}

const defaultApi: KnowledgeOutboundSettingsApi = {
  getKnowledgeOutboundSettings,
  updateKnowledgeOutboundSettings,
}

export interface OutboundSettingsForm {
  curationOutboundEnabled: boolean
  internalWikiOutboundEnabled: boolean
}

export function isOutboundVersionConflict(error: unknown): boolean {
  return hasProblemCode(error, VERSION_CONFLICT_CODES) || problemStatus(error) === 409
}

export function useKnowledgeOutboundSettings(api: KnowledgeOutboundSettingsApi = defaultApi) {
  const loading = ref(false)
  const saving = ref(false)
  const error = ref(false)
  const conflict = ref(false)
  const settings = ref<KnowledgeOutboundSettingsResponse | null>(null)

  /** 请求序号：一次性页面切换/卸载后丢弃迟到响应。 */
  let requestSeq = 0

  const loaded = computed(() => settings.value !== null)
  const state = computed<'idle' | 'loading' | 'error' | 'ready'>(() => {
    if (loading.value) return 'loading'
    if (error.value) return 'error'
    return settings.value ? 'ready' : 'idle'
  })
  const curationEnabled = computed(() => settings.value?.curationOutboundEnabled ?? false)
  const internalWikiEnabled = computed(() => settings.value?.internalWikiOutboundEnabled ?? false)

  async function load(): Promise<KnowledgeOutboundSettingsResponse | null> {
    const seq = ++requestSeq
    loading.value = true
    error.value = false
    conflict.value = false
    try {
      const data = requireApiData(await api.getKnowledgeOutboundSettings({ throwOnError: false }), '外发设置响应为空')
      if (seq !== requestSeq) return null
      settings.value = data
      return data
    } catch {
      if (seq !== requestSeq) return null
      error.value = true
      settings.value = null
      return null
    } finally {
      if (seq === requestSeq) loading.value = false
    }
  }

  /**
   * 保存开关：成功返回 saved 并落地新版本；409 冲突返回 conflict 并刷新最新版本；
   * 其他失败返回 failed，保留当前设置与用户草稿。
   */
  async function save(form: OutboundSettingsForm): Promise<'saved' | 'conflict' | 'failed'> {
    const current = settings.value
    if (!current || saving.value) return 'failed'
    saving.value = true
    error.value = false
    conflict.value = false
    try {
      const data = requireApiData(await api.updateKnowledgeOutboundSettings({
        body: {
          curationOutboundEnabled: form.curationOutboundEnabled,
          internalWikiOutboundEnabled: form.internalWikiOutboundEnabled,
          version: current.version,
        },
        throwOnError: false,
      }), '外发设置响应为空')
      settings.value = data
      return 'saved'
    } catch (err) {
      if (isOutboundVersionConflict(err)) {
        // load() 会重置 conflict，刷新完成后再置位，保证页面能提示“已刷新，请重试”
        await load()
        conflict.value = true
        return 'conflict'
      }
      // 保存失败不代表读取失败：保留已加载设置，避免页面误显示“设置加载失败”
      return 'failed'
    } finally {
      saving.value = false
    }
  }

  /** 切换页面/卸载：丢弃所有在途响应并释放加载态。 */
  function dispose(): void {
    requestSeq += 1
    loading.value = false
    saving.value = false
  }

  return {
    loading,
    saving,
    error,
    conflict,
    settings,
    loaded,
    state,
    curationEnabled,
    internalWikiEnabled,
    load,
    save,
    dispose,
  }
}
