# 任务级 Child Spec：P016-B02-C05 审计异常处置状态机

> 状态：Archived（2026-10-03 归档；2026-10-04 完成独立 Review 并正式关闭；三条实现 Review 遗留已修复，隔离环境真实 HTTP 验证 38 项通过，详见已归档 ExecPlan §16） | 2026-10-04
>
> 本 Spec 曾达到 Coding Ready，后由 zcode 完成实施。负责人确认视觉验收通过并要求直接归档；独立实现 Review 的三项遗留已于 2026-10-03 修复，隔离环境真实 HTTP 验证已于 2026-10-04 完成，记录于[已归档 ExecPlan §16](../../docs/plans/completed/P016-B02-C05-audit-exception-lifecycle.md#16-归档处置与未解决-review-遗留)。

## 1. 目标与范围

- **父 Batch / Phase / Candidate：** [P016-B02 身份、账号与运营审计](../P016-B02-identity-and-operations-audit.md) / Phase 7（W6）/ P014-API-03.c。
- **目标：** ROLE-001 可从已授权的 AuditEvent 手动创建唯一处置 Case，在独立队列中认领、转派、关闭和重开；源 AuditEvent 保持只追加，所有 Case 变更有脱敏、原子、可并发控制的审计轨迹。
- **Active 依据：** PRD `FR-OPS-010`、`BR-033`、`AC-044`；Product Design `PAGE-AUDIT-001/002`、`FLOW-010`；Domain Model `ENTITY-OPS-006`、`STATE-EXC-001`、`INV-019`；System Design §5.2、§7、§8、§9、§10.7、§14；OpenAPI 七个 operation；Quality `TEST-SM-011`、`TEST-OPS-006`；Traceability `FR-OPS-010`；管理端样式与组件规则遵循 `docs/design-system.md` §6.1 和 `docs/coding-conventions.md` §2/§4。
- **范围边界：** 新增独立 `AuditExceptionCase` 当前态和管理端队列；处置历史只使用追加的 AuditEvent，不建第二份历史表。Case 仅表示管理员决定跟进，不代表系统判定源事件异常。
- **明确不做：** 修改/删除 AuditEvent；自动创建/判定异常；Agent、Worker 或批量处置；接受风险结论；Case 物理删除/自动清理；通知/告警；向 ROLE-002/003/004 暴露 Case 字段。

## 2. 已确认的八项决策

负责人于 2026-10-03 确认了以下推荐方案，均已传播到 Active 文档，不留给实施者临场选择：

| 决策 | 已冻结行为 | 实施影响 |
|---|---|---|
| D1 创建边界 | ROLE-001 从任一当前可见 AuditEvent 详情手动建案；每事件最多一个 Case；重复/并发创建返回已有 Case。 | 唯一键 `(tenant_id, community_id, source_audit_event_id)`；首次 201，复用 200。 |
| D2 认领/转派 | 仅未分派 OPEN 可认领；认领人变为处理人且状态 IN_PROGRESS；IN_PROGRESS 当前处理人同版本重试是 no-op；已分派且未关闭的 Case 可转派，目标须同社区 ACTIVE ROLE-001。重开后已分派 OPEN 不可认领。 | 认领与转派都是 If-Match 命令；先校验版本，再校验允许的状态和目标资格，状态与资格满足时相同处理人操作才是 no-op。 |
| D3 重开 | CLOSED 重开为 OPEN 并保留原处理人（若有）。 | 重开后 OPEN 可带处理人；该 Case 可再次转派，但不能重复认领。 |
| D4 原因长度 | trim 后 1–500 Unicode code point，不得写姓名、手机号等个人信息。 | 关闭、重开必填；错误响应/日志不回显原因。 |
| D5 审计 | 成功处置审计与 Case 写入同事务；权限/对象隐藏拒绝以独立事务追加 `SECURITY/REJECTED`；校验和并发冲突不写拒绝审计。 | 成功 action 与脱敏白名单见 §6；拒绝 action 为 `AUDIT_EXCEPTION_MUTATION_REJECTED`。 |
| D6 API / 并发 | 创建、队列、详情和显式命令端点；所有更新命令携带 If-Match；旧版本/非法状态分别 409 VERSION_CONFLICT / STATE_CONFLICT；未知或跨域对象统一 404。 | 使用现有 Problem Details 和通用 If-Match 参数；不发明新错误码。 |
| D7 数据 | 一个 Case 当前态表；复合引用约束和 FORCE RLS；历史由 AuditEvent 保存。 | Migration V29 forward-only；不建 CaseHistory，不补造历史 Case。 |
| D8 页面 | 从审计事件详情建案；独立 Case 队列/详情持续跟进并链接回源事件。 | `PAGE-AUDIT-002` 与 `FLOW-010`；支持状态、未分派/处理人筛选。 |

## 3. 角色、流程与状态

### 3.1 授权与数据范围

- 所有 Tenant/Community 均来自当前可信登录上下文；客户端不得传 Tenant/Community ID。
- Case 队列、详情和处置写操作仅 ROLE-001。ROLE-002/003/004 可沿用现有审计事件读取范围，但不能读取 Case 资源或处置字段。
- 已认证的非 ROLE-001 内部角色调用 Case 写接口：403 `FORBIDDEN`，经 `appendIsolated` 追加拒绝事件；拒绝事件写失败返回 500 `AUDIT_UNAVAILABLE`。
- Case、源事件或目标处理人未知/跨 Tenant/Community 时按对象隐藏规则返回相同 404 `NOT_FOUND`；写操作同时记脱敏拒绝事件。目标账号若存在于当前社区但已停用或没有 ROLE-001，则返回 400 `VALIDATION_FAILED`，不写拒绝审计。
- 未认证返回 401 `UNAUTHENTICATED`，不写拒绝审计。权限仅是人工 ROLE-001，不提供 Agent/Worker 入口。

### 3.2 状态与归属

| 当前状态与处理人 | 命令 | 后置状态与处理人 | 结果 |
|---|---|---|---|
| 新建 | 创建 | OPEN / null | 每个源事件唯一。 |
| OPEN / null | 认领 | IN_PROGRESS / 当前 ROLE-001 | 成功并记一条认领审计。 |
| IN_PROGRESS / 当前操作者 | 再次认领 | 不变 | 仅当前版本重试返回当前 Case；无版本递增/审计。 |
| 重开后的已分派 OPEN | 认领 | 不变 | 409 STATE_CONFLICT；只能显式转派。 |
| IN_PROGRESS / 其他人 | 认领 | 不变 | 409 STATE_CONFLICT；须显式转派。 |
| 已分派 OPEN 或 IN_PROGRESS | 转派 | 状态不变 / 指定合格 ROLE-001 | 目标与当前人相同且目标仍符合资格时为 no-op。 |
| 未分派 OPEN 或 CLOSED | 转派 | 不变 | 409 STATE_CONFLICT。 |
| OPEN / IN_PROGRESS | 关闭 | CLOSED / 保留当前处理人 | 必填 FIXED 或 FALSE_POSITIVE、原因。 |
| CLOSED | 重开 | OPEN / 保留当前处理人 | 必填原因；清空当前关闭结论/原因/关闭者/时间。 |

所有成功实际变更递增 `version`。关闭和重开以外的更新不写 `resolution`/`reason`。OPEN 可有或无 assignee：创建为 null，重开保留此前归属。IN_PROGRESS 必须有 assignee。CLOSED 保留 assignee。

### 3.3 并发与 no-op 顺序

- Claim、reassign、close、reopen 必须有当前版本的 `If-Match` 十进制文本。缺失/格式非法为 400 `VALIDATION_FAILED`；版本不匹配始终为 409 `VERSION_CONFLICT`，即使重试目标已达成；只有版本匹配时才校验命令的状态边。
- `IN_PROGRESS` 当前处理人以匹配版本重复 claim，或可转派的未关闭 Case 在目标仍符合 ACTIVE ROLE-001 资格时转派给当前处理人，为无状态变化并返回当前 Case，不增版本、不写审计。匹配版本后先检查命令状态边，再检查转派目标资格，最后才可识别 no-op；重开后已分派 OPEN 的 claim、CLOSED 的同人 reassign、其他非法状态边均为 409 `STATE_CONFLICT`；有效转派状态下目标不符合资格返回 400 `VALIDATION_FAILED`。No-op 不绕过状态边、目标资格或版本检查。
- 两名 ROLE-001 并发认领同一未分派 Case，最多一方成功并产生一条审计；另一方得到 409。刷新后，非处理人 claim 返回 STATE_CONFLICT，必须显式转派。
- 两次并发同事件建案由数据库唯一约束裁决；唯一冲突方读取并返回既有 Case，不追加第二条创建事件。

## 4. HTTP API 契约

根路径均为 `/api/v1`，使用现有 sessionAuth、Problem Details、分页参数及 ROLE-001 门禁；没有客户端 Tenant/Community 参数。

| operationId / 路径 | 方法语义 | 输入/输出 |
|---|---|---|
| `createAuditExceptionCase` `/audit-events/{eventId}/exception-case` | POST | 无请求体；新建 OPEN Case 为 201，已有关联 Case 为 200；两种响应均为 Case 详情。 |
| `listAuditExceptionCases` `/audit-exception-cases` | GET | offset/limit；可选 status、assigneeActorId、unassigned。未指定 status 默认 OPEN+IN_PROGRESS；assigneeActorId 与 unassigned=true 互斥。稳定排序 updatedAt DESC、id DESC。列表不返回原因和源 context。 |
| `getAuditExceptionCase` `/audit-exception-cases/{caseId}` | GET | 返回 Case 当前态、关闭快照与最小源事件摘要；不返回源 context。处置时间线另以既有 `listAuditEvents` 按 exception_case + caseId 读取。 |
| `claimAuditExceptionCase` `/audit-exception-cases/{caseId}/claim` | POST | 无请求体；必需 If-Match；返回当前/更新后的 Case。 |
| `reassignAuditExceptionCase` `/audit-exception-cases/{caseId}/reassign` | POST | 必需 If-Match；请求 `{ "assigneeActorId": "UUID" }`；返回 Case。 |
| `closeAuditExceptionCase` `/audit-exception-cases/{caseId}/close` | POST | 必需 If-Match；请求 `{ "resolution": "FIXED"|"FALSE_POSITIVE", "reason": "..." }`；返回 Case。 |
| `reopenAuditExceptionCase` `/audit-exception-cases/{caseId}/reopen` | POST | 必需 If-Match；请求 `{ "reason": "..." }`；返回 Case。 |

Case 列表只返回 ID、源事件 ID 与 occurredAt/businessDomain/action/result 摘要、状态、处理人、createdAt、updatedAt、version。详情额外返回 createdBy、当前 resolution/reason（仅 CLOSED 时有值）、closedBy/closedAt；不返回源事件 context、完整事件 DTO、个人身份字段或 Case History 副本。reason 以 null 表示非 CLOSED 当前态。

| HTTP / Problem `code` | 场景 |
|---|---|
| 400 `VALIDATION_FAILED` | JSON/UUID/If-Match 格式错误、原因空白/超长、目标账号在当前社区但不 ACTIVE 或无 ROLE-001、互斥筛选同时使用。 |
| 401 `UNAUTHENTICATED` | 没有有效管理端会话。 |
| 403 `FORBIDDEN` | 已认证内部角色非 ROLE-001；写请求追加拒绝审计。 |
| 404 `NOT_FOUND` | Case、源事件或转派目标未知/跨 Tenant/Community；不得区分存在与否。 |
| 409 `VERSION_CONFLICT` | If-Match 版本过期；响应仅提供安全的最新版本信息。 |
| 409 `STATE_CONFLICT` | 当前状态/归属不满足命令前置条件。 |
| 500 `AUDIT_UNAVAILABLE` | 成功审计导致主写事务回滚，或拒绝审计独立写入失败。不得伪报成功。 |

普通验证错误、读 404、并发冲突不产生拒绝 AuditEvent。不存在新的自定义冲突码。

## 5. 数据模型与 Migration V29

新增 `audit_exception_case`：

| 列 | 类型/约束 | 语义 |
|---|---|---|
| id | UUID PK | Case ID。 |
| tenant_id, community_id | UUID NOT NULL | 可信数据范围。 |
| source_audit_event_id | UUID NOT NULL | 关联唯一 AuditEvent。 |
| status | VARCHAR(16) NOT NULL | OPEN / IN_PROGRESS / CLOSED。 |
| assignee_actor_id | UUID NULL | 当前处理人。 |
| resolution | VARCHAR(32) NULL | FIXED / FALSE_POSITIVE，仅 CLOSED 有值。 |
| reason | VARCHAR(500) NULL | 当前 CLOSED 原因；只在详情向 ROLE-001 返回。 |
| created_by_actor_id | UUID NOT NULL | 建案操作者。 |
| closed_by_actor_id, closed_at | UUID/TIMESTAMPTZ NULL | 当前关闭者/时间；重开时清空。 |
| created_at, updated_at | TIMESTAMPTZ NOT NULL | UTC 创建/更新时间。 |
| version | BIGINT NOT NULL DEFAULT 0 | 乐观锁版本，非负。 |

Migration 必须满足：

1. 全局占号 V29，只向前新增 `V29__audit_exception_case.sql`，不修改 V23/V28 或任何历史 Migration；无数据回填，不根据历史审计猜测 Case。
2. 对 `audit_event` 与 `internal_account` 增加 `(tenant_id, community_id, id)` 唯一候选键，以支持复合外键；创建前验证没有重复行。Case 到源事件、创建者、处理人、关闭者均使用同一 Tenant/Community 的复合外键；未知/越域拒绝由应用层转换为既定隐藏语义。
3. `UNIQUE(tenant_id, community_id, source_audit_event_id)`；原因检查 `length(btrim(reason)) BETWEEN 1 AND 500`；status/resolution/关闭字段一致性检查；version>=0；IN_PROGRESS 必须有处理人。OPEN 允许 assignee 为 null 或重开后保留的 UUID。
4. 建默认队列索引 `(tenant_id, community_id, status, updated_at DESC, id DESC)` 与处理人筛选索引 `(tenant_id, community_id, status, assignee_actor_id, updated_at DESC, id DESC)`。
5. 启用并 FORCE RLS；Policy 的 USING/WITH CHECK 均校验当前 `app.tenant_id` 与 `app.community_id`。application_role 可 SELECT/INSERT/UPDATE、不可 DELETE；V1 没有物理删除命令。
6. CaseHistory 不建表；源 AuditEvent 的原始 context、actorName 等不复制进 Case 表或 Case API 源事件摘要。

## 6. 成功与拒绝审计

所有成功事件 `businessDomain=OPERATIONS`、`actorType=STAFF`、`objectType=exception_case`、`objectId=caseId`、`correlationId=caseId`、`result=SUCCESS`。reason 写到 AuditEvent.reason 独立列而不是 context；context 只含必要关联/变化字段。

| 命令 | action | fromState → toState | context 白名单 |
|---|---|---|---|
| 创建 | `AUDIT_EXCEPTION_CASE_CREATED` | null → OPEN | sourceAuditEventId。 |
| 认领 | `AUDIT_EXCEPTION_CASE_CLAIMED` | OPEN → IN_PROGRESS | sourceAuditEventId、assigneeActorId。 |
| 转派 | `AUDIT_EXCEPTION_CASE_REASSIGNED` | 当前状态不变 | sourceAuditEventId、previousAssigneeActorId、assigneeActorId。 |
| 关闭 | `AUDIT_EXCEPTION_CASE_CLOSED` | OPEN/IN_PROGRESS → CLOSED | sourceAuditEventId、resolution、assigneeActorId。 |
| 重开 | `AUDIT_EXCEPTION_CASE_REOPENED` | CLOSED → OPEN | sourceAuditEventId、previousResolution、assigneeActorId。 |

成功创建仅在新行实际插入时写一次；有效命令的 Case 修改和唯一成功事件同一事务提交，任一失败整体回滚。重复创建、同处理人重复认领及同处理人转派均无事件。

ROLE-002/003/004 已认证写拒绝及对象级隐藏写拒绝追加 `SECURITY/REJECTED/AUDIT_EXCEPTION_MUTATION_REJECTED`，通过 `AuditEventService.appendIsolated`（独立事务）写入。拒绝对象固定为 `objectType=audit_exception_management`、`objectId=trustedCommunityId`；actor/subject 为可信当前操作者；context 只记 operationId，不记录客户端猜测的 Case/Event/Target ID。被拒绝请求返回原 403/404，不透出隐藏对象。拒绝审计失败返回 500 `AUDIT_UNAVAILABLE`。验证失败、旧版本与状态冲突不写拒绝事件。

## 7. 前端流程

- `PAGE-AUDIT-001` 的事件详情只向 ROLE-001 显示“创建处置 Case”。成功首次创建提示 OPEN 并打开 Case；重复/并发创建跳转已有 Case，不显示第二条创建审计。
- 新增 `/admin/audit-exceptions` 队列，路由、导航项和 API 均限 ROLE-001。默认显示 OPEN+IN_PROGRESS，可选 CLOSED；支持未分派筛选或按处理人筛选；列表稳定分页并显示最小源事件摘要、状态、处理人、更新时间。
- 详情显示 Case 当前态、必要的源事件摘要与 `listAuditEvents` 查询到的 Case 时间线；提供返回源事件的链接。不得在队列中显示原因；仅详情向 ROLE-001 显示当前 CLOSED 原因。
- OPEN 未分派显示认领；OPEN/IN_PROGRESS 已分派显示转派；OPEN/IN_PROGRESS 显示关闭；CLOSED 显示重开。原因输入 trim 后 1–500 Unicode code point，页面明示不可填写姓名/手机号等个人信息。
- 所有命令带当前 version 的 If-Match。收到 VERSION_CONFLICT/STATE_CONFLICT 时保留表单输入并刷新详情；刷新前不自动重放写命令。加载、空、查询失败、权限、校验、审计失败、成功均有可辨识状态。
- 不新增批量按钮、Agent 动作、源事件修改或 Case 删除入口。

## 8. 实施文件与边界

### 新增或修改的后端文件

- OpenAPI：`docs/06-api-contract.yaml`（已传播）；实现时生成 Client 后不手改生成物。
- Migration：`apps/server/src/main/resources/db/migration/V29__audit_exception_case.sql`。
- Operations domain / API / DTO / repository / application / controller：
  - `apps/server/src/main/java/com/propertyagent/server/operations/domain/AuditExceptionCase.java`
  - `apps/server/src/main/java/com/propertyagent/server/operations/api/ExceptionCaseAssigneeEligibilityPort.java`
  - `apps/server/src/main/java/com/propertyagent/server/operations/dto/AuditExceptionCaseResponse.java`、`AuditExceptionCasePage.java`、`AuditExceptionCaseListItem.java`
  - `apps/server/src/main/java/com/propertyagent/server/operations/repository/AuditExceptionCaseMapper.java`、`AuditExceptionCaseRepository.java`、`AuditExceptionCaseRepositoryImpl.java`
  - `apps/server/src/main/java/com/propertyagent/server/operations/application/AuditExceptionCaseService.java`、`AuditExceptionCaseServiceImpl.java`
  - `apps/server/src/main/java/com/propertyagent/server/operations/controller/AuditExceptionCaseController.java`
- Identity 通过已声明于 `operations.api` 的资格端口提供同社区账号 ACTIVE/ROLE-001 查询：`apps/server/src/main/java/com/propertyagent/server/identity/application/InternalAccountApplicationService.java`。
- `apps/server/src/main/java/com/propertyagent/server/config/SecurityConfig.java`：Case GET/POST 对 ROLE-001～004 到达 application 授权边界，以支持记录已认证内部角色写拒绝；服务层/Controller 必须再次限制 ROLE-001。ROLE-005、匿名仍被阻止。不得把 Case endpoint 错加到仅 ROLE-001 的 filter 规则，否则已认证 ROLE-002/003/004 的拒绝无法按 BR-033 留痕。

### 新增或修改的前端文件

- Client 生成物：`packages/api-client/src/generated/sdk.gen.ts`、`types.gen.ts`、`index.ts`（实际清单以生成器产物为准，禁止手改）。
- `apps/web/src/admin/audit/AuditEventPage.vue`（事件详情建案入口）。
- `apps/web/src/admin/audit/AuditExceptionCasesPage.vue`（队列、详情、时间线与动作）。
- `apps/web/src/router/index.ts`、`apps/web/src/layouts/AdminLayout.vue`（ROLE-001 路由与导航）。

### 测试新增范围

- `apps/server/src/test/java/com/propertyagent/server/operations/AuditExceptionCaseIntegrationTest.java`：权限、状态、If-Match、审计原子性/拒绝独立审计、API 状态码与重复创建竞态。
- `apps/server/src/test/java/com/propertyagent/server/operations/AuditExceptionCasePostgreSQLIntegrationTest.java`：V29 空库与增量升级、唯一约束、复合外键、FORCE RLS、跨租户/社区读写拒绝。
- `apps/web/src/__tests__/audit-exception-cases.spec.ts`：建案、筛选、状态操作、loading/empty/error/冲突保留输入与不自动重放。
- Quality IDs：`TEST-SM-011`、`TEST-OPS-006`，AC 对应 `AC-044`。不得把人工页面验收计入自动化结果。

## 9. 实施顺序

1. 以 Active OpenAPI `1.1.26` 为合同，先跑契约检查并生成 API Client；确认 operationId、请求/响应 schema 与 Client 可重复生成一致。
2. 编写 V29 并验证空库升级、从 V28 增量升级、两条复合候选键、Case 外键、CHECK、RLS 和最小权限。
3. 后端先实现 Domain/Mapper/Repository/资格端口，再实现服务事务/审计/并发，最后接入 Controller 和 SecurityConfig；对象隐藏和 audited 403 必须用当前可信 Community 记录，不能依赖全局 handler 丢弃请求。
4. 实现管理端事件详情入口、Case 队列/详情及路由导航；使用生成 Client，403/404/409 均按合同呈现。
5. 完成 TEST-SM-011、TEST-OPS-006 和受影响回归；更新实施证据、Traceability/CURRENT/ExecPlan；负责人完成视觉与功能验收后才可关闭 Phase 7。

## 10. 可观察验收与测试

自动化以 PRD AC-044 为主判据，覆盖：

1. 首次建案 201/OPEN/未分派；重复或两请求并发返回相同唯一 Case（一个 201、其余 200）且只有一条创建事件；源 AuditEvent 字段/hash 不变。
2. 未登录 401；ROLE-002/003/004 读写矩阵符合合同，Case 写 403 且仅一条脱敏拒绝事件；Case/Event/处理人未知或跨域 404 不泄露目标且拒绝审计不含目标 ID；拒绝审计故障返回 500。
3. 未分派 OPEN 认领到 IN_PROGRESS；两管理员并发认领最多一个成功；其他管理员刷新后 claim 为 STATE_CONFLICT；当前人重复 claim 无版本/审计变化。合格转派更新 assignee、不改状态；重开后仍分派的 OPEN 也可转派；关闭后不能转派。
4. 同社区 ACTIVE ROLE-001 可为转派目标；同社区 DISABLED/无 ROLE-001 为 400，未知/跨域为 404。相同目标转派无变化。
5. 两状态关闭需 FIXED/FALSE_POSITIVE 与 trim 后 1–500 code point 原因；空白/501 为 400；CLOSED 重开需原因、保留处理人、清空当前 resolution/reason/closedBy/closedAt；AuditEvent 保留每次关闭/重开原因。
6. 所有有效更新需 If-Match；过期版本 409 VERSION_CONFLICT，非法状态 409 STATE_CONFLICT；无部分写/成功审计。审计故障回滚 Case。普通校验、版本和状态冲突不写拒绝事件。
7. 数据库校验阻止重复源事件和跨域外键；Tenant/Community RLS 隔离对 SELECT/INSERT/UPDATE 都生效；application_role 不能 DELETE Case；Migration 空库和从 V28 升级均通过。
8. Web 页面能从源事件创建/打开 Case，按状态、未分派/处理人筛选；动作反馈可见，409 保留输入且不重放；列表/详情不读取或渲染源事件 context；ROLE-002/003/004 无 Case 路由、列表或处置字段。

实现时运行适用 Maven `verify`、Web 定向测试/typecheck/lint/build、OpenAPI lint/Client 生成确定性及 TEST-SM-011/TEST-OPS-006。当前规格工作没有执行上述实现检查；它们属于后续编码智能体的交付责任。负责人视觉验收在 `1440 × 900` 视口下截图复核，使用 `docs/design-system.md` §6.1 现有管理端 Token 与 `docs/coding-conventions.md` §4 的 scoped 样式规则，不在页面硬编码颜色或间距。

## 11. 风险与恢复

| 风险 | 防护/恢复 |
|---|---|
| 唯一冲突时重复写审计 | 先尝试唯一插入，仅实际插入者在同事务写创建事件；冲突后读取既有行，不记成功审计。 |
| 候选复合键破坏旧 Migration / FK 不可建 | 只用 V29 前向增加候选键；迁移前验证数据，失败停止 V29 发布，不修改历史脚本。 |
| SecurityConfig 403 提前返回导致拒绝审计丢失 | ROLE-002/003/004 请求必须到达 C05 application 授权边界；集成测试实际经过 SecurityFilterChain。 |
| 模块依赖环 | 资格接口定义在 `operations.api`，由 identity 提供者实现；operations 不依赖 identity 内部类，Python/Agent 不参与。 |
| AuditEvent context 泄露原事件/个人信息 | 只序列化 §6 白名单，原因仅走 AuditEvent.reason，并以脱敏断言验证。 |
| 主变更提交而审计失败 | 通过同一事务；故障注入后验证 Case/事件均不存在或维持原状态。拒绝审计单独事务；其写失败返回 500。 |
| Migration 发布回退 | 先备份数据库；V29 增量只扩展。应用回退时保留 V29 表和前向 schema，不能直接删 Case 或 downgrade；如迁移半途失败，依 Flyway failed migration 恢复程序修复，不绕过 Schema History。

## 12. 进度

- [x] 2026-10-03：负责人确认 D1–D8 推荐方案。
- [x] 2026-10-03：完成 PRD、页面设计、领域、系统、OpenAPI、Quality、Traceability 传播；保留 Migration V29。
- [x] 2026-10-03：补充 C05 ExecPlan、实施文件清单、AC-044 测试矩阵和六维 Review。
- [x] 2026-10-03：Coding Readiness 检查通过；停止在规格交接点，未生成 Client、未修改业务代码、未运行实现测试。
- [x] 2026-10-03：zcode 完成 C05 实施及自动验证；结果与遗留见已归档 ExecPlan。
- [x] 2026-10-03：负责人确认视觉验收通过并指示归档；Phase 7 按指示关闭，功能验收未单独记录，独立实现 Review 遗留延期。

## 13. 发现与意外

- 既有 `AuditEvent` 是只追加表，V23 只有全局 id 主键；为保证 Case 对事件的 Tenant/Community 复合外键可引用，V29 需新增 `(tenant_id, community_id, id)` 候选键。
- `internal_account` 同样只有 id 主键；V29 需要同型候选键支撑 Case 创建者/当前处理人/关闭者的复合引用。
- `SecurityConfig` 当前对审计查询放行 ROLE-001～004；若 C05 仅在 FilterChain 配 ROLE-001，已认证角色拒绝无法按确认规则追加拒绝审计，需让 ROLE-001～004 到达服务层再做 C05 细粒度授权。
- 重开会保留处理人，因此 OPEN 不是只包含未分派 Case；模型和页面均明确重开后的已分派 OPEN 可转派但不可再次认领。

## 14. 决策日志

| 日期 | 决策 | 来源/影响 |
|---|---|---|
| 2026-10-03 | D1–D8 全部采用已确认建议方案。 | 负责人指示；Active 文档已同步。 |
| 2026-10-03 | V29 增加 audit_event 与 internal_account 复合候选键，并让 Case 当前态、关联、审计满足双域约束。 | 现存 V23/V4 Schema 与 D7 composite FK 的实现需要。 |
| 2026-10-03 | 只有内部非 ROLE-001（ROLE-002/003/004）写拒绝产生本功能拒绝审计；ROLE-005/匿名仍由管理端认证/授权边界阻止，匿名不产生拒绝审计。 | 执行 C05 `ROLE-001 only` 与既有内部角色模型；不扩展业主端审计入口。 |
| 2026-10-03 | 无 Agent Spec 传播或 Agent 工具变更。 | C05 纯人工权限写操作，AI Agent Spec §11 检查为 N/A。 |

## 15. 编码前六维 Spec Review 与 Coding Readiness

本节结论只描述实施开始前的规格状态，不代表后续独立实现 Review 通过。

| 维度 | 结论 | 证据/修订 |
|---|---|---|
| 假设合理性 | 通过 | 仅保留实现型决定：V29 唯一候选键、端点角色送达服务层；不推断异常判定或 Agent 行为。 |
| 逻辑缝隙 | 通过 | 覆盖重复创建、并发认领、已分派重开 OPEN、转派可达性、If-Match/no-op 顺序、审计失败和拒绝隔离事务。 |
| 文件清单完整性 | 通过 | Product/API/Quality/Traceability、V29、operations/identity/security、生成 Client、Web route/layout/page 和前后端/RLS 测试均逐项列出。 |
| 执行顺序 | 通过 | 文档规则→OpenAPI/Client→Migration→后端事务/授权→页面→自动验证→人工验收，依赖明确。 |
| 验收可测试性 | 通过 | AC-044 与 TEST-SM-011/TEST-OPS-006 对应角色、响应码、状态、审计数、数据库隔离和页面结果。 |
| 风险识别 | 通过 | 识别候选复合键、唯一冲突、SecurityFilterChain 提前拒绝、模块环、审计脱敏及 Migration 恢复风险。 |

**Coding Readiness：Ready。** PRD、Product Design、Domain Model、System Design、API Contract、Quality 与 Traceability 均为 Active；Agent 变化为 N/A；ExecPlan 已建立；实施文件、操作顺序、数据库 Schema、API 错误、权限、AC/测试和恢复措施齐全；无未决业务 Blocking。此结论只表示规格可交给后续编码智能体，不表示已编码、已自动验证或已由负责人完成视觉验收。

## 16. 修订记录

- 2026-10-03：负责人确认 D1–D8；完成 Active 文档传播、V29 保留、实施清单与 AC-044/TEST-SM-011/TEST-OPS-006；Codex 六维 Spec Review 通过并达到 Coding Ready。该结论是编码前规格审查，不代表后续实现 Review 通过。
- 2026-10-04：登记三条实现 Review 遗留已修复（409 保留输入、读拒绝审计口径收窄、错误响应优先级）并重跑门禁（后端全量 877/877）；隔离环境真实 HTTP 验证 38 项通过（JDK 17 + 一次性克隆库，证据见 `evidence/P016-B02-C05-evidence.md`）。

## 17. 归档状态

本 Child Spec 于 2026-10-03 按负责人指示归档，视觉验收通过。独立实现 Review 遗留（409 后原因输入丢失、读拒绝审计口径、If-Match 与非法请求体错误优先级）已于 2026-10-03 全部修复并重跑门禁；2026-10-04 补完隔离环境真实 HTTP 验证（38 项全部通过，隔离环境已清理，常驻演示库零写入）。经 Review 未发现未解决的 Blocking/Major，负责人于 2026-10-04 确认正式关闭 C05。功能页面验收未单独记录（视觉验收由负责人确认）；B02 整体仍保持打开。
