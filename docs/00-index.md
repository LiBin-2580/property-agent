---
title: 项目文档地图
status: Active
version: 1.88.66
owner: 李彬
reviewers:
  - 曾旭辉
last_updated: 2026-10-04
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
| `AGENTS.md` | Codex 工作规则、任务路由和完成门禁 | Active | 李彬 |
| `CLAUDE.md` | Claude Code 适配入口，复用 `AGENTS.md` 和项目级 Skill | Active | 李彬 |
| `README.md` | 项目说明、安装、运行和文档入口 | Active | 李彬 |
| `apps/miniapp/README.md` | 业主/维修微信小程序的本地开发、构建和演示入口；实现状态以 `docs/CURRENT.md` 与 P013 实施计划为准 | Active | 曾旭辉 |
| `CONTRIBUTING.md` | 双人协作、分支、PR 和 Review 规则 | Active | 李彬 |
| `.env.example` | 环境变量契约 | Active | 李彬 |
| `CHANGELOG.md` | 已交付用户可见变化 | Active | 李彬 |
| `docs/improvements.md` | 产品改进记录：体验问题、根因分析、改进方案与实施状态（IMP 编号体系，Active v1.0.0） | Active | 李彬 |
| `docs/PLANS.md` | ExecPlan 创建和维护规范 | Active | 李彬 |
| `docs/CURRENT.md` | 当前里程碑、任务、阻塞和下一步 | Active | 当前任务负责人 |

## 稳定产品与工程文档

| 文档 | 权威范围 | 状态 | 负责人 |
|---|---|---|---|
| `docs/01-project-context.md` | 产品定位、用户、问题、长期边界和约束 | Active | 李彬 |
| `docs/02-v1-prd.md` | 完整 V1 范围、需求和产品验收目标（Active v1.1.21；含 C05/C10 运营审计规则及 B03 导入能力） | Active | 李彬 |
| `docs/03-product-design.md` | 页面、流程和交互状态（Active v1.1.23；含 C05 Case 队列/详情、C10 审计导出及 B03 导入交互） | Active | 李彬 |
| `docs/04-domain-model.md` | 实体、状态机和业务不变量（Active v1.1.10；含 C05 STATE-EXC-001/INV-019） | Active | 李彬 |
| `docs/05-system-design.md` | 架构、模块、依赖和工程约束（Active v1.1.18；含 C05 数据隔离与事务设计及 B03 导入边界） | Active | 李彬 |
| `docs/06-api-contract.yaml` | HTTP API 字段和协议（Active v1.1.29；含 C05 Case API、C10 exportAuditEvents 与 B03 导入历史/映射预检） | Active | 李彬 |
| `docs/07-ai-agent-spec.md` | Agent 行为、工具权限、降级和评测（Active v1.3.7） | Active | 李彬 |
| `docs/08-quality-spec.md` | 测试、质量门禁和验收方法（Active v1.4.27；含 C05 TEST-SM-011/TEST-OPS-006、C10 TEST-OPS-005 与 B03 TEST-IMP-003） | Active | 李彬 |
| `docs/09-delivery-plan.md` | 完整 V1 里程碑和交付顺序 | Active | 李彬 |
| `docs/traceability-matrix.md` | 需求到设计、API、验收和测试的映射（Active v1.1.26；含 C05/C10 运营审计及 B03 导入需求追踪） | Active | 李彬 |
| `docs/design-system.md` | 三端“可信智能运营”视觉基线：Design Token、布局、Agent/Risk 语义与 Review 门禁（Active v2.1.1，含管理端原型局部规则及小程序基线） | Active | 李彬 |
| `docs/coding-conventions.md` | Java、Python 与三端前端编码约定（含管理端局部 Token、小程序工程约定及截图 Review 纪律，Active v1.4.1） | Active | 李彬 |

## 过程文档

| 路径 | 作用 | 使用规则 |
|---|---|---|
| `docs/features/` | 新增或调整功能的 Feature Spec | 排期后、实现前创建 |
| `docs/plans/active/` | 当前复杂任务 ExecPlan | 按 `docs/PLANS.md` 维护 |
| `docs/plans/completed/` | 已完成 ExecPlan | 完成验收后归档 |
| `docs/decisions/` | 重大产品和技术决策 | 决策确定时立即创建 |
| `tasks/` | 任务级 spec，从 ExecPlan 步骤拆出的执行计划（如 P010 问题追踪表） | 按 `tasks/README.md` 维护 |

## 当前活跃计划

