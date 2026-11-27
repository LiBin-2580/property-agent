# P017-T06 审计异常处置只读查询实施与独立 Review

日期：2026-11-25。范围：`codex/p017-t041-chat-fix` 工作树中的 T06 变更（`ops.audit_exception.query`、`StaffAuditExceptionQueryPort`、Mapper `excludeSecurity`、目录 v3（同批 T08 升 v4）、Runtime facts/评估、真实库集成测试、OpenAPI/Client 与文档）。审查对象是真实代码、测试与关联调用路径，不以作者自述或“测试已通过”结论代替代码核对；T08 的同工作树变更仅在交互点核对。

**最终结论：PASS（Blocking 0 / Major 1 已关闭 / 首轮 Minor 5 全部处置 / 差量复核新增 Minor 1 项登记）。** 未发现越权、跨租户/跨小区读取、写路径可达或 SECURITY 源事件泄漏；首轮 Major（canonical 答案缺少“不含安全域异常件”口径）已修复并通过差量复核。Playwright 按负责人指示本地跳过，`verify:security` 已通过（osv-scanner 2.5.0 / gitleaks 8.30.1），负责人目标环境验收仍未执行。

## 审查方式与已执行证据

本审查由未参与实现的独立 ZCode 子智能体执行，实施者随后按结论修复并由同一审查者做只读差量复核。除逐文件核对 diff 外，复跑了受影响范围：

| 检查 | 命令 | 结果 |
|---|---|---|
| Runtime eval / graph / 异常处置 | `uv run pytest tests/test_ops_query_eval.py tests/test_query_loop_graph.py tests/test_query_loop_ops_exception.py -q` | 175 passed |
| Runtime 静态检查 | `uv run ruff check .`、`uv run mypy src` | 通过 |
| Java 定向（控制器/迁移/集成/解析进程） | `mvnw -Dtest='CollectionNotificationConversationMigrationTest,CollectionReminderBatchMigrationTest,StaffFinanceToolControllerTest,FinanceChatIntegrationTest,DocumentImportParserProcessTest' test` | 91/91 passed，BUILD SUCCESS |
| Java 全量（门禁上下文） | `mvnw verify` | 1422 项、5 跳过；两个迁移计数断言与解析进程失败已修复/复跑通过，MinIO 缺少专用测试镜像 |
| Web / 小程序 / 契约 | `npm run verify` 的前置步骤 | Web 403/403、小程序 38 通过/4 跳过、OpenAPI 通过、Client 生成前后 SHA-256 一致 |
| 安全扫描 | `npm run verify:security`（锁定版本工具） | 通过：osv-scanner 2.5.0 无未接受漏洞；gitleaks 8.30.1 扫描 541 个提交无泄漏 |

## 发现与处置

