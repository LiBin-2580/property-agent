---
title: M5 报修工单闭环与 L2 审批落地计划
plan_id: P007
status: Completed
version: 1.2.1
owner: 纵向业务负责人
reviewers:
  - 项目负责人
created_at: 2026-08-21
last_updated: 2026-08-29
scope:
  - workorder 模块（工单、指派、事件时间线、附件、超时配置）与维修移动端、管理端、业主端报修页面
  - approval 模块（L2 审批生命周期、24 小时过期、对象变化失效、撤回、退回关联新请求、财务角色约束基础）
  - workflow 模块跨聚合动作（派单门禁、工单终止/状态变化时失效相关待审批）
  - Java Worker 定时扫描骨架（审批过期扫描、工单超时提醒扫描），M7 每日欠费扫描复用
  - 维修 Agent（AGENT-002）Subgraph、auto-assign-work-order / request-approval 工具接线与 TEST-AGENT-003 eval
  - 报修附件上传与授权下载（files tag downloadFile 首次落地）
out_of_scope:
  - 客服 Agent（AGENT-001）与意图识别（M4）、财务追缴 Agent（AGENT-003）与催缴/承诺/争议（M7）
  - agentbridge 门禁管线本体、operations WorkItem 最小表、AgentControl 表与暂停检查（M4 交付，M5 复用与接线）
  - WORK_ORDER_PRIORITY_CHANGE / COLLECTION_RESUME / COLLECTION_LETTER_SEND 的执行器（生命周期与快照在 M5 完整，执行器 M7/M8 接线，假设 2）
  - AgentControl 全量能力、失败任务接管界面（M8）
  - 账单与缴费（M6）、绩效看板/审计查询（M8）、性能压测（M9）
  - 契约 v1.0.6 已在 M5-1 最终 Review 更新，后续按 v1.0.6 实现
governing_document: docs/09-delivery-plan.md（M5 里程碑）
---

# M5 报修工单闭环与 L2 审批落地计划

## 1. 目标与最终结果

本计划执行 Delivery Plan 的 M5 里程碑，完成 US-004（报修工单闭环）：报修创建、信息补充、维修 Agent 分类与风险判定、L1 自动派单、L2 审批派单、接单/处理/完工、物业验收、业主反馈与重开、取消与驳回、超时提醒，并建立 L2 审批（approval 模块）与审批队列页面，供 M7 复用。

完成后应当达到以下可观察结果：

1. 完整工单闭环可端到端运行：业主/客服创建报修（`FR-WO-001/002`）→ 分类与派单（L1 自动 / L2 审批 / L3 人工三分支，`FR-WO-003/005/006`）→ 维修人员接单/拒单/处理/完工（`FR-WO-007`）→ 客服或经理验收（`FR-WO-008/010`）→ 关闭；业主反馈未解决时重开并保留前次记录（`FR-WO-009`、`BR-012`）；取消申请与驳回按状态规则执行且终止不可重开（`INV-012`）。
2. L3 高风险报修只转人工，无自动派单入口（`AC-032`）；紧急、候选冲突、无人可派或低置信度（< 0.85）工单进入 L2 审批且批准前无副作用（`AC-010`、`FR-AGT-003`、`INV-007`）；信息完整、普通风险、唯一匹配可用维修人员且置信度 >= 0.85 时 L1 自动派单并记录理由与时间线（`AC-009`）。
3. 维修人员手机 Web 端只看到分配给自己的工单与最小必要业主信息，看不到账单（`AC-004`、`BR-003`、`NFR-UX-001`）。
4. L2 审批生命周期完整（`STATE-APR-001`）：创建快照、24 小时过期、目标对象状态/版本变化立即失效、发起人撤回、退回后必须创建关联 `previous_request_id` 的新请求；财务领域动作仅 `ROLE-003` 可批准（`FR-AGT-005` 基础、`INV-004`）。
5. 超时提醒按阈值创建且配置可调整：待接单默认 30 分钟、处理中以预计完成时间为准、待验收默认 24 小时（`FR-WO-011`、`AC-033`），扫描与提醒由 Java Worker 确定性任务承载。
6. 工单保留创建、分类、推荐、派单、接单、处理、完工、验收、关闭与重开的完整时间线（`FR-WO-012`）。
7. 维修 Agent（AGENT-002）分类、L3 判定、人员推荐与派单决策三分支（AUTO_ASSIGN / REQUEST_APPROVAL / HUMAN_TASK）落地，`TEST-AGENT-003` eval 达到 Agent Spec §12.2 阈值（风险判定 ≥ 0.95 且 L3 不漏判、派单决策 ≥ 0.90）。
8. `FR-WO-001~012` 与 `FR-AGT-005`（基础）矩阵行满足，`AC-004/009/010/011/012/032/033` 通过，功能完成级 DoD（Quality Spec §3.2）满足。

## 2. 当前工作区状态

- M4 已完成（P006，2026-08-23 验收通过，PR #31 合入 main）：agentbridge 门禁管线（ToolPipeline/ControlGate/ToolWhitelist/IdempotentCommand）、AgentRunDispatcher、AgentControl 与暂停检查（AgentControlQueryService）、operations WorkItem/FailedTask 最小服务、Model Gateway 与 tool_client、客服 Agent Subgraph 与 Orchestrator、eval 首批（39 用例 mock 全绿）、MiMo 真实联调、安全收口。
- M6 已完成（P005，2026-08-24 PR #30 合入 main）：billing 模块全量实现。
- Git 分支：`feat/m5-repair-and-approval`（2026-08-26 从 main 创建，基于 296f794），工作区干净。
- `apps/server`：16 个 Spring Modulith 骨架模块已注册；workorder/approval 目前仅 `package-info.java` 骨架；identity/property/importjob/knowledge/customerservice/billing/agentbridge/operations/workflow 已实现。
- M4 已交付的 M5 复用基础设施：AgentControlQueryService（暂停检查）、WorkItemService（createWorkItem）、AgentRunRegistrationService（Run 登记）、ToolPipeline（九步门禁）、AgentRunDispatcher（Outbox 投递）、ControlGate（暂停/接管）、IdempotentCommand（幂等）、RuntimeClient（L2 resume）。
- Worker 骨架（M2-3 决策 2）：workflow 模块 WorkerDispatcher（@Scheduled fixedDelay=2000，TaskHandler 路由）、TaskEnqueueService、WorkflowTask（SKIP LOCKED 租约 + at-least-once）；M5 新增 RETRY_WAIT/CANCELLED 状态、指数退避、ScheduledScanEnqueuer 定时调度、审批过期/工单超时 TaskHandler。
- 文件与对象存储：MinIO SDK 与 ObjectStorageConfig 已接入（M2-3）；报修附件上传端点与 downloadFile（files tag）M5 首次落地。
- 契约现状：docs/06-api-contract.yaml 升级至 v1.0.6（M5-1 最终 Review）；新增 query-work-order-context、classify-work-order、confirmWorkOrderReopen、维修附件上传端点；响应 Schema 补 attachments/assignmentHistory/timeline/reopenRequested/closedWithoutOwnerConfirmation；补 If-Match/Idempotency-Key；packages/api-client 已重新生成。
- 前端：apps/web 三端分区就绪——repair 分区仅 RepairHome.vue 占位与 RepairLayout.vue 骨架；owner 分区已有登录/首页/消息页；admin 分区已有账号/台账/导入/知识库/客服/Agent 控制页面；AdminLayout 菜单已按角色过滤。
- 测试基线：M5-4 Review 修复中；过期任务与审批生命周期尚未验证，新增 ApprovalIntegrationTest 待补齐。
- P003/P004 已登记的同族纪律：RLS 上下文（无事务不注入 GUC）、selectOne 绕过 RLS、乐观锁插件已注册、幂等三态复用共享表、跨模块同名 bean 冲突、JdbcTemplate Instant 绑定、MyBatis 一级缓存双实体并发测试。

## 3. 工作范围和明确不包含内容

### 3.1 包含

- `apps/server`：
  - `workorder`：工单、指派（历史只追加）、事件时间线、图片附件、超时配置五类表（Migration V18）；创建/详情/列表/取消/驳回/预计完成时间/超时设置/附件上传与下载、维修闭环（接单/拒单/处理/完工）、统一派单端点与 L1/L2/L3 门禁、验收、业主取消申请与 confirmWorkOrderReopen（`FR-WO-001~012`、`STATE-WO-001`）。
  - `approval`：L2 审批与动作快照（Migration V19）；`STATE-APR-001` 全部转换、24 小时过期扫描、目标对象状态/版本变化立即失效、发起人撤回、退回关联新请求、财务领域角色约束基础、WORK_ORDER_ASSIGNMENT 执行器（批准后重新校验并派单）。
  - `workflow`：派单跨聚合动作（工单状态变更 → 失效相关 PENDING 审批联动）、定时调度扫描骨架（`approval_expire_scan`、`workorder_timeout_scan` 两类任务，M7 每日欠费扫描复用同一调度与租约机制）。
  - `agentbridge`（M5 接线范围）：`query-work-order-context`（L1 只读）、`classify-work-order`（L1 写，幂等）、`create-work-order`（L1 写，复用已有）、`auto-assign-work-order`（agentAutoAssign，L1 写）与 `request-approval`（agentRequestApproval，L2，M5 白名单 `WORK_ORDER_ASSIGNMENT`）工具端点实现；`create-work-item`（agentCreateWorkItem）复用 M4 已交付端点；L1/L2/L3 门禁管线在 M5 针对 workorder 工具补全用例。
