# 任务级 Spec: P003-M2-2 property 模块与基础台账
> 状态：已完成 | 2026-08-16

## 来源
- ExecPlan：`docs/plans/active/P003-m2-identity-and-ledger.md` §6 `P003-M2-2`
- 步骤：P003-M2-2 property 模块与基础台账

## 目标
完成 M2 第二步：台账数据模型（Migration V6 + RLS）、Community/楼栋/房屋/联系人/绑定 14 个 API 操作（另加 identity 模块 2 个只读业主账号接口，假设 4）、字段级授权（ROLE-004 负向 403）、前端 `PAGE-ADM-002`（Community/楼栋/房屋）与 `PAGE-ADM-003`（业主联系人/绑定/主要缴费责任人）。落地 `FR-ADM-003/004/005/010`、`INV-003`（同房屋同刻唯一主要缴费责任人 + 时态历史）、`BR-003`（M2 阶段负向）、`AC-028`（绑定与责任人部分）。**不含** Excel 导入（M2-3）、业主账号写接口与业主登录（M2-4）、跨 Tenant 负向测试收口（M2-5）。

## 假设
1. **契约优先于 P003 步骤描述**：P003 §6 M2-2 第 1 条描述的 `property_unit` 字段（unit_no/floor/location/收费关联字段）与 Active 契约 v1.0.1 `UnitCreateRequest/UnitResponse`（buildingId/name/area/remark）不一致，按契约实现表结构（契约冻结、P003 §3.2 声明不改契约）；该偏差登记为发现并在 M2-2 完成时同步修订 P003 步骤描述。
2. **`owner_account` 属 identity 模块（修订，原假设有模块归属矛盾）**：System Design §5.1 明确 `identity/` = "身份、账号、角色、会话授权"、`property/` = "Tenant、Community、楼栋、房屋、业主关系"，Domain Model `ENTITY-IDN-002` 也归 identity。故 `OwnerAccount` DO 放 `identity/domain/`、Repository/Mapper 放 `identity/repository/`、只读端点放 identity 新建的 `OwnerAccountController`（契约路径 `/owner-accounts` 不变）；property 模块不直接引用 identity 的 Repository（§5.2 规则 1），通过 identity 公开的应用服务查询方法取账号信息。表结构仍建在 V6（Flyway 文件按版本统一管理，不按模块拆分）。
3. **新增第五张表 `owner_contact_unit`**：契约 `OwnerContactCreateRequest.unitIds` 与 `OwnerContactResponse.units` 要求联系人↔房屋多对多关联，P003 §6 只列了 4 张表；加关联表实现。**已核实契约 `OwnerContactUpdateRequest` 只有 name/phone，无 unitIds**：M2 按契约实现（关联仅在创建时建立），此缺口登记为发现（P003 §12），修复方案（新增 addOwnerContactUnit/removeOwnerContactUnit 端点并改契约）在 M2-6 前提请项目负责人决策，不擅自改契约。
4. **M2-2 顺带实现 `listOwnerAccounts`/`getOwnerAccount` 只读接口**：PAGE-ADM-003 绑定操作需要选择业主账号，没有账号列表则页面不可用；只读接口放 identity 模块 `OwnerAccountController`（假设 2），写接口仍留 M2-4（范围外放行项，请用户确认）。
5. **ROLE-004 台账负向**：契约 `getCommunity` 允许 ROLE-001~004，其余台账接口（buildings/units/owner-contacts/bindings 全部读写）x-roles 均不含 ROLE-004；ROLE-004 调用这些接口一律 403（`TEST-SEC-004` M2 阶段负向，`BR-003`）。
6. **绑定时间字段用 DATE**：契约 `BindingResponse.effectiveFrom/effectiveTo` 与 `BindingTerminateRequest.effectiveTo` 均为 `format: date`；`effectiveFrom` 默认绑定创建日，`terminateBinding` 必填 effectiveTo + 可选 reason。
7. **主要缴费责任人切换语义**（契约 createBinding 描述）：`isPrimaryPayer=true` 时同事务结束原责任人有效绑定（effective_to=now，保留历史）；取消责任人（updateBinding isPrimaryPayer=false）直接置 false；并发冲突由部分唯一索引 `(unit_id) WHERE is_primary_payer AND effective_to IS NULL` 捕获转 409 `PRIMARY_PAYER_CONFLICT`。
8. **building 无乐观锁**：契约 `BuildingResponse` 无 version 字段，`updateBuilding` 不带版本校验；unit/contact/binding 带 version（契约有），乐观锁冲突 409 `VERSION_CONFLICT`。
9. **契约未显式列的 404**：updateUnit/updateBuilding/updateOwnerContact/updateBinding/terminateBinding 对象不存在时返回 404 `NOT_FOUND`（ProblemDetails 惯例，与 M2-1 一致）。
10. **页面角色**：PAGE-ADM-002/003 页面与导航按 Product Design 页面目录限 ROLE-001/002；ROLE-003 仅可调 list 类接口（契约 x-roles），不进入页面导航；财务字段裁剪（FR-ADM-005 "收费责任所需信息"）由契约 updateOwnerContact 字段（name/phone）天然满足，M2 不追加裁剪逻辑。
11. **terminateBinding 重复终止幂等 200（已确认）**：契约无幂等键与重复终止定义，且绑定对象不物理删除（404"对象不存在"语义不成立）；与 M2-1 `disable/enableInternalAccount` 幂等 204 先例一致，对已终止（effective_to 非 NULL）绑定再次 terminate 返回 200 与当前 BindingResponse，不报错。

