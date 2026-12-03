---
title: P017-T08 ROLE-002 只读工具（工单概况与会话统计）（P2）
status: Archived
version: 1.0.3
owner: 项目负责人
reviewers:
  - 九轮差量独立审查（2026-11-25）PASS；负责人目标环境验收待项目负责人
created_at: 2026-11-25
last_updated: 2026-11-27
plan_id: P017-T08
governing_document: docs/PLANS.md
related_documents:
  - docs/plans/completed/P017-T06-audit-exception-readonly-spec.md
  - docs/plans/completed/P017-T07-role-aware-chat-ui-spec.md
  - docs/02-v1-prd.md
  - docs/04-domain-model.md
  - docs/05-system-design.md
  - docs/06-api-contract.yaml
  - docs/07-ai-agent-spec.md
  - docs/08-quality-spec.md
---> **归档记录（2026-11-27）**：本计划对应交付已完成，经负责人确认收口并归档；最终状态、验证证据与遗留项以 [docs/CURRENT.md](../../CURRENT.md)、关联 `docs/reviews/` 材料和 Git 历史为准，不再作为活跃计划维护。



# P017-T08 ROLE-002 只读工具（工单概况与会话统计）（P2）

本文件已转为 Active。目标是把客服（ROLE-002）从"能进页面但零工具"变为可用的只读工作对话，同时不引入任何写操作或业主个人信息。2026-11-25 负责人明确决定：**多角色账号取并集**，并**放开 Java 角色白名单到 ROLE-002**；本 Spec 据此补充 `loop_roles` 落库与并集权限设计。

## 0. 背景与已核实事实

- 目录 v3 无 ROLE-002 工具；`firstRole()` 已包含 ROLE-002 且要求 `catalog.hasTools(role)`，因此目前 `canStartLoop=false`。
- Java 目录角色白名单**硬编码** `Set.of("ROLE-001","ROLE-003")`（`StaffToolCatalog` 第 82 行），加 ROLE-002 条目必须同步放开，否则目录加载失败（fail-closed）。
- Runtime `Role` 字面量已含 `ROLE-002`；SecurityConfig、路由 meta、菜单均已放行 ROLE-002，无需改鉴权。
- 工单只读来源：`GET /api/v1/work-orders`（status/riskLevel/buildingId/unitId/keyword）、`GET /api/v1/work-orders/statistics`（dailyCreatedTrend、overdueCount、incompleteTimeFactCount），页面权限 ROLE-001/002。工单状态枚举为 `PENDING_INFO/PENDING_ASSIGNMENT/PENDING_ACCEPTANCE/IN_PROGRESS/PENDING_INSPECTION/CLOSED/CANCELLED/REJECTED`，`riskLevel` 枚举为 `NORMAL/EMERGENCY/L3_RISK`。
- 会话只读来源：`GET /api/v1/conversations/statistics`（statDate/status/controlState/keyword），返回 total/open/humanTakeover/resolved/unanswered、首次响应中位数与样本数、来源计数；列表项含 `ownerName/unitName/lastMessagePreview`，统计接口为聚合数据。
- 工单列表项含 `ownerName/unitName/description/assignedRepairerName` 等 PII，必须白名单裁剪。

## 1. 目标与非目标

**目标**
1. ROLE-002 可在工作对话查询：工单概况（待处理/逾期/SLA 快照与工单列表摘要）、客服会话统计（积压/接管/首次响应）。
2. 返回严格白名单，不含业主姓名、房号、工单描述正文、处理人姓名或会话正文。
3. 工具只读，任何派单、接单、完成、接管、回复等写动作永不注册。

**非目标**
- 不开放会话列表正文、工单详情、附件、时间线。
- 不开放 keyword 搜索（可能命中业主姓名/正文）。
- 不改变 ROLE-001/003 现有工具；不改变工单/会话页面语义。

## 2. 工具契约

### 2.1 `wo.work_order.overview`

- 角色：ROLE-001、ROLE-002（与页面一致）。
- 入参（closed，全部可选）：`status`（工单状态枚举，复用既有常量）、`riskLevel`（`NORMAL|EMERGENCY|L3_RISK`）。
- 返回：
  - 汇总：`total`、`overdueCount`、`incompleteTimeFactCount`、`dailyCreatedTrend`（仅最近 7 天）。
  - `items[]`（≤20）：`workOrderNo`、`category`、`status`、`riskLevel`、`cancelRequested`、`expectedCompletionAt`、`createdAt`、`updatedAt`、`assignmentState`（`UNASSIGNED|ASSIGNED`）。
  - 排除：`ownerName`、`unitName`、`unitId`、`description`、`assignedRepairerId/Name`、`recommendation*`、附件、时间线与任何自由文本。
