---
title: 物业 Agent V1 交付计划
status: Active
version: 1.1.2
owner: 项目负责人
reviewers:
  - 纵向业务负责人
last_updated: 2026-11-19
last_reviewed: 2026-09-20
source_of_truth_for:
  - 完整 V1 的交付里程碑与总体顺序
  - 纵向业务增量的范围、依赖与负责人
  - 每个交付里程碑的验收与完成定义
related_documents:
  - docs/00-index.md
  - docs/02-v1-prd.md
  - docs/03-product-design.md
  - docs/04-domain-model.md
  - docs/05-system-design.md
  - docs/06-api-contract.yaml
  - docs/07-ai-agent-spec.md
  - docs/08-quality-spec.md
  - docs/traceability-matrix.md
  - docs/PLANS.md
  - docs/CURRENT.md
  - docs/plans/completed/P001-full-project-documentation-system.md
  - docs/decisions/ADR-002-agent-risk-levels.md
  - docs/decisions/ADR-003-langgraph-agent-runtime.md
  - docs/decisions/ADR-006-multi-end-web-architecture.md
  - docs/decisions/ADR-009-postgresql-multitenancy.md
  - docs/decisions/ADR-010-outbox-internal-http.md
  - docs/decisions/ADR-012-infrastructure-security-reliability.md
  - docs/decisions/ADR-013-internal-service-auth.md
---

# 物业 Agent V1 交付计划

## 1. 文档目的与边界

本文档把完整 V1（Active PRD、Product Design、Domain Model、System Design、API Contract、AI Agent Spec、Quality Spec 与 Traceability Matrix 已确认的事实）拆分为可独立验收的纵向业务增量里程碑，定义每个里程碑的业务目标、前置依赖、范围、负责人、影响文件、API、Migration、交付物、自动检查、人工验收、回归范围和完成定义。

本文档不重新定义产品范围、页面行为、状态机、API 字段、Agent 行为或测试方法；这些事实分别以对应 Active 文档为唯一权威来源。本文档只定义"按什么顺序、分几块、谁来交付、如何验收"。

具体实施仍由每个里程碑对应的独立 ExecPlan（按 `docs/PLANS.md` 创建）驱动；本文件不替代 ExecPlan，也不虚构尚未确认的验证命令。本文档为 `Review`，经独立 Review 修正一致性并确认后转为 `Active`，此后才能驱动第一个实现 ExecPlan 的创建。

## 2. 交付策略与原则

### 2.1 纵向业务增量，而非横向技术分层

每个里程碑交付一个可独立验收的业务闭环（可观察的用户价值），而不是"先做完所有表、再做所有接口、最后做所有页面"。横向的工程底座（仓库骨架、数据库、CI、统一验证命令）只作为第一个里程碑存在，且不得扩大为业务范围。

### 2.2 每块可独立验收

每个里程碑的完成定义与 Quality Spec 功能完成级 DoD 对齐：覆盖的 `AC` 全部通过自动化测试或人工验收、关联状态机与权限测试通过、涉及 Agent 的 eval 通过、页面冒烟完成、审计与时间线可查。

### 2.3 依赖驱动的串行与并行

依赖链上的里程碑串行推进；无依赖关系的里程碑可以并行，由两名成员分别承担（见第 6 节并行策略）。

### 2.4 与质量体系的对应

- 每个里程碑的自动检查直接引用 Quality Spec 的 `TEST-xxx` 编号（Quality Spec §21 索引为唯一来源）。
- 每个里程碑的人工验收引用 Quality Spec §16 人工验收流程与 PRD 黄金场景脚本。
- 里程碑级 DoD（Quality Spec §3.3）只由最后一个交付收尾里程碑（M9）承担。

### 2.5 负责人分工与排期

项目负责人已于 2026-08-07 确认按业务纵向链路分工（关闭 `BLK-DEL-002`），2026-08-21 团队调整后当前分工：

- **项目负责人**：工程底座（后端与数据库）、基础链路（M2、M3，已完成）、Agent 运行时底座与客服 Agent（M4 全部，含 Subgraph 与 eval）、智能追缴（M7）、operations/审计/看板（M8 公共部分）、性能与恢复演练（M9）。
- **纵向业务负责人**：账单与缴费（M6，已完成）、报修链路与维修 Agent 及 L2 审批（M5 全部，含 approval，2026-08-26 从项目负责人接手）、Agent 治理页面与黄金场景脚本（M8）、人工验收与演示（M9）。
- **纵向业务负责人**：账单与缴费（M6）、Agent 治理页面与黄金场景脚本（M8）、人工验收与演示（M9）。

各里程碑内的具体任务拆分与先后顺序由对应 ExecPlan 确认，不改变本文档的业务范围。排期按 4 周倒排：串行总量约 38—53 人日，关键路径（依赖链）约 34—47 人日，双人并行下可压缩至 4 周（约 58 人日容量）内完成。

## 3. 总体里程碑视图

| 里程碑 | 名称 | 业务目标（US） | 前置依赖 | 是否含 Agent | 建议工期 |
|---|---|---|---|---|---|
| M1 | 工程底座与验证基线 | 代码初始化门禁，无可观察业务价值 | 无（编码就绪评审通过后） | 否 | 3—5 人日 |
| M2 | 身份与基础台账 | US-001、US-002 | M1 | 否 | 5—7 人日 |
| M3 | 知识库与客服对话人工闭环 | US-003（人工部分） | M2 | 否 | 3—4 人日 |
| M4 | Agent 运行时底座与客服 Agent | US-003（Agent 部分） | M3 | 是（AGENT-001） | 6—8 人日 |
| M5 | 报修工单闭环与 L2 审批 | US-004 | M4 | 是（AGENT-002） | 5—7 人日 |
| M6 | 账单与缴费 | US-005、US-006 | M2 | 否（人工专属） | 4—6 人日 |
| M7 | 智能追缴与争议 | US-007 | M4、M5、M6 | 是（AGENT-003） | 5—7 人日 |
| M8 | Agent 治理、审计与运营看板 | US-008、US-009、US-010 | M5、M7 | 否（整合验证） | 4—5 人日 |
| M10 | UAT 问题修复 | M8 UAT 缺陷修复 | M8 | 否（缺陷修复） | 2—3 人日 |
| M9 | 容量、性能与比赛交付 | 里程碑级 DoD | M8、M10 | 否（全量回归） | 3—4 人日 |
| M11/P012 | 业主与维修微信小程序增量 | 现有 US-002～005 的新渠道 | M5、M6、M8；P012-0 文档就绪 | 否（只展示既有 Agent 结果） | 5—8 人日 |

依赖关系：`M1 → M2 → M3 → M4 → M5 → M7 → M8 → M10 → M9`，以及 `M2 → M6 → M7`。M10 是 M8 人工 UAT 发现问题的修复门，必须在 M8/P009 关闭和 M9 开始前完成。

## 4. 里程碑详细定义

### M1 工程底座与验证基线（代码初始化）——已完成（2026-08-12）

> 状态：✅ 已完成。P002 执行完毕，交付物全部验证，`BLK-QS-002`、`BLK-QS-003` 已关闭。详见 `docs/plans/completed/P002-m1-engineering-foundation.md` 与 `docs/CURRENT.md`。

#### 业务目标

建立可启动、可验证的 monorepo 工程骨架，关闭代码初始化门禁：精确依赖与锁文件、统一验证命令、浏览器兼容性冻结版本（`BLK-QS-002`）、性能测试基准与工具（`BLK-QS-003`）、真实 PostgreSQL 集成与 模型网关 联调前提。本里程碑不交付业务功能，不改变业务含义。

#### 前置依赖

- 编码就绪评审通过（本文件转 `Active` 后执行，P001 里程碑 7 验收条件）；
- 第一个实现 ExecPlan（P002）创建并获准执行。

