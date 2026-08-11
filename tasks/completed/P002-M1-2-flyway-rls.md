# 任务级 Spec: P002-M1-2-B Flyway 数据库基线与 RLS 框架
> 状态：已完成 | 2026-08-10

## 来源
- ExecPlan：`docs/plans/active/P002-m1-engineering-foundation.md` §6 P002-M1-2（第 2、4 条）
- 权威事实：ADR-009（PG 18、共享 Schema、角色边界、`FORCE RLS`）、ADR-008（Flyway 唯一 Schema 入口）、System Design §7.1/§7.2/§7.4、Quality Spec §11（TEST-MIG-001/004）、Domain Model §2/§3（Tenant/Community 实体）

## 目标
编写 Flyway 基线 Migration：创建数据库角色（`application_role`/`migration_role`/`agent_role`）与授权、Tenant/Community 种子表与种子数据、Spring Session 表、RLS Policy（`FORCE RLS`，`application_role` 无 `BYPASSRLS`）；并通过 Testcontainers 空库升级测试（`TEST-MIG-001`）与 `application_role` 无法绕过 RLS 的验证。

## 假设（请用户确认）
1. **角色创建位置**：`CREATE ROLE` 在 `property_app` 的 Migration 中执行（PostgreSQL 角色是实例级，创建后 `agent_runtime` 库也可引用）；`agent_role` 对 `agent_runtime` 库的授权（checkpoint 表）由 P002-M1-4 处理。
2. **`migration_role` 权限**：授予 `BYPASSRLS` + `CREATEDB`（Flyway 需要绕过 RLS 写种子、管理结构；`application_role` 仍无 `BYPASSRLS`，符合 ADR-009 第 6 条）。
3. **种子数据**：一个演示 Tenant + 一个 Community（V1 单 Tenant 单小区，`BR-006`）；种子 ID 使用固定 UUID。
4. **RLS Policy 策略**：`tenant` 表按 `app.tenant_id`、`community` 表按 `app.community_id` 与 `tenant_id` 匹配；种子写入在启用 RLS 前完成，Policy 只依赖行值与事务局部上下文（System Design §7.4 要求）。
5. **应用连接**：应用运行与集成测试使用 `application_role`（密码从 `.env.example` 同步占位）；Migration 测试中 Flyway 用 `migration_role`。
6. **Session 表结构**：Spring Session JDBC 标准 `spring_session`/`spring_session_attributes` 表，由 Flyway 创建（`initialize-schema=never`），不加 RLS（系统级表，无租户维度）。
7. **Migration 编号**：V1 角色与授权、V2 Spring Session 表、V3 Tenant/Community 种子与 RLS。后续业务表从 V4 开始。
8. **不建业务表**：identity/property 等业务表属 M2，本 spec 只建 Tenant/Community 两张种子表与 Session 表。

## 文件清单
- [ ] 创建：`apps/server/src/main/resources/db/migration/V1__create_roles_and_grants.sql` - 创建三角色、授予 `property_app` 库权限、默认 public schema 权限
- [ ] 创建：`apps/server/src/main/resources/db/migration/V2__spring_session_tables.sql` - `spring_session`/`spring_session_attributes` 标准表
- [ ] 创建：`apps/server/src/main/resources/db/migration/V3__tenant_community_seed_rls.sql` - Tenant/Community 表 + 种子 + 唯一约束 + `ENABLE/FORCE RLS` + Policy
- [ ] 创建：`apps/server/src/test/java/com/propertyagent/server/db/MigrationTest.java` - Testcontainers 空库升级（TEST-MIG-001）+ RLS 校验（TEST-MIG-004）
- [ ] 修改：`.env.example` - 补充 `POSTGRES_APP_USER`/`POSTGRES_APP_PASSWORD`/`POSTGRES_MIGRATION_USER`/`POSTGRES_MIGRATION_PASSWORD` 占位

## 依赖版本
| 依赖 | 版本 | 来源 |
|---|---|---|
| PostgreSQL | 18.x（容器 18.4） | ADR-009 + M1-1 |
| Flyway | Boot BOM 管理（13.x） | ADR-008 |
| testcontainers-postgresql | Boot BOM 管理 | Quality Spec §7 |

## 关键配置
- Migration 路径：`classpath:db/migration`，版本命名 `V{n}__{描述}.sql`（Flyway 默认）
- 角色清单：
  | 角色 | 权限 | 禁止 |
  |---|---|---|
  | `migration_role` | `CREATEDB` + `BYPASSRLS`，schema 对象所有者 | 不作为应用运行身份 |
  | `application_role` | `property_app` 所需 DML（SELECT/INSERT/UPDATE/DELETE） | 无 `BYPASSRLS`、非 Owner、无 DDL |
  | `agent_role` | `agent_runtime` Checkpoint DML（P002-M1-4 落地） | 不能连接/读取 `property_app` |
- 种子数据：`tenant`（演示租户）、`community`（演示小区，`tenant_id` 关联）

## 执行步骤

### 步骤 1：V1 角色与授权
**目的**：按 ADR-009 §6 建立角色与最小授权。

**操作**：
1. `CREATE ROLE migration_role LOGIN CREATEDB BYPASSRLS` + `CREATE ROLE application_role LOGIN` + `CREATE ROLE agent_role LOGIN`
2. 库级授权：三角色 `CONNECT ON DATABASE property_app`；`agent_role` 明确 `REVOKE CONNECT ON DATABASE property_app`（防误连）
3. Schema 授权：`application_role` 对 `public` 授予使用与 DML；`migration_role` 作为未来表 Owner 授权
4. 设置密码占位（来自环境变量或固定占位，注释说明生产替换）

