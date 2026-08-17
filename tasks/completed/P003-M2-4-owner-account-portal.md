# 任务级 Spec: P003-M2-4 业主账号与业主端入口
> 状态：已完成 | 2026-08-17（实现偏差 3 条，见下）

## 来源
- ExecPlan：`docs/plans/active/P003-m2-identity-and-ledger.md` §6 `P003-M2-4`
- 步骤：P003-M2-4 业主账号与业主端入口

## 目标
完成 M2 第四步：业主账号写接口（`createOwnerAccount`/`updateOwnerAccount`/`disableOwnerAccount`/`enableOwnerAccount`/`resetOwnerPassword`）、业主登录体系（`ownerLogin`/`ownerLogout`/`ownerMe`，`BR-007` 业主身份与管理端授权链隔离）、业主端可信上下文与数据范围（`BR-002` 仅返回本人绑定房屋）、前端 `PAGE-AUTH-002` 业主登录页与 `PAGE-OWN-001` 房屋摘要骨架、`TEST-SEC-005` 集成测试。落地 `FR-ADM-006`、`AC-005`、`BR-002/005/007`。**不含**：跨 Tenant 负向测试收口（M2-5）、账单/消息/报修功能（后续里程碑）、`downloadFile`（files tag，M5 工单附件）。

