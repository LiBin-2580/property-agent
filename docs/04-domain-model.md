---
title: 物业 Agent V1 领域模型
status: Active
version: 1.1.43
owner: 项目负责人
reviewers:
  - Codex（受项目负责人委托执行独立 Review）
last_updated: 2026-11-27
last_reviewed: 2026-10-03
source_of_truth_for:
  - V1 领域实体、关系与术语
  - 业务状态机与转换条件
  - 权限、数据归属与业务不变量
  - 审计、幂等与归档规则
related_documents:
  - docs/01-project-context.md
  - docs/02-v1-prd.md
  - docs/03-product-design.md
  - docs/05-system-design.md
  - docs/06-api-contract.yaml
  - docs/07-ai-agent-spec.md
---

# 物业 Agent V1 领域模型

## 1. 文档目的与边界

本文档把 Active V1 PRD 转为领域实体、状态机、权限不变量和审计规则，不选择数据库、ORM 或物理表结构。本版已完成独立 Review 并转为 `Active`，可以作为 System Design、API Contract 和 Agent Spec 的领域依据；产品整体仍须通过编码就绪门禁。

## 2. 统一术语与数据归属

- Tenant：物业组织或客户，是可信身份和数据隔离的最高业务边界。
- Community：小区；V1 每个 Tenant 只允许一个有效 Community。
- 内部账号：经理、客服、财务或维修人员使用的账号，可拥有多个显式角色。
- 业主联系人：与房屋存在关系的自然人资料；业主账号是其登录身份。
- 主要缴费责任人：同一房屋同一时刻唯一、可查看敏感缴费信息的业主账号。
- 业务事件：串联对话、工单、账单、争议、催缴、审批和审计的关联标识，不改变各聚合自身生命周期。

除 Tenant 自身外，所有适用实体必须归属 Tenant 和 Community。客户端不得自行指定可信 Tenant；跨 Tenant 引用一律无效并记录安全事件。

## 3. 领域实体

| 实体编号 | 实体 | 核心职责与关系 |
|---|---|---|
| `ENTITY-TEN-001` | Tenant | 拥有一个 V1 有效 Community、账号、配置和所有业务数据。 |
| `ENTITY-COM-001` | Community | 归属 Tenant；聚合楼栋、房屋和运营配置。 |
| `ENTITY-IDN-001` | InternalAccount | 归属 Tenant/Community；关联一个或多个 RoleAssignment。 |
| `ENTITY-IDN-002` | OwnerAccount | 归属 Tenant/Community；关联 OwnerContact 与房屋关系；与联系人 1:1（INV-015，一个联系人最多一个账号，含停用）。 |
| `ENTITY-IDN-003` | RoleAssignment | 记录账号、角色、生效与失效时间，不以兼岗隐式扩权。 |
| `ENTITY-PROP-001` | Building | 归属 Community；包含房屋。 |
| `ENTITY-PROP-002` | PropertyUnit | 房屋；承载定位、面积和收费关联。 |
| `ENTITY-PROP-003` | OwnerContact | 业主联系人资料，可关联一个或多个业主账号。 |
| `ENTITY-PROP-004` | PropertyOwnerBinding | 房屋与业主账号的时态关系，包含是否主要缴费责任人及生效期间。 |
| `ENTITY-IMP-001` | ImportBatch | 一次 Excel 上传、校验、确认与结果。 |
| `ENTITY-KB-001` | KnowledgeArticle（知识页 / Knowledge Page） | 知识页身份、路由标识（`slug`）、类型、受众、乐观锁版本（Lock Version）与当前发布修订版指针；只有当前 `PUBLISHED` 内容修订版可用于自动回答。 |
| `ENTITY-KB-002` | KnowledgeSourceDocument（原 KnowledgeDocumentSource，P018 1:N 升级） | 一份导入文档或粘贴原始文本的来源实体（`knowledge_source_document`），通过 `knowledge_article_source_link` 与多张知识页建立 1:N 关联；承担唯一 90 天原件二进制与有界解析纯文本（`extracted_text`）清理权威，期满保留非敏感元数据、摘要哈希与审计。 |
| `ENTITY-KB-003` | KnowledgeImportCredential | 一次知识文件导入的处理凭据，承担该入口专用幂等（claim、24 小时重放、异载荷冲突）、处理状态（PROCESSING/COMPLETED/FAILED）与失败对象补偿（预分配对象键、claim 令牌与过期、待补偿标记）；不与其他写入口共用幂等记录。未完成补偿的凭据不随 24 小时到期删除；物理模型已定稿（2026-10-11，System Design §11.3）。 |
| `ENTITY-KB-004` | KnowledgeArticleVersion（内容修订版 / Revision） | 知识页不可变内容快照（标题、摘要、别名、分类、Markdown 正文、H2 标题列表与内容哈希），状态 `DRAFT/IN_REVIEW/PUBLISHED/SUPERSEDED/REJECTED`，由数据库触发器保证已发布/已替代态不可变。 |
| `ENTITY-KB-005` | KnowledgeSection（章节 / Section） | 按确定性规则从修订版 Markdown 切分出的最小检索、引用与核验单元，维护 `heading_path` 与同修订版唯一 `anchor`。 |
| `ENTITY-KB-006` | KnowledgeArticleAudience | 知识页受众集合（`OWNER/STAFF/REPAIR/COLLECTION`）及 `STAFF` 专属 `allowed_roles` 白名单（`NULL`/空数组默认仅 `ROLE-001` 可见）。 |
| `ENTITY-KB-007` | KnowledgeLink | 知识页间关系（`RELATED/PREREQUISITE/SUPERSEDES/SEE_ALSO`），带提案生命周期 `PROPOSED/ACTIVE/REJECTED`；`SUPERSEDES` 方向锁定为新页→旧页，`PREREQUISITE` 为当前页→前置页；`SUPERSEDES`/`PREREQUISITE` 强制有向防环，`PROPOSED` 拒绝置 `REJECTED` 防重提，`ACTIVE` 移除物理删除，手动重建命中 `REJECTED` 自动翻回 `ACTIVE`。 |
| `ENTITY-KB-008` | KnowledgeCitation | 内容修订版/章节的来源引用与落地核验记录；`source_archived` 由 `KnowledgeSourceDocument.cleanup_status='DELETED'` 派生。 |
| `ENTITY-KB-009` | KnowledgeCurationJob & KnowledgeOutboundSetting | LLM 异步编译作业（`idem_key` + 90 秒可续约租约 + 逐页提案与 `CONFLICT_SKIPPED` 记录；`GAP_TO_FAQ` 经 `knowledge_curation_job_gap` 锁定 1 作业 1 目标 FAQ 页）与小区级外发安全开关（默认全关，双点 `403 EXTERNAL_SEND_DISABLED`）。 |
| `ENTITY-KB-010` | KnowledgeGap & KnowledgeGapOccurrence | 客服未命中/依据不足转人工的脱敏缺口聚合与按 `(tenant_id, community_id, agent_run_id)` 唯一的每 Run 幂等发生记录（单小区 `OPEN` 上限 200，超 90 天自动归档；`RESOLVED`/`ARCHIVED` 复发受上限保护自动重开 `OPEN`，`IGNORED` 保持静默）。 |
| `ENTITY-CS-001` | Conversation | 业主与物业围绕一个或多个诉求的对话容器。 |
| `ENTITY-CS-002` | Message | 不可变原始消息，记录发送方、渠道、时间与关联对象。 |
| `ENTITY-CS-003` | Intent | Agent 或人工确认的意图，可一条消息对应多个意图。 |
| `ENTITY-CS-004` | ConversationWorkOrderSource | 显式客服转单来源关系，物理表conversation_work_order_source由workorder持有，引用Conversation/Message/WorkOrder，保存首次不可变四字段hash，不复制正文。D4设计已确认，未实施Migration。 |
| `ENTITY-WO-001` | WorkOrder | 报修聚合，拥有风险、状态、指派、预计完成时间和时间线。 |
| `ENTITY-WO-002` | WorkOrderAssignment | 工单指派记录；改派不得覆盖历史指派。 |
| `ENTITY-WO-003` | WorkOrderEvent | 工单分类、L2 审批请求、派单、处理、完工、验收、关闭和重开事件；维修 Agent 创建 L2 审批时追加 `APPROVAL_REQUESTED` 并保存 approvalRequestId，供时间线还原真实执行路径。 |
| `ENTITY-WO-004` | WorkOrderAssignmentBatch | ROLE-001 发起的批量分派持久化头记录；Tenant/Community 隔离，按批次幂等键唯一，保存规范请求摘要、发起人、RUNNING/COMPLETED 和过期时间；RUNNING 时不过期，COMPLETED 后保留 24 小时，不保存逐项 reason 正文。 |
| `ENTITY-WO-005` | WorkOrderAssignmentBatchItem | 批量分派中的逐项持久记录；保存输入顺序、工单/版本引用、逐项幂等键、PENDING/SUCCEEDED/FAILED、稳定错误结果和时间。成功 DTO 从对应幂等结果恢复，不重复保存完整工单详情。 |
| `ENTITY-BILL-001` | ChargeStandard | 有生效期间的物业费或停车费收费标准。 |
| `ENTITY-BILL-002` | Bill | 已确认应收账单，记录计算快照和余额。 |
| `ENTITY-BILL-003` | Payment | 一次人工登记的线下收款事实，不可直接删除。 |
| `ENTITY-BILL-004` | PaymentAllocation | Payment 到一张 Bill 的明确分配。 |
| `ENTITY-BILL-005` | PaymentAdjustment | 关联原记录的冲销或更正事实。 |
| `ENTITY-BILL-006` | ChargeStandardAdjustment | 收费标准调价申请（16.d），经 STATE-APR-001 审批后原子生效。 |
| `ENTITY-BILL-007` | ChargeStandardHistory | 收费标准调价生效历史，追加式记录新旧两代标准。 |
| `ENTITY-COL-001` | CollectionTask | 一张欠费账单当前催缴阶段的唯一有效任务。 |
| `ENTITY-COL-002` | PaymentPromise | 缴费承诺及到期跟进，不改变账单余额。 |
| `ENTITY-COL-003` | ServiceDispute | 房屋范围内的服务争议与催缴暂停。 |
| `ENTITY-COL-004` | CollectionStrategy | 小区级催缴策略节点参数配置（15.c/29），无配置行时按代码内置默认运行。 |
| `ENTITY-AGT-001` | ApprovalRequest | L2 待执行动作及审批快照。 |
| `ENTITY-AGT-002` | AgentControl | Agent、业主自动动作、对话或催缴的暂停/接管控制。**单 scope 单当前行**：`UNIQUE(tenant_id, community_id, scope_type, scope_id)` 全量唯一约束（非部分索引），每 scope 同时只有一行，状态 ACTIVE↔PAUSED。scope_id 取值约定：AGENT 级使用预置 UUID 常量（AgentScopeConstants 映射 CUSTOMER_SERVICE/WORK_ORDER/COLLECTION），OWNER=owner_account_id、CONVERSATION=conversation_id、COLLECTION=collection_task_id。pause 为幂等 upsert（Idempotency-Key），resume 使用 If-Match 版本头。历史操作由 AuditEvent 保存，AgentControl 表不保留历史行。 |
| `ENTITY-OPS-001` | WorkItem | 分配给人工的对话、工单、验收、催缴、审批或失败待办。M8 新增 FAILED_TASK 类型，关联 FailedTask 接管记录。 |
| `ENTITY-OPS-002` | AuditEvent | 只追加的安全、业务、Agent、工具与审批审计事件。M8 增强：businessDomain 枚举（IDENTITY/PROPERTY/CUSTOMER_SERVICE/WORK_ORDER/BILLING/COLLECTION/APPROVAL/AGENT/OPERATIONS/SECURITY）用于角色域裁剪；subjectActorId 记录被操作者；correlationId 关联同一业务链；context JSONB 只存脱敏摘要。审批事件域按目标对象归属：WORK_ORDER_ASSIGNMENT→WORK_ORDER，COLLECTION_RESUME/COLLECTION_LETTER_SEND→COLLECTION，通用审批基础设施事件→APPROVAL（默认仅 ROLE-001）。普通业务角色无 UPDATE/DELETE 入口。 |
| `ENTITY-OPS-003` | FailedTask | Agent/Worker 最终失败任务记录。`sourceType`（AGENT_RUN/WORKFLOW_TASK）+ `sourceId` 标识来源；`businessDomain` 为可信来源业务域，登记时由 AgentRun/WorkflowTask 来源解析，客户端不得提交或覆盖，用于角色域授权；`status` 遵循 `STATE-FT-001`（FAILED/TAKEN_OVER/RETRY_SUBMITTED/RECOVERED）；`takeoverBy`/`takeoverAt`/`takeoverWorkItemId` 记录接管；`retryTaskId` 记录重试新任务；`manualRetryCount`/`manualRetryLimit` 独立记录批量派单人工重试次数（仅 `batch_work_order_assignment` 的 limit=3，其他类型为 0）；`version` 乐观锁；原记录不可删除。 |
| `ENTITY-OPS-004` | OwnerNotificationBatch | C09 物业服务站内公告批次：可信 Tenant/Community、发起人、范围类型与筛选 ID、规范请求摘要、幂等键、标题/正文、收件快照指纹、受理时间和 RUNNING/COMPLETED/INTERRUPTED 状态；正文只在此保存一份，不进入 WorkflowTask payload、AuditEvent 或技术日志。V1 不自动删除。 |
| `ENTITY-OPS-005` | OwnerNotificationBatchItem | 固定收件快照，一批中每个 OwnerAccount 恰好一项；记录收件账号、PENDING/SENT/SKIPPED/FAILED、稳定错误码与处理时间。SENT 项本身就是该账号的站内收件记录，业主仅能按本人账号读取；不创建客服 Conversation/Message。V1 不自动删除。 |
| `ENTITY-OPS-006` | AuditExceptionCase | C05 审计异常处置当前态：当前可信 Tenant/Community、唯一源 AuditEvent、OPEN/IN_PROGRESS/CLOSED 状态、可空的当前 ROLE-001 处理人、关闭结论/原因快照、创建/更新/关闭元数据及乐观版本。不可变处置历史由关联 AuditEvent 保存；V1 不物理删除或自动清理。 |

