# 任务级 Spec: P003-M2-1 identity 模块与内部账号认证
> 状态：已完成 | 2026-08-14

## 来源
- ExecPlan：`docs/plans/active/P003-m2-identity-and-ledger.md` §6 `P003-M2-1`
- 步骤：P003-M2-1 identity 模块与内部账号认证

## 目标
完成 M2 第一步：内部账号体系（Migration V4 + 11 个 API 操作 + 前端登录页与账号管理页），落地 `FR-ADM-001/002`（登录/退出/停用/改密/重置 + 多角色授权）、`AC-002`（多角色显式并集）、`FLOW-001` 全链路，通过 `TEST-IDN-001` 与手工冒烟。**不含**业主账号（M2-4）、property 台账（M2-2）、Excel 导入（M2-3）。

## 假设
1. **登录租户上下文**：`internal_account` 在 FORCE RLS 下，未设置 `app.tenant_id` 时查询 0 行（TEST-MIG-004 语义）。登录时不知道租户，因此登录事务内先 `set_config('app.tenant_id', 种子 Tenant ID)`（V1 单 Tenant 事实，BR-006/INV-002；种子 ID 与 V3/MigrationTest 常量一致），再按 username 查账号。登录成功的业务查询沿用同一可信上下文。
2. **Controller 归属**：`/auth/*` 与 `/admin/accounts/*` 的 Controller 放 `identity` 模块内（该模块即"身份、账号、角色、会话授权"，System Design §5.1）；`web` 模块只保留 `/internal/*` 入口现状。
3. **角色分配语义**：`updateInternalAccount` 传 roles = 全量替换当前**有效**分配（结束现有 effective_to，插入新分配，保留历史，ENTITY-IDN-003 时态语义）；roles 不传 = 不改角色。`createInternalAccount` 的 roles 仅允许 `ROLE-001~004`（`ROLE-005` 是业主账号体系，BR-007 隔离，M2-4 落地）。
4. **审计字段**：`internal_account` 带 `created_by/created_at/updated_by/updated_at` 四审计字段（编码约定 §2.5 基类统一维护；V3 种子表历史遗留不动）。"连续异常尝试写安全审计"与"重置结果写安全审计"在 M2 以**结构化安全日志**落地（编码约定 §2.5：审计事件表 M8 落地）。
5. **停用/启用幂等**：对已停用账号再 disable、已启用账号再 enable 均返回 204（无状态变化，契约未定义 409）。
6. **CSRF**：`POST /auth/internal/login` 加入匿名白名单并豁免 CSRF（登录前无 token）；登录后写操作走 CSRF：`CookieCsrfTokenRepository`（HttpOnly=false 读 cookie），前端 client 拦截器自动回传 `X-XSRF-TOKEN`。
7. **登录成功跳转**：`ROLE-004`（维修人员）→ `/repair`，其余角色 → `/admin`；`FLOW-001` 授权导航 + 无权页面 403 状态（通用页面状态"无权限"）。
8. **429 限流**：契约保留 429 响应，但 M2 不实现应用层限流（反向代理限流属比赛部署配置，P003 未列入 M2 步骤），测试不覆盖 429。
9. **分页与排序**：`listInternalAccounts` 的 sort 白名单 = `createdAt`、`username`（- 前缀倒序，契约"服务端白名单"语义）；role/status 为可选筛选。

用户确认假设后才能继续。

## 文件清单
（按子任务分组，每组 ≤5 个文件；总量超限由子任务边界控制）

### 子任务 A：Migration V4
- [ ] 创建：`apps/server/src/main/resources/db/migration/V4__identity_internal_accounts.sql` - internal_account + role_assignment + RLS Policy + 索引 + 唯一约束

### 子任务 B：租户上下文与事务基础设施
- [ ] 创建：`apps/server/src/main/java/com/propertyagent/server/shared/TenantContext.java` - 从 SecurityContext 读 tenant/community 的上下文工具（登录后建立）
- [ ] 创建：`apps/server/src/main/java/com/propertyagent/server/config/TenantSqlInterceptor.java` - MyBatis-Plus 拦截器：事务执行前 `set_config('app.tenant_id'/'app.community_id', ..., true)`（System Design §7.2）
- [ ] 创建：`apps/server/src/main/java/com/propertyagent/server/shared/BusinessException.java` - 业务异常（稳定错误码 `xxx_yyy`，编码约定 §2.4）
- [ ] 修改：`apps/server/src/main/java/com/propertyagent/server/config/GlobalExceptionHandler.java` - 增加 BusinessException → RFC 9457 Problem Details（type=错误码、code 字段）映射；契约错误码清单：`UNAUTHENTICATED/FORBIDDEN/NOT_FOUND/VERSION_CONFLICT/DUPLICATE_KEY/INVALID_OLD_PASSWORD/VALIDATION_FAILED`

