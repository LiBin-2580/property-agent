# 任务级 Batch Spec：P016-B03 社区台账、联系人与 Excel 导入
> 状态：已完成（批次关闭：10.b/10.c/04.b 已交付并验收；05.b/18/19.b Deferred、不计交付、Spec 留根目录）| 2026-10-07

## 目标与依据

- **目标：** 按 P016 顺序核实社区/房屋、联系人和通用 Excel 导入的现状；推进已由负责人采纳的导入历史与固定模板映射预检，并如实记录 04.b/05.b/18/19.b Deferred。各新增能力按 Phase 和 Coding Readiness 门禁推进。
- **输入与核查日期：** P015 v1.2.3、P016 v0.9.25、PRD v1.1.21、Product Design v1.1.23、Domain Model v1.1.10、System Design v1.1.18、OpenAPI v1.1.29、Quality Spec v1.4.27、Traceability Matrix v1.1.26；静态核对日期为 2026-10-04。B03 `listImportBatches`/`previewImportMapping` Client 已由提交 `613e4d2` 按 OpenAPI 1.1.28 生成；本轮未改 Client、测试或业务代码。
- **范围：** `04.a D`、`04.b B`、`05.a D`、`05.b B`、`10.a D`、`10.b B`、`10.c B`、`18 C`、`19.a D`、`19.b C`，Phase 次序及行内顺序严格沿用 P016 §4 Batch B03。
- **Out of Scope：** 重做既有台账 CRUD 或通用 Import Wizard；新增联系人专属导入；实现 Deferred 的入住/分类、联系人运营字段/统计和导出；改变 `STATE-IMP-001`、整批导入事务、Tenant/Community 隔离、Binding/OwnerAccount 不变量；实现 B04/B05 跨域能力。**Spec 编写与首次 Review 阶段的历史边界：** 当时不做 Java/Vue 实现、Client 生成、Migration 或自动测试；之后 10.b 与 10.c 分别获得负责人实施授权并已完成，当前剩余 Deferred 项仍未授权。

## Candidate 对应及就绪

