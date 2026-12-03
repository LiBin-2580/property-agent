---
title: P016 B02 C10 审计报告导出实施计划
plan_id: P016-B02-C10
status: Archived
version: 0.5.0
owner: 项目负责人
reviewers:
  - 纵向业务负责人
created_at: 2026-10-03
last_updated: 2026-10-03
scope:
  - 实施负责人批准的 ROLE-001 审计事件受控 CSV 导出
  - 覆盖导出权限、Tenant 隔离、边界过滤、字段脱敏、公式防护、失败审计和管理端下载状态
out_of_scope:
  - 导出任务/对象存储/文件留存/XLSX/异步处理
  - 修改审计事件、Agent 导出及新增数据库实体或 Migration
entry_gate: C10 Child Spec 经负责人 Review 通过且 Coding Readiness Ready，并收到负责人编码授权
---

# P016-B02-C10 审计报告导出实施计划

## 1. 目标与最终结果

ROLE-001 能从管理端审计页按明确时间及业务筛选导出可信 Tenant/Community 范围内不超过 10,000 条 AuditEvent；CSV 仅含批准字段、具备公式注入防护，并且操作审计已提交后才会向浏览器发送文件。失败不产生部分文件，服务端不保留副本。

## 2. 当前工作区状态

- C09 已由负责人功能/视觉验收并关闭；P016 当前 Phase 6 为 C10。
- C10 规则包于 2026-10-03 确认，已传播 Active 文档。
- C09 与 C10 查询/CSV 缺陷修正已提交并推送；本次剩余改动仅为验收进度文档，不含未提交的业务代码。
- C10 Child Spec 六维 Review 已通过，count/select 并发竞态修正为单条 `LIMIT 10001` 有界查询；负责人已明确授权编码，进入实施阶段。

## 3. 范围与约束

In Scope：`POST /api/v1/audit-events/export`、生成 Client、Java Operations 查询与 CSV/审计、管理端导出入口、TEST-OPS-005、文档收口。
Out of Scope：异步任务、对象存储/磁盘/缓存留存、重复下载 URL、XLSX、新 Migration、审计源数据变更。
按 PRD BR-032、Domain INV-018、OpenAPI 和 Child Spec 实施；Tenant/Community 来自可信身份；仅 ROLE-001；文件响应前提交脱敏导出审计；CSV 最多 10,000 行且绝不部分返回。

## 4. 权威来源

- `docs/02-v1-prd.md`：FR-OPS-009、BR-032、AC-043
- `docs/03-product-design.md`：PAGE-AUDIT-001
- `docs/04-domain-model.md`：INV-009、INV-018
- `docs/05-system-design.md`：§11、§12、§14、§15、§19
- `docs/06-api-contract.yaml`：`exportAuditEvents`
- `docs/08-quality-spec.md`：TEST-OPS-005
- `docs/traceability-matrix.md`、P016 Roadmap、C10 Child Spec

如代码与 Active 文档冲突，暂停相应实施并升级负责人裁决。

## 5. 受影响文件（实施前按源码复核）

- OpenAPI、`packages/api-client/src/generated/`（已更新，生成两次哈希一致）。
- Java `operations` controller/application/repository/mapper 与 `SecurityConfig`（已实现，导出 SQL 显式选择白名单列并限制可信 Tenant/Community）。
- Web `AuditEventPage.vue` 与共享错误码映射（已实现 ROLE-001 入口、当前筛选、加载/失败/下载反馈）。
- Java/前端自动化测试：按 TEST-OPS-005 仍待后续执行，本轮未新增或运行。
- Quality、Traceability、本文、Batch Spec、P016、CURRENT、Index；验收后 CHANGELOG 与计划归档。
- Database/Migration：不适用；无持久化实体。

## 6. 里程碑与顺序

### M0：Review/Coding Readiness 门禁（已通过）

正式六维 Review 已通过；Active 文档、权限/过滤实现边界已核验，无 Blocking；负责人明确授权后进入实施。

### M1：契约与 Client（完成）

完成导出 OpenAPI、生成 Client；Client 连续生成两次，三个生成文件 SHA-256 一致；OpenAPI lint 合法，保留 70 条仓库 warning。

### M2：后端只读检索与导出审计（完成，未跑自动化测试）

