# 27.c 实施、自动化与独立 Review

日期：2026-10-16（实施阶段）；2026-10-18 完成负责人验收与 Git 交付。基线 `origin/main 87d4a33`（PR #69 已合并），独立分支 `codex/p016-b05-27c-manual-collection-task`，启动工作区干净。实施阶段授权终点为编码完成、自动化通过、独立 Review PASS，待负责人最终验收；当时不 Commit、Push、PR、Merge，不关闭 Phase 5，不启动 27.d。

**最终结论：编码、自动化与独立 Review 完成；负责人 2026-10-18 功能/视觉验收 PASS；PR #70 已合并至 main（merge `29f1955`）。独立设计/规格 Review 与独立实现 Review 均 PASS，Blocking/Major=0。**

## Readiness 与实现

[设计与 Spec Review](design-review.md) PASS，Blocking/Major=0；Planner Coding Readiness 通过。负责人 2026-10-16 确认 27.c 规则（仅 ROLE-003、以已逾期欠费账单为对象、来源 MANUAL、已有有效任务 409、有未关闭争议则初始 PAUSED(DISPUTE)），此前 Active 文档未授权人工创建，属真实业务决策而非实现细节。

- 新增 `POST /api/v1/collection-tasks`，精确 ROLE-003 写权限（SecurityConfig + Service 双重校验）；显式事务双域上下文。
- 账单资格：状态未缴/部分缴费（口径由 billing 读端口 `findBillForCollection` 决定，collection 不重复维护状态常量）、未缴余额大于零、到期日早于上海当日、有主要缴费责任人。不存在或跨域 404 NOT_FOUND；状态不可催缴 409 BILL_NOT_COLLECTIBLE；已有 ACTIVE/PAUSED 任务 409 STATE_CONFLICT。正常路径单次账单读取，仅被拒时补查以区分 404 与 409。
- 初始状态按房屋争议自动决定（未关闭争议 → PAUSED + DISPUTE + pausedAt；否则 ACTIVE），`currentStage=0`、`version=1`，不发送提醒、不生成草稿、不触发审批。
- 去重与并发：`findActiveByBillId` 预检 + `uq_collection_task_active` 部分唯一索引兜底（重复插入按 409），与每日扫描/争议/跳过共用 `CollectionUnitLockService` 房屋事务锁。
- 幂等：`Idempotency-Key` 必填（≤64），同键同载荷重放首次结果、同键异载荷 409、处理中 409（同步事务下不可达，仅防御保留）；幂等记录与业务同事务，失败整体回滚。
- 审计：`COLLECTION_TASK_CREATED` 与任务创建同事务原子提交，context 仅 billId 与 source=MANUAL，无业主个人信息。
- Migration V32 增加 `collection_task.source`（默认 SCAN、CHECK SCAN/MANUAL），既有行回填 SCAN，不改状态机/唯一索引/RLS。
- 契约：新增 `createCollectionTask`、`CollectionTaskCreateRequest`、`CollectionTaskSource`，`CollectionTaskResponse` 增可选 `source`；Client 重新生成。
- Vue：面板标题处“新建催缴任务”页面级入口（仅 ROLE-003），弹窗默认列出可催缴账单（按房屋筛选、分页）供选择并支持“重新选择账单”；欠费清单同时保留逐行“建催缴任务”快捷入口（预选该行账单）。提交禁用重复点击、按账单稳定幂等键，成功提示并刷新列表/详情，冲突提示并刷新；列表与详情展示任务来源。

## 实际修改文件

以下均相对仓库根目录；本地 `tasks/P016-B05-27c-manual-collection-task.md` 为被忽略的实施清单，不更改其跟踪规则。