| 子 Candidate | P015 分类 | P015 结论 | Gap Ready | 当前契约、Client、Backend、Frontend、Test 静态事实 | Design Ready | Coding Ready | 结论与 Blocker |
|---|---|---|---|---|---|---|---|
| `04.a` 社区/楼栋/房屋总数 | D | Ready | 不适用 | `getCommunity`、`listBuildings`、`listUnits` 和 Java `PropertyLedgerController`/`PropertyLedgerApplicationService` 已存在；`CommunityLedgerPage.vue` 使用现有读取。 | 既有 | 不适用，Phase 1 回归 | 不建新 API；核验分页总数取服务端 total，不以当前页长度冒充总量。 |
| `04.b` 楼栋/户型分类、入住率、最近更新 | B | Not Ready | 是（缺口可继续定义） | 实施后现状（2026-10-07）：台账三表 `updated_at` 由应用层显式维护（导入 upsert 实际变化时刷新、无自动触发器、无模块外写路径）；**三个手工 update 方法已按批准语义改造**——community/building 同值跳过写入，unit 同值以仅含 id+version 的干净实体保留版本条件 UPDATE 与 409，no-op 响应携带库内新版本；`updatedAt` 零其他消费者/零既有契约暴露/零既有测试断言。 | **是（2026-10-05：方案批准 + Spec Review 通过 + no-op/乐观锁规则短复核）** | **已完成并经隔离环境验收（2026-10-07：HTTP 验证 + 负责人页面确认，TEST-UAT-004 完整通过）** | 窄范围方案已批准（D1~D6）并传播 FR-ADM-013/AC-052 v1.1.29、Product Design v1.1.30；契约已于 2026-10-07 经负责人确认并冻结进 OpenAPI；入住率/分类统计维持 Deferred；04.b 不计交付直至隔离环境验收通过。 |
| `05.a` 联系人列表与房屋关联 | D | Ready | 不适用 | `listOwnerContacts`、CRUD、绑定 APIs/Client/Backend 与 `OwnerContactPage.vue`、`ContactList.vue` 已存在。 | 既有 | 不适用，Phase 1 回归 | 不重复建设；回归角色字段裁剪与当前页统计语义。 |
| `05.b` 关系类型/紧急程度/新增/完整率 | B | Not Ready | 是（缺口可继续定义） | 现有联系人 DTO/实体含联系人与房屋关联、版本；未见关系类型、紧急程度、创建/更新时间或完整率聚合；页面明确显示接口缺字段。 | Deferred | 不实施 | 负责人采纳保守建议：当前无确认的运营用途，不增加联系人关系/紧急程度/完整率字段；以后出现明确业务目的再重开。 |
| `10.a` 模板、上传、逐行校验、错误、确认 | D | Ready | 不适用 | 模板/上传/批次详情/错误/报告/重验/确认 operation、Java Controller/Application Service、ImportBatch/Error、通用向导和导入集成测试存在。 | 既有 | 不适用，Phase 1 回归 | 复用通用向导和当前整批写入；不得新建联系人专用导入或重做既有流程。 |
| `10.b` 历史批次列表与累计指标 | B | Not Ready | 是（缺口可继续定义） | `listImportBatches`、ROLE-001 精确权限、白名单查询/全量计数及 Import Wizard 历史面板已实施；Java 全量 882/882、前端 8/8 等验证完成，负责人隔离环境功能/视觉验收通过并归档。 | 是 | **已完成** | 只读 ROLE-001 元数据和六种现有状态的全量计数；不返回文件名、任务 ID、文件/逐行个人数据；沿用现有记录存续，不新增保留策略。 |
| `10.c` 字段映射结果/预览 | B | Not Ready | 是（缺口可继续定义） | 固定模板服务端预检、正式上传前重复校验、前端预检门禁与固定 8 列映射均已实施；自动验证及负责人隔离环境功能/视觉验收于 2026-10-04 完成，Spec/ExecPlan 已归档（证据 `evidence/P016-B03-10c-evidence.md`）。 | 是 | **已完成并验收** | 仅接受固定 `v1` 模板（8 个精确列头/顺序及 I1 版本格）；不回传数据行、不做持久存储或业务副作用，容器请求缓冲须在响应结束后清理；正式上传在对象存储/建批次前再次校验模板结构。 |
| `18` 小区台账导出 | C | Not Ready | 是（缺口可继续定义） | 现有台账查询 API/Client 存在；无导出 operation、服务端导出实现或页面接线。 | Deferred | 不实施 | 负责人决定暂不纳入 V1：PRD FR-ADM-003/004 无导出授权或明确用例；Deferred，不计交付。 |
| `19.a` 联系人批量导入 | D | Ready | 不适用 | 联系人行已由现有通用 Import Wizard 模板、校验和整批确认覆盖；无独立联系人导入入口。 | 既有 | 不适用，Phase 1 回归 | 只回归通用导入覆盖和现有约束；不增加第二条导入链路。 |
| `19.b` 联系人批量导出 | C | Not Ready | 是（缺口可继续定义） | 联系人查询存在；无导出 operation、服务端实现或 UI 接线。 | Deferred | 不实施 | 负责人决定暂不纳入 V1：PRD FR-ADM-005 无导出授权或明确用例；Deferred，不计交付。 |

> P015 的 `Ready/Not Ready` 是当前缺口分类结论；`Gap Ready=是` 只表示可继续定义缺口，不代表 P015 已放行、产品授权或 Coding Ready。D 项沿用既有 Ready 基线，不新建实施任务。

## Phase 与放行条件