用户确认假设后才能继续。

## 文件清单
（按子任务分组，每组 ≤5 个文件；总量超限由子任务边界控制）

### 子任务 A：Migration V6
- [ ] 创建：`apps/server/src/main/resources/db/migration/V6__property_ledger.sql` - owner_account（identity 事实）+ building + property_unit + owner_contact + owner_contact_unit + property_owner_binding + RLS Policy + 唯一约束 + 索引

### 子任务 B：property 后端（DTO / 领域 / 仓库 / 服务 / Controller）
- [ ] 创建：`apps/server/src/main/java/com/propertyagent/server/property/domain/{Building,PropertyUnit,OwnerContact,PropertyOwnerBinding}.java` - DO（unit/contact/binding 带 `@Version`）
- [ ] 创建：`apps/server/src/main/java/com/propertyagent/server/property/dto/` - CommunityResponse/CommunityUpdateRequest、BuildingCreateRequest/UpdateRequest/Response、UnitCreateRequest/UpdateRequest/Response/UnitPage、OwnerContactCreateRequest/UpdateRequest/Response/OwnerContactPage、BindingCreateRequest/UpdateRequest/TerminateRequest/Response + Converter
- [ ] 创建：`apps/server/src/main/java/com/propertyagent/server/property/repository/{PropertyLedgerRepository,PropertyLedgerRepositoryImpl,PropertyLedgerMapper}.java` - 租户内查询（显式租户条件 + selectList 规避发现 1）、联系人↔房屋关联、绑定查询与部分唯一索引冲突处理（**不含 owner_account 表 SQL**，账号信息走 identity 公开服务，假设 2）
- [ ] 创建：`apps/server/src/main/java/com/propertyagent/server/property/application/PropertyLedgerApplicationService.java` - 事务边界与领域规则：责任人唯一（INV-003）、时态历史、手机号/编号/编码唯一、财务字段边界；注入 identity 公开账号查询服务取 ownerName/存在性
- [ ] 创建：`apps/server/src/main/java/com/propertyagent/server/property/controller/PropertyLedgerController.java` - 14 个端点协议适配（community/buildings/units/owner-contacts/bindings）

### 子任务 B2：identity 只读账号接口（模块归属修订）
- [ ] 创建：`apps/server/src/main/java/com/propertyagent/server/identity/domain/OwnerAccount.java` - DO（带 `@Version`，password_hash Argon2id）
- [ ] 创建：`apps/server/src/main/java/com/propertyagent/server/identity/repository/{OwnerAccountRepository,OwnerAccountRepositoryImpl,OwnerAccountMapper}.java` - 租户内查询（显式租户条件 + selectList 规避发现 1）
- [ ] 创建：`apps/server/src/main/java/com/propertyagent/server/identity/application/OwnerAccountApplicationService.java` - M2-2 只实现只读：findById/list 分页（供 Controller 与 property 模块调用，§5.2 公开应用服务）；写接口（create/update/disable/enable/reset/login）留 M2-4 在同一服务扩展
- [ ] 创建：`apps/server/src/main/java/com/propertyagent/server/identity/controller/OwnerAccountController.java` - `GET /owner-accounts`（listOwnerAccounts，ROLE-001/002/003）、`GET /owner-accounts/{ownerAccountId}`（getOwnerAccount，ROLE-001/002/003）；**不实现** POST/PUT/reset/disable/enable（M2-4）

