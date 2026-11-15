---
title: 项目文档地图
status: Active
version: 1.88.108
owner: 李彬
reviewers:
  - 曾旭辉
last_updated: 2026-11-15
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
| `docs/02-v1-prd.md` | 完整 V1 范围、需求和产品验收目标（Active v1.1.42；含27.d批量催缴FR-COL-012～014与AC-055） | Active | 李彬 |
| `docs/03-product-design.md` | 页面、流程和交互状态（Active v1.1.43；含PAGE-COL-001 27.d跨页选择与批量结果） | Active | 李彬 |
| `docs/04-domain-model.md` | 实体、状态机和业务不变量（Active v1.1.27；含27.d节点防重、批次/逐项状态和安全重试） | Active | 李彬 |
| `docs/05-system-design.md` | 架构、模块、依赖和工程约束（Active v1.1.37；含27.d异步编排、V33与同事务站内消息及解析进程保守恢复） | Active | 李彬 |
| `docs/06-api-contract.yaml` | HTTP API 字段和协议（Active x-doc v1.1.56；含27.d批量受理、查询和重试） | Active | 李彬 |
| `docs/07-ai-agent-spec.md` | Agent 行为、工具权限、降级和评测（Active v1.3.8；含员工创建会话不触发 Agent） | Active | 李彬 |
| `docs/08-quality-spec.md` | 测试、质量门禁和验收方法（Active v1.4.58；含TEST-COL-27D/TEST-SEC-27D/TEST-WEB-27D） | Active | 李彬 |
| `docs/09-delivery-plan.md` | 完整 V1 里程碑和交付顺序 | Active | 李彬 |
| `docs/traceability-matrix.md` | 需求到设计、API、验收和测试的映射（Active v1.1.56；含27.d增量追踪） | Active | 李彬 |
| `docs/design-system.md` | 三端“可信智能运营”视觉基线：Design Token、布局、Agent/Risk 语义与 Review 门禁（Active v2.1.1，含管理端原型局部规则及小程序基线） | Active | 李彬 |
| `docs/coding-conventions.md` | Java、Python 与三端前端编码约定（含管理端局部 Token、小程序工程约定及截图 Review 纪律，Active v1.4.3；引用 ADR-021/023 的独立限定只读查询例外） | Active | 李彬 |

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

## 当前活跃计划

- `docs/plans/active/P017-staff-ai-assistant.md`（管理端独立 AI 助手，基于员工身份调用授权业务查询）

- `docs/plans/active/P012-trusted-ai-visual-system-migration.md`（Active v1.2.1；三端视觉迁移总控；UI-8/9 未确认 Spec 已归档，相关页面未实施/验收）
- `docs/plans/active/P013-owner-repair-miniapp.md`（Active v1.10.18；11月5日安全/Agent修复候选已整合并通过递归扫描，最终集成与维护方案采用待确认，录屏继续延期）
- `docs/plans/active/P015-admin-api-gap-review.md`（Active v1.2.3；Gap Review 基线；Candidate 现状实施状态查 P016）
- `docs/plans/active/P016-admin-api-implementation-roadmap.md`（Active；B01～B04 与 B05 Phase 1～6 及 Phase 7 的 28 已关闭；31、15.c/16.d/29、14.f 未启动，待负责人业务规则确认）
- `docs/features/F001-owner-repair-miniapp.md`（Active；业主/维修微信小程序渠道增量需求 FR-MP-001～006）

已归档 ExecPlan：P001～P014 与 P016 B01～B04 各 Candidate 全部位于 `docs/plans/completed/`（22 份），收口结论以各计划首节为准；`docs/reviews/`、`tasks/`、`evidence/` 中的对应材料只作追溯，不并行维护状态副本。

Migration 编号占用（并行计划纪律）：P016-B05-27.c→V32、P016-B05-27.d→V33、27.d-S1→V34（均已在main）；P006→V12~V13、P005→V16~V17、P007→V18~V20、P008→V21~V22、P009→V23~V24、P016-B01-C03→V25～V27、P016-B02-C09→V28、P016-B02-C05→V29、P016-B04-21.b→V30（已在源码）；P016-B04-23.c→V31（2026-10-12基于本地最大V30/活跃计划无冲突核查的设计占用，实施前重查最新main与并行占用，不假定永远可用；本轮不写Migration）。见PLANS §2.1与P016 B04 Phase6最小执行计划。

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
- `docs/decisions/ADR-016-owner-repair-miniapp.md`：确认业主端与维修端微信小程序复用现有认证/API，原移动 Web 继续作为回退入口。
- `docs/decisions/ADR-017-dcloud-build-security-exceptions.md`（Review v2.0.0）：五项旧接受均已从候选配置删除，受控DCloud/Jimp维护包及升级经兼容性/递归扫描验证，采用确认待完成；未续期旧例外。

## 基础阅读顺序

1. `AGENTS.md`
2. `docs/CURRENT.md`
3. 检查 Git 状态
4. 涉及文档状态、权威范围或陌生任务时读取本文件
5. 继续复杂任务、修改计划范围或 `docs/CURRENT.md` 明确要求时读取活跃 ExecPlan
6. 按任务类型读取相关 Active 文档

- 2026-10-12：登记23.c单文件Spec例外、复审材料与现有Phase6执行章节，补V30实际占用及核查后的V31设计占用（实施前重查）。
