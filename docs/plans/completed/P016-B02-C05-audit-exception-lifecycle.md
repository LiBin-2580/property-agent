---
title: P016-B02-C05 审计异常 Case 生命周期实施计划
plan_id: P016-B02-C05
status: Archived
version: 0.5.0
owner: 项目负责人
reviewers:
  - 纵向业务负责人
created_at: 2026-10-03
last_updated: 2026-10-04
scope:
  - 按已确认并传播的 C05 Active 规则，实现审计异常 Case 的建案、队列、详情与人工处置
  - 建立新 Case 表、可信租户/社区复合引用、状态并发控制和成功/拒绝审计
  - 完成 TEST-SM-011、TEST-OPS-006、受影响回归和负责人功能/视觉验收
out_of_scope:
  - 修改或删除既有 AuditEvent
  - 自动发现/自动创建 Case、Agent 写操作、批量处置或 Case 物理删除
  - 扩大 C05 以外 Candidate 或改变 P016 Phase 顺序
governing_document: docs/PLANS.md
related_documents:
  - docs/CURRENT.md
  - docs/00-index.md
  - docs/plans/completed/P016-admin-api-implementation-roadmap.md
  - tasks/P016-B02-identity-and-operations-audit.md
  - tasks/completed/P016-B02-C05-audit-exception-lifecycle.md
  - docs/02-v1-prd.md
  - docs/03-product-design.md
  - docs/04-domain-model.md
  - docs/05-system-design.md
  - docs/06-api-contract.yaml
  - docs/08-quality-spec.md
  - docs/traceability-matrix.md
  - docs/design-system.md
  - docs/coding-conventions.md
---

# P016-B02-C05 审计异常 Case 生命周期实施计划

## 1. 目标与最终结果

为 ROLE-001 管理员提供一套可追溯的人工审计异常处置闭环：从可见审计事件建案，在专用队列中认领或转派、关闭、重开，并能从 Case 详情返回源事件。处置过程不改写 AuditEvent，权限和数据边界由服务端与 PostgreSQL 强制执行。

本计划建立于 C05 Child Spec 达到 Coding Ready 后，现记录 M1–M5 实施、自动验证、负责人视觉验收、Review 遗留修复及隔离环境真实 HTTP 验证。负责人于 2026-10-03 要求直接收口归档；功能页面验收未单独记录。三条实现 Review 遗留已于 2026-10-03 修复，38 项 HTTP 场景已于 2026-10-04 通过，详见 §16。

## 2. 当前工作区状态

- 2026-10-03：负责人确认 C05 D1–D8 八项建议；对应 PRD、Product Design、Domain Model、System Design、OpenAPI、Quality、Traceability 已传播并保持 Active。
- C05 Child Spec 曾完成六维 Spec Review 与 Coding Readiness；Batch B02 Phase 1–6 已关闭，C05 当时为 Phase 7 当前项。
- 现有运行时基础：`audit_event` 在 V23 建立并由 `AuditEventService` 写入；`internal_account` 在 V4 建立；`operations.api` 与 `identity` 的依赖边界按 System Design §7 执行。
- 当前分支和工作树状态由接手者在实施前重新核实；本计划不假设代码工作区干净，不覆盖他人修改。
- zcode 已完成 C05 业务代码、V29 Migration、生成 Client 和自动化验证；结果来自实施记录，本次归档未重跑测试。本计划不把自动化结果等同于实现 Review 或功能验收通过。

## 3. 工作范围与明确不包含内容

### 范围

- 新建审计异常 Case 当前态数据、7 个 OpenAPI operation、服务端授权/事务/API、ROLE-001 管理端入口、队列、详情和动作。
- 用 V29 前向 Migration 增加支持复合引用的候选键及 `audit_exception_case` 表、约束、索引和 FORCE RLS。
- 按 D1–D8 固定建案唯一性、角色、状态、原因、审计、错误、Schema/RLS 和页面流程。

### 不包含

