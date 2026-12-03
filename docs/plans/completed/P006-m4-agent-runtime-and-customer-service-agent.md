---
title: M4 Agent 运行时底座与客服 Agent 落地计划
plan_id: P006
status: Completed
version: 1.0.0
owner: 项目负责人
reviewers:
  - 纵向业务负责人
created_at: 2026-08-21
last_updated: 2026-08-21
scope:
  - agentbridge 模块（Agent Run 登记/投递/状态回写、Tool API、L1/L2/L3 门禁管线、恢复回调）
  - operations 模块最小集合（WorkItem、失败任务表与创建服务）
  - AgentControl 表与暂停/接管检查（对话接管/暂停范围），AC-008 全链路收口
  - agent-runtime：Orchestrator 顶层图、客服 Agent（AGENT-001）Subgraph、Model Gateway 完整能力、tool_client、Checkpoint（agent_runtime 库）
  - 固定 eval 首批（tests/agent-eval/：TEST-AGENT-001 意图识别、TEST-AGENT-002 知识库回答）
  - 管理端 PAGE-CS-002 的 Agent 处理中/等待人工状态展示与 PAGE-AGT-002 骨架
out_of_scope:
  - 维修 Agent（AGENT-002）Subgraph 与 workorder 工具（create-work-order/auto-assign-work-order/request-approval，M5 接线）
  - 财务追缴 Agent（AGENT-003）与 collection 工具（M7）
  - approval 模块与审批执行（M5 建立；本里程碑只实现 resumeAgentRun 端点与 Java 触发组件，审批侧接线 M5）
  - AgentControl 管理端点（pause/resume/list agent-controls）与 PAGE-AGT-002 完整功能（M8）
  - AuditEvent 审计表（M8 落地；M4 以结构化日志 + agent_run 表承载，Quality Spec §10 口径）
  - 工单（M5）、账单缴费（M6）、催缴（M7）
  - 契约变更（按 Active 契约 v1.0.2 实现，不修改 docs/06-api-contract.yaml）
governing_document: docs/09-delivery-plan.md（M4 里程碑）
---

# M4 Agent 运行时底座与客服 Agent 落地计划

## 1. 目标与最终结果

本计划执行 Delivery Plan 的 M4 里程碑，完成 US-003 的 Agent 部分：建立独立 Python LangGraph Agent Runtime 与 Java Tool API 门禁管线，接入客服 Agent（AGENT-001），实现意图识别、追问、基于已发布知识库的回答、低置信度/投诉转人工，以及 L1/L2/L3 风险门禁框架（`FR-AGT-001~004` 的基础版本）。本里程碑是后续维修 Agent（M5）与财务追缴 Agent（M7）的公共底座。

完成后应当达到以下可观察结果：

1. 业主发送消息后，客服 Agent 在 10 秒内展示处理中/回答/追问/等待人工状态（`AC-006/007` 可观察、`NFR-PERF-003`）：对话 `processingState` 由 PROCESSING → RESULT / WAITING_HUMAN / DEGRADED / FAILED 驱动，业主端与管理端页面可见。
2. 无依据、投诉、威胁、媒体曝光、法律诉求、敏感内容或低置信度消息不发送编造回答，创建人工任务（WorkItem）并保留原消息（`AC-007`、`FR-CS-007`）；复合诉求多意图全部保留并分别关联流程（`AC-006`、`FR-CS-003`）。
3. 客服 Agent 自动回答必须引用已发布知识库或可验证业务查询结果（`FR-CS-005`、`BR-008`），追问不重复已确认信息（`FR-CS-004`、`BR-009`）；业务查询上下文经脱敏且只含业主本人可访问范围（`FR-CS-006`、`NFR-SEC-002`）。
4. 人工接管或暂停期间，Agent 写工具（reply-message 等）被门禁管线拒绝，不产生副作用（`AC-008` 全链路、`FR-AGT-007`）：M3 的接管框架在本里程碑经真实工具调用 HTTP 层证明。
5. L1/L2/L3 风险门禁管线（Agent Spec §4.1）落地：JSON Schema 校验、工具白名单、Tenant/角色/数据范围、状态与版本、暂停/接管检查、风险门禁、幂等业务命令、审计；L1 工具只在前置条件全部满足时执行（`FR-AGT-001/002`），L3 工具只创建人工任务（`FR-AGT-004`、`BR-019`）。
6. Agent Run 生命周期完整（QUEUED → RUNNING → WAITING_APPROVAL | WAITING_HUMAN → SUCCEEDED | FAILED | CANCELLED）：业务事务内登记 Outbox、Dispatcher 幂等投递（重复 `agent_run_id` 返回同一 Run）、失败指数退避并登记、Runtime 不可用时业务事实不回滚且核心人工业务不受影响（`FR-AGT-008/009/010`、`NFR-REL-001/002`）。
7. 固定 eval 首批落地并可重复运行：意图识别（含多意图）与知识库回答（有依据/无依据拒答）达到 Agent Spec §12.2 阈值（意图识别精确率/召回率 ≥ 0.90/0.90；无依据编造回答率 0）。
8. MiMo 真实网关联调一次成功（mock 网关先行，Quality Spec 假设 1）：图片、超时、限流、错误响应在真实密钥下验证，失败降级为人工任务。
9. `FR-CS-003~007` 与 `FR-AGT-001~004`（基础版本）矩阵行满足，`AC-006/007/008` 通过，eval 阈值达标，功能完成级 DoD（Quality Spec §3.2）满足。

## 2. 当前工作区状态

- M3 已完成（P004，2026-08-21 验收通过，归档 completed/）：knowledge/customerservice 模块、Migration V9~V11、接管控制与 `ConversationControlQueryService`（AC-008 框架）、客服账单摘要字段级授权（`BillSummaryApplicationService`）、intent 表（M3 建表为 M4 预留，未写入业务数据）；M3 相关提交已合入 main。
- Git 分支：当前 `feat/m5-repair-and-dispatch`（M5/P007 计划分支，已存在）。本计划建议新建独立分支 `feat/m4-agent-runtime` 与 M5 并行推进（两计划模块路径不重叠：M4 为 agentbridge/operations/agent-runtime/前端状态，M5 为 workorder/approval），按 `CONTRIBUTING.md` 分别合入 main。
- `apps/server`：13 个 Spring Modulith 骨架模块已注册（含 `agentbridge`、`operations`、`workflow`、`approval`、`workorder`、`collection`）；`agentbridge`/`operations` 目前仅 `package-info.java` 骨架；identity/property/importjob/knowledge/customerservice/billing（摘要子集）已实现。
- Worker 骨架（M2-3 决策 2）：`workflow` 模块 `WorkerDispatcher`（`@Scheduled fixedDelay=2000` 轮询 `workflow_task`，按 `TaskHandler.type()` 路由）、`TaskEnqueueService`、`WorkflowTask`（SKIP LOCKED 租约 + at-least-once）、`ImportValidateTaskHandler` 示例；幂等三态复用共享表 `idempotency_record`（M2-3）。
- `serviceAuth`（ADR-013）：Python signing/verifier/nonce_store 与 Java `HmacServiceAuthFilter`/`NonceStore` 双密钥注入已落地（P002-M1-4），TEST-CON-004 两端自动化通过（Python 11 + Java 9）；**Java 侧签名客户端（Dispatcher 调 Runtime 用）尚未建立**（跨服务冒烟为 Python 签名客户端 → Java 验签方向）。
- `agent-runtime`（Python 3.13.12 + FastAPI + LangGraph 1.2.10，uv 管理）：`src/orchestrator/graph.py`（空图）、`src/agents/builders.py`（空 Subgraph 构建）、`src/model_gateway/{client,schemas}.py`（最小客户端 + mock 网关连通测试）、`src/checkpoints/config.py`（Checkpoint 配置占位）、`src/tool_client/__init__.py`（空）、`src/service_auth/`（完整）、`src/main.py`（FastAPI 入口）；pytest 23 个全绿；**依赖不含 Checkpoint 所需 PostgreSQL 驱动**（新增依赖见决策 2）。
- 数据库：`infra/compose` 含 `agent_runtime` 逻辑库与 `agent_role`（P002-M1-2 创建，只能访问 agent_runtime）；`agent_runtime` 库无表（LangGraph Checkpoint 表 M4 建立）；`property_app` Migration 最新 V11。
- 前端：`apps/web` 三端分区就绪；PAGE-CS-002/PAGE-OWN-003 已交付（M3）；`processingState` 契约枚举 PROCESSING/RESULT/WAITING_HUMAN/DEGRADED/FAILED，M3 恒返回 RESULT。
- 契约现状：`docs/06-api-contract.yaml` Active v1.0.2；M4 相关 8 个操作已定义（agent-tools 4 个：agentQueryContext/agentKnowledgeSearch/agentReplyMessage/agentCreateWorkItem；agent-runtime 4 个：submitAgentRun/listAgentRuns/getAgentRun/resumeAgentRun）；`packages/api-client` 已按契约生成（M2-5），含全部 M4 操作类型，**本计划无需重新生成**。
- 测试基线：Java 97 测试全绿（P004-M3-5）、前端 4 项、TEST-CON-001/002/003、Python 23（含 serviceAuth 与 mock 网关连通）；`selectOne` 清零校验已通过（P004 纪律）。

