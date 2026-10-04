# 任务级 Child Spec：P016-B02-C03 内部账号变更审计
> 状态：已验收并关闭 | 2026-10-02（负责人确认验收通过；实施和自动门禁完成）

## 目标、范围与关联

- **父 Batch / Phase / Candidate：** [P016-B02 身份、账号与运营审计](../P016-B02-identity-and-operations-audit.md) / Phase 4 第一项（W3）/ P014-API-02.c.2、FR-ADM-001/002、FR-OPS-001/002、ENTITY-OPS-002。
- **实施计划：** [P016-B02-C03 实施计划](../../docs/plans/completed/P016-B02-C03-internal-account-audit.md)；已完成实施、自动门禁与负责人验收。
- **目标：** 依据 Active 审计要求补齐内部账号创建、资料/角色更新、启用、停用、重置密码及本人改密的可检索 AuditEvent，并将既有“权限变更记录”占位卡片接到该账号的成功变更历史。
- **范围：** 只补既有账号动作的审计覆盖/脱敏和 AccountList 账号历史只读展示；不新增账号操作、不改变权限或账号规则。
- **Out of Scope：** 业主账号变更、全局审计重构、导出、异常处置状态、修改/删除 AuditEvent。
- **现状证据（2026-10-02 复核）：** 管理账号写入口位于 `InternalAccountApplicationService`：`createInternalAccount`、`updateInternalAccount`、`resetInternalPassword`、`disableInternalAccount`、`enableInternalAccount` 均未调用 `AuditEventService`；`changeOwnPassword` 也未审计。登录成功已发布 `IDENTITY/LOGIN_SUCCEEDED`；密码错误登录用 `appendIsolated` 写 `SECURITY/LOGIN_FAILED`。越权/对象不可达路径目前写结构化安全日志并统一按 404 返回，尚非可检索 AuditEvent。`AuditEventService.append` 加入当前事务；`appendIsolated` 使用 `REQUIRES_NEW` 并设置 RLS Tenant/Community 上下文；`OperationsEvent` 校验 context 中 password/token 等敏感键。通用 `AuditIntegrationTest` 不等于覆盖以上账号动作矩阵，实施前仍需补逐路径核实和测试。

## 业务与安全语义（负责人已确认，2026-10-02）

| 项目 | 当前事实 / 不适用 | 待决问题与解阻条件 |
|---|---|---|
| Actor / 权限 | 写操作由既有 ROLE-001 账号维护；本人改密沿用内部账号角色；AuditEvent 由可信 Tenant/Community 与操作者上下文构造。成功事件 `IDENTITY`，被拒绝操作为 `SECURITY/REJECTED`；成功 subject 为实际目标账号，拒绝事件以受拒绝的操作者作为 subject 以遵循 SECURITY 本人可见域 | 不变更角色权限、审计查询权限或 Tenant/Community 获取方式 |
| 动作覆盖 | 成功覆盖 create、display/role update、enable/disable 实际状态变化、admin password reset、own password change；`INTERNAL_ACCOUNT_MUTATION_REJECTED` 覆盖已认证的内部账号变更接口权限拒绝及对象级隐藏拒绝 | 普通字段校验失败、旧密码错误、版本冲突不新增失败事件；enable/disable 重复调用成功 no-op 不记变更事件 |
| 状态 / 前后值 | 成功 action 固定为 `INTERNAL_ACCOUNT_CREATED`、`INTERNAL_ACCOUNT_UPDATED`、`INTERNAL_ACCOUNT_ENABLED`、`INTERNAL_ACCOUNT_DISABLED`、`INTERNAL_PASSWORD_RESET`、`INTERNAL_PASSWORD_CHANGED`；objectType=`internal_account`，成功事件 subjectActorId 为目标账号；拒绝 action=`INTERNAL_ACCOUNT_MUTATION_REJECTED`，objectType=`internal_account_management`、objectId=可信 Community ID、subjectActorId=被拒绝操作者 | context 仅用 `changedFields`、`rolesAdded`、`rolesRemoved` 等字段名/角色代码差量；状态变更用 fromState/toState；不得保存显示名或手机号原值、密码/hash/session/Session ID/完整请求体、猜测 accountId 是否存在 |
| 事务 / 错误 | 成功账号/角色写入、数据库 Session 撤销和成功 AuditEvent 同事务；拒绝事件使用 `appendIsolated` 独立提交 | 审计写失败回滚成功业务事务；拒绝审计写失败返回服务端错误；目标隐藏继续 404，不改变原端点响应 |
| 幂等 / 并发 | 沿用各现有账号写 API 规则；角色更新记录本次成功写入的角色差量 | 不新增重试/并发语义；版本冲突沿用 409 且不产生失败审计 |
| Agent | 内部账号动作是人工管理，不开放 Agent | 不增加 Agent 工具或模拟账号变更 |