#### 范围

- 按 System Design §3 建立目录：`apps/web/{admin,repair,owner,shared}`、`apps/server`、`agent-runtime/{orchestrator,agents,model_gateway,tool_client,checkpoints}`、`packages/api-client`、`infra/{compose,nginx}`；`tests/` 按服务目录挂靠（如 `apps/server/src/test`、`tests/agent-eval/`），`migrations/` 由 `apps/server` 的 Flyway 资源目录管理。
- `infra/compose`：PostgreSQL 18.x（`property_app` 业务库 + `agent_runtime` Checkpoint 库）、S3-compatible 对象存储模拟、Nginx；local 环境一键启动。
- 数据库：Flyway 基线 Migration、`application_role`/`migration_role`/`agent_role` 角色与 `FORCE RLS` 基础框架、种子 Tenant/Community 初始化。
- 认证骨架：Spring Boot 服务端 Session（PostgreSQL 存储）、Argon2id、CSRF；Python FastAPI Runtime 骨架与 `serviceAuth`（HMAC，ADR-013）签名/验签基础设施。
- 统一验证命令落地为单一入口，README、CI、System Design 与本文件共同引用（System Design §17）。
- CI 骨架：静态检查与构建、Spring Modulith 结构验证、OpenAPI 3.1 规范校验、依赖漏洞与密钥扫描。
- 冻结并记录：浏览器兼容性版本（`NFR-UX-003`）、性能测试工具与数据集基准（`TEST-PERF-001/002`）。
- 模型网关 联调：Model Gateway 最小连接验证（可先用 mock 网关占位，真实密钥联调按实现门禁推进）。

#### 负责人

项目负责人、纵向业务负责人（项目负责人：后端与数据库骨架；纵向业务负责人：前端与 CI 骨架；具体分工在 P002 中确认）。

#### 影响文件

- 新增：`apps/**`、`agent-runtime/**`、`packages/api-client/**`、`infra/**`、`tests/**`、CI 配置、锁文件、`README.md`（安装运行节）、`.env.example`（补齐）。
- 更新：`docs/CURRENT.md`、`docs/08-quality-spec.md`（若冻结版本/基准需回填）、`CHANGELOG.md`（工程骨架用户可见变化）。

#### API

无新增业务 API。内部契约验证：`serviceAuth` 签名校验（ADR-013）、`agent-runtime` 内部端点占位。

#### Migration

- 基线 Migration：Tenant/Community 种子、账号表与 Session 表、角色表、RLS Policy 与角色授权（对应 System Design §8.4）。
- 明确不含任何业务实体表（楼栋、工单、账单等均不在本里程碑建立）。

#### 交付物

- 三服务（Web/API/Agent Runtime）可本地启动并通过健康检查；
- Flyway 空库升级成功，`application_role` 下 RLS 生效；
- 统一验证命令可一键执行全部静态检查；
- CI 流水线首个绿色构建；
- 浏览器兼容性冻结版本与性能基准记录在案（关闭 `BLK-QS-002`、`BLK-QS-003`）。

#### 自动检查

- 静态检查与构建（Quality Spec §5）；`TEST-MIG-001`（空库升级）；`TEST-CON-001`（OpenAPI 校验）；`TEST-CON-004`（serviceAuth 契约，若占位实现）。

#### 人工验收

- 两名成员各自按 README 从零启动 local 环境成功；
- 浏览器打开 Web 骨架页并确认 Nginx 同源代理与登录页占位可访问。

#### 回归范围

不适用（首个里程碑，无历史业务）。

#### 完成定义

- 上述交付物全部可验证，且 `BLK-QS-002`、`BLK-QS-003` 关闭；
- 未引入未批准的生产依赖；
- 精确依赖与锁文件已提交，README 安装运行节与实际命令一致。

### M2 身份与基础台账——已完成（2026-08-19）

> 状态：✅ 已完成。P003 执行完毕，交付物全部验证，人工验收通过（US-001/US-002 + 安全演示），`BLK-DEL-003` M2 部分关闭。详见 `docs/plans/completed/P003-m2-identity-and-ledger.md` 与 `evidence/P003-M2-6-evidence.md`。

#### 业务目标

完成 US-001（初始化物业组织与基础台账）与 US-002（业主登录与自助查询）的人工部分：内部账号与角色、楼栋房屋与业主台账、Excel 整批导入、业主账号与登录、管理端和业主端登录入口。租户隔离四层防线（System Design §7.2）前三层完整落地，第四层跨 Tenant 负向测试自本里程碑启动、M8 全入口收口。

#### 前置依赖

M1。

#### 范围

- `apps/server`：`identity`、`property`、`importjob` 三个 Spring Modulith 模块；最小 Outbox + Worker 任务领取骨架（ADR-010/System Design §10.1 最小集：任务表、租约领取、at-least-once 执行，用于 Excel 导入异步校验；定时调度与重试退避仍属 M5 及后续）；
- 内部账号登录/退出/停用/密码重置、多角色授权、业主账号创建与登录（`FR-ADM-001/002/003/006`）；
- Community/楼栋/房屋维护、业主联系人、房屋与业主绑定与主要缴费责任人（`FR-ADM-004/005/010`）；
- Excel 模板、上传、逐行校验、预览、错误报告与整批确认（`FR-ADM-007/008/009`，状态机 `STATE-IMP-001`）；
- RLS 与字段级授权：维修人员数据范围、业主绑定范围、账号停用会话撤销；
- 管理端页面：PAGE-AUTH-001、PAGE-ADM-001~005、PAGE-HOME-001（骨架）；业主端：PAGE-AUTH-002、PAGE-OWN-001（房屋摘要骨架）。

#### 负责人

项目负责人（含管理端与业主端页面；页面随业务模块交付）。

#### 影响文件

- 代码：`apps/server`（identity/property/importjob 模块）、`apps/web/admin`、`apps/web/owner`、`packages/api-client`。
- 文档：实现涉及需求变化时按 P001 §8 传播；本里程碑完成时更新 `docs/CURRENT.md`；必要时回填 `docs/00-index.md`。

#### API

API Contract tag：`auth`、`admin-accounts`、`community`、`imports`、`files`（导入文件下载）。典型操作：`internalLogin`、`internalLogout`、`createInternalAccount`、`disableInternalAccount`、`createOwnerAccount`、`ownerLogin`、`createBuilding`、`createUnit`、`createBinding`、`updateBinding`、`downloadImportTemplate`、`uploadImport`、`revalidateImport`、`confirmImport`、`listImportErrors`。

#### Migration

- `identity`：内部账号、角色分配、业主账号、Session；
- `property`：楼栋、房屋、业主联系人、房屋绑定（时态关系）；
- `importjob`：导入批次、逐行错误；
- 对应唯一约束（V1 单 Community、主要缴费责任人唯一）、RLS Policy 与索引。

#### 交付物

- 管理端可完成：创建账号与角色、维护台账、上传并确认 Excel 导入、查看导入错误报告；
- 业主可用手机号密码登录业主端并看到绑定房屋摘要；
- 任一 Tenant 越权与维修越权在集成测试中被拒绝（`AC-001/002/003/004/005`、`AC-028` 绑定与责任人部分）。

#### 自动检查

`TEST-IDN-001`、`TEST-IMP-001/002`、`TEST-SEC-001~005`、`TEST-SM-001`、`TEST-MIG-001~005`、`TEST-CON-001/002/003`。

#### 人工验收

- 按 PRD `US-001` 完整走一遍：建账号→维护台账→下载模板→导入→错误报告→整批确认；
- 按 `US-002` 业主登录查看本人房屋；经理查看导入批次与审计入口。

#### 回归范围