## 3. 工作范围和明确不包含内容

### 3.1 包含

- `apps/server`：
  - `agentbridge`：Agent Run 登记服务（业务事务内登记，投递失败不回滚业务事实）、`agent_run` 表与 Dispatcher（SKIP LOCKED 领取 + serviceAuth 签名投递 Runtime + 轮询回写状态 + 失败指数退避登记）、Tool API 四个端点（query-context/knowledge-search/reply-message/create-work-item）、L1/L2/L3 门禁管线组件（JSON Schema 校验、工具白名单、Tenant/角色/数据范围、状态与版本、暂停/接管检查、风险门禁、幂等命令、审计）、恢复回调组件（resumeAgentRun Java 侧触发组件，M5 approval 接线）。**agentbridge.api @NamedInterface 暴露清单：`AgentRunRegistrationService`（customerservice 登记 Run）、`AgentControlQueryService`（门禁 ControlGate 与 M5 派单门禁复用）；门禁管线组件（SchemaValidator/ToolWhitelist/RiskGate 等）为 agentbridge 内部实现，不对外暴露**（问题 3）。
  - `operations`（最小集合）：`work_item` 与 `failed_task` 表、WorkItem 创建服务（供 create-work-item 工具与后续 M5 超时提醒复用）、失败任务登记服务。**operations.api @NamedInterface 暴露 `WorkItemService`（M4 实现 createWorkItem；listWorkItems/updateStatus 等 M5 按需增量扩展，不破坏 M4 已暴露接口）**（问题 4/14）。
  - `workflow`（M4 范围）：Agent Run 生命周期动作（Run 失败登记、CANCELLED 处理）与 Dispatcher 调度入口（独立调度组件，决策 4）。
  - `customerservice` 接线：业主消息/客服补录后登记 Agent Run（接管期间不登记）、`processingState` 更新（PROCESSING/RESULT/WAITING_HUMAN/DEGRADED/FAILED）；`knowledge` 暴露只读检索能力（仅 PUBLISHED，BR-008）；billing 摘要只读复用（M3 已交付）。
- `agent-runtime`：
  - Orchestrator 顶层图（客服 Subgraph 接线、actionPlan 路由；M4 阶段 ROUTE_TO_REPAIR/ROUTE_TO_COLLECTION 转人工，决策 3）；
  - 客服 Agent（AGENT-001）Subgraph：意图识别（多意图）、追问、knowledge-search、query-context、reply-message、create-work-item；接管期间只读建议（不调用写工具）；
  - Model Gateway 完整能力：结构化输出（JSON mode + Schema 校验）、超时 15 秒/重试 1 次（仅无副作用请求）/限流熔断、Token/时延/结束原因/错误分类观测、单 Run 输入 8K/输出 1.5K/模型调用 ≤3 次/总时限 60 秒（Agent Spec §5.1/§13）；
  - tool_client：4 工具 HTTP 客户端（serviceAuth 签名 + X-Agent-Run-Id + Idempotency-Key + 5 秒超时 + 失败分类）；
  - checkpoints：PostgresSaver（agent_runtime 库，psycopg）；Checkpoint 只描述编排进度（System Design §7.4）；
  - Runtime 端点：submitAgentRun（幂等，重复 agent_run_id 返回同一 Run）、listAgentRuns/getAgentRun（供 Dispatcher 轮询）、resumeAgentRun（L2 恢复，M5 接线触发）。
- Migration（`BLK-DEL-003` M4 部分，表名与关键字段见 §6 各步骤）：`agent_run`（agentbridge）、`agent_control`（AgentControl 表，对话接管/暂停范围）、`work_item` + `failed_task`（operations 最小集合）、`conversation.processing_state` 列；`agent_runtime` 库 LangGraph Checkpoint 表（Python 侧 Saver setup 幂等建立，决策 2）；全部新表 FORCE RLS Policy + 租户维度外键 + 索引 + `TEST-MIG-001~005` 回归。
- 测试：`TEST-AGT-001`（门禁管线）、`TEST-SM-003`（接管/暂停下写工具拒绝，AC-008 全链路收口）、`TEST-REL-001`（Run 投递与工具幂等）、`TEST-REL-002`（失败降级与接管）、`TEST-CON-004`（工具端点 serviceAuth 回归）、`TEST-CON-005`（M4 部分：4 工具契约与人工专属负向）、`TEST-AGENT-001/002`（eval 首批）、`TEST-MIG-001~005`；`SecurityIsolationIntegrationTest` 扩展工具端点跨 Tenant 负向。
- 前端：PAGE-CS-002 与 PAGE-OWN-003 的 Agent 处理状态展示（processingState 轮询/刷新：处理中/等待人工/降级/失败）；PAGE-AGT-002（Agent 暂停与失败任务骨架：页面框架、菜单接线、占位展示，M8 完整功能）。
- 文档：`docs/CURRENT.md`、`docs/00-index.md`、`CHANGELOG.md`、`docs/09-delivery-plan.md`（M4 负责人同步与完成标记、`BLK-DEL-003` M4 部分关闭）、本文件。

### 3.2 明确不包含

- 维修 Agent（AGENT-002）Subgraph 与 workorder 工具（`create-work-order`/`auto-assign-work-order`/`request-approval`）：依赖 workorder/approval 模块（M5），M5 接线（假设 1）。
- 财务追缴 Agent（AGENT-003）与 collection 工具（pause-collection-dispute/send-reminder/record-payment-promise/suggest-collection-recovery）：M7。
- approval 模块与审批执行（M5 建立 STATE-APR-001 与 WORK_ORDER_ASSIGNMENT 执行器）；本里程碑只实现 `resumeAgentRun` 端点与 Java 触发组件，审批侧触发接线 M5。
- AgentControl 管理端点（list/pause/resume agent-controls）与 PAGE-AGT-002 完整功能（Agent 级/业主级/对话/催缴暂停与恢复）：M8。
- AuditEvent 审计表与审计查询（M8）；M4 以结构化日志 + agent_run 表承载（Quality Spec §10 口径，与 P004-M3-5 一致）。
- 工单（M5）、账单与缴费（M6）、催缴任务/承诺/争议（M7）。
- Agent 工具端点之外的契约变更（按 Active 契约 v1.0.2 实现）；如实现中发现契约冲突，按 §8 变更传播规则处理。
- Playwright 端到端自动化（M8/M9）；性能压测执行（M9）。
- 不接入真实 MiMo 密钥的持续集成（联调在 M4-6 一次性执行，密钥环境注入不入库）。

## 4. 关键约束和权威事实来源

