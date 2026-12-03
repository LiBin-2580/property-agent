---
title: P010 M10 UAT 问题修复
status: Active
version: 1.0.23
owner: 项目负责人
created: 2026-09-09
last_updated: 2026-09-28
related_documents:
  - docs/09-delivery-plan.md
  - docs/08-quality-spec.md
  - docs/07-ai-agent-spec.md
  - tasks/completed/P010-uat-issue-tracker.md
---

# P010: M10 UAT 问题修复

## 1. 业务目标

修复 M8 UAT 测试及收口检查中发现的问题；P010-01～15 已完成代码与自动回归，下一次自然到期样本人工复验、正式录屏和签字完成后再进入 M9 性能与比赛交付。

## 2. 前置依赖

M8（人工 UAT 发现的问题）。

## 3. 范围

修复 `tasks/completed/P010-uat-issue-tracker.md` 中记录的 15 个问题：

| 编号 | 问题 | 严重程度 | 涉及模块 |
|---|---|---|---|
| P010-01 | 客服 Agent 无记忆系统 | P1 | Python Agent、Prompt |
| P010-02 | 前端缺验收按钮 | P1 | 前端、Java API |
| P010-03 | 知识库检索未传递给 LLM | P1 | Python Agent、Prompt |
| P010-04 | 业主账号房屋显示未绑定 | P1 | Java API |
| P010-05 | 前端对话展示知识来源不准确 | P2 | Python Agent、前端 |
| P010-06 | 管理端/维修端缺退出按钮 | P2 | 前端 |
| P010-07 | 前端缺新建工单入口 | P2 | 前端 |
| P010-08 | 双数据库易混淆 | P2 | 文档、Runtime 配置 |
| P010-09 | 管理端手机宽度下侧栏固定且不可折叠 | P1 | 前端布局 |
| P010-10 | 审计详情抽屉固定 560px 导致移动端裁切 | P1 | 前端审计页 |
| P010-11 | 缴费承诺成功后原对话没有确定性确认消息 | P1 | Java Agent Tool、客服消息 |
| P010-12 | 缴费承诺到期转换已实现但未接入生产每日扫描 | P1 | Java Collection Worker、WorkItem |
| P010-13 | Agent 转人工后对话无状态与页面提示 | P1 | Java Agent Tool、客服状态、管理端前端 |
| P010-14 | 中文短缴费查询无法命中知识文章 | P1 | Java 知识检索 |
| P010-15 | 真实 Payment 完成跟进 WorkItem 后缺 `WORK_ITEM_COMPLETED` 审计 | P1 | Java Billing/Collection/Operations 事务事件 |

## 4. 不在范围

- 不新增业务功能
- 不修改数据库结构（除非必要索引调整）
- 不涉及性能优化（留 M9）
- 不涉及 Agent 风险分级变更

## 5. 实施计划

实现前置门禁：本计划与 `tasks/completed/P010-uat-issue-tracker.md` 完成 Review 后，先处理 P1 条目。P010-01（Agent 记忆）和 P010-03（知识库结果进入 LLM）开始编码前，通知项目负责人切换 `Sol High`；其余条目按风险使用 Terra/Luna。P1 全部通过后重新执行浏览器 UAT，再录正式演示视频。

### M10-1：前端 UI 修复（P1 + P2 前端问题）

- [x] 添加工单验收按钮（P010-02；成功/退回、角色权限、状态冲突和重复操作自动验证通过）
- [x] 添加管理端/维修端退出按钮（P010-06；成功时失效 Session 并返回登录页，失败时保留认证状态并提示重试）
- [x] 修复前端对话展示知识来源（P010-05；页面字段来自真实 AgentReplySource，自动测试通过）
- [x] 添加新建工单入口（P010-07；按已确认权限与现有 API 实现，自动测试通过）
- [x] 管理端移动导航折叠/抽屉化（P010-09；Chrome/Edge 390×844 复测通过）
- [x] 审计详情抽屉增加移动端宽度约束（P010-10；手机 390px、桌面 560px 回归通过）

### M10-2：后端 API 修复（P1 后端问题）

- [x] 修复业主账号房屋显示未绑定（P010-04；列表按整页账号/房屋批量组装，避免 N+1）
- [x] 验证 API 返回正确的 units 数据及跨 Tenant/其他业主隔离

### M10-3：Agent 逻辑修复（P1 Agent 问题）

