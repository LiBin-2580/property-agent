---
title: 当前项目状态
status: Active
version: 1.131.231
owner: 李彬
reviewers:
  - 曾旭辉
last_updated: 2026-11-26
last_reviewed: 2026-10-04
source_of_truth_for:
  - 当前焦点、阻塞和下一步
  - 活跃任务入口
related_documents:
  - docs/00-index.md
  - docs/plans/completed/P016-admin-api-implementation-roadmap.md
  - docs/plans/completed/P012-trusted-ai-visual-system-migration.md
  - docs/plans/completed/P013-owner-repair-miniapp.md
---

# 当前项目状态

本文件只维护当前焦点、未关闭事项和任务入口。Candidate、阶段验收、授权和验证细节维护在对应计划；2026-10-12 整理前快照已于 2026-11-19 删除，历史日志经 Git 历史追溯，不在此重复同步。

## 状态速览

- **当前焦点：[P017 统一模型网关](plans/active/P017-unified-model-gateway.md)**。P012/P013/P015/P016 已于 2026-11-19 经负责人确认收口归档，项目文档清洗（索引同步、引用更新、废弃文档与脚本清理、入口文档一致性修正）已完成。最近一次交付为 P016 PR #79 合并至 main（merge `a311a98`，2026-11-18）：B07 `01.a` 看板基线、`17` 简报导出、`01.c` 运营概览按 2026-11-16 确认范围交付。工程门禁见 [B06/B07 工程验证](reviews/P016-B06-B07/verification.md)，远端 CI（run 44262936288）双绿；独立实现审查见 [implementation-review.md](reviews/P016-B06-B07/implementation-review.md)，负责人 2026-11-18 视觉验收通过见 [验收清单](reviews/P016-B06-B07/page-acceptance-checklist.md)。
- **前置交付**：P016 B05 Phase 5 的 `27.c` 人工新建催缴任务已完成 Coding Readiness、Active 文档传播（PRD FR-COL-001 增补与 AC-054、Domain STATE-COL-001、Product Design PAGE-COL-001、OpenAPI、Quality、Traceability）、Migration V32、Java API、Vue 页面、自动化验证、独立 Review（1 Major + 7 Minor 全部处置，差量复审 PASS，Blocking/Major=0）与负责人 2026-10-18 功能/视觉验收（PASS）。合并前 `npm run verify`（Java 1066/1066、Web 51 文件 357/357、小程序 38 通过/4 项既有跳过、Python 130/130、迁移至 V32）、`verify:security` 与 27.c E2E 7/7 通过；PR #70 经远端 CI（统一验证 12m38s、安全扫描 23s）后已合并至 main（merge `29f1955`）。**27.c 已关闭，B05 Phase 5 正式关闭**；Phase 6 已于 2026-11-14 正式关闭（27.d/27.d-S1 经 PR #72 合并），详见上项。证据见 [P016 Roadmap](plans/completed/P016-admin-api-implementation-roadmap.md)、[27.c 实施 Review](reviews/P016-B05-27c/implementation-review.md) 与 [验收清单](reviews/P016-B05-27c/page-acceptance-checklist.md)。上一子项 `27.b` 已通过 PR #69 合并（merge `87d4a33`）；16.c 已合并且 Phase 4 已关闭；15.b 人工沟通摘要由 14.f 的摘要级方案承接。
- **业务进度**：M1～M7 及 P009/P010/P011、P014 已归档；P016 B01～B05 已关闭，B06/B07 已随 PR #79 合入 `main`（`a311a98`）。B05 Phase 7～9 四项经 PR #78 合入 `main`（`0d333a5`），2026-11-16 依据工程验收证据及用户确认按现有模板与调价审批口径收口，见 [统一验收清单](reviews/P016-B05-31-29-16d-14f/page-acceptance-checklist.md)。B02/B04 于 2026-10-13 经核验并按负责人本轮指令收口；Deferred 不计交付，C05 页面功能验收未单独记录的限制保留。
- **B06 已按确认范围随 PR #79 合入 main**。已完成 Runtime 运维概览及阈值告警（`08.b`）、审批筛选与动态（`09.b`）、只读策略及审批规则（`08.d/25.b/26`）、按任务权限查看 Runtime 状态及时间戳（`24.b`）。`08.c` 原 Run 续跑延期，保留既有失败任务重试。Runtime 原始日志及完整快照留至后续范围。见 [P016 Roadmap](plans/completed/P016-admin-api-implementation-roadmap.md#batch-b06--agent-运维与-l2-审批)。
- **P017 模型配置就绪 Phase 1（2026-11-23）**：按 Spec A 仅实施 P0，新增 Runtime `/readyz`（本地预检、零供应商调用）、Java 只读聚合端点和模型设置页只读卡片；Phase 2（catalog purposes/pricing/digest）与 Phase 3 未实施。自动化与未执行项见 [P017 计划](plans/active/P017-unified-model-gateway.md)。负责人手工验收、真实 DeepSeek 调用和完整 `npm run verify` 尚未执行。
- **P017-T05 工作对话运营只读查询（2026-11-24）**：依据 Active [T05 Spec](plans/active/P017-T05-ops-readonly-query-spec.md) v0.2.1 实施完成并收口。新增 `ops.audit.query`（仅 ROLE-001）与 `ops.approval.query`（ROLE-001/003）两个 L1 只读工具，实现 D8 显式角色操作者传递、可见性等价（复用既有查询服务）、白名单裁剪（排除姓名/对象/表单）与原子目录升级（`staff-query-tools-v2`）。独立实施审查见 [implementation-review](reviews/P017-T05/implementation-review.md)（PASS，Blocking/Major=0，6 项 Minor，其中 2 项文档口径已修正）；F-01/F-02/F-03 已由本次审查按代码落点复核，并完成 Modulith 边界治理（声明 `StaffAuditQueryPort` 与 `StaffApprovalQueryPort`）；收紧审批时间窗校验（倒置与超限统一 422，单边自动闭合至 31 天）；扩充固定 Eval（审计/审批各 4 条）与 Golden 等价集成测试。历史与目录边界：历史抽屉读取放行当前 v2 目录与合法 v1 兼容摘要（`2e9a862fa7521a06c9e1fb102c3513c68f6e8bb8966da5a59a2dc79f89961d59`，源自基线 `0c3600c`/`e58eb98`）；未知或构造目录摘要严格排除出列表与轮次（详情返回 404）；模型上下文、追加提问与工具分发强隔离于当前 v2 目录（旧 v1 无法继续提问，403/404 fail-closed）。验证证据：Java 真实隔离库 `FinanceChatIntegrationTest` 全类 54/54 PASS（含未知摘要排除回归、v1 抽屉只读与等价校验）；定向单测 21/21 PASS（Modulith 无架构违规、控制器与目录单测全绿）；Python 全量 700 通过、3 跳过；OpenAPI 与 Client 同步；Playwright 查询循环专项 3/3 通过。隔离 WSL 的 `npm run verify` 与 `npm run verify:security` 均通过（验证树 `17b224e`，Java 1411 项通过）；待负责人确认的实际环境：MAN-01～MAN-06 手工验收待项。
- **P017-T06 工作对话审计异常处置只读查询（2026-11-24）**：依据 Active [T06 Spec](plans/active/P017-T06-audit-exception-readonly-spec.md) v0.1.1 实施。新增 `ops.audit_exception.query`（仅 ROLE-001），默认待处置队列，`assignment=all/mine/unassigned`；返回白名单字段（caseId/status/assigneeState/源事件摘要/resolution/时间），排除人员身份、关闭原因、版本与 SECURITY 源事件。目录升级 `staff-query-tools-v3`（同批 T08 继续升 v4），`readableDigests()` 兼容 v1/v2；新增 Modulith 端口 `StaffAuditExceptionQueryPort`，Mapper 增加 `excludeSecurity` 条件。B4 通用兜底修复：含追问词的非业务问题落确定性引导，不再误报 `INVALID_MODEL_OUTPUT`。2026-11-25 收口：Level C 独立审查首轮 **PASS（Blocking 0 / Major 1 / Minor 5）**、修复后差量复核 **PASS**，见 [implementation-review](reviews/P017-T06/implementation-review.md)；Major 已修（canonical 答案固定“不含安全域异常件”），并补 `assignment=mine` 缺操作者 fail-closed（422）、真实库 mine/unassigned/SECURITY 等价、四个写 ID 拒绝与 conversationMode 回归。验证：定向 Java 91/91（集成 59/59、控制器 19/19、迁移 9/9、解析进程 4/4）、Python 175/175、ruff/mypy 通过；Java 全量 1422 项中两个迁移计数随 V48 修正后通过、解析进程复跑通过，MinIO 因专用测试镜像未构建报环境前提。`verify:security` 通过（osv-scanner 2.5.0 无未接受漏洞、gitleaks 8.30.1 扫描 541 个提交无泄漏）。剩余：Playwright（负责人指示本地跳过）与负责人目标环境验收。
- **P017-T07 工作对话角色感知与权限说明（2026-11-25）**：依据 Active [T07 Spec](plans/active/P017-T07-role-aware-chat-ui-spec.md) v1.0.2 实施。`GET /finance-chat/context` 新增只读 `availableTools`（当前生效角色的目录工具 ID；目录不可用、未开通查询或无工具时为空数组）；工作对话示例卡、能力标签与能力说明按可用工具渲染，未知工具 ID 静默忽略。ROLE-002 权限说明卡在 T08 后仅作目录未升级/未开通时的兜底。验证：Web 新增单测 5/5、`typecheck:web` 与 `lint:web`（0 error）；Java `StaffToolCatalogTest` 3/3 与真实 PostgreSQL 定向集成 2/2；OpenAPI lint 通过、Client 已再生成且生成稳定。完整本地门禁（2026-11-25，不含 Playwright）：Web 403/403、`typecheck:web`/`lint:web`/`vite build`、小程序 38 通过/4 跳过、OpenAPI 通过、Client 生成前后 SHA-256 一致；`check:client` 因工作树未提交生成变更按设计非零。`verify:security` 通过（osv-scanner 2.5.0 / gitleaks 8.30.1）。剩余：Playwright（负责人指示本地跳过）与负责人视觉验收。
- **P017-T09/T10 财务明细与看板/知识库只读工具（2026-11-25）**：依据 Active [T09 Spec](plans/active/P017-T09-finance-detail-readonly-spec.md) v0.2.0 与 [T10 Spec](plans/active/P017-T10-ops-dashboard-knowledge-spec.md) v0.2.0 实施，目录升至 `staff-query-tools-v6`（13 个工具，Runtime 上限 16）。新增 `fin.bills.query`/`fin.arrears.query`/`fin.charge_standard.query`（ROLE-001/003）与 `ops.dashboard.overview`/`kb.article.search`（仅 ROLE-001）；新增 `StaffBillingQueryPort`、`StaffDashboardQueryPort`，看板服务补显式 roles 重载，知识复用 `KnowledgeSearchService`。账期成对且 ≤31 天、欠费不返回恒 null 状态、调价历史仅已生效代际、看板 null 指标不补 0、知识仅 PUBLISHED 摘要；写动作永不注册。Level C 独立 Review 首轮发现 1 Blocking：内部看板路径的待审批指标与动态仍读 SecurityContext（会误报 0/空动态）；已改为显式 roles/operatorId 贯通审批贡献者与动态查询，并新增 ROLE-001 可见审批/动态真实库种子断言；同时修复财务端口 active roles 复核、看板端口 operatorId 校验、Runtime/Java 空白参数一致、调价历史截断展示与 eval 强化。验证：定向 Java 67/67（目录/控制器/黄金/看板/审批/Modulith）、`FinanceChatIntegrationTest` 全类 61/61（新方法含同筛选页面等价、审批>0、动态类型一致、null 不补 0、知识白名单）；Python 全量通过（3 项既有跳过），新增 P3/P4 契约与固定 Eval 16 条；Web 能力标签单测 7/7；OpenAPI lint 与 Client 再生成完成。差量 Review 确认原 Blocking 关闭；新增 1 Major（知识长摘要 >160 字符被 canonical facts 丢弃）已修复并补回归；最终差量又发现看板 active-role 复核引入 Modulith 环（operations → identity），已改为 `operations.api.StaffDashboardRoleEligibilityPort` 由 identity 实现，Modulith 1/1 通过。Minor（OpenAPI 版本、demo 欠费明细、真实库 seed、质量口径）已处置。独立 Review 最终差量 **PASS（Blocking 0 / Major 0）**；两轮差量发现的 Blocking/Major 均已修复，多角色看板审批并集已补 001+003 真实库用例。记录见 [implementation-review](reviews/P017-T09-T10/implementation-review.md)；两项残余 Minor 测试缺口（撤权 403、historyTruncated true 分支）已补测试。待 Playwright（负责人此前指示本地跳过）与负责人验收。
- **P017-T08 客服工单与会话只读工具（2026-11-25）**：依据 Active [T08 Spec](plans/active/P017-T08-role002-workorder-conversation-spec.md) v1.0.3 实施，负责人决定"多角色取并集 + Java 角色白名单放开到 ROLE-002"。目录升级 `staff-query-tools-v4`，新增 `wo.work_order.overview` 与 `cs.conversation.overview`（ROLE-001/002，白名单摘要/聚合）；Migration V48 增加 `loop_roles`，轮次按角色并集装配工具，读取与历史要求当前仍持有全部受理角色；新增 `StaffWorkOrderQueryPort`/`StaffConversationStatsPort` 与两个内部端点。验证：Java 目录单测 3/3、控制器 19/19、`FinanceChatIntegrationTest` 全类 59/59、`MigrationTest` 12/12（V48 expand 兼容与负向约束）、Modulith 通过；Python 全量通过（828 通过/3 跳过）、4 条 demo 模式示例回归、ruff/mypy 通过；Web 全量单测 403/403、`typecheck:web` 通过；OpenAPI lint 通过、Client 再生成。独立审查九轮差量：安全/权限/迁移/契约/历史可见性问题全部关闭；demo 路由最终收敛为“仅裸名词预路由 + 支持域 FINAL 安全网”，任何带语义的有效查询不会被预路由拦截；最后一轮 R-1 异议基于旧快照，当前代码/测试已一致。补 70 条查询、10 条元问题安全网、14 条写/联系安全网、5 条裸名词回归。完整本地门禁（2026-11-25，不含 Playwright）：Web/小程序/OpenAPI/Client 稳定；Java 全量 1422 项，两个 V48 迁移计数断言已修正并通过，解析进程复跑 4/4，MinIO 因专用测试镜像未构建报环境；Python 定向 175/175。`verify:security` 通过（osv-scanner 2.5.0 / gitleaks 8.30.1）。剩余：MinIO 镜像/CI 全量、Playwright（负责人指示本地跳过）与负责人验收。
- **P018 LLM Wiki 知识库与多 Agent 检索改造（Phase 0 收口 2026-11-26；Phase 1 Ticket 01 已实施 2026-11-26）**：Phase 0 完成 3 轮深度需求/架构收敛、独立 Level C Spec Review 与差量复审 **PASS（Blocking 0 / Major 0 / Minor 0）**（见 [design-review.md](reviews/P018/design-review.md)）及 Active 文档传播（[Spec](plans/active/P018-llm-wiki-knowledge-spec.md) v1.0.0、[ADR-024](decisions/ADR-024-llm-native-wiki-two-step-retrieval.md)、[ADR-025](decisions/ADR-025-llm-wiki-curation-draft-only-and-immutable-revisions.md)、OpenAPI v1.1.90）。**Ticket 01（负责人授权）已交付**：`check:openapi` 通过、Client 再生成幂等、`typecheck:web` 通过（Client 生成物已同步提交）；`V49__knowledge_wiki_foundation.sql` 落齐知识页扩展、不可变修订版、章节、受众、链接、来源引用、`knowledge_source_document`/链接 1:N、外发开关、策展作业、知识缺口与每 Run 缺口发生表，全部表双域 FORCE RLS、复合唯一/外键、I1/I2 部分唯一索引、I3 CHECK、I4 复合外键、I7 `BEFORE UPDATE` 触发器（并限制应用角色删除已发布/已替代修订版）与 100% 确定性回填（修订版/章节/摘要/受众/来源）；`SectionSplitter` 与完整双状态机（编辑已发布页只写工作草稿、不递增 Lock Version；`DISABLED` 无草稿重发克隆；停用拒绝并发草稿；唯一草稿禁丢弃；引用落地核验与 `409 UNVERIFIED_CITATION` 覆写审计；I9 受众二次确认与差量审计）；管理端列表/详情/制度对照按库内活角色收窄，`KnowledgeSearchService` 强制显式 `WikiScope`。独立审查（安全/Spec 深度审查 + Standards 双轴）发现的 I5/I6 缺失 `AuditEvent`、ROLE-001 对受限 STAFF 页不可见、SQL/Java 切分器不一致与超长标题溢出 `VARCHAR(300)` 已修复并补回归。验证：`KnowledgeStateMachineIntegrationTest` 15/15、`KnowledgeArticleIntegrationTest` 18/18、`KnowledgeReadIsolationIntegrationTest` 6/6、`KnowledgeArticleRepositoryIntegrationTest` 7/7、`KnowledgeDocumentImportIntegrationTest` 11/11、`SectionSplitterServiceTest` 5/5、`KnowledgeDocumentImportMigrationTest` 6/6、V49 迁移测试 3/3（含 SQL/Java 切分一致性与超长标题）、`MigrationTest` 12/12、定向单测与 `ModulithStructureTest` 55/55、集成批 153/153（含 `FinanceChatIntegrationTest` 与 `SecurityIsolationIntegrationTest`）。后续票 02～07（客服工具/TOCTOU、Python 两步导航、V30 切换、策展 Worker、最小 UI、评测与 Level C Review）待实施。
- **当前阻塞与下一步**：见下两节；P012/P013/P015/P016 已于 2026-11-19 经负责人确认收口归档，遗留项延期、不计交付。
- **负责人**：李彬负责产品/架构/最终验收；曾旭辉负责纵向功能及独立 Review。具体任务归属见现有计划。

