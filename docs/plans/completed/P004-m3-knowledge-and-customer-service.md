---
title: M3 知识库与客服对话人工闭环落地计划
plan_id: P004
status: Archived
version: 0.2.0
owner: 项目负责人
reviewers:
  - 纵向业务负责人
created_at: 2026-08-20
last_updated: 2026-08-21
scope:
  - knowledge/customerservice 两个后端模块（知识库、对话、消息、接管控制）
  - 客服账单摘要接口与字段级授权（最小 bill 表，M6 扩展）
  - 管理端知识库/对话页面与业主端消息页
  - AC-008 接管拒绝框架与 AC-031 摘要字段验收
out_of_scope:
  - 任何 Agent 自动化（客服 Agent、意图识别、agentbridge 门禁管线，M4 接入）
  - AgentControl 全量能力与表结构（M4 建立；M3 只建 customerservice 对话控制表）
  - 意图标注 API/UI（契约无定义；intent 表 M3 建表为 M4 预留）
  - 工单（M5）、账单收费标准/生成/缴费/更正（M6）、催缴/承诺/争议（M7）
  - 消息附件上传/下载（files tag 下载端点留后续里程碑；attachmentIds 字段保留但恒空）
  - 契约变更（按 Active 契约 v1.0.2 实现，不修改 docs/06-api-contract.yaml）
governing_document: docs/09-delivery-plan.md（M3 里程碑）
---

# M3 知识库与客服对话人工闭环落地计划

## 1. 目标与最终结果

本计划执行 Delivery Plan 的 M3 里程碑，完成 US-003（业主消息与客服接管）的人工部分：知识库发布管理、业主消息与客服对话、多意图标注（人工确认，M3 建表为 M4 预留）、客服补录、人工接管与归还、客服账单摘要可见性。本里程碑不含 Agent 自动化，客服 Agent 在 M4 接入。

完成后应当达到以下可观察结果：

1. 经理登录管理端后可以创建、编辑、发布和停用知识库条目，未发布或已停用内容不得成为任何回答依据（`FR-CS-001`、`BR-008`、`STATE-KB-001`：DRAFT → PUBLISHED → DISABLED，重新发布产生新发布事件）。
2. 业主在手机 Web 端可以新建消息、查看本人历史对话；客服可以补录电话/线下/微信渠道收到的诉求并标明来源（`FR-CS-002`、`FR-CS-009`）；消息原文不可变（数据库级约束，无更新/删除端点）。
3. 客服可以接管和归还对话；接管后界面明确显示人工控制状态，接管期间 Agent 写操作被拒绝的框架生效（`FR-CS-008`、`AC-008` 框架：接管状态正确持久化 + 接管检查组件 `isAgentWriteAllowed=false`，M4 接入 Agent 时复用同一检查）。
4. 客服查看业主账单时仅可见 `FR-CS-010` 允许的摘要字段（应缴、已缴、未缴、到期日、欠费时长、承诺与争议状态），响应 Schema 不含付款方式、凭据、冲销与财务内部备注（`AC-031`、`TEST-SEC-010`）；M3 阶段承诺/争议状态恒 null，数据接线随 M7（决策 1/假设 6）。
5. 对话业务状态按消息驱动转换（业主消息 → OPEN，客服消息 → WAITING_OWNER；WAITING_*/RESOLVED 新消息回 OPEN）；控制状态独立记录（AGENT_ACTIVE ↔ HUMAN_TAKEOVER），与业务状态互不覆盖（`STATE-CS-001`）。
6. `FR-CS-001/002/008/009/010` 矩阵行满足，`AC-008`（接管拒绝框架）与 `AC-031`（账单摘要字段）通过，功能完成级 DoD（Quality Spec §3.2）满足。

## 2. 当前工作区状态

- M2 身份与基础台账已完成（P003，2026-08-19 验收通过，纵向业务负责人独立复核无 Blocking）：identity/property/importjob 模块、Migration V4~V8、业主登录体系、Excel 导入、安全隔离测试收口；`npm run verify` 全绿（Java 61 测试、前端 4 项、TEST-CON-001/002、Python 3 项）。
- Git 分支：`feat/m3-knowledge-customer-service`（2026-08-20 从 main 创建），工作区干净。
- `apps/server`：13 个 Spring Modulith 骨架模块已注册（含 `knowledge`、`customerservice`、`workflow`、`shared`、`config`、`web`）；identity/property/importjob 已实现；最小 Outbox/Worker 骨架、POI、MinIO SDK、幂等键、CSRF、Problem Details、RLS 基础设施全部就绪。
- `apps/web`：管理端（登录/账号/台账/导入/工作台）与业主端（登录/房屋摘要）页面就绪；`packages/api-client` 已从契约 v1.0.2 生成（M2-5 重新生成过）。
- `infra/compose`：PostgreSQL 18.4 双库、MinIO、Nginx 就绪；Nginx 同源代理已启用（`/api` → 8080，挂载 `apps/web/dist`）。
- 契约现状：`docs/06-api-contract.yaml` Active v1.0.2；M3 相关 16 个操作已定义（knowledge 6、conversations 5、owner-conversations 4、billing 1：`getCustomerServiceBillSummary`），Client 产物已生成。
- P003 遗留注记：无契约 GET 端点 500 已修复（发现 19，PR #20 合入 main）；Nginx `host.docker.internal` 为 Windows 本地形态，比赛部署需改 compose 服务名并回归（System Design §16.2 注记，不属 M3 范围）。

## 3. 工作范围和明确不包含内容

### 3.1 包含

- `apps/server`：
  - `knowledge`：知识库条目创建/编辑/发布/停用/详情/列表（`FR-CS-001`，`STATE-KB-001`，`BR-008`；已发布条目编辑后版本递增并回 DRAFT 待重新发布，假设 1）；发布/停用事件表（重新发布产生新事件）。
  - `customerservice`：对话、消息、意图（建表）、接管控制（`FR-CS-002/008/009`，`STATE-CS-001`）；消息不可变（数据库触发器 + 无更新/删除端点）；客服补录带渠道（channel 必填）；`ConversationControlQueryService` 接管检查组件（`AC-008` 框架，M4 门禁复用）。
  - `billing`（最小子集）：`getCustomerServiceBillSummary` 端点与字段级授权（`FR-CS-010`、`AC-031`、`TEST-SEC-010`）；Migration V11 建最小 bill 表（决策 1，M6 扩展收费完整能力）。
- Migration（`BLK-DEL-003` M3 部分，表名与关键字段见 §7 里程碑步骤）：
  - `knowledge`：知识库条目与发布/停用事件；
  - `customerservice`：对话、消息、意图、对话控制（接管状态）；
  - `billing`：最小 bill 表（仅摘要所需字段）；
  - 全部新表启用 RLS Policy（FORCE RLS）；消息表不可变约束（BEFORE UPDATE/DELETE 触发器拒绝）；租户维度外键与索引。