### 子任务 C：identity 后端（11 个 API）
- [ ] 创建：`apps/server/src/main/java/com/propertyagent/server/identity/controller/InternalAccountController.java` - 11 个端点协议适配（校验、状态码、DTO 转换），不含业务逻辑
- [ ] 创建：`apps/server/src/main/java/com/propertyagent/server/identity/application/InternalAccountApplicationService.java` - 事务边界与领域规则：登录（统一失败文案、Argon2id 校验、连续异常写结构化日志、建可信上下文）、改密（旧密码校验）、停用/重置（撤销全部 Session）、多角色并集
- [ ] 创建：`apps/server/src/main/java/com/propertyagent/server/identity/domain/InternalAccount.java` + `RoleAssignment.java` - 领域对象（DO，含 `@Version`）
- [ ] 创建：`apps/server/src/main/java/com/propertyagent/server/identity/repository/InternalAccountRepository.java` - Repository 接口（租户内查询、username 唯一性、有效角色查询）
- [ ] 创建：`apps/server/src/main/java/com/propertyagent/server/identity/repository/InternalAccountRepositoryImpl.java` + `InternalAccountMapper.java` - MyBatis-Plus 实现（SQL 显式携带租户条件，编码约定 §2.6）

### 子任务 D：identity DTO 与安全配置
- [ ] 创建：`apps/server/src/main/java/com/propertyagent/server/identity/dto/` - InternalLoginRequest、InternalMeResponse、InternalAccountCreateRequest/UpdateRequest/Response、InternalAccountPage、PasswordChangeRequest、ResetPasswordRequest（字段与契约一致，入参带 Bean Validation）
- [ ] 创建：`apps/server/src/main/java/com/propertyagent/server/identity/dto/InternalAccountConverter.java` - 实体 ↔ DTO 映射
- [ ] 修改：`apps/server/src/main/java/com/propertyagent/server/config/SecurityConfig.java` - 登录端点匿名白名单 + CSRF 豁免；`CookieCsrfTokenRepository` 配置
- [ ] 创建：`apps/server/src/main/java/com/propertyagent/server/identity/session/InternalSessionManager.java` - 基于 Spring Session `FindByIndexNameSessionRepository` 撤销指定账号全部 Session（登录时以 username 建立 principal 索引）

### 子任务 E：前端登录与账号管理
- [ ] 修改：`apps/web/src/views/login/LoginPlaceholder.vue` → 替换为真登录页 `InternalLoginView.vue` - PAGE-AUTH-001（用户名/密码、统一失败文案、加载/校验失败/系统失败状态）
- [ ] 修改：`apps/web/src/stores/auth.ts` - 扩展为 auth-store：login/logout/fetchMe，状态判别联合 `idle/loading/success/error`，存储 InternalMeResponse
- [ ] 修改：`apps/web/src/router/index.ts` - 路由守卫（未登录→/login、按角色导航、无权限 403 状态）+ `admin/accounts` 路由
- [ ] 创建：`apps/web/src/shared/components/ForbiddenPage.vue` - 无权限状态页（FLOW-001 无权页面）
- [ ] 创建：`apps/web/src/admin/accounts/AccountManagementPage.vue` + `components/` - PAGE-ADM-001：列表（分页/角色/状态筛选）、创建、角色分配、停用/启用、重置密码

### 子任务 F：测试
- [ ] 修改：`apps/server/src/test/java/com/propertyagent/server/db/MigrationTest.java` - 新增 V4 断言：表存在、唯一约束、RLS 生效（TEST-MIG-001/003/004 扩展）
- [ ] 创建：`apps/server/src/test/java/com/propertyagent/server/identity/IdentityIntegrationTest.java` - TEST-IDN-001（Testcontainers + Spring Boot Test + MockMvc，application_role 真实连接）：登录正反例（统一失败文案）、多角色并集正反例（AC-002）、停用撤销会话（BR-005）、改密后其余会话失效、重置后全部会话失效