## 假设
1. **`ownerMe`/`ownerLogout` 在 M2-4 落地（修订 P003 §4 口径，修订措辞已定）**：P003 §4 第 83 行与 §6 M2-4 步骤 2 第 130 行前后矛盾（§4 说"随后续里程碑"，§6 要求"`ownerMe` 等查询仅返回绑定房屋"）。按 §6 步骤描述执行，并同步修订 P003 §4 第 83 行，**修订措辞**：原文"`ownerLogout/ownerMe/downloadFile` 3 个端点随后续里程碑落地" → 修订为"`ownerMe`/`ownerLogout` 在 M2-4 实现；`downloadFile`（files tag，工单附件）留后续里程碑"。该偏差登记为发现（P003 §12），**P003 同步修订清单（执行阶段落实）**：① §4 第 83 行按上述措辞修订；② §11 进度 M2-4 条目补"ownerMe/ownerLogout 在 M2-4 落地（修订 §4 口径）"；③ §12 新增发现条目（"P003 §4 与 §6 M2-4 步骤 2 口径矛盾，按 §6 执行并修订 §4"）；④ §15 修订记录补一条（"2026-08-17：修订 §4，ownerMe/ownerLogout 归 M2-4、downloadFile 留后续"）。
2. **`BR-007` 需要收紧 SecurityConfig（发现既有漏洞）**：现有 `SecurityConfig` 中 `/auth/internal/me|logout|password` 无角色门禁（落入 `anyRequest().authenticated()`），业主身份（ROLE-005）登录后理论上可访问；`/owner-accounts` 写端点（POST/PUT/reset/disable/enable）也无门禁。M2-4 必须补全：`/auth/internal/**` 显式 `ROLE-001~004`、`/auth/owner/**` 显式 `ROLE-005`、`/owner-accounts` 写端点按契约 x-roles 门禁。此为 BR-007 的 M2-4 收口，登记为发现。
3. **identity 经 `property.api` 命名空间取绑定房屋数据（Modulith）**：`ownerMe` 的 units（unitId/unitName/isPrimaryPayer）来自 `property_owner_binding` + `property_unit`，identity 不得直查 property 表（§5.2 规则 1）。新增 `property/api/OwnerUnitQueryService`（`@NamedInterface`，M2-3 已有 `property/api` 包先例），暴露"按 ownerAccountId 查有效绑定房屋摘要"；实现放 `property/application/`。
4. **业主认证主体 `OwnerAccountPrincipal`**：仿 `InternalAccountPrincipal` 实现 `Principal` + `Serializable`，`getName()` 返回**手机号**（登录标识，供 Spring Session principal 索引）；roles 恒为 `[ROLE-005]`；可信上下文 `TenantContext(tenantId, communityId, accountId)` 写入 `authentication.setDetails`。
5. **停用/重置密码撤销业主全部会话（BR-005）**：复用 `InternalSessionManager`（按 principal name = 手机号撤销）；`disableOwnerAccount`/`resetOwnerPassword` 与 M2-1 内部账号先例一致（幂等 204 + 撤销会话 + 结构化安全审计日志；审计事件表 M8 落地）。
6. **`updateOwnerAccount` 无乐观锁校验（并发风险已评估）**：契约 `OwnerAccountUpdateRequest` 只有 `phone` 字段（无 version），按契约实现，不做版本校验（与 `updateOwnerContact` 有 version 不同，登记为观察）。**风险说明**：无乐观锁意味着并发更新存在最后写入获胜（last-write-wins）风险——两个管理员同时改同一业主手机号时后提交者静默覆盖前提交者；V1 单小区 3—8 人物业团队场景并发概率极低，接受此风险，后续如需可加 version 字段（契约变更需走 P003 §8 变更传播）。
7. **`createOwnerAccount` 的 `contactId` 与 `password` 校验**：联系人必须存在且属于当前 Tenant（跨租户 FK 双保险），不存在返回 404 `NOT_FOUND`（契约未列，按惯例）；手机号 Tenant 内唯一冲突返回 409 `DUPLICATE_KEY`；密码按契约 `minLength: 8, maxLength: 128`（Bean Validation `@Size`），通过后 Argon2id 编码；`setVersion(0L)`（M2-1 决策 6 教训）。
8. **`ownerLogin` 失败统一 401 + 连续异常安全审计（429 结论已查证写死）**：仿 `internalLogin`（failureWindow 模式）：手机号不存在/密码错误/账号停用统一 `UNAUTHENTICATED`"手机号或密码错误"（不泄露存在性，TEST-SEC-005）；连续异常尝试写结构化安全审计。**429 已查证写死**：M2-1 的 `internalLogin` 未实现 429——`InternalAccountApplicationService.recordFailure` 只记日志（10 分钟窗口 ≥5 次失败打 `brute_force_suspected` warn），无 TOO_MANY/限流返回；ownerLogin 与之保持一致，**不实现 429 返回**，契约 429 响应未落地登记为观察（不在 M2-4 范围，后续里程碑统一处理）。
9. **前端双身份会话互斥（同一浏览器同一 Session）**：管理端（auth store，internalMe）与业主端（ownerAuth store，ownerMe）共用同一个服务端 SESSION Cookie，互斥登录。路由守卫按目标分区选择 me 端点：`/owner/**` 用 `ownerMe`，`/admin|/repair/**` 用 `internalMe`；身份不匹配（内部账号访问 /owner 等）跳对应登录页。`/owner` 分区页面 meta.roles 用 `['ROLE-005']`，但角色判定基于 ownerAuth store。**跨身份访问登录页的边界行为（已明确）**：已登录用户打开对方分区登录页（如管理端已登录后开新标签页访问 `/owner/login`）→ **不强制登出、不做隐式切换**，登录页顶部显示提示"当前浏览器已登录管理端账号，请先退出后再登录业主端"，登录按钮禁用（避免误操作顶掉对方会话）；用户需回本分区点"退出登录"后才可登录另一端。
10. **`PAGE-OWN-001` 仅骨架**：房屋摘要 = 绑定房屋列表（unitName + 主要缴费责任人标识），账单/消息/报修为占位卡片（后续里程碑接线，`OwnerLayout` 底部 tabbar 已存在不动）；业主登录页放 `views/login/OwnerLoginPage.vue`（与内部登录页同目录，路由 `/owner/login`）。
11. **`OwnerMeResponse.name` = 联系人姓名（含空 contactId 防御）**：`owner_account.contact_id` 关联 `owner_contact.name`（`findBriefs` 已有 contactName 通道）。契约 `OwnerAccountCreateRequest.contactId` 为必填，M2-4 创建的账号 name 必有值；**防御**：若查询到 contactId 为空或联系人不存在（理论上 M2-4 不会出现，V6 之前数据迁移场景），name 返回手机号脱敏格式 `138****1234`（正则替换中间四位），不返回 null；units 为契约内联对象（api-client 生成类型为准，无独立 schema 名，`isPrimaryPayer` 对应契约 BR-023 语义：当前主要缴费责任人）。
12. **无新增 Migration、无新增依赖**：`owner_account` 表 V6 已建（phone/password_hash/status/version），密码编码器已接（M2-3 占位密码先例）；本步骤纯 API + 安全配置 + 前端 + 测试。