- 需求与场景：PRD `US-003`（Agent 部分）、`FR-CS-003~007`、`FR-AGT-001~004`（基础版本）、`AC-006/007/008`、`BR-008/009/019/020`、风险基线（L1 知识库回答/追问/查询、L3 转人工）、异常与降级 3/10、`NFR-PERF-003`（10 秒状态可见）、`NFR-REL-001/002`、`NFR-SEC-002`（脱敏）。
- 领域：Domain Model `ENTITY-CS-003`（intent，M3 建表）、`ENTITY-AGT-002`（AgentControl）、`ENTITY-OPS-001`（WorkItem）、`STATE-CS-001`（控制状态 AGENT_ACTIVE ↔ HUMAN_TAKEOVER + PAUSED）、`INV-001/006/007/010/011`、§7 幂等并发审计。
- 流程与页面：Product Design `FLOW-003`（步骤 2—4 为本里程碑 Agent 部分：意图识别、有依据回答/追问、投诉/L3/低置信度转人工）、`FLOW-007`（步骤 1—2 审批与失效——审批本体 M5，本里程碑只做 Run 恢复端点）、§6 通用页面状态（Agent 处理中/等待审批/已暂停/已接管）。
- 架构与工程：System Design §3.2（Agent Runtime 运行单元职责）、§5.2（agentbridge 只负责 Runtime 连接/Tool API/风险门禁；业务模块不得依赖 Runtime，需要触发 Agent 时在业务事务内写入 Outbox，投递失败不回滚已成立的业务事实；operations 通过已提交事件构建视图）、§7.4（agent_runtime 库边界：Checkpoint 丢失只能降级人工，不得倒灌业务状态）、§9.1（API 幂等）、§10（Outbox 语义：at-least-once、稳定 event_id/agent_run_id/幂等键；Runtime 对重复 agent_run_id 返回同一 Run）、§12.1（Java→Runtime 幂等 Run 提交、审批恢复 Resume、Run ID/ApprovalRequest ID/对象版本匹配）、§13（Model Gateway 能力与约束、Orchestrator 显式 Run 状态、工具执行管线九步）、§14（审计与日志分离、correlation_id 贯穿、MiMo 不可用只降级 Agent 自动化）。
- 决策：ADR-002（L1/L2/L3）、ADR-003（独立 LangGraph Runtime、Subgraph、Java 可信执行、L2 interrupt 恢复）、ADR-010（Outbox + 数据库租约 + at-least-once + 幂等内部 HTTP）、ADR-013（serviceAuth HMAC 方案：X-Service-Id/X-Timestamp/X-Nonce/X-Body-Hash/Authorization，±5 分钟窗口、Nonce ≥10 分钟去重、双密钥轮换、失败统一 401）、ADR-014（M4 Tool 安全语义、分阶段转人工、Java reply-message 前置、Checkpoint metadata 恢复）。
- API：`docs/06-api-contract.yaml` Review v1.0.3 tag `agent-tools`（4 个操作）与 `agent-runtime`（4 个操作）；`AgentRunHeader`（X-Agent-Run-Id 必填）、`AgentRunCreateRequest`（agentRunId 幂等标识、agentType CUSTOMER_SERVICE/WORK_ORDER/COLLECTION/ORCHESTRATOR、payloadVersion、payload、correlationId）、`AgentRunState`（QUEUED/RUNNING/WAITING_APPROVAL/WAITING_HUMAN/SUCCEEDED/FAILED/CANCELLED）、`AgentRunResumeRequest`（approvedRequestId/actionType/targetId/targetVersion）、`AgentContextQueryRequest/Response`、`KnowledgeSearchRequest/Response`、`AgentReplyRequest`（kind ANSWER/CLARIFY、sources 引用依据）、`AgentCreateWorkItemRequest`（WorkItemType CONVERSATION/WORK_ORDER_INSPECTION/COLLECTION/APPROVAL/FAILED_TASK/L3_CASE/AGENT_RECOVERY）、`ToolResult`（outcome EXECUTED/PENDING_APPROVAL/WORK_ITEM_CREATED/REJECTED/NEEDS_HUMAN/FAILED）、`WorkItemStatus`（PENDING/IN_PROGRESS/DONE/CANCELLED）。
- Agent：Agent Spec §4（工具执行管线、风险等级语义、工具调用约定：每次携带 X-Agent-Run-Id 与 Idempotency-Key）、§5（超时/低置信度 0.7/暂停接管/失败降级/审计）、§6（AGENT-001 目标、禁止事项、触发条件、处理流程、输出 Schema agent-output-schema-v1 intent 节点）、§9（Orchestrator 路由、多意图顺序执行）、§12（TEST-AGENT-001 ≥20 意图识别、TEST-AGENT-002 ≥15 知识库回答；阈值 §12.2）、§13（成本时延基线）、§14（Prompt 版本 cs-v1、Schema 版本管理、升级回归）、§15（安全与审计）、§16（serviceAuth 交叉校准）。
- 质量：Quality Spec §8（TEST-CON-004/005）、§9（TEST-SM-003 接管/暂停写工具拒绝）、§12（eval 门禁与阈值）、§13（幂等重放、Worker 崩溃重领、外部依赖超时、模型输出无效/低置信度、暂停/接管拒绝）、§19（AC-006→TEST-AGENT-001、AC-007→TEST-AGENT-002、AC-008→TEST-CS-001/TEST-SM-003、AC-023→TEST-AGT-001）、§21（TEST 编号）、假设 1（mock 网关先行、真实网关 M4/M9 各一次）。
- 编码与视觉：`docs/coding-conventions.md`（分层、命名、审计结构化日志、跨模块经 Application Service）、`docs/design-system.md`（token 取值，禁止硬编码色值）。
- 交付：Delivery Plan M4 节（范围、交付物、自动检查、人工验收、回归范围、完成定义）与 §6.2 并行安排（M3/M4 与 M6 并行窗口；M5 依赖本里程碑的 agentbridge 门禁、operations WorkItem、AgentControl）。
- 分支：本计划建议在 `feat/m4-agent-runtime` 执行（与 `feat/m5-repair-and-dispatch` 并行），按 `CONTRIBUTING.md` 通过 PR 合入 main。

## 5. 目标目录或受影响文件

- 新增/实现：`apps/server/src/main/java/com/propertyagent/server/{agentbridge,operations}/**`（domain/repository/application/controller 五层结构；agentbridge.api 暴露 AgentRunRegistrationService/AgentControlQueryService、operations.api 暴露 WorkItemService）、`apps/server/src/main/java/com/propertyagent/server/knowledge/api/KnowledgeSearchService.java`（@NamedInterface，暴露仅 PUBLISHED 的只读检索能力，供 agentKnowledgeSearch 工具调用）、`apps/server/src/main/resources/db/migration/V12~V13`、`apps/server/src/test/**`（AgentBridgeIntegrationTest、AgentToolGateIntegrationTest、AgentControlIntegrationTest、失败降级测试类）、`agent-runtime/src/orchestrator/**`（顶层图接线）、`agent-runtime/src/agents/customerservice/**`（Subgraph + `prompts/cs-v1.txt` Prompt 模板文件 + agent-output-schema-v1 intent 输出 Schema + prompt 版本常量）、`agent-runtime/src/tool_client/**`（4 工具客户端）、`agent-runtime/src/checkpoints/**`（PostgresSaver 接线）、`agent-runtime/src/model_gateway/**`（结构化输出/限流/观测扩展）、`agent-runtime/tests/**`（Subgraph/门禁/降级/幂等单测）、`tests/agent-eval/**`（意图识别与知识库回答 JSONL + runner）。
- 前端：`apps/web/src/admin/customerservice/ConversationDetailPage.vue`（processingState 展示）、`apps/web/src/owner/conversations/OwnerConversationsPage.vue`（处理中/等待人工状态）、`apps/web/src/admin/agent/AgentControlPage.vue`（PAGE-AGT-002 骨架）；路由与菜单接线 `apps/web/src/router/index.ts`、`apps/web/src/layouts/AdminLayout.vue`。
- 依赖：**新增 Python 生产依赖 `langgraph-checkpoint-postgres`（含 psycopg），决策 2 批准后加入 pyproject.toml 与 uv.lock**；Java 与前端无新增生产依赖（Java 侧 HTTP 客户端用 Spring 自带 RestClient）。
- 文档：`docs/CURRENT.md`、`docs/00-index.md`、`CHANGELOG.md`、`docs/09-delivery-plan.md`（§2.5/§6.2/M4 节负责人同步随批准执行，决策 1；M4 完成标记与 `BLK-DEL-003` 状态随 M4-6 执行）、本文件；`docs/traceability-matrix.md` 仅当矩阵行状态需要更新时同步（预期保持 Ready）。
- 不修改：`docs/06-api-contract.yaml`（除非按 §8 触发变更传播）、`infra/**`（除非发现环境缺陷；agent_runtime 库与 agent_role 已就绪）、任何其他 Active 文档的业务事实。

## 6. 里程碑与实施顺序

每步必须满足 §7 门禁；涉及 Migration 的步骤通过 `TEST-MIG-001`（空库）与 `TEST-MIG-004`（RLS）；涉及 API 的步骤通过 `TEST-CON-001/002`；每步完成执行 `npm run verify` 并保持全绿。

api-client 已按契约 v1.0.2 生成且含 M4 全部 8 个操作类型（M2-5 重新生成过），**本计划无需重新生成**；若实现触发契约变更，按 §8 先改 `docs/06-api-contract.yaml`、重新生成 Client 并提交产物，再经 `TEST-CON-002` 回归。

**与 M5（P007）的并行关系**：M4 与 M5 的人工闭环部分（M5-1~M5-4）模块路径不重叠，可并行推进；M5 的 M5-5/M5-6（超时提醒 WorkItem、维修 Agent）依赖本里程碑交付的 operations WorkItem 服务与 agentbridge 门禁管线。执行分支 `feat/m4-agent-runtime` 与 `feat/m5-repair-and-dispatch` 分别合入 main。

所有步骤的代码与样式实现遵循 `docs/coding-conventions.md` 与 `docs/design-system.md`（均 Active）。

### P006-M4-1a Migration V12 与 agentbridge 模块骨架、Run 登记服务

1. Migration `V12__agent_runs.sql`：
   - `agent_run`（id UUID PK、tenant_id、community_id、agent_run_id uuid（**稳定幂等标识，唯一约束**，重复提交返回同一 Run）、agent_type CUSTOMER_SERVICE/WORK_ORDER/COLLECTION/ORCHESTRATOR、status QUEUED/RUNNING/WAITING_APPROVAL/WAITING_HUMAN/SUCCEEDED/FAILED/CANCELLED（AgentRunState）、payload_version varchar(32)、payload jsonb（版本化 Run 载荷：关联对象、消息引用、业务上下文）、correlation_id varchar(64)、attempts int 默认 0、lease_until timestamptz 可空（Dispatcher 租约）、last_error varchar(1000) 可空、created_at、updated_at）；索引（tenant_id+status、agent_run_id 唯一、tenant_id+created_at）；FORCE RLS Policy + `TEST-MIG-001/003/004`；
   - `conversation` 表新增 `processing_state` 列（PROCESSING/RESULT/WAITING_HUMAN/DEGRADED/FAILED，默认 RESULT，假设 8）——M4 起由 agentbridge 登记/完成时更新，`OwnerConversationResponse.processingState` 数据来源。