## 契约、数据与实现影响

- **文档传播：** 已更新 Active PRD FR-OPS-001/AC-040、Product Design PAGE-ADM-001、Domain Model §7、System Design §14、OpenAPI 账号动作描述、Quality TEST-IDN-005 与 Traceability FR-ADM-001/002、FR-OPS-001/002 映射。
- **OpenAPI / Client：** 不增加 API 字段、operation 或生成 Client；操作历史复用 `listAuditEvents` 对六种 action 分别查询，按 `objectType/objectId/businessDomain/result` 限定再在前端合并排序。登录历史 Candidate `02.c.1` 已交付，C03 只实现现有占位权限历史卡片。
- **Backend 文件：** `InternalAccountApplicationService.java` 成功路径直接 `append`、对象级隐藏拒绝调用 `appendIsolated`；`InternalAccountAccessDeniedHandler.java` 在 identity 模块为账号变更端点的已认证 ROLE 拒绝登记 SECURITY 事件；`SecurityConfig.java` 只注入通用 Spring `AccessDeniedHandler`。`InternalSessionManager.java` 为内部账号变更新增要求当前事务的 JDBC Session 撤销方法，确保与账号数据及成功 AuditEvent 原子提交；不改 owner-account 现有会话路径。复用 `AuditEventService` / `OperationsEvent`，不得用应用日志代替 AuditEvent。
- **Frontend 计划文件：** `apps/web/src/admin/accounts/AccountList.vue`，将现有“权限变更记录”占位替换为选中账号最近 4 条成功变更；显示固定动作标签、操作者 ID 和时间，不显示 context 或敏感值。六个 action 查询任一失败时整体 unavailable，不展示部分结果；沿用组件现有账号切换竞态防护模式。
- **测试计划文件：** `IdentityIntegrationTest.java`（动作矩阵与成功事务）、`SecurityIsolationIntegrationTest.java`（拒绝与 Tenant/Community）、`AuditIntegrationTest.java`（脱敏/审计写入故障）、`apps/web/src/__tests__/account-list-login-history.spec.ts`（扩展账号活动面板断言，或按实施需要新建最小测试文件）；按实现探查结果补齐，不扩展无关模块。
- **Database：** 优先评估已有 AuditEvent；不预设新列/表/Migration。存量历史日志是否回填待确认，不能伪造缺失历史事件。
- **权限/状态：** 不改角色模型、账号/角色状态机或 append-only 约束。

## 验收标准

- 成功执行 C03 动作矩阵中的每种写操作后，按 AC-040 只新增对应 action 的一条可检索事件；拒绝/业务失败/no-op 符合 `TEST-IDN-005` 预期数量与结果。
- 注入 AuditEvent 持久化失败：成功请求回滚账号/角色数据库变更和数据库 Session 撤销；拒绝请求不得返回原成功或拒绝响应冒充审计成功，而返回服务端错误。
- 验证事件 Tenant/Community、actor、subject、object、businessDomain、action、result、from/to 与 context 精确匹配；context 和其他审计列均不得含个人信息原值或密码/session 类秘密。
- 角色/跨租户读取仍遵循既有 AuditEvent 裁剪；拒绝事件可由 ROLE-001 查询，被拒绝操作者按 SECURITY 本人规则仅能看到自己的事件。
- 选择账号 A 后操作历史查询仅以 A 的 objectId 请求六个成功 action，面板最多显示四条符合条件的事件；A→B 快速切换时，A 的任何迟到响应不得覆盖 B；任一 action 查询失败时不显示不完整列表。
- 页面不展示审计 context 或角色差量/资料字段名，只展示固定动作标签、actorId 和时间；空态、加载态、重试态均可观察。
- **Gap Ready：是。Design Ready：是。Coding Ready：是（负责人于 2026-10-02 明确通过 Spec Review；正式 Coding Readiness 无 Blocking）。**

## 作者六维 Spec Review（2026-10-02）

| 维度 | 评级 | 审查结论 |
|---|---|---|
| 假设合理性 | ✅ | 业务规则已经由负责人确认并进入 Active PRD/Domain/System/API/Quality；沿用当前账号权限、404 隐藏、Security 域角色裁剪及 append/appendIsolated 语义，不新增账号规则或 AuditEvent Schema。 |
| 逻辑缝隙 | ✅ | 覆盖成功写、状态 no-op、目标隐藏、ROLE 403、校验/旧密码错误/版本冲突及审计持久化失败；拒绝审计独立事务，成功审计与 Session 副作用同事务。 |
| 文件清单完整性 | ✅ | 已列 `InternalAccountApplicationService`、identity 模块窄范围 `InternalAccountAccessDeniedHandler`、`SecurityConfig`、`AccountList.vue` 操作历史、生成 Client 复用和 Identity、Security Isolation、Audit、Web 测试；无 Migration、Client 生成物。 |
| 执行顺序合理性 | ✅ | 已先完成 PRD 事实及其到领域/系统/API/质量/追踪传播，当前只提交 Spec Review；实现必须在负责人 Review 通过后再按 coding-execution 落地。 |
| 验收标准可测试性 | ✅ | AC-040/TEST-IDN-005 将动作、事件数、事件字段、脱敏、拒绝、rollback、No-op 与版本冲突写为可观察断言；账号历史面板的筛选合并、空错态与并发切换亦有明确断言。 |
| 风险识别 | ✅ | 审计失败采用 fail-closed；拒绝不泄漏目标存在性；Community scope 用于集合级拒绝事件对象关联；不新增数据表/字段/依赖。需在实现前核验 Security filter 能否从已认证 principal 取得可信 Tenant/Community，并确保 handler 写事件失败转换为 500。 |

