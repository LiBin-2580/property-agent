# P017-T09/T10 独立实施审查

- 审查范围：`codex/p017-t041-chat-fix` 工作树中未提交的 P017-T09（财务只读明细）与 P017-T10（运营看板/制度检索）实现。
- 审查方式：Level C 独立只读审查；真实 diff、调用路径、真实 PostgreSQL 定向测试与目录/契约一致性。
- 首轮日期：2026-11-25。
- 结论：首轮 1 Blocking、2 Major、4 Minor；后续差量又发现 Modulith 环（Blocking）与多角色看板审批并集遗漏（Major），均已修复并补测试。**最终差量复核 PASS（Blocking 0 / Major 0）**。

## 首轮 Blocking

**B-1 看板内部路径仍依赖 SecurityContext。** 内部工具调用没有 SecurityContext 时，`PendingApprovalsContributor` 的 `hasVisiblePendingScope()/countVisiblePending()` 返回 false/0，`AuditEventQueryService.listDashboardActivity()` 的域谓词只含 SECURITY，导致待审批误报 0、动态误报“可用但为空”。违反 AC-065 的 null/不可用语义。

修复：
- `ApprovalRequestApplicationService` 增加显式 `hasVisiblePendingScope(roles, operatorId)` / `countVisiblePending(roles, operatorId)`；`PendingApprovalsContributor` 使用 `DashboardContext.roles()/operatorId()`。
- `AuditEventQueryService` 增加 `listDashboardActivity(context, roles, from, asOf)`；`DashboardOperationsService` 对无参路径保留 SecurityContext 角色，对显式路径传入工具角色。
- `StaffDashboardQueryPort` 增加 `operatorId`，实现与 `TenantContext.operatorId()` 核对。
- `FinanceChatIntegrationTest` 新增 ROLE-001 可见 PENDING 审批与 `CUSTOMER_SERVICE` 动态种子，断言 `pendingApprovals>0`、tool `health/activity` 与 `/dashboard/operations` 一致。

## 首轮 Major

**M-1 看板端口缺 operatorId 二次校验。** 已通过端口签名与 `TenantContext` 核对修复。

**M-2 财务端口对收费标准只校验入参 roles。** `listChargeStandards/listHistory` 自身不校验角色。已注入 `InternalAccountQueryService`，端口入口用 `findActiveRolesInScope` 复核当前仍持有 ROLE-001/003；`listBills/listArrears` 的既有角色复核保持不变。

## 首轮 Minor

- Runtime `Property.accepts` 接受纯空白字符串，与 Java `valid()` 不一致：已在 Runtime 拒绝空白字符串，并补 `test_query_loop_p3_p4.py` 断言。
- 调价历史 N+1 实际每个标准 3 条查询、文档写成 10 次：已修正 T09 Spec 风险口径为“最多约 30 次只读查询”，并在 facts 中展示 `historyTruncated`。
- Eval `ROLE_DENIED` 只断言目录可见性：已改为实际跑图并断言 `REJECTED`/零调用；知识零结果断言“0 条”。
- Quality Spec 对“知识命中集合一致 / 动态对比”表述过强：已改为知识复用同一服务保证，真实库测试覆盖 PUBLISHED 白名单；动态已补 `/dashboard/operations` health/类型对比。

## 已核对无问题

- 目录 v6 / 13 工具 / `maxToolSteps=6` / boolean schema：Java 与 Runtime 一致；Java/Runtime digest 均为 `54e6ca90…`，v4/v5/V3/V2/V1 历史摘要可读。
- 财务三工具白名单、账期成对且 ≤31 天、固定 20 条、欠费不含恒 null 状态、调价历史仅已生效代际。
- 知识工具仅 PUBLISHED、仅 `articleId/title/snippet/category`、`total` 为本次返回条数。
- 内部端点 HMAC 服务认证、Runtime-only 调用、ROLE-002 目录拒绝、operatorId 与 TenantContext 一致。
- OpenAPI 五端点与生成 Client 一致。

## 验证证据（修复后）

