---
title: P017-T06 工作对话审计异常处置只读查询设计
status: Archived
version: 0.1.1
owner: 项目负责人
reviewers:
  - 独立审查（2026-11-25）：未参与实现的 ZCode 子智能体；负责人目标环境验收待项目负责人
created_at: 2026-11-24
last_updated: 2026-11-27
plan_id: P017-T06
governing_document: docs/PLANS.md
related_documents:
  - docs/plans/completed/P017-T05-ops-readonly-query-spec.md
  - docs/02-v1-prd.md
  - docs/03-product-design.md
  - docs/04-domain-model.md
  - docs/05-system-design.md
  - docs/06-api-contract.yaml
  - docs/07-ai-agent-spec.md
  - docs/08-quality-spec.md
  - docs/traceability-matrix.md
---> **归档记录（2026-11-27）**：本计划对应交付已完成，经负责人确认收口并归档；最终状态、验证证据与遗留项以 [docs/CURRENT.md](../../CURRENT.md)、关联 `docs/reviews/` 材料和 Git 历史为准，不再作为活跃计划维护。



# P017-T06 工作对话审计异常处置只读查询设计

本文件为 Active 实施依据。2026-11-24 负责人确认 B1–B4 决策并授权实施（见第 8 节）。范围是在 P017-T05 已交付的运营只读工具基础上，新增 `ops.audit_exception.query`（仅 ROLE-001），让经理在工作对话中查询审计异常处置队列概况；不注册任何处置写动作。

## 0. 结论摘要

1. **新增 1 个 L1 只读工具 `ops.audit_exception.query`（仅 ROLE-001）**：默认查待处置队列（`OPEN` + `IN_PROGRESS`），支持按 `status` 与归属 `assignment`（`all|mine|unassigned`）筛选。
2. **写动作永不注册**：建案、认领、转派、关闭、重开只能由人在 `/admin/audit-exceptions` 页完成。
3. **B1=A：工具排除源事件为 SECURITY 域的异常件**，与 T05 D2 的出站口径一致；工具 `total` 因此不等于页面全量计数，工具描述与答案口径必须如实说明"不含安全域异常件"。
4. **可见性白名单子集**：页面支持按任意 ROLE-001 处理人筛选，工具只提供 `all/mine/unassigned`；这是有意的子集，不宣称与页面完全等价。
5. **D8 模式复用**：`operations.api.StaffAuditExceptionQueryPort` 显式接收 `(roles, operatorId)`，复用既有仓储 SQL 与 FORCE RLS，HTTP 页面路径语义不变。
6. **目录升级 `staff-query-tools-v3`**，`readableDigests()` 同时兼容 v1 与 v2 历史抽屉；旧目录会话继续 fail-closed 禁止追问。同批 T08 已继续升级至 `staff-query-tools-v4`；当前组合状态以 v4 为准，T06 的 v3 为其阶段版本，历史抽屉继续兼容 v1/v2/v3。

## 1. 已核实事实（2026-11-24）

- `GET /api/v1/audit-exception-cases` 参数为 `status`、`assigneeActorId`、`unassigned`、`offset`、`limit`；缺省状态为 `OPEN` + `IN_PROGRESS`；非法 `status` 返回 422。
- `AuditExceptionCaseServiceImpl.list()` 仅允许 ROLE-001，角色来自 `SecurityContextHolder`；工具端点经 HMAC 服务认证无员工会话，必须显式传参（D8）。
- `audit_exception_case` 已在 V29 开启 `ENABLE/FORCE ROW LEVEL SECURITY`，按 `(tenant_id, community_id)` 隔离；源事件、创建者、处理人、关闭者均有同域复合外键。
- `AuditExceptionCaseMapper.selectPage` 联表 `audit_event` 带出 `occurredAt/businessDomain/action/result`，按 `updated_at DESC, id DESC` 排序；`countPage` 当前**不联表**，排除 SECURITY 时需补 join。
- `list()` 的列表投影 `AuditExceptionCaseListItem` **不包含** `resolution`；工具端口直接从实体映射，可返回 `resolution`，不需要修改页面 DTO。
- `createFromEvent` 对源事件业务域**无限制**，因此 SECURITY 源事件的异常件真实存在（B1 有实际约束对象）。
- Runtime `_RESERVED` 禁 `scope/actorid/role/tenantid/...`，参数名 `assignment` 安全。
- 当前目录 `staff-query-tools-v2` 摘要为 `fc40d6174e9ab7ca31595006c44cf3bcfa2c7477e06639b352c0bdf86a9357ad`；v1 摘要 `2e9a862f…d59`。
- 通用兜底缺陷已确认：含追问词（如"再看看工单"）的超范围问题在 0 工具步骤收到模型 `FINAL` 时，`non_query_guidance` 返回 `None`，最终落 `INVALID_MODEL_OUTPUT`（B4）。

