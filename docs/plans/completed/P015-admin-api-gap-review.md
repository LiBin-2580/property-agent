---
title: 管理端 API 缺口评审计划
plan_id: P015
status: Archived
version: 1.2.4
owner: 项目负责人
reviewers:
  - 纵向业务负责人
created_at: 2026-09-28
last_updated: 2026-11-19
scope:
  - 对 P014-API-01～32 重新核查 OpenAPI、Java/Python 源码、生成 Client、管理端前端和 Active 产品文档
  - 按 A/B/C/D/Mixed 分类，并记录证据边界、缺口、影响、Ready 状态和下游建议
out_of_scope:
  - API、Java/Python、数据库、生成 Client 和前端实现
  - 根据原型新增产品规则、API 设计或操作授权
governing_document: docs/PLANS.md
related_documents:
  - docs/plans/completed/P014-admin-prototype-layout-refinement.md
  - tasks/completed/P016-API-01-work-order-reopen-confirmation.md
  - tasks/completed/P014-UI-12-admin-prototype-fidelity.md
  - docs/02-v1-prd.md
  - docs/03-product-design.md
  - docs/04-domain-model.md
  - docs/06-api-contract.yaml
  - docs/07-ai-agent-spec.md
  - docs/08-quality-spec.md
  - docs/traceability-matrix.md
source_of_truth_for:
  - P014-API-01～32 的现状分类、Ready 判断和后续路由
---

# 管理端 API 缺口评审计划

> **归档记录（2026-11-19）**：负责人确认归档。Gap Review 基线已由 P016 路线图实施与收口（B01～B07）完整消费；Candidate 收口状态以 P016 归档记录为准，本计划不再维护现时状态。

## 1. 目标与结论口径

对 `tasks/completed/P014-UI-12-admin-prototype-fidelity.md` 登记的 32 个 API Candidate 逐项复核实际契约、源码、Client、Vue 调用点、DTO 和 Active 产品授权。本文件只登记现状和缺口，供后续排期；Ready 表示可进入独立实施规划，不代表已经运行验证或获准越过任务 Spec Review。

分类定义：

- **A：已有能力，可接线。** OpenAPI、生成 Client、服务端源码和 Active 产品流程均支持；管理端仍缺必要调用。
- **B：已有契约/部分能力，但实现或能力不完整。** 相关 operation/Client 或基础读写存在，但 Candidate 所需字段、筛选、统计、分页、聚合不足，或 OpenAPI 与服务端实现未对齐；须注明具体是契约扩展还是服务端实现缺口。
- **C：新业务能力。** Active 产品流程未授权，或涉及未定义写操作、导入导出、批量、策略、Agent 操作等。
- **D：并非 API 缺口。** 当前页面/DTO/既有操作已满足该子项；避免重复 API 或重复接线。
- **Mixed：复合候选。** 子能力分别标 A/B/C/D；不得用父项一个结论掩盖差异。

## 2. 核查范围与证据边界

- Candidate 原始语义与列出的 operationId：`tasks/completed/P014-UI-12-admin-prototype-fidelity.md` §“后续 API 候选清单（P014-API-01～32）”。
- Active 产品授权：PRD（`FR-*`、`BR-*`）、Product Design（`PAGE-*`、`FLOW-*`）、Domain Model（`ENTITY-*`、`STATE-*`、`INV-*`）、AI Agent Spec、Quality Spec 和 Traceability Matrix。
- 当前契约及生成物：`docs/06-api-contract.yaml`、`packages/api-client/src/generated/sdk.gen.ts`、`types.gen.ts`。
- 当前服务源码：`apps/server/src/main/java/` 和 `apps/agent-runtime/`；管理端调用点：`apps/web/src/admin/`。
- OpenAPI operationId / Client 方法仅证明契约及生成物存在。本文的服务端状态是源码静态核查结果；除已列明的现成测试记录外，本轮没有启动服务、发送 HTTP 请求或重新运行测试，不将源码存在写成运行时验证通过。
- DTO“已有字段”只列源码/契约能确认并与 Candidate 相关的字段类别；无法由 Active 文档确定的指标口径、筛选语义与数据来源均记为缺口，不按原型猜测。

### 共用产品与数据约束

- 所有管理端访问仍须按 `BR-001` 校验 Tenant、Community、账号状态、角色和业务数据范围；前端按钮隐藏不能替代服务端授权。
- 审计 `ENTITY-OPS-002` 只追加且按业务域裁剪，context 只能是脱敏摘要；不能因有审计列表就推断任何新操作或导出获批。
- 状态机、幂等与并发按 Domain Model §5、§7、§8 及对应 FR/INV 执行。任何金融写操作受 `ROLE-003` / `BR-004` 限制；审批与 Agent 风险边界按 `STATE-APR-001`、FR-AGT 和 AI Agent Spec 执行。
- 本表中的“无新增 DB/跨服务”表示当前 Candidate 缺口本身没有已批准的数据模型/服务协作要求；不构成实施时可忽略相关审查的豁免。

## 3. 32 项现状与分类

表内缩写：`O`=OpenAPI operation；`BE`=Java/Python 服务端源码；`Client`=生成 Client；`FE`=管理端 Vue 调用。`有`都只表示静态存在；`无`表示本次指定目录中未发现对应接线或业务面。混合项以 `.a/.b/.c` 拆分子能力。