## 当前阻塞

| 未关闭事项 | 影响与入口 |
|---|---|
| 自然到期样本与人工签字 | 下一次真实到期样本缴清后复验唯一 WORK_ITEM_COMPLETED、PENDING → DONE，补录屏索引与负责人签字；见 [P010 结果](plans/completed/P010-m10-uat-issue-fixes.md) |
| 真实模型质量与M9 | 当前及后续统一使用 DeepSeek，默认 `deepseek-flash`。已有 Flash/Pro 对照记录，历史固定 eval 仍有失败；保留cs-v1，cs-v2候选因意图退化未采用。真实检索、完整持久恢复及图片/容量/恢复演练仍未完成，见[本轮验证](reviews/P013-upgrade-20261105/verification.md) |
| 知识上传公开生产前提 | 21.b 已完成可信演示验收；公开生产上传仍需扫描、安全隔离与目标容量评审，仅约束公开生产范围；见 [21.b](plans/completed/P016-B04-21b-knowledge-document-import.md) |
| P017-T05 实际环境手工验收 | 待负责人在目标环境按 MAN-01～MAN-06 清单验证正向审计/审批查询、敏感域拦截、越权防御、v1抽屉回看与拒绝追问、拒绝模型写操作 |
| P017-T06 验证与手工验收 | Level C 独立 Review 已 PASS（见 [implementation-review](reviews/P017-T06/implementation-review.md)）；安全扫描已通过；待 Playwright（本地跳过）与负责人目标环境验收（异常处置正向/我负责/未认领/SECURITY 排除/写动作拒绝） |
| P017-T07 验证与验收 | 本地门禁与安全扫描已完成（不含 Playwright）；待负责人视觉验收（ROLE-001/003 示例与能力过滤、ROLE-002 无工具兜底） |
| P017-T08 验证与验收 | 独立 Review、本地门禁与安全扫描已完成（MinIO 专用镜像待 CI/目标环境）；待 Playwright（本地跳过）与负责人验收（客服工单/会话正向、003 拒绝、多角色并集与撤权、v1～v3 历史回看） |
| P017-T09/T10 验证与验收 | 独立 Review 最终差量 PASS（Blocking 0 / Major 0）；Modulith 1/1、定向 Java/真实库/Python/Web 通过；残余 Minor 已补测试；待 Playwright（本地跳过）与负责人验收 |

