# 任务级 Child Spec：P016-B02-C04 审计趋势与疑似异常登录账号统计
> 状态：已完成 | 2026-10-02

> 负责人 Review 已通过；Coding Ready、实施和自动化验证完成，负责人于 2026-10-02 确认验收通过。

## 目标与 Candidate 对应

- **父 Batch / Phase / Candidate：** [P016-B02 身份、账号与运营审计](../P016-B02-identity-and-operations-audit.md) / Phase 3 第一项（W2）/ P014-API-03.b。
- **对应产品事实：** FR-OPS-007、PAGE-AUDIT-001、AC-038、`getAuditEventStatistics`、TEST-OPS-003。
- **目标：** 为 ROLE-001 提供全范围审计月趋势和可解释、只读的疑似异常登录账号计数。
- **当前实现状态：** OpenAPI 原无统计 operation；Java 无聚合查询；`AuditEventPage.vue` 中现有计数仅基于当前页。登录失败事件已写入只追加 AuditEvent；已知账号事件有 `actorType=STAFF`、`businessDomain=SECURITY`、`action=LOGIN_FAILED`、`result=FAILURE`、`objectType=internal_account`、`actorId=objectId=账号 ID`。未知用户名事件 `actorId=null`，不应被当作真实账号。
- **范围：** 一个只读统计端点、审计页统计卡片和月趋势；不改变审计列表筛选/分页行为。
- **Out of Scope：** 返回异常账号明细；账号风险评级/冻结、通知或处置状态；把单条失败、REJECTED、L3 风险或未知用户名等同异常账号；变更登录限流或安全策略；Agent 参与判断。

## 已确认业务规则

| 事项 | 规则 |
|---|---|
| 时间基准 | 单次响应使用服务端同一个 `asOf`。月趋势使用最近六个 Asia/Shanghai 自然月，按月升序，包含当前月；当前月为部分月并带 `currentMonth=true`。 |
| 月趋势指标 | 令 `asOf` 所在月份为当前月，六桶覆盖该月及前五个 Asia/Shanghai 自然月。总统计区间为 `[六个月窗口最早月份首日 00:00 Asia/Shanghai, asOf)`；恰好等于或晚于 `asOf` 的事件不计入。区间内事件按 `occurredAt` 的 Asia/Shanghai 月份归桶，不受列表筛选、分页、当前页面数据影响。空月返回 0。 |
| 异常账号窗口 | 使用半开区间 `[asOf - 30×24 小时, asOf)`；返回窗口起点 `anomalyWindowStart`。 |
| 异常判定 | 在异常窗口内筛选满足 FR-OPS-007 的登录失败记录。同一 `actorId` 至少有 5 条记录，且存在任意 5 条记录的最早与最晚 `occurredAt` 相差不超过 10 分钟，即计为 1 个疑似异常账号。10 分钟边界包含等于 10 分钟。 |
| 匿名/未知用户名 | `actorId=null` 不对应已知内部账号，排除在账号计数之外；不按稳定伪造 subject key 计作账号。 |
| 解释与副作用 | 页面使用“疑似异常登录账号”，说明这是筛查提示而非入侵结论；不返回账号身份，不自动冻结、通知、创建状态或写 AuditEvent。 |
| 权限与数据域 | 仅 ROLE-001。Tenant/Community 从认证上下文取得，不接收客户端 scope 参数。ROLE-002/003/004 返回 403；跨 Tenant/Community 不返回统计。 |
| 空值与失败 | 没有事件返回六个月桶（每桶 0）及异常计数 0。任一统计失败，整个请求失败；前端展示不可用，不伪装为 0，不展示部分新旧混合指标。 |
| 状态、并发、审计 | 只读；无状态机、写并发、幂等或新增审计副作用。AuditEvent 保持 append-only。 |

## 影响与实施顺序（已按顺序实施）