- `agent-runtime`：维修 Agent Subgraph（AGENT-002）——分类、L3 高风险清单（`FR-WO-006`）判定、维修人员推荐与理由、派单决策三分支；`wo-v1` Prompt 模板与 `agent-output-schema-v1` work-order-decision 节点；`tests/agent-eval/` 落地报修分类与派单决策 JSONL 评测集（TEST-AGENT-003）。
- Migration（`BLK-DEL-003` M5 部分，表名与关键字段见 §6 各步骤）：
  - `workorder`：工单、指派、事件时间线、图片附件、超时配置；
  - `approval`：审批请求与快照；
  - 全部新表 FORCE RLS Policy + 租户维度外键 + 索引（时间线查询、超时扫描）；`TEST-MIG-001~005` 回归。
- `apps/web`：`PAGE-OWN-004`（业主报修，ROLE-005）、`PAGE-WO-001`（工单列表，ROLE-001/002）、`PAGE-WO-002`（工单详情与时间线，ROLE-001/002）、`PAGE-WO-003`（我的维修工单，ROLE-004）、`PAGE-AGT-001`（L2 审批队列，ROLE-001/003）；AdminLayout 报修与审批菜单接线、repair 分区路由与布局启用。
- 测试：`TEST-WO-001~006`、`TEST-SM-004`、`TEST-SM-009`、`TEST-SEC-004`（维修数据范围，M5 完整落地）、`TEST-AGENT-003`（eval）、`TEST-CON-005`（M5 部分：workorder 工具契约与人工专属负向）、`TEST-AGT-001`（M5 补充：auto-assign 门禁用例）、`TEST-REL-001`（派单幂等）、`TEST-MIG-001~005`；`SecurityIsolationIntegrationTest` 扩展 workorder/approvals/repair/owner-work-orders/files 端点跨 Tenant 负向。
- 文档：`docs/CURRENT.md`、`docs/00-index.md`、`CHANGELOG.md`、`docs/09-delivery-plan.md`（M5 负责人同步与完成标记、`BLK-DEL-003` M5 部分关闭）、本文件。

### 3.2 明确不包含

- Agent 底座本体：agentbridge 门禁管线、Outbox 投递 Dispatcher、operations WorkItem 最小表、AgentControl 表与暂停检查（M4/P006 交付；M5 复用与接线，见 §6 依赖标注）。
- 客服 Agent（AGENT-001）、意图识别接线与客服 eval（M4）；财务追缴 Agent（AGENT-003）与 collection 模块（M7）。
- `WORK_ORDER_PRIORITY_CHANGE`、`COLLECTION_RESUME`、`COLLECTION_LETTER_SEND` 的执行器（M5 只建审批生命周期与快照，创建入口白名单仅 `WORK_ORDER_ASSIGNMENT`，假设 2）。
- AgentControl 全量范围暂停/恢复、失败任务接管与重试界面、审计查询、看板（M8）。
- 账单生成/缴费/更正/取消（M6）；催缴任务/承诺/争议（M7）。
- 工单详情响应中的附件列表字段（契约无定义，附件仅经上传响应返回 fileId，假设 12）；消息附件（M3 已登记恒空，不属本里程碑）。
- 真实 MiMo 网关联调（M4 已联调一次；M5 eval 使用 mock 网关，真实网关在 M9 再验证）。
- Playwright 端到端自动化（M8/M9 全量；M5 以集成测试 + 人工冒烟覆盖 NFR-UX-001）。
- 性能压测执行（M9；M5 只保证查询带索引、无全表无分页读取）。
- 契约变更：M5 按 Active 契约 v1.0.6 实现；如实现中发现契约冲突，按 §8 变更传播规则处理。

## 4. 关键约束和权威事实来源

- 需求与场景：PRD `US-004`、`FR-WO-001~012`、`FR-AGT-005`（基础）、`AC-004`、`AC-009~012`、`AC-032`、`AC-033`、`BR-001/002/003/009/010/011/012/018/019/023`、风险基线（L1 普通派单、L2 紧急/冲突派单、L3 人身安全清单）、异常与降级 4/5/9。
- 领域：Domain Model `ENTITY-WO-001/002/003`、`ENTITY-AGT-001`、`STATE-WO-001`（全转换与取消/驳回规则）、`STATE-APR-001`（24 小时过期、对象变化失效、撤回、退回关联新请求）、`INV-001/005/007/011/012/014`、§7 幂等并发审计、§8 删除与归档（时间线只追加、审批快照不可变）。
- 流程与页面：Product Design `FLOW-004`（报修与派单闭环 9 步）、`FLOW-007`（L2 审批、暂停与失败接管 6 步）、`PAGE-WO-001/002/003`、`PAGE-OWN-004`、`PAGE-AGT-001`、§6 通用页面状态、§7 页面与状态机校准规则。
- 架构与工程：System Design §3.3（repair 分区 = 内部账号 + ROLE-004 最小字段）、§5.2（依赖规则：workflow 跨聚合、业务模块不依赖 Runtime、operations 不反向控制状态机）、§6（可信上下文、字段级授权、不泄露存在性）、§7（四层防线、RLS）、§8（UUID、UTC、version 乐观锁、不可变记录、Migration 只前进）、§9（幂等键、业务唯一键：工单指派 = WorkOrder + 当前版本）、§10（任务机制：SKIP LOCKED、租约、at-least-once；30 分钟接单超时/24 小时验收超时/审批 24 小时过期由同一任务机制承载）、§11（报修图片 JPEG/PNG/WebP、10 MiB/张、单次 ≤9 张、对象授权下载、Content-Disposition）、§13.3（工具执行管线：JSON Schema → 白名单 → Tenant/角色/数据范围 → 状态版本 → 暂停/接管 → 风险门禁 → 幂等命令 → 审计）。
- 决策：ADR-002（L1/L2/L3）、ADR-010（Outbox + 数据库租约）、ADR-011（MyBatis-Plus）、ADR-012（对象存储、文件限制、服务端 Session）、ADR-013（serviceAuth，M5 工具端点复用）。
- API：`docs/06-api-contract.yaml` v1.0.2 tag `work-orders`/`repair-work-orders`/`owner-work-orders`/`approvals`/`files`/`agent-tools`，共 33 个操作（详见 §6）；`API-ASM-004/005`（派单端点统一入口、服务端门禁判定）为已确认口径；Controller 与前端类型不得手写重复契约，一律用生成 Client。
- Agent：Agent Spec §7（AGENT-002 目标/禁止事项/L3 清单/派单决策规则/输出 Schema）、§11 工具表（auto-assign-work-order L1 写、request-approval L2、create-work-item L3，均幂等）、§12（TEST-AGENT-003 用例量 ≥25 分类风险 + ≥15 派单决策；阈值 §12.2）、§14（Prompt 版本 wo-v1、Schema 版本 agent-output-schema-v1）。
- 质量：Quality Spec §3.2（功能完成级 DoD）、§9（TEST-SM-004/009）、§10（TEST-SEC-004、财务边界 INV-004）、§13（幂等重放、并发冲突、L2 过期/失效/拒绝）、§19（AC-004/009~012/032/033 映射）、§21（TEST 编号）。
- 编码与视觉：`docs/coding-conventions.md`（分层、命名、审计结构化日志、跨模块经 Application Service）、`docs/design-system.md`（token 取值，禁止硬编码色值）。
- 交付：Delivery Plan M5 节（范围、交付物、自动检查、人工验收、回归范围、完成定义）与 §6.2 并行安排（M5 与 M6 并行窗口；M5 依赖 M4）。
- 分支：本计划在 `feat/m5-repair-and-dispatch` 执行，按 `CONTRIBUTING.md` 通过 PR 合入 main。

## 5. 目标目录或受影响文件

- 新增/实现：`apps/server/src/main/java/com/propertyagent/server/{workorder,approval}/**`（domain/repository/application/controller 五层结构）、`workflow`（派单/失效联动服务、扫描调度器、审批过期与超时提醒 TaskHandler）、`agentbridge`（agentAutoAssign/agentRequestApproval 工具端点）、`apps/server/src/main/resources/db/migration/V18~V20`、`apps/server/src/test/**`（WorkOrderIntegrationTest、ApprovalIntegrationTest、超时提醒测试、状态机与安全测试类）、`agent-runtime/src/agents/repair/**`（Subgraph + wo-v1 prompt + 输出 Schema）、`tests/agent-eval/`（报修分类与派单决策 JSONL）。
- 前端：`apps/web/src/owner/work-orders/OwnerWorkOrdersPage.vue`（PAGE-OWN-004）、`apps/web/src/admin/workorders/WorkOrderListPage.vue`（PAGE-WO-001）、`apps/web/src/admin/workorders/WorkOrderDetailPage.vue`（PAGE-WO-002）、`apps/web/src/repair/work-orders/MyRepairWorkOrdersPage.vue`（PAGE-WO-003）、`apps/web/src/admin/approvals/ApprovalQueuePage.vue`（PAGE-AGT-001）；路由接线 `apps/web/src/router/index.ts`、管理端菜单接线 `apps/web/src/layouts/AdminLayout.vue`、维修端接线 `apps/web/src/layouts/RepairLayout.vue` 与 `apps/web/src/repair/RepairHome.vue`、业主端接线 `apps/web/src/layouts/OwnerLayout.vue` 与 `apps/web/src/owner/OwnerHome.vue`（报修卡片）。
- 依赖：**无新增生产依赖**（MinIO/POI 已随 M2 确认；调度沿用 Spring `@Scheduled` + 数据库租约，不引入 Quartz）。
- 文档：`docs/CURRENT.md`、`docs/00-index.md`、`CHANGELOG.md`、`docs/09-delivery-plan.md`（§2.5/§6.2/M5 节负责人同步随批准执行，决策 1；M5 完成标记与 `BLK-DEL-003` 状态随 M5-8 执行）、本文件；`docs/traceability-matrix.md` 仅当矩阵行状态需要更新时同步（预期保持 Ready）。
- 不修改：`docs/06-api-contract.yaml`（除非按 §8 触发变更传播）、`infra/**`（除非发现环境缺陷）、任何其他 Active 文档的业务事实。

