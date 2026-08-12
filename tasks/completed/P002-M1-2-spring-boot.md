# 任务级 Spec: P002-M1-2-A Spring Boot 骨架与 Modulith 模块注册
> 状态：已完成 | 2026-08-10

## 来源
- ExecPlan：`docs/plans/active/P002-m1-engineering-foundation.md` §6 P002-M1-2（第 1、3 条）
- 权威事实：ADR-004（JDK 17）、ADR-008（Spring Boot 4.1.x、Maven Wrapper、Spring Modulith 2.1.x、Flyway）、ADR-011（MyBatis-Plus 3.5.x）、ADR-005（Spring Session JDBC）、System Design §5.1/§5.2/§6.1/§15.2

## 目标
初始化 `apps/server`：Spring Boot 4.1 工程 + Maven Wrapper + Spring Modulith 模块骨架与结构验证 + Spring Session JDBC + Argon2id + CSRF 安全骨架 + Actuator 健康检查 + RFC 9457 Problem Details 错误处理骨架，并实现健康检查端点与内部服务认证验证端点骨架。

## 假设（请用户确认）
1. **Java 根包名**：`com.propertyagent.server`（文档未明确，采用此命名，模块为子包）。
2. **Maven 构建**：`mvn wrapper:wrapper` 生成 `mvnw/mvnw.cmd`；本机 `JAVA_HOME` 已指向 JDK 17（D:\JAVA\JDK_17），PATH 中的 java 1.8 不影响 Maven。
3. **依赖版本锁定**（均已从 Maven Central 元数据核实）：
   - Spring Boot `4.1.0`（parent）
   - MyBatis-Plus `3.5.17`（`mybatis-plus-spring-boot4-starter`）
   - Spring Modulith `2.1.0`（BOM 管理；若 Boot 4.1 BOM 已托管则省略显式版本）
   - Flyway、Spring Session JDBC、PostgreSQL Driver、Testcontainers 由 Boot BOM 管理版本
   - BouncyCastle `bcprov-jdk18on 1.85.2`（Argon2id 依赖）
4. **健康检查**：Actuator `/actuator/health`（含数据库就绪检查）；内部服务认证验证端点为 `GET /internal/healthz` 占位（返回 200 + 服务标识），HMAC 验签属于 P002-M1-4。
5. **Session 表**：由 Flyway 创建（`spring.session.jdbc.initialize-schema=never`），本 spec 只配依赖与表结构由 Spec B 建。
6. **不修改 compose**：本步骤本地 `mvnw spring-boot:run` 连接 compose 已启动的 PostgreSQL 验证；server 容器化属后续部署步骤。
7. **Modulith 模块范围**：一次性创建 System Design §5.1 全部 12 个业务模块 + `shared` 的包与 `package-info`，结构验证测试全量注册（避免后续逐个补包返工）。

## 文件清单
- [ ] 创建：`apps/server/pom.xml` - parent 4.1.0，Java 17，全部依赖与插件
- [ ] 创建：`apps/server/.mvn/wrapper/maven-wrapper.properties` + `mvnw` + `mvnw.cmd`（wrapper 生成）
- [ ] 创建：`apps/server/src/main/java/com/propertyagent/server/PropertyAgentServerApplication.java` - 主类 + `@Modulith`
- [ ] 创建：`apps/server/src/main/java/com/propertyagent/server/{identity,property,importjob,knowledge,customerservice,workorder,billing,collection,approval,agentbridge,operations,workflow,shared}/package-info.java` - 模块包（13 个）
- [ ] 创建：`apps/server/src/main/java/com/propertyagent/server/config/SecurityConfig.java` - CSRF 骨架 + `Argon2PasswordEncoder` Bean + 放行 `/actuator/health`、`/internal/healthz`
- [ ] 创建：`apps/server/src/main/java/com/propertyagent/server/config/GlobalExceptionHandler.java` - `@RestControllerAdvice` 返回 ProblemDetail（RFC 9457）
- [ ] 创建：`apps/server/src/main/java/com/propertyagent/server/web/InternalServiceController.java` - `GET /internal/healthz` 占位端点
- [ ] 创建：`apps/server/src/main/resources/application.yml` - 数据源（`application_role`）、Flyway（`migration_role`，占位）、Session、Actuator 暴露配置
- [ ] 创建：`apps/server/src/test/java/com/propertyagent/server/ModulithStructureTest.java` - `@ApplicationModuleTest` 结构验证
- [ ] 修改：`.gitignore` - 补充 `apps/server` 本地运行产物（如 `.mvn/timing.properties`、`target/` 已存在，检查是否遗漏）

## 依赖版本
| 依赖 | 版本 | 来源 |
|---|---|---|
| Spring Boot parent | 4.1.0 | ADR-008/011 + Maven Central |
| JDK | 17（LTS） | ADR-004 |
| mybatis-plus-spring-boot4-starter | 3.5.17 | ADR-011 + Maven Central |
| spring-modulith-bom / starter-core / test | 2.1.0 | ADR-008 + Maven Central |
| flyway-core + flyway-database-postgresql | Boot BOM 管理 | ADR-008 |
| spring-session-jdbc | Boot BOM 管理 | ADR-005 |
| spring-boot-starter-security（含 crypto） | Boot BOM 管理 | System Design §6.1 |
| bcprov-jdk18on | 1.85.2 | System Design §6.1（Argon2id） |
| testcontainers-postgresql | Boot BOM 管理 | Quality Spec §7 |