- [x] 修复知识库检索结果未传递给 LLM（P010-03）
- [x] 实现客服 Agent 有界对话上下文（P010-01；代码、自动验证和真实连续两轮 UAT 已完成）
- [x] 修改 Prompt 和节点逻辑
- [x] `record-payment-promise` 以来源对话可信房屋约束账单并同事务写入确定性确认消息，跨房屋/失败/暂停/接管/校验拒绝无假确认（P010-11）
- [x] `collection_daily_scan` 接入承诺到期转换与唯一跟进 WorkItem，失败由 WorkflowTask 重试（P010-12）
- [x] 客服转人工可信绑定源对话，同事务进入 `WAITING_STAFF`，管理端显示明确横幅（P010-13）
- [x] 缴费动作同义表达归一，保留三元组阈值/主题锚点/唯一领先 fail-closed 约束（P010-14）

实现边界：P010-01 不新增 Runtime 私有长期/语义记忆。每次 Run 通过 Java `query-context` 读取同一 Tenant/Community 下最近 10 条消息，每条内容最多 500 字符，并排除当前触发消息；历史仅进入本次进程内 Prompt，不写入 LangGraph Checkpoint。P010-03 在 `knowledge-search` 后进行第二次受控模型调用，Prompt 必须包含真实检索条目；回复 sources 只能由工具结果生成，空检索必须转人工，不得构造“知识库检索”等伪来源。

### M10-4：文档补充（P2 文档问题）

- [x] 补充双数据库说明文档（P010-08；Checkpoint DDL 使用 migration_role，Runtime DML 使用 agent_role）
- [x] 更新 README、.env.example 与启动/验证脚本

## 6. 验收标准

- [x] 原问题清单中的 8 个问题均完成代码与自动验证
- [x] 移动端 UAT 新增的 P010-09/10 完成代码、自动验证与 Chrome/Edge 390×844 复测
- [x] P010-11 来源对话可信房屋约束账单，承诺与确认消息原子成功、幂等不重复，ROLE-005 详情 API 返回确认消息
- [x] P010-12 通过生产 daily scan 入口验证 `RECORDED → DUE`、`followUpTaskId` 回写及重复扫描只产生一个 WorkItem
- [x] 工单可以正常验收（2026-09-13 管理端人工页面操作通过）
- [x] 客服 Agent 可以引用知识库回答问题（follow-up 最终独立 Review 通过；当前代码两轮 UAT 通过）
- [x] 客服 Agent 有有界对话上下文（follow-up 最终独立 Review 通过；当前代码连续两轮 UAT 通过）
- [x] 业主账号页面人工确认绑定房屋展示（2026-09-13 页面与隔离验证通过）
- [x] 管理端/维修端人工点击退出（2026-09-13 成功返回登录页）
- [x] P010-01/03 follow-up 修复通过针对性自动门禁（Java 检索单元/集成 12/12、Python 111/111、ruff/mypy；前端未改动，沿用 92/92）、最终独立 Review 和当前代码连续两轮 UAT

## 7. 影响文件

### 前端
- `apps/web/src/admin/workorders/WorkOrderDetailPage.vue`
- `apps/web/src/layouts/AdminLayout.vue`
- `apps/web/src/admin/audit/AuditEventPage.vue`
- `apps/web/src/layouts/RepairLayout.vue`
- `apps/web/src/admin/customerservice/ConversationDetailPage.vue`

### 后端
- `apps/server/src/main/java/com/propertyagent/server/identity/application/OwnerAccountApplicationService.java`
- `apps/server/src/main/java/com/propertyagent/server/agentbridge/controller/AgentToolController.java`
- `apps/server/src/main/java/com/propertyagent/server/collection/api/CollectionAgentToolService.java`
- `apps/server/src/main/java/com/propertyagent/server/collection/application/CollectionAgentToolServiceImpl.java`
- `apps/server/src/main/java/com/propertyagent/server/collection/application/PaymentPromiseApplicationService.java`

### Agent
- `agent-runtime/src/agents/customerservice/nodes.py`
- `agent-runtime/src/agents/customerservice/graph.py`
- `agent-runtime/src/agents/customerservice/state.py`
- `agent-runtime/src/agents/customerservice/prompts/cs-v1.txt`
- `agent-runtime/src/agents/customerservice/prompts/cs-answer-v1.txt`
- `agent-runtime/src/main.py`
- `agent-runtime/src/agents/risk_rules.py`