- `apps/web`：管理端 `PAGE-KB-001`（知识库管理，ROLE-001）、`PAGE-CS-001`（对话列表，ROLE-001/002）、`PAGE-CS-002`（对话详情与接管，ROLE-001/002，M3 只做接管交互与消息/补录，账单摘要卡片随 M3-4）；业主端 `PAGE-OWN-003`（业主消息，ROLE-005）。
- 测试：`TEST-KB-001`、`TEST-CS-001`、`TEST-SM-002`、`TEST-SM-003`、`TEST-SEC-010`；`SecurityIsolationIntegrationTest` 扩展 M3 端点跨 Tenant 负向；`TEST-CON-001/002/003`、`TEST-MIG-001~005` 回归。
- 文档：`docs/CURRENT.md`、`docs/00-index.md`、`CHANGELOG.md`、`docs/09-delivery-plan.md`（M3 负责人同步，决策 3）、本文件。

### 3.2 明确不包含

- Agent 自动化：客服 Agent（AGENT-001）、意图识别（`FR-CS-003/004`）、knowledge-search、query-context、reply-message、create-work-item、`processingState` 的 Agent 驱动（M4 接入；M3 阶段 `processingState` 恒返回 `RESULT`，无 Agent Run）。
- AgentControl 全量能力与表结构（`ENTITY-AGT-002` 在 M4 建立；`PAUSED` 为可叠加独立控制状态，M4 经 AgentControl 承载，M3 不产生，conversation 表列不含该值）。
- 意图标注 API/UI（决策 2：intent 表 M3 建表，`ENTITY-CS-003`，字段为 M4 预留，M3 不写入业务数据）。
- 工单（M5）、账单收费标准/批量生成/缴费/分配/更正/取消（M6）、催缴任务/缴费承诺/服务争议（M7）。
- 消息附件：上传/下载端点（`files` tag）无 M3 范围定义，`attachmentIds` 字段保留但恒空。
- 客服创建对话端点（契约无定义；客服补录仅限已有对话，假设 2）。
- 定时任务、真实 MiMo 联调、性能压测执行。
- 契约变更：M3 按 Active 契约 v1.0.2 实现，不修改 `docs/06-api-contract.yaml`；如实现中发现契约冲突，按 §9 变更传播规则处理。

## 4. 关键约束和权威事实来源

- 需求与场景：PRD `US-003`（人工部分）、`FR-CS-001/002/008/009/010`、`AC-008`、`AC-031`、`BR-001/002/008/009/023`、`INV-006`。
- 领域：Domain Model `ENTITY-KB-001`、`ENTITY-CS-001/002/003`、`ENTITY-BILL-002`（最小摘要子集）、`STATE-KB-001`、`STATE-CS-001`、`INV-006`、§7 幂等并发审计、§8 删除与归档（消息不可变、接管历史不覆盖）。
- 流程与页面：Product Design `FLOW-003`（M3 只做步骤 1 与步骤 5：消息提交/补录与人工接管归还；步骤 2—4 为 M4 Agent）、`PAGE-KB-001`、`PAGE-CS-001`、`PAGE-CS-002`、`PAGE-OWN-003`、§6 通用页面状态。
- 架构与工程：System Design §5（模块边界：knowledge/customerservice/billing，依赖规则只经 Application Service 互调）、§6（可信上下文、字段级授权）、§7（四层防线、RLS）、§8（UUID 主键、UTC、金额精度、version、事务、不可变、Migration 只前进）、§9（幂等键、乐观并发、业务唯一键）。
- 决策：ADR-009（PostgreSQL RLS）、ADR-010（Outbox，M3 无异步投递需求）、ADR-011（MyBatis-Plus）、ADR-012（单机拓扑/服务端 Session/对象存储）、ADR-013（serviceAuth，M3 无内部端点）。
- API：`docs/06-api-contract.yaml` v1.0.2 tag `knowledge`/`conversations`/`owner-conversations`/`billing`（仅 `getCustomerServiceBillSummary`），共 16 个操作（knowledge 6、conversations 5、owner-conversations 4、billing 1），全部在本里程碑实现；Controller 与前端类型不得手写重复契约，一律用生成 Client。
- 质量：Quality Spec §3.2（功能完成级 DoD）、§9（TEST-SM-002/003 状态机责任）、§10（TEST-SEC-010 字段级授权）、§21（TEST 编号）。
- 编码与视觉：`docs/coding-conventions.md`（Java/前端命名、分层、组件、状态；审计日志结构化；跨模块经 Application Service）、`docs/design-system.md`（视觉 token 与 EP 主题映射；token 一律从 tokens.css 取值，禁止硬编码色值/间距/字号）。
- 交付：Delivery Plan M3 节（范围、交付物、自动检查、人工验收、回归范围、完成定义）。
- 分支：本计划在 `feat/m3-knowledge-customer-service` 执行，按 `CONTRIBUTING.md` 通过 PR 合入 main。

## 5. 目标目录或受影响文件

- 新增/实现：`apps/server/src/main/java/com/propertyagent/server/{knowledge,customerservice,billing}/**`（billing 仅摘要查询最小子集）、`apps/server/src/main/resources/db/migration/V9~V11`、`apps/server/src/test/**`（KnowledgeArticleTest、ConversationTest、CustomerServiceBillSummaryTest、状态机与安全测试类）。
- 前端：`apps/web/src/admin/knowledge/KnowledgeBasePage.vue`（PAGE-KB-001）、`apps/web/src/admin/customerservice/ConversationListPage.vue` 与 `ConversationDetailPage.vue`（PAGE-CS-001/002）、`apps/web/src/admin/customerservice/components/BillSummaryCard.vue`（账单摘要组件）、`apps/web/src/owner/conversations/OwnerConversationsPage.vue`（PAGE-OWN-003）；路由接线 `apps/web/src/router/index.ts`、管理端菜单接线 `apps/web/src/layouts/AdminLayout.vue`、业主端入口接线 `apps/web/src/layouts/OwnerLayout.vue`。
- 依赖：**无新增生产依赖**（POI/MinIO 已随 M2 确认；消息附件不实现）。
- 文档：`docs/CURRENT.md`、`docs/00-index.md`、`CHANGELOG.md`、`docs/09-delivery-plan.md`（§3.3 与 §4 的 M3 负责人同步为项目负责人，决策 3）、本文件；`docs/traceability-matrix.md` 仅当矩阵行状态需要更新时同步（预期保持 Ready）。
- 不修改：`docs/06-api-contract.yaml`（除非按 §9 触发变更传播）、`infra/**`（除非发现环境缺陷）、任何其他 Active 文档的业务事实。