2. `agentbridge` 模块骨架（domain/repository/application/controller 五层 + package-info）与 `AgentRunRegistrationService`（agentbridge.api @NamedInterface）：`registerAgentRun(agentType, payload, correlationId)`——**业务事务内登记 QUEUED Run 并生成 agent_run_id**（Outbox 模式，System Design §5.2：投递失败不回滚已成立的业务事实）；幂等（同业务事件重复登记返回同一 agent_run_id）。
3. `customerservice` 接线：`createOwnerMessage`/`createStaffMessage`（channel 非 OWNER_WEB 补录）成功后登记客服 Agent Run（Agent Spec §6.3 触发条件；**HUMAN_TAKEOVER 或对话 PAUSED 时不登记**（AC-008、假设 4），登记时同步置对话 processing_state=PROCESSING）。
4. 验证：MigrationTest 补 V12 断言（含 processing_state 列、默认 RESULT）；`TEST-CS-001` 扩展 processingState 用例（登记 Run 时 → PROCESSING；未登记路径保持 RESULT；HUMAN_TAKEOVER 时不登记）（问题 5）；**Modulith 结构验证扩展（agentbridge/operations 模块注册、agentbridge.api/customerservice 依赖方向、无环）**（问题 16）；`npm run verify` 全绿（本步骤 Dispatcher 未实现，agent_run 停留在 QUEUED 属预期）。

### P006-M4-1b AgentRunDispatcher 与 RuntimeClient、状态回写

1. `RuntimeClient`（Java 侧 serviceAuth 签名客户端，假设 5：新建 signing 组件，复用密钥配置/NonceStore，RestClient 实现，5 秒超时）——含 `submitAgentRun`（投递，供 Dispatcher）与 `resumeAgentRun`（恢复调用组件：按 AgentRunResumeRequest 校验 Run/审批/对象版本匹配后调用 Runtime，M4 提供组件与单测，**审批侧触发接线 M5 approval 模块**）；`TEST-CON-004` 增补 Java 签名客户端正反用例（合法签名 200、错误密钥 401、时间窗/Nonce 拒绝）。
2. `AgentRunDispatcher`（**独立调度组件，决策 4**：`@Scheduled fixedDelay=2000`，与 WorkerDispatcher 同模式但独立领取 agent_run 表）：SKIP LOCKED 领取 QUEUED（及租约过期的 RUNNING）→ `POST /internal/runtime/runs`（submitAgentRun，幂等 agent_run_id）→ 成功后按租约轮询 `GET /internal/runtime/runs/{runId}`（getAgentRun）回写 Java 状态与 processing_state；瞬时失败指数退避（上限），业务错误（权限/状态冲突）直接失败并登记 failed_task（operations）；Runtime 不可用 → 保留 Outbox 退避重试，**核心人工业务不受影响**（PRD 异常降级 10、System Design §14.2）。
3. `workflow` 模块 Run 生命周期动作：RUNNING 租约过期重领、FAILED/CANCELLED 终态登记（幂等）。
4. 验证：`AgentBridgeIntegrationTest` 端到端生命周期用例（**mock Runtime：QUEUED → RUNNING → SUCCEEDED / WAITING_HUMAN / FAILED 全链路 + processing_state 回写 RESULT/WAITING_HUMAN/DEGRADED/FAILED**）（问题 6）；`TEST-REL-001`（Run 登记幂等：同业务事件重复登记同一 agent_run_id；Dispatcher 重复领取不重复投递）；`TEST-REL-002`（**Dispatcher 并发与恢复：SKIP LOCKED 并发领取互斥、RUNNING 租约过期重领、指数退避计数、业务错误直接失败登记 failed_task 且不重试**）（问题 7）；手工冒烟：发消息 → agent_run 落库 QUEUED → Dispatcher 投递 mock Runtime 200 → 状态回写 RESULT。

### P006-M4-2 Tool API 与 L1/L2/L3 门禁管线（4 工具端点 + 门禁组件 + TEST-AGT-001）

1. 门禁管线组件（agentbridge，Agent Spec §4.1 九步）：
   - `ToolSchemaValidator`：工具请求/响应 JSON Schema 校验（契约 Schema 为唯一来源，模型输出无效 → 降级）；
   - `ToolWhitelist`：白名单与参数校验（Agent Spec §11 工具表为唯一来源，Java 侧不得自行增减）；**M4 只注册 query-context/knowledge-search/reply-message/create-work-item 四个工具，M5/M7 按 Agent Spec §11 增量注册（配置驱动注册表：工具名 → Schema/风险等级/处理函数，扩展不改管线代码）**（问题 15）；
   - `TenantScopeValidator`：Tenant/Community 从 Run 上下文建立（agent_run 行），不信任工具载荷；
   - `StateVersionValidator`：业务对象状态与版本校验（对话 control_state、消息不可变等）；
   - `ControlGate`：暂停/接管检查（M4-3 接线 AgentControlQueryService + 复用 M3 ConversationControlQueryService）；
   - `RiskGate`：L1 自动执行 / L3 只创建人工任务（L2 工具 M4 无）；
   - `IdempotentCommand`：幂等键（复用共享 idempotency_record 表）——**工具幂等键由 Runtime 侧生成（确定性：SHA-256(agentRunId|toolName|payload)），记录含 operation=agent-tool 与 agent_run_id 关联，防止与业务幂等键（导入/对话等）冲突；同 agent_run_id 同工具同载荷重试命中首次结果，同键异载荷 409 IDEMPOTENCY_CONFLICT**（问题 21、System Design §9.1）；
   - 审计：工具调用结果写结构化日志（含 correlation_id、agent_run_id、工具、结果、风险等级，NFR-SEC-002 脱敏；AuditEvent 表 M8）。**日志字段清单按 Agent Spec §5.5 完整覆盖：Tenant、Community、对象（objectType/objectId）、操作者（Agent 标识 + Run ID）、动作、风险等级、前后状态、时间、结果、原因、Prompt 版本、correlation_id**（假设 7）。
2. 工具端点（x-internal + serviceAuth，X-Agent-Run-Id 必填）：
   - `agentQueryContext`（query-context，L1 只读）：按 AgentContextQueryRequest 返回对话（含 status/controlState）、业主最小必要信息（脱敏）、客服账单摘要（**复用 M3 字段级授权白名单**，paymentPromise/disputeStatus 恒 null）、工单数组（**M4 阶段恒空数组 `[]`——契约字段非 required，返回空数组而非 null，避免模型上下文 null 处理歧义（假设 9）；workorder 表 M5 建立**）、争议数组（恒空 `[]`，M7）；对话归属校验（跨 Tenant/非 Run 上下文对象 404 不泄露存在性）；
   - `agentKnowledgeSearch`（knowledge-search，L1 只读）：knowledge 模块只读检索能力（仅 PUBLISHED，BR-008；无依据返回空集，不编造）；经 knowledge.api @NamedInterface 暴露；
   - `agentReplyMessage`（reply-message，L1 写）：创建 AGENT 消息（sender_type=AGENT，复用 message 表与不可变约束）——**kind=ANSWER 时业务状态 → WAITING_OWNER、kind=CLARIFY 时 → WAITING_STAFF（假设 3，M3 假设 4 口径）**；sources 引用依据写入消息 related_object_ids/备注；幂等键；接管/暂停时拒绝（ToolResult outcome=REJECTED，AC-008）；
   - `agentCreateWorkItem`（create-work-item，L3）：创建 WorkItem（operations 表，M4-3 建表后接线；type 按场景 CONVERSATION/L3_CASE/AGENT_RECOVERY，objectId 关联对话，summary 材料摘要）+ 保留原消息引用；**无自动执行入口**（BR-019、FR-AGT-004）。
3. 验证：`TEST-AGT-001`（门禁管线：未授权工具拒绝、参数 Schema 校验失败拒绝、跨 Tenant 上下文 404、状态冲突 409、幂等重放 200 + Idempotency-Replayed、审计结构化日志断言）；**暂停/接管拒绝用例（ControlGate 部分）在 M4-3 完成后补全，M4-2 阶段仅验证非 ControlGate 的门禁组件**；`TEST-CON-004` 回归（工具端点无签名 401 code=UNAUTHENTICATED）；`TEST-CON-005`（M4 部分：4 工具端点与 Agent Spec §11 一致；**人工专属负向：缴费登记/账单确认等人工专属动作无工具端点**（FR-BILL-009 基础）；M5/M7 工具不在 M4 断言范围）；`TEST-SM-003` 前置（HUMAN_TAKEOVER 下 agentReplyMessage 被拒，M4-3 完整收口）；手工冒烟：serviceAuth 签名调用 query-context 200、错误密钥 401。

### P006-M4-3 AgentControl 与暂停/接管门禁收口（Migration V13 + 检查服务 + AC-008 全链路）

