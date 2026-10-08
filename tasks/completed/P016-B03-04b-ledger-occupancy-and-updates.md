# 任务级 Child Spec：P016-B03-04.b 台账入住与更新时间
> 状态：已完成（实施、退回修正与隔离环境验收 TEST-UAT-004 完整通过——HTTP 验证 + 负责人浏览器页面确认；已计交付）| 2026-10-07

## 目标、范围与关联

- **父 Batch / Phase / Candidate：** `tasks/P016-B03-community-ledger-contact-import.md`；P016 B03 Phase 3 第 1 项；P014-API-04.b（楼栋/户型分类、入住率、最近更新）。
- **目标：** 在负责人批准的窄范围内交付"台账最近编辑时间"展示。业务规则已于 2026-10-05 经负责人按本 Spec 推荐方案拍板，并传播为 Active 产品事实（PRD `FR-ADM-013`/`AC-052` v1.1.29、Product Design `PAGE-ADM-002` 段落 v1.1.30）。
- **批准的窄范围边界（2026-10-05 负责人确认）：**
  - 只做"台账最近编辑时间"展示：基于 Community、Building、PropertyUnit 现有 `updatedAt` 聚合。
  - 不扩展为编辑历史、操作者追踪或审计事件查询。
  - 不把业主绑定（property_owner_binding）、业主联系人（owner_contact）或业主账号活动算作台账编辑。
  - 入住率、楼栋/房屋分类统计继续 Deferred；不得根据业主绑定推算入住状态。
- **Out of Scope：** 编辑历史/审计查询、操作者展示、入住率与分类统计（Deferred，见下文）、联系人/绑定/账号时间。
- **历史处置（历史记录，当前状态见第 2 行与文末记录）：** 2026-10-03 整体 Deferred；2026-10-05 恢复"最近编辑时间"窄范围并批准方案，同日经历首次 Spec Review（修改后可继续 Review）、复审与短复核，Spec Review 通过；2026-10-07 契约冻结、Coding Readiness 达成，负责人授权编码后实施完成并经一轮退回修正（见文末 Review 记录）。

## 已确认事实（代码与数据核查，2026-10-05，均只读静态核查）

### 数据层

| 事实 | 依据 |
|---|---|
| `community` 表含 `updated_at TIMESTAMPTZ NOT NULL DEFAULT now()`，无 `updated_by` 列、无乐观锁列 | `apps/server/src/main/resources/db/migration/V3__tenant_community_seed_rls.sql`（community 建表段，V6 仅追加 address 列） |
| `building` 表含 `updated_at TIMESTAMPTZ NOT NULL DEFAULT now()` 及 `updated_by`，无乐观锁 | `V6__property_ledger.sql`（building 建表段） |
| `property_unit` 表含 `updated_at TIMESTAMPTZ NOT NULL DEFAULT now()` 及 `updated_by`，带 `version` 乐观锁 | `V6__property_ledger.sql`（property_unit 建表段） |
| 全库 Migration 无任何"UPDATE 时自动刷新 updated_at"的数据库触发器（仅有 message 不可变、audit_event/failed_task 防改删触发器） | 全部 `V*.sql` grep `CREATE TRIGGER` 核查 |
| 结论：`updated_at` 是否刷新完全取决于应用层是否显式赋值；数据库 `DEFAULT now()` 仅在 INSERT 未赋值时兜底 | 同上 |

### 实体与写入路径（台账三表写入封闭在 property 模块，无第三条路径）

