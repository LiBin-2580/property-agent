---
title: 当前项目状态
status: Active
version: 1.131.167
owner: 李彬
reviewers:
  - 曾旭辉
last_updated: 2026-10-12
last_reviewed: 2026-10-04
source_of_truth_for:
  - 当前里程碑
  - 当前任务和下一步
  - 当前阻塞
  - 活跃执行计划
related_documents:
  - docs/00-index.md
  - docs/09-delivery-plan.md
  - docs/design-system.md
  - docs/plans/completed/P009-m8-agent-governance-audit-and-operations.md
  - docs/plans/completed/P010-m10-uat-issue-fixes.md
  - docs/plans/completed/P011-m9-demo-experience-improvements.md
  - docs/plans/active/P012-trusted-ai-visual-system-migration.md
  - docs/plans/completed/P013-admin-trusted-ai-frontend-migration.md
  - docs/plans/active/P013-owner-repair-miniapp.md
  - docs/plans/completed/P014-admin-prototype-layout-refinement.md
  - docs/plans/active/P015-admin-api-gap-review.md
  - docs/plans/active/P016-admin-api-implementation-roadmap.md
  - docs/plans/active/P016-B04-21b-knowledge-document-import.md
  - docs/plans/completed/P016-B04-11b-knowledge-search.md
  - docs/plans/completed/P016-B04-23b-staff-create-conversation.md
  - docs/reviews/P016-B04-11b-design-review.md
  - docs/reviews/P016-B04-23b-design-review.md
  - docs/reviews/P016-B04-23b-m3-evidence-manifest.json
  - docs/plans/completed/P016-B04-07b-conversation-statistics.md
  - docs/plans/completed/P016-B03-10c-import-mapping-preview.md
  - docs/plans/completed/P016-B02-C05-audit-exception-lifecycle.md
  - docs/plans/completed/P016-B02-C10-audit-export-implementation.md
  - docs/plans/completed/P016-B02-C03-internal-account-audit.md
  - tasks/completed/P016-B02-C06-owner-account-edit.md
  - tasks/completed/P016-B02-C05-audit-exception-lifecycle.md
  - tasks/completed/P016-API-01-work-order-reopen-confirmation.md
  - tasks/completed/P016-B01-C01-work-order-sla-statistics.md
  - tasks/completed/P010-uat-issue-tracker.md
  - tasks/completed/P012-UI-8-login-mobile-shells.md
  - tasks/completed/P012-UI-9-owner-repair-pages.md
  - docs/features/F001-owner-repair-miniapp.md
  - docs/decisions/ADR-001-multitenant-foundation.md
  - docs/decisions/ADR-002-agent-risk-levels.md
  - docs/decisions/ADR-003-langgraph-agent-runtime.md
  - docs/decisions/ADR-004-runtime-version-baseline.md
  - docs/decisions/ADR-005-no-redis-v1.md
  - docs/decisions/ADR-006-multi-end-web-architecture.md
  - docs/decisions/ADR-007-frontend-stack.md
  - docs/decisions/ADR-008-java-backend-stack.md
  - docs/decisions/ADR-009-postgresql-multitenancy.md
  - docs/decisions/ADR-010-outbox-internal-http.md
  - docs/decisions/ADR-011-mybatis-plus-data-access.md
  - docs/decisions/ADR-012-infrastructure-security-reliability.md
  - docs/decisions/ADR-013-internal-service-auth.md
  - docs/decisions/ADR-014-m4-customer-service-runtime-boundaries.md
  - docs/decisions/ADR-016-owner-repair-miniapp.md
  - docs/decisions/ADR-017-dcloud-build-security-exceptions.md
  - docs/decisions/ADR-018-work-order-batch-reason-lifecycle.md
  - docs/decisions/ADR-019-batch-assignment-manual-retry-limit.md
  - docs/decisions/ADR-020-import-preview-request-temp-files.md
  - docs/decisions/ADR-021-b04-conversation-statistics-readonly-query.md
---

# 当前项目状态

## 状态速览

> 本节是定位指针，不是状态副本：内容变化时先更新对应权威节，再同步这里；仅焦点、阻塞或下一步变化时维护本节。

- **当前焦点**：P016 B04 Phase 6 23.c；M1～M3实现完成，M4本地必需验证（含安全扫描）、最新JAR真实HTTP及独立代码Review均通过；等待M5负责人功能/视觉验收。
- **活跃计划**：P012 三端视觉、P013 小程序、P015 Gap Review、P016 Roadmap（详见「活跃计划」节）。
- **当前阻塞**：23.c无剩余M4本地验证阻塞；M5负责人功能/视觉验收待完成，后续PR CI/合并门禁尚未运行；B02批次收口决策；P013正式录屏；自然到期样本人工证据。
- **下一步**：按「下一步」节 1～6 条优先级执行。
- **接手**：新会话先读「接手提示」节与 `AGENTS.md`。

## 当前版本

物业 Agent V1 持续完善与商务推广阶段。M1—M7 已完成并归档，P009/P010/P011 已完成；P014 管理端 UI 升级已于 2026-10-03 归档；当前并行跟踪 P012 三端视觉收口、P013 小程序尾项和 P016 管理端 API 分批升级。比赛交付日 2026-09-05 已过。

## 当前里程碑

M1—M7 已完成并归档。P009-M8（Agent 治理、审计与运营看板）、P010-M10（UAT 问题修复）和 P011-M9（演示环境与 Agent 可观察性改进）已完成代码实现、自动回归和独立 Review，于 2026-09-21 归档至 `docs/plans/completed/`。下一次自然到期样本的人工复验、正式录屏和签字仍 Pending。

2026-09-21，项目负责人确认三端采用“可信智能运营（Calm Intelligence）”视觉方向：管理端为 AI 运营驾驶舱，业主端为温暖轻服务，维修端为现场任务工作台。P013 管理端迁移已于 2026-09-25 经负责人验收归档。业主/维修微信小程序的渠道需求、架构与认证边界已由 F001/ADR-016/System Design 确认，首期实现已合入 main；P012 继续负责业主/维修 H5 视觉迁移和三端收口。Design System v2.1.1 同时维护管理端原型局部规则与小程序移动基线。

## 当前负责人

- 项目、产品和技术负责人：李彬。
- 纵向业务功能负责人、核心 PR Review 和回归验证：曾旭辉。

## 已完成

- [x] P013（管理端可信智能运营前端迁移）：2026-09-25 完成 P013-UI-1～UI-7、P013-8a/b 与 P013-7。危险色对浅危险底为 5.88:1；Web 130/130、typecheck/build 通过、Lint 0 error/55 warnings。负责人接受既有真实 API 截图和视觉检查结果，并豁免修色后认证态重复截图及逐页复验；计划归档至 `docs/plans/completed/`。
- [x] P014（七页管理端原型排版改造）：2026-09-25 经负责人明确确认整体验收通过并收口。逐页 API 操作和本次 Web 门禁未单独留证，作为负责人接受的验收豁免；未实现的导入/导出、趋势和支付渠道能力留待后续需求/API 评审。
- [x] P014-UI-7 第一轮（管理端 15 菜单原型工程化）：15 路由、焦点/对比度、ROLE-001/003 可见边界、隔离库线下缴费、催缴暂停/恢复、失败任务接管与审计详情验收完成；当时 Web 131/131、typecheck/build 通过、Lint 0 error/55 条既有 warning。审批队列/Agent 暂停对象为空，外部 Runtime 重试和无输入的导入链路未执行且未声称通过；隔离库已删除。后续发现辅助区细节遗漏，已重新打开 UI-7。