| Candidate / 子能力 | 页面与业务能力 | 分类 | OpenAPI | 服务端源码 | 生成 Client | 管理端前端现状 | 已有 DTO / 真正缺失内容 | Active 需求；权限、状态、DB、跨服务影响 | 风险 | Ready / 下一步 |
|---|---|---|---|---|---|---|---|---|---|---|
| P014-API-01.a 看板摘要 | 管理工作台运营摘要 | D | `getDashboardSummary` 有 | Java Dashboard 查询源码有 | 有 | `AdminHome.vue` 已调用摘要 | `DashboardSummary` 已含当前摘要字段（待办数、超时工单、待审批、争议、暂停 Agent、欠费摘要等）；未发现 Active 需求的“AI 优先事项/统一动态流”字段 | FR-OPS-006、PAGE-HOME-001；摘要按角色域汇总；不新增状态/DB/跨服务 | 将摘要数字误当健康度或跨域全量指标 | **Ready**：当前摘要无 API 缺口；新增指标转 `.c` |
| P014-API-01.b 本人工作项列表 | 工作台待办明细 | A | `listMyWorkItems` 有 | Java WorkItem 查询/Controller 源码有 | 有 | `AdminHome.vue` 只显示 `pendingWorkItems` 数字，未调用明细列表 | 已有 `WorkItem` 列表 DTO 与分页；缺的是管理端呈现当前用户可处理的项目和状态 | FR-OPS-004、PAGE-HOME-001；本人/角色业务域过滤按服务端实施；WorkItem 状态机已有；DB 已有；Java 本地查询 | 前端必须保留本人/角色域过滤，不能用全量 WorkItem | **Ready**：可建立只接线的前端 Spec；验收分页/空态/跳转按现有字段 |
| P014-API-01.c 健康度、AI 摘要、实时动态聚合 | 看板指标与事件汇总 | B | 现有看板/待办/审计查询可复用，未提供 Candidate 所述组合语义 | Java 查询各自存在；无该统一聚合实现 | 基础方法有 | 页面明确使用真实摘要，不伪造缺失指标 | 无健康度分值、AI 摘要引用/降级模型、跨域动态 DTO；缺指标定义、来源、窗口、排序、分页与失败语义 | FR-OPS-006 只确认既有摘要；ROLE-001～004 数据域不同；新 DB/跨服务需求未确认 | 汇总口径可能越权、数据重复或让 AI 结论看似事实 | **Not Ready**：先补 Active 需求/口径，再判断扩展还是新聚合 |
| P014-API-02.a 账号列表、创建、编辑、启停、重置 | 内部账号管理 | D | 相关 list/create/update/enable/disable/reset 有 | Java `InternalAccountController` / Application Service 有 | 有 | `AccountList.vue` 已调用列表及写操作 | 当前能力满足已授权账号动作；无须为相同操作重复接线 | FR-ADM-001/002、PAGE-ADM-001；ROLE-001；账号状态/角色边界现存；身份 DB 已有 | 不得把“账号管理”扩大成额外权限编辑 | **Ready**：按现有流程维护 |
| P014-API-02.b 基础详情 | 内部账号详情 | D | `getInternalAccount` 有 | Java 查询源码有 | 有 | 账号页未单独调用详情 | 列表项与详情共用 `InternalAccountResponse`，已有基础字段，未证明缺项 | FR-ADM-001/002；ROLE-001；状态/DB 已有；无跨服务需求 | 新增重复详情调用 | **Ready**：有页面确实需要详情时复用现成 operation |
| P014-API-02.c.1 按账号查看最近登录 | 账号登录时间/登录记录 | A | `listAuditEvents` 支持 `objectType`、`objectId`、`action`、时间和分页过滤 | Java 登录成功会写 `LOGIN_SUCCEEDED`，objectType=`internal_account`、objectId=账号 ID | 方法及查询字段有 | AccountList 当前只查询全局最近登录 4 条，没有按选中账号过滤 | 审计 DTO 已含 occurredAt/action/actorId/objectId；可用现成审计查询定位该账号最近成功登录，不需要为 lastLoginAt 新增字段 | FR-ADM-001、FR-OPS-001～003、PAGE-ADM-001/PAGE-AUDIT-001；ROLE-001 可查 Tenant 安全审计；无新状态/DB；身份登录与审计事件既有 | 审计默认排序与账号级数据范围需按现成查询确认 | **Ready**：若页面仍需账号级登录信息，可写前端接线 Spec，复用 `listAuditEvents` |
| P014-API-02.c.2 角色/启停/重置历史 | 内部账号管理变更审计 | B（服务端审计记录缺口） | `listAuditEvents` 支持 `objectType`/`objectId`/action 查询 | 登录事件有；静态核查 `create/update/reset/disable/enableInternalAccount` 主要写应用日志，未发现这些成功变更追加 AuditEvent | 列表 Client 有 | AccountList 有写操作；账号历史面板未按目标账号读取 | 读接口与审计 DTO 已有；缺的是上述账号变更的 AuditEvent 写入，之后才能由现有查询返回。不是缺少一个详情 GET | FR-ADM-001/002、FR-OPS-001/002、ENTITY-OPS-002；ROLE-001 管理，审计按域裁剪；不新建状态；复用 append-only AuditEvent DB；单 Java 服务 | 应用日志不能替代可检索业务审计；需防止记录密码等敏感值 | **Not Ready**：先核实 Active 审计覆盖边界及动作字段/脱敏，再补服务端审计写入；查询 API 不需要重复造 |
| P014-API-03.a 审计列表/详情 | 审计检索 | D | `listAuditEvents`、`getAuditEvent` 有 | Java `AuditEventController` 有 | 有 | `AuditEventPage.vue` 已接列表与详情 | 已有列表/详情 DTO 和业务域、操作者、动作、结果、关联 ID 等检索；基础审计不是 API 缺口 | FR-OPS-001～003、PAGE-AUDIT-001；角色域裁剪与只追加约束；无新 DB/跨服务 | 审计只追加、context 脱敏不可破坏 | **Ready**：不重复实现既有读取 |
| P014-API-03.b 趋势/异常账号统计 | 审计分析 | B | 基础查询有；统计 operation 未见 | 未发现该聚合实现 | 基础查询 Client 有 | 页面有审计列表，无 Candidate 统计 | 缺月聚合及异常账号定义、过滤字段/统计维度 | FR-OPS-001～003 未定义异常规则；ROLE-001/其他域权限裁剪；无新状态；聚合 DB/跨域源待核 | 异常误报、扩大安全事件可见性 | **Not Ready**：定义口径/字段权限后再定扩展 |
| P014-API-03.c 审计处理状态 | 异常事件闭环 | C | 无处理状态 operation | 未发现处理工作流 | 无对应 Client | 页面无处理工作流 | 需新增可变状态、处理者、时间和审计事实 | Active FR-OPS 未定义异常工单/闭环；ROLE-001/处理域授权待定；需新状态/DB；可能联动通知 | 与 AuditEvent 只追加原则冲突 | **Not Ready**：单独产品/领域评审 |
| P014-API-04.a 社区/楼栋/房屋总数 | 小区台账基础数量 | D | `getCommunity`、`listBuildings`、`listUnits` 有 | Java Property Ledger 查询源码有 | 有 | `CommunityLedgerPage.vue` 已请求社区、楼栋、房屋总数 | Community/Building/Unit 响应和分页 total 已够当前基础计数，页面已显示楼栋与房屋数 | FR-ADM-003/004、PAGE-ADM-002；ROLE-001/002；现有台账 DB；无跨服务 | 不能把当前页 length 当总数（页面应使用分页 total） | **Ready**：无 API 缺口 |
| P014-API-04.b 楼栋/户型分类与入住率/最近更新 | 小区台账分析字段 | B | 基础社区/楼栋/房屋读取有，Candidate 聚合未见 | Property Ledger 实现有；无分析聚合 | 基础方法有 | 台账页显示小区/楼栋/房屋总数，入住率占位为不可用 | Building DTO 只有名称/编码；Unit DTO 有楼栋、房号、面积/备注；没有户型、入住状态、更新时间/事件；缺分类与入住口径 | FR-ADM-003/004 不定义这些聚合；ROLE-001/002；若能从现存台账字段计算则无新 DB，更新时间可能需事件源；当前单 Java 域 | 不得把绑定关系等同于入住；时间口径不可猜 | **Not Ready**：确认入住定义、分类字段与最近更新事实源后再定是否扩展 |
| P014-API-05.a 联系人列表与房屋关联 | 联系人基础详情 | D | `listOwnerContacts`、create/update 有 | Java Property Ledger 实现有 | 有 | `ContactList.vue` 已接列表、维护；`OwnerContactPage.vue` 从响应汇总当前页 | DTO 已有姓名、手机号、关联房屋；页面总数/当前页关联统计已使用这些字段 | FR-ADM-005；ROLE-001/002，财务仅限收费责任信息；联系人/关联 DB 已有；无跨服务 | 个人信息字段按角色裁剪 | **Ready**：既有字段/接线覆盖基础能力 |
| P014-API-05.b 关系类型/紧急程度/新增/完整率 | 联系人运营统计 | B | 联系人 CRUD 有；统计/类型筛选未见 | Java Contact 源码无这些字段/指标 | 基础 Client 有 | 页面明确提示关系、紧急程度和变更时间未提供 | DTO 只有姓名、手机号、房屋关联与版本；缺关系、紧急程度、创建/更新时间字段及完整率口径 | FR-ADM-005 仅维护联系人与房屋关联；ROLE-001/002/003 字段边界；若新增字段需 DB；无授权跨服务源 | 敏感关系信息与紧急联络优先级 | **Not Ready**：先确认业务字段、用途、权限及完整率口径 |
| P014-API-06.a 业主账号基础详情 | 业主账号详情 | D | `getOwnerAccount` 有 | Java Owner Account Controller/Service 有 | 有 | `OwnerAccountsPage.vue` 使用列表/绑定信息，未调用独立详情 | `OwnerAccountPage.items` 与详情共用 `OwnerAccountResponse`，含账号与绑定摘要；尚无已证明详情字段缺口 | FR-ADM-006、PAGE-ADM-005；ROLE-001/002；绑定不变量 INV-015；无新 DB/跨服务 | 重复请求、暴露绑定敏感数据 | **Ready**：已有页面字段满足时无需单独 GET |
| P014-API-06.b 编辑业主账号 | 修改账号资料 | C | `updateOwnerAccount` 有 | Java 实现有 | 有 | 当前业主账号页未调用更新 | 契约存在不等于产品授权；FR-ADM-006 只列查看、搜索、创建、停用/启用、重置密码 | FR-ADM-006、PAGE-ADM-005；角色虽有管理权但没有编辑许可；账号/绑定不变量；可能变更身份 DB | 误改手机号/绑定破坏 INV-015 | **Not Ready**：负责人确认并更新 PRD/流程前不接编辑 |
| P014-API-06.c 当前状态分组 | 正常/未激活/停用账号分组 | D | `listOwnerAccounts` 有 | Java Owner Account 查询有 | 有 | `OwnerAccountsPage.vue` 展示 ACTIVE/停用分组 | 列表 DTO 已含 status，当前页分组已有；“冻结”若不是当前 status 枚举需避免擅自映射 | FR-ADM-006、PAGE-ADM-005；ROLE-001/002；复用账号状态机和 DB；无跨服务 | 状态术语不能把停用误称冻结 | **Ready**：既有状态可用；不得新增状态 |
| P014-API-06.d 最近注册/本周新增 | 账号新增记录与时间统计 | B | 列表/详情有；历史统计未见 | 账号服务存在，未发现按创建时间统计 | 基础 Client 有 | 页面列表可分页，没有创建时间 | `OwnerAccountResponse` 无 createdAt/注册渠道；缺时间窗定义与记录展示字段 | FR-ADM-006 允许查看/搜索，不定义趋势；ROLE-001/002；若字段未持久化则 DB 影响待查；无已知跨服务 | 混淆账号创建、首次激活与微信绑定时间 | **Not Ready**：先确立时间事实源与指标定义 |
| P014-API-06.e 微信绑定率 | 业主渠道绑定统计 | B | 列表/详情有；绑定率统计未见 | Java owner account 源码有绑定关系，不等于微信身份来源统计 | 基础 Client 有 | 页面展示关联房屋数，不展示微信绑定 | DTO 提供联系人/房屋绑定，不含微信身份绑定状态；分母和微信数据来源缺失 | FR-ADM-006 不要求微信绑定率；ROLE-001/002；可能跨认证/微信身份服务；DB 来源待核实 | 把房屋绑定率误当微信绑定率 | **Not Ready**：不得复用房屋绑定数据推算；先确认需求与身份来源 |
| P014-API-07.a 会话列表/详情字段 | 客服会话当前工作信息 | D | `listConversations`、`getConversation` 有 | Java Conversation Controller/Service 有 | 有 | Conversation list/detail 已接读、消息交互 | DTO 已含 status/controlState/ownerName/unitName/comment/lastMessageAt 等；页面显示当前列表与详情 | FR-CS-002～009、PAGE-CS-001/002；ROLE-001/002；会话状态机与消息追加约束已有；Conversation DB | 不得泄露其他客服的数据域/消息内容 | **Ready**：此子项已有能力 |
| P014-API-07.b 今日量/待接入/响应时长/来源主题客服归属 | 客服会话统计与扩展字段 | B | 基础列表/详情有；统计聚合和字段筛选未见 | Java Conversation 服务有；无 Candidate 聚合 | 基础 Client 有 | 页面只对当前分页状态做计数，未形成日级/时长统计 | `ConversationSummaryResponse` 有状态/最近消息时间，但没有平均响应时长、渠道、主题/客服归属全量统计；缺起止口径与归属来源 | FR-CS-002～009；ROLE-001/002；状态机已有，统计需全量数据；可能需要对话事件查询，无已授权跨服务 | 把当前页计数冒充今日总量；响应时间可能误算 | **Not Ready**：按字段分别核实来源/分页与隐私后再定扩展 |
| P014-API-08.a Agent 控制、失败任务、重试 | Agent 运维 | D | `listAgentControls`、`listFailedTasks`、重试操作有 | Java Agent Control / Failed Task 管理实现有 | 有 | `AgentControlPage.vue` 已调用列表/重试等管理操作 | 已有控制状态、失败任务状态与重试响应；此部分无缺口 | FR-AGT-006/009、PAGE-AGT-002；ROLE-001/002/003 按域裁剪；暂停/失败任务状态、幂等及 If-Match 已定义；无新 DB/跨服务 | 权限域/409 不可弱化 | **Ready**：已有页面接线维持现状 |
| P014-API-08.b 运行统计、告警、策略概览 | Agent 运营看板 | B | 有控制、失败、运行查询；无 Candidate 汇总/告警统计契约 | Java 查询分散；运行数据还涉及 Runtime；未发现该管理汇总 | 基础方法有 | 管理页显示控制/失败，不显示候选指标 | 缺运行趋势窗口、告警阈值/去重、策略字段定义与来源 | FR-AGT-006/009 不定义候选运营指标；按业务域角色裁剪；失败/运行状态不可自造；统计跨 Java/Runtime | Runtime 数据与运营告警混为一谈 | **Not Ready**：明确事实源、口径、授权及服务边界 |
| P014-API-08.c Runtime 运行恢复操作 | 恢复指定 Agent Run | C | `resumeAgentRun` 是 Runtime 操作；没有因此得到管理端操作授权 | Java `RuntimeClient` 有服务间恢复调用；未发现对应浏览器管理 Controller/用户授权流程 | Runtime Client 方法有 | 管理端未调用该操作 | 内部服务调用不等于可由管理员直接恢复运行；缺用户侧触发条件、权限/原因、审计及冲突处理规则 | FR-AGT-006 授权按业务权限恢复自动动作，未授权任意 Runtime Run 恢复；Agent Run 状态机/跨 Runtime；需核审计/幂等 | 可能越过暂停、失败或审批状态 | **Not Ready**：除非产品明确将其定义为恢复某业务域自动动作，否则不得暴露此 Runtime 操作 |
| P014-API-08.d Agent 策略修改 | Agent 策略配置 | C | 无获批策略管理 operation | 未发现管理策略业务实现 | 未发现对应管理业务方法 | 页面无已授权策略写接线 | 缺策略实体、版本/生效/回滚、审批及审计模型 | Active Agent spec 有风险分级，但无通用策略管理授权；ROLE-001 不自动获得 Agent 任意写权限；会新增状态/DB，跨 Runtime | 可改变自动化行为，风险高 | **Not Ready**：先做产品/Agent/权限/审计评审 |
| P014-API-09.a 审批队列和审批详情 | L2 人工审批 | D | `listApprovalRequests`、`getApprovalRequest` 有 | Java 审批实现存在 | 有 | `ApprovalQueuePage.vue` 已接列表、详情及既有动作 | 已有请求/结果/时间线等审批 DTO 与读取；不需要重复 API | FR-AGT-003～005、FLOW-007；ROLE-001/003 按审批领域；STATE-APR-001；审批 DB/审计现存 | 角色范围不可从前端扩大 | **Ready**：已接现有审批能力 |
| P014-API-09.b 风险汇总、日期筛选、完整动态 | 审批运营筛选与统计 | B | 列表/详情有；未证实候选所有筛选/聚合字段 | 未发现汇总实现 | 基础方法有 | 当前审批队列只使用已有过滤与字段 | 需确认风险枚举、日期范围/时区、动态事件分页与操作者字段；DTO 是否够用需按字段逐项映射 | FR-AGT-003/005 仅定义审批流程；财务审批 ROLE-003；不可改变审批状态机；无新 DB 事实 | 把“高风险”泛化为审批风险，或遗漏事件页 | **Not Ready**：先确认字段差异及口径，不增加新状态 |
| P014-API-10.a 模板、上传、逐行校验、错误、确认 | Excel 台账导入主流程 | D | Candidate 所列模板/上传/批次/错误/重验/确认 operation 有 | Java Import Controller/Application Service、Validator、确认写入源码有 | 有 | Import Wizard 已调用模板、上传、批次、错误、重验、确认和错误报告；页面支持整批确认 | `ImportBatchResponse` 有状态、行数、单批 created/updated/conflicts、错误数；导入模板涵盖楼栋、房屋、联系人、缴费责任人；错误报告已接线 | FR-ADM-007～009、FLOW-002；确认 ROLE-001；STATE-IMP-001 原子整批写入；DB/Workflow 已有，Import→Property/Identity 同事务协作现存 | 批次确认是有副作用写操作 | **Ready**：主导入流程已覆盖，不重复建设 |
| P014-API-10.b 历史批次列表与累计指标 | 导入统计/批次历史 | B | 有单批详情，无历史列表/聚合 operation | 有批次单项查询和持久化；未发现相同历史列表聚合 | 单批方法有 | 当前向导只跟踪当前批次；“最近导入记录”区明确显示当前接口未提供 | 缺按权限分页的批次列表及累计导入口径；当前 summary 是单批而非历史统计 | FR-ADM-007～009；确认 ROLE-001，读取范围按契约；STATE-IMP-001；依赖导入 DB，无外部跨服务授权 | 把 Workflow Task 当成完整 ImportBatch 历史 | **Not Ready**：定义指标、分页、排序及批次留存 |
| P014-API-10.c 字段映射结果/预览 | 上传文件表头与模板字段映射 | B（实现边界待定） | 当前只有模板/上传/批次/错误 operations；没有映射预览/映射结果字段契约 | Validator 能解析固定模板字段；未见独立映射预览 DTO/operation | 当前 Client 没有映射预览方法 | `ImportWizardPage.vue` 明确提示“当前接口未提供上传前的字段映射预览” | `ImportBatchResponse` 不含原始表头映射关系；缺的是 Active FR-ADM-007 所需的字段映射结果。是由浏览器读本地文件还是由现有服务返回，不能在 Gap Review 中预设 | FR-ADM-007 明确要求字段映射结果/导入预览；ROLE-001；STATE-IMP-001；若在现有上传校验流程扩展可复用批次 DB，另需核事务/文件读取；无已确认跨服务新增 | 容易把固定模板校验误称为任意列映射；未定数据来源 | **Not Ready**：确认当前固定模板字段结果是否满足 FR；确定生成端后再判断扩展 operation 或只补前端能力 |
| P014-API-11.a 知识文章读取/详情 | 知识库内容管理 | D | `listKnowledgeArticles`、`getKnowledgeArticle` 有 | Java Knowledge Article 实现有 | 有 | `KnowledgeBasePage.vue` 调列表；未调用独立详情 | List items 与 Detail 共用 `KnowledgeArticleResponse`，包含页面当前所需正文/状态字段；详情调用没有已证实缺口 | FR-CS-001、PAGE-KB-001；ROLE-001；文章发布状态已定义；文章 DB 已有 | 列表响应若未来裁剪正文再复核 | **Ready**：现状满足时不新增详情请求 |
| P014-API-11.b 搜索、分类、命中/热门统计 | 知识检索分析 | B | 列表有状态类查询；未证明具备任意关键词/分类和命中统计 | 文章读写服务存在；未发现点击/命中分析实现 | 基础方法有 | 前端列表可按现有字段使用，未调用独立搜索统计 | 缺命中事件、时间窗、去重/去标识和排序口径；列表 DTO 不包含分析聚合 | FR-CS-001 只授权知识库管理/发布；ROLE-001；文章状态机既有，命中事件 DB/跨服务来源未批准 | 追踪业主问题可能形成个人画像 | **Not Ready**：先确认统计是否属于 V1 与埋点/隐私边界 |
| P014-API-12.a 工单列表查询与基础状态统计 | 工单管理 | D | `listWorkOrders` 有 status/risk/building/keyword 分页查询 | Java WorkOrder 查询源码有 | 有 | `WorkOrderListPage.vue` 已接列表/筛选，并明确标注统计基于当前页 | 已有 status、risk、building、keyword 与分页 total；当前页状态数量不是全局统计 | FR-WO-004、PAGE-WO-001；管理端 ROLE-001/002；ROLE-004 使用维修端个人工单 API；STATE-WO-001；DB 已有；无跨服务 | 当前页数字不得标成全局量；不可向 ROLE-004 暴露管理端全量列表 | **Ready**：现有查询/页面能力保留 |
| P014-API-12.b 趋势/SLA 超时与即将超时统计 | 工单运营聚合 | B | 列表和 `getWorkOrderTimeoutSettings` 有；候选聚合未见 | Java 查询/超时设置实现有；时间序列/预警聚合未发现 | 基础方法有 | WorkOrder 页面 trend panel 显示统计待接入 | 工单/设置字段存在，但缺趋势时间窗和“即将超时”窗口；负责人已确认管理端统计限 ROLE-001/002，ROLE-004 不进入跨人员汇总 | FR-WO-004/011、PAGE-WO-001/002；管理端 ROLE-001/002；STATE-WO-001 终态处理按负责人决策；可复用现有 DB，暂无已授权跨服务新增 | 误报 SLA、跨角色汇总维修人员数据 | **Not Ready**：趋势查询范围与“即将超时”窗口未定；本次范围决定不代表完整指标已实现 |
| P014-API-13.a 已有工单决策字段 | 工单详情已有证据展示 | D | `getWorkOrder` 有 | Java 工单查询实现有 | 有 | `WorkOrderDetailPage.vue` 已显示推荐人、分类时间、推荐理由、L3 原因和决策/执行记录 | Detail DTO 已有 recommendedRepairerId/Name、recommendationReason、classificationConfidence、l3Reason、classifiedAt、timeline；现有 UI 已消费其中多项 | FR-WO-003/005/012；管理端详情 ROLE-001/002；ROLE-004 使用维修端个人详情 API；STATE-WO-001；工单/事件 DB 已有；Java 内 | Agent 建议不得伪装为最终派单 | **Ready**：这部分无需新增 API 或重复接线 |
| P014-API-13.b 维修人员性能、匹配明细、规则版本/原始日志 | 工单详情 V2 证据扩展 | B | `getWorkOrder` 有，性能/版本/原始日志 schema 未见 | Java 工单实现有；未发现该运营统计/历史决策聚合 | 基础 Client 有 | 前端未展示距离、负载、准时率或规则版本原始记录 | 现有 DTO 已有推荐理由/分类置信度/分类时间，但没有距离、负载、准时率、技能逐项匹配、规则版本及原始决策日志 | FR-WO-003/005/012 不自动授权员工绩效；本次 B01 不新增人员绩效、技能细项或 Runtime 日志；管理端 ROLE-001/002，ROLE-004 仅个人维修范围 | 暴露员工绩效或内部模型上下文 | **Not Ready**：负责人决定将新增证据范围从当前 B01 延期；仍保留 Candidate，不代表已交付 |
| P014-API-14.a 账单/缴费/欠费/催缴基础读取 | 当前财务与催缴页面数据 | D | `listBills`、`getBill`、`getPayment`、`listArrears`、`getCollectionRateStats`、催缴查询有 | Java Billing/Collection Controllers/Services 有 | 有 | Bills/Collection 页面接列表、账单及催缴详情；Candidate 中部分 detail operations 只被后续页复用 | 已有账单金额/状态/支付记录、欠费行、催缴任务及部分期间指标 DTO；基本资料不是 API 缺口 | FR-BILL-006/011/014、FR-COL-001/011；ROLE-003/001 按数据域；账单/催缴状态和 DB 已有；Java 内 | 财务金额、缴费凭据按角色脱敏 | **Ready**：复用现有数据；缺口按后续子项判断 |
| P014-API-14.b 账单趋势/支付渠道/回款趋势 | 财务趋势分析 | B | `getCollectionRateStats` 有账期汇总和现金收款金额；无时间序列及支付渠道聚合 operation | Billing 聚合查询存在；趋势/渠道序列未发现 | 基础方法有 | `BillsPage.vue` 已显示趋势占位，未生成趋势数据 | 已有账期收缴率/现金收款总额；缺多时间点序列及按支付方式分组；现存单笔 PaymentSummary 含 method，但没有全量聚合 | FR-BILL-011/014、BR-026；ROLE-003/001；账单支付状态/DB 已有；可在 Billing 域内聚合 | 不能把现金金额当渠道分布或时间趋势 | **Not Ready**：确认窗口、期间、实际收款/账期口径后评估扩展 |
| P014-API-14.c 已有催缴筛选与单社区范围 | 催缴任务列表现有筛选 | D | `listCollectionTasks(status, unitId)`；V1 每 Tenant 单 Community | Java 查询实现支持现有筛选 | 有 | 页面已接 status；账单欠费支持逾期天数等现有查询 | 单 Community 无需额外 community 筛选；任务状态/房屋筛选存在；不应重复加同义筛选 | FR-COL-001、BR-001/单 Community 限制；ROLE-001/003；STATE-COL-001；DB 已有；无跨服务 | 避免把房屋过滤与社区选择混淆 | **Ready**：现有过滤可复用 |
| P014-API-14.d 催缴日期/关键词过滤与风险统计 | 催缴运营筛选/汇总 | B | 现有任务列表无日期/关键词/风险聚合；`listArrears` 有房屋、费用类型、账期、欠费天数等查询 | 基础查询实现存在，候选组合过滤/风险统计未发现 | 基础 Client 有 | 页面目前 status 与欠费天数过滤已接，其余未接 | 部分欠费筛选已存在，不能判整个过滤缺失；任务日期/关键词与风险分组需逐字段确认定义 | FR-COL-001～011；ROLE-003/001；不改变 STATE-COL；复用 Collection/Billing DB，无已定跨服务 | 超期风险标准和日期基准误判 | **Not Ready**：只对缺失字段定义风险/时间语义，再决定扩展 |
| P014-API-14.e 系统提醒/承诺/争议记录 | 催缴业务历史 | D | `getCollectionTask` 返回 reminders/promises/disputes；相应列表/详情 operations 也有 | Java 对应业务源码有 | 有 | Collection Detail 已显示这些关联记录 | `CollectionTaskResponse` 已含 reminders/promises/disputes；现有 API 满足系统生成的催缴记录查看 | FR-COL-002～007/011；ROLE-001/003；STATE-COL/PROM/DSP 与 DB 已有；无跨服务新需求 | 自动提醒状态不等于人工消息已送达 | **Ready**：系统业务记录不缺 API |
| P014-API-14.f 任意人工沟通记录归集 | 客服/财务与业主沟通历史 | C（需求语义未确认） | Conversation 查询存在，但 Collection Task 未通过字段关联通用人工会话 | Conversation 源码有；未发现按 collectionTask 归集的服务流程 | Conversation Client 有，催缴任务 DTO 无沟通集合 | 当前催缴详情展示系统提醒/承诺/争议，不展示任意客服消息 | `CollectionTaskResponse` 无跨会话人工沟通历史；Active FR-COL 未定义“人工沟通”要按任务归集 | FR-CS-002/009、FR-COL-001～011；角色域 ROLE-001/002/003；需确认 Conversation 与 Collection 关联状态/DB/跨服务 | 会把不同主题客服对话错绑到欠费任务 | **Not Ready**：先定义业务关系、数据范围和审计，再判断是否扩展 |
| P014-API-15.a 催缴任务与现有关联详情 | 催缴任务详情、提醒/承诺/争议 | D | `getCollectionTask` 与提醒/承诺/争议查询有 | Java 催缴相关 Controller/Service 源码存在 | 有 | Collection 页面已调 `getCollectionTask`，详情当前展示关联提醒、承诺、争议、时间线 | 页面已由详情响应提供现有集合；独立列表不能在证明缺项/分页限制前列为缺口 | FR-COL-001～007/011；ROLE-001/003；STATE-COL/PROM/DSP；既有 DB 和 Agent 来源 | 嵌套列表未分页时需注意数据量，但未证明当前不足 | **Ready**：先用现有响应；不重复拉取 |
| P014-API-15.b 送达状态/人工沟通/逾期汇总 | 催缴详情数据扩展 | B | 基础列表存在；未见送达/沟通聚合能力 | 已有提醒/承诺/争议服务；未确认送达状态和沟通日志 DTO | 基础方法有 | 页面未证实使用这些值 | 缺渠道送达事实、人工沟通字段与逾期汇总口径/分页 | FR-COL-001～011 部分提醒/争议规则已定，未定义通用沟通日志；ROLE-003/001；复用现有状态；需确认消息/任务 DB 事实源及跨服务 | 发送成功不等于送达；沟通内容敏感 | **Not Ready**：先确认真实数据源、字段、脱敏和分页 |
| P014-API-15.c 策略详情 | 催缴策略展示 | C | 无策略读取 operation | 未发现策略管理/查询业务服务 | 无策略 Client | 页面未接线 | CollectionTask 不等于策略实体；缺来源、版本、适用条件 | Active FR-COL 未授权策略管理；ROLE-003/001 具体范围未定；策略状态/DB/Worker 边界未确认 | 将执行结果误当成策略权威配置 | **Not Ready**：先确认策略实体与权威来源 |
| P014-API-16.a 收费标准当前列表/维护 | 收费标准维护 | D | list/create/update 有 | Java Billing Controller/Service 有 | 有 | `ChargeStandardPage.vue` 已接列表及单项维护 | DTO 有名称、费用类型、价格/周期/生效期/状态；基础 CRUD 不缺 API | FR-BILL-001、PAGE-BILL-001；ROLE-003 维护、ROLE-001 可查看/停用；账单金额依赖现存；DB 已有 | 经理不得扩大为财务写权 | **Ready**：复用当前能力 |
| P014-API-16.b 费用分类筛选/分类展示 | 收费标准列表分类 | D | `listChargeStandards` 支持 feeType/status | Java 查询支持 feeType/status | 有 | 页面使用 feeType 查询并按物业费/停车费展示 | Candidate 的分类浏览已具备；状态筛选也由既有参数支持 | FR-BILL-001～003；ROLE-003/001；不改计费状态/DB；无跨服务 | 不要把分类筛选再报成缺少过滤 API | **Ready**：当前分类能力已覆盖 |
| P014-API-16.c 名称关键词搜索 | 收费标准名称搜索 | B | `listChargeStandards` 无 keyword/name 参数 | Java Controller/Repository 仅按 feeType/status 查询 | 生成列表 Client 存在，无名称过滤参数 | `ChargeStandardPage.vue` 当前没有名称关键词查询 | DTO 有 `name` 可显示，但服务端列表无法按名称搜索 | FR-BILL-001～003 未明确要求名称搜索；ROLE-003/001；无状态机/DB/跨服务影响 | 如果只是小列表，可由全量前端筛选；但当前页分页时不等价 | **Not Ready**：先确认全量前端筛选可行与需求授权，否则才扩展 query |
| P014-API-16.d 版本历史/调整申请 | 收费标准变更流程 | C | 未发现版本/调整申请 operation | 未发现审批/历史业务实现 | 无对应 Client | 页面没有此流程的已授权调用 | 缺历史 DTO、调整申请实体、版本生效/回滚与审计记录 | FR-BILL-001～003 未定义申请工作流；ROLE-003/001 范围待确认；新增状态/DB/审批审计 | 收费变化影响账单与历史计算 | **Not Ready**：先产品和领域决策 |
| P014-API-17 工作台简报导出 | 导出今日简报 | C | 没有简报导出 operation；已有摘要/待办/审计查询 | 未发现专门导出服务 | 基础查询 Client 有 | `AdminHome.vue` 展示现有摘要，未提供导出 | 现有 DTO 不能证明完整分页、角色一致或所需报表字段；也不知是否需要服务端导出 | FR-OPS-004/006 无导出授权；ROLE-001～004 数据裁剪；无导出状态/DB；审计和脱敏待定义，可能汇总多业务域 | 浏览器拼接可能绕过列表分页/授权；导出难以审计 | **Not Ready**：先确认导出需求、字段、格式、角色、范围、留痕，再评估前端复用/API |
| P014-API-18 小区台账导出 | 导出社区/楼栋/房屋 | C | 无导出 operation；读取 operations 有 | 台账查询源码有，无对应导出服务证据 | 查询 Client 有 | `CommunityLedgerPage.vue` 有台账读取，无导出接线 | 读取 DTO 不证明全量/跨页/敏感字段导出需求 | FR-ADM-003/004 无导出授权；ROLE-001/002；台账实体现存，筛选/导出审计未定义；单 Java 域 | 敏感住户/房屋数据批量泄露 | **Not Ready**：产品批准范围、列、权限、审计后再决策复用/新能力 |
| P014-API-19.a 联系人批量导入 | Excel 台账导入中的联系人行 | D | `uploadImport`、`getImportBatch`、`confirmImport` 等通用导入 operation 有 | Java 模板、校验、确认源码明确 upsert 联系人并关联房屋；同一整批事务写入 | 通用导入 Client 有 | 联系人页无文件入口，但独立 Import Wizard 已支持导入楼栋/房屋/联系人/账号绑定 | 固定模板已有联系人姓名/手机号/房屋关联字段、行校验及整批确认；不缺联系人导入 API。联系人页若需入口，仅属既有向导导航复用 | FR-ADM-005、FR-ADM-007～009、FLOW-002；确认 ROLE-001；STATE-IMP-001；Property/Identity 多模块写入在同一事务中已有 | 同一联系人多房屋复用、手机号唯一及账号约束须沿用现有校验 | **Ready**：复用既有 Import Wizard；不建联系人专用导入 API |
| P014-API-19.b 联系人批量导出 | 联系人数据导出 | C | 无导出 operation | 未发现导出实现 | 无对应方法 | 无导出接线 | 缺导出字段、筛选完整性、脱敏和审计 | FR-ADM-005 未授权导出；ROLE-001/002；无状态机；个人信息/家庭关系 DB；单 Java 域 | 敏感联系方式批量泄露 | **Not Ready**：先确认导出字段、权限和留痕 |
| P014-API-20 业主账号批量通知 | 选择业主批量发送 | C | 无管理端通知操作 | 未发现管理端批量发送服务 | 查询/账号操作 Client 有，通知方法无 | 账号页有查询/启停，无批量通知调用 | 账号列表 DTO 不是通知收件许可；缺渠道、模板、同意/退订、发送状态和失败队列 | Active PRD 未授权；需 ROLE-001/002 边界、送达状态、频控/幂等、审计/通知 DB，跨通知渠道服务 | 错发/重复发送及个人数据泄露 | **Not Ready**：补通知产品流程、同意依据、失败重试和审计规则 |
| P014-API-21.a 知识文章创建/发布 | 手工维护知识条目 | D | `createKnowledgeArticle`、`publishKnowledgeArticle` 有 | Java 创建/发布实现有 | 有 | `KnowledgeBasePage.vue` 已调用创建和发布 | 当前手工维护/发布链路已有；不属于文件上传/解析缺口 | FR-CS-001；ROLE-001；文章发布状态及知识库 DB 已有；无新增跨服务 | 不要把文件导入缺口误写成文章 CRUD 全缺 | **Ready**：现有能力已接线 |
| P014-API-21.b 知识文档文件导入 | 文件上传/解析/形成草稿 | C | 文章 create/publish 有；未发现文件导入 operation | 文章创建/发布源码有；文件上传解析服务未发现 | 文章 CRUD Client 有，文件导入 Client 无 | Knowledge 页面编辑/发布文章；无文件接入 | Article DTO 不能代替安全上传、解析、来源、去重、草稿/审核与恢复 | FR-CS-001 授权维护/发布知识条目，但未明确文件摄入流程；ROLE-001；导入批次/来源可能需要 DB；可能调用文件扫描/解析服务 | 恶意文件、错误内容发布、来源不可追溯 | **Not Ready**：先确认 V1 范围及文件/审查/安全/回滚流程 |
| P014-API-22.a 单工单创建/单条分派 | 管理端工单操作 | A | `createWorkOrder`、`assignWorkOrder`、`listWorkOrders` 有 | Java WorkOrder Controller/Application Service 有 | 有 | 工单列表有；管理端当前未接单条创建/分派入口 | 单笔 request/response 字段由现有契约定义，创建/分派服务端实现存在；需任务 Spec 对齐页面输入和权限 | FR-WO-001/005/007、PAGE-WO-001、FLOW-004；角色由 operation 与页面 Active 规则控制；STATE-WO-001/分派并发复用；DB 已有；单 Java 域 | 新入口必须遵守 L3 风险、状态与分派权限，不能默认所有角色 | **Ready（仅单笔）**：可建立前端任务级 Spec；实施前再次核对 operation 授权及具体表单需求 |
| P014-API-22.b 批量分派 | 多工单分派 | C | 只有单笔 `assignWorkOrder`；无批量 operation | 未发现批处理用例 | 单笔 Client 有 | 未接线 | 缺全成/部分成功、逐笔结果、并发版本、重试和批量审计语义 | FR-WO-005/006 有单工单分派规则，未授权批处理；角色/STATE-WO-001 逐单检查；无批次 DB/跨服务授权 | 部分成功后难恢复；误派单影响住户维修 | **Not Ready**：先批准批处理语义、角色、幂等、审计和失败补偿 |
| P014-API-23.a 已有客服消息与对话查看 | 客服会话交互 | D | `listConversations`、`getConversation`、`createStaffMessage` 有 | Java Conversation 服务存在 | 有 | 列表/详情页面已调用读接口及员工消息 | 既有对话查看和回复覆盖该子项 | FR-CS-002/009、PAGE-CS-001/002；ROLE-001/002；消息追加不可变；对话 DB 有 | 不能将回信当成“新建会话”授权 | **Ready**：不重复建设 |
| P014-API-23.b 员工新建会话 | 管理端发起新客服会话 | C | `createOwnerConversation` 仅业主端；无 staff-create operation | Owner Conversation 实现仅处理业主建会话；未发现员工开新会话应用流程 | 业主创建 Client 有，员工创建方法无 | 客服管理端当前无“新建会话”调用 | 缺员工作为发起主体时的 owner/unit 绑定、起始消息、来源及写入审计 | FR-CS-002 允许客服补录线下诉求，但未定义“新建会话”字段/流程；ROLE-002/001；Conversation 状态机与 DB；单服务 | 业主端操作不能冒充员工操作 | **Not Ready**：补齐 Active 流程和会话主体/数据范围 |
| P014-API-23.c 对话转工单并关联来源 | 关联会话与新工单 | C | 管理端 `createWorkOrder` 有，但请求无 conversationId；内部 Agent 创建请求另有 conversationId | Java WorkOrder 应用创建流程存在；未发现管理端会话关联工单流程 | 公共创建 Client 无 conversationId；Agent Runtime/Tool Client 的字段不授权管理端使用 | 客服详情页无转工单调用 | 若要求关联来源会话，现有管理端 WorkOrderCreateRequest/Response 无来源会话字段；是否要关联尚非 Active 流程事实 | FR-WO-001 授权建单，FR-CS-002/009 授权对话处理；未定义跨实体链接/幂等；可能跨 Conversation/WorkOrder 事务和审计 | 把 Agent 内部 trusted conversationId 直接借给管理端会越过主体校验 | **Not Ready**：先由产品确认是否需关联来源及信任/事务规则，再判断 API 扩展 |
| P014-API-24.a 失败任务列表/重试 | 查看和重试失败任务 | D | `listFailedTasks`、`retryFailedTask` 有 | Java Failed Task 管理与重试源码有 | 有 | `AgentControlPage.vue` 已调用列表/重试 | 本子项已有服务端管理 API 和前端接线；不因 Candidate 罗列而重复计为缺口 | FR-AGT-009；角色域、幂等/重试状态按现有规则；既有 Agent 数据；Java→Runtime 调度链已存在 | 重试仍需遵守现有权限、幂等与冲突语义 | **Ready**：已覆盖 |
| P014-API-24.b Runtime 运行日志/快照管理读取 | 管理端查看 Agent Runtime 运行详情 | C | OpenAPI/Client 中有 Runtime `listAgentRuns` / `getAgentRun`，但属于内部服务契约；Java 公共管理 API 无对应代理面 | Python Agent Runtime 源码有运行记录查询；未发现面向浏览器的 Java 管理授权实现 | 生成物存在内部运行查询方法；存在不代表浏览器可安全直连 | 管理端 Agent 页已接 Java 控制/失败任务，未接运行日志/快照 | Runtime 运行记录不等于 UI 已获得脱敏/角色裁剪 DTO；缺面向管理端的授权聚合与快照边界 | FR-AGT-008 允许内部协作/运行事实；PAGE-AGT-002 角色域；运行状态/审计；Java→Python Runtime 跨服务边界 | Runtime 内部 API 暴露 prompt/context/凭据或绕过授权 | **Not Ready**：先定日志可见字段、角色/脱敏及 Java 中介边界 |
| P014-API-25.a Agent 控制状态读取 | 查看 Agent 自动动作控制状态 | D | `listAgentControls` 有 | Java Agent Control 管理查询实现有 | 有 | `AgentControlPage.vue` 已调用 | 现有控制状态列表不是策略配置；页面已使用，不构成缺口 | FR-AGT-006、PAGE-AGT-002；角色按业务域裁剪；既有状态及 DB；无新增跨服务 | 不把“控制状态”解释成策略明细或编辑权限 | **Ready**：已有读取已接线 |
| P014-API-25.b Agent 策略配置 | 策略查询/修改/生效 | C | 未发现管理策略 operation；`getAgentRun` 属运行详情查询，不是策略读取 | 未发现管理策略 CRUD/版本服务 | 未发现对应管理 Client；运行记录方法不等于策略方法 | 无策略管理调用 | 缺策略实体、版本、审批、生效/回滚、验证与审计 | AI Agent Spec 约束工具权限/L1-L3，不等于策略管理授权；ROLE-001 权限未自动包含 Agent 策略写入；新增 DB/状态并可能跨 Runtime | 影响自动执行行为，范围大 | **Not Ready**：先产品/安全决策，再补 Domain/Agent/权限/审计设计 |
| P014-API-26 审批规则查看 | 只读审批规则展示 | C（待确认静态文档展示可改判 D） | 无规则读取 operation；审批列表/详情不是规则定义 | 无审批规则服务 | 无规则方法 | 审批页显示具体审批请求，未展示已确认的规则视图 | 只有权威规则完全静态且在 Active 文档内时才可能无需 API；目前未确认原型内容、版本、生效期与权威源 | FR-AGT-003～005/STATE-APR-001 授权审批处理，不授权规则维护；ROLE-001/003；不新增状态/DB的前提是静态只读；无必要跨服务 | 静态规则过时或把审批实例误作规则 | **Not Ready**：负责人指定唯一规则源；再判 C 或 D |
| P014-API-27.a 催缴任务与提醒读取 | 查看催缴任务及既有提醒 | D | `listCollectionTasks`、`getCollectionTask`、`listReminders` 有 | Java 催缴查询实现有 | 有 | `CollectionTasksPage.vue`、详情页已读取任务与关联提醒 | Candidate 中已有读取字段/关系已供页面使用；不是任务创建或批量发送的缺口 | FR-COL-001/003；ROLE-003 数据域；催缴/提醒既有 DB 与状态；无新跨服务 | 保持争议暂停及数据域裁剪 | **Ready**：现有读取已接线 |
| P014-API-27.b 跳过单次提醒 | 财务人工跳过某次计划提醒 | B（契约已有、服务端缺实现） | `skipReminder` 有，声明 ROLE-003 | `CollectionTaskController` 只有任务/详情/提醒 GET；未发现 skip POST 路由。`CollectionReminderCommandService` 没有跳过命令方法 | 有 | 管理端未发现 `skipReminder` 调用 | Active 业务允许财务跳过单次提醒，但当前只有契约/Client，不能据此称后端能力已实现；缺真实 Java HTTP 实现及其状态校验/审计，之后才可评估前端接线 | FR-COL-003；ROLE-003；只作用于单个未发送计划提醒，STATE-COL 及争议暂停/幂等必须遵守；应复用现有 reminder DB；Java Collection 域 | operationId/Client 可能让前端误以为接口可用；需核清契约与服务端实现差异 | **Not Ready**：先对齐既有授权操作的服务端实现，验证端点/状态/审计后再建立前端接线任务；不新增业务语义 |
| P014-API-27.c 催缴任务创建 | 人工创建追缴任务 | C | 催缴查询有；无管理端创建 operation | Java 存在任务扫描/运行管理，不等于人工新建入口 | 查询 Client 有 | 催缴页目前无此新建操作 | 缺人工创建条件、输入字段、重复任务处理和来源标记 | FR-COL-001 任务按既定扫描/规则生成；角色 ROLE-003/001 的人工流程需明确；STATE-COL-001、幂等/审计；可能任务 DB | 绕过扫描规则生成重复催缴 | **Not Ready**：确认是否允许人工建任务及来源、状态转换 |
| P014-API-27.d 批量提醒 | 批量向业主发送催缴消息 | C | `agentSendReminder` 属 Agent 内部工具；存在 `skipReminder` 单次操作，无管理批量发送合同 | Python/Agent 工具与 Java Worker 发送流程存在；无管理批处理用例 | Agent 方法生成存在但不授予管理端使用 | 管理端未接批量发送 | 缺批次接收对象、渠道、频控、审批、全/部分失败、重试与状态回报 | FR-COL-003 允许按既定规则的 L1 兜底提醒，不授权人类任意批量推送；ROLE-003/001 边界；STATE-COL；幂等、审计、消息跨服务 | 重复触达、争议暂停期间发送、重复或错发 | **Not Ready**：按独立新写业务审批，定义频控/暂停/审批/幂等 |
| P014-API-28 催缴列表导出 | 导出欠费/催缴数据 | C | 查询 operation 有，无导出 operation | 有列表查询，无导出实现证据 | 查询 Client 有 | `CollectionTasksPage.vue` 有列表/筛选，无导出调用 | 现有分页响应未证明可安全完整导出；缺范围、字段和留痕定义 | FR-COL-001～011 不授权文件导出；ROLE-003/001；金额/隐私脱敏；无导出状态 DB；跨服务依赖未定 | 全量催缴信息批量泄露、筛选与导出不一致 | **Not Ready**：定导出列、范围、权限、完整分页和审计后再选实现方式 |
| P014-API-29 催缴策略管理 | 策略查看/修改 | C | 无策略 operation | 任务查询与执行源码存在，无策略管理实现 | 无策略方法 | 无策略接线 | 催缴任务/提醒不是策略实体；缺规则来源、版本、适用范围、审批/回滚 | FR-COL-001～009 规定部分确定业务规则，不授权通用策略编辑；ROLE-003 及 Agent 风险等级；新 DB/状态/跨 Worker 或 Runtime | 可能绕过争议暂停、触达频控及审批 | **Not Ready**：先确定策略属于 V1 与不可变/审批模型 |
| P014-API-30 审计报告导出 | 导出审计记录 | C | 列表/详情有；无导出 operation | 有审计查询，无报告导出服务证据 | 查询 Client 有 | `AuditEventPage.vue` 已接列表/详情，无导出 | 事件 DTO 有脱敏上下文，不证明全量导出完整性/字段/水印/审计链 | FR-OPS-001～003 不含导出授权；审计角色域必须保持；审计不可变；导出行为也须记审计，需定义 DB/服务边界 | 导出本身包含敏感安全/业务事件 | **Not Ready**：定范围/角色/脱敏/留痕/生成边界 |
| P014-API-31 收费标准批量导入/导出 | 费率文件操作 | C | 单条列表/创建/更新存在；无批量文件 operation | Billing 单项服务存在；未发现收费标准批处理实现 | 单项 Client 有 | `ChargeStandardPage.vue` 入口禁用/无有效导入导出调用 | 缺模板、批次验证/确认、原子或部分成功、失败报告、导出字段与审计 | FR-BILL-001～003 定义费率种类/单项维护，不授权批量操作；ROLE-003 写、ROLE-001 按需求可查看/停用；费率版本/账单影响需处理；可能新 DB/批次服务 | 批量费率错误影响正式账单并可能历史错算 | **Not Ready**：先批准批量边界与错误/回滚/版本策略 |
| P014-API-32 工单重开确认前端接线 | 工单 CLOSED 后业主申请重开，由物业确认 | D（前端接线缺口已闭合） | `confirmWorkOrderReopen`、`getWorkOrder` 有；契约支持 `approved:true/false`（确认/驳回） | Java WorkOrder Controller/Application Service 源码有；源码接受 CLOSED 或 PENDING_INSPECTION，待申请为 true | 生成方法有，参数含 `If-Match` 和必填 `approved` | `WorkOrderDetailPage.vue` 只接确认：当前 UI 仅 CLOSED 且 `reopenRequested` 并按 ROLE-001/002 显示，If-Match 用 detail.version，提交 `{approved:true}`，成功/409 后重载；不提供驳回入口 | `WorkOrderDetailResponse` 含 status、reopenRequested、version；API 支持驳回和可选 comment，但 P016 任务明确未接驳回路径 | FR-WO-009、FLOW-004、STATE-WO-001、AC-012、TEST-WO-004；ROLE-001/002；FLOW/契约允许 CLOSED/PENDING_INSPECTION→确认后 IN_PROGRESS，P016 前端范围仅 CLOSED；并发 409；工单/审计 DB 现存；Java 单服务 | P016 自动门禁已通过；隔离环境真账号写入和并发冲突尚待手工验收；本轮不宣称运行时验证 | **Ready**：P016 范围内的确认接线无 API 缺口；驳回 UI 若另行提出须单独评审，不得视作本次授权 |