登录/会话/RLS 变更影响后续全部里程碑；M3 起每个里程碑回归登录与台账基础查询。

#### 完成定义

- `FR-ADM-001~010` 对应矩阵行保持 `Ready` 且实现满足映射；
- 覆盖 `AC-001、002、003、004、005、028`（绑定与责任人部分）通过自动化测试或人工验收记录；
- 功能完成级 DoD（Quality Spec §3.2）满足。

### M3 知识库与客服对话人工闭环——已完成（2026-08-21）

> 状态：✅ 已完成。P004 执行完毕，交付物全部验证，人工验收通过（US-003 人工链路 + AC-008 框架 + AC-031），`BLK-DEL-003` M3 部分关闭。详见 `docs/plans/completed/P004-m3-knowledge-and-customer-service.md` 与 `evidence/P004-M3-6-evidence.md`。

#### 业务目标

完成 US-003 的人工部分：知识库发布管理、业主消息与客服对话、多意图标注（人工确认）、客服补录、人工接管与归还、客服账单摘要可见性。本里程碑不含 Agent 自动化，客服 Agent 在 M4 接入。

#### 前置依赖

M2。

#### 范围

- `apps/server`：`knowledge`、`customerservice` 模块（对话、消息、意图、接管控制）；
- 知识库条目创建/编辑/发布/停用（`FR-CS-001`，状态机 `STATE-KB-001`）；
- 业主消息提交与历史对话、客服补录并标明来源（`FR-CS-002`）、消息不可变与渠道记录（`FR-CS-009`）；
- 客服接管/归还与接管期间 Agent 写操作拒绝的框架（`FR-CS-008`、状态机 `STATE-CS-001`；接管/归还状态由 customerservice 对话控制表承载，AgentControl 全量能力与表结构由 M4 建立）；
- 客服账单摘要接口与字段级授权（`FR-CS-010`）；
- 管理端：PAGE-KB-001、PAGE-CS-001、PAGE-CS-002（接管交互）；业主端：PAGE-OWN-003（消息）。

#### 负责人

项目负责人（含管理端与业主端页面；2026-08-20 由纵向业务负责人变更为项目负责人，团队调整，P004 §14 决策 3）。

#### 影响文件

- 代码：`apps/server`（knowledge/customerservice）、`apps/web/admin`、`apps/web/owner`。
- 文档：按需更新 `docs/CURRENT.md`。

#### API

API Contract tag：`knowledge`、`conversations`、`owner-conversations`。典型操作：`createKnowledgeArticle`、`publishKnowledgeArticle`、`disableKnowledgeArticle`、`createOwnerConversation`、`createOwnerMessage`、`createStaffMessage`、`listConversations`、`getConversation`、`takeoverConversation`、`releaseConversation`、`getCustomerServiceBillSummary`。

#### Migration

- `knowledge`：知识库条目与版本（发布事件）；
- `customerservice`：对话、消息、意图、对话控制（接管状态）；
- 不可变消息约束、审计关联字段。

#### 交付物

- 经理可发布/停用知识条目；客服可补录、接管、归还对话；业主可发消息并查看历史；
- 客服查看业主资料时仅可见 `FR-CS-010` 允许的账单摘要字段（`AC-031`）；
- 接管后系统拒绝 Agent 写操作（`AC-008` 框架，Agent 接入前以门禁测试证明）。

#### 自动检查

`TEST-KB-001`、`TEST-CS-001`、`TEST-SM-002`、`TEST-SM-003`、`TEST-SEC-010`、`TEST-CON-001/002/003`。

#### 人工验收

- 知识条目发布后业主端可见对应回答内容（人工消息通道验证）；
- 客服接管后界面明确显示人工控制状态。

#### 回归范围

登录、台账基础查询、RLS（客服跨 Tenant 负向）。

#### 完成定义

- `FR-CS-001/002/008/009/010` 对应矩阵行满足；
- `AC-008`（接管拒绝）与 `AC-031`（账单摘要字段）通过；
- 功能完成级 DoD 满足。

### M4 Agent 运行时底座与客服 Agent

#### 业务目标

完成 US-003 的 Agent 部分：建立独立 Python LangGraph Agent Runtime 与 Java Tool API 门禁管线，接入客服 Agent（AGENT-001），实现意图识别、追问、基于已发布知识库的回答、低置信度/投诉转人工，以及 L1/L2/L3 风险门禁框架（`FR-AGT-001~004` 的基础版本）。本里程碑是后续维修 Agent（M5）与财务追缴 Agent（M7）的公共底座。

#### 前置依赖

M3（对话与知识库事实）与 M1（Runtime/数据库/认证骨架）。

#### 范围

- `agent-runtime`：Orchestrator 顶层图、Model Gateway（deepseek-flash、超时/重试/限流/结构化输出）、tool_client、Checkpoint（agent_runtime 库）；
- `apps/server`：`agentbridge` 模块（Outbox 登记、Agent Run 投递、Tool API、恢复回调、工具门禁）、`workflow` 模块（Run 生命周期动作）；
- L1/L2/L3 门禁管线：JSON Schema 校验、白名单、Tenant/角色/数据范围、状态与版本、AgentControl 暂停/接管检查、幂等业务命令、审计（Agent Spec §4.1）；
- `serviceAuth` 内部服务认证完整落地（`ADR-013`）；
- 客服 Agent（AGENT-001）Subgraph：意图识别、追问、knowledge-search、query-context、reply-message、create-work-item；接管期间只读建议；
- 固定 eval 首批：`tests/agent-eval/` 意图识别与知识库回答用例组（`TEST-AGENT-001/002`）；
- 管理端：PAGE-CS-002 的 Agent 处理中/等待人工状态展示、PAGE-AGT-002（Agent 暂停与失败任务骨架）。

#### 负责人

项目负责人（M4 全部范围统一执行：Agent 运行时底座与 agentbridge 门禁管线、客服 Agent Subgraph 与 eval 首批；2026-08-21 团队调整，P006 决策 1）。

#### 影响文件

- 新增：`agent-runtime/**` 实现、`tests/agent-eval/`、`packages/api-client`（agent-tools/agent-runtime 生成类型）。
- 修改：`apps/server`（agentbridge/workflow 模块）、`apps/web/admin`（客服与 Agent 控制页）。

#### API

API Contract tag：`agent-tools`、`agent-runtime`、`tasks`（部分）。典型操作：`submitAgentRun`、`resumeAgentRun`、`getAgentRun`、`agentQueryContext`、`agentKnowledgeSearch`、`agentReplyMessage`、`agentCreateWorkItem`。

#### Migration

- `agentbridge`：Outbox、Agent Run、幂等键表；
- `operations`：WorkItem 与失败任务表（本里程碑先建 L3/失败转人工所需最小集合）；
- `agent_runtime` 库：LangGraph Checkpoint 表；
- AgentControl 表（对话接管/暂停范围）。

#### 交付物

- 业主发送消息后，客服 Agent 在 10 秒内展示处理中/回答/追问/等待人工状态（`AC-006/007` 可观察）；
- 无依据或投诉场景创建人工任务且不编造回答（`AC-007`）；
- 接管期间 Agent 写工具被拒绝（`AC-008` 全链路）；
- eval 意图识别与知识库回答达到 Agent Spec §12.2 阈值。

#### 自动检查

`TEST-AGENT-001/002`、`TEST-CON-004/005`、`TEST-AGT-001`（门禁管线）、`TEST-SM-003`（接管/暂停下写工具拒绝）、`TEST-REL-001/002`（幂等与失败接管）、`TEST-MIG-001~005`。

#### 人工验收

- 按 PRD §13 黄金脚本前 3 步（业主发消息→意图识别→转人工/追问）人工走查；
- 模型网关 真实网关联调一次（mock 网关先行，Quality Spec 假设 1）。