- [x] 确认并激活三端“可信智能运营”视觉基线 v2.0.0：冻结品牌/AI/语义 Token、三端差异化布局、Agent 阶段与 L1/L2/L3 视觉语义、可访问性、Legacy 迁移和截图 Review 门禁；未修改现有前端代码，未提前确认小程序技术架构。
- [x] P008-M7（智能追缴与争议）：M7-0~M7-8 全部完成（2026-08-29~09-01），PR #33 已合入 main，P008 归档 completed/。collection 模块全量实现：Migration V21/V22（collection 四表 + 种子）、每日扫描 Worker、缴费承诺状态机、服务争议状态机、审批执行器、财务追缴 Agent Subgraph（10 节点）、Orchestrator COLLECTION 路由切换、M7-8 验收文档与前端页面。Phase 3-6b 修复全部完成（33 个提交）。Java 338/338 全绿（含 45 个 M7 新增）、Python 88/88 全绿（含 13 个 collection eval）。**M7 里程碑完成，PR #33 已合入 main。**
- [x] P007-M5（报修与审批）：M5-0~M5-8 全部完成（2026-08-26~29），PR #32 于 2026-08-30 合入 main，P007 归档 completed/。workorder、approval、超时提醒、前端三端页面、维修 Agent 四个工具端点与 Python 维修子图已完成；对抗 eval、安全矩阵和端到端链路通过。Java 287/287、前端 65/65、Python 67/67 全绿。**M5 里程碑完成。**
- [x] P005-M6（账单与缴费）：M6-1~M6-8 主链路完成（2026-08-22），PR #30 合入 main，P005 归档 completed/。收费标准、批量账单、线下缴费与分配、更正/取消、欠费与收缴率统计、业主字段级授权和四个页面交付。遗漏修复和本地验证完成（2026-08-23/24）。**M6 里程碑完成。**
- [x] P006-M4（Agent 运行时底座与客服 Agent）：M4 全部完成（2026-08-22/23），P006 归档 completed/。Agent Run 登记与 Dispatcher、Tool API 与 L1/L2/L3 门禁管线、AgentControl 与暂停/接管门禁收口、Model Gateway 完整能力与 tool_client、客服 Agent Subgraph 与 Orchestrator 顶层图、eval 首批与前端 Agent 状态、MiMo 真实联调与安全收口。Java 211 测试全绿、Python 37 测试全绿 + eval mock 39 用例全绿。eval live P/R = 0.692/0.667 未达标（如实记录，不降阈值），编造率 0.000 达标。**M4 里程碑完成。**
- [x] P004-M3-1~M3-6（M3 知识库与客服对话人工闭环，2026-08-20/21）：M3 全部完成——知识库管理（Migration V9、6 个契约操作、状态机 STATE-KB-001）、对话消息（Migration V10、7 个契约操作、keyword 三段并集、幂等三态、状态消息驱动）、接管控制与 AC-008 框架（STATE-CS-001 控制状态机、ConversationControlQueryService）、客服账单摘要与字段级授权（Migration V11、getCustomerServiceBillSummary 白名单裁剪）、安全隔离与回归收口（SecurityIsolationIntegrationTest 扩展、前端四页七类状态抽查、Nginx 全链路人工验证）、M3 人工验收与文档传播（US-003 人工链路、AC-031/AC-008 验收、FR-CS-001/002/008/009/010 矩阵行满足）。P004 归档 completed/。**M3 里程碑完成。**
- [x] P003-M2-1~M2-6（M2 身份与基础台账，2026-08-14/19）：M2 全部完成——identity 模块与内部账号认证（Migration V4、11 个认证/账号 API）、property 模块与基础台账（Migration V6、15 个台账 API）、importjob 模块与 Excel 导入（Migration V7、7 个契约操作、最小 Outbox/Worker 骨架）、业主账号与业主端入口（业主登录体系、ownerMe）、安全与隔离测试收口（Migration V8 唯一索引、SecurityIsolationIntegrationTest）、M2 人工验收与文档传播（US-001/US-002 完整链路、AC-001~005/AC-028 验收）。P003 归档 completed/。**M2 里程碑完成。**
- [x] 确认采用完整 V1 文档驱动体系。
- [x] 创建 P001 落地执行计划。
- [x] 初始化 Git 仓库，默认分支为 `main`。
- [x] 创建 `AGENTS.md` 和 `docs/PLANS.md` 治理规则。
- [x] 创建文档索引和当前状态框架。
- [x] 创建 Feature Spec、ExecPlan 和 Decision 模板。
- [x] 创建并验证项目级 `product-doc-driven-design` Skill。
- [x] 确认产品名称、交付日期、比赛与商务用途。
- [x] 确认采用前后端分离，具体技术栈延后到 System Design 评审。
- [x] 确认采用多租户逻辑底座，V1 单 Tenant 单小区。
- [x] 确认小米 `mimo-v2.5` 和 Web 产品形态。
- [x] 确认双人职责和 Git/PR 规则。
- [x] 完成里程碑 1 治理文档 Review。
- [x] 在 `AGENTS.md` 中加入 GitHub 成熟方案检索与复用规则，并保留许可证、安全、项目事实和技术门禁约束。
- [x] 精简 `AGENTS.md`，将固定前置加载改为最小入口加按需路由，并移除与索引、Skill 和 ExecPlan 重复的细则。
- [x] 完成 Agent 路由审计，为各类事实建立逐项权威来源映射，并增加跨类型任务和未知任务的兜底规则。
- [x] 确认采用 L1 自动执行、L2 人工审批、L3 人工处理的 Agent 风险分级，形成 `ADR-002` 并统一项目定位表述。
- [x] 确认直接用户、业务参与方式、痛点优先级、黄金场景、比赛成功结果和商业数字处理规则，Project Context 进入 Review。
- [x] Codex 受李彬委托代曾旭辉完成 Project Context 独立 Review；修正假设使用边界，确认无 Blocking 并转为 Active v1.0.0。
- [x] 确认业主入口、账单与缴费、报修验收、催缴、客服 Agent、角色权限、数据和容量八项 PRD 推荐方案。
- [x] 创建完整 V1 PRD Draft v0.1.0，建立角色、场景、功能、规则、NFR、验收和 Blocking 编号。
- [x] 确认并关闭 `BLK-PRD-001` 至 `BLK-PRD-008`，将结果传播到具体需求、业务规则和验收标准，V1 PRD 进入 Review v0.2.0。
- [x] 创建 GitHub 私有仓库 `LiBin-2580/property-agent`，配置 SSH `origin`；`zxh123456-source` 已接受邀请并获得 `write` 权限。
- [x] 建立仓库级 `.gitignore` 并完成敏感文件扫描，未发现真实密钥、Token、私钥或本地 `.env`。
- [x] 完成 V1 PRD 独立 Review，关闭财务领域 L2 审批权限冲突 `BLK-PRD-009`，将 PRD 转为 Active v1.0.0。
- [x] 完成 Product Design 与 Domain Model，确认工单终止、账单取消和 L2 审批生命周期规则，交叉校准后转为 Active v1.0.0。
- [x] 完成 System Design 独立 Review（opencode 受李彬委托代曾旭辉执行），未发现新增 Blocking，`docs/05-system-design.md` 转为 Active v1.0.0。
- [x] 创建 `docs/06-api-contract.yaml` Draft v0.1.0：123 个路径、140 个操作，覆盖管理端/维修端/业主端、后台任务管理入口与内部 Agent 工具/Runtime 契约；73 个 FR 全部显式引用，OpenAPI 3.1 规范校验通过；登记 `BLK-API-001` 至 `BLK-API-003` 与五项展示级假设。
- [x] 创建 `docs/07-ai-agent-spec.md` Draft v0.1.0：统一运行时策略与 L1/L2/L3 风险门禁、三个 Subgraph 规格（客服/维修/财务追缴）、Orchestrator 顶层路由与 US-010 黄金场景流转、工具权限总表、固定 eval 清单与效果指标、成本时延基线、模型/Prompt/Schema 版本管理；提出内部服务认证方案（HMAC + 时间戳 + Nonce）与催缴函草稿承载方案（DAY_30 提醒记录 `DRAFT_LETTER`）解决 `BLK-API-002/003`，登记 `BLK-AGT-001` 至 `BLK-AGT-005` 等待项目负责人确认。
- [x] 项目负责人确认 `BLK-AGT-002` 至 `BLK-AGT-005` 四项方案：服务间认证 HMAC 方案（创建并激活 `ADR-013`）、催缴函草稿承载方案、效果指标与成本时延基线、`send-reminder` 双入口语义；契约升级 v0.2.0 冻结 `serviceAuth` 描述与催缴函审批载荷（关闭 `BLK-API-002/003`，登记 x-resolved，OpenAPI 校验通过），AI Agent Spec 升级 Review v0.2.0。
- [x] 完成 AI Agent Spec 独立 Review（opencode 受李彬委托代曾旭辉执行），逐项校准 PRD、Domain Model、System Design、ADR-002/003/013 及 API Contract，未发现新增 Blocking；关闭 `BLK-AGT-001`，`docs/07-ai-agent-spec.md` 转为 Active v1.0.0。
- [x] 完成 API Contract 独立 Review（opencode 受李彬委托代曾旭辉执行），逐项校准 Active PRD、Domain Model、System Design、Agent Spec、ADR-002/003/013，确认权限、状态机、幂等、serviceAuth 全部一致，展示级假设 API-ASM-001~005 已确认；关闭 `BLK-API-001`，`docs/06-api-contract.yaml` 转为 Active v1.0.0。
- [x] 创建 `docs/08-quality-spec.md` Draft v0.1.0：建立 Definition of Done、测试层级与门禁、状态机/权限/Migration/Agent eval/异常降级测试责任、AC/NFR 到 TEST 的映射、人工验收流程与测试编号体系（TEST-IDN/IMP/KB/CS/WO/BILL/COL/AGT/SM/SEC/REL/PERF/CON/MIG/AGENT/E2E/UAT），登记 `BLK-QS-001` 至 `BLK-QS-003`。
- [x] 创建 `docs/traceability-matrix.md` Draft v0.1.0：73 个 `FR` 全部映射到 `BR`、`PAGE/FLOW`、`ENTITY/STATE`、`API`、`AGENT`、`AC`、`TEST`，并覆盖 10 个 `US` 与 14 个 `NFR`；全部“不适用”显式声明；登记 `BLK-TM-001` 至 `BLK-TM-003`（其中 `BLK-TM-002` 涉及三个无独立 AC 的 FR 处理方式，需项目负责人确认）。
- [x] 项目负责人确认 `BLK-TM-002`（2026-08-07）：`FR-WO-010`、`FR-OPS-004`、`FR-OPS-006` 采用人工验收与端到端抽查覆盖，不补充独立 AC。
- [x] Claude Code 受李彬委托代曾旭辉完成 Quality Spec 与 Traceability Matrix 独立 Review，未发现新增 Blocking；关闭 `BLK-QS-001`、`BLK-TM-001`、`BLK-TM-003`，矩阵 87 行状态更新为 `Ready`，两份文档转为 Active v1.0.0；里程碑 6 完成。
- [x] 创建 `docs/09-delivery-plan.md` Draft v0.1.0：把完整 V1 拆分为 M1—M9 纵向业务增量里程碑（工程底座、7 个业务增量、交付收尾），每里程碑含业务目标、前置依赖、范围、负责人、影响文件、API、Migration、交付物、自动检查、人工验收、回归范围与完成定义；登记 `BLK-DEL-001` 至 `BLK-DEL-003`。
- [x] 项目负责人确认（2026-08-07）：里程碑拆分、按业务纵向链路分工（李彬：基础与账单+催缴链路及 Agent 底座；曾旭辉：客服+报修链路）与 4 周排期；关闭 `BLK-DEL-002`，Delivery Plan 推进到 Review v0.2.0。
- [x] 完成 Delivery Plan 独立 Review（opencode 受李彬委托代曾旭辉执行）：73 FR/35 AC/10 US 全覆盖、状态机归属正确、API tag 与 TEST 编号引用有效、无 Blocking；修正 7 处一致性级问题，并同步修正 Quality Spec §19/§21 与 Traceability Matrix 两处源头编号（v1.0.1）；关闭 `BLK-DEL-001`，`docs/09-delivery-plan.md` 转为 Active v1.0.0。
- [x] 完成编码就绪评审（P001 里程碑 7）：稳定文档全部 Active、文档链接与编号唯一、追踪矩阵 87 行 `Ready`、页面/状态机/API/Agent 权限一致、无未关闭的阻塞级问题；仅剩实现门禁（`BLK-QS-002/003`、`BLK-DEL-003`）由 M1/P002 关闭。
- [x] 创建首个实现 ExecPlan `docs/plans/active/P002-m1-engineering-foundation.md`（M1 工程底座）：目录骨架、Docker Compose、Flyway 基线与 RLS 框架、三服务骨架、统一验证命令、CI、浏览器兼容性与性能基准冻结、serviceAuth 与 Model Gateway 最小验证；P002-M1-1 至 P002-M1-6 六个步骤。
- [x] 完成 P002-M1-1（仓库骨架与本地环境，2026-08-10）：按 System Design §5.1 建立 monorepo 目录骨架并补充 `.gitignore`；`infra/compose` 编排 PostgreSQL 18.4（property_app + agent_runtime 双库）、MinIO（RELEASE.2025-09-07，Docker Hub 社区版最后可用 tag）、Nginx（1.30.4-alpine，TLS 占位）三服务，`docker compose up` 全部 healthy；`scripts/start-local.ps1/sh` 一键启动脚本（90 秒健康检查超时，PowerShell 验证通过，Bash 待 CI）与 `.env.example` 本地变量就绪；发现并修复 nginx 健康检查两个问题（缺 healthcheck、localhost IPv6 解析）。
- [x] 完成 P002-M1-2（Java 后端骨架与数据库基线，2026-08-10）：`apps/server` 初始化（Spring Boot 4.1.0、Java 17、Maven Wrapper 锁定 3.9.9、Spring Modulith 13 模块注册、MyBatis-Plus 3.5.17、Argon2id、CSRF、Problem Details、健康检查白名单）；Flyway 基线 V1~V3（三角色与授权、Session 表、Tenant/Community 种子 + FORCE RLS）在 Testcontainers 空库与真实库均迁移成功；`TEST-MIG-001/004`（空库升级、RLS 不可绕过、agent_role 不可连接业务库）与 Modulith 结构验证全绿，`clean verify` 打包成功；真实库手工验证（未设上下文 0 行、设上下文见种子、agent_role 拒绝连接）通过；`.env.example` 补充应用/迁移角色变量；pg-init 改为创建三角色并将库 Owner 交给 migration_role（解决 `permission denied for schema public` 与缺 CREATEROLE 两个真实库问题）。
- [x] 完成 P002-M1-3（Web 前端骨架与生成 Client，2026-08-10）：根 npm workspaces + `.gitattributes`；`apps/web`（Vue 3.5.41 + Vite 7.3.6 + vue-router 4.6.4 + pinia 4.0.2 + Element Plus 2.14.4 按需引入，TS 5.9.3 严格模式 + ESLint 10 门禁）三端懒加载分区骨架与登录占位页，`vue-tsc`/ESLint/build 全绿，dev server 四路径 200；`packages/api-client` 用 @hey-api/openapi-ts 0.99.0 从 `docs/06-api-contract.yaml` 全量生成 16 文件（types/sdk/client，产物入 Git），`check:client` 落地 TEST-CON-002（正例 exit=0、契约变更反例 exit=1）。
- [x] 完成 P002-M1-4（Agent Runtime 骨架与 serviceAuth，2026-08-11）：`agent-runtime` 初始化（Python 3.13.12 + FastAPI + LangGraph 1.2.10 空图 + Model Gateway 最小客户端，uv 管理，ruff/mypy strict/pytest 全绿 21 个）；`serviceAuth` 契约两端落地（Python signing/verifier/nonce_store/audit 与 Java HmacServiceAuthFilter/NonceStore/双密钥注入，时间窗 ±5 分钟、Nonce 去重 ≥10 分钟、失败统一 401 code=UNAUTHENTICATED + 审计日志），TEST-CON-004 两端自动化通过（Python 11 个 + Java 9 个），跨服务手工冒烟通过（无头 401、Python 签名客户端 → Java 200、错误密钥 401、审计日志含 service_auth_rejected 且无密钥泄露）；Python 版本采用 3.13.12（uv standalone 最高支持，ADR-004 的 3.13.14 待 M1-6 冻结记录同步修订）。
- [x] 完成 P002-M1-5（统一验证命令与 CI，2026-08-12）：`scripts/verify.mjs` 跨平台单一验证入口（fail-fast，前端类型/Lint/构建/测试 + TEST-CON-001/002 + Java mvnw verify + Python ruff/mypy/pytest；`--security` 走 osv-scanner 锁 v2.5.0 + gitleaks 锁 v8.30.1）并冻结到 `package.json`（verify/verify:security/check:openapi）与 README；`.github/workflows/ci.yml` 按 Quality Spec §18 编排（verify/security 独立 job，统一引用 verify 命令，push main/PR 触发，任一阻塞失败阻止合并）；`docs/06-api-contract.yaml` 升级 v1.0.1（nullable 改 OpenAPI 3.1 type 数组、reset-password 补 4XX、YAML 缩进），生成 Client 同步更新（TEST-CON-002 通过）；修复 js-yaml 4.2.0 高危漏洞（GHSA-52cp-r559-cp3m/GHSA-5p4m-2wfm-xmqj，overrides 强制 4.3.1）；`.gitleaks.toml` 白名单仅含 6 个本地占位/测试假密钥；本地 `npm run verify` 全绿（前端 4 项、契约 2 项、Java 14 测试含 Testcontainers、ruff/mypy/pytest 21 个），`verify:security` 全绿（312 包无漏洞、19 提交无密钥）。CI 首个构建绿色待 PR 推送后确认。
- [x] 完成 P002-M1-6（冻结记录与里程碑验收，2026-08-12）：Quality Spec v1.1.0 冻结浏览器兼容性版本（Chrome/Edge 最新稳定版及上一稳定版，Chromium 151/150 基线）与性能测试工具/数据集基准（Grafana k6，数据集 500 户/1000 联系人/20 账号，阈值 P95≤1s/可见≤2s/Agent 10s），关闭 `BLK-QS-002/003`；Agent Runtime Python 版本 3.13.12 全仓库同步（ADR-003/004、System Design、AI Agent Spec、00-index、README、P002 正文）；新增 Model Gateway 真实 HTTP mock 网关连通测试（验证级别 mock，Python 23 用例全绿，真实密钥延后 M4）；System Design §17 统一验证命令回填、ADR-007/009/011 精确版本锁定回填、README/CURRENT/Delivery Plan/00-index 校准，SecurityContext 决策（A 方案：filter 验签后写认证）登记 P002 §13；M1 人工验收 A—D 全部通过（三服务健康检查、Nginx 同源代理四路径 200、Flyway V1~V3 + RLS 生效、serviceAuth 无签名 401/合法 200/错误密钥 401 且审计含 service_auth_rejected）；`npm run verify` 全绿；P001 归档到 `docs/plans/completed/`。M1 工程底座里程碑完成。CI 首个构建绿色待 PR 推送后确认。

