# 任务级 Batch Spec：P016-B02 身份、账号与运营审计
> 状态：B02 已关闭（2026-10-13）；Phase 1～7 已完成，C08 Deferred 不计交付；C05 页面功能验收未单独记录的限制保留。

## 批次核验与收口（2026-10-13，当前结论）

- 负责人本轮明确要求核验并收口 B02；复用各 Child/ExecPlan 的独立 Review、自动验证和已有人工验收，不把自查当独立 Review。
- C01/C02 接线及验收完成；Phase 2 身份/审计/安全隔离回归 108/108；C03/C04/C06/C07/C09/C10 已验收关闭；C05 独立 Review 修复、Java 877/877 与隔离真实 HTTP 38/38 已完成。C05 负责人视觉验收通过，页面功能验收未单独记录，不补写 PASS。
- C08 微信绑定统计继续 Deferred：当前 F001 无微信身份绑定，不新增统计、不推算 0%，未来恢复需重新确认范围与门禁。
- 交付核验：刷新 origin/main 后确认当前业务源码与 main 一致；PR #60 merge `c44994f` 的统一验证和安全扫描均 SUCCESS，历史 B02 交付已包含在该 main 基线。当前未提交修改均为既有治理范围，不混入业务交付结论。
- 结论：按已批准范围关闭 B02；下文日期化记录保留为历史，不恢复旧的“整体未关闭”状态。共享当前状态以 P016 Roadmap 为准。

## 目标与依据

- **目标：** 按 P016 已批准顺序接通本人待办与账号级登录查询；随后逐项定义账号审计补齐、审计统计/异常处理、业主账号扩展、批量通知和审计导出的任务边界。缺少产品事实的项保留在本 Batch，但不得进入实施。
- **输入版本与核查日期：** P015 v1.2.3、P016 v0.8.5；PRD v1.1.11、Product Design v1.1.15、Domain Model v1.1.4、System Design v1.1.9、OpenAPI v1.1.18、Quality Spec v1.4.16、Traceability Matrix v1.1.14；代码、生成 Client、测试静态核查于 2026-09-30。
- **范围：** Candidate `01.b`、`02.a/b/c.1/c.2`、`03.a/b/c`、`06.a/b/c/d/e`、`20`、`30`；遵循 P016 B02 的七个 Phase 及其行内顺序。
- **Out of Scope：** 内部账号既有 CRUD 重做；增加未经批准的账号角色/权限；改变 WorkItem 或 AuditEvent 既有状态/保留语义；扩展 C04 已确认统计范围；改变已确认的 C05 处置规则、微信绑定率或导出字段；Agent 自主发送通知。C05 实施按独立 Child Spec 管理，归档遗留见其 Review 记录；C09 已按获批规则定义独立公告模型；复杂 Child Spec 须按自身 Coding Ready 状态和负责人指派推进。

## 本次核实的实现事实

