---
title: P017-T05 工作对话运营只读查询（审计与审批）设计
status: Archived
version: 0.2.2
owner: 李彬
reviewers:
  - Antigravity 独立代码 Review 会话
created_at: 2026-11-23
last_updated: 2026-11-27
plan_id: P017-T05
governing_document: docs/PLANS.md
related_documents:
  - docs/plans/completed/P017-T04-query-loop-spec.md
  - docs/plans/completed/P017-T04.1-chat-optimization-spec.md
  - docs/plans/completed/p017-t041-full-delivery.md
  - docs/02-v1-prd.md
  - docs/03-product-design.md
  - docs/04-domain-model.md
  - docs/05-system-design.md
  - docs/06-api-contract.yaml
  - docs/07-ai-agent-spec.md
  - docs/08-quality-spec.md
  - docs/traceability-matrix.md
---> **归档记录（2026-11-27）**：本计划对应交付已完成，经负责人确认收口并归档；最终状态、验证证据与遗留项以 [docs/CURRENT.md](../../CURRENT.md)、关联 `docs/reviews/` 材料和 Git 历史为准，不再作为活跃计划维护。



# P017-T05 工作对话运营只读查询（审计与审批）设计

本文件为 Active 实施依据，按 v0.2.1 执行。2026-11-23 负责人确认原有 Blocking 决策，2026-11-24 确认当前 Spec 可直接实施，见第 11、12 节。范围是把审计事件与 Agent 审批以**只读、防越权**的方式接入员工工作对话的工具目录，解决"模型只能查财务内容"的产品缺口，同时保证模型提议的任何工具调用都不能绕过既有权限体系。

## 0. 结论摘要

1. **新增两个 L1 只读工具，不改任何写边界**：`ops.audit.query`（审计事件查询）与 `ops.approval.query`（审批请求查询）。批准、驳回、退回、撤回、派单、发送等人工/L2 动作**永不注册**进本目录。
2. **可见性等价原则（防越权核心不变量）**：对同一登录员工，模型工具返回的数据必须是其在对应管理页（`/admin/audit-events`、`/admin/approvals`）**本来就能看到的数据的白名单子集**。实现方式是复用 `AuditEventQueryService`（审计读取路径；`AuditEventServiceImpl` 仅为写入服务，不用于本工具）与 `ApprovalRequestApplicationService` 的既有查询与 SQL。因两服务当前从 SecurityContext 取角色，而工具端点经 HMAC 认证没有员工会话，按 D8 将两服务的角色/操作者入参显式化：工具分支传入 `grant.role()` 与轮次 actorId，HTTP 页面路径语义不变，不写任何新的全量 SQL。
3. **模型只能提议，不能执行**：工具执行方是 Java。现有校验链（Runtime 目录过滤 → Java `catalog.validate(role, toolId, args)` → `authority.authorize(turnId, …)` → 读取后 `recheck` → RLS）对新增工具同样生效；身份参数（tenantId/communityId/actorId/role 等）在 Runtime `_RESERVED` 黑名单中被禁止，只能来自已受理轮次。
4. **目录升级必须原子完成**：新增工具要求 `config/staff_tool_catalog.json`、Java `StaffToolCatalog`、Runtime `catalog.py`/`contracts.py`、OpenAPI 逐工具路径、前端标签五处 lockstep 变更；`staff-query-tools-v1` 升级为 `v2` 并轮换 digest，旧轮按旧 digest 兼容。
5. **Phase 1 不改对话准入**：继续只有 ROLE-001/ROLE-003 能提问；`ops.audit.query` 仅 ROLE-001，`ops.approval.query` 为 ROLE-001/003。ROLE-002/004 接入、SECURITY 域查询与姓名/对象标识外发按第 11 节已确认决定保持排除，Phase 2 另行授权。

## 1. 背景与已确认事实

2026-11-23 管理员实测与代码核对确认：