## 进行中

- P016 B04（客服会话与知识库）：D01～D36 已按批准范围传播至对应 Active 文档与主/子 Spec。07.b 统计 API、ROLE-002 全客服域可见范围及 PAUSED overlay 筛选已冻结进 OpenAPI v1.1.41（当前契约 v1.1.42）；暂停筛选按客服 Agent/Owner/Conversation 任一适用 AgentControl scope 的有效事实，列表/详情会话项保留底层 `controlState` 并返回 `agentPaused`，统计使用同一筛选谓词。原 ROLE-002/PAUSED 语义冲突已由 D25/D26 关闭。Phase 1 定向 Java 57/57、Web 12/12 通过并经负责人于 2026-10-07 验收；D15 Nginx 脱敏配置和 query 探针日志样例已在锁定镜像验证。M2 技术方向 Review 有条件通过；负责人已确认 TEST-PERF-001 的测试用合成基准（2,000 Conversation/20,000 Message、目标 cohort 500、比例分母及 AgentControl 重叠），Quality §15 已同步，并通过 ADR-021 批准 07.b 专用只读组合 Mapper 例外。编码前查询形状与 SQL/EXPLAIN、事务/RLS/`asOf` 证据已于 2026-10-07 取证审查通过（evidence/P016-B04-07b-evidence.md）；k6 P95≤1 秒移至获授权实施后的 M5。07.b 契约/Spec Review、B04 正式 Review、Phase 1 负责人验收与完整 Coding Readiness 已于 2026-10-07 经负责人拍板通过；同日授权 Phase 2 编码后 M4/M5 于 2026-10-08 完成（k6 五场景 P95 27.73～43.55ms、真实 HTTP 七场景、独立 Review 14/15 修复、全量 verify 923/923）；负责人豁免 M6 页面视觉验收（真实 HTTP 证据替代，豁免如实记录），**07.b 已收口归档**。遗留：escapeLike 四处重复收敛（登记技术债）、新增 UI 渲染未经人眼核验（发现可重开）。11.b 已于 2026-10-09 完成 Phase 3 实施、Review 修复与负责人视觉/功能验收并归档；热门 operation/命中率/遥测/回填保持 Deferred。其他Candidate门槛：21.b 已批准可信演示版不集成扫描，2026-10-11 完成技术 PoC（17 用例：解析限制/强杀/堆上限/ZIP 双限/崩溃残留实测）并冻结实施设计——PDFBox 3.0.8 + POI 5.4.0、子进程隔离参数、`knowledge_import_credential` + `knowledge_article_source` 两张表、OpenAPI v1.1.45 上传契约（System Design §11.3 定稿）；M0～M5 已完成并通过（含 verify:security）；M5 隔离业务演示闭环完成，负责人已确认功能/视觉验收 PASS（2026-10-12）；23.c 幂等作用域到唯一存储键映射、人工公开建单端口与工单来源载体。**23.b 已完成并归档（2026-10-10）**：负责人基于 Child v0.4.0、Design Review v0.4.0、ExecPlan 与 B04-D07/D08/D20/D30～D36 确认独立 Review=Pass、Design Ready/Coding Ready=Yes；M1～M5 全部完成，仅限 23.b。D33=小程序文案、D34=customerservice 快照清理、D35=在线数据库目标边界/可信双域上下文（编号勘误不改语义）。D22/D23 暂缓不阻断其他统计；24 小时保留期统一。C1～C12/I1～I5/R1～R6 真实 PostgreSQL 专项通过；M4 完成全量门禁、隔离真实 HTTP、跨域 RLS、默认 60 秒调度墙钟目标与独立 Review（含单社区清理边界复核 PASS）；M5 负责人功能与视觉验收 PASS；PR #56 已合入 main（merge `3932957`）并归档；21.b M4 PASS（含 verify:security）；M5 隔离业务演示完成，负责人已确认功能/视觉验收 PASS（2026-10-12）；23.c已获负责人授权，M1～M4本地验证PASS，M5待负责人验收。