| 路径 | updatedAt 维护（现状） | 依据 |
|---|---|---|
| 实体映射 | 三个 DO 均有 `Instant updatedAt`；无 MyBatis-Plus `MetaObjectHandler`/`FieldFill` 自动填充 | `property/domain/Community.java`、`Building.java`、`PropertyUnit.java`；全仓 grep 无匹配 |
| **手工更新（现状与批准语义有差距）** | `updateCommunity`、`updateBuilding`、`updateUnit` 当前**无条件** `setUpdatedAt(Instant.now())`：即使请求值与现值完全相同（no-op）也会刷新时间。要满足 FR-ADM-013"无实际字段变化不计入"，实施时必须改造这三个方法（见实施范围） | `property/application/PropertyLedgerApplicationService.java` updateCommunity/updateBuilding/updateUnit；首次 Spec Review 意见 1 |
| 手工新建 / 导入新建 | 均显式赋 `createdAt/updatedAt`（新增计入编辑，与语义一致） | 同上 createBuilding/createUnit；`upsertBuildingByName`/`upsertUnit` 新建分支 |
| 导入 upsert 更新 | 已按"实际字段变化才刷新"实现：楼栋编码变化、房屋面积/备注变化才 setUpdatedAt；无变化不更新（房屋编号是匹配键不参与比较）。与批准语义天然一致，无需改动 | `PropertyLedgerApplicationService.upsertBuildingByName`/`upsertUnit` |
| 导入联系人/绑定/关联 | 只影响 `owner_contact`/`property_owner_binding`/`owner_contact_unit`；不触碰台账三表 `updated_at` | `upsertContactByPhone`、`upsertBinding`、`linkContactUnit` |
| 台账删除路径 | 不存在：community/building/unit 无 DELETE 操作；绑定走失效代替删除 | `PropertyLedgerController` 只有 GET/POST/PUT |
| 写路径封闭性 | 三个 Mapper 及 repository 写方法仅被 `PropertyLedgerApplicationService` 调用，其他模块无直接写入 | 全仓 grep 核查 |

### 时间源与展示语义（有权威文档依据）

| 事实 | 依据 |
|---|---|
| 全部写路径使用 `Instant.now()`（应用服务器时钟），非数据库 `now()`；文档未规定必须用数据库时钟 | 写路径代码；`docs/coding-conventions.md`（DTO 时间一律 `Instant` ISO-8601 UTC；DB `timestamptz` UTC 存储） |
| 导入 upsert 的更新时间为**逐条记录写入时**分别取 `Instant.now()`，不是统一事务开始时间。AC-052 已按此事实措辞（"该记录实际字段更新时写入的 `updatedAt`"），实施与测试按逐条写入时间验证 | `upsertUnit` 等实现；首次 Spec Review 意见 2；PRD AC-052 v1.1.29 |
| 展示时区权威语义：API 用 ISO 8601（UTC 存储），V1 页面和报表自然日按 `Asia/Shanghai` 显示/分桶 | `docs/05-system-design.md` §306 |
| 单实例/少节点部署下应用时钟漂移风险低；该时间语义是"应用服务器记录的编辑时刻"，不是数据库事务时刻 | 部署形态见 `docs/05-system-design.md` |

### 副作用影响核查（首次 Spec Review 意见 6，2026-10-05 核查）

| 核查项 | 结论 |
|---|---|
| `updatedAt` 读消费者 | **零**：`Community`/`Building`/`PropertyUnit` 的 `getUpdatedAt()` 在 property 模块外无任何调用；property 模块内也只有写入赋值，无读取逻辑 |
| SQL 排序/过滤依赖 | **无**：全部 Mapper/Repository 无按台账三表 `updated_at` 排序、过滤或窗口查询的 SQL |
| 契约暴露 | **无**：`CommunityResponse`/`BuildingResponse`/`UnitResponse` 及生成 Client 均不含 `updatedAt` |
| 测试断言 | **无**：测试代码无对台账三表 `updatedAt` 的断言（含 `PropertyLedgerIntegrationTest`） |
| 结论 | 将手工更新路径改为"仅实际字段变化时刷新 `updatedAt`"目前不改变任何既有读取行为、排序、契约或测试断言；影响面限于本能力自身。实施前须复核上述四项仍为零（代码可能已被其他批次修改），并纳入实施检查单 |

### 现有契约、接口与页面（实施前基线）

| 事实 | 依据 |
|---|---|
| OpenAPI 台账三个响应均不含 `updatedAt`；Java DTO 同样不含 | `docs/06-api-contract.yaml`；`property/dto/*.java` |
| 台账页"最近更新"卡片当前为不可用占位；入住率、户型统计也是占位 | `apps/web/src/admin/community/CommunityLedgerPage.vue`。占位文案不是已确认契约，实施时按 Product Design v1.1.30 替换 |
| 现有台账权限：GET /community 为 ROLE-001~004；GET /buildings、/units 为 ROLE-001/002/003；PUT /community、/buildings、/units 为 ROLE-001 | `apps/server/src/main/java/com/propertyagent/server/config/SecurityConfig.java`。新读取端点按已批准角色 ROLE-001/002 另行配置，不复用/不推定现有 matcher |
| 导入 summary 口径缝隙：`ImportBatch.summary.updated` 以"记录已存在"计数，即使 upsert 因无变化未执行 UPDATE | `ImportConfirmService`。`updatedAt`/AC-052 采用更严格语义（实际变化才计入），两者不得互相推断；属可接受既有行为，不改代码 |