## 2. 目标与非目标

**目标**
1. ROLE-001 可查待处置、未认领、我负责、已关闭的异常件概况，字段经服务端白名单脱敏。
2. 工具权限与页面一致（仅 ROLE-001），返回数据是页面可见数据的白名单子集，排除 SECURITY 源事件。
3. 目录、Java 执行、Runtime 校验与事实模板、OpenAPI/Client、前端标签与文档原子同步。

**非目标**
- 不注册建案/认领/转派/关闭/重开等写动作。
- 不按其他员工身份筛选（仅 `all/mine/unassigned`）。
- 不返回人员 UUID/姓名、`reason`、`closedAt`、`version`、源事件 `context`/payload。
- 不扩大对话准入（ROLE-003 无本工具权限）；不扩展历史摘要外发白名单。

## 3. 工具契约：`ops.audit_exception.query`

### 3.1 基本属性
- 角色：仅 `ROLE-001`；`MAX_ROWS = 20`；返回 `total` 与 `truncated`。
- 入参（closed schema，全部可选）：`status` 枚举 `OPEN|IN_PROGRESS|CLOSED`；`assignment` 枚举 `all|mine|unassigned`（缺省 `all`）。
- `status` 缺省映射既有 `resolveStatuses`（`OPEN` + `IN_PROGRESS`）。

### 3.2 返回白名单
- 顶层：`filters`（`status`、`assignment`）、`total`、`items[]`、`truncated`。
- 单条：`caseId`、`status`、`assigneeState`（`UNASSIGNED|MINE|OTHER`）、`sourceOccurredAt`、`sourceBusinessDomain`、`sourceAction`、`sourceResult`、`resolution`（仅 CLOSED 非空）、`createdAt`、`updatedAt`。
- 排除：`assigneeActorId`、`createdByActorId`、`closedByActorId`、`sourceAuditEventId`、`reason`、`closedAt`、`version`、源事件 payload。

### 3.3 提示词与事实
- 目录描述写明只读、默认待处置、`assignment` 语义、不含处理人身份与关闭原因、写动作只能到异常处置页、不得把小计说成全量、**不含 SECURITY 源事件**。
- Runtime：`NAMES` 与 `observed_facts` 增补；`demo.py` 的 `_OPS_QUERY` 与能力标签增补；`prompt.py` 业务范围补"审计异常处置"。
- B4：0 工具步骤且模型返回 `FINAL` 时，落回确定性能力引导，不再报 `INVALID_MODEL_OUTPUT`。

## 4. 防越权不变量

复用 T05 I1–I10，不新建旁路：Runtime 角色过滤与 `_RESERVED` → Java `catalog.validate` → `authorize/recheck` → 端口显式 `(roles, operatorId)` → FORCE RLS。补充：
- I11：工具只能看到非 SECURITY 源事件的异常件；`assignment` 只接受三值枚举。
- I12：`assigneeState` 在 Java 层派生，任何人员 UUID/姓名不出工具边界。
- I13：写 ID（`ops.audit_exception.claim/close/reassign/reopen`）在 Runtime 即 `REJECTED`，零网络调用。

## 5. Lockstep 原子变更清单