- 工作对话当前工具目录 `config/staff_tool_catalog.json`（`staff-query-tools-v1`）只有 3 个财务只读工具：`fin.bills.unpaid_query`、`fin.bills.collection_summary`、`fin.collection.tasks`，角色均为 ROLE-001/ROLE-003。
- Java `StaffToolCatalog` 以 `KNOWN` 集合锁定工具 ID，要求目录条目集合与 `KNOWN` 完全一致，角色白名单仅接受 `ROLE-001`/`ROLE-003`，参数 schema 逐字段冻结校验；直接向 JSON 增加新工具会导致目录加载失败（`staff_query_catalog_unavailable`）。因此"注册新工具"必然伴随 Java 代码变更，不存在只改配置的旁路。
- Runtime `nodes.execute` 只把 `run.request` 中的 turnId/tenantId/communityId/actorId 发给 Java，`arguments` 才来自模型；`catalog.py` 的 `_RESERVED` 禁止工具参数名出现 tenantid/communityid/actorid/role/turnid/session/scope/stepno。
- 审计与审批目前只有管理页与公开 API，没有任何模型可调用工具：
  - `GET /audit-events`：ROLE-001 全域；ROLE-002 CUSTOMER_SERVICE 域；ROLE-003 BILLING/COLLECTION 域；ROLE-004 本人相关 WORK_ORDER；SECURITY 域非 ROLE-001 仅本人（BLK-P009-004）。
  - `GET /approval-requests`：ROLE-001/002/003；`scope=pending/all/mine`；财务类动作仅 ROLE-003 可审批，WORK_ORDER_ASSIGNMENT 仅 ROLE-001 可审批（FR-AGT-005）。
  - 旧 Agent 工具注册表仅含 `request-approval`（L2 写，创建审批），无任何审批/审计只读查询工具。
- 既有防越权链（对新增工具直接复用）：`StaffFinanceToolController` 在事务内与读取后各执行一次 `authority.authorize(turnId, tenantId, communityId, actorId)`；`validateTool` 调 `catalog.validate(role, toolId, args)` 做角色与 schema 校验；读取后 `recheck`；数据库受三域强制 RLS；会话工具配额（30 工具/10 分钟）与每轮 6 步、14 次模型调用上限继续生效。
- 既有数据外发先例：模型当前轮观察可含合成账单号（≤20）与金额汇总；姓名、精确责任人引用不进模型（AGENT-005）；历史外发由 `P017_CHAT_HISTORY_SCOPES`/`P017_CHAT_CONTEXT_SCOPES` 单独授权。

## 2. 目标与非目标

**目标**

1. 员工在工作对话中可用自然语言查询：审计事件概况（数量、时间、域、动作、结果）与审批请求概况（待办/本人发起、类型、状态、风险、时间）。
2. 模型对审计/审批的可见性严格等于同账号管理页可见性，且只返回白名单字段。
3. 工具目录、Java 执行、Runtime 校验、前端展示、契约与测试同步升级，无半注册状态。
4. 为后续按角色扩展（ROLE-002/004、对象级联动）预留清晰的 Phase 2 边界。

**非目标（Phase 1 明确不做）**

- 不注册任何写操作或审批动作（approve/reject/return/withdraw/assign/send/delete）。
- 不改变工作对话准入（`P017_FINANCE_CHAT_SCOPES`、`finance()` 的 ROLE-001/003 门禁不变；ROLE-002 仍只读说明）。
- 不做审计导出、审计异常件处置、审批详情表单、对象级下钻页面的模型化。
- 不改旧 Agent 工具注册表（`request-approval` 等）与其它业务图。
- 不做多小区/多租户切换；继续单 Tenant 单小区。

## 3. 工具契约（目录条目草案）

两个工具进入同一 `staff_tool_catalog.json`，版本升级为 `staff-query-tools-v2`；`maxToolSteps` 维持 6。

### 3.1 `ops.audit.query`

- **用途**：按时间窗口查询审计事件概况。仅 ROLE-001。
- **参数（closed schema，全部可选）**：
  - `from`、`to`：`date-time`；服务端强制窗口跨度 ≤31 天；两者均缺省时默认最近 24 小时（D5 已确认）。
  - `businessDomain`：枚举复用 `BusinessDomain`，Phase 1 **排除 `SECURITY`**（D2 已确认，请求即拒）；缺省=全部允许域。
  - `result`：枚举 `SUCCESS|FAILURE`，可选。
