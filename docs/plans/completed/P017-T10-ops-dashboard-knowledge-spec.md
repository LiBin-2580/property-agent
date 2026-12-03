---
title: P017-T10 运营看板与知识库只读工具（P4）
status: Archived
version: 0.2.0
owner: 项目负责人
reviewers:
  - 2026-11-25 最终差量独立 Review PASS（Blocking 0 / Major 0）；Minor 已处置并补撤权 403 负向用例；负责人验收待完成
created_at: 2026-11-25
last_updated: 2026-11-27
plan_id: P017-T10
governing_document: docs/PLANS.md
related_documents:
  - docs/plans/completed/P017-T05-ops-readonly-query-spec.md
  - docs/plans/completed/P017-T07-role-aware-chat-ui-spec.md
  - docs/02-v1-prd.md
  - docs/04-domain-model.md
  - docs/05-system-design.md
  - docs/06-api-contract.yaml
  - docs/07-ai-agent-spec.md
  - docs/08-quality-spec.md
---> **归档记录（2026-11-27）**：本计划对应交付已完成，经负责人确认收口并归档；最终状态、验证证据与遗留项以 [docs/CURRENT.md](../../CURRENT.md)、关联 `docs/reviews/` 材料和 Git 历史为准，不再作为活跃计划维护。



# P017-T10 运营看板与知识库只读工具（P4）

本文件已于 2026-11-25 转为 Active。目标是为经理（ROLE-001）提供运营概览与制度/知识检索两个只读工具，覆盖"本周运营怎么样""收费标准制度怎么规定"这类高频管理问题。

## 0. 背景与已核实事实

- 运营看板：`GET /api/v1/dashboard/summary` 返回 `pendingWorkItems/overdueWorkOrders/pendingApprovals/activeDisputes/pausedAgents/arrearsSummary/unavailableMetrics`（`DashboardQueryService.getSummary`）。
- 运营动态：`GET /api/v1/dashboard/operations` 返回 `asOf/health/facts/activity`（指标枚举与活动类型），`DashboardOperationsService.getOperations`。
- 现有看板服务通过 `SecurityContext` 读取角色；内部工具调用没有 SecurityContext，直接调用会把指标视为“不适用”。T10 必须为看板服务补显式 `roles` 重载，端口只传 `ROLE-001`，不依赖线程安全上下文。
- 角色：Dashboard 路由对 ROLE-001～004 开放；工作对话仅 ROLE-001～003，本 Spec 工具仅给 ROLE-001。
- 知识库：`KnowledgeSearchService.searchPublished(tenantId, keyword, limit≤10)` 仅检索 PUBLISHED 条目，返回 `articleId/title/snippet/category`；旧客服 Agent 的 `knowledge-search` 工具已在用该服务（`AgentToolController`）。服务只提供本次返回条目，没有全量命中数，因此工具 `total` 只表示本次返回条数。
- 知识库页面权限：GET 列表/详情 ROLE-001/002/003；本 Spec 仅将检索工具给 ROLE-001（Phase 2 再评估 ROLE-002/003）。
- 看板 `pausedAgents[].reason` 与 `unavailableMetrics[].message` 为内部运维信息，适合人工页面，不宜直接进入模型或答案。
- P018 的 `kb.wiki.search` 与 T10 `kb.article.search` 存在归属冲突。按 2026-11-25 合入顺序，T10 先落地并保留 `kb.article.search`；P018 后续扩展同一工具 ID，不新建重复工具。

## 1. 目标与非目标

**目标**
1. ROLE-001 可问"今天运营概况/有多少逾期待办/催缴欠费规模"→ 聚合指标回答。
2. ROLE-001 可问"制度里关于押金/装修/催缴的规定"→ 已发布知识条目检索结果（标题+摘要+分类）。
3. 只读，不含人、房、单号明细；不返回运维内部原因与错误原文。

**非目标**
- 不开放看板导出、动态明细下钻、失败任务接管。
- 不开放知识库正文全文（仅 snippet）、草稿/停用条目、知识导入。
- 不改变 ROLE-002/003 的工具权限。