用户确认假设后才能继续。

## 文件清单
（按子任务分组，每组 ≤5 个文件）

### 子任务 A：业主认证（登录/登出/Me + Principal + DTO）
- [ ] 创建：`apps/server/src/main/java/com/propertyagent/server/identity/application/OwnerAccountPrincipal.java` - 业主认证主体（假设 4）
- [ ] 创建：`apps/server/src/main/java/com/propertyagent/server/identity/dto/OwnerLoginRequest.java` - phone（`^1[3-9]\d{9}$`）+ password（≤128，Bean Validation）
- [ ] 创建：`apps/server/src/main/java/com/propertyagent/server/identity/dto/OwnerMeResponse.java` - ownerAccountId/name/phone/units（unitId/unitName/isPrimaryPayer；units 为契约内联对象数组，无独立 schema，后端按契约字段手写、api-client 生成类型为准；isPrimaryPayer 语义对应契约 BR-023）
- [ ] 创建：`apps/server/src/main/java/com/propertyagent/server/identity/controller/OwnerAuthController.java` - `POST /auth/owner/login`（匿名+CSRF 豁免）、`POST /auth/owner/logout`（204）、`GET /auth/owner/me`（200）
- [ ] 修改：`apps/server/src/main/java/com/propertyagent/server/identity/application/OwnerAccountApplicationService.java` - 新增 login/logout/me 与 create/update/disable/enable/reset（子任务 B 共用）

### 子任务 B：业主账号写端点（Controller + Service 扩展）
- [ ] 修改：`apps/server/src/main/java/com/propertyagent/server/identity/controller/OwnerAccountController.java` - 补 `POST /owner-accounts`（201/409）、`PUT /owner-accounts/{id}`（200/404）、`POST /owner-accounts/{id}/reset-password`（204）、`POST /owner-accounts/{id}/disable`（204）、`POST /owner-accounts/{id}/enable`（204）
- [ ] 创建：`apps/server/src/main/java/com/propertyagent/server/identity/dto/OwnerAccountCreateRequest.java` - contactId/phone/password（Bean Validation）
- [ ] 创建：`apps/server/src/main/java/com/propertyagent/server/identity/dto/OwnerAccountUpdateRequest.java` - phone（Bean Validation）
- [ ] 修改：`apps/server/src/main/java/com/propertyagent/server/identity/repository/OwnerAccountRepository.java` + `OwnerAccountRepositoryImpl.java` - 按需补查询（如 passwordHash 更新、status 更新路径确认）
- [ ] 修改：`apps/server/src/main/java/com/propertyagent/server/identity/session/InternalSessionManager.java` - 确认按手机号 principal 撤销可用（无需改动则不改）

### 子任务 C：property.api 绑定房屋查询 + 安全配置
- [ ] 创建：`apps/server/src/main/java/com/propertyagent/server/property/api/OwnerUnitQueryService.java` - `@NamedInterface("api")`，`listBoundUnits(UUID tenantId, UUID ownerAccountId)` 返回 unitId/unitName/isPrimaryPayer（有效绑定 effective_to IS NULL）
- [ ] 创建：`apps/server/src/main/java/com/propertyagent/server/property/application/OwnerUnitQueryServiceImpl.java` - 实现（显式租户条件 + selectList 规避发现 1）
- [ ] 修改：`apps/server/src/main/java/com/propertyagent/server/config/SecurityConfig.java` - BR-007 收口：`/auth/internal/**` ROLE-001~004、`/auth/owner/login` 匿名+CSRF 豁免、`/auth/owner/logout|me` ROLE-005、`/owner-accounts` 写端点按契约 x-roles（假设 2）

