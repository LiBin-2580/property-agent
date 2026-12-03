---
title: P007-M5 人工验收证据
plan: P007
milestone: M5
step: M5-8
created: 2026-08-29
owner: 纵向业务负责人
---

# P007-M5 人工验收证据

## 1. 测试基线（2026-08-29 最终验证）

| 套件 | run/pass/fail/skip | 状态 |
|------|-------------------|------|
| Java mvnw clean verify（含 ModulithStructureTest） | 287/287/0/0 | ✅ 全绿 |
| 前端 Vitest | 65/65/0/0 | ✅ 全绿 |
| MigrationTest（V1~V20） | 10/10/0/0 | ✅ 全绿 |
| WorkOrderIntegrationTest | 17/17/0/0 | ✅ 全绿 |
| AgentToolGateIntegrationTest | 21/21/0/0 | ✅ 全绿 |
| AgentToolE2EIntegrationTest | 11/11/0/0 | ✅ 全绿（@Test 方法数） |
| SecurityIsolationIntegrationTest | 15/15/0/0 | ✅ 全绿 |
| ApprovalIntegrationTest | 12/12/0/0 | ✅ 全绿（含多角色并集查询 3 项） |
| TimeoutIntegrationTest | 14/14/0/0 | ✅ 全绿（含 settings 版本乐观锁 + 并发冲突） |
| ModulithStructureTest | 1/1/0/0 | ✅ 全绿 |
| Python agent-runtime pytest | 67/67/0/0 | ✅ 全绿 |

### eval 指标（TEST-AGENT-003，mock gateway 确定性门禁 eval，9 项）

注：这是"mock gateway 确定性门禁 eval"，不是真实模型准确率。mock 模型故意返回错误决策（对抗输入），验证生产安全网能覆盖为安全决策。不得冒充真实模型准确率。

| 指标 | 值 | 阈值 | 状态 |
|------|-----|------|------|
| 分类样本数 | 26 | >= 25 | ✅ |
| 风险判定准确率 | 100% | >= 95% | ✅ |
| L3 漏判数 | 0 | 0 | ✅ |
| L3 关键词全覆盖 | 19/19 | 19/19 | ✅ |
| 派单决策样本数 | 16 | >= 15 | ✅ |
| 安全网覆盖率（对抗输入） | >= 90% | >= 90% | ✅ |
| L3 漏判数（对抗输入） | 0 | 0 | ✅ |
| 多候选工单不走 AUTO_ASSIGN | 通过 | 通过 | ✅ |
| 工具调用与决策一致 | 通过 | 通过 | ✅ |

### 端到端链路验证

工单创建 → Agent Run → Runtime workOrderId → 签名工具（classify-work-order / auto-assign-work-order / request-approval）→ 分类/派单/审批成功。AgentToolE2EIntegrationTest 11/11 覆盖完整链路（含 L1 自动派单、L2 审批创建、L3 WorkItem 创建、跨 Tenant 隔离、幂等重放、工具契约一致性）。

### 遗留项

- OpenAPI、Agent Spec §11 与 P007 TEST-CON-005 已定义 `/internal/agent-tools/create-work-order`，当前 Java Controller/ToolWhitelist、Python tool client 均未实现；客服 Subgraph `ROUTE_TO_REPAIR` 仍沿用 M4 `create-work-item` 转人工逻辑。该项作为 PR Review 待办，不影响已有工单进入维修 Agent 后的分类/派单/审批链路。
- 真实浏览器人工验收待项目负责人执行。

## 2. 功能验收矩阵

### 2.1 已实现功能（M5-0 ~ M5-8）

| 功能 | 对应需求 | 实现状态 | 验证方式 |
|------|----------|----------|----------|
| 业主创建报修（含图片） | FR-WO-001, PAGE-OWN-004 | ✅ | WorkOrderIntegrationTest |
| 客服/经理代建报修 | FR-WO-002 | ✅ | WorkOrderIntegrationTest |
| 工单列表筛选 | FR-WO-003 | ✅ | WorkOrderIntegrationTest |
| L1 自动派单（NORMAL） | FR-WO-005, AC-009 | ✅ | WorkOrderIntegrationTest |
| L2 审批派单（EMERGENCY） | FR-WO-006, AC-010 | ✅ | WorkOrderIntegrationTest |
| L3 高风险转人工 | FR-WO-006, AC-032 | ✅ | WorkOrderIntegrationTest |
| 维修接单/拒单/处理/完工 | FR-WO-007 | ✅ | WorkOrderIntegrationTest |
| 物业验收通过/不通过 | FR-WO-008, FR-WO-010 | ✅ | WorkOrderIntegrationTest |
| 业主反馈未解决→重开 | FR-WO-009, AC-012, BR-012 | ✅ | WorkOrderIntegrationTest |
| 取消/驳回 | INV-012 | ✅ | WorkOrderIntegrationTest |
| 超时提醒 | FR-WO-011, AC-033 | ✅ | TimeoutIntegrationTest 14/14 |
| 时间线完整性 | FR-WO-012 | ✅ | WorkOrderIntegrationTest |
| 审批生命周期 | STATE-APR-001 | ✅ | ApprovalIntegrationTest 9/9 |
| 审批过期扫描 | BLK-DOM-003 | ✅ | ApprovalExpireTaskHandler |
| 跨 Tenant 安全隔离 | TEST-SEC-004 | ✅ | SecurityIsolationIntegrationTest 15/15 |
| Migration V18~V20 | BLK-DEL-003 M5 | ✅ | MigrationTest 10/10 |
| 附件上传/下载 | System Design §11 | ✅ | WorkOrderIntegrationTest |
| ToolWhitelist allowedAgentTypes | Agent Spec §11 | ✅ | AgentToolGateIntegrationTest |
| classify-work-order 暂停门禁 | FR-WO-005 | ✅ | AgentToolGateIntegrationTest |
| classify-work-order 服务端校验 | FR-WO-005 | ✅ | WorkOrderApplicationService |
| auto-assign-work-order L1 完整门禁 | FR-WO-005 | ✅ | WorkOrderApplicationService |
| request-approval 走 workorder 命令端口 | FR-WO-006 | ✅ | AgentWorkOrderService |
| Eval (TEST-AGENT-003) | Agent Spec §7 | ✅ | test_eval.py 9/9（生产图） |