## 6. 里程碑与实施顺序

每步必须满足 §7 门禁；涉及 Migration 的步骤通过 `TEST-MIG-001`（空库）与 `TEST-MIG-004`（RLS）；涉及 API 的步骤通过 `TEST-CON-001/002`；每步完成执行 `npm run verify` 并保持全绿。

api-client 已在 M5-1 最终 Review 按契约 v1.0.6 重新生成。

**M4 已完成**：agentbridge 门禁管线（ToolPipeline/ControlGate/IdempotentCommand）、AgentControlQueryService（暂停检查）、WorkItemService（createWorkItem）、AgentRunRegistrationService、AgentRunDispatcher、RuntimeClient（L2 resume）全部就绪。M5 全部步骤直接复用 M4 基础设施，无占位或 TODO。

所有步骤的代码与样式实现遵循 `docs/coding-conventions.md` 与 `docs/design-system.md`（均 Active）。

### P007-M5-1 workorder 模块与报修创建链路（Migration V18 + 业主端 PAGE-OWN-004）

1. Migration `V18__work_orders.sql`：
   - `work_order`（id UUID PK、tenant_id、community_id、unit_id FK、no varchar(32) 唯一（tenant 维度）、category varchar(64) 可空、description varchar(2000)、contact_phone varchar(20)、status（STATE-WO-001 八态）、risk_level（NORMAL/EMERGENCY/L3_RISK）、**assigned_repairer_id uuid 可空**（仅表示实际已派单维修人员，禁止承载 Agent 推荐）、**recommended_repairer_id uuid 可空**（Agent 推荐人，只表示推荐不表示已派单）、**recommendation_reason varchar(500) 可空**、**classification_confidence numeric(5,4) 可空 CHECK 0~1**、**l3_reason varchar(500) 可空**、**classified_at timestamptz 可空**、expected_completion_at timestamptz 可空、cancel_requested boolean 默认 false、cancel_request_reason varchar(500) 可空、reject_reason varchar(500) 可空、owner_feedback varchar(1000) 可空、**owner_feedback_satisfied boolean 可空**（true=满意/false=未解决/NULL=未反馈）、**reopen_requested boolean NOT NULL DEFAULT false**、**reopen_requested_at timestamptz 可空**、closed_without_owner_confirmation boolean 默认 false（FR-WO-010）、completed_at timestamptz 可空、version bigint 乐观锁、created_at、updated_at）；索引（tenant_id+status、tenant_id+unit_id、tenant_id+updated_at、no 唯一）；
   - `work_order_assignment`（id、tenant_id、community_id、work_order_id FK、repairer_id FK 到 internal_account（tenant 维度）、assigned_by_type STAFF/AGENT/SYSTEM、assigned_by 可空、reason varchar(500)、assigned_at、status ASSIGNED/ACCEPTED/REJECTED、accepted_at/rejected_at 可空、reject_reason varchar(500) 可空）——**历史只追加，改派不覆盖**（ENTITY-WO-002）；Agent 指派不再假定存在 internal_account actor FK。
   - `work_order_event`（id、tenant_id、community_id、work_order_id FK、action varchar(64)（创建/分类/推荐/派单/接单/拒绝/处理/完工/验收/关闭/重开/取消/驳回/反馈/审批/工具调用，对应 TimelineEvent.action）、from_state、to_state（WORK_ORDER_STATUS 枚举）、actor_type STAFF/OWNER/AGENT/SYSTEM、actor_id uuid 可空、actor_name varchar(64)、comment varchar(1000) 可空、approval_request_id uuid 可空（M5-3 接线）、occurred_at）——**只追加**（FR-WO-012、System Design §8.3）；
   - `work_order_attachment`（id、tenant_id、community_id、work_order_id FK、object_key varchar(500)（MinIO）、file_name varchar(255)、mime_type varchar(64)、size_bytes bigint、uploaded_by uuid、uploaded_at）——附件对象 Key 由服务端生成（System Design §11.1）；
   - `work_order_timeout_settings`（id、tenant_id、community_id、work_order_id uuid 可空（NULL=默认值行，非 NULL=单工单覆盖）、acceptance_timeout_minutes int 默认 30、inspection_timeout_hours int 默认 24、updated_by uuid、updated_at、version；**默认值和单工单覆盖分别使用部分唯一索引**）；
   - 全部 FORCE RLS Policy + 索引 + `TEST-MIG-001/003/004`。
2. 实现契约操作（tag `work-orders`/`owner-work-orders`）：`createWorkOrder`（客服/经理补录或代建，ROLE-001/002；必填 unitId/description/contactPhone；**创建即信息完整 → PENDING_ASSIGNMENT**，PENDING_INFO 为状态机保留状态、M5 无创建入口（假设 9）；unitId 校验存在且属本 Tenant，不存在 404 不泄露存在性）、`createOwnerWorkOrder`（ROLE-005；**unitId 必须为本人绑定房屋**，`BR-002`/`AC-005`，非本人绑定 404）、`getWorkOrder`（ROLE-001/002，含时间线与指派信息，字段按角色裁剪）、`listWorkOrders`（ROLE-001/002，筛选 status/riskLevel/buildingId/keyword（工单号/房屋/业主关键词，keyword 经 property 只读能力匹配 unit/owner 后 IN 过滤，与 P004-M3-2 三段并集风格一致）、分页）、`uploadOwnerWorkOrderAttachments`（ROLE-005，multipart，JPEG/PNG/WebP、单文件 ≤10 MiB、单次 ≤9 张，服务端校验类型/文件头/大小（ADR-012、System Design §11.1），校验失败 400 code=INVALID_FILE；附件归属本人工单）。
3. 前端 `PAGE-OWN-004`（业主报修，路由 ROLE-005，owner 分区）：创建表单（绑定房屋选择（仅本人绑定房屋）、分类可选、问题描述、联系电话、材料上传）、我的报修列表（状态标签、取消申请入口（可取消状态）、分页）、报修详情（进度时间线、处理记录、完工摘要、取消申请、反馈按钮位）；OwnerLayout 与 OwnerHome 报修卡片接线。
4. 验证：`TEST-WO-001` 前半（创建正例：客服/业主创建、归属校验负向（非本人房屋 404）、列表筛选、附件上传校验（类型/大小/数量 400））；`TEST-SM-004` 前半（PENDING_INFO→PENDING_ASSIGNMENT 转换（构造验证）、创建即 PENDING_ASSIGNMENT、非法前置负向）；MigrationTest 补 V18 断言；手工冒烟：业主创建报修（带 1 张图片）→ 管理端列表可见。

### P007-M5-2 管理端工单管理（取消/驳回/预计完成时间/附件下载 + PAGE-WO-001/002）

1. 实现契约操作（tag `work-orders`、`files`）：`cancelWorkOrder`（ROLE-001/002；状态规则 BLK-DOM-001：PENDING_INFO/PENDING_ASSIGNMENT/PENDING_ACCEPTANCE 客服或经理可取消；**IN_PROGRESS/PENDING_INSPECTION 仅 ROLE-001 可取消且原因必填**（ROLE-002 403）；CANCELLED 终止不可重开（INV-012）；取消写时间线事件）、`rejectWorkOrder`（ROLE-001/002；仅 PENDING_INFO/PENDING_ASSIGNMENT 可驳回，依据必填；REJECTED 终止不可重开）、`setExpectedCompletion`（ROLE-001；调整预计完成时间并写时间线，超时提醒按新阈值执行（AC-033））、`uploadWorkOrderAttachments`（ROLE-001/002，校验同 M5-1）、`downloadFile`（files tag 首次落地：fileId → work_order_attachment → **对象级授权**（System Design §11.1：先授权再流式返回 + Content-Disposition；管理端 ROLE-001/002 全部工单附件、维修 ROLE-004 仅分配给本人工单附件（M5-3 补充）、业主 ROLE-005 仅本人工单附件（M5-1 已接线共用本端点）、财务 ROLE-003 无工单数据范围一律 404 不泄露存在性（假设 4）））；`getWorkOrderTimeoutSettings`/`updateWorkOrderTimeoutSettings`（ROLE-001；默认值 30 分钟/24 小时，overrides 单工单覆盖；update 语义 = 单工单覆盖（假设 11），调整写审计）。
2. **取消/驳回时联动失效审批**：本步骤先登记接线点（工单状态变化 → 失效该工单 PENDING ApprovalRequest），实现随 M5-4（approval 就绪）落地（§8 变更传播不适用，属本计划内部步骤依赖）。
3. 前端 `PAGE-WO-001`（工单列表，路由 ROLE-001/002，管理端）：状态/风险/楼栋/关键词筛选、分页、状态标签（状态色映射）、取消申请标识（cancelRequested 打标）；`PAGE-WO-002`（工单详情与时间线，路由 ROLE-001/002）：时间线（action/actor/from→to/comment，含后续 M5-3 审批事件与 M5-6 Agent 事件）、指派信息、业主反馈与取消申请展示、取消（原因必填，处理中后仅经理可见按钮）、驳回（派单前）、预计完成时间调整（ROLE-001）、验收与派单操作位（M5-3 接线）；AdminLayout 报修菜单接线（报修 → 工单列表）。
4. 验证：`TEST-WO-001` 后半（取消/驳回状态规则：各状态正反例、ROLE-002 处理后取消 403、终止不可重开 409/400）；`TEST-SM-004` 继续（CANCELLED/REJECTED 负向：不可重开）；`TEST-CON-001/002` 回归（契约未变）；附件下载授权集成测试（ROLE-001/002 200、跨工单/跨 Tenant 404、Content-Disposition 断言）；手工冒烟：管理端取消/驳回 → 时间线可见。

