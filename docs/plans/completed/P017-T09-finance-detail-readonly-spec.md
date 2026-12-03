---
title: P017-T09 财务只读明细工具（账单/欠费/收费标准）（P3）
status: Archived
version: 0.2.0
owner: 项目负责人
reviewers:
  - 2026-11-25 最终差量独立 Review PASS（Blocking 0 / Major 0）；Minor 已处置；负责人验收待完成
created_at: 2026-11-25
last_updated: 2026-11-27
plan_id: P017-T09
governing_document: docs/PLANS.md
related_documents:
  - docs/plans/completed/P017-T05-ops-readonly-query-spec.md
  - docs/plans/completed/P017-T07-role-aware-chat-ui-spec.md
  - docs/02-v1-prd.md
  - docs/04-domain-model.md
  - docs/05-system-design.md
  - docs/06-api-contract.yaml
  - docs/07-ai-agent-spec.md
  - docs/08-quality-spec.md
---> **归档记录（2026-11-27）**：本计划对应交付已完成，经负责人确认收口并归档；最终状态、验证证据与遗留项以 [docs/CURRENT.md](../../CURRENT.md)、关联 `docs/reviews/` 材料和 Git 历史为准，不再作为活跃计划维护。



# P017-T09 财务只读明细工具（账单/欠费/收费标准）（P3）

本文件已于 2026-11-25 转为 Active。目标是在不泄露业主身份的前提下，让经理与财务（ROLE-001/003）在工作对话中查询账单、欠费与收费标准的明细概况。

## 0. 背景与已核实事实

- 现有财务工具只有 `fin.bills.unpaid_query`（按账期/逾期下限的未缴汇总与明细）、`fin.bills.collection_summary`（收款汇总）、`fin.collection.tasks`（催缴任务）。
- 已有只读能力：
  - `GET /api/v1/bills`（feeType/status/unitId/periodStart/periodEnd），返回 `BillResponse`：含 `no/feeType/period/amount/paidAmount/unpaidAmount/dueDate/status`，也含 `unitId/unitName/ownerName`。账期筛选为区间重叠语义（`period_end >= start AND period_start <= end`），不是包含语义。
  - `GET /api/v1/bills/{billId}`（详情）：含付款记录与冲减记录，记录里含 `operatorName/reference/note`。
  - `GET /api/v1/billing/arrears`（feeType/unitId/ownerAccountId），返回阶段计数与 `ArrearsItemResponse`（含 `unitName/ownerName`）；该响应中的 `collectionStatus/disputeStatus` 当前恒为 null（M4/M7 未接线），本工具不承诺这两个字段。
  - `GET /api/v1/charge-standards`（keyword/feeType/status），返回名称/费种/单价/周期/状态/生效区间；`/charge-standards/{standardId}/history` 返回已生效的新旧代际历史；`/charge-standard-adjustments` 返回申请状态（PENDING/APPROVED/REJECTED/EXPIRED），不含审批人时仍含 `approvalId/decidedBy`。
- 页面权限：账单/欠费/收费标准/get 均为 ROLE-001/003；本 Spec 工具角色与之一致。
- `BillingApplicationService.listBills/listArrears/listChargeStandards` 使用 `TenantContext` 与 RLS，并通过 `findActiveRolesInScope` 复核当前账号仍持有 ROLE-001/003；角色由目录、端口与读服务三层保证。
- 没有"按 billNo 查详情"的服务方法，`getBill` 仅接受 `billId`（D1）。
- 目录 v4 已被 T08 占用且工具数已达 8；T09 使用 v5，若 T10 同批交付则最终目录为 v6。Runtime 工具数上限由 8 调至 16。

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
- 返回：`asOfDate`、`total`、`stageCounts`（1–6/7–14/15–29/30+）、`items[]`（≤20）：`billNo`、`feeType`、`dueDate`、`unpaidAmount`、`arrearsDays`。
- 排除：`billId/unitName/ownerName/collectionStatus/disputeStatus`。后两者当前在 `/billing/arrears` 恒为 null，不进入工具返回，避免模型把 null 当成业务状态。
- 来源：复用 `listArrears`（去掉 unitId/ownerAccountId 入口），不写新 SQL。

### 2.3 `fin.charge_standard.query`