## 6. 里程碑与实施顺序

每步必须满足 §8 门禁；涉及 Migration 的步骤通过 `TEST-MIG-001`（空库）与 `TEST-MIG-004`（RLS）；涉及 API 的步骤通过 `TEST-CON-001/002`；每步完成执行 `npm run verify` 并保持全绿。

api-client 已按契约 v1.0.2 生成且含 M3 全部 16 个操作类型（M2-5 重新生成过），本计划**无需重新生成**；若实现触发契约变更，按 §8 先改 `docs/06-api-contract.yaml`、重新生成 Client 并提交产物，再经 `TEST-CON-002` 回归。

P004-M3-1（knowledge）与 P004-M3-2（customerservice）无依赖（不同模块、不同 Migration），可由协作者并行；本计划单人执行时顺序完成，每步独立过门禁。

所有步骤的代码与样式实现遵循 `docs/coding-conventions.md` 与 `docs/design-system.md`（均 Active）。

### P004-M3-1 knowledge 模块与知识库管理

1. Migration `V9__knowledge_articles.sql`：
   - `knowledge_article`（id UUID PK、tenant_id、community_id、title varchar(200)、content text、category varchar(64) 可空、status DRAFT/PUBLISHED/DISABLED、version bigint 乐观锁、published_at timestamptz 可空、published_by uuid 可空、created_at、updated_at）；索引（tenant_id、status）；
   - `knowledge_article_event`（id UUID PK、tenant_id、community_id、article_id FK（tenant 维度）、action PUBLISHED/DISABLED、from_status、to_status、operated_by uuid、version int（事件发生时的条目版本，审计回溯用）、note varchar(500) 可空（发布/停用备注）、occurred_at）——重新发布必须产生新发布事件（`STATE-KB-001`），事件只追加；
   - 两表 FORCE RLS Policy + `TEST-MIG-001/003/004`。
2. 实现 6 个契约操作（tag `knowledge`）：`createKnowledgeArticle`（新条目 DRAFT）、`updateKnowledgeArticle`（版本递增；**已发布条目编辑后回 DRAFT，需重新发布生效**，假设 1）、`publishKnowledgeArticle`（DRAFT → PUBLISHED，写发布事件 + published_at/by）、`disableKnowledgeArticle`（PUBLISHED → DISABLED，写停用事件）、`getKnowledgeArticle`、`listKnowledgeArticles`（分页 + status 筛选，默认含 DRAFT 与 PUBLISHED）；权限按契约 x-roles（写 ROLE-001，读 ROLE-001/002/003）。
3. 非法转换负向：DISABLED 编辑保持 DISABLED（编辑不自动改状态）；重复 publish/disable 按状态机校验（409 STATE_CONFLICT）；未发布/已停用内容不得成为回答依据（`BR-008`，M3 以"检索仅限 PUBLISHED"的领域方法 + 测试证明，Agent 检索端点在 M4）。
4. 前端 `PAGE-KB-001`（知识库管理，路由 ROLE-001）：列表（状态标签、分页）、创建/编辑对话框、发布/停用操作（confirm + 状态冲突处理）、已发布条目编辑后提示"将回到草稿待重新发布"；菜单接线到 AdminLayout（知识库 → 知识库管理）。
5. 验证：`TEST-KB-001`（CRUD/权限/列表筛选/编辑回 DRAFT 语义）、`TEST-SM-002`（STATE-KB-001 全转换：DRAFT→PUBLISHED→DISABLED、DISABLED 重新发布产生新事件、非法转换负向：错误前置状态、非 ROLE-001 写被拒、版本过期 409）；手工冒烟：创建 → 发布 → 编辑回草稿 → 再发布 → 停用 → 事件可查。

### P004-M3-2 customerservice 模块与对话消息

1. Migration `V10__customerservice_conversations.sql`：
   - `conversation`（id UUID PK、tenant_id、community_id、owner_account_id FK（identity，tenant 维度）、unit_id uuid 可空（涉及房屋诉求，**带 tenant 维度 FK 到 property_unit**，与 M2 既有跨模块 FK 风格一致；customerservice 依赖 property 只读能力符合 System Design §5.2）、status OPEN/WAITING_OWNER/WAITING_STAFF/RESOLVED、control_state AGENT_ACTIVE/HUMAN_TAKEOVER（**PAUSED 为可叠加独立控制状态，M4 经 AgentControl 承载，M3 列不含该值；契约枚举含 PAUSED 但 M3 响应恒返回非 PAUSED 值**）、version bigint 乐观锁、created_at、updated_at）；索引（owner_account_id、status、control_state、updated_at）；
   - `message`（id UUID PK、tenant_id、community_id、conversation_id FK、sender_type OWNER/STAFF/AGENT/SYSTEM、sender_id uuid 可空、sender_name varchar(64)、channel OWNER_WEB/PHONE/WECHAT/OFFLINE/OTHER、content varchar(4000)、attachment_ids jsonb 可空（M3 恒空，契约字段保留）、related_object_ids jsonb 可空（M3 恒空，M4+ 接线）、created_at）；**不可变约束：BEFORE UPDATE/DELETE 触发器直接拒绝（raise exception）**，应用层不提供更新/删除端点（`FR-CS-009`）；
   - `intent`（id UUID PK、tenant_id、community_id、message_id FK、intent_type varchar(64)（枚举 M4 细化，M3 建列预留）、confidence numeric(5,4) 可空、status varchar(32)（M4 细化）、work_order_id/collection_task_id/service_dispute_id uuid 可空、created_by AGENT/STAFF/SYSTEM、created_at）——决策 2：**仅建表，不建 API/UI，M3 不写入业务数据**；
   - `conversation_control_event`（id UUID PK、tenant_id、community_id、conversation_id FK、state_from、state_to AGENT_ACTIVE/HUMAN_TAKEOVER（**PAUSED 不经本事件，M4 由 AgentControl 独立管理**）、operator_id、reason varchar(500) 可空、occurred_at）——接管/归还历史只追加；
   - 全部 FORCE RLS Policy + 索引 + `TEST-MIG-001/003/004`。
