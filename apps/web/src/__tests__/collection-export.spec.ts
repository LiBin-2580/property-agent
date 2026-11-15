import { describe, expect, it } from 'vitest'
import collectionPageSource from '@/admin/collection/CollectionTasksPage.vue?raw'
import {
  COLLECTION_EXPORT_RANGE_MESSAGE,
  COLLECTION_EXPORT_REQUIRED_MESSAGE,
  MAX_COLLECTION_EXPORT_SPAN_DAYS,
  buildCollectionExportBody,
  isCsvBlob,
  parseNaturalDay,
  type CollectionExportFilterInput,
} from '@/admin/collection/collectionExport'

/**
 * TEST-WEB-28：催缴数据导出前端逻辑与下载门禁。
 *
 * 覆盖导出日期校验（必填/倒序/31 天跨度/非法格式）、请求体与筛选一致、
 * 非 CSV 响应不触发下载，以及页面接线（仅 ROLE-003、Blob 解析、加载防重）。
 */

const filters: CollectionExportFilterInput = { status: 'ACTIVE', stage: '' }

describe('buildCollectionExportBody', () => {
  it('缺起止日期时返回必填提示', () => {
    expect(buildCollectionExportBody(filters, '', '2026-11-14')).toEqual({
      ok: false,
      reason: 'required',
      message: COLLECTION_EXPORT_REQUIRED_MESSAGE,
    })
    expect(buildCollectionExportBody(filters, '2026-11-14', '')).toMatchObject({
      ok: false,
      reason: 'required',
    })
  })

  it('起点晚于终点时拒绝', () => {
    expect(buildCollectionExportBody(filters, '2026-11-14', '2026-11-13')).toMatchObject({
      ok: false,
      reason: 'invalid',
      message: COLLECTION_EXPORT_RANGE_MESSAGE,
    })
  })

  it('跨度超过 31 天（>30 天差）时拒绝，恰好 31 天允许', () => {
    expect(buildCollectionExportBody(filters, '2026-10-14', '2026-11-14')).toMatchObject({
      ok: false,
      reason: 'invalid',
    })
    const ok = buildCollectionExportBody(filters, '2026-10-15', '2026-11-14')
    expect(ok.ok).toBe(true)
    expect(MAX_COLLECTION_EXPORT_SPAN_DAYS).toBe(30)
  })

  it('非法日期格式与不存在日期拒绝', () => {
    expect(buildCollectionExportBody(filters, '2026-02-30', '2026-11-14')).toMatchObject({
      ok: false,
      reason: 'invalid',
    })
    expect(buildCollectionExportBody(filters, 'not-a-date', '2026-11-14')).toMatchObject({
      ok: false,
      reason: 'invalid',
    })
    expect(parseNaturalDay('2026-13-01')).toBeNaN()
  })

  it('构造请求体与筛选一致，空筛选不发送可选字段', () => {
    const withAll = buildCollectionExportBody(
      { status: 'PAUSED', stage: 7 }, '2026-11-01', '2026-11-14')
    expect(withAll).toEqual({
      ok: true,
      body: { createdFrom: '2026-11-01', createdTo: '2026-11-14', status: 'PAUSED', stage: 7 },
    })
    const empty = buildCollectionExportBody({ status: '', stage: '' }, '2026-11-01', '2026-11-14')
    expect(empty.ok && empty.body.status).toBeUndefined()
    expect(empty.ok && empty.body.stage).toBeUndefined()
  })

  it('前后空白日期被拒绝而非静默裁剪', () => {
    expect(buildCollectionExportBody(filters, ' 2026-11-01 ', '2026-11-14')).toMatchObject({
      ok: false,
      reason: 'invalid',
    })
  })
})

describe('isCsvBlob 下载门禁', () => {
  it('仅 Blob 通过，错误对象/字符串/空值不通过', () => {
    expect(isCsvBlob(new Blob(['taskId\r\n'], { type: 'text/csv' }))).toBe(true)
    expect(isCsvBlob({ type: 'urn:problem:forbidden' })).toBe(false)
    expect(isCsvBlob('taskId\r\n')).toBe(false)
    expect(isCsvBlob(null)).toBe(false)
  })
})

describe('页面接线（源代码断言）', () => {
  it('导出经生成 Client 并以 Blob 解析', () => {
    expect(collectionPageSource).toContain('exportCollectionTasks')
    expect(collectionPageSource).toContain("parseAs: 'blob'")
    expect(collectionPageSource).toContain('isCsvBlob(data)')
    expect(collectionPageSource).toContain('triggerCsvDownload(data')
  })

  it('导出入口仅 ROLE-003 可见且加载防重', () => {
    expect(collectionPageSource).toContain('canExportCollectionTask')
    expect(collectionPageSource).toContain(':loading="exportLoading"')
  })

  it('错误不触发下载（catch 分支无下载调用）', () => {
    const catchBlock = collectionPageSource.slice(
      collectionPageSource.indexOf('} catch (error) {', collectionPageSource.indexOf('async function exportTasks')),
      collectionPageSource.indexOf('finally {', collectionPageSource.indexOf('async function exportTasks')),
    )
    expect(catchBlock).toContain('errorMessage')
    expect(catchBlock).not.toContain('triggerCsvDownload')
  })
})
