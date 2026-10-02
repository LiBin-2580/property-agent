import { describe, expect, it } from 'vitest'
import accountListSource from '@/admin/accounts/AccountList.vue?raw'

describe('P016-B02-C02 管理端按账号查看最近登录', () => {
  it('复用生成 Client 并按账号传 objectType/objectId 与成功登录条件', () => {
    expect(accountListSource).toMatch(/import \{[^}]*listAuditEvents[^}]*\} from '@property-agent\/api-client'/)
    expect(accountListSource).toContain("businessDomain: 'IDENTITY'")
    expect(accountListSource).toContain("objectType: account ? 'internal_account' : undefined")
    expect(accountListSource).toContain('objectId: account?.id')
    expect(accountListSource).toContain("action: 'LOGIN_SUCCEEDED'")
    expect(accountListSource).toContain("result: 'SUCCESS'")
    expect(accountListSource).toContain('limit: 4')
  })

  it('账号行提供只读“操作历史”入口并保留登录记录账号上下文', () => {
    expect(accountListSource).toContain('@click="openLoginHistory(asAccount(row))"')
    expect(accountListSource).toContain('操作历史')
    expect(accountListSource).toContain("loginHistoryAccount ? '账号登录记录' : '近期账号动态'")
    expect(accountListSource).toContain('loginHistoryAccount.displayName')
    expect(accountListSource).toContain('@click="clearLoginHistory"')
  })

  it('区分加载、空态与失败重试，并用请求序号忽略过期响应', () => {
    expect(accountListSource).toContain('正在加载登录记录…')
    expect(accountListSource).toContain('该账号暂无成功登录记录。')
    expect(accountListSource).toContain('@click="retryLoginHistory"')
    expect(accountListSource).toContain('let loginRequestSeq = 0')
    expect(accountListSource).toContain('if (seq !== loginRequestSeq) return')
  })

  it('登录记录为只读查询，不引入写请求', () => {
    expect(accountListSource).not.toContain("method: 'POST'")
    expect(accountListSource).not.toContain("method: 'PUT'")
    expect(accountListSource).not.toContain("method: 'DELETE'")
  })

  it('账号变更历史仅查询六种成功动作并合并为最近四条', () => {
    for (const action of [
      'INTERNAL_ACCOUNT_CREATED',
      'INTERNAL_ACCOUNT_UPDATED',
      'INTERNAL_ACCOUNT_ENABLED',
      'INTERNAL_ACCOUNT_DISABLED',
      'INTERNAL_PASSWORD_RESET',
      'INTERNAL_PASSWORD_CHANGED',
    ]) {
      expect(accountListSource).toContain(action)
    }
    expect(accountListSource).toContain('Promise.all(ACCOUNT_CHANGE_ACTIONS.map')
    expect(accountListSource).toContain("result: 'SUCCESS'")
    expect(accountListSource).toContain("objectType: 'internal_account'")
    expect(accountListSource).toContain('objectId: account.id')
    expect(accountListSource).toContain('.slice(0, 4)')
    expect(accountListSource).toContain('b.id.localeCompare(a.id)')
  })

  it('账号变更查询任一失败时整体报错，并隔离账号切换迟到响应', () => {
    expect(accountListSource).toContain('let accountChangeRequestSeq = 0')
    expect(accountListSource).toContain('if (seq !== accountChangeRequestSeq) return')
    expect(accountListSource).toContain('recentAccountChanges.value = []')
    expect(accountListSource).toContain("accountChangeStatus.value = 'error'")
    expect(accountListSource).toContain('@click="retryAccountChanges"')
  })

  it('变更历史只显示固定动作、操作者 ID 和时间，不渲染审计 context', () => {
    expect(accountListSource).toContain('event.actorId')
    expect(accountListSource).toContain('ACCOUNT_CHANGE_LABEL[event.action')
    expect(accountListSource).toContain(':datetime="event.occurredAt"')
    expect(accountListSource).not.toContain('event.context')
  })
})