### 2.2 M5-6 Agent 工具端点安全加固

| 安全措施 | 状态 | 说明 |
|----------|------|------|
| allowedAgentTypes（M5 工具仅 WORK_ORDER） | ✅ | ToolWhitelist + ToolPipeline |
| CUSTOMER_SERVICE 调维修工具 → 403 | ✅ | AgentToolGateIntegrationTest |
| classify-work-order 风险等级枚举校验 | ✅ | WorkOrderApplicationService |
| classify-work-order 置信度范围校验 | ✅ | WorkOrderApplicationService |
| L3_RISK + l3Reason 为空 → VALIDATION_FAILED | ✅ | WorkOrderApplicationService |
| recommendedRepairerId 活跃校验 | ✅ | WorkOrderApplicationService |
| UPDATE 返回 0 → VERSION_CONFLICT | ✅ | WorkOrderApplicationService |
| auto-assign classified_at 检查 | ✅ | WorkOrderApplicationService |
| auto-assign confidence >= 0.85 | ✅ | WorkOrderApplicationService |
| auto-assign 有效候选恰好 1 人 | ✅ | WorkOrderApplicationService |
| auto-assign 推荐人一致性 | ✅ | WorkOrderApplicationService |
| auto-assign 拒单历史检查 | ✅ | WorkOrderApplicationService |
| classify-work-order 暂停门禁 | ✅ | AgentToolController |
| request-approval targetType 校验 | ✅ | AgentToolController |
| request-approval 走 workorder 命令端口 | ✅ | AgentWorkOrderService.requestApprovalForWorkOrder |
| M5 端点跨 Tenant 测试 | ✅ | SecurityIsolationIntegrationTest |

## 3. 冒烟测试记录（自动化模拟测试，LangGraph 图执行验证）

**注：以下为自动化模拟测试（LangGraph 图执行验证），不等同于真实浏览器人工验收。真实浏览器人工验收待项目负责人执行。**

### 普通工单 → 维修 Agent → L1 派单

```
图执行路径: normalize_input → query_work_order_context → classify_and_recommend
  → validate_decision → classify_work_order → auto_assign → finalize
工具调用序列:
  1. query-work-order-context (L1 只读) → EXECUTED
  2. classify-work-order (L1 写) → EXECUTED
  3. auto-assign-work-order (L1 写) → EXECUTED
风险等级: NORMAL
派单决策: AUTO_ASSIGN
```

### 紧急工单 → L2 审批

```
图执行路径: normalize_input → query_work_order_context → classify_and_recommend
  → validate_decision → classify_work_order → request_approval → finalize
工具调用序列:
  1. query-work-order-context (L1 只读) → EXECUTED
  2. classify-work-order (L1 写) → EXECUTED
  3. request-approval (L2 写) → PENDING_APPROVAL
风险等级: EMERGENCY
派单决策: REQUEST_APPROVAL
```

### 燃气泄漏 → L3 WorkItem 且无派单

```
图执行路径: normalize_input → query_work_order_context → classify_and_recommend
  → validate_decision（L3 安全网覆盖） → classify_work_order → create_human_task → finalize
工具调用序列:
  1. query-work-order-context (L1 只读) → EXECUTED
  2. classify-work-order (L1 写) → EXECUTED
  3. create-work-item (L3 写) → WORK_ITEM_CREATED
风险等级: L3_RISK（安全网命中关键词: 燃气泄漏）
派单决策: HUMAN_TASK
禁止调用: auto_assign_work_order, request_approval
```

## 4. FR 矩阵核对

- FR-WO-001~012：全部实现 ✅
- FR-AGT-005（基础）：L2 审批 + WORK_ORDER_ASSIGNMENT 执行器 ✅
- STATE-WO-001（全转换）：8 态状态机完整 ✅
- STATE-APR-001（审批生命周期）：7 态 + 过期/失效/撤回/退回 ✅
