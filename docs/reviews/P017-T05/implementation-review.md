# P017-T05 运营只读查询实施与独立 Review

日期：2026-11-24。范围：`codex/p017-t041-chat-fix` 分支上 `e58eb98`（Spec 转 Active）与 `ef05ed5`（实施），基线 `711f24c`；共 42 个文件、+1816/−70。审查对象是真实 diff、关联调用路径、配置与测试，不以作者自述或“测试已通过”结论代替代码核对。

**最终结论：PASS（Blocking 0 / Major 0 / Minor 6）。** 目录 v2、Java 工具执行、Runtime 校验、契约与文档传播一致；越权与脱敏不变量有代码与真实 PostgreSQL 测试支撑。未复跑全量 `npm run verify` / `verify:security` 与 Playwright；负责人目标环境手工验收（MAN-01～MAN-06）仍未执行；Push、PR 与合并仍需负责人授权。

## 审查方式与已执行证据

本审查由未参与实现的主智能体按负责人要求执行。除逐文件复核 diff 外，复跑了受影响范围（非全量矩阵）：

| 检查 | 命令 | 结果 |
|---|---|---|
| Runtime 目录/图谱/越权/脱敏 | `agent-runtime/.venv/Scripts/python.exe -m pytest tests/test_query_loop_ops.py tests/test_query_loop_graph.py -q` | 44 passed |
| Runtime eval/demo/api/phase2 | 同上目录，`pytest tests/test_ops_query_eval.py tests/test_query_loop_demo.py tests/test_query_loop_api.py tests/test_query_loop_phase2.py -q` | 194 passed |
| Java 目录/工具控制器/v1 历史兼容 | `mvn -o -Dtest='StaffToolCatalogTest,StaffFinanceToolControllerTest,StaffQueryHistoryV1CompatibilityTest' test` | 17/17 passed |
| Java 真实 PostgreSQL 等价与集成 | `mvn -o -Dtest='FinanceChatIntegrationTest,StaffToolEquivalenceGoldenTest' test` | 57/57 passed，BUILD SUCCESS（Testcontainers postgres:18.4） |
| Modulith 架构边界 | `mvn -o -Dtest='ModulithStructureTest' test` | 1/1 passed，无架构违规 |
| Web 类型检查 | `npm run typecheck:web` | 退出 0 |
| OpenAPI 有效性 | `npm run check:openapi` | 通过（64 条既有 warning） |
| Client 同步 | `npm run check:client` 后 `git status --porcelain` | 工作区无差异，生成物与契约一致 |

独立复算目录摘要：按 Java/Runtime 同一归一化口径（UTF-8、去 BOM、CRLF→LF、SHA-256）计算 `0c3600c`、`e58eb98`、`711f24c` 的 `config/staff_tool_catalog.json`，均等于 `StaffToolCatalog.V1_DIGEST`（`2e9a862f…d59`）；当前 v2 文件为 `fc40d617…7ad`，Java 与 Runtime 同源同算法。历史兼容常量属实，不是抄写值。

## lockstep 核对（Spec §7）

| # | 项 | 落点与核对结果 |
|---|---|---|
| 1 | 目录 v2 | `config/staff_tool_catalog.json` 为 `staff-query-tools-v2`，5 个工具；`ops.audit.query`=ROLE-001，`ops.approval.query`=ROLE-001/003；SECURITY 不在域枚举，`view` 仅 `pending|mine`，无 `actionType` |
| 2 | Java 目录 | `StaffToolCatalog` 的 `KNOWN`、`closedSchema`、`version()` 均升 v2；`stringEnum` 要求枚举与常量集合完全相等，SECURITY/`all` 无法通过 |
| 3 | Java 执行 | 控制器 switch 增两分支；只传 `grant.role()` 与轮次 actorId；新增 `StaffAuditQueryPort`/`StaffApprovalQueryPort`，仅本控制器消费，无 DTO/仓储外泄 |
| 4 | Runtime 契约 | `contracts.VERSION` 与 `catalog._File.version` 为 v2；`_TOOL_PATHS` 5 项，tools 上限 5；`_RESERVED` 仍拦截 scope/tenantId/actorId/role |
| 5 | 前端 | `StaffFinanceChatPage.vue` 的 `toolLabel`、`capabilityTags`、`examples` 与能力说明均补审计/审批 |
| 6 | 标题与兜底 | `FinanceChatService.automaticTitle` 增“审计概况查询/审批概况查询”；`demo.py` 能力标签与 `_guidance_text` 中性化 |
| 7 | 契约 | OpenAPI 两条内部路径沿用既有 `StaffLoopToolRequest/Reply`；Client 重新生成后与提交一致 |
| 8 | 兼容口径 | 历史抽屉用 `readableDigests()`（v2+v1）读取，`anchorVisible`/受理仍只认当前 v2；未知摘要 404；集成测试覆盖 |

## 不变量核对（Spec §4）

- I1/I2：Runtime 目录过滤与 `_RESERVED` 未放宽；参数名 `view` 规避保留字。
- I3：`read` 路径保持事务内 `authorize` + 读取内二次 `authorize` + `recheck`；新分支复用同一链路。
- I4：角色矩阵来自轮次绑定（`LoopToolAuthority` 读取持久化 `loop_role`），非模型参数；控制器测试覆盖 ROLE-003 调审计被拒且无读取。
- I5：审计复用 `AuditEventQueryService`、审批复用 `ApprovalRequestApplicationService`，均按 D8 显式传 roles/operatorId；仓库层未见 requester 过滤，`view=mine` 与管理页同义。
- I6：工具层白名单映射，测试断言 `keySet` 恰为约定字段；集成测试在真实库断言无 `actorName/actorId/objectId/payload`。
- I7：items ≤20、窗口 ≤31 天、审计缺省最近 24 小时；审批单边日期自动闭合。
- I8：`KNOWN` 与目录集合完全相等，写 ID 无法注册；eval 覆盖 `ops.approval.approve` 被 REJECTED 且无网络调用。
- I9/I10：配额、步数、`recheck` 语义未改；历史兼容测试区分“本人可读”与“不可继续提问”。

