# 任务级 Spec: P003-M2-5 安全与隔离测试收口

> 状态：完成 | 2026-08-19 | 2026-08-19 项目负责人冒烟确认后归档

## 来源
- ExecPlan：`docs/plans/active/P003-m2-identity-and-ledger.md` §6 `P003-M2-5 安全与隔离测试收口`
- 当前进度：`docs/CURRENT.md`（M2-5a 已完成，决策 8 ② 留本步骤第 6 步）

## 目标

完成 P003-M2-5 六步收口：
1. `TEST-SEC-001~003`：内部账号、业主、导入入口跨 Tenant 越权负向（`AC-003`）；对象 ID 猜测统一响应；安全事件（M2 口径：结构化日志）。
2. `TEST-MIG-002/005`：增量升级（V3 → V6/V7/V8）与回滚验证（expand/contract 检查）。
3. `PAGE-HOME-001` 管理工作台骨架（授权导航分区，数据摘要 M8 接线）。
4. 前端冒烟：管理端六页 + 业主端两页通用状态抽查；Nginx 同源代理下全链路 200。
5. 全量回归：`npm run verify` 全绿；`TEST-MIG-001~005` 全量通过。
6. 服务端彻底强制"一个联系人最多一个业主账号"（决策 8）：Migration V8 唯一索引 + 契约错误码 `CONTACT_ACCOUNT_EXISTS` 升级 + 替换 M2-5a 方案 B + 导入路径对齐 + 文档登记 + 补集成测试。

## 现状盘点（2026-08-19，分支 `feat/m2-5-security-isolation-tests`）

| 项 | 现状 | 本任务工作 |
|---|---|---|
| 决策 8 方案 B | 已落地：`createOwnerAccount` 用 `findByContactId` 返回 409 `DUPLICATE_KEY`（`OwnerAccountApplicationService.java:166`） | 错误码升级 `CONTACT_ACCOUNT_EXISTS`；`createWithPlaceholderPassword`（导入路径）补同规则校验 |
| Migration | V1~V7，`owner_account` 仅 `uq_owner_account_phone_tenant`，contact 无唯一约束（V6 第 52 行普通索引） | 新增 V8 唯一索引 `(tenant_id, contact_id)` |
| 契约 | v1.0.1：`createOwnerAccount` 409 仅 `DUPLICATE_KEY`（06-api-contract.yaml:643）；错误码枚举 16 个（3390-3395） | v1.0.2：409 双码 + 枚举加 `CONTACT_ACCOUNT_EXISTS` + 修订记录 |
| 导入校验 | `ImportValidationService.java:250-255`：`findByPhone` 命中 → 行级 `DUPLICATE_ACCOUNT` | 增加"联系人维度"校验（见假设 7） |
| 导入确认 | `ImportConfirmService.java:193-206`：contactCache/accountCache 均按 phone 复用；`createWithPlaceholderPassword` 无 contact 校验 | 创建前 `findByContactId` 兜底校验 |
| 前端错误映射 | `errors.ts` 25 条映射，无 `CONTACT_ACCOUNT_EXISTS` | 补 1 条映射 |
| TEST-SEC-001~003 | 无专门测试；`OwnerPortalIntegrationTest` 已有 TENANT_B 夹具（TEST-SEC-005 部分）、`MigrationTest` 有 RLS 0 行负向（TEST-MIG-004） | 新建 `SecurityIsolationIntegrationTest` |
| TEST-MIG-002/005 | `MigrationTest` 仅 TEST-MIG-001/003/004 | 补增量升级 + 回滚演练 |
| PAGE-HOME-001 | `AdminHome.vue` 6 行占位（路由 `/admin` 已指向） | 改造为骨架 |
| 审计事件 | 无 `audit_event` 表（coding-conventions §2.5：审计表 M8 落地，敏感操作写结构化日志） | 越权拒绝路径补结构化安全日志（warn），测试断言 |

## 假设（用户确认后才能继续）