2. 实现 9 个契约操作：
   - tag `owner-conversations`（ROLE-005）：`createOwnerConversation`（首条消息一并创建，unitId 可选；对话归属当前业主账号，status=OPEN、control_state=AGENT_ACTIVE；**unitId 必须属于当前业主绑定房屋（BR-002/AC-005，经 property 只读能力校验），非本人绑定房屋返回 404 不泄露存在性**）、`createOwnerMessage`（**仅本人对话**可发，`BR-002`；业务状态按消息驱动：当前 WAITING_OWNER/WAITING_STAFF/RESOLVED 一律回 OPEN）、`listOwnerConversations`（仅本人，分页，页面激活时重新查询）、`getOwnerConversation`（非本人 403 code=FORBIDDEN；返回 processingState 恒 `RESULT`，M3 无 Agent Run）；
   - tag `conversations`（ROLE-001/002）：`listConversations`（分页 + status/controlState/keyword 筛选；**keyword 匹配策略：先经 property 只读服务按姓名/房屋关键词查得匹配的 owner_account_id/unit_id 集合，conversation 表 IN 过滤，并以 EXISTS 子查询匹配 message.content LIKE（三段并集）——列表查询不跨模块 JOIN property，符合 Modulith 模块间只经 Application Service 互调**；ROLE-001 与 ROLE-002 均可见全部对话，假设 3）、`getConversation`（含消息列表与 relatedObjects，M3 恒空，M4+ 接线）、`createStaffMessage`（客服补录/发送，**channel 必填**标记来源渠道，`FR-CS-002/009`；业务状态 → WAITING_OWNER；**接管期间人工消息不受影响**，`AC-008` 只约束 Agent 写操作）。
3. 消息发送的幂等：`createOwnerMessage`/`createStaffMessage` 支持 `Idempotency-Key`（复用 M2-3 幂等机制；同 Key 同请求返首次结果）。
4. 前端 `PAGE-OWN-003`（业主消息，路由 ROLE-005，owner 分区）：对话列表（最近消息预览、时间）、会话详情（消息气泡按发送方左右分列、渠道标识仅客服可见不展示给业主）、发送输入框（发送后立即展示消息 + 刷新）、空态与加载态；与 PAGE-OWN-001 消息卡片接线（进入消息页）。
5. 验证：`TEST-CS-001`（业主创建对话/发消息/仅本人可见 403、客服补录带 channel、消息不可变：数据库层直接 UPDATE/DELETE 被拒 + 无更新端点、状态消息驱动、幂等键重放、跨 Tenant 负向、ROLE-001/002 权限正反例）；手工冒烟：业主端发消息 → 管理端可见 → 客服补录（channel=OFFLINE）→ 业主端可见。

### P004-M3-3 接管控制与 AC-008 框架

1. 实现 `takeoverConversation`（AGENT_ACTIVE → HUMAN_TAKEOVER，记录 operator_id/reason + 控制事件；**他人已接管时 409 code=STATE_CONFLICT**；本人重复接管幂等 200）、`releaseConversation`（HUMAN_TAKEOVER → AGENT_ACTIVE，记录归还 + 控制事件；无接管状态归还幂等 200）——契约 x-roles ROLE-001/002。
2. `ConversationControlQueryService`（customerservice 模块，@NamedInterface 暴露给未来 agentbridge）：`isAgentWriteAllowed(conversationId)`——control_state=HUMAN_TAKEOVER 返回 false（`AC-008` 框架）；M4 agentbridge 门禁接入时复用同一检查，M3 以测试证明语义（`TEST-SM-003`）。
3. 并发安全：takeover/release 用行锁（SELECT FOR UPDATE 或乐观锁 version 校验）防两人同时接管；冲突统一 409。
4. 前端 `PAGE-CS-001`（对话列表，路由 ROLE-001/002，管理端）：状态筛选（OPEN/WAITING_OWNER/WAITING_STAFF/RESOLVED）、接管状态筛选（AGENT_ACTIVE/HUMAN_TAKEOVER）、关键词搜索、分页、接管标识（接管中对话列表项打标）、空态/加载态；菜单接线（客服中心 → 对话列表）。
5. 前端 `PAGE-CS-002`（对话详情与接管，路由 ROLE-001/002，管理端）：消息时间线（发送方/渠道/时间）、客服发送/补录输入区（channel 选择：OWNER_WEB/PHONE/WECHAT/OFFLINE/OTHER）、接管/归还按钮（接管需填原因；**接管后界面明确显示"人工控制中"横幅**，人工消息可继续发送，`FLOW-003` 步骤 5）、通用状态（加载/空/状态冲突刷新/无权限）。
6. 验证：`TEST-SM-003`（STATE-CS-001 全转换：业务状态消息驱动 OPEN↔WAITING_*、WAITING_*/RESOLVED 新消息回 OPEN（直接构造状态验证）；控制状态 AGENT_ACTIVE↔HUMAN_TAKEOVER 全转换 + 他人接管 409 + 重复接管/归还幂等 + 非法转换负向；`ConversationControlQueryService.isAgentWriteAllowed` 在 HUMAN_TAKEOVER 下为 false（`AC-008` 框架证明））；手工冒烟：客服接管 → 横幅显示 → 归还 → 横幅消失。

### P004-M3-4 客服账单摘要与字段级授权

1. Migration `V11__bill_summary_minimal.sql`（决策 1，M6 扩展点已注释）：
   - `bill`（id UUID PK、tenant_id、community_id、unit_id FK 到 property_unit（tenant 维度，与 M2 跨模块 FK 风格一致）、fee_type PROPERTY_FEE/PARKING_FEE（契约 FeeType）、amount numeric(12,2)、paid_amount numeric(12,2)、unpaid_amount numeric(12,2)、period_start date、period_end date、due_date date、status DRAFT_PREVIEW/CONFIRMED_UNPAID/PARTIALLY_PAID/PAID/CANCELLED（契约 BillStatus）、arrears_days int 可空、created_at、updated_at、version）；索引（unit_id、status）；**文件头注释声明：M6 扩展收费标准/缴费/分配/更正字段，唯一约束（同房屋同费用类型同账期单有效账单）M6 建立**；
   - FORCE RLS Policy + `TEST-MIG-001/003/004`。
2. 实现 `getCustomerServiceBillSummary`（tag `billing`，x-roles ROLE-001/002）：按 billId 返回摘要；响应 Schema 严格按契约 `CustomerServiceBillSummary`（billId、unitName、feeType、periodStart/End、amount、paidAmount、unpaidAmount、dueDate、status、arrearsDays、paymentPromise、disputeStatus）——**不含付款方式、凭据、冲销与财务内部备注**（`AC-031`）；**unitName 经 JOIN property_unit 获取（billing 依赖 property 只读能力，符合 System Design §5.2）**；paymentPromise/disputeStatus M3 恒 null（假设 6，M7 接线）；无权角色（ROLE-003/004/005）一律 403；跨 Tenant/不存在 404 不泄露存在性（`TEST-SEC-010`）。
3. 前端 `PAGE-CS-002` 账单摘要组件：对话详情页当 relatedObjects.billIds 非空时展示摘要卡片（应缴/已缴/未缴/到期日/欠费时长/状态；承诺与争议位显示"—"占位）；M3 阶段 relatedObjects 恒空，组件以可观测形式交付（单元测试覆盖），M6/M7 数据接线后自然可见（假设 7）。
4. 验证：`TEST-SEC-010`（字段级授权：ROLE-001/002 200 且响应 JSON 键集合 == 契约摘要字段集合（白名单断言）；ROLE-003/004/005 403；跨 Tenant 404 不泄露；不存在 billId 404）；**种子数据方式：bill 行由集成测试夹具在 Testcontainers 库内直接 INSERT（固定 UUID，@BeforeEach 造数；无收费生成 API），不固化进 Migration**；`TEST-CON-001/002`（契约无变更回归）。

