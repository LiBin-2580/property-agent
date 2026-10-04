---
title: P016 B03 10.b 导入批次历史实施计划
plan_id: P016-B03-10B
status: Active
version: 0.3.0
owner: 李彬
reviewers:
  - 曾旭辉
created_at: 2026-10-03
last_updated: 2026-10-04
scope:
  - B03 Phase 2：导入历史列表、状态计数与管理端接线
  - 复用 ImportBatch 数据和现有导入向导，不改变导入状态机
out_of_scope:
  - B03 Phase 1 回归本身（作为本计划进入门槛）
  - B03 Phase 3/4 与 Deferred Candidate
  - Migration、数据留存策略、任务历史、文件或逐行错误展示
entry_gate: B03 Phase 1 回归完成；负责人另行明确授权 Phase 2 编码
---

# P016 B03 10.b 导入批次历史实施计划

## 1. 目标与最终结果

ROLE-001 在现有 Import Wizard 中查看当前可信 Tenant/Community 下仍保留的 ImportBatch 历史。列表按 `createdAt DESC, id DESC` 稳定分页；`total` 和六状态计数覆盖全部仍保留批次；响应仅含批准元数据，不暴露文件名、后台任务 ID、原文件或逐行错误。失败状态清楚显示为不可用，不伪造零值。

本计划只覆盖 P016 B03 Phase 2。Phase 2 未完成并经负责人验收前，不开始 Phase 3 的 10.c 工作。

## 2. 当前工作区状态

- 相关 Active 文档：PRD v1.1.21、Product Design v1.1.23、Domain Model v1.1.10、System Design v1.1.18、OpenAPI v1.1.29、Quality v1.4.27、Traceability v1.1.26。
- `listImportBatches` 契约、生成 Client 产物和 `TEST-IMP-003` 已存在；Client 于提交 `613e4d2` 按 OpenAPI 1.1.28 生成。当前 OpenAPI 1.1.29 未改变此 operation 的类型，获准实施时仍需从 Active 契约重生成并验证确定性；API/UI 服务端实现仍不存在。
- `ImportBatch` 持久化、单批详情、错误查询和通用导入向导已存在；单批 DTO 包含本列表禁止公开的 `fileName/taskId`。
- 负责人于 2026-10-04 通过当前 Child Spec/ExecPlan Review；Coding Readiness 无内容 Blocking。Phase 2 仍须完成 Phase 1 D 项回归并获得单独编码授权，本计划获批不等于编码授权。
- 本轮进入实施：Phase 1 D 项回归与分页 total 核验已于 2026-10-04 完成并留证（`evidence/P016-B03-phase1-regression-evidence.md`）；负责人同日下达 10.b 编码授权。10.b 新增测试与构建随实施阶段运行。

## 3. 工作范围与明确不包含内容

**包括：**

- 从 Active OpenAPI 生成并核对 `listImportBatches` Client。
- 在 `importjob` 增加专用白名单查询、分页和聚合 DTO。
- 在 `ImportWizardPage.vue` 接入历史列表、状态计数、loading/empty/error/permission 状态和重试。
- 增加后端隔离/权限/计数/分页测试与前端页面测试，映射到 `TEST-IMP-003`。

**不包括：**

- 导入文件、文件名、错误报告或逐行数据展示；WorkflowTask 历史；新筛选或自定义排序。
- 修改导入状态机、上传/重验/确认流程、保留期限或任何 Migration。
- B03 Phase 1 D 项回归、Phase 3/4、04.b/05.b/18/19.b。

## 4. 权威来源

- `tasks/P016-B03-10b-import-history.md`：本项业务语义与验收。
- `docs/02-v1-prd.md`：FR-ADM-012、AC-045。
- `docs/03-product-design.md`：PAGE-ADM-004、FLOW-002。
- `docs/04-domain-model.md`：ENTITY-IMP-001、STATE-IMP-001。
- `docs/05-system-design.md`：§11.2、§15.1、Tenant/Community 与 RLS 边界。
- `docs/06-api-contract.yaml`：`listImportBatches`、`ImportBatchHistoryPage`、白名单 DTO。
- `docs/08-quality-spec.md`：TEST-IMP-003。
- `docs/traceability-matrix.md`：FR-ADM-012 / AC-045 追踪行。
- `docs/plans/active/P016-admin-api-implementation-roadmap.md`：B03 Phase 1→2→3→4 顺序。
- 当前实现核对：`ImportController.java`、`ImportApplicationService.java`、`ImportJobRepository.java`、`ImportJobRepositoryImpl.java`、`ImportBatchMapper.java`、`ImportBatch.java`、`SecurityConfig.java`、`ImportWizardPage.vue`、`ImportIntegrationTest.java`、`SecurityIsolationIntegrationTest.java`。