## 4. 核心关系与基数

1. Tenant 1:1 有效 Community；历史 Community 是否保留由归档规则处理，V1 不提供切换入口。
2. Community 1:N Building，Building 1:N PropertyUnit。
3. PropertyUnit N:M OwnerAccount，通过 PropertyOwnerBinding 建模；任一时刻最多一个有效主要缴费责任人。
4. OwnerContact 1:1 OwnerAccount（INV-015，含停用账号；账号停用代替删除，不解除名额）。
5. Conversation 1:N Message；Message 1:N Intent；Intent 可关联 WorkOrder、CollectionTask 或 ServiceDispute。
6. PropertyUnit 1:N WorkOrder、Bill、ServiceDispute；ServiceDispute 可关联多个消息与工单。
7. Payment 1:N PaymentAllocation；每个分配只指向一张 Bill。
8. Bill 1:N CollectionTask 历史记录，但同一催缴阶段最多一个有效任务。
9. ApprovalRequest 只引用一个待执行动作及其目标对象快照；批准记录不替代业务对象自身事件。
10. WorkOrderAssignmentBatch 1:N WorkOrderAssignmentBatchItem；每项对应单一工单及该项幂等结果。批次头行锁只协调同一批次请求，逐项结果与各自业务副作用/AuditEvent 原子提交。
11. OwnerNotificationBatch 1:N OwnerNotificationBatchItem；同一批次内每个 ownerAccountId 唯一。单项 SENT 与站内可见性是同一持久化事实；批次正文通过 batchId 读取，不在收件项复制。
12. AuditExceptionCase N:1 AuditEvent；每个 AuditEvent 在其可信 Tenant/Community 中至多关联一个 Case。Case、源 AuditEvent 与 Tenant/Community 使用复合外键保持同域；Case 处置变更历史只通过不可变 AuditEvent 关联查询，不维护重复的 CaseHistory。
13. KnowledgeDocumentSource 1:1 KnowledgeArticle（该文章由本次文件导入创建）；每篇导入文章至多关联一个来源。原件对象自 DRAFT 创建起保留 90 天，期满删除；来源 ID、格式、摘要哈希、导入人/时间等非敏感元数据保留。实际存储字段/外键已定稿（2026-10-11，System Design §11.3）：来源表对 Article 唯一外键；KnowledgeImportCredential 复合主键 `(tenant_id, idem_key)` 并以 claim 令牌条件更新防护晚到旧处理者。
14. Conversation 1:N ConversationWorkOrderSource；每条关系引用一条本会话 Message 和一张 WorkOrder。每个 WorkOrder 至多关联一条此来源关系，同一 sourceMessageId 全局于其 Tenant/Community 唯一；一条 Conversation 可来源于多个不同 Message 并创建多张 WorkOrder。

## 5. 状态机

### `STATE-IMP-001` 导入批次

`UPLOADED → VALIDATING → INVALID | READY → CONFIRMED | FAILED`

- `INVALID → VALIDATING`：经理修正后重新上传或重新校验。
- `READY → CONFIRMED`：仅经理确认；整批写入成功后完成。
- 任一写入失败进入 `FAILED`，不得留下部分业务数据。

### `STATE-KB-001` 知识页与内容修订版（P018 升级，2026-11-26）