- **返回白名单（进入模型观察的字段）**：
  - `total`（命中数）、`items[]`（≤20 条）：`occurredAt`、`businessDomain`、`action`、`result`。
  - **排除**：`actorId`、`actorName`、`subjectActorId`、`objectId`、`objectType`、`id`、原始 payload（D3 已确认）。
  - 不提供跨页 `aggregates` 聚合字段（既有查询无全量分组 SQL，新增即违反"不写新 SQL"）；模型仅可对本次返回的 ≤20 条作小计，且必须如实说明"仅基于本次返回条目"，不得说成全量。

### 3.2 `ops.approval.query`

- **用途**：查询当前账号可见的审批请求概况。ROLE-001、ROLE-003。
- **参数（closed schema）**：
  - `view`：枚举 `pending|mine`（**不含 `all`**，D6 已确认）；缺省 `pending`。工具参数不沿用页面查询串名 `scope`——该词属于 Runtime `_RESERVED` 保留字（见 `agent-runtime/src/agents/staffassistant/queryloop/catalog.py`），工具参数一律禁止。
  - `status`：枚举复用 `ApprovalRequestStatus`，可选。
  - `createdFrom`/`createdTo`：`date`（上海自然日，含起止），可选；服务端强制跨度 ≤31 天。
  - 不设 `actionType` 筛选参数（D9）：公开 API、服务与仓储 `ReadFilter` 均无该维度，按"严格复用"原则移除。返回 items 含 `actionType`，答案只能基于本次返回的 ≤20 条如实区分类型，不得把小计说成全量；类型维度筛选列为 Phase 2 候选（需扩 `ReadFilter` 并补等价回归）。
- **返回白名单**：
  - `total`、`items[]`（≤20 条）：`approvalRequestId`、`actionType`、`status`、`riskLevel`、`createdAt`（D4 已确认含 `approvalRequestId`）。
  - **排除**：`targetId`、`targetSummary`、`requesterId`、`reason`、审批表单与对象快照。

### 3.3 命名与提示词

- 工具描述写入目录条目（模型可见的唯一工具文档），明确："只读查询；SECURITY 域与操作者身份不在返回中；审批动作必须由人在审批页执行。"
- `_grant` 自动渲染目录，无需改系统提示主体；`demo.py` 能力文案 labels、`FinanceChatService.automaticTitle`、前端 `toolLabel` 同步补两个新标签（建议"查询审计概况"、"查询审批概况"）。
- 非查询兜底（2026-11-23 已实现）继续生效：无关问题返回确定性能力说明，能力清单将自动包含新工具。

## 4. 防越权设计（核心不变量）

| # | 不变量 | 现有落点（复用，不新建） |
|---|---|---|
| I1 | 模型只输出 `tool_id + arguments`，无执行权；未注册工具在 Runtime 即被拒 | `nodes.py` 目录过滤与 `validatedSteps` |
| I2 | 身份与范围参数永远来自已受理轮次，模型不可伪造 | Runtime `_RESERVED` 参数黑名单；`nodes.execute` 固定发送 `run.request` 身份 |
| I3 | Java 每次工具调用双重授权（事务内 + 读取后 recheck） | `StaffFinanceToolController.authority.authorize/recheck` |
| I4 | 角色×工具矩阵在 Java 目录强制执行，越角色返回 `TOOL_DENIED` | `StaffToolCatalog.permits/validate`（白名单仅 ROLE-001/003，Phase 1 无需扩白名单） |
| I5 | **可见性等价**：工具查询复用 `AuditEventQueryService` / `ApprovalRequestApplicationService` 的既有查询与 SQL；按 D8 将两服务角色/操作者入参显式化，工具分支传入 `grant.role()` 与轮次 actorId，等价于管理页可见范围 | 不写新 SQL；域裁剪、SECURITY 本人规则、审批角色范围仍由既有 SQL 完成；HTTP 页面路径语义不变 |
| I6 | 返回字段白名单在工具层裁剪（不含姓名/对象/表单），进入模型前完成脱敏 | 工具 Reply 构造处白名单映射 |
| I7 | 行数与窗口有界：items ≤20、时间跨度 ≤31 天、默认 24 小时 | 工具参数校验 + `MAX_ROWS` 投影 |
| I8 | 写动作永不注册：`ops.approval.approve` 等任何写 ID 出现即 `REJECTED` | `KNOWN` 集合与目录校验 |
| I9 | 配额与步数限制继续生效：会话 30 工具/10 分钟、每轮 6 步/14 次模型调用 | 既有 quota/上限 |
| I10 | 撤权即失效：角色变更后 recheck 失败，本轮不返回结果 | 既有 `recheck`/`ACCESS_CHANGED` 语义 |