## 5. 目标文件与模块

实施开始前再次核对主线差异，保留其他工作。预计修改：

- `docs/06-api-contract.yaml`：仅当 Review 发现契约问题时修改；本计划基线已固定排序、无 `sort` 参数。
- `packages/api-client/src/generated/types.gen.ts`、`sdk.gen.ts`、`index.ts`：由生成器产出，不手改。
- `apps/server/src/main/java/com/propertyagent/server/importjob/controller/ImportController.java`
- `apps/server/src/main/java/com/propertyagent/server/importjob/application/ImportApplicationService.java`
- `apps/server/src/main/java/com/propertyagent/server/importjob/repository/ImportJobRepository.java`
- `apps/server/src/main/java/com/propertyagent/server/importjob/repository/ImportJobRepositoryImpl.java`
- `apps/server/src/main/java/com/propertyagent/server/importjob/repository/ImportBatchMapper.java`
- 新增专用响应 DTO：`ImportBatchHistoryPage.java`、`ImportBatchHistoryItem.java`、`ImportBatchStatusCounts.java`，置于 `importjob/dto/`。
- `apps/server/src/main/java/com/propertyagent/server/config/SecurityConfig.java`：新增精确 `GET /api/v1/imports` ROLE-001 matcher，放在可能覆盖该路由的通用规则之前。
- `apps/server/src/test/java/com/propertyagent/server/importjob/ImportIntegrationTest.java` 与 `apps/server/src/test/java/com/propertyagent/server/security/SecurityIsolationIntegrationTest.java`。
- `apps/web/src/admin/imports/ImportWizardPage.vue`。
- 新增 `apps/web/src/__tests__/import-history.spec.ts`。
- 验收记录：本计划、10.b Child Spec、P016 Roadmap、`docs/CURRENT.md`；仅在对应进度实际改变时更新。

不修改 Database/Migration。若查询计划显示必须新增索引，先停下评估、更新计划并分配全局唯一 Migration 编号，不在本计划中临场添加。

## 6. 关键实现约束

- 列表与计数只用可信 Session 的 Tenant/Community；显式 Tenant/Community 条件与现有 FORCE RLS 双重保护。
- 使用专用 DTO/查询投影，不复用会带出 `fileName`、`objectKey`、`createdBy` 或 `taskId` 的 `ImportBatch`/单批详情映射。
- 状态计数必须包含 `UPLOADED`、`VALIDATING`、`INVALID`、`READY`、`CONFIRMED`、`FAILED` 六项，即使值为 0；`total` 与计数不受分页影响。
- `items`、`total`、`statusCounts` 必须来自同一个数据库读快照。若采用多条 SQL，在一个短只读事务中使用经集成测试验证的同快照隔离；若使用单条 SQL，证明计数与页面来自同一语句快照。
- 固定顺序 `createdAt DESC, id DESC`，默认 limit=20，最大 100；仅接受契约定义的 offset/limit，不采纳客户端 sort 或 Tenant/Community 参数。
- **安全规则：** 目前 `SecurityConfig` 对批次详情 GET 通配路径允许 ROLE-001/002/003。新集合路由必须有精确 ROLE-001 matcher；不得仅依赖 OpenAPI `x-roles` 或 Repository 过滤。实际集成测试覆盖 ROLE-002/003/004 均为 403，匿名 401。
- 失败按 Problem Details 返回；前端显示不可用/重试，不将异常映射为零计数。

## 7. 里程碑与实施顺序

### M0：Review / Coding Readiness 门禁

- [x] 负责人于 2026-10-04 通过 10.b Child Spec 与本 ExecPlan Review。
- [x] 按 `.agents/skills/product-doc-driven-design/references/coding-readiness.md` 对照 Active 文档、Quality/Traceability 和实现差异；无需求、权限、契约、数据或验收 Blocking。
- [x] B03 Phase 1 D 项回归全部完成（2026-10-04，定向三测试类 28/28 通过，证据 `evidence/P016-B03-phase1-regression-evidence.md`）。
- [x] 负责人另行明确授权编码（2026-10-04，仅限 10.b；10.c、Deferred 项与其他批次不在授权内）。