### P004-M3-5 安全隔离与回归收口

1. `SecurityIsolationIntegrationTest` 扩展：M3 新端点跨 Tenant 越权负向（知识库 6 端点、对话/消息 5 端点、业主对话 4 端点、账单摘要 1 端点随机 UUID 全部 404/403 逐字段一致，写 `security_event` 结构化安全日志断言）。
2. `TEST-MIG-002/005` 增量升级与回滚演练：V8 → V11 增量升级成功（种子保留）；V11 expand/contract 回滚验证（drop bill 表可回滚、重复执行保护）。
3. 前端通用状态抽查：PAGE-KB-001/PAGE-CS-001/PAGE-CS-002/PAGE-OWN-003 四页加载/空/成功/校验失败/系统失败/无权限/状态冲突七类状态抽查；Nginx 同源代理下全链路 200（沿用 M2-5 冒烟模式）。
4. 全量回归：`npm run verify`（含 CI 触发）全绿；`TEST-CON-001/002/003`、`TEST-MIG-001~005`、Java 全量（含 M1/M2 回归）、前端 4 项、Python 3 项全绿。

### P004-M3-6 M3 人工验收与文档传播

1. 按 Delivery Plan M3 人工验收执行并记录证据（`evidence/P004-M3-6-evidence.md`）：
   - US-003 人工链路（HTTP 层真实执行）：经理创建/发布知识条目 → 业主端发消息 → 管理端对话列表可见 → 客服补录（channel=OFFLINE）→ 业主端可见补录内容（"人工消息通道验证"）；
   - 客服接管 → 界面明确显示人工控制状态（接管横幅）→ 归还恢复（`AC-008` 框架演示 + `ConversationControlQueryService` 断言）；
   - `AC-031` 演示：本地真实库以 migration_role 直插演示 bill 行（临时数据，验收后清理，不进入 Migration 固化），手工 HTTP 验证客服账单摘要仅见允许字段（`TEST-SEC-010` + 手工抽查）。
2. 验收记录：`AC-008`（接管拒绝框架，M4 全链路收口口径按 Delivery Plan §5 分阶段表述登记）、`AC-031`；`FR-CS-001/002/008/009/010` 矩阵行状态核对。
3. 文档传播：`docs/CURRENT.md`（M3 完成、下一步 M4/M6 并行窗口）、`docs/00-index.md`（活跃计划 P004 状态）、`CHANGELOG.md`（M3 用户可见变化）；`BLK-DEL-003` 记录 M3 部分关闭状态；本文件归档 `docs/plans/completed/`。（Delivery Plan §3.3/§4 的 M3 负责人同步已随 ExecPlan 批准时执行，决策 3，此处不重复）
4. 纵向业务负责人独立复核（无其他协作者时由项目负责人安排替代复核人，按 CONTRIBUTING 规则执行）。

## 7. 编码或实施就绪门禁

1. 关联 Active 文档全部就绪：PRD（US-003 人工部分、FR-CS-001/002/008/009/010、AC-008、AC-031、BR-001/002/008/009/023）、Product Design（FLOW-003、PAGE-KB-001/PAGE-CS-001/PAGE-CS-002/PAGE-OWN-003）、Domain Model（ENTITY-KB-001、ENTITY-CS-001~003、ENTITY-BILL-002 最小子集、STATE-KB-001、STATE-CS-001、INV-006）、System Design（§5~§9 对应约束）、API Contract v1.0.2（16 个操作）、Quality Spec（TEST-KB-001/TEST-CS-001/TEST-SM-002/TEST-SM-003/TEST-SEC-010 映射），追踪矩阵相关行 Ready。
2. M3 不含 Agent 自动化，Agent 相关检查以"不适用"处理；`AC-008` 按分阶段口径（M3 建立接管拒绝框架，M4 接入 Agent 后完成全链路验证）。
3. 本 ExecPlan 经项目负责人确认（2026-08-20 批准）；§14 决策 1/2/3 经项目负责人确认。
4. 每步完成满足 Quality Spec §5 门禁与 `npm run verify` 全绿；Migration 步骤通过空库/增量/RLS 测试；契约步骤通过 `TEST-CON-001/002`。

## 8. 变更传播规则

- 实现中发现契约与 Active 文档冲突：停止扩大修改，按 document-map 先更新权威文档（API 先改 `docs/06-api-contract.yaml` 再重新生成 Client），经项目负责人确认后继续。
- 状态机/权限/数据范围与 Domain Model 冲突：改 Domain Model → Product Design → API → 测试，顺序传播。
- 本计划范围调整：经项目负责人确认后修订本文件并更新 `docs/CURRENT.md`。
- 新依赖：本计划无新增生产依赖；任何追加依赖必须先记录决策并经项目负责人批准。

## 9. 验证和人工验收方案

- 自动：`TEST-KB-001`、`TEST-CS-001`、`TEST-SM-002`、`TEST-SM-003`、`TEST-SEC-010`、`TEST-CON-001/002/003`、`TEST-MIG-001~005`、SecurityIsolationIntegrationTest 扩展；`npm run verify` 全绿；CI 绿色。
- 人工（Delivery Plan M3 人工验收 + Quality Spec §16）：
  1. 知识条目发布后业主端可见对应回答内容（人工消息通道验证：经理发布条目 → 客服**人工引用**已发布条目内容回复 → 业主端可见该回复，证明知识内容经人工通道可达业主端；M3 无 Agent 自动回答，M4 接入后自动引用）；
  2. 客服接管后界面明确显示人工控制状态（接管横幅），归还后恢复；
  3. 客服账单摘要演示（`AC-031`：仅见允许字段）。
- 回归范围：M1 全部（登录会话/RLS/验证命令/CI）；M2 登录与台账基础查询；M3 新端点跨 Tenant 负向（客服入口）。

## 10. 风险与恢复方式