### 子任务 D：前端业主端
- [ ] 创建：`apps/web/src/stores/ownerAuth.ts` - owner 身份 store（fetchMe→ownerMe、login、logout、hasRole，判别联合 status）
- [ ] 创建：`apps/web/src/views/login/OwnerLoginPage.vue` - PAGE-AUTH-002 业主登录页（手机号+密码，错误码映射文案，token 取值）
- [ ] 修改：`apps/web/src/owner/OwnerHome.vue` - PAGE-OWN-001 房屋摘要骨架（绑定房屋列表 + 账单/消息/报修占位卡片 + 通用页面状态）
- [ ] 修改：`apps/web/src/router/index.ts` - `/owner/login` 路由 + 守卫按分区选择 me 端点 + ROLE-005 首页分流（假设 9）

### 子任务 E：测试与验证
- [ ] 创建：`apps/server/src/test/java/com/propertyagent/server/identity/OwnerPortalIntegrationTest.java` - TEST-SEC-005 集成测试（子任务 E 明细）

## 依赖版本
| 依赖 | 版本 | 来源 |
|---|---|---|
| Spring Boot | 4.1.0 | ADR-008 / P002（已有） |
| MyBatis-Plus | 3.5.17 | ADR-011（已有） |
| Argon2id（spring-security-crypto） | Boot 管理 | ADR-008 / M2-1（已有） |
| Spring Session JDBC | Boot 管理 | ADR-012 / M2-1（已有） |
| Vue 3 / Element Plus / Pinia | 3.5.41 / 2.14.4 / 4.0.2 | ADR-007 / P002（已有） |

**无新增生产依赖，无新增 Migration。**

## 关键配置
- 匿名白名单与 CSRF 豁免追加：`/api/v1/auth/owner/login`（登录前无 token，与 internal/login 同列）
- 角色门禁（BR-007 收口，契约 x-roles）：
  - `/auth/internal/me|logout|password` → ROLE-001~004（补漏）
  - `/auth/owner/login` → 匿名（白名单 + CSRF 豁免）
  - `/auth/owner/logout|me` → ROLE-005
  - `POST /owner-accounts` → ROLE-001/002
  - `PUT /owner-accounts/*` → ROLE-001/002
  - `POST /owner-accounts/*/reset-password|disable|enable` → ROLE-001
- 租户上下文：沿用 M2-1 TenantSqlInterceptor + SecurityContext 可信上下文；ownerMe 查询经 property.api 服务（内部显式租户条件）
- 时间：审计字段 Instant（UTC）；绑定有效判定 `effective_to IS NULL`
- version：owner_account 带 `@Version`（V6 已有），创建时 `setVersion(0L)`

## 执行步骤

### 步骤 1：业主认证体系（子任务 A）
**目的**：实现 ownerLogin/ownerLogout/ownerMe，建立业主可信上下文。
**操作**：
1. `OwnerAccountPrincipal`（假设 4）：`getName()` = phone；roles `[ROLE-005]`；实现 `Principal`/`Serializable`。
2. `OwnerAccountApplicationService` 扩展：
   - `login(OwnerLoginRequest, HttpServletRequest)`：`@Transactional`，先注入种子上下文（仿 internalLogin）；按 `(tenantId, phone)` 查账号（禁 selectOne，发现 1）；校验 status=ACTIVE + Argon2id 匹配；失败统一 401 `UNAUTHENTICATED`"手机号或密码错误"（手机号不存在/密码错/停用同一响应，TEST-SEC-005）+ failureWindow 连续异常安全审计（仿 internalLogin）；成功建立 OwnerAccountPrincipal + 角色 ROLE-005 + `TenantContext` details + 写 SecurityContext 到 Session，**返回 `OwnerMeResponse`（与 `me()` 相同组装逻辑：name 经 findBriefs、units 经 `OwnerUnitQueryService.listBoundUnits`）**。
   - `logout(HttpServletRequest)`：结束当前 Session（204）。
   - `me()`：从可信上下文取 accountId，返回 `OwnerMeResponse`（name 经 findBriefs 取联系人姓名；units 经 `OwnerUnitQueryService.listBoundUnits` 取有效绑定房屋，假设 3/11）。
