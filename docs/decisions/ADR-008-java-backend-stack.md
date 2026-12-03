---
title: 采用 Spring Boot 模块化 Java 后端技术栈
decision_id: ADR-008
status: Superseded
date: 2026-08-06
owners:
  - 项目负责人
reviewers:
  - 纵向业务负责人
supersedes: null
superseded_by: ADR-011
related_documents:
  - docs/04-domain-model.md
  - docs/05-system-design.md
  - docs/decisions/ADR-003-langgraph-agent-runtime.md
  - docs/decisions/ADR-004-runtime-version-baseline.md
---

# ADR-008 采用 Spring Boot 模块化 Java 后端技术栈

## 问题

Java 可信业务系统已经确认采用模块化单体并使用 JDK 17，但仍需确定 Web 框架、构建工具、模块治理、数据访问和 Migration 方案。这些选择必须支持复杂权限与状态机、数据库事务、API/Worker 两种运行角色、Agent Tool API、可重复构建及未来模块拆分，同时不能把 V1 做成框架拼盘。

## 最终决定

1. Java 后端采用 Spring Boot 4.1.x，精确补丁版本在初始化时锁定并由 CI 验证。
2. 使用 Maven Wrapper 构建，仓库和 CI 不依赖开发机全局 Maven；Wrapper 版本必须满足所选 Spring Boot 的官方要求。
3. 使用 Spring Modulith 2.1.x 声明和校验业务模块边界，执行结构验证、模块级测试和可靠事件相关能力；精确补丁版本通过兼容矩阵锁定。
4. 常规聚合持久化采用 Spring Data JPA / Hibernate。复杂统计、任务领取、租户上下文设置、RLS 和性能关键查询允许使用参数化显式 SQL。
5. 使用 Flyway 管理表、索引、约束、数据库角色、RLS Policy 和必要参考数据；共享环境中的 Migration 只前进，不修改已执行历史脚本。
6. Spring Boot BOM 统一管理 Spring 生态依赖兼容版本；禁止各模块自行覆盖 Hibernate、Spring Data 或 Flyway 版本，除非有验证证据和独立 ADR。
7. API 与 Worker 共用领域和应用代码，通过运行配置启用不同入口；不复制两套业务实现。
8. Python Agent Runtime 不引入 Spring AI，也不能拥有 Java Repository 或业务数据库权限；Agent 写操作仍通过 Java Tool API 进入相同应用服务。

## 选择理由

- Spring Boot 4.1 官方最低要求为 Java 17，与已确认运行时基线兼容。
- Spring Modulith 面向 Spring Boot 的领域模块化应用，可用自动检查阻止模块环依赖和内部实现泄漏。
- JPA/Hibernate 适合多数领域聚合，显式 SQL 保留对任务领取、RLS 和关键查询的可控性，避免两个极端。
- Flyway 使数据库结构和权限策略可版本化、可审查并能在 CI 真实数据库中重复执行。
- Maven Wrapper 能统一 Windows、CI 和 Linux 容器使用的 Maven 版本。

## 代价与后果

- Spring Boot 4.1 与 Spring Framework 7 使用较新的生态基线，所有第三方依赖必须完成 JDK 17、Jakarta API 和测试容器兼容验证。
- 模块化单体不是“随便按包分一下”；CI 必须真正执行 Spring Modulith 结构检查和模块测试。
- JPA 不能用于隐藏 N+1、无界加载或复杂批处理问题；关键查询需要明确 SQL、执行计划和索引测试。
- Flyway Migration 必须包含前滚和恢复考虑，不能把 Hibernate 自动建表用于共享环境。
- 数据库产品仍未由本 ADR 决定；PostgreSQL/MySQL 选择必须单独评审其租户隔离、任务领取、Checkpoint 和迁移能力。

## 验证条件

1. Maven Wrapper 在 Windows 与 Linux CI 使用 JDK 17 完成编译、测试和打包。
2. Spring Modulith 检查阻止环依赖、跨模块内部引用和未声明依赖。
3. Testcontainers 中的 Flyway 从空库迁移成功，重复启动不产生差异。
4. JPA 聚合映射、事务边界、乐观并发、幂等写入和关键显式 SQL 通过真实数据库集成测试。
5. API 与 Worker 使用同一构建产物或同一源码基线启动，且 Worker 无公开业务入口。