#### 回归范围

M2/M3 全部；对话接管、消息、知识库发布链路。

#### 完成定义

- `FR-CS-003~007` 与 `FR-AGT-001~004`（基础版本）矩阵行满足；
- `AC-006/007/008` 通过；eval 阈值达标；
- 功能完成级 DoD 满足。

### M5 报修工单闭环与 L2 审批

> **State: 实现与自动验证完成，等待最终 Review 和真实浏览器人工验收（2026-08-29）**——M5-0~M5-8 全部实现，Java 273/273、前端 65/65、Python 65/65、对抗 eval（mock gateway 确定性门禁）全部通过。证据 `evidence/P007-M5-8-evidence.md`。

#### 业务目标

完成 US-004：报修创建、信息补充、维修 Agent 分类与风险判定、L1 自动派单、L2 审批派单、接单/处理/完工、物业验收、业主反馈与重开、取消与驳回、超时提醒。本里程碑建立 L2 审批（approval 模块）与审批队列页面，供 M7 复用。

#### 前置依赖

M4（Agent 底座与门禁）。

#### 范围

- `apps/server`：`workorder`、`approval` 模块，`workflow` 模块（派单/终止等跨聚合动作）；
- Java Worker 定时任务骨架在本里程碑建立（审批 24 小时过期扫描、工单超时提醒扫描），M7 每日欠费扫描复用同一调度与租约机制；
- 工单状态机 `STATE-WO-001` 全部转换与负向用例；业主取消申请；客服/经理驳回；终止不可重开；
- 维修 Agent（AGENT-002）：分类、L3 风险判定（`FR-WO-006` 清单）、人员推荐、L1 自动派单（`FR-WO-005` 全部条件）、L2 审批派单（request-approval）；
- L2 审批生命周期：`STATE-APR-001` 全部转换、24 小时过期、对象变化失效、撤回、退回关联新请求、财务领域角色约束（`FR-AGT-005` 基础）；
- 超时提醒（`FR-WO-011`）与配置；
- 维修移动端：PAGE-WO-003；管理端：PAGE-WO-001/002、PAGE-AGT-001；业主端：PAGE-OWN-004。

#### 负责人

纵向业务负责人（M5 全部范围：approval 审批模块、workorder 与维修 Agent、维修端页面；2026-08-26 从项目负责人接手，P007 决策 1 更新）。

#### 影响文件

- 代码：`apps/server`（workorder/approval/workflow）、`agent-runtime`（agents 维修 Subgraph）、`apps/web/{admin,repair,owner}`。
- 文档：按需更新 `docs/CURRENT.md`。

#### API

API Contract tag：`work-orders`、`repair-work-orders`、`owner-work-orders`、`approvals`、`files`（报修图片）。典型操作：`createWorkOrder`、`createOwnerWorkOrder`、`agentAutoAssign`、`acceptWorkOrder`、`rejectAssignment`、`addRepairProgress`、`completeWorkOrder`、`inspectWorkOrder`、`submitOwnerFeedback`、`cancelWorkOrder`、`rejectWorkOrder`、`getWorkOrderTimeoutSettings`、`updateWorkOrderTimeoutSettings`、`agentRequestApproval`、`approveApprovalRequest`、`rejectApprovalRequest`、`returnApprovalRequest`、`withdrawApprovalRequest`。

#### Migration

- `workorder`：工单、指派、事件时间线、图片附件、超时配置；
- `approval`：审批请求与快照；
- 唯一约束与索引（时间线查询、超时扫描）、RLS Policy。

#### 交付物

- 完整工单闭环可端到端运行（创建→派单→接单→处理→完工→验收→关闭；反馈未解决→重开）；
- L3 报修只转人工，无自动派单入口（`AC-032`）；
- 紧急/冲突工单进入 L2 审批且批准前无副作用（`AC-010`、`FR-AGT-003`）；
- 超时提醒按阈值创建且配置可调整（`AC-033`）；
- eval 报修分类/派单决策达标（`TEST-AGENT-003`）。

#### 自动检查

`TEST-WO-001~006`、`TEST-SM-004`、`TEST-SM-009`、`TEST-AGENT-003`、`TEST-CON-005`（人工专属负向与工具契约）、`TEST-AGT-001`。

#### 人工验收

- 按 PRD §13 黄金脚本第 5—7 步（维修 Agent 建议→经理审批→维修人员接单处理完工→物业验收）走查；
- 维修人员在手机浏览器完成接单/处理/完工（`NFR-UX-001`）。

#### 回归范围

M2—M4 全部；RLS 维修越权负向；会话与审批角色。

#### 完成定义

- `FR-WO-001~012` 矩阵行满足；
- `AC-004/009/010/011/012/032/033` 通过；
- 功能完成级 DoD 满足。

### M6 账单与缴费——实现完成，待 Review（2026-08-22）

> 状态：✅ 已完成。V16/V17、收费标准、预览确认、缴费分配、冲销更正、取消、欠费统计、业主账单与四个页面已交付；PR #30 合入 main。详见 `docs/plans/completed/P005-m6-billing-and-payments.md` 与 `evidence/P005-M6-8-evidence.md`。

#### 业务目标

完成 US-005（账单生成与查询）与 US-006（人工登记缴费与更正）：收费标准、批量预览与人工确认、线下缴费登记与多账单分配、冲销与更正、欠费清单与收缴率统计。全部为人工专属财务功能（`FR-BILL-009`：Agent 无缴费写工具）。

#### 前置依赖

M2（房屋、业主与责任人绑定）。

#### 范围

- `apps/server`：`billing` 模块，`workflow` 模块（账单取消跨聚合动作）；
- 收费标准与生效期间（`FR-BILL-001/002/003`，`BR-022`）；
- 批量预览、异常识别与人工确认（`FR-BILL-004/005`，状态机 `STATE-BILL-001`）；
- 缴费登记、部分缴费、多账单人工分配（`FR-BILL-008/012/013`，`BR-024`）；
- 冲销与更正（`FR-BILL-010`，`BR-014`）、不可删除；
- 账单取消（仅 `ROLE-003`、无缴费记录、原子终止催缴与失效审批——催缴实体在 M7 建立，本里程碑先实现取消校验与审批失效框架）；
- 欠费清单、收缴率与现金收款口径（`FR-BILL-011/014`，`BR-026`）；
- 页面：PAGE-BILL-001~003、PAGE-OWN-002。

#### 负责人

纵向业务负责人（含收费与业主账单页面；2026-08-21 团队调整，P005 决策 1）。

#### 影响文件

- 代码：`apps/server`（billing/workflow）、`apps/web/admin`（收费）、`apps/web/owner`（业主账单）。
- 文档：按需更新 `docs/CURRENT.md`。

#### API

API Contract tag：`billing`、`owner-billing`。典型操作：`createChargeStandard`、`updateChargeStandard`、`disableChargeStandard`、`previewBills`、`generateBills`、`getBill`、`listBills`、`getOwnerBill`、`listOwnerBills`、`registerPayment`、`createPaymentAdjustment`、`getPayment`、`listArrears`、`getCollectionRateStats`。

#### Migration

- `billing`：收费标准、账单、缴费、缴费分配、冲销/更正；
- 唯一约束（同房屋同费用类型同账期单有效账单）、金额精度约束、Payment 与 PaymentAllocation 原子写入支持；
- 不建立催缴表（M7 建立，账单取消联动在 M7 接线完成）。

#### 交付物

- 财务可预览并确认批量账单、登记线下缴费并按明确金额分配到多张账单（`AC-013/014/015/029`）；
- 错误缴费通过冲销/更正轨迹修正且原记录保留（`AC-016`）；
- 收缴率与现金收款两个口径分开展示（`AC-034`）；
- 契约测试证明不存在 Agent 缴费工具（`TEST-CON-005`，`FR-BILL-009`）。

