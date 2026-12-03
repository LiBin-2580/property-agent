---
title: 项目文档地图
status: Active
version: 1.88.125
owner: 项目负责人
reviewers:
  - 纵向业务负责人
last_updated: 2026-11-27
last_reviewed: 2026-10-04
source_of_truth_for:
  - 文档清单
  - 文档状态
  - 文档负责人
  - 文档权威范围和阅读顺序
related_documents:
  - AGENTS.md
  - CLAUDE.md
  - docs/CURRENT.md
---

# 项目文档地图

## 状态说明

- `Draft`：正在编写，不能驱动核心实现。
- `Review`：等待共同确认，不能作为最终事实。
- `Active`：已经确认，可以驱动实现。
- `Superseded`：已被其他文档替代。
- `Archived`：仅保留历史。
- `Not Created`：计划内文档尚未创建。

## 项目入口与治理

| 文档 | 作用 | 状态 | 负责人 |
|---|---|---|---|
| `AGENTS.md` | Codex 工作规则、任务路由和完成门禁 | Active | 项目负责人 |
| `CLAUDE.md` | Claude Code 适配入口，复用 `AGENTS.md` 和项目级 Skill | Active | 项目负责人 |
| `README.md` | 项目说明、安装、运行和文档入口 | Active | 项目负责人 |
| `apps/miniapp/README.md` | 业主/维修微信小程序的本地开发、构建和演示入口；实现状态以 `docs/CURRENT.md` 与 P013 实施计划为准 | Active | 纵向业务负责人 |
| `CONTRIBUTING.md` | 双人协作、分支、PR 和 Review 规则 | Active | 项目负责人 |
| `.env.example` | 环境变量契约 | Active | 项目负责人 |
| `CHANGELOG.md` | 已交付用户可见变化 | Active | 项目负责人 |
| `docs/improvements.md` | 产品改进记录：体验问题、根因分析、改进方案与实施状态（IMP 编号体系，Active v1.2.1） | Active | 项目负责人 |
| `docs/PLANS.md` | ExecPlan 创建和维护规范 | Active | 项目负责人 |
| `docs/CURRENT.md` | 当前里程碑、任务、阻塞和下一步 | Active | 当前任务负责人 |

## 稳定产品与工程文档

| 文档 | 权威范围 | 状态 | 负责人 |
|---|---|---|---|
| `docs/01-project-context.md` | 产品定位、用户、问题、长期边界和约束 | Active | 项目负责人 |
| `docs/02-v1-prd.md` | 完整 V1 范围、需求和产品验收目标（Active v1.1.51；含27.d批量催缴FR-COL-012～014、Phase 7～9 FR-BILL-016/017与FR-COL-016、B06/B07 FR-AGT-003/006与FR-OPS-006） | Active | 项目负责人 |
| `docs/03-product-design.md` | 页面、流程和交互状态（Active v1.1.58；含PAGE-COL-001 27.d跨页选择与批量结果、B06/B07页面及PR #79错误反馈、操作保护、超时与旧快照规则） | Active | 项目负责人 |
| `docs/04-domain-model.md` | 实体、状态机和业务不变量（Active v1.1.31；含27.d节点防重、批次/逐项状态和安全重试、15.c/29 CollectionStrategy与16.d调价状态） | Active | 项目负责人 |
| `docs/05-system-design.md` | 架构、模块、依赖和工程约束（Active v1.1.43；含27.d异步编排、V33与同事务站内消息、解析进程保守恢复、B06 Runtime运维快照与单Run状态只读契约） | Active | 项目负责人 |
| `docs/06-api-contract.yaml` | HTTP API 字段和协议（Active x-doc v1.1.71；含27.d批量受理/查询/重试、Phase 7～9收费标准导入/调价与催缴策略、B06/B07运维概览与工作台契约） | Active | 项目负责人 |
| `docs/07-ai-agent-spec.md` | Agent 行为、工具权限、降级和评测（Active v1.3.12；含员工创建会话不触发 Agent） | Active | 项目负责人 |
| `docs/08-quality-spec.md` | 测试、质量门禁和验收方法（Active v1.4.63；含TEST-COL-27D/TEST-SEC-27D/TEST-WEB-27D及TEST-BILL-31/TEST-COL-29/TEST-BILL-16D/TEST-COL-14F） | Active | 项目负责人 |
| `docs/09-delivery-plan.md` | 完整 V1 里程碑和交付顺序 | Active | 项目负责人 |
| `docs/traceability-matrix.md` | 需求到设计、API、验收和测试的映射（Active v1.1.61；含27.d、B05 Phase 7～9与B06/B07增量追踪） | Active | 项目负责人 |
| `docs/design-system.md` | 三端“可信智能运营”视觉基线：Design Token、布局、Agent/Risk 语义与 Review 门禁（Active v2.1.1，含管理端原型局部规则及小程序基线） | Active | 项目负责人 |
| `docs/coding-conventions.md` | Java、Python 与三端前端编码约定（含管理端局部 Token、小程序工程约定及截图 Review 纪律，Active v1.4.3；引用 ADR-021/023 的独立限定只读查询例外） | Active | 项目负责人 |

