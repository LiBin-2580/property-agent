---
title: P017-T07 工作对话角色感知与权限说明（P1）
status: Archived
version: 1.0.2
owner: 项目负责人
reviewers:
  - 待指定（Level B，Planner 自检，无独立 Review 门槛）
created_at: 2026-11-25
last_updated: 2026-11-27
plan_id: P017-T07
governing_document: docs/PLANS.md
related_documents:
  - docs/plans/completed/P017-T05-ops-readonly-query-spec.md
  - docs/plans/completed/P017-T06-audit-exception-readonly-spec.md
  - docs/03-product-design.md
  - docs/06-api-contract.yaml
  - docs/08-quality-spec.md
---> **归档记录（2026-11-27）**：本计划对应交付已完成，经负责人确认收口并归档；最终状态、验证证据与遗留项以 [docs/CURRENT.md](../../CURRENT.md)、关联 `docs/reviews/` 材料和 Git 历史为准，不再作为活跃计划维护。



# P017-T07 工作对话角色感知与权限说明（P1）

本文件已转为 Active。P1 对应"角色 × AI 能力"盘点中的第 1 优先级：修正前端角色感知与 ROLE-002 半准入体验，不改任何工具权限。Review、就绪与授权记录见第 9 节。

## 0. 背景与已核实事实

- 工作对话页面 `apps/web/src/admin/agent/StaffFinanceChatPage.vue` 的 `examples`（第 24 行）与 `capabilityTags`（第 33 行）为静态数组，不按角色过滤；能力说明段落（第 212 行）同样静态。
- 目录 v3 的 6 个工具角色：未缴/收款汇总/催缴任务/审批概况 = ROLE-001+003；审计概况/审计异常处置 = 仅 ROLE-001。
- ROLE-003 能进入页面且 `canStartLoop=true`，因此会看到"审计概况""异常处置"示例卡与能力标签，点击后被拒（TOOL_DENIED/无工具）。
- ROLE-002 的菜单、路由、API 均放行（`SecurityConfig` finance-chat 001/002/003；route meta 001/002/003），但目录无 ROLE-002 工具：`context.canStartLoop=false`，页面只显示"当前角色暂无可用查询工具"（第 202–204 行），没有权限说明，也没有指向其可用的"待派工单与候选查询"。
- `GET /api/v1/staff-assistant/finance-chat/context` 已返回 `canStartLoop/catalogAvailable` 等布尔，但不返回"当前角色具体可用哪些工具"。
- ROLE-004 无菜单、无路由、无 API、Runtime `Role` 字面量不含 004，本 Spec 不改变该现状。

## 1. 目标与非目标

**目标**
1. 页面示例卡、能力标签与能力说明只展示当前角色真实可用的工具；不再出现点了必被拒的入口。
2. ROLE-002 看到明确的权限说明与可用的 AI 功能入口（待派工单与候选查询），而不是无解释的空状态。
3. 角色或工具目录变化后页面自动跟随，不在前端维护第二份角色×工具矩阵。

**非目标**
- 不新增/删除任何工具，不改变工具角色矩阵。
- 不放开 ROLE-002/004 的工具权限（由 P2/P4 单独决策）。
- 不改动 `context` 的既有字段语义。

## 2. 方案

### 2.1 后端提供单一事实来源（推荐）

在 `FinanceChatService.Context` 增加只读字段：

```java
List<String> availableTools
```

- 取值：`loopEnabled && catalog.available() && firstRole != null ? catalog.toolIds(firstRole) : List.of()`。未开通查询、目录不可用或角色无工具时均为空数组，与 `canStartLoop` 保持等价。
- 只返回工具 ID（如 `fin.bills.unpaid_query`），不返回参数 schema、描述或任何业务数据。
- 与现有 `roleScopeRevision` 同源；角色变化后 revision 变化，前端重新拉取 context 即可。
- `canStartLoop` 保持现有语义（`!availableTools.isEmpty()` 等价可断言）。

### 2.2 前端按可用工具渲染

- 将 `examples` 从"展示项"改为"工具 ID + 展示项"的结构，渲染前按 `availableTools` 过滤。
- `capabilityTags` 由可用工具派生：未缴→"未缴账单"、收款汇总→"收款汇总"、催缴任务→"催缴任务"、审计→"审计概况"、审批→"审批概况"、异常处置→"异常处置"。
- 能力说明段落改为按可用工具拼接；无工具时整段不渲染。
- 新增兜底：未知工具 ID 不渲染（向前兼容未来新增工具，避免前端先崩）。