### M1：OpenAPI Client

- 从 Active OpenAPI 1.1.29 核对并生成 Client；已有操作签名来自 1.1.28，实施时核对生成结果及差异，确保确定性，不手改产物。
- 核对操作签名只有 offset/limit，返回类型含 `total`、六状态 `statusCounts` 与白名单 `items`。
- 连续生成并比较生成文件 SHA-256，确认结果确定；不得手改生成产物。

### M2：Backend 查询与权限

- 在 `importjob` 增加专用页查询和状态聚合；按项目既有查询约定实现 Tenant/Community 显式过滤及同快照读取。
- 新增专用白名单响应 DTO；不要调用 WorkflowTask 查询，也不要复用泄露文件/任务字段的单批 assembler。
- 在 `SecurityConfig` 明确限制集合 GET 为 ROLE-001，并确保 matcher 顺序正确。
- 扩充 `ImportIntegrationTest` 与 `SecurityIsolationIntegrationTest`，覆盖数据与权限边界。

### M3：Import Wizard

- 生成 Client 接入历史列表与计数，列表按契约顺序显示；显示批次状态、行数、既有汇总与时间。
- 覆盖首次加载、空数据、失败/重试、权限拒绝和刷新；查询失败不展示 0，且不破坏当前批次上传、错误报告和确认步骤。
- 新增 `import-history.spec.ts` 测页面状态和 API 入参/响应映射。

### M4：综合验证与 Phase 收口

- 完成 TEST-IMP-003 相关后端与前端测试、TypeScript typecheck/lint/build、OpenAPI lint、Client 确定性检查。
- 执行根目录 `npm run verify` 全量门禁；命令仅在获准编码后的执行阶段运行，本次准备阶段不运行。
- 负责人在隔离环境验收页面可观察行为后，更新 Spec 和 Roadmap；Phase 2 完成后方可放行 Phase 3。

## 8. 编码或实施就绪门禁

- 稳定文档均为 Active，版本号与本计划 §4 一致；Traceability 的 FR-ADM-012/AC-045/TEST-IMP-003 行有效。
- 负责人已通过任务 Spec 与本计划 Review；Coding Readiness 无内容 Blocking。Coding Ready 已达成。
- **实施授权（2026-10-04 已获）：** 实施授权独立于 Coding Ready；Phase 1 回归与分页 total 核验完成后，负责人已明确授权 10.b Phase 2 编码（仅限 10.b）。
- B03 Phase 1 D 项回归完成（2026-10-04，28/28 通过，见 `evidence/P016-B03-phase1-regression-evidence.md`）。
- 10.b 验收覆盖同快照、排序并列键、全量六状态计数、跨页总数、ROLE/Tenant/Community 隔离、字段白名单及 UI 失败/空状态（随实施验收）。

## 9. 变更传播规则

- 产品语义只以 Active PRD/Product Design/Domain/System 文档为准；API 字段只以 OpenAPI 为准；本计划不复制新产品定义。
- Quality/Traceability 已覆盖 `TEST-IMP-003`，不得另造 TEST 编号。若实现 Review 发现覆盖遗漏，先更新 Quality/Traceability 并通过 Review。
- Client 按 OpenAPI 生成；数据库若需要新索引，先更改本计划并完成 Migration 编号登记。
- 实施状态变化时同步本计划、10.b Child Spec、P016 Roadmap 与 `docs/CURRENT.md`；仅交付给用户的可见变化进入 CHANGELOG。

## 10. 验证与人工验收方案

- 契约与生成：`npm run check:openapi`、`npm run generate:client`、生成结果连续两次 SHA-256 一致、`npm run check:client`。
- 后端：在 `apps/server` 使用 `./mvnw`（Windows 为 `./mvnw.cmd`）定向运行 `ImportIntegrationTest`、`SecurityIsolationIntegrationTest`；最终 `npm run verify`。
- 前端：`npm run test:web -- src/__tests__/import-history.spec.ts`、`npm run typecheck:web`、`npm run lint:web`、`npm run build:web`。
- 自动验收必须证明：六状态全量计数与 total 正确；offset/limit 不改变总数/状态计数；createdAt 相同时以 id 倒序；另一 Tenant/Community 记录绝不出现；ROLE-002/003/004 均 403；响应及 UI DOM 不含 `fileName/taskId/objectKey/ImportError`；查询失败显示 unavailable/重试而非 0。
- 人工验收使用虚构隔离数据检查最近批次、全部状态计数、翻页、空态、失败/重试及原上传/确认流程保持可用；不得写入常驻演示库。
- 所有命令结果应附真实退出码和摘要；未执行不得记通过。