## 过程文档

| 路径 | 作用 | 使用规则 |
|---|---|---|
| `docs/features/` | 有独立设计价值的 Feature Spec | 按 Level A/B/C 与 PLANS 判断必要性；普通功能复用用户请求或已有记录，不自动创建 |
| `docs/demo-accounts.md` | 演示环境账号清单（仅演示用途，含账号密码，禁止用于生产） | 演示账号变化时维护；比赛演示/答辩使用 |
| `docs/demo-script.md` | 比赛演示录屏脚本（10 分钟核心功能精选） | 演示流程变化时维护；M9 交付与答辩使用 |
| `docs/plans/active/` | 当前复杂任务 ExecPlan | 按 `docs/PLANS.md` 维护 |
| `docs/plans/completed/` | 已完成 ExecPlan | 完成验收后归档 |
| `docs/decisions/` | 重大产品和技术决策 | 决策确定时立即创建 |
| `tasks/` | 任务级 spec，从 ExecPlan 步骤拆出的执行计划（如 P010 问题追踪表） | 按 `tasks/README.md` 维护 |

## 计划归档状态

当前活跃计划为[维修图文分类与技能派单](plans/active/p018-repair-vision-and-skills.md)。以下为 P017/P018 Wiki 归档索引与历史状态。

[P017 T04.1 三期实施计划](plans/completed/p017-t041-full-delivery.md)登记 V42～V44 已有基线；P017 会话历史/流/反馈占用 V45～V47，P017-T08 占用 V48（`loop_roles`）。合入前复核目标主线对同一版本号的占用。

[P017 统一模型网关](plans/completed/P017-unified-model-gateway.md) 负责员工助手型号设置、逐轮绑定及两步派单建议，登记 Migration V38～V41。P012、P013（小程序）、P015、P016 已于 2026-11-19 经负责人确认收口并归档；P012/P013 遗留项（三端范围、正式录屏、ADR-017 采用、PR #73 候选）延期、不计交付，详见各计划头部归档记录。

[P017 T05 运营只读查询](plans/completed/P017-T05-ops-readonly-query-spec.md) 负责工作对话只读接入 `ops.audit.query`（仅 ROLE-001）与 `ops.approval.query`（ROLE-001/003），目录升级 `staff-query-tools-v2`，无新增 Migration；实现与独立审查记录见 [implementation-review](reviews/P017-T05/implementation-review.md)。

[P017 T06 审计异常处置只读查询](plans/completed/P017-T06-audit-exception-readonly-spec.md) 在 T05 基础上新增 `ops.audit_exception.query`（仅 ROLE-001），目录升级 `staff-query-tools-v3`（同批 T08 继续升 v4），排除 SECURITY 源事件，无新增 Migration；含 B4 追问词兜底修复。