## 发现

| 严重度 | 位置 | 问题与依据 | 建议 |
|---|---|---|---|
| Minor | [08-quality-spec.md:485](../../08-quality-spec.md#L485)、[traceability-matrix.md:271](../../traceability-matrix.md#L271) | 文档称 Playwright 覆盖“审计/审批对话正向与拒绝步骤”，实际本次只新增 1 条审计正向 e2e；审批正向与写动作拒绝由 Python/Java 测试覆盖，无 Playwright 用例 | 收紧文档措辞，或补审批/拒绝 e2e |
| Minor | [p017-query-loop.spec.ts:37](../../../e2e/p017-query-loop.spec.ts#L37) | 用例名含“不渲染身份字段”，但断言只校验步骤标签与答案文本，未显式断言身份字段缺失；答案本身不含身份字段，风险低 | 改名或在答案/步骤区域断言敏感字段不出现 |
| Minor | [StaffToolEquivalenceGoldenTest.java:24](../../../apps/server/src/test/java/com/propertyagent/server/agentbridge/queryloop/StaffToolEquivalenceGoldenTest.java#L24) | 类注释称“严格等价”，实际端口被 mock，只能验证控制器入参与白名单；真实等价证据在 `FinanceChatIntegrationTest` 的 2 条真实 PostgreSQL 用例 | 注释注明“契约级”，避免后续误当端到端等价证据 |
| Minor | [test_ops_query_eval.py:1](../../../agent-runtime/tests/test_ops_query_eval.py#L1)、[runner.py:3](../../../tests/agent_eval/runner.py#L3) | 固定 eval 文件放在 `tests/agent_eval/cases/`，但 `agent_eval.runner` 仅支持 `intent|knowledge|all`，新用例未接入；现有 pytest 是脚本化模型输出的确定性契约测试，不产生真实模型质量信号 | 接入 runner 的 suite，或注明其为契约回归而非模型评测 |
| Minor | [08-quality-spec.md:485](../../08-quality-spec.md#L485) | “同账号同筛选下工具 `total` 与页面计数一致”未注明审计工具强制排除 SECURITY、且默认最近 24 小时；集成测试因夹具事件均为当前时间才成立 | 补充时间窗与 SECURITY 排除限定，避免后续用例误判 |
| Minor | [StaffToolCatalog.java:265](../../../apps/server/src/main/java/com/propertyagent/server/agentbridge/queryloop/StaffToolCatalog.java#L265) | 目录不可用（digest 为空）时 `readableDigests()` 仅返回 v1 常量，历史抽屉仍可列出 v1 会话；对话本身已 fail-closed，属可接受降级，但与“目录不可用即不可用”的口径不完全一致 | 统一为空列表，或在方法与 Spec 注明该降级语义 |

**处置状态（2026-11-24）：** Minor #1、#5 已修正——`docs/08-quality-spec.md` 与 `docs/traceability-matrix.md` 收紧 Playwright 覆盖口径，并为等价对照补上“同一时间窗与同一域集合（审计默认 24 小时、排除 SECURITY）”限定；Minor #4 已在 Quality Spec 如实标注固定 eval 尚未接入 `agent_eval.runner` 真实模型 suite。其余 Minor（#2、#3、#6）登记后续，不阻塞交付。

## 已核非问题

- `V1_DIGEST` 经独立复算与基线目录一致，历史抽屉放行范围没有额外扩大。
- 端口方法本身为 `REPEATABLE_READ`，审批列表与计数仍在同一快照，未因自调用降级隔离级别。
- `view=mine` 不按发起人过滤与 `/admin/approvals` 现状一致（仓库无 requester 条件），属既有产品语义，不是本轮回归；Spec §9 第 3 条的“与页面一致”成立。
- 两端口仅 `StaffFinanceToolController` 使用；接受调用方传入 roles 属服务端内部信任边界，未发现模型可直达路径。
- 审计/审批记录均来自既有 SQL 与服务，未发现新增全量查询或绕过 RLS 的读取。

## 未验证与限制

- 未复跑 `npm run verify`、`npm run verify:security`、Playwright 3/3、小程序套件与 Python 全量 700；CURRENT 中这些结论来自实施方隔离 WSL 本地运行，仓库侧无对应 CI check-run（该分支未建 PR）。
- 未执行真实 DeepSeek 调用与负责人手工验收（MAN-01～MAN-06）；自动化通过不替代该验收。
- Spec 的 Active 状态与实施授权由实施方在提交中记录，仓库内无独立授权凭证；本审查只对代码与证据负责，不替代负责人确认。
- 本文是本次独立审查的持久记录；此前 Spec/CURRENT 所述的“独立代码 Review 通过、F-01/F-02/F-03 已关闭”在本审查中按代码落点逐项复核（历史兼容、日期窗口 422/闭合、eval 与真实等价测试），但原审查会话内容不可追溯。

## 结论与下一步

代码与定向证据满足 Phase 1 交付标准，无需阻塞性修复。建议顺序：

1. 负责人按 MAN-01～MAN-06 完成目标环境验收；
2. 文档口径已修正（Minor #1/#4/#5，2026-11-24）；#2/#3/#6 登记后续，不阻塞；
3. 授权后建 PR，跑远端 CI（统一验证与安全扫描），再进入合并流程。
