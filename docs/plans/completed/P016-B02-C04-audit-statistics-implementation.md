---
title: P016-B02-C04 审计统计实施计划
status: Archived
version: 0.4.0
owner: 项目负责人
reviewers:
  - 纵向业务负责人
last_updated: 2026-10-02
last_reviewed: 2026-09-30
source_of_truth_for:
  - C04 审计趋势与疑似异常登录账号统计的实施顺序、验证和进度
related_documents:
  - docs/plans/completed/P016-admin-api-implementation-roadmap.md
  - tasks/completed/P016-B02-C04-audit-anomaly-statistics.md
  - docs/02-v1-prd.md
  - docs/03-product-design.md
  - docs/06-api-contract.yaml
  - docs/08-quality-spec.md
  - docs/traceability-matrix.md
  - docs/CURRENT.md
---

# P016-B02-C04 审计统计实施计划

## 1. 目标与最终结果

实现 `getAuditEventStatistics`，在审计页展示全量六个月审计事件趋势和只读的疑似异常登录账号数。统计只能由 ROLE-001 查看，Tenant/Community 范围来自可信上下文；不返回账号身份、不产生写副作用。

## 2. 当前工作区状态

- 2026-09-30：负责人已批准 C04 Child Spec Review；C04 为 Design Ready。
- 负责人已授权推进 C04；本轮完成编码就绪核查后实施。
- 2026-10-02：负责人确认 C04 验收通过；实施、自动验证和人工验收完成，本计划归档。
- 工作区已有此前 B02 规则确认产生的 Active 文档未提交修改；实施时保护这些修改，只编辑本计划列出的 C04 相关文件。
- C04 已验收关闭。C07 是 Phase 3 下一项，仍须单独核查 Coding Ready 并完成负责人 Spec Review；本轮未授权 C07 编码。C08 当前版本延期。

## 3. 范围与排除项

**范围：** 生成 OpenAPI Client；在 Operations 审计查询中实现聚合查询和 ROLE-001 服务端授权；在审计页接入统计展示、加载/失败状态；增加 PostgreSQL 集成测试与 Web 测试；运行契约、Java、Web 及适用全量门禁。

**排除：** 新增 Migration/索引（除非真实查询验证发现现有索引不足，此时停止并另行评审）；返回账号明细、风险评级、冻结、通知、处置状态、写审计事件或改变审计列表筛选/分页。

## 4. 权威事实与约束

- Active 业务事实：PRD `FR-OPS-007/AC-038`、Product Design `PAGE-AUDIT-001`、OpenAPI `getAuditEventStatistics`、Quality `TEST-OPS-003`、Traceability `FR-OPS-007`。
- 共用服务端 `asOf`；六个月 Shanghai 月桶使用 `[窗口起点, asOf)`；疑似异常窗口使用 `[asOf - 30×24h, asOf)`。
- 异常账号需有至少五条匹配登录失败事件，且存在任意五条发生在不超过十分钟内；未知 `actorId=null` 排除，同账号只计一次。
- 聚合任一失败时整体返回错误；前端显示 unavailable，不能显示 0 或部分旧结果。
- 不改审计只追加约束、租户权限、角色矩阵或数据库结构。

## 5. 目标文件

- 契约生成产物：`packages/api-client/src/generated/sdk.gen.ts`、`packages/api-client/src/generated/types.gen.ts`。
- Java：Operations `AuditEventController`、`AuditEventQueryService`、`AuditEventRepository`、`AuditEventRepositoryImpl`、`AuditEventMapper`；新增统计响应 DTO。
- Web：`apps/web/src/admin/audit/AuditEventPage.vue`。
- 测试：新增 `AuditEventStatisticsIntegrationTest`；更新 `AuditEventQueryIntegrationTest`、`apps/web/src/__tests__/audit-page.spec.ts`。
- 文档：本计划、C04 Child Spec、B02 主 Spec、P016 Roadmap、`docs/CURRENT.md`；仅在实现事实影响映射时更新 Traceability / Quality。

## 6. 实施顺序与里程碑

1. **编码就绪核查：** 确认 Active 事实、Review 批准、权限、边界、测试与追踪覆盖，无未决业务 Blocking；核对当前实现文件、SQL/RLS、索引和生成命令。通过后将 C04 记为 Coding Ready。
2. **契约 Client：** 复核 Active OpenAPI operation 与 schema，运行既有生成命令并检查一致性。
3. **Backend：** 增加 ROLE-001 聚合端点、Tenant/Community 限定查询和响应 DTO；先增加失败测试，再实现查询；不得新增 Schema。
4. **Frontend：** 使用生成 Client 接入统计区域，处理 loading、success、empty 与 unavailable；保持指标与列表分页/筛选分离，不显示账号身份或处置入口。
5. **验证：** 覆盖 TEST-OPS-003；运行相关集成/Web 测试、OpenAPI/Client 检查、Web typecheck/lint/build、Java 全量门禁及项目适用检查；检查 diff、权限与视觉状态。
6. **收口：** 更新 C04 Spec、B02、P016、CURRENT 和本计划的真实进度，记录人工验收项。只有 C04 完成验收后才允许评估 C07。

## 7. Coding Ready 门禁

编码就绪：**Ready**（2026-09-30）。