### 子任务 C：绑定业务核心与安全配置
- [ ] 修改：`apps/server/src/main/java/com/propertyagent/server/config/SecurityConfig.java` - 台账路由角色门禁（ROLE-004 负向 403，假设 5）
- [ ] 修改：`apps/server/src/test/java/com/propertyagent/server/db/MigrationTest.java` - V6 断言：表存在、唯一约束、部分唯一索引、RLS 生效（TEST-MIG-001/003/004 扩展）

### 子任务 D：前端 PAGE-ADM-002
- [ ] 创建：`apps/web/src/admin/community/CommunityLedgerPage.vue` + `components/{BuildingSection,UnitSection}.vue` - Community 信息展示/编辑（ROLE-001）、楼栋列表/新建/编辑、房屋分页/筛选/新建/编辑
- [ ] 修改：`apps/web/src/router/index.ts` - 新增 `/admin/community` 路由（ROLE-001/002 页面角色）

### 子任务 E：前端 PAGE-ADM-003
- [ ] 创建：`apps/web/src/admin/owner/OwnerContactPage.vue` + `components/{ContactList,BindingPanel}.vue` - 联系人列表/新建/编辑（含房屋多选）、房屋绑定面板（绑定账号/指定责任人/切换/终止/历史展示）
- [ ] 修改：`apps/web/src/router/index.ts` - 新增 `/admin/owner-contacts` 路由（ROLE-001/002）

### 子任务 F：测试
- [ ] 创建：`apps/server/src/test/java/com/propertyagent/server/property/PropertyLedgerIntegrationTest.java` - 绑定唯一性/时态切换集成测试 + ROLE-004 台账负向 403（TEST-SEC-004 M2 阶段口径）

## 依赖版本
| 依赖 | 版本 | 来源 |
|---|---|---|
| Spring Boot | 4.1.0 | ADR-008 / P002（已有） |
| MyBatis-Plus | 3.5.17 | ADR-011（已有） |
| Flyway | Boot 管理 | ADR-008（已有） |
| Testcontainers PostgreSQL | 2.0.5（BOM） | P002 已确认 |
| Vue 3 / Element Plus / Pinia | 3.5.41 / 2.14.4 / 4.0.2 | ADR-007 / P002（已有） |

**无新增生产依赖**（POI/MinIO 属 M2-3）。

## 关键配置
- 角色门禁：`/community` GET 全员（ROLE-001~004）；`/buildings/**`、`/units/**`、`/owner-contacts/**`、`/bindings/**` 读写按契约 x-roles；ROLE-004 一律 403（假设 5）
- 租户上下文：沿用 M2-1 TenantSqlInterceptor + SecurityContext 可信上下文，SQL 显式携带租户条件（编码约定 §2.6）
- 时间：绑定生效时间 DATE（假设 6），审计字段 Instant（UTC）
- 金额/面积：area `NUMERIC(10,2)` 固定精度（System Design §8）
- version 乐观锁：unit/contact/binding/ownerAccount（契约有 version 字段）；building 无（假设 8）

## 执行步骤

### 步骤 1：Migration V6（子任务 A）
**目的**：建立台账六表，纳入 RLS 四层防线。
**操作**：
1. 创建 `V6__property_ledger.sql`：
   - `owner_account`：id UUID PK、tenant_id/community_id NOT NULL、contact_id FK owner_contact、phone VARCHAR(20) NOT NULL、password_hash VARCHAR(255) NOT NULL（Argon2id 占位，M2-4 接线）、status ACTIVE/DISABLED DEFAULT 'ACTIVE'、version BIGINT DEFAULT 0、审计四字段；`uq_owner_account_phone_tenant`（tenant_id, phone）；索引 contact_id/community_id
   - `building`：id、tenant_id/community_id、name VARCHAR(64) NOT NULL、code VARCHAR(32) NULL、审计四字段；`uq_building_name_community`（community_id, name）、`uq_building_code_community`（community_id, code）WHERE code IS NOT NULL（假设：契约 code 可空）
   - `property_unit`：id、tenant_id/community_id、building_id FK building、name VARCHAR(64) NOT NULL（房屋编号）、area NUMERIC(10,2) NOT NULL、remark VARCHAR(256) NULL、version、审计四字段；`uq_unit_name_community`（community_id, name）；索引 building_id/community_id
   - `owner_contact`：id、tenant_id/community_id、name VARCHAR(64) NOT NULL、phone VARCHAR(20) NOT NULL、version、审计四字段；`uq_owner_contact_phone_tenant`（tenant_id, phone）；索引 community_id
   - `owner_contact_unit`：id、tenant_id/community_id、contact_id FK、unit_id FK、唯一（contact_id, unit_id）；索引 unit_id
   - `property_owner_binding`：id UUID PK、tenant_id/community_id NOT NULL、unit_id UUID NOT NULL FK property_unit(id)、owner_account_id UUID NOT NULL FK owner_account(id)、is_primary_payer BOOLEAN NOT NULL DEFAULT false、effective_from DATE NOT NULL、effective_to DATE NULL、version BIGINT NOT NULL DEFAULT 0、created_by/created_at/updated_by/updated_at 审计四字段；**部分唯一索引** `uq_binding_primary_payer`（unit_id）WHERE is_primary_payer AND effective_to IS NULL；索引 unit_id、owner_account_id、effective_to