使用可信 Tenant/Community 和 ROLE-001；按同一 `asOf` 过滤，单条有序 SQL 最多读取 10,001 行作为上限判断并物化完整合格集；严格映射白名单并做 UTF-8 BOM、CSV escaping 和公式防护。操作 AuditEvent 在任何响应体写出前提交；审计失败返回 500 且零文件字节。确认不产生文件/数据库留存。

### M3：管理端下载体验（完成，负责人验收通过）

审计页复用现有筛选并强制 from/to；展示范围/上限提示；loading 时禁用重复提交；成功下载附件；Problem Details 错误不触发下载。查询/下载缺陷修正后，负责人已确认验收通过。

- 负责人反馈查询时间筛选异常、CSV 无法下载。查询截图显示“至”日期被控件默认成当天 `00:00:00`，会排除所选结束日期白天的事件；同一截图还显示结果筛选为“失败”。此外，列表本地日期时间需转换为带时区时间，CSV 响应需按 Blob 读取。
- 结束日期控件现在默认到当天 `23:59:59.999`，仍可手动调整；列表按这个时刻查询，导出则将含末尾时刻转换成右开 API 上界。日期查询统一序列化为 ISO 8601，导出显式设置 `parseAs: 'blob'`。Web typecheck/lint/build 通过，Nginx 已返回含新结束日默认值的 bundle。负责人于 2026-10-03 明确确认 C10 功能/视觉验收通过。

### M4：质量门禁与收尾（完成）

TEST-OPS-005 已按 Quality Spec 全量执行：新增 `AuditEventCsvEncoderTest`（11 项）与 `AuditEventExportIntegrationTest`（37 项，MockMvc + 真实认证 + 真实 PostgreSQL + 真实审计写入），前端抽取 `auditExport.ts` 并新增 `audit-export.spec.ts`（19 项）。覆盖权限与角色、可信 Tenant/Community 隔离、`from`/`to` 必填与左闭右开、`asOf` 截断、31×24h 边界、10,000 成功与 10,001 为 422 且无部分响应、字段白名单/空值/BOM/转义/公式与前导空白防护、筛选一致、操作审计与摘要脱敏、审计写失败零文件字节、响应头与不落对象存储、重复请求重新审计、前端 loading/成功/400/403/422/500 与错误不触发下载。后端全量 `clean verify` 834/834（786 基线 + 48 新增），0 failure/error/skip，JAR 生成；前端 typecheck/lint/build 与 19 项定向测试通过。负责人已确认功能/视觉验收通过，Phase 6 关闭，C10 归档；下一步按 P016 顺序进入 Phase 7 C05。

## 7. 编码就绪门禁

- 关联需求/设计/领域/API/质量/追踪 Active，版本一致。
- C10 Child Spec 负责人 Review Approved。
- Coding Readiness 无 Blocking；POST 实现形式和 CSV/审计顺序与规范一致。
- Phase 5 已完成（已满足），无跨 Candidate 未解除依赖。
- 明确负责人编码授权。

## 8. 验证与人工验收

自动验证以 `TEST-OPS-005` 为准：角色、Tenant/Community、`from`/`to`/`asOf`、31×24h 边界、10k/10001、字段与公式安全、审计各结果及故障阻断、附件/缓存头/无留存、前端状态。不得把未执行命令记为通过。上述自动化覆盖已于 2026-10-03 全量执行并通过（见 §13 与 `evidence/P016-B02-C10-TEST-OPS-005-evidence.md`）。
人工验收：负责人于 2026-10-03 确认 C10 功能/视觉验收通过；自动化结果不替代人工结论。

## 9. 风险与恢复

- 超过 10k 查询占用资源：单条有界查询避免 count/select 竞态；索引与真实数据规模性能仍需验证。
- HTTP 响应已提交后无法撤回：缓冲上限内 CSV，提交成功审计后再写响应。
- CSV 注入：危险起始值在 CSV quoting 之前前缀单引号；覆盖前导空格/Tab/CR/LF。
- 审计摘要泄漏筛选身份：只记录筛选字段名和范围，禁止筛选 UUID 值及行内容。
- 失败可安全重新请求；每次重新请求是新的已审计尝试。无 DB Migration/文件需回滚。

## 10. 进度