## 依赖版本
| 依赖 | 版本 | 来源 |
|---|---|---|
| Spring Boot | 4.1.0 | ADR-008 / P002 |
| Spring Session JDBC | Boot 管理 | ADR-012（已有，V2 表） |
| Argon2 PasswordEncoder | Boot 管理（BouncyCastle） | System Design §6.1（已有） |
| MyBatis-Plus | 3.5.17 | ADR-011（已有） |
| Flyway | Boot 管理 | ADR-008（已有） |
| Testcontainers PostgreSQL | 2.0.5（BOM） | P002 已确认 |
| Vue 3 / Element Plus / Pinia | 3.5.41 / 2.14.4 / 4.0.2 | ADR-007 / P002（已有） |

**无新增生产依赖**（POI/MinIO 属 M2-3）。

## 关键配置
- 登录端点：`POST /auth/internal/login` 匿名 + CSRF 豁免；其余 `/admin/**`、`/auth/internal/**` 保持 `authenticated()` + 角色门禁（ROLE-001 才可访问 `/admin/accounts/**`）
- Session：Spring Session JDBC（V2 表），登录成功后以 username 建立 principal 索引（供停用/重置撤销会话）
- 租户上下文：每个业务事务经 TenantSqlInterceptor `set_config(..., true)` 注入（事务局部，System Design §7.2）
- 密码：Argon2id（已有 Bean），禁止明文/日志记录（NFR-SEC-003）
- 时间一律 `Instant`（ISO-8601 UTC）；`version` 乐观锁（契约 string 类型，DTO 层序列化）

## 执行步骤

### 步骤 1：Migration V4（子任务 A）
**目的**：建立内部账号与角色分配表，纳入 RLS 四层防线。
**操作**：
1. 创建 `V4__identity_internal_accounts.sql`：
   - `internal_account`：id UUID PK、tenant_id UUID NOT NULL、community_id UUID NOT NULL、username VARCHAR(64) NOT NULL、display_name VARCHAR(64) NOT NULL、phone VARCHAR(20) NULL、password_hash VARCHAR(255) NOT NULL（Argon2id）、status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE'（ACTIVE/DISABLED）、version BIGINT NOT NULL DEFAULT 0、created_by/created_at/updated_by/updated_at（假设 4）
   - `role_assignment`：id UUID PK、account_id UUID NOT NULL REFERENCES internal_account(id)、role VARCHAR(20) NOT NULL（V1 五角色枚举）、effective_from TIMESTAMPTZ NOT NULL、effective_to TIMESTAMPTZ NULL
   - 唯一约束：`uq_internal_account_username_tenant`（tenant_id, username）；`uq_role_assignment_account_active`（account_id, role）WHERE effective_to IS NULL（同账号同角色同时最多一个有效分配）
   - 索引：account_id、role、effective_to；RLS Policy（tenant_id/account 维度）+ ENABLE/FORCE ROW LEVEL SECURITY
2. 参照 V3 的 RLS 写法（policy 只依赖行值与事务局部上下文）。

**验证**：
- [ ] `TEST-MIG-001`：空库升级含 V4 成功
- [ ] `TEST-MIG-003`（新增约束断言）：username 租户内唯一、同账号同角色仅一个有效分配
- [ ] `TEST-MIG-004`：application_role 未设上下文 0 行、设本租户上下文可见、跨租户 0 行
- [ ] 现有 V1~V3 断言不回归

**预期结果**：V4 空库迁移成功，RLS 生效，约束与索引正确。

### 步骤 2：租户上下文与异常基础（子任务 B）
**目的**：让所有业务事务自动注入租户上下文，统一业务异常输出。
**操作**：
1. `TenantContext`：从 SecurityContext 的 Principal（含 tenantId/communityId/roles）读取当前可信上下文（System Design §6.2）；登录端点写入。
2. `TenantSqlInterceptor`（MyBatis-Plus 拦截器）：@Transactional 事务开始时执行 `SELECT set_config('app.tenant_id', ?, true)` 与 `set_config('app.community_id', ?, true)`；无上下文时不注入（登录事务单独处理，假设 1）。
3. `BusinessException(code, message)` 放 shared；GlobalExceptionHandler 增加处理：ProblemDetails 带 `type=urn:problem:xxx`、`code`、`title/detail` 中文文案、不泄露堆栈（编码约定 §2.4、契约 ProblemDetails schema）。

**验证**：
- [ ] `mvnw verify` 编译通过；现有测试不回归
- [ ] 集成测试中业务写操作在 application_role 下成功（证明 set_config 生效）