[P017 T07 工作对话角色感知](plans/completed/P017-T07-role-aware-chat-ui-spec.md) 为 `GET /finance-chat/context` 增加只读 `availableTools`，前端示例卡、能力标签与说明按有效工具集渲染，并为无工具的 ROLE-002 提供权限说明与待派工单入口；不新增工具、不改角色矩阵、无 Migration。

[P017 T08 客服工单与会话只读工具](plans/completed/P017-T08-role002-workorder-conversation-spec.md) 目录升级 `staff-query-tools-v4`，新增 `wo.work_order.overview` 与 `cs.conversation.overview`（ROLE-001/002）；Migration V48 增加 `loop_roles` 支持多角色工具并集与全角色存续校验；写动作永不注册。

[P017 T09 财务只读明细](plans/completed/P017-T09-finance-detail-readonly-spec.md) 新增 `fin.bills.query`/`fin.arrears.query`/`fin.charge_standard.query`（ROLE-001/003），目录 v5（T10 同批最终 v6），端口复用 billing 既有只读服务与历史查询，无新增 Migration。
[P017 T10 运营看板与制度检索](plans/completed/P017-T10-ops-dashboard-knowledge-spec.md) 新增 `ops.dashboard.overview` 与 `kb.article.search`（仅 ROLE-001），看板服务补显式 roles 重载，知识复用 `KnowledgeSearchService`，目录 v6（13 工具），无新增 Migration。
[P018 LLM Wiki 知识库与多 Agent 检索改造](plans/completed/P018-llm-wiki-knowledge-spec.md)（Archived v1.0.0）：确立 LLM 原生 Wiki 范式（PostgreSQL + FORCE RLS 托管 Markdown Wiki、受控两步式 LLM 目录导航、零扩展策略、`KNOWLEDGE_CURATOR` 零自动发布、V30 1:N 单一清理归口与 `knowledge_outbound_setting`）；独立 Spec Review 与差量复审 PASS 见 [design-review.md](reviews/P018/design-review.md)。Phase 1 Ticket 01～07 已完成实施、107 题真实模型检索评测全项达标及负责人手工闭环验收。
[P018 Phase 2 管理端完整 Wiki 工作台](plans/completed/P018-phase2-workbench-spec.md)（Archived v1.0.2）：2026-11-27 已完成 `P018-P2-T01`～`T05` 全栈实施（`V52` `knowledge_curation_job_gap`、树/回滚/双向链接/缺口中心/检索调试沙盒、OpenAPI `v1.1.99` + Client、零新增依赖纯 TS 引擎与工作台 UI、Playwright E2E），Level C 双轴独立代码评审 PASS（[implementation-review.md](reviews/P018-P2/implementation-review.md)）且负责人手工视觉验收 PASS（[page-acceptance-checklist.md](reviews/P018-P2/page-acceptance-checklist.md)）。
[P018 Phase 3 多 Agent Wiki 扩展](plans/completed/P018-phase3-multi-agent-spec.md)（Archived v1.0.2）：2026-11-27 已完成 `P018-P3-T01`～`T05` 全栈实施（零 DB Migration；员工助手 `kb.article.search` 修订版+章节升级与 `staff-query-tools-v7`、维修/追缴单步 3.0s 软超时轻量 Wiki 接入与 `wo-v2`/`col-v2`、多受众沙盒与外发文案对齐、OpenAPI `v1.1.100` + Client、多 Agent Eval 11/11 真实 `deepseek-flash` 冒烟），Level C 双轴独立代码评审差量复审 PASS（[implementation-review.md](reviews/P018-P3/implementation-review.md)）且负责人手工视觉验收 PASS（[page-acceptance-checklist.md](reviews/P018-P3/page-acceptance-checklist.md)）。
- `docs/features/F001-owner-repair-miniapp.md`（Active；业主/维修微信小程序渠道增量需求 FR-MP-001～006）

