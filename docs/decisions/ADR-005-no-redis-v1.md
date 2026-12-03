---
title: V1 不引入 Redis
decision_id: ADR-005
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
  - docs/decisions/ADR-004-runtime-version-baseline.md
  - docs/decisions/ADR-009-postgresql-multitenancy.md
  - docs/decisions/ADR-010-outbox-internal-http.md
---

# ADR-005 V1 不引入 Redis

## 问题

V1 需要明确 Redis 是否属于必需基础设施。Redis 可以承担 Session、缓存、限流、分布式锁、任务队列和 Agent Checkpoint/Memory，但每增加一个基础设施都会增加部署、备份、监控、故障恢复和数据一致性成本。

## 最终决定

1. V1 不部署 Redis，也不添加未被使用的 Redis 客户端或占位配置。
2. Session 使用 Spring Session JDBC，保存到后续由 `ADR-009` 确认的 PostgreSQL `property_app` 业务数据库。
3. 首版不建设业务缓存；先通过数据库索引、分页和查询优化满足容量目标。
4. 基础限流由 Nginx 和 Java 应用策略完成；并发控制优先使用数据库唯一约束、行锁、乐观锁和任务租约。
5. 异步任务与 Java、Agent Runtime 间的可靠投递后续已由 `ADR-010` 确认为数据库 Outbox、`SKIP LOCKED`、幂等内部 HTTP 和重试。
6. Agent Checkpoint 推荐使用 LangGraph PostgreSQL Checkpointer；长期业务事实通过 Java Tool API 查询，不在 Redis 中复制一份业务真相。

## 选择理由

- V1 面向单小区和小团队，当前容量没有证明需要独立缓存或高吞吐消息设施。
- 关系数据库已经承担业务事实，复用其事务、约束和备份能力更容易保证一致性与恢复。
- 减少一个有状态基础设施，可以降低两人团队在比赛交付期的部署和运维负担。
- 不引入 Redis 不影响未来扩展；有真实瓶颈后再按明确用途引入，边界更清楚。

## 代价与后果

- Session、任务租约和 Checkpoint 会增加关系数据库读写，需要通过索引、清理策略和容量测试验证。
- 首版不能依赖 Redis 缓存掩盖慢查询，查询设计和数据库索引必须扎实。
- 多实例共享限流、高吞吐队列或复杂跨资源协调出现后，现有方案可能需要升级。
- 本决策最初只关闭“V1 是否引入 Redis”；Outbox、内部 HTTP 与不引入 RabbitMQ/Kafka 的取舍后续已由 `ADR-010` 确认。

## 重新评审触发条件

出现以下任一可复现证据时，必须创建新 ADR，明确 Redis 的具体用途、数据生命周期、一致性边界、备份恢复和降级方案：

1. API 多实例后，Session JDBC 成为已测量的数据库瓶颈。
2. 数据库索引与查询优化后，热点读取仍无法满足已确认的 P95 目标。
3. 多 API 实例需要严格共享的限流计数或无法用数据库约束表达的跨资源协调。
4. Outbox 需要高吞吐、多消费者或跨系统广播，数据库轮询成为已测量瓶颈。
5. Agent Checkpoint、语义缓存或长期记忆存在明确的延迟、成本或吞吐收益，并且隐私与一致性边界已经确认。

## 验证条件

1. 部署清单和依赖锁文件中不存在 Redis 服务、客户端或未使用配置。
2. Session JDBC、Outbox 任务领取与 Agent Checkpoint 完成故障恢复和并发测试。
3. 容量测试证明关系数据库在 V1 目标负载下满足已确认的性能指标。