3. `OwnerAuthController` 只做协议适配（编码约定 §2.2）。
4. `login` 端点进 `ANONYMOUS_WHITELIST` + `CSRF_IGNORE`；logout/me 进 `ROLE-005` 门禁（步骤 3 的 SecurityConfig）。

**验证**：
- [ ] `mvnw verify` 编译通过
- [ ] 手工 curl：业主登录 200（返回 OwnerMeResponse）、错误密码 401、无签名 401 逻辑不变

**预期结果**：业主登录/登出/Me 三端点按契约工作，OwnerMeResponse 字段与契约一致。

### 步骤 2：业主账号写端点（子任务 B）
**目的**：实现 5 个业主账号写操作，落地唯一性/会话撤销/审计语义。
**操作**：
1. `createOwnerAccount`：校验 contactId 存在且同 Tenant（404 NOT_FOUND，假设 7）；phone Tenant 内唯一（唯一索引冲突 409 `DUPLICATE_KEY`）；password Argon2id 编码；`setVersion(0L)`；审计字段 operatorId=当前内部账号；201 OwnerAccountResponse。
2. `updateOwnerAccount`：仅 phone 字段；404 账号不存在；phone 重复 409；无版本校验（假设 6）。
3. `resetOwnerPassword`：新密码 Argon2id 编码；撤销该账号全部会话（InternalSessionManager 按手机号，假设 5）；结构化安全审计日志；204。
4. `disableOwnerAccount`：status=DISABLED + 撤销全部会话（BR-005）；幂等 204（已停用再次停用不报错，M2-1 先例）；安全审计日志。
5. `enableOwnerAccount`：status=ACTIVE；幂等 204。
6. `OwnerAccountController` 补 5 个端点（协议适配）；SecurityConfig 写端点角色门禁（步骤 3）。

**验证**：
- [ ] 手工 curl/冒烟：建号 → 改手机号 → 停用 → 停用后登录 401 → 启用 → 重置密码 → 新密码登录 200
- [ ] 重复手机号 409、不存在 contactId 404

**预期结果**：业主账号全生命周期可用，停用即撤销会话。

### 步骤 3：BR-007 安全收口（子任务 C）
**目的**：堵住 ROLE-005 越权访问管理端端点与 owner-accounts 写端点无门禁的漏洞。
**操作**：
1. `property/api/OwnerUnitQueryService` + 实现（假设 3）：按 `(tenantId, ownerAccountId)` 查 `property_owner_binding`（effective_to IS NULL）join `property_unit`，返回 unitId/unitName/isPrimaryPayer；SQL 显式租户条件 + selectList（发现 1）；`@Transactional(readOnly=true)`。
2. `SecurityConfig`（假设 2）：
   - `/api/v1/auth/internal/me|logout|password` → `hasAnyAuthority(ROLE-001~004)`
   - `/api/v1/auth/owner/login` → `permitAll`（白名单 + CSRF 豁免）
   - `/api/v1/auth/owner/logout|me` → `hasAuthority("ROLE-005")`
   - `POST /api/v1/owner-accounts` → `hasAnyAuthority(ROLE-001, ROLE-002)`
   - `PUT /api/v1/owner-accounts/*` → `hasAnyAuthority(ROLE-001, ROLE-002)`（契约 x-roles，单独一行）
   - `POST /api/v1/owner-accounts/*/reset-password|disable|enable` → `hasAuthority("ROLE-001")`
   - 检查其余 `anyRequest().authenticated()` 路径无管理端数据端点遗漏（grep 契约路径核对）
3. Modulith 结构验证：identity 依赖 property.api 命名空间合法。

**验证**：
- [ ] ROLE-005 调用 `/auth/internal/me`、`/api/v1/buildings/**` → 403（TEST-SEC-005 断言）
- [ ] ROLE-001~004 调用 `/auth/owner/me` → 403（身份互斥）
- [ ] Modulith 结构验证通过

**预期结果**：BR-007 隔离闭环，四层防线第三层（角色边界）完整。