1. **安全事件口径（M2）**：无 `audit_event` 表（M8 落地）。TEST-SEC-001~003 的"审计事件含安全事件"= 应用层拒绝行为断言 + 结构化安全日志：在跨 Tenant 越权拒绝路径补 `log.warn("security_event ... operatorId=... targetType=... targetId=... action=...")`（沿用现有 `brute_force_suspected` 日志风格），测试用 `OutputCaptureExtension` 断言日志关键字。不建表、不加 API。
2. **测试组织**：新建 `apps/server/src/test/java/com/propertyagent/server/security/SecurityIsolationIntegrationTest.java`，Testcontainers + 双租户夹具（参照 `OwnerPortalIntegrationTest` 的 TENANT_B seed 模式，本类内自建 Tenant A/B 数据，不复用其他测试类夹具）。
3. **V8 Migration 建法**：`CREATE UNIQUE INDEX uq_owner_account_contact_tenant ON owner_account (tenant_id, contact_id)`。存量重复由 M2-5a 方案 B 防呆 + 演示环境数据可控保证；若真实环境存在重复，Migration 失败即暴露（人工清理后重试），V8 不做自动合并/清理。**文件头注释必须写明人工排查 SQL 与处理指引**：
   ```sql
   -- 若本 Migration 因存量重复失败，人工排查：
   --   SELECT tenant_id, contact_id, COUNT(*) FROM owner_account
   --     GROUP BY tenant_id, contact_id HAVING COUNT(*) > 1;
   -- 由项目负责人决定保留哪个账号、停用哪个后清理重试（联系人与账号 1:1，
   -- 停用代替删除语义下不得直接 DELETE）。
   ```
4. **TEST-MIG-002/005 验证口径**：
   - TEST-MIG-002 增量升级：容器内先 `Flyway.target("3")` 迁移到 V3（校验种子）→ 插入 V3 时代业务数据 → 继续 migrate 到最新 → 断言数据保留、V4~V8 表与索引存在；历史脚本未被修改由 Flyway checksum 保证（migrate 不报 checksum mismatch 即验证）。
   - TEST-MIG-005 回滚/expand-contract 演练（独立 PostgreSQL 容器实例，不污染共享容器）：
     - expand 演练：V8 前插入"联系人 + 两个重复 contact_id 的账号"→ `migrate` 到 V8 断言失败（唯一索引拒绝，暴露存量重复）；清理重复后升级成功。**注意：两个重复账号的 phone 必须不同（如 138/139），否则会被 V6 的 `uq_owner_account_phone_tenant` 唯一约束挡掉，与 V8 无关**。
     - contract 回滚演练：升级到最新 → `DROP INDEX`（模拟回滚 V8）→ 数据完好 → 重建索引成功。
5. **PAGE-HOME-001 骨架形态**：卡片式"授权导航分区"（每卡片 = 一个业务模块入口：账号管理/小区台账/业主联系人/Excel 导入/业主账号，按角色过滤，复用 AdminLayout 的 `hasAnyRole` 逻辑）+ 顶部欢迎区与数据摘要占位卡片（`-- 数据摘要 M8 接线`注释标记）。无新 API、无新依赖，样式 token 从 tokens.css 取值。
6. **前端冒烟范围与方式**：管理端六页（PAGE-ADM-001~005 + PAGE-HOME-001）+ 业主端两页（PAGE-AUTH-002 + PAGE-OWN-001），按 Product Design §6 抽查加载/空/错误/无权限四类状态；Nginx 同源代理下全链路 200。人工执行，结果记入 `evidence/P003-M2-5-evidence.md`（含逐页状态记录）。自动化为现有 vitest 套件不回归。
7. **导入对齐语义（决策 8 ②，核心假设）**：
   - 前提：`createOwnerAccount` 契约不强制 phone 与联系人 phone 一致 → 存在错位场景：联系人 X(phone 138) + 账号 A(contactId=X, phone 139)。
   - "同一联系人不同手机号"（错位）：导入行 phone=138 → `findByPhone(138)` 为空（现状校验放行）→ confirm 时 `upsertContactByPhone(138)` 命中 X → 创建账号(contact=X, phone=138) 会违反 1:1（X 已有 A）。**对齐**：`ImportValidationService` 行级校验在 `findByPhone` 之外增加联系人维度——phone 对应联系人（`findContactByPhone`）若已有账号（`findByContactId`）→ 行级 `DUPLICATE_ACCOUNT`（message 提示"该联系人已存在业主账号"）。
   - "联系人不同但手机号相同"：库内 phone Tenant 唯一（`uq_owner_contact_phone_tenant`），`upsertContactByPhone` 按 phone 复用同一联系人（姓名不同则改名，`PropertyLedgerApplicationService.java:601-610`）→ 必然同一联系人、同一账号（多房屋合法），无新冲突；现状 `findByPhone` 校验已覆盖。
   - **实现依赖已确认**：`PropertyLedgerQueryService.findContactByPhone` 已存在（`property/api/PropertyLedgerQueryService.java:25`，返回 `PropertyLedgerBriefs.ContactBrief(id, name, phone)`），ImportValidationService 已注入 ledgerQueryService（现用于 findBuildingByCode/findUnitByCode）→ 直接复用，无需新增接口/命名空间。
   - confirm 兜底：`createWithPlaceholderPassword` 增加 `findByContactId` 校验，命中抛 `CONTACT_ACCOUNT_EXISTS` → 整批回滚 STATE_CONFLICT（批次保留 READY 可重试，比 FAILED 更友好；事务内重校验拦截，正常流程不可达）。
   - `accountCache`/`contactCache` 复用键保持按 phone（与联系人 upsert 键一致，1:1 保持）。
