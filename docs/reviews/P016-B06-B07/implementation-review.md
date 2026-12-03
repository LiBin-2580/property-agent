# P016 B06/B07 实施与独立 Review

日期：2026-11-18。范围：PR #79（`codex/p016-b06-b07-closeout`），HEAD `1ae5f5e`，基线 `main 0d333a5`。功能提交 `63f8d44`，审查修订 `11ba66d`，picomatch 回补 `1ae5f5e`；工作区另有 2 处未提交的文案与版本号修正。

**最终结论：独立实现审查 PASS（Blocking 0 / Major 1 非阻塞 / Minor 9）。代码、契约与门禁证据可以合并；Major 与 Minor 均不构成本批次阻塞条件，登记为收尾或后续事项。合并仍需负责人明确授权。**

## 审查方式与证据

- 独立 reviewer 子智能体对 `git diff 63f8d44..1ae5f5e` 及 2 处未提交改动做只读审查，逐项核对真实代码、调用路径、契约与测试，不以作者自述或测试通过代替代码核对。本文记录审查结论与执行者复核结果。
- 工程证据见 [B06/B07 工程验证](verification.md)：真实 PostgreSQL Java、Python 与 Web 定向复验，浏览器行为回归，原提交与 picomatch 回补后的完整 `npm run verify`、`npm run verify:security` 均退出 0。
- PR #79 远端 CI（run 44139707957）统一验证与安全扫描均 pass，head 为 `1ae5f5e`。
- 当前工作区执行 `npm run typecheck:web` 退出 0；未提交改动仅为筛选标签文案与产品设计版本号。
- [浏览器行为回归](../../../e2e/p016-operations-review.spec.ts) 可枚举 33 个用例，覆盖会话切换、15 秒超时、旧快照保留/清理、导出取消与意见弹窗。该 E2E 不在 `npm run verify` 内，属于已记录的残留范围。

## 上一轮审查问题关闭情况