## 4. 分类计数与 Ready 清单

父候选总数仍为 32；复合项已拆成子能力。本文不以类别计数代替逐项结论，类别数量也不等于接口数量或实现状态。

可进入下一步规划的范围：

1. **A：P014-API-01.b 本人工作项列表、P014-API-02.c.1 按账号查看最近登录、P014-API-22.a 单工单创建/单条分派**：契约、Client、Java 实现和 Active 流程均有；仅可基于现有字段写前端任务级 Spec，分别复核角色域/分页、审计域过滤及操作权限/表单事实。
2. **D：现状已覆盖或缺口已闭合**：P014-API-01.a、02.a、02.b、03.a、04.a、05.a、06.a、06.c、07.a、08.a、09.a、10.a、11.a、12.a、13.a、14.a、14.c、14.e、15.a、16.a、16.b、19.a、21.a、23.a、24.a、25.a、27.a、32。D 不产生 API 实施任务；API-32 的真环境手工验收继续由 P016 记录。
3. 其余 B/C 子项都是 **Not Ready**。Ready 不允许被解释成批量编码授权；每个 A 项仍须独立任务级 Spec 和 Review。

## 5. 关键结论与待定事实

- 原 P015 首轮记录中“API-32 前端尚未接线”已过时；P016 已完成 Vue 调用和自动化门禁，本次改为 D（缺口闭合），真实隔离环境验收仍未完成。
- `getInternalAccount`、`getOwnerAccount`、`getKnowledgeArticle` 契约和 Client 均存在；基础详情响应分别与列表 item 共用响应结构，不能仅因候选列了详情 operation 就认定缺口。
- 工单重开 API 本身支持 `approved=true` 确认和 `approved=false` 驳回；当前 P016 前端只实现负责人限定的 CLOSED 确认路径，服务端也接受 PENDING_INSPECTION。不得把“本次 UI 不含驳回”误读成 API/流程不支持驳回，也不得自行扩展前端状态范围。
- 内部账号最近登录可复用既有 `listAuditEvents` 按 `objectType=internal_account` 与 `objectId` 查询；但当前身份服务对创建、更新/角色、启停和重置密码主要写应用日志，未发现对应 AuditEvent 追加。故“有审计查询 API”不能等同“这些账号变更已可查”，应把后端事件写入缺口与前端登录查询接线分开。
- `listAgentRuns`、`getAgentRun`、`resumeAgentRun` 虽可在生成物/Runtime 调用中定位，但属于内部 Agent Runtime 契约；当前管理端 Java 授权面未因此具备可安全供浏览器调用的详情/恢复 API。失败任务列表和重试则是另一条已有管理能力，API-24 已拆开记录。
- API-21 的文章创建/发布已由管理端页面接线；文件上传与解析属于独立缺口，不能把整项都标成“知识库 API 缺失”。
- API-25 引用的 `listAgentControls` 是已接线的 Agent 控制状态查询，不是策略读取；`getAgentRun` 是运行详情，不是策略读取。策略配置仍属未授权的新能力。
- API-27 的催缴任务/提醒读取已接线；FR-COL-003 明确允许财务按现有规则跳过单次提醒，但 `skipReminder` 目前只在 OpenAPI/Client 中存在，Java 未发现对应 HTTP 实现。不能因契约已列出就归为可接线；它是已有授权业务对应的服务端实现缺口，不能扩大解释为批量跳过、任意提醒或策略编辑。
- 账号编辑、审批规则查看、各类导出、批量通知、批量分派、策略编辑等均不能由原型按钮或 OpenAPI operationId 推导出 Active 授权。联系人批量导入已由 FR-ADM-007/FLOW-002 授权，且现有通用台账导入实现已覆盖，不属于缺失 API。
- 首轮复核有几处证据未对到页面/源码：台账导入 UI 的“字段映射预览”明确仍缺返回数据；联系人导入已由通用导入模板与 Java 确认服务实现；工单详情 DTO 已包含推荐理由、置信度、L3 原因、分类时间和时间线；账号变更历史未被写入 AuditEvent。以上均已在子项表修正。
- 已有审计/导入/列表 DTO 能覆盖部分页面内容，不等于 Candidate 中的统计、完整历史、批次汇总、全量导出已满足。
- 本次源码核查没有发现需要在 P015 内裁决的 Active 文档与运行实现冲突；不确定的字段/数据来源留在 B/C 缺口，实施前仍需核对。