| Phase（P016 原顺序） | 子项及行内顺序 | Spec / 范围 | 前置依赖 | 放行门槛 |
|---|---|---|---|---|
| 1 既有台账与导入基线（W1） | `04.a/05.a/10.a/19.a D` | 按既有 APIs、权限、绑定不变量、通用 Import Wizard 和 AC-001/AC-028 回归；不新增 operation。 | 既有 D 能力；C05 已于 2026-10-03 提交实施（`236d356`），不是 B03 的业务依赖；开工时以当时主线为基线并检查共享 OpenAPI 文件冲突。 | **已达成（2026-10-04）**：定向回归 28/28 通过（PropertyLedger 6、Import 7、SecurityIsolation 15，JDK 17 + Testcontainers 一次性库），证据 `evidence/P016-B03-phase1-regression-evidence.md`；台账/联系人列表分页 total 无直接断言的既有缺口如实记录。 |
| 2 普通历史查询（W2） | `10.b` | [10.b Child Spec](completed/P016-B03-10b-import-history.md)；[10.b ExecPlan](../docs/plans/completed/P016-B03-10b-import-history.md) | Coding Ready、Phase 1 回归及负责人单独编码授权均已满足；使用 ImportBatch，不把 WorkflowTask 当历史。 | 10.b 实施、自动验证及负责人隔离环境功能/视觉验收于 2026-10-04 完成，Phase 2 已收口。 |
| 3 查询与映射扩展（W2） | `04.b` Deferred → `05.b` Deferred → `10.c` 规则/交互设计 | [04.b Child Spec](P016-B03-04b-ledger-occupancy-and-updates.md) → [05.b Child Spec](P016-B03-05b-contact-operations-fields-and-metrics.md) → [10.c Child Spec](completed/P016-B03-10c-import-field-mapping-preview.md)；[10.c ExecPlan](../docs/plans/completed/P016-B03-10c-import-mapping-preview.md) | `04.b/05.b` 因缺少可确认业务事实暂缓，不计交付且不阻塞后续；仍保持 P016 顺序。 | 10.b Phase 2 验收已通过；10.c Phase 3 Coding Readiness 已通过，Phase 4 实施与负责人验收完成。 |
| 4 文件处理及导出（W5） | `10.c` 服务端预检（已完成） → `18` Deferred → `19.b` Deferred | 已按 P016 原顺序完成 10.c 服务端预检；后续导出候选仍按负责人决定 Deferred。 | Phase 3 Coding Readiness、Phase 4 单独编码授权、自动验证及负责人功能/视觉验收均已完成。 | 10.c 于 2026-10-04 验收并收口；18/19.b 继续 Deferred、不计交付、不实施，未来重启须重新授权并 Review。 |

Batch Phase 严格串行。同一 Phase 有先后顺序的 Candidate 也不得并行实施。不同 Batch 的真实依赖按 P016 §6；B03 所需 B02 业主账号/绑定基础能力已有 C06 交付。B03 的基础房屋读取可支持 B01 已有任务，不要求 B03 所有统计/导出完成。B03 Batch 当前为**部分完成，暂未整体关闭**；10.b/10.c 已验收收口，04.b 已于 2026-10-07 完成实施、退回修正与隔离环境验收（TEST-UAT-004 完整通过：HTTP 验证 + 负责人页面确认）并计交付，05.b/18/19.b 继续 Deferred、不计交付。

## 共同影响面

| 方面 | 既有事实 | 计划变化或不适用 | 待确认与权威来源 |
|---|---|---|---|
| 修改模块和文件 | Java `property`、`importjob` 已有读写能力；页面为 `CommunityLedgerPage.vue`、`OwnerContactPage.vue`、`ContactList.vue`、`ImportWizardPage.vue`。 | 仅当对应 Phase 获准后按 Child Spec 修改；本 Spec 不修改实现文件。 | 各 Candidate 具体文件按 Child Spec 和代码复核。 |
| OpenAPI 与生成 Client | 现有台账、联系人、绑定、导入基础 APIs 已有 operation/Client；B03 两个 operation 已于提交 `613e4d2` 生成。 | 当前 OpenAPI 1.1.29 相对 1.1.28 更新了请求期临时缓冲的描述；获准实施后从最新契约重生成并校验 Client 注释/确定性。`04.b/05.b/18/19.b` Deferred。 | 按“产品事实 → OpenAPI → Client → Backend → Frontend → Test”；Active `docs/06-api-contract.yaml` 是契约唯一事实源。 |
| Backend | `property` 负责社区/联系人/房屋，`importjob` 负责 ImportBatch/校验/确认；模块公开端口边界见 System Design §5.2。 | 新统计/列表/导出在现有业务模块中设计，不允许跨模块直接访问内部 Repository。 | 最终服务/查询边界依新契约与 Active System Design。 |
| Frontend | 页面已有占位或待接线位置。 | 只有对应已授权 Candidate 才增加交互；本 Spec 不修改页面。 | Loading/empty/error/permission、字段可见性按每个 Child Spec 与 Design System 落地。 |
| Database / Migration | Property Ledger、OwnerContact、Binding、ImportBatch/Error 已有数据结构与 RLS。 | 当前不批准任何新列、索引、回填或 Migration；纯查询/导出不自动意味着新增表。 | 04.b/05.b 如需持久化新事实，先负责人确认，再评估 forward-only Migration 编号；不预占编号。 |
| 权限与 Tenant 范围 | 内部管理请求采用可信 Session 上下文；社区/联系人基线角色见 Active OpenAPI；导入写入口为 ROLE-001。 | 新导入历史和映射预检均仅 ROLE-001，使用可信 Tenant/Community（历史查询）或请求期解析（映射）。历史 `GET /api/v1/imports` 须在 SecurityConfig 有精确 ROLE-001 matcher，并回归其他内部角色 403。 | `04.b/05.b/18/19.b` Deferred；不得从相邻 API 推导其他 Candidate 的角色。 |
| 状态机 | `STATE-IMP-001` 为 `UPLOADED→VALIDATING→INVALID/READY→CONFIRMED/FAILED`；确认整批事务、失败无部分数据。 | `10.b` 只读；`10.c` 预览默认不产生 ImportBatch 或业务写入；导出不改变业务状态。 | 若 Owner 要求引入新状态/预览快照，须另行确认并更新 Domain Model。 |
| 错误状态 | 现有 Problem Details、导入校验错误和页面状态已定义。 | 每个新查询/导出须按批准契约明确校验、未找到、越域隐藏、超限、对象存储/数据失败等结果。 | 错误码、是否可重试及 UI 反馈待各 Child Spec Review。 |
| 并发 / 幂等 | 导入确认已有 Idempotency-Key、If-Match/版本与整批事务语义。 | 只读查询不创建幂等副作用；预览不得改变已有确认行为。导出并发/行数上限未定。 | 导入历史一致性、导出行上限/快照与重试待确认；不得挪用 C10 审计导出规则。 |
| 审计 | 既有审计 append-only；导入确认现有成功/拒绝审计按实现和 Active 文档。 | 只读历史元数据查询与映射预检不新增 AuditEvent；预检不持久化数据，响应和日志不得包含文件内容。 | 18/19.b Deferred；本轮无新增导出审计事实。 |