| Candidate | P015 分类 / Gap Ready | 当前契约、Client、Backend、Frontend、Test | Design Ready | Coding Ready | 结论/Blocker |
|---|---|---|---|---|---|
| `01.b` 本人工作项列表 | A / 是 | `GET /my-work-items`、生成 `listMyWorkItems`、`WorkItemControllerIntegrationTest` 与 `WorkItemPostgreSQLIntegrationTest` 存在；`WorkItemQueryService` 已按负责人 2026-09-30 确认的角色可见范围统一为可见域并集（ROLE-001 全域；ROLE-002 客服域；ROLE-003 计费与催缴域；ROLE-004 工单域；多角色并集），不再按 `assignedToId` 过滤 | 是：PRD FR-OPS-004、PAGE-HOME-001、Quality TEST-OPS-002、Traceability 已同步 | 是：已实施（服务端语义统一 + `AdminHome.vue` 待办面板 + 前端测试） | C01 实施完成，待负责人验收；不按“已有 API”跳过语义确认 |
| `02.a` 内部账号 CRUD | D / 不新增 Gap | OpenAPI、Client、`AccountList.vue`、Identity Controller/Service 和身份测试均存在 | 既有 | 否：仅作为回归基线 | 不重复实现或扩大角色编辑范围 |
| `02.b` 内部账号详情 | D / 不新增 Gap | `getInternalAccount`、生成 Client 与 `InternalAccountResponse` 已有；当前列表直接复用列表行 DTO | 既有 | 否：仅作为回归基线 | 有实际详情需求时复用现有 operation |
| `02.c.1` 按账号查看最近登录 | A / 是 | `listAuditEvents` 和 Client 已有；Java 登录成功事件记录 `objectType=internal_account`、`objectId=账号 ID`；`AccountList.vue` 已新增按账号查询（`objectType/objectId` + `LOGIN_SUCCEEDED` + `SUCCESS`，limit=4）、右侧面板账号上下文与请求序号防串数据 | 是：交互已同步 Active `PAGE-ADM-001` | 是：已实施（前端接线 + 后端筛选集成断言 + 前端测试） | C02 实施完成待验收；未改生产 API/Backend/DB |
| `02.c.2` 账号角色/启停/重置历史 | B / 是 | Audit API/Client 已有；内部账号成功写路径无完整 AuditEvent；账号页“权限变更记录”是未接线占位。本人改密也未审计 | 是：负责人通过 C03 Spec Review；审计动作/脱敏/事务规则和账号历史面板已同步 Active 文档 | 是：负责人 Spec Review 通过，正式 Coding Readiness Ready | C03 已实施、自动门禁通过并于 2026-10-02 负责人验收关闭 |
| `03.a` 审计列表/详情 | D / 不新增 Gap | `listAuditEvents`/`getAuditEvent`、Client、Java Controller/QueryService、`AuditEventPage.vue` 与审计查询测试存在 | 既有 | 否：仅回归 | 不重复造列表/详情 API |
| `03.b` 趋势/异常账号统计 | B / 是 | API、生成 Client 与审计页统计已实施；当前页旧计数与新全量统计分离 | 是：FR-OPS-007、PAGE-AUDIT-001、AC-038、`getAuditEventStatistics`、TEST-OPS-003 已同步 | 是：Review、Coding Ready、自动化门禁和负责人验收通过 | 已关闭（2026-10-02）；Phase 3 下一项 C07 |
| `03.c` 审计异常处理闭环 | C / 是 | 审计异常 Case API/状态机、V29、管理端入口与队列/详情已实施；D1–D8 已传播至 Active 文档 | 是：FR-OPS-010/BR-033/AC-044、PAGE-AUDIT-001/002/FLOW-010、ENTITY-OPS-006/STATE-EXC-001/INV-019、System Design §10.7、OpenAPI 七个 operation、TEST-SM-011/TEST-OPS-006 和 Traceability 已 Active | 实施与自动验证完成（集成 37、PostgreSQL 6、前端 12；后端全量 `clean verify` 877/877）；2026-10-04 隔离环境真实 HTTP 验证 38 项通过 | [已归档 C05 Child Spec](completed/P016-B02-C05-audit-exception-lifecycle.md)；独立 Review 未发现未解决的 Blocking/Major，C05 于 2026-10-04 正式关闭；负责人视觉验收通过，功能页面验收未单独记录 |
| `06.a` 业主账号列表 | D / 不新增 Gap | 现有 OwnerAccount 查询、Client、页面和服务端权限测试存在 | 既有 | 否：仅回归 | 复用现状 |
| `06.b` 编辑业主账号 | C / 是 | OpenAPI `updateOwnerAccount` 和 Backend 方法存在；`OwnerAccountsPage.vue` 未接线。负责人已批准仅编辑手机号、ROLE-001/002；INV-015 绑定关系保持不变，更新审计、旧 Session 和乐观并发规则已同步 Active 文档 | 是：FR-ADM-006/BR-029、PAGE-ADM-005、AC-041、OpenAPI、TEST-IDN-006 已同步 | Ready：六维 Spec Review、Coding Readiness、实施和自动门禁完成；负责人功能/视觉验收通过 | [已完成 C06](completed/P016-B02-C06-owner-account-edit.md)；Phase 4 已关闭 |
| `06.c` 当前状态分组 | D / 不新增 Gap | 列表 DTO 已有状态，OwnerAccounts 页面按既有状态分组 | 既有 | 否：仅回归 | 不新增“冻结”等状态 |
| `06.d` 注册/新增统计 | B / 是 | 统计 API、Client 与业主账号页汇总卡片已实施 | 是：FR-ADM-011、PAGE-ADM-005、AC-039、`getOwnerAccountStatistics`、TEST-IDN-004 已同步 | 是：负责人 Spec Review、编码授权和验收通过 | 已关闭（2026-10-02）；C08 Deferred，下一阶段 Phase 4 |
| `06.e` 微信绑定统计 | B / 是 | OwnerAccount API 只含联系人/房屋绑定；F001 明确不含微信授权登录，源码/契约未找到可信微信身份绑定关系 | 延期 / 当前不适用 | 否 | C08 按当前 Active 范围延期；不建接口、不显示绑定率或推算 0%；未来身份绑定需求获批后重开 |
| `20` 业主批量通知 | C / 是 | Active FR-OPS-008/BR-030/031、STATE-NOT-001、OpenAPI v1.1.23 和实现均已完成 | 是：ROLE-001 服务公告、受众预览/快照、限频/失败恢复/审计与本人收件箱均已入 Active 文档 | 是：负责人 Review、Coding Readiness、实现及自动门禁完成 | C09 于 2026-10-03 经负责人功能/视觉验收通过并关闭；不调用 Agent/Conversation/Collection 发送入口 |
| `30` 审计报告导出 | C / 是 | 审计列表/详情与 DTO 已有；导出 API/Client、后端与页面实现完成；负责人于 2026-10-03 确认功能/视觉验收通过 | 是：FR-OPS-009/BR-032/INV-018/AC-043、PAGE-AUDIT-001、OpenAPI 与 TEST-OPS-005 已 Active | 是：负责人 Spec Review 通过并授权编码；负责人功能/视觉验收与 TEST-OPS-005 自动化验证均通过 | [C10 Child Spec](completed/P016-B02-C10-audit-export.md)；Phase 6 已关闭、C10 归档 |

