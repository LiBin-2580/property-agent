# 任务级 Child Spec：P016-B02-C02 按账号查看最近登录
> 状态：Archived（2026-10-04 按 `tasks/README.md` 归档；负责人 2026-09-30 验收通过，Phase 1 两项已闭环） | 2026-10-04

## 目标、范围与关联

- **父 Batch / Phase / Candidate：** [P016-B02 身份、账号与运营审计](../P016-B02-identity-and-operations-audit.md) / Phase 1 第二项（W0）/ P014-API-02.c.1、FR-ADM-001、FR-OPS-001～003。
- **目标：** 复用既有审计查询，为选中的内部账号呈现该账号最近 4 条成功登录记录。
- **范围：** 复用 `listAuditEvents` 查询选中内部账号最近 4 条成功登录。按负责人确认的页面交互，在账号行增加“登录记录”只读操作，并复用右侧动态面板显示结果；交互已同步至 Active `PAGE-ADM-001`。查询复用现有 `IDENTITY`、`LOGIN_SUCCEEDED`、`SUCCESS` 条件并增加 `objectType=internal_account`、`objectId=账号 ID`；不改服务端、不新增历史分页。
- **Out of Scope：** 新增 `lastLoginAt` 字段/API；查询失败登录、增加安全告警、审计记录写入补漏；显示密码/IP/设备等未确认字段；增加写操作。
- **当前证据：** `InternalAccountApplicationService` 登录成功事件；AuditEvent `objectType=internal_account`、`objectId=accountId`；OpenAPI `listAuditEvents` 支持 `businessDomain/objectType/objectId/action/result`；`AccountList.vue` 当前请求全局 `IDENTITY + LOGIN_SUCCEEDED + SUCCESS` 且 limit=4；`AuditEventQueryIntegrationTest` 已覆盖角色域和 Tenant 隔离，但当前没有对象类型/对象 ID 过滤的专门集成断言，本任务需补上。

## 业务与安全语义

| 项目 | 已确认事实或不适用 | 待决问题、解阻条件 |
|---|---|---|
| Actor / 权限 | 账号管理页面为 ROLE-001；`AuditEventQueryService` 仍按可信 Tenant 和角色域裁剪，`IDENTITY` 属于 ROLE-001 可见范围。账号管理页现有路由/服务权限保持不变 | 不创建其他角色入口；查询不能通过前端参数扩大服务端 Tenant/BusinessDomain 范围 |
| 查询条件 | `objectType=internal_account`、`objectId=选中账号 ID`、`action=LOGIN_SUCCEEDED`、`result=SUCCESS`；Tenant 由服务端上下文确定 | 只展示成功登录；不把“登录历史”扩大为全部安全事件 |
| 排序 / 数量 | 复用现有 AccountList 最近登录 `limit=4` 和服务端稳定排序 | 本 Spec 固定最近 4 条成功登录；完整历史浏览/分页不在范围内，如产品要求再另行 Review |
| 状态 / 写操作 | 只读；N/A | 无新状态机、幂等、事务或并发规则 |
| 错误 / 脱敏 | 复用 AuditEventResponse；仅展示操作者显示名和 occurredAt，不展示 context；空结果与查询失败分开 | 错误面板提供重试操作；失败不能伪装成“从未登录” |
| 审计 / Agent 边界 | 读取现有登录审计，不写 AuditEvent；不调用 Agent | N/A |

## 契约与实现影响

- **OpenAPI / Client：** 不变；只用生成 Client `listAuditEvents`，不手写请求。
- **Backend / Database：** 生产代码与 Schema 不变；复用 `AuditEventController`/`AuditEventQueryService` 的筛选、角色域裁剪和 AuditEvent。扩展既有 `apps/server/src/test/java/com/propertyagent/server/operations/AuditEventQueryIntegrationTest.java`，验证 `objectType` 与 `objectId` 组合筛选，不改生产后端。
- **Frontend：** `apps/web/src/admin/accounts/AccountList.vue`；新增行级“登录记录”操作，关联所选账号查询，面板显示账号上下文及 Loading/Empty/Error/Retry；用请求序号或等效取消机制忽略过期响应，防止快速切换账号时旧结果覆盖新结果。测试文件：`apps/web/src/__tests__/account-list-login-history.spec.ts`。
- **并发 / 幂等：** GET 无副作用，不适用。

