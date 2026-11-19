# 任务级 Child Spec：P016-B02-C10 审计报告导出
> 状态：已完成并归档 | 2026-10-03

> 2026-10-03 归档：功能/视觉验收由负责人确认通过；TEST-OPS-005 自动化验证全量执行并全绿（CSV 编码器 11 项、导出集成 37 项、前端导出 19 项；后端全量 `clean verify` 834/834、前端 typecheck/lint/build 通过）。Phase 6 关闭，实施计划归档于 `docs/plans/completed/P016-B02-C10-audit-export-implementation.md`，验证证据见 `evidence/P016-B02-C10-TEST-OPS-005-evidence.md`。

## 目标与状态

- **父 Batch / Phase / Candidate：** [P016-B02 身份、账号与运营审计](P016-B02-identity-and-operations-audit.md) / Phase 6（W5）/ P014-API-30。
- **目标：** 为 ROLE-001 提供受控的审计事件 CSV 导出，保留 Tenant/Community 隔离、字段最小化和可追溯操作审计。
- **规则状态：** 负责人于 2026-10-03 确认完整 C10 规则包，并明确“review通过，直接执行”“现在进行coding”；规则已传播到 Active 文档。
- **Gap Ready：是。Design Ready：是。负责人 Spec Review：通过（六维复核无剩余 Blocking）。Coding Ready：是；已按负责人明确授权进入实施。**

## 范围与非目标

**In Scope**
- 新增 `POST /api/v1/audit-events/export`（`exportAuditEvents`），ROLE-001 专用，同步返回本次 CSV。
- 复用审计列表过滤集，强制时间范围，最多 10,000 行；导出字段、公式防护、Problem Details 和操作审计按 Active BR-032。
- 管理端审计页面增加导出入口、表单校验、下载和 loading/error 状态。

**Out of Scope**
- 导入、修改或删除 AuditEvent；导出任务/异步处理、重复下载 URL、对象存储/服务器留存、分页导出、XLSX、邮件/外部分享、水印、Agent 调用。
- 新角色授权、新审计实体/状态、Schema/Migration 或超出 BR-032 的数据字段。

## 权限、范围与过滤

- 仅 ROLE-001；401/403 沿用统一认证授权行为。Tenant 与 Community 仅从当前可信服务端身份取得，忽略/拒绝任何客户端 Tenant 标识。
- 请求字段：必填 `from`、`to`；可选 `businessDomain`、`objectType`、`objectId`、`actorType`、`actorId`、`action`、`riskLevel`、`result`、`correlationId`。不接受 `offset`/`limit`。
- UUID 格式的 `objectId`/`actorId` 不合法时返回既有 `VALIDATION_FAILED` 400；该参数拒绝进入 Handler 后仍按本 Spec 追加 `REJECTED` 导出审计。
- 服务端收到请求时固定 `asOf`。要求 `from < to`、请求跨度 `to-from <= 31×24h`、`from < asOf`；时间错误为 400 `INVALID_EXPORT_RANGE`。匹配条件为可信 Tenant/Community + 既有角色域授权 + 已给筛选，且 `occurredAt >= from AND occurredAt < min(to, asOf)`。
- 单条 SQL 按 `occurredAt ASC, id ASC` 稳定排序并最多读取 10,001 行；结果为 10,001 行即返回 422 `EXPORT_LIMIT_EXCEEDED`，不产生部分 CSV，第 10,001 行仅作超限哨兵、不进入审计行数或 CSV。结果不超过 10,000 行时完整成功。单次有界读取避免 count/select 两次查询间历史事件补写造成的竞态。

## 输出、安全与审计

- 媒体类型 `text/csv; charset=utf-8`，开头 UTF-8 BOM；附件下载，响应头 `Cache-Control: no-store`。
- 列顺序固定：`id, occurredAt, businessDomain, actorType, action, riskLevel, objectType, objectId, fromState, toState, result, correlationId`。null 为空单元格。禁止输出 `actorId`、`subjectActorId`、`actorName`、`reason`、`context` 及任何白名单外列。
- CSV 先按标准双引号/分隔符规则转义。对每个单元格，以仅用于危险前缀检测的视图跳过开头 ASCII 空格、Tab、CR、LF；若首个其余字符为 `=`, `+`, `-`, `@`，则在原始单元格值前加 ASCII 单引号，再作 CSV 转义。不得改写数据库中的 AuditEvent。
- 每个通过 Session/CSRF 与 ROLE-001 授权、进入导出 Handler 的请求（包括参数校验失败、超限和查询/编码失败）恰好追加一条 `OPERATIONS/AUDIT_EVENTS_EXPORTED` AuditEvent；认证/CSRF 拒绝与非 ROLE-001 拒绝沿用既有安全拒绝处理。事件的 `actorType=STAFF`、`actorId` 来自可信会话，`businessDomain=OPERATIONS`，`objectType=audit_event_export`，`objectId` 使用本次 AuditEvent 的唯一 UUID，`correlationId` 为服务端为本次尝试生成的 UUID 请求关联 ID（仓库当前无通用 HTTP correlation ID 注入机制）。context 仅允许 `from`、`to`、筛选字段名集合、结果和行数（未知时 null；超限记已观察下界 10,001）；不得包含 actorId/objectId 筛选值、请求完整 JSON、事件内容或文件内容。写入发生在响应体提交之前；审计写入失败统一返回 500 且绝不返回 CSV。未认证及非 ROLE-001 请求不按 BR-032 记此导出事件。
- 临时字节仅在请求进程内存中构造；不写本地文件、对象存储、缓存或导出任务表。浏览器重新请求时重新鉴权、查询、计数、审计和生成。