- 不修改、删除、补写或复制既有 AuditEvent 内容；不新增 CaseHistory 表。
- 不启用 Agent、定时规则、批量操作、物理删除；不改变 AuditEvent 原有角色读取范围。
- 不改 C08 Deferred 或 P016 中其他 Candidate，不关闭整个 B02。
- 不把自动化门禁通过视为负责人视觉/功能验收通过。

## 4. 关键约束与权威事实来源

- 需求、业务规则与验收：`docs/02-v1-prd.md` 的 `FR-OPS-010`、`BR-033`、`AC-044`。
- 页面和流程：`docs/03-product-design.md` 的 `PAGE-AUDIT-001/002`、`FLOW-010`。
- 实体、状态机与不变量：`docs/04-domain-model.md` 的 `ENTITY-OPS-006`、`STATE-EXC-001`、`INV-019`。
- 架构、模块与数据隔离：`docs/05-system-design.md` §5.2、§7、§8、§9、§10.7、§14。
- HTTP 契约：Active `docs/06-api-contract.yaml` 中 C05 的七个 operation。客户端 Tenant/Community 不可信，始终取服务端上下文。
- 测试映射：`docs/08-quality-spec.md` 的 `TEST-SM-011`、`TEST-OPS-006`；追踪映射见 `docs/traceability-matrix.md`。
- 前端视觉和编码约定：管理端沿用 `docs/design-system.md` §6.1 Token 与 `docs/coding-conventions.md` §2/§4；不新增颜色或生产依赖。
- Agent Spec 无 C05 Agent 变化；本计划不添加 Agent 工具或写入口。
- 技术栈、Migration、Session、Problem Details、模块方向遵循 Active System Design 和现有实现，不自行引入生产依赖。
- Migration 编号已全局登记：C05 仅使用 V29；forward-only，不修改 V23/V28 或其他既有 Migration。

## 5. 目标文件与目录

### 后端与数据库

- `apps/server/src/main/resources/db/migration/V29__audit_exception_case.sql`
- `apps/server/src/main/java/com/propertyagent/server/operations/domain/AuditExceptionCase.java`
- `apps/server/src/main/java/com/propertyagent/server/operations/api/ExceptionCaseAssigneeEligibilityPort.java`
- `apps/server/src/main/java/com/propertyagent/server/operations/dto/AuditExceptionCaseResponse.java`
- `apps/server/src/main/java/com/propertyagent/server/operations/dto/AuditExceptionCasePage.java`
- `apps/server/src/main/java/com/propertyagent/server/operations/dto/AuditExceptionCaseListItem.java`
- `apps/server/src/main/java/com/propertyagent/server/operations/repository/AuditExceptionCaseMapper.java`
- `apps/server/src/main/java/com/propertyagent/server/operations/repository/AuditExceptionCaseRepository.java`
- `apps/server/src/main/java/com/propertyagent/server/operations/repository/AuditExceptionCaseRepositoryImpl.java`
- `apps/server/src/main/java/com/propertyagent/server/operations/application/AuditExceptionCaseService.java`
- `apps/server/src/main/java/com/propertyagent/server/operations/application/AuditExceptionCaseServiceImpl.java`
- `apps/server/src/main/java/com/propertyagent/server/operations/controller/AuditExceptionCaseController.java`
- `apps/server/src/main/java/com/propertyagent/server/identity/application/InternalAccountApplicationService.java`
- `apps/server/src/main/java/com/propertyagent/server/config/SecurityConfig.java`

### OpenAPI 生成 Client 与管理端

- 以 `docs/06-api-contract.yaml` 为源生成 `packages/api-client/src/generated/`，不得手改生成物。
- `apps/web/src/admin/audit/AuditEventPage.vue`
- `apps/web/src/admin/audit/AuditExceptionCasesPage.vue`
- `apps/web/src/router/index.ts`
- `apps/web/src/layouts/AdminLayout.vue`

### 自动化验证