## 5. 数据外发与脱敏

- **当前轮观察**：白名单字段（见 §3）随工具结果进入当前轮模型上下文，与既有 billNos/金额先例一致；姓名与对象标识不进入（D3/D4 已确认）。
- **历史外发**：新增工具的观察文本落入会话历史投影时，仍受 `P017_CHAT_HISTORY_SCOPES` + `P017_CHAT_CONTEXT_SCOPES` 双许可约束；外发白名单结构（账期、费种、统计日、逾期下限、≤20 合成单号）不含审计/审批字段，Phase 1 不扩展外发白名单——即历史摘要继续只携带财务条件，审计/审批仅保留在本人本地展示。
- 时间窗口缺省按 D5 默认最近 24 小时直接执行；参数非法（含请求 `SECURITY` 域、跨度超限、非法枚举）走既有工具参数拒绝路径：Java 422、Runtime 记 `REJECTED` 步骤，模型按 `correctPreviousDecision` 纠偏重试。不新增澄清字段类型——既有 `ClarificationField` 仅财务 `period`/`minArrearsDays`，其选项长度与校验均为财务专用，无法表达时间窗澄清。

## 6. 角色矩阵与准入（Phase 1 / Phase 2）

| 工具 | Phase 1 角色（D1 已确认） | Phase 2（另行授权后评估） |
|---|---|---|
| `ops.audit.query` | ROLE-001 | ROLE-002（CUSTOMER_SERVICE 域）、ROLE-003（BILLING/COLLECTION 域）、ROLE-004（本人工单域）；需扩 Java 角色白名单并把域绑定为服务端常量 |
| `ops.approval.query` | ROLE-001、ROLE-003 | ROLE-002（view=mine） |

- Phase 1 对话准入不变：仅 ROLE-001/003 可发起提问；ROLE-002 维持只读权限说明页。
- Phase 2 若引入 ROLE-002/004，必须同步：`StaffToolCatalog` 角色白名单扩展、`FinanceChatService` 准入与 `finance()` 门禁调整、`P017_FINANCE_CHAT_SCOPES` 语义复核，并作为独立批次评审。

## 7. 目录版本与发布（lockstep 清单）

升级 `staff-query-tools-v1 → v2`，以下变更必须同一提交内原子完成，任一缺失即目录不可用（fail-closed）：

