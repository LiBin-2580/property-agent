import { describe, expect, it } from 'vitest'
// @ts-expect-error Node fs is available in Vitest's Node runtime, not in the browser app.
import { readFileSync } from 'node:fs'

import { splitMarkdownSections, codePointLength, truncateCodePoints } from '@/admin/knowledge/sectionSplitter'
import { computeParagraphDiff } from '@/admin/knowledge/paragraphDiff'
import { parseSafeMarkdown } from '@/admin/knowledge/safeMarkdown'

import knowledgeBaseSource from '@/admin/knowledge/KnowledgeBasePage.vue?raw'
import safeMarkdownViewSource from '@/admin/knowledge/SafeMarkdownView.vue?raw'
import diffViewerSource from '@/admin/knowledge/KnowledgeDiffViewer.vue?raw'
import treeSource from '@/admin/knowledge/KnowledgeWorkbenchTree.vue?raw'
import readerSource from '@/admin/knowledge/KnowledgePageReader.vue?raw'
import linksPanelSource from '@/admin/knowledge/KnowledgeLinksPanel.vue?raw'
import revisionHistorySource from '@/admin/knowledge/KnowledgeRevisionHistoryPanel.vue?raw'
import gapsPanelSource from '@/admin/knowledge/KnowledgeGapsPanel.vue?raw'
import sandboxPanelSource from '@/admin/knowledge/KnowledgeSandboxPanel.vue?raw'

describe('P018 Phase 2 纯 TS 核心引擎（TEST-KB-009）', () => {
  it('sectionSplitter.ts 与 Java 共享 Golden Fixture 100% 一致', () => {
    const fixtureUrl = new URL('../../../../tests/fixtures/knowledge-section-splitter-golden.json', import.meta.url)
    const cases = JSON.parse(readFileSync(fixtureUrl, 'utf-8')) as Array<{
      name: string
      contentMd: string
      expectedH2Headings: string[]
      expectedSections: Array<{
        ordinal: number
        anchor: string
        heading: string | null
        headingPath: string[]
        content: string
      }>
    }>
    expect(cases.length).toBeGreaterThanOrEqual(5)

    for (const tc of cases) {
      const actual = splitMarkdownSections(tc.contentMd)
      expect(actual.h2Headings, tc.name).toEqual(tc.expectedH2Headings)
      expect(actual.sections.length, tc.name).toBe(tc.expectedSections.length)
      for (let i = 0; i < tc.expectedSections.length; i++) {
        const exp = tc.expectedSections[i]
        const got = actual.sections[i]
        expect(exp, `${tc.name}#${i} exp`).toBeDefined()
        expect(got, `${tc.name}#${i} got`).toBeDefined()
        if (!exp || !got) continue
        expect(got.ordinal, `${tc.name}#${i}`).toBe(exp.ordinal)
        expect(got.anchor, `${tc.name}#${i}`).toBe(exp.anchor)
        expect(got.heading, `${tc.name}#${i}`).toBe(exp.heading)
        expect(got.headingPath, `${tc.name}#${i}`).toEqual(exp.headingPath)
        expect(got.content, `${tc.name}#${i}`).toBe(exp.content)
        expect(got.charCount, `${tc.name}#${i}`).toBe(codePointLength(exp.content))
      }
    }
  })

  it('codePointLength 与 truncateCodePoints 正确处理补充平面字符', () => {
    expect(codePointLength('😀物业')).toBe(3)
    expect(truncateCodePoints('😀物业说明', 2)).toBe('😀物')
  })

  it('paragraphDiff 正确折叠修改段落并识别新增/删除/未变', () => {
    const before = '## 停车收费\n\n地上 150 元。\n\n旧条文将删除。'
    const after = '## 停车收费\n\n地上 180 元。\n\n新增新能源条款。'
    const diff = computeParagraphDiff(before, after)
    expect(diff.equalCount).toBe(1)
    expect(diff.modifiedCount).toBe(2)
    expect(diff.addedCount).toBe(0)
    expect(diff.removedCount).toBe(0)
    expect(diff.blocks[0]).toMatchObject({ kind: 'equal', after: '## 停车收费' })
    expect(diff.blocks[1]).toMatchObject({ kind: 'modified', before: '地上 150 元。', after: '地上 180 元。' })

    const addOnly = computeParagraphDiff('第一段', '第一段\n\n追加第二段')
    expect(addOnly.equalCount).toBe(1)
    expect(addOnly.addedCount).toBe(1)
    expect(addOnly.removedCount).toBe(0)
  })

  it('parseSafeMarkdown 严格保留原始 HTML/XSS 载荷为纯文本 token', () => {
    const malicious = '# 标题\n\n<script>alert("xss")</script><img src=x onerror=alert(1)> **加粗** `code`\n\n- 列表一\n- 列表二\n\n1. 序号一'
    const blocks = parseSafeMarkdown(malicious)
    expect(blocks).toHaveLength(4)
    expect(blocks[0]).toEqual({ kind: 'heading', level: 1, text: '标题' })
    expect(blocks[1]).toEqual({
      kind: 'paragraph',
      tokens: [
        { kind: 'text', text: '<script>alert("xss")</script><img src=x onerror=alert(1)> ' },
        { kind: 'bold', text: '加粗' },
        { kind: 'text', text: ' ' },
        { kind: 'code', text: 'code' },
      ],
    })
    expect(blocks[2]?.kind).toBe('ul')
    expect(blocks[3]?.kind).toBe('ol')
  })
})

