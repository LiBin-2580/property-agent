/**
 * 确定性章节切分器（与 Java SectionSplitterService / V49 SQL 规则 100% 镜像，P018 Phase 2 Q3）。
 *
 * 规则：
 * 1. Markdown H1/H2/H3 标题行开启新章节，维护祖先标题栈 headingPath，anchor 固定为 sec-N；
 * 2. 无标题纯文本按空行段落聚合为 <= 800 code points 的连续子块，不切断单段；
 * 3. h2Headings 仅收集文档顺序中的 H2 标题（按 300 code points 截断）。
 *
 * 与 Java 端通过 tests/fixtures/knowledge-section-splitter-golden.json 双端断言一致。
 */

export const MAX_BLOCK_CHARS = 800
export const MAX_HEADING_CHARS = 300

const HEADING_PREFIX = /^#{1,3}[ \t]+[^# \t]/
const HEADING_LINE = /^(#{1,3})[ \t]+(.*?)[ \t]*#*[ \t]*$/
const BLANK_LINES = /\n[ \t]*\n/

export interface PreviewSection {
  ordinal: number
  heading: string | null
  headingPath: string[]
  anchor: string
  content: string
  charCount: number
}

export interface SectionSplitResult {
  sections: PreviewSection[]
  h2Headings: string[]
}

export function normalizeLineEndings(value: string): string {
  return value.replace(/\r\n/g, '\n').replace(/\r/g, '\n')
}

export function codePointLength(value: string): number {
  let count = 0
  for (let i = 0; i < value.length; i++) {
    const code = value.charCodeAt(i)
    if (code >= 0xd800 && code <= 0xdbff && i + 1 < value.length) {
      const next = value.charCodeAt(i + 1)
      if (next >= 0xdc00 && next <= 0xdfff) {
        i++
      }
    }
    count++
  }
  return count
}

export function truncateCodePoints(value: string, maxCodePoints: number): string {
  if (codePointLength(value) <= maxCodePoints) {
    return value
  }
  let count = 0
  let i = 0
  while (i < value.length && count < maxCodePoints) {
    const code = value.charCodeAt(i)
    if (code >= 0xd800 && code <= 0xdbff && i + 1 < value.length) {
      const next = value.charCodeAt(i + 1)
      if (next >= 0xdc00 && next <= 0xdfff) {
        i += 2
        count++
        continue
      }
    }
    i++
    count++
  }
  return value.slice(0, i)
}

export function isHeadingLine(line: string): boolean {
  return HEADING_PREFIX.test(line)
}

export function splitMarkdownSections(contentMd: string | null | undefined): SectionSplitResult {
  const content = normalizeLineEndings(contentMd ?? '')
  const lines = content.split('\n')
  const headingMode = lines.some(isHeadingLine)
  if (!headingMode) {
    return { sections: splitPlainText(content), h2Headings: [] }
  }
  return splitHeadings(lines)
}

function splitPlainText(content: string): PreviewSection[] {
  const sections: PreviewSection[] = []
  let buffer = ''
  for (const paragraph of content.split(BLANK_LINES)) {
    const trimmed = paragraph.trim()
    if (!trimmed) continue
    if (!buffer) {
      buffer = trimmed
    } else if (codePointLength(buffer) + 2 + codePointLength(trimmed) <= MAX_BLOCK_CHARS) {
      buffer = `${buffer}\n\n${trimmed}`
    } else {
      pushSection(sections, null, [], buffer)
      buffer = trimmed
    }
  }
  if (buffer) {
    pushSection(sections, null, [], buffer)
  }
  return sections
}

function splitHeadings(lines: string[]): SectionSplitResult {
  const sections: PreviewSection[] = []
  const h2Headings: string[] = []
  const levelStack: number[] = []
  const textStack: string[] = []
  const bodyLines: string[] = []
  let currentHeading: string | null = null
  let currentPath: string[] = []
  let open = false

  for (const line of lines) {
    if (isHeadingLine(line)) {
      if (open) {
        pushSection(sections, currentHeading, currentPath, bodyLines.join('\n'))
      }
      bodyLines.length = 0
      const match = HEADING_LINE.exec(line)
      const hashes = match?.[1]
      const rawTitle = match?.[2]
      if (!hashes || rawTitle === undefined) continue
      const level = hashes.length
      const title = truncateCodePoints(rawTitle.trim(), MAX_HEADING_CHARS)
      if (level === 2) {
        h2Headings.push(title)
      }
      while (levelStack.length > 0 && (levelStack[levelStack.length - 1] ?? 0) >= level) {
        levelStack.pop()
        textStack.pop()
      }
      levelStack.push(level)
      textStack.push(title)
      currentHeading = title
      currentPath = [...textStack]
      open = true
      bodyLines.push(line)
    } else if (open) {
      bodyLines.push(line)
    } else if (line.trim().length > 0) {
      currentHeading = null
      currentPath = []
      open = true
      bodyLines.push(line)
    }
  }
  if (open) {
    pushSection(sections, currentHeading, currentPath, bodyLines.join('\n'))
  }
  return { sections, h2Headings }
}

function pushSection(
  sections: PreviewSection[],
  heading: string | null,
  headingPath: string[],
  rawBody: string,
): void {
  const text = rawBody.trim()
  if (!text) return
  const ordinal = sections.length + 1
  sections.push({
    ordinal,
    heading,
    headingPath,
    anchor: `sec-${ordinal}`,
    content: text,
    charCount: codePointLength(text),
  })
}