## 6. 证据索引

- Candidate 原始明细：`tasks/completed/P014-UI-12-admin-prototype-fidelity.md:60-97`。
- 需求与权限：`docs/02-v1-prd.md` §角色、BR-001/004、FR-ADM-001～009、FR-WO-001～009、FR-BILL-001～014、FR-COL-001～011、FR-AGT-003～010、FR-OPS-001～006。
- 页面/流程：`docs/03-product-design.md` 页面目录，`FLOW-002`、`FLOW-004`～`FLOW-008`；`docs/04-domain-model.md` `STATE-WO-001`、`STATE-IMP-001`、`STATE-COL-001`、`STATE-APR-001`、`ENTITY-OPS-002`、§7/§8。
- 接口/Client：`docs/06-api-contract.yaml` 对应 operation 与 Schema；`packages/api-client/src/generated/sdk.gen.ts`、`types.gen.ts`。
- 代码调用：按 Candidate 页面列于 `apps/web/src/admin/`；Java 端对应模块位于 `apps/server/src/main/java/com/propertyagent/server/` 下的 `operations`、`identity`、`property`、`importjob`、`knowledge`、`customerservice`、`workorder`、`billing`、`collection`、`approval`、`agentbridge`。Agent Runtime 在 `apps/agent-runtime/`。
- 追踪/测试：`docs/traceability-matrix.md` §3 FR 对照；`docs/08-quality-spec.md` AC/TEST 对照，尤其 AC-012 / TEST-WO-004。Quality Spec 中的覆盖映射不代表本轮重新执行了对应测试。
- API-32 实施结果与边界：`tasks/completed/P016-API-01-work-order-reopen-confirmation.md`；代码调用点 `apps/web/src/admin/workorders/WorkOrderDetailPage.vue`。本文件分类为 P015 Review 时的现状快照，后续手验结果由 P016 任务记录。