**预期结果**：业务异常统一 RFC 9457 + code；事务自动注入租户上下文。

### 步骤 3：identity 后端 11 个 API（子任务 C/D）
**目的**：实现内部账号认证与管理全链路。
**操作**：
1. 按契约逐一实现（操作/路径/角色见"参考文档 API 部分"）：
   - `internalLogin`：查询账号（登录事务内先 set_config 种子 tenant，假设 1）→ Argon2id 校验 → 失败统一 401"账号或密码错误"（含账号不存在、密码错误、停用，BR-005）→ 连续异常尝试写结构化安全日志 → 成功建立 Session（principal 含账号/角色/tenant/community）+ 返回 InternalMeResponse
   - `internalLogout`：销毁当前 Session，204
   - `internalMe`：从可信上下文返回账号/角色/tenant/community（InternalMeResponse）
   - `changeOwnPassword`：校验旧密码，失败 400 `INVALID_OLD_PASSWORD`；成功后除当前 Session 外全部失效；新密码 Argon2id
   - `createInternalAccount`：ROLE-001；初始密码管理员设置；username 租户内唯一冲突 409 `DUPLICATE_KEY`；roles 限 ROLE-001~004（假设 3）
   - `getInternalAccount` / `listInternalAccounts`：ROLE-001；分页 offset/limit、sort 白名单、role/status 筛选；不返回密码类字段
   - `updateInternalAccount`：ROLE-001；displayName 必填；roles 全量替换有效分配（保留历史）；version 乐观锁冲突 409 `VERSION_CONFLICT`
   - `resetInternalPassword`：ROLE-001；重置后该账号全部 Session 失效；写结构化安全日志（假设 4）
   - `disableInternalAccount`：ROLE-001；事务内状态置 DISABLED + 撤销该账号全部 Session（BR-005，InternalSessionManager）
   - `enableInternalAccount`：ROLE-001；幂等 204（假设 5）
2. Controller 只做协议适配；领域规则与事务全在 ApplicationService（编码约定 §2.2）。
3. 敏感操作（创建/停用/重置/改密）写结构化日志（含租户、操作对象 ID，编码约定 §2.4/§2.5）。
4. SecurityConfig：`/auth/internal/login` 加入匿名白名单 + CSRF 豁免；`/admin/accounts/**` 限 ROLE-001；其余登录后角色并集授权（AC-002 服务端）。

**验证**：
- [ ] 契约操作全部实现（11 个 operationId 与契约路径/请求/响应一致，TEST-CON-001/002 不回归）
- [ ] TEST-IDN-001 全绿（步骤 5）
- [ ] 手工冒烟：经理登录 → 建号 → 授权 → 退出 → 停用后登录被拒

**预期结果**：内部账号认证与管理 API 全链路可用，角色门禁与并集授权正确。

### 步骤 4：前端 PAGE-AUTH-001 + PAGE-ADM-001（子任务 E）
**目的**：替换登录占位页为真登录页，交付账号管理页，落地 FLOW-001。
**操作**：
1. 登录页：替换 `LoginPlaceholder.vue`；表单（用户名/密码）、提交 loading 防重复、失败统一提示"账号或密码错误"、成功按角色跳转（假设 7）；视觉按设计系统（token 取值，禁止硬编码，设计系统 §3/§5）。
2. auth-store：login/logout/fetchMe 走 api-client（唯一 HTTP 层，编码约定 §3.1）；状态判别联合；存储 me 数据供导航与守卫。
3. 路由守卫：未登录 → /login；已登录按角色校验目标路由；无权 → ForbiddenPage（403 状态，FLOW-001 第 4 步）；CSRF token 注入（假设 6）。
4. PAGE-ADM-001 账号管理页：列表（分页、角色/状态筛选）、创建对话框（username/displayName/初始密码/手机号/角色多选）、编辑（displayName/角色）、停用/启用、重置密码（二次确认）；覆盖通用页面状态：加载/空/成功/校验失败/系统失败/无权限/状态冲突（Product Design §6）。
5. 组件拆分：列表、表单对话框放 `admin/accounts/components/`；样式 scoped + token。

**验证**：
- [ ] `vue-tsc`/ESLint/build 全绿
- [ ] 登录成功跳转、失败提示、403 状态页正确
- [ ] 账号管理页增删改查/停用/重置全链路可用（连后端）