## 已批准方案（2026-10-05 负责人按推荐拍板，D1~D6；措辞已按 Spec Review 修订）

| # | 决策 | 批准结论 | 落点 |
|---|---|---|---|
| D1 | 导入是否算台账编辑 | 算：导入造成的三表新增与实际字段更新计入 | FR-ADM-013 |
| D2 | 无实际字段变化的提交 | 不算编辑——**含手工提交与现值完全相同的数据和重复导入完全相同内容**（Review 意见 1 后扩展明确） | FR-ADM-013 v1.1.29 |
| D3 | Active 需求落点 | 已补：PRD `FR-ADM-013`/`AC-052`（v1.1.29）；Product Design `PAGE-ADM-002`（v1.1.30） | 两份 Active 文档 |
| D4 | 读取角色 | ROLE-001/002；ROLE-003/004 返回 403 | FR-ADM-013 / AC-052 |
| D5 | 接口形态 | 独立轻量只读端点 `GET /api/v1/community/last-edit` / `getCommunityLastEdit` + `{ lastEditedAt }` 单字段响应（date-time）；不动既有台账响应 schema。命名按现有 API 契约资源路径与 operationId 惯例确定 | PRD / Product Design / OpenAPI v1.1.37 |
| D6 | 操作者/来源暴露 | 不暴露（不做操作者追踪；community 无 `updated_by` 列，聚合语义不完整） | FR-ADM-013 |

### 聚合与语义（已批准）

- **聚合计算：** 当前可信 Tenant/Community 范围内 `GREATEST(community.updated_at, MAX(building.updated_at), MAX(property_unit.updated_at))`。三表 `updated_at` 均 NOT NULL 且记录不可删除；新建记录的 `updated_at` 等于创建时刻，即"新增也算编辑"。
- **手工 no-op 实施约束（复审 ⚠️ 已落为可验收规则，实施必改）：** 手工 PUT 小区/楼栋/房屋时，若请求值与本次事务内读取的现值完全相同（逐字段比较，无实际字段变化），不得刷新 `updatedAt`/`updatedBy`。分两种情况：
  - `updateUnit`（带 `@Version` 乐观锁，契约请求不含 version 字段，采用服务端"读-改-写"模式）：no-op 时**仍必须执行携带版本条件的 UPDATE**（MyBatis-Plus `@Version` 在 WHERE 带读取值），仅 SET 子句不含 `updated_at`/`updated_by`。理由：完全跳过 UPDATE 会使 no-op 路径失去版本检测点，无法满足"保留现有乐观锁冲突检测"；保留版本条件后，若读取与提交之间记录已被并发修改（version 已推进），UPDATE 影响 0 行 → 与实际修改路径完全一致地返回 409 `VERSION_CONFLICT`。no-op 成功时 version 按现有 `@Version` 机制递增（提交发生过），返回 200 与当前字段值。
  - `updateCommunity`/`updateBuilding`（无乐观锁列，现状即无版本冲突语义）：no-op 时跳过 UPDATE、不刷新时间、返回 200；实施不得借机引入新的时间刷新或其他副作用。
  - 不得为满足 no-op 规则破坏既有响应契约（`UnitResponse.version` 字符串语义）与 409 错误码。
- **空值/无数据语义：** 无独立空值分支——单 Tenant 单 Community（V1）下 community 记录必然存在，其 `updated_at` 兜底；仅社区记录存在（无楼栋/房屋）时返回社区记录 `updatedAt`。不得把该时间与 `created_at` 混同展示为两个指标。
- **读取失败语义：** 服务失败返回标准 Problem Details 错误；前端显示加载失败态并可重试，不得把失败渲染为任何时间值或伪数据。
- **时间展示：** API 返回 ISO 8601 UTC，页面按 `Asia/Shanghai` 显示（System Design §306 既有权威语义）。
- **权限与隔离：** 服务端以可信 Session 的 Tenant/Community 上下文限定范围（RLS 双保险），不接受客户端传入 Tenant/Community；跨 Tenant/Community 数据不可见。
- **审计：** 只读查询，不新增 AuditEvent（与 10.b 历史查询同一处置）。手工 no-op 改造不新增审计语义（现有台账更新本无 AuditEvent）。
- **幂等/事务/并发：** GET 无业务写副作用，无幂等键；聚合读取单查询实现，无跨查询 `asOf` 一致性问题。

