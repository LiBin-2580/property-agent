---
title: M2 身份与基础台账落地计划
plan_id: P003
status: Completed
version: 0.2.0
owner: 项目负责人
reviewers:
  - 纵向业务负责人
created_at: 2026-08-13
last_updated: 2026-08-19
scope:
  - identity/property/importjob 三个后端模块（内部账号、台账、Excel 导入）
  - 业主账号与业主端登录入口
  - 管理端账号/台账/导入页面与业主端房屋摘要骨架
  - 租户隔离四层防线前三层完整落地、第四层跨 Tenant 负向测试启动
out_of_scope:
  - 任何 Agent、客服对话、工单、账单、催缴功能
  - 业主端消息/账单/报修功能（PAGE-OWN-001 仅房屋摘要骨架）
  - L2 审批、Outbox 定时调度、Agent Tool API
  - 性能压测执行、真实 MiMo 联调
governing_document: docs/09-delivery-plan.md（M2 里程碑）
---

# M2 身份与基础台账落地计划

## 1. 目标与最终结果

本计划执行 Delivery Plan 的 M2 里程碑，完成 US-001（初始化物业组织与基础台账）与 US-002（业主登录与自助查询）的人工部分，把 M1 的工程底座推进为第一个可观察的业务闭环。

完成后应当达到以下可观察结果：

1. 经理登录管理端后可以：创建内部账号并授予一个或多个角色、维护 Community/楼栋/房屋台账、维护业主联系人与房屋绑定及唯一主要缴费责任人、下载模板 → 上传 Excel → 查看逐行错误报告 → 整批确认导入，全部通过页面完成（`AC-001`、`AC-002`）。
2. 业主使用手机号与密码登录业主端，看到本人绑定房屋摘要（骨架）；业主账号由物业人员创建或导入生成（`AC-005`）。
3. 账号停用后会话立即撤销且不能登录或执行新操作（`BR-005`）；多角色账号按显式角色并集授权（`AC-002`）。
4. 租户隔离四层防线前三层完整落地：内部账号/业主跨 Tenant 访问被拒绝并写安全审计；`application_role` 下 RLS 覆盖 M2 全部新表；维修人员（`ROLE-004`）读取台账与账号数据被拒（`TEST-SEC-004` M2 阶段负向）。
5. 导入批次状态机 `STATE-IMP-001` 全部转换落地；任何阻塞错误不写入部分数据；经理确认携带 `Idempotency-Key`（`TEST-IMP-001/002`、`TEST-SM-001`、`TEST-CON-003`）。
6. `FR-ADM-001~010` 矩阵行满足，`AC-001~005`、`AC-028`（绑定与责任人部分）通过，功能完成级 DoD（Quality Spec §3.2）满足。

## 2. 当前工作区状态

- M1 工程底座已完成（P002，2026-08-12）：三服务可启动、Flyway V1~V3（三角色、Session 表、Tenant/Community 种子 + FORCE RLS）、`npm run verify` 与 CI 绿色（PR #9 合入 main，2026-08-13）。
- Git 分支：`feat/m2-identity-and-ledger`（2026-08-13 从 main 创建），工作区干净。
- `apps/server`：13 个 Spring Modulith 骨架模块已注册（含 `identity`、`property`、`importjob`、`workflow`、`shared`、`config`、`web`），Spring Boot 4.1.0 + Java 17 + Maven Wrapper 3.9.9 + MyBatis-Plus 3.5.17 + Flyway + Spring Session JDBC + Argon2id + CSRF + Problem Details 就绪；`TEST-MIG-001/004` 与 Modulith 结构验证全绿。
- `apps/web`：Vue 3.5.41 三端分区骨架 + `LoginPlaceholder.vue`、`admin/AdminHome.vue`、`owner/OwnerHome.vue` 占位页；`packages/api-client` 已从契约 v1.0.1 生成 16 文件。
- `infra/compose`：PostgreSQL 18.4 双库、MinIO、Nginx 就绪（MinIO 服务已起，Java 侧尚未接入 SDK）。
- P002 §13 遗留：SecurityContext A 方案（filter 验签后写认证）随 M2 `/internal/*` 端点落地。

## 3. 工作范围和明确不包含内容

### 3.1 包含

- `apps/server`：
  - `identity`：内部账号登录/退出/me/改密/管理员重置/停用/启用/多角色授权、停用撤销会话（`FR-ADM-001/002`，`FLOW-001`）；业主账号创建/更新/停用/启用/重置/登录（`FR-ADM-006`）；`/internal/*` serviceAuth 端点与 SecurityContext A 方案落地。
  - `property`：Community 查询与更新（`FR-ADM-003`）、楼栋与房屋维护（`FR-ADM-004`）、业主联系人与房屋绑定、主要缴费责任人唯一与时态历史（`FR-ADM-005/010`，`INV-003`）。
  - `importjob`：模板下载、上传（multipart、`.xlsx` ≤10 MiB、文件头校验）、私有对象存储存取、异步逐行校验、错误报告生成与下载、整批确认（`FR-ADM-007/008/009`，`STATE-IMP-001`，System Design §11）。
  - 最小 Outbox + Worker 任务领取骨架（ADR-010/System Design §10 最小子集）：用于导入异步校验；无定时调度（定时骨架按 Delivery Plan 在 M5 建立，本里程碑只做任务表、租约领取与 at-least-once 投递执行）。
  - 字段级授权框架：业主绑定范围、维修人员负向（`BR-002/003`，System Design §6.3）。
- Migration（`BLK-DEL-003` M2 部分，表名与关键字段见 §6 里程碑步骤）：
  - `identity`：内部账号、角色分配、业主账号；
  - `property`：楼栋、房屋、业主联系人、房屋绑定（时态关系）；
  - `importjob`：导入批次、逐行错误；
  - 全部新表启用 RLS Policy；唯一约束（登录标识 Tenant 内唯一、房屋编号 Community 内唯一、单 Community、主要缴费责任人唯一）与索引。
- `apps/web`：管理端 `PAGE-AUTH-001`（真登录）、`PAGE-ADM-001`（内部账号与角色）、`PAGE-ADM-002`（Community/楼栋/房屋）、`PAGE-ADM-003`（业主与房屋绑定）、`PAGE-ADM-004`（Excel 导入向导）、`PAGE-HOME-001`（骨架）；业主端 `PAGE-AUTH-002`（业主登录）、`PAGE-OWN-001`（房屋摘要骨架）。
- 测试：`TEST-IDN-001`、`TEST-IMP-001/002`、`TEST-SM-001`、`TEST-SEC-001~005`（M2 阶段口径见 §6）、`TEST-MIG-001~005`、`TEST-CON-001/002/003`。
- 文档：`docs/CURRENT.md`、`docs/00-index.md`、`CHANGELOG.md`（用户可见变化）、追踪矩阵状态同步。

### 3.2 明确不包含

- Agent 行为、客服对话、知识库（M3/M4）、工单（M5）、账单与缴费（M6）、催缴（M7）、审批与审计页面（M8）。
- 业主端消息、账单、报修页面（后续里程碑交付；`PAGE-OWN-001` 仅骨架）。
- 维修工单数据范围的正向验证（工单实体 M5 建立；M2 只做台账/账号读负向）。
- `AC-028` 的账单字段可见性（账单实体 M6 建立；M2 只验收绑定与责任人部分：唯一性、切换可追溯）。
- 定时调度、真实 MiMo 联调、性能压测执行。
- 契约变更：M2 按 Active 契约 v1.0.1 实现，不修改 `docs/06-api-contract.yaml`；如实现中发现契约冲突，按 §8 变更传播规则处理。

## 4. 关键约束和权威事实来源

- 需求与场景：PRD `US-001/US-002`、`FR-ADM-001~010`、`AC-001~005`、`AC-028`、`BR-001~007`、`BR-023`。
- 领域：Domain Model `ENTITY-IDN-001~003`、`ENTITY-PROP-001~004`、`ENTITY-IMP-001`、`STATE-IMP-001`、`INV-001~003`、`INV-005`、§7 幂等并发审计、§8 删除与归档（账号停用代替删除、绑定失效代替删除）。
- 流程与页面：Product Design `FLOW-001/002`、`PAGE-AUTH-001/002`、`PAGE-ADM-001~005`、`PAGE-HOME-001`、`PAGE-OWN-001`、§6 通用页面状态。
- 架构与工程：System Design §6（服务端 Session/Argon2id/CSRF/可信上下文/字段级授权）、§7（四层防线/约束索引/角色边界）、§8（UUID 主键/UTC/金额精度/version/事务/不可变/Migration 只前进）、§9（幂等键/乐观并发/业务唯一键）、§10（Outbox/任务租约）、§11（对象存储/Excel 导入限制）、§12（API 前缀/轮询/Problem Details）。
- 决策：ADR-005（无 Redis）、ADR-009（RLS）、ADR-010（Outbox）、ADR-011（MyBatis-Plus）、ADR-012（单机拓扑/服务端 Session）、ADR-013（serviceAuth）。
- API：`docs/06-api-contract.yaml` v1.0.1 tag `auth`/`admin-accounts`/`community`/`imports`/`files`，共 44 个操作（tag 统计口径：auth 7、admin-accounts 7、community 22、imports 7、files 1；M2 各步骤计划实现其中 39 个，另在 M2-2 落地契约 community tag 下的只读业主账号 2 个 `listOwnerAccounts/getOwnerAccount`；`ownerMe`/`ownerLogout` 在 M2-4 实现（修订：原口径"随后续里程碑"已改，见 §12 发现）；`downloadFile`（files tag，工单附件）留后续里程碑；§6 各步骤列出）；Controller 与前端类型不得手写重复契约。
- 质量：Quality Spec §3.2（功能完成级 DoD）、§5~11 对应测试层级与编号。
- 编码与视觉：`docs/coding-conventions.md`（Java/前端命名、分层、组件、状态）、`docs/design-system.md`（视觉 token 与 EP 主题映射；token 一律从 tokens.css 取值，禁止硬编码色值/间距/字号）。
- 交付：Delivery Plan M2 节（范围、交付物、自动检查、人工验收、回归范围、完成定义）。

## 5. 目标目录或受影响文件