1. 产品事实先行：当前 PRD v1.1.13 的 FR-OPS-007/AC-038；Product Design v1.1.17 的 PAGE-AUDIT-001；无新增领域实体或状态。
2. 契约：OpenAPI v1.1.20 定义 `GET /api/v1/audit-events/statistics` / `getAuditEventStatistics`，返回共同 `asOf`、六个月桶、疑似异常账号数和窗口起点；月趋势按 `[asOf 所在上海自然月及前五个月中最早月份的首日 00:00, asOf)` 取数；ROLE-001 only；无客户端可控筛选参数。
3. Backend：在 Operations 既有审计查询链路增加统计能力。按文件清单评估 Controller、QueryService、Repository/Mapper 和统计响应 DTO；通过现有 AuditEvent 事实聚合，需用服务端 Tenant/Community 上下文限定查询；列表端点和查询权限继续独立生效。
4. Frontend：`apps/web/src/admin/audit/AuditEventPage.vue` 使用生成 Client；统计状态与列表分页/过滤分离，但共享页面 loading 生命周期；失败时统计区域单独 unavailable，不能显示 0。
5. Database：不新增实体、字段或 Migration。实施时先核验现有 V23 Tenant-Time、Tenant-Action-Time 与 Tenant-Actor-Time 索引和真实查询计划；若容量验证证明现有索引不足，停止并另行评审索引变更，不在本 Spec 擅自加索引。
6. Client：契约评审通过后按既有生成流程生成，不手写请求绕过 Client。

### 实际修改文件

- **OpenAPI / 生成 Client：** `docs/06-api-contract.yaml`；生成产物 `packages/api-client/src/generated/sdk.gen.ts`、`packages/api-client/src/generated/types.gen.ts`（只通过既有生成命令更新）。
- **Backend：** `apps/server/src/main/java/com/propertyagent/server/operations/controller/AuditEventController.java`、`apps/server/src/main/java/com/propertyagent/server/operations/application/AuditEventQueryService.java`、`apps/server/src/main/java/com/propertyagent/server/operations/repository/AuditEventRepository.java`、`apps/server/src/main/java/com/propertyagent/server/operations/repository/AuditEventRepositoryImpl.java`、`apps/server/src/main/java/com/propertyagent/server/operations/repository/AuditEventMapper.java`；新增 `apps/server/src/main/java/com/propertyagent/server/operations/dto/AuditEventStatisticsResponse.java`。
- **Frontend：** `apps/web/src/admin/audit/AuditEventPage.vue`。
- **测试：** 新增 `apps/server/src/test/java/com/propertyagent/server/operations/AuditEventStatisticsIntegrationTest.java`；回归 `AuditEventQueryIntegrationTest.java`；更新 `apps/web/src/__tests__/audit-page.spec.ts`。
- 实际变更见本 Spec 的实施结果；无 Migration，`AuditEventQueryIntegrationTest` 原文件未需修改。

## 验收与回归

- **自动测试：** 按 TEST-OPS-003 覆盖 6 个月桶、上海月界/current month、月窗口起点计入、恰好等于 `asOf` 及晚于 `asOf` 的事件排除、按 Shanghai `occurredAt` 归月、异常窗口左右边界、恰好/不足 5 条、10 分钟等值边界、两组失败记录的滑动窗口、同账号去重、未知账号排除、角色 403、Tenant/Community 隔离、零值、任一聚合失败整体失败、无身份字段和无写副作用。
- **契约与 Client：** OpenAPI 校验成功；Client 从契约生成。仓库 `check:client` 会把生成产物与 HEAD 比较，本次预期契约差异会使该脚本返回非零；需用重复生成前后哈希一致确认生成确定性。响应 schema 包含固定长度 6 的升序月份、计数下限 0、同一 `asOf` 和 `anomalyWindowStart`。
- **Frontend：** loading、成功、六桶空值、统计失败 unavailable；分页/筛选变化不改变全局指标；不展示账号名/ID，不出现冻结/通知/处置按钮。
- **权限：** ROLE-001 可读；ROLE-002/003/004 403；不同 Tenant/Community 的样本不可见。不得只依靠路由隐藏。
- **回归：** `AuditEventQueryIntegrationTest`、审计安全隔离专项；`AuditEventPage.vue` 既有筛选、分页、详情、脱敏；Web 审计页测试；OpenAPI、生成 Client、Web typecheck/lint/必要 build；按 Quality Spec 执行适用的 Java/Web 门禁。
- **人工验收：** 使用 ROLE-001 登录审计页，对照六个月每月样本和异常样本；确认当前月标签、筛查提示语、失败 unavailable；以 ROLE-002 访问接口应被拒绝。不得用列表当前页计数作为全量统计证据。

## 六维 Spec Review