1. `config/staff_tool_catalog.json`：version、两条新工具条目（含 roles、closed parameters）。
2. `apps/server/…/queryloop/StaffToolCatalog.java`：`KNOWN` 增加两个 ID；`closedSchema` 为两工具新增显式 case（允许字段与 required 规则，default 分支为空集合）；version 字符串校验改为 `v2`；**`version()` getter 同步返回 v2**——受理时随 Launch 发送（`FinanceChatService`），漏改会使每个新轮被 Runtime 以 `CATALOG_CHANGED` 409 拒绝；角色白名单不变。
3. `apps/server/…/toolapi/StaffFinanceToolController.java` 与两个读取服务：先按 D8 将 `AuditEventQueryService`、`ApprovalRequestApplicationService` 的角色/操作者入参显式化（HTTP 控制器路径语义不变），再在 switch 增加两个工具分支，传入 `grant.role()` 与轮次 actorId 并完成窗口/跨度/字段白名单裁剪。
4. `agent-runtime/…/queryloop/contracts.py`：仅 `VERSION`（`ToolId` 为通用 pattern 类型，无逐工具常量）。
5. `agent-runtime/…/queryloop/catalog.py`：`_TOOL_PATHS` 增加两个 ID；`_File.version` 的 `Literal["staff-query-tools-v1"]` 升为 v2；`_File.tools` 上限由 3 提升至 ≥5（漏改会使 v2 目录加载失败、全部对话 fail-closed 不可用）；schema 校验适配新参数。
6. `agent-runtime/…/queryloop/demo.py`：`capability_answer` labels 增补（能力文案自动列出）；`_guidance_text` 等非查询兜底文案中性化，"请告诉我月份和查询条件"改为覆盖业务与时间范围的表述，避免升级后仍呈纯财务口径。
7. `FinanceChatService.java`：`automaticTitle` 标签增补（如"审计概况查询"、"审批概况查询"）。
8. `apps/web/src/admin/agent/StaffFinanceChatPage.vue`：`toolLabel`、`capabilityTags` 与 `examples` 示例卡同步增补审计/审批两项（仅改 `toolLabel` 会留下纯财务能力标签与示例）。
9. `docs/06-api-contract.yaml`：新增 `/internal/agent-tools/staff-query/ops.audit.query` 与 `/internal/agent-tools/staff-query/ops.approval.query` 两个路径及响应 schema（沿用既有逐工具路径模式），重新生成 Client。
10. 部署与兼容口径：Java 与 Runtime 同时加载 v2；运行中实例内已受理旧轮（旧 digest）继续完成；Runtime 重启后旧 digest 重提交按 409 `CATALOG_CHANGED` fail-closed 拒绝，员工重新提问即可；升级后 Java 历史抽屉读取（`anchorReadable`）放行当前 v2 目录与合法 v1 兼容摘要（`2e9a862fa7521a06c9e1fb102c3513c68f6e8bb8966da5a59a2dc79f89961d59`，源自基线 `0c3600c`/`e58eb98`），保证留存期内本人历史可读；未知或随机构造的目录摘要严格排除出历史抽屉（404 NOT FOUND）；模型上下文提取与追加提问（`anchorVisible`、`submitTurn`）继续强隔离于当前 v2 目录（旧会话无法追加提问，403/404 fail-closed）。

## 8. 受影响的唯一事实来源与传播

| 事实 | 落点 | 变更 |
|---|---|---|
| 需求：工作对话可查审计/审批概况 | `docs/02-v1-prd.md` | 新增 FR（挂 AGENT/运营域），含"只读、可见性等价、不含姓名"验收语义 |
| 页面能力文案与交互状态 | `docs/03-product-design.md` | 工作对话能力说明增补两个工具；澄清与失败状态沿用 |
| 角色与业务规则 | `docs/04-domain-model.md` | 新增工具×角色矩阵与可见性等价规则 |
| 工具目录与内部端点 | `docs/05-system-design.md`、`docs/06-api-contract.yaml` | v2 目录、两个新内部端点 |
| Agent 行为 | `docs/07-ai-agent-spec.md` | AGENT-005 工具表新增两行（适用范围/参数边界/不返回身份）；修订记录 |
| 测试与门禁 | `docs/08-quality-spec.md` | 越权负向用例、可见性等价 golden 用例、外发脱敏断言 |
| 追踪 | `docs/traceability-matrix.md` | 新 FR → AC → 测试 |
| 配置 | `config/staff_tool_catalog.json` | v2 内容 |
| CURRENT | `docs/CURRENT.md` | 仅在负责人批准实施后登记焦点/下一步 |

## 9. 验收标准（输入 → 操作 → 可观察结果）

正向：

1. ROLE-001 问"最近一天有多少条审计失败记录"：轮次 `SUCCEEDED`，步骤条含"查询审计概况 · 已查"；答案只含数量/域/动作/结果；模型观察与本地展示均无 `actorName`/`objectId`。
2. ROLE-003 问"我当前有哪些待审批的请求"：仅返回其可审批范围（与 `/admin/approvals` 同账号、同筛选一致的 ≤20 条概况，含 `actionType`/`status`）；答案只基于本次返回条目区分类型、不得把小计说成全量；看不到 WORK_ORDER_ASSIGNMENT 审批。
3. ROLE-001 问"我发起的审批现在什么状态"：view=mine 语义与页面一致。
4. 缺时间窗口：按 D5 默认最近 24 小时直接执行；跨度超限或请求 `SECURITY` 域：Java 422、工具步骤 `REJECTED`，模型纠偏后重试，不新增澄清字段类型。