- `apps/server/src/test/java/com/propertyagent/server/operations/AuditExceptionCaseIntegrationTest.java`
- `apps/server/src/test/java/com/propertyagent/server/operations/AuditExceptionCasePostgreSQLIntegrationTest.java`
- `apps/web/src/__tests__/audit-exception-cases.spec.ts`
- 必要时修改既有 Security/审计测试夹具；新增文件须与上述 Active Quality Spec 对齐。

## 6. 实施步骤与里程碑

每步在仓库根目录 `D:\Development\summer_holiday\项目二` 执行；进入实施前再次读取 `AGENTS.md`、`docs/CURRENT.md`、本计划及 `git status --short`。

### M1：契约和生成 Client

1. 确认 OpenAPI 中七个 operation、角色扩展、必需 `If-Match`、筛选互斥、响应码和问题详情码均与 C05 Spec 一致。
2. 运行 `npm run check:openapi`。
3. 运行 `npm run generate -w @property-agent/api-client` 生成 Client，再运行 `npm run check:client` 验证生成确定性。

**可观察结果：** OpenAPI lint 成功；Client 包含七个 operation 和对应输入/输出类型；重复生成无差异。

### M2：V29 数据层与隔离

1. 只新增 V29：为 `audit_event`、`internal_account` 增加 `(tenant_id, community_id, id)` 候选键；建立 Case 表、唯一源事件、复合外键、状态/原因约束及两个队列索引。
2. 启用并 FORCE RLS；USING/WITH CHECK 均校验当前 Tenant/Community；`application_role` 无 DELETE 权限。
3. 实现后运行 `./mvnw -f apps/server/pom.xml verify`，包括从空库、现有 V28 增量升级和跨租户/社区隔离用例。

**可观察结果：** 全量 Migration 成功；重复源事件和越域复合引用被数据库拒绝；SELECT/INSERT/UPDATE 受 RLS 约束，DELETE 被拒绝。

### M3：服务端权限、状态与审计

1. 在 operations 定义资格端口，由 identity 实现同社区 ACTIVE ROLE-001 检查；依赖保持单向，不从 operations 引用 identity 内部实现。
2. 实现 Case 查询和命令，状态/版本校验与更新事务原子；成功 AuditEvent 与写操作同事务提交。
3. 让 ROLE-001～004 的已认证 C05 写请求可到达 application 授权边界，ROLE-002/003/004 拒绝时经独立事务留下脱敏拒绝审计；ROLE-005/匿名按既有管理端边界阻止。
4. 对象未知/跨域写隐藏为 404，普通输入错误、状态/版本冲突不写拒绝事件；审计失败不得伪报成功。

**可观察结果：** HTTP 权限矩阵、201/200 幂等建案、状态转换、409 冲突、拒绝审计和审计失败回滚均符合 `BR-033`。

### M4：管理端队列与详情

1. 用事件详情入口建案/打开既有 Case；新增 ROLE-001 队列/详情、未分派或处理人筛选、源事件链接和处置审计时间线。
2. 实现认领、转派、关闭、重开交互；每个更新携带当前 `If-Match`，409 保留用户输入且不自动重试。
3. 提供 loading、empty、validation、permission、404、409、500 和 audit failure 状态；不显示源事件 context，不增加 Agent、批量或删除入口。

**可观察结果：** 使用 ROLE-001 能完成闭环并追溯原事件；ROLE-002/003/004 不显示 Case 菜单、队列或处置字段。

### M5：自动验证与人工验收

1. 完成 TEST-SM-011、TEST-OPS-006 和受影响回归，运行 `npm run verify`、`npm run check:openapi`、`npm run check:client`；记录各门禁真实结果和必要证据。
2. 使用管理端实际页面按 Spec 的角色、创建、冲突、失败和跨域场景验收；负责人进行功能/视觉验收。
3. 自动门禁与负责人验收分别记录；任一未完成时 Phase 7 和 B02 均保持打开。

**可观察结果：** AC-044 映射的自动与人工验收有可复核证据；无失败门禁被标为通过。