## 7. 更新文件、验证和完成条件

| 文件 | 本次作用 |
|---|---|
| `docs/plans/completed/P015-admin-api-gap-review.md` | 重新打开 P015 并记录 32 项完整复核 |
| `docs/plans/completed/P014-admin-prototype-layout-refinement.md` | 更新候选评审入口和 API-32/P015 状态链接 |
| `docs/CURRENT.md`、`docs/00-index.md` | 登记 P015 当前 Active 状态与文档入口 |

- 本轮只允许修改上述计划/索引文档；不得修改业务源码、Migration、OpenAPI、生成 Client 或前端。
- 文档完成检查：32 个父 Candidate 各出现一次；Mixed 项的子能力可分别分类；确认 Active 链接均指向本计划；运行 `git diff --check`。
- 不运行代码测试。本轮静态阅读不声称 Java/Python endpoint 已在运行环境验证。
- 完成条件：所有 Candidate 已覆盖必需字段；Ready/Not Ready 有依据；P015、P014、CURRENT 和 index 状态一致。满足后停止，不做 API Spec 或编码。

## 8. 进度与决策日志

- [x] 2026-09-28：复核 P014-API-01～32 的 Active 需求、契约、生成 Client、Java/Python 源码及 Vue 调用点；静态证据和未验证边界已记录。
- [x] 2026-09-28：逐项分类，复合项拆分；更新 P016 完成后的 API-32 当前状态。
- [x] 2026-09-28：负责人启动 Review 后复核原型入口与真实 DTO/实现；修正联系人导入、映射预览、工单决策字段与账号审计误判，并进一步拆分多指标 Candidate。
- [x] 2026-09-28：二次检查 Candidate 所列 operationId 覆盖；将 Agent Runtime 恢复、知识文章既有创建/发布、Agent 失败任务重试、控制状态查询、催缴单次跳过与批量提醒拆分或明确，避免父 Candidate 掩盖已有能力。
- [x] 2026-09-28：负责人确认本轮 Review 通过，认可分类、子项拆分与 Ready 建议；本确认不授权任何 API 编码或绕过独立任务 Spec Review。
- [ ] 后续仅对负责人批准的 A 项建立独立实施任务 Spec；B/C 项先补 Active 产品事实。
- [x] 2026-09-28：P016-B01 Review 确认工单管理端 PAGE/API 限 ROLE-001/002，ROLE-004 使用个人维修端；更新 12.a/12.b/13.a/13.b 权限事实，保留既有 Candidate 分类及未实现边界。