2. 全部表 ENABLE + FORCE RLS（policy 依赖行值 tenant_id + 事务局部上下文，参照 V4 写法）；跨租户 FK 引用靠 RLS + 应用层双保险（System Design §7.2）。
3. MigrationTest 扩展 V6 断言。

**验证**：
- [ ] `TEST-MIG-001`：空库升级含 V6 成功
- [ ] `TEST-MIG-003`：唯一约束与部分唯一索引断言（房屋编号 Community 唯一、联系人手机号 Tenant 唯一、责任人部分唯一）
- [ ] `TEST-MIG-004`：application_role 未设上下文 0 行、设本租户上下文可见、跨租户 0 行
- [ ] 现有 V1~V5 断言不回归

**预期结果**：V6 空库迁移成功，RLS 生效，约束与索引正确。

### 步骤 2：property 后端 API（子任务 B/C）
**目的**：实现台账 14 + 2 个 API，落地领域规则与角色门禁。
**操作**：
1. 按契约逐一实现（操作/路径/角色见"参考文档 API 部分"）：
   - `getCommunity`（ROLE-001~004）：从可信上下文 community_id 读 V3 种子 community 表
   - `updateCommunity`（ROLE-001）：更新 name/address
   - `listBuildings`（ROLE-001/002/003）：不分页数组；`createBuilding`（ROLE-001）201 / 409 DUPLICATE_KEY；`updateBuilding`（ROLE-001）200 / 404 / 409（无 version）
   - `listUnits`（ROLE-001/002/003）：offset/limit 分页 + buildingId/keyword 筛选；`createUnit` 201 / 409（编号 Community 唯一）；`updateUnit` 200 / 404 / 409 VERSION_CONFLICT
   - `listOwnerContacts`（ROLE-001/002/003）：分页 + keyword（姓名/手机号）；`createOwnerContact`（ROLE-001/002）201 / 409（手机号 Tenant 唯一）+ unitIds 建关联；`updateOwnerContact`（ROLE-001/002/003）200 / 404 / 409（不改关联，假设 3）
   - `listUnitBindings`（ROLE-001/002/003）：有效 + 历史数组，含 isPrimaryPayer
   - `createBinding`（ROLE-001/002）：201 / 409 PRIMARY_PAYER_CONFLICT（假设 7）；`updateBinding` 200；`terminateBinding` 200（effectiveTo + reason）
   - `listOwnerAccounts`/`getOwnerAccount`（ROLE-001/002/003，假设 4）：**identity 模块** `OwnerAccountController` 实现（假设 2），供 PAGE-ADM-003 选号
2. 绑定规则（INV-003）：设置责任人时同事务结束原有效责任人（effective_to=now，历史保留）；部分唯一索引冲突捕获转 409 `PRIMARY_PAYER_CONFLICT`；绑定查询按 effective_to IS NULL 判定有效；`BindingResponse.ownerName` 通过 identity 公开账号查询服务取（property 不直查 owner_account 表，§5.2 规则 1）。
3. Controller 只做协议适配；领域规则与事务全在 ApplicationService（编码约定 §2.2）；SQL 显式携带租户条件；全部查询禁 `selectOne`（P003 §12 发现 1，用 selectList + findFirst）。
4. SecurityConfig：台账路由按契约 x-roles 门禁，ROLE-004 负向 403。
5. 敏感写操作（创建/编辑/绑定/终止）写结构化日志（编码约定 §2.4/§2.5）。

**验证**：
- [ ] 契约 16 个操作全部实现且 TEST-CON-001/002 不回归
- [ ] ROLE-004 调用台账接口 403（TEST-SEC-004 M2 阶段负向）
- [ ] 手工冒烟：建楼栋房屋 → 建联系人 → 绑定两个业主账号 → 指定主要责任人 → 切换后历史保留（P003 §6 M2-2 第 5 条）