## Candidate、Phase 与放行条件

| Phase（严格沿用 P016） | 子项及行内顺序 | Spec / 工作范围 | 前置依赖与放行门槛 |
|---|---|---|---|
| 1 既有能力接线（W0） | 先 `01.b`，再 `02.c.1` | [C01 本人待办接线](completed/P016-B02-C01-my-work-items-wiring.md)（验收通过）、[C02 账号最近登录接线](completed/P016-B02-C02-account-login-history-wiring.md)（验收通过） | **已完成（2026-09-30）**：两项分别实施、验证并由负责人验收通过；Phase 1 闭环 |
| 2 现状回归基线（W1） | `02.a/02.b/03.a/06.a/06.c` | Batch 主 Spec 回归清单；只验证既有行为，不新增端点 | **已完成（2026-09-30）**：`IdentityIntegrationTest` 10/10、`OwnerPortalIntegrationTest` 18/18、`OwnerAccountApplicationServiceTest` 1/1、`AuditIntegrationTest` 34/34、`AuditEventQueryIntegrationTest` 28/28、`AuditEventConcurrencyIntegrationTest` 2/2、`SecurityIsolationIntegrationTest` 15/15，合计 108/108；前端 Web 185/185。身份/审计 DTO、角色域与 Tenant 隔离回归通过，未新增端点 |
| 3 普通查询扩展（W2） | 先 `03.b`，再 `06.d`，`06.e` 延期 | [C04 审计异常统计](completed/P016-B02-C04-audit-anomaly-statistics.md)、[C07 业主注册统计](completed/P016-B02-C07-owner-registration-statistics.md)、[C08 微信绑定统计](P016-B02-C08-wechat-binding-statistics.md) | C04、C07 均已验收关闭；C08 当前无实施范围，Deferred |
| 4 审计记录与账号普通写（W3） | 先 `02.c.2`，再 `06.b` | [C03 内部账号变更审计](completed/P016-B02-C03-internal-account-audit.md)、[C06 业主账号编辑](completed/P016-B02-C06-owner-account-edit.md) | C03、C06 均完成实施、自动门禁和负责人功能验收；Phase 4 已关闭 |
| 5 批量通知（W4） | `20` | [C09 业主批量通知](completed/P016-B02-C09-batch-owner-notification.md) | 实施与定向自动验证完成；负责人于 2026-10-03 确认功能/视觉验收通过，Phase 5 关闭。全量 Web 有一条既有无关 Token 断言失败，详见证据 |
| 6 审计导出（W5） | `30` | [C10 审计导出](completed/P016-B02-C10-audit-export.md) | Child Spec Review/Coding Readiness/授权、实现、负责人功能/视觉验收与 TEST-OPS-005 自动化验证均通过；Phase 6 已关闭、C10 归档 |
| 7 状态化异常处理（W6） | `03.c` | [C05 已归档 Child Spec](completed/P016-B02-C05-audit-exception-lifecycle.md) 与 [C05 已归档实施 ExecPlan](../docs/plans/completed/P016-B02-C05-audit-exception-lifecycle.md) | 已由 zcode 完成实施与自动验证（V29、operations 后端、Identity 资格端口、管理端建案入口与队列/详情；全量门禁结果见归档计划）；负责人确认视觉验收通过并指示归档，Phase 7 按指示关闭；三条 Review 遗留已修复并重跑门禁；2026-10-04 隔离环境真实 HTTP 验证 38 项通过（证据见 `evidence/P016-B02-C05-evidence.md`） |