## 测试、验收与回归

- **已有自动化基线（2026-10-04 已运行）：** `PropertyLedgerIntegrationTest`（6/6）、`ImportIntegrationTest`（7/7）、`SecurityIsolationIntegrationTest`（15/15）合计 28/28 通过（JDK 17 + Testcontainers 一次性库，证据 `evidence/P016-B03-phase1-regression-evidence.md`）；`ImportIntegrationTest` 覆盖模板导入、阻塞错误无部分写入、确认拒绝、联系人冲突和幂等。台账/联系人列表分页 total 缺口已于同日以临时探针核验通过（total 为全量计数、翻页不变，`/buildings` 数组语义符合契约，探针即删，见同证据文件）；10.b 新增测试随 Phase 2 实施运行。
- **稳定追踪：** FR-ADM-012/AC-045 与 FR-ADM-007/AC-046 已补 PRD、Quality、OpenAPI 和 Traceability 映射；TEST-IMP-003 负责两项新能力。04.b 已于 2026-10-07 补 FR-ADM-013/AC-052 与 TEST-PROP-001/TEST-SEC-014/TEST-CON-006/TEST-UAT-004；05.b/18/19.b 继续 Deferred、不新增需求或测试编号。
- **Phase 1 自动化：** 回归 Tenant/Community 隔离、ROLE-001/002/003 字段范围、业主房屋绑定/主要缴费责任人不变量、分页 total、导入确认仅 ROLE-001、阻塞错误不部分写入、幂等重放和已有 ImportBatch 状态转换。
- **新增测试责任：** TEST-IMP-003 覆盖 AC-045/046 的历史分页/状态计数/角色与租户隔离/字段白名单，以及映射预检固定模板/文件边界/无副作用。04.b/05.b/18/19.b Deferred，不实施、不纳入本批测试。
- **前端状态：** 相关页面按批准结果提供 loading、empty、error、permission、validation、不可用/超限和成功反馈；不得把未知指标显示成零，不得在导出失败时伪报成功。
- **人工验收：** 仅在实现阶段按 Owner 批准的字段/角色/范围，用可控虚构数据从实际管理页面验证；导出需检查文件实际行/字段与当前筛选完全相符。Spec 阶段无页面验收。
- **验证边界：** OpenAPI lint 已通过（70 条 warning）；未运行 Java/Web 测试、Client 重新生成/确定性检查、构建、数据库 Migration 或浏览器流程；这些项目不得记为通过。

## Child Spec 与 Blocker