8. **契约升级范围**：v1.0.2——`createOwnerAccount` 409 description 列出双码（手机号重复 `DUPLICATE_KEY` / 联系人已有账号 `CONTACT_ACCOUNT_EXISTS`）；ProblemDetails `code` 枚举追加 `CONTACT_ACCOUNT_EXISTS`；文件头修订记录。`packages/api-client` 用 `npm run generate:client` 重新生成并提交（TEST-CON-002 门禁）。
9. **执行顺序**：决策 8（步骤 6）先行——步骤 2 的增量升级测试依赖 V8 存在。实际执行顺序：6（文档→V8→契约→代码→测试）→ 1 → 2 其余 → 3 → 4 → 5，最终按 ExecPlan 步骤 1~6 勾选。

## 文件清单

### 工作包 A：决策 8 彻底强制（ExecPlan 步骤 6，执行先行）
- [ ] 创建：`apps/server/src/main/resources/db/migration/V8__owner_account_contact_unique.sql` - 唯一索引 `(tenant_id, contact_id)`，文件头注释含人工排查 SQL 指引（假设 3），RLS 不变
- [ ] 修改：`docs/06-api-contract.yaml` - v1.0.2：409 双码 + 枚举加 `CONTACT_ACCOUNT_EXISTS` + 修订记录
- [ ] 重新生成：`packages/api-client/src/generated/**` - `npm run generate:client`（产物入 Git）
- [ ] 修改：`apps/server/.../identity/application/OwnerAccountApplicationService.java` - 方案 B 校验错误码 `DUPLICATE_KEY` → `CONTACT_ACCOUNT_EXISTS`（detail 不变）；`createWithPlaceholderPassword` 加 `findByContactId` 校验（抛 `CONTACT_ACCOUNT_EXISTS`，兜底导入路径）
- [ ] 修改：`apps/server/.../importjob/application/ImportValidationService.java` - 行级校验补联系人维度（复用已存在的 `PropertyLedgerQueryService.findContactByPhone` + `findByContactId` → 行级 `DUPLICATE_ACCOUNT`）
- [ ] 修改：`apps/server/.../importjob/application/ImportConfirmService.java` - 创建账号路径注释/错误处理对齐（兜底由 WriteService 抛错 → 整批 FAILED，核对现有异常处理路径）
- [ ] 修改：`apps/web/src/shared/api/errors.ts` - 补 `CONTACT_ACCOUNT_EXISTS: '该联系人已存在业主账号'`
- [ ] 修改：`apps/server/src/test/.../identity/OwnerPortalIntegrationTest.java` - 既有负例 code 断言 `DUPLICATE_KEY` → `CONTACT_ACCOUNT_EXISTS`；补正例（同联系人停用后不可重建 → 409）、错位 phone 用例
- [ ] 修改：`apps/server/src/test/.../importjob/ImportIntegrationTest.java` - 补导入冲突用例（错位场景行级错误）
- [ ] 修改：`docs/02-v1-prd.md` - `FR-ADM-006` 登记"一个联系人最多一个业主账号（含停用）"不变量（v1.0.2）
- [ ] 修改：`docs/04-domain-model.md` - 登记不变量（ENTITY-IDN-002 或 INV 节，v1.0.x）
- [ ] 修改：`docs/traceability-matrix.md` - `FR-ADM-006` 行状态同步（若需要）
- [ ] 修改：`docs/08-quality-spec.md` - §10 权限与租户隔离测试补"联系人 1:1 账号"负向说明（若需要）