- 数据来源：复用 `WorkOrderApplicationService.listWorkOrders` 与 `getWorkOrderStatistics`，不写新 SQL。

### 2.2 `cs.conversation.overview`

- 角色：ROLE-001、ROLE-002。
- 入参（closed，全部可选）：`statDate`（上海自然日，≤今日）、`status`、`controlState`。
- 返回：`statDate`、`timeZone`、`totalCount`、`openCount`、`humanTakeoverCount`、`resolvedCount`、`unansweredCount`、`firstResponseMedianSeconds`、`firstResponseSampleCount`、`sourceCounts`。
- 排除：`keyword`（不入参）、会话 ID、`ownerName`、`unitName`、`lastMessagePreview`、`intentTopicAvailability`。
- 数据来源：复用 `ConversationStatisticsService`（或现有 application 方法），不写新 SQL。

## 3. 防越权与架构

- 复用 T05/T06 不变量：Runtime 角色过滤 → `catalog.validate` → `authorize/recheck` → 端口 → RLS。
- 新增 Modulith 端口：
  - `workorder.api.StaffWorkOrderQueryPort`（显式 `roles, operatorId`）。
  - `customerservice.api.StaffConversationStatsPort`（显式 `roles`）。
- 端口内部再次断言角色（防其他模块误用）：仅接受 `ROLE-001`/`ROLE-002`，否则抛 `TOOL_DENIED`。
- 只读事务、`lock_timeout=1200ms`、`statement_timeout=6s`、会话配额与步数上限沿用现状。
- 不返回任何个人身份字段；`assignmentState` 仅表示是否已分配，不区分具体维修员。

### 3.1 多角色并集（2026-11-25 负责人决定）

- `QueryRoles = ROLE-001 > ROLE-003 > ROLE-002` 中当前账号实际持有且有工具的角色集合；一个轮次按该集合取并集。
- Turn 新增 `loop_roles text[]` 记录受理时的角色集合，`loop_role` 保留为主角色（`QueryRoles[0]`），兼容既有审计与标题逻辑。
- 轮次读取、工具调用与历史回看要求**当前仍持有全部** `loop_roles`；任一角色撤权即 fail-closed。旧行回填 `ARRAY[loop_role]`，语义不变。
- Runtime 提交同时携带 `role`（主角色）与 `roles`（并集）；Python 目录按 `roles` 取并集，提示词展示多角色标签。旧请求缺 `roles` 时回退为 `[role]`。
- V48 为 expand 阶段：旧应用实例可不写 `loop_roles`，读取侧回退 `ARRAY[loop_role]`；待旧实例排空后另以 contract Migration 收紧，不在滚动窗口内强制非空。
- 工具端点向业务端口传递"实际允许该工具的角色子集"（`loop_roles ∩ tool.roles`），避免把无权限角色带进可见性判断。
- 省略名词的追问：Java 从来源轮最后一个 `OK` 工具传 `lastToolId`；Runtime 在支持域上下文中不再仅凭“逾期”触发财务账期澄清，财务来源仍保持原澄清规则。
- `context.availableTools` 改为并集（目录顺序去重）；`canStartLoop` 与并集非空等价。
- 并集只影响"同一账号可选择更多已授权工具"，不改变任一工具的 `tool.roles`、不新增写操作。

## 4. Lockstep 变更清单

1. `config/staff_tool_catalog.json`：`version` 升 `staff-query-tools-v4`，新增两个工具；`maxToolSteps` 仍 6；工具总数 8，Java/Python 上限同步。
2. Migration `V48__assistant_query_loop_roles.sql`：新增 `loop_roles text[]`，回填 `ARRAY[loop_role]`；允许 NULL 兼容旧实例，非空时元素仅 001/002/003、基数 1～3 且 `loop_role=ANY(loop_roles)`。收紧为 NOT NULL 留给后续 contract Migration。
3. `StaffToolCatalog.java`：
   - 角色白名单由 `ROLE-001/003` 扩为 `ROLE-001/003` + `ROLE-002`（仍拒绝 ROLE-004）；
   - `KNOWN`、`closedSchema` 增两工具；版本升 v4；新增 `toolIds(Collection<String>)` 并集与 `permitsAny`；
   - `readableDigests()` 增加 v3 常量（`V3_DIGEST`，发布时计算），历史抽屉兼容 v1/v2/v3。