### 2.3 ROLE-002 状态卡

当 `canStartLoop=false` 且 `availableTools` 为空时：

- 若账号持有 ROLE-002（且没有其他角色的有效工具），文案改为："当前角色暂未开通工作对话查询工具。客服可使用「待派工单与候选查询」完成派单辅助。"
- 提供按钮/链接跳转 `/admin/staff-assistant/dispatch-advice`（该页 ROLE-001/002 可进）。
- 不显示输入框、示例卡与能力标签。
- 多角色账号以 `availableTools` 为准：只要 `firstRole()` 选中了任一有工具的角色，就展示该角色的工具，不显示权限说明卡。前端不按账号主角色硬编码。

### 2.4 无工具但目录可用

保留现有"当前角色暂无可用查询工具"作为 `availableTools` 为空、且账号不具备 ROLE-002 时的兜底；持有 ROLE-002 的账号命中 2.3 的专用说明。

## 3. 契约与变更点

1. `FinanceChatService.Context` 增加 `availableTools`；`GET /finance-chat/context` 响应同步。
2. `docs/06-api-contract.yaml` 的 `StaffFinanceChatContext` 增加 `availableTools: string[]`（枚举工具 ID，`maxItems: 6`），重新生成 Client。
3. 前端 `StaffFinanceChatPage.vue` 与（若拆分）`useFinanceChat` 状态增加 `availableTools`。
4. 不改 OpenAPI 鉴权、不改工具端点、不改 Runtime。

## 4. 验收标准

1. ROLE-001：看到 6 个能力标签与对应示例（含审计、审批、异常处置），点击均能进入合法查询。
2. ROLE-003：只看到未缴、收款汇总、催缴任务、审批概况 4 项；不出现审计/异常处置卡片或标签；能力说明不含这两项。
3. ROLE-002：进入页面看到权限说明卡与"待派工单与候选查询"入口；无输入框、无示例卡；点击入口进入 dispatch-advice 页面。
4. ROLE-004：菜单与路由维持不可见；直接访问仍按现有规则拒绝。
5. 目录不可用（`catalogAvailable=false`）时维持现有故障提示，不误判为角色无权限。
6. 多角色账号：`availableTools` 与查询实际生效的 `firstRole()` 工具集一致（当前为单一角色有效集，不引入跨角色并集）；不会出现"有工具却显示权限说明"或"显示工具但实际被拒"。

## 5. 测试与门禁

- Java：`FinanceChatService` context 单测/集成测试断言 ROLE-001=6、ROLE-003=4、ROLE-002=0、catalog unavailable=0；断言 `availableTools` 不包含目录外 ID。
- Web：新增/扩展组件测试，断言三种角色渲染的标签集合与 ROLE-002 状态卡；断言未知工具 ID 不渲染。
- Playwright：按角色 mock `/context`，断言 ROLE-002 状态卡与跳转、ROLE-003 仅 4 项。
- OpenAPI/Client 同步与 `typecheck:web`。

## 6. 实施顺序

1. 后端字段与契约（含 Client 再生成）。
2. 前端过滤与状态卡。
3. 单测/组件测试/Playwright。
4. 文档传播：Product Design 能力说明、Quality 验收、CURRENT/00-index（按实施授权）。

## 7. 已决事项

| # | 决策 | 结论 |
|---|---|---|
| D1 | 可用工具列表由后端 `context` 提供，还是前端维护角色映射 | 后端提供（单一事实来源，避免与目录漂移）。 |
| D2 | ROLE-002 状态卡的目标入口 | 跳转 `/admin/staff-assistant/dispatch-advice`（现有 001/002 可用）。 |
| D3 | 多角色账号是否展示并集 | 不引入并集。`availableTools` 取 `firstRole()` 的有效工具集，与 Runtime 实际允许的工具一致；跨角色并集涉及查询权限模型，留待 P2（ROLE-002 工具）单独决策。 |

## 8. 风险

- 新增字段为只读、无业务数据，泄露风险低；仍需避免返回工具描述或参数。
- `roleScopeRevision` 变化时前端需重新拉取 context，沿用现有会话核验逻辑。
- 前端过滤依赖工具 ID 稳定；新增工具时需同步前端映射，未知 ID 静默不渲染。

## 9. Review、就绪与授权记录