**实施规则：** Phase 严格串行；各 Child Spec 可按顺序设计和 Review。任何 Not Ready 子项及依赖不得编码；独立已通过门禁的子项只能在它所属 Phase 放行时实施。此处 Review 是作者自查结果，负责人 Review 尚未完成，不授权执行。

## 共同影响面

| 方面 | 当前事实 | 本 Batch 计划 / 待确认 |
|---|---|---|
| 修改模块和文件 | Backend `identity`、`operations` 已分别承载账号、WorkItem、AuditEvent；现有 Web 页面见各 Child Spec | C09 增 `operations` 公告批次与 `workflow` Handler、`identity.api`/`property.api` 查询端口、管理公告页及业主消息页公告分区；精确清单见 C09 Child Spec |
| OpenAPI 与生成 Client | `listMyWorkItems`、`listAuditEvents`、账号/业主账号既有 operation 与生成 Client 可用；02.c.1 可用 `objectType/objectId/action/result` 筛选 | C04/C07 已实现；C08 Deferred。C09 四个 operation 已进入 Active OpenAPI；C10 `exportAuditEvents` 已实现；C05 七个 Case operation 已进入 Active OpenAPI v1.1.26，实施时按产品事实 → OpenAPI → Client 生成 |
| Backend | WorkItem 服务端按身份角色和可信 Tenant/Community 过滤；审计查询按 businessDomain 等角色域裁剪；账号 CRUD 已存在 | C09 由 operations 持有公告业务，workflow Worker 可靠受理/恢复，SecurityConfig 精确角色 matcher；其他复杂项按 Child Spec 决策后映射 |
| Frontend | 既有管理端账号页与业主消息页已存在 | C09 增 PAGE-ADM-006 预览/确认/进度、PAGE-OWN-003 只读公告分区；C10 已按 PAGE-AUDIT-001 增加 ROLE-001 导出与状态反馈 |
| Database / Migration | 有 `work_item`、`audit_event`、identity、绑定和 WorkflowTask 数据 | C09 增 owner_notification_batch/item 两表；C10 无新增实体或 Migration，复用 AuditEvent；C05 已登记 V29 新建 Case 当前态与双域复合约束 |
| 权限与 Tenant 范围 | WorkItem 端点允许 ROLE-001～004 并由后端按角色域/本人过滤；审计 API 允许 ROLE-001～004 后按 BusinessDomain/SECURITY 规则裁剪；内部账号管理 ROLE-001；业主账号管理页面/API 现有 ROLE-001/002 | C06 沿用 ROLE-001/002；C09 仅 ROLE-001 发起/查询、ROLE-005 仅本人收件箱；C10 导出仅 ROLE-001，Tenant/Community 从可信上下文取得并由 SQL 显式过滤 |
| 状态机 | WorkItem、账号 ACTIVE/停用和 AuditEvent 既有事实；INV-015 不变 | C09 按 STATE-NOT-001 处理 RUNNING/COMPLETED/INTERRUPTED 和 PENDING/SENT/SKIPPED/FAILED；C05 按 STATE-EXC-001 处理 OPEN/IN_PROGRESS/CLOSED，不修改 AuditEvent |
| 错误状态 | 既有 Problem Details、403/404、分页和页面通用 Loading/Empty/Error 状态 | C09 已定义批次冲突/失败码；C10 使用 INVALID_EXPORT_RANGE、EXPORT_LIMIT_EXCEEDED 与通用查询/审计失败反馈；C05 已定义 400/401/403/404/409/500 与对应 Problem code |
| 并发 / 幂等 | Phase 1 为 GET，只读分页；C06 既有 PUT 使用后端乐观更新，冲突返回 409 | C06 保留现有乐观并发；C09 按预览指纹、批次 Idempotency-Key、同社区 RUNNING 唯一与 10 分钟限频处理；C05 按 If-Match、唯一源事件、并发认领和 409 冲突规则处理 |
| 审计 | AuditEvent append-only、context 只存脱敏摘要 | C03/C06 已完成；C09 定义 OPERATIONS 批次摘要事件；C10 记录授权导出；C05 定义成功事务审计与权限/对象隐藏写拒绝的独立脱敏审计 |