| 风险 | 影响 | 应对 |
|---|---|---|
| bill 最小表与 M6 扩展冲突 | M6 迁移复杂化 | V11 只建摘要所需字段，文件头注释声明 M6 扩展点；M6 按 expand 演进，不加历史脚本改动 |
| 消息不可变触发器误伤合法流程 | 消息写入失败 | 触发器只拒绝 UPDATE/DELETE；集成测试覆盖"直接改库被拒"与"合法插入/读取正常" |
| 接管并发竞争（两人同时接管） | 接管状态错乱 | 行锁/乐观锁 + 409 STATE_CONFLICT；负向测试覆盖并发接管 |
| 状态机语义模糊（谁设置 WAITING_*/RESOLVED） | 验收不符 | 按假设 4 消息驱动方案实现并登记决策；TEST-SM-003 构造状态验证回 OPEN 语义 |
| 契约无客服创建对话端点导致补录场景受限 | 业务缝隙 | 按假设 2 登记（补录仅限已有对话）；如需客服发起对话属契约变更，按 §8 传播流程处理 |
| 编辑已发布条目的状态语义不清 | 发布链破坏 | 按假设 1（回 DRAFT 需重新发布）实现并登记；发布事件链完整 |
| 前端轮询/通用状态实现偏差 | 验收不符 | 按 Product Design §6 十类状态逐页自查；页面随业务步骤交付时即验收 |
| 新模块 Repository 误用 selectOne 导致 RLS 上下文缺失/空串崩溃（P003 发现 1 同族） | 新端点查询崩溃 | 沿用 P003 修复纪律：仓库查询禁用 selectOne，一律 selectList 覆盖；本计划完成后 grep 校验清零（`selectOne` 出现数为 0） |
| 单人执行里程碑进度压力 | 交付延迟 | M3 不含 Agent 与异步链路，串行推进 6 步；每步独立可验证，可随时暂停交接 |

## 11. 进度