- P014-UI-7 / UI-12 管理端 15 菜单：**已于 2026-10-03 由负责人确认收口归档**；功能复核暴露的 32 项能力缺口移交 P015/P016，未执行项如实记录。P015 已完成 P014-API-01～32 第二轮源码、契约、Client、前端及 Active 需求静态复核，负责人于 2026-09-28 确认 Gap Review 通过；源码核查不代表端点运行时验证。P016 B01 Phase 1–5 已完成并于 2026-09-29 关闭；13.b 延期且不计交付；22.a 自动化验证通过，完整写路径浏览器 E2E 和统计接口最新后端复验仍是负责人接受的既有遗留（负责人 2026-09-29 指示不做浏览器视觉验收）。22.b 同步方案 20 项 Testcontainers P95=3232ms 超门槛的实现事实保留，已按批准方案改为异步受理。负责人于 2026-09-29 确认异步 Worker、RUNNING 长期保留/完成后 24 小时清理、FailedTask correlationId 恢复、不设完成 SLA，接受 ADR-018 reason 暂存规则，并批准 ADR-019：仅批量派单可在自动上限后通过既有 Retry 最多提交 3 次，其他任务策略不变。Phase 5.5 验收于 2026-09-29 完成：RLS 跨租户/社区、租约过期重领与部分提交后中断恢复、24 小时清理边界与 FailedTask 长期保留、L2/L3 风险竞态均通过自动化用例（`WorkOrderIntegrationTest` 全类 40/40）；真实进程登录态端到端在一次性隔离库验证 202 → COMPLETED、逐项成功、无重复派单、审计关联与 payload 清理，隔离环境已清理，常驻演示库未写入。全量 `clean verify` 曾报 workorder↔workflow 模块环（`C03-BLK-MODULITH-001`），负责人批准方案 Z：`workorder.api` 新增 `BatchAssignmentTaskPort`（入队、清理，workflow 实现）与 `BatchAssignmentExecutionPort`（状态/续跑，workorder 实现），批量 TaskHandler 归入 `workflow`，依赖恢复 workflow → workorder.api 单向并同步 System Design §7.3（v1.1.9）；Modulith 结构验证与全量门禁通过。P015 C / Not Ready 保留为 Gap Review 快照。
- P016 B02（身份、账号与运营审计）：**Phase 1–6 已完成；C03/C04/C06/C07/C09/C10 均经负责人验收关闭并完成自动化验证。**C01/C02 已交付；C08 当前 Deferred。C10 已通过 TEST-OPS-005、负责人功能/视觉验收并归档。Phase 7 C05 已完成实施及作者记录的自动验证，负责人于 2026-10-03 确认视觉验收通过并指示收口归档；独立实现 Review 的三条遗留（409 保留输入、读拒绝审计口径、If-Match 优先级）已于 2026-10-03 修复并重跑门禁（后端全量 877/877，0 failure/error/skip；前端定向 12/12、typecheck/lint/build 通过）。**2026-10-04 隔离环境真实 HTTP 验证完成并正式关闭 C05**：JDK 17 启动真实 JAR（877/877 产物）连接一次性克隆库，C05 七个 operation 的 38 项场景全部符合 Active 契约与 BR-033；隔离环境已清理，常驻演示库零写入，证据摘要见 `evidence/P016-B02-C05-evidence.md`。负责人视觉验收已通过，功能页面验收未单独记录。B02 整体仍保持打开，待批次收口决策。
- P016 B03（社区台账、联系人与 Excel 导入）：**Batch 状态：已关闭（2026-10-07）。** 10.b 与 10.c 已完成实施、自动验证及负责人隔离环境功能/视觉验收；独立分页缺陷也已修复并归档。阶段证据分别见 `evidence/P016-B03-10b-evidence.md`、`evidence/P016-B03-10c-evidence.md`。04.b 窄范围"台账最近编辑时间"已交付（契约 `GET /api/v1/community/last-edit`/`getCommunityLastEdit`，隔离环境验收 TEST-UAT-004 完整通过）。批次关闭时遗留登记的 API 韧性父任务已于 2026-10-08 完成：Child 01 的 Filter/MVC 503 Problem Details、OpenAPI/Client 传播与真实 HTTP 故障恢复验证完成；Child 02 页面 15 秒单请求超时及负责人功能/视觉验收通过，父任务及两个 Child Spec 已归档。**负责人已单独授权编码，实施于 2026-10-07 完成并经一轮代码核查退回修正（no-op 响应版本同步、并发验证去 RLS 假阳性、补跨 Tenant 负向断言、新增服务层测试 4 项）：Java 全量 902/902（890 基线 + 新增 12）、Web 定向 4/4 与全量 253/254（唯一失败为既有 P012 旧 Token 断言）、typecheck/lint/build 通过；同日负责人委托 agent 完成隔离环境真实 HTTP 验证（步骤 1/2/3/5 通过；停库约 60 秒服务端返回真实 500、错误体为 Tomcat HTML 非 Problem Details——全局异常处理缺口已登记 API 韧性任务 `tasks/completed/P016-API-RES-api-resilience.md`）并于浏览器手动确认页面通过（不可用态/重试/恢复显示），TEST-UAT-004 完整通过，**04.b 已计交付**。**05.b/18/19.b 继续 Deferred、不计交付（Spec 留 `tasks/` 根目录作为重启入口）；**B03 批次已关闭归档**：主 Spec 与 04.b Spec 移 `tasks/completed/`，04.b ExecPlan 移 `docs/plans/completed/P016-B03-04b-ledger-last-edit.md`；P015 Not Ready 分类保留为历史快照。
- P013 业主/维修小程序（历史实施标签 P012）：首期已合入 main（PR #43），PR #49 的 Review 补证已完成；用户已确认正式录屏延期。Vitest 已升级 4.1.11 并移除两条例外；PR #50 已经李彬 Review 并合入，两个 CI 通过；ADR-017 当前为 Active v1.1.1。小程序复用既有 API，不改变服务端业务权限；原业主/维修 Web 保留回退入口。
- P012（三端可信智能运营视觉迁移）：**Active v1.2.1，待负责人确认移动端与三端收口边界**。已审计全局 Token、Element Plus 主题、字体依赖、37 个 Vue 文件和编码规范残留；管理端 P014 使用 Design System §6.1 局部原型蓝规则，业主/维修共享靛蓝不变。P012-UI-8/9 的未确认 Spec 已按负责人指示归档；登录与业主/维修 H5 未实施、未验收，后续是否新建任务待边界确认。

## 下一步

P016 B04 与 B03 可并行推进文档工作；07.b 统计契约及 D25/D26 已传播至 OpenAPI v1.1.41，D15 Nginx 脱敏配置及 query 探针日志样例已验证。M2 技术方向 Review 有条件通过；07.b 测试用合成负载已由负责人确认并同步 Quality §15，跨模块查询边界已按 ADR-021 批准。编码前证据已全部完成并审查通过（evidence/P016-B04-07b-evidence.md）；k6 P95≤1 秒属于 M5 验收。07.b 已于 2026-10-08 收口归档（Phase 2 编码授权后 M4 实施、M5 独立实现 Review 与 k6 P95、真实 HTTP 验证完成，M6 负责人豁免页面视觉验收）。21.b M2/M3 PASS、M4 PASS（含 verify:security）；M5 隔离业务演示闭环已完成，负责人已确认功能/视觉验收 PASS（2026-10-12）。23.b 已于 2026-10-10 完成 M4/M5（M4 完整门禁与独立 Review PASS、M5 负责人功能/视觉验收 PASS），PR #56 已合入 main 并完成归档；23.c M1～M4本地验证通过，下一步为M5负责人验收和PR CI；未授权提交/推送/合并。

1. **P016 B02 遗留收口：** C05 子项已于 2026-10-04 经独立 Review 正式关闭：三条 Review 遗留已修复、后端全量 877/877、隔离环境真实 HTTP 验证 38 项通过；负责人视觉验收已通过，功能页面验收未单独记录。B02 整体仍打开，批次收口另行决策。
2. **P016 B03 后续状态：** 批次已于 2026-10-07 关闭归档：10.b、10.c、04.b 均完成实施、自动验证与负责人隔离环境验收并计交付；05.b/18/19.b Deferred、不计交付（Spec 留根目录）。10.c Child Spec 与 ExecPlan 已归档，证据见 `evidence/P016-B03-10c-evidence.md`。04.b Spec Review、Design Ready、Coding Ready 均已通过；`GET /api/v1/community/last-edit` / `getCommunityLastEdit` 已按现有契约惯例同步至 OpenAPI、Client、Quality 和 Traceability。**04.b 已完成收口并计交付（TEST-UAT-004 完整通过），随批次关闭归档。**B03 批次剩余 05.b/18/19.b Deferred、不计交付；批次整体关闭（含 Spec 归档）待负责人决策。
3. **P012 移动端与三端收口**：负责人已指示归档未确认的 UI-8/9 Spec；相关登录和业主/维修 H5 清理未实施、未验收。确认是否建立新任务或调整最终收口边界后，再安排迁移与 Legacy 清零。
4. **P013 小程序**：PR #50 已由李彬确认并合入，两个 CI 成功，ADR-017 已激活。正式录屏继续按用户决定延期，恢复时补齐七段 MP4 元数据/索引并运行适用最终门禁。三项包级例外及一项漏洞 ID 例外按 2026-10-31/正式发布门禁清理。
5. **人工证据**：下一次自然到期样本缴清后，在管理端确认唯一 WORK_ITEM_COMPLETED / PENDING → DONE；补正式录屏索引和负责人签字，不用自动化结果代替人工结论。
6. **M9 性能与比赛交付**：人工证据完成后，启动容量、性能、eval、恢复演练和比赛交付包。

## P016-B04 11.b 知识搜索（2026-10-09 已收口）