| Child Spec | Candidate / Phase | 当前状态 | 主要待决事实 / 解阻条件 |
|---|---|---|---|
| [04.b 台账入住与更新时间](P016-B03-04b-ledger-occupancy-and-updates.md) | `04.b` / 3（窄范围已批准，保留原顺序） | **已完成并经隔离环境验收（2026-10-07：TEST-UAT-004 完整通过，已计交付）** | `GET /api/v1/community/last-edit` / `getCommunityLastEdit` 已实施（聚合端点/精确 matcher/三方法 no-op/页面四态）；Java 全量 897/897、Web 定向 4/4 与 typecheck/lint/build 通过（证据 `evidence/P016-B03-04b-evidence.md`）；入住率/分类统计维持 Deferred。 |
| [05.b 联系人运营字段与统计](P016-B03-05b-contact-operations-fields-and-metrics.md) | `05.b` / 3（Deferred，保留原顺序） | Deferred；不计交付 | 无确认运营用途；不增加关系/紧急程度/完整率字段或指标，未来有明确用途再重开。 |
| [10.b 导入历史与累计指标](completed/P016-B03-10b-import-history.md) | `10.b` / 2 | **已完成并经负责人隔离环境验收（2026-10-04）** | ROLE-001 白名单历史与六状态计数已实施、自动验证及功能/视觉验收完成；ExecPlan 已归档。 |
| [10.c 字段映射预览](completed/P016-B03-10c-import-field-mapping-preview.md) | `10.c` / 3–4（原顺序；服务端预检） | **已完成并经负责人功能/视觉验收（2026-10-04）** | 固定 V1 模板服务端预检、上传前重复校验、自动验证与负责人验收已完成；残留技术观察见证据。 |
| [18 小区台账导出](P016-B03-18-community-ledger-export.md) | `18` / 4（Deferred，先于 19.b） | Deferred；不计交付 | 负责人决定暂不纳入 V1：当前无 PRD 授权或明确用例；不产生导出 API/文件/测试。 |
| [19.b 联系人批量导出](P016-B03-19b-contact-export.md) | `19.b` / 4（Deferred，第二） | Deferred；不计交付 | 负责人决定暂不纳入 V1：当前无 PRD 授权或明确用例；不产生个人数据导出 API/文件/测试。 |

## 进度与 Review