- 新增/实现：`apps/server/src/main/java/com/propertyagent/server/{identity,property,importjob,workflow,shared,config,web}/**`、`apps/server/src/main/resources/db/migration/V4~V6`、`apps/server/src/test/**`（对应测试类）。
- 前端：`apps/web/src/{admin,owner,shared,stores,router}/**`（登录页、账号/台账/导入页、业主首页骨架）。
- 依赖（新增生产依赖，需项目负责人确认，见 §13）：Apache POI（xlsx 流式读写）、MinIO Java SDK（对象存储客户端）。
- 文档：`docs/CURRENT.md`、`docs/00-index.md`、`CHANGELOG.md`、本文件；`docs/traceability-matrix.md` 仅当矩阵行状态需要更新时同步（预期保持 Ready）。
- 不修改：`docs/06-api-contract.yaml`（除非按 §8 触发变更传播）、`infra/**`（除非发现环境缺陷）、任何其他 Active 文档的业务事实。

## 6. 里程碑与实施顺序

每步必须满足 §7 门禁；涉及 Migration 的步骤通过 `TEST-MIG-001`（空库）与 `TEST-MIG-004`（RLS）；涉及 API 的步骤通过 `TEST-CON-001/002`；每步完成执行 `npm run verify` 并保持全绿。

所有步骤的代码与样式实现遵循 `docs/coding-conventions.md` 与 `docs/design-system.md`（均 Active，自 M2-1 起生效）。

### P003-M2-1 identity 模块与内部账号认证

1. Migration `V4__identity_internal_accounts.sql`：`internal_account`（UUID 主键、tenant_id、community_id、username Tenant 内唯一、display_name、password_hash Argon2id、status ACTIVE/DISABLED、version、审计时间）、`role_assignment`（account_id、role V1 五角色枚举、effective_from、effective_to）；RLS Policy + 索引；`TEST-MIG-001/003/004`。
2. 实现 `internalLogin`（失败统一"账号或密码错误"、连续异常写安全审计、成功后建立 Tenant/Community/角色可信上下文）、`internalLogout`、`internalMe`、`changeOwnPassword`（校验旧密码）、`resetInternalPassword`、`createInternalAccount`、`getInternalAccount`、`listInternalAccounts`、`updateInternalAccount`、`disableInternalAccount`（事务内撤销该账号全部 Session）、`enableInternalAccount`。
3. 多角色显式并集授权；`FLOW-001` 全链路（登录失败提示/首页授权导航/无权页面 403 状态）。
4. 前端：`PAGE-AUTH-001` 真登录页（替换占位）、`PAGE-ADM-001` 账号列表/创建/角色分配/停用/重置密码。
5. 验证：`TEST-IDN-001`（多角色并集正反例、停用撤销会话、改密/重置语义）；手工冒烟：经理登录 → 建号 → 授权 → 退出 → 停用后登录被拒。

### P003-M2-2 property 模块与基础台账

1. Migration `V6__property_ledger.sql`：`owner_account`（identity 事实，V6 建表按版本统一管理）、`building`（name、code Community 内唯一，契约 code 可空）、`property_unit`（name 房屋编号 Community 内唯一、area NUMERIC(10,2) 固定精度、remark、building_id 携带租户维度外键；**按契约实现，P003 原描述的 unit_no/floor/location/收费关联字段废弃**）、`owner_contact`（name、phone Tenant 内唯一）、`owner_contact_unit`（联系人↔房屋多对多关联，契约 unitIds/units 要求）、`property_owner_binding`（unit_id、owner_account_id、is_primary_payer、effective_from/effective_to DATE，同房屋同刻唯一主要缴费责任人部分唯一索引）；RLS Policy + 索引；`TEST-MIG-001/003/004`。
2. 实现 `getCommunity`、`updateCommunity`（V1 单 Community，不提供切换）、`createBuilding/updateBuilding/listBuildings`、`createUnit/updateUnit/listUnits`、`createOwnerContact/updateOwnerContact/listOwnerContacts`、`createBinding/updateBinding/terminateBinding/listUnitBindings`；绑定变更记录生效时间与历史（`INV-003`，历史不覆盖）。
3. 字段级授权：维修人员（`ROLE-004`）调用台账接口一律 403（`BR-003`，`TEST-SEC-004` M2 阶段负向）。
4. 前端：`PAGE-ADM-002`（Community 信息/楼栋/房屋树形维护）、`PAGE-ADM-003`（业主联系人、绑定关系、主要缴费责任人指定与切换展示历史）。
5. 验证：绑定唯一性/时态切换集成测试；手工冒烟：建楼栋房屋 → 建联系人 → 绑定两个业主账号 → 指定主要责任人 → 切换后历史保留。

### P003-M2-3 importjob 模块与 Excel 导入

1. Migration `V6__import_batch.sql`：`import_batch`（status UPLOADED/VALIDATING/INVALID/READY/CONFIRMED/FAILED、template_version、object_key、行数/错误数/新增更新冲突摘要 JSONB、created_by、version、Idempotency-Key 幂等表）、`import_error`（batch_id、row_no、field、error_code、message）；RLS Policy；幂等表按 System Design §9.1（同 Key 同请求返首次结果、不同请求冲突、处理中返回执行状态）。
2. 最小 Outbox + Worker 任务领取骨架：任务表（`FOR UPDATE SKIP LOCKED` 租约领取、过期重领）、Dispatcher 线程；`uploadImport` 创建批次 + 登记任务返回 202 与批次资源 URL（`STATE-IMP-001` UPLOADED → VALIDATING）。
3. 实现 `downloadImportTemplate`（POI 生成模板、携带模板版本号）、`uploadImport`（multipart、扩展名/文件头/MIME、≤10 MiB）、`getImportBatch`、`listImportErrors`、`downloadImportErrorReport`、`revalidateImport`（INVALID → VALIDATING）、`confirmImport`（仅 READY、仅经理、携带 `Idempotency-Key` 与批次 version；单事务整批写入，任一失败 FAILED 且无部分数据）。
4. 校验规则：模板版本、必填字段、非法手机号、无归属楼栋、重复房屋（Community 内）、重复账号（Tenant 内）、现有冲突；逐行错误结构化存储；校验阶段不修改台账；原文件进入私有对象存储（服务端生成不可伪造 Key，MinIO SDK）。
5. 前端：`PAGE-ADM-004` 导入向导（下载模板 → 上传 → 轮询 2 秒 → 错误报告行级展示 → 阻塞错误禁用确认 → 摘要 → 二次确认 → 成功页批次与审计入口；`FLOW-002` 全链路与通用页面状态）。
6. 验证：`TEST-IMP-001`（合法数据整批导入）、`TEST-IMP-002`（阻塞错误不写入部分数据、重复项明确标出）、`TEST-SM-001`（全部转换 + 非法转换负向：非经理确认被拒、非 READY 确认被拒、FAILED 无部分数据）、`TEST-CON-003`（幂等键三态）；Worker 租约集成测试（`FOR UPDATE SKIP LOCKED`、at-least-once）。

### P003-M2-4 业主账号与业主端入口

1. 实现 `createOwnerAccount`、`updateOwnerAccount`、`disableOwnerAccount`（撤销会话）、`enableOwnerAccount`、`resetOwnerPassword`、`ownerLogin`（`BR-007`：业主身份不可进入管理端授权链；手机号 Tenant 内唯一为登录标识）。
2. 业主端可信上下文与数据范围：`ownerMe` 等查询仅返回绑定房屋（`BR-002`，客户端参数不扩大范围）。
3. 前端：`PAGE-AUTH-002` 业主登录页（手机号 + 密码）、`PAGE-OWN-001` 房屋摘要骨架（绑定房屋列表，账单/消息/报修摘要占位，后续里程碑接线）。
4. 验证：`TEST-SEC-005`（业主绑定范围：仅本人绑定房屋、ID 猜测统一不泄露存在性响应 + 安全审计）；手工冒烟：物业人员创建业主账号 → 业主登录 → 看到绑定房屋骨架。

### P003-M2-5a PAGE-ADM-005 业主账号管理页

1. 前端新增 `PAGE-ADM-005`（业主账号管理）：列表（`listOwnerAccounts` 分页 + `keyword` 手机号/姓名搜索）、创建（联系人下拉复用 `listOwnerContacts`，选中自动带入手机号可改，`createOwnerAccount` 提交 contactId/phone/password）、重置密码（`resetOwnerPassword`）、停用/启用（`disableOwnerAccount`/`enableOwnerAccount`，停用/启用均 confirm，停用提示撤销全部会话）。
2. 权限：路由 `meta.roles: [ROLE-001, ROLE-002]`；重置/停用/启用按钮仅 `ROLE-001` 渲染（契约 `x-roles` 细粒度，`FR-ADM-006` 管理端入口由本页补齐）。
3. 复用：生成 Client 既有操作（不改契约、不重新生成产物）、`shared/api/errors.ts` 错误码映射、`PAGE-ADM-001` 列表/创建/重置交互模式。
4. 防呆校验 + 后端应用层校验（决策 8）：创建时选中联系人后调 `listOwnerAccounts(keyword=联系人手机号)` 检查该联系人是否已有账号，命中则阻塞提交并提示；`createOwnerAccount` 同步加 `findByContactId` 校验（409 `DUPLICATE_KEY`，复用现有错误码，方案 B）；数据库唯一索引、契约错误码升级与导入路径对齐归 P003-M2-5 第 6 步。
5. 验证：前端 typecheck/lint/test/build 全绿；`npm run verify` 全绿；手工冒烟——ROLE-001 全功能可用、ROLE-002 无重置/停用/启用按钮、停用后业主登录被拒、已有账号联系人创建被阻塞。

### P003-M2-5 安全与隔离测试收口

1. `TEST-SEC-001~003`：内部账号、业主、导入入口跨 Tenant 越权负向（`AC-003`，审计事件含安全事件）；对象 ID 猜测统一响应。
2. `TEST-MIG-002/005`：增量升级（V3 → V6/V7/V8）与回滚验证（expand/contract 检查）。
3. `PAGE-HOME-001` 管理工作台骨架（授权导航分区，数据摘要 M8 接线）。
4. 前端冒烟：管理端六页 + 业主端两页加载/空/错误/无权限通用状态抽查；Nginx 同源代理下全链路 200。
5. 全量回归：`npm run verify`（含 CI 触发）全绿；`TEST-MIG-001~005` 全量通过。
6. 服务端彻底强制"一个联系人最多一个业主账号"（决策 8，文档驱动先行）：Migration `V8` 唯一索引（tenant_id, contact_id 全状态，兜底应用层并发窗口）；API Contract `createOwnerAccount` 错误码由 `DUPLICATE_KEY` 升级为 `CONTACT_ACCOUNT_EXISTS`（409）并重新生成 Client（`TEST-CON-001/002`），替换 M2-5a 方案 B 校验；PRD `FR-ADM-006` 与 Domain Model 登记不变量；导入校验（ImportValidationService 行级错误）/确认路径（ImportConfirmService 手机号复用逻辑）对齐新规则（"联系人不同但手机号相同"与"同一联系人不同手机号"两类冲突语义）；补集成测试（正例 + 负例 + 导入冲突）。