**预期结果**：台账 API 全链路可用，责任人唯一与历史语义正确。

### 步骤 3：前端 PAGE-ADM-002（子任务 D）
**目的**：交付 Community/楼栋/房屋维护页。
**操作**：
1. Community 卡片：展示 name/address（ROLE-001 可编辑对话框，保存走 updateCommunity）。
2. 楼栋区块：列表（name/code）、新建/编辑对话框（ROLE-001；ROLE-002 只读）。
3. 房屋区块：分页表格（buildingId 筛选 + keyword 搜索），列：房屋编号/楼栋/面积/备注/操作；新建/编辑对话框（ROLE-001）。
4. 通用页面状态全覆盖（Product Design §6：加载/空/成功/校验失败/系统失败/无权限/状态冲突）；样式 token 取值（design-system §3/§5）；走 api-client（编码约定 §3.1）。
5. 路由 `/admin/community`，页面角色 ROLE-001/002（假设 10）。

**验证**：
- [ ] `vue-tsc`/ESLint/build 全绿
- [ ] 楼栋/房屋增改查全链路可用（连后端）；ROLE-002 只读无编辑入口

**预期结果**：PAGE-ADM-002 交付。

### 步骤 4：前端 PAGE-ADM-003（子任务 E）
**目的**：交付业主联系人管理与房屋绑定页。
**操作**：
1. 联系人区块：分页列表（keyword 筛选）、新建对话框（name/phone/房屋多选 unitIds）、编辑对话框（name/phone，ROLE-003 只读或按契约可改——页面入口按 Product Design 限 ROLE-001/002）。
2. 绑定面板：选择房屋 → 绑定列表（有效 + 历史，主要缴费责任人标识"主要缴费责任人"徽标）；绑定业主账号（从 listOwnerAccounts 下拉选号 + isPrimaryPayer 开关）；切换责任人（二次确认）；终止绑定（effectiveTo 日期 + reason，二次确认）；历史关系与生效时间可追溯展示（AC-028 绑定部分）。
3. 通用页面状态 + token + api-client 同步骤 3。
4. 路由 `/admin/owner-contacts`，页面角色 ROLE-001/002。

**验证**：
- [ ] `vue-tsc`/ESLint/build 全绿
- [ ] 绑定/切换/终止/历史展示全链路可用（连后端）

**预期结果**：PAGE-ADM-003 交付。

### 步骤 5：测试与验证收口（子任务 F）
**目的**：绑定集成测试全绿，整体验证。
**操作**：
1. PropertyLedgerIntegrationTest（Testcontainers + MockMvc，application_role 真实连接）：
   - 绑定唯一性：同房屋两个 isPrimaryPayer=true 绑定 → 第二个触发原责任人结束，任一时刻唯一有效责任人
   - 时态切换：切换责任人后历史保留、effectiveTo 正确、listUnitBindings 返回全部历史
   - terminateBinding：失效后不再返回有效责任人；重复终止按假设 11（幂等 200，返回当前 BindingResponse）
   - ROLE-004 负向：维修账号访问 buildings/units/contacts/bindings 一律 403；getCommunity 200
   - 唯一约束：重复房屋编号/联系人手机号 409
2. 全量验证：`npm run verify` 全绿。
3. 手工冒烟按 P003 §6 M2-2 第 5 条执行。

**验证**：
- [ ] PropertyLedgerIntegrationTest 全绿
- [ ] `npm run verify` 全绿
- [ ] 手工冒烟通过（步骤 2 第 5 条）

**预期结果**：自动化测试 + 手工冒烟全部通过，可进入证据记录。

## 验收标准
- [x] `FR-ADM-003`：V1 单 Community，getCommunity/updateCommunity 可用，无跨 Community 操作入口
- [x] `FR-ADM-004`：楼栋/房屋维护全链路（名称与编码 Community 内唯一、房屋编号唯一、面积固定精度）
- [x] `FR-ADM-005`：联系人维护 + 房屋关联（手机号 Tenant 内唯一；财务字段边界由契约天然满足）
- [x] `FR-ADM-010`：多账号绑定 + 唯一主要缴费责任人 + 变更生效时间与历史（INV-003、AC-028 绑定部分）
- [x] `BR-003`/TEST-SEC-004 M2 阶段：ROLE-004 调用台账接口一律 403
- [x] Migration V6 通过 TEST-MIG-001/003/004；RLS 覆盖全部新表
- [x] 契约 16 个操作实现且 TEST-CON-001/002 不回归
- [x] `npm run verify` 全绿
- [x] 无新增生产依赖；未修改 `docs/06-api-contract.yaml` 与 `infra/**`