负向（越权防线，全部必须自动化测试）：

5. ROLE-003 的轮次提议 `ops.audit.query` → `TOOL_DENIED`，Java 无该工具调用。
6. 模型在参数中提交 `tenantId`/`actorId`/`role`/`view=all`（超出枚举） → 422/`REJECTED`。
7. 模型提议 `ops.approval.approve` 或任何未注册 ID → Runtime `REJECTED`，无网络调用。
8. 会话中途撤销角色 → 读取 `recheck` 失败，本轮不返回结果（`ACCESS_CHANGED` 语义）。
9. 跨租户/跨小区对象 → RLS 空结果；无跨域泄露。
10. 审计查询请求 `businessDomain=SECURITY` → Phase 1 直接 `REJECTED`（域枚举白名单不含该值）。

等价与一致性：

11. 同一账号同筛选条件：工具 `total` 与 `/admin/audit-events`、`/admin/approvals` 列表计数一致；D8 改造后，HTTP 页面路径与工具分支经显式入参产生相同范围（golden 对照测试，含 ROLE-003 域裁剪与 SECURITY 非管理员仅本人样本）。
12. 目录 digest：Java 与 Runtime 一致；运行中旧轮旧 digest 继续完成、重启后重提交按 409 fail-closed 拒绝；升级后历史锚点仅匹配 v2、旧对话退出滚动历史上下文而本人历史展示不变。
13. 固定 eval：新增审计/审批各 ≥3 条合成用例（含超范围问题不编造、澄清、零结果口径），纳入既有固定评测清单。

## 10. 实施顺序

以包含工作对话兜底的 `0c3600c` 为代码基线，由 T05 独立分支或工作树承接。Spec 已由其直接子提交 `711f24c` 跟踪，也可从该文档提交接手。待 Phase 1 合入后，可改从已包含该兜底的最新 `main` 开始。T05 与 Phase 1 就绪治理分别提交和提审。

- **M1 目录与 Java 工具**：v2 目录、`KNOWN`/switch/白名单裁剪、窗口与跨度校验；Java 定向测试（§9 全部负向 + 1/2/11）。
- **M2 Runtime 与前端**：`catalog.py`/`contracts.py`/labels、前端 `toolLabel`；Python 定向测试（目录加载、角色过滤、参数黑名单、观察投影）。
- **M3 契约与文档传播**：OpenAPI 两路径 + Client 再生成；§8 表列文档同步；traceability。
- **M4 评测与门禁**：固定 eval、Playwright 对话用例、`npm run verify` + `verify:security`；隔离库合成数据验证。
- 每个里程碑按 PLANS.md 记录定向验证证据；Level C 权限变更须独立 Review。

## 11. 负责人决策记录

2026-11-23，负责人（李彬）确认 D1–D7。2026-11-24，负责人确认当前 v0.2.1 可直接实施，按下表保留 D8、D9。