### 工作包 B：测试收口（ExecPlan 步骤 1、2 其余）
- [ ] 创建：`apps/server/src/test/java/com/propertyagent/server/security/SecurityIsolationIntegrationTest.java` - TEST-SEC-001~003（三入口越权负向 + ID 猜测统一响应 + 安全日志断言）
- [ ] 修改：`apps/server/src/test/java/com/propertyagent/server/db/MigrationTest.java` - 补 TEST-MIG-002（增量升级）、TEST-MIG-005（expand/contract 演练）、V8 索引断言（并入 TEST-MIG-001/003 既有断言）
- [ ] 修改：`apps/server/src/main/java/com/propertyagent/server/identity/application/InternalAccountApplicationService.java` 与 `OwnerAccountApplicationService.java` - 越权拒绝路径补结构化安全日志（warn，假设 1）

### 工作包 C：PAGE-HOME-001 与冒烟（ExecPlan 步骤 3、4）
- [ ] 修改：`apps/web/src/admin/AdminHome.vue` - 管理工作台骨架（授权导航分区 + 数据摘要占位）
- [ ] 人工冒烟（步骤 4）：管理端六页 + 业主端两页状态抽查；Nginx 同源代理全链路 200；结果记入 evidence

### 收尾（ExecPlan 步骤 5）
- [ ] `npm run verify` 全绿（含 CI 触发）
- [ ] 更新：`docs/CURRENT.md`、P003 §11 进度、`CHANGELOG.md`（用户可见变化：PAGE-HOME-001 骨架 + 契约 v1.0.2 错误码）

## 依赖版本
| 依赖 | 版本 | 来源 |
|---|---|---|
| 无新依赖 | - | P003 §13 决策 1/2 已批准清单外不新增 |

## 关键配置
- 无新配置。V8 仅新增索引，不改 RLS、不改表结构。
- 契约 v1.0.2 升级后必须 `npm run generate:client` + `npm run check:client`（TEST-CON-002 门禁）。

## 执行步骤（按执行顺序）

### 步骤 1：决策 8 文档驱动先行（对应 ExecPlan 步骤 6 ③）
**目的**：先把"1 联系人最多 1 账号"不变量登记进权威文档，再动代码（变更传播规则：文档先行）

**操作**：
1. `docs/06-api-contract.yaml`：bump v1.0.2，`createOwnerAccount` 409 description 补 `CONTACT_ACCOUNT_EXISTS`；ProblemDetails `code` 枚举追加；修订记录。
2. `docs/02-v1-prd.md`：`FR-ADM-006` 描述补充不变量（联系人与账号 1:1，含停用账号，停用代替删除语义下只能启用原账号不得重建）；bump v1.0.2。
3. `docs/04-domain-model.md`：ENTITIES/不变量节登记（同 PRD 语义，关联 ENTITY-IDN-002）。
4. `docs/traceability-matrix.md`、`docs/08-quality-spec.md`：按需同步（`FR-ADM-006` 行、§10 权限测试说明）。

**验证**：
- [ ] 文档状态/版本 bump 与修订记录一致，提交后无待决

**预期结果**：权威文档先行登记完成（独立提交，便于 Review）

### 步骤 2：Migration V8 + TEST-MIG-001~005 更新（对应 ExecPlan 步骤 6 ① + 步骤 2）
**目的**：数据库侧彻底兜底并发窗口；补齐增量升级与回滚验证

**操作**：
1. 创建 `V8__owner_account_contact_unique.sql`：`CREATE UNIQUE INDEX uq_owner_account_contact_tenant ON owner_account (tenant_id, contact_id);`（文件头注释引决策 8、P003-M2-5 步骤 6；RLS 不涉及）。
2. `MigrationTest`：
   - `emptyDatabaseMigratesSuccessfully` 断言 7 → 8 个 Migration。
   - `tablesAndRolesCreated` 补 `assertUniqueIndex(st, "uq_owner_account_contact_tenant")`。
   - 新增 TEST-MIG-002 用例：`Flyway.target("3")` → 断言种子存在 → 插入 V3 时代业务行（tenant/community 已有种子；internal_account 等 V4 后表不存在不插入）→ `migrate()` 到最新 → 断言种子与 V3 数据保留 + V8 索引存在。
   - 新增 TEST-MIG-005 用例（独立 `PostgreSQLContainer` 实例）：见假设 4：expand 演练（重复 contact_id 数据 → V8 升级失败 → 清理 → 成功）+ contract 回滚演练（drop 索引 → 数据完好 → 重建）。