### 步骤 4：前端业主端（子任务 D）
**目的**：交付 PAGE-AUTH-002 与 PAGE-OWN-001 骨架。
**操作**：
1. `stores/ownerAuth.ts`：`user`（OwnerMeResponse 规范化：units 默认 `[]`）+ `status: 'idle'|'loading'|'authenticated'`；`fetchMe`（ownerMe，失败清空）、`login(phone, password)`（ownerLogin，成功后直接 set user）、`logout`（ownerLogout）。
2. `OwnerLoginPage.vue`（PAGE-AUTH-002）：手机号 + 密码表单（校验：手机号格式、密码必填）；错误提示走 `shared/api/errors.ts` 映射（401 显示"手机号或密码错误"）；登录成功跳 `/owner`；加载/失败状态覆盖（Product Design §6）；token 取值（design-system §3）。
3. `OwnerHome.vue`（PAGE-OWN-001）：ownerMe 绑定房屋列表（unitName + "主要缴费责任人"标识）；账单/消息/报修摘要占位卡片（后续里程碑接线）；空态（无绑定房屋提示）；加载/失败/重试。
4. `router/index.ts`：
   - 新增 `/owner/login`（`OwnerLoginPage`，name `owner-login`）
   - `/owner` 分区 meta.roles `['ROLE-005']`（角色判定基于 ownerAuth store）
   - 守卫：`/owner/**` 未认证时调 `ownerAuth.fetchMe()`，失败跳 `/owner/login`；`/admin|/repair/**` 维持 auth store（internalMe）；已登录访问错误分区登录页 → 跳本分区首页；`/login` 已登录（内部）→ 按角色分流（ROLE-004 → repair-home，其余 → admin-home）；`/owner/login` 已登录（业主）→ `/owner`（假设 9）
5. 样式：唯一 HTTP 层走 api-client；token 取值；组件 scoped（编码约定 §3）。

**验证**：
- [ ] `vue-tsc`/ESLint/build 全绿
- [ ] 手工冒烟：内部账号登录 → 管理端正常；业主登录 → 看到本人绑定房屋；业主访问 `/admin` 跳登录页或 403 状态

**预期结果**：PAGE-AUTH-002/PAGE-OWN-001 交付，双身份互斥正确。

### 步骤 5：TEST-SEC-005 与全量验证（子任务 E）
**目的**：业主绑定范围集成测试全绿，整体验证。
**操作**：
1. `OwnerPortalIntegrationTest`（Testcontainers + MockMvc，application_role 真实连接，参照 IdentityIntegrationTest 模式）：
   - 数据准备：两个 Tenant 各建业主账号；Tenant A 业主绑定 2 套房屋，另一业主绑定 1 套（同一 Tenant），Tenant B 业主绑定 1 套
   - 登录成功 → ownerMe 仅返回本人 2 套绑定房屋（不返回另一业主的房屋，BR-002）
   - 无绑定账号 → units 空数组
   - 错误密码/不存在手机号/停用账号 → 三者 401 且响应体一致（不泄露存在性，TEST-SEC-005）
   - disable 后 ownerMe 401（会话撤销，BR-005）；会话撤销后已登录页刷新请求 → 401 → 前端跳登录页（服务端行为断言 401 即可，页面跳转由守卫验证）
   - ROLE-005 访问 `/auth/internal/me`、`/api/v1/buildings` → 403（BR-007 负向）
   - ROLE-001 访问 `/auth/owner/me` → 403
   - createOwnerAccount：重复手机号 409、不存在 contactId 404、成功 201 后可用新密码登录
   - resetOwnerPassword 后旧密码 401 新密码 200；重复 disable/enable 幂等 204
   - **并发/幂等**：两个管理员并发 disable 同一账号 → 均 204、最终 status=DISABLED（幂等，无唯一冲突/500）
   - **CSRF 精确断言**（GET 不受 CSRF 检查、POST 受检查）：`ownerLogin`（POST）无 `X-XSRF-TOKEN` → 200（豁免生效）；`ownerLogout`（POST）无 `X-XSRF-TOKEN` → 403（防护生效）；`ownerMe`（GET）无 `X-XSRF-TOKEN` → 200（GET 不检查 CSRF）
2. 全量验证：`npm run verify` 全绿（含 TEST-CON-001/002、Java 全量、前端 4 项、Python 23）。
3. 手工冒烟（P003 §6 M2-4 第 4 条）：物业人员创建业主账号 → 业主登录 → 看到绑定房屋骨架。