## 测试、验收与回归

- **单元、集成与契约测试：** Phase 1 复用 `WorkItemControllerIntegrationTest`、`WorkItemPostgreSQLIntegrationTest`、`AuditEventQueryIntegrationTest`、`AuditIntegrationTest`；补充前端组件测试覆盖接线结果。C03 后端审计事务/脱敏与账号历史面板、C04/C07 统计、C05 状态机、C06 账号不变量、C09 批量部分结果/恢复、C10 导出隔离按各自 Child Spec 定义；C08 当前延期，无实施测试。
- **前端门禁：** 受影响 Web 单元测试、typecheck、lint、必要 build；需要串行运行 TypeScript 类型生成相关任务，避免覆盖 `components.d.ts`。
- **权限与页面状态：** 检查角色可见性、Tenant/Community 隔离、loading/empty/error/disabled、错误反馈、成功反馈。只读 Phase 不引入业务写按钮。
- **Phase 1 可观察验收：** (1) 以不同角色登录管理端，首页调用生成的 `listMyWorkItems`，列表条目、分页/状态与服务端返回相符；无数据呈现明确空态、加载/失败有反馈；切换角色及 Tenant 测试时不显示其他业务域/操作者项目。 (2) 在 ROLE-001 账号页选定一账号，页面只通过生成 Client 查询其 `internal_account` 对象的 `LOGIN_SUCCEEDED/SUCCESS` 事件；无记录为空态、查询失败错误态，其他账号事件不出现。不得发写请求。
- **Phase 2 回归：** 以角色矩阵检查内部账号列表/详情/启停/重置既有边界，OwnerAccount 列表/状态及 INV-015，AuditEvent 列表/详情、businessDomain 裁剪、SECURITY 本人可见及 append-only。
- **人工验收：** C01 已由负责人明确保留本人视觉验收，完成前不归档并阻止 C02 实施；C02 完成实施后按 Child Spec 手测账号切换、登录记录列表和页面状态。不得以静态源码核查代替真实登录态页面结果。各复杂项人工验收在其 Child Spec 规定。
- **回归范围：** 管理工作台、内部账号页、业主账号页、审计查询；Identity/Operations 控制器和集成测试；角色/多角色并集、Tenant/Community、RLS、生成 Client/OpenAPI 与 Web typecheck/lint/build。Phase 2 之后按 Child Spec 增加对应回归，不扩大到无关业务域。

## Child Spec 与 Blocker