## 实施范围与文件清单（Spec Review 复审通过并获单独编码授权后执行）

| 层 | 文件/改动 | 说明 |
|---|---|---|
| OpenAPI | `docs/06-api-contract.yaml` 新增只读 GET operation + `{ lastEditedAt }` date-time 必填响应 schema | 路径/operationId 契约变更时由负责人确认；生成 Client 并验证确定性（`packages/api-client/src/generated/*`） |
| Backend 查询 | `PropertyLedgerController`（新端点）、`PropertyLedgerApplicationService` 或 `PropertyLedgerQueryService` 实现（聚合查询）、`PropertyLedgerRepository`/`Impl`（聚合 SQL/查询方法） | 纯读既有字段，不新增 Migration、不新建表列 |
| Backend 写路径改造 | `PropertyLedgerApplicationService.updateCommunity`/`updateBuilding`/`updateUnit`：no-op 不刷新 `updatedAt`；`updateUnit` 的 no-op 仍执行携带版本条件的 UPDATE（保留 409 `VERSION_CONFLICT` 检测），community/building 无乐观锁直接跳过更新 | 按上文"手工 no-op 实施约束"执行；不得破坏 `updateUnit` 的 `@Version` 行为与既有响应契约；实施前复核副作用核查四项仍为零 |
| SecurityConfig | 新增精确 matcher：读取端点 ROLE-001/002 | 回归其他内部角色 403、未认证 401 |
| Frontend | `CommunityLedgerPage.vue`"最近更新"卡片接线（loading/unavailable/成功三态）；经生成 Client 调用 | 能力上线前占位保持不变 |
| 测试 | `PropertyLedgerIntegrationTest` 扩展：手工小区/楼栋/房屋实际更新刷新时间、手工相同值提交时间不变（no-op 无并发）、**no-op 并发冲突仍 409（请求读取后、提交前被并发实际修改，同值提交返回 409 `VERSION_CONFLICT`）**、实际修改并发 409 回归、聚合最大值、空楼栋房屋、导入实际更新/无变化；`SecurityIsolationIntegrationTest` 扩展：新端点角色矩阵与隔离 | 具体断言按 AC-052 与上文 no-op 实施约束；TEST 编号已于 2026-10-07 登记为 TEST-PROP-001/TEST-SEC-014/TEST-CON-006/TEST-UAT-004（Quality Spec v1.4.36） |
| 回归范围 | `PropertyLedgerIntegrationTest` 既有全部用例（含乐观锁冲突、409 语义）、`ImportIntegrationTest`（确认导入 upsert 行为不回归）、`SecurityIsolationIntegrationTest` 既有用例 | 手工更新改造影响这三组既有行为，实施时定向回归并按门禁跑全量 |

## 契约同步结果（2026-10-07）

负责人要求按 API 契约规范定名。核对 `community` 资源路径、既有 `getCommunity`/`listBuildings`/`listUnits` operationId 与只读聚合接口风格后，确定并已同步 `GET /api/v1/community/last-edit`、`getCommunityLastEdit`、`CommunityLastEditResponse{lastEditedAt}`；OpenAPI、生成 Client、Quality 与 Traceability 映射已同步。OpenAPI 检查通过，Client 连续两次生成哈希一致。

按放行顺序，下一步是负责人确认接口路径与 `operationId`。提案如下（符合现有 `community` tag 命名风格：`getCommunity`、`listBuildings`、`listUnits`）：

| 项 | 推荐 | 备选 |
|---|---|---|
| 路径 | **`GET /api/v1/community/last-edit`**（按现有 community 资源路径惯例） | — |
| operationId | **`getCommunityLastEdit`**（与 `getCommunity`、`listBuildings`、`listUnits` 的 camelCase 动词+资源惯例一致） | — |
| 响应 schema | `CommunityLastEditResponse`，`required: [lastEditedAt]`，`lastEditedAt: { type: string, format: date-time }`，仅此一个字段 | 无（单字段口径已由 D5/D6 批准） |
| tag / 角色 | `community`；`x-roles: ROLE-001/002`，SecurityConfig 精确 matcher，ROLE-003/004 403、未认证 401 | — |
| 错误 | 401/403/500 Problem Details；无 4xx 业务校验分支 | — |