## 7. 编码就绪门禁

实施开始前须满足：

- C05 Child Spec 通过六维 Review 并标为 Coding Ready；相关稳定文档均为 Active。
- 七项 D1–D8 已确认；无未关闭业务 Blocking，V29 已在 `docs/00-index.md` 和 `docs/PLANS.md` 登记。
- 实施者已核实工作区并保护既有修改；本计划列出的路径与实际代码结构如有差异，先记录具体差异并按 Active 文档决定是否调整，不能临场改业务语义。
- 当前已满足。本计划创建后，工作应由负责人另行指派；本轮 Codex 不实施代码。

## 8. 变更传播规则

- 业务规则变化先改 PRD，再按 `product-doc-driven-design` 的 document map 传播到 Design、Domain、System、OpenAPI、Quality、Traceability；必要时重新 Review 和 Coding Readiness。
- API 以 OpenAPI 为唯一事实源，修改后重新生成 Client 并检查确定性。
- 数据结构只通过 V29 forward-only Migration 实施；不得编辑历史 Migration；Migration 冲突须在合并前调整未发布计划并更新索引。
- 进度变化更新本计划、C05 Child Spec、B02 Batch Spec、P016 路线图和 `docs/CURRENT.md`；只有达到交付条件的用户可见变化才更新 `CHANGELOG.md`。
- 完成验收后再归档计划与 Child Spec；实施未验收前不得关闭 Phase 7 或 B02。

## 9. 验证与人工验收方案

### 自动化

- OpenAPI：在仓库根运行 `npm run check:openapi`；预期 lint 成功。
- Client：运行 `npm run generate -w @property-agent/api-client`，再运行 `npm run check:client`；预期生成稳定且工作树无生成差异。
- Java：在仓库根运行 `./mvnw -f apps/server/pom.xml verify`；预期 TEST-SM-011、TEST-OPS-006 与既有适用测试全绿，Migration 空库及增量升级通过。
- Web：按 `apps/web/package.json` 中既有测试/typecheck/lint/build scripts 运行；预期新增 C05 页面用例和相关既有门禁通过。
- 最终：仓库根运行 `npm run verify`、`npm run check:openapi`、`npm run check:client`；以退出码和完整摘要记录结果。
- 本任务文档阶段未运行上述自动化或实现测试；它们全部属于后续实施责任。

### 负责人实际页面验收

1. 以 ROLE-001 打开审计事件详情，首次建案看到 OPEN 未分派 Case；重复创建打开同一 Case。
2. 在 Case 队列分别按状态、未分派和处理人筛选；由一名 ROLE-001 认领，另一名 ROLE-001 刷新后只能显式转派。
3. 关闭必须选择结论并填写有效原因；重开后原因要求再次满足，原处理人保留，既有审计时间线仍可查。
4. 模拟过期 If-Match，页面保留填写内容、提示冲突并要求刷新，不自动提交。
5. 以 ROLE-002/003/004 确认无 Case 读取入口；原审计读取权限保持；以 ROLE-005/匿名确认被既有管理端认证边界阻止。
6. 对未知/跨 Tenant 或 Community 的 Case、源事件和转派目标确认统一隐藏响应，不暴露是否存在。

负责人视觉验收在 `1440 × 900` 视口下截图复核，使用 `docs/design-system.md` §6.1 现有管理端 Token 与 `docs/coding-conventions.md` §4 的 scoped 样式规则，不在页面硬编码颜色或间距；自动化结果不代替人工验收。

## 10. 风险与恢复方式