**验证**：
- [ ] SQL 在空库可重复执行（幂等 `IF NOT EXISTS`）
- [ ] `agent_role` 无法连接 `property_app`

**预期结果**：三角色存在，权限边界符合 ADR-009 §6 表格。

### 步骤 2：V2 Spring Session 表
**目的**：Session 持久化表（ADR-005）。

**操作**：
1. 按 Spring Session JDBC 官方 DDL 建 `spring_session`（含 `SPRING_SESSION` 索引）与 `spring_session_attributes`

**验证**：
- [ ] 表结构与 Spring Session JDBC 4.x 兼容

**预期结果**：Session 表就绪。

### 步骤 3：V3 Tenant/Community 种子与 RLS
**目的**：种子数据 + RLS 基础框架（TEST-MIG-001 的一部分）。

**操作**：
1. 建 `tenant` 表（id UUID PK、name、status、created_at 等最小字段）
2. 建 `community` 表（id UUID PK、tenant_id FK、name、status、created_at）
3. 插入种子（先于 RLS 启用）：演示 Tenant/Community
4. 唯一约束：Tenant 单 Community（`BR-006` 数据库侧部分唯一索引或等价约束）
5. `ALTER TABLE tenant ENABLE ROW LEVEL SECURITY` + `FORCE ROW LEVEL SECURITY`
6. Policy：`tenant` 行可见条件 `id = current_setting('app.tenant_id', true)::uuid`；`community` 行 `tenant_id = current_setting('app.tenant_id', true)::uuid AND id = current_setting('app.community_id', true)::uuid`
7. 种子数据由 `migration_role`（BYPASSRLS）写入，`application_role` 查询必须设置事务局部上下文

**验证**：
- [ ] RLS 已启用且 `FORCE`；Policy 只依赖行值与事务上下文
- [ ] `application_role` 不设置上下文时查询返回 0 行；设置后只看到本租户行

**预期结果**：RLS 框架生效。

### 步骤 4：Testcontainers 空库升级测试（TEST-MIG-001 + TEST-MIG-004）
**目的**：空库升级与 RLS 校验自动化。

**操作**：
1. 编写 `MigrationTest`：Testcontainers 启动 PG 18 容器，Flyway 空库升级全部 Migration
2. 断言：表存在（tenant/community/spring_session）、三角色存在、RLS 已 FORCE
3. 负向验证：用 `application_role` 连接，未设置 `app.tenant_id` 时 SELECT 返回 0 行；设置后可见种子行；跨租户 ID 查询返回 0 行

**验证**：
- [ ] `mvnw.cmd -q test -Dtest=MigrationTest` 通过（需 Docker 运行 Testcontainers）

**预期结果**：TEST-MIG-001/004 绿。

### 步骤 5：真实库验证
**目的**：在 compose PostgreSQL 真实库上验证（与测试隔离）。

**操作**：
1. 确认 compose 已启动
2. 运行应用触发 Flyway 升级（或直接对 `property_app` 执行 Migration）
3. `psql` 以 `application_role` 查询验证 RLS 行为
4. 确认种子数据与迁移历史（`flyway_schema_history`）

**验证**：
- [ ] 迁移历史含 V1/V2/V3
- [ ] `application_role` 未设上下文查询 tenant 返回 0 行
- [ ] 设置 `set_config('app.tenant_id', '<种子ID>', true)` 后可见种子行

**预期结果**：真实库行为与测试一致。

## 验收标准
- [ ] 空库升级成功（TEST-MIG-001）
- [ ] RLS 校验通过（TEST-MIG-004）：`FORCE RLS` 生效，`application_role` 无 `BYPASSRLS`，未设上下文查不到行
- [ ] 角色边界符合 ADR-009 §6（`agent_role` 不能连业务库）
- [ ] 种子数据与 V1 单 Tenant 单小区一致（BR-006）
- [ ] 未修改历史 Migration（V1~V3 为本步骤新增，后续只追加 V4+）

## 测试标准
- [ ] 验证命令：`mvnw.cmd -q test -Dtest=MigrationTest`
- [ ] 集成测试：Testcontainers 空库升级 + RLS 负向用例
- [ ] 手动验证：真实库 psql 检查迁移历史与 RLS

## 边界
### Always do（必须做）
- 角色、权限、RLS 严格按 ADR-009 §6 与 System Design §7.4 表格
- Migration 只前进；本步骤 V1~V3 一经测试即冻结
- 种子写入先于 RLS 启用（靠 `migration_role` BYPASSRLS 也可，但顺序更稳）

### Ask first（需要确认）
- `migration_role` 授予 `BYPASSRLS`（假设 2，涉及 ADR-009 未明确项）
- 种子数据字段范围（最小字段 vs 完整字段，假设 3/8）

### Never do（禁止做）
- 不建任何业务表（identity/property 等属 M2）
- 不给 `application_role` 授予 DDL、Owner 或 `BYPASSRLS`
- 不把 Session 表加 RLS 或租户列
- 不修改已冻结的 Migration 历史
- 不写入真实密钥（密码仅为占位）

## 参考文档
- ExecPlan：`docs/plans/active/P002-m1-engineering-foundation.md` §6 P002-M1-2
- ADR-009、ADR-005、ADR-008、ADR-011
- System Design：`docs/05-system-design.md` §7.1/§7.2/§7.4
- Quality Spec：`docs/08-quality-spec.md` §11
- Domain Model：`docs/04-domain-model.md` §2/§3（ENTITY-TEN-001/COM-001）