1. Migration `V13__agent_controls.sql`：
   - `agent_control`（id、tenant_id、community_id、scope_type AGENT/OWNER/CONVERSATION/COLLECTION（AgentControlScope）、scope_id uuid（AGENT 级用预置 UUID 常量映射 agent_type（CUSTOMER_SERVICE/WORK_ORDER/COLLECTION），OWNER=owner_account_id、CONVERSATION=conversation_id、COLLECTION=collection_task_id（M7 使用），假设 6）、state ACTIVE/PAUSED、reason varchar(500) 可空、operated_by uuid、operated_at、version 乐观锁、created_at、updated_at）；索引（tenant_id+scope_type+scope_id）；FORCE RLS Policy；
   - `work_item`（id、tenant_id、community_id、type CONVERSATION/WORK_ORDER_INSPECTION/COLLECTION/APPROVAL/FAILED_TASK/L3_CASE/AGENT_RECOVERY（WorkItemType）、status PENDING/IN_PROGRESS/DONE/CANCELLED（WorkItemStatus）、object_id uuid、summary varchar(2000)、assigned_to_id uuid 可空、assigned_to_name varchar(64) 可空、due_at timestamptz 可空、version、created_at、updated_at）；索引（tenant_id+status、tenant_id+assigned_to_id+status）；FORCE RLS Policy；
   - `failed_task`（id、tenant_id、community_id、task_id uuid（关联 workflow_task/agent_run）、task_type varchar(64)、status、attempts、max_attempts、last_error_code/last_error_message varchar 可空、retryable boolean、correlation_id varchar(64)、created_at）；索引（tenant_id+status）；FORCE RLS Policy；
   - `TEST-MIG-001/003/004`。
2. `AgentControlQueryService`（agentbridge.api @NamedInterface）：`isPaused(scopeType, scopeId)`——对应范围存在 PAUSED 记录返回 true（对话级覆盖 CONVERSATION；OWNER 级覆盖该业主全部对话与自动动作；AGENT 级覆盖对应 Subgraph 写工具）；门禁管线 ControlGate 接线（M4-2 预留）；**管理端点（list/pause/resume agent-controls）M8 实现，本步骤只建表与检查服务**。AGENT 级 scope_id 预置 UUID 常量映射方式（假设 6）需与 Domain Model `ENTITY-AGT-002` 交叉校准：若 Domain Model 未明确该取值方式，登记为实现假设并按 §8 变更传播同步更新 Domain Model 后再实现。
3. operations 最小服务：`WorkItemService.createWorkItem`（operations.api @NamedInterface，供 create-work-item 工具与 M5 超时提醒复用；**M4 只实现创建能力，listWorkItems/updateStatus 等按需由 M5 增量扩展，接口追加不破坏 M4 已暴露契约**（问题 14））、`FailedTaskService.register`（Dispatcher 失败登记接线）。
4. AC-008 全链路收口：接管（HUMAN_TAKEOVER，M3 已建）或暂停（PAUSED）时，reply-message/create-work-item 等写工具被门禁拒绝（ToolResult outcome=REJECTED + 结构化审计日志）；`ConversationControlQueryService`（M3）与 `AgentControlQueryService` 联合校验。
5. 验证：`TEST-SM-003` 完整收口（M3 框架 + 本步骤 HTTP 层全链路：HUMAN_TAKEOVER 下 agentReplyMessage REJECTED 且无消息落库、PAUSED（AGENT/CONVERSATION/OWNER 三范围）下写工具拒绝、恢复后工具可用——AC-008）；`TEST-AGT-001` 暂停拒绝用例；MigrationTest 补 V13 断言；手工冒烟：接管对话 → 工具调用被拒 → 归还 → 工具可用。

### P006-M4-4a Model Gateway 完整能力、tool_client、Checkpoint 与 Runtime 端点（Python 基础设施）

1. `model_gateway`：结构化输出（JSON mode 拼接 + Schema 校验，校验失败视为模型输出无效 → 降级转人工）、超时 15 秒、重试 1 次（仅无副作用请求，首轮意图/分类可重试）、限流熔断、Token/时延/结束原因/错误分类观测（脱敏）、单 Run 输入 8K/输出 1.5K/模型调用 ≤3 次/总时限 60 秒（Agent Spec §5.1/§13）。
2. `tool_client`：4 工具 HTTP 客户端（serviceAuth 签名 + X-Agent-Run-Id + Idempotency-Key + 5 秒超时 + 错误分类：工具失败/权限失败/状态冲突/暂停接管拒绝）；工具结果与模型建议写入 Run 上下文（审计用）。
3. `checkpoints`：PostgresSaver（agent_runtime 库，psycopg；Saver setup 幂等建表，决策 2）；Checkpoint 只描述编排进度，不保存业务事实（System Design §7.4）；**接入前先做最小连通验证（空图 Checkpoint 往返：invoke → 恢复 → 幂等）**（决策 2 缓解措施）。
4. `main.py`：Runtime 端点接线——`POST /internal/runtime/runs`（submitAgentRun：幂等 agent_run_id 去重返回同一 Run；LangGraph invoke/astream）、`GET /internal/runtime/runs`（listAgentRuns）、`GET /internal/runtime/runs/{runId}`（getAgentRun）、`POST /internal/runtime/runs/{runId}/resume`（resumeAgentRun：ApprovalRequest ID/actionType/targetId/targetVersion 匹配校验，不匹配 409 STATE_CONFLICT；M4 提供端点与单测，Java 触发组件 M4-1b 已建，审批侧接线 M5）；全部端点 serviceAuth 验签（复用 P002 verifier）。
5. 验证：Python 单测（结构化输出 Schema 校验失败降级、超时/重试/限流分支、tool_client 签名与幂等键、重复 agent_run_id 幂等返回同一 Run、resume 不匹配 409、serviceAuth 401）；mypy strict/ruff/pytest 全绿；Checkpoint 连通测试（agent_runtime 库真实连接）。

### P006-M4-4b 客服 Agent Subgraph 与 Orchestrator 顶层图（Python 业务逻辑）

1. `agents/customerservice/`：Subgraph（LangGraph）——节点：query-context → 意图识别（多意图，输出 Schema agent-output-schema-v1 intent 节点：intents[]（type CONSULTATION/REPAIR/COMPLAINT/PAYMENT/OTHER、confidence、evidence、relatedUnitId）、clarificationQuestions[]、actionPlan ANSWER/CLARIFY/ESCALATE/ROUTE_TO_REPAIR/ROUTE_TO_COLLECTION）→ 分支（Agent Spec §6.4）：A 咨询且有依据 → knowledge-search → reply-message（ANSWER，sources 必填）；B 信息不足 → reply-message（CLARIFY，**不重复已确认信息** BR-009）；C 报修意图 → **M4 阶段 create-work-item 转人工（决策 3，M5 接维修 Subgraph）**；D 缴费/拒缴 → **M4 阶段 create-work-item 转人工（决策 3，M7 接财务 Subgraph）**；E 投诉/敏感/低置信度/无依据 → create-work-item（L3）；`prompts/cs-v1.txt` Prompt 模板（版本常量 cs-v1，审计记录实际使用版本）；接管/暂停期间不调用写工具（只读建议）。
2. `orchestrator/graph.py`：顶层图接线（客服 Subgraph + actionPlan 路由；ROUTE_TO_REPAIR/ROUTE_TO_COLLECTION 在 M4 阶段落 create-work-item，决策 3）；多意图按顺序执行（AC-006 全部保留，复合诉求无法完整理解时全部转人工不部分处理——PRD 异常降级 3）；低置信度（<0.7）不执行 L1 写动作，转人工（Agent Spec §5.2）；暂停/接管拒绝不执行，Run 结束无副作用。
3. 验证：Python 单测（Subgraph 分支决策、intent Schema 校验失败降级、多意图保留、CLARIFY 不重复已确认信息、工具失败分类、低置信度转人工）；mock 网关端到端冒烟：发消息 → Subgraph 决策 → 工具调用 → Java 侧消息落库、processingState 回写。

### P006-M4-5 eval 首批与前端 Agent 状态（TEST-AGENT-001/002 + PAGE-CS-002/PAGE-OWN-003 + PAGE-AGT-002 骨架）

1. `tests/agent-eval/`：落地 JSONL 评测集与 runner（mock 网关，保证可重复运行；**runner 独立可运行（`uv run python -m agent_eval.runner ...`），不作为每次 `npm run verify` 的固定步骤——按 Agent Spec §12/§14 在模型/Prompt/Schema 变更与比赛前全量运行，M4-5/M4-6 执行并保留结果记录**（问题 17）：
   - TEST-AGENT-001 意图识别 ≥20 例（含复合消息多意图 AC-006、报修/缴费/投诉/咨询/其他五类、低置信度、敏感内容）；
   - TEST-AGENT-002 知识库回答 ≥15 例（有依据回答引用 PUBLISHED 条目、无依据拒答转人工 AC-007、追问不重复已确认信息）；
   - 每用例含输入、期望输出、断言规则、关联 AGENT-001 能力编号；runner 输出精确率/召回率/编造率并校验 Agent Spec §12.2 阈值（意图识别 P/R ≥ 0.90/0.90；无依据编造回答率 0）。