### Java 上下文查询
- `apps/server/src/main/java/com/propertyagent/server/customerservice/`
- `apps/server/src/main/java/com/propertyagent/server/agentbridge/controller/AgentToolController.java`
- `apps/server/src/main/java/com/propertyagent/server/knowledge/application/KnowledgeSearchServiceImpl.java`
- `apps/server/src/main/java/com/propertyagent/server/knowledge/repository/KnowledgeArticleRepository*.java`

### 文档
- `docs/05-system-design.md`
- `README.md`
- `.env.example`

## 8. 负责人

- 项目负责人：后端 API 修复、Agent 逻辑修复、文档补充
- 纵向业务负责人：前端 UI 修复

## 9. 风险与假设

### 风险
- 对话上下文会增加每次请求的查询和 Prompt 长度，因此固定最近 10 条、单条最多 500 字符，并受单 Run Token 上限约束
- 知识库检索结果传递可能增加 Prompt 长度

### 假设
- 必须新增 Prompt 捕获、空检索转人工、跨对话/跨 Tenant 隔离和消息条数/长度边界测试
- 问题修复不需要修改数据库结构
- Agent Prompt 修改不会影响已有的意图识别逻辑

## 10. Review 门禁

- [x] 项目负责人确认 8 个问题的复现、优先级和负责人（2026-09-09）
- [x] 全部 P1 条目已有针对性自动验证；P010-01/03 另有真实连续两轮客服 UAT
- [ ] 浏览器 UAT 重新通过并完成录屏（P010-01/03 客服链路已通过，M8 其余页面仍待验收）
- [ ] P010 完成后再关闭 M8/P009，随后进入 M9

## 11. P010-01/03 自动验证记录（2026-09-09）

- Java：`mvnw.cmd clean verify`（JDK 17）通过，683/683；追加跨 Tenant 用例后 `AgentToolE2EIntegrationTest` 24/24，通过最多 10 条、单条 500 字符、排除当前消息、跨对话和跨 Tenant 隔离。
- Python：`uv run pytest -q` 通过，101/101；6 个 P010 测试覆盖分类/回答 Prompt、真实 articleId/title/snippet、sources 一致、system/user JSON 隔离，以及上下文失败、空检索、检索失败和回答模型失败均不自动回复而转人工。
- Python 静态：`uv run ruff check src tests`、`uv run mypy src` 通过。
- Web/契约：OpenAPI 有效（72 个存量 warning）；Client 已重生成；Web typecheck、lint（0 error/43 个存量 warning）、92/92 测试和 build 通过。
- 独立 Review：首轮发现上下文失败未 fail closed 与 Prompt 数据边界测试不足；修复后第二轮复审 Approved，无 Blocking/P1/P2。
- 当日状态：P010-01/03 的真实服务连续两轮客服对话 UAT 已完成；当时尚未完成的 P010-02/04 与 P2 条目已在 2026-09-12 完成自动收口，见 §15。人工 UAT 未完成，因此 P010、M8/P009 仍不得关闭。

## 12. P010-01/03 真实连续 UAT 记录（2026-09-10）

- 环境：本地 Java API 8080、Agent Runtime 8081、Web；演示专用 MiMo Key 仅在本地 `.env`。
- 同一虚构业主、同一对话连续两轮：首轮询问物业费收费标准和到期处理；次轮询问“刚才咨询的是哪一项费用，以及在哪里查看到期日”。
- 两轮页面均显示客服 Agent 回复并进入“等待业主”；第二轮回复正确引用上一轮“物业费”主题。
- Java 日志两轮均出现 `query-context → knowledge-search → reply-message`，三项工具均 `EXECUTED`，两次 AgentRun 均 `SUCCEEDED`，没有 `create-work-item`。
- 对话 ID：`c8055c67-dd8b-4a8c-9b8b-fd9601e68126`；AgentRun：`df8aa821-d92f-40da-83a6-fa54dad85258`、`17c0b349-8ae2-4358-b97e-de57c50bad9c`。
- 本轮同时修复并验证：MiMo 结构化调用显式关闭 thinking；咨询分类先进入检索；检索词包含当前消息与同对话近期历史且不超过 200 字符；Java 无精确 LIKE 命中时按已发布知识三元组重叠保守回退。

## 13. UAT follow-up 独立 Review 与修复（2026-09-10）