| 范围 | 文件 |
|---|---|
| Java 领域/接口 | `apps/server/src/main/java/com/propertyagent/server/collection/domain/CollectionTask.java`；`collection/api/CollectionTaskService.java`；`collection/dto/CollectionDtos.java` |
| Java 业务/仓库 | `collection/application/CollectionTaskCreationService.java`（新增）、`collection/application/CollectionTaskApplicationService.java`、`collection/application/CollectionDailyScanServiceImpl.java`；`collection/repository/CollectionIdempotencyRepository.java`（新增）、`CollectionTaskSearchRepository.java` |
| Java 路由/权限 | `collection/controller/CollectionTaskController.java`；`config/SecurityConfig.java` |
| billing 读端口 | `billing/api/CollectionBillingQueryService.java`、`billing/application/CollectionBillingQueryServiceImpl.java`（记录改名 `BillInfo`、新增不限状态 `findBill`） |
| Migration | `apps/server/src/main/resources/db/migration/V32__collection_task_source.sql`（新增） |
| Java 测试 | `apps/server/src/test/java/com/propertyagent/server/collection/CollectionIntegrationTest.java`、`CollectionSecurityIntegrationTest.java`；`db/MigrationTest.java` |
| Vue/行为测试 | `apps/web/src/admin/collection/CollectionTasksPage.vue`、`collectionPermissions.ts`、`CollectionTaskCreateDialog.vue`（新增）、`collectionPermissions.spec.ts`；`apps/web/src/__tests__/collection-task-create-safety.spec.ts`（新增）；`e2e/collection-task-create.spec.ts`（新增） |
| 契约/生成 | `docs/06-api-contract.yaml`；`packages/api-client/src/generated/sdk.gen.ts`、`types.gen.ts`、`index.ts` |
| 依据/进度/验收 | `docs/02-v1-prd.md`、`03-product-design.md`、`04-domain-model.md`、`08-quality-spec.md`、`traceability-matrix.md`、`improvements.md`（IMP-008）、`CURRENT.md`、`plans/completed/P016-admin-api-implementation-roadmap.md`；本目录设计/实施 Review 与验收清单 |

## 独立实现 Review 与修复

独立 reviewer 子智能体审查真实 diff，结论 **Changes Required（Blocking 0 / Major 1 / Minor 7）**，已全部处置：

- **Major（已关闭）**：`ArrearsItemResponse.collectionStatus/disputeStatus` 在真实后端恒为 `null`（M6 遗留未接线），原设计据其隐藏入口/提示争议在真实产品中不会出现，且被 E2E mock 掩盖。采纳“不依赖该字段”方案：入口仅按 ROLE-003，重复任务以后端 409 为唯一判定；弹窗改为无条件规则说明；同步修订 Product Design 文案、删除依赖 mock 的 E2E 用例并新增 409 重复提交用例。
- **Minor（已修）**：冗余双读改为乐观单查询；弹窗每次打开重置幂等键与错误；质量规范删除不可达分支与未覆盖交错测试的过头声明并补锁调用断言；任务 Spec 修正 404/409 措辞与幂等键作用域说明；E2E 增加“仅一次 201”计数断言。
- **Minor（未采纳，理由已核）**：幂等键按操作人二次作用域与 `BillingApplicationService` 既有模式一致（reviewer 已撤回原判）；创建响应带 billNo 属信息更多、GET 详情缺 billNo 为既有缺口；`CollectionTaskResponse.version` 契约类型偏差与 `CollectionDtos.CollectionTaskDetail` 死代码为既有问题，登记 `docs/improvements.md` IMP-008，不在本轮扩大范围。

## 验收期反馈处置（2026-10-16）

负责人首次页面验收时遇到“创建催缴任务失败”（无具体原因）与“找不到前端入口”，两项均已处置：