## 11. 风险与恢复方式

- **权限回归：** 新 GET 可能意外落入宽泛读取角色 matcher。精确 matcher 与多角色集成测试先于 UI 接线；若 403 边界失败，停止并修正，不以隐藏按钮代替服务端拒绝。
- **隐私泄露：** 复用单批 DTO 会暴露 fileName/taskId。专用投影白名单，测试序列化响应字段。
- **计数与页面竞态：** 多条查询若不在同一快照会出现自相矛盾。采用同一语句或短只读一致性事务，增加并发写入专项。
- **排序性能：** 当前 `idx_import_batch_tenant_created` 未明确包含 community/id。先以代码约定和代表性测试数据核验；若必须迁移，停下走编号评审。
- **恢复：** 此功能只读且无 Migration。回退时移除页面调用与只读 endpoint/mapper，保留 Active 契约仅在重新 Review 后处理；不得改动已有 ImportBatch。

## 12. 进度

- [x] 2026-10-03：只读核对 Active 文档、现有 Controller/Service/Mapper/Entity、SecurityConfig、页面和测试位置；未运行测试。
- [x] 2026-10-04：负责人通过本 Child Spec 与本 ExecPlan；Coding Readiness 无内容 Blocking。
- [x] B03 Phase 1 D 项回归完成（2026-10-04，定向 `PropertyLedgerIntegrationTest` 6/6、`ImportIntegrationTest` 7/7、`SecurityIsolationIntegrationTest` 15/15；证据 `evidence/P016-B03-phase1-regression-evidence.md`）。
- [x] 负责人另行明确授权 Phase 2 编码（2026-10-04，仅限 10.b）。
- [ ] M1–M4 实施、验证及负责人验收。

## 13. 发现与意外

- 现有 `ImportBatch` 包含 fileName/objectKey 等敏感字段，当前单批查询还会查询并回传 taskId；历史列表必须使用独立白名单投影。
- `SecurityConfig` 的 GET 批次详情路径允许 ROLE-001/002/003；新集合路由必须显式限 ROLE-001。
- 当前 Active OpenAPI 已固定排序，不接受通用 sort 参数。
- Repository 当前有 `idx_import_batch_tenant_created`；未由此推导 Migration 授权。

## 14. 决策日志

- 2026-10-03：仅复用现有 ImportBatch 与六状态；不新增历史留存策略、文件/任务展示或筛选。依据：FR-ADM-012、AC-045。
- 2026-10-03：明确 `GET /api/v1/imports` 独立 ROLE-001 matcher 与角色拒绝测试。依据：当前 SecurityConfig 现状和 Active `x-roles`。
- 2026-10-03：不预占 Migration；若测得查询需要新索引，单独更新计划并先登记编号。

## 15. 结果与复盘

实施进行中（M1–M4）。Phase 1 回归与分页 total 核验已完成并留证；10.b 的 API/页面交付以 M4 综合验证与负责人验收为准，在此之前不得表述为已交付。

## 16. 修订记录

- 2026-10-03：建立 Review 状态 ExecPlan，Phase 2 实施待负责人 Review、Phase 1 回归与明确编码授权。
- 2026-10-04：负责人通过 Spec/ExecPlan Review，Coding Ready；Phase 1 回归和单独编码授权保留为实施门槛，计划转 Active v0.2.0。
- 2026-10-04：Phase 1 D 项回归完成——定向三测试类 28/28 通过（PropertyLedger 6、Import 7、SecurityIsolation 15），JDK 17 进程级环境 + Testcontainers 一次性库，常驻演示库零写入；未改任何代码/契约/测试。Phase 2 编码授权仍未获得（v0.2.1）。
- 2026-10-04：分页 total 缺口以临时探针隔离核验通过（3/3，total 全量语义、探针即删）；负责人同日授权 10.b Phase 2 编码（仅限 10.b），进入 M1–M4 实施（v0.3.0）。