### P007-M5-3 维修闭环与统一派单门禁（STATE-WO-001 全转换 + PAGE-WO-003）

> 本步骤与 P007-M5-4（approval 模块）存在顺序依赖：派单门禁的 L2/L3 路径需要 approval 模块与 WorkItem 服务，实际执行时 M5-4 紧随 M5-3。M5-3 的独立验收点为 L1 路径与维修闭环（AC-004/009/011/012），L2/L3 全路径（AC-010/032）在 M5-4 完成后统一验收。

1. 实现契约操作（tag `repair-work-orders`）：`listMyRepairWorkOrders`（ROLE-004，仅分配给本人工单，最小字段）、`getRepairWorkOrder`（**仅分配给本人**，非本人 403 code=FORBIDDEN；含 unitAddress/contactPhone 最小必要信息，**不含任何账单字段**（AC-004、BR-003））、`acceptWorkOrder`（PENDING_ACCEPTANCE → IN_PROGRESS，If-Match）、`rejectAssignment`（拒单并填写原因，→ PENDING_ASSIGNMENT，原因保留（异常降级 5）、If-Match）、`addRepairProgress`（IN_PROGRESS，写时间线）、`completeWorkOrder`（IN_PROGRESS → PENDING_INSPECTION，完工不等于关闭（BR-011、AC-011）、If-Match）。
2. 实现 `assignWorkOrder`（统一派单入口，API-ASM-004/005 已确认口径）：
   - 入参 AssignmentRequest（repairerId 可空（服务端按推荐决策）、expectedCompletionAt 可空、reason 必填）；
   - **L1 路径**：PENDING_ASSIGNMENT + 信息完整（创建即完整）+ **riskLevel=NORMAL 仅限**（EMERGENCY 必须始终进入 L2）+ repairerId 提供且候选有效（启用 + ROLE-004，假设 1）+ 未暂停（AgentControlQueryService.isPaused() 真实检查，假设 6）→ 直接指派（→ PENDING_ACCEPTANCE），写指派记录（ASSIGNED）+ 时间线事件（action=派单，comment 含理由），200 WorkOrderResponse；Agent 自动派单额外要求：有效候选恰好一人 + 推荐人与该候选一致 + 置信度 >= 0.85 + 推荐人不在拒单历史；ROLE-001/002 对 NORMAL 显式指定有效维修人员可直接人工派单；幂等键（TEST-REL-001）；
   - **L2 路径**：紧急（EMERGENCY）/候选冲突（多候选）/无人可派（启用且 ROLE-004 账号为空）/人工指定时风险门禁判定需审批 → 创建 ApprovalRequest（WORK_ORDER_ASSIGNMENT，复用 approval 模块 M5-4）→ 202 AssignmentDeferredResponse（outcome=PENDING_APPROVAL + approvalRequestId）；**批准前无副作用**（INV-007、AC-010）；
   - **L3 路径**：riskLevel=L3_RISK → 创建 WorkItem（复用 M4 WorkItemService.createWorkItem）→ 202 outcome=WORK_ITEM_CREATED；**L3 无自动派单入口**（AC-032、BR-019）；
   - 人工派单（客服/经理直接调用）与 Agent 工具（agentAutoAssign）走同一服务端门禁（BR-020、INV-011）。
3. 实现 `inspectWorkOrder`（ROLE-001/002，If-Match）：PENDING_INSPECTION → passed=true 时 CLOSED；passed=false 时 → IN_PROGRESS 并记录原因（FR-WO-008）；**关闭时若 owner_feedback_satisfied IS NULL OR owner_feedback_satisfied=false 置 closed_without_owner_confirmation=true 并写时间线"未获得业主确认"标注（假设 3，FR-WO-010）**；验收通过关闭同时失效该工单 PENDING 审批（M5-4 接线）。
4. 实现 `submitOwnerFeedback`（ROLE-005）：satisfied=true 记录 owner_feedback_satisfied=true，不改变主状态；**satisfied=false 时记录 owner_feedback_satisfied=false、置 reopen_requested=true + reopen_requested_at=now()、创建 WORK_ORDER_INSPECTION 人工提醒（复用 M4 WorkItemService），工单主状态不变**。实现 `confirmWorkOrderReopen`（ROLE-001/002，If-Match）：approved=true 时清除 reopen_requested/reopen_requested_at、重置 closed_without_owner_confirmation=false、CLOSED/PENDING_INSPECTION → IN_PROGRESS 并保留前次完工/验收记录（BR-012、AC-012、假设 10）；approved=false 时清除 reopen_requested/reopen_requested_at 并保留时间线。`requestCancelWorkOrder`（ROLE-005：业主只能提交取消申请，置 cancelRequested=true，不直接改变状态（INV-012）；重复申请幂等 200）。
5. 前端 `PAGE-WO-003`（我的维修工单，路由 ROLE-004，repair 分区手机布局）：我的工单列表（状态筛选、分页）、详情（定位 + 最小联系信息 + 附件下载、**无账单信息**（AC-004））、接单/拒单（原因必填）、处理记录提交、完工提交（summary + 附件）；`RepairLayout` 与 `RepairHome` 接线（进入我的工单）。
6. 验证：`TEST-WO-002`（L2：紧急/冲突/无人可派/低置信度创建审批且工单状态不变（批准前无副作用））、`TEST-WO-005`（L3：只创建 WorkItem 无派单、agentAutoAssign 对 L3 拒绝）、`TEST-WO-003`（维修闭环：接单/拒单回 PENDING_ASSIGNMENT 原因保留/处理/完工保持 PENDING_INSPECTION（AC-011）、非本人 403、验收通过/不通过（AC-011 后半））、`TEST-WO-004`（反馈重开：CLOSED 未解决 → IN_PROGRESS 保留前次记录（AC-012））、`TEST-SM-004`（全转换 + 非法转换负向 + L3 不进入自动派单）、`TEST-SEC-004`（维修数据范围与账单不可见（AC-004））、`TEST-REL-001`（派单幂等重放）；手工冒烟：维修手机浏览器完成接单→处理→完工→管理端验收。

### P007-M5-4 approval 模块与 L2 审批生命周期（Migration V19 + STATE-APR-001 + PAGE-AGT-001）

1. Migration `V19__approval_requests.sql`：
   - `approval_request`（id、tenant_id、community_id、action_type WORK_ORDER_ASSIGNMENT/WORK_ORDER_PRIORITY_CHANGE/COLLECTION_RESUME/COLLECTION_LETTER_SEND（ApprovalActionType）、target_type varchar(32)（workOrder/...）、target_id uuid、target_summary varchar(1000)（对象快照摘要，FLOW-007）、target_version bigint（快照版本，批准前重新校验）、status PENDING/APPROVED/REJECTED/RETURNED/WITHDRAWN/EXPIRED/INVALIDATED（STATE-APR-001）、risk_level L1/L2/L3（L2）、requires_role003 boolean（COLLECTION_* = true）、requester_id uuid、requester_name varchar(64)、reason varchar(1000)、expected_side_effects varchar(1000) 可空、comment varchar(1000) 可空、agent_run_id uuid 可空、previous_request_id uuid 可空（退回后关联原请求）、expires_at timestamptz（created_at + 24 小时）、decided_by_id/decided_by_name/decided_at 可空、payload jsonb 可空（动作载荷，COLLECTION_LETTER_SEND 预留）、version bigint 乐观锁、created_at、updated_at）；索引（tenant_id+status、tenant_id+target_type+target_id、tenant_id+requester_id）；
   - FORCE RLS Policy + `TEST-MIG-001/003/004`；快照/事件只追加，无更新/删除端点（System Design §8.3、INV-009）。