- Java 定向合计 67/67：`StaffToolCatalogTest` 3/3、`StaffFinanceToolControllerTest` 25/25、`StaffToolEquivalenceGoldenTest` 3/3、`DashboardOperationsTest` 5/5、`DashboardBriefingExportTest` 8/8、`ApprovalIntegrationTest` 20/20、`ModulithStructureTest` 1/1、`StaffBillingQueryPortImplTest` 1/1、`StaffDashboardQueryPortImplTest` 1/1。
- Java 真实库：`FinanceChatIntegrationTest` 全类 61/61（含新增看板审批/动态、同筛选页面等价、知识白名单断言）。
- Python：全量通过（3 项既有隔离库跳过）；一次全量运行出现既有 `test_stop_keeps_already_completed_steps_without_publishing_late_answer[blocked_next_model]` 瞬时失败，单跑通过（与 T04.1 记录一致）；P3/P4 定向 31/31；`ruff`、`mypy` 通过。
- Web：`test:web` 403/403；`typecheck:web`、`lint:web`（0 error）与生产构建通过。
- 契约：`check:openapi` 通过（64 条既有 warning）；Client 生成前后 SHA-256 稳定。

## 差量复核（2026-11-25）

- **Blocking：已关闭。** 原看板角色上下文缺陷经真实库种子断言确认修复；若回退原实现，“审批>0”与“动态类型一致”断言会失败。
- **新增 Major（已修复）**：知识 `snippet` 最长 203 字符、`title` 最长 200 字符，原 `facts._field` 在 >160 时丢弃，导致 canonical 答案丢失摘要。已新增 `_long_field`（title 200 / snippet 203），并补 >160 字符摘要的 Runtime 回归。
- **新增 Minor（已修复）**：
  - OpenAPI `info.version` 同步 1.1.89，`x-revisions` 增 1.1.89，Client 再生成稳定。
  - demo 放行“欠费明细”“欠费账单 N 天以上”，仍对真正未缴账单保留账期澄清。
  - 看板端口补 `findActiveRolesInScope` 的 ROLE-001 复核。
  - 真实库用例显式 seed 账单/欠费/标准、PUBLISHED 与 DRAFT 知识，断言 items 非空、字段键集、草稿不出现。
  - Quality Spec 收窄 T09 为同 `feeType` 筛选；看板补 `arrearsBillCount`/`arrearsAmount`，六项指标一致。
- **最终差量（2026-11-25）发现新 Blocking：Modulith 模块环。** 为补看板 active-role 复核，`operations.application` 直接注入 `identity.api.InternalAccountQueryService`，而 identity 已依赖 `operations.api`，形成 `identity -> operations -> identity` 环。已改为在 `operations.api` 声明 `StaffDashboardRoleEligibilityPort`，由 identity 的 `InternalAccountApplicationService` 实现；`StaffDashboardQueryPortImpl` 仅依赖该端口。`ModulithStructureTest` 1/1 通过，集成/看板/审批定向测试通过。
- 第一轮确认（2026-11-25）：复核者实测 `ModulithStructureTest` 1/1、`BUILD SUCCESS`，确认模块环关闭、原 Blocking 保持关闭、无剩余 Blocking/Major。
- **第二轮差量（2026-11-25）新增 Major：多角色看板审批并集遗漏。** 控制器向看板端口传 `toolRoles(DASHBOARD)`（仅 ROLE-001），而 `/dashboard/summary` 用账号全部角色，导致 001+003/001+002 少计审批。已改为传 `grant.roles()`；目录/端口仍要求 ROLE-001；新增控制器 001+003 转发单测与真实库 `multiRoleManagerDashboardCountsApprovalUnionLikeThePage`（seed 财务/非财务 PENDING，断言 tool == page 且 ≥2）。最终确认（2026-11-25）：M-A 已关闭，未发现新的 Blocking/Major。随后补齐两个残余 Minor 测试缺口：`StaffBillingQueryPortImplTest`/`StaffDashboardQueryPortImplTest` 撤权 403 负向用例、`historyTruncated=true` 的 Runtime 断言。