- **入口不可见**：原实现只在「欠费清单」标签页行内提供操作，默认的「催缴任务」标签页看不到。已补面板标题处“新建催缴任务”页面级入口（弹窗内按房屋筛选/分页选择可催缴账单、支持重新选择），保留行内快捷入口；Product Design 与验收清单同步。
- **失败原因被吞**：原实现直接回退为兜底文案，无法区分“环境未就绪”与“业务拒绝”。已改为非 Problem Details 响应也展示 HTTP 状态（如“创建催缴任务失败（HTTP 405）”），并优先展示服务端 `code`/`detail`；E2E 新增该场景用例。
- **根因定位（环境，非代码）**：只读核查演示库 `flyway_schema_history` 停在 **V31**、`collection_task.source` 列不存在，说明当时运行的 Java 进程仍是旧版本，`POST /api/v1/collection-tasks` 未注册 → 405 → 前端仅剩兜底文案。**重启后端由 Flyway 应用 V32 后即可正常创建**；此结论不改动业务代码，也不放宽任何门禁。

差量复审结论：**PASS（Blocking 0 / Major 0 / Minor 4 条非阻塞卫生项，已同步处置）。**

## 自动化证据

所有数据库测试使用 PostgreSQL 18.4 Testcontainers 隔离库，非 H2、非演示库；报告逐类核对失败/错误/跳过为 0。重复定向执行不累计成额外测试数。

| 检查 | 实际命令/结果 |
|---|---|
| 催缴集成与安全（含 27.c 新用例与修复后回归） | `apps/server`，JDK17；`./mvnw.cmd -o -Dtest=CollectionIntegrationTest,CollectionSecurityIntegrationTest test`，退出 0，**70+18=88/88**（含 27.c 集成 5 例、安全 3 例） |
| 催缴/账单/模块/迁移定向回归 | `./mvnw.cmd -o -Dtest=CollectionIntegrationTest,CollectionSecurityIntegrationTest,ModulithStructureTest,BillingIntegrationTest,BillingSecurityIntegrationTest,BillingArrearsStatsIntegrationTest,BillingChargeStandardIntegrationTest,MigrationTest test`，退出 0，**150/150**；MigrationTest 12/12，`Successfully applied 36 migrations` |
| Java 全量（完整 verify） | `npm run verify` 内 `mvnw verify`，退出 0，**Tests run: 1066, Failures: 0, Errors: 0, Skipped: 0**，BUILD SUCCESS（10:57） |
| Web 单测/静态/构建 | `npm run verify` 内 vitest / vue-tsc / ESLint / vite build，均通过；Web **51 文件 357/357**、小程序 38 通过/4 项既有跳过；催缴定向 `collectionPermissions`、`collectionFilters`、`collectionReminders`、`collection-task-create-safety` 共 24/24；ESLint 0 error、16 条既有其他页面 warning |
| 真实 Vue 页面功能交互 | `npx playwright test e2e/collection-task-create.spec.ts`，退出 0，**6/6**（页面级入口选单创建、欠费清单行内入口、创建成功与刷新、409 冲突且仅一次 201、服务失败保留弹窗并复用幂等键重试、经理无入口）。合成 API，只证明页面与生成 Client 交互，不代替数据库或人工视觉验收 |
| 契约 | `npm run check:openapi` 通过（64 条既有 warning）；`check:client` 在暂存已确认生成文件后通过（未提交的预期差异不能用干净 HEAD 的 diff 判定失败） |
| Python | `uv run ruff check .`、`uv run mypy src`、`uv run pytest` 均退出 0（ruff 无问题、mypy 52 文件无问题、pytest **130/130**） |
| 安全扫描 | `npm run verify:security`（本地 `temp/P016-B05-27c/bin/` 临时安装 osv-scanner v2.5.0 与 gitleaks v8.30.1，未新增生产依赖、未放宽规则），退出 0：osv-scanner 790 包无新增漏洞（仅 ADR-017 限时例外）；gitleaks 492 commits 无泄漏 |
| 差异检查 | `git diff --check` 无空白错误 |

**完整门禁结果**：第二轮 `npm run verify` 退出 0，输出 `ALL CHECKS PASSED（全部检查通过）`。