**11.b 已完成交付并归档**：B01～03设计批准→传播→Spec Review PASS→M0技术收口→Coding Readiness READY→M1～M5实施→独立Review两缺陷修复（DEFECT-01旧结果残留、DEFECT-02未分类占位误筛选）→负责人手工页面视觉/功能验收通过（2026-10-09）。交付内容：管理列表keyword（字面转义）/category精确/status组合搜索、双域RLS同快照稳定分页、固定安全400与日志脱敏、001热门分析unavailable（排行分析Deferred不展示假数据）。验证：Java 948/948 BUILD SUCCESS、Web 281/281、真实HTTP 23/23+角色6/6、500/503与双日志零泄露、两档完整时长P95最大569.84ms<1s全达标。热门operation/命中率/遥测/历史回填Deferred（原需求未实现）；Agent searchPublished反斜杠技术债保留。ExecPlan与Child Spec已归档（docs/plans/completed/P016-B04-11b-knowledge-search.md、tasks/completed/），证据见evidence/与docs/reviews/P016-B04-11b-review-fixes-evidence.md，CHANGELOG v1.20.0计交付。

## 当前阻塞

- **23.c本轮最新门禁**：D1～D5已批准并传播，Coding Ready=是且负责人已授权实施；M1～M3完成。M4全量 `npm run verify`、`npm run verify:security`、最新JAR隔离HTTP、真实PostgreSQL回归及独立代码Review均通过；M5负责人功能/视觉验收待进行，PR CI/合并门禁尚未运行。证据见现有Child §4.3、P016 B04 Phase6及docs/reviews/P016-B04-23c-review-preparation.md。

- **2026-10-12 23.c M4门禁状态**：Java全量1026/1026、Python 130/130、Web/小程序全量验证、隔离JAR HTTP和独立代码Review均通过；真实PostgreSQL定向并发/权限/回滚与Migration/清理测试通过。本机临时目录中的OSV Scanner 2.5.0、Gitleaks 8.30.1已通过正式 `npm run verify:security`；M4本地门禁通过。M5负责人功能/视觉验收仍待完成，PR CI/合并门禁尚未运行。

- **P016 B04 Coding Readiness（07.b 已 Ready；23.b 已授权实施；21.b M4 PASS（含 verify:security）、M5 隔离演示及负责人功能/视觉验收 PASS（2026-10-12）；23.c 已获编码授权，M1～M4本地门禁通过，M5待负责人验收）：** D14～D26 已按负责人指示确认并传播；D21 为上海 `statDate` cohort 与跨日首响回填，D22 暂缓 Intent 主题且单项 unavailable，D23 暂缓命中率且不新增检索遥测（热门统计须证实来源覆盖），D24 固定 D18 的 B01 规范化四字段和原始请求指纹；D25/D26 已明确 ROLE-002 客服域全量范围与 AgentControl PAUSED overlay 筛选。07.b 契约已冻结进 OpenAPI v1.1.41；此前发现的角色范围/PAUSED 冲突已关闭；D15 Nginx 脱敏配置与 query 探针样例验证已通过。M2 技术方向 Review 有条件通过；负责人已确认 TEST-PERF-001 的测试用合成基准（2,000/20,000、目标 cohort 500、比例分母与 scope 重叠），并通过 ADR-021 批准专用只读组合查询边界。现有逐项 Service/ID 列表端口无法将 pause/keyword 谓词下推至全量数据库聚合；ADR-021 允许 07.b 专用参数化只读 Mapper。07.b 编码前查询形状与 SQL/EXPLAIN、事务/RLS/`asOf` 证据已完成（evidence/P016-B04-07b-evidence.md）；B04 正式 Review、Phase 1 负责人验收与完整 Coding Readiness 已于 2026-10-07 经负责人拍板通过。k6 P95≤1 秒属于获授权实施后的 M5。D22 暂缓不要求补 Intent 写入。11.b 已于 2026-10-09 收口交付并归档（B01～03设计→M0技术收口→M1～M5实施→Review两缺陷修复→负责人视觉/功能验收通过）；热门operation/命中率/遥测/回填Deferred。其余门槛：21.b 已于 2026-10-11 完成实施前收口——最小 PoC（隔离目录 `temp/poc-21b/`，17 用例两轮一致）实测解析限制/强杀/堆上限/ZIP 双限/崩溃残留，冻结 PDFBox 3.0.8 + commons-logging 1.3.5 + POI 5.4.0、子进程参数（-Xmx192m/96m、8 秒解析墙钟、15 秒总预算、200 页/10 万字符/1 MiB 输出、DOCX 膨胀比 0.01/条目 8 MiB）、`knowledge_import_credential`+`knowledge_article_source` 两张表、claim/完成/补偿事务边界（复用通用幂等表与单表方案已否决），OpenAPI v1.1.43 冻结 `POST /knowledge/documents/import`；Design Ready=是、Coding Ready=是；M0～M4 完成并 PASS（含 verify:security）；M5 演示闭环完成待负责人功能/视觉验收；23.c 幂等语义域安全映射到 `(tenant_id,key)`、人工公开建单端口、来源载体与事务设计。23.b 已于 2026-10-09 完成设计门槛闭合（D30～D36 批准、二轮 Review 通过、六维/Coding Readiness 全过、FR-CS-014 转 Ready、BLK-TM-B04-004 关闭）；**Design Ready=是、Coding Ready=是、负责人 Review=Pass，已正式授权仅 23.b**；M1～M5 已全部完成（Web/小程序定向与真实 PostgreSQL 定向套件 65/65，M4 全量门禁、真实 HTTP/RLS、默认调度墙钟 SLA 与独立 Review PASS，M5 负责人功能/视觉验收 PASS）。幂等保留期统一 24 小时。定向 Java 57/57、Web 12/12 已通过并经负责人验收；07.b 已收口归档（M5 全量 923/923 + k6 P95 全过 + M6 豁免视觉验收）；11.b 已收口归档；21.b M5 隔离业务演示完成、待负责人功能/视觉验收；23.c已获负责人授权；M1～M3 PASS，M4全量验证/HTTP/独立Review/verify:security PASS；M5待负责人验收。详见 PRD §16.1、B04 主 Spec Review 报告及 P016 Roadmap B04。

- `BLK-DEL-003`（实现门禁）：M2 部分已关闭（2026-08-19），M3 部分已关闭（2026-08-20），M4 部分已关闭（2026-08-23），M5 部分已关闭（2026-08-26），M6 部分已关闭（2026-08-22），M7 部分随 P008 执行关闭；无未关闭阻塞。
- `BLK-SYS-007`（真实 MiMo 联调）：**部分关闭（2026-08-23）**——网关连通成功 + 编造率 0 + 错误路径验证通过；P/R 未达标如实记录（精确率 0.692/召回率 0.667 < 0.90），不降阈值。图片多模态验证留 M9。
- 无可靠来源的行业数字已排除出项目事实；效率和收益数字仅作为试点假设，不进入 V1 硬性验收。
- **P016 B01 Phase 5 实施门禁：已解除（2026-09-29）。** 同步 20 项 P95=3232ms 超门槛的实现事实保留，异步受理方案已完成功能验收：3 次边界、并发原子性、授权/审计、attempts 约束、RLS、中断恢复与 24 小时清理均有自动化证据；真实会话登录态端到端通过。
- **`C03-BLK-MODULITH-001`（已解决，2026-09-29）：** 全量 `clean verify` 曾报 Modulith 结构验证失败——`Cycle detected: Slice workflow -> Slice workorder -> Slice workflow`。按负责人批准的方案 Z：`workorder.api` 新增 `BatchAssignmentTaskPort`（入队、payload 清理，workflow 实现）与 `BatchAssignmentExecutionPort`（批次状态、续跑，workorder 实现），批量 TaskHandler 归 `workflow` 模块；依赖恢复 workflow → workorder.api 单向，System Design §7.3 与修订记录同步（v1.1.9）。`ModulithStructureTest` 与全量门禁通过。
- **P016 B02 状态：** `C01-BLK-001` 已解决；C03/C04/C06/C07/C09/C10 已验收关闭，C08 Deferred。C05 已于 2026-10-04 完成独立 Review 并正式关闭：三条实现 Review 遗留已修复并重跑门禁（后端全量 877/877），隔离环境真实 HTTP 验证 38 项全部通过（JDK 17 + 一次性克隆库，隔离环境已清理）。负责人视觉验收通过，功能页面验收未单独记录；B02 整体保持打开。
- `BLK-P012-001/002/003` 均已于 2026-09-20 关闭；核心实现无未关闭 Blocking，但 P013 交付证据仍未完成，计划不能归档。
- P013 交付阻塞：用户已确认 P012-6b 录屏延期；2026-10-03 李彬已在 PR #49 Conversation 明确确认 Review 通过，Review 补证完成。七段正式微信 MP4 及元数据恢复并复核前，P013 不归档。
- P013 安全状态：PR #50 两个 CI 成功，李彬已确认并合入 `1d85043`；ADR-017 为 `Active v1.1.1`。全部漏洞例外仍于 2026-10-31 到期，且正式发布前必须清零。

## 活跃计划