4. 新增两个端口与实现；控制器 `switch` 增两分支与白名单投影；`FinanceChatService.automaticTitle` 增标题。
5. Java 并集链路：`LoopToolAuthority.queryRoles/requireRoles`、`Grant.roles`、`LoopTurnStore` 读写 `loop_roles`、历史 SQL 改为 `loop_roles <@ 当前角色`、`validatedSteps`/`activeTool` 用 `permitsAny`；`Launch` 增加 `roles`。
6. Runtime：`contracts.VERSION`、`catalog._TOOL_PATHS`、`_File.version` v4、`tools` 上限 8；`TurnInput.roles` 与 `for_roles` 并集；`facts.py`/`demo.py`/`prompt.py`/`state.py` 增两类概况与多角色标签。
7. 前端：`toolLabel`、能力标签、示例卡按 T07 机制自动生效；增加工单、会话示例；`availableTools` 语义改为并集无需改结构。
8. OpenAPI 两个内部路径 + Client 再生成；文档传播（PRD/Domain/System/Agent/Quality/Traceability/CURRENT/00-index）。

## 5. 验收标准

正向：
1. ROLE-002 问"今天有多少逾期的工单"→ `wo.work_order.overview`，返回 overdueCount 与 ≤20 条摘要，无业主/房号/处理人信息。
2. ROLE-002 问"当前会话积压多少、首响多快"→ `cs.conversation.overview`，返回聚合计数与首响中位数。
3. ROLE-001 同样可用两工具；ROLE-003 不可见。

负向：
4. ROLE-003 提议两工具 → `TOOL_DENIED`，零读取。
5. 参数提交 `tenantId/actorId/role/keyword/ownerName` → 422/`REJECTED`。
6. 提议 `wo.work_order.assign/create/complete` 或 `cs.conversation.takeover/reply` → Runtime `REJECTED`，无网络调用。
7. 中途撤权 → `ACCESS_CHANGED`；跨租户/跨小区 → RLS 空结果。
8. 返回体断言不含 `ownerName/unitName/description/assignedRepairerName/lastMessagePreview`。

兼容与评测：
9. 真实 PostgreSQL：工具 total 与页面同筛选一致；白名单字段严格相等。
10. 目录 digest Java/Runtime 一致；v1/v2/v3 历史抽屉可回看，旧会话追问 fail-closed。
11. 固定 eval：工单/会话各 ≥3 条（正向、零结果、越权）。
12. 并集：003+002 账号可在同一轮使用财务与工单/会话工具，`loop_roles` 记录 `[ROLE-003,ROLE-002]`；任一角色被撤后，该轮与历史不可读（要求当前仍持有全部受理角色，取严）。
13. 旧行回填：`loop_roles=ARRAY[loop_role]` 后历史仍可见；目录 v4 下旧 v3 会话只读回看、不可追问。

## 6. 实施顺序

1. M1 目录 v4 + Java 角色白名单/两端口/控制器/标题 + 定向单测。
2. M2 Runtime 目录/事实/提示词 + Python 测试。
3. M3 前端标签与示例 + 组件/E2E。
4. M4 契约与文档、真实库等价测试、完整门禁与独立 Review。

## 7. 已决事项

| # | 决策 | 结论 |
|---|---|---|
| D1 | 工单概况是否合并"统计+列表"为单工具 | 合并，减少步数；统计与列表同源。 |
| D2 | 工单列表是否允许 `buildingId` 筛选 | Phase 1 不允许（建筑名可能暴露范围）；只允许 status/riskLevel。 |
| D3 | 会话统计是否允许 `status/controlState` 之外的筛选 | 仅这两项；`keyword` 永不准入。 |
| D4 | 两个工具是否同时开放给 ROLE-001 | 开放（与页面权限一致），不额外造差异。 |
| D5 | 多角色账号工具集 | 2026-11-25 负责人决定：取并集；`loop_roles` 落库，轮次/历史要求当前仍持有全部角色。 |
| D6 | Java 角色白名单 | 2026-11-25 负责人决定：放开到 ROLE-002，仍拒绝 ROLE-004。 |

## 8. 风险

- 工单 `category/status` 组合仍可能间接指向少数住户；通过不含房号/姓名与 ≤20 条限制降低风险。
- 会话统计为全量聚合，不暴露个体；仍需在工具描述中声明"不含会话正文"。
- 角色白名单扩到 ROLE-002 后，目录校验必须仍拒绝 ROLE-004；需负向测试覆盖。
- 并集使单轮可跨角色使用工具：必须保证 `loop_roles` 落库、读取时全角色校验、工具端口只接收该工具允许的角色子集；否则会扩大可见性。
- 旧轮无 `loop_roles` 时必须回退 `ARRAY[loop_role]`，避免历史抽屉整体失效。
- V48 为 expand 阶段，数据库暂不强制新写入非空；待旧实例排空后须以 V49 contract Migration 回填并收紧 `loop_roles NOT NULL`，作为后续跟踪项。
- 目录 v4 会使运行中旧轮 digest 失配；按既有规则旧轮不可继续追问，历史抽屉依赖 `readableDigests()` 保留 v1/v2/v3。