已归档 ExecPlan：P001～P016（含 P013 编号复用的两份计划）与 P016 B02～B04 的 13 份 Candidate 计划共 30 份，以及 P017/P018 全部 14 份计划（2026-11-27 归档）位于 `docs/plans/completed/`；P016 B01 主 Spec 与 C01～C03、B02/B03 主 Spec 及部分 Candidate 执行计划归档于 `tasks/completed/`（本地材料）。收口结论以各计划头部归档记录与首节为准；`docs/reviews/`、`tasks/`、`evidence/` 中的对应材料只作追溯，不并行维护状态副本。编号说明：P013 存在编号复用——管理端前端迁移计划与小程序计划（`plans/completed/P013-owner-repair-miniapp.md`）共用同一编号；历史文档中"P013"按上下文区分，两份计划以完整文件名标识，双方 plan_id 保持不变以保留历史引用。

Migration 编号占用（并行计划纪律）：P006→V12~V13、P005→V16~V17、P007→V18~V20、P008→V21~V22、P009→V23~V24、P016-B01-C03→V25～V27、P016-B02-C09→V28、P016-B02-C05→V29、P016-B04-21.b→V30、P016-B04-23.c→V31、P016-B05-27.c→V32、27.d→V33、27.d-S1→V34、B05 Phase 7～9：31→V35（charge_standard_import_batch）、15.c/29→V36（collection_strategy）、16.d→V37（charge_standard_adjustment，含 V19 两约束扩展）、P017 会话演示/历史/流/反馈→V42～V47、P017-T08→V48（`loop_roles`）、P018 Phase 1 Ticket 01→V49（`knowledge_wiki_foundation`）、P018 Phase 1 Ticket 04→V50（`knowledge_source_document_backfill`）、P018 Phase 1 Ticket 05→V51（`knowledge_curation_job_request`）、P018 Phase 2 Ticket 01→V52（`knowledge_curation_job_gap`）。V12～V52 均已在源码（`apps/server/src/main/resources/db/migration`）；新 Migration 实施前重查最新 main 与并行占用，不假定编号永远可用。见PLANS §2.1。

关键业务决策：`docs/decisions/ADR-018-work-order-batch-reason-lifecycle.md`（Active；批量派单 reason 在 WorkflowTask 暂存、批次完成后清除；未完成任务可能无固定期限保留）；`docs/decisions/ADR-019-batch-assignment-manual-retry-limit.md`（Active；批量派单最多 3 次独立人工 Retry，其他任务策略不变）；`docs/decisions/ADR-020-import-preview-request-temp-files.md`（Active；导入预检使用请求期容器临时缓冲、结束清理，不进入持久存储）；`docs/decisions/ADR-021-b04-conversation-statistics-readonly-query.md`（Active；仅 P016-B04 07.b 使用 `customerservice` 专用、受 Tenant/Community 与 FORCE RLS 保护的只读组合 Mapper，不授权其他 Candidate、Migration 或编码）。

`docs/decisions/ADR-023-b05-arrears-task-readonly-query.md`（Active；仅 P016-B05 14.d 的 `collection` 任务列表允许只读组合 `bill.no` 与 `property_unit.name`，不得推广到 15.b 或其他 Candidate）。

## 当前关键决策