- [x] 2026-08-20：创建本 ExecPlan（P004-M3），完成编码就绪检查（无未解决 Blocking）；创建分支 `feat/m3-knowledge-customer-service`；项目负责人人工确认 ExecPlan 审查修正（P0×3/P1×4/P2×3 全部采纳）后批准整体计划与 §14 决策 1/2/3（bill 最小表、意图建表不建 API、M3 负责人同步项目负责人，同步动作随批准执行）；状态转 Active v0.2.0；Delivery Plan §2.5 分工与 M3 节负责人同步为项目负责人；`BLK-DEL-003` M3 部分关闭。
- [x] P004-M3-1：knowledge 模块与知识库管理（Migration V9 + 6 API + PAGE-KB-001 + TEST-KB-001/TEST-SM-002）。
- [x] 2026-08-20：P004-M3-1 完成。实施记录：契约 `KnowledgeArticleUpdateRequest` 无 version 字段（实现按契约，服务端乐观锁防御保留，与 P003-M2-4 同哲学登记为观察；乐观锁 0 行经 Repository 层双实体测试验证，HTTP 层无版本参数无法稳定构造并发窗口；同事务 MyBatis 一级缓存复用对象，并发实体须独立构造）；publish 允许 DRAFT/DISABLED→PUBLISHED（STATE-KB-001 含 DISABLED 重新发布）；`KnowledgeArticleResponse` 无 updatedAt（契约定义，DTO 已对齐）。验证：MigrationTest 6 项、KnowledgeArticleIntegrationTest 6 项（TEST-KB-001/TEST-SM-002/TEST-SM-003 事件审计）、前端 typecheck/lint/build/test、openapi/client 一致性、mvnw verify 67 测试全绿、Python 3 项全绿。
- [x] P004-M3-2：customerservice 模块与对话消息（Migration V10 + 9 个对话/消息 API + PAGE-OWN-003 + TEST-CS-001）。
- [x] 2026-08-20：P004-M3-2 完成。实施记录：V10 四表（conversation/message/intent/conversation_control_event，FORCE RLS + message_immutable 触发器 + reject_message_mutation）；7 个契约操作（业主 4：create/list/get/createOwnerMessage，客服 3：list/get/createStaffMessage，channel 枚举 OWNER_WEB/PHONE/WECHAT/OFFLINE/OTHER；takeover/release 归 M3-3）；keyword 三段并集（姓名经 identity JOIN owner_contact / 房屋经 property_unit / 消息内容 EXISTS 子查询，ESCAPE 转义）；幂等三态复用共享表 idempotency_record（SHA-256(conversationId|senderType|content)，重放 200 + Idempotency-Replayed 头）；状态驱动（业主消息回 OPEN、客服消息置 WAITING_OWNER 且保持）；乐观锁 version 冲突 409；SecurityConfig 门禁（owner/conversations → ROLE-005，conversations → ROLE-001/002）；Modulith 合规（customerservice 仅经 identity.api/property.api 新增 ConversationOwnerQueryService/ConversationUnitQueryService/CurrentActorService 三个 @NamedInterface 接口）。根因修复 4 项：①两模块同名 `IdempotencyRepositoryImpl`/`IdempotencyMapper` bean 冲突（显式 bean 名 + 重命名 ConversationIdempotencyMapper）；②`createOwnerMessage`/`createStaffMessage` 缺 @Transactional 导致 TenantSqlInterceptor 不注入 GUC、RLS 0 行 404（P003 发现 10 同族，补事务）；③JdbcTemplate 无法绑定 Instant 参数（夹具改 Timestamp）；④测试幂等首响断言 assertNotNull/assertNull 写反。验证：ConversationIntegrationTest 9/9（TEST-CS-001 全量：正例/归属负向/权限正反例/channel 必填与 WAITING_OWNER/消息不可变/状态驱动/幂等重放/keyword 三段并集/乐观锁双实体）、MigrationTest 6/6、ModulithStructureTest 1/1、mvnw verify 76 测试全绿、前端 typecheck/lint/test/build 全绿、`npm run verify` 全绿（Java 76 + TEST-CON-001/002 + Python 23）。
- [x] P004-M3-3：接管控制与 AC-008 框架（takeover/release + 控制状态机 + ConversationControlQueryService + PAGE-CS-001/PAGE-CS-002 + TEST-SM-003）。
- [x] 2026-08-21：P004-M3-3 完成。实施记录：契约操作 `takeoverConversation`/`releaseConversation`（x-roles ROLE-001/002，SecurityConfig 既有 /api/v1/conversations/** 门禁覆盖零改动）；控制状态机 STATE-CS-001（AGENT_ACTIVE ↔ HUMAN_TAKEOVER，他人已接管 409 STATE_CONFLICT 经最新控制事件 operator_id 判定、本人重复接管幂等 200 不写事件、无接管状态归还幂等 200 不写事件、非法前置/不存在 404）；事件与状态同事务（@Transactional + 乐观锁 version 防御 409 VERSION_CONFLICT，P004-M3-1 同哲学，不引入 SELECT FOR UPDATE）；`ConversationControlQueryService`（customerservice.api @NamedInterface 暴露，M4 agentbridge 复用）：HUMAN_TAKEOVER→false、AGENT_ACTIVE→true、不存在→false（保守拒绝）、tenantId null→IllegalArgumentException（防空租户参数）；前端 PAGE-CS-001（状态/接管状态筛选、关键词、分页、接管打标、空态/加载态）与 PAGE-CS-002（消息时间线、channel 补录、接管原因必填、人工控制中横幅 el-alert、状态冲突自动刷新、通用状态齐全），AdminLayout「客服中心 → 对话列表」接线；`ConversationControlIntegrationTest` 11/11（TEST-SM-003：控制状态机全转换 + 幂等 + 409/400/404/403 负向 + 并发乐观锁双实体 + AC-008 语义 + RESOLVED 对话照常接管（控制/业务状态独立）+ 接管期间人工消息 201）；mvnw verify 87 测试全绿（76 既有 + 11 新）、`npm run verify` 全绿；真实环境冒烟通过（登录→列表→接管→列表打标→归还→DB 事件 2 条 from/to/reason 正确，对话状态还原）。无新 Migration、无契约变更、无新依赖、SecurityConfig/errors.ts 零改动。下一步 P004-M3-4（客服账单摘要与字段级授权）。
- [x] P004-M3-4：客服账单摘要（Migration V11 bill 最小表 + getCustomerServiceBillSummary + TEST-SEC-010 + 摘要组件）。
- [x] 2026-08-21：P004-M3-4 完成。实施记录：Migration V11 建立最小 bill 表（id/tenant_id/community_id/unit_id/fee_type/amount/paid_amount/unpaid_amount/period_start/period_end/due_date/status/arrears_days/version/created_at/updated_at，FORCE RLS + M6 扩展点注释）；billing 模块五层结构（domain/Bill.java、repository/BillMapper+BillRepository+BillRepositoryImpl、application/BillSummaryApplicationService、dto/CustomerServiceBillSummaryResponse、controller/CustomerServiceBillController）；SecurityConfig 新增 `/api/v1/customer-service/bills/**` 门禁（ROLE-001/002）；`getCustomerServiceBillSummary` 端点实现字段级授权（白名单裁剪：13 字段精确相等，不含付款方式/凭据/冲销/财务内部备注）；unitName 经 `ConversationUnitQueryService.findUnitNames` 获取（billing 依赖 property 只读能力，System Design §5.2）；金额 `BigDecimal.stripTrailingZeros().toPlainString()`（128.50→"128.5"、100.00→"100"，Money 正则匹配）；paymentPromise/disputeStatus 恒 null（假设 6，M7 接线）；selectList 覆盖禁用 selectOne（P003 发现 1/10、P004 §10 纪律）；前端 `billSummary.ts` 纯函数（BILL_STATUS_TEXT/TAG、FEE_TYPE_TEXT、formatMoney、formatPeriod、placeholder）+ `BillSummaryCard.vue` 摘要卡片组件 + `ConversationDetailPage.vue` 接线（relatedObjects.billIds 非空时渲染）+ `bill-summary.spec.ts` 纯函数单元测试（13 用例）；`CustomerServiceBillSummaryIntegrationTest` 7 用例（TEST-SEC-010：ROLE-001/002 200 + 白名单断言 + 金额格式断言 + ROLE-003/004/005 403 + 未登录 401 + 跨 Tenant/不存在 404）；MigrationTest 补 bill 断言（空库/增量表存在、FORCE RLS、未设上下文 0 行）；mvnw verify 93 测试全绿（87 既有 + 6 新）、前端 typecheck/lint/test/build 全绿、`npm run verify` 全绿。无新依赖、无契约变更。下一步 P004-M3-5（安全隔离与回归收口）。
- [x] P004-M3-5：安全隔离与回归收口（跨 Tenant 负向扩展 + 前端状态抽查 + 全量 verify）。
- [x] 2026-08-21：P004-M3-5 完成。实施记录：M3 三模块越权拒绝路径 security_event 日志补全（KnowledgeArticleApplicationService 4 处、ConversationApplicationService 4 处、OwnerConversationApplicationService 5 处、BillSummaryApplicationService 1 处，共 14 处 log.warn 结构化日志）；SecurityIsolationIntegrationTest 扩展（TRUNCATE CASCADE 清理方式、Tenant A/B M3 资源夹具、Tenant A 第二业主资源、新增 3 用例：m3InternalCannotReadTenantBKnowledgeAndConversations/m3OwnerCannotProbeTenantBConversations/m3OwnerCannotAccessOtherOwnersConversationInSameTenant，总计 8 用例）；MigrationTest 增量升级基线调整（V3→V8，方法名 incrementalUpgradeFromV8PreservesSeedAndReachesLatest，V8 时代业务数据保留验证）；V11 bill 表 expand/contract 回滚演练（POSTGRES_V11_EXPAND_CONTRACT 独立容器，drop 表不伤数据、脚本可完整重放、Flyway 重复执行保护）；全量回归 `npm run verify` 全绿（Java 97 测试、前端 4 项、TEST-CON-001/002/003、Python 23）；selectOne 清零校验通过。**前端四页七类状态抽查 + Nginx 全链路人工验证通过**（2026-08-21，证据 `evidence/P004-M3-5-evidence.md`）：PAGE-KB-001/PAGE-CS-001/PAGE-CS-002/PAGE-OWN-003 四页七类状态全部正常，Nginx 同源代理全链路 200 无 4xx/5xx 无 CORS。下一步 P004-M3-6（M3 人工验收与文档传播）。
- [ ] P004-M3-6：M3 人工验收与文档传播（证据文件、CURRENT/00-index/Delivery Plan/CHANGELOG 同步、P004 归档）。

## 12. 发现与意外

（执行过程中记录与原假设不一致的代码行为、Bug、环境限制或工具错误，附简短证据。）

- **发现 20（P004-M3-2）**：Spring 容器中不同包的同名 `@Repository`/`@Mapper` 类冲突（importjob 与 customerservice 各有 IdempotencyRepositoryImpl/IdempotencyMapper），`ConflictingBeanDefinitionException` 启动失败。处置：customerservice 侧 IdempotencyRepositoryImpl 显式 bean 名、IdempotencyMapper 重命名 ConversationIdempotencyMapper（@Mapper 无 value 属性）。启示：跨模块共享表访问避免同名类。
- **发现 21（P004-M3-2）**：无 @Transactional 的 Repository 查询在 FORCE RLS 下表返回 0 行——TenantSqlInterceptor 仅在活动事务内注入 GUC（P003 发现 10 同族），`createOwnerMessage`/`createStaffMessage` 缺事务导致 findById 空、404。处置：写操作统一 @Transactional（findOwned + 发送同事务）。
- **发现 22（P004-M3-2）**：JdbcTemplate.update 无法推断 `java.time.Instant` 的 SQL 类型（驱动 setObject 需显式类型）。处置：测试夹具传 `Timestamp.from(...)`。

## 13. 决策日志

- **决策 1（2026-08-20，项目负责人确认）**：M3 建立最小 bill 表（`V11__bill_summary_minimal.sql`），仅含 `CustomerServiceBillSummary` 摘要所需字段（fee_type、amount、paid_amount、unpaid_amount、period、due_date、status、arrears_days），FORCE RLS；M6 在此基础上扩展收费标准/缴费/分配/更正与业务唯一约束。理由：`FR-CS-010`/`AC-031` 是 M3 交付物，账单事实若延到 M6 将导致 M3 完成定义无法满足；最小表保持 M3 范围不膨胀。
- **决策 2（2026-08-20，项目负责人确认）**：intent 表（`ENTITY-CS-003`）在 M3 建表（字段为 M4 Agent 预留），不建意图标注 API/UI（PRD/契约无定义）；"多意图标注（人工确认）"入口随 M4 Agent 意图识别接线。理由：意图识别归 `FR-CS-003/004`（M4），M3 无消费方，建 API 属契约变更且无需求依据。
- **决策 3（2026-08-20，项目负责人确认）**：M3 负责人由 Delivery Plan 原记载的纵向业务负责人变更为项目负责人（团队调整，M3 单人执行，含管理端与业主端页面）；**同步动作在 ExecPlan 批准时立即执行（更新 `docs/09-delivery-plan.md` §3.3 与 §4），不等 M3-6**。理由：当前仅项目负责人一人执行项目，原分工记载与实际不符；负责人变更是当前事实，应避免中间态记载错误。
- **假设 1**：编辑 PUBLISHED 条目后状态回 DRAFT，需重新发布才生效（已发布内容不得静默变更，`BR-008` 语义）；契约仅声明"版本递增"，本假设记录等待项目负责人确认，不改变业务含义。
- **假设 2**：客服补录仅限已有对话（契约无客服创建对话端点）；若后续需要"客服代业主发起诉求"，属契约变更，按 §8 传播流程处理。
- **假设 3（M3 阶段口径，与 M2 决策 3 的 AC-028 阶段口径风格一致）**：契约声明"ROLE-002 可见本人处理范围"，但 V1 无对话分配/处理范围实体承载（M8 的 WorkItem 分配属失败任务范畴，非对话范围），M3 阶段 ROLE-002 与 ROLE-001 同样可见全部对话；若后续需要对话分配机制，属契约变更，按 §8 传播流程处理。
- **假设 4**：`ConversationStatus` 消息驱动——业主消息使状态回 OPEN（WAITING_*/RESOLVED 时），客服消息使状态置 WAITING_OWNER；WAITING_STAFF 由 M4 Agent 追问产生、RESOLVED 由 M4+ 设置，M3 测试构造状态验证"新消息回 OPEN"。
- **假设 5**：消息附件（attachmentIds）M3 不实现，字段恒空（契约无 M3 范围上传端点，`files` tag 下载端点留后续里程碑）。
- **假设 6（AC-031 M3 阶段口径，与 M2 决策 3 的 AC-028 阶段口径风格一致）**：AC-031 分两段验收——M3 交付"响应结构与字段级裁剪"完整部分（paymentPromise/disputeStatus 字段存在但恒 null，缴费承诺/服务争议实体 M7 建立），M7 接线后回归数据可见性；不做"M3 通过全部字段值"的过度解读。
- **假设 7**：M3 阶段 bill 数据仅测试/种子数据（无收费生成入口），`getCustomerServiceBillSummary` 以测试数据验收；M6 收费功能接线后真实数据自然可见。