- **规范术语**：统一区分 **知识页（Knowledge Page / `knowledge_article`）**、**内容修订版（Revision / `knowledge_article_version`）**、**章节（Section / `knowledge_section`）** 与 **乐观锁版本（Lock Version / `knowledge_article.version`）**。
- **知识页级**：`DRAFT → PUBLISHED → DISABLED`；`DISABLED → PUBLISHED` 必须产生并发布新内容修订版（当 `DISABLED` 无活跃工作修订版时，`publishKnowledgeArticle` 原子克隆最新 `SUPERSEDED` 为 `version_no + 1` 并发布以保持向后兼容）。
- **内容修订版级**：`ROLE-001` 手工草稿（`MANUAL/IMPORT/ROLLBACK`）允许 `DRAFT → PUBLISHED` 直接发布；`LLM_DRAFT` 强制 `IN_REVIEW → PUBLISHED`（服务端拦截未核验引用 `409 UNVERIFIED_CITATION`）；退回/丢弃置 `REJECTED`（不可直接发布，且禁止丢弃从未发布页面的唯一草稿）。
- **核心不变量（I1～I9）**：每页至多 1 个 `PUBLISHED` 修订版（I1）与至多 1 个活跃工作修订版 `DRAFT/IN_REVIEW`（I2，LLM 策展遇冲突标 `CONFLICT_SKIPPED`）；`article.status='PUBLISHED'` 当且仅当 `published_version_id IS NOT NULL`（I3）且双域复合外键指向同页修订版（I4）；发布按锁页→旧版置 `SUPERSEDED`→新版置 `PUBLISHED`→更新指针与投影列→递增 `Lock Version` 顺序执行（I5）；停用同事务将旧发布版置 `SUPERSEDED` 并将并发活跃工作草稿置 `REJECTED(ARTICLE_DISABLED)`（I6）；数据库 `BEFORE UPDATE` 触发器锁死 `PUBLISHED/SUPERSEDED` 不可变（I7）；草稿操作绝不递增 `Lock Version`、严禁调用 `articleMapper.updateById()`，显式替代旧假设 2 并保护制度对照不误报 409（I8）；受众扩大至 `OWNER` 或放宽 `STAFF.allowed_roles` 仅限 `ROLE-001`、二次确认并写差量审计（I9）。完整 12 行状态转移表见 [P018 Spec §4.2](plans/completed/P018-llm-wiki-knowledge-spec.md#42-状态机完整转移表与不变量i1i9) 与 `ADR-025`。
- **Phase 2 工作台增量规则（2026-11-27，见 [P018 Phase 2 Spec](plans/completed/P018-phase2-workbench-spec.md)）**：
  - **修订版回滚（Revision Rollback）**：仅限 `ROLE-001` 对历史 `SUPERSEDED` 修订版发起「回滚并发布」或「回滚为草稿」；生成 `version_no + 1`（`source_kind='ROLLBACK'`、`parent_version_id=目标修订版ID`），原样复制章节与历史引用（不因 90 天原件归档二次阻断），保留知识页当前 `audiences/slug/page_type` 不回滚受众；存在活跃工作修订版时统一 `409 WORKING_REVISION_EXISTS`；写 `AuditEvent`。
  - **双向链接与反链（Outgoing Link / Backlink）**：`ROLE-001` 允许对 `DRAFT`/`DISABLED` 页预连 `ACTIVE` 链接；`ROLE-002/003` 仅见 `ACTIVE` 且对端同样对其可见的 `PUBLISHED` 页（零存在性泄漏）；`SUPERSEDES`/`PREREQUISITE` 创建与转正强制防环 `409 LINK_CYCLE_CONFLICT`。
  - **知识缺口闭环（Knowledge Gap Resolution）**：`GAP_TO_FAQ`（必填经理要点，1 作业 1 FAQ，经 `V52` `knowledge_curation_job_gap`）与手工缺口转草稿（经 `knowledge_article_version.source_gap_id`）均在**修订版发布成功同事务内**将关联 `OPEN` 缺口置 `RESOLVED` 并回填 `resolved_article_id`；`RESOLVED`/`ARCHIVED` 缺口复发受 200 上限保护自动重开 `OPEN`，`IGNORED` 保持静默并支持手动恢复。
  - **检索调试沙盒（Retrieval Dry-Run Sandbox）**：仅 `ROLE-001` 发起的无状态两步导航演练，Phase 2 锁定 `OWNER` 视角，物理零写工具/零业务副作用，仅记 `AuditEvent` 并受双域限流保护。
- **Phase 3 多 Agent 扩展增量规则（2026-11-27，见 [P018 Phase 3 Spec](plans/completed/P018-phase3-multi-agent-spec.md)）**：
  - **内部知识外发门禁（Internal Wiki Outbound Gate）**：`knowledge_outbound_setting.internal_wiki_outbound_enabled`（默认关闭）统一控制非 `OWNER` 受众（`STAFF`/`REPAIR`/`COLLECTION`）外发给外部模型；关闭时维修/追缴以 `200 + skippedReason: INTERNAL_WIKI_OUTBOUND_DISABLED` 静默跳过（不刷 403 告警），员工助手 `kb.article.search` 降级仅检索已发布 `OWNER` 页并显式返回 `internalWikiExcluded: true`，沙盒非 `OWNER` 视角返 `403 EXTERNAL_SEND_DISABLED`。
  - **软超时静默降级（Soft-Timeout Silent Degradation）**：维修与追缴的辅助 Wiki 检索受 3.0 秒硬墙钟（选页 `attempt_timeout=2.5s / max_retries=0`）、服务端 2 页/4,000 字上限与主决策配额安全垫保护，任何超时/异常/空目录/超预算均降级为空上下文并记结构化 `wikiOutcome`，不阻断派单或催缴，也不写入客服专属 `knowledge_gap`。
  - **多受众沙盒演练（Multi-Audience Sandbox Dry-Run）**：仅 `ROLE-001` 可切换 `OWNER`/`STAFF`（含 `simulateRole`）/`REPAIR`/`COLLECTION` 视角，严格按各受众生产真实检索链路演练（`REPAIR`/`COLLECTION` 仅返回选页与注入章节诊断，不套用客服业主试答），物理零业务表写入。

### `STATE-CS-001` 对话控制

业务处理状态：`OPEN → WAITING_OWNER | WAITING_STAFF | RESOLVED`，新消息可使 `WAITING_*` 或 `RESOLVED` 返回 `OPEN`。

Conversation 底层控制状态独立记录：`AGENT_ACTIVE ↔ HUMAN_TAKEOVER`。控制事件记录真实状态转换；**初始化例外（B04-D31）**：员工新建会话在同一事务内追加一条 `HUMAN_TAKEOVER → HUMAN_TAKEOVER` 初始化控制事实（操作人为创建员工，原因为固定初始化标识），该事实仅表示会话以人工接管态初始化，不是真实状态转换，不得伪造 `AGENT_ACTIVE` 前态；除该初始化场景外不允许 `state_from = state_to`。`AgentControl` 的暂停状态是叠加事实，不覆盖底层状态；客服 Agent scope、Owner scope 或 Conversation scope 任一适用范围处于 `PAUSED`，该 Conversation 的有效 `agentPaused` 即为 true。客服管理列表/统计的 `controlState=PAUSED` 筛选按有效暂停判断，响应分别返回底层 `controlState` 与 `agentPaused`。人工接管或任一适用范围暂停时，Agent 不得执行该范围内写操作。`humanTakeoverCount` 等统计按 Conversation 当前底层控制状态计算，不按控制事件行数计算。

**23.b 四字段初态（B04-D32 已批准，2026-10-09）**：员工新建会话创建事务显式初始化 `processingState=WAITING_HUMAN`、`hasUnreadForOwner=false`，与 `WAITING_STAFF`/`HUMAN_TAKEOVER` 四字段一起提交（不沿数据库默认 RESULT 或员工发送路径置 true）；首条 STAFF 消息为线下诉求补录，不是发给业主的新答复，不产生未读或 AgentRun。processingState 表示等待人工，不证明 Agent 曾转交；后续真实 STAFF/AGENT 回复及业主已读沿现有规则，不追改历史会话。管理/业主详情返回实际 WAITING_HUMAN，默认 RESULT 不得代替显式赋值；新会话无 OWNER 入站时不进入 07.b 日期 cohort。小程序 WAITING_HUMAN 误导性文案"Agent 已转人工"按 **B04-D33** 改为中性"等待物业人员处理"，纳入 23.b 实施范围并补定向测试（本轮只改文档，不改小程序代码）。

**27.d-S1 系统催缴通知会话（B05 Phase 6）**：Conversation 增加持久来源 `source`（`LEGACY/OWNER/STAFF/COLLECTION_REMINDER`）。批量催缴与批量来源的 D30 催缴函审批使用 `COLLECTION_REMINDER` 专用会话：按 `tenant/community/owner/unit` 唯一，不得复用普通客服会话或 `unit_id IS NULL` 的通用会话。新建通知会话为 `WAITING_OWNER + RESULT`，系统通知以 `SYSTEM + OWNER_WEB` 写入；业主回复后转 `OPEN + WAITING_HUMAN`，进入人工处理且不登记 AgentRun。既有 `OPEN/WAITING_STAFF` 视为人工待处理，本轮自动通知保守跳过（节点保持可重试失败）。`RESOLVED` 专用会话可在合法催缴时重激活为 `WAITING_OWNER + RESULT` 并记录 `COLLECTION_NOTIFICATION_CONVERSATION_REOPENED` 审计；首次创建来源（批次项或审批）不因重激活被覆盖。每日扫描、Agent Tool 与扫描来源 D30 仍只复用既有会话，不创建通知会话。

### `STATE-NOT-001` 业主站内公告批次

- 批次由 ROLE-001 确认预览后原子建立为 RUNNING，并冻结去重收件快照与一条 WorkflowTask；不支持人工取消或在同批改正文/受众。所有项终态后转 COMPLETED；Worker 三次暂时故障尝试耗尽而仍有 PENDING 时转 INTERRUPTED，不再自动执行旧任务。同批不提供人工重试；重新发送未完成/失败账号必须重新预览、另建批次并遵守限频。
- 项目 `PENDING → SENT | SKIPPED | FAILED`，终态不可逆。执行时再次校验账号 ACTIVE 和有效房屋绑定；失效为 SKIPPED。站内收件记录与 SENT 项是同一行的原子状态，不因批次后续中断回滚已提交项目。暂时性基础设施异常保持 PENDING 并由 Worker 重试；可分类的永久单项异常写 FAILED，其他项继续。数据库暂不可写时不能伪造终态或审计；恢复后重试或可靠登记中断。
- `SENT` 仅表示本人 Web 收件箱查询可见；不代表已读、外部送达或客服已回复。汇总审计与 COMPLETED/INTERRUPTED 状态同事务。所有批次与项在 V1 无自动过期/清理；真实试点前补保留与删除规则。

### `STATE-EXC-001` 审计异常 Case（P016-B02-C05）

```text
OPEN (unassigned) --claim by ROLE-001--> IN_PROGRESS (assigned)
OPEN / IN_PROGRESS --close with FIXED or FALSE_POSITIVE--> CLOSED
CLOSED --reopen with reason--> OPEN (assignee retained, if any)
assigned OPEN / IN_PROGRESS --reassign to eligible ROLE-001--> same status, new assignee
```

- 创建仅由 ROLE-001 从其当前可见的 AuditEvent 详情手动发起；Case 初始 OPEN 且无处理人。可信 Tenant/Community + source AuditEvent 唯一，重复创建返回同一 Case。
- 未分派 OPEN 才可认领，认领者必须是当前 ROLE-001；`IN_PROGRESS` 当前处理人以当前版本重试认领为 no-op，其他人只能显式转派。重开后已分派 OPEN 不可认领，只能显式转派。已分派 OPEN（仅重开后可能出现）或 IN_PROGRESS 可以转派；未分派 OPEN 与 CLOSED 不可转派。目标须在相同 Tenant/Community、ACTIVE 且具有 ROLE-001，转派不改变状态。
- OPEN/IN_PROGRESS 可关闭；必须提供 FIXED 或 FALSE_POSITIVE 与 trim 后 1–500 Unicode code point 原因。关闭保留处理人。CLOSED 可重开到 OPEN，必须给原因，保留处理人并清空当前关闭结论、原因和关闭者/时间。
- `IN_PROGRESS` 当前处理人重复认领、可转派状态下转派给当前仍符合 ACTIVE ROLE-001 资格的当前处理人是成功 no-op，不增加 version 或 AuditEvent；重开后已分派 OPEN 重复认领是非法边。所有 Case 命令先比较 If-Match；版本不匹配始终返回 VERSION_CONFLICT，即使请求目标已达成；版本匹配后才检查状态、目标资格和 no-op。其他非法状态边返回 STATE_CONFLICT。所有实际状态/归属写入都递增 version。
- 不提供自动创建、Agent 写、批量处置或删除/清理；AuditEvent 原文不可更改，处置事件构成唯一历史来源。

### `STATE-WO-001` 工单

主状态：`PENDING_INFO → PENDING_ASSIGNMENT → PENDING_ACCEPTANCE → IN_PROGRESS → PENDING_INSPECTION → CLOSED`。

关键转换：

- `PENDING_INFO → PENDING_ASSIGNMENT`：必填信息完整。
- `PENDING_ASSIGNMENT → PENDING_ACCEPTANCE`：L1 条件全部满足自动派单，或有权限人工/获批 L2 派单。
- `PENDING_ACCEPTANCE → PENDING_ASSIGNMENT`：维修人员拒绝并填写原因。
- `PENDING_ACCEPTANCE → IN_PROGRESS`：维修人员接单并开始处理；接单和开始可记录为两个事件，但页面主状态不新增私有枚举。
- `IN_PROGRESS → PENDING_INSPECTION`：维修人员提交完工结果。
- `PENDING_INSPECTION → IN_PROGRESS`：客服或经理验收不通过。
- `PENDING_INSPECTION → CLOSED`：客服或经理验收通过并关闭。
- `CLOSED → IN_PROGRESS`：业主反馈未解决，经 PRD 允许的确认动作重开并保留前次记录。

取消和驳回规则：

- 业主只能创建取消申请，不直接改变工单状态。
- `PENDING_INFO`、`PENDING_ASSIGNMENT`、`PENDING_ACCEPTANCE` 可由客服或经理确认取消并进入 `CANCELLED`。
- `IN_PROGRESS`、`PENDING_INSPECTION` 仅经理可以取消，必须填写原因并通知相关人员。
- `PENDING_INFO`、`PENDING_ASSIGNMENT` 可由客服或经理因无效、重复或不属于物业服务范围进入 `REJECTED`，必须填写依据。
- `CANCELLED`、`REJECTED` 均为终止状态，不允许重开；后续仍需处理时创建新工单并关联原工单。
- L3 风险不进入自动派单转换。

### `STATE-BILL-001` 账单

`DRAFT_PREVIEW → CONFIRMED_UNPAID → PARTIALLY_PAID → PAID`，另有终止状态 `CANCELLED`。

- 预览不是正式账单，不参与应缴统计。
- PaymentAllocation 成功后按余额原子地进入 `PARTIALLY_PAID` 或 `PAID`。
- PaymentAdjustment 通过关联记录重算余额，不覆盖原 Payment。
- 只有 `CONFIRMED_UNPAID` 且不存在任何 Payment、PaymentAllocation 或 PaymentAdjustment 的账单，才允许 `ROLE-003` 人工取消并进入 `CANCELLED`。
- 取消账单必须在同一业务事务中终止有效 CollectionTask，并将目标为该账单的 `PENDING` ApprovalRequest 置为 `INVALIDATED`。
- 存在任何缴费相关记录时禁止取消，只能通过关联更正轨迹修正。
- `CANCELLED` 不进入收缴率分母。

### `STATE-BILL-IMP-001` 收费标准导入批次（31，B05 Phase 7）

`READY | INVALID`（上传即同步校验完成，二者皆为批次可用终态）→ `CONFIRMED | FAILED`

- `ChargeStandardImportBatch` 按 `tenant/community` 隔离，记录 `fileName、totalRows、validRows、errorCount、rows(JSONB)、errors(JSONB)、createdBy、version(乐观锁)`；批次不是 `ChargeStandard`，确认前不代表任何收费标准事实。
- `INVALID` 为终态：修正后必须重新上传生成新批次，不支持批次内重验。
- `READY → CONFIRMED`：仅 ROLE-003 确认；确认事务以 REPEATABLE_READ 快照复核既有 ACTIVE 收费标准冲突后整批写入，charge_standard 写入、批次状态更新与 `CHARGE_STANDARDS_IMPORTED` 审计事件同事务提交；任一行失败全批回滚进入 `FAILED`，不得留下部分收费标准。
- `READY → FAILED` 的批次不可重试，必须重新上传；`CONFIRMED` 的批次不可再次确认（幂等重放返回原结果）。
- 导入行通过校验的语义：字段完整、枚举合法、`effectiveFrom ≥ 当日（Asia/Shanghai）`、批内与既有 ACTIVE 标准均无 `name+feeType` 重复；导入不修改既有标准，不回算历史账单。

### `STATE-BILL-ADJ-001` 收费标准调整申请（16.d，B05 Phase 8）

`PENDING → APPROVED | REJECTED | EXPIRED`

- 仅 ROLE-003 可发起；申请对象为既有 ACTIVE 收费标准，新单价不得与当前相同，`effectiveFrom ≥ 当日`；同一标准同时最多一个 `PENDING` 申请。
- 发起同事务创建 `CHARGE_STANDARD_ADJUSTMENT` 审批请求（STATE-APR-001，requires_role003，24 小时过期）；申请与审批通过同一乐观锁目标版本（收费标准 version）绑定。
- `PENDING → APPROVED`：仅审批批准触发；执行器在审批事务内以申请时版本复核收费标准后原子生效——旧行 `effective_to` 收口为新生效日前一天、新行插入（继承名称/费类型/周期与原结束日期，version 从 0 计）、`ChargeStandardHistory` 追加、`CHARGE_STANDARD_ADJUSTED` 审计同事务提交。历史账单不回算（账单生成按生效区间匹配既有语义）。
- `PENDING → REJECTED/EXPIRED`：审批拒绝/退回/撤回/过期/失效（含执行器版本冲突使审批失效）时由终态事件监听同步，不产生任何 `charge_standard` 或 history 变化；不做回滚，回滚 = 再发一次反向调整申请。
- 版本冲突、标准停用或生效日期已过的申请在审批执行时失效，不产生部分生效数据。

### `STATE-COL-001` 催缴任务

`ACTIVE ↔ PAUSED → COMPLETED | CANCELLED`。

- ServiceDispute 生效后争议房屋范围内所有自动催缴必须进入或保持 `PAUSED`。
- 服务问题验收不会自动恢复；只有 `ROLE-003` 批准恢复后才回到 `ACTIVE`。
- 缴清后进入 `COMPLETED`；同账单同阶段不得重复存在有效任务。
- 单次提醒跳过（27.b）复用 FR-COL-003 与 AI Agent Spec §8.4：仅 ROLE-003 可将同任务、同 Tenant/Community 的 PENDING 或 DRAFT_LETTER 置 SKIPPED，任务须为 ACTIVE/PAUSED；跳过不解除争议暂停，不修改账单。SENDING/SENT/FAILED/RETRY、已 SKIPPED 或终态任务返回 409 STATE_CONFLICT；重复请求不得覆盖首次原因。跳过与发送/草稿生成/审批执行按房屋事务锁串行，并用原状态条件更新；SKIPPED 节点不得被扫描或草稿生成恢复。草稿跳过按 STATE-APR-001 同事务失效该任务对应的 PENDING COLLECTION_LETTER_SEND 审批，不影响其他动作或历史审批；提醒、审批与成功审计原子提交。
- 14.d 的逾期阶段是查询展示分类，按上海自然日与 Bill.dueDate 的天数差划为 1～6、7～14、15～29、30 天及以上；仅纳入已逾期、未缴余额大于零的未缴或部分缴费账单。它不写入 CollectionTask，不改变催缴状态机、提醒节点或 Agent L1/L2/L3 风险分级。任务日期筛选取 CollectionTask.createdAt，不以 nextActionAt 或 Bill.dueDate 代替。
- 15.b 的提醒查询复用持久化 PENDING/SENDING/SENT/SKIPPED/FAILED/RETRY/DRAFT_LETTER 状态，不新增状态转换。SENT 表示系统记录为已发送，历史记录没有可靠消息关联，无法独立核实实际消息创建；送达展示 UNAVAILABLE 是无可靠回执的只读语义，不是新的业务终态。SENT/FAILED/RETRY 计数取筛选后的当前记录，不代表历史尝试或失败次数。人工沟通摘要（14.f）由 customerservice 受控只读端口提供：催缴通知专用会话（source=COLLECTION_REMINDER，owner+unit 唯一）全量统计；普通会话按 owner+unit 维度统计任务窗口内（含近 30 天约束）消息，明确不是任务专属、不写入 CollectionTask 或任何关联表；摘要只含计数/最近时间/最近方向，不含消息正文，无绑定业主时摘要不可获取（null）。
- 人工新建催缴任务（27.c）：仅 ROLE-003 可对单张已逾期且仍有未缴余额的账单补建任务，来源标记 `MANUAL`（扫描生成为 `SCAN`），初始 `currentStage=0`；房屋存在未关闭服务争议时初始为 `PAUSED`（`pausedReason=DISPUTE`、`pausedAt` 记录创建时刻），否则 `ACTIVE`，人工创建不得绕过争议暂停。创建不新增状态、不发送提醒、不生成草稿、不触发审批。同一账单已存在 ACTIVE/PAUSED 任务时拒绝（409 STATE_CONFLICT），受 `uq_collection_task_active` 部分唯一索引约束；创建与成功审计原子提交，来源仅用于区分扫描与人工，不改变既有转换规则。
- 催缴策略节点参数（15.c/29）：`CollectionStrategy` 为 community 级单行配置（`uq_collection_strategy_community`），`nodes` 仅允许 1/7/15/30 四个既有节点键，每节点含 `enabled` 与 `channel`（V1 仅 `OWNER_WEB`）；不是状态机、不参与审批、不建版本历史，只有配置行乐观锁 `version`。无配置行为代码内置默认（全节点启用，来源 `SYSTEM_DEFAULT`）；存在配置行来源 `CUSTOM`，修改即时生效并同事务记 `COLLECTION_STRATEGY_UPDATED` 审计。停用节点在每日扫描中不触达、不推进 `currentStage`（恢复启用后下一扫描按既有节点防重规则处理）；人工批量命中停用节点逐项 `SKIPPED(NODE_DISABLED)`。策略只做节点开关，不改变 14.d 节点划分、模板内容生成、争议暂停（FR-COL-006）与人工单次跳过（FR-COL-003）语义。

### `STATE-PROM-001` 缴费承诺

`RECORDED → DUE → FULFILLED | BROKEN | CANCELLED`。只有真实 Payment 可使承诺进入 `FULFILLED`；承诺本身不改变账单。到期扫描与缴费兑现必须在承诺行上串行化：扫描创建的跟进 WorkItem 使用稳定 business key；若账单随后缴清，承诺进入 `FULFILLED`，关联活跃 WorkItem 同事务转为 `DONE` 并保留审计。

### `STATE-DSP-001` 服务争议

`OPEN → SERVICE_RESOLVED → RECOVERY_PENDING → CLOSED`。

- `OPEN` 自动暂停争议房屋催缴。
- 工单验收或人工确认服务完成后进入 `SERVICE_RESOLVED`，仍保持暂停。
- Agent 提出恢复建议后进入 `RECOVERY_PENDING`。
- `ROLE-003` 批准恢复后进入 `CLOSED` 并解除该争议造成的暂停；拒绝后返回 `SERVICE_RESOLVED`。

### `STATE-APR-001` L2 审批

`PENDING → APPROVED | REJECTED | RETURNED | WITHDRAWN | EXPIRED | INVALIDATED`。

- `APPROVED` 仅表示审批成立；实际执行结果必须另写业务事件和审计事件。
- 目标对象版本或状态变化导致前置条件不再满足时进入 `INVALIDATED`，不得执行旧动作。
- 财务领域 L2 只有 `ROLE-003` 可转换为 `APPROVED`；经理无该角色时必须拒绝授权。
- 创建 24 小时后仍为 `PENDING` 的请求进入 `EXPIRED`；目标对象先发生状态或版本变化时立即进入 `INVALIDATED`。
- 发起人只可将本人发起且仍为 `PENDING` 的请求撤回为 `WITHDRAWN`。
- `RETURNED` 请求不可原地修改；发起人必须创建新 ApprovalRequest，并通过 `previous_request_id` 关联原请求。

### `STATE-FT-001` 失败任务（M8）

完整状态转换路径：

```text
FAILED ──→ TAKEN_OVER ──→ RETRY_SUBMITTED ──→ RECOVERED
  │                            │
  └──────→ RETRY_SUBMITTED     └──────→ FAILED
```

- `FAILED`：Agent/Worker 最终失败，等待人工处理。原失败记录不可删除。
- `TAKEN_OVER`：人工接管，原子创建 FAILED_TASK WorkItem（takeoverWorkItemId），人工在业务页面处理。
- `RETRY_SUBMITTED`：重试已提交，创建新任务（retryTaskId），等待结果。同一失败任务只能存在一个有效重试（Idempotency-Key + If-Match）。
- `RECOVERED`：重试成功，恢复正常。
- `RETRY_SUBMITTED → FAILED`：普通任务重试失败时 attempts 增加、更新错误摘要，达到 maxAttempts 后 retryable=false。批量派单例外不增加超过 maxAttempts 的 FailedTask attempts；每个新 WorkflowTask 仍自行运行既有自动上限，人工提交时原子增加 `manualRetryCount`，失败回退后仅当 `manualRetryCount < manualRetryLimit` 且来源状态仍有效时 retryable=true。其他来源/任务类型不得使用该例外。
- `sourceType` 区分 AGENT_RUN / WORKFLOW_TASK；`sourceId` 记录来源对象。
- **来源 SPI 冻结（M8-3a，M8-3 最终复审补充）**：`operations.api.FailedTaskSourceHandler` 接口由 `agentbridge` 和 `workflow` 分别实现——`sourceType()` 返回来源类型；`findSource(...)` 返回统一脱敏摘要；`submitRetry(...)` 提交重试。`operations.api.FailedTaskRetryResultService` 接口用于结果回写——`recovered(failedTaskId, retryTaskId, ...)`；`failed(failedTaskId, retryTaskId, errorCode, errorMessage, ...)`；`failedNonRetryable(...)` 用于人工取消等不可再次重试的失败。约束：operations 只依赖自己的 API/SPI，不引用 agentbridge/workflow 的 application、repository、domain 或 DTO；businessDomain 由来源实现计算；回写必须校验 failedTaskId + retryTaskId + 状态为 RETRY_SUBMITTED；重复、过期或未成功取得来源终态的回调不得覆盖当前状态。WorkflowTask 处于 RETRY_WAIT 时不得登记或回写 FailedTask；租约过期后的迟到成功仅在来源 RUNNING→SUCCEEDED 条件更新成功时才可回写 RECOVERED。
- **business key 冻结（M8-3a）**：takeover WorkItem = `failed-task:takeover:{failedTaskId}`；retry = `failed-task:retry:{failedTaskId}:v{expectedVersion}`。
- takeover 使用 Idempotency-Key + If-Match；retry 使用 Idempotency-Key + If-Match。
- **404/403/409（M8-3a）**：404 = 失败任务不存在或不属于当前 Tenant；403 = 当前角色无权操作该业务域；409 三类（VERSION_CONFLICT / STATE_CONFLICT / IDEMPOTENCY_CONFLICT）均返回 `FailedTaskConflictProblem`（`current` 为必填最新 FailedTaskResponse），前端可用 `current` 字段直接刷新列表，不需要猜错误子类型。
- 幂等：同 Idempotency-Key 同载荷返回首次结果；同 Key 不同载荷 409。同一失败任务只能存在一个有效重试。
- 审计：takeover 记录 FAILED_TASK_TAKEN_OVER；retry 记录 FAILED_TASK_RETRY_SUBMITTED；回退记录 FAILED_TASK_RETRY_FAILED；恢复记录 FAILED_TASK_RECOVERED。
- 角色域（M8-3a）：ROLE-001 全域；ROLE-002 CUSTOMER_SERVICE 域；ROLE-003 BILLING/COLLECTION 域；ROLE-004 无入口。
- 原任务上下文、失败码、correlationId、重试结果均可追溯。
- 批量派单 `manualRetryLimit=3`，按同一 FailedTask 重试链独立计数；同一 batchId 对应的任务恢复仍通过原 FailedTask/correlationId 链操作。第 3 次人工提交后不可再提交；该重试最终失败时批次保持 RUNNING、未完成项保持 PENDING。该规则不改变 WorkflowTask 单次自动尝试上限及其他任务策略。
- 来源任务状态变化时 retry 返回 409 STATE_CONFLICT，不修改旧失败记录。
- **Migration V24_2__failed_task_lifecycle.sql 冻结（M8-3a）**：`task_id` RENAME COLUMN → `source_id`（不长期并存）；新增 `source_type`、`business_domain`、`takeover_by`、`takeover_at`、`takeover_work_item_id`、`retry_task_id`、`version`。旧数据回填：`source_type = 'AGENT_RUN'`、`business_domain = 'AGENT'`、`version = 0`。删除旧唯一约束 `uq_failed_task_task`，改为 `UNIQUE(tenant_id, community_id, source_type, source_id)`。CHECK 约束：`source_type IN (AGENT_RUN, WORKFLOW_TASK)`、`status IN (FAILED, TAKEN_OVER, RETRY_SUBMITTED, RECOVERED)`、`business_domain IN` 已确认10个域、`attempts >= 0`、`max_attempts >= 1`、`attempts <= max_attempts`、`version >= 0`。状态字段一致性：TAKEN_OVER 必须有 takeover_by/takeover_at/takeover_work_item_id；RETRY_SUBMITTED/RECOVERED 必须有 retry_task_id；FAILED 可保留历史 retry_task_id；takeover_work_item_id 非空时唯一。RLS Policy 同时包含 USING 和 WITH CHECK，Tenant 和 Community 均校验。原 FailedTask 不可删除：application_role 不提供 DELETE、数据库 trigger 阻止 DELETE、测试清理使用 TRUNCATE。索引：`(tenant_id, community_id, status, updated_at DESC, id DESC)` 和 `(tenant_id, community_id, retryable, updated_at DESC, id DESC)`；来源唯一约束已支持来源精确查询，无需额外 `idx_failed_task_source(source_type, source_id)`。Flyway forward-only，验证：空库升级、从 V24_1 增量升级、数据回填、约束与 RLS。不修改历史 Migration，不占用 V25。

### `STATE-WO-BATCH-001` 批量分派协调状态

- 批次：`RUNNING → COMPLETED`。仅全部项目均为 `SUCCEEDED` 或 `FAILED` 后进入 `COMPLETED`；进程中断或无法写审计时保持 `RUNNING`，由相同批次键及原请求体恢复。
- 项目：`PENDING → SUCCEEDED | FAILED`。已终态项目恢复时跳过副作用并读取已有结果；失败尝试及失败结果的 AuditEvent 同事务落库，任一写入失败时项目仍为 `PENDING`、批次暂停恢复。
- 该协调状态机不改变 `STATE-WO-001`；逐项派单仍由现有 WorkOrder 状态机决定结果。RUNNING 批次及 PENDING 项不清理；批次转为 COMPLETED 时，为头记录及所有项设置同一 `expires_at = completed_at + 24 hours`，仅该期限届满后可清理。reason 不进入批次头/项、结果响应、AuditEvent context、日志或错误文本；为 Worker 和既有 FailedTask Retry 暂存于 WorkflowTask payload，批次转 COMPLETED 的同一事务中清除该批关联原始及重试任务中的 reason。RUNNING 批次无固定清理期限，payload 中的 reason 也可能无固定期限保留；该保留后果已由负责人确认。成功派单仍按现有业务规则写入 WorkOrderAssignment 和 WorkOrderEvent。
- WorkflowTask 与批次协调：Worker 正常领取时批次保持 `RUNNING`；WorkflowTask 达最大尝试次数后进入 `FAILED` 并登记既有 FailedTask，批次仍为 `RUNNING`、未完成项仍为 `PENDING`。FailedTask 通过 `correlationId=batchId` 关联批次；复用既有 WorkflowTask Retry 后，恢复任务沿用 correlationId 和原 payload，依批次/项持久状态跳过终态项并续跑 PENDING 项。该恢复不新增批次状态或角色；批次无完成 SLA，也不按时间自动失败。RUNNING 长期未恢复的数据持续保留并进入运营观察，不得自动清理。

## 6. 权限与业务不变量

1. `INV-001`：所有读取、写入、后台任务和 Agent 工具必须同时校验 Tenant、Community、账号状态、角色和数据范围。
2. `INV-002`：每个 V1 Tenant 最多一个有效 Community；页面与 API 不提供跨 Community 操作。
3. `INV-003`：同一房屋同一时刻最多一个有效主要缴费责任人；关系变更保留生效历史。
4. `INV-004`：没有 `ROLE-003` 的账号不得确认账单、登记或更正缴费，也不得批准恢复催缴或发送催缴函。
5. `INV-005`：维修人员只读写分配给自己的工单和最小必要业主信息，不得读取账单。
6. `INV-006`：人工确认信息优先于 Agent 推断，Agent 不得静默覆盖。
7. `INV-007`：L2 批准前不得产生业务副作用；L3 不存在自动执行或批量批准入口。
8. `INV-008`：同一房屋、费用类型和计费期间最多一张有效正式账单。
9. `INV-009`：Payment、PaymentAdjustment、已确认 Bill 和 AuditEvent 不允许直接删除或覆盖。
10. `INV-010`：争议房屋暂停期间，所有自动提醒、催缴函和自动升级均被拒绝。
11. `INV-011`：后台任务、人工和 Agent 使用相同状态转换与不变量，不因入口不同绕过规则。
12. `INV-012`：业主不能直接取消工单；取消或驳回的终止工单不可重开。
13. `INV-013`：存在任何缴费、分配或更正记录的正式账单不可取消。
14. `INV-014`：过期、失效、撤回、拒绝或退回的审批不得执行；退回后必须创建关联的新请求。
15. `INV-015`：一个业主联系人最多一个业主账号（含停用账号）；停用代替删除语义下停用账号仍占用名额，只能启用原账号，不得为同一联系人重建（决策 8，2026-08-18 项目负责人批准）。
16. `INV-016`：批量派单只允许 ROLE-001 对同一可信 Tenant/Community 下 1 至 20 个 `PENDING_ASSIGNMENT`、`NORMAL` 工单发起；每项使用自身推荐维修人、版本、必填 reason、逐项幂等键，可选 expectedCompletionAt。格式错误整批拒绝，业务失败逐项返回并继续。每项业务结果与对应成功/已分类失败 AuditEvent 在该项事务中一致提交；审计失败时不落逐项终态并暂停批次恢复。批次及逐项键同键同载荷安全重放、同键异载荷冲突；显式重试终态失败须用新键。ROLE-001 在同 Tenant/Community 可读批次。RUNNING 批次和逐项记录不清理；COMPLETED 后统一保留 24 小时再清理。reason 不进入批次头/项、结果响应、AuditEvent context、日志或错误文本；WorkflowTask payload 为执行和既有 FailedTask Retry 暂存 reason，批次完成事务清除所有关联任务 payload 中的 reason。未完成批次无固定清理期限，reason 可能无固定期限保留，此后果经负责人接受；成功派单仍在 WorkOrderAssignment/WorkOrderEvent 保存 reason。仅 `batch_work_order_assignment` 在自动 attempts 达到 maxAttempts 后仍允许 ROLE-001 使用既有 FailedTask Retry，最多提交 3 次/同一 FailedTask 链，次数独立记录在 manualRetryCount；其他任务类型保持原上限。人工次数耗尽且最终失败后批次仍 RUNNING、未完成项仍 PENDING。批量路径不得调用 Agent 私有工具，不得引入新的工单主状态转换。
17. `INV-017`：C09 批量公告仅 ROLE-001 对当前可信 Tenant/Community 的 1–1000 个不同 ACTIVE 且有有效房屋绑定的账号发起；预览与提交之间受众指纹必须一致。同社区同刻至多一个 RUNNING 批次，两次成功受理至少间隔 10 分钟。批次头、固定快照、任务、创建审计原子提交；同一 Tenant/Community 的幂等键只对应一份规范请求。每项在同一批次按账号唯一，终态不可回退；账号/绑定执行前失效只 SKIPPED，不发送。业主本人只读自己的 SENT 项，ROLE-001 可读同社区批次/逐项，其他角色不能发起或查询。正文、手机号和完整名单不进入审计或 WorkflowTask payload；V1 无自动删除。
18. `INV-018`：C10 导出只允许 ROLE-001 访问当前可信 Tenant/Community 内的 AuditEvent；一次请求完整返回至多 10,000 行，不产生部分文件。字段严格受 BR-032 白名单约束并执行 CSV 公式防护。导出操作审计必须先提交成功才允许发送文件；审计失败不得向调用方返回 CSV。导出文件不在服务器持久化。
19. `INV-019`：C05 Case 只允许 ROLE-001 读取处置字段并执行写操作；Tenant/Community 来自可信身份，Case 到 AuditEvent 和内部账号的引用由包含 Tenant/Community 的复合外键及 FORCE RLS 隔离。一个源 AuditEvent 最多一个 Case。创建、认领、转派、关闭和重开每个有效变更只写一条指定 `OPERATIONS/SUCCESS` AuditEvent，并与 Case 原子提交；写拒绝审计沿用独立事务（Case 读取被拒不写），普通校验/版本/状态冲突不新增拒绝事件。AuditEvent 不可变；V1 不自动创建、批量、Agent 写或物理删除/清理 Case。

20. `INV-020`：员工新建 Conversation 仅限 ROLE-001/002 在各自当前客服数据域操作；目标 OwnerAccount 必须 ACTIVE 且位于可信 Tenant/Community。可选 PropertyUnit 必须有该账号当前有效绑定。Conversation、首条 STAFF Message、初始化控制事实（`HUMAN_TAKEOVER → HUMAN_TAKEOVER`，操作人=创建员工，原因=固定初始化标识，见 STATE-CS-001）及成功审计同事务提交，初态为 WAITING_STAFF/HUMAN_TAKEOVER，默认不触发 Agent；来源不得为 OWNER_WEB。Idempotency-Key 同键同载荷返回原资源，同键异载荷冲突。历史结果重放（B04-D30）：原请求已成功且原 Key 在保留期内时，即使业主随后停用或绑定终止仍可重放首次结果，但须先验证当前员工角色、可信 Tenant/Community 与原会话当前可见性，不可见不得返回历史响应敏感信息；重放仅返回原始快照，不重新创建 Conversation/Message/控制事件/审计；新 Key 或过期 Key 重新校验 ACTIVE 业主及有效绑定。
21. `INV-021`：客服转单经人工公开workorder.api.ManualWorkOrderCreationPort，不复用Agent入口。Conversation 1:N 来源关系，每工单至多一来源、每Message至多一工单；Source Message仅本会话OWNER/STAFF。四字段保持B01后端入参语义：unitId为UUID标准文本，category可省略（内部null）、显式JSON null拒绝400、空串与省略不同；description/contactPhone按校验后的原始入参保存并参与固定JSON数组SHA-256，Backend不新增trim，UI沿用B01 trim。 按[23.c 唯一分支决策表](../tasks/completed/P016-B04-23c-conversation-to-work-order.md#43-唯一分支决策表d2)依序执行：所有请求先校验当前身份/角色/可信双域及对象可见性；未过期同作用域同Key异载荷优先409 IDEMPOTENCY_CONFLICT，同载荷重放首次成功快照（会话状态、Owner停用或绑定变化不阻断，但不可豁免当前访问门禁）。新Key/过期Key先检查OPEN/WAITING_STAFF，否则409 STATE_CONFLICT；再检查本会话OWNER/STAFF源及既有工单可见性；同源四字段不同409 DUPLICATE_KEY先于当前资格检查，同字段或无来源再校验ACTIVE Owner、当前有效绑定及会话Unit匹配，有会话Unit须相等、无Unit仅允许该Owner有效绑定房屋。资格失败统一安全404 NOT_FOUND；同字段资格通过返回已有工单，无来源资格通过才创建。 来源实体物理载体为workorder持有的conversation_work_order_source，保存版本1首次四字段hash且禁止普通UPDATE/DELETE；24h幂等清理不删来源。复合FK/CHECK/唯一/FORCE RLS约束双域、消息归属/发送方及关系基数，可变Owner/绑定/状态资格由服务端持锁证明。工单/来源/成功Audit及同步副作用统一事务；完整模型见System Design §8.4。
22. `INV-022`：单次知识文件导入至多创建一条 DRAFT KnowledgeArticle 和对应来源元数据；上传永不自动发布或覆盖已有条目，只有人工显式发布的内容可进入 Agent 检索。原件自 DRAFT 创建时间起保留 90 天后删除，非敏感来源元数据与审计保留；正文不得进入 AuditEvent 或应用日志。当前仅 ROLE-001 可信演示文件入口，不集成恶意软件扫描；格式校验与资源限制不能替代扫描，也不允许公开生产上传。首期优先同步；来源/处理凭据、进程限制和清理恢复物理模型待冻结与 Review，不引入完整异步任务状态机。
23. `INV-023`：客服/知识分析只聚合有持久事实支撑的记录。客服首响样本按上海时区 Conversation 最早 OWNER 入站消息的日期归组；只计入 `asOf` 前已发生的首条人工 STAFF 回复，回复跨日时仍回填至来源消息日期，排除 AGENT。首响以中位数汇总并返回样本数；B04 的 Intent 主题指标单独显示 unavailable，不阻断其他统计。11.b Phase 3 于 2026-10-08 批准搜索优先：热门文章/主题分析 operation、命中率、检索遥测和历史引用回填 Deferred，热门区仅 ROLE-001 明确 unavailable。原热门需求并未实现；未来恢复须证明最终回复关联、完整持久引用、引用时 PUBLISHED 与分类时态，不得从当前文章状态或不完整发布事件反推。任何分析不得推断、补造或以部分排行/0冒充可靠事实；聚合不暴露原始检索词、业主/会话/消息标识或正文，也不引入客服个人排名。不新增实体/状态/写操作。
24. `INV-024`：系统催缴通知会话只允许由可信批量来源创建：批量项（batchId+itemId）或 STAFF 发起且批次项 `approval_id` 匹配的 D30 审批（approvalId）。每日扫描、Agent Tool 与扫描来源审批不得创建专用会话。每个 Tenant/Community/Owner/Unit 最多一个 `COLLECTION_REMINDER` 会话；系统通知消息必须 `SYSTEM + OWNER_WEB`，不得冒充 AGENT；系统通知与专用会话中的业主回复均不得登记客服 AgentRun。会话、SYSTEM 消息、提醒状态、批次项与审计同事务提交；严格批量路径的消息/审计异常整体回滚后由外层独立记录失败，不得留下孤立会话或虚假 SENT。

## 7. 幂等、并发与审计

- 账单确认、缴费登记、付款分配、派单、提醒发送、审批执行和导入确认必须携带幂等标识；具体传输方式由 API Contract 定义。
- 状态转换必须校验对象当前版本；冲突时不做部分写入，返回最新状态供重新决策。
- 一笔 Payment 及其全部 PaymentAllocation 原子成功或整体失败。
- 自动提醒以账单、催缴阶段和计划节点建立唯一业务键。
- AuditEvent 只追加，至少记录 Tenant、Community、对象、操作者或 Agent、动作、风险等级、前后状态、时间、结果、原因和关联上下文。
- **P016-B02-C09 公告审计：** `OPERATIONS` 域 `OWNER_NOTIFICATION_BATCH_CREATED` 与 `OWNER_NOTIFICATION_BATCH_COMPLETED`/`OWNER_NOTIFICATION_BATCH_INTERRUPTED`，对象为 `owner_notification_batch`、objectId=batchId、actor 为发起 ROLE-001 的内部账号、correlationId=batchId；context 仅可包含 scopeType 与受理/成功/跳过/失败/未完成计数，不写标题、正文、手机号或收件账号列表。创建事件与批次/项/任务同事务，终态事件与批次状态同事务；审计失败则不得宣称受理或终态成功。逐项事实由不可变终态收件项承载，不生成每个账号的 AuditEvent。
- **P016-B02-C03 内部账号审计：** 成功的内部账号创建、资料/角色更新、enable/disable 实际状态转换、管理员重置密码和本人改密各追加一条 `IDENTITY` AuditEvent；动作依次为 `INTERNAL_ACCOUNT_CREATED`、`INTERNAL_ACCOUNT_UPDATED`、`INTERNAL_ACCOUNT_ENABLED`/`INTERNAL_ACCOUNT_DISABLED`、`INTERNAL_PASSWORD_RESET`、`INTERNAL_PASSWORD_CHANGED`。事件使用 `STAFF` actor、`internal_account` object 与 subject；只在 context 记录变更字段名、角色代码新增/移除差量，不记录显示名/手机号原值、密码/hash/session。enable/disable 仅在状态实际变化时写事件，重复调用的成功 no-op 不产生变更审计。账号状态变化写 before/after；密码操作不伪造账号状态变化。
- C03 中成功业务变更（包括角色分配和适用的 Session 撤销）与 AuditEvent 同事务提交；审计失败回滚该操作。已认证但无权执行的账号变更请求及对象级不可达/越权拒绝写 `SECURITY` 域 `REJECTED` AuditEvent，动作为 `INTERNAL_ACCOUNT_MUTATION_REJECTED`，objectType=`internal_account_management`、objectId=可信 Community ID、subjectActorId=被拒绝的操作者，审计在独立事务提交；目标隐藏规则维持原 HTTP 404，不在事件中暴露猜测的 accountId 是否存在。普通校验失败、旧密码错误及版本冲突不新增失败 AuditEvent；拒绝审计写入失败返回服务端错误。

- **P016-B02-C06 业主账号手机号编辑：** ROLE-001/002 仅可修改 OwnerAccount 的登录手机号。实际变更追加一条 `IDENTITY/SUCCESS/OWNER_ACCOUNT_UPDATED` AuditEvent，actor 为执行操作的内部账号，objectType=`owner_account`、objectId 为目标账号 ID；context 仅含变更字段名 `phone`，不得写入新旧手机号。账号更新、旧手机号全部 Session 撤销和成功审计同事务提交；审计或 Session 撤销失败时整体回滚。相同手机号提交为无变更，不撤销 Session、不追加变更审计。并发更新冲突不覆盖先提交值并返回 409 `VERSION_CONFLICT`。该规则不改变 INV-015 或房屋/联系人绑定。

- **P016-B02-C05 Case 审计：** 成功操作的 businessDomain=`OPERATIONS`、objectType=`exception_case`、objectId=Case ID；动作分别为 `AUDIT_EXCEPTION_CASE_CREATED`、`AUDIT_EXCEPTION_CASE_CLAIMED`、`AUDIT_EXCEPTION_CASE_REASSIGNED`、`AUDIT_EXCEPTION_CASE_CLOSED`、`AUDIT_EXCEPTION_CASE_REOPENED`。记录 actor、fromState/toState、correlationId=Case ID 和必要 `reason`；context 白名单仅含 sourceAuditEventId、处理人前后标识及关闭结论，不复制源事件 context、正文或个人信息。认领/转派/关闭/重开的变更和成功 AuditEvent 同事务；AuditEvent 写入失败整体回滚。已认证非 ROLE-001 的写拒绝及对象级隐藏拒绝通过 `appendIsolated` 追加 `SECURITY/REJECTED/AUDIT_EXCEPTION_MUTATION_REJECTED`，拒绝对象使用可信 Community 引用且不含猜测的目标 ID；拒绝审计写入失败返回服务端错误。字段校验、版本冲突和状态冲突不追加拒绝事件。拒绝操作不向受限角色泄露 Case 字段或对象是否存在。

## 8. 删除与归档

- 账号停用、知识条目停用、收费标准停用代替物理删除。停用账号仍占用"联系人 1:1 账号"名额（INV-015），只能启用原账号，不得重建。
- 业主与房屋关系通过失效时间结束，不覆盖历史主要缴费责任人。
- 工单、账单、缴费、催缴、审批和审计不提供普通业务用户物理删除入口。
- AuditExceptionCase 与其关联 AuditEvent 在 V1 不提供物理删除或自动清理；无需另建 CaseHistory 表。
- KnowledgeDocumentSource 的原件对象在 DRAFT 创建满 90 天时删除；摘要哈希、来源标识、格式、导入人/时间等非敏感元数据和审计保留。清理失败必须可被发现并重试；不因原件到期删除知识文章或其发布状态历史。KnowledgeImportCredential 的失败补偿（删除待补偿对象）与 90 天原件删除相互独立；补偿未完成的凭据不随 24 小时幂等到期删除。
- 比赛 V1 的具体保留期限和长期归档方案不在本阶段臆定，进入真实试点前完成合规 Review。

## 9. 页面与转换入口

| 领域转换 | 入口 |
|---|---|
| 导入校验与确认 | PAGE-ADM-004 / 人工 |
| 对话接管与归还 | PAGE-CS-002 / 人工 |
| 普通自动派单 | Agent 工具 / L1 |
| 冲突或紧急派单 | PAGE-AGT-001 / L2；L3 不提供派单入口 |
| 接单、处理、完工 | PAGE-WO-003 / 维修人员 |
| 验收、关闭、重开 | PAGE-WO-002、PAGE-OWN-004 / 人工与业主反馈 |
| 账单确认、缴费、更正 | PAGE-BILL-002、PAGE-BILL-003 / ROLE-003 人工 |
| 争议暂停 | Agent 工具 / L1，或 PAGE-COL-001 / ROLE-003 人工 |
| 恢复催缴、发送催缴函 | PAGE-AGT-001 / ROLE-003 L2 |
| 人工新建催缴任务（27.c） | PAGE-COL-001 / ROLE-003 人工；仅对已逾期欠费账单，来源 MANUAL |
| Agent 暂停与恢复 | PAGE-AGT-002 / 对应有权限人工 |
| 审计异常 Case 创建与处置 | PAGE-AUDIT-001 / PAGE-AUDIT-002，ROLE-001 人工 |

## 10. 独立 Review 结果

- `BLK-DOM-001`（Closed）：业主只申请取消；客服或经理可在处理前确认，处理后仅经理可取消；派单前可由客服或经理驳回无效、重复或非服务范围报修；终止后不可重开。
- `BLK-DOM-002`（Closed）：仅 `ROLE-003` 可取消没有任何缴费相关记录的未缴正式账单；取消原子终止催缴并使相关待审批失效。
- `BLK-DOM-003`（Closed）：L2 审批 24 小时过期，对象变化立即失效；发起人可撤回待审批请求；退回后创建关联的新请求。

独立 Review 已检查实体归属、状态可达性、角色权限、页面入口、幂等与审计规则，未发现其他 Blocking。

## 11. 转为 Active 的条件

- [x] PRD 要求的核心实体、关系和数据归属已覆盖。
- [x] 工单、账单、催缴、承诺、争议和审批状态机已建立。
- [x] 财务领域 L2 仅允许 `ROLE-003` 的规则已形成不变量。
- [x] 页面、人工、后台任务和 Agent 入口已建立映射。
- [x] `BLK-DOM-001` 至 `BLK-DOM-003` 已关闭。
- [x] 与 Product Design 完成交叉校准。
- [x] 独立 Review 完成，Blocking 为零。

## 员工助手型号、受理与决策

V43 将存量轮次标为 REGEX，新轮为 LOOP。租户、小区、员工、目录摘要和准入角色随轮次绑定，已受理的型号、版本与部署固定。步骤表以轮号和步号去重，保存工具标识、参数摘要、状态、耗时与提示模板版本，强制三域 RLS。原问题为处理在途/失败重试短暂加密保存，成功时清除，失败最多 24 小时并定时清理；长期元数据不保存明细正文或答案。返回原状态时仅在受权且短时结果还可取时展示业务数据。真实未缴筛选保留下钻依据；收款汇总或仅查催缴不会凭空产生账单分区。

**P017-T05 运营只读工具（审计/审批）。** 目录升级为 `staff-query-tools-v2`，新增两个 L1 只读工具：`ops.audit.query`（仅 ROLE-001，返回 occurredAt/businessDomain/action/result，Phase 1 排除 SECURITY 域，不含 actorId/actorName/subjectActorId/objectId/objectType/id/payload）与 `ops.approval.query`（ROLE-001/003，返回 approvalRequestId/actionType/status/riskLevel/createdAt，不含 targetId/targetSummary/requesterId/reason/表单快照）。工具×角色矩阵：`ops.audit.query`=ROLE-001；`ops.approval.query`=ROLE-001/003。可见性等价不变量（INV-022）：模型工具返回数据必须是同账号对应管理页可见数据的白名单子集，复用 `AuditEventQueryService`/`ApprovalRequestApplicationService` 既有查询与 SQL，工具分支显式传入轮次角色与 actorId（D8）；任何批准/驳回/退回/撤回/派单/发送等写动作永不注册进目录，写 ID 出现即 `REJECTED`。ROLE-002/004 与 SECURITY 域查询延后至 Phase 2。
**P017-T06 审计异常处置只读工具。** 目录升级为 `staff-query-tools-v3`，新增 `ops.audit_exception.query`（仅 ROLE-001）：默认 `OPEN`+`IN_PROGRESS`，`assignment` 仅 `all/mine/unassigned`；返回 `caseId/status/assigneeState/源事件域动作结果/resolution/时间`，不含 `assigneeActorId/createdByActorId/closedByActorId/reason/version`。新增不变量 INV-023：工具可见范围是 `/admin/audit-exceptions` 同账号可见数据的白名单子集，且强制排除源事件为 SECURITY 域的异常件（与 T05 D2 同口径）；`assigneeState` 在 Java 层派生，人员身份不出工具边界；任何建案/认领/转派/关闭/重开写动作永不注册。
**P017-T08 客服只读工具与多角色并集。** 目录升级为 `staff-query-tools-v4`，新增 `wo.work_order.overview`（ROLE-001/002：total/overdueCount/incompleteTimeFactCount/最近 7 天趋势/≤20 条工单摘要，不含 ownerName/unitName/unitId/description/维修员/附件/时间线）与 `cs.conversation.overview`（ROLE-001/002：指定上海自然日的聚合计数、首响中位数与样本数、来源计数，不含正文/业主/房号/会话 ID/最后消息预览；keyword 永不入参）。工具×角色矩阵新增两行，写动作（派单/接单/完成/驳回/取消/接管/回复）永不注册。新增不变量 INV-024：一个轮次可用的工具集合是该账号受理时全部有效角色的并集；`assistant_finance_chat_turn.loop_roles` 记录受理角色集合（`loop_role` 保留为主角色），轮次读取、工具调用与历史回看要求当前仍持有全部受理角色，任一撤权即 fail-closed；工具分支向业务端口只传递该工具允许的角色子集（看板审批可见性按账号受理角色并集的例外见 T10）。

**P017-T09 财务只读明细工具。** 目录升级为 `staff-query-tools-v5`，新增 `fin.bills.query`（ROLE-001/003：按费种/状态/账期重叠查询 ≤20 条账单编号、费种、账期、应收/已收/未收、到期日、状态；账期必须成对且跨度 ≤31 天或省略）、`fin.arrears.query`（ROLE-001/003：asOfDate、欠费总数、1–6/7–14/15–29/30+ 阶段计数与 ≤20 条账单摘要；不返回恒为 null 的 collectionStatus/disputeStatus）与 `fin.charge_standard.query`（ROLE-001/003：≤20 条标准；includeHistory=true 时对前 10 个标准返回最近一条已生效代际历史）。排除 ownerName/unitName/unitId/reference/note/operatorName/approvalId/decidedBy；开票/收款/退款/冲减/取消/调价/停用写动作永不注册。端口显式 roles/operatorId 并复核 TenantContext；可见性复用 billing 既有服务与 RLS。

**P017-T10 运营看板与制度检索。** 目录升级为 `staff-query-tools-v6`，新增 `ops.dashboard.overview`（仅 ROLE-001：asOf/health/可空指标/可选今日动态；不返回 pausedAgents 范围或原因、unavailableMetrics 原文、任务/工单 ID 或人员信息）与 `kb.article.search`（仅 ROLE-001：≤10 条 PUBLISHED 条目的 articleId/title/snippet/category；不含正文全文、草稿/停用条目、publishedBy、版本或导入信息）。看板服务新增显式 roles 重载，内部工具不依赖 SecurityContext；可空指标表示暂不可用。看板审批可见性按账号受理角色并集计算（工具仍仅 ROLE-001 可调用），以与 `/dashboard/summary` 同账号口径一致。导出/接管/重试/知识发布/停用写动作永不注册。

T02 使用现有 V42 原轮、账单及当前主要缴费绑定。在一次可重复读快照内按原条件分组或列账单。同一人按账号标识跨房合计，同名异人分别展示；账单选择还需匹配原绑定记录身份和账单版本。短引用无独立数据表。

历史 T03 基线：V42 保存员工财务对话的原轮引用、幂等键、规范化条件和完成状态。轮次归属包含租户、小区及具体员工。数据库读取故障可形成可重试的失败轮；重试沿用原轮统计日和筛选，读取最新余额与绑定。轮次元数据保留 30 天，原话、人员名单、账单号与金额不进入该表。

`assistant_model_setting` 按双域持有当前型号。诊断、候选预验证和员工任务均将用途、型号及设置版本固定在本人 `assistant_turn`；候选验证记录携带拟验证型号及当前版本，不写设置。切换需要本人同域的有效成功验证回执；同值保存不递增版本。

`assistant_gateway_run` 管理一次性诊断。`assistant_dispatch_advice`（V39）按同一轮记录决策阶段、物理尝试、已确认决定和工具读取结果，使用 FORCE RLS。READY_DECISION 可领取，SENDING 未知时不能补发，READY_TOOL 可从已确认决定继续。候选的受控映射在业务库维护，查看时复核本人、小区及当前维修资格。

V40 记录单次允许的动作，决定落库时核对其与本次许可相同。V41 的设置、受理与候选回执绑定部署与型号能力；历史协议记录可读，旧版本的成功候选不能作为新提升凭据。相同型号重新绑定不同部署属于新的配置版本。

制度对照复用既有知识条目、版本和状态；数据库未记录的适用范围／替代关系均不能通过发布时间推断。回执读取不占幂等键。新知识任务与只读回执均无需新增数据表或 Flyway 迁移。

**T04.1 隔离财务演示的轮次数据。** 首轮 ID 同时作为会话号。V44 将本人展示文本和有界来源选择附加到现有轮次。会话与消息按租户、小区、员工启用并强制 RLS，每次读取仍须核权，经理没有跨员工读取特权。本人问题、展示版终答、澄清问题及回答最多保留 30 天。`display_content` 可含演示合成数据中的姓名、房号、金额。单列的 `model_projection` 只从结构化筛选和经验证的来源合成单号生成，外发前再次核权。聊天历史不留工具原始 payload、SQL 或完整账单明细副本。到期按源记录创建时间计算，打开会话、改标题、生成摘要均不续期。标题和摘要随来源到期删除或以有效来源重算。既有 24 小时重试密文继续按 V43 的用途和期限处理。

T04.1 的一次新会话始于首次 ASK 成功受理。新会话、首轮及其可查的幂等键映射同事务提交。受理前拒绝或事务回滚不留会话；并发同键同载荷回放返回原会话和轮号。会话号只作定位，读写权限仍按当前身份核验。

V45 独立存放会话、展示及模型调用审计，V46 增加删除墓碑和停止终态，V47 补充本人轮次反馈、来源绑定的摘要与可选步骤跨度。反馈和摘要强制三域 RLS。反馈归属原轮，更新时保留原到期时间。摘要只保存实际获准的规范化条件和来源绑定，最早到期的会话或来源决定摘要期限。模型调用审计可记录已知 token 和可用的粗估费用，旧审计允许缺少新字段。

V45 的会话与消息绑定同域原轮，沿用原创建时间。新消息按本人保存许可写入，V44 历史继续通过旧记录读取。模型调用明细按轮和调用序号去重。业务终态与必需审计同事务，模型遥测独立持久化。

## 12. 修订记录

- 2026-08-06：依据 Active V1 PRD v1.0.0 与 ADR-001、ADR-002 创建 Draft v0.1.0，建立实体关系、九类状态机、权限不变量、审计幂等规则和三项 Review Blocking。
- 2026-08-06：项目负责人确认工单终止、正式账单取消和 L2 审批生命周期规则；关闭三项 Blocking，与 Product Design 完成交叉校准并通过独立 Review，转为 Active v1.0.0。
- 2026-08-19：登记 `INV-015`（一个业主联系人最多一个业主账号，含停用；停用代替删除语义下不得重建，决策 8）；同步 `ENTITY-IDN-002` 描述、§4 核心关系与 §8 删除归档口径（v1.0.1，P003-M2-5 第 6 步）。
- 2026-08-22：`ENTITY-AGT-002` 补充 scope_id 取值约定（AGENT 级预置 UUID 常量，OWNER/CONVERSATION/COLLECTION 分别取 owner_account_id/conversation_id/collection_task_id）；v1.0.2，P006-M4-3 步骤 0。
- 2026-08-31：M8 文档传播——`ENTITY-AGT-002` 冻结为单 scope 单当前行（UNIQUE 全量约束，ACTIVE↔PAUSED，历史由 AuditEvent 保存）；新增 `STATE-FT-001` 失败任务状态机（含 RETRY_SUBMITTED→FAILED 回退路径、attempts/retryable 语义）；新增 `ENTITY-OPS-003` FailedTask 实体（含 businessDomain 可信来源域、角色域授权）；`ENTITY-OPS-002` 增强 BusinessDomain/subjectActorId/correlationId/context；`ENTITY-OPS-001` 增加 FAILED_TASK 类型。v1.0.3，P009-M8-0。
- 2026-09-03：M8-3a 失败任务契约冻结——`STATE-FT-001` 增加来源 SPI 冻结（AGENT_RUN/WORKFLOW_TASK 仅通过公开端口）、business key 冻结（takeover/retry）、404/403/409 规则、幂等和审计规则；冻结 Migration V24_2__failed_task_lifecycle.sql（增加 source_type/source_id/business_domain/takeover_by/takeover_at/takeover_work_item_id/retry_task_id/version）。v1.0.4，P009-M8-3a。
- 2026-09-08：M8-3 最终生产链路复审——来源 SPI 增加 `failedNonRetryable`；冻结 Workflow RETRY_WAIT 不登记/回写、CANCELLED 不可重试回退和租约过期迟到成功条件更新规则。v1.0.5，代码 `149127e`。
- 2026-09-14：P010-12 Review follow-up——STATE-PROM-001 冻结到期扫描与缴费的承诺行串行化；缴清后关联到期 WorkItem 自动 `DONE` 并写审计，避免已缴费仍待跟进。v1.0.6。
- 2026-09-19：P011 独立 Review——ENTITY-WO-003 增加维修 Agent `APPROVAL_REQUESTED` 事件及 approvalRequestId，用持久化事实还原 L2 路径。v1.0.7。
- 2026-09-28：经负责人确认登记 `INV-016`，冻结批量派单角色、范围、逐项事务/冲突/审计及幂等业务不变量；不新增 WorkOrder 主状态。具体批次恢复、持久化方案待 C03 评审（v1.0.8，P016-B01-22.b）。
- 2026-09-28：负责人批准 C03 六项技术/体验决定；新增批次/逐项实体与协调状态机，明确字段、查询授权、恢复、24 小时保留和失败审计暂停条件（v1.0.9，P016-B01-C03）。
- 2026-09-29：负责人确认 RUNNING 批次/逐项不清理，COMPLETED 后 24 小时清理；将 `expires_at` 明确为完成时起算，RUNNING 时为空（v1.1.1，P016-B01-C03）。
- 2026-09-29：负责人确认 WorkflowTask 最终失败后批次保持 RUNNING、未完成项保持 PENDING，按 correlationId 复用 FailedTask Retry 恢复且不设完成 SLA；独立 Review 通过，转 Active v1.1.2（P016-B01-C03）。
- 2026-09-29：负责人接受 reason 生命周期例外：WorkflowTask payload 暂存原文供执行和 Retry，批次完成事务清除关联 payload；未完成批次可无固定期限保留，既有派单记录仍保存 reason。更新 INV-016 与批次实体状态规则（v1.1.3，P016-B01-C03）。
- 2026-09-29：负责人批准批量派单 FailedTask 在自动尝试上限后最多人工 Retry 3 次；独立计数，不改变通用 attempts/上限及其他任务类型，人工次数耗尽后保持批次 RUNNING/项目 PENDING（v1.1.4，P016-B01-C03）。
- 2026-10-02：负责人批准 C06 仅编辑业主账号登录手机号；新增成功变更审计、旧 Session 撤销与账号更新原子性、同值无副作用及并发冲突规则，不改变 INV-015（v1.1.6）。
- 2026-10-02：C09 新增独立站内公告批次/收件项 ENTITY-OPS-004/005、STATE-NOT-001 与 INV-017；冻结受众快照、逐项终态、INTERRUPTED 恢复、批次汇总审计和 V1 保留边界（v1.1.7）。
- 2026-10-03：负责人批准 C10 审计导出规则；新增 INV-018，明确 ROLE-001/可信 Tenant、字段白名单、整批上限、审计先提交和无服务器文件留存（v1.1.8）。
- 2026-10-03：负责人确认 C05 八项方案；新增 ENTITY-OPS-006、STATE-EXC-001、INV-019，冻结事件唯一关联、状态与转派、原因、并发、原子审计、RLS 复合引用及 V1 保留边界；明确 IN_PROGRESS 当前处理人可同版本重试认领 no-op、重开后已分派 OPEN 不可认领、版本冲突先于 no-op，并且转派 no-op 仍须通过目标资格校验（v1.1.9）。
- 2026-10-03：INV-019 明确写拒绝审计沿用独立事务、Case 读取被拒不写拒绝事件，与 PRD BR-033 口径统一（v1.1.10）。
- 2026-10-04：传播 P016-B04 领域规则，新增 KnowledgeDocumentSource 与 ConversationWorkOrderSource 概念关系及 INV-020～023；冻结员工会话初态/Agent 禁止、工单来源基数/原子提交、知识原件 90 天删除和分析事实边界。未决定物理模型或处理状态机（v1.1.11）。
- 2026-10-04：负责人确认首响中位数+样本数及会话转工单来源仅限 OWNER/STAFF 人工消息；更新 INV-021/023，Intent 与检索事实完整性仍待技术核实（v1.1.12）。
- 2026-09-28：负责人选择将 C03 协调工作转交现有异步 Worker；批次既有 RUNNING/COMPLETED 与项状态暂不变，任务最终失败建议复用现有 WORKFLOW_TASK FailedTask Retry，原批次/项状态不变，correlationId 关联批次；本文待 Spec Review，不授权编码（v1.1.0，P016-B01-C03 性能复审）。
- 2026-10-04：负责人确认 B04-D21～D24，细化 INV-021 的原始请求指纹比较及幂等冲突优先级，并在 INV-023 冻结上海日期 cohort/跨日首响回填、Intent 主题暂缓、检索命中率不纳入 B04 与引用覆盖不足时热门指标不可用（v1.1.13）。
- 2026-10-05：负责人确认 B04-D26：STATE-CS-001 明确 Conversation 底层接管状态与客服 Agent/Owner/Conversation scope 的 AgentControl PAUSED overlay 独立；有效暂停不覆盖底层状态（v1.1.14）。
- 2026-10-08：传播11.b负责人B01～B03批准设计：Phase3搜索优先，category精确输入/本页建议，共谓词/稳定分页/只读REPEATABLE_READ/安全错误；热门operation等Deferred，搜索未实施、Coding Ready未批准（v1.1.15）。
- 2026-10-09：负责人确认 B04-D30/D31（23.b）：STATE-CS-001 增加 HUMAN_TAKEOVER→HUMAN_TAKEOVER 初始化控制事实（操作人=创建员工、原因=固定标识，非真实转换、不伪造 AGENT_ACTIVE 前态，统计按底层状态不按事件行数）；INV-020 补初始化控制事实同事务提交与历史结果重放授权顺序（v1.1.16）。

- 2026-10-09：23.b Changes Required定向修订：补processingState/hasUnreadForOwner待复审初始化方案及小程序消费冲突，D30/D31批准范围不变（v1.1.17）。
- 2026-10-09：负责人二轮 Review 确认 B04-D32/D33：23.b 四字段初态（WAITING_STAFF/HUMAN_TAKEOVER/WAITING_HUMAN/hasUnreadForOwner=false）转已批准，小程序 WAITING_HUMAN 文案按 D33 改"等待物业人员处理"并纳入实施范围（v1.1.18）。
- 2026-10-11：传播 B04-D37 演示范围（21.b 不集成恶意软件扫描）并冻结 21.b 物理模型：新增 ENTITY-KB-003 KnowledgeImportCredential（入口专用幂等/处理状态/失败补偿，未补偿不随 24h 到期删除），KnowledgeDocumentSource 与凭据表的存储字段/外键定稿引用 System Design §11.3；补偿与 90 天保留相互独立；正式 Migration 待实施授权（v1.1.19 补记、v1.1.20）。

- 2026-10-12：按负责人23.c D1～D4设计决策定向传播：规范化/历史重放唯一分支、持久回源及端口/来源/事务/清理；两项Major修订待独立复审，未授权业务编码或运行验证。
- 2026-10-16：负责人确认 27.c 人工新建催缴任务规则：仅 ROLE-003、以已逾期欠费账单为对象、来源 MANUAL、已有 ACTIVE/PAUSED 任务返回 409、有未关闭争议则初始 PAUSED(DISPUTE)。STATE-COL-001 增补人工创建来源/初态/去重规则，权限矩阵增加人工新建催缴任务行；不新增状态转换或发送能力（v1.1.26）。
- 2026-11-20：v1.1.29，登记 V38～V39 的型号绑定、候选证明与分步执行状态。
- 2026-11-20：v1.1.30，登记员工规则查询、语义许可及部署绑定的本轮变更。
- 2026-11-20：v1.1.31，补齐 P017 同终点验收、制度对照、回执恢复与滚动发布的本轮口径。
- 2026-11-22：v1.1.35，登记演示会话展示与投影分列、三域本人隔离和 30 天留存规则。
- 2026-11-22：v1.1.36，登记会话、首轮和幂等定位一起受理的设计约束。
- 2026-11-24：v1.1.37，新增 P017-T05 运营只读工具（ops.audit.query/ops.approval.query）与可见性等价不变量 INV-022，目录升级 v2。
- 2026-11-24：v1.1.38，新增 P017-T06 审计异常处置工具与 INV-023（白名单子集、排除 SECURITY 源事件、写动作永不注册），目录升级 v3。
- 2026-11-25：v1.1.39，新增 P017-T08 客服工单/会话只读工具、Migration V48 `loop_roles` 与 INV-024（多角色并集、全角色存续校验）。
- 2026-11-25：v1.1.40，新增 P017-T09/T10 财务明细、运营看板与制度检索只读工具，目录升级 v5/v6，明确白名单、null 指标与写动作永不注册。
- 2026-11-26：v1.1.41，P018 Phase 0 传播——升级 `ENTITY-KB-001/002`、新增 `ENTITY-KB-004`～`010`，升级 `STATE-KB-001` 为知识页/不可变修订版双状态机与不变量 I1～I9（[P018 Spec](plans/completed/P018-llm-wiki-knowledge-spec.md)、`ADR-024/025`）。
- 2026-11-27：v1.1.42，P018 Phase 2 设计收敛传播——补齐修订版回滚、双向链接生命周期与防环、知识缺口复发重开与 `V52` 发布同事务闭环、检索调试沙盒零副作用领域规则（[P018 Phase 2 Spec](plans/completed/P018-phase2-workbench-spec.md)）。

## 14.b 收款趋势读取口径（2026-10-13）

按 Payment.paid_at 的 Asia/Shanghai 自然月统计原始 Payment.amount，一笔多账单分配只计一次。先按 payment_id 合计同 Tenant/Community 的 PaymentAdjustment.amount，再计算当前净额（原始金额减全部 REVERSAL/CORRECTION）；调整归原 Payment 的月份/method，不表示调整月份现金流或历史月末值。时间范围为首月月初（含）至末月下一月月初（不含），最多十二个月；金额使用十进制定点计算。使用服务端可信角色/双域与 FORCE RLS，不接受客户端 Tenant/Community。账期应缴/实缴/取消/未到期沿用 FR-BILL-014，单次只读事务使用同一 PostgreSQL REPEATABLE READ 快照。无 Schema/状态机/写权限变更。

## 27.d 批次与提醒不变量（2026-10-18）

- 批次是既有提醒/审批的编排记录，不新增催缴任务状态或第二套发送链。仅 ROLE-003 发起、读取和重试；双域与FORCE RLS保护批次及项，复合外键保证批次/任务同域。
- 批次 RUNNING → COMPLETED | INTERRUPTED；COMPLETED仅表示无PENDING，不表示全部发送。逐项 PENDING → SENT | AWAITING_APPROVAL | SKIPPED | FAILED，SENT必须取得现有站内消息ID；AWAITING_APPROVAL不是发送成功。批次终态与逐项审计准确归属原发起人。
- 每项登记时固定账单上海自然日最高到期节点1/7/15/30，锁内执行时重新校验；节点已变化则跳过，不改成另一个节点。PAUSED/未关闭争议/结清/终态不得发送。已SENT/SKIPPED不补发，D30只建或复用草稿及PENDING L2审批，不复活拒绝/过期审批。
- 幂等空间包含双域/发起人/操作版本，规范化去重排序taskIds。同键异请求409，同键重放返回原批次。逐项独立事务，经billing公开端口先锁账单行再取房屋锁并重读任务/争议，防止并发缴清/取消后发送或覆盖任务终态；房屋锁与扫描/Agent/跳过/审批共用。精确匹配同双域、同业主及同房屋的现有对话，无匹配则失败。消息、提醒、项结果及审计原子提交；人工批次审批来源为STAFF及真实发起人。
- retry建立关联父批的新批，仅复制FAILED及INTERRUPTED的PENDING，保留原节点，旧批结果不改。并发retry仍受节点防重保护。记录只含ID/节点/安全原因码，不复制消息正文或原始异常。
