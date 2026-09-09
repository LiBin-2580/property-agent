---
title: P010 M10 UAT 问题修复
status: Draft
version: 0.1.0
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

### M10-1：前端 UI 修复（P1 + P2 前端问题）

- [ ] 添加工单验收按钮（#2）
- [ ] 添加管理端/维修端退出按钮（#5）
- [ ] 修复前端对话展示知识来源（#8）
- [ ] 可选：添加新建工单入口（#3）

### M10-2：后端 API 修复（P1 后端问题）

- [ ] 修复业主账号房屋显示未绑定（#6）
- [ ] 验证 API 返回正确的 units 数据

### M10-3：Agent 逻辑修复（P1 Agent 问题）

- [ ] 修复知识库检索结果未传递给 LLM（#7）
- [ ] 实现客服 Agent 记忆系统（#1）
- [ ] 修改 Prompt 和节点逻辑

### M10-4：文档补充（P2 文档问题）

- [ ] 补充双数据库说明文档（#4）
- [ ] 更新 README 和 .env.example

## 6. 验收标准

- [ ] 问题清单中的 8 个问题全部解决
- [ ] 工单可以正常验收（管理端页面操作）
- [ ] 客服 Agent 可以引用知识库回答问题
- [ ] 客服 Agent 有对话记忆（记住之前的消息）
- [ ] 业主账号页面正确显示绑定的房屋
- [ ] 管理端/维修端有退出登录按钮
- [ ] 所有修改通过现有测试（Java 680/680、Python 95/95、前端 92/92）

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
- `agent-runtime/src/agents/customerservice/state.py`
- `agent-runtime/src/agents/customerservice/prompts/cs-v1.txt`

### 文档
- `docs/05-system-design.md`
- `README.md`
- `.env.example`

## 8. 负责人

- 李彬：后端 API 修复、Agent 逻辑修复、文档补充
- 曾旭辉：前端 UI 修复

## 9. 风险与假设

### 风险
- Agent 记忆系统可能影响性能（每次请求需要查询历史消息）
- 知识库检索结果传递可能增加 Prompt 长度

### 假设
- 现有测试覆盖足够，不会引入回归问题
- 问题修复不需要修改数据库结构
- Agent Prompt 修改不会影响已有的意图识别逻辑
