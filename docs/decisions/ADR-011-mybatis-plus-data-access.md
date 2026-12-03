---
title: 采用 MyBatis-Plus 作为 Java 数据访问方案
decision_id: ADR-011
status: Active
date: 2026-08-06
owners:
  - 项目负责人
reviewers:
  - 纵向业务负责人
supersedes: ADR-008
superseded_by: null
related_documents:
  - docs/04-domain-model.md
  - docs/05-system-design.md
  - docs/decisions/ADR-004-runtime-version-baseline.md
  - docs/decisions/ADR-009-postgresql-multitenancy.md
  - docs/decisions/ADR-010-outbox-internal-http.md
---

# ADR-011 采用 MyBatis-Plus 作为 Java 数据访问方案

## 问题

`ADR-008` 已确认 Spring Boot 模块化 Java 后端栈，并选择 Spring Data JPA / Hibernate 作为常规聚合持久化方案。项目负责人现决定改用 MyBatis-Plus，需要在保留 Spring Boot、Maven Wrapper、Spring Modulith、Flyway、PostgreSQL RLS 和模块化单体边界的前提下，重新确定数据访问方式及安全约束。

## 最终决定

1. Java 后端继续采用 Spring Boot 4.1.x、JDK 17、Maven Wrapper、Spring Modulith 2.1.x 和 Flyway；仅替换数据访问方案。
2. 数据访问采用 MyBatis-Plus 3.5.x，并使用其 Spring Boot 4 专用 Starter；精确补丁版本必须在代码初始化时通过依赖解析、最小启动和真实 PostgreSQL 集成测试后锁定。
3. 常规单表 CRUD 使用 `BaseMapper`、类型安全的 Lambda Wrapper 和项目内 Mapper；复杂统计、任务领取、批量写入、租户上下文设置、RLS 相关操作及性能关键查询使用显式 Mapper SQL 或 XML。
4. 不引入 Spring Data JPA / Hibernate，不使用 Hibernate 自动建表；Flyway 仍是共享环境中唯一的 Schema、索引、约束、角色与 RLS Policy 变更入口。
5. MyBatis-Plus 的租户插件不是安全边界。租户隔离继续以可信身份、应用层显式 Tenant/Community 条件、PostgreSQL `FORCE RLS` 和跨 Tenant 负向测试为准。
6. 禁止把前端传入的字段名、表名、排序片段或 SQL 片段直接拼入 Wrapper、`${}` 或自定义 SQL。动态排序和筛选必须经过服务端白名单映射并使用参数绑定。
7. 持久化对象、Mapper 和 SQL 留在各业务模块内部；Controller 不直接返回持久化对象，跨模块也不得直接调用其他模块的 Mapper。
8. 不采用 MyBatis-Plus Active Record，也不把通用 `IService`/`ServiceImpl` 作为业务服务边界；事务、权限、状态机和幂等规则继续由应用服务显式编排。

## 选择理由

- 项目负责人明确要求使用 MyBatis-Plus。
- MyBatis-Plus 保留 MyBatis 对 SQL 的直接控制，同时为常规 CRUD、分页和条件构造减少样板代码，更适合本项目大量后台管理查询与 PostgreSQL 特有 SQL 并存的场景。
- 官方项目已提供 Spring Boot 4 专用 Starter；但本项目采用 Spring Boot 4.1.x，仍需以实际依赖组合和集成测试确认精确版本。
- Flyway 与 PostgreSQL RLS 继续独立承担结构版本化和租户安全，避免把数据安全绑死在 ORM/Mapper 插件行为上。

## 代价与后果

- 相比 JPA，实体关联、脏检查和聚合级持久化需要显式设计，团队必须主动维护事务边界与批量操作语义。
- Wrapper 使用不当仍可能产生越权、全表更新或 SQL 注入风险；业务层必须限制可查询字段、更新范围和动态 SQL 来源。
- MyBatis-Plus 与 Spring Boot 4.1.x 的精确组合仍须在代码初始化时验证并锁定；该验证属于实现门禁，不改变本 ADR 已确认的数据访问架构。
- PostgreSQL RLS、`SKIP LOCKED`、JSONB 和复杂统计应优先使用可审查的显式 SQL，不能为了“全用 Wrapper”牺牲正确性和可维护性。
- `ADR-008` 被本 ADR 替代；其中 Spring Boot、Maven Wrapper、Spring Modulith、Flyway、API/Worker 共用代码及 Agent 数据边界等未冲突决定由本 ADR 继承。

## 验证条件

1. Maven Wrapper 在 JDK 17 下解析 MyBatis-Plus Spring Boot 4 Starter，并使用所选 Spring Boot 4.1.x 完成最小启动、测试和打包。
2. Testcontainers PostgreSQL 18 环境中，Flyway 从空库迁移成功，应用启动不会自动修改 Schema。
3. Mapper CRUD、分页、乐观并发、事务回滚、幂等写入及显式 SQL 均通过真实 PostgreSQL 集成测试。
4. 内部账号、业主、维修、Worker、批量导入和 Agent Tool API 的跨 Tenant 读写负向测试全部被应用授权或 PostgreSQL RLS 拒绝。
5. 动态排序、筛选和批量更新经过白名单与参数化测试，禁止任意 SQL 片段注入和无条件全表更新。
6. Spring Modulith 结构检查证明 Mapper 未跨模块泄漏，Controller 未直接依赖 Mapper 或返回持久化对象。

## 修订记录

- 2026-08-12：精确版本已锁定（P002-M1-2）：Spring Boot 4.1.0 + MyBatis-Plus 3.5.17 + Maven Wrapper 3.9.9 在 JDK 17 下完成最小启动、测试与打包；Testcontainers PostgreSQL 18 空库 Flyway 迁移与 Modulith 结构验证通过。

## 外部依据

- [MyBatis-Plus 官方仓库](https://github.com/baomidou/mybatis-plus)：提供 `mybatis-plus-spring-boot4-starter`，许可证为 Apache-2.0。
- [MyBatis-Plus 更新日志](https://baomidou.com/resources/changlog/)：记录 Spring Boot 4 支持及 3.5.x 版本线变更。
- [MyBatis Spring Boot Starter 官方仓库](https://github.com/mybatis/spring-boot-starter)：说明 MyBatis-Spring 4、Java 17 与 Spring Boot 4 的兼容基线。
