---
title: P016-B02-C03 内部账号变更审计实施计划
plan_id: P016-B02-C03
status: Archived
version: 1.0.0
owner: 项目负责人
reviewers:
  - 纵向业务负责人
last_updated: 2026-10-02
source_of_truth_for:
  - C03 编码获批后的执行顺序、文件范围和验证记录
related_documents:
  - docs/plans/completed/P016-admin-api-implementation-roadmap.md
  - docs/02-v1-prd.md
  - docs/03-product-design.md
  - docs/04-domain-model.md
  - docs/05-system-design.md
  - docs/06-api-contract.yaml
  - docs/08-quality-spec.md
  - docs/traceability-matrix.md
  - tasks/completed/P016-B02-C03-internal-account-audit.md
---

# P016-B02-C03 内部账号变更审计实施计划

## 当前门槛

C03 Child Spec 已由负责人通过 Review；2026-10-02 正式 Coding Readiness 已核对并通过，实施与自动门禁完成。负责人于 2026-10-02 明确确认 C03 验收通过，C03 已关闭并归档；按路线图转入 C06 解阻，B02 仍未关闭。

## 目标与边界

- 为既有内部账号创建、资料/角色更新、实际启用/停用、管理员重置密码和本人改密补充可检索 AuditEvent。
- 成功变更及适用的 Session 撤销与 `IDENTITY` AuditEvent 同事务；已认证权限拒绝和对象级隐藏拒绝用独立事务写 `SECURITY/REJECTED`。
- 严格使用 C03 Child Spec 与 AC-040/TEST-IDN-005 的动作名、脱敏白名单、HTTP、失败和 no-op 规则。
- 不改账号权限或状态规则，不增加 API、Schema、Migration、生产依赖或生成 Client；只接通既有 AccountList“权限变更记录”占位卡片，不新增页面/导航；不回填历史事件。

## 执行步骤（仅在获批后）

1. **再次核对实现边界：** 检查 `InternalAccountApplicationService` 各写方法、`InternalAccountPrincipal`、`SessionManager`、`AuditEventService` 事务代理/RLS 上下文、`SecurityConfig` 已认证 ROLE 拒绝路径。确认 handler 可取得可信 Tenant/Community 与 actor；事件失败必须产生 HTTP 500，不能泄露目标存在性。
2. **成功事件：** 在 `InternalAccountApplicationService` 的既有写事务中直接调用 `AuditEventService.append`；动作按 C03 Spec 固定。创建/资料更新记录字段名，角色更新记录角色代码差量，状态变化记录 from/to；密码与 Session 信息均不进事件。enable/disable no-op 不追加事件。
3. **拒绝事件：** 对账号变更 API 已认证 ROLE 拒绝与应用层对象隐藏拒绝，按 Spec 调用 `appendIsolated` 写独立的 `SECURITY/REJECTED` 事件；HTTP 404 隐藏语义保持不变，普通输入校验/旧密码/版本冲突不记录失败事件。
4. **账号历史前端：** 复用 `listAuditEvents` 对六个成功 action 分别按选中账号查询，稳定合并/排序后展示最多 4 条；任一查询失败整体 unavailable；保留 context 隐藏、空/错/重试和账号切换防串。
5. **回归测试：** 扩展 `IdentityIntegrationTest`、`SecurityIsolationIntegrationTest`、`AuditIntegrationTest` 与现有账号历史 Web 测试覆盖 TEST-IDN-005 的操作矩阵、审计故障回滚/拒绝失败、Tenant/Community、角色裁剪、脱敏与前端状态。
6. **Review 与进度传播：** 检查完整 diff、契约 lint（只改 operation 描述，无生成 Client 变化）、相关 Java/Web 门禁和 Coding Spec；按真实结果更新 C03、B02、P016、CURRENT、Traceability/Quality，未达到负责人验收不得关闭 Candidate 或 B02。

## 预期文件范围

- Backend：`apps/server/src/main/java/com/propertyagent/server/identity/application/InternalAccountApplicationService.java`、`apps/server/src/main/java/com/propertyagent/server/identity/session/InternalSessionManager.java`、`apps/server/src/main/java/com/propertyagent/server/identity/security/InternalAccountAccessDeniedHandler.java`、`apps/server/src/main/java/com/propertyagent/server/config/SecurityConfig.java`。窄范围 handler 留在 identity 模块，通过 Spring 通用 `AccessDeniedHandler` 注入全局链，保持 Modulith 边界；账号审计与 Session 撤销同事务；复用 `operations.api.AuditEventService` 与 `OperationsEvent`，不改审计查询 API或 owner-account 会话路径。
- Frontend：`apps/web/src/admin/accounts/AccountList.vue`，复用 `listAuditEvents` Client，不改 API Client 产物。
- 测试：`apps/server/src/test/java/com/propertyagent/server/identity/IdentityIntegrationTest.java`、`apps/server/src/test/java/com/propertyagent/server/security/SecurityIsolationIntegrationTest.java`、`apps/server/src/test/java/com/propertyagent/server/operations/AuditIntegrationTest.java` 与 `apps/web/src/__tests__/account-list-login-history.spec.ts`；若现有测试夹具不适配，再在实施前登记最小新增测试文件。
- 已完成的需求、契约与质量文档传播见 C03 Child Spec；实施阶段只按实际偏差修订，不重复扩范围。

## 验证与完成条件

- 依据 Active System Design §17 的仓库门禁和 C03 Child Spec/Quality TEST-IDN-005 执行；当前计划不自行设定新命令。
- 成功写与 AuditEvent 具备事务原子性；拒绝事件使用独立事务，审计不可用时明确失败。
- 所有事件域、actor/subject/object、action/result、状态及 context 符合 AC-040；不存在密码、hash、Session ID、手机号/显示名原值或完整请求体泄露。
- Tenant/Community 隔离、既有 API 错误码、ROLE-001 限权、SECURITY 本人可见和 AuditEvent append-only 均回归通过。
- 最终由负责人完成功能验收；此项与自动化门禁分别记录。达到验收条件后才关闭 C03，并允许 Phase 4 按序推进 C06。

## 实施发现（2026-10-02）

首次全量 `clean verify` 暴露 AC-040 事务问题：审计写入失败后账号状态回滚，但目标登录 Session 已撤销。核实 `spring-session-jdbc` 4.1 默认使用 `PROPAGATION_REQUIRES_NEW`，所以 repository 的 `deleteById` 会独立提交。为落实已批准的“账号写入、Session 撤销和成功 AuditEvent 同事务”，内部账号变更改走 `InternalSessionManager` 的事务内 JDBC 删除方法；两方法要求调用方已有事务。owner-account 会话路径保留原行为。修复后身份专项及全量门禁通过。

## 自动验证完成记录（2026-10-02）

- Java 全量 `clean verify`：776/776，0 failure/error/skip，JAR 生成；关键回归含 `IdentityIntegrationTest` 15/15、`SecurityIsolationIntegrationTest` 15/15、`AuditIntegrationTest` 34/34、`ModulithStructureTest` 1/1、`WorkOrderIntegrationTest` 40/40。
- Web：32 个测试文件 194/194；typecheck、lint、build 通过。
- 负责人于 2026-10-02 明确确认 C03 验收通过；C03 关闭。C06 仍 Not Ready，须先完成产品规则确认与 Active 文档传播；B02 仍未关闭。
- 验证证据：`evidence/P016-B02-C03-evidence.md`（本地忽略文件，不提交）。