- 本文与 Child Spec 已按六维 Review 建议修订。负责人于 2026-10-04 批准 10.b/10.c 文档方案及 ADR-020：10.b Coding Ready；10.c Design Ready。以上为验收前的历史状态；10.b Phase 2 验收通过后，10.c 正式 Coding Readiness 已通过并更新为 Coding Ready。`04.b/05.b/18/19.b` Deferred，不计交付、不实施。
- 当前状态：10.b Phase 2 与 10.c Phase 4 均完成负责人功能/视觉验收；10.c 自动验证及负责人验收于 2026-10-04 收口。`04.b/05.b/18/19.b` 仍 Deferred、不计交付、不实施；P015 分类继续作为历史快照。
- 10.b/10.c 的产品事实已按 `product-doc-driven-design` 传播到 PRD、Product Design、System Design、OpenAPI、Quality、Traceability；Domain Model 无新增实体或状态，故未改。P015 保持 Gap Review 历史快照，不改分类。
- **Spec 编写与首次 Review 阶段未授权编码（历史）：** 当时仅修改 Markdown/YAML 产品文档和任务 Spec；未改 Java/Vue/SQL、生成 Client、Migration 或自动测试。后续 10.b/10.c 均由负责人分别授权并完成实施；各阶段结果见下方记录。
- **Phase 1 D 项回归完成（2026-10-04）：** 定向运行 `PropertyLedgerIntegrationTest`（6/6）、`ImportIntegrationTest`（7/7）、`SecurityIsolationIntegrationTest`（15/15），合计 28/28 通过、0 failure/error/skip、BUILD SUCCESS。默认 java 为 JDK 8，仅当前进程切换 `D:\JAVA\JDK_17`（17.0.16）；Testcontainers 一次性 postgres:18.4 空库迁移 33 项至 v29；常驻演示库零写入。本轮未改任何代码、契约、Client 或测试；分页 total 既有断言缺口如实记录（见 `evidence/P016-B03-phase1-regression-evidence.md`）。
- **分页 total 缺口核验通过 + 10.b 编码授权（2026-10-04）：** 负责人指令以隔离方式直接核验既有分页 total——临时探针 3/3 通过（total 为全量计数、翻页不变、`/buildings` 数组语义符合契约，探针即删，见 `evidence/P016-B03-phase1-regression-evidence.md` 补充节）。同日负责人明确授权 10.b Phase 2 编码实施（仅限 10.b；10.c、Deferred 项与其他批次不在授权内）。
- **Phase 2（10.b）实施完成（2026-10-04）：** 按 OpenAPI 1.1.29 重生成 Client（`listImportBatches` 类型不变）；`importjob` 白名单历史查询（REPEATABLE READ 同快照、列投影不含 fileName/objectKey/createdBy）、SecurityConfig 精确 ROLE-001 matcher、`ImportWizardPage.vue` 最近导入区域四态接线。定向 `ImportIntegrationTest` 11/11、`SecurityIsolationIntegrationTest` 16/16、前端 `import-history.spec.ts` 8/8、**Java 全量 882/882**、typecheck/lint/build、miniapp、Python 130/130、OpenAPI 校验全过（证据 `evidence/P016-B03-10b-evidence.md`）。未动 10.c/Deferred 项、Migration 或导入状态机；当时待负责人隔离环境验收。
- **10.b 验收与 10.c Coding Readiness（2026-10-04）：** 负责人确认 10.b 隔离环境历史面板验收通过。正式对照 Active 文档、OpenAPI/Client、Quality/Traceability、ExecPlan 与实际实现差异后，10.c 内容及 P016 顺序 Blocking 均为 0，Coding Ready=是；当时 Phase 4 编码仍待单独授权。
- **10.c Phase 4 实施与负责人验收（2026-10-04）：** 固定模板预检、正式上传前置复验、前端预检门禁与自动验证完成（Java 890/890、前端定向 10/10 等，完整记录见 `evidence/P016-B03-10c-evidence.md`）。首次本地预检遇旧 Java 进程返回 405；服务重启后负责人确认预检成功并通过功能/视觉验收。10.c Child Spec 与 ExecPlan 已归档；本轮未重跑自动门禁。
- **04.b 窄范围设计恢复（2026-10-05）：** 负责人同意恢复 04.b 中"台账最近编辑时间"一条窄范围设计（不扩展编辑历史/操作者追踪；不把联系人、绑定或账号活动算作台账编辑；入住率/分类统计继续 Deferred）。04.b Child Spec 已完成只读事实核查并更新（状态待确认）：台账三表 `updated_at` 在手工 CRUD 全路径与导入 upsert（字段实际变化时）可靠维护，无数据库自动触发器、无模块外写路径；时间源为应用时钟 `Instant.now()`；现有契约响应与页面均无该字段，需求侧无 Active 文本。剩余待负责人决策：编辑口径（是否含导入、无变化导入是否算编辑）、Active 需求落点、接口形态/角色。04.b 保持 Not Ready、不计交付；本轮未改 OpenAPI、Client、代码、测试或 Migration，未运行任何门禁，未调整 05.b、18、19.b 及 B04 并行工作。
- **04.b 方案获批并传播 Active 文档（2026-10-05）：** 负责人按 Child Spec 推荐拍板六项决策（导入计入编辑、无变化重复导入不计入、补最小产品事实、ROLE-001/002、独立轻端点单字段、不暴露操作者）。已传播：PRD 新增 `FR-ADM-013`/`AC-052`；Product Design 新增 `PAGE-ADM-002`"社区台账最近编辑时间"段落并更新页面目录；04.b Child Spec 重写为已批准版。入住率/分类统计维持 Deferred。**尚未执行且本轮未动：** OpenAPI operation 与 Client 生成、Quality/Traceability 的 AC-052 映射、Backend/Frontend 实施、任何测试或门禁——均待任务级 Spec Review 通过与负责人单独编码授权后按契约链路实施。
- **04.b 首次 Spec Review：修改后可继续 Review，未批准 Coding Ready（2026-10-05）：** 负责人六维审查发现两处规则与代码现状不一致及四处流程/文档问题：①手工 updateCommunity/updateBuilding/updateUnit 当前无条件刷新 `updatedAt`，与"无实际字段变化不计入"不一致；②AC-052"导入确认事务时刻"措辞过精确（upsert 逐条取 `Instant.now()`）；③实施文件清单缺手工更新路径改造与测试/回归范围；④Coding Readiness 门槛顺序写反；⑤正例与 no-op 场景不全；⑥`updatedAt` 副作用未评估。同日修订落实：PRD v1.1.29（FR-ADM-013 明确手工相同值提交不计入、AC-052 改逐条写入时间措辞并补手工小区/楼栋更新与 no-op 断言）、Product Design v1.1.30（口径句同步）、04.b Child Spec 重写（补手工 no-op 改造点、实施文件清单、放行顺序修正、副作用核查——`updatedAt` 零读消费者/零 SQL 依赖/零契约暴露/零测试断言）、00-index/CURRENT/Roadmap 状态同步。04.b 回到"修订待复审"，仍未 Coding Ready、不计交付；本轮未改代码/契约/测试，未运行门禁。
- **04.b 复审建议通过；no-op/乐观锁约束补齐，待短复核（2026-10-05）：** 负责人复审确认六条意见落实、状态文档对齐，结论"Spec Review 建议通过；Coding Ready 尚未达到"；遗留 ⚠️：`updateUnit` 带 `@Version`（契约请求不含 version，服务端读-改-写模式），原 Spec 允许 no-op 跳过 UPDATE 但未明确并发下 409 如何保留。已补为可验收规则：`updateUnit` no-op 不刷 `updatedAt` 但仍执行携带版本条件的 UPDATE，并发下与实际修改路径一致返回 409 `VERSION_CONFLICT`（完全跳过会失去版本检测点，否决）；community/building 无乐观锁列，no-op 跳过更新；`PropertyLedgerIntegrationTest` 补 no-op 并发 409 断言与实际修改并发 409 回归。下一步：负责人短复核 → OpenAPI/Client 与 Quality/Traceability 同步并 Review → Coding Readiness → 单独编码授权。04.b 仍不计交付；本轮未改代码/契约/测试，未运行门禁。
- **04.b Spec Review 通过，Design Ready 达成（2026-10-05 短复核）：** 负责人确认 no-op/乐观锁三条规则可验收（updateUnit no-op 带版本条件 UPDATE、成功 200 版本递增/并发 409；community/building 无乐观锁 no-op 跳过；三类测试断言已列），Spec Review 状态同步为通过。**仍未 Coding Ready**：下一步负责人确认契约提案（Child Spec 已附：推荐 `GET /api/v1/community/last-edit`、`getCommunityLastEdit`、`CommunityLastEditResponse{lastEditedAt}` 单字段）→ OpenAPI/Client 与 Quality/Traceability 同步 AC-052 映射并 Review → Coding Readiness → 单独编码授权。B03 继续部分完成；本轮未改 OpenAPI/Client/代码/测试，未运行门禁。
- **04.b 契约传播（2026-10-07）：** 负责人要求按 API 契约规范定名，采纳 Child Spec 推荐的 `GET /api/v1/community/last-edit` / `getCommunityLastEdit` / `CommunityLastEditResponse{lastEditedAt}`；OpenAPI 升至 v1.1.37，Client 由 OpenAPI 重生成并连续两次哈希一致，Quality v1.4.36 新增 TEST-PROP-001/TEST-SEC-014/TEST-CON-006/TEST-UAT-004 并映射 AC-052，Traceability v1.1.35 新增 FR-ADM-013 行。OpenAPI 解析显示有效、69 条既有 warning，但 Redocly 进程输出后因 Node/Windows assertion 返回 exit 1；需复验该工具退出状态。尚未编码，Coding Readiness 结论待最终核查；04.b 不计交付。
- **04.b Coding Readiness（2026-10-07）：** 使用 `npm run check:openapi -- --format json` 复验成功，0 errors/69 warnings；Client 连续两次生成 SHA-256 一致。Active 需求、页面/领域事实、OpenAPI、Quality/Traceability 与测试映射完整；04.b ExecPlan 已建立；未发现剩余 Blocking，结论 **Coding Ready**。当前未编码，仍需负责人单独授权；B03 继续部分完成。