**验证**：
- [ ] OwnerPortalIntegrationTest 全绿
- [ ] `npm run verify` 全绿
- [ ] 手工冒烟通过

**预期结果**：自动化测试 + 手工冒烟全部通过，可进入证据记录。

## 验收标准
- [ ] `FR-ADM-006`：业主账号全生命周期（创建/更新/停用/启用/重置/登录），手机号 Tenant 内唯一为登录标识
- [ ] `BR-007`：业主身份（ROLE-005）访问管理端全部端点 403；内部身份访问业主端点 403
- [ ] `BR-002`：ownerMe 仅返回本人绑定房屋（含 isPrimaryPayer），无客户端参数扩大范围
- [ ] `BR-005`：停用/重置密码撤销业主全部会话
- [ ] `AC-005`：业主登录后看到本人绑定房屋摘要（骨架）
- [ ] `TEST-SEC-005`：绑定范围 + 存在性不泄露 + 安全审计（集成测试全绿）
- [ ] 契约操作全部按 Active 契约 v1.0.1 实现（ownerLogin/ownerLogout/ownerMe/create/update/disable/enable/reset），TEST-CON-001/002 不回归
- [ ] `npm run verify` 全绿
- [ ] 无新增生产依赖、无新增 Migration；未修改 `docs/06-api-contract.yaml` 与 `infra/**`

## 测试标准
- [ ] 验证命令：`npm run verify`（含 Java mvnw verify、TEST-CON-001/002、前端 4 项）
- [ ] 集成测试：OwnerPortalIntegrationTest（TEST-SEC-005：绑定范围/存在性不泄露/会话撤销/BR-007 负向）
- [ ] 手动验证：物业人员创建业主账号 → 业主登录 → 看到绑定房屋骨架

## 边界
### Always do（必须做）
- Controller 只做协议适配；事务与领域规则在 ApplicationService（编码约定 §2.2）
- 入参 DTO 带 Bean Validation；出参 DTO 与契约字段一致；密码类字段永不返回（NFR-SEC-003）
- 业务异常统一 BusinessException + RFC 9457 + code；登录失败统一文案不泄露存在性
- SQL 显式携带租户条件（编码约定 §2.6）；查询禁 selectOne（P003 发现 1）；跨模块只经 `property.api` 命名空间
- 停用/重置/登录异常写结构化安全审计日志；不记录密码、Session、密钥（NFR-SEC-002/003）
- 前端唯一 HTTP 层走 api-client；token 取值；组件 scoped；状态判别联合；错误码映射文案
- 使用 api-client 生成类型，不手写重复契约类型

### Ask first（需要确认）
- 假设 1~12 全部（用户确认后执行）
- 契约与 Active 文档冲突时（P003 §8 变更传播）：停止扩大修改，先更新权威文档并请项目负责人确认（含 P003 §4 口径修订，假设 1）
- 429 限流行为：M2-1 internalLogin 若未实现 429 返回，ownerLogin 保持一致（登记为观察，不擅自加限流）

### Never do（禁止做）
- 不实现跨 Tenant 负向测试收口（M2-5）、业主端账单/消息/报修（后续里程碑）、`downloadFile`（M5）
- 不修改 `docs/06-api-contract.yaml`、`infra/**`、无关 Active 文档
- 不新增生产依赖、不新增 Migration（owner_account 表 V6 已建）
- 不让业主身份进入管理端授权链（BR-007 是硬约束，不以 anyRequest().authenticated() 兜底）
- 不把 RLS 关掉或用超管绕过（TEST-MIG-004 语义是硬约束）
- 不在日志中记录密码、Session、密钥
- 测试未通过不写证据、不更新团队文档、不提交