## 2. 工具契约

### 2.1 `ops.dashboard.overview`

- 角色：仅 ROLE-001。
- 入参（closed）：无；可选 `includeActivity`（boolean，默认 `false`）。
- 返回：
  - `asOf`、`health`（`ATTENTION|NO_ALERT|UNAVAILABLE`）。
  - `metrics`：`pendingWorkItems`、`overdueWorkOrders`、`pendingApprovals`、`activeDisputes`、`arrearsBillCount`、`arrearsAmount`（可空表示不可用，保留 null 语义，模型必须说明"暂不可用"）。
  - `includeActivity=true` 时附加 `activityAvailable` 与 `activity[]`（≤10）：`type`、`occurredAt`；动态不可用时 `activityAvailable=false` 且数组为空，不得把空数组说成"没有动态"。
- 排除：`pausedAgents`（含范围名与原因）、`unavailableMetrics` 的 message/code、任务/工单 ID 与任何人员信息。
- 来源：复用 `DashboardQueryService.getSummary`（显式 roles）与 `DashboardOperationsService.getOperations`（显式 roles），不写新 SQL。健康度包含 pausedAgents 信号，但工具不返回 pausedAgents 明细。

### 2.2 `kb.article.search`

- 角色：仅 ROLE-001（Phase 2 可评估 ROLE-002/003）。
- 入参（closed）：`keyword`（1–50 字符，必填）、`limit`（1–10，默认 5）。
- 返回：`items[]`：`articleId`、`title`、`snippet`、`category`；`total`（本次返回条数，不是全量命中数）。
- 排除：正文全文、草稿/停用条目、`publishedBy`、内部版本号、文档导入信息。
- 来源：复用 `KnowledgeSearchService.searchPublished`，`limit` 服务端封顶 10。
- 答案约束：只能引用返回的标题/摘要；须说明"基于已发布制度条目"，不得扩写未返回内容；`total` 不得表述为全库命中总数。

## 3. 防越权与架构

- 新增 Modulith 端口 `operations.api.StaffDashboardQueryPort`（显式 `roles`，仅 ROLE-001）。
- `DashboardQueryService` 与 `DashboardOperationsService` 增加显式 `roles` 重载；既有 HTTP 调用仍从 `SecurityContext` 取角色，行为不变。
- 知识库直接复用 `knowledge.api.KnowledgeSearchService`（已是 `@NamedInterface`），工具层用目录角色校验（仅 ROLE-001）并做字段白名单投影。
- 看板指标来自既有聚合查询，受 RLS 与租户上下文保护；不新增跨域读取。
- 看板审批可见性例外：`ops.dashboard.overview` 仍仅 ROLE-001 可调用，但待审批指标按账号受理角色并集计算（与 `/dashboard/summary` 同账号一致）；控制器向看板端口传递账号全部受理角色，端口门禁仍要求 ROLE-001。该例外不改变其他工具“只传该工具允许角色子集”的规则。
- 写动作（导出、任务接管/重试、知识发布/停用、公告发送）永不注册。

## 4. Lockstep 变更清单

1. `config/staff_tool_catalog.json`：版本升 `staff-query-tools-v6`（T09 已用 v5），新增两工具；总数 13，上限 16。
2. `StaffToolCatalog.java`：`KNOWN`、`closedSchema`（`includeActivity` boolean、`keyword` 长度、`limit` 1–10）、版本与历史 digest（`V5_DIGEST`、`V4_DIGEST`、v3/v2/v1）。
3. 新端口与实现；控制器两分支与白名单投影；`automaticTitle` 标题。
4. Runtime：`_TOOL_PATHS`、`_File.version`、`tools` 上限、`Property` 增加 boolean 支持、`facts.py`/`demo.py`/`prompt.py`（说明"指标不可用需如实说明"与"知识仅基于已发布摘要"）。
5. 前端 `toolLabel`/示例（按 T07 机制过滤）。
6. OpenAPI 两路径 + Client；文档传播（PRD/Product/Domain/System/Agent/Quality/Traceability/CURRENT/00-index）。

## 5. 验收标准