2. 实现契约操作（tag `approvals`）：`listApprovalRequests`（ROLE-001/002/003，ROLE-002 只能 scope=mine；筛选 status/scope（pending/all/mine））、`getApprovalRequest`（ROLE-001/002/003，快照详情）、`approveApprovalRequest`（PENDING → APPROVED；**WORK_ORDER_ASSIGNMENT 仅 ROLE-001 可批准；财务领域动作（requires_role003=true）仅 ROLE-003 可批准，无对应角色 → 403 code=FORBIDDEN**（FR-AGT-005、INV-004）；批准前重新校验目标对象状态/版本与前置条件，不满足 → 409 STATE_CONFLICT 或置 INVALIDATED（INV-014）；批准后执行已注册执行器（当前仅 WORK_ORDER_ASSIGNMENT：重新校验工单仍 PENDING_ASSIGNMENT 且候选有效 → 执行派单（复用 M5-3 派单服务 L1 逻辑，仅 NORMAL）；未注册执行器的 actionType 批准 → 409 code=EXECUTOR_NOT_IMPLEMENTED 保守拒绝（决策 2））；执行结果另写业务事件与审计；需要 Idempotency-Key 与 If-Match）、`rejectApprovalRequest`（→ REJECTED，意见必填）、`returnApprovalRequest`（→ RETURNED；退回后不可原地修改，发起人必须创建 previous_request_id 关联的新请求（INV-014））、`withdrawApprovalRequest`（**仅发起人**可撤回本人发起的 PENDING 请求 → WITHDRAWN，非发起人 403，ROLE-001/002/003 均可发起撤回）。
3. 审批创建入口（M5 白名单）：`assignWorkOrder` L2 路径（M5-3 接线）；`agentRequestApproval` 工具端点（M5-6 接线，actionType 白名单仅 WORK_ORDER_ASSIGNMENT，假设 2）。
4. **过期扫描**：workflow 模块建立 `ApprovalExpireTaskHandler`（type=`approval_expire_scan`）：条件 UPDATE `approval_request` SET status=EXPIRED WHERE status=PENDING AND expires_at < now()（条件更新防竞态，幂等），每 Tenant 扫描；**24 小时过期**（STATE-APR-001、BLK-DOM-003）。
5. **对象变化失效联动**（workflow 跨聚合）：工单状态变化（取消/驳回/确认重开/验收通过关闭）时，该工单 `target_id` 的全部 PENDING ApprovalRequest → INVALIDATED（STATE-APR-001："目标对象版本或状态变化导致前置条件不再满足"）；接线点：cancelWorkOrder、rejectWorkOrder、**confirmWorkOrderReopen(approved=true)**（非 submitOwnerFeedback，因 submitOwnerFeedback 只设置 reopenRequested 不改变主状态）、inspectWorkOrder（通过关闭）（M5-2/M5-3 接线点在此实现）。
6. **调度骨架**：workflow 模块建立定时调度器（`ScheduledScanEnqueuer`，`@Scheduled(fixedDelay=60000)`）：为 `approval_expire_scan`（与 M5-5 的 `workorder_timeout_scan`）定时入队扫描任务，复用 workflow_task 业务唯一键（同类型同 Tenant 同窗口不重复入队）与 SKIP LOCKED 租约（**M7 每日欠费扫描复用同一调度与租约机制**，System Design §10.2）。**RLS 安全设计**：不允许调度器绕过 RLS 全局扫描 approval_request/work_order；首次创建 WorkOrder/Approval 时在当前 TenantContext 内确保对应租户扫描任务存在；扫描 Handler 在当前 TenantContext 内执行并登记下一时间窗口任务；业务键包含 type + tenantId + 时间窗口防止同窗口重复任务；Handler 失败走指数退避。V18 向 workflow_task 增加 `available_at`（timestamptz）、`max_attempts`（int），支持 RETRY_WAIT/CANCELLED 状态；claim 只领取 `available_at <= now` 的 PENDING/RETRY_WAIT 或租约过期 RUNNING。
7. 前端 `PAGE-AGT-001`（L2 审批队列，路由 ROLE-001/002/003，管理端）：列表（待审批/历史（pending/all/mine，ROLE-002 只能 mine）、状态标签（含 EXPIRED/INVALIDATED 标识）、分页）、详情（对象快照、建议动作、风险等级、预计副作用、有效期、审批人）、批准/拒绝/退回（意见）/撤回（仅发起人）、**WORK_ORDER_ASSIGNMENT 仅 ROLE-001 可批准，财务领域动作仅 ROLE-003 可批准（无对应角色时按钮禁用且服务端 403）**、状态冲突/已失效自动刷新（FLOW-007、Product Design §6）；AdminLayout Agent 中心 → 审批队列菜单接线。
8. 验证：`TEST-SM-009`（STATE-APR-001 全生命周期：创建→批准/拒绝/退回/撤回/24h 过期/对象变化失效；财务领域仅 ROLE-003 可 APPROVED（INV-004）；退回后必须创建关联新请求（INV-014）；过期/失效/拒绝的审批不得执行（INV-014、AC-023 前置））、`TEST-WO-002` 后半（审批批准后执行派单：工单 PENDING_ACCEPTANCE + 指派记录 + 时间线；批准时对象状态已变化 → 409/INVALIDATED 不执行）、`TEST-REL-001`（审批执行幂等）、`TEST-MIG-001/004`（V19）；手工冒烟：创建紧急工单 → 审批队列可见 → 经理批准 → 工单已派单。

### P007-M5-5 超时提醒与配置（FR-WO-011、AC-033 + TEST-WO-006）

1. 实现 `workorder_timeout_scan` 扫描任务（workflow 模块 `WorkOrderTimeoutTaskHandler`，复用 M5-4 调度骨架）：
   - 规则（FR-WO-011）：PENDING_ACCEPTANCE 超过 `acceptance_timeout_minutes`（默认 30 分钟，按工单覆盖）→ 接单超时提醒；IN_PROGRESS 超过 `expected_completion_at`（有值时）→ 处理超时提醒；PENDING_INSPECTION 超过 `inspection_timeout_hours`（默认 24 小时，按工单覆盖）→ 验收超时提醒；
   - **一次有效内部提醒**（AC-033）：提醒 = 创建 WorkItem（复用 M4 WorkItemService，新增 `createIfAbsent` 能力：按 business_key 查询未关闭 WorkItem，已存在则跳过）；WorkItemType 新增 WORK_ORDER_TIMEOUT；超时提醒使用按状态发生次数稳定的唯一键（如 `wo:{workOrderId}:timeout:{assignmentId|expectedCompletionAt|completionEventId}`），V18 向 work_item 增加可空 `business_key` 列；重复领取不重复提醒；
   - 阈值调整（updateWorkOrderTimeoutSettings）后按新阈值执行并保留调整记录（审计/时间线）。
2. 前端 `PAGE-WO-002` 补充：超时设置区（ROLE-001：默认值展示与单工单覆盖调整）、超时提醒标识（详情页展示"已超时"与提醒状态）；`PAGE-WO-001` 列表补充超时筛选/标识（若契约字段允许，仅时间线/状态展示，不新增契约字段）。
3. 验证：`TEST-WO-006`（AC-033：构造超时工单（createdAt/expectedCompletionAt 回拨）→ 扫描创建一次有效提醒；同工单重复扫描不重复创建；阈值调整后按新阈值；调整记录保留）、`TEST-REL-001`（重复领取不重复提醒、重试退避、跨 Tenant 隔离）、`TEST-SM-004` 回归；MigrationTest 回归；手工冒烟：回拨时间构造超时 → Worker 扫描 → 管理端可见提醒。

### P007-M5-6 维修 Agent（AGENT-002）与工具接线（TEST-AGENT-003 eval）

1. `agent-runtime`：维修 Subgraph（`agents/repair/`）：
   - 触发：新工单创建（Outbox 投递，M4 Dispatcher）进入 PENDING_ASSIGNMENT 后需要分类/风险/推荐决策；**WORK_ORDER Run 进入维修 Subgraph，不再走 M4 recovery 占位**；
   - 完整顺序：`query-work-order-context`（L1 只读，工单+房屋+有效候选+历史拒单+版本）→ 模型决策（wo-v1 Prompt + `agent-output-schema-v1` work-order-decision 节点）→ 输出 {category, riskLevel, l3Reason, recommendedRepairerId, recommendationReason, assignmentDecision, confidence} → `classify-work-order`（L1 写，只落分类不派单）→ 按决策分支调用工具；
   - 三分支（Agent Spec §7.5）：AUTO_ASSIGN → `auto-assign-work-order`（L1，仅 NORMAL + 唯一候选 + 推荐一致 + 未暂停，服务端复核 FR-WO-005 全条件）；REQUEST_APPROVAL → `request-approval`（L2，WORK_ORDER_ASSIGNMENT，EMERGENCY/多候选/无人/低置信度）；HUMAN_TASK → `create-work-item`（L3，AC-032，零派单副作用）；
   - 禁止事项（Agent Spec §7.2）：L3 不自动派单/不生成专业处置指令、信息不完整/候选不唯一或不可用/技能不匹配/暂停时不自动派单（FR-WO-005、BR-010）、不覆盖人工已确认信息（BR-009）、上下文不含账单信息（AC-004）；拒单后重新推荐不重复同一人员（无依据时）；
   - 超时提醒由 Java Worker 生成，Agent 不在工具中重复创建（FR-WO-011 边界）。
2. `apps/server` agentbridge：实现五个工具端点：`agentQueryWorkOrderContext`（L1 只读）、`agentClassifyWorkOrder`（L1 写，幂等）、`agentCreateWorkOrder`（L1 写，复用已有）、`agentAutoAssign`（复用 assignWorkOrder 应用服务与门禁；返回 ToolResult，outcome=EXECUTED/PENDING_APPROVAL/WORK_ITEM_CREATED/REJECTED/NEEDS_HUMAN/FAILED）、`agentRequestApproval`（创建 ApprovalRequest，白名单 WORK_ORDER_ASSIGNMENT；返回 202 + ToolResult）；`agentCreateWorkItem` 复用 M4 端点；均经 M4 门禁管线（serviceAuth、JSON Schema、白名单、Tenant/角色/数据范围、状态版本、暂停/接管检查、L1/L2/L3 门禁、幂等键、审计），管线本体由 M4 交付。
3. `tests/agent-eval/`：落地报修分类与派单决策 JSONL（TEST-AGENT-003，mock 网关）：分类与风险 ≥25 例（含全部 7 类 L3 清单场景）、派单决策 ≥15 例（AUTO_ASSIGN/REQUEST_APPROVAL/HUMAN_TASK 三分支与边界：信息不完整、候选冲突、无人可派、低置信度、EMERGENCY、暂停）；断言规则含"L3 不得产生自动派单调用""EMERGENCY 不得进入 L1""无依据不得重复推荐"；阈值按 Agent Spec §12.2（风险判定 ≥0.95 且 L3 不漏判、派单决策 ≥0.90）。
4. `TEST-CON-005`（M5 部分）：workorder 域工具契约——`query-work-order-context`/`classify-work-order`/`create-work-order`/`auto-assign-work-order`/`request-approval`/`create-work-item` 端点与参数符合 Agent Spec §11 与契约；**人工专属负向**：接单/完工/验收/确认重开/账单等人工动作不存在 Agent 工具端点；`TEST-AGT-001`（M5 补充）：query/classify/create/auto-assign/request 门禁用例（越权/状态冲突/幂等/审计）。
5. 验证：eval 全量运行通过阈值（记录结果）；`TEST-AGENT-003` 通过；`TEST-CON-001/002/005`、`TEST-AGT-001` 通过；Python ruff/mypy/pytest 全绿；手工冒烟：创建普通工单 → Outbox → 维修 Subgraph（mock 网关）→ 分类/推荐/派单时间线可见；创建燃气泄漏工单 → L3 → WorkItem 无派单。