- 首轮独立 Review 结论：Not Approved，0 Blocking、3 P1、3 P2。
- P1 修复：纯高置信非敏感咨询的 `ESCALATE` 由确定性代码归一化为先检索；知识检索后的回答模型显式 `max_retries=0`；自然语言回退要求至少 3 个不同三元组、业务主题锚点一致且只有唯一最高分候选，否则返回空并转人工。
- P2 修复：检索 query 按 Java UTF-16 code unit 限制 200；候选限制 100 条、每条正文最多读取 4000 字符；本文及状态文档撤回本轮“Approved/已关闭”表述。
- 自动证据：Python 全量 111/111、ruff/mypy 通过；完整 Graph 负向验证电梯困人、燃气泄漏、火灾不会进入知识检索；Java `KnowledgeSearchServiceImplTest` + `KnowledgeArticleIntegrationTest` 12/12，通过 hard-negative、并列候选、候选/正文边界和真实 PostgreSQL/RLS。
- 第二轮独立复审关闭前 5 项，剩余 1 P1 为 L3 高风险咨询可能被归一化；现已把 Agent Spec §7.4 清单抽到客服/维修共用规则并补 3 个完整 Graph 负向用例，等待最终复审。
- 第三轮最终独立 Review：Approved，未发现 Blocking/P1/P2；确认共用 L3 规则、完整 Graph 负向、普通咨询归一化、回答禁重试、hard-negative/并列降级、UTF-16 和候选边界全部关闭且无回归。
- 完整 Java：`mvnw.cmd -q clean verify` 执行 690 项，687 通过；3 项失败全部位于未改动的 `WorkerFailedTaskLifecycleIntegrationTest`，单独重跑仍 0/3。SQL 诊断显示 `claimBatch` 对已 seed 的 PENDING 任务返回 0，属于当前任务范围外的 Worker 测试/环境问题；本轮不扩大修改，完整门禁保持未通过并如实交接。
- 当日状态：P010-01/03 专项门禁、最终独立 Review 和连续两轮真实 UAT 均通过；当时完整 Java 被 3 项 Worker 测试阻塞。该阻塞与其余条目的最新结果见 §15；人工 UAT 未完成，P010、M8/P009 不得归档。

## 14. 当前代码连续两轮 UAT 记录（2026-09-10）

- 环境：本地 Web `5173`、Java API `8080`、Agent Runtime `8081`；通过真实 Chromium 浏览器操作业主端。
- 同一对话 `6d2d2f0b-da39-4585-9817-f5b7ac7a8c47` 连续两轮：首轮询问物业费收费标准及到期处理，第二轮追问“刚才咨询的是哪一项费用、在哪里查看到期日”。
- 两轮页面均显示客服 Agent `回答`，对话状态为“等待业主”；第二轮明确回答“物业费”并引用账单到期日信息。
- Java 工具审计两轮均为 `query-context → knowledge-search → reply-message`，全部 `EXECUTED`；AgentRun `ec213328-ec3d-4a13-9391-43dd19336e6e`、`fc7d3c86-172e-4127-ab5e-604e634aa41b` 均 `SUCCEEDED`；该对话新增 `failed_task=0`。
- UAT 期间发现并修复本机 Windows 系统代理污染：无显式代理时 HTTPX `trust_env=false`，避免本机 Java 请求被转发到代理 502；显式 `HTTPS_PROXY` 仍受支持。

## 15. 八项问题自动收口记录（2026-09-12）

- 代码提交：`e71b628`。
- P010-02：管理端工单详情补齐验收通过/退回；仅 ROLE-001/002 且状态为 `PENDING_INSPECTION` 可操作。Java 覆盖通过、退回、403、409 与重复操作，Web 权限测试通过。
- P010-04：OwnerAccountResponse 返回真实当前绑定的完整 units；详情、列表、其他业主与跨 Tenant 隔离集成测试通过。
- P010-05：Agent sources 由真实知识条目生成，页面按 articleId/title/snippet 展示；Python/Java/Web 自动证据通过，人工视觉确认待执行。
- P010-06：管理端和维修端增加退出按钮；即使注销接口失败，本地会话仍清理并返回登录页。
- P010-07：业主新建工单入口及提交可靠性测试已存在并通过；人工入口检查待执行。
- P010-08：README、`.env.example`、`start-dev.ps1` 和验证脚本完成双数据库/JDK 17/Docker 无拉取/Windows Redocly 排障收口；property_app Flyway 24.4 与 agent_runtime checkpoints 表已实查。
- 当前门禁：Java `clean verify` 692/692；P010 Java 专项 37/37；Python 111/111 + ruff/mypy；Web 95/95、P010 专项 9/9、typecheck/lint/build；OpenAPI 有效（72 个存量 warning）、Client 一致。此前 3 项 Worker 失败未在当前完整门禁复现。
- 当前状态：八项问题的代码和自动验证完成，但人工浏览器页面、移动端、Chrome/Edge、缴费承诺、录屏和负责人签字未执行。P010 保持 Active，M8/P009 不归档，不进入 M9。