**命名确认（2026-10-07）：** 负责人要求按 API 契约规范定名；核对现有 `community` 资源路径、`getCommunity`/`listBuildings`/`listUnits` operationId 与只读聚合端点惯例后，采纳上表推荐值并传播到 OpenAPI、Quality、Traceability。

（历史：以上为提案阶段的建议表述；命名已于 2026-10-07 经负责人确认并冻结进 OpenAPI，实施按"产品事实 → OpenAPI → Client → Backend → Frontend → Test"完成。）

## Deferred 范围（维持原处置，本轮未恢复）

| 项 | 现状 | 解除阻塞所需 |
|---|---|---|
| 入住率 | 页面占位不可用；无权威入住事实；禁止把业主绑定/账号推算为入住 | 业务定义入住对象与分子/分母口径；确认权威数据源；确认空数据/无数据值域与展示；PRD/Domain 传播后重开 Spec |
| 楼栋/房屋分类（户型）统计 | 页面占位不可用；`property_unit` 无分类字段，契约无定义 | 业务定义分类维度与值域；确认数据来源（新增字段则需 Migration 与存量回填方案）；PRD/Domain/OpenAPI 传播后重开 Spec |

两项解除前不得以任何推算值填充页面，"不得把业主与房屋绑定等同入住"的边界继续有效。

## 验证与放行

- **验收标准：** PRD `AC-052` v1.1.29：三类记录 `updatedAt` 最大值；手工小区/楼栋/房屋实际更新后时间变为被修改记录实际字段更新时写入的 `updatedAt`；手工新建后为创建时刻；导入实际更新后为该记录实际字段更新时写入的时间（逐条分别取，不要求统一事务开始时间）；手工相同值提交不改变时间；重复导入相同内容不改变时间；联系人/绑定/账号变更不改变时间；仅社区记录时返回社区 `updatedAt`；隔离、ROLE-003/004 403、未认证 401、失败不可用、响应仅含时间。
- **测试编号（历史：实施前不预占；已于 2026-10-07 登记）：** AC-052 映射 TEST-PROP-001、TEST-SEC-014、TEST-CON-006、TEST-UAT-004（Quality Spec v1.4.36，Traceability 同步）。
- **就绪结论：** **Coding Ready**（2026-10-07：Spec Review 通过；OpenAPI/Client/Quality/Traceability 已同步并核查，OpenAPI 校验无错误、Client 两次生成一致；测试/验收责任完整，ExecPlan 已创建；Active 文档无冲突、无剩余 Blocking）。编码仍须负责人单独授权。
- **放行顺序（按 coding-readiness.md；短复核后更新）：**
  1. ~~首轮 Spec Review~~（2026-10-05：六条意见修订后复审建议通过）~~短复核~~（2026-10-05：no-op/乐观锁规则确认可验收）→ **Spec Review 通过，Design Ready 达成**；
  2. 负责人确认契约提案（路径/operationId，见上文"契约变更提案"）→ OpenAPI/生成 Client 与 Quality Spec、Traceability Matrix 同步 AC-052 映射，并完成契约 Review；
  3. 按 `coding-readiness.md` 复核：API 契约确定、验收/测试明确、追踪矩阵覆盖、无 Blocking → Coding Readiness；
  4. 负责人单独编码授权后，按"产品事实 → OpenAPI → Client → Backend → Frontend → Test"实施。
- **（历史，2026-10-05 修订轮记录）本轮修订仍未做：** 未修改业务代码、前端代码、测试、Migration、OpenAPI 或生成 Client；未运行测试、构建、verify 或浏览器自动化；未暂存、提交或推送；未调整 05.b、18、19.b 及 B04 的并行工作。2026-10-07 已获授权并完成实施，见文末记录。

## Spec Review 记录

