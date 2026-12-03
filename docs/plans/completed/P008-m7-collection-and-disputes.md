---
title: M7 智能追缴与争议落地计划
plan_id: P008
status: Archived
version: 1.0.0
owner: 纵向业务负责人
reviewers:
  - 项目负责人
created_at: 2026-08-29
last_updated: 2026-09-09
scope:
  - collection 模块（催缴任务、提醒记录、缴费承诺、服务争议、每日扫描）
  - billing 模块扩展（CollectionBillingQueryService 跨模块只读端口）
  - approval 模块扩展（COLLECTION_RESUME / COLLECTION_LETTER_SEND 执行器）
  - workflow 模块扩展（collection_daily_scan TaskHandler）
  - 财务追缴 Agent（AGENT-003）Subgraph 与 Orchestrator 接线
  - 客服 Agent 路由切换（PAYMENT 意图 → COLLECTION Subgraph）
  - Migration V21～V22（collection 四表 + 种子）
  - 前端 PAGE-COL-001（催缴管理）与 PAGE-OWN-003（消息可见性）
out_of_scope:
  - billing 本体（M6 已完成）
  - approval 本体（M5 已完成，M7 仅新增两个 actionType 和执行器）
  - 客服 Agent 本体（M4 已完成，M7 仅路由切换）
  - 维修 Agent 本体（M5 已完成）
  - 性能压测（M9）
governing_document: docs/09-delivery-plan.md（M7 里程碑）
---

# M7 智能追缴与争议落地计划

## 1. 目标与最终结果

本计划执行 Delivery Plan 的 M7 里程碑，完成欠费催缴、缴费承诺、服务争议与财务追缴 Agent 全链路。

完成后应当达到以下可观察结果：

1. 每日扫描自动为逾期账单创建催缴任务，按 DAY_1/7/15/30 节点发送提醒或生成催缴函草稿（`FR-COL-001/002`）。
2. 业主可在客服对话中记录缴费承诺（`FR-COL-005`），承诺到期后自动跟进；真实 Payment 使承诺 FULFILLED（`BR-015`）。
3. 服务争议可暂停催缴（`FR-COL-006`），仅暂停同房屋任务，不影响其他房屋；争议必须在工单关闭后才能恢复（`FR-COL-008`）。
4. 恢复催缴与催缴函发送需 ROLE-003 审批（`FR-AGT-005`、`INV-004`）；审批通过后执行恢复/发送。
5. 财务追缴 Agent（AGENT-003）可识别欠费意图并执行工具调用，确定性门禁阻断法律/诉讼/威胁内容（`FR-AGT-006`）。
6. 客服 Agent PAYMENT 意图路由到 COLLECTION Subgraph（ADR-014 决策 2 切换）。
7. 全部测试通过，跨 Tenant 安全矩阵覆盖 collection 端点。

## 2. 当前工作区状态

- M6 已完成（P005，PR #30 合入 main）：billing 全量实现。
- M5 已完成（P007，PR #32 已提交等待 Review，尚未合入 main）：workorder + approval 全量实现。
- Git 分支：`feat/m7-collection-and-disputes`（2026-08-29 从 feat/m5 HEAD 6190ce3 创建）。
- `apps/server`：collection 模块已有 `package-info.java` 骨架；其余模块（billing/approval/workflow/customerservice/agentbridge/operations）已实现。
- 契约现状：docs/06-api-contract.yaml v1.0.7；collection 相关 Schema 和端点已定义但 DTO/实现缺失。
- Worker 骨架：workflow 模块 WorkerDispatcher（SKIP LOCKED + 租约 + at-least-once）已建立；M5 新增 RETRY_WAIT/CANCELLED/指数退避；M7 复用同一机制。
- agent-runtime：orchestrator 已路由 COLLECTION → create_recovery_work_item（占位）；M7 切换为真实 Subgraph。

## 3. 工作范围和明确不包含内容

### 3.1 包含（M7-0 ～ M7-8）

- **M7-0**：ExecPlan、API 契约修正、ADR 记录。
- **M7-1**：Migration V21～V22（collection 四表 + 种子）、collection 模块分层（api/domain/repository/application/controller）、billing.api 扩展（CollectionBillingQueryService）。
- **M7-2**：每日扫描 Worker（collection_daily_scan TaskHandler）、扫描条件、DAY_1/7/15/30 节点、通知写入（customerservice.api 公开端口）。
- **M7-3**：缴费承诺工具（record-payment-promise / listPaymentPromises / listOwnerPaymentPromises）、状态机（RECORDED → DUE → FULFILLED / BROKEN / CANCELLED）、到期扫描与 Payment 事件监听。
- **M7-4**：服务争议工具（pause-collection-dispute / list/getServiceDispute）、状态机（OPEN → SERVICE_RESOLVED → RECOVERY_PENDING → CLOSED）、房屋级暂停。
- **M7-5**：COLLECTION_RESUME / COLLECTION_LETTER_SEND 审批执行器、审批生命周期副作用、M6 后置接线（Bill 取消/缴清事件）。
- **M7-6**：财务追缴 Agent Subgraph（10 节点）、Orchestrator 路由切换、ToolWhitelist、确定性门禁、客服 Agent 路由切换。
- **M7-7**：测试全量覆盖（TEST-COL-001～008、TEST-SM-006～009、TEST-AGENT-004/005、TEST-CON-004/005、TEST-REL-001/002、跨 Tenant 安全矩阵）。
- **M7-8**：验收文档、契约/客户端更新、CHANGELOG。

### 3.2 明确不包含

- billing 本体改动（M6 完成）。
- 客服 Agent 意图识别本体（M4 完成，M7 仅路由切换）。
- 维修 Agent 本体（M5 完成）。
- AgentControl 全量能力（M8）。
- 性能压测（M9）。