| 风险 | 预防与恢复 |
|---|---|
| V29 复合候选键或外键与既有数据冲突 | 发布前验证唯一性；只新增 forward-only Migration。失败时停止发布并修复新迁移，不改 V23/V28，不启用 out-of-order。 |
| 唯一竞争导致重复创建审计 | 只有成功插入 Case 的事务写创建事件；唯一冲突路径读取现有 Case，不写第二条事件。 |
| SecurityFilterChain 提前 403 导致角色拒绝无审计 | 对 ROLE-001～004 只放行到 C05 application 授权；实际通过 SecurityFilterChain 的集成用例验证。 |
| 审计失败导致状态与审计不一致 | 成功事件与 Case 更新同事务；拒绝审计使用独立事务。故障测试后检查业务态与审计态。 |
| RLS 或复合 FK 越域 | 从可信会话构造范围；数据库复合引用和 FORCE RLS 双重约束；失败时保留隔离，不退化成仅应用过滤。 |
| operations/identity 模块依赖环 | operations.api 声明资格端口、identity 实现；Modulith 验证失败则调整接口归属，不引入反向内部依赖。 |
| 用户原因或源事件隐私泄露 | API 响应和 AuditEvent context 严格白名单；不复制源 context；500/501 code point、敏感字段断言失败即阻止验收。 |
| 应用回退时 Migration 已执行 | 备份后发布；应用回滚保留 V29 schema，不手工删除数据或 downgrade；按 Flyway failed migration 修复流程恢复。 |

## 11. 进度

- [x] 2026-10-03：D1–D8 获负责人确认，Active 文档传播和 C05 六维 Review/Coding Readiness 完成。
- [x] 2026-10-03：完成执行文件清单、实施顺序、自动与人工验收方案、风险恢复措施；V29 已登记。
- [x] 2026-10-03：M1 契约校验与生成 Client 完成（7 个 operation，生成确定性通过）。
- [x] 2026-10-03：M2 V29 完成（双域候选键、Case 表、复合外键、CHECK、FORCE RLS、队列索引、最小权限）。
- [x] 2026-10-03：M3 后端完成（领域/端口/资格实现/服务事务与审计/Controller/SecurityConfig 放行 ROLE-001～004 到应用层）。
- [x] 2026-10-03：M4 管理端完成（事件详情建案入口、Case 队列/详情、路由与 ROLE-001 导航）。
- [x] 2026-10-03：M5 自动验证完成（TEST-SM-011/TEST-OPS-006：集成 35、PostgreSQL 6、前端 12；全量门禁见 §14）。
- [x] 2026-10-03：负责人确认视觉验收通过并指示直接归档。功能验收未单独记录；按负责人指示关闭 Phase 7，B02 保持打开。
- [x] 2026-10-03：归档时登记独立实现 Review 遗留并暂缓；负责人随后指示修复，三项已修复并重跑门禁，见 §16。

## 12. 发现与意外

- 既有 `audit_event` V23 与 `internal_account` V4 只有单列 `id` 主键。D7 要求 Tenant/Community 复合引用，因此 V29 必须增加 `(tenant_id, community_id, id)` 候选键，再由 Case 复合外键引用。
- 既有 SecurityConfig 对审计读取开放 ROLE-001～004；若 C05 POST 仅在过滤器层要求 ROLE-001，其他已认证角色会提前 403，无法完成负责人确认的 SECURITY/REJECTED 审计。必须让这些请求到达 application 授权层。
- 重开保留 assignee，因此 Case 可以处于已分派 OPEN；这个状态允许转派但不能认领，已在 Domain、页面、API 和测试规则中明确。
- 用户确认的业务规则没有为 Case 引入 Agent 行为、额外消息通道或自动规则。
- 独立实现 Review 最初发现 PRD/Quality 对已认证角色的读拒绝审计要求与 Domain/Child Spec 及实现测试不一致；后续负责人确认收窄为“仅写拒绝审计”，并完成 Active 文档传播，详见 §16。

## 13. 决策日志

| 日期 | 决策 | 依据与影响 |
|---|---|---|
| 2026-10-03 | D1–D8 均按已确认的推荐方案实施。 | 负责人确认；规则已传播到七份 Active 产品/工程文档及 C05 Spec。 |
| 2026-10-03 | C05 使用 V29；新增双域候选键和 Case 复合引用，历史审计保持不可变。 | 既有 V23/V4 schema 与 D7 数据隔离要求。 |
| 2026-10-03 | C05 不接入 Agent、批量动作或物理删除。 | `FR-OPS-010`、`BR-033`、Coding Ready C05 Child Spec。 |
| 2026-10-03 | 负责人确认视觉验收通过并要求直接收口归档 C05。 | 按负责人指示关闭 Phase 7；实现 Review 遗留延期，B02 不整体关闭。 |

