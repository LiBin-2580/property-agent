---
title: P010 M10 UAT 问题修复
status: Active
version: 1.0.2
owner: 李彬
created: 2026-09-09
related_documents:
  - docs/09-delivery-plan.md
  - docs/08-quality-spec.md
  - docs/07-ai-agent-spec.md
  - tasks/P010-uat-issue-tracker.md
---

# P010: M10 UAT 问题修复

## 1. 业务目标

修复 M8 UAT 测试中发现的 8 个问题，确保系统功能完整可用，为 M9 性能与比赛交付做好准备。

## 2. 前置依赖

M8（人工 UAT 发现的问题）。

## 3. 范围

修复 `tasks/P010-uat-issue-tracker.md` 中记录的 8 个问题：

| 编号 | 问题 | 严重程度 | 涉及模块 |
|---|---|---|---|
| #1 | 客服 Agent 无记忆系统 | P1 | Python Agent、Prompt |
| #2 | 前端缺验收按钮 | P1 | 前端、Java API |
| #3 | 前端缺新建工单入口 | P2 | 前端 |
| #4 | 双数据库易混淆 | P2 | 文档 |
| #5 | 管理端/维修端缺退出按钮 | P2 | 前端 |
| #6 | 业主账号房屋显示未绑定 | P1 | Java API |
| #7 | 知识库检索未传递给 LLM | P1 | Python Agent、Prompt |
| #8 | 前端对话展示知识来源不准确 | P2 | Python Agent、前端 |

## 4. 不在范围

- 不新增业务功能
- 不修改数据库结构（除非必要索引调整）
- 不涉及性能优化（留 M9）
- 不涉及 Agent 风险分级变更

## 5. 实施计划

实现前置门禁：本计划与 `tasks/P010-uat-issue-tracker.md` 完成 Review 后，先处理 P1 条目。P010-01（Agent 记忆）和 P010-03（知识库结果进入 LLM）开始编码前，通知项目负责人切换 `Sol High`；其余条目按风险使用 Terra/Luna。P1 全部通过后重新执行浏览器 UAT，再录正式演示视频。

### M10-1：前端 UI 修复（P1 + P2 前端问题）

- [ ] 添加工单验收按钮（#2）
- [ ] 添加管理端/维修端退出按钮（#5）
- [ ] 修复前端对话展示知识来源（#8）
- [ ] 添加新建工单入口（#3，按已确认权限与现有 API 实现）

### M10-2：后端 API 修复（P1 后端问题）

- [ ] 修复业主账号房屋显示未绑定（#6）
- [ ] 验证 API 返回正确的 units 数据

### M10-3：Agent 逻辑修复（P1 Agent 问题）

- [x] 修复知识库检索结果未传递给 LLM（#7）
- [ ] 实现客服 Agent 有界对话上下文（#1；代码与自动验证完成，真实连续两轮 UAT 待完成）
- [x] 修改 Prompt 和节点逻辑

实现边界：P010-01 不新增 Runtime 私有长期/语义记忆。每次 Run 通过 Java `query-context` 读取同一 Tenant/Community 下最近 10 条消息，每条内容最多 500 字符，并排除当前触发消息；历史仅进入本次进程内 Prompt，不写入 LangGraph Checkpoint。P010-03 在 `knowledge-search` 后进行第二次受控模型调用，Prompt 必须包含真实检索条目；回复 sources 只能由工具结果生成，空检索必须转人工，不得构造“知识库检索”等伪来源。

### M10-4：文档补充（P2 文档问题）

- [ ] 补充双数据库说明文档（#4）
- [ ] 更新 README 和 .env.example

## 6. 验收标准

- [ ] 问题清单中的 8 个问题全部解决
- [ ] 工单可以正常验收（管理端页面操作）
- [x] 客服 Agent 可以引用知识库回答问题（自动测试已覆盖真实检索字段进入回答 Prompt、sources 一致、空检索转人工）
- [ ] 客服 Agent 有有界对话上下文（自动测试通过；真实连续两轮 UAT 待完成）
- [ ] 业主账号页面正确显示绑定的房屋
- [ ] 管理端/维修端有退出登录按钮
- [x] 当前 P010-01/03 改动通过自动门禁（Java 完整 683/683 + 最终上下文类 24/24、Python 101/101、前端 92/92）

## 7. 影响文件

### 前端
- `apps/web/src/admin/workorders/WorkOrderDetailPage.vue`
- `apps/web/src/layouts/AdminLayout.vue`
- `apps/web/src/layouts/RepairLayout.vue`
- `apps/web/src/admin/customerservice/ConversationDetailPage.vue`

### 后端
- `apps/server/src/main/java/com/propertyagent/server/identity/application/OwnerAccountApplicationService.java`

### Agent
- `agent-runtime/src/agents/customerservice/nodes.py`
- `agent-runtime/src/agents/customerservice/graph.py`
- `agent-runtime/src/agents/customerservice/state.py`
- `agent-runtime/src/agents/customerservice/prompts/cs-v1.txt`
- `agent-runtime/src/agents/customerservice/prompts/cs-answer-v1.txt`

### Java 上下文查询
- `apps/server/src/main/java/com/propertyagent/server/customerservice/`
- `apps/server/src/main/java/com/propertyagent/server/agentbridge/controller/AgentToolController.java`

### 文档
- `docs/05-system-design.md`
- `README.md`
- `.env.example`

## 8. 负责人

- 李彬：后端 API 修复、Agent 逻辑修复、文档补充
- 曾旭辉：前端 UI 修复

## 9. 风险与假设

### 风险
- 对话上下文会增加每次请求的查询和 Prompt 长度，因此固定最近 10 条、单条最多 500 字符，并受单 Run Token 上限约束
- 知识库检索结果传递可能增加 Prompt 长度

### 假设
- 必须新增 Prompt 捕获、空检索转人工、跨对话/跨 Tenant 隔离和消息条数/长度边界测试
- 问题修复不需要修改数据库结构
- Agent Prompt 修改不会影响已有的意图识别逻辑

## 10. Review 门禁

- [x] 项目负责人确认 8 个问题的复现、优先级和负责人（2026-09-09）
- [ ] P1 条目全部有针对性测试和真实链路证据
- [ ] 浏览器 UAT 重新通过并完成录屏
- [ ] P010 完成后再关闭 M8/P009，随后进入 M9

## 11. P010-01/03 自动验证记录（2026-09-09）

- Java：`mvnw.cmd clean verify`（JDK 17）通过，683/683；追加跨 Tenant 用例后 `AgentToolE2EIntegrationTest` 24/24，通过最多 10 条、单条 500 字符、排除当前消息、跨对话和跨 Tenant 隔离。
- Python：`uv run pytest -q` 通过，101/101；6 个 P010 测试覆盖分类/回答 Prompt、真实 articleId/title/snippet、sources 一致、system/user JSON 隔离，以及上下文失败、空检索、检索失败和回答模型失败均不自动回复而转人工。
- Python 静态：`uv run ruff check src tests`、`uv run mypy src` 通过。
- Web/契约：OpenAPI 有效（72 个存量 warning）；Client 已重生成；Web typecheck、lint（0 error/43 个存量 warning）、92/92 测试和 build 通过。
- 独立 Review：首轮发现上下文失败未 fail closed 与 Prompt 数据边界测试不足；修复后第二轮复审 Approved，无 Blocking/P1/P2。
- 尚未完成：真实服务连续两轮对话 UAT；因此 P010-01、P010、M8/P009 均不得关闭。