- **2026-10-05 首次 Spec Review（负责人执行六维审查）：** 判定"修改后可继续 Review；不批准进入 Coding Ready"。意见与落实：①手工无变化更新仍刷新时间（❌）——已补入已确认事实、批准语义与实施改造点，FR-ADM-013/AC-052 已扩展；②"导入确认事务时刻"措辞过精确（⚠️）——AC-052 已改为"该记录实际字段更新时写入的 `updatedAt`"；③文件清单缺手工更新路径与测试范围（❌）——已补"实施范围与文件清单"含写路径改造、测试与回归范围；④Coding Readiness 门槛顺序写反（❌）——已按 coding-readiness.md 修正为复审 → 契约/Quality/Traceability 同步并 Review → Coding Readiness → 单独授权；⑤正例与 no-op 场景不全（⚠️）——AC-052 已补手工小区/楼栋实际更新与相同值提交断言；⑥更新时间副作用未评估（⚠️）——已补副作用影响核查（零读消费者、零 SQL 依赖、零契约暴露、零测试断言）及实施前复核要求。文档同步：00-index/CURRENT/Roadmap 版本与状态已修正。
- **2026-10-05 复审（负责人）：** 六条意见确认落实，`CURRENT`/`00-index`/Roadmap 对齐；结论"Spec Review 建议通过；Coding Ready 尚未达到"。遗留一条 ⚠️：`updateUnit` 带 `@Version`，Spec 允许 no-op 跳过 UPDATE 但未明确并发下 `409 VERSION_CONFLICT` 如何保留。已按负责人指示补为可验收规则：`updateUnit` 的 no-op 不刷新 `updatedAt` 但**仍执行携带版本条件的 UPDATE**，并发下与实际修改路径一致返回 409 `VERSION_CONFLICT`（完全跳过 UPDATE 会失去版本检测点，故否决）；`updateCommunity`/`updateBuilding` 无乐观锁列，no-op 跳过更新即可；测试补 no-op 并发 409 断言与实际修改并发 409 回归。
- **2026-10-05 短复核（负责人）：** 通过。确认三条规则可验收：`updateUnit` 请求不含 version，no-op 仍执行带读取版本条件的 UPDATE、不写 `updatedAt`/`updatedBy`，成功 200 版本递增、并发被改则 409；`updateCommunity`/`updateBuilding` 无乐观锁，no-op 跳过 UPDATE 时间不变；测试断言（no-op 成功/no-op 并发冲突/实际修改并发冲突）已列入 Spec。**Spec Review 状态同步为通过，Design Ready 达成；仍未 Coding Ready。** 下一步：确认接口路径与 `operationId`（Spec 已附提案）→ 同步并 Review OpenAPI/Client、Quality/Traceability → Coding Readiness → 编码单独授权。B03 继续部分完成。
- **2026-10-07 契约传播与 Coding Readiness：** 按负责人“按照 API 契约来，要符合规范”的指示确定接口命名；OpenAPI `check:openapi -- --format json` 通过，0 errors/69 warnings；生成 Client 两次 SHA-256 一致。新增 TEST-PROP-001、TEST-SEC-014、TEST-CON-006、TEST-UAT-004 并映射 AC-052，Traceability FR-ADM-013 行完整，P016-B03-04b ExecPlan 已建立。**Coding Readiness=Ready**；未编码，等待负责人单独授权。
- **2026-10-07 实施完成（负责人授权编码后）：** 实施（见上方"实施范围与文件清单"，全部落实）：后端 `getCommunityLastEdit` 聚合端点（community 缺失按契约 500 `LEDGER_UNAVAILABLE` 防御）、SecurityConfig 精确 matcher ROLE-001/002、三方法 no-op（unit 用仅含 id+version 的干净实体保留版本条件 UPDATE 与 409；area 用 compareTo 消除 scale 差异）、前端卡片四态与 Asia/Shanghai 展示。验证（JDK 17 + Testcontainers）：`PropertyLedgerIntegrationTest` 12/12（新增 6）、`SecurityIsolationIntegrationTest` 18/18（新增 1）、**Java 全量 897/897 BUILD SUCCESS**、Web 定向 4/4、全量 253/254（唯一失败为既有 P012 旧 Token 断言）、typecheck/lint 0 error/build 通过。导入 upsert 未改代码（既有实现即"实际变化才刷新"），测试以事务内 `set_config` 设置 RLS 上下文后直调验证三场景。实施前复核副作用核查四项仍为零。证据 `evidence/P016-B03-04b-evidence.md`；未提交推送。**待负责人隔离环境验收（TEST-UAT-004），验收通过前不计交付、B03 保持部分完成。**

## 实施与退回修正记录