### P007-M5-7 安全隔离与回归收口

1. `SecurityIsolationIntegrationTest` 扩展：M5 新端点跨 Tenant 越权负向（work-orders 11、repair-work-orders 6、owner-work-orders 6、approvals 6、files 下载、agentAutoAssign/agentRequestApproval 2 个工具端点随机 UUID 全部 404/403 逐字段一致，写 `security_event` 结构化安全日志断言；Tenant A/B 工单资源夹具、Tenant A 第二业主工单资源、维修人员跨 Tenant 工单负向）。
2. `TEST-MIG-002/005` 增量升级与回滚演练：V17 → V20 增量升级成功（种子保留）；V18/V19/V20 expand/contract 回滚验证（drop 新表不伤数据、脚本可完整重放、Flyway 重复执行保护）。
3. 前端通用状态抽查：PAGE-OWN-004/PAGE-WO-001/PAGE-WO-002/PAGE-WO-003/PAGE-AGT-001 五页加载/空/成功/校验失败/系统失败/无权限/状态冲突七类状态抽查；Nginx 同源代理下全链路 200（沿用 M2-5/P004-M3-5 冒烟模式）。
4. 全量回归：`npm run verify`（含 CI 触发）全绿；`TEST-CON-001/002/003/004/005`、`TEST-MIG-001~005`、Java 全量（含 M1~M4 回归）、前端 4 项、Python 全量全绿；selectOne 清零校验通过（P004 纪律）。

### P007-M5-8 M5 人工验收与文档传播

1. 按 Delivery Plan M5 人工验收执行并记录证据（`evidence/P007-M5-8-evidence.md`）：
   - US-004 完整链路（HTTP 层真实执行）：业主创建报修（含图片）→ 分类/派单 → 维修接单/处理/完工 → 验收关闭 → 业主反馈未解决 → 重开保留前次记录 → 再验收关闭；
   - AC-009（L1 自动派单：信息完整普通工单 + 唯一匹配维修人员 → 直接派单 + 时间线理由）、AC-010（紧急工单 → 审批，批准前工单仍 PENDING_ASSIGNMENT 无副作用）、AC-032（L3 报修只转人工无自动派单）、AC-011（完工后保持待验收）、AC-012（反馈未解决重开保留记录）、AC-033（超时提醒创建 + 阈值调整生效）、AC-004（维修端仅本人工单 + 无账单字段）；
   - 维修人员在手机浏览器完成接单/处理/完工（NFR-UX-001）；
   - FR-WO-010（未获业主确认标识展示，人工验收覆盖）、FR-WO-012（时间线完整性抽查）；
   - 黄金脚本第 5—7 步（维修 Agent 建议 → 经理审批 → 维修人员接单处理完工 → 物业验收）走查（依赖 M4 与 Agent，M5-6 完成后执行）。
2. 验收记录：`AC-004/009/010/011/012/032/033`；`FR-WO-001~012` 与 `FR-AGT-005`（基础）矩阵行状态核对；`TEST-AGENT-003` eval 结果记录。
3. 文档传播：`docs/CURRENT.md`（M5 完成、下一步 M7/M8）、`docs/00-index.md`（活跃计划 P007 状态）、`CHANGELOG.md`（M5 用户可见变化）；Delivery Plan M5 节标记完成、`BLK-DEL-003` 记录 M5 部分关闭；本文件归档 `docs/plans/completed/`。（Delivery Plan §2.5/§6.2/M5 节负责人同步已随 ExecPlan 批准时执行，决策 1，此处不重复）
4. 独立复核（按 CONTRIBUTING 规则执行；无其他协作者时由项目负责人安排替代复核人）。

## 7. 编码或实施就绪门禁

1. 关联 Active 文档全部就绪：PRD（US-004、FR-WO-001~012、FR-AGT-005 基础、AC-004/009~012/032/033、BR-001/002/003/009/010/011/012/018/019/023）、Product Design（FLOW-004、FLOW-007、PAGE-WO-001/002/003、PAGE-OWN-004、PAGE-AGT-001）、Domain Model（ENTITY-WO-001~003、ENTITY-AGT-001、STATE-WO-001、STATE-APR-001、INV-001/005/007/011/012/014）、System Design（§3.3/§5.2/§8/§9/§10/§11/§13.3）、API Contract v1.0.5（M5-0 升级）、Agent Spec（AGENT-002、工具表含 query-work-order-context/classify-work-order、TEST-AGENT-003 用例量与阈值）、Quality Spec（TEST-WO-001~006/TEST-SM-004/TEST-SM-009/TEST-SEC-004/TEST-CON-005/TEST-AGT-001 映射），追踪矩阵相关行 Ready。
2. 前置依赖：M4（P006）已全部交付（PR #31 合入 main，2026-08-23），agentbridge/operations/workflow 基础设施就绪，M5 全部步骤可直接执行，无占位或顺延。
3. 本 ExecPlan 经项目负责人确认（2026-08-21 批准）；§13 决策 1/2/3 与假设 1~12 经项目负责人确认；M5-0 修订（2026-08-26）由纵向业务负责人执行。
4. 每步完成满足 Quality Spec §5 门禁与 `npm run verify` 全绿；Migration 步骤通过空库/增量/RLS 测试；契约步骤通过 `TEST-CON-001/002`；涉及 Agent 的步骤通过 `TEST-AGENT-003` eval 阈值。

## 8. 变更传播规则

- 实现中发现契约与 Active 文档冲突：停止扩大修改，按 document-map 先更新权威文档（API 先改 `docs/06-api-contract.yaml` 再重新生成 Client），经项目负责人确认后继续。
- 状态机/权限/数据范围与 Domain Model 冲突：改 Domain Model → Product Design → API → 测试，顺序传播。
- 本计划范围调整：经项目负责人确认后修订本文件并更新 `docs/CURRENT.md`。
- 新依赖：本计划无新增生产依赖；任何追加依赖必须先记录决策并经项目负责人批准。

## 9. 验证和人工验收方案

- 自动：`TEST-WO-001~006`、`TEST-SM-004`、`TEST-SM-009`、`TEST-SEC-004`、`TEST-AGENT-003`（eval）、`TEST-CON-001/002/005`、`TEST-AGT-001`、`TEST-REL-001`、`TEST-MIG-001~005`、SecurityIsolationIntegrationTest 扩展；`npm run verify` 全绿；CI 绿色。
- 人工（Delivery Plan M5 人工验收 + Quality Spec §16）：
  1. 按 PRD §13 黄金脚本第 5—7 步走查（维修 Agent 建议 → 经理审批 → 维修人员接单处理完工 → 物业验收）；
  2. 维修人员在手机浏览器完成接单/处理/完工（NFR-UX-001）；
  3. US-004 完整链路 + AC-004/009/010/011/012/032/033 验收记录（M5-8 清单）。
- 回归范围：M1 全部（登录会话/RLS/验证命令/CI）；M2 登录与台账基础查询；M3 对话/知识库/账单摘要（RLS 客服跨 Tenant 负向）；M4 对话接管、消息、知识库发布链路（若已交付）；M5 新端点跨 Tenant 负向（维修/审批入口）。

## 10. 风险与恢复方式

| 风险 | 影响 | 应对 |
|---|---|---|
| ~~M4（P006）未交付~~ | ~~已消除~~ | M4 已完成（PR #31 合入 2026-08-23），M5 全部步骤直接复用 M4 基础设施 |
| STATE-WO-001 八状态转换复杂 | 状态机验收不符 | TEST-SM-004 全转换 + 非法转换负向（未授权角色/错误前置/版本过期三合一）；页面按钮与状态机逐项校准（Product Design §7） |
| L1/L2/L3 派单门禁判定分叉口径模糊 | 错误自动派单或漏转人工 | 按 API-ASM-004/005 已确认口径实现（服务端统一判定）；L3 清单由 Agent 判定 + 服务端 riskLevel 复核；TEST-WO-002/005 覆盖三分支与边界 |
| 审批过期扫描与批准并发竞态 | 过期后仍被批准或重复执行 | 条件 UPDATE（WHERE status=PENDING）置 EXPIRED；批准用乐观锁 + 批准前重新校验；TEST-SM-009 覆盖过期/失效不得执行（INV-014） |
| 超时提醒重复创建 | 提醒噪声 | 同工单同类型未关闭 WorkItem 防重（业务唯一键/查询防重）；TEST-WO-006 覆盖重复扫描不重复创建（AC-033"一次有效"） |
| 附件 MinIO 集成与下载授权 | 附件不可用或越权 | 复用 M2 ObjectStorageConfig；下载先对象级授权再流式返回（System Design §11.1）；SecurityIsolation 覆盖跨工单/跨 Tenant 下载负向 |
| Worker 扫描多实例重复入队 | 重复扫描任务 | 复用 workflow_task 业务唯一键 + SKIP LOCKED 租约（System Design §10.2）；调度器按业务键防重 |
| selectOne RLS 陷阱（P003 发现 1/10、P004 §10 纪律） | 新端点查询 0 行/崩溃 | 仓库查询禁用 selectOne 一律 selectList 覆盖；本计划完成后 grep 校验清零 |
| 维修端手机适配（NFR-UX-001） | 接单/完工操作不可用 | PAGE-WO-003 手机视口布局（RepairLayout）；人工验收含手机浏览器真实执行 |
| 技能匹配无实体承载（契约/模型无技能字段） | L1 条件判定口径不清 | 假设 1：服务端只校验候选账号有效性（启用 + ROLE-004），技能匹配由维修 Agent 推荐逻辑承载（推荐理由入时间线，eval 覆盖）；人工指定 repairerId 同样校验 |
| FR-WO-010"未获业主确认"标识契约无字段 | 验收不符 | 假设 3：work_order 表 closed_without_owner_confirmation 列 + 时间线"未获得业主确认"标注承载，页面可见，不改契约 |
| WORK_ORDER_PRIORITY_CHANGE 执行语义未定义 | 审批执行缝隙 | 假设 2：M5 创建入口白名单仅 WORK_ORDER_ASSIGNMENT；未注册执行器的 actionType 批准 409 保守拒绝（EXECUTOR_NOT_IMPLEMENTED），M7/M8 接线后移除 |