### P003-M2-6 M2 人工验收与文档传播

1. 按 Delivery Plan M2 人工验收执行并记录证据：US-001 完整链路（建账号 → 维护台账 → 下载模板 → 导入 → 错误报告 → 整批确认）、US-002 业主登录查看本人房屋、经理查看导入批次与审计入口。
2. 验收 `AC-001~005`、`AC-028`（绑定与责任人部分）并形成验收记录；纵向业务负责人独立复核。
3. 更新 `docs/CURRENT.md`（M2 完成、下一步 M3/M6 并行窗口）、`docs/00-index.md`（活跃计划）、`CHANGELOG.md`（M2 用户可见变化）；P002 归档到 `docs/plans/completed/`；`BLK-DEL-003` 记录 M2 部分关闭状态。

## 7. 编码或实施就绪门禁

1. 关联 Active 文档全部就绪：PRD（US-001/002、FR-ADM-001~010、AC-001~005、AC-028）、Product Design（FLOW-001/002，M2 页面 9 个：PAGE-AUTH-001/002、PAGE-ADM-001~005、PAGE-HOME-001 骨架、PAGE-OWN-001）、Domain Model（9 个实体、STATE-IMP-001、INV-001~003/005）、System Design（§6~§12 对应约束）、API Contract v1.0.1（5 个 tag 共 44 个操作，M2 计划实现其中 39 个）、Quality Spec（TEST 编号映射），追踪矩阵 87 行 Ready。
2. M2 不含 Agent 行为，Agent 相关检查不适用；无未解决 Blocking（`BLK-DEL-003` M2 部分由本计划 §6 Migration 细化关闭）。
3. 本 ExecPlan 经项目负责人确认（2026-08-13 批准）；§13 决策 1/2/3 经项目负责人确认（2026-08-13 批准）。
4. 每步完成满足 Quality Spec §5 门禁与 `npm run verify` 全绿；Migration 步骤通过空库/增量/RLS 测试；契约步骤通过 `TEST-CON-001/002`。

## 8. 变更传播规则

- 实现中发现契约与 Active 文档冲突：停止扩大修改，按 P001 §8 先更新权威文档（API 先改 `docs/06-api-contract.yaml` 再重新生成 Client），经项目负责人确认后继续。
- 状态机/权限/数据范围与 Domain Model 冲突：改 Domain Model → Product Design → API → 测试，顺序传播。
- 本计划范围调整：经项目负责人确认后修订本文件并更新 `docs/CURRENT.md`。
- 新依赖仅限 §13 已确认清单；任何追加依赖必须先记录决策并经项目负责人批准。

## 9. 验证和人工验收方案

- 自动：`TEST-IDN-001`、`TEST-IMP-001/002`、`TEST-SM-001`、`TEST-SEC-001~005`、`TEST-MIG-001~005`、`TEST-CON-001/002/003`；`npm run verify` 全绿；CI 绿色。
- 人工（Delivery Plan M2 人工验收 + Quality Spec §16）：
  1. 按 `US-001` 完整走一遍：建账号 → 维护台账 → 下载模板 → 导入 → 错误报告 → 整批确认；
  2. 按 `US-002` 业主登录查看本人房屋；经理查看导入批次与审计入口；
  3. 账号停用后会话撤销演示；跨 Tenant 越权负向演示。
- 回归范围：M1 全部（登录会话/RLS/验证命令/CI）；M2 变更影响后续全部里程碑，M3 起每个里程碑回归登录与台账基础查询。

## 10. 风险与恢复方式

| 风险 | 影响 | 应对 |
|---|---|---|
| Apache POI 解析 10 MiB 大文件内存占用高 | 导入卡顿/超时 | 采用 XSSF SAX 流式解析；数据行分页处理；恢复：回退任务 spec 重试 |
| 异步校验 Worker 与事务边界复杂 | 状态机/幂等缺陷 | 校验不占长事务（System Design §8.2）；Worker 副作用全部带幂等键；集成测试覆盖租约与 at-least-once |
| 主要缴费责任人唯一约束与时态切换竞争 | 唯一性破坏 | 部分唯一索引 + 事务内版本校验；负向测试覆盖并发切换 |
| 新依赖（POI/MinIO SDK）与 Spring Boot 4.1 兼容未验证 | 构建失败 | 依赖解析 Spike 先行；失败记录组合并请求决策，不擅自更换技术栈 |
| 前端轮询与通用页面状态实现偏差 | 验收不符 | 按 Product Design §6 十类状态逐页自查；页面随业务步骤交付时即验收 |
| MinIO 本地环境与对象 Key 策略缺陷 | 上传/下载失败 | 复用 M1 已就绪 compose 环境；Key 生成策略单元测试；失败重试幂等 |

## 11. 进度