#### 自动检查

`TEST-BILL-001~006`、`TEST-SM-005`、`TEST-CON-005`、`TEST-SEC-009`（责任人可见性）、`TEST-MIG-001~005`。

#### 人工验收

- 按 PRD `US-005/006` 走查：生成预览→确认→登记缴费→部分缴费→更正轨迹→收缴率统计；
- 业主端账单金额/状态可见，敏感信息按主要缴费责任人规则展示（`AC-028`）。

#### 回归范围

M2（房屋/责任人绑定）、M3（客服账单摘要字段）。

#### 完成定义

- `FR-BILL-001~014` 矩阵行满足；
- `AC-013/014/015/016/028/029/034` 通过；
- 功能完成级 DoD 满足。

### M7 智能追缴与争议

> **State: M7-0~M7-7 实现完成，M7-8 进行中（2026-08-31）**——collection 模块全量实现（Migration V21/V22、每日扫描、缴费承诺、服务争议、审批执行器、财务追缴 Agent Subgraph），Phase 3-6b 修复全部完成（33 个提交），Java 338/338、Python 88/88 全绿。M7-8（验收文档与前端页面）待完成。详见 `docs/plans/completed/P008-m7-collection-and-disputes.md`。

#### 业务目标

完成 US-007：每日欠费扫描、温和提醒（第 1/7/15 天）、缴费承诺、服务争议暂停、恢复催缴（L2，仅 `ROLE-003`）、催缴函草稿（第 30 天）与 L2 审批、L3 转人工。财务追缴 Agent（AGENT-003）在本里程碑接入。

#### 前置依赖

M4（Agent 底座与门禁）、M5（approval 审批）、M6（账单事实）。

#### 范围

- `apps/server`：`collection` 模块、`workflow` 模块（催缴终止、争议暂停联动）；
- Java Worker 每日扫描（Outbox/任务租约，`FR-COL-001/002`）；
- 提醒发送双入口（Worker 默认 + Agent `send-reminder` 兜底，`BLK-AGT-005` 已确认语义）与单次跳过（`FR-COL-003/004`）；
- 缴费承诺记录与到期跟进（`FR-COL-005`，状态机 `STATE-PROM-001`）；
- 服务争议识别与按房屋暂停（`FR-COL-006/007`，状态机 `STATE-DSP-001`）；
- 恢复建议与 `ROLE-003` 审批恢复（`FR-COL-008`，`BR-017`）；
- 催缴函草稿（`DRAFT_LETTER` 承载，`FR-COL-009`）与发送审批；
- L3 法律/重大投诉转人工（`FR-COL-010`）；
- 财务追缴 Agent（AGENT-003）：承诺识别、争议识别、建议恢复、草稿生成；
- 页面：PAGE-COL-001、PAGE-AGT-001（财务审批）、PAGE-OWN-003（提醒）。

#### 负责人

项目负责人（collection、Worker 与财务追缴 Agent）；纵向业务负责人（催缴与审批页面）。

#### 影响文件

- 代码：`apps/server`（collection/workflow/agentbridge 扩展）、`agent-runtime`（财务追缴 Subgraph）、`apps/web/admin`、`apps/web/owner`。
- 文档：按需更新 `docs/CURRENT.md`。

#### API

API Contract tag：`collection`、`approvals`、`owner-billing`（提醒可见）。典型操作：`agentSendReminder`、`skipReminder`、`listReminders`、`agentRecordPromise`、`listPaymentPromises`、`agentPauseDispute`、`listServiceDisputes`、`getServiceDispute`、`agentSuggestRecovery`、`requestCollectionRecovery`、`listCollectionTasks`、`getCollectionTask`。

#### Migration

- `collection`：催缴任务、提醒记录（含 `DRAFT_LETTER`）、缴费承诺、服务争议；
- 业务键唯一约束（同账单同阶段、提醒节点）、暂停范围（房屋维度）；
- 账单取消与催缴终止的联动约束（M6 预留框架接线）。

#### 交付物

- 每日扫描创建唯一有效任务并按 1/7/15/30 节点产生可追溯动作（`AC-017/030`）；
- 承诺记录且不改变账单余额，到期创建跟进任务（`AC-018`）；
- 争议暂停按房屋隔离，暂停期间自动动作全部拒绝（`AC-019/035`）；
- 恢复与催缴函仅 `ROLE-003` 可审批，审批前后置条件重新校验（`AC-020/021`）；
- L3 场景无自动执行入口（`AC-022`）；
- eval 承诺/争议识别（`TEST-AGENT-004`）与工具选择/越权拒绝（`TEST-AGENT-005`）达标。

#### 自动检查

`TEST-COL-001~008`、`TEST-SM-006/007/008`、`TEST-SM-009`（财务角色约束）、`TEST-AGENT-004/005`、`TEST-CON-004/005`、`TEST-REL-001/002`。

#### 人工验收

- 按 PRD §13 黄金脚本第 4、8、9 步走查（争议暂停→财务审批恢复→承诺跟进）；
- 财务无 `ROLE-003` 的经理审批被拒绝的负向演示。

#### 回归范围

M2—M6 全部；账单状态与取消联动、审批生命周期、RLS。

#### 完成定义

- `FR-COL-001~011` 矩阵行满足；
- `AC-017~022/030/035` 通过；
- 功能完成级 DoD 满足。

### M8 Agent 治理、审计与运营看板

#### 业务目标

完成 US-008（Agent 审批、暂停与人工接管）、US-009（查询审计轨迹）与 US-010（黄金演示场景端到端）：AgentControl 全范围暂停/恢复、失败任务接管与重试、审计查询、个人待办、运营看板，以及黄金场景端到端验证。

#### 前置依赖

M5、M7（approval 与 Agent 控制语义完备）。

#### 范围

- `apps/server`：`operations` 模块（AuditEvent、WorkItem、看板）、`approval`/`agentbridge` 完善（失败任务、暂停范围）；
- AgentControl 全范围：Agent 级、业主级自动动作、对话、催缴暂停与恢复（`FR-AGT-006/007`）；
- 失败任务接管/重试与降级展示（`FR-AGT-009/010`）；
- 审计记录与查询（`FR-OPS-001/002/003`）；
- 个人待办与运营看板（`FR-OPS-004/006`）；
- 三端 Agent 状态可见性完善（等待审批/已暂停/已接管/已降级）；
- 页面：PAGE-AGT-002（完整）、PAGE-AUDIT-001、PAGE-HOME-001（完整）、PAGE-OWN-001（完整）。

#### 负责人

项目负责人（operations/审计/看板）；纵向业务负责人（Agent 治理页面与黄金场景脚本）。

#### 影响文件

- 代码：`apps/server`（operations/approval/agentbridge）、`apps/web/{admin,owner}`。
- 文档：按需更新 `docs/CURRENT.md`。

#### API

API Contract tag：`agent-controls`、`work-items`、`dashboard`、`audit`、`tasks`。典型操作：`pauseAgentControl`、`resumeAgentControl`、`listAgentControls`、`listFailedTasks`、`takeoverFailedTask`、`retryFailedTask`、`listMyWorkItems`、`getTask`、`getDashboardSummary`、`listAuditEvents`、`getAuditEvent`。

#### Migration

- `operations`：WorkItem 完整表、看板物化视图或查询支持；
- AuditEvent 索引与关联字段；
- AgentControl 全范围字段。

#### 交付物

- 黄金场景按 PRD §13 全 10 步端到端可观察，三端可跳转（`AC-024`、`FLOW-008`）；
- 暂停/接管/失败降级在页面可见且权限正确（`AC-008/023`）；
- 审计可按业务对象回溯 Agent 决策、工具调用与人工操作（`FR-OPS-003`、`NFR-REL-003`）；
- 看板展示待办、超时工单、欠费、审批、争议与 Agent 状态摘要（`FR-OPS-006`）。

