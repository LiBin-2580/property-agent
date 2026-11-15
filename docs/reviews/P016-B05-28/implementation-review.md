# P016-B05-28 催缴数据导出：实施与独立 Review 记录

状态：**独立差量 Review 修复完成（Blocking/Major=0），待负责人功能/视觉验收与 ADR 扩展确认**。
设计记录：[tasks/P016-B05-28-collection-export.md](../../tasks/P016-B05-28-collection-export.md)（本地）；验收清单：[page-acceptance-checklist.md](page-acceptance-checklist.md)。

## 1. 授权与边界

- 负责人 2026-11-14 确认 28 规则包（推荐方案全选）并授权连续实施（设计→传播→编码→验证→独立 Review→交验收）；不 Push/PR/Merge，验收后按负责人指令交付。
- 档位 C（敏感财务数据导出）；复用 C10 审计导出成熟模式（TEST-OPS-005 先例）。

## 2. 实施

- OpenAPI v1.1.57：新增 `/collection-tasks/export`（`exportCollectionTasks`，x-roles ROLE-003，400/401/403/422/500/503）；Client 再生成。
- 后端：`CollectionTaskExportService`（审计先行 + 有界查询 + 422 上限 + `@Transactional(readOnly, REPEATABLE_READ)`）、`CollectionTaskCsvEncoder`（BOM/转义/公式防护）、`CollectionTaskSearchRepository.exportRows`（可信双域 + FORCE RLS + `maskPhone` 行内脱敏）、`CollectionTaskController` 导出端点、`SecurityConfig` 精确 matcher（先于 collection-tasks 通配）。
- 前端：`collectionExport.ts` 纯逻辑（日期校验/请求体/Blob 门禁）、`CollectionTasksPage.vue` 导出入口（仅 ROLE-003，加载防重）、`collectionPermissions.canExportCollectionTask`。
- 文档传播：PRD v1.1.43（FR-COL-015/AC-056）、Quality v1.4.59（TEST-COL-28/TEST-WEB-28 + AC-055/AC-056 映射行补齐）、Traceability 增量、Product Design PAGE-COL-001 28 节、ADR-023 扩展节 + System Design §5.2 登记（见 §4 M-3）。

## 3. 独立差量 Review（2026-11-14）

独立 Reviewer（只读）审查真实 diff 与关联调用路径，对照 C10 先例、ADR-023、FR-COL-015/AC-056。结论首轮：**Blocking 0 / Major 3 / Minor 3**。全部修复并复跑：

| 编号 | 内容 | 处置 | 复验 |
|---|---|---|---|
| M-1 | TEST-COL-28 未覆盖 AC-056 声明的行序稳定（created_at DESC + 同秒 id DESC） | 新增 `export_stableOrderingMixedReminderCountsAndShortPhone`：可控任务 ID 断言倒序 | 21/21 通过 |
| M-2 | 契约文本 `OPERATIONS/COLLECTION_TASKS_EXPORTED` 与实现 `DOMAIN_COLLECTION` 不一致 | 契约改为 `COLLECTION/COLLECTION_TASKS_EXPORTED`（与催缴域既有审计一致），PRD/Quality 无需动（未写域） | OpenAPI 校验通过 |
| M-3 | `exportRows` 扩展 owner/bill 字段超出 ADR-023 授权，缺再决策记录 | 修订 ADR-023 新增 2026-11-14 扩展节（依据负责人规则包）+ System Design §5.2 登记 + 验收清单第 9 条治理确认项 | 文档收口完成 |
| m-1 | 提醒计数仅断言 SENT | 混布 SENT/FAILED/RETRY/SKIPPED 各 1（4 阶段约束）并断言 PENDING=0 | 通过 |
| m-2 | 短号码/空业主集成路径 | 新增 10 位短号码业主任务断言整体 `****`（空业主路径因 `owner_account_id NOT NULL` 不可达，LEFT JOIN 为防御性） | 通过 |
| m-3 | 同 Tenant 异 Community 未覆盖 | 新增 `export_crossCommunitySameTenant_invisible` | 通过 |

复核方式：修复后重跑 `CollectionTaskCsvEncoderTest`（8/8）+ `CollectionTaskExportIntegrationTest`（21/21），差量仅核对新断言与既有用例回归。

## 4. 开发期缺陷（测试先行逮住，均已修复并复验）

1. **审计摘要 LocalDate 类型不兼容**：summary 塞 `LocalDate` 导致 `AuditEventCanonicalizer` 拒绝 → 每次导出审计写失败 500。修复：日期转 String。暴露价值：无该集成测试，生产首用即 500。
2. **reminder 计数子查询列名错误**：`task_id` 应为 `collection_task_id`（V21 实名）。`BadSqlGrammarException` 集成期暴露。
3. **缺事务致 RLS 上下文失效**：`configureScope` 的 `set_config(...,true)` 为事务级，服务无事务时 SELECT 全被 FORCE RLS 过滤为 0 行。修复：`@Transactional(readOnly=true, REPEATABLE_READ)`（ADR-023 原文要求的同事务快照）。

## 5. 验证证据

- Web：typecheck 通过；lint 0 错误（16 警告为 audit 两页既有）；vitest 全量 370/370（含视觉契约 10/10——门禁曾拦下本实现的内联 style，已改 scoped class）；production build 通过。
- Java：单元 8/8；集成 21/21（角色矩阵/双域隔离含同租户跨社区/日期与枚举校验/31 日边界/10000 成功与 10001→422 无部分文件/白名单脱敏/混合提醒计数/稳定排序/审计恰好一条且摘要无 UUID 与行内容/审计失败 500 零字节/重复请求重审计/公式注入防护/响应头）。
- 回归：催缴模块 CollectionIntegrationTest 70 + Batch 49+1 + Security 23 = 143/143。
- 全量统一验证：`npm run verify` 以暂存生成 Client 方式执行（14.d 先例），修复视觉契约与 Client 一致性失败后重跑中（本记录更新时以最终 log 为准）；`verify:security` 待最终门禁一并执行。
- 既有 flaky：`DocumentImportParserProcessTest` 连续失败为 Windows 临时目录锁定（残留 `junit-*` 目录），清理后单测 4/4 通过；与本次改动无关（本次 diff 无 knowledge/import 文件）。

## 6. 遗留与负责人事项

- 验收清单第 9 条：ADR-023 扩展的负责人确认（治理项，不确认则查询实现需改公开端口方案返工）。
- 功能/视觉验收：按 page-acceptance-checklist.md 执行；通过后按负责人指令 Commit/Push/PR。
- `31` 费率模板（Phase 7 后半）：待 28 收口后另起规则包确认。