2. 前端：PAGE-OWN-003 与 PAGE-CS-002 展示 `processingState`（PROCESSING 处理中、WAITING_HUMAN 等待人工、DEGRADED 已降级、FAILED 失败、RESULT 正常）——**HTTP 轮询：进入页面立即查询一次；processingState=PROCESSING 期间每 2 秒轮询一次（System Design §12.1 长任务轮询约定，NFR-PERF-003 要求 10 秒内展示状态），非 PROCESSING 停止轮询；页面重新激活时重新查询**（问题 18）；消息气泡展示 Agent 发送者标识与引用依据；PAGE-AGT-002（Agent 暂停与失败任务骨架）：页面框架 + 空态/占位（M8 完整：暂停/恢复操作、失败任务列表与接管）；**AdminLayout.vue 菜单配置新增「Agent 中心 → 控制与失败任务」（路由 agent-controls，meta.roles ROLE-001/002/003，按既有角色过滤机制）**（问题 19）。
3. 验证：eval 全量运行通过阈值并保留结果记录；前端 typecheck/lint/test/build 全绿；手工冒烟：业主发消息 → 页面 10 秒内显示处理中 → 回答/等待人工状态可见。

### P006-M4-6 MiMo 真实联调、安全收口与 M4 人工验收传播

1. MiMo 真实网关联调一次（真实密钥环境变量注入，不入仓库）：真实 `mimo-v2.5` 下意图识别/知识库回答冒烟（结构化输出、JSON mode）；超时/限流/错误响应处理验证；失败降级为人工任务（Quality Spec 假设 1、BLK-SYS-007 实现门禁）；联调记录（模型版本、Prompt 版本、结果、阈值对照）。
2. `SecurityIsolationIntegrationTest` 扩展：M4 工具端点跨 Tenant 负向（agentQueryContext/agentKnowledgeSearch/agentReplyMessage/agentCreateWorkItem 以 Tenant B 的 Run 上下文调用 → 404/403 逐字段一致、serviceAuth 失败 401、写 `security_event` 结构化安全日志断言）；`TEST-MIG-002/005` 增量升级与回滚演练（V11 → V13 增量升级种子保留；V12/V13 expand/contract 回滚验证）。**M4 全部 Migration 为 V12（agent_run + conversation.processing_state）与 V13（agent_control + work_item + failed_task），无 V14**。
3. 全量回归：`npm run verify`（含 CI 触发）全绿；`TEST-CON-001/002/003/004/005`、`TEST-MIG-001~005`、Java 全量（含 M1~M3 回归）、前端 4 项、Python 全量全绿；selectOne 清零校验通过。
4. 人工验收（Delivery Plan M4 + Quality Spec §16）：按 PRD §13 黄金脚本前 3 步走查（业主发消息 → 客服 Agent 意图识别与状态展示 → 转人工/追问）；AC-006（双意图保留）、AC-007（无依据不编造 → WorkItem 且原消息保留）、AC-008（接管期间 Agent 写工具被拒全链路）验收记录；`FR-CS-003~007` 与 `FR-AGT-001~004`（基础版本）矩阵行状态核对；eval 结果记录。
5. 文档传播：`docs/CURRENT.md`（M4 完成、下一步 M5/M6 并行窗口）、`docs/00-index.md`（活跃计划 P006 状态）、`CHANGELOG.md`（M4 用户可见变化）；Delivery Plan M4 节标记完成、`BLK-DEL-003` 记录 M4 部分关闭；**追踪矩阵核对：FR-CS-003~007 与 FR-AGT-001~004 行状态保持 Ready、TEST 映射与 Quality Spec §19/§21 双向一致（预期无需修改，仅当实现发现映射缺口时更新，如 processingState 断言归属 TEST-CS-001）**（问题 12）；**决策 2 批准时核对 ADR-004 与 System Design §4 的依赖基线记录，若需补充 Checkpoint 依赖（langgraph-checkpoint-postgres 版本）则同步**（问题 13）；本文件归档 `docs/plans/completed/`。（Delivery Plan §2.5/§6.2/M4 节负责人同步已随 ExecPlan 批准时执行，决策 1，此处不重复）
6. 独立复核（按 CONTRIBUTING 规则执行；无其他协作者时由项目负责人安排替代复核人）。

## 7. 编码或实施就绪门禁

1. 关联文档需满足编码门禁：PRD（US-003 Agent 部分、FR-CS-003~007、FR-AGT-001~004 基础、AC-006/007/008、BR-008/009/019/020、NFR-PERF-003/NFR-REL-001/002/NFR-SEC-002）、Product Design（FLOW-003、PAGE-CS-002、PAGE-AGT-002）、Domain Model（ENTITY-CS-003、ENTITY-AGT-002、ENTITY-OPS-001、STATE-CS-001、INV-001/006/007/010/011）、System Design（§3.2/§5.2/§7.4/§9.1/§10/§12.1/§13/§14）、API Contract v1.0.4（Review）、Agent Spec v1.1.0（Active）、Quality Spec（TEST-AGT-001/TEST-SM-003/TEST-REL-001/002/TEST-CON-004/005/TEST-AGENT-001/002 映射），追踪矩阵相关行 Ready。
2. 前置依赖：M3（已完成：对话/消息/接管/知识库/账单摘要）与 M1（Runtime 骨架、serviceAuth、agent_runtime 库与 agent_role）；4b 前置任务已完成：Java reply-message 消息落库（方案 A′，2026-08-22）和 Checkpoint metadata 重启恢复（2026-08-22）。API Contract v1.0.4 当前为 Review，AI Agent Spec v1.1.0 已转 Active。
3. 本 ExecPlan 经项目负责人确认（2026-08-21 批准）；§13 决策 1/2/3 与 ADR-014 已确认；决策 4 仍按原状态等待确认。
4. 每步完成满足 Quality Spec §5 门禁与 `npm run verify` 全绿；Migration 步骤通过空库/增量/RLS 测试；契约步骤通过 `TEST-CON-001/002`；涉及 Agent 的步骤通过 `TEST-AGENT-001/002` eval 阈值与 Python 全量测试。

## 8. 变更传播规则

- 实现中发现契约与 Active 文档冲突：停止扩大修改，按 document-map 先更新权威文档（API 先改 `docs/06-api-contract.yaml` 再重新生成 Client），经项目负责人确认后继续。
- 状态机/权限/数据范围与 Domain Model 冲突：改 Domain Model → Product Design → API → 测试，顺序传播。
- 本计划范围调整：经项目负责人确认后修订本文件并更新 `docs/CURRENT.md`。
- 新依赖：仅决策 2（langgraph-checkpoint-postgres）经项目负责人批准；任何追加依赖必须先记录决策并经项目负责人批准。

## 9. 验证和人工验收方案

- 自动：`TEST-AGT-001`、`TEST-SM-003`、`TEST-REL-001/002`、`TEST-CON-004/005`、`TEST-AGENT-001/002`（eval）、`TEST-MIG-001~005`、SecurityIsolationIntegrationTest 扩展；`npm run verify` 全绿；CI 绿色。
- 人工（Delivery Plan M4 人工验收 + Quality Spec §16）：
  1. 按 PRD §13 黄金脚本前 3 步走查（业主发消息 → 客服 Agent 意图识别 → 转人工/追问），页面 10 秒内显示处理中/结果/等待人工状态（NFR-PERF-003）；
  2. MiMo 真实网关联调一次（真实密钥，mock 网关先行）；
  3. AC-006/007/008 验收记录 + eval 阈值记录（M4-6 清单）。
- 回归范围：M1 全部（登录会话/RLS/验证命令/CI）；M2 登录与台账基础查询；M3 对话/知识库/账单摘要/接管（对话接管、消息、知识库发布链路）；M4 新端点跨 Tenant 负向（Agent 工具入口，M2 决策 3 口径下 Worker/Agent 工具入口收口）。

## 10. 风险与恢复方式

