---
title: 采用 JDK 17 与 Python 3.13.12 作为 V1 运行时基线
decision_id: ADR-004
status: Active
date: 2026-08-06
owners:
  - 项目负责人
reviewers:
  - 纵向业务负责人
supersedes: null
superseded_by: null
related_documents:
  - docs/05-system-design.md
  - docs/decisions/ADR-003-langgraph-agent-runtime.md
  - docs/decisions/ADR-011-mybatis-plus-data-access.md
---

# ADR-004 采用 JDK 17 与 Python 3.13.12 作为 V1 运行时基线

## 问题

Java 业务系统和 Python Agent Runtime 需要确定可复现的运行时版本，避免开发机、CI 和部署镜像使用不同基线。

## 最终决定

1. Java 业务系统使用 JDK 17。
2. Python Agent Runtime 使用 CPython 3.13.12。
3. Spring Boot 后续由 `ADR-011` 继承并确认为 4.1.x；官方要求最低 Java 17，运行时基线兼容性成立。
4. Python 依赖锁定前必须通过 LangGraph、FastAPI、Pydantic、HTTPX 和 PostgreSQL Checkpointer 的安装与最小运行 Spike。
5. 本地、CI 和容器镜像使用相同主/次版本；Python 精确固定到 3.13.12，JDK 使用受维护的 17 LTS 补丁镜像并记录镜像摘要。

## 选择理由

- JDK 17 是成熟 LTS 基线，并满足 Spring Boot 4.1 的官方最低要求。
- Python 3.13.12 是 3.13 系列正式维护版本，uv standalone 构建器最高支持到该版本；原定 3.13.14 在 uv standalone 中不可用（P002-M1-4 已确认采用 3.13.12）。
- 明确运行时版本可以减少 Windows 开发环境、CI 与 Linux 容器之间的差异。

## 代价与后果

- 不使用 Java 21 的新语言特性和运行时改进。
- Python 3.13 相比 3.12 对部分依赖兼容窗口更窄，必须用 Spike 和锁文件验证，不能只凭框架宣传判断。
- 后续升级 JDK 或 Python 主/次版本必须通过依赖、测试和容器验证，并新增或更新 ADR。

## 验证条件

1. Spring Boot 4.1.x 在 JDK 17 完成编译、测试和容器启动。
2. Python 3.13.12 可以安装锁定的 Agent 依赖并运行最小 LangGraph Checkpoint、interrupt、Tool Calling 和 统一模型网关调用。
3. CI 输出 Java 与 Python 版本，版本不匹配时立即失败。

## 修订记录

- 2026-08-12：Agent Runtime 实际采用 Python 3.13.12（uv standalone 构建器最高支持 3.13.12，3.13.14 不可用，P002-M1-4 已确认），同步修订本文档标题与正文；`agent-runtime/.python-version` 已锁定 3.13.12。
