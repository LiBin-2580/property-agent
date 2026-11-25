---
title: P017-T09 财务只读明细工具（账单/欠费/收费标准）（P3）
status: Draft
version: 0.1.0
owner: 李彬
reviewers:
  - 待指定
created_at: 2026-11-25
last_updated: 2026-11-25
plan_id: P017-T09
governing_document: docs/PLANS.md
related_documents:
  - docs/plans/active/P017-T05-ops-readonly-query-spec.md
  - docs/plans/active/P017-T07-role-aware-chat-ui-spec.md
  - docs/02-v1-prd.md
  - docs/04-domain-model.md
  - docs/05-system-design.md
  - docs/06-api-contract.yaml
  - docs/07-ai-agent-spec.md
  - docs/08-quality-spec.md
---

# P017-T09 财务只读明细工具（账单/欠费/收费标准）（P3）

本文件为 Draft 执行 Spec，完成 Review 与实施授权前不驱动编码。目标是在不泄露业主身份的前提下，让经理与财务（ROLE-001/003）在工作对话中查询账单、欠费与收费标准的明细概况。

## 0. 背景与已核实事实

- 现有财务工具只有 `fin.bills.unpaid_query`（按账期/逾期下限的未缴汇总与明细）、`fin.bills.collection_summary`（收款汇总）、`fin.collection.tasks`（催缴任务）。
- 已有只读能力：
  - `GET /api/v1/bills`（feeType/status/unitId/periodStart/periodEnd），返回 `BillResponse`：含 `no/feeType/period/amount/paidAmount/unpaidAmount/dueDate/status`，也含 `unitId/unitName/ownerName`。
  - `GET /api/v1/bills/{billId}`（详情）：含付款记录与冲减记录，记录里含 `operatorName/reference/note`。
  - `GET /api/v1/billing/arrears`（feeType/unitId/ownerAccountId），返回阶段计数与 `ArrearsItemResponse`（含 `unitName/ownerName`）。
  - `GET /api/v1/charge-standards`（keyword/feeType/status），返回名称/费种/单价/周期/状态/生效区间；`/history` 与调价申请只读。
- 页面权限：账单/欠费/收费标准/get 均为 ROLE-001/003；本 Spec 工具角色与之一致。
- `BillingApplicationService.listBills/getBill/listArrears/listChargeStandards` 使用 `TenantContext` 与 RLS，不读 SecurityContext；角色由目录与端口显式传参保证。
- 没有"按 billNo 查详情"的服务方法，`getBill` 仅接受 `billId`（D1）。

## 1. 目标与非目标

**目标**
1. ROLE-001/003 可查：账单概况（按费种/状态/账期）、欠费阶段分布与清单摘要、收费标准与调价历史。
2. 所有返回字段经白名单裁剪，不含业主姓名、房号/单元、付款凭据、备注、操作人。
3. 只读，不注册开票/收退款/冲减/调价/停用等写动作。

**非目标**
- 不开放单笔账单详情按 billNo 下钻（Phase 2 决策）。
- 不开放付款凭据 `reference/note`、冲减原因、操作人。
- 不改变既有未缴/收款汇总/催缴任务工具。

## 2. 工具契约

### 2.1 `fin.bills.query`

- 角色：ROLE-001、ROLE-003。
- 入参（closed，全部可选）：`feeType`（复用费种枚举）、`status`（账单状态枚举）、`periodStart`/`periodEnd`（`date`，服务端强制 ≤31 天且 start≤end）。
- 返回：`total`、`items[]`（≤20）：`billNo`、`feeType`、`periodStart`、`periodEnd`、`amount`、`paidAmount`、`unpaidAmount`、`dueDate`、`status`。
- 排除：`id/unitId/unitName/ownerName/basis/version/confirmedAt/cancelledAt`。
- 来源：复用 `BillingApplicationService.listBills`，不写新 SQL。

### 2.2 `fin.arrears.query`

- 角色：ROLE-001、ROLE-003。
- 入参（closed）：`feeType`（可选）。
- 返回：`asOfDate`、`total`、`stageCounts`（1–6/7–14/15–29/30+）、`items[]`（≤20）：`billNo`、`feeType`、`dueDate`、`unpaidAmount`、`arrearsDays`、`collectionStatus`、`disputeStatus`。
- 排除：`billId/unitName/ownerName`。
- 来源：复用 `listArrears`（去掉 unitId/ownerAccountId 入口），不写新 SQL。

### 2.3 `fin.charge_standard.query`