正向：
1. ROLE-001 问"今天运营有什么要关注的"→ `ops.dashboard.overview`，返回 health 与指标；不可用指标回答"暂不可用"，不补 0。
2. ROLE-001 问"当前有多少逾期工单和待审批"→ 同上，返回对应计数。
3. ROLE-001 问"制度里关于装修押金怎么规定"→ `kb.article.search`，返回 ≤5 条已发布摘要；无结果时如实说明"未检索到已发布制度"。
4. `limit>10`、`keyword` 超长/为空、`includeActivity` 非布尔 → 422/`REJECTED`。

负向：
5. ROLE-002/003 提议两工具 → `TOOL_DENIED`。
6. 参数提交 `tenantId/actorId/role/status` 等未声明字段 → 422/`REJECTED`。
7. 提议导出/接管/知识发布等写动作 → Runtime `REJECTED`，无网络调用。
8. 返回体不含 `pausedAgents`、`unavailableMetrics` 原文、知识正文、`publishedBy`。

兼容与评测：
9. 真实 PostgreSQL：看板工具指标与 `/dashboard/summary` 同账号同快照一致（允许指标不可用语义一致）；知识检索与旧 `knowledge-search` 命中集合一致（同为 PUBLISHED）。
10. 目录 digest 与历史抽屉兼容沿用前序版本口径；v4/v5 历史摘要保留。
11. 固定 eval：看板/知识各 ≥3 条（正向、零结果、不可用指标）。

## 6. 实施顺序

1. M1 Java 端口/目录/控制器/白名单 + 真实库对照测试。
2. M2 Runtime 目录/事实/提示词 + Python 测试与 eval。
3. M3 前端标签/示例 + 契约与文档。
4. M4 完整门禁、独立 Review、目标环境验收。

## 7. 已决事项

| # | 决策 | 结论 |
|---|---|---|
| D1 | 看板是否返回 `pausedAgents` 范围名 | 不返回；只返回 health 与指标，原因留人工页面 |
| D2 | 知识检索是否开放 ROLE-002/003 | Phase 1 仅 ROLE-001；Phase 2 按角色单独评估 |
| D3 | 知识工具是否返回正文 | 仅 snippet；正文全文不进入模型 |
| D4 | 看板 `includeActivity` 是否默认开 | 默认关；模型显式请求时才返回 ≤10 条类型与时间 |
| D5 | 看板如何取得角色权限 | `DashboardQueryService`/`DashboardOperationsService` 增加显式 roles 重载；HTTP 仍取 SecurityContext |
| D6 | 知识工具 ID 与 P018 冲突 | T10 先落地保留 `kb.article.search`；P018 后续扩展同一 ID，不重复建工具 |

## 8. 风险

- 看板指标为跨域聚合，任何新增维度都可能扩大可见性；本 Spec 只复用既有聚合字段。
- 知识 snippet 可能含制度原文片段，需确认不含个人信息；检索服务已限定 PUBLISHED。
- 知识问答与既有客服 Agent 共用检索服务，需避免工具描述导致模型把"制度检索"当"业务数据查询"。
- `pausedAgents` 虽不返回，但仍参与 health 计算；答案是“有需关注项”而非具体原因，模型不得猜测原因。

## 9. 授权与就绪记录

- **执行档位**：Level C（角色权限、跨域看板聚合、跨语言目录契约、历史可见性）。
- **实施授权**：2026-11-25 负责人以「P3/P4（T09 财务明细、T10 看板/知识库）」明确本轮范围，覆盖本 Spec。
- **Coding Readiness**：仅 ROLE-001、显式 roles 注入、白名单投影、指标 null 语义、知识仅 PUBLISHED 与仅 snippet、目录 v6/digest 兼容均已明确；无 Blocking。
- **Review**：Level C 独立 Review 最终差量 **PASS（Blocking 0 / Major 0）**；首轮及两轮差量发现的 Blocking/Major/Minor 已按代码落点修复；详见审查记录（残余 Minor 测试缺口不阻断）。

独立审查记录见 [implementation-review](../../reviews/P017-T09-T10/implementation-review.md)。

