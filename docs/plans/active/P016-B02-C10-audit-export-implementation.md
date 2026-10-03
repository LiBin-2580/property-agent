---
title: P016 B02 C10 审计报告导出实施计划
plan_id: P016-B02-C10
status: Active
version: 0.1.0
owner: 李彬
reviewers:
  - 曾旭辉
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
- 当前仍有 C09 未提交实现与文档变更；执行时保留所有无关内容，不重置或覆盖。
- 本计划创建时尚未获得 C10 编码授权，处于 Spec/Coding Readiness 门槛维护阶段。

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

- OpenAPI、`packages/api-client/src/generated/`。
- Java `operations` API/controller/application/service/query adapter；复用审计数据层时避免扩大既有 `listAuditEvents` 权限。
- Web `AuditEventPage.vue` 及 API 组合逻辑。
- Java 查询/CSV/审计集成测试与前端导出测试。
- Quality、Traceability、本文、Batch Spec、P016、CURRENT、Index；验收后 CHANGELOG 与计划归档。
- Database/Migration：不适用；无持久化实体。

## 6. 里程碑与顺序

### M0：Review/Coding Readiness 门禁

负责人审 Child Spec 六维 Review；核验 Active 文档、权限/过滤实现边界与无 Blocking；之后还需明确编码授权。未满足时不编辑业务代码。

### M1：契约与 Client

核对实际 audit API 响应提交机制和 Client 生成命令；稳定 `POST` 请求/响应/问题码/附件头契约；生成 Client 并校验生成结果。

### M2：后端只读检索与导出审计

使用可信 Tenant/Community 和 ROLE-001；按同一 `asOf` 过滤，先 count 判断 10k 上限，完整集稳定排序；严格映射白名单并做 UTF-8 BOM、CSV escaping 和公式防护。操作 AuditEvent 在任何响应体写出前提交；审计失败返回 500 且零文件字节。确认不产生文件/数据库留存。

### M3：管理端下载体验

审计页复用现有筛选并强制 from/to；展示范围/上限提示；loading 时禁用重复提交；成功下载附件；400/401/403/422/500 各自反馈且错误不触发下载。

### M4：质量门禁与收尾

执行 TEST-OPS-005 与项目全部适用门禁；检查权限矩阵、租户隔离、OpenAPI/Client 确定性和 Git diff；修正后再验证。负责人执行功能验收；通过后归档 Child Spec/计划，更新 Traceability、Batch/P016、CURRENT、Index 与 CHANGELOG。Phase 6 关闭后再开始 Phase 7 C05。

## 7. 编码就绪门禁

- 关联需求/设计/领域/API/质量/追踪 Active，版本一致。
- C10 Child Spec 负责人 Review Approved。
- Coding Readiness 无 Blocking；POST 实现形式和 CSV/审计顺序与规范一致。
- Phase 5 已完成（已满足），无跨 Candidate 未解除依赖。
- 明确负责人编码授权。

## 8. 验证与人工验收

自动验证以 `TEST-OPS-005` 为准：角色、Tenant/Community、`from`/`to`/`asOf`、31×24h 边界、10k/10001、字段与公式安全、审计各结果及故障阻断、附件/缓存头/无留存、前端状态。不得把未执行命令记为通过。
人工验收：ROLE-001 输入可见区间并完成一次下载；使用电子表格或文本查看确认字段、BOM、行数与时间边界；尝试超限时确认提示且没有下载文件；其他角色无入口且 API 返回拒绝。

## 9. 风险与恢复

- 超过 10k 查询占用资源：先 count，再受限查询；边界和查询计划在真实数据规模评估。
- HTTP 响应已提交后无法撤回：缓冲上限内 CSV，提交成功审计后再写响应。
- CSV 注入：危险起始值在 CSV quoting 之前前缀单引号；覆盖前导空格/Tab/CR/LF。
- 审计摘要泄漏筛选身份：只记录筛选字段名和范围，禁止筛选 UUID 值及行内容。
- 失败可安全重新请求；每次重新请求是新的已审计尝试。无 DB Migration/文件需回滚。

## 10. 进度

- [x] 2026-10-03：负责人确认 C10 完整规则包；Active 文档、OpenAPI、Quality、Traceability 已传播。
- [x] 2026-10-03：Child Spec 作者六维 Review 和 Readiness 预检完成；Coding Readiness 因负责人 Review 未通过/未完成而 Not Ready。
- [ ] 负责人 C10 Child Spec Review 与编码授权。
- [ ] M1–M4 实施、验证、人工验收。

## 11. 发现与意外

- 2026-10-03：旧 handoff 文件指向 C06；当前 Active `docs/CURRENT.md` 与 P016 明确 Phase 6 C10，故以当前仓库事实为准。
- 实施时需复核 Spring MVC 返回流机制，确保审计提交前不发送响应体；如无法保证，必须使用有界内存缓冲。

## 12. 决策日志

- 2026-10-03：负责人确认规则建议包：ROLE-001、可信 Tenant、31×24h、最多 10,000、CSV UTF-8 BOM/字段白名单/公式防护、响应即下即弃、每次已认证导出审计且审计失败不返回文件。POST 为支持筛选 JSON body 与审计写副作用的合同选择。无新增实体或 Migration。

## 13. 结果与复盘

待实施与负责人验收后补充。

## 14. 修订记录

- 2026-10-03：创建 C10 实施计划，记录规则批准、实现顺序、风险和编码门禁（v0.1.0）。