- `docs/plans/completed/P001-full-project-documentation-system.md`（已完成，2026-08-12 归档）
- `docs/plans/completed/P002-m1-engineering-foundation.md`（已完成，2026-08-13 归档）
- `docs/plans/completed/P003-m2-identity-and-ledger.md`（已完成并归档，2026-08-19；M2 身份与基础台账交付，人工验收通过）
- `docs/plans/completed/P004-m3-knowledge-and-customer-service.md`（已完成并归档，2026-08-21；M3 知识库与客服对话人工闭环交付，人工验收通过）
- `docs/plans/completed/P005-m6-billing-and-payments.md`（已完成并归档，2026-08-31；M6 账单与缴费交付，PR #30 合入 main）
- `docs/plans/completed/P006-m4-agent-runtime-and-customer-service-agent.md`（已完成并归档，2026-08-31；M4 Agent 运行时底座与客服 Agent 交付，M4 里程碑完成）
- `docs/plans/completed/P007-m5-workorder-and-approval.md`（已完成并归档，2026-08-31；M5 报修工单闭环与 L2 审批交付，PR #32 合入 main）
- `docs/plans/completed/P008-m7-collection-and-disputes.md`（已完成并归档，2026-09-01；M7 智能追缴交付，PR #33 合入 main）
- `docs/plans/completed/P009-m8-agent-governance-audit-and-operations.md`（已完成并归档，2026-09-21；M8 Agent 治理、审计与运营看板交付，UAT follow-up Review Approved）
- `docs/plans/completed/P010-m10-uat-issue-fixes.md`（已完成并归档，2026-09-21；M10 UAT 问题修复交付，P010-01～15 Review Approved）
- `docs/plans/completed/P011-m9-demo-experience-improvements.md`（已完成并归档，2026-09-21；M9 演示环境与 Agent 可观察性改进交付，Independent Review Approved）
- `docs/plans/active/P012-trusted-ai-visual-system-migration.md`（Active v1.2.1；三端视觉迁移总控；P012-UI-8/9 未确认 Spec 已按负责人指示归档，相关页面仍未实施/验收）
- `docs/plans/completed/P013-admin-trusted-ai-frontend-migration.md`（2026-09-25 归档；P013-UI-1～UI-7、P013-8a/b 与 P013-7 均完成，负责人接受验收豁免）
- `docs/plans/completed/P014-admin-prototype-layout-refinement.md`（Archived v2.3.0；管理端 UI 升级视觉验收完成，功能复核缺口移交 P015/P016，2026-10-03 负责人确认归档）
- `docs/plans/active/P015-admin-api-gap-review.md`（Active v1.2.3；P014-API-01～32 第二轮现状复核及负责人 Review 已通过；P016 API-32 隔离手验随后通过，不改变 Gap 分类快照）
- `docs/plans/active/P016-admin-api-implementation-roadmap.md`（Active v0.9.26；B01 已关闭；B02 C05 归档后三条 Review 遗留已修复、2026-10-04 隔离 HTTP 验证 38 项通过；B03 10.b Coding Ready、10.c 等 Phase 2 验收后正式评估，ADR-020 已确认请求期临时文件边界）
- `docs/plans/active/P016-B03-10b-import-history.md`（Active v0.2.0；B03 Phase 2 Coding Ready；Phase 1 D 项回归与另行编码授权仍待完成）
- `docs/plans/active/P016-B03-10c-import-mapping-preview.md`（Active v0.2.0；方案已批；正式 Coding Readiness 等 Phase 2 验收后按 P016 放行，编码授权另行确认）
- `docs/plans/completed/P016-B02-C05-audit-exception-lifecycle.md`（Archived v0.5.0；C05 实施完成、负责人视觉验收通过并指示归档；三条 Review 遗留已修复并重跑门禁；2026-10-04 隔离 HTTP 验证 38 项通过）
- `docs/plans/completed/P016-B02-C10-audit-export-implementation.md`（Archived v0.5.0；C10 实施、TEST-OPS-005 自动化验证及负责人功能/视觉验收通过，2026-10-03 归档）
- `docs/plans/completed/P016-B02-C09-owner-notification-implementation.md`（Archived v0.3.0；C09 编码、自动验证及负责人功能/视觉验收通过）
- `docs/plans/completed/P016-B02-C07-owner-registration-statistics-implementation.md`（Archived v0.4.0；C07 实施、自动门禁、最终 Review 和负责人验收完成）
- `docs/plans/completed/P016-B02-C04-audit-statistics-implementation.md`（Archived v0.4.0；C04 实施、自动化验证和负责人验收完成，2026-10-02 归档）
- `docs/plans/completed/P016-B02-C03-internal-account-audit.md`（Archived v1.0.0；C03 实施、自动门禁及负责人验收完成，2026-10-02 归档）
- `docs/plans/active/P013-owner-repair-miniapp.md`（Active v1.10.11；PR #50 Review/合并与两个 CI 已收口，ADR-017 已激活；正式微信录屏继续延期）
- `docs/features/F001-owner-repair-miniapp.md`（Active；业主/维修微信小程序渠道增量需求 FR-MP-001～006）

Migration 编号占用（并行计划纪律）：P006→V12~13、P005→V16~V17、P007→V18~V20、P008→V21~V22、P009→V23~V24（已确认占用）、P016-B01-C03→V25（批次表）、V26（异步保留期调整）及 V27（FailedTask 批量人工 Retry 计数）；P016-B02-C09→V28（业主站内公告批次/收件项）；P016-B02-C05→V29（审计异常 Case 与双域复合约束），见 `docs/PLANS.md` §2。

关键业务决策：`docs/decisions/ADR-018-work-order-batch-reason-lifecycle.md`（Active；批量派单 reason 在 WorkflowTask 暂存、批次完成后清除；未完成任务可能无固定期限保留）；`docs/decisions/ADR-019-batch-assignment-manual-retry-limit.md`（Active；批量派单最多 3 次独立人工 Retry，其他任务策略不变）；`docs/decisions/ADR-020-import-preview-request-temp-files.md`（Active；导入预检使用请求期容器临时缓冲、结束清理，不进入持久存储）。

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
- `docs/decisions/ADR-016-owner-repair-miniapp.md`：确认业主端与维修端微信小程序复用现有认证/API，原移动 Web 继续作为回退入口。
- `docs/decisions/ADR-017-dcloud-build-security-exceptions.md`（Active v1.1.1）：李彬已确认并合入 PR #50，两个 CI 成功；三项包级例外和一项确切 GHSA 例外于 2026-10-31 到期，正式发布前必须清零。

## 基础阅读顺序

1. `AGENTS.md`
2. `docs/CURRENT.md`
3. 检查 Git 状态
4. 涉及文档状态、权威范围或陌生任务时读取本文件
5. 继续复杂任务、修改计划范围或 `docs/CURRENT.md` 明确要求时读取活跃 ExecPlan
6. 按任务类型读取相关 Active 文档