- **04.b 契约传播与 Coding Readiness（2026-10-07）：** 按负责人"按照 API 契约来，要符合规范"的指示确定命名：`GET /api/v1/community/last-edit`、`getCommunityLastEdit`、`CommunityLastEditResponse{lastEditedAt}`。OpenAPI 检查通过（0 errors/69 warnings），生成 Client 两次 SHA-256 一致；Quality 新增 TEST-PROP-001/TEST-SEC-014/TEST-CON-006/TEST-UAT-004 并映射 AC-052，Traceability FR-ADM-013 行完整；04.b ExecPlan 建立（`docs/plans/completed/P016-B03-04b-ledger-last-edit.md`），Coding Readiness=Ready，等待负责人单独编码授权。
- **04.b 实施完成（2026-10-07，负责人授权编码后）：** 后端聚合端点/SecurityConfig 精确 matcher（ROLE-001/002，先于 getCommunity 规则）/三方法 no-op（unit 以仅含 id+version 的干净实体保留版本条件 UPDATE 与 409；community/building 同值跳过写入）、前端"最近更新"卡片四态与 Asia/Shanghai 展示全部落地。验证（JDK 17 + Testcontainers 一次性库）：`PropertyLedgerIntegrationTest` 12/12（新增 6）、`SecurityIsolationIntegrationTest` 18/18（新增 1）、**Java 全量 897/897 BUILD SUCCESS**（890 基线 + 新增 7）、Web 定向 4/4、全量 253/254（唯一失败为既有 P012 旧 Token 断言）、typecheck/lint 0 error/build 通过；证据 `evidence/P016-B03-04b-evidence.md`。未新增 Migration/依赖/审计/Agent 工具；导入 upsert 未改代码（既有实现即"实际变化才刷新"），测试以事务内 set_config 设置 RLS 上下文直调验证三场景。**待负责人隔离环境验收（TEST-UAT-004），验收通过前 04.b 不计交付、B03 保持部分完成**；未提交推送。
- **04.b 退回修正（2026-10-07 负责人代码核查）：** 实施交付后负责人核查发现两项代码问题、一项测试缺口与一处文档过期：①no-op 成功响应回传滞后 version；②并发机制测试未设 RLS 上下文（0 行可能是 RLS 拒绝的假阳性）；③缺 last-edit 跨 Tenant 负向断言；④Spec/主 Spec 残留"待复审/待确认"措辞。同日修正：主代码同步响应版本；并发测试重写为事务内 set_config + 双连接确定性验证（READ COMMITTED 与应用一致，0 行只能来自版本条件）；新建 `PropertyLedgerApplicationServiceTest` 4 项覆盖服务层 409 分支与 no-op 实体/响应语义；SecurityIsolation 补 2031 哨兵跨 Tenant 负向测试；过期措辞改为带日期历史记录。修正后定向 35/35、**Java 全量 902/902 BUILD SUCCESS**（897 基线 + 新增 5）；前端未改动沿用首轮 Web 记录。隔离环境验收（TEST-UAT-004）仍待负责人，验收前 04.b 不计交付、B03 部分完成；未提交推送。
- **04.b 隔离环境 HTTP 验证完成；页面检查待负责人（2026-10-07）：** 负责人委托 agent 以真实 JAR（902/902 产物）+ 一次性隔离库执行真实 HTTP 验证——步骤 1/2/3/5 通过（读取单字段 UTC、实际变更时间前进、同值不变且响应版本一致、角色矩阵）；步骤 4 停库场景首轮把客户端等待超时计为通过经负责人复核作废，补充专项验证确认约 60 秒后服务端返回真实 HTTP 500，但错误体为 Tomcat 默认 HTML 非 Problem Details JSON（全局异常处理对基础设施异常的覆盖缺口，影响所有 API，登记待负责人决策）；另登记前端请求无超时（挂起期间页面停留 loading）待决策。2026-10-07 负责人浏览器手动确认页面通过——**TEST-UAT-004 完整通过，04.b 已完成并计交付**。明细见 `evidence/P016-B03-04b-evidence.md`；隔离环境已清理，常驻演示库零写入；未提交推送。**B03 剩余 05.b/18/19.b Deferred、不计交付；批次整体关闭待负责人决策。**
- **批次关闭（2026-10-07，负责人指示）：** 10.b、10.c、04.b 均已完成实施、自动验证与负责人隔离环境验收并计交付；05.b、18/19.b 维持 Deferred、不计交付，其 Spec 留 `tasks/` 根目录作为后续重启入口。04.b 的 ExecPlan 归档至 `docs/plans/completed/P016-B03-04b-ledger-last-edit.md`。遗留登记（不属本批次）：API 韧性父任务 `tasks/P016-API-RES-api-resilience.md`（基础设施错误响应与前端请求超时，两个 Child Spec 待 Review）。本批次工作随 B03 提交入库；未推送。