- [x] 2026-10-03：负责人确认 C10 完整规则包；Active 文档、OpenAPI、Quality、Traceability 已传播。
- [x] 2026-10-03：负责人 C10 Child Spec 六维 Review 通过并明确授权编码；修正有界查询方案与 correlationId 实现约定。
- [x] 2026-10-03：修复列表时间时区序列化、结束日期默认时刻和 CSV 响应解析；Web typecheck、lint、production build 通过，Nginx 返回新 bundle。
- [x] 2026-10-03：负责人确认 C10 功能/视觉验收通过。
- [x] 2026-10-03：M4 自动化验证与收尾完成——新增 CSV 编码器 11 项、导出集成 37 项（权限/隔离/时间边界/10k-10001 上限/CSV 安全/审计/响应头）、前端导出 19 项；后端全量 `clean verify` 834/834 0 failure/error/skip、前端 typecheck/lint/build 通过；Phase 6 关闭，C10 归档。

## 11. 发现与意外

- 2026-10-03：旧 handoff 文件指向 C06；当前 Active `docs/CURRENT.md` 与 P016 明确 Phase 6 C10，故以当前仓库事实为准。
- 实施时需复核 Spring MVC 返回流机制，确保审计提交前不发送响应体；如无法保证，必须使用有界内存缓冲。

## 12. 决策日志

- 2026-10-03：负责人确认规则建议包：ROLE-001、可信 Tenant、31×24h、最多 10,000、CSV UTF-8 BOM/字段白名单/公式防护、响应即下即弃、每次已认证导出审计且审计失败不返回文件。POST 为支持筛选 JSON body 与审计写副作用的合同选择。无新增实体或 Migration。
- 2026-10-03：正式 Child Spec Review 通过并获编码授权。审查将 count 后独立取数改为单 SQL `LIMIT 10001`，明确服务端生成 UUID correlationId，消除历史事件并发补写时的行数竞态。
- 2026-10-03：完成 M1–M3 编码；静态门禁通过。Spring MVC 响应采用 `ResponseEntity<byte[]>`，CSV 在内存完整编码并成功追加隔离审计后才作为响应体返回。
- 2026-10-03：修正管理端查询时间的时区序列化与 CSV Blob 解析；浏览器复验由负责人执行。

## 13. 结果与复盘

TEST-OPS-005 自动化验证全绿后，Phase 6 关闭、C10 归档。验证以接口测试为主（MockMvc + 真实认证 + 真实 PostgreSQL + 真实审计写入），视觉与下载体验仍由负责人人工验收，两者不互相替代。

- 覆盖：权限与角色（ROLE-001 成功 / 未登录 401 / 其他角色 403 / 非 ROLE 不写导出审计）、可信 Tenant 与 Community 隔离（含伪造 header 忽略）、`from`/`to` 必填与左闭右开、`asOf` 截断、31×24h 恰好允许与超 1ms 拒绝、10,000 行成功与 10,001 行 422 无部分 CSV、字段白名单与 null 空单元格、UTF-8 BOM、转义、公式与前导空白防护、筛选一致、稳定升序、每次请求恰好一条操作审计且摘要不含筛选 UUID 值与导出内容、查询失败与审计写失败的 500 及零文件字节、`Cache-Control: no-store` 与附件名、不落对象存储、重复请求重新鉴权与审计、前端导出状态。
- 复盘：CSV 编码器与"非 Blob 不下载"门禁抽为纯逻辑后可直接单测，避免了组件挂载与浏览器依赖；`object_id` 为 NOT NULL 列，null 空单元格用例改为覆盖可空列（riskLevel/fromState/toState/correlationId）。
- 遗留：前端全量 `vitest run` 仍有 1 项既有失败（`OwnerImportResultPage` 旧 Token 断言，非本次引入，见 CURRENT 基线）；浏览器视觉与下载体验由负责人验收。

## 14. 修订记录

- 2026-10-03：创建 C10 实施计划，记录规则批准、实现顺序、风险和编码门禁（v0.1.0）。
- 2026-10-03：补入正式 Review 结论、并发有界查询修正、实现文件清单及静态验证结果；测试与负责人验收明确保留待办（v0.2.0）。
- 2026-10-03：记录审计页日期时区与 CSV Blob 解析修正（v0.3.0）。
- 2026-10-03：负责人确认功能/视觉验收通过（v0.4.0）。
- 2026-10-03：完成 TEST-OPS-005 自动化验证（CSV 编码器 11、导出集成 37、前端导出 19）；后端全量 `clean verify` 834/834、前端 typecheck/lint/build 通过；Phase 6 关闭、C10 归档（v0.5.0）。
