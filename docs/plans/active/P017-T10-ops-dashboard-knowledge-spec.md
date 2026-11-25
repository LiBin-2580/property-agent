---
title: P017-T10 运营看板与知识库只读工具（P4）
status: Draft
version: 0.1.0
owner: 李彬
reviewers:
  - 待指定
created_at: 2026-11-25
last_updated: 2026-11-25
plan_id: P017-T10
governing_document: docs/PLANS.md
related_documents:
  - docs/plans/active/P017-T05-ops-readonly-query-spec.md
  - docs/plans/active/P017-T07-role-aware-chat-ui-spec.md
  - docs/02-v1-prd.md
  - docs/04-domain-model.md
  - docs/05-system-design.md
  - docs/06-api-contract.yaml
  - docs/07-ai-agent-spec.md
  - docs/08-quality-spec.md
---

# P017-T10 运营看板与知识库只读工具（P4）

本文件为 Draft 执行 Spec，完成 Review 与实施授权前不驱动编码。目标是为经理（ROLE-001）提供运营概览与制度/知识检索两个只读工具，覆盖"本周运营怎么样""收费标准制度怎么规定"这类高频管理问题。

## 0. 背景与已核实事实

- 运营看板：`GET /api/v1/dashboard/summary` 返回 `pendingWorkItems/overdueWorkOrders/pendingApprovals/activeDisputes/pausedAgents/arrearsSummary/unavailableMetrics`（`DashboardQueryService.getSummary`）。
- 运营动态：`GET /api/v1/dashboard/operations` 返回 `asOf/health/facts/activity`（指标枚举与活动类型），`DashboardOperationsService.getOperations`。
- 角色：Dashboard 路由对 ROLE-001～004 开放；工作对话仅 ROLE-001～003，本 Spec 工具仅给 ROLE-001。
- 知识库：`KnowledgeSearchService.searchPublished(tenantId, keyword, limit≤10)` 仅检索 PUBLISHED 条目，返回 `articleId/title/snippet/category`；旧客服 Agent 的 `knowledge-search` 工具已在用该服务（`AgentToolController`）。
- 知识库页面权限：GET 列表/详情 ROLE-001/002/003；本 Spec 仅将检索工具给 ROLE-001（Phase 2 再评估 ROLE-002/003）。
- 看板 `pausedAgents[].reason` 与 `unavailableMetrics[].message` 为内部运维信息，适合人工页面，不宜直接进入模型或答案。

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
  - 可选 `activity[]`（≤10）：`type`、`occurredAt`。
- 排除：`pausedAgents`（含范围名与原因）、`unavailableMetrics` 的 message/code、任务/工单 ID 与任何人员信息。
- 来源：复用 `DashboardQueryService.getSummary` 与 `DashboardOperationsService.getOperations`，不写新 SQL。

### 2.2 `kb.article.search`

- 角色：仅 ROLE-001（Phase 2 可评估 ROLE-002/003）。
- 入参（closed）：`keyword`（1–50 字符，必填）、`limit`（1–10，默认 5）。
- 返回：`items[]`：`articleId`、`title`、`snippet`、`category`；`total`（本次命中数）。
- 排除：正文全文、草稿/停用条目、`publishedBy`、内部版本号、文档导入信息。
- 来源：复用 `KnowledgeSearchService.searchPublished`，`limit` 服务端封顶 10。
- 答案约束：只能引用返回的标题/摘要；须说明"基于已发布制度条目"，不得扩写未返回内容。

## 3. 防越权与架构

- 新增 Modulith 端口 `operations.api.StaffDashboardQueryPort`（显式 `roles`，仅 ROLE-001）。
- 知识库直接复用 `knowledge.api.KnowledgeSearchService`（已是 `@NamedInterface`），工具层加角色与字段校验。
- 看板指标来自既有聚合查询，受 RLS 与租户上下文保护；不新增跨域读取。
- 写动作（导出、任务接管/重试、知识发布/停用、公告发送）永不注册。

## 4. Lockstep 变更清单

1. `config/staff_tool_catalog.json`：版本升 `staff-query-tools-v5`（若 P2/P3 已发布则顺延），新增两工具。
2. `StaffToolCatalog.java`：`KNOWN`、`closedSchema`（`includeActivity` boolean、`keyword` 长度、`limit` 1–10）、版本与历史 digest（v3/v4 常量）。
3. 新端口与实现；控制器两分支与白名单投影；`automaticTitle` 标题。
4. Runtime：`_TOOL_PATHS`、`_File.version`、`tools` 上限、`facts.py`/`demo.py`/`prompt.py`（说明"指标不可用需如实说明"与"知识仅基于已发布摘要"）。
5. 前端 `toolLabel`/示例（按 T07 机制过滤）。
6. OpenAPI 两路径 + Client；文档传播（PRD/Product/Domain/System/Agent/Quality/Traceability/CURRENT/00-index）。

## 5. 验收标准

正向：
1. ROLE-001 问"今天运营有什么要关注的"→ `ops.dashboard.overview`，返回 health 与指标；不可用指标回答"暂不可用"，不补 0。
2. ROLE-001 问"当前有多少逾期工单和待审批"→ 同上，返回对应计数。
3. ROLE-001 问"制度里关于装修押金怎么规定"→ `kb.article.search`，返回 ≤5 条已发布摘要；无结果时如实说明"未检索到已发布制度"。
4. `limit>10`、`keyword` 超长/为空 → 422/`REJECTED`。

负向：
5. ROLE-002/003 提议两工具 → `TOOL_DENIED`。
6. 参数提交 `tenantId/actorId/role/status` 等未声明字段 → 422/`REJECTED`。
7. 提议导出/接管/知识发布等写动作 → Runtime `REJECTED`，无网络调用。
8. 返回体不含 `pausedAgents`、`unavailableMetrics` 原文、知识正文、`publishedBy`。

兼容与评测：
9. 真实 PostgreSQL：看板工具指标与 `/dashboard/summary` 同账号同快照一致（允许指标不可用语义一致）；知识检索与旧 `knowledge-search` 命中集合一致（同为 PUBLISHED）。
10. 目录 digest 与历史抽屉兼容沿用前序版本口径。
11. 固定 eval：看板/知识各 ≥3 条（正向、零结果、不可用指标）。

## 6. 实施顺序

1. M1 Java 端口/目录/控制器/白名单 + 真实库对照测试。
2. M2 Runtime 目录/事实/提示词 + Python 测试与 eval。
3. M3 前端标签/示例 + 契约与文档。
4. M4 完整门禁、独立 Review、目标环境验收。

## 7. 待决策

| # | 决策 | 建议 |
|---|---|---|
| D1 | 看板是否返回 `pausedAgents` 范围名 | 不返回；只返回 health 与指标，原因留人工页面 |
| D2 | 知识检索是否开放 ROLE-002/003 | Phase 1 仅 ROLE-001；Phase 2 按角色单独评估 |
| D3 | 知识工具是否返回正文 | 仅 snippet；正文全文不进入模型 |
| D4 | 看板 `includeActivity` 是否默认开 | 默认关；模型显式请求时才返回 ≤10 条类型与时间 |

## 8. 风险

- 看板指标为跨域聚合，任何新增维度都可能扩大可见性；本 Spec 只复用既有聚合字段。
- 知识 snippet 可能含制度原文片段，需确认不含个人信息；检索服务已限定 PUBLISHED。
- 知识问答与既有客服 Agent 共用检索服务，需避免工具描述导致模型把"制度检索"当"业务数据查询"。