## 4. 里程碑分解

| 阶段 | 内容 | 依赖 |
|------|------|------|
| M7-0 | ✅ ExecPlan + 契约修正 + ADR | 无 |
| M7-1 | ✅ Migration + collection 模块骨架 + billing.api 扩展 | M7-0 |
| M7-2 | ✅ 每日扫描 + 通知 | M7-1 |
| M7-3 | ✅ 缴费承诺 | M7-1 |
| M7-4 | ✅ 服务争议 + 房屋级暂停 | M7-1 |
| M7-5 | ✅ 审批执行器 + 后置接线 | M7-2, M7-3, M7-4 |
| M7-6 | ✅ 财务追缴 Agent Subgraph | M7-5 |
| M7-7 | ✅ 测试（Java 338/338 全绿 + Python 89/89 全绿） | M7-6 |
| M7-P0 | ✅ P0 Review 问题修复（事务边界重构 + disputeId 提取 + @Version 乐观锁） | M7-7 |
| M7-8 | ✅ 验收文档 + 前端 PAGE-COL-001/PAGE-OWN-003 | M7-P0 |

### M7-P0 Review 问题修复（2026-08-31）

**修复的 P0 问题：**

| 问题 | 修复方案 | 效果 |
|------|---------|------|
| P0-1 扫描链断裂 | 将 scheduleNextScan() 移到独立事务 | 下一次扫描登记失败不影响已处理账单 |
| P0-2 回滚炸弹 | 每笔账单独立事务（@Transactional(REQUIRES_NEW)） | 单笔失败不影响其他账单 |
| P0-3 disputeId 空 | 从 state.get("disputes", []) 提取真实 ID | 争议列表为空时返回 error: "no_dispute_found" |

**关键实现：**
- Java：注入 `@Lazy self` 代理，确保自调用时 `@Transactional(REQUIRES_NEW)` 生效
- Python：从 state 中提取第一个争议的 `id`，空时返回错误状态

**任务 spec：** `tasks/P008-M7-P0-refactor-scan-transaction-boundary.md`、`tasks/P008-M7-P0-fix-suggest-recovery-disputeid.md`
**验证证据：** `evidence/P008-M7-P0-evidence.md`

### M7-7 测试证据（2026-08-31 更新）

**Java 测试：338/338 全绿（含 45 个 M7 新增 collection 测试）**

| 测试类 | 测试数 | 说明 |
|--------|--------|------|
| CollectionIntegrationTest | 35 | TEST-COL-001~008, TEST-SM-006~009, TEST-CON-004/005, TEST-REL-001/002 |
| CollectionSecurityIntegrationTest | 10 | 跨Tenant安全矩阵（task/reminder/promise/dispute 404+逐字段一致性） |

**Python 测试：88/88 全绿（含 13 个 collection eval）**

| 用例集 | 用例数 | 覆盖 |
|--------|--------|------|
| test_collection_eval.py | 13 | 门禁 16 + 决策路由 16（确定性门禁验证） |

**Phase 3-6b 修复（2026-08-30/31，33 个提交）：**
- Phase 3: 修复 CollectionDailyScanServiceImpl 关键缺陷
- Phase 4: 完成 PaymentPromiseApplicationService
- Phase 5: 完成 ServiceDisputeApplicationService、修复 CollectionLetterSendExecutor
- Phase 6: 修复 CollectionResumeExecutor、接线 billing 事件、注册 M7 工具
- Phase 6b: 修复 Python 方法调用与 Agent 路由、接线 collection handoff graph route
- 测试重写：CollectionIntegrationTest 从 24 扩展到 35、CollectionSecurityIntegrationTest 从 7 扩展到 10

## 5. 决策记录

### 决策 1：每日扫描时间

每日扫描默认 09:00 Asia/Shanghai，DB 使用 UTC 存储。availableAt 计算时按 Asia/Shanghai 09:00 → UTC 转换。

### 决策 2：逾期天数计算

`arrearsDays = currentDate(Asia/Shanghai) - dueDate`，到期次日为 DAY_1。使用 `LocalDate.now(ZoneId.of("Asia/Shanghai"))` 计算。

### 决策 3：提醒模板

DAY_1/7/15 使用版本化固定温和模板（V1），不含停水停电/威胁/法律结论。模板必须中性提醒。V1 不做 CRUD 管理。

### 决策 4：DAY_30 催缴函

DAY_30 仅生成 DRAFT_LETTER + L2 ApprovalRequest（COLLECTION_LETTER_SEND），未经 ROLE-003 审批不发送。

### 决策 5：通知端口

提醒通过 customerservice.api 公开端口写入业主 Web 消息。禁止 collection 直写 conversation/message 表。

### 决策 6：争议恢复前提

有争议仅在工单验收关闭后允许恢复申请。OPEN 争议暂停该 unit 全部 ACTIVE 任务。

### 决策 7：承诺不修改余额

缴费承诺不修改 Bill 余额。只有真实 Payment 使承诺 FULFILLED。Payment 事件由 billing.api 发布，workflow 监听更新。

### 决策 8：跨模块数据读取

billing 数据通过 CollectionBillingQueryService 接口读取，禁止跨模块 Mapper/Repository/直接 JOIN。

## 6. 验收条件

1. `mvnw.cmd clean verify` — 0 fail, 0 skip。
2. 前端 test/typecheck/lint/build 通过。
3. Python ruff/mypy/pytest 通过。
4. TEST-AGENT-004/005 eval 达标。
5. OpenAPI/client drift 检查通过。
6. Migration/Modulith 检查通过。
7. `git diff --check` 干净。
8. selectOne 清零。