| Child Spec | Candidate / Phase | 当前结论 | 主要解阻条件 |
|---|---|---|---|
| [C01 本人工作项接线](completed/P016-B02-C01-my-work-items-wiring.md) | `01.b` / 1 | 已完成：功能、自动化与视觉验收均通过（负责人 2026-09-30 确认） | 已归档（2026-10-04） |
| [C02 账号登录历史接线](completed/P016-B02-C02-account-login-history-wiring.md) | `02.c.1` / 1 | 验收通过（2026-09-30）：按账号过滤现有成功登录审计，面板展示账号上下文与状态分支，请求序号防串数据 | 已归档（2026-10-04） |
| [C03 内部账号变更审计](completed/P016-B02-C03-internal-account-audit.md) | `02.c.2` / 4 | 负责人 Spec Review、Coding Readiness、实施、Java/Web 自动门禁及功能验收均通过；已关闭 | 已关闭；Phase 4 后续 C06 也已完成 |
| [C04 审计异常统计](completed/P016-B02-C04-audit-anomaly-statistics.md) | `03.b` / 3 | 已完成并由负责人验收通过（2026-10-02）；Spec 已归档 | 已关闭；C07 前置依赖解除 |
| [C05 审计异常处置状态机](completed/P016-B02-C05-audit-exception-lifecycle.md) | `03.c` / 7 | 已实施并归档；负责人视觉验收通过；三条实现 Review 遗留已修复并重跑门禁（877/877）；2026-10-04 隔离环境真实 HTTP 验证 38 项通过 | Phase 7 按负责人指示关闭；功能页面验收未单独记录（视觉验收由负责人确认）；B02 整体不关闭 |
| [C06 业主账号编辑](completed/P016-B02-C06-owner-account-edit.md) | `06.b` / 4 | 已完成：代码、自动门禁与负责人功能/视觉验收均通过（2026-10-02） | Phase 4 已关闭 |
| [C07 业主注册统计](completed/P016-B02-C07-owner-registration-statistics.md) | `06.d` / 3 | 负责人 Spec Review、实施授权、全量门禁和验收通过 | 已关闭（2026-10-02）；C08 Deferred |
| [C08 微信绑定统计](P016-B02-C08-wechat-binding-statistics.md) | `06.e` / 3 | Deferred：当前 F001 不含微信身份绑定，且无可信数据源；当前版本无实施范围 | 未来 Active 产品需求批准身份绑定后重开设计；当前延期不阻塞无依赖的后续 Spec 准备 |
| [C09 业主批量通知](completed/P016-B02-C09-batch-owner-notification.md) | `20` / 5 | Gap Ready；Design Ready 是；Coding Ready 是 | 已实施、定向门禁通过并于 2026-10-03 经负责人功能/视觉验收关闭 |
| [C10 审计导出](completed/P016-B02-C10-audit-export.md) | `30` / 6 | 已完成并归档（2026-10-03）：实现、静态门禁、负责人功能/视觉验收与 TEST-OPS-005 自动化验证均通过 | 已关闭 |

**当前门槛：** Phase 3 C04/C07、Phase 4 C03/C06、Phase 5 C09、Phase 6 C10 均已完成并关闭；C08 Deferred。Phase 7 C05 于 2026-10-04 经独立 Review 正式关闭：三项遗留均已修复，后端全量门禁 877/877，隔离环境真实 HTTP 验证 38 项通过。负责人视觉验收通过；功能页面验收未单独记录。B02 整体保持打开，待批次收口决策。

## 作者自查 Review（2026-09-30；不替代负责人 Review）