- **执行档位**：Level B（常规功能）。仅新增只读 context 字段与前端条件渲染；不改认证/授权、不新增工具、不改角色矩阵、无 Migration、无状态机或资金语义变更。
- **实施授权**：2026-11-25 负责人指示"从 P1 开始"，覆盖 P017-T07 范围；Spec 由 Draft 转 Active。用户请求不自动扩展到 P2/P3/P4。
- **Coding Readiness 自查（2026-11-25）**：
  - 工具角色矩阵以目录 v3 与 `StaffToolCatalog` 为唯一事实来源，本项不新增业务规则，只把既有权限事实透出到 UI。
  - 前端不维护第二份角色矩阵；UI 可展示集合必须等于后端 `firstRole()` 的有效工具集。
  - `availableTools` 只含工具 ID，不含描述、参数、业务数据或人员信息；目录不可用时为空数组。
  - 验收覆盖 ROLE-001/002/003、目录不可用、未知工具 ID 与多角色账号；ROLE-004 维持不可见。
  - 结论：无 Blocking，Coding Ready。
- **设计修正**：原 D3 的"并集"表述与 `LoopToolAuthority.firstRole()` 的单角色选择不一致，已改为"与 `firstRole()` 有效工具集一致"，避免 UI 承诺 Runtime 不会放行的工具。
- **Review**：Level B 不要求独立 Spec Review 或独立代码 Review；实施后由 Planner 复核 diff、定向测试与 UI 行为。

## 10. 实施记录（2026-11-25）

**已实施**

1. Java：`StaffToolCatalog` 增加 `toolIds(role)`（目录顺序、只读）；`FinanceChatService.Context` 增加 `availableTools`，仅当 `loopEnabled && catalog.available() && firstRole != null` 时返回该角色工具 ID，否则空数组；`canStartLoop` 语义不变。
2. 契约：`StaffFinanceChatContext` 增加 `availableTools`（枚举 6 个工具 ID、`maxItems: 6`、`uniqueItems: true`）；`info.version`/`x-doc.version` 同步至 1.1.87；Client 再生成且连续两次生成哈希一致。
3. Web：新增 `staffChatCapabilities.ts`（示例卡、能力标签、说明段落、客服兜底判断）；页面按 `availableTools` 渲染，能力说明为空时不渲染；ROLE-002 状态卡使用 `RouterLink` 跳转 `/admin/staff-assistant/dispatch-advice`；`useStaffFinanceChat` 维护并复位 `availableTools`，缺字段时按空数组降级。
4. 测试：`StaffToolCatalogTest` 断言 ROLE-001 六项、ROLE-003 四项、ROLE-002 空；`FinanceChatIntegrationTest#contextReportsOnlyTheEffectiveRolesChatTools` 在真实 PostgreSQL 下断言三角色；Web `staffChatCapabilities.spec.ts` 覆盖过滤、未知 ID 与客服兜底；Playwright 增补财务四项与客服状态卡/跳转用例。

**验证结果**

- Java：`StaffToolCatalogTest` 3/3 通过；`FinanceChatIntegrationTest#contextReportsOnlyTheEffectiveRolesChatTools` 与遗留范围空工具断言 2/2 通过；`mvnw -DskipTests compile` 退出码 0。
- Web：`vitest` 新增用例 5/5 通过；`typecheck:web` 通过；`lint:web` 0 error（20 条既有 warning 均在不相关文件）。
- 契约：`check:openapi` 通过（64 条既有 warning，无新增 error）。
- 完整本地门禁（2026-11-25）：Web `test:web` 403/403、`typecheck:web`、`lint:web`、`vite build` 均通过；小程序 38 通过/4 跳过；OpenAPI 校验通过；Client 生成前后 SHA-256 一致。`check:client` 因工作树已有未提交生成变更按设计返回非零，不是契约漂移。
- `verify:security` 通过（osv-scanner 2.5.0 / gitleaks 8.30.1；无未接受漏洞、无泄漏）。未执行：Playwright（负责人指示本地跳过，用例已保留待 CI/目标环境执行）；负责人视觉验收。

**文档传播**：`03-product-design.md`（角色可见能力与客服兜底）、`08-quality-spec.md`（T07 验收）、`00-index.md`、`CURRENT.md`；无 PRD/领域模型/Migration 变化，Traceability 不新增映射。

**P017-T08 后续（2026-11-25）**：P2 目录 v4 上线后 ROLE-002 正常拥有工单与会话工具，本 Spec 的"当前角色暂未开通工作对话查询工具"权限说明卡仅作为目录未升级或未开通查询时的兜底；`availableTools` 语义随 T08 改为角色并集。
