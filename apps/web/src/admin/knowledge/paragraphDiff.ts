/**
 * 零依赖确定性段落/章节级 LCS Diff（P018 Phase 2 Q3/Q12）。
 *
 * 用于「修订版历史中心任意两版对比」及「AI 编译待审更新提案 vs 当前已发布版本对比」。
 * 按 Markdown 标题行与空行分段，基于精确 LCS 识别未变、新增、删除，并将相邻的删除+新增
 * 折叠为修改对照块（modified），方便物业经理直接审阅段落差异。
 */

import { isHeadingLine, normalizeLineEndings } from './sectionSplitter'

export type DiffBlockKind = 'equal' | 'added' | 'removed' | 'modified'

export interface ParagraphDiffBlock {
  kind: DiffBlockKind
  before?: string
  after?: string
}

export interface ParagraphDiffSummary {
  equalCount: number
  addedCount: number
  removedCount: number
  modifiedCount: number
  blocks: ParagraphDiffBlock[]
}

/** 按空行与 H1～H3 标题行将 Markdown 确定性切分为逻辑段落。 */
export function splitDiffParagraphs(contentMd: string | null | undefined): string[] {
  const normalized = normalizeLineEndings(contentMd ?? '')
  const lines = normalized.split('\n')
  const paragraphs: string[] = []
  let buffer: string[] = []

  const flush = () => {
    const text = buffer.join('\n').trim()
    if (text) paragraphs.push(text)
    buffer = []
  }

  for (const line of lines) {
    if (line.trim() === '') {
      flush()
    } else if (isHeadingLine(line)) {
      flush()
      paragraphs.push(line.trim())
    } else {
      buffer.push(line)
    }
  }
  flush()
  return paragraphs
}

export function computeParagraphDiff(
  beforeMd: string | null | undefined,
  afterMd: string | null | undefined,
): ParagraphDiffSummary {
  const left = splitDiffParagraphs(beforeMd)
  const right = splitDiffParagraphs(afterMd)
  const m = left.length
  const n = right.length

  // LCS DP 表（单篇知识页通常数十段，最多数百段，内存与耗时微秒级）
  const dp: Uint32Array[] = Array.from({ length: m + 1 }, () => new Uint32Array(n + 1))
  for (let i = m - 1; i >= 0; i--) {
    const row = dp[i]
    const nextRow = dp[i + 1]
    if (!row || !nextRow) continue
    for (let j = n - 1; j >= 0; j--) {
      if (left[i] === right[j]) {
        row[j] = (nextRow[j + 1] ?? 0) + 1
      } else {
        const down = nextRow[j] ?? 0
        const rightVal = row[j + 1] ?? 0
        row[j] = down >= rightVal ? down : rightVal
      }
    }
  }

  const raw: ParagraphDiffBlock[] = []
  let i = 0
  let j = 0
  while (i < m && j < n) {
    if (left[i] === right[j]) {
      raw.push({ kind: 'equal', before: left[i], after: right[j] })
      i++
      j++
    } else if ((dp[i + 1]?.[j] ?? 0) >= (dp[i]?.[j + 1] ?? 0)) {
      raw.push({ kind: 'removed', before: left[i] })
      i++
    } else {
      raw.push({ kind: 'added', after: right[j] })
      j++
    }
  }
  while (i < m) {
    raw.push({ kind: 'removed', before: left[i++] })
  }
  while (j < n) {
    raw.push({ kind: 'added', after: right[j++] })
  }

  // 相邻 removed + added 配对折叠为 modified 块
  const blocks: ParagraphDiffBlock[] = []
  let idx = 0
  while (idx < raw.length) {
    const current = raw[idx]
    if (!current) break
    if (current.kind === 'removed') {
      const removed: string[] = []
      while (idx < raw.length && raw[idx]?.kind === 'removed') {
        removed.push(raw[idx]?.before ?? '')
        idx++
      }
      const added: string[] = []
      while (idx < raw.length && raw[idx]?.kind === 'added') {
        added.push(raw[idx]?.after ?? '')
        idx++
      }
      const pairs = Math.min(removed.length, added.length)
      for (let k = 0; k < pairs; k++) {
        blocks.push({ kind: 'modified', before: removed[k], after: added[k] })
      }
      for (let k = pairs; k < removed.length; k++) {
        blocks.push({ kind: 'removed', before: removed[k] })
      }
      for (let k = pairs; k < added.length; k++) {
        blocks.push({ kind: 'added', after: added[k] })
      }
    } else {
      blocks.push(current)
      idx++
    }
  }

  let equalCount = 0
  let addedCount = 0
  let removedCount = 0
  let modifiedCount = 0
  for (const block of blocks) {
    if (block.kind === 'equal') equalCount++
    else if (block.kind === 'added') addedCount++
    else if (block.kind === 'removed') removedCount++
    else modifiedCount++
  }

  return { equalCount, addedCount, removedCount, modifiedCount, blocks }
}
