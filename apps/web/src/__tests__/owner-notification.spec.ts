import { describe, expect, it } from 'vitest'
import adminNotificationSource from '@/admin/owner/OwnerNotificationBatchesPage.vue?raw'
import ownerMessagesSource from '@/owner/conversations/OwnerConversationsPage.vue?raw'

describe('业主站内公告管理页', () => {
  it('先预览，再用生成 Client 确认，并按批次状态轮询', () => {
    expect(adminNotificationSource).toContain('previewOwnerNotificationBatch')
    expect(adminNotificationSource).toContain('createOwnerNotificationBatch')
    expect(adminNotificationSource).toContain('previewFingerprint: preview.value.previewFingerprint')
    expect(adminNotificationSource).toContain("if (data.status === 'RUNNING')")
    expect(adminNotificationSource).toContain('INTERRUPTED')
  })

  it('指定账号搜索不把完整手机号显示在选项中', () => {
    expect(adminNotificationSource).toContain("`${account.contactName || '业主'} · ${account.id.slice(0, 8)}`")
    expect(adminNotificationSource).not.toContain('account.phone')
  })

  it('说明 202 代表受理，且请求失败后保留可见错误反馈', () => {
    expect(adminNotificationSource).toContain('不发送短信、微信或邮件')
    expect(adminNotificationSource).toContain('受理失败。若提示预览过期，请重新预览后确认')
    expect(adminNotificationSource).toContain('每批最多 1000 个有效账号')
  })
})

describe('业主消息页公告分区', () => {
  it('仅使用本人公告 Client，呈现 loading、empty、error 与正文', () => {
    expect(ownerMessagesSource).toContain('listOwnerNotices')
    expect(ownerMessagesSource).toContain('v-loading="noticesLoading"')
    expect(ownerMessagesSource).toContain('暂无物业公告')
    expect(ownerMessagesSource).toContain('noticesError')
    expect(ownerMessagesSource).toContain('{{ notice.content }}')
    expect(ownerMessagesSource).not.toContain('ownerAccountId:')
  })
})
