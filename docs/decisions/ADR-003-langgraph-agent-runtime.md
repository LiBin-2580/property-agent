---
title: 采用独立 Python LangGraph Runtime 承载多 Agent 编排
decision_id: ADR-003
status: Active
date: 2026-08-06
owners:
  - 李彬
reviewers:
  - 曾旭辉
supersedes: null
superseded_by: null
related_documents:
  - docs/02-v1-prd.md
  - docs/04-domain-model.md
  - docs/05-system-design.md
  - docs/decisions/ADR-010-outbox-internal-http.md
  - docs/07-ai-agent-spec.md
  - docs/decisions/ADR-002-agent-risk-levels.md
  - docs/decisions/ADR-004-runtime-version-baseline.md
---

# ADR-003 采用独立 Python LangGraph Runtime 承载多 Agent 编排

## 问题

项目包含客服、维修和财务追缴三个业务 Agent，并要求跨 Agent 协作、持久化执行、L2 人工审批暂停与恢复、失败接管和全过程审计。需要决定 Agent 编排继续内嵌在 Java Worker，还是采用专门的多 Agent Runtime。

## 背景与约束

- Java 业务系统仍是权限、Tenant、状态机、账务事务和审计的可信执行边界。
- 三个 Agent 需要围绕同一业务事件协作，但不能自由绕过 L1/L2/L3 风险门禁。
- Agent 执行可能跨越模型调用、工具调用和人工审批，必须可暂停、持久化和恢复。
- 团队只有两人，不能把三个逻辑 Agent 拆成三个独立微服务。

## 可选方案

### 方案 A：Spring Boot Worker 内自研 Agent Orchestrator

- 优点：单语言、部署单元少，业务工具可以本地调用。
- 缺点：需要自行实现状态图、检查点、暂停恢复、子图和崩溃续跑；多 Agent 能力容易退化为一组普通后台任务。

### 方案 B：LangChain4j Agentic

- 优点：Java 集成自然，提供 Supervisor 和多 Agent Workflow。
- 缺点：截至决策日，官方仍将 Agentic 模块标记为 experimental，不适合作为 V1 高风险业务编排的稳定底座。

### 方案 C：独立 Python LangGraph Agent Runtime

- 优点：原生支持显式状态图、子图、持久化检查点、Human-in-the-loop（人工介入）和失败恢复；适合确定性业务工作流。
- 缺点：增加一个 Python 服务和 Java/Python 内部通信边界。

## 最终决定

采用方案 C：

1. JDK 17 + Spring Boot 业务系统负责全部可信业务事实、权限、状态机、事务、幂等和审计。
2. Python 3.13.12 Agent Runtime 使用 LangGraph，包含一个顶层 Orchestrator Graph，以及客服、维修、财务追缴三个 Agent Subgraph。
3. 三个逻辑 Agent 共用一个 Agent Runtime 服务，V1 不拆成三个微服务。
4. Model Gateway 位于 Agent Runtime，统一接入 DeepSeek，默认使用 `deepseek-flash`。
5. Agent Runtime 不直接读写业务表，只能调用 Java 提供的内部 Agent Tool API。
6. Java Tool API 在每次调用时重新执行 Tenant、角色、字段范围、对象版本、暂停状态和 L1/L2/L3 风险门禁。
7. L2 通过 LangGraph interrupt 与业务 ApprovalRequest 配合：Graph 暂停，Java 完成人工审批，合法结果再恢复对应 Run。
8. Agent Runtime 的状态和业务数据分离授权；持久化边界已由 `ADR-009` 确认，服务认证、Outbox 投递和重试协议已由 `ADR-010` 确认，精确字段进入 API Contract。

## 选择理由

该方案把“模型如何协作”与“业务是否允许执行”分开：LangGraph 负责可观察、可恢复的多 Agent 编排，Java 业务系统继续掌握数据库方向盘。它比自由对话式 Swarm 更适合物业场景的确定性流程，也避免为多 Agent 能力从零实现检查点和人工中断。

## 代价与后果

- 仓库增加 Python Agent Runtime、独立依赖管理和测试命令。
- 部署增加一个 Agent 容器及内部服务认证。
- Java 与 Agent Runtime 之间必须使用版本化契约、幂等键、相关 ID 和超时重试策略。
- Agent Runtime 故障不得阻断人工业务；待执行任务必须保留并可重试。
- 任何业务写入仍以 Java API 的结果为准，LangGraph Checkpoint 不得被当作账单、工单或审批事实。

## 验证与复审条件

1. 使用 DeepSeek 验证结构化输出、函数调用、超时和错误响应。图像场景按实际用到的接口独立验证。
2. 黄金场景能够在三个 Subgraph 间流转，并在 L2 处暂停、审批后恢复。
3. Agent Runtime 重启后可从持久化 Checkpoint 恢复，不重复产生业务副作用。
4. Agent Runtime 无业务数据库权限，跨 Tenant Tool 调用全部被 Java 拒绝并审计。
5. Agent Runtime 不可用时，人工登录、查询、工单、账单和审批仍可使用。

如果后续 Agent 负载、团队或合规边界明显分化，再评估把单个 Agent 拆成独立服务；不得仅为“多 Agent”名称提前拆分。

## 修订记录

- 2026-11-17：按本轮模型迁移要求，将默认供应商切至 DeepSeek，默认模型为 `deepseek-flash`。模型调用继续由统一 Model Gateway 承载。

- 2026-08-12：Python 运行时版本随 `ADR-004` 同步为 3.13.12（Agent Runtime 实际采用，uv standalone 最高支持）。