#### 自动检查

`TEST-AGT-001`、`TEST-REL-001~003`、`TEST-SEC-006~008`（人工、后台任务、Agent 工具三入口越权负向收口，含批量导入入口）、`TEST-SM-009`（审批全生命周期）、`TEST-E2E-001`（黄金场景端到端）、`TEST-UAT-001`（人工脚本配套）。

#### 人工验收

- 黄金场景人工脚本全 10 步执行并记录（`TEST-UAT-001`）；
- 三个无独立 AC 的 `FR`（`FR-WO-010`、`FR-OPS-004`、`FR-OPS-006`）按项目负责人确认方式验收。

#### 回归范围

全部既有里程碑；重点回归审批、暂停、派单、催缴与审计关联。

#### 完成定义

- `FR-AGT-005~010`、`FR-OPS-001~006` 矩阵行满足；
- `AC-023/024` 通过；`AC-003/027` 全入口越权负向收口；
- 功能完成级 DoD 满足。

### M9 容量、性能与比赛交付

#### 业务目标

达成里程碑级 DoD（Quality Spec §3.3）：容量与性能验证、全量 Agent eval、恢复演练、demo 环境种子、兼容性人工验收、比赛交付包。不新增业务功能。

#### 前置依赖

M8 与 M10；M10 的人工 UAT、录屏和签字完成后才能开始 M9。

#### 范围

- 容量数据集（`NFR-PERF-001`：500 户、1000 名业主联系人、20 个内部账号）与性能测试（`NFR-PERF-002/003`，`AC-025/026`）；
- 固定 eval 全量运行并保留结果记录（Agent Spec §12、Quality Spec §12）；
- 备份恢复演练（`RPO ≤ 24 小时、RTO ≤ 4 小时`，ADR-012）并记录结果；
- demo 环境固定脱敏/虚构种子（`BR-021`）；
- 浏览器兼容性验收（`NFR-UX-003` 冻结版本）；
- 人工验收清单执行与验收记录汇总（Quality Spec §16）；
- 比赛交付包：部署文档、演示脚本、验收报告、恢复演练报告。

#### 负责人

项目负责人（性能与恢复演练）；纵向业务负责人（人工验收与演示脚本）。

#### 影响文件

- 代码：性能与容量相关的查询/索引优化（如需要）；
- 文档：`docs/CURRENT.md`、`CHANGELOG.md`、比赛交付报告（存放于仓库外或按项目负责人指示）。

#### API

无新增 API。性能测试覆盖代表性查询与提交操作（Quality Spec §15）。

#### Migration

无新增 Migration；如需索引调整，按 Flyway 新 Migration 追加。

#### 交付物

- 性能测试报告（P95 ≤ 2 秒可见结果、10 秒 Agent 状态可见）；
- eval 全量结果记录；恢复演练记录；
- 人工验收记录汇总与验收报告；
- 可复现的 demo 环境启动与演示脚本。

#### 自动检查

`TEST-PERF-001/002`、全部 `TEST-AGENT-001~005` 全量运行、`TEST-E2E-001~003`、`TEST-MIG-001~005` 全量回归。

#### 人工验收

Quality Spec §16.1 全部五项：demo 冒烟、黄金场景人工脚本、恢复演练、兼容性、安全验收。

#### 回归范围

完整 V1 全部里程碑。

#### 完成定义

- 里程碑级 DoD（Quality Spec §3.3）全部满足；
- 追踪矩阵 87 行保持 `Ready` 且无未解释缺口；
- 比赛交付日期 2026-09-05 前完成。

## 5. 里程碑与 PRD 覆盖对照

| 里程碑 | 覆盖 FR 分组 | 覆盖 AC | 覆盖 US |
|---|---|---|---|
| M1 | 不适用（工程门禁） | 不适用 | 不适用 |
| M2 | FR-ADM-001~010 | AC-001~005、AC-028（部分） | US-001、US-002 |
| M3 | FR-CS-001/002/008/009/010 | AC-008、AC-031 | US-003（人工部分） |
| M4 | FR-CS-003~007、FR-AGT-001~004（基础） | AC-006、AC-007 | US-003（Agent 部分） |
| M5 | FR-WO-001~012、FR-AGT-005（基础） | AC-004、AC-009~012、AC-032、AC-033 | US-004 |
| M6 | FR-BILL-001~014 | AC-013~016、AC-028、AC-029、AC-034 | US-005、US-006 |
| M7 | FR-COL-001~011 | AC-017~022、AC-030、AC-035 | US-007 |
| M8 | FR-AGT-001~010（完整）、FR-OPS-001~006 | AC-003、AC-023、AC-024、AC-027 | US-008、US-009、US-010 |
| M10 | M8 UAT 缺陷修复，不新增 FR | 回归对应 M8 AC | 不新增 US |
| M9 | 全部（回归） | AC-025、AC-026 及全部回归 | 全部 |

73 个 `FR` 全部落入 M2—M8 且无遗漏；共享能力（Agent 门禁管线、approval、workflow、operations、Java Worker 定时骨架）在其首次出现的里程碑建立，后续里程碑只扩展与复用，不重建。`AC-008` 分阶段验收：M3 建立接管拒绝框架，M4 接入 Agent 后完成全链路验证，M5 起随工单闭环回归。

## 6. 依赖、并行与排期策略

### 6.1 依赖链

```
M1 → M2 → M3 → M4 → M5 → M7 → M8 → M10 → M9
             ↘        ↗
               M6 ────┘
```

M6 与 M3/M4/M5 无依赖关系，是主要并行窗口；M8 的 operations 部分（审计、WorkItem）可在 M7 进行中提前启动。

### 6.2 双人并行安排

| 时间段（相对） | 项目负责人 | 纵向业务负责人 |
|---|---|---|
| M1 | 后端与数据库骨架、Testcontainers 基线 | 前端骨架、CI 与统一验证命令 |
| M2 | identity/property/importjob 及页面 | （等待 M2 交付） |
| M3—M4 | Agent 运行时底座、agentbridge 门禁管线、客服 Agent 与 eval、knowledge/customerservice 及页面（M3）（2026-08-21 团队调整：M4 全部由项目负责人执行） | （准备 M6 账单与缴费） |
| M4—M5 | Agent 运行时底座（M4，项目负责人） | billing 及收费页面（M6，纵向业务负责人） |
| M5—M6 | 报修工单闭环与 L2 审批（M5，纵向业务负责人，2026-08-26 接手） | billing 及收费页面收尾（M6，纵向业务负责人） |
| M5—M6 | （并行）维修链路收尾与回归 | billing 及收费页面（M6，并行推进） |
| M6—M7 | collection、Worker 与财务追缴 Agent | 催缴与审批页面、黄金场景脚本 |
| M8 | operations/审计/看板 | Agent 治理页面、失败任务接管界面 |
| M9 | 性能与恢复演练 | 人工验收与演示 |

### 6.3 排期

比赛交付日期为 2026-09-05，按 4 周（约 58 人日容量）倒排。各里程碑建议工期串行求和约 38—53 人日，关键路径约 34—47 人日；M6（4—6 人日）与 M3—M5 并行被完全吸收，M8 的 operations 部分可提前启动，双人并行下存在合理余量。具体周计划由项目负责人确认后在 `docs/CURRENT.md` 与各 ExecPlan 中落实。

## 7. 风险与应对