| 审查维度 | 评级 | 结论 |
|---|---|---|
| 假设合理性 | ✅ | 将 Active PRD/Domain Model 现有事实当作边界；未把 `updateOwnerAccount` API 存在误作编辑授权，未推定统计/通知/导出规则。 |
| 逻辑缝隙 | ✅ | Phase 顺序与 P016 一致，Phase 1 两项串行；其余复杂能力各有独立 Blocker，依赖不会越 Phase。 |
| 文件清单 | ⚠️ | 2026-09-30 主 Spec 初审时，复杂项的精确源文件、契约和 Migration 尚不能确定；各项后续以独立 Child Spec 明确范围。 |
| 执行顺序 | ✅ | Phase 3 逐项查询、Phase 4 审计写入先于账号编辑，之后批量通知、导出、状态机，遵循 P016 原序。 |
| 验收可测试性 | ⚠️ | Phase 1 验收可观察；作者 Review 当时 C03–C10 规则尚未批准，其余验收仅列设计维度，不可转成执行验收。C03 后续已另行完成规则确认、负责人 Review 和 Coding Readiness。 |
| 风险识别 | ✅ | 覆盖权限扩张、身份/微信个人数据、审计脱敏、部分成功、不可变审计、状态/Schema 和文件导出风险。 |

**整体 Review 结论（2026-10-04 更新）：** Phase 1–6 已收口，C08 Deferred；C05 Phase 7 按负责人指示归档，三条实现 Review 遗留已修复并重跑门禁，隔离环境真实 HTTP 验证 38 项通过，自动门禁与接口验证均已收口。B02 是否整体关闭待负责人决策。详细记录见 [C05 Child Spec](completed/P016-B02-C05-audit-exception-lifecycle.md)、[C05 实施计划](../docs/plans/completed/P016-B02-C05-audit-exception-lifecycle.md)、[C09 已完成 Spec](completed/P016-B02-C09-batch-owner-notification.md) 与 [C10 已完成 Spec](completed/P016-B02-C10-audit-export.md)。

## 进度与文档传播