**预期结果**：真登录页 + 账号管理页交付，FLOW-001 全链路走通。

### 步骤 5：测试与验证收口（子任务 F）
**目的**：TEST-IDN-001 与 Migration 测试扩展全绿，整体验证。
**操作**：
1. MigrationTest 扩展 V4 断言（步骤 1 验证）。
2. IdentityIntegrationTest（TEST-IDN-001）：
   - 多角色并集正反例（AC-002）：ROLE-001+ROLE-002 可访问其并集能力；ROLE-002 单独不能访问 `/admin/accounts/**`（403）
   - 停用撤销会话（BR-005）：登录 → 管理员停用 → 旧 Session 请求 401
   - 改密语义：改密后旧密码登录失败、其余 Session 失效、当前 Session 有效
   - 重置语义：重置后全部 Session 失效、新密码可登录
   - 登录失败统一文案：不存在账号/错密码/停用账号 → 同一 401 响应
3. 全量验证：`npm run verify` 全绿（前端 4 项 + TEST-CON-001/002 + Java mvnw verify + Python 不受影响）。

**验证**：
- [ ] TEST-IDN-001 全绿
- [ ] `npm run verify` 全绿
- [ ] 手工冒烟：经理登录 → 建号 → 授权 → 退出 → 停用后登录被拒（P003 §6 M2-1 第 5 条）

**预期结果**：自动化测试 + 手工冒烟全部通过，可进入证据记录。

## 实现注记（2026-08-14 项目负责人确认）

### 注记 1：TenantSqlInterceptor 连接与生命周期
- **禁止** `factory.openSession()` 新开连接执行 set_config（新连接事务与业务 SQL 无关，注入无效）。
- 用当前 Executor 的事务连接：`((Executor) invocation.getTarget()).getTransaction().getConnection()`，`PreparedStatement` 执行 `SELECT set_config('app.tenant_id', ?, true)`（参数化，tenantId 取可信上下文，community_id 同法）。
- 用 MyBatis-Plus `InnerInterceptor`（`beforeQuery`/`beforeUpdate` 钩子，与 ADR-011 生态一致），非裸 `@Intercepts`。
- `INJECTED` ThreadLocal 必须经 `TransactionSynchronizationManager.registerSynchronization` 在 `afterCompletion` 清除，防止线程池复用后新事务漏注入（FORCE RLS 下静默 0 行）。
- 登录事务：TenantContext 为 null 时拦截器跳过，由登录 ApplicationService 手动 set_config 种子 Tenant（假设 1）。

### 注记 2：登录失败日志与阈值
- 每次登录失败写结构化安全日志（字段取请求侧：username、IP、原因；无可信上下文）。
- 内存滑动计数（ConcurrentHashMap username → 失败时间戳队列，单机 ADR-012 拓扑够用）连续 5 次升 WARN 并标记 `brute_force_suspected`；账号锁定留 M8。

### 注记 3：InternalSessionManager 双保险
- V2 已有 `spring_session_attributes` 表（MigrationTest 已断言），无需改表。
- 登录成功后**手动** `session.setAttribute(FindByIndexNameSessionRepository.PRINCIPAL_NAME_INDEX_NAME, username)`，不赌 Spring Security 自动建索引。
- 停用/重置：`findByPrincipalName(username)` → `deleteById` 全部撤销；改密：撤销该账号全部 Session 但**排除当前会话**。

### 注记 4：角色差量替换
- 只结束被移除角色的有效分配（effective_to=now），插入新增角色；未变角色记录不动（保留 ROLE-001 历史连续性）。
- 并发兜底：部分唯一索引 `(account_id, role) WHERE effective_to IS NULL`，捕获唯一冲突转 409 `DUPLICATE_KEY`。

### 注记 5：路由守卫以 me 接口为准
- SESSION 是 HttpOnly Cookie，前端 JS 读不到，**禁止**用 cookie 判断登录态。
- `router.beforeEach`：`status === 'idle'` 且目标非 /login → `await fetchMe()`；200 继续角色检查（`to.meta.roles` 不含 → `forbidden` 403 页），401 → `logout()` 清状态 + 跳 `/login?redirect=...`。
- 代价：刷新页面多一次 me 请求，这是唯一可靠判据。

