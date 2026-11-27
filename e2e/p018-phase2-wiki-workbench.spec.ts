import { expect, test } from '@playwright/test'

const ART_NEW = '00000000-0000-4000-8000-000000000101'
const ART_OLD = '00000000-0000-4000-8000-000000000102'
const REV_1 = '00000000-0000-4000-8000-000000000201'
const REV_2 = '00000000-0000-4000-8000-000000000202'
const GAP_1 = '00000000-0000-4000-8000-000000000301'

function makeFixtureRoutes(role: 'ROLE-001' | 'ROLE-002') {
  const me = {
    accountId: role === 'ROLE-001' ? 'mgr-1' : 'cs-1',
    tenantId: '11111111-1111-1111-1111-111111111111',
    communityId: '22222222-2222-2222-2222-222222222222',
    roles: [role],
    username: role === 'ROLE-001' ? 'admin' : 'cs',
    displayName: role === 'ROLE-001' ? '物业经理' : '客服专员',
  }

  let currentContent = '## 收费标准\n\n地下车位每月 300 元。\n\n## 缴费渠道\n\n业主端在线缴纳。'
  let rollbackCalled = false
  let sandboxCalled = false
  let linkCreated = false

  const treeNodes = [
    {
      id: ART_NEW,
      slug: 'parking-fee-2026',
      title: '2026 停车收费说明',
      category: '停车管理',
      pageType: 'FAQ',
      status: 'PUBLISHED',
      workingVersionStatus: role === 'ROLE-001' ? 'DRAFT' : null,
      audiences: [{ audience: 'OWNER', allowedRoles: null }],
      reviewDueAt: null,
      updatedAt: '2026-11-27T00:00:00Z',
    },
    {
      id: ART_OLD,
      slug: 'parking-fee-2024',
      title: '2024 旧停车制度',
      category: '停车管理',
      pageType: 'POLICY',
      status: 'PUBLISHED',
      workingVersionStatus: null,
      audiences: [{ audience: 'OWNER', allowedRoles: null }],
      reviewDueAt: null,
      updatedAt: '2026-10-01T00:00:00Z',
    },
  ]

  const articleDetail = (id: string) => ({
    id,
    slug: id === ART_NEW ? 'parking-fee-2026' : 'parking-fee-2024',
    pageType: id === ART_NEW ? 'FAQ' : 'POLICY',
    title: id === ART_NEW ? '2026 停车收费说明' : '2024 旧停车制度',
    summary: '地下车位收费标准说明',
    aliases: ['车位费'],
    content: id === ART_NEW ? currentContent : '## 旧标准\n\n地下车位每月 260 元。',
    category: '停车管理',
    status: 'PUBLISHED',
    version: rollbackCalled ? '3' : '2',
    publishedVersionId: REV_2,
    workingVersionId: null,
    workingVersionStatus: null,
    audiences: [{ audience: 'OWNER', allowedRoles: null }],
    publishedAt: '2026-11-27T00:00:00Z',
    publishedBy: 'mgr-1',
    createdAt: '2026-11-01T00:00:00Z',
  })

  return {
    state: () => ({ rollbackCalled, sandboxCalled, linkCreated }),
    handler: async (route: Parameters<Parameters<typeof test>[1]['page']['route']>[1] extends (r: infer R) => unknown ? R : never) => {
      const req = route.request()
      const url = new URL(req.url())
      const method = req.method()
      const path = url.pathname

      if (path.endsWith('/auth/internal/me')) return route.fulfill({ json: me })
      if (path.endsWith('/knowledge/outbound-settings')) {
        return route.fulfill({
          json: { curationOutboundEnabled: true, internalWikiOutboundEnabled: false, version: 1, updatedAt: '2026-11-27T00:00:00Z' },
        })
      }
      if (path.endsWith('/knowledge/tree')) {
        return route.fulfill({ json: { total: treeNodes.length, truncated: false, items: treeNodes } })
      }
      if (path.endsWith('/knowledge/articles') && method === 'GET') {
        return route.fulfill({ json: { offset: 0, limit: 20, total: 2, items: [articleDetail(ART_NEW), articleDetail(ART_OLD)] } })
      }
      if (path.endsWith(`/knowledge/articles/${ART_NEW}`) && method === 'GET') {
        return route.fulfill({ json: articleDetail(ART_NEW) })
      }
      if (path.endsWith(`/knowledge/articles/${ART_OLD}`) && method === 'GET') {
        return route.fulfill({ json: articleDetail(ART_OLD) })
      }
      if (path.endsWith(`/knowledge/articles/${ART_NEW}/links`) && method === 'GET') {
        return route.fulfill({
          json: {
            outgoing: [
              {
                id: 'lnk-1',
                relation: 'SUPERSEDES',
                status: 'ACTIVE',
                label: '新标准替代旧标准',
                curationJobId: null,
                createdAt: '2026-11-27T00:00:00Z',
                peer: { id: ART_OLD, slug: 'parking-fee-2024', title: '2024 旧停车制度', category: '停车管理', pageType: 'POLICY', status: 'PUBLISHED' },
              },
            ],
            incoming: [],
          },
        })
      }
      if (path.endsWith(`/knowledge/articles/${ART_NEW}/links`) && method === 'POST') {
        linkCreated = true
        return route.fulfill({
          status: 201,
          json: {
            id: 'lnk-2',
            relation: 'RELATED',
            status: 'ACTIVE',
            label: '相关参考',
            curationJobId: null,
            createdAt: '2026-11-27T00:00:00Z',
            peer: { id: ART_OLD, slug: 'parking-fee-2024', title: '2024 旧停车制度', category: '停车管理', pageType: 'POLICY', status: 'PUBLISHED' },
          },
        })
      }
      if (path.endsWith(`/knowledge/articles/${ART_NEW}/revisions`) && method === 'GET') {
        return route.fulfill({
          json: [
            { id: REV_2, revisionNo: 2, status: 'PUBLISHED', sourceKind: 'MANUAL', parentVersionId: REV_1, curationJobId: null, sourceGapId: null, title: '2026 停车收费说明', summary: '新标准', reviewedBy: null, reviewedAt: null, publishedBy: 'mgr-1', publishedAt: '2026-11-27T00:00:00Z', rejectReason: null, createdBy: 'mgr-1', createdAt: '2026-11-27T00:00:00Z' },
            { id: REV_1, revisionNo: 1, status: 'SUPERSEDED', sourceKind: 'MANUAL', parentVersionId: null, curationJobId: null, sourceGapId: null, title: '2025 停车收费说明', summary: '旧标准', reviewedBy: null, reviewedAt: null, publishedBy: 'mgr-1', publishedAt: '2026-10-01T00:00:00Z', rejectReason: null, createdBy: 'mgr-1', createdAt: '2026-10-01T00:00:00Z' },
          ],
        })
      }
      if (path.endsWith(`/revisions/${REV_1}`) && method === 'GET') {
        return route.fulfill({
          json: {
            id: REV_1, articleId: ART_NEW, revisionNo: 1, title: '2025 停车收费说明', summary: '旧标准', aliases: [], category: '停车管理',
            contentMd: '## 收费标准\n\n地下车位每月 280 元。', headings: ['收费标准'], status: 'SUPERSEDED', sourceKind: 'MANUAL',
            parentVersionId: null, curationJobId: null, sourceGapId: null, reviewedBy: null, reviewedAt: null, publishedBy: 'mgr-1',
            publishedAt: '2026-10-01T00:00:00Z', rejectReason: null, sections: [], citations: [], piiWarnings: [], dynamicFactWarnings: [], createdAt: '2026-10-01T00:00:00Z',
          },
        })
      }
      if (path.endsWith(`/revisions/${REV_2}`) && method === 'GET') {
        return route.fulfill({
          json: {
            id: REV_2, articleId: ART_NEW, revisionNo: 2, title: '2026 停车收费说明', summary: '新标准', aliases: [], category: '停车管理',
            contentMd: currentContent, headings: ['收费标准', '缴费渠道'], status: 'PUBLISHED', sourceKind: 'MANUAL',
            parentVersionId: REV_1, curationJobId: null, sourceGapId: null, reviewedBy: null, reviewedAt: null, publishedBy: 'mgr-1',
            publishedAt: '2026-11-27T00:00:00Z', rejectReason: null, sections: [], citations: [], piiWarnings: [], dynamicFactWarnings: [], createdAt: '2026-11-27T00:00:00Z',
          },
        })
      }
      if (path.endsWith(`/revisions/${REV_1}/rollback`) && method === 'POST') {
        rollbackCalled = true
        currentContent = '## 收费标准\n\n地下车位每月 280 元。'
        return route.fulfill({ json: articleDetail(ART_NEW) })
      }
      if (path.endsWith('/knowledge/gaps') && method === 'GET') {
        return route.fulfill({
          json: {
            offset: 0,
            limit: 20,
            total: 1,
            items: [
              {
                id: GAP_1,
                audience: 'OWNER',
                sampleQuestionRedacted: '新能源充电桩如何申请报装',
                agentType: 'CUSTOMER_SERVICE',
                occurrenceCount: 7,
                lastSeenAt: '2026-11-27T00:00:00Z',
                status: 'OPEN',
                resolvedArticleId: null,
                resolvedArticleTitle: null,
                archivedAt: null,
                pendingProposalArticleIds: [],
                createdAt: '2026-11-25T00:00:00Z',
              },
            ],
          },
        })
      }
      if (path.endsWith('/knowledge/retrieval-sandbox') && method === 'POST') {
        sandboxCalled = true
        return route.fulfill({
          json: {
            audience: 'OWNER',
            outcome: 'ANSWERED',
            catalogMode: 'FLAT',
            totalPublishedPages: 2,
            selectedCategories: [],
            candidatePages: [{ pageId: ART_NEW, title: '2026 停车收费说明', category: '停车管理', pageType: 'FAQ', summary: '地下车位收费标准说明' }],
            navigationReason: '命中停车收费说明',
            linkedHints: [],
            truncated: false,
            evidenceSufficiency: 'SUFFICIENT',
            answerPreview: '地下车位每月 300 元，可在业主端在线缴纳。',
            sources: [{ reference: `knowledge:${ART_NEW}#sec-1`, title: '2026 停车收费说明', snippet: '地下车位每月 300 元。', versionId: REV_2, sectionId: '00000000-0000-4000-8000-000000000401', anchor: 'sec-1', headingPath: ['收费标准'] }],
            evidenceGatePassed: true,
            failureCode: null,
            failureMessage: null,
            timingsMs: { indexMs: 10, navigateMs: 180, readPagesMs: 7, composeMs: 320, totalMs: 517 },
          },
        })
      }
      return route.fulfill({ status: 200, json: {} })
    },
  }
}