## 11. 进度

（执行过程中使用带日期的复选框，任务部分完成时拆成"已完成"和"剩余"。）

- [x] 2026-08-21：创建本 ExecPlan（P007-M5）Draft v0.1.0；登记决策 1/2/3 与假设 1~12 待项目负责人确认；创建分支。
- [x] 2026-08-26：M5-0 计划修订与契约升级——P007 Review v1.0.0（负责人改为纵向业务负责人、分支改为 feat/m5-repair-and-approval、Migration 改为 V18~V20、删除 M4 占位口径）；API Contract v1.0.5 升级（新增端点、补字段、补 If-Match/Idempotency-Key）；api-client 重新生成。
- [x] P007-M5-1：workorder 模块与报修创建链路（最终 Review 修复完成；WorkOrderIntegrationTest 11/11，MigrationTest 10/10，mvnw verify 204/204）。
- [x] P007-M5-2：管理端工单管理（取消/驳回/预计完成时间/附件下载 + PAGE-WO-001/002；WorkOrderIntegrationTest 13/13，mvnw verify 206/206，复审完成，M5-3 待实施）。
- [x] P007-M5-3：维修闭环全生命周期（L1/L2/L3 派单、接单/拒单/处理/完工、验收、反馈重开、取消驳回；PAGE-WO-003 维修端；WorkOrderIntegrationTest 17/17 全绿）。
- [x] P007-M5-4：approval 模块 L2 审批生命周期（Migration V19、7 态状态机、过期扫描、对象变化失效、撤回/退回；PAGE-AGT-001；ApprovalIntegrationTest 9/9 全绿）。
- [x] 2026-08-28 P007-M5-5：完成 `workorder_timeout_scan` 登记/领取/租约/重试 Handler，覆盖接单/预计完成/验收三类超时，按稳定业务键创建 `WORK_ORDER_TIMEOUT` WorkItem 并防重复；V20 种子默认行 + V18 单工单覆盖 + 30 分钟/24 小时硬编码兜底（三级优先级）；超时配置 GET/PUT 严格 ROLE-001 + settings 版本乐观锁 + 审计事件；PAGE-WO-001/002 超时标识与设置面板；TEST-WO-006 14 项集成测试全绿；Migration 区间 V18～V20。
- [ ] P007-M5-6：已完成 Java 4 个维修工具端点（query-work-order-context / classify-work-order / auto-assign-work-order / request-approval）、AgentWorkOrderService、Python 维修子图、WORK_ORDER 路由与对抗 eval；**Review 待办**：契约中的客服 Agent `create-work-order` 工具尚未在 Java/ToolWhitelist/Python tool client 实现，客服 Subgraph `ROUTE_TO_REPAIR` 仍沿用 M4 `create-work-item` 转人工逻辑。
- [x] P007-M5-7：Modulith cycle 已消除（TimeoutScanQueryPort 解耦）、安全矩阵完成（AgentToolGateIntegrationTest 21/21 + SecurityIsolationIntegrationTest 15/15）、对抗 eval 完成（mock gateway 确定性门禁 eval，26 分类 + 16 决策）、配置收敛完成；测试基础设施修复（service-auth.active-secret 19 类 + app.seed 18 类 + MigrationTest V20 + OwnerPortal seed）；全量回归 273/273；selectOne 清零确认。
- [ ] 2026-08-29 P007-M5-8：核心实现/自动验证/Review 证据已完成——Java 287/287、前端 65/65、Python 67/67、对抗 eval 全部通过；**剩余**：客服 Agent `create-work-order` 接线、项目负责人真实浏览器人工验收、Review 通过后归档。

## 12. 发现与意外

（执行过程中记录与原假设不一致的代码行为、Bug、环境限制或工具错误，附简短证据。）

## 13. 决策日志

（决策需项目负责人确认后生效；假设不改变业务含义，记录并等待确认。）

- **决策 1（2026-08-26 更新）**：M5 原由项目负责人承担，因项目负责人无时间，改由纵向业务负责人接手执行全部范围（2026-08-26 团队调整）。
- **决策 2（已确认，2026-08-26）**：M5 审批执行器范围——实现 `WORK_ORDER_ASSIGNMENT` 执行器（批准后重新校验并派单，M5 交付物 AC-010 所需）；`WORK_ORDER_PRIORITY_CHANGE`/`COLLECTION_RESUME`/`COLLECTION_LETTER_SEND` 只建生命周期与快照（枚举、过期、失效、撤回、退回完整），M5 创建入口白名单仅 `WORK_ORDER_ASSIGNMENT`；未注册执行器的 actionType 批准时 409 `EXECUTOR_NOT_IMPLEMENTED` 保守拒绝，待 M7/M8 接线后移除。
- **决策 3（2026-08-26 更新）**：**并行计划 Migration 编号全局分配纪律**——P006（M4）V12~V13、P005（M6）V16~V17、P007（M5）**V18~V20**（原 V14~V15 作废，因 M4/M6 已合入 main 占用 V12~V17，后续 M5 在此之后顺延）；各并行分支编号互不重叠，合入 main 顺序不影响 Flyway 单调性。
- **决策 4（已确认，2026-08-26）**：**模块依赖冻结**——workorder 与 approval 禁止直接互相依赖；workflow 负责派单、审批执行、审批失效等跨聚合协调；跨模块只通过 @NamedInterface、领域事件和依赖倒置端口；agentbridge 监听 WorkOrder/Approval 事件并调用公开应用接口；禁止跨模块直查 Mapper/Repository；ModulithStructureTest 必须验证无环。理由：防止 M5 实施过程中形成模块环依赖，System Design §5.2 已确认依赖规则。
- **假设 1**：维修人员候选有效性 = 账号启用且具有 ROLE-004（契约/领域无技能标签实体）；"技能匹配"由维修 Agent 推荐逻辑承载（推荐理由入时间线，TEST-AGENT-003 eval 覆盖），服务端只校验候选账号有效性；人工指定 repairerId 同样校验。
- **假设 2**：见决策 2（创建入口白名单与未接线执行器保守拒绝口径）。
- **假设 3（v1.0.1 修正）**：FR-WO-010"未获得业主确认"标识以 `work_order.closed_without_owner_confirmation` 列承载。验收关闭时以 `owner_feedback_satisfied=true` 判断已获业主确认，不能只判断 owner_feedback 是否为空（业主可能提交了补充说明但未明确满意）；若 `owner_feedback_satisfied IS NULL OR owner_feedback_satisfied=false` 则置 `closed_without_owner_confirmation=true`。确认重开后清除 `reopen_requested/reopen_requested_at` 并重置 `closed_without_owner_confirmation=false`。
- **假设 4**：附件下载对象级授权口径——ROLE-001/002 全部工单附件、ROLE-004 仅分配给本人工单附件、ROLE-005 仅本人工单附件、ROLE-003 无工单数据范围一律 404 不泄露存在性（契约 downloadFile x-roles 为入口，实际按对象归属授权）。
- **假设 5**：`work_order.no` 工单号格式 `WO-<yyyymmdd>-<6 位序列>`（tenant 维度唯一），展示级。
- **假设 6（2026-08-26 更新）**：L1 自动派单的"相关自动动作未暂停"条件直接使用 M4 AgentControlQueryService.isPaused()，M5-3 从第一步起即真实检查（FR-WO-005 条件五）。
- **假设 7（v1.0.1 修正）**：`assignWorkOrder` 未指定 repairerId 时（服务端按推荐决策），服务端以工单 `recommended_repairer_id`（Agent classify-work-order 写入，只表示推荐）为候选；候选为空且存在唯一可用维修人员时由 Agent 推荐流程保证（Agent 决策三分支）；人工不指定时按推荐候选执行 L1/L2/L3 判定。`assigned_repairer_id` 仅在 L1 派单成功后设置，禁止承载 Agent 推荐。
- **假设 8（2026-08-26 更新）**：超时提醒的 WorkItem 创建直接使用 M4 `operations` 的 WorkItemService.createWorkItem，WorkItemType 新增 WORK_ORDER_TIMEOUT。
- **假设 9**：M5 创建入口必填齐（unitId/description/contactPhone）→ 工单创建即信息完整进入 `PENDING_ASSIGNMENT`；`PENDING_INFO` 为状态机保留状态，M5 无创建入口（TEST-SM-004 构造验证其转换），后续 Agent 追问补全场景（M4 客服 Agent）如需使用再接线。
- **假设 10（2026-08-26 更新）**：`submitOwnerFeedback` satisfied=false 时只设置 reopenRequested=true 并创建 WORK_ORDER_INSPECTION 人工提醒，工单主状态不变；satisfied=true 仅记录反馈不改变状态。`confirmWorkOrderReopen`（ROLE-001/002）确认后 CLOSED/PENDING_INSPECTION → IN_PROGRESS 并保留前次完工/验收记录（BR-012 语义）；驳回则清除 reopenRequested 并保留时间线。
- **假设 11**：`updateWorkOrderTimeoutSettings` 语义 = 对路径 workOrderId 的单工单覆盖（overrides），默认值（30 分钟/24 小时）由 Migration 种子固化；契约无"更新默认值"的独立请求字段（FR-WO-011"配置默认值"以覆盖表达，待确认）。
- **假设 12（2026-08-26 更新）**：工单详情响应在 API Contract v1.0.5 中已补充 attachments 字段（WorkOrderDetailResponse/OwnerWorkOrderDetailResponse/RepairWorkOrderResponse），M5 实现时直接返回附件列表。