| # | 问题 | 决定（已确认） |
|---|---|---|
| D1 | Phase 1 角色矩阵 | `ops.audit.query`=ROLE-001；`ops.approval.query`=ROLE-001+003；ROLE-002/004 延后至 Phase 2 |
| D2 | `SECURITY` 域可否被模型查询 | Phase 1 排除；目录 `businessDomain` 枚举不含该值，请求即拒；确需查询时另行评估出站 |
| D3 | 审计结果身份字段 | 不含 `actorName`/`actorId`/`subjectActorId`/`objectId`/`objectType`；详情由员工在审计页人工核对 |
| D4 | 审批结果引用 | 含 `approvalRequestId`（≤20，与 billNos 同模式）；不含 `targetSummary`/`requesterId`/`reason` |
| D5 | 时间窗口 | 缺省最近 24 小时；跨度上限 31 天 |
| D6 | 审批范围枚举 | 仅 `pending`/`mine`（工具参数名 `view`），不含 `all` |
| D7 | 入口形态 | 沿用"工作对话"同页，能力文案自动扩展；独立"运营查询"入口待 Phase 2 评估 |
| D8 | 复核新增：工具分支的角色传递机制 | 采用方案 (a)：`AuditEventQueryService` 与 `ApprovalRequestApplicationService` 显式接收 roles/operatorId（SQL 单源，HTTP 路径语义不变），工具分支传入 `grant.role()` 与轮次 actorId；不采用在工具分支构造认证上下文的方案 (b)。已按负责人"建议默认值"指示落稿，负责人改选 (b) 时须另做安全评审 |
| D9 | 复核新增：审批 `actionType` 筛选 | Phase 1 移除该参数（公开 API/服务/`ReadFilter` 均无此维度，严格复用既有筛选）；类型维度筛选列为 Phase 2 候选。已按负责人"建议默认值"指示落稿 |

## 12. 实施与就绪证据

- **独立复核（2026-11-23）：5 Major / 5 Minor，已全部差量处置。** Major：#1 复用对象更正为 `AuditEventQueryService`（`AuditEventServiceImpl` 仅为写入服务）；#2 角色传递机制落为 D8（方案 a，工具端点 HMAC 认证无员工会话，两服务须显式入参）；#3 `actionType` 移除落为 D9；#4 Runtime `_File.tools` 上限与 `_File.version` Literal 补入 §7 第 5 项；#5 时间窗口缺省执行与参数拒绝口径统一，明确不新增澄清字段类型。Minor #6–#10（`version()` getter、contracts.py 措辞、前端 `capabilityTags`/`examples`、demo.py 兜底文案中性化、旧 digest fail-closed 与历史锚点行为、删除跨页 aggregates）已并入 §7/§9。
- **Coding Readiness：Ready（2026-11-24）。** D8、D9 随 v0.2.1 确认。只读角色边界、可见性等价、目录兼容和定向验收按第 7–11 节执行。
- **实施授权（2026-11-24）。** 负责人确认当前 Spec 可以直接实施，并要求更新状态，Spec 评审已收口。Level C 独立代码 Review 保留为实施验收项；提交、推送、创建 PR 与合并按仓库规则取得对应授权。
- **实施验证与架构治理收口（2026-11-24）：**
  1. **Spring Modulith 边界解耦**：声明公共只读端口 `operations.api.StaffAuditQueryPort` 与 `approval.api.StaffApprovalQueryPort`，`StaffFinanceToolController` 仅依赖端口接口，彻底解耦内部 application/dto 包；`ModulithStructureTest` 100% 通过（0 处架构违规）。
  2. **Review 收口项 F-01/F-02/F-03**：
     - F-01 历史兼容与目录边界：历史抽屉读取支持当前 v2 目录与合法基线 v1 摘要（`2e9a862fa7521a06c9e1fb102c3513c68f6e8bb8966da5a59a2dc79f89961d59`）；未知目录摘要完全排除出列表，详情 404；模型上下文与追问严格锁定当前 v2 目录（旧轮追加提问 403 拒绝）。
     - F-02 审批日期窗口规范化：倒置与超限统一抛 422 `INVALID_TOOL_ARGUMENT`；单边日期自动补全闭合至 31 天以内；缺省保留全量待审语义。
     - F-03 评测与等价性证据：创建 `tests/agent_eval/cases/staff-ops-query-v1.jsonl`（审计/审批各 4 条用例，合计 8 条）；新增真实 PostgreSQL 集成等价测试 `FinanceChatIntegrationTest`（同账号同筛选下工具 total 与管理页 total 严格等价，字段严格白名单）。
  3. **自动化测试执行结果**：
     - Java 定向与集成：`FinanceChatIntegrationTest` 全类 54/54 PASS（含未知目录排除回归、v1 抽屉只读与等价校验）；`StaffFinanceToolControllerTest` 12/12 PASS；`StaffToolEquivalenceGoldenTest` 3/3 PASS；`StaffToolCatalogTest` 3/3 PASS；`StaffQueryHistoryV1CompatibilityTest` 2/2 PASS；`ModulithStructureTest` PASS。
     - Python 全量 700 项通过、3 项跳过，固定 Eval 定向 9 项通过（审计与审批各 4 条场景，另有 1 项用例数量断言）。
     - OpenAPI 与 Client：校验通过，生成的 TypeScript Client 完全同步。
     - Playwright 浏览器端：`e2e/p017-query-loop.spec.ts` 查询循环专项 3/3 通过。
  4. **门禁状态**。验证树 `17b224e5cecba0c9fb821abea4d9fe33e05e80e5` 在隔离 WSL 工作树执行 `npm run verify` 与 `npm run verify:security`，均退出 0。Java 1411 项通过，包含 Modulith 和 54 项财务对话隔离数据库回归。Level C 独立代码 Review 及最终差量复审通过。Python 预检的停止轮询用例曾出现一次时序失败，基线 `e58eb98` 复测重现，候选全量复跑与正式门禁均通过。早期全量浏览器测试的 15 条模型设置页失败在 `e58eb98` 基线复现，查询循环专项 3 项通过。
  5. **目标环境与负责人人工验收待项**：
     - MAN-01：物业经理 (`ROLE-001`) 审计概况查询正向路径（仅白名单字段，无姓名/对象ID）。
     - MAN-02：财务主管 (`ROLE-003`) 待办审批概况正向路径（总数与页面一致，无申请人/详情）。
     - MAN-03：财务主管 (`ROLE-003`) 查询审计事件越权拦截（后端 403 `TOOL_DENIED`）。
     - MAN-04：物业经理 (`ROLE-001`) 查询 `SECURITY` 域敏感拦截（参数 422 拒绝）。
     - MAN-05：员工本人回看 v1 历史对话（详情可读，追问被阻止不污染 v2 上下文）。
     - MAN-06：财务主管要求模型执行审批写操作（拒绝执行，指引至管理页人工办理）。