## 14. 结果与复盘

（在重要里程碑和计划完成时记录已实现结果、剩余差距、验证证据和经验。）

## 15. 修订记录

- 2026-08-20：创建初版计划，作为 Delivery Plan M3 里程碑的实施 ExecPlan（P004）；完成编码就绪检查并登记三项决策（bill 最小表、意图建表不建 API、M3 负责人同步）与七项假设待项目负责人确认。
- 2026-08-20：ExecPlan review 修正（spec-review 六维度，流程一）：M3-2 补充 `createOwnerConversation` 的 unitId 必须属于当前业主绑定房屋（BR-002/AC-005，非本人绑定 404 不泄露存在性）；`conversation.unit_id` 外键明确为带 tenant 维度 FK 到 property_unit（与 M2 风格一致，符合 System Design §5.2）；决策 3 的 Delivery Plan 负责人同步提前到 ExecPlan 批准时执行（M3-6 不重复）；假设 3/6 精确化为 M3 阶段口径（与 M2 决策 3 的 AC-028 阶段口径风格一致）。**状态保持 Draft，待项目负责人人工确认后转 Active。**
- 2026-08-20：ExecPlan 审查报告修正（六维度，P0×3/P1×4/P2×3）：①`bill.unit_id` 明确 FK 到 property_unit、`unitName` 经 JOIN property_unit 获取（P0-1）；②`PAUSED` 明确为可叠加独立控制状态、由 M4 AgentControl 承载，conversation 列与 control 事件均不含该值（P0-2）；③种子 bill 数据方式明确为测试夹具 INSERT + 本地直插演示数据（验收后清理，不固化 Migration，P0-3）；④§10 增补 selectOne RLS 兼容性风险（P003 发现 1 同族，P1-4）；⑤§5 补路由/菜单/组件精确路径（P1-5）；⑥§6 明确 api-client 无需重新生成（契约未变）、并说明 M3-1/M3-2 并行关系（P1-6/P2-10）；⑦§9 人工消息通道验证措辞精确化（P1-7）；⑧`knowledge_article_event` 补 version/note 字段（P2-8）；⑨`listConversations` 补关键词三段并集匹配策略（P2-9）。**状态保持 Draft，待项目负责人人工确认后转 Active。**
- 2026-08-20：项目负责人人工确认审查修正（P0×3/P1×4/P2×3 全部采纳）后批准整体计划与 §14 决策 1/2/3（bill 最小表、意图建表不建 API、M3 负责人同步项目负责人，同步动作随批准执行）；状态转 `Active` v0.2.0；Delivery Plan §2.5 分工与 M3 节负责人同步为项目负责人（决策 3）；`BLK-DEL-003` M3 部分关闭。开始执行 P004-M3-1（knowledge 模块与知识库管理）。