## 9. 授权与就绪记录

- **执行档位**：Level C（权限白名单、Migration、跨语言契约、历史可见性）。
- **实施授权**：2026-11-25 负责人明确"取并集并放开 Java 角色白名单到 ROLE-002"，覆盖本 Spec。
- **Coding Readiness**：工具角色矩阵、端口角色断言、并集权限不变量、Migration 回填与旧行兼容均已明确；无 Blocking。
- **Review**：Level C 独立代码 Review 共九轮差量。结构性/安全问题全部关闭（权限并集、撤权、历史可见性、Migration expand、Runtime 契约、PII 白名单、写动作禁止）；demo 路由最终收敛为“仅裸名词预路由 + 支持域 FINAL 安全网”，任何带语义的有效查询都不会被预路由拦截。最后一轮 R-1 异议基于旧快照（当时 meta 测试尚未改为安全网断言），当前代码/测试已一致。完整门禁见 §10；Playwright 按负责人指示本地跳过；负责人目标环境验收待执行。

## 10. 实施记录（2026-11-25）

**已实施**

1. 目录 `staff-query-tools-v4`：新增 `wo.work_order.overview` 与 `cs.conversation.overview`（均 ROLE-001/002）；Java `StaffToolCatalog` 放开 ROLE-002、保留 ROLE-004 拒绝，增加 `toolIds(Collection)`/`permitsAny`/`validateAny`，`readableDigests()` 增补 v3 摘要 `dc849bc0…01525`。
2. Migration `V48__assistant_query_loop_roles.sql`：`loop_roles text[]` + 回填 `ARRAY[loop_role]` + 元素与同空约束。
3. Java 并集链路：`LoopToolAuthority.queryRoles/requireRoles`、`Grant.roles`、`LoopTurnStore` 读写 `loop_roles`、`StaffQueryHistory` 改为 `loop_roles <@ 当前角色`、`FinanceChatService` 用 `permitsAny`、`Launch.roles` 随 Runtime 提交；工具分支向端口只传"该工具允许的角色子集"。
4. 新增 `workorder.api.StaffWorkOrderQueryPort` 与 `customerservice.api.StaffConversationStatsPort`，实现各自白名单投影与角色断言（仅 001/002）；控制器新增两个内部端点分支与标题；OpenAPI 新增两条内部路径与 Client 再生成。
5. Runtime：`TurnInput.roles` + `effective_roles` 校验、`ToolCatalog.for_roles`、提示词多角色标签、facts/demo 两类概况；`VERSION`/目录版本升 v4。
6. 前端：能力标签、示例卡与工具标签增补工单/会话；`availableTools` 结构不变、语义改为并集。

**独立审查修复（2026-11-25）**

- **B-1/B-2（功能阻断）**：`demo.py` 的财务澄清仅对财务意图生效（`_support_only` 排除工单/会话问题）；`_QUERY_TOKEN` 增补工单、派单、会话、积压、首响、接管、未回复等业务词；新增 4 条 `conversationMode=True` 的精确示例回归（工单/会话），T06 的“再看看工单”改为“再看看天气”。
- **M-1（滚动发布）**：V48 改为 expand 兼容，允许旧实例不写 `loop_roles`；`LoopTurnStore.roles()` 回退主角色；`MigrationTest` 增加旧实例 INSERT 成功与空数组/非法角色/`loop_role` 不在集合内的负向约束测试。
- **M-2（契约）**：`StaffLoopRuntimeSubmission` 增加可选 `roles`（1～3、枚举、唯一）；Client 再生成。
- **m-1**：`statDate` 日历非法值返回 422，并补控制器测试。
- **m-2**：前端未知工具 ID 改用 `hasOwnProperty`，补 `constructor/__proto__/toString` 容错测试。
- **m-3**：工单端口校验 `operatorId` 与当前 `TenantContext` 一致。
- **补测**：003+002 同轮执行财务与工单工具；撤销 002 后 `recentConversations` 为空、`recentTurns` 404；ROLE-003 调用会话工具 403。

**第二轮差量审查修复（2026-11-25）**

