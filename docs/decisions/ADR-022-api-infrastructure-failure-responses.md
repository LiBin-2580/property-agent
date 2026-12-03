---
title: API 数据库连接故障统一返回 Problem Details
decision_id: ADR-022
status: Active
date: 2026-10-08
owners:
  - 项目负责人
reviewers:
  - Codex（受项目负责人委托执行实施与验证）
supersedes: null
superseded_by: null
related_documents:
  - docs/05-system-design.md
  - docs/06-api-contract.yaml
  - docs/08-quality-spec.md
  - docs/traceability-matrix.md
  - tasks/completed/P016-API-RES-01-infrastructure-error-response.md
  - evidence/P016-API-RES-01-investigation.md
---

# ADR-022 API 数据库连接故障统一返回 Problem Details

## 背景

P016-B03-04.b 的隔离环境验收发现，数据库停止时 JDBC Session 在 `SessionRepositoryFilter` 中读取失败。异常在进入 `DispatcherServlet` 前抛出，`/error` dispatch 又因读取同一 JDBC Session 失败，最终由 Tomcat 返回 HTML 500。真实 HTTP 取证记录在 `evidence/P016-API-RES-01-investigation.md`。

单独扩展 `@ControllerAdvice` 无法覆盖 Filter 链异常；接受 HTML 错误体例外也与 OpenAPI 统一 RFC 9457 Problem Details 约定冲突。

## 决定

1. 增加最外层数据库故障处理 Filter，映射 Servlet `REQUEST` 与 `ERROR` 两类 dispatch，执行顺序早于 Spring Session `SessionRepositoryFilter`。对于已识别的数据库连接/资源不可用异常，若响应尚未提交，直接返回 503 与 `application/problem+json`。若首个 REQUEST 异常触发 Tomcat `/error` 二次分发，Filter 也必须在该 ERROR dispatch 再次访问 JDBC Session 失败时接住异常，避免最终落到 Tomcat HTML。
2. `GlobalExceptionHandler` 对进入 MVC 的同类异常使用相同 503 Problem Details，覆盖 Filter 外层捕获之外的 MVC 异常解析路径。
3. 稳定响应字段为 `type=urn:problem:service_unavailable`、`title=SERVICE_UNAVAILABLE`、`status=503`、安全通用 `detail` 与 `code=SERVICE_UNAVAILABLE`。客户端不接收异常原文、SQL、堆栈或连接信息。
4. 将 Spring JDBC 连接/事务获取异常、`TransactionSystemException`、数据库资源不可用异常、SQLState class `08`，以及 PostgreSQL 管理端连接终止码 `57P` 归类为数据库不可用。普通 SQL 约束、语法和查询取消（如 `57014`）保持现有映射。
5. 若响应已提交，不重写部分响应、不追加第二份 Problem Details；异常按容器既有路径传播。服务端记录故障上下文供排查。
6. OpenAPI 对每个 `/api/v1` operation 显式声明 503 Problem Response。API 恢复后原请求可按业务规则重试；本决定不新增自动重试、熔断或数据库架构变化。

## 取舍

- 503 表明依赖暂时不可用，比 500 更适合连接池无法建立数据库连接的暂时故障；保留已存在的 500 用于未分类服务器错误。
- Filter 必须处于 Session Filter 外层，才能在首次异常处直接生成响应；MVC Advice 仍保留，避免错误覆盖范围只依赖调用栈是否经过 Session Filter。
- 数据库完全不可用时，Session 认证本身也不可用，因此匿名、登录态和业务 API 统一返回安全 503，不泄露账号、Tenant 或数据库状态细节。

## 验证要求

- 单元/集成测试覆盖已知数据库连接异常→503 Problem Details、非连接类异常保持既有处理、已提交响应不重写、Filter 顺序早于 Session Filter。
- 一次性隔离 PostgreSQL 的真实 HTTP 验收覆盖正常 200、数据库连接不可用时返回 503 JSON、恢复应用连接后重试 200；故障注入只允许作用于测试专属一次性容器，不得操作常驻或共享数据库。
- OpenAPI 校验与生成 Client 检查通过；已有认证、CSRF、业务错误响应回归不变。