- Active 事实：PRD、Product Design、System Design、OpenAPI、Quality、Traceability 均为 Active，FR-OPS-007/AC-038/TEST-OPS-003 与 Spec 一致。
- Review 与范围：负责人已批准 C04 Review；角色、边界、失败/空值、副作用和验收均明确，无未解决业务 Blocking。
- 实际实现核查：审计事件由 Operations 模块持有；V23 已有 Tenant/Community FORCE RLS 与 Tenant-Time/Action/Actor 索引；当前查询端点缺少统计聚合，前端统计仍基于分页数据。
- 影响与执行：契约 operation/schema 已 Active；生成 Client、ROLE-001 服务端聚合、Web 接线和统计测试均有明确路径；无 Migration/Agent/状态机改动；P016 Phase 3 当前项为 C04。
- ExecPlan：本计划已创建，满足跨契约、Backend、Frontend、测试且预计超过半天的任务跟踪要求。
- 阻塞项：无。实施中若查询计划证明现有索引不足或发现稳定文档冲突，停止该部分并记录 Blocker。

## 8. 验证与人工验收

- API/集成：六个月桶、上海时间边界、共同 `asOf`、三十日窗口、五次阈值、十分钟等值与超界、滑动窗口、账号去重、未知账号排除、ROLE-001 allowlist、其他角色 403、Tenant/Community 隔离、零值、聚合整体失败及不写副作用。
- Web：加载、成功、空桶、统计失败 unavailable；列表翻页/筛选不得改变聚合数据；不显示账号名/ID、冻结/通知/处置入口。
- 人工：以 ROLE-001 样本核对六个月趋势和异常计数、当前月提示及错误状态；以其他管理角色验证 403。演示/常驻数据不得被测试写入。

## 9. 风险与恢复

- 查询应使用已有 Tenant/Community RLS 和索引。若 `EXPLAIN` 或集成负载证据显示现有索引不足，停止索引实现，另建 Spec/Decision 后再继续。
- 聚合接口失败必须整体失败；恢复后由页面重新获取完整统计，不拼接缓存与新结果。
- 不执行数据写入或 Migration；若意外触碰数据库结构，回退该改动并停止。

## 10. 进度

- [x] 编码就绪核查并记录 Coding Ready 结论。
- [x] OpenAPI Client 生成；OpenAPI lint 通过；重复生成前后哈希一致。`check:client` 因其与 HEAD 比较发现预期生成差异而非零，已记录。
- [x] Backend 统计端点和集成测试：统计专项 6/6。
- [x] Web 接线与状态测试：全量 31 个测试文件、188/188。
- [x] Java 全量 `clean verify`、Web typecheck/lint/build 与 OpenAPI 检查（具体汇总见本计划 §13）。
- [x] 负责人于 2026-10-02 确认 C04 功能/视觉验收通过；C04 关闭。
- [x] 同步实施进度至 Child Spec、B02、P016、CURRENT；C07 暂不进入。

## 11. 发现与意外

- 2026-09-30：`SecurityConfig` 对 `/api/v1/audit-events/**` 的 GET 允许管理角色通用访问；C04 必须在统计 service/endpoint 加 ROLE-001 服务端限制，不能依赖路由或 UI 隐藏。
- 2026-09-30：V23 已有 Tenant/Community FORCE RLS、Tenant-Time、Tenant-Action-Time、Tenant-Actor-Time 索引；本任务不预设需要 Migration。

## 12. 决策日志

- 2026-09-30：按负责人批准的 C04 Spec 实施；无新业务口径、角色或 Schema 决策。

## 13. 结果与复盘

实现、自动化验证与负责人验收均已完成；C04 关闭，B02 继续进行。

- Backend：新增 `GET /api/v1/audit-events/statistics`，服务端强制 ROLE-001，Tenant/Community 使用认证上下文；复用 audit_event，无 Migration。
- Frontend：统计与列表筛选分页独立，展示加载、成功、零值和 unavailable/retry；错误提示使用 Design System `--color-danger-text`。
- 测试：Java 全量 `clean verify` 766/766，0 failure/error/skip，JAR 生成；统计专项 6/6。Web 31 个测试文件、188/188；typecheck、lint、build 通过；OpenAPI lint 通过（71 条既有 warning）；Client 重复生成前后哈希一致。`check:client` 因生成文件相对 HEAD 有预期差异退出非零，不代表生成漂移。
- Database：无 Schema / Migration 变化；复用既有 RLS 和索引。测试库迁移到 V27。
- 人工验收：负责人于 2026-10-02 明确确认 C04 验收通过。具体现场账号与样本明细未在本轮确认消息中逐项记录。

## 14. 修订记录

- 2026-09-30：创建计划并完成编码就绪核查；C04 Coding Ready，负责人授权实施（v0.2.0）。
- 2026-09-30：完成 C04 契约 Client、只读聚合 API、ROLE-001 服务端授权、审计页接线与自动化测试；Java 全量 `clean verify` 766/766，Web 188/188，typecheck/lint/build/OpenAPI lint 通过；负责人功能/视觉验收待执行（v0.3.0）。
- 2026-10-02：负责人确认 C04 验收通过，关闭实施计划并归档至 `docs/plans/completed/`；C07 仅解除前置依赖，仍待单项 Coding Ready 核查与负责人 Review（v0.4.0）。