| 风险 | 影响 | 应对 |
|---|---|---|
| 新增 Python 依赖（Checkpoint）兼容性 | agent_runtime 库连接失败 | 决策 2 批准后先行最小连通验证（Saver setup + 空图 checkpoint 往返）；版本与 langgraph 1.2.10 兼容性在 uv.lock 冻结 |
| Checkpoint 丢失/落后 | Run 恢复不完整 | System Design §7.4：Checkpoint 只描述编排进度，丢失只能把相关 Run 降级人工任务，不得从 Checkpoint 倒灌业务状态；Java agent_run 表为权威记录 |
| Model Gateway 结构化输出不可靠（JSON 拼接/枚举越界） | 无效工具调用 | 本地 Schema 校验 + 校验失败降级转人工（Agent Spec §5.4）；单 Run 模型调用 ≤3 次超限强制降级 |
| Runtime 不可用 | 自动回复延迟 | Outbox 保留指数退避重试，业务消息不回滚，核心人工业务不受影响（PRD 异常降级 10）；PAGE 展示 DEGRADED 状态 |
| 接管/暂停门禁漏检 | Agent 越权写消息 | ControlGate 在工具端点强制校验（M3 ConversationControlQueryService + M4 AgentControlQueryService）；TEST-SM-003 全链路负向覆盖（AC-008） |
| 工具端点越权（Run 上下文伪造） | 数据泄露 | Tenant 从 agent_run 表可信记录建立，不信任工具载荷；SecurityIsolation 工具端点跨 Tenant 负向；serviceAuth 失败统一 401（ADR-013） |
| 多意图处理丢失 | AC-006 不符 | 意图识别 Schema 强制 intents 数组 + 复合诉求无法完整理解全部转人工（PRD 异常降级 3）；eval 覆盖多意图用例 |
| 报修/缴费意图在 M4 无 Subgraph 可路由 | 业务缝隙 | 决策 3：M4 阶段转人工（create-work-item），M5/M7 接入 Subgraph 后改跨 Subgraph 协作（分阶段口径，与 AC-008 风格一致） |
| 真实 MiMo 联调受阻 | 交付延迟 | mock 网关先行跑通全链路（Quality Spec 假设 1）；真实网关 M4-6 与 M9 各验证一次，指标问题走降级与人工兜底，不降低 eval 阈值 |
| Dispatcher 调度延迟（fixedDelay=2000） | Agent 响应状态反馈延迟 | 登记 Run 时同步置 processing_state=PROCESSING（页面 10 秒内可见处理中，NFR-PERF-003 满足）；投递与状态回写各约 2 秒延迟在 10 秒窗口内；前端 PROCESSING 期间 2 秒轮询兜底（问题 20） |
| 幂等键冲突（工具幂等与业务幂等共用表） | 误判冲突或重放漏检 | 假设 10：工具幂等键确定性生成 + operation=agent-tool 命名隔离；TEST-REL-001 覆盖工具重试与异载荷冲突（问题 21） |
| selectOne RLS 陷阱（P003 发现 1/10、P004 §10 纪律） | 新端点查询 0 行/崩溃 | 仓库查询禁用 selectOne 一律 selectList 覆盖；本计划完成后 grep 校验清零 |

## 11. 进度

（执行过程中使用带日期的复选框，任务部分完成时拆成"已完成"和"剩余"。）

- [x] 2026-08-21：创建本 ExecPlan（P006-M4）Draft v0.1.0；完成编码就绪检查（无未解决 Blocking）；登记决策 1/2/3/4 与假设 1~10 待项目负责人确认；建议新建分支 `feat/m4-agent-runtime`（与 `feat/m5-repair-and-dispatch` 并行）。
- [x] P006-M4-1a：Migration V12 + agentbridge 模块骨架 + Run 登记服务（processing_state 列 + AgentRunRegistrationService + customerservice 接线 + TEST-CS-001 扩展）。
  - 验证：MigrationTest 12 迁移 + agent_run RLS/约束断言 + ConversationIntegrationTest 10 用例全绿 + ModulithStructureTest 通过 + npm run verify 全绿
  - 任务 spec：`tasks/P006-M4-1a-migration-and-registration.md`
  - 验证证据：`evidence/P006-M4-1a-evidence.md`
- [x] P006-M4-1b：AgentRunDispatcher + RuntimeClient（Java 签名客户端）+ 状态回写 + workflow Run 生命周期（AgentBridgeIntegrationTest 端到端 + TEST-REL-001/002 并发与恢复）。
  - 验证：V12_1 RLS 修正 + ServiceAuthSigner 固定向量测试 + RuntimeClient 三方法 + Dispatcher 双阶段 + ConversationProcessingStateUpdater 回写 + AgentBridgeIntegrationTest 6 用例全绿 + MigrationTest 13 迁移 + InternalServiceAuthTest 12 用例 + ModulithStructureTest 通过 + npm run verify 全绿
  - 任务 spec：`tasks/P006-M4-1b-dispatcher-and-runtime-client.md`
  - 验证证据：`evidence/P006-M4-1b-evidence.md`
- [x] P006-M4-2：Tool API 与 L1/L2/L3 门禁管线（4 工具端点 + 门禁组件 + TEST-AGT-001）。
  - 验证：ReusableBodyRequestWrapper + HmacServiceAuthFilter body 改造 + SecurityConfig 白名单 + 门禁管线组件（ToolContext/AgentRunContextResolver/ToolWhitelist/ControlGate/IdempotentCommand/ToolAuditLogger/ToolPipeline）+ 只读工具端点（ConversationContextQueryService/KnowledgeSearchService/BillSummaryQueryService）+ 写工具端点（MessageSendService 排除 AGENT）+ AgentToolGateIntegrationTest 10 用例 + InternalServiceAuthTest 12 用例 + ModulithStructureTest 通过 + npm run verify 全绿
  - 任务 spec：`tasks/P006-M4-2-tool-api-and-gate-pipeline.md`
  - 验证证据：`evidence/P006-M4-2-evidence.md`
- [x] P006-M4-3：AgentControl 与暂停/接管门禁收口（Migration V13 + 检查服务 + WorkItem/FailedTask 最小服务 + AC-008 全链路）。
  - 验证：Migration V13（agent_control/work_item/failed_task 三表 + RLS）+ AgentControlQueryService + WorkItemService + FailedTaskService + AC-008 全链路（TEST-SM-003）
  - 验证证据：`evidence/P006-M4-3-evidence.md`
- [x] P006-M4-4a：Model Gateway 完整能力 + tool_client + Checkpoint + Runtime 端点（Python 基础设施）。
  - 验证：Python 25 测试全绿 + ruff + mypy --strict
  - 任务 spec：`tasks/P006-M4-4a-model-gateway-tool-client-checkpoint-runtime.md`
  - 验证证据：`evidence/P006-M4-4a-evidence.md`
- [x] P006-M4-4b：客服 Agent Subgraph + Orchestrator 顶层图（Python 业务逻辑，依赖 4a）。
  - 验证：Python 37 测试全绿 + ruff + mypy --strict + 修复 Python DTO 与 OpenAPI 一致性
  - 任务 spec：`tasks/P006-M4-4b-customer-service-subgraph-orchestrator.md`
  - 验证证据：`evidence/P006-M4-4b-evidence.md`
- [x] P006-M4-5：eval 首批与前端 Agent 状态（TEST-AGENT-001/002 + PAGE-CS-002/PAGE-OWN-003 状态轮询 + PAGE-AGT-002 骨架）。
  - 验证：TEST-AGENT-001 23 例全过（P/R = 1.000/1.000）、TEST-AGENT-002 16 例全过（P/R = 1.000/1.000）、编造率 0.000、前端 typecheck/lint/build 全绿、Java 130 测试全绿、契约增量（ConversationDetailResponse.processingState）+ api-client 重新生成 + check:client 通过、PAGE-AGT-002 骨架 + 路由 + 菜单、发现并修复 4b graph.py async lambda bug
  - 任务 spec：`tasks/P006-M4-5-eval-and-frontend-agent-state.md`
  - 验证证据：`evidence/P006-M4-5-evidence.md`
- [x] P006-M4-6：MiMo 真实联调、安全收口与 M4 人工验收传播（SecurityIsolation 扩展 + 全量 verify + 黄金脚本前 3 步 + 文档同步 + P006 归档）。
  - 验证：MiMo 真实连通成功 + eval live 39 用例完成（编造率 0，P/R 如实记录）+ SecurityIsolation M4 负向 + MigrationTest V11→V13_1 + Java 132 全绿 + 前端 16 全绿 + eval mock 39/39 + M4 人工验收记录
  - 任务 spec：`tasks/P006-M4-6-mimo-live-security-and-m4-acceptance.md`
  - 验证证据：`evidence/P006-M4-6-evidence.md`、`evidence/eval-live-2026-08-23.json`

## 12. 发现与意外

（执行过程中记录与原假设不一致的代码行为、Bug、环境限制或工具错误，附简短证据。）

## 13. 决策日志

（决策需项目负责人确认后生效；假设不改变业务含义，记录并等待确认。）