| 严重度 | 位置 | 问题与依据 | 处置 |
|---|---|---|---|
| **Major** | [facts.py:177](../../../agent-runtime/src/agents/staffassistant/queryloop/facts.py#L177) | T06 §0.3 要求答案口径如实说明“不含安全域异常件”，但 canonical facts 原先只有“本次筛选共 N 条”；`verified_answer` 替换模型答案后会丢失该口径 | **已关闭**：header 固定追加“（不含安全域异常件）”；固定 eval 断言最终 `run.answer` 含该文本 |
| Minor | [AuditExceptionCaseServiceImpl.java:148](../../../apps/server/src/main/java/com/propertyagent/server/operations/application/AuditExceptionCaseServiceImpl.java#L148) | `assignment=mine` 未校验 `operatorId != null`，未来调用方传 null 时会退化为 `all`（当前控制器保证非空，HTTP 不可达） | **已关闭**：改为 `INVALID_TOOL_ARGUMENT` / 422 fail-closed |
| Minor | [StaffFinanceToolControllerTest.java:439](../../../apps/server/src/test/java/com/propertyagent/server/agentbridge/queryloop/StaffFinanceToolControllerTest.java#L439)、[FinanceChatIntegrationTest.java:3327](../../../apps/server/src/test/java/com/propertyagent/server/agentbridge/financechat/FinanceChatIntegrationTest.java#L3327) | Java 层缺少 `assignment=mine/unassigned` 的真实过滤断言与 actor 透传断言 | **已关闭**：新增 mine actor 透传测试；真实库 seed 本人/他人/未认领/SECURITY 四类案件，断言 `total`、`items`、`assigneeState` 与 SECURITY 排除 |
| Minor | [test_ops_query_eval.py:99](../../../agent-runtime/tests/test_ops_query_eval.py#L99)、`staff-ops-query-v1.jsonl` | `WRITE_ACTION_REJECTED` 固定提议 `ops.approval.approve`，T06 声明的 `claim/close/reassign/reopen` 未被 eval 覆盖 | **已关闭**：按 `expected.writeTool` 选择工具；新增四个写 ID 的 REJECTED + 零调用参数化测试 |
| Minor | [test_ops_query_eval.py:192](../../../agent-runtime/tests/test_ops_query_eval.py#L192) | `AUDIT_EXCEPTION` 未纳入 `conversationMode=True`，未覆盖生产对话路径 | **已关闭**：纳入对话模式 |
| Minor | [P017-T06 Spec:35](../../plans/completed/P017-T06-audit-exception-readonly-spec.md#L35)、[00-index.md:84](../../00-index.md#L84) | 文档仍写目录 v3，未说明同批 T08 已升 v4 | **已关闭**：Spec/索引/CURRENT 注明 v3 为阶段版本、当前组合以 v4 为准 |
| Minor（登记） | `AuditExceptionCaseServiceImpl` | `operatorId=null` 分支没有独立的服务层单测；当前唯一调用方控制器保证非空，HTTP 不可达 | 登记，不阻塞；如后续新增调用方需补直接测试 |

## 不变量核对

- **SECURITY 排除**：`AuditExceptionCaseMapper` 的 `count` 与 `page` 共用 `excludeSecurity` 条件并 join `audit_event`；真实库断言工具 `total = 页面 total − SECURITY 数`，且 SECURITY `caseId` 不出现在 items。
- **assignment 语义**：`mine` 映射 `assignee_actor_id = operatorId`，`unassigned` 映射 `IS NULL`；`operatorId` 由 `LoopToolAuthority` 按轮次绑定，模型参数无法注入。新增真实库断言覆盖本人/他人/未认领三类归属。
- **租户/小区隔离**：服务使用 `TenantContext` 的 tenant/community；`audit_exception_case` 启用 FORCE RLS（V29），复合外键与 RLS 双重约束。
- **白名单**：端口 `Item` 与控制器投影均为 10 个字段；排除 `assigneeActorId`、`createdByActorId`、`reason`、`version`；`assigneeState` 仅 `UNASSIGNED/MINE/OTHER`。
- **角色门禁**：目录/Java/Runtime 三层仅 ROLE-001 可见；ROLE-003 调用在控制器前即被拒且无读取。
- **写动作不可达**：`KNOWN` 与目录不含 `claim/close/reassign/reopen`；四个 ID 在 Runtime 均为 REJECTED 且零网络调用。
- **只读性**：端口仅 `queryCasesForTool`；服务 `@Transactional(readOnly=true)`；控制器沿用 authorize/validate/recheck。
- **历史兼容**：`readableDigests()` 保留 v1/v2/v3；未知摘要 404、旧轮不可追问。
- **契约同步**：OpenAPI 内部路径与 Client 生成物一致；目录 Java/Runtime digest 同源。

## 未验证项

- 未运行 Playwright/E2E：负责人指示本地跳过。
- 未运行真实模型 `agent_eval.runner`；固定 eval 为确定性契约回归。
- 未做 T06 专用的“跨租户/跨小区 + 中途撤权”真实库用例；依赖既有 `LoopToolAuthority`/RLS 通用机制与 T05 测试。
- 负责人目标环境手工验收（正向/我负责/未认领/SECURITY 排除/写动作拒绝）待执行。