- `docs/plans/completed/P001-full-project-documentation-system.md`（已完成并归档，2026-08-12）
- `docs/plans/completed/P002-m1-engineering-foundation.md`（已完成并归档，2026-08-13；M1 工程底座交付）
- `docs/plans/completed/P003-m2-identity-and-ledger.md`（已完成并归档，2026-08-19；M2 身份与基础台账交付，验收通过）
- `docs/plans/completed/P004-m3-knowledge-and-customer-service.md`（已完成并归档，2026-08-21；M3 知识库与客服对话人工闭环交付，验收通过）
- `docs/plans/completed/P005-m6-billing-and-payments.md`（已完成并归档，2026-08-31；M6 账单与缴费交付，PR #30 合入 main）
- `docs/plans/completed/P006-m4-agent-runtime-and-customer-service-agent.md`（已完成并归档，2026-08-31；M4 Agent 运行时底座与客服 Agent 交付，M4 里程碑完成）
- `docs/plans/completed/P007-m5-workorder-and-approval.md`（已完成并归档，2026-08-31；M5 报修工单闭环与 L2 审批交付，PR #32 合入 main）
- `docs/plans/completed/P008-m7-collection-and-disputes.md`（已完成并归档，2026-09-01；M7 智能追缴交付，含 create-work-order 接线，PR #33 合入 main）
- `docs/plans/completed/P009-m8-agent-governance-audit-and-operations.md`（已完成并归档，2026-09-21；M8 Agent 治理、审计与运营看板交付，UAT follow-up Review Approved）
- `docs/plans/completed/P010-m10-uat-issue-fixes.md`（已完成并归档，2026-09-21；M10 UAT 问题修复交付，P010-01～15 Review Approved；追踪表已按负责人指示归档，真实样本/录屏/签字仍 Pending）
- `docs/plans/completed/P011-m9-demo-experience-improvements.md`（已完成并归档，2026-09-21；M9 演示环境与 Agent 可观察性改进交付，Independent Review Approved）
- `docs/plans/completed/P016-B02-C04-audit-statistics-implementation.md`（2026-10-02 归档；C04 负责人验收通过）
- `docs/plans/active/P012-trusted-ai-visual-system-migration.md`（Active v1.2.1；UI-8/9 未确认 Spec 已归档，移动端实现未完成，最终边界待确认）
- `docs/plans/completed/P013-admin-trusted-ai-frontend-migration.md`（2026-09-25 归档；P013-UI-1～UI-7、P013-8a/b 与 P013-7 均验收完成）
- `docs/plans/active/P013-owner-repair-miniapp.md`（Active v1.10.11；PR #50 Review/合并与两个 CI 已收口，ADR-017 已激活；正式微信录屏继续延期）
- `docs/plans/completed/P014-admin-prototype-layout-refinement.md`（Archived v2.3.0；管理端七页返工与 15 菜单视觉验收完成，功能复核缺口移交 P015/P016，2026-10-03 归档）
- `docs/plans/active/P015-admin-api-gap-review.md`（Active v1.2.3；P014-API-01～32 第二轮现状复核已通过；A 项后续逐个建任务 Spec，B/C 项先补 Active 产品事实）
- `docs/plans/active/P016-admin-api-implementation-roadmap.md`（Active v0.9.84；B01 已关闭；B02 状态见 Batch；B03 已关闭（2026-10-07）：10.b/10.c/04.b 已交付验收，05.b/18/19.b Deferred；API 韧性父任务已于 2026-10-08 完成并归档；B04-D01～D36 按批准范围传播，07.b、11.b、23.b 均已收口归档（23.b 2026-10-10，PR #56）；21.b M2/M3/M4 PASS（含 verify:security），M5 隔离演示及负责人功能/视觉验收 PASS（2026-10-12），23.c已获负责人授权；M1～M3 PASS，M1～M4本地门禁PASS、M5待负责人验收；Intent/命中率按批准范围暂缓；ADR-020 已确认请求期缓冲边界）
- `docs/plans/active/P016-B04-21b-knowledge-document-import.md`（Active v0.9.0；21.b M0～M5 PASS，负责人功能/视觉验收已完成）
- `docs/plans/completed/P016-B03-04b-ledger-last-edit.md`（Archived v0.1.5；04.b 已交付并经隔离环境验收，随 B03 关闭归档）
- `docs/plans/completed/P016-B04-11b-knowledge-search.md`（Archived v1.0.0；11.b 已于 2026-10-09 收口归档：M1～M5 实施、Review 两缺陷修复、负责人手工页面视觉/功能验收通过；证据 evidence/P016-B04-11b-m0/m1/m2/m3/m5 与 docs/reviews/P016-B04-11b-review-fixes-evidence.md；遗留 Agent searchPublished 反斜杠技术债）
- `docs/plans/completed/P016-B04-23b-staff-create-conversation.md`（Archived v1.0.0，2026-10-10 归档；M1～M5 全部完成——M4 完整门禁+独立 Review PASS、M5 负责人功能/视觉验收 PASS，PR #56 已合入 main（merge `3932957`/提交 `cdc0501`）；无 Migration，21.b/23.c 门槛不变）
- `docs/plans/completed/P016-B04-07b-conversation-statistics.md`（Archived v1.0.0；07.b 已于 2026-10-08 收口归档：M4 实施、M5 独立 Review 14/15 修复与 k6 P95 27.73～43.55ms、真实 HTTP 七场景验证完成，M6 负责人豁免页面视觉验收（HTTP 证据替代、豁免如实记录）；遗留 escapeLike 四处重复收敛技术债）
- `docs/plans/completed/P016-B03-10b-import-history.md`（Archived v0.5.0；实施、自动验证及负责人隔离环境验收完成）
- `tasks/completed/P016-B03-community-ledger-contact-import.md` 与 `tasks/completed/P016-B03-04b-ledger-occupancy-and-updates.md`（B03 主 Spec 与 04.b Child Spec，随批次关闭归档；05.b/18/19.b Deferred 件留 `tasks/` 根目录）
- `docs/plans/completed/P016-B03-10c-import-mapping-preview.md`（Archived v0.5.0；实施、自动验证及负责人隔离环境功能/视觉验收完成，2026-10-04 归档）
- `docs/plans/completed/P016-B02-C05-audit-exception-lifecycle.md`（Archived v0.5.0；C05 实施完成、负责人视觉验收通过；三条 Review 遗留已修复并重跑门禁；2026-10-04 隔离环境真实 HTTP 验证 38 项通过）
- `docs/plans/completed/P016-B02-C10-audit-export-implementation.md`（Archived v0.5.0；C10 实施、TEST-OPS-005 自动化验证与负责人功能/视觉验收完成，2026-10-03 归档）
- `docs/plans/completed/P016-B02-C09-owner-notification-implementation.md`（Archived v0.3.0；V28、Java/Web 与定向回归完成；2026-10-03 负责人功能/视觉验收通过）
- `docs/plans/completed/P016-B02-C07-owner-registration-statistics-implementation.md`（Archived v0.4.0；C07 实施、自动门禁、最终 Review 和负责人验收完成）
- `docs/plans/completed/P016-B02-C04-audit-statistics-implementation.md`（Archived v0.4.0；C04 实施、自动化验证和负责人验收完成，2026-10-02 归档）
- `tasks/P016-B02-identity-and-operations-audit.md`、`tasks/P016-B02-spec-review.md`、`tasks/P016-B02-C08-wechat-binding-statistics.md`（未关闭件与 Deferred 件留根目录）；`tasks/completed/` 已归档 C01～C10 全部已完成 Child Spec 及 C10-TEST-OPS-005（C01/C02/C10-TEST-OPS-005 于 2026-10-04 按 README 防遗漏机制补归档，C03/C05/C06/C09 归档件同步补入 Git；C05 视觉验收通过、三条 Review 遗留已修复、2026-10-04 隔离 HTTP 验证 38 项通过；B02 未整体关闭）
- `tasks/completed/P016-B03-community-ledger-contact-import.md`（B03 主 Spec，批次已关闭归档）；`tasks/completed/P016-B03-10b-import-history.md`、`tasks/completed/P016-B03-10c-import-field-mapping-preview.md`、`tasks/completed/P016-B03-04b-ledger-occupancy-and-updates.md`、`tasks/completed/P016-B03-DEFECT-import-errors-pagination-400.md`（均已归档：10.b/10.c/04.b 负责人隔离环境验收通过，分页缺陷修复完成）；`tasks/P016-B03-05b-contact-operations-fields-and-metrics.md`、`tasks/P016-B03-18-community-ledger-export.md`、`tasks/P016-B03-19b-contact-export.md`（Deferred 件留根目录，不计交付）。B03 批次已关闭（2026-10-07）。
- `tasks/completed/P016-B01-work-orders.md`、`tasks/completed/P016-B01-C03-batch-work-order-assignment.md`、`tasks/completed/P016-B01-C01-work-order-sla-statistics.md`、`tasks/completed/P016-B01-C02-work-order-decision-evidence.md`（B01 已关闭；C01 完成，C02 延期且不计交付）
- `tasks/completed/P016-API-01-work-order-reopen-confirmation.md`（API-32 隔离手验通过并归档）
- `tasks/completed/P010-uat-issue-tracker.md`（负责人指示归档；代码与自动验证完成，真实样本人工验收仍 Pending）
- `tasks/completed/P012-UI-8-login-mobile-shells.md`、`tasks/completed/P012-UI-9-owner-repair-pages.md`（负责人指示归档未确认 Spec；未实施/未验收）

## 当前验证状态