## 验收标准
- [ ] `FR-ADM-001`：登录、退出、停用、改密、管理员重置全部可用（PAGE-AUTH-001 + 服务端）
- [ ] `FR-ADM-002`：经理可授予/调整一个或多个角色，多角色按显式并集授权（AC-002 服务端 + 前端）
- [ ] `BR-005`：停用后会话立即撤销、不能登录或执行新操作（历史保留操作者标识）
- [ ] `FLOW-001` 全链路：登录失败统一提示、首页授权导航、无权页面 403 状态
- [ ] Migration V4 通过 TEST-MIG-001/003/004；RLS 覆盖新表
- [ ] 契约 11 个操作实现且 TEST-CON-001/002 不回归
- [ ] `npm run verify` 全绿
- [ ] 无新增生产依赖；未修改 `docs/06-api-contract.yaml` 与 `infra/**`

## 测试标准
- [ ] 验证命令：`npm run verify`（含 Java mvnw verify、TEST-CON-001/002、前端 4 项）
- [ ] 单元/集成测试：`TEST-IDN-001`（IdentityIntegrationTest）、MigrationTest 扩展（TEST-MIG-001/003/004）
- [ ] 手动验证：经理登录 → 建号 → 授权 → 退出 → 停用后登录被拒；账号管理页全链路

## 边界
### Always do（必须做）
- Controller 只做协议适配；事务与领域规则在 ApplicationService（编码约定 §2.2）
- 入参 DTO 带 Bean Validation；出参 DTO 与契约字段一致，密码类字段永不返回
- 业务异常统一 BusinessException + RFC 9457 + code；不泄露堆栈/SQL
- 每次业务事务注入租户上下文（set_config），SQL 显式携带租户条件（编码约定 §2.6）
- 敏感操作（创建/停用/重置/改密）写结构化日志
- 前端唯一 HTTP 层走 api-client；样式 token 取值；组件 scoped；状态判别联合
- 使用 api-client 生成类型，不手写重复契约类型

### Ask first（需要确认）
- 假设 1~9 全部（用户确认后执行）
- 契约与 Active 文档冲突时（§8 变更传播）：停止扩大修改，先更新权威文档并请项目负责人确认

### Never do（禁止做）
- 不实现业主账号（M2-4 范围）、台账（M2-2）、导入（M2-3）、Agent 相关
- 不修改 `docs/06-api-contract.yaml`、`infra/**`、无关 Active 文档
- 不新增生产依赖（POI/MinIO 属 M2-3）
- 不把 RLS 关掉或用超管绕过（TEST-MIG-004 语义是硬约束）
- 不在日志中记录密码、Session、密钥（NFR-SEC-002/003）
- 测试未通过不写证据、不更新团队文档、不提交

## 参考文档
- ExecPlan：`docs/plans/active/P003-m2-identity-and-ledger.md` §6 M2-1、§4 关键约束
- System Design：`docs/05-system-design.md` §6（认证/可信上下文/字段级授权）、§7（RLS/角色边界）、§8（UUID/UTC/version）、§9（幂等/乐观锁）
- API Contract：`docs/06-api-contract.yaml` tag `auth`、`admin-accounts`（11 个操作 + 8 个 schema + Offset/Limit/Sort/AccountId 参数）
- Domain Model：`docs/04-domain-model.md` ENTITY-IDN-001/003、INV-001、BR-005
- Product Design：`docs/03-product-design.md` FLOW-001、PAGE-AUTH-001、PAGE-ADM-001、§6 通用页面状态
- PRD：`docs/02-v1-prd.md` FR-ADM-001/002、AC-002/003、BR-001/005
- Quality Spec：`docs/08-quality-spec.md` TEST-IDN-001、TEST-MIG-001/003/004、§3.2 DoD
- 决策：ADR-009（RLS）、ADR-011（MyBatis-Plus）、ADR-012（服务端 Session/CSRF）、ADR-013（serviceAuth）
- 编码约定：`docs/coding-conventions.md` §2（Java 分层/命名/异常/数据审计/MyBatis-Plus）、§3（前端 API/目录/组件/状态/样式）（编码任务必填）
- 视觉基线：`docs/design-system.md` §3（token 色彩/间距/圆角/字号）、§4（EP 主题映射）、§5（按钮/卡片/表单样式）（前端任务必填；token 一律从 tokens.css 取值）
- 现有代码：`apps/server/src/main/java/com/propertyagent/server/config/SecurityConfig.java`、`GlobalExceptionHandler.java`、`apps/server/src/test/.../MigrationTest.java`、`apps/web/src/router/index.ts`、`stores/auth.ts`、`shared/api/http.ts`