| 风险 | 影响 | 应对 |
|---|---|---|
| 4 周周期内完成 9 个里程碑压力大 | 交付延迟 | 优先并行窗口（M6∥M3—M5、M8 提前启动）；里程碑完成定义不做降级，但可调整里程碑内验收顺序 |
| 模型网关 真实网关联调受阻 | Agent 链路阻塞 | mock 网关先行跑通全链路（Quality Spec 假设 1），真实网关在 M4/M9 各验证一次 |
| 双人并行触碰同一模块 | 冲突与返工 | Spring Modulith 模块边界 + 按 ExecPlan 划分代码目录；API Contract 为接口契约；冲突按 CONTRIBUTING §10 处理 |
| Agent eval 阈值不达标 | 门禁阻塞 | eval 用例集与阈值已冻结（Agent Spec §12.2）；指标问题走降级与人工兜底，不降低阈值 |
| 真实 PostgreSQL 集成问题（RLS/事务） | 关键路径延误 | M1 就建立 Testcontainers 基线；RLS 与跨 Tenant 负向测试随 M2 一并落地 |
| 需求/文档在执行中发现冲突 | 范围蔓延 | 按 P001 §8 变更传播处理，先改权威文档再实现；本文件随变更传播同步修订 |

## 8. 变更传播规则

- 需求、状态机、API 或 Agent 行为变化：按 P001 §8 先更新对应权威文档，再评估受影响里程碑的范围与完成定义，同步修订本文件对应小节与覆盖对照表。
- 里程碑范围调整：必须先经项目负责人确认并修订本文件，再更新对应 ExecPlan 与 `docs/CURRENT.md`。
- 本文件转为 `Active` 后，首个实现 ExecPlan（P002）以 M1 为对象创建；后续每个里程碑开始前创建独立 ExecPlan。

## 9. 编码就绪评审结论（占位）

本文件转为 `Active` 后，按 P001 里程碑 7 执行编码就绪评审：

1. 检查全部稳定文档的状态和 Review 记录；
2. 检查文档链接和编号唯一性；
3. 检查追踪矩阵覆盖率；
4. 检查页面操作、状态机、API 和 Agent 权限的一致性；
5. 检查全部阻塞问题是否关闭；
6. 为第一个交付里程碑创建独立 ExecPlan；
7. 更新 `docs/CURRENT.md`。

评审结论记录在 `docs/CURRENT.md` 与 P001 ExecPlan 进度中，不写入本文件。

### M10 UAT 问题修复（缺陷修复）——进行中

> 状态：🚧 Active。P010-01～15 已完成实现与自动验证；承诺到期人工复核、正式录屏和签字完成前不得关闭 M8/P009 或进入 M9。P010 追踪表已按负责人指示归档，详见 P010 ExecPlan 与 `tasks/completed/P010-uat-issue-tracker.md`；归档不代表人工验收通过。

#### 业务目标

修复 M8 UAT 测试及收口检查中发现的 12 个问题，确保系统功能完整可用，为 M9 性能与比赛交付做好准备。

#### 前置依赖

M8（人工 UAT 发现的问题）。

#### 范围

- P010-01：增加有界对话历史查询，让客服 Agent 记住当前会话前文
- P010-02：添加工单验收按钮，实现工单闭环
- P010-03：让 Agent 使用真实知识库检索条目生成回答
- P010-04：填充并展示 OwnerAccountResponse.units
- P010-05：前端逐字段展示真实知识来源
- P010-06：添加管理端/维修端退出登录按钮
- P010-07：添加已确认权限下的新建工单入口
- P010-08：说明 property_app/agent_runtime 双数据库用途与最小权限启动方式
- P010-09：管理端在手机宽度下使用可打开/关闭的离屏导航
- P010-10：审计详情抽屉按视口限宽，避免移动端字段裁切
- P010-11：缴费承诺成功后在原对话写入与落库记录一致的确定性确认消息
- P010-12：把缴费承诺到期转换与跟进 WorkItem 创建接入生产每日催缴扫描

#### 不在范围

- 不新增业务功能
- 不修改数据库结构（除非必要索引调整）
- 不涉及性能优化（留 M9）
- 不涉及 Agent 风险分级变更

#### 负责人

- 项目负责人：后端 API 修复、Agent 逻辑修复、文档补充
- 纵向业务负责人：前端 UI 修复

#### 影响文件

- 前端：`WorkOrderDetailPage.vue`、`AdminLayout.vue`、`AuditEventPage.vue`、`RepairLayout.vue`、`ConversationDetailPage.vue`
- 后端：`OwnerAccountApplicationService.java`、`CollectionDailyScanServiceImpl.java`、`PaymentPromiseApplicationService.java`
- Agent：`nodes.py`、`state.py`、`cs-v1.txt`
- 文档：`docs/05-system-design.md`、`README.md`、`.env.example`

#### 交付物

- 问题清单中的 12 个问题全部解决
- 工单可以正常验收（管理端页面操作）
- 客服 Agent 可以引用知识库回答问题
- 客服 Agent 有对话记忆
- 业主账号页面正确显示绑定的房屋
- 管理端/维修端有退出登录按钮
- 所有修改通过当前完整自动门禁；准确测试数字以 P010 ExecPlan 和 evidence 为准

## 10. Blocking 与假设

### M11/P012 业主与维修微信小程序增量——进行中

> 状态：🚧 Active。F001、ADR-016 与 P012 已确认；先执行 Session + CSRF 认证 PoC，PoC 通过后再迁移页面。

#### 业务目标

以 uni-app + Vue 3 + TypeScript 在本仓库新增本地演示用微信小程序，覆盖现有业主账单/报修/对话和维修工单流程；不替代管理端或原移动 Web。

#### 范围与负责人

- 纵向业务负责人：小程序工程、认证 transport、业主和维修页面、回归与录屏。
- 项目负责人：管理端继续维护；P012 需要后端协议变更时参与架构 Review。
- 不包含正式 AppID、微信登录/支付、生产发布、参考视频的新业务功能。

#### 完成定义

- `TEST-MP-001～007` 通过并保留微信开发者工具 UAT 证据。
- 原 Web、OpenAPI 与受影响 Java 权限回归通过。
- 独立 Review 无 Blocking/P1，P012 进度、CURRENT、Traceability 和 CHANGELOG 与实际一致。

详细步骤、风险与恢复方式以 `docs/plans/completed/P013-owner-repair-miniapp.md` 为准（原 P012 小程序计划于 2026-09-22 因并行计划重号顺延，历史实施标签保留）。

### 10.1 Blocking

| 编号 | 问题 | 状态 |
|---|---|---|
| `BLK-DEL-001` | 本文件 Draft 需要项目负责人 Review 与独立 Review 后转 Active | Closed（2026-08-07：项目负责人确认拆分、分工与排期；独立 Review 未发现 Blocking，完成 7 处一致性修正后转 Active） |
| `BLK-DEL-002` | 各里程碑负责人与排期需要项目负责人确认（不改变业务范围） | Closed（2026-08-07 项目负责人确认：按业务纵向链路分工） |
| `BLK-DEL-003` | M2 起的具体 Migration 表名与字段在对应 ExecPlan 中按 System Design/API Contract 细化，本文件不冻结表结构 | M2 部分 Closed（2026-08-19）、M3 部分 Closed（2026-08-20）、M4 部分 Closed（2026-08-23）、M5 部分 Closed（2026-08-26）、M6 部分 Closed（2026-08-22） |

### 10.2 假设（不改变业务含义）

1. 里程碑负责人分工已在 2.5 节确认；各里程碑内具体任务顺序以 ExecPlan 为准。
2. `FR-ADM-004` 由 AC-001 与人工维护共同覆盖（Traceability Matrix §6.2），M2 按此验收。
3. 三个无独立 AC 的 `FR`（FR-WO-010、FR-OPS-004、FR-OPS-006）按项目负责人已确认方式（人工验收与端到端抽查）在 M5/M8 验收。
4. M6 中账单取消的催缴联动接线延后到 M7 完成（催缴实体在 M7 建立），M6 完成定义不要求该联动。