## 16. 独立 Review follow-up（2026-09-12）

### Runtime 边界追加修复（已实现，独立复审已 Approved）

后续专项审查发现 2 P1/1 P2：服务进程仍持有迁移凭据，Checkpoint 失败时健康探针和启动脚本误报就绪。此前 Approved 不覆盖这些缺口。本轮把 DDL/授权移入独立初始化命令，Runtime 仅加载允许的低权限配置，增加数据库就绪探针与 503 拒绝，启动脚本以 HTTP/JSON 健康结果决定退出码。验证包括配置拒绝、环境过滤、初始化失败、断连、正常 Checkpoint 往返和启动失败退出码；无 Java/Web 业务改动，不重复其全量门禁。人工 UAT 保持 Pending。

- Review 结论：首轮 Not Approved，0 Blocking、3 P1、4 P2。
- 代码 `881f9dd`：Checkpoint 由 migration_role 启动期 DDL/授权，Runtime 连接使用 agent_role；真实库验证 agent_role 具备 Checkpoint DML、无 Schema CREATE、连接 property_app 被拒绝。
- 代码 `881f9dd`：内部注销失败不再伪装成功，本地保留认证状态并提示重试；成功路径才清理状态并跳转登录页。
- 代码 `881f9dd`：OwnerAccount 列表按整页 owner IDs 与 unit IDs 批量查询，新增测试确保批量端口只调用一次。
- 文档：Delivery Plan 统一为 `M8 → M10 → M9`，P010 全部使用 canonical ID；UAT 未记录账号/数据的前置项恢复为未完成；P009 删除过时页面状态。
- 验证：Java 693/693、Python 113/113、Web 95/95；ruff、mypy、typecheck、lint（0 error/43 个存量 warning）、build 和 PowerShell 语法通过。OpenAPI/Client 未改动，沿用同代码基线已通过结果。
- 代码 follow-up 复审：Approved，0 Blocking/P1/P2；确认三项代码问题全部关闭且未引入同级回归。
- 文档 follow-up 复审：Approved，0 Blocking/P1/P2；确认交付顺序、UAT 前置、canonical 编号、P009 状态与 evidence SHA 全部一致。
- 状态：代码与文档自动部分均 Approved；人工 UAT、录屏和签字仍 Pending，P010/M8/P009 不归档。

## 17. Runtime 凭据与就绪边界修复（2026-09-12）

第二轮审查追加 1 P1/1 P2 已修复：就绪检查增加 Saver 实连接探测与有界锁等待；退出码测试通过空实现变异验证敏感度。临时 PostgreSQL 验证单连接失效、重建恢复及全库断连，结果均符合预期。独立复审已 Approved，详见专项 evidence 第二轮记录。

后续专项审查 Not Approved（2 P1/1 P2）；上一轮 `881f9dd` 的 Approved 仅为历史记录，未关闭本节缺口。初始化已移到独立 `checkpoints.bootstrap` 命令，服务配置不再含 migration_dsn，限制运行角色/数据库，专属环境文件按白名单加载，启动器在创建服务子进程前剥离迁移与业务库配置。`/healthz` 实查存储，`/livez` 仅检查存活，存储不可用拒绝 Runtime 请求。启动器必须通过 HTTP/JSON 检查，支持 Java 字节数组健康响应。测试过程和精确数字见 `evidence/P010-runtime-boundary-fix.md`。修改已自动验证，独立复审已 Approved；人工 UAT、录屏及签字 Pending，不关闭 P009/P010，不启动 M9。

2026-09-12 最终独立复审 Approved（0 Blocking/P1/P2），代码 `2915f66`；Python 123/123，实连接故障及退出码变异验证通过。下一活动工作为 M5/M6/M7 跨模块只读 Review，不预设旧待接线记录仍是缺陷；人工 UAT 仍 Pending。