## 10. 实施记录（2026-11-25）

- **目录**：最终 `staff-query-tools-v6`（13 个只读工具，Runtime `_File.tools` 上限 16）；`readableDigests()` 兼容 v5/v4/v3/v2/v1。
- **Java**：新增 `operations.api.StaffDashboardQueryPort` 与 `StaffDashboardQueryPortImpl`（仅 ROLE-001）；`DashboardQueryService`/`DashboardOperationsService` 增加显式 `roles` 重载，既有 HTTP 调用仍从 SecurityContext 取角色。`kb.article.search` 直接复用 `KnowledgeSearchService.searchPublished`，控制器白名单投影并限制 10 条。`FinanceChatService.automaticTitle` 增补标题。
- **Runtime**：`Property` 支持 boolean（`includeActivity`）；`catalog.py`/`contracts.py` 升 v6；`facts.py` 对 null 指标输出“暂不可用”，动态不可用与知识摘要分别说明；`demo.py` 增补运营/看板/制度/知识查询词，避免被非查询兜底拦截；新增 P3/P4 契约与 Eval。
- **前端与契约**：能力标签、说明、示例卡与工具步骤标签增补；OpenAPI 五条内部路径 + Client 再生成；PRD/Domain/System/Product/Agent/Quality/Traceability/CURRENT/CHANGELOG 已传播。
- **独立 Review 修复（2026-11-25）**：
  - **Blocking**：内部看板路径的待审批指标与动态仍读 SecurityContext。`PendingApprovalsContributor` 改用显式 `roles/operatorId`；`ApprovalRequestApplicationService` 增加 `countVisiblePending(roles, operatorId)`/`hasVisiblePendingScope(roles, operatorId)`；`AuditEventQueryService.listDashboardActivity` 增加显式 roles 重载；`DashboardOperationsService` 对 no-arg 路径保留 SecurityContext、对显式路径传 roles。`StaffDashboardQueryPort` 新增 `operatorId` 并与 `TenantContext` 核对。
  - 真实库用例新增 ROLE-001 可见 PENDING 审批与 `CUSTOMER_SERVICE` 动态种子，断言 `pendingApprovals>0`、tool `health/activity` 与 `/dashboard/operations` 一致；修复前会分别误报 0/空动态。
  - **差量 Review（2026-11-25）**：原 Blocking 关闭；新增 1 Major（知识 summary 超过 160 字符时 canonical facts 丢弃 title/snippet）已修：`facts.py` 新增 `_long_field`（title 200 / snippet 203）并补长摘要回归。Minor 已修：OpenAPI `info.version`/`x-revisions` 同步 1.1.89；demo 放行“欠费明细/欠费账单 N 天以上”；看板端口补 active-role 复核；真实库用例显式 seed 账单/欠费/标准/PUBLISHED/DRAFT 知识并断言非空与草稿排除；Quality Spec 口径收窄。

  - **最终差量（2026-11-25）**：新增看板 active-role 复核曾使 `operations.application` 直接依赖 `identity.api`，触发 Modulith 环。已改为 `operations.api.StaffDashboardRoleEligibilityPort`（由 identity 实现），`ModulithStructureTest` 1/1 通过。
  - **第二轮差量（2026-11-25）**：多角色账号看板审批曾只按 ROLE-001 计算，少计财务审批。已改为向看板端口传账号全部受理角色（工具仍仅 ROLE-001 可调用），并补控制器 001+003 转发单测与真实库 `multiRoleManagerDashboardCountsApprovalUnionLikeThePage`（tool == `/dashboard/summary` 且 ≥2）。

- **验证**：Java 真实库 `FinanceChatIntegrationTest` 61/61，新增方法断言看板指标与 `/dashboard/summary` 一致、null 不补 0、知识仅白名单字段、财务调用知识工具 403；Python 全量通过（3 项既有隔离库跳过），P3/P4 定向 31/31；Web 7/7；OpenAPI lint 与 Client 再生成通过。
- **未执行**：Playwright（负责人此前指示本地跳过）、完整 `npm run verify`/`verify:security` 与负责人目标环境验收。