## 页面流程

1. ROLE-001 在 `PAGE-AUDIT-001` 使用现有业务筛选并填写 from/to；提交前提示最长 31 天、全匹配集及 10,000 行限制。当前列表分页不参与导出。
2. 点击导出后禁用重复提交并显示 loading。成功仅触发单次附件下载；不将 CSV 内容渲染进页面或本地缓存。
3. 400 提示修正时间；422 提示缩短区间/增加筛选；401/403 显示认证/权限状态；500 显示导出失败并允许重新提交。任何错误响应都不得当成 CSV 下载。

## API/代码文件清单（实施时以最新代码核对）

- OpenAPI：`docs/06-api-contract.yaml`（本轮已新增 operation）。
- 生成 Client：`packages/api-client/src/generated/`（实现前生成，禁止手写）。
- 后端现有对照：`apps/server/src/main/java/com/propertyagent/server/operations/controller/AuditEventController.java`、`application/AuditEventQueryService.java`、`application/AuditEventServiceImpl.java`、`repository/AuditEventRepository.java`、`repository/AuditEventRepositoryImpl.java`、`repository/AuditEventMapper.java`；权限配置为 `apps/server/src/main/java/com/propertyagent/server/config/SecurityConfig.java`。新增导出 DTO/CSV 编码器/应用服务按 operations 内现有分层放置。
- 前端：`apps/web/src/admin/audit/AuditEventPage.vue` 及邻近 API/组件（先核对真实路径）。
- 测试基线：`apps/server/src/test/java/com/propertyagent/server/operations/AuditEventQueryIntegrationTest.java`、`AuditIntegrationTest.java`、`apps/server/src/test/java/com/propertyagent/server/security/SecurityIsolationIntegrationTest.java`、`apps/web/src/__tests__/audit-page.spec.ts`；新增 CSV 单元及导出权限/上限/审计故障测试（实施时按源码命名规则落文件）。
- 文档：PRD、Product Design、Domain Model、System Design、OpenAPI、Quality、Traceability、P016 roadmap、Batch Spec、CURRENT、00-index、本文与实施 ExecPlan。
- 数据库：无 Migration；不新增实体或持久化导出任务。

## 实施顺序与验收

1. 负责人通过本 Child Spec Review；再次按 coding-readiness checklist 核验 Active 文档、P016 phase、模块结构与无 Blocking。未通过之前不得改业务代码。
2. 复核 `SecurityConfig.java` 的通配规则顺序，确保 export 精确规则先于 ROLE-003/004 审计通配；复核 AuditEvent 查询过滤与响应提交机制，更新实现文件清单；若发现与 BR-032 不一致，停下报冲突。
3. 更新/校验 OpenAPI 后生成 Client 并运行契约检查。
4. 实现 ROLE/Tenant 筛选、完整集合计数上限、稳定排序、CSV 白名单与公式防护、导出 AuditEvent；确保审计提交在响应体之前。
5. 实现前端下载交互和错误/加载状态。
6. 按项目已有技术栈执行 TEST-OPS-005 全部自动门禁；核对 `git diff` 和无临时文件残留。负责人已于 2026-10-03 确认 C10 功能/视觉验收通过；TEST-OPS-005 已于 2026-10-03 全量通过，Phase 6 关闭，后续进入 Phase 7 C05。

可观察验收基于 PRD `AC-043` 和 Quality `TEST-OPS-005`：
- ROLE-001 对隔离样本可下载且 Tenant/Community 外事件为零；其他角色 403、未认证 401。
- 时间边界样本验证 `from` 包含、`to/asOf` 排除；31×24h 正好允许、超一瞬即 400。
- 10,000 行完整返回，10,001 行 422 且响应无 CSV 字节。
- 下载列名/次序、null 空单元格、BOM、CSV 转义、危险公式前缀防护可读回校验；无任何白名单外字段。
- 成功、校验拒绝、超限、查询失败各一条结果审计；审计不含筛选 UUID 值和导出内容；审计写失败时客户端收到 500 且零 CSV。
- `Cache-Control: no-store`、附件名可观察；服务器没有对象/文件/任务记录；重复请求重新生成并分别鉴权、审计。
- 页面 loading/成功/400/401/403/422/500 状态明确；失败不触发文件下载。

## 风险与恢复