P012/P013 相关未关闭事项（三端收口范围、正式微信录屏、ADR-017 维护方案采用、PR #73 升级候选）已于 2026-11-19 经负责人确认按延期收口，不计交付，详见各计划头部归档记录；ADR-017 保持 Review。重启须新建任务并重新确认授权。

## 下一步

1. P012/P013/P015/P016 已归档；延期项（三端范围、正式录屏、ADR-017 采用、PR #73 候选、`08.c` 原 Run 续跑、Runtime 原始日志与完整快照等）不计交付，重启须新建任务并重新确认授权。
2. 自然到期样本具备后补人工复验、录屏索引和签字；人工证据完成后安排 M9 容量、性能、eval、恢复演练与交付包。
3. [T04.1 三期实施](plans/active/p017-t041-full-delivery.md)在独立本地工作树交付。合成数据授权与原设计见 [T04.1 Spec](plans/active/P017-T04.1-chat-optimization-spec.md)。逐期验证、独立复核和最终门禁按实施计划记录。
4. 模型配置就绪 Phase 1 待负责人手工验收（模型设置页只读卡片与启动脚本降级提示）；确认后再评估 Phase 2（catalog purposes/pricing/digest）。
5. [P017-T05 运营只读查询](plans/active/P017-T05-ops-readonly-query-spec.md)：本地完整门禁与 Level C 独立代码 Review 已通过（记录见 [implementation-review](reviews/P017-T05/implementation-review.md)），待负责人完成目标环境手工验收（MAN-01～MAN-06）。
6. [P017-T06 审计异常处置只读查询](plans/active/P017-T06-audit-exception-readonly-spec.md)：独立 Review 已 PASS，Major/Minor 已按代码落点修复并定向复验，安全扫描已通过；待 Playwright（本地跳过）与负责人目标环境验收。
7. [P017-T07 工作对话角色感知](plans/active/P017-T07-role-aware-chat-ui-spec.md)：代码、本地门禁与安全扫描已完成（不含 Playwright）；待负责人视觉验收。
8. [P017-T08 客服工单与会话只读工具](plans/active/P017-T08-role002-workorder-conversation-spec.md)：代码、独立 Review、本地门禁与安全扫描已完成（MinIO 专用镜像待 CI/目标环境）；待 Playwright（本地跳过）与负责人验收。V49 contract 收紧 `loop_roles NOT NULL` 待旧实例排空后实施。
9. [P017-T09 财务只读明细](plans/active/P017-T09-finance-detail-readonly-spec.md) 与 [P017-T10 看板/制度检索](plans/active/P017-T10-ops-dashboard-knowledge-spec.md)：2026-11-25 按负责人「P3/P4」授权激活并实施；目录 v6，定向 Java（真实库 61/61）、Python 全量、Web 能力单测与 OpenAPI/Client 已完成。Level C 独立 Review 最终差量 **PASS（Blocking 0 / Major 0）**；待 Playwright（本地跳过）与负责人目标环境验收。
10. [P018 LLM Wiki 知识库与多 Agent 检索改造](plans/active/P018-llm-wiki-knowledge-spec.md)：2026-11-26 Phase 0 已 PASS 并 Coding Ready；Phase 1 Ticket 01（V49 Wiki 底座、双状态机、管理端读隔离与 `WikiScope` 检索门面）已按负责人授权实施并通过定向数据库/状态机/读隔离测试。下一步按 Ticket 02～07 推进（客服 Wiki 工具与 TOCTOU、Python 两步导航、V30 1:N 单一清理切换、策展 Worker、最小管理端 UI、评测基线与 Level C Review）；跨票合入门禁与负责人验收在 Ticket 07 收口。