- 2026-10-02：负责人确认 C03 功能验收通过；C03 关闭。按 Phase 4 顺序转入 C06 解阻并登记待决规则；后续负责人批准手机号编辑最小范围，完成 Active 文档传播、六维 Spec Review 和 Coding Readiness。C06 已于 2026-10-02 完成实施、全量自动门禁并通过负责人功能/视觉验收，归档至 `tasks/completed/`；Phase 4 关闭。按 P016 顺序进入 Phase 5 C09 规则确认；C09 不满足 Coding Ready，B02 未关闭。
- 2026-10-02：负责人授权 C06 coding。接通管理页手机号编辑；Backend 对实际变更事务内撤销旧 Session 并写脱敏成功审计；补角色、校验、同值/重复、会话与审计故障回滚测试。全量 `npm run verify` 通过（Java 782/782、Python 130/130、Web 197/197；miniapp 36 通过/4 跳过，OpenAPI 70 条 warning）；等待负责人验收，Phase 4 未放行、B02 未关闭。
- 2026-10-02：负责人确认 C06 功能/视觉验收通过，归档 C06 Child Spec 并关闭 Phase 4。按 P016 顺序进入 Phase 5 C09 产品规则确认；Active 文档已限定通知渠道为业主 Web 站内消息，其余通知用途、权限/受众、通知偏好/同意依据、批次失败/重试、审计/留存仍待负责人决策。C09 不进入编码，B02 未关闭。
- 2026-10-03：负责人确认 C09 功能/视觉验收通过；Child Spec 与实施 ExecPlan 归档，关闭 B02 Phase 5。按 P016 顺序进入 Phase 6 C10；负责人确认审计导出完整规则包，FR-OPS-009/BR-032/INV-018/AC-043 等 Active 文档已传播，Child Spec 作者六维 Review 通过。当前待负责人完整 Spec Review 与编码授权；不修改业务代码，B02 保持打开。
- 2026-10-03：负责人明确通过 C10 Child Spec Review 并授权编码；发现 count/select 竞态后修订为单 SQL `LIMIT 10001`。已完成 OpenAPI/Client、ROLE-001 后端 CSV/审计与管理端下载交互；Java compile、Web typecheck/lint/build、OpenAPI 及 Client 确定性检查通过。未新增或运行测试，TEST-OPS-005 和负责人功能/视觉验收待办；Phase 6 不关闭。
- 2026-10-03：负责人确认 C10 功能/视觉验收通过。Phase 6 仍等待 TEST-OPS-005 自动化门禁；通过后再归档 C10 并按序开始 C05，B02 暂不关闭。
- 2026-10-03：完成 C10 TEST-OPS-005 自动化验证——CSV 编码器 11 项、导出集成 37 项（权限/角色、可信 Tenant 与 Community 隔离、时间边界与 `asOf`、10,000/10,001 上限、CSV 字段白名单/空值/BOM/转义/公式防护、操作审计与审计失败零文件字节、响应头与不落对象存储、重复请求重新审计）、前端导出 19 项；后端全量 `clean verify` 834/834（786 基线 + 48），0 failure/error/skip，前端 typecheck/lint/build 通过（全量 Web 219/220，余一项既有 OwnerImportResultPage Token 断言）。Phase 6 关闭，C10 Child Spec 与实施计划归档至 `tasks/completed/` 与 `docs/plans/completed/`；按 P016 顺序下一步 Phase 7 C05，B02 保持打开。
- 2026-10-03：负责人确认 C05 D1–D8 全部建议；完成 FR-OPS-010/BR-033/AC-044 及页面、领域、系统、API、Quality、Traceability 的 Active 文档传播，登记 V29，完成 C05 六维 Review/Coding Readiness 并建立实施 ExecPlan。C05 现为 Coding Ready，等待另行指派实施；本轮不修改业务代码、不运行实现测试。
- 2026-10-03：C05 M1–M5 实施和 TEST-SM-011/TEST-OPS-006 自动验证由实施记录完成；负责人确认视觉验收通过并要求直接收口归档。按负责人指示归档 C05 Child Spec 与 ExecPlan并关闭 Phase 7。独立实现 Review 的 Major 遗留与一项错误优先级问题未修复，功能验收未单独记录；B02 整体不关闭，遗留处理方式待定。
- 2026-10-04：在三条实现 Review 遗留修复并重跑门禁（后端全量 877/877）的基础上，完成此前搁置的隔离环境真实 HTTP 验证：`D:\JAVA\JDK_17` 启动真实 JAR（877/877 产物）连接一次性克隆库（演示库快照，端口 18080），C05 七个 operation 38 项场景全部符合 Active 契约与 BR-033（权限矩阵、建案幂等与并发、状态机双重 409、If-Match 优先级、脱敏拒绝审计、ROLE-005/匿名边界、审计 reason/previousResolution 落库）；隔离环境已清理，常驻演示库零写入。证据追加至 `evidence/P016-B02-C05-evidence.md`；B02 保持打开，待批次收口决策。
- 2026-10-04：按 `tasks/README.md` 防遗漏机制补齐归档——C01、C02（均 2026-09-30 验收通过）与 C10-TEST-OPS-005（验证实际已于 2026-10-03 完成，状态行由过时"待执行"修正）移入 `tasks/completed/`；C01 行同步修正为视觉验收已通过的事实。C03/C05/C06/C09 归档件按 README"completed/ 提交到 GitHub"惯例补入 Git。根目录仅余未关闭/未完成件（Batch Spec、Review 报告、C08 Deferred、B03 系列、P014 本地清理 Spec）。
- 2026-10-02：负责人确认 C04 验收通过；C04 Child Spec 转入 `tasks/completed/`，C04 实施计划归档；C07 成为 Phase 3 下一项，仅进入 Coding Ready 核查与负责人 Spec Review，不代表已授权编码。
- 2026-09-30：完成 C04 API、Client、Web 和自动化测试；Java 全量门禁 766/766，Web 全量 188/188，未改数据库结构。
- 2026-09-30：负责人批准 C04 Spec Review；授权采用 C07 推荐的 OwnerAccount 创建统计口径并同步 Active 文档/OpenAPI/Quality/Traceability；C08 根据 F001 当前不含微信身份绑定决定延期。仅完成 Spec/文档评审，不生成 Client、不修改业务代码、不运行测试。
- P016/CURRENT/00-index 同步已确认规则和延期处置；Candidate 保留，Phase 顺序不变，实施门槛未放行。
- Owner Review 后应逐 Child 记录 Gap Ready / Design Ready / Coding Ready。仅在 Coding Ready 且所属 Phase 放行后，由负责人另行授权实施。
