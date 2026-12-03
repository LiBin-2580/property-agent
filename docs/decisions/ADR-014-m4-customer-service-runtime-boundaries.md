---
title: M4 客服 Agent 契约、分阶段路由与 Runtime 恢复边界
decision_id: ADR-014
status: Active
date: 2026-08-22
owners:
  - 项目负责人
reviewers:
  - 纵向业务负责人
supersedes: null
superseded_by: null
related_documents:
  - docs/06-api-contract.yaml
  - docs/07-ai-agent-spec.md
  - docs/plans/completed/P006-m4-agent-runtime-and-customer-service-agent.md
  - tasks/P006-M4-4b-customer-service-subgraph-orchestrator.md
  - tasks/P006-M4-4b-pre-java-reply-message.md
---

# ADR-014 M4 客服 Agent 契约、分阶段路由与 Runtime 恢复边界

## 问题

P006-M4-4b 实施前发现四个 Agent Tool 的 OpenAPI、Java DTO、Python DTO 不一致；Active Agent Spec 仍描述 M4 跨 Subgraph 路由；Java `reply-message` 端点尚未真正写入消息；4a Runtime 的进程内 Run 镜像缺少重启后的 metadata 重建边界。

## 最终决定

1. **Tool 请求采用安全语义优先的统一契约**：
   - `query-context` 只提交 `conversationId`；Tenant、Community 和业务对象范围从 `X-Agent-Run-Id` 对应的 Java `agent_run` 可信上下文解析。
   - `knowledge-search` 提交 `query`，`limit` 默认 5，范围 1~10；Python 客户端必须显式发送最终 limit 值。
   - `reply-message` 提交 `conversationId`、`content`、`kind`，可选 `followUpQuestions` 和结构化 `sources`。
   - `sources` 统一为 `AgentReplySource`，至少包含 `reference`，可附 `title`、`snippet`。
   - `create-work-item` 保留 `type/objectId/summary/attachmentIds`；附件是否落库由后续 Java 配套实现明确，未实现前不得宣称附件能力完成。
2. **M4 采用分阶段路由**：报修和缴费/拒缴意图在 M4 统一 `create-work-item` 转人工；M5/M7 对应 Subgraph 完成并通过独立编码就绪评审后，才切换真实跨 Subgraph 路由。
3. **Java 回复能力作为独立前置任务**：`P006-M4-4b-pre-java-reply-message` 负责真实创建 `AGENT` 消息、处理 `kind`、`followUpQuestions`、`sources/related_object_ids` 和幂等；4b Python 业务逻辑在该前置任务完成前只能进行契约级 mock 验收。
4. **Runtime 重启恢复以 Checkpoint metadata 为权威**：Runtime 必须支持按 `agent_run_id` 读取 metadata、重建 Run 镜像和恢复同一 thread；不能依赖进程内 Map 作为重启后的唯一幂等来源。不得新增业务表。

## 选择理由

- Java Run 上下文比请求体中的 Tenant 字段更可信，避免 Agent 伪造租户范围。
- 结构化来源引用能同时支撑知识库回答、审计和前端展示，避免字符串来源失去可追溯性。
- M4 尚未交付维修/财务 Subgraph，转人工比连接占位图更安全，符合决策 3 和 L3 边界。
- Java 回复能力单独拆分可以保持 4b 的 Python 任务边界，同时不牺牲真实用户可观察验收。
- Checkpoint metadata 重建能覆盖 202 返回后进程崩溃窗口，避免重复 Run 和丢失 Run。

## 后果与实施门禁

- API Contract、Agent Spec 和 Python/Java DTO 必须同步变更并通过三方契约测试；生成 Client 在契约 Review 通过后重新生成。
- `docs/06-api-contract.yaml` 与 `docs/07-ai-agent-spec.md` 本次变更先进入 Review；独立 Review 通过后才恢复 Active。
- `P006-M4-4b` 的真实跨服务 E2E 依赖 `P006-M4-4b-pre-java-reply-message` 完成。
- Checkpoint metadata 读取能力若无法由 4a `CheckpointManager` 提供，4b 停止执行并重新评估，不得退化为进程内幂等。

## 验证条件

1. 四个 Tool 的 OpenAPI、Java DTO、Python DTO 和正负向集成测试字段完全一致。
2. M4 报修/缴费用例均创建人工任务，不调用未来 Subgraph。
3. Java 回复同一幂等键只创建一条 `AGENT` 消息，`kind` 和来源引用可观察。
4. Runtime 重启后同一 `agent_run_id` 能恢复同一 Checkpoint thread，不产生重复写副作用。