- `docs/decisions/ADR-001-multitenant-foundation.md`：采用多租户逻辑底座，V1 单 Tenant 单小区；物理数据库隔离方式延后到 System Design 确认。
- `docs/decisions/ADR-002-agent-risk-levels.md`：采用 L1 自动执行、L2 人工审批、L3 人工处理的 Agent 风险分级；具体动作等级延后到正式业务与 Agent 设计共同确认。
- `docs/decisions/ADR-003-langgraph-agent-runtime.md`：采用独立 Python LangGraph Agent Runtime；三个业务 Agent 作为同一 Runtime 内的 Subgraph，Java 系统保留可信业务执行权。
- `docs/decisions/ADR-004-runtime-version-baseline.md`：V1 使用 JDK 17 与 Python 3.13.12，开发、CI 和容器保持一致运行时基线。
- `docs/decisions/ADR-005-no-redis-v1.md`：V1 不引入 Redis；Session、任务与 Agent Checkpoint 使用关系数据库方案，达到实测触发条件后再以新 ADR 评审。
- `docs/decisions/ADR-006-multi-end-web-architecture.md`：一个 Vue 项目承载物业管理、维修和业主三个路由分区；端间不直连，安全边界由 Java API 强制执行。
- `docs/decisions/ADR-007-frontend-stack.md`：前端采用 Vue 3 + TypeScript + Vite、Vue Router、Pinia、Element Plus 和 npm，以严格类型及 OpenAPI 生成 Client 支撑多端与 AI Coding。
- `docs/decisions/ADR-008-java-backend-stack.md`：已被 `ADR-011` 替代；保留原 Spring Data JPA / Hibernate 选择的历史背景。
- `docs/decisions/ADR-009-postgresql-multitenancy.md`：采用 PostgreSQL 18.x；业务库共享 Schema 并使用 Tenant/Community、应用授权和 `FORCE RLS`，Agent Checkpoint 使用独立逻辑数据库与角色。
- `docs/decisions/ADR-010-outbox-internal-http.md`：采用 PostgreSQL Outbox、数据库租约、至少一次投递和幂等内部 HTTPS/REST；V1 不引入 RabbitMQ/Kafka。
- `docs/decisions/ADR-011-mybatis-plus-data-access.md`：Java 数据访问采用 MyBatis-Plus；Flyway 继续管理 Schema，PostgreSQL `FORCE RLS` 继续作为租户隔离安全边界。
- `docs/decisions/ADR-012-infrastructure-security-reliability.md`：确认单机 Docker Compose 比赛拓扑、私有对象存储与文件上限、服务端 Session + CSRF，以及 RPO/RTO 和恢复演练基线。
- `docs/decisions/ADR-013-internal-service-auth.md`：确认内部服务间认证采用 `X-Service-Id + X-Timestamp + X-Nonce + X-Body-Hash + HMAC-SHA256` 签名，±5 分钟时间窗口、Nonce 去重、双密钥轮换（宽限期 24 小时），失败统一 401。
- `docs/decisions/ADR-014-m4-customer-service-runtime-boundaries.md`：冻结 M4 客服 Tool 安全语义、M4 报修/缴费转人工、Java `reply-message` 前置任务和 Checkpoint metadata 重启恢复边界。
- `docs/decisions/ADR-015-m7-collection-and-dispute-boundaries.md`：确认 M7 催缴与争议模块边界、每日定时扫描与逾期口径、提醒模板版本化、DAY_30 催缴函审批边界、通知写入与跨模块数据访问方式。
- `docs/decisions/ADR-016-owner-repair-miniapp.md`：确认业主端与维修端微信小程序复用现有认证/API，原移动 Web 继续作为回退入口。
- `docs/decisions/ADR-017-dcloud-build-security-exceptions.md`（Review v2.0.0）：五项旧接受均已从候选配置删除，受控DCloud/Jimp维护包及升级经兼容性/递归扫描验证，采用确认待完成；未续期旧例外。
- `docs/decisions/ADR-022-api-infrastructure-failure-responses.md`：数据库连接故障由最外层 Filter（覆盖 REQUEST/ERROR dispatch）与 MVC Advice 统一返回 503 `application/problem+json`，稳定问题码 `SERVICE_UNAVAILABLE`，不泄露异常原文与连接细节；每个 `/api/v1` operation 显式声明 503 响应，不新增自动重试或熔断。
- `docs/decisions/ADR-024-llm-native-wiki-two-step-retrieval.md`（Active）：确认 P018 采用 PostgreSQL + FORCE RLS 托管 Markdown Wiki + 受控两步式 LLM 目录导航 + 零数据库扩展（去 `pg_trgm`/早期向量库）与 3 层防幻觉/TOCTOU 转人工闭环，局部修订 `ADR-014`；`Recall@3 < 90%` 或 `Precision@1 < 85%` 时触发向量层复审（2026-11-27 Phase 3 局部增补多 Agent 单步 3.0s 软超时导航、员工助手 `v7` 章节检索与多受众沙盒，确认不触发向量层）。
- `docs/decisions/ADR-025-llm-wiki-curation-draft-only-and-immutable-revisions.md`（Active）：确认 `KNOWLEDGE_CURATOR` 零自动发布、不可变修订版双状态机（显式替代旧假设 2）、单活跃工作草稿 + 经理手工直发、V30 1:N 单一清理权威、`knowledge_outbound_setting` 双点门禁及独立 Model Gateway 故障域/模板。