1. `config/staff_tool_catalog.json`：`version` 升 `staff-query-tools-v3`，新增工具条目。
2. `StaffToolCatalog.java`：`AUDIT_EXCEPTION` 常量与 `KNOWN`；`closedSchema` 分支；版本校验与 `version()` 升 v3；新增 `V2_DIGEST`，`readableDigests()` 返回 `[当前, V2, V1]`。
3. `operations.api.StaffAuditExceptionQueryPort` + `AuditExceptionCaseServiceImpl`：端口与显式 `(roles, operatorId)` 实现，强制 ROLE-001，排除 SECURITY；仓储/Mapper 增加 `excludeSecurity` 条件（`countPage` 补 join）。
4. `StaffFinanceToolController.java`：注入端口，`switch` 新增分支与白名单投影（含 `assigneeState`）。
5. `FinanceChatService.java`：`automaticTitle` 增"审计异常处置查询"。
6. Runtime `contracts.py`（`VERSION` v3）、`catalog.py`（`_TOOL_PATHS`、`Literal` v3、`tools` 上限 6）。
7. Runtime `facts.py`/`demo.py`/`prompt.py`；B4 `nodes.py` 兜底。
8. `StaffFinanceChatPage.vue`：`toolLabel`、`capabilityTags`、`examples`。
9. `docs/06-api-contract.yaml` 新增 `/internal/agent-tools/staff-query/ops.audit_exception.query`，重新生成 Client。
10. 文档传播：PRD、Product Design、Domain Model、System Design、AI Agent Spec、Quality Spec、Traceability、CURRENT、00-index。

## 6. 验收标准

正向：
1. ROLE-001 问"当前有哪些未处理的审计异常"→ 轮次 `SUCCEEDED`，默认待处置队列，仅白名单字段。
2. "有哪些未认领的异常处置"→ `assignment=unassigned`，结果与页面 `unassigned=true` 在排除 SECURITY 后一致。
3. "我负责的异常处置进展"→ `assignment=mine`，仅本人负责，`assigneeState=MINE`。
4. "已关闭的异常处置"→ `status=CLOSED`，含 `resolution` 枚举，零结果如实说明。

负向：
5. ROLE-003 提议本工具 → `TOOL_DENIED`，零读取。
6. 非法参数（`tenantId`/`actorId`/`scope`/`assigneeActorId`/非法枚举）→ 422/`REJECTED`。
7. 写动作 ID → Runtime `REJECTED`，无网络调用。
8. 中途撤权 → `ACCESS_CHANGED`；跨租户/跨小区 → RLS 空结果。
9. 返回体断言不含人员 UUID/姓名、`reason`、`version`、源事件 payload。

等价与兼容：
10. 真实 PostgreSQL：ROLE-001 工具 `total` = 页面同筛选 `total` − SECURITY 源事件数；白名单字段严格一致。
11. 目录 digest Java/Runtime 一致；v1/v2 历史抽屉可回看，旧目录会话追问 403/404 fail-closed。
12. 固定 eval 新增 ≥4 条（待处置/未认领/我负责/写动作拒绝）。
13. B4 回归：含追问词的非业务问题不再返回 `INVALID_MODEL_OUTPUT`。

## 7. 实施顺序

- **M1 Java**：目录 v3、端口、Service/Mapper、控制器、标题 + 定向单测/真实库集成等价。
- **M2 Runtime 与前端**：contracts/catalog/facts/demo/prompt/nodes、Vue + Python 测试与 eval。
- **M3 契约与文档**：OpenAPI、Client、权威文档传播、CURRENT/00-index。
- **M4 门禁**：定向与集成复跑；完整 `npm run verify`、`verify:security`、Playwright 与 Level C 独立 Review 按合并前门禁执行。

## 8. 负责人决策记录（2026-11-24 已确认）

| # | 决策 | 结论 |
|---|---|---|
| B1 | 源事件为 SECURITY 的异常件是否可经对话返回 | 排除（与 T05 D2 一致）；工具口径明确"不含安全域异常件"，计数不等价在验收中显式扣减 |
| B2 | 白名单是否含 `caseId` 与 `resolution` | 保留两者；`caseId` 同 `approvalRequestId` 模式，`resolution` 仅 CLOSED 枚举；端口直接从实体映射，不改页面 DTO |
| B3 | 目录版本策略 | 升 `staff-query-tools-v3`；`readableDigests()` 兼容 v1/v2；T05 先并入主线后再合并本计划 |
| B4 | 是否顺带修复追问词超范围兜底 | 本单修复：0 工具步骤且 `FINAL` 时落确定性引导，补回归用例 |

## 9. 就绪与授权