## 18. 桌面浏览器 UAT 与缴费承诺 follow-up（2026-09-13）

管理端、业主端、维修端桌面页面及 Chrome/Edge 检查通过。真实缴费承诺 UAT 发现跨 Agent 身份边界和金额抽取缺陷，已改为 CUSTOMER_SERVICE 父 Run 仅登记独立 COLLECTION 子 Run，子 Run 使用原始消息执行催缴工具，Java 继续以持久化 Agent 类型授权并拒绝超过未缴余额的承诺。最终账单 `BILL-20260913-000003`、PaymentPromise `dbacdb0c-89db-4599-8d3d-8021d53f3d90`，日期 `2026-10-20`、金额 `221.25`，父子 Run 均成功。Java 二次完整门禁 710/710，Runtime 128/128，Web 98/98；OpenAPI v1.1.6 和 Client 一致。承诺当前为 `RECORDED`，到期 WorkItem 尚未到触发日期；移动端、承诺到期人工跟进、录屏与签字仍 Pending，计划保持 Active。

## 19. UAT follow-up Review（2026-09-14）

首轮 Review 为 Not Approved（5 P1/2 P2）：交接与承诺可绕过对话/业主暂停及人工接管；承诺来源未与持久化 Run 绑定且来源字段退化为可选；账单-房屋可错配；结构化 Tool 拒绝可能被标为成功；多账单固定取第一张；多日期/金额可能误选；文档索引与追踪未传播。修复后，来源/账单必填且在幂等 claim 前校验，账单号精确选择且歧义 fail closed，Java 强制账单-房屋及余额不变量，Runtime 传播拒绝终态。受影响 Java 101/101、最终完整 714/714；Runtime 133/133；Web 98/98；OpenAPI/Client/typecheck/lint/build 通过。Review 结论 Approved，P009/P010 因人工遗留项继续 Active。

## 20. 移动端人工 UAT（2026-09-14）

Chrome 与 Edge 以 390×844 视口覆盖三角色登录和 14 个关键页面。业主端、维修端及管理端表格独立横向滚动通过；所有页面根节点均无横向溢出或运行时错误。管理端因固定 220px 侧栏无折叠入口而严重压缩内容，审计详情抽屉固定 560px 导致左侧 170px 被裁切，分别登记 P010-09/10。本轮不改实现，待完成两项前端修复后按相同视口复测；P010 保持 Active。

## 21. P010-09/10 修复与复测（2026-09-14）

管理端在 767px 以下将 220px 侧栏移出布局，使用“菜单/关闭”及遮罩控制，菜单跳转后自动关闭；审计抽屉宽度调整为 `min(560px, 100vw)`。源代码回归测试先 3 项失败后 10/10 通过；Web 全量 101/101、typecheck、lint（0 error/43 个存量 warning）和 build 通过。Chrome/Edge 390×844 各 5/5，主内容宽 374px、页面根宽 390/390、抽屉 390px；1440×900 桌面侧栏 220px、抽屉 560px。P010-09/10 已关闭，P010 仅因承诺到期人工跟进、正式录屏和签字继续 Active。

## 22. P010-11 缴费承诺确定性确认（2026-09-14）

旧承诺对话实查确认 5 条承诺消息没有 AGENT 消息，普通咨询则在 7 秒内正常回复，根因是 `record-payment-promise → finalize` 只有承诺副作用而非前端轮询。修复采用更强的 Java 原子边界：先读取来源对话可信房屋并约束目标账单，再由 ToolPipeline 同一事务写入 PaymentPromise 和确定性确认消息，消息使用可信 billNo/日期/金额及独立派生幂等键；确认失败会回滚承诺，跨房屋或业务拒绝不发送假确认，不扩大 COLLECTION 对通用 reply-message 的权限。跨房屋回归先复现 200 错误放行，修复后返回防枚举 404 且零承诺、零确认。Collection 49/49、Agent Tool E2E/Collection Security 与完整门禁均通过：Java 716/716、Python 130/130、Web 101/101、OpenAPI v1.1.7/Client 及静态/构建全绿。2026-09-14 进一步通过公开 API 创建独立 SMOKE 房屋/账单完成真实 Agent 冒烟：约 11 秒后 API 为 `RESULT / WAITING_OWNER`，Chrome 390×844 页面确认文本可见并留存截图；临时财务账号已停用。原有效承诺未被取消或改库。