**验证**：
- [ ] `mvnw.cmd verify`（apps/server）全绿，MigrationTest 全部用例通过

**预期结果**：V8 落地且空库/增量/回滚/RLS/约束五类测试全绿

### 步骤 3：契约 Client 重新生成（对应 ExecPlan 步骤 6 ②）
**目的**：契约升级后同步生成产物（TEST-CON-002 门禁）

**操作**：
1. `npm run generate:client`
2. `npm run check:client`

**验证**：
- [ ] check:client 通过；`git status` 可见 `packages/api-client/src/generated/**` 变更（sdk/types 含新错误码）

**预期结果**：生成 Client 与契约 v1.0.2 一致

### 步骤 4：应用层替换 + 导入对齐 + 前端映射（对应 ExecPlan 步骤 6 ②）
**目的**：错误码升级替换方案 B；导入两路径对齐 1:1 规则

**操作**：
1. `OwnerAccountApplicationService.createOwnerAccount`：`findByContactId` 命中抛 `BusinessException("CONTACT_ACCOUNT_EXISTS", CONFLICT, "该联系人已有业主账号")`（phone 冲突保持 `DUPLICATE_KEY`）。
2. `createWithPlaceholderPassword`（同文件 343 行附近）：增加 `findByContactId` 校验，命中抛 `CONTACT_ACCOUNT_EXISTS`（导入兜底，防御性）。
3. `ImportValidationService.validateRow`（250-255 行处）：`findByPhone` 检查之后增加：`ledgerQueryService.findContactByPhone(tenantId, phone)`（**已存在**，`property/api/PropertyLedgerQueryService.java:25`，无需新增接口）→ 联系人存在且 `findByContactId(contact.id)` 命中 → 行级 `DUPLICATE_ACCOUNT`（message"该联系人已存在业主账号"）。
4. `ImportConfirmService`：核对创建路径错误传播（BusinessException → 批次 FAILED），注释对齐 1:1 语义；cache 键不变。
5. `errors.ts` 补映射。
6. 越权拒绝路径安全日志（工作包 B 的日志项可在此一并处理或留步骤 6）。

**验证**：
- [ ] 手工/集成：createOwnerAccount 同联系人二次创建 → 409 `CONTACT_ACCOUNT_EXISTS`；phone 重复 → 409 `DUPLICATE_KEY` 不变

**预期结果**：契约码与应用层一致，导入两路径语义对齐

### 步骤 5：集成测试补齐（对应 ExecPlan 步骤 6 收尾）
**目的**：正例 + 负例 + 导入冲突覆盖

**操作**：
1. `OwnerPortalIntegrationTest`：既有 409 负例 code 断言改 `CONTACT_ACCOUNT_EXISTS`；新增：同联系人停用后再创建 → 409；错位 phone（联系人 X + 账号 phone 139，再对 X 建 phone 138）→ 409。
2. `ImportIntegrationTest`：补导入冲突用例——预置错位账号（联系人 X + 账号 139），导入行 phone=138（X 的手机号）→ 行级 `DUPLICATE_ACCOUNT`，批次 INVALID，不写部分数据。

**验证**：
- [ ] OwnerPortalIntegrationTest、ImportIntegrationTest 全绿

**预期结果**：决策 8 全路径（手工创建/导入/停用重建）测试覆盖

### 步骤 6：TEST-SEC-001~003 跨 Tenant 越权负向（ExecPlan 步骤 1）
**目的**：三入口跨 Tenant 越权收口 + 对象 ID 猜测统一响应 + 安全事件（日志）

> 覆盖范围说明：Quality Spec §10 第 1 条列出六类入口（内部账号、业主、维修、Worker 后台任务、Agent 工具、批量导入），M2 阶段按决策 3 只覆盖内部账号、业主、导入三类——维修（ROLE-004）台账/账号读负向已由 TEST-SEC-004 在 M2-2 覆盖，Worker 与 Agent 工具入口归 M4+ 里程碑（对应 Quality Spec §10 后续收口）。