- Git：`origin/main` 最新为 PR #51 合并（`1c94432`，P013 收尾、miniapp Vitest 升级与 ADR-017 激活）；本地 `main` 已同步至 `1c94432`。工作分支 `codex/admin-api-implementation` 于 2026-10-04 合并该 main 快照并解决 `docs/00-index.md`、`docs/CURRENT.md` 文档冲突（融合 P013/P014 收尾事实与 P016 B01/B02/B03 实施状态），P016 实施提交随合并保留，尚未推送/合入 main。
- PR #49 门禁（历史记录保留）：head `751b65b` 已于 2026-10-02 由李彬合入 `main`，merge commit `8358a092`；`npm run verify` 与 `verify:security` 均成功。录屏恢复时重新拉取最新干净 main 并构建，不使用历史产物或存在其他 WIP 的工作树。
- PR #50 门禁（历史记录保留）：head `cebbedf` 的统一验证及安全扫描均 completed/success（CI run `37107176423`）；李彬 Review 通过，PR 已合入 main（`1d85043`）。
- 文档体系：PRD v1.1.36、Product Design v1.1.35、Domain Model v1.1.21、System Design v1.1.34、OpenAPI v1.1.48、AI Agent Spec v1.3.8、Quality v1.4.49、Traceability v1.1.50、Coding Convention v1.4.2。OpenAPI 含 B04 07.b `getConversationStatistics`、B03 `getCommunityLastEdit`、23.b `createStaffConversation` D30 重放语义及 21.b `importKnowledgeDocument` 上传契约（2026-10-11 冻结）；2026-10-11 本轮 `npm run check:openapi` 通过（0 errors/68 warnings，未超既有基线）。B03 04.b 的 PRD/页面事实、OpenAPI、Quality、Traceability 与 ExecPlan 已同步，Spec Review/Design Ready/Coding Ready 均达成；负责人授权编码后实施、退回修正、隔离环境验证与页面确认于 2026-10-07 完成（Java 全量 902/902）并计交付。API 韧性父任务已于 2026-10-08 完成并归档：Child 01 最外层 Filter 覆盖 REQUEST/ERROR dispatch，Filter/MVC 连接故障均返回安全 503 Problem Details，真实 HTTP 故障与恢复重试通过；Java 全量 verify 923/923；Web 全量 253/254，唯一失败为既有 OwnerImportResultPage 旧 Token 断言，typecheck/lint/build 通过；Child 02 PAGE-ADM-002 per-request 15 秒超时已通过自动验证，负责人确认页面功能/视觉验收通过。详细验证与遗留 Web 基线失败见两份 evidence。B04 Intent 主题及 11.b 热门分析按批准范围暂缓；23.b 仅限范围已授权；2026-10-10 M4 自动化/安全检查、真实浏览器 5/5、隔离 HTTP/RLS 与默认调度 5,000 行清理 SLA 均通过，独立代码 Review 复核 PASS，M4=PASS；M5 负责人功能/视觉验收 PASS（2026-10-10），23.b 实施与验收完成，最终 Git 交付（Commit/Push/PR）执行中；全量门禁实测 Java 981/981、Web 287/287、Python 130/130、小程序 38 通过、Playwright 5/5。其余阶段见活跃 ExecPlan。ADR-020 记录 10.c 请求期缓冲决策；ADR-017 激活（Active v1.1.1，例外 2026-10-31 到期）。C09/C10 均已完成负责人功能/视觉验收与自动化验证并关闭，C10 实施计划已归档（v0.5.0）；ADR-018/019 与 C06 历史规则保持不变；ADR-021 记录 07.b 只读查询例外。
- 产品代码基线：
  - Java：Spring Boot 4.1.0 + Java 17 + Maven Wrapper 3.9.9；C09 新增 V28，空库 Migration 计数 32；**2026-10-03 C10 全量 `clean verify` 834/834**（786 基线 + C10 新增 CSV 编码器 11、导出集成 37），0 failure/error/skip，BUILD SUCCESS，JAR 生成。新增覆盖导出权限/角色、可信 Tenant/Community 隔离、`from`/`to` 与 31 天边界和 `asOf` 截断、10,000 成功与 10,001 为 422 无部分 CSV、CSV 字段白名单/空值/BOM/转义/公式防护、操作审计与审计写失败零文件字节、响应头与不落对象存储；Modulith 结构验证通过。
  - 前端：Vue 3.5.41 + Vite 7.3.6 + Element Plus 2.14.4；C10 抽取导出纯逻辑并新增 19 项导出测试，typecheck/lint/build 通过；全量 Web 219/220（唯一失败是既有未修改的 OwnerImportResultPage 旧 Token 断言）。C10 导出不显示白名单外字段；生成 Client 重生成 SHA-256 稳定。
  - Agent Runtime：Python 3.13.12 + FastAPI + LangGraph 1.2.10，`ruff`/`mypy`/`pytest`（130 个）全绿；`serviceAuth` 契约两端落地；Model Gateway 完成真实 HTTP mock 网关连通验证。
- 测试基线：
  - **2026-10-08 全量 `npm run verify` 首次端到端 ALL CHECKS PASSED**：Java 923/923（0 failure/error/skip，JAR 生成）、Web 266/266 全绿、小程序 36 passed/4 skipped、Python 130/130（ruff/mypy 通过）、OpenAPI 0 errors/69 warnings、生成 Client `git diff --exit-code` 零差异。此前长期遗留的 `visual-design-system.spec.ts` 旧 Token 断言失败（P012 迁移遗漏：`OwnerAccountsPage.vue` 的 `.toolbar-actions` 仍用 `--spacing-sm`）已按 v2 Token 修复为 `--spacing-2`（等值映射，视觉不变），Web 测试门禁恢复全绿；历史验证记录中的"唯一失败/旧 Token 断言"口径自此作废，不再视为遗留。
  - Java：**2026-10-04 P016 B03 10.c 全量 `./mvnw -o verify` 890/890，0 failure/error/skip，BUILD SUCCESS，JAR 生成**（883 基线 + 10.c 新增 7 项：预检精确/错配/版本/非法文件/绕过前端直传 5 项 + `SecurityIsolationIntegrationTest` 预检角色矩阵 1 项 + `ImportMappingPreviewMultipartLifecycleTest` 真实 multipart 请求期临时文件生命周期 1 项）；定向 `ImportIntegrationTest` 17/17、`SecurityIsolationIntegrationTest` 17/17、`ImportMappingPreviewMultipartLifecycleTest` 1/1。
  - Web：2026-10-04 P016 B03 10.c 新增 `import-mapping-preview.spec.ts` 10/10（预检纯逻辑 6 + 页面接线 4）；typecheck、lint（0 error，新增文件 0 warning）、build 通过；全量 249/250（唯一失败仍为既有未修改的 `OwnerImportResultPage` 旧 Token 断言）。
  - Java：**2026-10-04 P016 B03 10.b 全量 `./mvnw verify` 882/882，0 failure/error/skip，BUILD SUCCESS，JAR 生成**（877 C05 基线 + 10.b 新增后端 5 项：`ImportIntegrationTest` 历史 4 项 + `SecurityIsolationIntegrationTest` 角色矩阵 1 项）；定向 `ImportIntegrationTest` 11/11、`SecurityIsolationIntegrationTest` 16/16。此前 2026-10-03 C05 全量 877/877；2026-10-02 C10 全量 834/834、C07 全量 771/771 等记录保留。
  - Web：2026-10-04 P016 B03 10.b 新增 `import-history.spec.ts` 8/8（历史逻辑 6 + 页面接线 2），typecheck、lint（0 error，新增文件 0 warning）、build 通过；全量 239/240（唯一失败是既有未修改的 OwnerAccountsPage 旧 Token 断言，C09 提交 `f63c406` 引入，P012 视觉迁移遗留）。miniapp typecheck/build 通过（36 项通过、4 项既有跳过）；Python ruff/mypy/pytest 130/130。
  - Java：**2026-10-02 P016 B02 C07 全量 `clean verify` 771/771，0 failure/error/skip，JAR 生成**（含 C07 新增 `OwnerAccountStatisticsIntegrationTest` 5 项与应用服务测试 1 项）；最终类型/布局微调后 C07 定向测试再次 6/6。此前 2026-09-30 C04 全量 `clean verify` 766/766（含 `AuditEventStatisticsIntegrationTest` 6/6）；C01/C02 全量 760/760，Phase 2 回归专项 108/108，`WorkItemControllerIntegrationTest` 13/13，`AuditEventQueryIntegrationTest` 28/28；更早批次验证记录保留如下：2026-09-30 P016 B02 C01 全量 758/758；2026-09-29 P016 B01 C03 全量 758/758（含 `ModulithStructureTest`、`WorkOrderIntegrationTest` 40/40、`MigrationTest` 31 项迁移计数）；2026-09-15 P010-15 统一门禁 731/731。
  - Java：**2026-10-02 P016 B02 C06 全量 `npm run verify` 中 Maven `verify` 782/782，0 failure/error/skip，BUILD SUCCESS、JAR 生成**；C06 定向 `OwnerPortalIntegrationTest` + `OwnerAccountApplicationServiceTest` 25/25。此前 C03 全量 `clean verify` 776/776（含审计失败回滚）、C07 771/771、C04 766/766、C01/C02 760/760 与 Phase 2 回归 108/108 等记录保留。
  - Web：2026-10-02 C06 全量 33 个测试文件、197/197 通过，typecheck、lint、build 通过；新增手机号编辑入口/字段边界/校验与错误反馈测试。此前 C03 32 个测试文件、194/194（账号历史面板）、C02 31 个测试文件、185/185，C01 30 个测试文件、181/181 等记录保留。
  - 统一门禁：2026-10-02 C06 `npm run verify` 全部通过；Java 782/782、Python 130/130、Web 197/197，miniapp typecheck/build 通过（36 项通过、4 项按既有条件跳过）；OpenAPI 校验通过（70 条 lint warning），生成 Client 确定性与 check 通过。Maven 在测试汇总后打印 Surefire fork 收尾提示，但最终 `BUILD SUCCESS`，根命令退出码为 0。
  - 2026-09-13 UAT 修复 Java：首次完整门禁 710 项中 2 项既有 Worker 时序失败，该类单独复跑 3/3；第二次完整门禁 710/710。
  - 2026-09-14 Review follow-up Java：受影响专项 101/101；首次完整 714 项有 1 项旧测试夹具未适配新必填来源字段及 2 项 Worker 时序抖动，修正夹具并复跑安全+Worker 4/4；最终 `clean verify` 714/714，0 failure/error/skip，JAR 生成。
  - Web：2026-09-30 P016 B02 C02：31 个测试文件、185/185 通过，typecheck、lint、build 通过；新增 `account-list-login-history.spec.ts`（查询参数、行级入口与账号上下文、状态分支与请求序号、只读无写操作）。2026-09-30 P016 B02 C01：30 个测试文件、181/181 通过，新增 `admin-home-work-items.spec.ts`。2026-09-29 P016 B01 C03：全量 24 个测试文件、143/143 通过；OpenAPI 校验通过（71 条既有 warning）；生成 Client 连续生成哈希一致。Java `WorkOrderIntegrationTest`、`FailedTaskReliabilityIntegrationTest`、`AgentBridgeIntegrationTest` 合计 62/62 通过，随后人工 Retry 并发边界专项 1/1 通过。2026-09-28 P016 C01 统计接线 Java `WorkOrderIntegrationTest` 29/29、统计专项 2/2；P016 API-32 克隆隔离库手工验收已通过，详见归档任务；常驻演示库未写入。此前 P013/P014 验证记录保留为历史。
  - Python：2026-09-15 当前完整门禁 130/130、ruff、mypy 通过；覆盖结构化拒绝传播、账单唯一选择及日期/金额消歧。
  - OpenAPI/Client：v1.1.9 校验通过（72 个现存 lint warning），Client 已按管理看板待审批可见范围说明重新生成。
   - Migration：既有 V1~V24.4 基线通过；P016-B01-C03 V25/V26/V27 随本次提交入库，`MigrationTest.emptyDatabaseMigratesSuccessfully` 更新为 31 项并通过；V27 约束、独立跨 Tenant/Community RLS 与 24 小时清理边界均已由集成测试验证。