**失败与恢复（如实记录）**：首轮完整 verify 在 Java 全量通过后，Python ruff 步骤以 Windows 退出码 `3221225794`（0xC0000142，DLL 初始化失败）中断，属瞬时环境故障；单独复跑 ruff/mypy/pytest 全部通过，随后重跑完整 verify 取得干净结果。另首轮定向测试曾出现 1 次测试自身缺陷（`@MockitoSpyBean` 存根未重置导致重试断言失败）与 1 次断言错误（Tenant A 种子房屋存在 OPEN 争议，初态应为 PAUSED），均已修正后通过。补齐页面级入口后重跑完整 verify 时，前端 `vite build` 曾以 `Error: UNKNOWN: unknown error, open 'apps/web/src/components.d.ts'` 失败（Windows 上 unplugin 写 `components.d.ts` 的既有偶发问题，14.d 有同类记录），单独复跑 `build:web` 退出 0，再次完整 verify 通过。验收反馈修复后的一轮完整 verify 中，knowledge 模块既有 flaky `DocumentImportParserProcessTest.timeoutForceTerminatesChildAndCleansPrivateFiles`（子进程退出后专用临时目录清理，与本改动无关）失败 1 例，单独复跑该类 4/4 通过，随后重跑完整 verify 取得干净结果。交付阶段首轮完整 verify 因 Docker 引擎未启动导致 Testcontainers 全部跳过并报错，启动 Docker Desktop 后重跑通过；首轮远端 CI 的 knowledge 导入用例因 MinIO 对象 PUT `IOException` 失败 1 例，本地复跑该类 11/11 通过、CI 重跑全绿。

日志保存在 `temp/P016-B05-27c/`，Java 原始 XML 为 `apps/server/target/surefire-reports/`。

## 负责人验收（2026-10-18）

项目负责人确认 27.c 功能验收 PASS、视觉验收 PASS，最终结论为通过并允许进入 Git 交付阶段；记录见 [验收清单](page-acceptance-checklist.md)。该结论是独立于自动化测试与独立 Review 的人工证据；负责人未提供逐项观察明细，未虚构逐项结果。

## Git 交付与远端 CI（2026-10-18）

- 合并前重新执行完整门禁：`npm run verify` 退出 0（Java 1066/1066、Web 51 文件 357/357、小程序 38 通过/4 项既有跳过、Python 130/130、36 个迁移应用至 V32、OpenAPI 与 Client 一致性通过）；`npm run verify:security` 退出 0（osv-scanner 790 包无新增漏洞、仅 ADR-017 限时例外；gitleaks 492 commits 无泄漏）；27.c Playwright E2E 7/7；`git diff --check` 无空白错误。
- 功能提交 `23f20df`，PR [#70](https://github.com/LiBin-2580/property-agent/pull/70) 已合并至 main（merge `29f1955`，2026-10-18）。远端 CI 首轮统一验证失败 1 例（`KnowledgeDocumentImportIntegrationTest.expiredCredentialReclaimUsesANewObjectKey`，MinIO 对象 PUT `IOException` 后 `UncategorizedSQLException`，与 27.c 无关）；本地复跑该类 11/11 通过，重跑 CI 后统一验证 12m38s SUCCESS、安全扫描 23s SUCCESS。
- 27.c 子项关闭，B05 Phase 5 正式关闭；B05 Batch 未整体完成，Phase 6 的 27.d 未启动。

## 限制与未验证项

- Git 交付已完成：功能提交 `23f20df`、PR #70、merge `29f1955`，远端 CI 双绿。
- 负责人页面功能/视觉验收已完成（2026-10-18 PASS，见 [验收清单](page-acceptance-checklist.md)）。
- V32 为增量 Migration，首次启动由 Flyway 自动应用并把既有任务回填 `SCAN`；验收前须确认目标库可接受该迁移。
- 欠费清单 `collectionStatus/disputeStatus` 未接线，页面不据此隐藏入口；接线属独立任务（IMP-008）。