## 测试标准
- [ ] 验证命令：`npm run verify`（含 Java mvnw verify、TEST-CON-001/002、前端 4 项）
- [ ] 单元/集成测试：PropertyLedgerIntegrationTest（绑定唯一性/时态切换/ROLE-004 负向，TEST-SEC-004 M2 阶段口径）、MigrationTest 扩展（TEST-MIG-001/003/004）
- [ ] 手动验证：建楼栋房屋 → 建联系人 → 绑定两个业主账号 → 指定主要责任人 → 切换后历史保留

## 边界
### Always do（必须做）
- Controller 只做协议适配；事务与领域规则在 ApplicationService（编码约定 §2.2）
- 入参 DTO 带 Bean Validation；出参 DTO 与契约字段一致；密码类字段永不返回
- 业务异常统一 BusinessException + RFC 9457 + code；不泄露堆栈/SQL
- SQL 显式携带租户条件（编码约定 §2.6）；查询禁 selectOne（P003 发现 1）
- 绑定/责任人/终止等写操作记录结构化日志
- 前端唯一 HTTP 层走 api-client；样式 token 取值；组件 scoped；状态判别联合
- 使用 api-client 生成类型，不手写重复契约类型

### Ask first（需要确认）
- 假设 1~10 全部（用户确认后执行）
- 契约与 Active 文档冲突时（P003 §8 变更传播）：停止扩大修改，先更新权威文档并请项目负责人确认

### Never do（禁止做）
- 不实现 Excel 导入（M2-3）、业主账号写接口与业主登录（M2-4）、跨 Tenant 负向测试收口（M2-5）、Agent 相关
- 不修改 `docs/06-api-contract.yaml`、`infra/**`、无关 Active 文档
- 不新增生产依赖（POI/MinIO 属 M2-3）
- 不把 RLS 关掉或用超管绕过（TEST-MIG-004 语义是硬约束）
- 不在日志中记录密码、Session、密钥（NFR-SEC-002/003）
- 测试未通过不写证据、不更新团队文档、不提交

## 参考文档
- ExecPlan：`docs/plans/active/P003-m2-identity-and-ledger.md` §6 M2-2、§4 关键约束、§12 发现 1/2
- System Design：`docs/05-system-design.md` §5.2（模块依赖）、§6.2（可信上下文）、§6.3（字段级授权）、§7（四层防线/约束索引）、§8（UUID/UTC/version）
- API Contract：`docs/06-api-contract.yaml` tag `community`（16 个操作 + 17 个 schema + Offset/Limit/UnitIdParam 等参数）
- Domain Model：`docs/04-domain-model.md` ENTITY-PROP-001~004、ENTITY-IDN-002、INV-001/002/003、§7 幂等并发审计、§8 删除与归档（绑定失效代替删除）
- Product Design：`docs/03-product-design.md` PAGE-ADM-002、PAGE-ADM-003、§6 通用页面状态
- PRD：`docs/02-v1-prd.md` FR-ADM-003/004/005/010、AC-001/003/028、BR-002/003/006
- Quality Spec：`docs/08-quality-spec.md` TEST-MIG-001/003/004、TEST-SEC-004（M2 阶段口径）、§3.2 DoD
- 决策：ADR-009（RLS）、ADR-011（MyBatis-Plus）、ADR-012（服务端 Session/CSRF）
- 编码约定：`docs/coding-conventions.md` §2（Java 分层/命名/异常/数据审计/MyBatis-Plus）、§3（前端 API/目录/组件/状态/样式）（编码任务必填）
- 视觉基线：`docs/design-system.md` §3（token 色彩/间距/圆角/字号）、§4（EP 主题映射）、§5（按钮/卡片/表单样式）（前端任务必填；token 一律从 tokens.css 取值）
- 现有代码：`apps/server/src/main/java/com/propertyagent/server/identity/**`（M2-1 分层范式）、`config/{SecurityConfig,MybatisPlusConfig,TenantSqlInterceptor,GlobalExceptionHandler}.java`、`shared/{TenantContext,BusinessException}.java`、`apps/server/src/test/.../db/MigrationTest.java`、`apps/web/src/{router/index.ts,stores/auth.ts,admin/accounts/**}`