## 关键配置
- 应用端口：`8080`；上下文路径根 `/`
- 数据源：`jdbc:postgresql://127.0.0.1:5432/property_app`，用户 `application_role`（密码占位，来自 `.env.example` 同步）
- Flyway：同 URL，用户 `migration_role`（密码占位），`locations=classpath:db/migration`
- Actuator：暴露 `health`（只读、无敏感信息）
- Session：JDBC 存储，`initialize-schema=never`（表由 Spec B 建）
- CSRF：状态修改接口启用；`/actuator/health`、`/internal/healthz` 匿名放行（其余默认拒绝——无登录功能前先收紧）

## 执行步骤

### 步骤 1：生成 Maven Wrapper 与 pom.xml
**目的**：建立可重复构建的 Maven 工程入口。

**操作**：
1. 在 `apps/server/` 创建最小 `pom.xml`（parent 4.1.0、Java 17、依赖按上表）
2. 运行 `mvn -N wrapper:wrapper`（本机 Maven 3.8.9 生成 wrapper）
3. 补全 `pom.xml`：spring-modulith-starter-core、flyway-database-postgresql、bcprov 等依赖

**验证**：
- [ ] `mvnw.cmd -v` 输出 Maven 版本（3.9.x）且 JAVA_HOME 为 JDK 17
- [ ] `mvnw.cmd -q clean compile` 编译通过

**预期结果**：`apps/server/target/classes` 生成，无编译错误。

### 步骤 2：主类、模块包与 Modulith 注册
**目的**：建立模块边界骨架。

**操作**：
1. 创建主类（`@SpringBootApplication` + `@Modulith`）
2. 创建 13 个模块包与 `package-info.java`（`@ApplicationModule` 不强制，包名即模块边界）

**验证**：
- [ ] 包结构与 System Design §5.1 一一对应

**预期结果**：模块目录齐备。

### 步骤 3：配置、安全骨架与错误处理
**目的**：安全配置、健康检查与 Problem Details 骨架。

**操作**：
1. 编写 `application.yml`
2. 编写 `SecurityConfig`（CSRF 开启、匿名放行白名单、`Argon2PasswordEncoder` Bean）
3. 编写 `GlobalExceptionHandler`（ProblemDetail，404/500/参数错误统一格式）
4. 编写 `InternalServiceController`（`/internal/healthz` 占位）

**验证**：
- [ ] `mvnw.cmd -q compile` 通过

**预期结果**：骨架编译通过。

### 步骤 4：Modulith 结构验证测试
**目的**：结构验证进 CI 门禁。

**操作**：
1. 编写 `ModulithStructureTest`（`@ApplicationModuleTest` + `@ModulithTest` 断言无环、无未声明依赖）

**验证**：
- [ ] `mvnw.cmd -q test` 中 ModulithStructureTest 通过

**预期结果**：结构验证绿。

### 步骤 5：本地启动与健康检查验证
**目的**：连接 compose PostgreSQL，验证健康检查与占位端点。

**操作**：
1. 确认 compose 已启动（`docker compose -f infra/compose/docker-compose.yml ps` 三服务 healthy）
2. `mvnw spring-boot:run` 启动（后台）
3. 请求 `GET http://127.0.0.1:8080/actuator/health` 与 `GET http://127.0.0.1:8080/internal/healthz`

**验证**：
- [ ] `/actuator/health` 返回 200 且 `status=UP`、`db=UP`
- [ ] `/internal/healthz` 返回 200
- [ ] 应用日志无异常；Flyway 启动时因 Spec B 未写 Migration 可能提示无迁移（预期行为，注释说明）

**预期结果**：应用启动成功，健康检查通过。

## 验收标准
- [ ] `mvnw.cmd clean verify` 全部通过（Windows 本机）
- [ ] Modulith 结构验证通过（12 业务模块 + shared 全部注册）
- [ ] `/actuator/health` 返回 UP 且数据库就绪
- [ ] `/internal/healthz` 占位端点可用
- [ ] 未引入未批准依赖（版本全部来自 ADR + Maven Central 核实）

## 测试标准
- [ ] 验证命令：`mvnw.cmd clean verify`
- [ ] 单元测试：Modulith 结构验证
- [ ] 集成测试：无（Flyway/RLS 在 Spec B）
- [ ] 手动验证：健康检查端点 curl 请求

## 边界
### Always do（必须做）
- 依赖版本严格按上表与 ADR；Boot BOM 管理项不得显式覆盖版本
- 包名、模块划分与 System Design §5.1/§5.2 一致
- 匿名可访问的端点必须最小化（白名单仅健康检查与内部占位端点）

### Ask first（需要确认）
- 根包名（假设 1）
- 全部 13 个模块一次建包 vs 只建基础模块（假设 7）

### Never do（禁止做）
- 不实现任何业务实体、业务 API、认证登录、RLS（属 Spec B）
- 不引入 JPA/Hibernate（ADR-011）
- 不显式覆盖 Boot BOM 托管的版本（Flyway/Session/Testcontainers/Driver）
- 不修改 compose 或 nginx 配置
- 不在迁移脚本里写业务表（属 Spec B）

## 参考文档
- ExecPlan：`docs/plans/active/P002-m1-engineering-foundation.md` §6 P002-M1-2
- System Design：`docs/05-system-design.md` §5.1、§5.2、§6.1、§15.2
- ADR-004、ADR-005、ADR-008、ADR-011
