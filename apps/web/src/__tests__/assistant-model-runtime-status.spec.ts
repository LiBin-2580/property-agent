import { describe, expect, it } from 'vitest'
import pageSource from '@/admin/agent/AssistantModelSettingsPage.vue?raw'
import generatedTypesSource from '../../../../packages/api-client/src/generated/types.gen.ts?raw'

describe('assistant runtime model status card', () => {
  it('reads the read-only endpoint and renders the local readiness snapshot', () => {
    expect(pageSource).toContain('getAssistantModelRuntimeStatus')
    expect(pageSource).toContain('运行时模型配置')
    expect(pageSource).toContain('runtimeStatus.model.gatewayHost')
    expect(pageSource).toContain('runtimeStatus.model.catalogMatch')
    expect(pageSource).toContain('runtimeStatus.model.deploymentFingerprint')
    expect(pageSource).toContain('runtimeStatus.model.keyConfigured')
    expect(pageSource).toContain('runtimeStatus.model.gatewayEnabled')
    expect(pageSource).toContain('runtimeStatus.model.failureCode')
    expect(pageSource).toContain('runtimeFailureHints')
  })

  it('never embeds a model key value or the full gateway URL', () => {
    expect(pageSource).not.toContain('DEEPSEEK_API_KEY')
    expect(pageSource).not.toContain('MODEL_GATEWAY_API_KEY')
    expect(pageSource).not.toMatch(/sk-[A-Za-z0-9]{8,}/)
    expect(pageSource).toContain('不发包、不消耗 token')
  })

  it('keeps the generated contract additive and typed', () => {
    expect(generatedTypesSource).toContain('AssistantModelRuntimeStatus')
    expect(generatedTypesSource).toContain('AssistantModelRuntimeModel')
    expect(generatedTypesSource).toContain('gatewayEnabled: boolean')
    expect(generatedTypesSource).toContain('failureCode: string | null')
    expect(generatedTypesSource).toContain('deploymentFingerprint: string | null')
  })
})