### 决策日志

- 2026-09-28：首轮 P015 分类完成后曾归档；本次负责人要求对全部 Candidate 再核一次，因此将同一 P015 计划从 `completed` 重新移回 `active`，保留原历史并以本版结论为当前状态。
- 2026-09-28：API-32 按 P016 当前前端代码改判为 D（前端缺口已闭合）；保留真实隔离环境手工验收待办，不将自动化门禁扩写成运行时验证。
- 2026-09-28：API-22 拆出已有单笔创建/分派 A 与未授权批量分派 C；其他原型写入口按 Active 流程授权单独判断。
- 2026-09-28：API-27 复查发现 `skipReminder` 虽有 OpenAPI 与 Client，但 Collection Java Controller/命令服务无对应实现；改为 B/Not Ready，记录契约与源码不一致，避免仅凭 operationId 判为已有可调用能力。
- 2026-09-28：负责人确认本轮 Gap Review 通过；通过范围仅为现状分类、缺口证据和 Ready 建议，不代表 A 项已获编码授权，B/C 项仍须先补齐产品事实。
- 2026-09-28：负责人确认工单管理端/维修端角色边界；修订相关 Candidate 的页面/API 权限范围，原 Gap Ready 分类与代码现状结论不变（v1.2.2）。
- 2026-09-28：P016 完成 API-32 隔离环境成功/并发冲突/角色验收，克隆测试库已清理；该结果关闭 P016 Phase 1 手验门槛，不改变 P015 本轮 Gap 分类快照（v1.2.3）。

## 9. 修订记录

- 2026-09-28：建立 P015 Active v1.0.0，完成首轮 API Candidate 分类。
- 2026-09-28：负责人确认首轮评审完成，归档为 v1.1.0。
- 2026-09-28：负责人要求重新完整核查；移回 Active，更新分类证据、Ready 状态和运行时验证限制（v1.2.0）。
- 2026-09-28：负责人确认本轮 Review 通过，记录审批范围与后续门槛（v1.2.1）。
- 2026-09-28：补记 P016 API-32 后续隔离手验已通过，不回写改变本轮现状分类结论（v1.2.3）。