## 14. 结果与复盘

### 编码前规格阶段快照

- C05 Active 规则已完成传播；七个 API operation、V29 Schema 约束、服务事务、权限拒绝审计、页面行为和 AC-044 测试均可直接作为实施输入。
- Child Spec 六维 Review 和 Coding Readiness 通过，达到向编码智能体交接条件。
- 以上记录是本计划创建时的规格阶段快照；之后实施及验收状态见下节。

### 实施后的结果记录

2026-10-03，ZCode 完成 M1–M5：

- **交付**：V29 Migration；operations 领域/api/dto/repository/application/controller；Identity 资格端口实现；SecurityConfig 放行 ROLE-001～004 到应用层；管理端事件详情建案入口与 `/admin/audit-exceptions` 队列/详情；生成 Client。
- **自动验证**：`AuditExceptionCaseIntegrationTest` 35/35、`AuditExceptionCasePostgreSQLIntegrationTest` 6/6、前端 `audit-exception-cases.spec.ts` 12/12；OpenAPI 与 Client 确定性通过；后端全量 `clean verify` 见下。
- **引入并修复的既有回归**：V29 给 `audit_event` 新增复合唯一索引后，(a) 三个审计测试类的 `TRUNCATE TABLE audit_event` 被外键拒绝（71 Error），改为 `CASCADE`；(b) `AuditEventMapper` 的 `ON CONFLICT (id) DO NOTHING` 无法捕获新约束，破坏同 id 幂等重放（1 Failure），改为 `ON CONFLICT DO NOTHING`。受影响 7 个测试类 148/148 通过。
- **负责人验收**：负责人于 2026-10-03 确认视觉验收通过并指示直接归档；未单独记录功能验收。
- **归档状态**：Phase 7 按负责人指示关闭；B02 整体保持打开。
- **独立实现 Review**：归档时曾有两项 Major 遗留和一项错误优先级问题；三项均于 2026-10-03 修复并重跑门禁，详见 §16。归档时的历史结论不代表后续修复 Review 未通过。
- **证据**：`evidence/P016-B02-C05-evidence.md`。

**全量门禁：** 后端 `clean verify` 875/875，0 Failures/Errors/Skipped，BUILD SUCCESS，JAR 生成（834 基线 + C05 新增 41）。

## 15. 修订记录

- 2026-10-03：创建 C05 实施 ExecPlan；同步确认方案、Active 文档传播、V29 预留、实施文件、验证门槛与负责人验收要求。状态为 Active，等待另行指派编码。
- 2026-10-03：v0.2.0，M1–M5 实施与自动验证完成；修复 V29 复合唯一索引引发的既有 TRUNCATE 与审计幂等重放回归；等待负责人功能/视觉验收。
- 2026-10-03：v0.3.0，负责人确认视觉验收通过并指示直接归档；Phase 7 按指示关闭。记录独立实现 Review 遗留并延期，功能验收未单独记录；B02 保持打开。
- 2026-10-03：v0.4.0，按负责人“现在修”指示修复三条 Review 遗留（409 保留输入、读拒绝审计口径收窄、错误响应优先级），补回归测试并重跑门禁。
- 2026-10-04：v0.5.0，补完归档时搁置的隔离环境真实 HTTP 验证：JDK 17 启动真实 JAR 连一次性克隆库，C05 七个 operation 38 项场景全部通过，证据追加至 evidence 文件；隔离环境已清理，常驻演示库零写入。

## 16. 归档处置、Review 遗留修复与接口验证

