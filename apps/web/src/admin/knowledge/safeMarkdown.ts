/**
 * 零依赖受限安全 Markdown 结构化解析器（P018 Phase 2 Q3，严禁 v-html，杜绝 XSS）。
 *
 * 将章节或整页 Markdown 解析为纯数据节点，由 Vue 模板通过文本插值渲染，
 * 任何原始 HTML 标签（如 <script>/<img onerror=...>）均原样作为纯文本转义展示。
 */

import { normalizeLineEndings } from './sectionSplitter'

export type InlineToken =
  | { kind: 'text'; text: string }
  | { kind: 'bold'; text: string }
  | { kind: 'code'; text: string }

export type MarkdownBlock =
  | { kind: 'heading'; level: 1 | 2 | 3 | 4; text: string }
  | { kind: 'paragraph'; tokens: InlineToken[] }
  | { kind: 'ul'; items: InlineToken[][] }
  | { kind: 'ol'; items: InlineToken[][] }

const HEADING_RE = /^(#{1,4})[ \t]+(.+?)[ \t]*#*[ \t]*$/
const UL_RE = /^[ \t]*[-*•][ \t]+(.+)$/
const OL_RE = /^[ \t]*\d+[.)、][ \t]+(.+)$/
const INLINE_RE = /(\*\*[^*]+\*\*|`[^`]+`)/g

export function parseInlineTokens(text: string): InlineToken[] {
  const tokens: InlineToken[] = []
  let lastIndex = 0
  for (const match of text.matchAll(INLINE_RE)) {
    const start = match.index ?? 0
    if (start > lastIndex) {
      tokens.push({ kind: 'text', text: text.slice(lastIndex, start) })
    }
    const token = match[0]
    if (token.startsWith('**') && token.endsWith('**') && token.length > 4) {
      tokens.push({ kind: 'bold', text: token.slice(2, -2) })
    } else if (token.startsWith('`') && token.endsWith('`') && token.length > 2) {
      tokens.push({ kind: 'code', text: token.slice(1, -1) })
    } else {
      tokens.push({ kind: 'text', text: token })
    }
    lastIndex = start + token.length
  }
  if (lastIndex < text.length) {
    tokens.push({ kind: 'text', text: text.slice(lastIndex) })
  }
  return tokens.length > 0 ? tokens : [{ kind: 'text', text }]
}

export function parseSafeMarkdown(contentMd: string | null | undefined): MarkdownBlock[] {
  const lines = normalizeLineEndings(contentMd ?? '').split('\n')
  const blocks: MarkdownBlock[] = []
  let paragraphLines: string[] = []
  let ulItems: InlineToken[][] = []
  let olItems: InlineToken[][] = []

  const flushParagraph = () => {
    if (paragraphLines.length === 0) return
    blocks.push({ kind: 'paragraph', tokens: parseInlineTokens(paragraphLines.join('\n')) })
    paragraphLines = []
  }
  const flushLists = () => {
    if (ulItems.length > 0) {
      blocks.push({ kind: 'ul', items: ulItems })
      ulItems = []
    }
    if (olItems.length > 0) {
      blocks.push({ kind: 'ol', items: olItems })
      olItems = []
    }
  }

  for (const rawLine of lines) {
    const line = rawLine.trimEnd()
    if (!line.trim()) {
      flushParagraph()
      flushLists()
      continue
    }
    const headingMatch = HEADING_RE.exec(line)
    if (headingMatch?.[1] && headingMatch[2] !== undefined) {
      flushParagraph()
      flushLists()
      const level = Math.min(4, Math.max(1, headingMatch[1].length)) as 1 | 2 | 3 | 4
      blocks.push({ kind: 'heading', level, text: headingMatch[2].trim() })
      continue
    }
    const ulMatch = UL_RE.exec(line)
    if (ulMatch?.[1] !== undefined) {
      flushParagraph()
      if (olItems.length > 0) flushLists()
      ulItems.push(parseInlineTokens(ulMatch[1].trim()))
      continue
    }
    const olMatch = OL_RE.exec(line)
    if (olMatch?.[1] !== undefined) {
      flushParagraph()
      if (ulItems.length > 0) flushLists()
      olItems.push(parseInlineTokens(olMatch[1].trim()))
      continue
    }
    flushLists()
    paragraphLines.push(line)
  }
  flushParagraph()
  flushLists()
  return blocks
}