- **大结果占内存：** 单条 SQL 有界读取最多 10,001 行；成功时至多物化 10,000 行，超限时不编码 CSV，仅返回 Problem Details。不得用已开始的 HTTP streaming 后再尝试回滚部分文件。
- **响应与审计顺序：** 审计落库失败必须阻止响应体；如实现框架在提交响应头/体后无法确定性返回错误，改用内存缓冲并先提交审计。
- **CSV 公式注入：** 危险前缀检测需考虑前导空白控制字符；使用独立编码测试，数据库原始值保持不变。
- **权限扩大：** 不复用列表查询权限作为导出授权；导出入口和服务端强制 ROLE-001，Tenant/Community 从认证上下文派生。
- **恢复：** 本功能不写持久化导出物；请求失败可安全重新发起，但会生成一条新的尝试审计。无 Migration，无数据恢复操作。

## Spec Review 与 Coding Readiness

### 作者六维 Review

| 维度 | 评级 | Review 结论 |
|---|---|---|
| 假设合理性 | ✅ | 规则与 Active PRD/Domain/System/OpenAPI 一致；POST 承载审计写副作用和 JSON 筛选，不改变授权范围。 |
| 逻辑缝隙 | ✅ | 发现并修正 count/select 竞态：单 SQL 有序 `LIMIT 10001`，第 10,001 行仅作哨兵；一条请求使用固定 asOf。 |
| 文件清单完整性 | ✅ | 已落实 OpenAPI/生成 Client、SecurityConfig、controller、application CSV/导出服务、repository/mapper 与审计页；不新增 Migration。自动化测试仍待完成。 |
| 执行顺序 | ✅ | OpenAPI → Client → Backend → Frontend；静态/契约检查已执行，TEST-OPS-005 与负责人验收保留在收尾阶段。 |
| 验收可测试性 | ✅ | 行数、状态码、边界、字段、响应头、审计与页面状态均具备明确输入和可观察结果。 |
| 风险识别 | ✅ | 有界内存、公式注入、审计/响应顺序、精确角色、Tenant/Community 和无持久化均有实现措施。 |

### Coding Readiness

- [x] FR-OPS-009、BR-032 为 Active。
- [x] Actor、角色、Tenant/Community、范围和排除项明确。
- [x] 正常、校验失败、超限、查询失败、审计失败流程明确。
- [x] 页面 loading/成功/权限拒绝/错误反馈明确。
- [x] 不新增实体、状态机或 Migration；AuditEvent 只追加。
- [x] 权限、脱敏、审计先提交和无文件留存明确。
- [x] OpenAPI operation 与错误响应已定义；生成 Client 已完成并验证重复生成哈希一致。
- [x] Agent 不适用并有说明。
- [x] AC-043、TEST-OPS-005 和 Traceability 已建立。
- [x] 跨模块任务 ExecPlan 已创建。
- [x] 负责人完整 Child Spec Review 通过；负责人明确授权编码。

**正式 Spec Review：通过。** 六维检查发现并修正了 count/select 两次查询间的竞态；审阅同时确认 Tenant/Community 显式过滤、ROLE-001 精确授权、审计先于响应体提交、文件清单及验收条件完整。负责人已明确授权编码。

**结论：Coding Ready，可执行。**

### 正式六维 Spec Review（2026-10-03）

- 假设合理性：通过。所有业务规则来自已确认的 Active 文档；服务端 UUID correlationId 是请求关联实现约定。
- 逻辑缝隙：通过。count/select 两次查询存在历史事件补写竞态，已在 Spec、计划和实现中改为单条 `LIMIT 10001` 有界查询。
- 文件清单完整性：通过。OpenAPI、生成 Client、SecurityConfig、controller、Operations 查询/编码/审计、Web 页面和共享错误映射均已纳入；本轮不改 DB/Migration。
- 执行顺序：通过。先契约和生成 Client，再 Backend、Frontend；已执行的检查与待办测试分开记录。
- 验收可测试性：通过。31 天边界、10,000/10,001、字段/公式、响应头、失败审计和 UI 下载状态均有可观察条件。
- 风险识别：通过。权限扩大、租户隔离、内存、公式注入、审计失败时零文件字节及无留存均有明确控制。

**正式结论：通过，无 Blocking。** 负责人已明确“review通过，直接执行”并授权编码。负责人于 2026-10-03 确认 C10 功能/视觉验收通过；TEST-OPS-005 自动化验证同日全量通过，Phase 6 关闭、C10 归档。

## 参考文档

- `docs/02-v1-prd.md`：FR-OPS-009、BR-032、AC-043
- `docs/03-product-design.md`：PAGE-AUDIT-001
- `docs/04-domain-model.md`：ENTITY-OPS-002、INV-009、INV-018
- `docs/05-system-design.md`：§11、§12、§14、§15、§19
- `docs/06-api-contract.yaml`：`exportAuditEvents`
- `docs/08-quality-spec.md`：TEST-OPS-005
- `docs/traceability-matrix.md`：FR-OPS-009
- `docs/plans/completed/P016-admin-api-implementation-roadmap.md`：B02 Phase 6
- `docs/plans/completed/P016-B02-C10-audit-export-implementation.md`
- `tasks/P016-B02-identity-and-operations-audit.md`