| 项 | 结论 |
|---|---|
| A1 概览请求无超时、失败清空快照 | 已关闭。[useScopedOverview.ts](../../../apps/web/src/admin/useScopedOverview.ts) 统一 15 秒超时，暂时失败保留上次快照，权限拒绝或会话不符时清除。 |
| A2 审批列表错误语义不分 | 已关闭。列表按 400/422、401、403 与非重试错误分别提示，仅网络、超时、限流和 5xx 提供重试。 |
| A3 审批摘要展示恒为 0 的 L1/L3 | 已关闭。摘要改为事项总数与 L2 人工审批数；风险筛选保留既有契约，并在摘要、标签与产品设计标注“仅含 L2”。 |
| B1 简报导出跨查询快照不一致 | 已关闭。[DashboardQueryService.java:68](../../../apps/server/src/main/java/com/propertyagent/server/operations/application/DashboardQueryService.java#L68) 使用 `REPEATABLE_READ`；审计在读取提交后单独写入。 |
| C1~C3 收口与进度记录缺失 | 已关闭。新增 [工程验证](verification.md)，同步 CURRENT、Roadmap、Traceability 与 CHANGELOG。 |
| D 浏览器回归与前端单测 | 部分关闭。新增 33 个浏览器用例；组件单测仍以源码字符串断言为主，模块逻辑主要依赖 E2E。 |
| E 次要问题 | 已关闭。过期操作禁用、旧快照保留、`role="alert"`、单一主按钮、时间文案与动态可见性均已处理。`x-revisions` 截断为上一轮审查误读，实际记录完整，不构成问题。 |

## 本轮发现

| 严重度 | 位置 | 问题与依据 | 处置 |
|---|---|---|---|
| Blocking | — | 未发现越权、数据一致性破坏或未关闭的安全缺陷。 | — |
| Major | [package.json:64](../../../package.json#L64)、[vendor/picomatch-compat](../../../vendor/picomatch-compat/README.md) | 回补包改名为 `@property-agent/picomatch-compat` 并以 `file:` 安装后，OSV 不再按上游 `picomatch` 包名与版本匹配新公告，供应链审计可见性下降；补丁还会把含星号通配符的单分支重复 extglob 改为字面量回退，合法模式语义被收窄。 | 不阻塞合并。补丁有来源校验、重建脚本与行为回归，README 已声明维护方式。登记 [IMP-009](../../improvements.md) 跟踪上游修复版迁回与公告复核。 |
| Minor | [RequestScopeGuard.java:23](../../../apps/server/src/main/java/com/propertyagent/server/shared/RequestScopeGuard.java#L23)、[sessionScope.ts:3](../../../apps/web/src/shared/api/sessionScope.ts#L3) | 服务端只把 ROLE-001～004 纳入范围串，前端使用 `/me` 全量角色。当前内部账号角色均在该集合内，但新增内部角色后会稳定返回 403。 | 后续统一两侧口径；本轮不改代码，避免在已验证快照上引入新差异。 |
| Minor | [RequestScopeGuard.java:28](../../../apps/server/src/main/java/com/propertyagent/server/shared/RequestScopeGuard.java#L28) | 未认证且携带预期范围头时返回 403，`useScopedOverview` 只呈现“暂不可用”，缺少登录过期语义。 | 后续按 401 处理；当前页面在 401 时由拦截器与重新登录覆盖。 |
| Minor | [DashboardBriefingExportService.java:128](../../../apps/server/src/main/java/com/propertyagent/server/operations/application/DashboardBriefingExportService.java#L128) | 指标读取失败后补写审计，审计再失败会抛出“审计写入失败”，掩盖原始指标读取错误。日志仍保留 requestId 与 errorType。 | 后续在错误信息或日志中保留原始失败原因。 |
| Minor | [AgentRuntimeOverview.vue:26](../../../apps/web/src/admin/agent/AgentRuntimeOverview.vue#L26)、[DashboardOperationsPanel.vue:50](../../../apps/web/src/admin/DashboardOperationsPanel.vue#L50) | 未知告警码、未知动态类型、超过 12 条动态或非法时间会整包判为不可用；后端枚举扩展时页面可能出现“假不可用”。 | 后续改为过滤未知项，保留可识别字段。严格校验对当前契约是安全的。 |
| Minor | [AdminHome.vue:59](../../../apps/web/src/admin/AdminHome.vue#L59) | 摘要卡与“我的待办”仍为挂载时一次性读取且不带范围校验；同页换号后可能与“会话已变更”提示并存旧账号数字。 | 既有行为，不在本轮导出保护范围内；后续按需接入统一会话核验。 |
| Minor | [AdminHome.vue:100](../../../apps/web/src/admin/AdminHome.vue#L100) | 窗口失焦取消在途导出时静默无提示。 | 后续补充“已取消导出”的轻提示。 |
| Minor | [useScopedOverview.ts:42](../../../apps/web/src/admin/useScopedOverview.ts#L42) | 单次刷新最多包含“核验会话 → 查询 → 再核验”三段 15 秒超时，期间轮询与手动刷新被在途请求阻塞。 | 有界且符合超时设计；后续可按需合并核验或缩短等待。 |
| Minor | [06-api-contract.yaml:301](../../../docs/06-api-contract.yaml#L301)、[5697](../../../docs/06-api-contract.yaml#L5697) | `/admin/accounts`（维修人员候选）复用 `ApprovalScopeForbidden` 与 `APPROVAL_SESSION_CHANGED`，命名与资源语义不完全匹配。 | 后续抽取通用会话范围响应；语义与状态码本身正确。 |
| Minor | [errors.ts:49](../../../apps/web/src/shared/api/errors.ts#L49) | 新增 `requireApiData` / `problemStatus` 无独立单测，主要由 E2E 覆盖。 | 后续补最小单测。 |

## 非问题说明

- 可选请求头不扩大权限：头只与可信会话比较，缺失时回落到原有角色与 RLS 授权；风险仅是新增页面忘记带头时静默失去这层保护。
- 服务端与前端范围串的字段同源（`accountId/tenantId/communityId` 与 `/me`、`TenantContext` 一致），角色去重与排序口径当前一致。
- 审批页的列表/详情请求序号、`canSubmit` 版本与账号复核、401/403/404 分支未发现旧响应覆盖新状态。
- `REPEATABLE_READ` 只加在简报汇总读取；导出审计通过独立事务在读取提交后写入，测试已断言隔离级别与审计顺序。
- picomatch 两份归档的 SHA-512 与锁文件 `integrity` 一致，包内元数据保留上游来源，归档无安装脚本，重建脚本先校验官方归档再核对差异文件。
- 两处未提交改动合理：审批筛选标签补“审批队列仅含 L2”，产品设计版本号由 1.1.51 修正为 front-matter 的 1.1.55。提交收口时应一并包含。

## 限制

- 本轮独立审查由受负责人委托的 reviewer 子智能体执行；PR #79 的 GitHub Review 记录为空，若治理要求指定纵向业务负责人本人签字，仍需另行补签。
- 浏览器回归不在统一门禁内，合并前按合并流程决定是否复跑。
- 完整运行日志与临时截图保存在本地 `temp/P016/`，不纳入仓库。