- Coding Readiness：Ready（2026-11-24，代码事实已核实）。
- 实施授权：负责人 2026-11-24 明确"按照建议落实 spec 并实施"。
- Level C 独立代码 Review：2026-11-25 完成，首轮 **PASS（Blocking 0 / Major 1 / Minor 5）**，修复后差量复核 **PASS**（新增 1 项 Minor 登记）；Major 与首轮 Minor 已修复并复验，详见 [implementation-review](../../reviews/P017-T06/implementation-review.md) 与 §10。
- 完整验证：Web/小程序/OpenAPI/Python 与 Java 定向/集成已执行；Java 全量 1422 项中 2 个迁移计数断言已随 V48 修正并复跑通过，1 个解析进程 Windows 清理由本次复跑确认可过（flaky），MinIO 专用测试镜像未构建（本机无 Go），见 §10。Playwright 按负责人指示本地跳过；`verify:security` 已通过（osv-scanner 2.5.0 / gitleaks 8.30.1，541 个提交，无未接受漏洞、无泄漏）。
- 负责人目标环境手工验收仍未执行；未完成前不宣称交付。

## 10. 实施与验证记录（2026-11-25）

**实施**：新增 `ops.audit_exception.query`（仅 ROLE-001）、`StaffAuditExceptionQueryPort`、Mapper `excludeSecurity`、目录 v3（同批 T08 继续升 v4）、Runtime facts/demo/prompt、OpenAPI 与 Client、Vue 能力文案；默认 `OPEN+IN_PROGRESS`，支持 `assignment=all|mine|unassigned`，白名单排除人员身份、关闭原因、版本与 SECURITY 源事件。

**独立审查处置**：

- **Major**：`facts.py` 的 canonical 答案原先只发布“本次筛选共 N 条”，模型答案被 `verified_answer` 替换后丢失“不含安全域异常件”口径。已在异常处置 header 固定追加该说明，并在固定 eval 中断言最终 `run.answer` 包含该文本。
- **Minor（已修）**：`assignment=mine` 且 `operatorId=null` 时由端口以 `INVALID_TOOL_ARGUMENT`/422 fail-closed 拒绝，避免退化为 `all`；控制器测试断言 `mine` 将 actor 透传给端口；真实 PostgreSQL 集成测试新增本人负责、他人负责、未认领与 SECURITY 四类案件的 `total/items` 等价断言；eval 支持按用例 `writeTool` 覆盖 `ops.audit_exception.claim/close/reassign/reopen` 四个写 ID；`AUDIT_EXCEPTION` 纳入 `conversationMode=True`；文档注明 v3 已被同批 T08 的 v4 取代。
- **登记未修**：T06 专用“跨租户/跨小区 + 中途撤权”真实库用例仍依赖既有 `LoopToolAuthority`/RLS 通用机制，未单独补测；不影响当前结论。

**验证结果**：

| 检查 | 结果 |
|---|---|
| Java 定向（控制器/迁移/集成/解析进程） | 91/91 PASS（`FinanceChatIntegrationTest` 59/59、`StaffFinanceToolControllerTest` 19/19、两个迁移类 9/9、`DocumentImportParserProcessTest` 4/4） |
| Python 定向（eval/graph/异常处置） | 175/175 PASS；`ruff`、`mypy src` 通过 |
| Web | 403/403；`typecheck:web`、`lint:web`、`vite build` 通过 |
| 小程序 | 38 通过 / 4 跳过；类型检查与构建通过 |
| OpenAPI / Client | 校验通过（64 条既有 warning）；生成前后 SHA-256 一致 |
| Java 全量 | 1422 项，5 跳过；两个迁移计数失败已修正并复跑通过，解析进程失败复跑通过，MinIO 因专用测试镜像未构建报错（环境前提，未修复） |
| Python 全量 | 828 通过 / 3 跳过；ruff、mypy 通过 |
| Playwright | 按负责人指示本地跳过 |
| `verify:security` | 通过：osv-scanner 2.5.0（无未接受漏洞）、gitleaks 8.30.1（541 commits，无泄漏） |

**门禁状态**：代码、定向/集成测试与安全扫描已绿；Java 全量仅剩 MinIO 环境前提与已复跑通过的 flaky；完整门禁待构建 MinIO 专用测试镜像后在 CI/目标环境复跑。负责人目标环境验收（正向/我负责/未认领/SECURITY 排除/写动作拒绝）待执行。