## 活跃计划

[P017 统一模型网关](plans/active/P017-unified-model-gateway.md) · [T04 员工查询循环](plans/active/P017-T04-staff-query-loop.md) · [T04.1 三期实施](plans/active/p017-t041-full-delivery.md) · [T05 运营只读查询](plans/active/P017-T05-ops-readonly-query-spec.md) · [T06 审计异常处置](plans/active/P017-T06-audit-exception-readonly-spec.md) · [T07 角色感知](plans/active/P017-T07-role-aware-chat-ui-spec.md) · [T08 客服只读工具](plans/active/P017-T08-role002-workorder-conversation-spec.md) · [T09 财务明细](plans/active/P017-T09-finance-detail-readonly-spec.md) · [T10 看板/制度检索](plans/active/P017-T10-ops-dashboard-knowledge-spec.md) · [P018 LLM Wiki](plans/active/P018-llm-wiki-knowledge-spec.md)。T03 财务聊天和 T02 选单为继承基线，验证记录见网关计划。基线的同终点派单、制度对照、任务回执、风险评测与三小区滚动已通过本地完整门禁。真人试用与目标环境验收以实际证据为准。

## 接手提示

1. 读取 AGENTS.md、本文件并检查 `git status --short --branch`；保住现有工作区修改。
2. 根据用户目标读取对应归档计划、代码/测试/契约与必要权威章节，复用未变化的 Review、Readiness 和授权；不从历史快照恢复当前任务状态。
3. 要查历史验证、阶段授权或已关闭阻塞时，看相关计划、PR/CI 与 Git 历史（2026-10-12 CURRENT 快照已删除，可从历史提交找回）；Git 状态以实时查询为准。
4. 本地日志、截图和一次性测试产物按 [README 目录约定](../README.md#目录与产物)保存；有长期审查价值的材料按 [Review 目录约定](reviews/README.md)留存。