describe('P018 Phase 2 工作台组件安全与设计系统静态契约', () => {
  const phase2Components = [
    ['SafeMarkdownView.vue', safeMarkdownViewSource],
    ['KnowledgeDiffViewer.vue', diffViewerSource],
    ['KnowledgeWorkbenchTree.vue', treeSource],
    ['KnowledgePageReader.vue', readerSource],
    ['KnowledgeLinksPanel.vue', linksPanelSource],
    ['KnowledgeRevisionHistoryPanel.vue', revisionHistorySource],
    ['KnowledgeGapsPanel.vue', gapsPanelSource],
    ['KnowledgeSandboxPanel.vue', sandboxPanelSource],
  ] as const

  it('所有 Phase 2 组件严禁 v-html / innerHTML，且不使用硬编码色值或 inline style', () => {
    for (const [name, src] of [...phase2Components, ['KnowledgeBasePage.vue', knowledgeBaseSource] as const]) {
      expect(src, `${name} v-html`).not.toContain('v-html')
      expect(src, `${name} innerHTML`).not.toContain('innerHTML')
      expect(src, `${name} hex color`).not.toMatch(/#[0-9a-f]{3,8}\b/i)
      expect(src, `${name} inline style`).not.toMatch(/\sstyle\s*=/i)
    }
  })

  it('角色隔离：ROLE-002/003 不见目录树待审角标、历史回滚页签、缺口中心与沙盒入口', () => {
    expect(treeSource).toContain("canManage && node.workingVersionStatus === 'IN_REVIEW'")
    expect(treeSource).toContain('超过 500 页上限')
    expect(readerSource).toContain('<el-tab-pane v-if="canManage" label="修订版历史与回滚" name="history">')
    expect(readerSource).toContain('<div v-if="canManage" class="reader-actions">')
    expect(linksPanelSource).toContain('<form v-if="canManage" class="link-create-form"')
    expect(linksPanelSource).toContain('<div v-if="canManage" class="link-actions">')
    expect(knowledgeBaseSource).toContain('<el-radio-button v-if="canManage" value="gaps">知识缺口中心</el-radio-button>')
    expect(knowledgeBaseSource).toContain('<el-radio-button v-if="canManage" value="sandbox">检索调试沙盒</el-radio-button>')
  })

  it('双向链接、修订版回滚、缺口闭环与沙盒限流契约完整', () => {
    expect(linksPanelSource).toContain('替代了 →')
    expect(linksPanelSource).toContain('← 已被替代')
    expect(linksPanelSource).toContain('LINK_CYCLE_CONFLICT')

    expect(revisionHistorySource).toContain("rev.status === 'SUPERSEDED'")
    expect(revisionHistorySource).toContain('WORKING_REVISION_EXISTS')
    expect(revisionHistorySource).toContain('KnowledgeDiffViewer')

    expect(gapsPanelSource).toContain('GAP_TO_FAQ')
    expect(gapsPanelSource).toContain('managerGuidance')
    expect(gapsPanelSource).toContain('手工转草稿')
    expect(gapsPanelSource).toContain('outboundEnabled')

    expect(sandboxPanelSource).toContain('runKnowledgeRetrievalSandbox')
    expect(sandboxPanelSource).toContain('SANDBOX_RATE_LIMIT_EXCEEDED')
    expect(sandboxPanelSource).toContain('EXTERNAL_SEND_DISABLED')
    expect(sandboxPanelSource).toContain('物理零业务表写入')
    expect(sandboxPanelSource).toContain('sandbox-audience-select')
    expect(sandboxPanelSource).toContain('sandbox-role-select')
    expect(sandboxPanelSource).toContain('sandbox-internal-sections')

    expect(knowledgeBaseSource).toContain('控制内部受众知识（STAFF / REPAIR / COLLECTION）是否允许外发给外部模型')
    expect(knowledgeBaseSource).not.toContain('控制内部员工侧知识发布')
    expect(knowledgeBaseSource).toContain('editor-live-preview')
    expect(knowledgeBaseSource).toContain('splitMarkdownSections(form.content)')
    expect(knowledgeBaseSource).toContain('sourceGapId')
  })
})