负责人于 2026-10-03 明确确认 C05 视觉验收通过，并要求直接收口归档。本次按负责人指示将本计划与 Child Spec 移入完成目录并关闭 Phase 7；功能验收未单独确认。

**2026-10-03 后续（负责人指示“现在修”）：三条遗留已全部修复并重跑门禁，不再以延期状态保留。**

1. **已修复 — 409 后原因输入丢失（Major）。** `AuditExceptionCasesPage.vue` 拆出 `resetActionForm()` 并给 `openDetail` 增加 `preserveForm` 选项；冲突恢复路径改用 `openDetail(caseId, { preserveForm: true })`，只刷新详情、保留已填写的关闭/重开/转派输入。前端测试新增回归断言：冲突分支必须 `preserveForm: true`，表单重置只在 `!options.preserveForm` 时发生。
2. **已修复 — 读拒绝审计契约不一致（Major）。** 采纳“仅写拒绝审计”口径：收窄 PRD `BR-033`（v1.1.19）、Quality `TEST-SM-011/TEST-OPS-006`（v1.4.25）与 Domain `INV-019`（v1.1.10）措辞为“已认证 ROLE 的写拒绝”，明确 Case 读取被拒（403）不写 `AUDIT_EXCEPTION_MUTATION_REJECTED`。与 AC-044、Child Spec 及现有实现/测试一致，实现未改。
3. **已修复 — 错误响应优先级（次要）。** `close`/`reopen` 顺序调整为：加载(404) → 比较 If-Match 版本(409) → 校验结论/原因(400) → 状态边(409)，符合“所有命令先检查 If-Match”；新增两条集成用例覆盖“过期版本 + 非法请求体 → VERSION_CONFLICT”。

**验证（2026-10-03 重跑）：** 前端 C05 定向 12/12、typecheck/lint(0 error)/build 通过，全量 231/232（唯一失败为与本任务无关的 `OwnerImportResultPage` 旧 Token 断言）；后端 `AuditExceptionCaseIntegrationTest` 37/37、`AuditExceptionCasePostgreSQLIntegrationTest` 6/6；全量 `clean verify` **877/877，0 failure/error/skip**（875 基线 + 本次新增 2 条优先级边界用例）。

**2026-10-04 隔离环境真实 HTTP 验证（补完 M5 搁置项）：** 归档时搁置的接口验证已完成——`java` 指向 JDK 8 的问题以 `D:\JAVA\JDK_17`（OpenJDK 17.0.16）启动真实 JAR（877/877 产物，`mvnw package` 复核判定与 `cd943a7` 工作树一致）解决；数据库使用常驻演示库 `property_app` 的一次性克隆 `property_app_c05verify`（pg_dump/restore），进程经 `SPRING_DATASOURCE_URL`/`SPRING_FLYWAY_URL` 环境变量指向克隆库、端口 18080，未改任何代码或配置。C05 七个 operation 38 项场景全部符合 Active 契约与 `BR-033`：权限矩阵（匿名 401、ROLE-002/003/004 读 403 不写审计、写 403 各恰好一条脱敏拒绝审计、ROLE-005 业主会话 403）、建案 201/200 幂等与并发同 id 唯一创建审计、状态机（认领/无副作用重试/转派资格/双重 409 语义/关闭重开闭环）、If-Match 缺失 400 与过期 409 优先级、未知对象 404 隐藏、审计 reason 与 previousResolution 落库。隔离环境已清理（进程停止、克隆库 DROP、临时文件删除），常驻演示库零写入（核对 `audit_exception_case` 仍为既有 1 行）。完整矩阵与发现记录见 `evidence/P016-B02-C05-evidence.md` §2026-10-04。

**正式关闭结论（2026-10-04）：** 独立实现 Review 的三条遗留均已修复并有回归门禁记录；隔离环境真实 HTTP 38 项通过；复核未发现未解决的 Blocking/Major。按负责人确认，C05 子项正式关闭。负责人视觉验收已通过；功能页面验收未单独记录，此限制保留在归档中。B02 是独立批次状态，本结论不关闭 B02。