- 角色：ROLE-001、ROLE-003。
- 入参（closed）：`feeType`（可选）、`status`（可选）、`includeHistory`（boolean，可选，默认 false）。
- 返回：`total`、`items[]`（≤20）：`standardName`、`feeType`、`unitPrice`、`billingPeriod`、`status`、`effectiveFrom`、`effectiveTo`。
- 排除：`id/version`。
- `includeHistory=true` 时附加 `history[]`（≤10）：`standardName`、`feeType`、`oldUnitPrice`、`newUnitPrice`、`effectiveFrom`、`createdAt`。只返回已生效的代际历史，不返回 PENDING/REJECTED 申请状态、`approvalId/decidedBy` 或审批人；待审批的调价请用 `ops.approval.query`。
- 来源：复用 `listChargeStandards` 与 `listHistory(standardId)`，不写新 SQL；只对返回的前 10 个标准取最近一条历史，超出部分以 `historyTruncated` 标记。

## 3. 防越权与架构

- 新增 Modulith 端口 `billing.api.StaffBillingQueryPort`（显式 `roles, operatorId`），由应用服务实现；端口内再次校验 `ROLE-001/003` 且 `operatorId` 必须等于当前 `TenantContext.operatorId()`。
- 工具层做字段白名单投影；分页固定 `offset=0, limit=20`；账期跨度与枚举由 Java `closedSchema` + Runtime schema 双重校验。
- 账期只有一个边界时返回 422，避免无界扫描；两端都存在时要求 `start <= end` 且跨度 ≤31 天。
- 不新增跨域读取：只读 billing 自身表；RLS 继续生效。
- 写动作 ID（开票/收款/退款/冲减/调价/停用/导入）永不注册。

## 4. Lockstep 变更清单

1. `config/staff_tool_catalog.json`：`version` 升 `staff-query-tools-v5`（T10 同批交付则最终 v6），新增三个工具；工具总数 11（最终 13），上限 16。
2. `StaffToolCatalog.java`：`KNOWN`、`closedSchema`（三工具）、版本与 digest；新增 `V4_DIGEST`（v4 当前摘要），T10 再补 `V5_DIGEST`。
3. 新端口与实现；控制器三分支与白名单投影；`automaticTitle` 标题。
4. Runtime：`_TOOL_PATHS`、`_File.version`、`tools` 上限、`facts.py`/`demo.py`/`prompt.py`。
5. 前端 `toolLabel`/示例（按 T07 机制自动过滤）。
6. OpenAPI 三路径 + Client；文档传播。

## 5. 验收标准

正向：
1. ROLE-003 问"2026-11 有哪些未缴的物业费账单"→ `fin.bills.query`，返回 ≤20 条白名单字段，无业主/房号。
2. ROLE-003 问"当前欠费 30 天以上的有多少"→ `fin.arrears.query`，返回阶段计数与摘要；不返回恒为 null 的催缴/争议状态。
3. ROLE-001 问"现行物业费标准是多少"→ `fin.charge_standard.query`，返回单价与生效区间；问"调整过吗"时 `includeHistory=true` 返回已生效代际历史。
4. 账期跨度超 31 天、单边界、非法枚举 → 422/`REJECTED`，零读取。

负向：
5. ROLE-002 提议三工具 → `TOOL_DENIED`。
6. 参数提交 `tenantId/actorId/unitId/ownerName/keyword` → 422/`REJECTED`。
7. 提议收款/冲减/调价/停用写动作 → Runtime `REJECTED`，无网络调用。
8. 返回体不含 `ownerName/unitName/unitId/reference/note/operatorName/approvalId/decidedBy`。

兼容与评测：
9. 真实 PostgreSQL：同筛选下工具 total 与 `/bills`、`/billing/arrears`、`/charge-standards` 页面计数一致（分页截断另行标注）。
10. 目录 digest 与历史抽屉兼容同 P2 口径；v4 历史摘要保留。
11. 固定 eval：账单/欠费/标准各 ≥3 条（正向、零结果、越权）。

## 6. 实施顺序

1. M1 Java 端口/目录/控制器/白名单 + 真实库等价测试。
2. M2 Runtime 目录/事实/提示词 + Python 测试与 eval。
3. M3 前端标签/示例 + 契约与文档。
4. M4 完整门禁、独立 Review、目标环境验收。

## 7. 已决事项

| # | 决策 | 结论 |
|---|---|---|
| D1 | 是否支持按 `billNo` 查单笔账单详情 | Phase 1 不支持（无 findByNo）；Phase 2 再评估新增只读查询 |
| D2 | 账单列表是否允许 `unitId` 筛选 | 不允许（房号可定位住户）；只允许费种/状态/账期 |
| D3 | 收费标准是否同工具返回调价历史 | `includeHistory` 显式开启；仅返回已生效代际历史，避免把审批状态混入财务事实 |
| D4 | 工具是否同时开放 ROLE-001 | 是，与页面权限一致 |
| D5 | 欠费是否返回 `collectionStatus/disputeStatus` | 不返回：现有服务恒为 null，避免模型把 null 当业务状态 |
| D6 | 目录版本 | T08 已占 v4；T09 用 v5，T10 同批则 v6，工具上限 16 |