- [x] 2026-08-13：创建本 ExecPlan（P003-M2），完成编码就绪检查（无未解决 Blocking）；创建分支 `feat/m2-identity-and-ledger`；项目负责人批准整体计划与 §13 三项决策（POI + MinIO SDK、最小 Outbox/Worker 骨架提前、AC-028/TEST-SEC 阶段口径）。
- [x] 2026-08-14：P003-M2-1 完成——Migration V4（internal_account + role_assignment + RLS）、11 个认证/账号 API、真登录页（PAGE-AUTH-001）、账号管理页（PAGE-ADM-001）；TEST-IDN-001 9/9、server 全量 23/23 绿，前端 typecheck/lint/test/build 绿。
- [x] 2026-08-16：P003-M2-2 完成——Migration V6（台账六表 + community.address + binding.terminated_reason，FORCE RLS + 唯一/部分唯一索引）、property 模块 15 个台账 API + identity 2 个只读业主账号 API（listOwnerAccounts/getOwnerAccount）、绑定唯一责任人切换与终止幂等（INV-003）、ROLE-004 台账负向 403、前端 PAGE-ADM-002/003（小区台账 + 业主联系人/绑定页）；PropertyLedgerIntegrationTest 6/6、Modulith 结构验证、server 全量测试与 `npm run verify` 全绿；登记 §12 发现 3（Modulith 命名空间）与 §13 决策 7（identity.api 暴露面）。
- [x] 2026-08-16：P003-M2-3 完成——Migration V7（import_batch + import_error + idempotency_record，FORCE RLS + 幂等键唯一约束）、7 个契约操作（模板下载/上传/校验状态/错误分页/错误报告下载/确认/批次详情，上传 202 + Worker 异步校验）、最小 Outbox/Worker 骨架（workflow_task + SKIP LOCKED 租约 + at-least-once + TaskHandler 路由）、POI 流式 SAX 解析与模板往返、MinIO 对象存储接入、幂等键三态、前端导入向导页（PAGE-ADM-004）；ImportIntegrationTest 5/5、MigrationTest 4/4、Modulith 与 `npm run verify` 全绿；登记 §12 发现 4—10。2026-08-17 完成真实环境联调与遗留修复（发现 11—15：数值单元格 NPE、模板唯一性批注、http.ts 从未引用、MinIO 凭证缺省、local profile 凭据错配），全链路端到端验证通过；§14 补 M2-3 Review 结论。
- [x] 2026-08-17：P003-M2-4 完成——业主账号全生命周期（create/update/disable/enable/reset）、业主登录体系（ownerLogin/ownerLogout/ownerMe，BR-007 收口：/auth/internal/** ROLE-001~004、/auth/owner/** ROLE-005、/owner-accounts 写端点按契约 x-roles 门禁）、ownerMe 仅返回本人绑定房屋（BR-002，身份域消费 property 绑定数据）；前端 PAGE-AUTH-002 业主登录页、PAGE-OWN-001 房屋摘要骨架、ownerAuth store 与双身份会话互斥路由守卫；OwnerPortalIntegrationTest 16/16（TEST-SEC-005：绑定范围/存在性不泄露/会话撤销/BR-007 负向/CSRF 精确断言/并发幂等/429 限流）、IdentityIntegrationTest 10/10、server 全量 50/50、Modulith 结构验证与 `npm run verify` 全绿；ownerMe/ownerLogout 在 M2-4 落地（修订 §4 口径，见 §12 发现 16）；登记 §12 发现 16（OwnerUnitQueryService 接口下沉破环，偏离假设 3）、17（P002-M1-6 Mock 网关测试 WinError 10053 偶发，修复后稳定）与 18（登录 429 限流落地，假设 8 观察关闭）。
- [x] 2026-08-18：P003-M2-5a 完成（PAGE-ADM-005 业主账号管理页 + 决策 8 方案 B 后端校验）——前端 `OwnerAccountsPage.vue`（列表/关键词搜索/分页/绑定房屋 hover 展开/创建选联系人自动带入手机号/重置/停用/启用，按钮级权限 ROLE-001）、路由 `admin-owner-accounts`（ROLE-001/002）与 AdminLayout 菜单接线；后端 `createOwnerAccount` 增加 `findByContactId` 联系人唯一校验（409 DUPLICATE_KEY，方案 B，决策 8 ①）；`OwnerPortalIntegrationTest` 补负例并新增无账号联系人夹具（CONTACT_4，修复旧用例误用已建账号联系人），16/16 全绿；server 全量 51/51、`npm run verify` 全绿。决策 8 ②（Migration V8 唯一索引 + 契约错误码 CONTACT_ACCOUNT_EXISTS + 导入对齐）留在 M2-5 第 6 步。
- [x] 2026-08-19：P003-M2-5 完成（安全与隔离测试收口，任务 spec `tasks/P003-M2-5-security-isolation.md` 经项目负责人批准）——① 决策 8 彻底强制（执行先行）：Migration V8 唯一索引 `(tenant_id, contact_id)`（文件头含人工排查 SQL 指引）、契约 v1.0.2（createOwnerAccount 409 双码、ProblemDetails 枚举加 `CONTACT_ACCOUNT_EXISTS`、修订记录）并重新生成 Client、应用层错误码替换（方案 B → CONTACT_ACCOUNT_EXISTS）+ `createWithPlaceholderPassword` 兜底校验、导入行级联系人维度校验（findContactByPhone + findByContactId → DUPLICATE_ACCOUNT）、confirm 重校验防御拦截确认（STATE_CONFLICT 保留 READY，兜底 FAILED 仅并发窗口可达）、`errors.ts` 映射；文档登记（PRD FR-ADM-006 v1.0.2、Domain Model INV-015 + ENTITY-IDN-002/§4/§8 v1.0.1、追踪矩阵 v1.0.3、Quality Spec §10 v1.1.1）；② TEST-SEC-001~003：新建 `SecurityIsolationIntegrationTest`（4 用例：内部账号读写 B 对象 404 逐字段一致、业主 403 逐字段一致 + me 不泄露、导入四端点 404；`security_event` 结构化安全日志断言含 operatorId/targetId/action/result=DENIED）；③ TEST-MIG-002/005：增量升级（V3 基线 → 种子保留 + V8 索引）、expand/contract 回滚演练（独立容器，重复 contact 数据升级失败→清理→成功；drop 索引→重复可插→重建失败→清理→重建成功）；④ PAGE-HOME-001 管理工作台骨架（授权导航分区 5 卡片按角色过滤 + 数据摘要占位 M8 接线）；⑤ `npm run verify` 全绿（Java 60 测试含 TEST-MIG-001~005、前端 4 项、TEST-CON-001/002、Python 3 项）；TEST-SEC 实现注记：业主（ROLE-005）无对象 ID 端点，越权 403 由 SecurityConfig 授权层拦截，不泄露存在性断言按 403 语义执行（spec 步骤 6.1 原文为 404，实现核对后以逐字段一致为核心验收意图）。M2-5 步骤 4 人工冒烟（八页通用状态 + Nginx 全链路）随 M2-6 人工验收执行。
- [x] 2026-08-19：P003-M2-6 完成（M2 人工验收与文档传播，任务 spec `tasks/P003-M2-6-m2-acceptance-docs.md` 经项目负责人批准）——US-001 完整链路 HTTP 层真实执行通过（建客服账号 → 维护台账 → 下载模板 → 坏批次 INVALID（DUPLICATE_UNIT 精确命中、错误列表与报告可下载、零落库）→ 修正批次 READY → confirm CONFIRMED created=2 → 台账核对 2 楼栋/2 房屋/2 联系人/2 账号，重复行无污染）；US-002 业主登录 + 本人房屋摘要（isPrimaryPayer）通过；停用撤销会话演示通过（reset → 登录 200 → disable 204 → 会话立即 401 → 重登录 401）；跨 Tenant 越权负向抽查通过（契约端点 4 项随机 ID 全部 404 不泄露）；AC-001~005、AC-028（绑定与责任人部分）验收记录完成（见 `evidence/P003-M2-6-evidence.md`）；`GET /units/{id}` 500 观察项评估并扩大登记为发现 19（`GET /buildings/{id}`、`GET /owner-contacts/{id}` 同族，均无契约端点返回 500，不修）；文档传播完成（CURRENT/00-index/Delivery Plan/CHANGELOG/System Design §16.2 五处同步，P003 归档 completed/，`BLK-DEL-003` M2 部分关闭）。M2 里程碑完成（纵向业务负责人独立复核 2026-08-19 完成：opencode 受项目负责人委托代执行，独立实测抽查全部通过、无 Blocking，结论入档，见 §14 与 `evidence/P003-M2-6-evidence.md`）。

## 12. 发现与意外

（执行过程中记录与原假设不一致的代码行为、Bug、环境限制或工具错误，附简短证据。）

- **发现 1（RLS 注入缺失根因，2026-08-14）**：MyBatis-Plus 3.5.6 `BaseMapper.selectOne(wrapper)` default 方法路径**不触发** `MybatisPlusInterceptor`（`InnerInterceptor.beforeQuery` 仅被 `selectList` 等 `executeForMany` 路径调用，诊断栈证：`MybatisMapperMethod.executeForMany` → `DefaultSqlSession.selectList` → `Plugin.invoke`）。登录事务内 `set_config('app.tenant_id', ..., true)`（事务局部）结束后，PostgreSQL 自定义 GUC 回退为**空串 `''` 而非 NULL**（实验：登录前 `current_setting(..., true)`=`[null]`，登录后=`[]`）；HikariCP 复用该连接处理后续请求，若查询未走 TSI 注入（如 `findByUsername` 用 `selectOne`），RLS policy `tenant_id = current_setting('app.tenant_id', true)::uuid` 对空串强转抛 `invalid input syntax for type uuid: ""`（实验复现与 createAccount 完全一致）。修复：仓库查询改 `selectList(...).last("LIMIT 1") + stream().findFirst()` 触发 TSI 注入；全部主代码查询禁用 `selectOne`（grep 校验清零）。另注：pgjdbc 42.7.11 `setObject(UUID)` 正确走 `setUuid` 私有路径（javap 验证），`setString` 绑定 uuid 列抛 `operator does not exist`，已排除该方向。
- **发现 2（乐观锁插件缺失，2026-08-14）**：`internal_account.version` 带 `@Version`（乐观锁），未注册 `OptimisticLockerInnerInterceptor` 时 `updateById` 抛 `BindingException: Parameter 'MP_OPTLOCK_VERSION_ORIGINAL' not found`。修复：`MybatisPlusConfig` 注册该插件（bean 顺序 tenantSqlInterceptor 在前）。
- **发现 3（Modulith 跨模块访问需显式命名空间，2026-08-16）**：property 模块经 Application Service 互调 identity（P003 §6 M2-2 步骤 2 第 2 条、coding-conventions §2.1"只经 Application Service 互调"），Spring Modulith 2.1 `verify()` 报 `Module 'property' depends on non-exposed type`：2.x 已移除 1.x 的 `api`/`spi`/`public` 包名推断，跨模块类型必须显式 `@NamedInterface` 标注（`identity/api/package-info.java` 标 `@NamedInterface("api")`）。修复：新增 `identity/api/` 命名空间（`OwnerAccountQueryService` 接口 + `OwnerAccountBrief` record），property 只依赖该命名空间，identity 内部实现与 DTO 不暴露。
- **发现 4（Worker 无 HTTP Session，须手动重建 RLS 上下文，2026-08-16）**：Worker 定时领取执行不走 HTTP 认证过滤器，`TenantContext` 不在 SecurityContextHolder；`workflow_task` 表不启用 RLS（Worker 跨租户领取，无需显式租户条件）。修复：任务记录冗余 `tenant_id/community_id`，WorkerDispatcher 执行 handler 前用其重建 `TenantContext`（SecurityContextHolder.setAuthentication）供 `TenantSqlInterceptor` 注入。
- **发现 5（confirmImport 跨模块写入，2026-08-16）**：导入确认要写台账（building/property_unit/owner_contact/绑定）与账号（owner_account），按 Modulith 规则须经 `property.api` 命名空间暴露写入接口。修复：新增 `property/api/PropertyLedgerImportService`（`@NamedInterface("api")`），importjob 只依赖该接口。
- **发现 6（Worker 领取必须事务内 SELECT FOR UPDATE SKIP LOCKED + 置 RUNNING，2026-08-16）**：行锁随 SELECT 语句提交立即释放；若领取与置 RUNNING 不在同一事务，并发 Worker 可重复领取同一任务（提交后锁释放、状态仍是 PENDING）。修复：`claim` 加 `@Transactional`，`claimBatch`（原生 SQL `FOR UPDATE SKIP LOCKED`）与 `markRunning`（带 RUNNING 前置条件的 UPDATE）同事务执行，updated==0 视为已被并发领走。
- **发现 7（XSSF SAX 解析会跳过表头行，模板版本单元格漏读，2026-08-16）**：`XSSFSheetXMLHandler` 的 `SheetContentsHandler` 若在 `endRow` 里先判断 `currentRow <= 0` 跳过，模板版本单元格（Row 0 / Excel 第 1 行 I 列）会漏读，`TEMPLATE_VERSION_UNSUPPORTED` 误报。修复：`endRow` 必须先读取版本单元格再执行跳过逻辑。
- **发现 8（JSONB 列经 MP String 绑定报类型错误，需 PGobject 显式 jsonb，2026-08-16）**：`import_batch.summary`、`workflow_task.payload`、`idempotency_record.response` 为 jsonb；MyBatis-Plus 对 String 参数按 `varchar` 绑定，报 `column ... is of type jsonb but expression is of type character varying`。修复：新增 `JsonbStringTypeHandler`（PGobject 显式 `setType("jsonb")`），JSONB 实体字段标注 `@TableField(typeHandler=...)`。
- **发现 9（handler 路由不能靠 bean 名，2026-08-16）**：`WorkerDispatcher` 按 `TaskHandler.type()` 建路由表（`getBeansOfType` 遍历取 `type()`），依赖 bean 名不可靠（Spring 代理/命名策略会改变 bean 名）。
- **发现 10（RLS 空串强转崩溃 + 事务注入边界 + 自调用事务失效 + 幂等 RUNNING 与 NOT NULL 冲突，2026-08-17）**：四连根因，ImportIntegrationTest 定位：
  1. **custom GUC 未激活是空串不是 NULL**：PG 语义——custom GUC（`app.tenant_id`）一旦在会话/事务中被 `set_config`/`SET` 过，之后"未激活"状态回退为空串 `''`（非 NULL）；连接池复用该连接后，任何未注入上下文的 SQL 遇 RLS policy `current_setting('app.tenant_id', true)::uuid` 抛 `invalid input syntax for type uuid: ""`（裸 JDBC `setObject(UUID)`/`PGobject` 复现均指向该错，一度误导为参数绑定问题；pgjdbc 反编译排除绑定因素）。修复：V3/V4/V6/V7 全部 RLS policy 改 `NULLIF(current_setting(..., true), '')::uuid`；`TenantSqlInterceptor` 注释同步更正（原"未设置返回 NULL"假设错误）。
  2. **注入只在活动事务生效**：`TenantSqlInterceptor` 仅当 `isSynchronizationActive()` 时注入；Worker/导入校验等非 HTTP 路径的查询若不开启事务，池化连接上遇空串 RLS 静默 0 行。修复：`ImportValidationService.validate`、`ImportApplicationService.confirm` 加 `@Transactional`。
  3. **REQUIRES_NEW 自调用失效**：`ImportConfirmService.confirm`（非事务）同 class 直调 `markFailed`（`@Transactional(REQUIRES_NEW)`），代理不生效，FAILED 更新落在外层已 rollback-only 事务内随回滚丢失（批次停留在 READY）。修复：`markFailed` 迁移至独立 bean `ImportBatchStateService`（REQUIRES_NEW 真正生效）。
  4. **幂等 RUNNING 记录与 NOT NULL 冲突**：`tryInsertRunning` 插入 RUNNING 时 `response` 为空，违反 V7 的 `response JSONB NOT NULL`，幂等抢占事务 aborted。修复：V7 改 `response JSONB`（可空，RUNNING 为空、COMPLETED 写入快照）；`complete` 改用 Mapper 原生 `@Update` SQL（`#{response, typeHandler=JsonbStringTypeHandler}`）——MP `Update.set(column, value, mapping)` 的 mapping 参数不支持 typeHandler 类名写法（解析为 `#{...,类名}` 语法错误）。
  5. **测试回归**：M2-3 引入 MinIO SDK 后，`PropertyLedgerIntegrationTest`/`IdentityIntegrationTest` 上下文启动失败（`AccessKey and SecretKey must not be empty`）——新增依赖触发的既有测试回归，两测试类加 `@MockitoBean MinioClient`。
  6. **FAILED 终态可验证**：修复后 `confirmNegativeCases` 的损坏文件场景（400 INVALID_FILE + 批次 FAILED + 零部分数据）、`blockingErrors` 6 类错误码（预置存量账号触发 DUPLICATE_ACCOUNT）全部按契约断言通过。
- **发现 11（XSSFSheetXMLHandler null DataFormatter 遇数值单元格 NPE，2026-08-17）**：真实用户 Excel（面积列 `type=n` 数值单元格，如 89.5）在 Worker 解析时抛 `Cannot invoke "DataFormatter.formatRawCellContents(...)" because "this.formatter" is null`，批次停在 VALIDATING、用户侧"无反应"。根因：`XSSFSheetXMLHandler(styles, strings, contents, null, true)` 第 4 参传 null。测试未抓到：`fillTemplate` 助手把面积写为字符串单元格（type=s），与真实用户输入行为不符。修复：传 `new DataFormatter(Locale.ROOT)`；`fillTemplate` 改为数字写数值单元格、非数字文本保持文本单元格（同时覆盖两条路径）。
- **发现 12（模板未说明房屋编号小区内唯一，用户按楼栋习惯重复编号，2026-08-17）**：真实用户按"每栋楼都有 101"的习惯填模板（1 号楼 101 与 2 号楼 101 并存），整批 8 行 DUPLICATE_UNIT（契约与 V6 `uq_unit_name_community` 要求 Community 内唯一）。校验行为符合契约、非 Bug；修复：模板表头"房屋编号"列单元格批注补充唯一性提示（"小区内必须唯一，不同楼栋也不能重复，建议形如 1-101"），批注不参与解析。
- **发现 13（前端 CSRF/throwOnError 配置从未生效——http.ts 未被引用，2026-08-17）**：`apps/web/src/shared/api/http.ts`（决策 5 的拦截器与 `throwOnError: true` 配置）自创建起从未被任何模块 import（`git log -S "shared/api/http"` 无命中、全 src 无匹配、main.ts 无）。后果：① 默认 `createConfig` 无 `throwOnError`（false）→ 403/404 等非 2xx 不抛错、`data` 为 undefined → 页面静默无反应；② POST 不带 `X-XSRF-TOKEN` → `csrf.spa()` 拒绝 → 所有写操作 403 被吞。登录能通过（`/api/v1/auth/internal/login` 在 CSRF_IGNORE 白名单）造成"能进系统但功能全失灵"的假象。修复：`main.ts` 顶部 `import '@/shared/api/http'` 使配置全局生效；真实环境 curl 复现（无 token 403 → 有 token 通过）后全链路验证通过。约束：生成 Client 产物提交 + http.ts 全局生效需保持（TEST-CON-002 门禁）。
- **发现 14（MinIO 凭证无默认值导致真实环境 bucket 不可用，2026-08-17）**：`application.yml` 的 `MINIO_ACCESS_KEY/MINIO_SECRET_KEY` 默认空串、`start-dev.ps1` 未注入、`.env.example` 缺项 → 后端空凭证连 MinIO，`bucketExists` 认证失败，上传一律 400。修复：application.yml 默认 `minioadmin/minioadmin`（与 compose root 凭证一致，注释声明本地/演示占位、部署必须覆盖）、start-dev.ps1 注入、.env.example 补项。连带发现存储故障被误包装为 `INVALID_FILE`（用户误导），`upload` 的 IOException 改为 `INTERNAL_ERROR` 500（"对象存储服务暂不可用"）。
- **发现 15（application-local.yml 写死错误 MinIO 凭据，IDE 启动即 500，2026-08-17）**：IDE（IntelliJ，`-Dspring.profiles.active=local`）启动时 `application-local.yml` 的 `app.object-storage.access-key: root / secret-key: root123` 覆盖主配置默认值，与 MinIO 容器实际 root 凭证（`MINIO_ROOT_USER/PASSWORD` 默认 minioadmin/minioadmin）不符 → bucketExists 认证失败 → 上传 500（发现 14 改造的 INTERNAL_ERROR 分支精确命中）→ 前端"系统繁忙，请稍后重试"。根因：local 文件注释假设"compose 默认 root/root123"与 compose 实际默认不一致（`.env` 无覆盖时取 compose 默认 minioadmin）。修复：local 文件改 minioadmin/minioadmin 并更正注释；验证：local profile 起 8082 实例 → 登录 200 → 上传 202（修复前同环境 500）→ Worker 正常校验（INVALID 因数据与台账存量重复，契约预期）。提醒：IDE 启动的开发者需重启应用（或 IDE 热更新配置）后生效。
- **发现 16（P003 §4 与 §6 M2-4 步骤 2 口径矛盾 + OwnerUnitQueryService 接口下沉，2026-08-17）**：两点。① §4 第 83 行原口径"`ownerLogout/ownerMe/downloadFile` 3 个端点随后续里程碑落地"与 §6 M2-4 步骤 2"`ownerMe` 等查询仅返回绑定房屋"矛盾；按 §6 执行，`ownerMe`/`ownerLogout` 在 M2-4 实现，`downloadFile`（files tag，工单附件）留后续里程碑，§4 已同步修订。② 任务 spec 假设 3 原案 `OwnerUnitQueryService` 放 `property/api/`，实现后 `ModulithStructureTest` 报 identity ↔ property 循环依赖（property 已依赖 `identity/api/OwnerAccountQueryService`，identity 再依赖 `property/api` 成环）。修复：依赖倒置——接口下沉至 `identity/api/OwnerUnitQueryService.java`（消费者定义契约，Javadoc 注明由 property 实现），实现仍在 `property/application/OwnerUnitQueryServiceImpl.java`（implements identity.api 接口，与 property→identity 既有方向一致）；模块依赖恢复单向，Modulith 验证通过，契约与行为不变。
- **发现 17（P002-M1-6 Mock 网关测试 WinError 10053 偶发，2026-08-17）**：`agent-runtime/tests/test_model_gateway_http_connectivity.py` 在 `npm run verify` 全量链路下偶发失败（约 30% 复现率，单独跑亦偶发）：`test_real_http_connectivity_rejects_bad_key` 预期 401，实际 `WinError 10053`（连接被软件中止）。根因：mock handler 在 401/404 分支未读完请求体即关闭连接，Windows 下客户端写 body 时收到 RST。修复：响应前先读 body + 显式 `Connection: close`（`_close_after` 助手），修复后连跑 6 次 + 全量 23 passed 稳定。非生产代码，不影响契约与行为。
- **发现 18（登录 429 限流落地，2026-08-17）**：契约 `internalLogin`/`ownerLogin` 均声明 429 响应（`RATE_LIMITED`），M2-1/M2-4 实现仅记录失败窗口日志不返回 429（登记为观察）。本次落地：两个登录 Service 密码校验前检查 `failureWindow`（10 分钟滑动窗口）≥5 次即抛 `BusinessException("RATE_LIMITED", 429, "登录尝试过于频繁，请稍后重试")`，限流期内不再记录失败（窗口自然滑动过期恢复）；`IdentityIntegrationTest`/`OwnerPortalIntegrationTest` 各补 1 个用例（连续 5 次 401 → 第 6 次 429，code/type/detail 精确断言，用独立 username/phone 避免污染其他用例窗口）。观察关闭。
- **发现 19（无契约 GET 端点返回 500，2026-08-19）**：`GET /units/{id}`（M2-5 遗留观察项）经 M2-6 人工验收实测扩大确认——`GET /buildings/{id}`、`GET /owner-contacts/{id}` 两个端点同样无契约定义（06-api-contract.yaml 仅有 PUT，PropertyLedgerController 亦无对应 @GetMapping），访问随机 UUID 均返回 500（响应仅通用文案"系统内部错误"，无对象存在性信息）。评估：前端不调用、业务链路不可达、不泄露数据、非安全事件，属容错瑕疵（无契约路径应 404/405）；M2 不修（spec 假设 3），登记由项目负责人排期。**处置（2026-08-19，P003-FIX19）**：根因查明为路径模式命中既有 PUT 端点（`/buildings/{buildingId}` 等）但 HTTP 方法不匹配，Spring 抛 `HttpRequestMethodNotSupportedException`（标准语义 405）被 `GlobalExceptionHandler` 的 `Exception.class` 兜底成 500；修复为新增 `HttpRequestMethodNotSupportedException → 405` 处理器（带 RFC 9110 Allow 头），无模式路径保持 404 不受影响。契约零变更、无新依赖、无 SecurityConfig 改动；回归用例入 `SecurityIsolationIntegrationTest`（5/5 绿，`npm run verify` Java 61 测试全绿）；真实环境（独立 8082 实例）冒烟三路径 405 + 无模式路径 404 通过。发现 19 已关闭。

## 13. 决策日志

- **决策 1（已确认，2026-08-13 项目负责人批准）：新增生产依赖 Apache POI + MinIO Java SDK**。理由：System Design §11 要求 Excel 模板生成/流式解析与私有对象存储，M1 只搭建 MinIO 服务未接 SDK；POI 是 xlsx 读写的事实标准，MinIO Java SDK 与 compose 中 MinIO 服务对应。精确版本在实施时锁定并记录，不引入其他依赖。注意：MinIO SDK 带 OkHttp 传递依赖，实施时留意版本冲突并记录。
- **决策 2（已确认，2026-08-13 项目负责人批准）：M2 落地最小 Outbox + Worker 任务领取骨架**。理由：System Design §11.2 明确"Worker 流式解析 .xlsx"，导入校验为异步（API Contract `STATE-IMP-001` UPLOADED → VALIDATING 返回 202）；Delivery Plan 把"Java Worker 定时任务骨架"放在 M5，本决策仅把异步任务执行最小集提前到 M2（任务表、租约领取、at-least-once 执行），定时调度与重试退避策略仍按 Delivery Plan 在 M5 及后续建立，两者不冲突。
- **决策 3（已确认，2026-08-13 项目负责人批准）：`AC-028` 与 `TEST-SEC-004/005` 的 M2 阶段口径**。账单实体 M6、工单实体 M5 建立；M2 验收 `AC-028` 的绑定与责任人部分（唯一性、切换可追溯），`TEST-SEC-004` 只做维修角色台账/账号读负向，`TEST-SEC-005` 验证业主绑定房屋范围（含房屋摘要骨架），账单/工单字段可见性在 M5/M6 收口。验收记录措辞必须精确（"AC-028 绑定与责任人部分通过"），不得写全量通过。
- **决策 4（已确认，2026-08-14 项目负责人批准）：V1 视觉基线采用 Zapier 风格设计系统，编码约定单独立档**。来源：`VoltAgent/awesome-design-md`（getdesign，MIT 许可，美学参考非官方资产）；字体用 Inter + Inter Tight 自托管（@fontsource，禁商业字体）；橙色 `#ff4f00` 为唯一主色，奶油底 `#fffefb`、沙色边框 `#c5c0b1`、暖黑文本 `#201515`，边框优先替代阴影。落地为 `docs/design-system.md`（视觉基线）+ `docs/coding-conventions.md`（编码约定）+ `apps/web/src/shared/styles/{tokens,theme}.css`；作为 P003-M2-1 前置步骤并入 M2 分支，两份文档 2026-08-14 经项目负责人确认转 Active（不经独立 Review）。
- **决策 5（实施中记录，2026-08-14）**：Spring Security 7.1 采用 `csrf.spa()`（SPA 适配：CookieCsrfTokenRepository 下发 HttpOnly=false 的 `XSRF-TOKEN` cookie，前端 `http.ts` 请求拦截器为非安全方法自动回传 `X-XSRF-TOKEN`）；生成 Client 配置 `includeInEntry: true`，使 `import { client } from '@property-agent/api-client'` 可配置 `baseUrl: '/api/v1'` 与凭据。理由：前后端分离 + Nginx 同源代理 + cookie 会话下需要 CSRF 防护（ADR-012），SPA 方案免额外暴露 CsrfToken 端点；实现约束：生成 Client 产物改动必须同步提交（TEST-CON-002 门禁）。
- **决策 6（实施中记录，2026-08-14）**：V1 无自注册功能（PRD `FR-ADM-001`：账号由管理员创建），而 `createInternalAccount` 需要已认证 ROLE-001，系统存在"第一个账号"引导死锁。解决：新增 Migration `V5__seed_internal_admin.sql` 以 migration_role（BYPASSRLS）插入种子管理员 `seed-admin`（固定 UUID、Argon2id 哈希、ROLE-001），任何环境初始化后立即可登录并建号；密码 `Admin@2026` 为本地/演示占位（与 IdentityIntegrationTest 种子一致），部署环境必须通过 `resetInternalPassword` 立即改密。连带：M2-2 的台账 Migration 编号由 V5 顺延为 V6；`InternalAccountApplicationService` 创建账号时显式 `setVersion(0L)`（否则 insert 后实体 version 为 null，响应序列化成字符串 "null"，破坏 If-Match 乐观锁契约语义）。
- **决策 7（实施中记录，2026-08-16）**：跨模块依赖统一走 `@NamedInterface` 标注的 `api` 命名空间（发现 3）。`identity/api/` 为 identity 对外的唯一暴露面（`OwnerAccountQueryService` 只读查询 + `OwnerAccountWriteService` 导入确认侧写通道 + `OwnerAccountBrief` 传输 DTO），property 经接口取账号摘要组装绑定响应（§5.2 规则 1：不直查 owner_account 表）；后续模块（workorder/billing 等）对外暴露同样在各自 `api` 包加 `@NamedInterface("api")`，禁止跨模块引用未标注包。
- **决策 8（已确认，2026-08-18 项目负责人批准）：一个联系人最多一个业主账号（含停用账号）**。理由：`owner_account.contact_id` 当前无唯一约束，手工创建可给同一联系人建多个账号，导致同一业主多个登录身份、绑定与账单归属混乱。规则：联系人与账号 1:1，账号停用代替删除（Domain Model §8）语义下停用账号仍占用名额，只能启用原账号，不得重建。落地分三步——① P003-M2-5a（本步骤）：前端防呆（选中联系人查询已有账号，命中阻塞提示）+ 后端应用层校验（`createOwnerAccount` 加 `findByContactId`，409 `DUPLICATE_KEY` 复用现有错误码，方案 B，改动约 15 行，不改契约/Migration）；② P003-M2-5 第 6 步：Migration V8 唯一索引（tenant_id, contact_id 全状态）彻底兜底并发窗口，契约错误码升级 `CONTACT_ACCOUNT_EXISTS`（替换方案 B 校验），导入校验/确认两路径对齐（注意导入现按手机号复用账号 ImportConfirmService，须梳理"联系人不同但手机号相同"与"同一联系人不同手机号"两类冲突语义）；③ 文档驱动：PRD/Domain Model 登记不变量、契约、矩阵、Quality Spec 同步。

## 14. 结果与复盘

### M2-2 Review 结论（2026-08-16）

**总体评估：M2-2 已完成，后端实现完整，前端有 5 个需关注的问题（1 个 Bug + 4 个优化项）。**

#### 后端实现 ✅ 完整

- Migration V6：6 张表（owner_contact、owner_account、building、property_unit、owner_contact_unit、property_owner_binding）+ RLS Policy + 唯一索引，全部正确
- 14 个 API 全部实现：getCommunity/updateCommunity/CRUD 楼栋/房屋/联系人/绑定
- 业务逻辑完整：INV-003 责任人切换（同事务结束原责任人 + 历史保留）、terminateBinding 幂等、ROLE-004 endpoint-level 403
- 测试：PropertyLedgerIntegrationTest 6/6、MigrationTest 4/4、npm run verify 全绿
- 文档一致性：CURRENT.md、Traceability Matrix、API Contract 全部一致，无新增 Blocking

#### 前端发现的问题（5 个）

| # | 严重度 | 问题 | 位置 |
|---|---|---|---|
| 1 | Bug | PAGE-ADM-003 路由 meta.roles 缺少 ROLE-003，财务角色无法进入页面 | `apps/web/src/router/index.ts` |
| 2 | 偏差 | PAGE-ADM-002 设计要求"树形维护"，实际为扁平三个独立区域 | `CommunityLedgerPage.vue` |
| 3 | 不合规 | 错误提示硬编码中文，未走错误码映射（编码约定 3.4 节） | 多个组件 |
| 4 | 偏差 | ROLE-003 编辑权限过大，不应能编辑联系人姓名/手机号 | `ContactList.vue` canEdit |
| 5 | 偏差 | 绑定历史缺少责任人变更时间线视图 | `BindingPanel.vue` |

#### 决策

以上 5 个问题记录为技术债务，不阻塞 M2-3 启动，后续统一处理。

#### 修复记录（2026-08-16）

5 个技术债务已统一修复（仅前端展示层，后端/契约/依赖未动，任务 spec：`tasks/P003-M2-2-frontend-debt-fixes.md`）：

| # | 修复内容 | 文件 |
|---|---|---|
| 1 | 路由 meta.roles 补 ROLE-003；AdminLayout 菜单按角色过滤（账号管理 ROLE-001、小区台账 ROLE-001/002、业主联系人 ROLE-001/002/003，顺带修复 M2-1 遗留的 FLOW-001 导航可见性） | `router/index.ts`、`layouts/AdminLayout.vue` |
| 2 | 房屋区改为"楼栋-房屋树"：楼栋父节点 + 展开懒加载房屋（单栋 ≤100 户）；关键字搜索循环分页拉满（≤500 户 ≤5 次请求）按楼栋分组挂树 | `admin/community/components/UnitSection.vue` |
| 3 | 新建 `shared/api/errors.ts` 错误码映射（契约 16 个稳定业务错误码全覆盖 + 9 个导入行级/扩展错误码，共 25 条映射 + errorMessage 回退链：映射 → detail → fallback），替换 5 个组件硬编码文案（编码约定 §3.4） | `shared/api/errors.ts` + 5 个组件 |
| 4 | ContactList canEdit 收紧为 ROLE-001/002（ROLE-003 只读；契约 updateOwnerContact 能力保留不动，前端入口裁剪） | `admin/owner/components/ContactList.vue` |
| 5 | BindingPanel 增加"责任人变更时间线"（el-timeline，过滤 isPrimaryPayer 按生效时间升序，当前责任人高亮） | `admin/owner/components/BindingPanel.vue` |

验证：`npm run typecheck`、`npm run lint`（apps/web）、`npm run verify`（含 server 29 测试 / MigrationTest / Python 23）全绿。

### M2-3 Review 结论（2026-08-17）

**总体评估：M2-3 已完成并通过真实环境端到端验证（上传 → 异步校验 → 确认导入 → 台账落库），实现完整；真实环境联调暴露 5 个配置/兼容性问题（发现 11—15）已全部修复并验证。**

#### 后端实现 ✅ 完整

- Migration V7：import_batch + import_error + idempotency_record（FORCE RLS + 幂等键唯一约束，response 可空适配 RUNNING 态）
- 7 个契约操作全部实现：模板下载/上传（202 + 硬校验）/校验状态查询/错误分页/错误报告下载/确认（幂等键三态）/批次详情
- 最小 Outbox/Worker 骨架：workflow_task + SKIP LOCKED 租约领取 + at-least-once + TaskHandler 路由，markSucceeded/markFailed 状态前置条件防重放
- POI 流式 SAX 解析（XSSFSheetXMLHandler + DataFormatter）、模板往返（版本单元格 v1）、MinIO 私有 bucket 存取（Key 服务端生成）
- 跨模块边界：confirm 经 `property.api` 命名空间写台账（发现 5）
- 测试：ImportIntegrationTest 5/5（含 Worker 租约、幂等、6 类阻塞错误、数值单元格）、MigrationTest 4/4、Modulith 结构验证与 `npm run verify` 全绿

#### 真实环境联调发现的问题（5 个，已全部修复）

| # | 问题 | 根因 | 修复 |
|---|---|---|---|
| 11 | 真实数值单元格（面积 89.5）解析 NPE，批次卡 VALIDATING | XSSFSheetXMLHandler 第 4 参 DataFormatter 传 null | 传 `new DataFormatter(Locale.ROOT)`；测试 fillTemplate 补数值单元格覆盖 |
| 12 | 用户按楼栋习惯重复编号（每栋都有 101）整批 DUPLICATE_UNIT | 模板未说明"房屋编号小区内唯一（跨楼栋也不得重复）"（契约与 V6 索引语义） | 模板表头"房屋编号"列补批注提示 |
| 13 | 前端上传无反应（403 被静默吞掉） | `shared/api/http.ts`（CSRF 回传 + throwOnError）自创建起从未被引用 | `main.ts` 补全局 import |
| 14 | 上传 400"对象存储 bucket 不可用" | MinIO 凭证无默认值（application.yml/start-dev.ps1/.env.example 三处缺省）；存储故障误包装 INVALID_FILE | 三处补 minioadmin 占位；IOException 改 INTERNAL_ERROR 500 |
| 15 | IDE（local profile）上传 500"系统繁忙" | application-local.yml 写死 root/root123 与 compose 实际 minioadmin/minioadmin 不符 | local 文件对齐 compose 默认并更正注释 |

#### 真实环境验证证据

- 登录 → 上传 202 → Worker 校验 READY（13 行 0 错误）→ confirm CONFIRMED created=13 → 台账 3 楼栋/13 房屋/13 联系人/13 账号/13 绑定（migration_role 直查确认）
- 错误路径：无 CSRF token 上传 403（证明 CSRF 防护生效）；损坏/重复数据整批 INVALID 且不落库（含与存量重复的 DUPLICATE_UNIT/DUPLICATE_ACCOUNT）

#### 遗留注意

- 导入向导页（PAGE-ADM-004）已随功能交付，真实浏览器实操由用户在后续使用中验收；数据文件长期策略（每次全量重传 vs 增量新行）按导入规则执行，不属代码缺陷。
- local profile 占位凭据与部署环境覆盖规则已在 application.yml/application-local.yml 注释声明，部署环境必须走环境变量注入真实凭证。

### M2-4 Review 结论（2026-08-17）

**总体评估：M2-4 已完成，后端实现完整、安全收口到位，前端双身份互斥与路由守卫正确，集成测试 16/16 与 `npm run verify` 全绿。**

#### 后端实现 ✅ 完整

- 业主认证三端点（ownerLogin/ownerLogout/ownerMe）：OwnerAccountPrincipal（getName=手机号、恒 ROLE-005）+ TenantContext 可信上下文 + 事务内种子上下文注入；登录失败统一 401"手机号或密码错误"（不泄露存在性）+ failureWindow 连续异常安全审计；429 限流已落地（10 分钟窗口 ≥5 次失败返回 429 RATE_LIMITED，与 internalLogin 一致，见发现 18）
- 业主账号全生命周期 5 端点：create（contactId 同 Tenant 校验 404、手机号唯一 409、setVersion(0L)）/update（改手机号撤销旧号全部会话）/disable/enable（幂等 204）/reset-password（撤销全部会话）；密码 Argon2id、结构化安全审计
- BR-007 收口（SecurityConfig）：`/auth/internal/**` ROLE-001~004、`/auth/owner/logout|me` ROLE-005、owner-accounts 写端点按契约 x-roles；CSRF 精确语义（login 豁免、logout 受检、GET 不受检）由集成测试锁定
- 模块边界：OwnerUnitQueryService 接口下沉 identity/api（依赖倒置破环，发现 16），实现留 property 模块；Modulith 验证通过
- 测试：OwnerPortalIntegrationTest 16/16（BR-002 绑定范围 + Tenant B 隔离、存在性不泄露三合一、disable 撤销会话、BR-007 正负向、CSRF 三断言、并发 disable 幂等、429 限流）、IdentityIntegrationTest 10/10、server 全量 50/50、`npm run verify` 全绿

#### 前端实现 ✅ 完整

- PAGE-AUTH-002 业主登录页（手机号+密码、错误码映射文案、token 取值）；PAGE-OWN-001 房屋摘要骨架（绑定房屋 + isPrimaryPayer 标识 + 空态 + 占位卡片）
- ownerAuth store + 路由守卫：`/owner/**` 用 ownerMe、`/admin|/repair/**` 用 internalMe；跨身份访问对方登录页 → 提示 + 禁用按钮（不强制登出，假设 9）；两个登录页均加对方会话冲突兜底

#### 遗留注意

- ~~ownerLogin 未实现 429 限流返回（与 M2-1 internalLogin 保持一致，登记为观察）~~ **已解决（2026-08-17，发现 18）**：internal/owner 两个登录入口均落地 429 `RATE_LIMITED`（10 分钟窗口 ≥5 次失败），契约-实现对齐，测试补齐。
- **updateOwnerAccount 无乐观锁**（契约无 version 字段，最后写入获胜风险已评估）：两个管理员并发改同一业主手机号时后提交者静默覆盖前提交者；V1 单小区 3—8 人物业团队并发概率极低，接受此风险，登记为观察（如需加固需契约加 version，走 P003 §8 变更传播）。
- **业主端账单/消息/报修占位卡片**：接线在后续里程碑（M5 报修/M6 账单），非本次范围。
- **跨 Tenant 负向测试收口**：归 P003-M2-5（`TEST-SEC-001~003`），非本次范围。

### M2-5 Review 结论（2026-08-19）

**总体评估：M2-5 已完成，决策 8 彻底强制（V8 + 契约 + 应用层 + 导入全链路）、TEST-SEC-001~003 跨 Tenant 越权收口、PAGE-HOME-001 骨架、文档收尾全部到位。两处执行偏差有合理理由，已更新 spec 措辞对齐实际行为。**

#### 决策 8 彻底强制 ✅ 完整

- Migration V8：唯一索引 `(tenant_id, contact_id)`，文件头含人工排查 SQL 指引
- 契约 v1.0.2：双码（`DUPLICATE_KEY` + `CONTACT_ACCOUNT_EXISTS`）+ Client 重新生成 + check:client 通过
- 应用层：`createOwnerAccount` 错误码升级 + `createWithPlaceholderPassword` 兜底校验
- 导入对齐：`ImportValidationService` 行级校验补联系人维度（`findContactByPhone` + `findByContactId`）；`ImportConfirmService` 事务内重校验拦截（STATE_CONFLICT）
- 测试：OwnerPortalIntegrationTest 17/17（含 `CONTACT_ACCOUNT_EXISTS` 断言、停用重建 409 + code 断言、错位 phone）、ImportIntegrationTest（错位场景行级 DUPLICATE_ACCOUNT + confirm 并发防御 STATE_CONFLICT）

#### TEST-SEC-001~003 ✅ 完整

- SecurityIsolationIntegrationTest 4/4 全绿：内部账号读写 B 租户对象 404 逐字段一致、导入四端点 404、security_event 日志断言（含 operatorId/targetId/result=DENIED）
- 安全日志已补到 `InternalAccountApplicationService`（5 处 denied()）和 `OwnerAccountApplicationService`（6 处 denied()）

#### 执行偏差（已更新 spec 对齐）

| 偏差 | spec 原文 | 实际行为 | 理由 |
|------|----------|----------|------|
| TEST-SEC-002 业主侧 | 404 | 403（SecurityConfig 授权层拦截） | 业主（ROLE-005）访问内部端点被 SecurityConfig 先拦截，403 不泄露存在性，比应用层 404 更早，安全性更强 |
| confirm 兜底 | 整批 FAILED | STATE_CONFLICT（批次保留 READY） | 事务内重校验拦截，READY 比 FAILED 更友好（用户可修正后重试，不用重新上传） |

#### 遗留（留 M2-6）

- 人工冒烟（八页通用状态 + Nginx 同源代理全链路 200）：已随 M2-6 人工验收安排
- GET /units/{id} 无契约端点，访问返回 500（非 404）：建议 M2-6 记录为发现

#### 验证

- `npm run verify` 全绿（Java 全量 51+、Python 23、前端四项、TEST-CON-001/002）
- MigrationTest 6/6（TEST-MIG-001~005）、SecurityIsolationIntegrationTest 4/4、OwnerPortalIntegrationTest 17/17

### M2-6 Review 结论（2026-08-19）

**总体评估：M2-6 已完成，M2 人工验收（US-001/US-002 + 安全演示）全部通过，AC 验收记录完成，观察项评估登记，团队层文档传播到位，M2 里程碑宣布完成。未修改任何业务代码。纵向业务负责人独立复核（M2 验收 + M1 验收复核）2026-08-19 完成：opencode 受项目负责人委托代执行，独立实测抽查（Nginx 四路径、双服务健康、Flyway V1~V8 与 RLS、业主登录/ownerMe、停用账号 401、落库与批次状态、`npm run verify` 全绿）全部通过、无 Blocking，结论入档见 `evidence/P003-M2-6-evidence.md`「复核结论」区。**

#### M2 人工验收 ✅ 通过

- US-001 完整链路（HTTP 层真实执行）：建客服账号（ROLE-002，登录 + me 验证）→ 维护台账（楼栋/房屋/联系人）→ 下载模板 → 坏批次上传 INVALID（`DUPLICATE_UNIT` 精确命中，错误列表/报告可下载，零落库）→ 修正批次 READY → confirm CONFIRMED created=2 → 落库核对通过（B-Acc-2 楼栋、2 房屋、2 联系人、2 账号；重复行未污染）
- US-002：业主登录 + ownerMe 房屋摘要（isPrimaryPayer）✅
- BR-005 安全演示：reset-password 204 → 登录 200 → disable 204 → 已登录会话立即 401（"未登录会话已过期"）→ 重登录 401（"手机号或密码错误"）✅
- AC-003 越权负向抽查（契约端点，随机 UUID）：PUT /buildings 404、PUT /owner-contacts 404、POST /owner-accounts 404、GET /imports 404，均不泄露存在性 ✅（自动化 TEST-SEC-001~003 已覆盖）

#### AC 验收记录 ✅

- AC-001（TEST-IMP-001/002 + US-001 链路）、AC-002（TEST-IDN-001 + 建账号登录）、AC-003（TEST-SEC-001~003 + 人工抽查）、AC-004（TEST-SEC-004，M2 阶段口径）、AC-005（TEST-SEC-005 + US-002）、AC-028（**绑定与责任人部分**通过，账单字段可见性 M6 收口，措辞按决策 3）

#### 观察项评估（不修，登记发现 19）

- 无契约 GET 端点 500 从单个 `GET /units/{id}` 扩大为 `GET /buildings/{id}`、`GET /owner-contacts/{id}` 同族三端点：无契约定义、无信息泄露、业务不可达，容错瑕疵，排期处理

#### 遗留

- 无契约 GET 端点 500（发现 19）：排期处理，不阻塞 M3/M4/M6
- Nginx `host.docker.internal` 为 Windows 本地开发形态：比赛部署需改 compose 服务名并回归（System Design §16.2 已注记）
- 验收演示数据保留为本地数据（含停用态 13900002222 演示账号）

## 15. 修订记录

- 2026-08-13：创建初版计划，作为 Delivery Plan M2 里程碑的实施 ExecPlan（P003）；完成编码就绪检查并登记三项决策（新增依赖、最小 Worker 骨架、AC-028/TEST-SEC 阶段口径）待项目负责人确认。
- 2026-08-13：项目负责人批准整体计划与 §13 三项决策；§7 门禁与 §13 决策日志更新为已确认状态。
- 2026-08-14：登记决策 4（视觉基线 + 编码约定单独立档），新增 `docs/design-system.md`、`docs/coding-conventions.md` 与 `apps/web/src/shared/styles/theme.css`（tokens.css 演进为设计 token），作为 M2-1 前置步骤。
- 2026-08-14：项目负责人确认 `docs/design-system.md` 与 `docs/coding-conventions.md` 转 Active（v1.0.0，不经独立 Review）；Docker 就绪后补验 MigrationTest 全绿。
- 2026-08-14：加固编码入口：§4 权威来源与 §6 步骤开头显式引用 `docs/coding-conventions.md`、`docs/design-system.md`；coding-execution skill（.opencode/.claude）任务 spec 模板新增"编码约定与视觉基线"必填字段。
- 2026-08-14：P003-M2-1 完成：Migration V4、identity 模块（登录/登出/Me/改密/重置/账号 CRUD 与启停、多角色并集授权）、前端登录页与账号管理页、TEST-IDN-001 9/9 与 server 全量 23/23 绿；登记 §12 发现 1/2（MP selectOne 不触发 InnerInterceptor 导致 RLS 空串强转崩溃、乐观锁插件缺失）与 §13 决策 5（csrf.spa() + includeInEntry）。
- 2026-08-14：登记 §13 决策 6（种子管理员引导账号）：新增 Migration `V5__seed_internal_admin.sql`（seed-admin/Admin@2026 占位/ROLE-001，固定 UUID），M2-2 台账 Migration 编号顺延为 V6；修复创建账号响应 version 序列化 "null"（setVersion(0L)）；真实库验证登录/建号/列表闭环；MigrationTest 补种子断言并全量 23/23 绿。
- 2026-08-16：P003-M2-2 完成——Migration V6（台账六表、community.address、binding.terminated_reason、FORCE RLS + 唯一/部分唯一索引）、property 15 个台账 API + identity 2 个只读业主账号 API、绑定切换/终止幂等（INV-003、假设 7/11）、ROLE-004 台账负向 403、前端 PAGE-ADM-002/003；PropertyLedgerIntegrationTest 6/6、MigrationTest 4/4、Modulith 结构验证与 `npm run verify` 全绿；登记 §12 发现 3 与 §13 决策 7（identity.api 命名空间暴露面）。
- 2026-08-16：M2-2 Review 登记的 5 个前端技术债务统一修复完成（见 §14 修复记录）：路由角色 Bug、树形维护、错误码映射、ROLE-003 只读裁剪、责任人变更时间线；`npm run verify` 全绿。
- 2026-08-16：P003-M2-3 完成——Migration V7、importjob 模块 7 个契约操作、最小 Outbox/Worker 骨架（决策 2）、POI 流式解析与模板往返、MinIO 接入、导入向导页（PAGE-ADM-004）；ImportIntegrationTest 5/5、MigrationTest 4/4、Modulith 与 `npm run verify` 全绿；登记 §12 发现 4—10（Worker 无 HTTP 上下文/property.api 命名空间/claim 事务 + SKIP LOCKED/SAX 版本单元格/JSONB PGobject/handler 路由表/RLS 空串 GUC 四连根因）与 §13 决策 2。
- 2026-08-17：M2-3 真实环境联调与遗留修复——用户报告"导入无反应"，定位并修复 5 个问题（登记 §12 发现 11—15）：数值单元格 NPE（DataFormatter）、模板房屋编号唯一性批注、http.ts 从未被引用（CSRF/throwOnError 静默）、MinIO 凭证缺省三处补齐 + 存储故障错误分类、application-local.yml 凭据错配；真实环境全链路验证通过（上传 202 → READY → confirm CONFIRMED → 台账核对）；§11 勾选 M2-3 完成、§14 补 M2-3 Review 结论、CHANGELOG 补 M2-3 交付记录。
- 2026-08-17：与代码实际一致性核对后修正数字口径——§4 契约 tag 操作数 39 改 44（tag 统计口径 + M2 计划实现 39 个与 M2-2 额外落地 2 个只读的说明）；§11 M2-2 条目 property 台账 API 14 改 15（与 §6 步骤清单及代码一致）；§13 决策 7 补充 `identity/api` 实际暴露面（OwnerAccountQueryService/OwnerAccountWriteService/OwnerAccountBrief）；§14 修复记录 errors.ts 映射条数补全（16 契约码 + 9 扩展码 = 25 条）。
- 2026-08-17：修订 §4，`ownerMe`/`ownerLogout` 归 M2-4、`downloadFile` 留后续里程碑（原口径"3 个端点随后续里程碑落地"与 §6 M2-4 步骤 2 矛盾，见 §12 发现 16）；P003-M2-4 完成（§11 勾选、§12 发现 16/17、§14 补 M2-4 Review 结论）；附带修复 P002-M1-6 Mock 网关测试 Windows 偶发连接中止。
- 2026-08-17：登录 429 限流落地（发现 18）：`internalLogin`/`ownerLogin` 连续失败 ≥5 次（10 分钟窗口）后返回 429 `RATE_LIMITED`，与契约声明的 429 响应对齐；两个集成测试各补 1 用例，`npm run verify` 全绿。
- 2026-08-18：新增 §6 `P003-M2-5a`（PAGE-ADM-005 业主账号管理页，M2-5 前置步骤，文档驱动先行）：PRD `FR-ADM-006` 扩展管理端操作描述（v1.0.1）、Product Design 页面目录新增 `PAGE-ADM-005`（v1.0.1）、Delivery Plan M2 范围页面列表补全（v1.0.1）、追踪矩阵 `FR-ADM-006` 行补页面与统计 23→24（v1.0.2）；同步 §4 页面清单与 §7 门禁 M2 页面数（原"7 个页面"漏算 `PAGE-HOME-001` 骨架，改为显式枚举 9 个）、§11 进度新增条目。
- 2026-08-18：任务 spec（`tasks/P003-M2-5a-owner-account-management.md`）经项目负责人 Review 后修订：绑定房屋列展示细化（0 显示"未绑定"、hover 展开房屋列表）、创建对话框手机号自动带入可改、创建成功行为、启用加 confirm、联系人重复账号校验；登记决策 8（一个联系人最多一个业主账号，含停用状态；前端防呆 + 后端应用层校验（方案 B，DUPLICATE_KEY 兜底）归 M2-5a，Migration V8 唯一索引 + 契约错误码升级 + 导入对齐归 M2-5 第 6 步，文档驱动先行）。
- 2026-08-18：P003-M2-5a 实现完成（§11 勾选）——前端 `OwnerAccountsPage.vue` + 路由/菜单接线；后端决策 8 方案 B 校验（`findByContactId`，409 DUPLICATE_KEY）；`OwnerPortalIntegrationTest` 补负例并新增 CONTACT_4 夹具（修复旧用例误用已建账号联系人导致 409 回归）；server 全量 51/51、`npm run verify` 全绿；task spec 归档 `tasks/completed/`、evidence 与 CHANGELOG 已更新。
- 2026-08-19：P003-M2-5 完成（§11 勾选）——决策 8 彻底强制（V8 唯一索引 + 契约 v1.0.2 双码 + 应用层/导入两路径全链路同码）、TEST-SEC-001~003 跨 Tenant 越权收口（SecurityIsolationIntegrationTest 4/4）、PAGE-HOME-001 管理工作台骨架、文档收尾（PRD v1.0.2、Domain Model INV-015、矩阵 v1.0.3、Quality Spec v1.1.1）；§14 补 M2-5 Review 结论（含两处执行偏差记录：TEST-SEC-002 业主侧 403 vs 404、confirm 兜底 STATE_CONFLICT vs FAILED）；`npm run verify` 全绿。
- 2026-08-19：P003-M2-6 完成（§11 勾选、§12 发现 19、§14 补 M2-6 Review 结论）——M2 人工验收全部通过（US-001 链路、US-002、BR-005 停用撤销会话演示、AC-003 越权负向抽查），AC-001~005/AC-028（绑定与责任人部分）验收记录完成；观察项 `GET /units/{id}` 500 扩大登记发现 19（三端点同族，不修）；团队层文档五处同步（CURRENT/00-index/Delivery Plan/CHANGELOG/System Design §16.2），`BLK-DEL-003` M2 部分关闭；本文件归档 `docs/plans/completed/`。**M2 里程碑完成**（纵向业务负责人独立复核 M2 + M1 验收记录 2026-08-19 完成，opencode 受项目负责人委托代执行、无 Blocking，结论入档见 `evidence/P003-M2-6-evidence.md`）。
- 2026-08-19：发现 19 修复完成（P003-FIX19，专项收尾，项目负责人决策立即修复）——`GlobalExceptionHandler` 新增 `HttpRequestMethodNotSupportedException → 405` 处理器（带 RFC 9110 Allow 头），根因（方法不匹配被 `Exception.class` 兜底 500）消除；回归用例入 `SecurityIsolationIntegrationTest`（5/5 绿，新增 `uncontractedGetPathsReturnMethodNotAllowed`），`npm run verify` Java 61 测试全绿；真实环境（独立 8082 实例）冒烟三路径 405 + 无模式路径 404 通过；契约零变更、无新依赖、无 SecurityConfig 改动；§12 发现 19 处置状态更新为已关闭。