test('P018 Phase 2 ROLE-001 完整 Wiki 工作台：树导航、双向链接、Diff 回滚、缺口与沙盒', async ({ page }) => {
  const pageErrors: string[] = []
  page.on('pageerror', (err) => {
    pageErrors.push(err.message)
    console.error('PAGEERROR[ROLE-001]:', err)
  })
  const fixture = makeFixtureRoutes('ROLE-001')
  await page.route('**/api/v1/**', fixture.handler)

  await page.goto('/admin/knowledge')
  await expect(page.getByTestId('knowledge-wiki-tree')).toBeVisible()
  expect(pageErrors).toEqual([])
  await expect(page.getByTestId('knowledge-page-reader')).toContainText('2026 停车收费说明')
  await expect(page.getByTestId('knowledge-page-reader')).toContainText('sec-1')

  // 切换到双向链接页签
  await page.getByRole('tab', { name: '双向链接' }).click()
  await expect(page.getByTestId('knowledge-links-panel')).toContainText('替代了 →')
  await expect(page.getByTestId('knowledge-links-panel')).toContainText('2024 旧停车制度')

  // 切换到修订版历史与回滚，查看段落 Diff
  await page.getByRole('tab', { name: '修订版历史与回滚' }).click()
  await expect(page.getByTestId('knowledge-diff-viewer')).toContainText('地下车位每月 280 元')
  await expect(page.getByTestId('knowledge-diff-viewer')).toContainText('地下车位每月 300 元')

  // 打开知识缺口中心并验证手工转草稿带入源缺口
  await page.getByTestId('workbench-nav').getByText('知识缺口中心').click()
  await expect(page.getByTestId('knowledge-gaps-panel')).toContainText('新能源充电桩如何申请报装')
  await page.getByRole('button', { name: '手工转草稿' }).click()
  await expect(page.getByTestId('editor-live-preview')).toContainText('sec-1')
  await page.getByRole('button', { name: '取消' }).click()

  // 打开检索调试沙盒执行两步演练
  await page.getByTestId('workbench-nav').getByText('检索调试沙盒').click()
  await page.getByTestId('knowledge-sandbox-panel').locator('textarea').fill('地下停车费每月多少钱')
  await page.getByRole('button', { name: '开始两步演练' }).click()
  await expect(page.getByTestId('sandbox-result')).toContainText('命中并生成试答')
  await expect(page.getByTestId('sandbox-result')).toContainText('地下车位每月 300 元')
  expect(fixture.state().sandboxCalled).toBe(true)
})

test('P018 Phase 2 ROLE-002 严格只读隔离：隐藏历史回滚、缺口、沙盒、编译与写入口', async ({ page }) => {
  const fixture = makeFixtureRoutes('ROLE-002')
  await page.route('**/api/v1/**', fixture.handler)

  await page.goto('/admin/knowledge')
  await expect(page.getByTestId('knowledge-wiki-tree')).toBeVisible()
  await expect(page.getByTestId('knowledge-page-reader')).toContainText('2026 停车收费说明')

  await expect(page.getByTestId('workbench-nav').getByText('AI 编译与待审')).toHaveCount(0)
  await expect(page.getByTestId('workbench-nav').getByText('知识缺口中心')).toHaveCount(0)
  await expect(page.getByTestId('workbench-nav').getByText('检索调试沙盒')).toHaveCount(0)
  await expect(page.getByTestId('workbench-nav').getByText('外发安全开关')).toHaveCount(0)
  await expect(page.getByRole('tab', { name: '修订版历史与回滚' })).toHaveCount(0)
  await expect(page.getByRole('button', { name: '新建知识页' })).toHaveCount(0)
})