- 角色：ROLE-001、ROLE-003。
- 入参（closed）：`feeType`（可选）、`status`（可选）。
- 返回：`total`、`items[]`（≤20）：`standardName`、`feeType`、`unitPrice`、`billingPeriod`、`status`、`effectiveFrom`、`effectiveTo`。
- 排除：`id/version`、调价审批人。
- 可选第二段：`adjustments[]`（≤10）：`standardName`、`oldUnitPrice`、`newUnitPrice`、`effectiveFrom`、`status`、`createdAt`，排除 `approvalId/decidedBy`。
- 来源：复用 `listChargeStandards` 与只读调价查询，不写新 SQL。

## 3. 防越权与架构

- 新增 Modulith 端口 `billing.api.StaffBillingQueryPort`（显式 `roles, operatorId`），由应用服务实现；端口内再次校验 `ROLE-001/003`。
- 工具层做字段白名单投影；分页固定 `offset=0, limit=20`；账期跨度与枚举由 Java `closedSchema` + Runtime schema 双重校验。
- 不新增跨域读取：只读 billing 自身表；RLS 继续生效。
- 写动作 ID（开票/收款/退款/冲减/调价/停用/导入）永不注册。

## 4. Lockstep 变更清单

1. `config/staff_tool_catalog.json`：`version` 升 `staff-query-tools-v4`（与 P2 共用版本；若 P2 先发布则沿用其版本），新增三个工具。
2. `StaffToolCatalog.java`：`KNOWN`、`closedSchema`（三工具）、版本与 digest；`V3_DIGEST`（若 P2 已发布）。
3. 新端口与实现；控制器三分支与白名单投影；`automaticTitle` 标题。
4. Runtime：`_TOOL_PATHS`、`_File.version`、`tools` 上限、`facts.py`/`demo.py`/`prompt.py`。
5. 前端 `toolLabel`/示例（按 T07 机制自动过滤）。
6. OpenAPI 三路径 + Client；文档传播。

## 5. 验收标准

正向：
1. ROLE-003 问"2026-11 有哪些未缴的物业费账单"→ `fin.bills.query`，返回 ≤20 条白名单字段，无业主/房号。
2. ROLE-003 问"当前欠费 30 天以上的有多少"→ `fin.arrears.query`，返回阶段计数与摘要。
3. ROLE-001 问"现行物业费标准是多少"→ `fin.charge_standard.query`，返回单价与生效区间。
4. 账期跨度超 31 天、非法枚举 → 422/`REJECTED`，零读取。

负向：
5. ROLE-002 提议三工具 → `TOOL_DENIED`。
6. 参数提交 `tenantId/actorId/unitId/ownerName/keyword` → 422/`REJECTED`。
7. 提议收款/冲减/调价/停用写动作 → Runtime `REJECTED`，无网络调用。
8. 返回体不含 `ownerName/unitName/unitId/reference/note/operatorName`。

兼容与评测：
9. 真实 PostgreSQL：同筛选下工具 total 与 `/bills`、`/billing/arrears`、`/charge-standards` 页面计数一致（分页截断另行标注）。
10. 目录 digest 与历史抽屉兼容同 P2 口径。
11. 固定 eval：账单/欠费/标准各 ≥3 条（正向、零结果、越权）。

## 6. 实施顺序

1. M1 Java 端口/目录/控制器/白名单 + 真实库等价测试。
2. M2 Runtime 目录/事实/提示词 + Python 测试与 eval。
3. M3 前端标签/示例 + 契约与文档。
4. M4 完整门禁、独立 Review、目标环境验收。

## 7. 待决策

| # | 决策 | 建议 |
|---|---|---|
| D1 | 是否支持按 `billNo` 查单笔账单详情 | Phase 1 不支持（无 findByNo）；Phase 2 再评估新增只读查询 |
| D2 | 账单列表是否允许 `unitId` 筛选 | 不允许（房号可定位住户）；只允许费种/状态/账期 |
| D3 | 收费标准是否同工具返回调价历史 | 同工具返回 `adjustments` 摘要，减少步数；不含审批人 |
| D4 | 工具是否同时开放 ROLE-001 | 是，与页面权限一致 |

## 8. 风险

- 即使去掉姓名/房号，`billNo` + 账期 + 金额在小范围内仍可能被推断到户；通过 ≤20 条、按角色限权与不返回 `unitId` 控制。
- 收费标准与调价历史涉及财务口径，答案必须基于成功观察，禁止模型心算或补全。
- 与 P2 共用目录版本时需协调发布顺序，避免同一版本号二次变更。