- **2026-10-07 实施完成（负责人授权编码后）：** 按 ExecPlan 完成后端聚合端点/精确 matcher/三方法 no-op、前端卡片四态；首次验证 Java 全量 897/897、Web 定向 4/4 与全量 253/254（唯一失败为既有 P012 旧 Token 断言）、typecheck/lint/build 通过，证据 `evidence/P016-B03-04b-evidence.md`。
- **2026-10-07 负责人代码核查退回（两项代码问题、一项测试缺口、一处文档过期）：** ①房屋 no-op 响应回传滞后 version；②并发机制测试未设 RLS 上下文，0 行可能是 RLS 拒绝而非版本冲突（假阳性）；③缺 last-edit 跨 Tenant/Community 负向测试；④Spec/B03 主 Spec 残留"待复审/待确认"过期措辞。同日修正落实：
  - ①主代码修复：no-op 成功后 `unit.setVersion(读取值+1)`，响应携带库内新版本；服务层与集成测试双向断言响应 version 与数据库一致。
  - ②并发测试重写：`TransactionTemplate`（默认 READ COMMITTED，与应用事务一致）内 `set_config` 设置 RLS 上下文 → 事务内读取版本 → 另一连接提交实际修改 → 事务内过期版本 UPDATE 影响 0 行（GUC 已设、行可见，0 行只能来自版本条件不匹配，排除 RLS 假阳性）；并新建 `PropertyLedgerApplicationServiceTest`（mock Repository，先例 OwnerAccountApplicationServiceTest）确定性覆盖服务层 409 分支（no-op 与实际修改两路径）、no-op 实体仅含 id+version、no-op 响应新版本、community/building 同值跳过写入。
  - ③`SecurityIsolationIntegrationTest` 新增 `ledgerLastEditDoesNotLeakTenantBLedgerTimestamps`：Tenant B 三表 updated_at 设 2031 哨兵（含防种子失效对照断言），A 租户 ROLE-001 查询结果必须早于哨兵；同 Tenant 单 Community（BR-006）下 community 维度与 tenant 维度在聚合 SQL 显式条件中一并覆盖。
  - ④本文与 B03 主 Spec 的过期"待复审/待确认"措辞修正为带日期的历史记录。
  - 修正后验证（JDK 17）：定向 `PropertyLedgerApplicationServiceTest` 4/4、`PropertyLedgerIntegrationTest` 12/12、`SecurityIsolationIntegrationTest` 19/19（合计 35/35）；**Java 全量 902/902 BUILD SUCCESS**（897 基线 + 修正轮新增 5 项）。前端未改动，Web 验证结果沿用首轮记录。
  - 仍未执行：负责人隔离环境验收（TEST-UAT-004）；验收通过前 04.b 不计交付、B03 保持部分完成；未提交推送。

## 隔离环境验收与收口

- **2026-10-07 隔离环境 HTTP 验证（TEST-UAT-004，负责人委托 agent）：** 真实 JAR + 一次性隔离库真实 HTTP 验证——步骤 1（ROLE-001 读取单字段 ISO 8601 UTC）、步骤 2（实际变更时间前进）、步骤 3（同值再存时间不变且响应版本与库内一致）、步骤 5（ROLE-003/004 403、匿名 401）通过；步骤 4 停库场景首轮脚本把客户端等待超时误计通过（作废），补充专项验证确认约 60 秒后服务端返回真实 HTTP 500，但错误体为 Tomcat 默认 HTML 非 Problem Details JSON（全局异常处理对基础设施异常的覆盖缺口，影响所有 API，超出 04.b 范围，登记待负责人决策）。明细见 `evidence/P016-B03-04b-evidence.md`；隔离环境已清理，常驻演示库零写入。
- ~~**待负责人完成（TEST-UAT-004 剩余）**~~：2026-10-07 负责人浏览器手动确认通过（页面正常显示北京时间、失败不可用态与重试、恢复后显示正常）。测试暴露的两个超出 04.b 范围的缺口已另行登记：①全局异常处理对基础设施异常（Hikari 连接失败、Spring Session JDBC filter 路径）返回 Tomcat HTML 非 Problem Details；②前端 API 请求无统一超时（挂起时页面停留 loading）。均不阻塞 04.b，待负责人决策排期。
- **收口结论：** TEST-UAT-004 完整通过（HTTP 验证 + 负责人页面确认），**04.b 已完成并计交付**。AC-052 全口径（聚合/手工与导入编辑/no-op/并发/隔离/角色/失败语义）均有自动化与真实 HTTP 证据；Deferred 的入住率/分类统计不在本 Candidate 范围。
- **归档（2026-10-07）：** 随 B03 批次关闭归档至 `tasks/completed/`；ExecPlan 归档至 `docs/plans/completed/`。