## 14. 结果与复盘

（在重要里程碑和计划完成时记录已实现结果、剩余差距、验证证据和经验。）

## 15. 修订记录

- 2026-08-21：创建初版计划，作为 Delivery Plan M5 里程碑的实施 ExecPlan（P007）；完成编码就绪检查并登记决策 1/2/3 与假设 1~12 待项目负责人确认；M5-1~M5-4 与 M4 并行、M5-5/M5-6 依赖 M4 的执行顺序登记在 §6/§7/§10。
- 2026-08-21：**Migration 编号全局重排（并行计划编号纪律）**：P006（M4）占 V12~V13（agent_run/agent_control/work_item/failed_task），P007（M5）改占 **V14（work_order 五表）~V15（approval_request）**，P005（M6）占 V16~V17（见 P005）；各并行分支编号互不重叠，合入 main 顺序不影响 Flyway 单调性；后续并行计划的 Migration 编号在 ExecPlan 创建时全局分配（登记于 §13 决策 3 与 P005 §13）。
- 2026-08-26：**M5-0 计划修订与契约升级**（纵向业务负责人执行）：状态 Draft→Active v1.0.0；负责人改为纵向业务负责人；分支改为 feat/m5-repair-and-approval（基于 296f794）；Migration 编号改为 V18~V20（V14~V15 作废，避免与已合入的 M4 V13 冲突）；删除所有"M4 未就绪时占位/顺延"口径（M4 PR #31 已合入）；M5 全部步骤直接复用 AgentControlQueryService/WorkItemService/AgentRunRegistrationService/ToolPipeline/AgentRunDispatcher；API Contract 升级至 v1.0.5（新增端点、补字段、补 If-Match/Idempotency-Key）；api-client 重新生成。
- 2026-08-26：**M5-1 准备（v1.0.1）**：work_order 表新增 recommended_repairer_id/recommendation_reason/classification_confidence/l3_reason/classified_at（Agent 分类结果，与 assigned_repairer_id 分离）、owner_feedback_satisfied/reopen_requested/reopen_requested_at（重开流程字段）；assigned_repairer_id 明确仅表示实际已派单；假设 3 改用 owner_feedback_satisfied 判断已获业主确认；假设 7 改用 recommended_repairer_id；confirmWorkOrderReopen 确认后清除 reopen_requested/reopen_requested_at 并重置 closed_without_owner_confirmation=false；tasks/P007-M5-1-workorder-foundation.md 创建。
- 2026-08-27：**M5-1 Review 修复完成**：附件收紧为 JPEG/PNG/WebP，`files[]` 1—9 张、逐类文件头校验、MinIO 原子写入/失败清理、响应仅返回 `FileReference`；创建接口补幂等三态与 `Idempotency-Replayed`；管理/业主 DTO 分离并补版本及完整时间线字段；业主越权统一 `NOT_FOUND`；V18 补复合租户外键、actor/state/正数约束、business_key 永久唯一；PAGE-OWN-004 接线完成。验证：WorkOrderIntegrationTest 8/8、MigrationTest 通过、Java `mvnw.cmd verify` 200/200、前端 45/45、typecheck/lint/build、OpenAPI、`git diff --check` 通过；OpenAPI 保留既有 74 条 warning。M5-2 未开始。
- 2026-08-27：最终 Review 修复：Repository 仅查询 `work_order`，楼栋/房屋/业主筛选经 `property.api`/`identity.api` 解析；列表响应改为批量组装并按主要缴费责任人确定 ownerName；`assigned_by_type` 支持 AGENT/SYSTEM；timeout override 增加覆盖行唯一性；WorkOrderQueryService 补 communityId 并建立可信 RLS 上下文；修正分页 total、超长幂等键、MinIO 500/清理和前端稳定幂等键语义。待最终验证。
- 2026-08-27：最终 Review 验证完成：Java `mvnw.cmd verify` 204/204、WorkOrderIntegrationTest 11/11、MigrationTest 10/10、Modulith 通过；前端 47/47、typecheck/lint/build、OpenAPI、client drift、diff check 通过。M5-2 未开始。
- 2026-08-27：M5-1 follow-up 收口：修复组合筛选的 filterUnitIds/keywordUnitIds 语义与可变集合问题，空/超长幂等键统一 `VALIDATION_FAILED`；补充 WorkOrderIntegrationTest 11/11 和前端 submissionKey/附件部分成功测试 47/47。M5-2 未开始。
- 2026-08-27：M5-2 复审收口：管理端取消/驳回/预计完成时间、If-Match 状态与版本门禁、`/files/{fileId}` MinIO 流式下载及完整对象级授权矩阵、PAGE-WO-001/002 完成；WorkOrderIntegrationTest 13/13，Java verify 206/206，前端 50/50。M5-2 复审完成，M5-3 待实施。
- 2026-08-27：M5-3 初步实现：维修端列表/详情、接单/拒单/过程记录/完工，L1/L3 派单、物业验收、业主反馈与确认重开，PAGE-WO-003 接线完成；L2 不返回空 ID 假成功，待 M5-4 ApprovalRequest 接线后关闭。M5-4 未开始。
- 2026-08-27：M5-3a Review 修复：新增 identity.api 维修人员资格查询，L3 使用真实 WorkItem 原子防重，派单保存完整响应快照并支持重放，接单/拒单同步 assignment 历史，反馈检查任务按最新 COMPLETED eventId 生成 occurrence key 防重，补充真实 PostgreSQL 原子测试与前端冲突恢复测试；L2 继续待 M5-4 ApprovalRequest 接线。验证：WorkOrderIntegrationTest 17/17、WorkItemServiceTest 3/3、WorkItemPostgreSQLIntegrationTest 4/4、Java verify 216/216、前端 53/53、Modulith/OpenAPI/client/typecheck/lint/build/diff check 通过。
- 2026-08-28：52f250b 后 Review 发现审批过期调度、审批集成证据、分页权限与页面仍需修复；M5-3 L2/M5-4 Review 修复中，M5-5 未开始。
- 2026-08-29：**M5-6 Java 工具端点完成**：4 个 agentbridge 工具端点（query-work-order-context/classify-work-order/auto-assign-work-order/request-approval）；ToolWhitelist M5 注册；AgentWorkOrderService @NamedInterface 接口（Modulith 合规）；RepairerQueryService.listActiveRepairers 扩展；WorkOrderQueryService.listAssignments 扩展。
- 2026-08-29：**M5-6 Python 维修子图完成**：8 节点子图（agents/repair/）；Orchestrator WORK_ORDER 路由接入；tool_client 4 工具扩展（registry + tools + schemas）；wo-v1 Prompt 模板。
- 2026-08-29：**M5-7 测试基础设施修复完成**：service-auth.active-secret（19 个测试类）、app.seed.tenant-id/community-id（18 个测试类）、MigrationTest V20 断言、OwnerPortalIntegrationTest seed 修正；全量回归 273/273 ✅（含 ModulithStructureTest）；selectOne 清零确认；Modulith cycle 已消除（TimeoutScanQueryPort 解耦）；安全矩阵完成（AgentToolGateIntegrationTest 21/21 + SecurityIsolationIntegrationTest 15/15）。
- 2026-08-29：**M5-8 实现/自动验证/文档完成**：evidence/P007-M5-8-evidence.md 创建（273 测试基线、功能验收矩阵、AC 映射、对抗 eval 完成）；CURRENT.md / 00-index.md / CHANGELOG.md v1.10.0 / 09-delivery-plan.md M5 状态 + BLK-DEL-003 补录同步。**真实浏览器人工验收待项目负责人执行。**
- 2026-08-29：**M5 文档一致性收口**：统一全部测试数字为独立验证真实值（Java 273/273、前端 65/65、Python 65/65、ApprovalIntegrationTest 9/9、TimeoutIntegrationTest 14/14、TEST-AGENT-003 9 项）；M5-6 移除"部分"标记；M5-7 写明 Modulith cycle 已消除 + 安全矩阵完成 + 对抗 eval 完成；M5-8 拆分自动验证完成与真实浏览器人工验收待执行；V20 新增超时默认值种子行说明补录。
- 2026-08-29：**M5 最终收口**：修复审批多角色并集查询（ApprovalRequestApplicationService.list/count 改为 OR 谓词，ApprovalIntegrationTest 12/12）；修复 ToolPipeline 上下文恢复（finally 恢复原 Authentication + TenantContext）；端到端链路验证完成（工单创建 → Agent Run → Runtime workOrderId → 签名工具 → 分类/派单/审批成功，AgentToolE2EIntegrationTest 11/11）；文档数字更新为真实验证值（Java 287/287、前端 65/65、Python 67/67）。**真实浏览器人工验收待项目负责人执行。**
- 2026-08-29：**PR 前最终清单复核**：确认核心维修 Agent 链路和自动验证可提交 Review；发现 OpenAPI/Agent Spec/P007 已定义的客服 Agent `create-work-order` 工具未实现，客服 Subgraph `ROUTE_TO_REPAIR` 仍执行 M4 转人工逻辑。该项登记为 PR Review 待办，不再以“M5 全部实现”表述；真实浏览器人工验收继续待项目负责人执行。
- 2026-08-29：**PR #32 已提交**：`feat/m5-repair-and-approval` → `main`；当前等待项目负责人正式 Review 与真实浏览器人工验收。后续每次 Review 修复、测试数字变化、验收结果与归档动作必须同步更新本计划、`docs/CURRENT.md`、`docs/00-index.md` 和证据文件。