**操作**：
1. 新建 `SecurityIsolationIntegrationTest`（包 `com.propertyagent.server.security`）：
   - 双租户夹具：Tenant A（含内部账号 ROLE-001、业主账号 + 绑定、导入批次 READY）+ Tenant B（各资源独立 UUID）。
   - TEST-SEC-001 内部账号入口：A 租户 ROLE-001 会话访问 B 租户对象——`getOwnerAccount(B id)`、`getInternalAccount(B id)`（契约存在：`GET /admin/accounts/{accountId}`，06-api-contract.yaml:292，x-roles ROLE-001）、`getUnit(B id)`、`updateOwnerAccount(B id)`、`createOwnerAccount(contactId=B 联系人)`、`getImportBatch(B 批次)` 等 → 全部 404 `NOT_FOUND`（统一不泄露存在性）。
   - TEST-SEC-002 业主入口：A 租户业主会话访问 B 租户对象——`getOwnerAccount(B id)`、绑定写操作带 B 的 unitId → 403（SecurityConfig 授权层拦截，不泄露存在性）；对照 A 租户不存在 UUID → 与越权响应完全一致（status/code/type/detail 逐字段相同）。
   - TEST-SEC-003 导入入口：A 租户 ROLE-001 访问 B 租户批次——`getImportBatch(B id)`、`listImportErrors(B id)`、`confirmImport(B id)` → 404；`revalidateImport(B id)` 同。
   - 安全事件：`@ExtendWith(OutputCaptureExtension.class)` 断言拒绝路径输出 `security_event` 日志（含 operatorId/targetId/action）。
2. 两个 ApplicationService 的越权拒绝路径补 `log.warn("security_event ...")`（若应用层统一 404 由"查不到"触发，则在各 Service 的 NOT_FOUND 抛出点附近补日志；不泄露目标是否存在，仅记录操作尝试）。**日志格式统一，`targetId` 始终写请求中传入的 UUID（无论目标是否存在）**：
   ```java
   log.warn("security_event operatorId={} targetType={} targetId={} action={} result=DENIED",
           currentOperatorId, "owner_account", requestedId, "getOwnerAccount");
   ```
   测试断言关键字 `security_event` 与 `result=DENIED`（含 operatorId/targetId 值）。

**验证**：
- [ ] 新测试类全绿；既有 OwnerPortalIntegrationTest 隔离断言不回归

**预期结果**：三入口越权全部 404 统一响应 + 安全日志可断言

### 步骤 7：PAGE-HOME-001 管理工作台骨架（ExecPlan 步骤 3）
**目的**：登录后首页从占位变为授权导航分区

**操作**：
1. `AdminHome.vue` 重写：欢迎区（当前账号名/角色）+ 业务入口卡片区（账号管理 ROLE-001 / 小区台账 ROLE-001-002 / 业主联系人 ROLE-001-003 / Excel 导入 ROLE-001 / 业主账号 ROLE-001-002，卡片点击路由跳转，`v-if` 角色过滤）+ 数据摘要占位卡片（注释"数据摘要 M8 接线"）。
2. 样式 token 一律取 `var(--spacing-*)` / tokens.css（design-system）。

**验证**：
- [ ] `npm run typecheck`、`npm run lint`、`npm run build`（apps/web）全绿
- [ ] 手工：ROLE-001/002/003 登录首页卡片区正确显示

**预期结果**：登录后首页显示角色内业务入口

### 步骤 8：前端通用状态抽查 + Nginx 全链路（ExecPlan 步骤 4）
**目的**：八页通用状态冒烟 + 同源代理验证

**操作**：
1. 起 compose（`infra/compose`）→ 后端 + 前端 build 产物经 Nginx 同源代理。
2. 管理端六页 + 业主端两页逐页抽查：加载/空/错误（断网或错误响应）/无权限（直接访问受限路由）四类状态，记录到 evidence。
3. Nginx 代理下全链路 200（登录 → 各页 → 操作）。

**验证**：
- [ ] evidence 记录逐页状态观察结果；无阻塞缺陷

**预期结果**：八页四态抽查完成、全链路 200

### 步骤 9：全量回归与收尾（ExecPlan 步骤 5 + 文档）
**目的**：门禁全绿 + 进度同步

**操作**：
1. `npm run verify` 全绿；push 分支触发 CI 验证（如可行）。
2. 更新 P003 §11（勾选 P003-M2-5）、`docs/CURRENT.md`、`CHANGELOG.md`（PAGE-HOME-001 骨架 + 契约 v1.0.2 错误码 + 决策 8 彻底强制）。

**验证**：
- [ ] `npm run verify` 全绿；`docs/CURRENT.md` 与 P003 进度一致