- CI 流水线（`.github/workflows/ci.yml`）按 Quality Spec §18 编排，PR/主干阻塞失败阻止合并。
- M1 验收（2026-08-12）：P002-M1-6 人工验收清单 A—D 全部通过。P001 归档。
- M2 验收（2026-08-19，P003-M2-6）：US-001/US-002 完整链路通过，AC-001~005/AC-028 验收完成。P003 归档。
- M3 验收（2026-08-21，P004-M3-6）：US-003 人工链路通过，AC-008/AC-031 验收完成。P004 归档。
- M4 验收（2026-08-23，P006-M4-6）：MiMo 真实联调成功，编造率 0，P/R 如实记录。P006 归档。
- M5 验收（2026-08-29，P007-M5-8）：PR #32 于 2026-08-30 合入 main。P007 归档。
- M6 验收（2026-08-22，P005-M6-8）：PR #30 合入 main。P005 归档。
- M7 验收（2026-09-01，P008）：M7-0~M7-8 全部完成，含 create-work-order 接线，PR #33 已合入 main。P008 归档。
- M8 验收（2026-09-14，P009）：桌面页面、缴费承诺登记和移动端 UAT 已通过；UAT follow-up Review Approved。下一次自然到期样本的完成审计复验、录屏、签字 Pending。P009 于 2026-09-21 归档。
- M9 验收（2026-09-19，P011）：演示库重置、三服务健康、维修决策/业主隔离、L2 时间线、拒单后重新决策、对象分页/搜索、管理端截图及终态最终刷新均已验证；Independent Review Approved。P011 于 2026-09-21 归档。
- M10 验收（2026-09-15，P010）：P010-01～15 已完成代码、自动回归和完整门禁；P010-15 Review Approved。下一次自然到期样本人工复验、录屏和签字 Pending。P010 于 2026-09-21 归档。

## 接手提示

继续工作前依次读取：

1. `AGENTS.md`
2. 本文件
3. 检查 Git 状态（`git status --short` + `git log --oneline -10`）
4. 按任务需要读取 `docs/00-index.md`、活跃 ExecPlan（移动端与三端收口读取 P012）；P013 管理端实现与验收记录已归档至 `docs/plans/completed/`

- 2026-10-11：21.b B04-D37 负责人批准可信演示版无需独立杀毒服务，保留 PDF/DOCX 10 MiB、无 OCR、DRAFT/人工发布/幂等/双域隔离/MinIO/90 天及失败清理。已定向修订现有 Spec/Active 依据，最小架构与资源数值仍待确认，API/Migration 未冻结、Coding Ready=否；仅文档设计授权，23.c 不提前实施。
- 2026-10-11：21.b 实施前收口完成——最小 PoC（隔离 `temp/poc-21b/`，17 用例两轮一致）实测解析限制/超时强杀/堆上限/ZIP 双限/崩溃子进程残留（证实须启动恢复扫描），合规样本端到端解析 0.5～1.7 秒支持 15 秒总预算；冻结 PDFBox 3.0.8 + commons-logging 1.3.5 + POI 5.4.0、`knowledge_import_credential`+`knowledge_article_source` 两张表（复用通用幂等表与单表 attempt 方案已否决）、claim/完成/补偿事务边界；OpenAPI v1.1.43 冻结上传契约（0 errors）；Child Spec/System Design §11.3/Domain Model v1.1.20/Quality v1.4.47/Traceability 同步；新建 ExecPlan `docs/plans/active/P016-B04-21b-knowledge-document-import.md`。结论：Design Ready=是（待负责人确认）、Coding Ready=否（待实施授权）；未动业务代码/Migration/依赖清单，23.c 不提前实施。
- 2026-10-11：21.b M0 两轮定向修正完成（编码前三项缺口 + M1 授权前两项恢复修正）：object_pending 保守语义 + "先标记后上传"不变量 + 补偿"先删后解除"条件更新资格 + 120 秒宽限期诚实边界；完成事务 0 行后先解析实际提交结果（COMPLETED 保留重放、删除入口唯一化到补偿）；对账转换写入合成 `IMPORT_INTERRUPTED` 500 中断快照（不虚构首次响应）；来源表双域复合外键；失败重放不返回 201。System Design §11.3 v1.1.32、OpenAPI v1.1.45、Child Spec 竞态用例 9 项、Quality v1.4.48。
- 2026-10-11：**21.b M1 实施完成（负责人授权仅 M1；当时 M2～M5/Push/PR 未授权）**——pom 引入 PDFBox 3.0.8（POI 5.4.0 不动，离线 compile 解析通过）；`V30__knowledge_document_import.sql`（两张表 + knowledge_article 双域候选键 + 复合外键 + CHECK/不变量/部分索引 + 双域 FORCE RLS，forward-only 不改历史）；Client v1.1.45 重生成两次 SHA-256 一致、`importKnowledgeDocument` 入 SDK；定向测试 `KnowledgeDocumentImportMigrationTest` 6/6（约束/跨域外键拒绝/1:1/RLS 三态/V30 forward-only 增量）+ `MigrationTest` 受影响 3 方法 3/3（迁移计数 34、两新表、RLS 扩充）；`git diff --check` 0 问题。未动 Controller/Service/清理服务/Vue 页面（M2/M3 范围）。
- 2026-10-11：21.b M1 定向复验 18/18 通过（`KnowledgeDocumentImportMigrationTest` 6 项 + `MigrationTest` 12 项，PostgreSQL 18.4 Testcontainers）；持久 `property_app` 当前 V29，V30 未应用。负责人确认 M1 验收通过并授权仅 M2 后端实施；M3/M4/M5、Push/PR 未授权。
- 2026-10-11：**21.b M2 后端实施 PASS**；定向 Java 测试 23/23 通过，PostgreSQL 18.4 Testcontainers + 临时 MinIO 覆盖真实 API/RLS/双域隔离、并发 Claim、事务回滚、PUT 中断对账与补偿、独立清理边界；真实 Java 子进程强杀和启动恢复通过。M4 全量门禁、独立代码 Review、独立运行 JAR 外部 HTTP 与目标 Linux 容量测试未执行；M3/M4/M5 尚未开始。当前 HEAD 为 M0/M1 基线提交 `595d5ff`，M2/M3 实现和计划更新未提交；未 Push/建 PR。
- 2026-10-11：**21.b M3 前端实施 PASS**；知识库导入定向测试 40/40 通过，`npm run typecheck:web`、`npm run lint:web`（0 errors；16 条既有 Audit 页面 warning）、`npm run build:web` 通过。未做独立部署/真实 HTTP 联调；持久演示库 V29 未迁移。M4/M5 尚未开始且未获授权。当前 HEAD `595d5ff`，M2/M3 代码及计划/CURRENT 修改未提交；未 Push/建 PR。
- 2026-10-11：**21.b M4 风险导向精简验收 PASS**；既有 `npm.cmd run verify --registry=https://registry.npmmirror.com`、隔离 PostgreSQL 18.4 + MinIO 的独立 JAR HTTP 11 项、浏览器核心交互、关键 RLS/事务/补偿/清理回归及独立 Review 结果均通过。后续以官方 SHA-256 信息核验 OSV Scanner 2.5.0 / Gitleaks 8.30.1 后，`npm.cmd run verify:security` 完整执行并退出码 0；OSV 当前批准的例外/覆盖规则无未处理发现，Gitleaks 扫描 475 个提交、约 13.96 MB，未发现密钥。非阻断遗留：真实断网/整机崩溃、大规模压测、Linux OS 硬限制、P95 和企业级恶意软件扫描未验证；M4 夹具目录有 6 个合成测试文件、确认无活跃测试进程，但清理被运行环境删除策略拦截。持久演示数据库仍 V29；当前 HEAD `595d5ff`，M2/M3/M4 代码与进度文档未提交，未 Push/建 PR；M5 未开始，等待单独授权。

- 2026-10-12：**21.b M0～M5 全部 PASS，负责人功能/视觉验收完成**——隔离环境（PostgreSQL 18.4/V30、临时 MinIO、独立 JAR、Agent Runtime、Vite）使用虚构 DOCX 完成导入、DRAFT 查看/编辑、人工发布及 Agent 实际检索；发布前未引用 DRAFT，发布后回答引用 PUBLISHED 文章。持久演示库 V29 未写入。大规模压力、断网/整机崩溃、目标 Linux OS 硬限制、P95 与生产级恶意软件扫描仍未验证；公开生产上传另行安全评审。本地 Commit 已获授权并于本轮收口，Push/PR/Merge 未授权。

- 2026-10-12：23.c最后一项Major定向独立复审Pass，Coding Ready=是；负责人明确授权编码。M1～M3完成：Client生成、V31来源表/约束/RLS、公开人工建单端口、后端转单/回源、前端接线与隔离清理均已交付；后端定向PostgreSQL 96/96、Web 317/317，typecheck/lint/build通过。M4完整门禁、独立运行JAR真实HTTP和独立代码Review，及M5负责人验收待完成。

- 2026-10-12：23.c M4安全扫描补验通过：固定版本 osv-scanner 2.5.0 与 Gitleaks 8.30.1 在本机临时目录运行正式 verify:security；OSV 无未豁免发现，Gitleaks 检查478个提交、约14.21 MB且无泄漏。M4本地门禁完成；M5负责人验收及PR CI/合并门禁待完成，未提交、推送或合并。
- 2026-10-12：人工派单闭环修复按负责人本轮授权直接实施，未重启 23.c 设计流程、未新增开发阶段。工单详情支持推荐/无推荐时手选有效维修人员、名称搜索、查询状态与取消无请求；新增 `listWorkOrderRepairerCandidates`（ROLE-001/002、可信 Tenant/Community、仅 ID/名称），完整账号列表权限不变。显式候选在各风险分支前复核资格，沿用既有派单、L2/L3 与幂等机制；未知结果重试锁定完整载荷/版本/Key，409 刷新后重新确认。最新定向验证：真实 PostgreSQL `WorkOrderIntegrationTest` 42/42（含既有单笔/批量回归与新增资格/角色/双域用例）；Web 五个相关文件 33/33；typecheck/lint/build、OpenAPI（0 error）、Client 重生成一致性通过。前两轮新增测试夹具失败已修正并复验通过。未重跑整个 M4；本次增量的负责人功能/视觉验收、独立代码 Review 与 PR/合并门禁仍待进行，历史 M4 证据不等于本次增量已验收。未执行 Git 提交、推送或合并。
- 2026-10-12：23.c完成收口。负责人确认页面无问题，M5功能/视觉验收通过；Child Spec已归档。人工派单候选查询与详情选择闭环已并入同一交付，定向回归通过；PR Review与CI通过后再合并，B04 Batch仍保持打开。