- **R-1/R-3（Major 收口）**：demo 预路由最终只拦截**裸支持名词**（工单/派单/接单/报修/会话/客服/积压/首响/接管），其余所有支持域文本一律交给模型。模型调用工具则按目录查询；模型未调工具而返回 FINAL 时，节点安全网 `support_domain_guidance` 统一返回确定性只读/人工办理引导，不发布模型文本、不允许业务数字。因此任何带语义的有效查询（查询、定义、写操作、问候+查询、审阅/复核/浏览/分析/级别/分类/结果/结论等）都不可能在预路由阶段被确定性拦截；代价是元问题会多一次模型调用。补 70 条查询、10 条元问题安全网、14 条写/联系安全网与 5 条裸名词回归。
- **R-2（Major）**：新增 `lastToolId` 传输字段（Java `Launch`/`TurnInput`/OpenAPI/Client）；`_support_only` 结合上一轮工具域，使“今天有多少逾期的”在工单/会话上下文中保持支持域，财务上下文仍要求账期；补正向与负向 demo 用例，并在 Java 集成测试断言来源轮次的 `lastToolId`。
- **R-4（Minor）**：V48 保持 expand；V49 contract 收紧登记为后续跟踪项；旧行 NULL 回退由 `FinanceChatIntegrationTest#legacyTurnWithoutLoopRolesFallsBackToPrimaryRole` 覆盖；非法日期测试补充 422 与 `INVALID_TOOL_ARGUMENT` 断言。
- **补测**：`prompt.py` 直接断言“上一轮工具：wo.work_order.overview”出现在模型提示中。

**验证结果**

- Java：`StaffToolCatalogTest` 3/3、`StaffFinanceToolControllerTest` 18/18、`StaffToolEquivalenceGoldenTest` 3/3；`FinanceChatIntegrationTest` 全类 59/59（三角色 context、003+002 同轮依次调用未缴与工单工具、并集撤权与历史隐藏、旧行 NULL 回退、002 工具白名单、自动标题、历史可见性回归）；`MigrationTest` 12/12（V48 回填、旧实例 NULL 兼容与负向约束）；`ModulithStructureTest` 通过；`mvnw -DskipTests compile` 与 `test-compile` 退出码 0。
- Python：全量 `pytest` 通过（3 项既有跳过）；新增多角色并集、角色校验、工单步骤、4 条 `conversationMode=True` 精确示例、3 条支持域元问题与 2 条省略名词追问回归；固定 eval 新增工单/会话各 4 条（正向、筛选、零结果、越权）并以 demo 模式运行；`ruff` 与 `mypy` 通过。
- Web：全量 `test:web` 403/403；`typecheck:web` 通过；`lint:web` 0 error（20 条既有 warning）。
- 契约：`check:openapi` 通过（64 条既有 warning）；Client 连续两次生成哈希一致。
- 未执行：Playwright（负责人指示本地跳过，用例已更新/保留）；负责人目标环境验收。

**完整本地门禁与收口（2026-11-25）**

- `npm run verify` 执行到 Client 一致性步骤：Web 403/403、小程序 38 通过/4 跳过、OpenAPI 校验通过、前端构建通过；`check:client` 因工作树存在未提交生成变更按设计 `git diff --exit-code` 非零，改用生成前后 4 个文件 SHA-256 一致验证，属于预期而非契约漂移。
- Java `mvnw verify` 全量 1422 项、5 跳过：两个 Migration 测试的硬编码迁移计数随 V48 从 14/15 更新为 15/16 后通过；`DocumentImportParserProcessTest` 首次因 Windows 临时目录清理失败、复跑 4/4 通过（环境 flaky）；`MinioSdkIntegrationTest` 因专用测试镜像 `property-agent-minio-test:07c3a429bfed` 未构建报错（本机无 README 要求的 Go 1.24.2），属环境前提。修复后定向 Java 91/91 通过（含 `FinanceChatIntegrationTest` 59/59、控制器 19/19）。
- Python 全量 828 通过/3 跳过，`ruff`、`mypy src` 通过；定向 eval/graph/异常处置 175/175 通过。
- `verify:security` 通过：osv-scanner 2.5.0 无未接受漏洞，gitleaks 8.30.1 扫描 541 个提交无泄漏。完整门禁仍需在具备 MinIO 专用测试镜像的 CI/目标环境复跑。

**文档传播**：PRD FR-AGT-014/AC-063、Domain INV-024、System Design v4/V48、AI Agent Spec 工具表、Product Design、Quality、Traceability、00-index、CURRENT。T07 的 ROLE-002 权限说明卡保留为目录未升级/未开通查询时的兜底。