## 11. Review 与转为 Active 的条件

- [x] 项目负责人 Review 里程碑拆分、纵向链路分工与 4 周排期（2026-08-07 确认）。
- [x] 独立 Review（2026-08-07，opencode 受项目负责人委托执行）：FR/AC/US 全覆盖、状态机归属正确、API tag 与 TEST 编号引用有效、分工一致、无 Blocking；完成 7 处一致性修正，另修正 Quality Spec 与 Traceability Matrix 两处源头编号。
- [x] `BLK-DEL-001` 关闭；`BLK-DEL-003` 保持为实现门禁。
- [x] 与 `docs/00-index.md` 同步状态（Not Created → Active）。
- [x] 文档状态转为 `Active`。

## 11.1 独立 Review 结果

2026 年 8 月 7 日，opencode 受项目负责人委托执行独立 Review，检查范围包括：73 个 `FR` 与 35 个 `AC` 全覆盖且无遗漏、10 个 `US` 归属、九个状态机里程碑归属、依赖链逻辑、22 个 API tag 与约 80 个 operationId 有效性、TEST 编号引用、分工与 CONTRIBUTING.md 一致性、BLK 编号唯一性、元数据合规。未发现 Blocking；修正 7 处一致性级问题（正文状态、FR-AGT 分阶段表述、M2 的 AC-028 口径、M5 误引 TEST-AGENT-004、M7 漏引 TEST-AGENT-004、M3 漏引 TEST-SM-002、M8 入口计数）与 4 处建议级问题（Worker 骨架归属、关键路径数字、M1 目录表述、四层防线措辞），并同步修正 Quality Spec §19/§21 与 Traceability Matrix 的源头编号错配。本文档满足转为 `Active` 的条件。

## 12. 修订记录

- 2026-09-20：增加 M11/P012 业主与维修微信小程序增量里程碑，确认纵向业务负责人负责小程序、先认证 PoC 后页面迁移（v1.1.0）。

- 2026-08-07：依据全部 Active 文档与 P001 里程碑 7 要求创建 Draft v0.1.0，建立 M1—M9 纵向业务增量拆分、依赖与并行策略、覆盖对照、风险与变更传播规则，登记 `BLK-DEL-001` 至 `BLK-DEL-003`。
- 2026-08-07：项目负责人确认里程碑拆分、按业务纵向链路分工与 4 周排期；关闭 `BLK-DEL-002`，更新各里程碑负责人与并行安排，文档推进到 Review v0.2.0。
- 2026-08-07：独立 Review 完成，修正一致性级与建议级问题并同步源头文档；关闭 `BLK-DEL-001`，文档转为 `Active` v1.0.0。
- 2026-08-12：M1 里程碑完成（P002 落地）：三服务可启动、Flyway/RLS 基线、统一验证命令与 CI、浏览器兼容性冻结版本与性能基准记录在案，关闭 `BLK-QS-002`、`BLK-QS-003`；M1 节标记已完成。
- 2026-08-13：M2 范围细化（项目负责人批准，P003 §13 决策 2）：最小 Outbox + Worker 任务领取骨架（任务表、租约领取、at-least-once 执行）提前到 M2，用于 Excel 导入异步校验（System Design §11.2）；定时调度骨架仍属 M5。
- 2026-08-18：M2 范围管理端页面列表补 `PAGE-ADM-005`（业主账号管理，FR-ADM-006 管理端入口，P003-M2-5a 前置步骤）（v1.0.1）。
- 2026-08-19：M2 里程碑完成（P003 落地，2026-08-19）——人工验收通过（US-001 完整链路、US-002、账号停用会话撤销、跨 Tenant 越权负向抽查）、AC-001~005 与 AC-028（绑定与责任人部分）验收记录完成、`BLK-DEL-003` M2 部分关闭；M2 节标记已完成（v1.0.2）。
- 2026-08-20：M3 负责人由纵向业务负责人变更为项目负责人（团队调整，M3 单人执行，含管理端与业主端页面；P004 §14 决策 3，随 P004 批准执行）——§2.5 分工、§4-M3 负责人与 §6.2 并行表同步；`BLK-DEL-003` M3 部分关闭（v1.0.3）。
- 2026-08-21：M3 里程碑完成（P004 落地，2026-08-21）——人工验收通过（US-003 人工链路：知识库发布→业主消息→客服补录→接管归还）、AC-008 接管拒绝框架建立、AC-031 客服账单摘要字段级授权通过、FR-CS-001/002/008/009/010 矩阵行全部满足；P004 归档 completed/；M3 节标记已完成。
- 2026-08-21：团队调整与 M4/M5/M6 ExecPlan 创建（v1.0.4）——§2.5 分工、§4-M4/M5/M6 负责人与 §6.2 并行表同步（项目负责人统一执行 M4/M5；纵向业务负责人执行 M6，P005 决策 1/P006 决策 1/P007 决策 1）；三份 ExecPlan 创建（P005-M6 账单与缴费、P006-M4 Agent 运行时底座与客服 Agent、P007-M5 报修工单闭环与 L2 审批，均为 Draft 待批准），Migration 编号全局分配（P006→V12~13、P007→V14~15、P005→V16~17）；`BLK-DEL-003` M4/M5/M6 部分随对应 ExecPlan 批准时关闭。
- 2026-08-22：P005-M6 经项目负责人确认全部决策与假设并转 Active v1.0.0；Migration V16~V17、表名、关键字段、状态机、权限与测试门禁完成细化，`BLK-DEL-003` M6 部分关闭。
- 2026-08-22：M6 实现与自验完成（v1.0.5）——收费标准、批量账单、线下缴费与分配、更正/取消、欠费与收缴率统计、业主字段级授权和四个页面交付；P005 转 Review，待项目负责人复核后归档，验收证据 `evidence/P005-M6-8-evidence.md`。
- 2026-08-26：M5 负责人从项目负责人变更为纵向业务负责人（v1.0.6）——§2.5 分工、§4-M5 负责人与 §6.2 并行表同步（P007 决策 1 更新）；P007 Active v1.0.0，API Contract v1.0.5 Active；`BLK-DEL-003` M5 部分关闭。
- 2026-08-31：M7 里程碑状态更新（v1.0.7）——M7-0~M7-7 实现完成，M7-8 进行中；M7 节添加完成状态标记。
- 2026-09-12：M10 顺序与状态修正（v1.0.8）——权威依赖统一为 `M8 → M10 → M9`，M10 更新为 Active，并将八项问题编号统一为 canonical P010-01～08。
- 2026-09-14：M10 移动端 UAT 传播（v1.0.9）——范围扩展为 P010-01～10；P010-09/10 完成移动导航与审计抽屉修复，Chrome/Edge 390×844 和桌面回归通过；剩余承诺到期人工跟进、录屏与签字。
- 2026-09-14：M10 缴费承诺确认（v1.0.10）——范围扩展为 P010-01～11；P010-11 要求承诺与原对话确定性确认同事务成功，失败不得伪报成功。
- 2026-09-14：M10 P010-11 完成（v1.0.11）——来源对话可信房屋约束账单，Java ToolPipeline 原子写承诺与确定性确认，ROLE-005 API 可见；完整门禁 Java 716/716、Python 130/130、Web 101/101。
- 2026-09-14：M10 P010-12 完成（v1.0.12）——生产 `collection_daily_scan` 接入承诺到期转换与唯一跟进 WorkItem。
- 2026-09-14：P010-12 Review follow-up（v1.0.13）——关闭到期扫描与缴费并发 P1，关联 WorkItem 缴清后自动 `DONE` 并审计；Collection 51/51、受影响 65/65、完整门禁 Java 718/718、Python 130/130、Web 101/101。