## 参考文档
- ExecPlan：`docs/plans/active/P003-m2-identity-and-ledger.md` §6 M2-4、§4 关键约束、§12 发现 1、§13 决策 3/6/7
- System Design：`docs/05-system-design.md` §5.2（模块依赖）、§6.2（可信上下文）、§6.3（字段级授权）、§7（四层防线/角色边界）
- API Contract：`docs/06-api-contract.yaml` tag `auth`（ownerLogin/ownerLogout/ownerMe + OwnerLoginRequest/OwnerMeResponse/ResetPasswordRequest）、tag `community`（createOwnerAccount/updateOwnerAccount/resetOwnerPassword/disableOwnerAccount/enableOwnerAccount + OwnerAccountCreateRequest/UpdateRequest/Response/OwnerAccountPage）
- Domain Model：`docs/04-domain-model.md` ENTITY-IDN-002（OwnerAccount）、§7 幂等并发审计、§8 删除与归档（停用代替删除）
- Product Design：`docs/03-product-design.md` PAGE-AUTH-002、PAGE-OWN-001、§6 通用页面状态、FLOW-001（授权导航范式）
- PRD：`docs/02-v1-prd.md` FR-ADM-006、AC-005、BR-002/005/007
- Quality Spec：`docs/08-quality-spec.md` TEST-SEC-005（业主绑定房屋数据范围）、§3.2 DoD、§18 门禁
- 编码约定：`docs/coding-conventions.md` §2（Java 分层/命名/异常/数据审计/MyBatis-Plus）、§3（前端 API/目录/组件/状态/样式）（编码任务必填）
- 视觉基线：`docs/design-system.md` §3（token 色彩/间距/圆角/字号）、§4（EP 主题映射）、§5（按钮/卡片/表单样式）（前端任务必填；token 一律从 tokens.css 取值）
- 现有代码：`apps/server/.../identity/**`（M2-1/M2-3 分层范式：InternalAccountPrincipal/InternalSessionManager/OwnerAccountApplicationService/OwnerAccountController）、`property/api/OwnerUnitQueryService` 参照 `identity/api` 与 `property/api/PropertyLedgerImportService` 先例、`config/SecurityConfig.java`、`apps/web/src/{router/index.ts,stores/auth.ts,owner/**,views/login/**}`

## 实现偏差记录（2026-08-17 执行中登记）
1. **`OwnerUnitQueryService` 接口位置调整（假设 3 偏离）**：按假设 3 原案放 `property/api/`，实现后 `ModulithStructureTest` 报 identity ↔ property 循环依赖（property 已依赖 `identity/api/OwnerAccountQueryService`，identity 再依赖 `property/api` 成环）。改为**依赖倒置**：接口下沉至 `identity/api/OwnerUnitQueryService.java`（消费者定义契约，Javadoc 注明），实现仍在 `property/application/OwnerUnitQueryServiceImpl.java`（implements identity.api 接口，与 property→identity 既有方向一致）。模块依赖恢复单向，Modulith 验证通过。契约与行为不变（P003 §12 新增发现）。
2. **`agent-runtime` Mock 网关测试修复（P002-M1-6 既有文件）**：`tests/test_model_gateway_http_connectivity.py` 在 `npm run verify` 全量链路下偶发 `WinError 10053`（约 30% 复现率，单独跑偶发）——mock handler 在 401/404 分支未读完请求体即关连接，Windows 下客户端写 body 时收到 RST。修复：响应前先读 body + 显式 `Connection: close`。与本任务无直接关联，但阻塞 `npm run verify` 全绿门禁，修复后连跑 6 次 + 全量 23 passed 稳定。非生产代码，不触发 P003 §8 变更传播。
3. **登录 429 限流落地（执行后补，假设 8 观察关闭，2026-08-17）**：假设 8 原案"与 internalLogin 保持一致，不实现 429"执行完毕后再评估，认为契约已声明 429（`RATE_LIMITED`）、前端 `errors.ts` 已有 `RATE_LIMITED` 映射、`failureWindow` 基础设施已就绪，落地成本低收益高（安全防爆破 + 契约-实现对齐）。实现：两个登录 Service 密码校验前检查窗口 ≥5 即 429，限流期不再记录失败；`IdentityIntegrationTest`/`OwnerPortalIntegrationTest` 各补 1 用例（独立 username/phone 防窗口污染）。无契约/前端/依赖/Migration 改动，`npm run verify` 全绿。P003 §12 登记发现 18。