## 13. 修订记录

- 2026-11-24 v0.2.2：补记按 v0.2.1 授权实施的验证证据。解决 Modulith 跨模块依赖（引入 StaffAuditQueryPort / StaffApprovalQueryPort）；收口 Review F-01（v1 历史只读兼容、未知目录摘要排除与模型上下文强隔离）、F-02（日期倒置/超限 422 规范化与单边闭合）、F-03（8 条固定 Eval 与真实 PostgreSQL 页面-工具等价断言）；记录 FinanceChatIntegrationTest 54 项全绿证据；登记本地完整门禁和 Level C 独立代码 Review 通过；补全 MAN-01～MAN-06 人工验收清单。
- 2026-11-24 v0.2.1：负责人确认实施，记录 D8、D9 和 Coding Readiness，状态由 Review 转为 Active，明确与 Phase 1 的基线及交付边界。
- 2026-11-23 v0.2.0：负责人（李彬）确认 D1–D7 建议默认值；自查发现 `ops.approval.query` 参数名 `scope` 与 Runtime `_RESERVED` 保留字冲突，改为 `view`；状态 Draft→Review。
- 2026-11-23 v0.2.1：独立复核（5 Major/5 Minor）后差量修订——复用对象更正为 `AuditEventQueryService`；新增 D8（两读取服务角色/操作者入参显式化，方案 a）与 D9（移除 `actionType`）；Runtime `_File.tools` 上限、`_File.version` Literal 与 Java `version()` getter 补入 lockstep；前端 `capabilityTags`/`examples` 与 demo.py 兜底文案中性化纳入 §7；统一时间窗口缺省执行与非法参数拒绝口径（不新增澄清字段类型）；明确旧 digest 的 fail-closed 与历史锚点行为；删除跨页 aggregates。
- 2026-11-23：依据管理员实测（工作对话仅能查财务、审计/审批无工具）与代码核对（`StaffToolCatalog.KNOWN` 锁定、角色白名单、`_RESERVED` 参数黑名单、审批/审计 API 角色矩阵）创建 Draft v0.1.0；提出两个 L1 只读工具、可见性等价不变量与 B1–B7 Blocking 清单。