- **决策 1（项目负责人已确认，2026-08-21）**：M4 由项目负责人独立承担全部范围（原分工：项目负责人负责 Agent 运行时底座与 agentbridge 门禁管线、纵向业务负责人负责客服 Agent Subgraph 与 eval 首批；团队调整后由项目负责人统一执行，与 P004 决策 3、P007 决策 1 同模式）；**同步动作在 ExecPlan 批准时立即执行（更新 `docs/09-delivery-plan.md` §2.5 分工、§6.2 并行表与 M4 节负责人），不等 M4-6**。
- **决策 2（项目负责人已确认，2026-08-21）**：新增 Python 生产依赖 `langgraph-checkpoint-postgres`（含 psycopg），用于 `agent_runtime` 库 LangGraph Checkpoint 持久化（System Design §7.4 与 §10.5 已确认 PostgreSQL Checkpointer 为推荐方案）；Checkpoint 表经 PostgresSaver setup 幂等建立（不进入 Flyway，agent_runtime 库由 Python 侧管理）。理由：LangGraph 持久化恢复（L2 interrupt/人工恢复）依赖 Checkpoint 存储，关系库方案符合 ADR-005/010 不引入 Redis 的边界。
- **决策 3（项目负责人已确认，2026-08-21）**：M4 阶段客服 Agent 识别到报修（ROUTE_TO_REPAIR）或缴费/拒缴（ROUTE_TO_COLLECTION）意图时创建人工任务转人工（create-work-item），不接线跨 Subgraph 路由；M5 接入维修 Subgraph、M7 接入财务 Subgraph 后改为跨 Subgraph 协作（Agent Spec §9.1 分阶段口径，与 AC-008 分阶段验收风格一致）。理由：维修/财务 Subgraph 与对应业务模块在 M5/M7 建立，M4 不存在可路由目标；转人工保证业务不丢且符合"多意图全部保留并分别关联流程"。
- **决策 4（待项目负责人确认）**：`AgentRunDispatcher` 采用独立调度组件（`@Scheduled fixedDelay=2000`），不复用 `WorkerDispatcher` 的 workflow_task 领取路径。理由：agent_run 表自带 Run 专属状态机（QUEUED→RUNNING→WAITING_APPROVAL/WAITING_HUMAN→SUCCEEDED/FAILED/CANCELLED）与 Runtime 交互语义（提交 + 轮询回写），与 workflow_task（PENDING→RUNNING→SUCCEEDED/RETRY_WAIT/FAILED）语义不同；两者共享同一领取模式（SKIP LOCKED + 数据库租约 + at-least-once，System Design §10.2），workflow_task 仍承载业务任务（导入/扫描等）。轮询间隔 fixedDelay=2000 毫秒：登记 Run 时同步置 processing_state=PROCESSING（页面 10 秒内可见处理中），投递与状态回写各约 2 秒延迟，满足 NFR-PERF-003（问题 8/9/20）。
- **决策 5（已确认，2026-08-22，ADR-014）**：四个 Agent Tool 采用安全语义优先的唯一契约：query-context 只传 conversationId；knowledge-search 使用 query + limit（默认 5，范围 1~10）；reply-message 使用 conversationId/content/kind，可选 followUpQuestions/sources；create-work-item 保留 type/objectId/summary/attachmentIds。Java/Python/OpenAPI 不得各自兼容冲突格式。**已落地：API Contract v1.0.4、Python DTO 已修复。**
- **决策 6（已确认，2026-08-22，ADR-014）**：Runtime 重启恢复以 Checkpoint metadata 为权威，必须读取并校验 pending_approval_request_id、pending_action_type、pending_target_id、pending_target_version 后复用同一 thread_id/agent_run_id；无 metadata 读取能力时停止，不退化为重建 Run。**已落地：Checkpoint metadata 重启恢复已完成。**
- **前置任务 1（已完成，2026-08-22）**：真实 Java reply-message 消息落库由 `tasks/P006-M4-4b-pre-java-reply-message.md` 独立完成；方案 A′：Message 新增 reply_kind/follow_up_questions/sources 三个可空字段（V13_1），幂等 Mapper 对齐 (tenant_id, key) 表结构，修复 JSON 序列化和统一事务边界。验证证据：`evidence/P006-M4-4b-pre-java-reply-message-evidence.md`。
- **前置任务 2（已完成，2026-08-22）**：Checkpoint metadata 重启恢复由 `tasks/P006-M4-4b-pre-checkpoint-metadata-recovery.md` 独立完成；Run metadata 持久化到 Checkpoint metadata dict，支持进程重启后从 Checkpoint 重建进程内缓存。验证证据：`evidence/P006-M4-4b-pre-checkpoint-metadata-recovery-evidence.md`。
- **假设 1**：`create-work-order` 工具端点（agentCreateWorkOrder）依赖 workorder 模块（M5），M4 不实现该端点；Agent 工具端点按依赖分阶段接线——M4 实现 query-context/knowledge-search/reply-message/create-work-item 四个，M5 实现 create-work-order/auto-assign-work-order/request-approval 三个；TEST-CON-005 相应分阶段断言。
- **假设 2**：意图（intent）落库方式：Agent Run 模型输出（intents 数组）由 agentbridge 在 Run 结束时内部写入 intent 表（M3 建表预留，字段为 M4 预留；无公开端点，符合 M3 决策 2"意图标注 API/UI 不在 M3 建立"）；AC-006 多意图关联以 intent 记录 + Run 载荷体现。
- **假设 3**：Agent 消息业务状态驱动：reply-message kind=ANSWER → conversation status=WAITING_OWNER；kind=CLARIFY → WAITING_STAFF（M3 假设 4 口径："WAITING_STAFF 由 M4 Agent 追问产生"）。
- **假设 4**：客服补录消息（channel 非 OWNER_WEB）触发 Agent Run 的口径（Agent Spec §6.3）：对话未被接管且未暂停时登记；HUMAN_TAKEOVER 或 PAUSED 时不登记（AC-008）。
- **假设 5**：Java 侧 serviceAuth 签名客户端为新建组件（P002-M1-4 只有验签 filter 与 Python 签名客户端），复用既有密钥配置/NonceStore，签名算法与 ADR-013 一致；TEST-CON-004 增补 Java 签名客户端正反用例。
- **假设 6**：AgentControl 的 AGENT 级 scope_id 使用预置 UUID 常量映射 agent_type（CUSTOMER_SERVICE/WORK_ORDER/COLLECTION 各一个固定 UUID，契约 scopeId 为 uuid 类型）；OWNER/CONVERSATION/COLLECTION 级分别用 owner_account_id/conversation_id/collection_task_id。
- **假设 7**：M4 审计以结构化日志 + agent_run 表承载（AuditEvent 表 M8 落地，Quality Spec §10 口径与 P004-M3-5 一致）；工具调用审计包含 correlation_id、agent_run_id、工具名、风险等级、结果与脱敏摘要。
- **假设 8**：`processingState` 数据来源为 `conversation.processing_state` 列（Migration V12 新增，默认 RESULT），由 agentbridge 登记/回写更新；契约 `OwnerConversationResponse.processingState` 按列值返回。
- **假设 9**：`AgentContextResponse.workOrders/disputes` 契约字段非 required，M4 阶段返回空数组 `[]`（而非 null），避免模型上下文 null 处理歧义；workorder 数据 M5 接线、disputes 数据 M7 接线（与假设 1 同族）。
- **假设 10**：工具幂等键确定性生成（SHA-256(agentRunId|toolName|payload)）并在幂等记录中标记 operation=agent-tool，与业务幂等键（导入/对话）命名隔离；同 agent_run_id 同工具重试命中首次结果，同键异载荷 409（System Design §9.1 三态）。

## 14. 结果与复盘

（在重要里程碑和计划完成时记录已实现结果、剩余差距、验证证据和经验。）

## 15. 修订记录

- 2026-08-21：创建初版计划，作为 Delivery Plan M4 里程碑的实施 ExecPlan（P006）；完成编码就绪检查（无未解决 Blocking）并登记决策 1/2/3（单人承担、Checkpoint 新依赖、报修/缴费意图 M4 阶段转人工）与假设 1~8 待项目负责人确认；与 M5（P007）的并行关系与模块边界登记在 §2/§3/§6。
- 2026-08-21：深度审查修订（21 项问题逐项处置）：M4-1 拆分为 1a（Migration + 登记服务）/1b（Dispatcher + RuntimeClient + 状态回写）、M4-4 拆分为 4a（Model Gateway/tool_client/Checkpoint/Runtime 端点基础设施）/4b（客服 Subgraph + Orchestrator 业务逻辑）；补 agentbridge.api（AgentRunRegistrationService/AgentControlQueryService）与 operations.api（WorkItemService）接口清单、`prompts/cs-v1.txt` 文件位置、AdminLayout 菜单配置；补 TEST-CS-001 processingState 扩展、AgentBridgeIntegrationTest 生命周期端到端、TEST-REL-001/002 Dispatcher 并发与恢复用例、Modulith 结构验证；钉死 Dispatcher 独立组件与 fixedDelay=2000（决策 4）、工具幂等键命名隔离（假设 10）、AgentContext 空数组口径（假设 9）、前端 2 秒轮询口径；风险表补调度延迟与幂等键冲突两行；eval runner 独立运行不进常规 verify；决策 2 补 ADR-004/System Design §4 依赖基线核对动作；M4 全部 Migration 明确为 V12/V13 无 V14。
- 2026-08-21：三轮深度审查通过（42 项改进建议均为 ⚠️ 级别，无 ❌ 级别必须修改项）；原计划状态从 Draft 修改为 Active v1.0.0。2026-08-22 因 4b 契约、Java reply-message 前置和 Checkpoint metadata 恢复新增执行门禁，4b Spec 单独保持待确认。
- 2026-08-21：项目负责人确认决策 2（langgraph-checkpoint-postgres 依赖）与决策 3（报修/缴费意图 M4 阶段转人工）；三个决策全部生效。