| 维度 | 评级 | 审查结论 |
|---|---|---|
| 假设合理性 | ✅ | 异常条件对应现有真实登录失败审计字段；已知账户 `actorId` 非空，未知用户名 `actorId=null`，未把所有失败或 L3 直接判异常。 |
| 逻辑缝隙 | ✅ | 明确自然月与滚动窗口、半开边界、10 分钟等值边界、账号去重、空值与原子失败语义；单一 `asOf` 避免响应窗口漂移。 |
| 文件清单完整性 | ✅ | 权威需求、交互、契约、测试与追踪已同步；实施清单列出生成 Client、Java 聚合、Web 页面和既有回归入口。 |
| 执行顺序 | ✅ | 产品事实 → OpenAPI → Client → Backend → Frontend → Test；当前只完成文档和 Spec Review，尚无代码变更。 |
| 验收可测试性 | ✅ | 阈值、异常窗口边界、月趋势窗口起点/`asOf` 右开边界、按 Shanghai 月份归桶、权限矩阵、零值、失败、脱敏与 UI 状态均有明确样例及可观察结果。 |
| 风险识别 | ✅ | 统计仅 ROLE-001；禁止聚合绕过域授权；不返回身份、不建立自动处置；索引不足时另行评审。 |

**Review 结论：** 作者六维 Spec Review 通过；负责人于 2026-09-30 明确批准本 Spec Review。随后编码就绪核查通过，C04 为 Coding Ready 并进入实施。完成验收后才能放行 C07。

## OpenAPI / Backend / Frontend / Database / 权限 / 状态机 / 错误 / 并发 / 审计

- **OpenAPI：** `getAuditEventStatistics`，无 query 参数；响应模型 `AuditEventStatistics`。
- **Backend：** `operations` 只读聚合，查询当前可信租户/社区下 AuditEvent。
- **Frontend：** 审计页统计组件使用生成 Client，不显示账号身份信息。
- **Database：** 复用 `audit_event`；不计划 Schema/Migration，索引适配由实施查询计划验证。
- **权限：** ROLE-001 only，服务端执行；不存在前端决定统计 scope 的参数。
- **状态机：** 不新增。错误：未登录 401、无权限 403、聚合失败 500；空数据成功返回零桶。并发：只读统一 `asOf`。审计：无新增写事件。

## 子 Spec 与 Blocker

- **子 Spec：** 无。
- **Blocker：** 无。C04 已验收完成；C07 的前置依赖已解除，但须单独完成 Coding Ready 核查和负责人 Spec Review；C08 当前版本延期。

## 实施结果（2026-09-30）

- **Backend：** 新增 `GET /api/v1/audit-events/statistics` 与统计响应 DTO；按服务端 Clock 生成统一 `asOf`，上海最近六个自然月和最近 30×24 小时窗口；ROLE-001 only 在服务端校验；按 Tenant/Community 聚合；滑动十分钟窗口判断五次失败账号。
- **Frontend：** 审计页接入生成 Client；统计与列表过滤/分页独立；覆盖加载、正常、零值、不可用/重试；错误状态使用 `--color-danger-text`。
- **测试：** Java 统计集成测试 6/6；全量 Java `clean verify` 766/766，0 failure/error/skip，JAR 生成；全量 Web 31 个文件、188/188；typecheck、lint、build 通过；OpenAPI lint 通过（71 条既有 warning）；Client 连续生成前后哈希一致。`check:client` 会把未提交的预期生成差异与 HEAD 比较并返回非零，不作为生成漂移证据。
- **数据库：** 无 Schema/Migration 变更；复用 V23 RLS 与现有索引。
- **验收：** 负责人于 2026-10-02 确认 C04 验收通过；任务关闭。C07 解除 C04 前置依赖，但仍须独立完成 Coding Ready 核查和负责人 Spec Review。

## 负责人委托复审修订（2026-09-30）

- 按 Review 建议明确月趋势起点为 `asOf` 所在上海自然月及前五个月中最早月份的月初，统计 `[start, asOf)`；`asOf` 等值及之后的事件排除，并按事件 `occurredAt` 上海自然月归桶。
- 补齐预计 Backend、生成 Client、Frontend 和 Java/Web 测试文件清单；列表标注为实施前候选，最终以获批查询方案复核。
- 已将相同边界同步 PRD、Product Design、OpenAPI、Quality 与 Traceability。负责人 Review 批准已于 2026-09-30 记录；本轮编码就绪核查通过并按负责人授权实施。
