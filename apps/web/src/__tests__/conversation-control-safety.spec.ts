import { describe, expect, it } from 'vitest'
import conversationDetailSource from '@/admin/customerservice/ConversationDetailPage.vue?raw'

describe('conversation takeover and release safety', () => {
  it('serializes takeover and release actions', () => {
    expect(conversationDetailSource).toContain("controlPending = ref<'takeover' | 'release' | null>(null)")
    expect(conversationDetailSource).toMatch(/submitTakeover\(\)[\s\S]*if \(controlPending\.value\) return/)
    expect(conversationDetailSource).toMatch(/submitRelease\(\)[\s\S]*if \(controlPending\.value\) return/)
  })

  it('shows action-specific loading and disables competing controls', () => {
    expect(conversationDetailSource).toContain(':loading="controlPending === \'takeover\'"')
    expect(conversationDetailSource).toContain(':loading="controlPending === \'release\'"')
    expect(conversationDetailSource).toContain(':disabled="controlPending !== null"')
  })

  it('refreshes the detail after state or version conflicts', () => {
    expect(conversationDetailSource).toContain('isStateOrVersionConflict(err)')
    expect(conversationDetailSource).toMatch(/isStateOrVersionConflict\(err\)[\s\S]*await load\(\)/)
  })

  it('handles confirmation cancellation without an error toast', () => {
    expect(conversationDetailSource).toContain('isUserCancellation(err)')
  })
})