## 基础阅读顺序

1. `AGENTS.md`
2. `docs/CURRENT.md`
3. 检查 Git 状态
4. 涉及文档状态、权威范围或陌生任务时读取本文件
5. 继续复杂任务、修改计划范围或 `docs/CURRENT.md` 明确要求时读取活跃 ExecPlan
6. 按任务类型读取相关 Active 文档

- 2026-10-12：登记23.c单文件Spec例外、复审材料与现有Phase6执行章节，补V30实际占用及核查后的V31设计占用（实施前重查）。
- 2026-11-19：文档清洗——同步 8 份核心文档版本声明与内容概述、P016 B05～B07 收口状态、Migration 占用补至 V37（V31 已实施）、归档计划数量与位置如实改为 26 份并注明 tasks/completed 归档、补 ADR-015/022 条目、登记 P013 编号复用说明。
- 2026-11-19：负责人确认 P012/P013/P015/P016 收口，四份计划加归档记录后移入 completed/（归档总数 30）；P012/P013 遗留项延期不计交付；全仓库计划路径引用、CURRENT 阻塞/下一步/活跃计划表同步更新；docs/history/ 快照与 docs/runbooks/ 两份手册删除并清理引用。
- 2026-11-20：同步 P017 员工助手分步任务、候选启用、接口版本与 V38～V39 迁移登记。
- 2026-11-20：同步 P017 规则查询、实际部署证明、型号对照以及 V40/V41。
- 2026-11-20：同步 P017 已发布制度对照、回执读取和发布排空口径；沿用 V41，无新增 Migration。
- 2026-11-24：登记 P017-T05 运营只读查询为活跃计划（目录 v2、两个只读工具、无新增 Migration），并链接独立实施审查记录。
- 2026-11-24：登记 P017-T06 审计异常处置只读查询为活跃计划（目录 v3、单一只读工具、无新增 Migration）。
- 2026-11-25：登记 P017-T07 工作对话角色感知为活跃计划（context 只读 `availableTools`、前端按有效工具集渲染、无新工具/Migration）。
- 2026-11-25：登记 P017-T08 客服工单与会话只读工具为活跃计划（目录 v4、V48 `loop_roles`、多角色并集）。
- 2026-11-25：登记 P017-T09/T10 财务明细、运营看板与制度检索只读工具为活跃计划（目录 v5/v6、无新增 Migration）。
- 2026-11-26：登记 P018 LLM Wiki 知识库与多 Agent 检索改造为活跃计划（Active v1.0.0，预留 `V49+`），同步登记 `ADR-024`、`ADR-025` 与 Phase 0 独立 Spec Review PASS（Coding Ready，待 Phase 1 实施授权）。
- 2026-11-26：P018 Phase 1 Ticket 01 实施——V49 知识 Wiki 底座（双域 FORCE RLS、复合外键/唯一索引、I1/I2/I3/I7、确定性存量回填）、双状态机、`SectionSplitter`、管理端按库内活角色读隔离与 `KnowledgeSearchService` 强制 `WikiScope`；OpenAPI v1.1.90 生成 Client 同步。
- 2026-11-26：P018 Phase 1 Ticket 04 实施——V50 补齐 V49 后历史导入来源 1:N 回填；`documents/import` 与 90 天清理单一归口 `knowledge_source_document`（同事务清空 `extracted_text`，旧 `knowledge_article_source` 冻结）；新增 `curation-sources` 与 `outbound-settings`；Python 策展独立令牌桶/熔断、`http_timeout=60s` 白名单与严格 `knowledge-wiki-draft-v1` 模板/端点；OpenAPI v1.1.93 补齐 `curate-chunk` 错误响应。
- 2026-11-26：P018 Phase 1 Ticket 05 实施——V51 策展作业请求快照与日额度索引；`curation-jobs` 受理/查询、90 秒续约 Worker、8k-12k 分块、Java 严格输出校验、整作业原子 `IN_REVIEW` 落库与 `CONFLICT_SKIPPED`；逐页审核/引用核验闭环沿用 T01 并补引用修正/删除解阻与建议 OWNER 批准二次确认；OpenAPI v1.1.94 同步。
- 2026-11-27：P018 Phase 1 Ticket 06 实施——管理端 `KnowledgeBasePage` 最小 Wiki 闭环（受众/页面类型/状态筛选与标签、受众扩大二次确认、外发安全开关、AI 编译与逐页审核/微调/覆写/退回）；新增只读 `getKnowledgeWorkingRevision`（仅 ROLE-001）支撑审核详情；`listKnowledgeArticles` 新增 `revisionStatus` 筛选；OpenAPI v1.1.96 与 Client 同步。
- 2026-11-27：P018 Phase 1 Ticket 07 实施——新增 `tests/agent_eval/wiki_retrieval/`（30 页/107 题检索评测集与两步导航 harness，`Recall@3`/`Precision@1`/无答案识别/证据落地指标）；OpenAPI v1.1.97 为 `createKnowledgeArticle` 补 `confirmOwnerExposure`；修复缺口写入阻断 L3、非经理工作修订版元数据、DISABLED 摘要来源、丢弃审计等 Level C Review 发现；真实模型评测因本机缺模型网关配置未执行，ADR-024 门槛待负责人环境验证。
- 2026-11-27：P018 Phase 2 设计收敛——登记 [P018 Phase 2 Spec](plans/completed/P018-phase2-workbench-spec.md)（Active v1.0.0，Q1～Q14 确认定稿，5 票拆解，预留 `V52` 未实施），同步 `03-product-design.md`、`04-domain-model.md` 与 `08-quality-spec.md`；不新建 ADR-026。
- 2026-11-27：P018 Phase 2 实施、评审与验收收口——交付 `V52__knowledge_curation_job_gap.sql`、Java 目录树/回滚/双向链接/缺口与 `GAP_TO_FAQ`/检索调试沙盒、Python `runtime/knowledge_sandbox.py`、OpenAPI `v1.1.99` 与生成 Client、零新增依赖纯 TS 引擎与工作台 UI、Playwright E2E；Level C 双轴独立代码评审 PASS（[implementation-review.md](reviews/P018-P2/implementation-review.md)）且负责人手工视觉验收 PASS（[page-acceptance-checklist.md](reviews/P018-P2/page-acceptance-checklist.md)）。
- 2026-11-27：P018 Phase 3 设计收敛——登记 [P018 Phase 3 Spec](plans/completed/P018-phase3-multi-agent-spec.md)（Active v1.0.0，Q1～Q12 确认定稿，5 票拆解，零新增 Migration，Coding Ready 待实施授权），局部增补 `ADR-024`（不新建 ADR-026），同步 `03-product-design.md`、`04-domain-model.md`、`07-ai-agent-spec.md`、`08-quality-spec.md` 与 `traceability-matrix.md`。
- 2026-11-27：P018 Phase 3 实施、评审与验收收口——交付 `P018-P3-T01`～`T05`（零 DB Migration）、OpenAPI `v1.1.100` 与 Client、员工助手 `v7`、维修 `wo-v2`/追缴 `col-v2` 轻量 Wiki 接入、多受众沙盒与外发文案修正及真实 `deepseek-flash` 11/11 Live Eval；Level C 双轴独立评审差量复审 PASS（[implementation-review.md](reviews/P018-P3/implementation-review.md)）且负责人手工视觉验收 PASS（[page-acceptance-checklist.md](reviews/P018-P3/page-acceptance-checklist.md)）。
- 2026-11-27：P017/P018 全部 14 份计划经负责人确认收口归档至 `docs/plans/completed/`；`docs/plans/active/` 清空，相关文档链接与 CURRENT 状态同步，归档后直接合并至 `main`（CI 已通过）。