## 实施补充（2026-10-02）

首次完整 `clean verify` 发现 Spring Session JDBC 4.1 repository 默认用 `REQUIRES_NEW` 删除 Session，不能满足已批准的 AC-040 事务原子性。实施范围据此补入 `InternalSessionManager.java`：仅 C03 内部账号路径使用同一 `JdbcTemplate` 在调用方事务中删除 Session，保留 owner-account 原会话路径。审计持久化失败的集成测试已明确断言原 Session 仍有效。

**作者 Review 结论：** 六维通过，可提交负责人 Spec Review。负责人随后于 2026-10-02 回复“通过”，明确通过本 Child Spec Review；正式 Coding Readiness 按下表复核全部必要项，结论 Ready，授权 Phase 4 C03 实施。

## 2026-10-02 Phase 4 解阻核查（更新）

已完成当前代码级核查，确认内部账号创建、资料/角色更新、启停、重置密码和本人改密均未完整写入 AuditEvent；账号页既有“权限变更记录”面板仍为空态占位。Active `AuditEventService` 契约要求安全关键动作在同一业务事务提交审计，审计失败不得出现“业务成功但关键审计缺失”。

负责人已通过“按照你的建议来修改”确认上述审计口径；PRD v1.1.14、Product Design v1.1.18、Domain Model v1.1.5、System Design v1.1.10、OpenAPI v1.1.21、Quality v1.4.20 和 Traceability v1.1.18 已传播。本轮作者六维 Spec Review 全部通过，C03 为 Design Ready。

## 2026-10-02 Coding Readiness 核查

| 检查项 | 结论与证据 |
|---|---|
| Active 需求、角色、目标、范围 | Ready：PRD FR-ADM-001/002、FR-OPS-001/002、AC-040 为 Active；ROLE-001 管理员和本人改密流程均明确；In/Out of Scope 明确。 |
| 正常、异常与恢复流程 | Ready：成功写事务、权限拒绝独立审计、404 隐藏、审计失败 500、普通校验/旧密码/版本冲突不记失败事件、no-op 不记事件均有定义。 |
| 页面和权限状态 | Ready：PAGE-ADM-001 定义所选账号、6 action 查询、成功合并、空态/加载/不可用/重试及切换竞态；角色门禁为既有 ROLE-001。 |
| 实体、状态、不变量、审计 | Ready：复用 ENTITY-OPS-002；Session 撤销与成功审计同事务；context 白名单固定；拒绝 subjectActorId 为被拒绝操作者以支持 SECURITY 本人可见。 |
| API、Agent、Schema | Ready：复用现有账号操作和 `listAuditEvents`；不改 API 字段、生成 Client、Schema/Migration；Agent 不适用且不得调用账号写操作。 |
| 验收、测试、追踪 | Ready：AC-040 / TEST-IDN-005 覆盖动作矩阵、脱敏、拒绝、事务失败、隔离、前端聚合与页面状态；Traceability 已映射。 |
| ExecPlan、实施文件和阻塞 | Ready：独立 C03 实施计划已建立；实施顺序/预期文件及测试已列；检查中发现 System Design 原 subjectActorId 为空与负责人通过的 Child Spec 不一致，已按获批 Spec 修正为被拒绝操作者并同步 v1.1.11；无剩余 Blocking。 |

**Coding Readiness 结论：Ready。** 负责人已通过 Spec Review，所有功能级必要项均满足，C03 转为 Coding Ready。实施期间如发现稳定文档与代码有其他冲突，按 AGENTS.md 停止受影响路径并报告；不得扩大业务范围。

## 负责人验收与关闭（2026-10-02）

负责人明确确认“通过 C03 的验收”。C03 功能验收通过并关闭；自动验证证据见本地忽略文件 `evidence/P016-B02-C03-evidence.md`。按 P016 Phase 4 顺序，下一项为 C06；C06 仍 Not Ready，须先完成产品规则确认和 Active 文档传播。P016 B02 保持未关闭。
