---
title: 采用 PostgreSQL Outbox 与幂等内部 HTTP
decision_id: ADR-010
status: Active
date: 2026-08-06
owners:
  - 项目负责人
reviewers:
  - 纵向业务负责人
supersedes: null
superseded_by: null
related_documents:
  - docs/04-domain-model.md
  - docs/05-system-design.md
  - docs/decisions/ADR-003-langgraph-agent-runtime.md
  - docs/decisions/ADR-005-no-redis-v1.md
  - docs/decisions/ADR-009-postgresql-multitenancy.md
---

# ADR-010 采用 PostgreSQL Outbox 与幂等内部 HTTP

## 问题

Java 可信业务系统与 Python Agent Runtime 需要可靠通信。方案必须避免业务事务成功但 Agent 任务丢失，也必须在网络超时、响应丢失、Worker 或 Runtime 崩溃和重复投递时不产生重复派单、重复提醒或重复业务写入，同时控制 V1 的部署和运维复杂度。

## 最终决定

1. V1 使用 PostgreSQL Outbox、数据库租约和 `FOR UPDATE SKIP LOCKED` 承载 Java 后台任务与发往 Agent Runtime 的可靠投递。
2. 业务命令在同一 PostgreSQL 事务内提交业务事实和 Outbox 任务意图；事务内禁止调用 Agent Runtime、模型供应商或其他网络服务。
3. Java Outbox Dispatcher 通过版本化内部 HTTPS/REST/JSON 向 Agent Runtime 提交 Agent Run；Agent Runtime 通过版本化内部 Tool API 调用 Java 的白名单查询与命令。
4. 投递语义明确为 at-least-once（至少一次）。每条消息携带稳定 `event_id`、`agent_run_id`、载荷版本、Tenant/Community、业务唯一键、`correlation_id` 和幂等键；不宣称网络和数据库之间存在 Exactly-once（恰好一次）。
5. Agent Runtime 对重复 `agent_run_id` 返回同一 Run，不创建重复 Graph；Java Tool API 对重复幂等键和相同请求返回首次结果，对同键不同请求返回冲突。
6. Worker 使用带截止时间的租约领取任务；进程崩溃后，租约过期任务可以重新领取。瞬时错误执行有上限的指数退避和抖动；权限、状态冲突、无效参数或无效模型输出不盲目重试。
7. 超过最大尝试次数的任务进入可查询失败状态，保留最后错误与完整关联 ID，并创建人工重试或接管入口；不得静默丢弃。
8. Java 与 Agent Runtime 使用独立服务身份、私有网络、内部 HTTPS 和可轮换签名凭证。精确 Header、签名格式、时间窗口和错误 Schema 在 API Contract 中冻结，不能只凭端口未暴露建立信任。
9. V1 明确不引入 RabbitMQ 或 Kafka，也不预留无实际消费者的 Broker 配置和客户端依赖。
10. 浏览器仍通过同源 HTTPS REST/JSON、轮询和必要时 SSE 与 Java 通信；浏览器不直接访问 Agent Runtime。

## 选择理由

- Outbox 与业务事实同事务提交，消除“业务成功但任务意图未保存”的间隙。
- PostgreSQL 已是 V1 必需基础设施，任务表、租约和 `SKIP LOCKED` 能满足当前两个服务边界和目标容量。
- 版本化 HTTP/JSON 适合 Java/Python 跨语言调用，便于 OpenAPI 契约、调试、超时、错误码和相关 ID 观测。
- RabbitMQ/Kafka 仍需要业务幂等和事务 Outbox，不能凭 Broker 自动获得 Exactly-once。
- 当前没有多个独立消费者、高事件吞吐、跨系统广播或长期事件流回放需求，引入 Broker 只会增加部署、权限、死信和监控负担。

## 代价与后果

- Outbox 会增加 PostgreSQL 写入、索引和清理负担，必须设置批量领取、保留期和积压监控。
- at-least-once 要求所有外部副作用和 Tool 命令真正幂等，不能把“理论上不会重复”当设计。
- 内部 HTTP 需要维护服务身份、超时、重试、契约版本和故障注入测试。
- Agent Runtime 不可用时任务会积压，但人工登录、查询、工单、账单和审批必须继续可用。
- 如果未来出现多个独立消费者、高吞吐、跨系统广播、严格流式处理、长期事件回放或 Agent Runtime 大规模独立扩容，必须用压测和运行数据创建新 ADR；普通任务分发优先评估 RabbitMQ，事件流与长期回放再评估 Kafka。

## 验证条件

1. 在提交前、提交后、HTTP 发送前、发送后和响应返回前分别注入故障，任务最终可恢复且不产生重复业务副作用。
2. 多 Worker 并发领取同一队列时，每次尝试只有一个有效租约，租约过期后可安全重领。
3. 相同 `event_id`、`agent_run_id` 和 Tool 幂等键重复提交时返回稳定结果；同键不同载荷被拒绝并审计。
4. Agent Runtime 停机期间 Outbox 保留并可见积压，恢复后按速率安全消化；达到最大次数后进入人工失败任务。
5. 错误分类正确区分可重试技术错误与不可重试业务错误。
6. 未携带合法服务身份、过期签名、跨 Tenant、错误对象版本或越权 Tool 请求全部被拒绝并记录安全审计。