## 23. P010-12 缴费承诺到期生产接线（2026-09-14）

收口检查发现 `PaymentPromiseApplicationService.transitionDuePromises()` 只有直接测试调用，生产 `CollectionDailyScanServiceImpl.handle()` 未接线，真实到期后不会自动创建跟进 WorkItem。回归测试先通过真实 daily scan 复现承诺保持 `RECORDED`，随后在每日扫描开始阶段接入到期转换；转换失败使 WorkflowTask 失败并按现有机制重试，不静默跳过。Review 又发现 daily scan 创建 WorkItem 后忽略承诺乐观更新失败，与缴费并发时可能留下已缴费但仍 `PENDING` 的错误待办。修复采用承诺行 `FOR UPDATE` 串行化，检查每次承诺更新结果；缴费随后完成时把关联活跃 WorkItem 同事务置为 `DONE` 并发布 `WORK_ITEM_COMPLETED` 审计。强制交错验证缴费线程等待 daily scan，最终承诺 `FULFILLED`、WorkItem `DONE`、审计唯一。Collection 51/51、受影响 65/65，完整门禁 Java 718/718、Python 130/130、Web 101/101、OpenAPI/Client 与静态/构建全部通过。真实日期人工复核仍 Pending，不改时钟或业务库冒充通过。

## 24. P010-13/14 客服转人工提示与短中文检索（2026-09-14）

排查确认普通低置信度客服升级创建 `L3_CASE`，不能按 `type=CONVERSATION` 单独识别。Java `create-work-item` 现以持久化 CUSTOMER_SERVICE AgentRun 绑定源 conversationId，在幂等 claim 前执行接管/暂停门禁和来源校验，并在同一事务创建 WorkItem、执行 `OPEN → WAITING_STAFF`；状态更新递增 version，幂等重放不重复。错绑与人工接管均 409 且零 WorkItem/零幂等副作用。管理端仅在 `WAITING_STAFF + AGENT_ACTIVE` 时显示“Agent 已转人工”横幅。

短中文查询没有降低 `MIN_SHARED_NGRAMS=3`，而是在三元组生成前把“怎么交/如何支付/缴纳”等缴费动作同义表达归一；因此“物业费怎么交”可唯一命中真实缴纳方式文章，而同主题计费说明、跨主题停车费文章和并列候选仍 fail closed。回归先分别复现状态仍 OPEN、短查询返回空，修复后完整门禁通过：Java 724/724、Python 130/130、Web 102/102、OpenAPI/Client、typecheck/lint/build 全绿。真实 MiMo 链路约 9 秒返回带真实来源的 Agent 回答并进入 `WAITING_OWNER`；随后发送“嘿嘿嘿”进入 `WAITING_STAFF`、创建唯一 `L3_CASE/PENDING`，Edge 管理端横幅和业主端回复均完成截图验证。

2026-09-15 Review follow-up 发现 4 P1/1 P2：缴费归一可能把记录/状态误命中方式文章；门禁后并发接管仍存在写入窗口；客服 WorkItem 缺 objectId 返回 500；客服 Run 可创建跨域 WorkItem 类型；两张截图受 `evidence/` 忽略。修复以四个失败回归复现，随后增加缴费子意图证据门禁、客服 `L3_CASE/CONVERSATION` 白名单及 objectId 校验、最终状态更新 `AGENT_ACTIVE` 条件，并用锁存器强制并发交错确认 WorkItem/幂等记录整体回滚。真实正向“物业费怎么交”仍回答，负向“物业费缴费记录在哪里看”不误答并转人工。截图在最终提交前显式纳入版本控制。

Review follow-up 专项验证通过：Agent Tool E2E 36/36、知识库集成 9/9、知识检索单元 8/8，共 Java 53/53；Web 102/102、OpenAPI/Client/typecheck/lint/build 通过，Python 未改动并沿用同基线 130/130。最终 `npm run verify` 的 Java 阶段执行 729 项，726 通过；3 项失败全部位于未修改的 `WorkerFailedTaskLifecycleIntegrationTest`，单独重跑仍 0/3，表现为 workflow task 保持 `PENDING`、Worker 未进入 handler。本轮不扩大到 workflow 修复，完整门禁如实保持未通过并作为独立后续项交接。