## 8. 风险

- 即使去掉姓名/房号，`billNo` + 账期 + 金额在小范围内仍可能被推断到户；通过 ≤20 条、按角色限权与不返回 `unitId` 控制。
- 收费标准与调价历史涉及财务口径，答案必须基于成功观察，禁止模型心算或补全。
- `includeHistory` 对前 10 个标准逐个调用既有历史服务（存在性/计数/列表查询），最多约 30 次只读查询；在 6 秒语句超时内可接受，超出的标准与历史明确标记截断。
- 与 T10 同批交付时目录最终为 v6；v5 只作为中间态，若未单独部署则不保留 V5 历史摘要。T10 若单独发布，必须在 `readableDigests()` 补 `V5_DIGEST`。

## 9. 授权与就绪记录

- **执行档位**：Level C（财务数据、角色权限、跨语言目录契约、历史可见性）。
- **实施授权**：2026-11-25 负责人以「P3/P4（T09 财务明细、T10 看板/知识库）」明确本轮范围，覆盖本 Spec。
- **Coding Readiness**：工具角色矩阵（001/003）、端口角色与 operatorId 复核、白名单字段、账期边界、无写动作、目录版本与 digest 兼容均已明确；无 Blocking。
- **Review**：Level C 独立 Review 最终差量 **PASS（Blocking 0 / Major 0）**；首轮及差量发现的 Major/Minor 已按代码落点修复，详见审查记录。

独立审查记录见 [implementation-review](../../reviews/P017-T09-T10/implementation-review.md)。

## 10. 实施记录（2026-11-25）

- **目录**：T09 中间态 `staff-query-tools-v5`（11 个工具），T10 同批最终 `staff-query-tools-v6`（13 个工具，Runtime 上限 16）；`StaffToolCatalog` 保留 `V5_DIGEST`/`V4_DIGEST` 及更早摘要。
- **Java**：新增 `billing.api.StaffBillingQueryPort` 与 `StaffBillingQueryPortImpl`，端口复核 `roles`、`operatorId == TenantContext.operatorId()`、账期成对且 ≤31 天；控制器新增三个分支与白名单投影（账单 ≤20、欠费 ≤20、标准 ≤20、历史 ≤10），`FinanceChatService.automaticTitle` 增补标题。
- **Runtime**：`VERSION`/`catalog.py` 升 v6，`_TOOL_PATHS` 增 5 个工具，`Property` 支持 boolean；`facts.py`/`demo.py`/`prompt.py` 增补账单、欠费、标准、看板、知识口径与查询词；新增 `test_query_loop_p3_p4.py` 与 `test_p3_p4_eval.py`。
- **前端与契约**：能力标签、说明、示例卡与工具步骤标签增补；OpenAPI 五条内部路径 + Client 再生成；PRD/Domain/System/Product/Agent/Quality/Traceability/CURRENT/CHANGELOG 已传播。
- **独立 Review 修复（2026-11-25）**：
  - **Major**：`StaffBillingQueryPortImpl` 注入 `InternalAccountQueryService`，端口入口除 roles/operatorId 外再用 `findActiveRolesInScope` 复核当前仍持有 ROLE-001/003，补齐“目录/端口/读服务三层”口径。
  - **Minor**：Runtime `Property.accepts` 拒绝纯空白字符串，与 Java `valid()` 对齐；`historyTruncated` 进入 facts；T09 风险段把历史查询次数修正为“最多约 30 次只读查询”；eval 的 ROLE_DENIED 分支实际跑图并断言 `REJECTED`/零调用，知识零结果断言“0 条”。
- **验证**：Java `StaffToolCatalogTest` 3/3、`StaffFinanceToolControllerTest` 25/25、`StaffToolEquivalenceGoldenTest` 3/3；`FinanceChatIntegrationTest` 全类 61/61（新增真实库 /bills、/billing/arrears、/charge-standards 等价与白名单断言）；Python 全量通过（3 项既有隔离库跳过），P3/P4 定向 31/31；Web `staffChatCapabilities.spec.ts` 7/7；`check:openapi` 通过（64 条既有 warning）；Client 再生成。
- **未执行**：Playwright（负责人此前指示本地跳过）、完整 `npm run verify`/`verify:security`、负责人目标环境验收。