## 验证、验收与放行

- 选中账号 A 后，生成 Client 请求必须携带 `businessDomain=IDENTITY`、`objectType=internal_account`、`objectId=A.id`、`action=LOGIN_SUCCEEDED`、`result=SUCCESS`；响应中只呈现 A 的成功登录事件。
- 选中 B 时不出现 A 的记录；无成功登录记录明确为空态；查询失败展示错误态，不能与空结果混淆。
- ROLE-001 可以访问；其他角色不可通过页面绕过账号管理权限；后端保留现有 AuditEvent 域裁剪与 Tenant 隔离。
- 列表切换账号时取消或忽略旧请求响应，避免 A 的迟到响应覆盖 B 的结果；不得引入本地伪造事实。
- 账号 A 的查询尚未返回时立即切换到 B，A 的迟到响应不得渲染；重试仍只查询当前选中账号。页面显示账号名称，避免记录与所选账号上下文脱离。
- 人工验收：ROLE-001 登录账号页，分别对 A/B 点击“登录记录”；检查右侧面板账号名称、最近 4 条时间顺序、空态/错误/重试，以及 A/B 快速切换时无串数据；确认没有写请求。
- 验收观察：ROLE-001 登录 → 选择账号 → 检查生成 Client 调用参数 → 对照对应 AuditEvent → 切换另一个账号 → 验证结果隔离；不提交写操作。
- 回归：新增 `AuditEventQueryIntegrationTest` 对 `objectType/objectId` 过滤的集成断言；`AuditIntegrationTest`；`apps/web/src/__tests__/account-list-login-history.spec.ts`；Web typecheck/lint/build；OpenAPI/Client 一致性检查（契约不变，确认生成 Client 调用符合现有契约）。
- **Gap Ready：是（P015 A）。Design Ready：是（负责人确认交互并同步 PAGE-ADM-001，2026-09-30）。Coding Ready：是（2026-09-30 负责人通过本 Spec Review 并授权执行）。实施与自动验证已完成。**
- **Review 结论：Ready / Design Ready → Coding Ready。** API 查询字段、权限边界、交互、错误状态与验收均已确认；“最近登录”限于成功登录，失败事件不扩入。
- **实施结果（2026-09-30）：**
  - 前端 `AccountList.vue`：账号行新增“登录记录”只读操作；`loadRecentLogins` 支持传入账号，携带 `businessDomain=IDENTITY`、`objectType=internal_account`、`objectId=账号 ID`、`action=LOGIN_SUCCEEDED`、`result=SUCCESS`、`limit=4`；右侧面板切换为“账号登录记录 · 账号名（username）”，提供“查看全部”回到全局概览、失败重试，并与空态区分；`loginRequestSeq` 请求序号忽略过期响应，避免快速切换账号串数据。未改服务端生产代码或 Schema。
  - 后端集成测试 `AuditEventQueryIntegrationTest` 新增 `list_loginHistory_filtersByObjectTypeAndObjectId` 与 `list_loginHistory_doesNotReturnOtherAccountEvents`，覆盖 objectType/objectId 组合筛选、失败登录与其他动作排除、账号结果隔离；全类 28/28 通过。
  - 前端测试 `apps/web/src/__tests__/account-list-login-history.spec.ts` 四条源码断言（查询参数、行级入口与账号上下文、状态分支与请求序号、只读无写操作）；Web 31 文件 185/185、typecheck/lint/build 通过。
- **负责人执行授权（2026-09-30）：** C01 视觉验收通过后授权 C02 编码；交付提交与全量门禁结果见 CURRENT。
- **负责人验收（2026-09-30）：通过。** 账号页「账号登录记录」行级入口、账号上下文、A/B 结果隔离与快速切换无串数据、空态/失败重试均确认；交付提交 `839b58e`（Java 全量 760/760、Web 31 文件 185/185）。
- **已归档（2026-10-04）：** 按 `tasks/README.md` 移入 `tasks/completed/`；归档随 B02 收口流程执行。