**预期结果**：P003-M2-5 完成，M2-6 可启动

## 验收标准
- [x] TEST-SEC-001~003：三入口跨 Tenant 越权全部不泄露存在性（403/404 均可，与不存在 ID 响应逐字段一致）+ 安全日志断言通过
- [x] TEST-MIG-001~005 全量通过（空库/增量/约束/RLS/回滚）
- [x] V8 唯一索引存在；重复 contact_id 数据在应用层 409、数据库层索引拒绝
- [x] 契约 v1.0.2 `CONTACT_ACCOUNT_EXISTS` 已登记；生成 Client 一致（TEST-CON-001/002 通过）；应用层/前端映射/导入行级错误全链路同码
- [x] 导入"错位场景"行级 `DUPLICATE_ACCOUNT`、confirm 兜底不产生重复账号；正例（多房屋一账号）不回归
- [x] PAGE-HOME-001 骨架按角色显示导航分区；八页通用状态冒烟记录完整（`evidence/P003-M2-5-evidence.md`，2026-08-19 人工执行全过）；Nginx 全链路 200
- [x] `npm run verify` 全绿（含 Java 全量、Python、前端四项、TEST-CON-001/002）

## 测试标准
- [ ] 验证命令：`npm run verify`（日常全量）；`npm run check:openapi`；`npm run check:client`
- [ ] Java：`mvnw.cmd verify`（apps/server）——MigrationTest（TEST-MIG-001~005）、SecurityIsolationIntegrationTest（TEST-SEC-001~003）、OwnerPortalIntegrationTest、ImportIntegrationTest、IdentityIntegrationTest、PropertyLedgerIntegrationTest 全绿
- [ ] 前端：typecheck/lint/test/build 全绿；vitest 现有套件不回归
- [ ] 手动验证：步骤 8 冒烟记录；`npm run verify:security`（若 CI 门禁要求）

## 边界
### Always do（必须做）
- 文档驱动先行：先改 PRD/契约/Domain Model/矩阵/Quality Spec，确认后再动核心代码（决策 8 变更传播）
- 契约改动必须重新生成 Client 并提交产物（TEST-CON-002 门禁）
- 错误提示统一走 `shared/api/errors.ts` 映射，禁止硬编码
- 完成后更新 P003 §11、CURRENT.md、CHANGELOG.md
- 测试断言跨租户响应必须逐字段一致（status/code/type/detail），禁止只断言 status

### Ask first（需要确认）
- 假设 1：安全事件 = 结构化日志（warn）断言，不建审计表——与 coding-conventions §2.5（M8 落地审计表）一致，需项目负责人确认
- 假设 7：导入对齐语义（错位场景行级错误 + confirm 兜底 FAILED）
- 假设 4：TEST-MIG-005 演练需要独立 Testcontainers 容器实例（测试时间约 +1 分钟）

### Never do（禁止做）
- 不新建 audit_event 表/审计 API（M8 范围）
- 不改 V1~V7 历史 Migration（只前进）
- 不加新生产依赖；不改 System Design/技术栈
- 不做 spec 范围外的模块修改；不覆盖用户已有修改
- 不提交 `tasks/`、`evidence/`（.gitignore 已排除）
- 不把"多租户底座"扩大为 V1 多小区管理功能（测试数据仅用于隔离断言）

## 参考文档
- ExecPlan：`docs/plans/active/P003-m2-identity-and-ledger.md` §6 P003-M2-5、§12 发现、§13 决策 8
- PRD：`docs/02-v1-prd.md` FR-ADM-006、AC-003
- Domain Model：`docs/04-domain-model.md` ENTITY-IDN-002、INV
- System Design：`docs/05-system-design.md` §6.3、§7.2、§8.4
- API Contract：`docs/06-api-contract.yaml` v1.0.1 createOwnerAccount、ProblemDetails
- Quality Spec：`docs/08-quality-spec.md` §10、§11、TEST 编号映射
- Product Design：`docs/03-product-design.md` §6 通用页面状态
- 编码约定：`docs/coding-conventions.md` §2.5（审计日志口径）、§3.4（错误映射）
- 视觉基线：`docs/design-system.md`（token 取值规则）
- 参照实现：`apps/server/src/test/.../identity/OwnerPortalIntegrationTest.java`（双租户夹具模式）、`apps/web/src/layouts/AdminLayout.vue`（角色过滤）