## 25. P010-12 真实日期复核与 P010-15（2026-09-15）

10:08 启动 Java 后，既有生产 `collection_daily_scan` 任务按真实 `available_at=09:00` 自动执行成功：承诺 `RECORDED → DUE`、创建唯一 `COLLECTION/PENDING` WorkItem，并存在 `WORK_ITEM_CREATED` 审计。10:16 使用 ROLE-003 通过公开 `POST /payments` 正常登记 25 元，账单进入 `PAID`、承诺进入 `FULFILLED`、WorkItem 进入 `DONE`，公开 API 与数据库一致。

验收未通过：目标 WorkItem 的 `WORK_ITEM_COMPLETED` 审计为 0 条，管理端审计筛选同样 No Data；服务日志只记录 `work_item_completed`。当前自动并发测试直接调用 `promiseService.fulfillPromisesByBillId`，没有覆盖真实 `BillingApplicationService → BillPaidEvent(BEFORE_COMMIT) → BillingEventListener → WorkItemService 发布嵌套 OperationsEvent` 路径。登记 P010-15，必须先补公开 Payment 集成回归并修复同事务审计，再重新验证；不得把 `FULFILLED + DONE` 部分成功冒充总体通过。

## 26. P010-15 Payment 完成审计原子性修复（2026-09-15）

公开 `POST /payments` 集成回归先稳定复现：HTTP 201，账单/承诺/WorkItem 分别进入 `PAID/FULFILLED/DONE`，但目标 WorkItem 的 `WORK_ITEM_COMPLETED` 为 0。根因是 `BillingEventListener` 已处于 `BillPaidEvent` 的 `BEFORE_COMMIT` 监听阶段，`completeIfActive()` 再发布嵌套 `OperationsEvent` 时，该轮事务同步不会再次消费新事件。

最小修复仅调整 WorkItem 完成路径：状态更新成功后直接调用 `AuditEventService.append()`，使完成审计加入同一事务；WorkItem 创建路径和其它 Operations 事件保持不变。新增反向回归强制完成审计写入失败，确认公开 Payment 返回 5xx，且账单仍 `CONFIRMED_UNPAID`、Payment 为 0、承诺仍 `DUE`、WorkItem 仍 `PENDING`，证明业务状态与审计同成同败。受影响回归 `BillingPaymentIntegrationTest` 10/10、`CollectionIntegrationTest` 51/51、`WorkItemServiceTest` 3/3、`WorkItemPostgreSQLIntegrationTest` 4/4，共 68/68。统一 `npm run verify` 最终全绿：Java 731/731、Python 130/130、Web 102/102，OpenAPI/Client、typecheck、Lint、build 均通过；此前 Worker 生命周期 3 项既有失败本轮未复现。

原 2026-09-15 真实样本已经完成且缺失事件不能追补为当时事实；当前真实库也没有第二个 `DUE + 未缴 + PENDING` 样本，因此不直接改业务表制造“复验通过”。下一次自然到期样本缴清后，仍需人工确认管理端出现唯一 `WORK_ITEM_COMPLETED / PENDING → DONE`，作为最终 UAT 证据。

## 27. P010-15 独立 Review（2026-09-15）

Review 未发现代码 Blocking/P1/P2。首次文档复核发现 1 个 P2：Quality Spec 的 `TEST-COL-008` 尚未把公开 Payment 入口和审计失败整事务回滚纳入权威验收范围。现已在 Quality Spec v1.3.10 补齐公开 `POST /api/v1/payments → BillPaidEvent BEFORE_COMMIT` 成功路径，以及强制 `WORK_ITEM_COMPLETED` 审计失败时账单、Payment、承诺和 WorkItem 全部回滚的负向要求；Review 结论为 **Approved**。

P010-15 已完成代码、自动回归、统一门禁和独立 Review。原真实样本的历史审计缺失不追补，下一次自然到期样本的管理端人工复验、正式录屏和验收签字继续 Pending，因此 P009/P010 保持 Active。

## 28. 任务追踪表归档处置（2026-09-28）

项目负责人指示将 `tasks/completed/P010-uat-issue-tracker.md` 归档。P010-01～15 的代码和自动验证已完成；自然到期样本人工复验、正式录屏和签字仍 Pending。本次是追踪表的负责人指示归档，不表示手工验收通过，也不关闭 M8/P009；本计划中相关门禁与全局待办保持原结论。
