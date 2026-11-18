# P016 B06/B07 工程验证记录

记录 PR #79 原提交 `63f8d44` 的工程验证及审查修订后的定向复验。原提交于 2026-11-16 在基线 `0d333a5` 上验证，用于追溯原批次本地收口。独立实现审查见 [implementation-review.md](implementation-review.md)，负责人人工验收见 [page-acceptance-checklist.md](page-acceptance-checklist.md)；合并状态另行记录。

## B06

| 范围 | 已有验证与证据 |
|---|---|
| `08.a/09.a/24.a/25.a` 既有入口基线 | 真实 PostgreSQL Java 149/149，Web 定向 31/31，隔离环境 HTTP 角色矩阵 15/15。覆盖控制、审批和失败任务入口及既有冲突行为。源记录为 `temp/P016-B06/phase1-java.log`、`phase1-web.log`、`phase1-http.json`。 |
| `08.b` 运维概览 | 浏览器 4/4，覆盖三类工作人员的 Runtime 可见域、阈值告警和刷新，并用注入响应检查不可用态。Java 全量报告包含 [AgentRuntimeOverviewServiceTest](../../../apps/server/src/test/java/com/propertyagent/server/agentbridge/application/AgentRuntimeOverviewServiceTest.java)、[AgentControlManagementIntegrationTest](../../../apps/server/src/test/java/com/propertyagent/server/agentbridge/AgentControlManagementIntegrationTest.java) 和 [RuntimeClientTest](../../../apps/server/src/test/java/com/propertyagent/server/agentbridge/application/RuntimeClientTest.java)。Python 通过 [Runtime 接口测试](../../../agent-runtime/tests/test_runtime_operations.py) 和 [PostgreSQL 快照测试](../../../agent-runtime/tests/checkpoints/test_operations_snapshot_postgres.py) 验证签名作用域、角色域请求、日界及阈值计数。浏览器源记录为 `temp/P016-B06/08b-browser-results.json`。 |
| `09.b` 审批筛选与动态 | 真实 PostgreSQL Java 48/48、Web 390/390、浏览器模拟响应 5/5。覆盖日期含两端、授权全匹配集风险汇总、动态、并发终态及迟到响应。[ApprovalIntegrationTest](../../../apps/server/src/test/java/com/propertyagent/server/approval/ApprovalIntegrationTest.java) 验证角色与跨域可见性。源记录为 `temp/P016-B06/09b-java.log`、`09b-web-full.log`、`09b-browser-mock.log`。 |
| `08.d/25.b/26` 只读规则 | 浏览器模拟响应 4/4，覆盖角色范围、审批规则键盘展开、窄屏和只读展示。暂停与恢复采用既有入口。源记录为 `temp/P016-B06/phase3-browser-results.json`。 |
| `24.b` 授权运行详情 | 隔离 Java/Python/PostgreSQL 真实 HTTP 4/4，浏览器模拟响应 4/4。覆盖任务对象权限、仅状态与时间戳、暂无记录及不可用降级。可执行回归见 [TaskRuntimeStatusSecurityTest](../../../apps/server/src/test/java/com/propertyagent/server/operations/TaskRuntimeStatusSecurityTest.java)、[AgentRunRuntimeStatusPortTest](../../../apps/server/src/test/java/com/propertyagent/server/agentbridge/application/AgentRunRuntimeStatusPortTest.java) 和 [Runtime 状态测试](../../../agent-runtime/tests/test_runtime_run_status.py)。Docker 恢复后原提交全量包含 [DashboardAndTaskIntegrationTest](../../../apps/server/src/test/java/com/propertyagent/server/operations/DashboardAndTaskIntegrationTest.java) 33/33。源记录为 `temp/P016-B06/24b-live-results.json`、`24b-browser-results.json`。 |

审批详情按 Tenant 和申请 ID 查询，事务先设置可信 Tenant/Community，数据库 FORCE RLS 同时限制两个作用域。审批动态在相同 RLS 上额外显式匹配 Tenant/Community，并沿用相同的申请人和审批域谓词。两者均将不存在、跨域或对当前账号不可见的申请视为 404。动态成功时先返回创建记录，再返回有真实时间依据的终态。

按确认范围，`08.c` 原 Run 续跑延期，继续沿用原失败任务重试。原始日志和完整 Checkpoint 快照属于后续授权范围。

## B07

| 范围 | 已有验证与证据 |
|---|---|
| `01.a` 现有看板基线 | 复用 B06 `09b-java.log` 中两套看板和任务查询测试 30/30。Web 定向 15/15，模拟响应检查 2/2，覆盖暂停信息空态/不可用、审批入口与重试。 |
| `17` 授权简报 CSV | Java 9/9、浏览器模拟下载 3/3。隔离 PostgreSQL 真实 HTTP 覆盖四类账号、未登录与缺 CSRF。审批查询故障时该项标为不可用，其他授权数据仍可导出。复核 5 条导出审计，记录上下文仅含汇总行数及不可用行数。可执行回归见 [DashboardBriefingExportTest](../../../apps/server/src/test/java/com/propertyagent/server/operations/DashboardBriefingExportTest.java)。源记录为 `temp/P016-B07/17-java-scope-final.log`、`17-browser-results.json`、`17-live-results.json`、`17-live-audit-final.log`。 |
| `01.c` 运营概览 | Java 13/13、浏览器模拟响应 6/6、隔离 PostgreSQL 真实 HTTP 6 组。覆盖角色及双域、上海当日起点、同秒顺序、12 条上限、独立降级及切换账号后的结果。真实浏览器验证经理登录、工作台动态和下载。可执行回归见 [DashboardOperationsTest](../../../apps/server/src/test/java/com/propertyagent/server/operations/DashboardOperationsTest.java)。源记录为 `temp/P016-B07/01c-java.log`、`01c-browser-results.json`、`01c-live-http.log`、`01c-live-browser.log`。 |

## 原提交的统一门禁

2026-11-16 在 WSL Linux + Docker 运行 `npm run verify`，退出码 0。Java/Testcontainers 1261/1261，Web 392/392，小程序 38 通过及 4 项既有跳过，Python 225/225。OpenAPI、生成 Client 一致性、静态检查和构建纳入同一门禁。同日 `npm run verify:security` 通过依赖与密钥扫描。

工作区源记录为 `temp/P016-B07/closeout-verify-linux.log` 和 `01c-verify-security.log`。Windows 首轮有两处知识解析临时目录清理及一处工单重试状态断言失败，对应测试随随后 WSL 全量通过。本文件保留可核查摘要，完整日志和临时截图按 [Review 目录约定](../README.md) 在本地保存。

## PR #79 差量复验（2026-11-17）

- [浏览器行为回归](../../../e2e/p016-operations-review.spec.ts) 5/5。Runtime 请求 15 秒超时后恢复轮询，运营概览刷新失败保留时间标记的上次快照，收到权限拒绝时清除快照。审批列表区分参数、权限与可重试错误。动态发现终态后，旧详情保留并禁用操作，重试直接重新读取详情。CSV 导出覆盖防重复、错误反馈和成功下载。修复前四项界面回归失败，已有导出防重复检查通过。
- `npm run test:web` 392/392，`npm run typecheck:web` 与受影响文件的 ESLint 通过。Chromium 在 1440px 和 390px 复核了运营概览、Runtime 告警和审批摘要。
- `DashboardBriefingExportTest`、`DashboardOperationsTest`、`DashboardRlsFailureTest`、`ModulithStructureTest` 合计 13/13。隔离 PostgreSQL 18.4 探针在指标读取之间提交另一事务，确认 CSV 读取同一快照，并保留双域隔离和审批指标失败的降级。探针确认读事务完成后调用模拟审计服务，并由模拟服务写入 PostgreSQL 探针标记。实际导出审计落库见 2026-11-16 的 `17` 真实 HTTP 验证。独立代码复核核对了读事务、保存点与审计顺序。
- `npm run check:openapi`、`npm run check:client` 与差异检查通过。OpenAPI 有 66 条既有警告。完整门禁按合并流程执行。

## PR #79 自检补充（2026-11-17）

- 两个运营概览在取样和应用结果前核对实际会话。实际取样携带预期范围，服务端按可信账号、租户、小区和角色校验。范围不符时在查询指标前返回 403。保留旧快照须确认会话范围。非 JSON 的权限拒绝按真实 HTTP 状态清除快照。空指标响应按暂时不可用处理。
- 审批详情和动态明确拒绝访问时清除旧详情。确认意见后重新核对选中事项、审批状态、版本和当前账号权限，已知过期的操作不发请求。[浏览器行为回归](../../../e2e/p016-operations-review.spec.ts) 11/11，包含会话切换、在途角色变化、认证服务不可用、空响应、非 JSON 403、详情 404 和意见框竞态。
- `DashboardOperationsTest`、`AgentControlManagementIntegrationTest#runtimeOverview*`、`AgentRuntimeOverviewServiceTest`、`ModulithStructureTest` 合计 28/28，含 Docker PostgreSQL 集成测试。新增两处范围拒绝用例在修复前返回 200，修复后返回 403 且未读取指标。匹配范围和省略可选请求头的既有调用通过。
- `npm run test:web` 392/392，`npm run typecheck:web`、受影响文件 ESLint、`npm run build:web`、`npm run check:openapi` 与 `npm run check:client` 通过。OpenAPI 保留 66 条既有警告。

## 审批会话绑定与 Runtime 降级复验（2026-11-17）

- 批准、拒绝、退回和撤回在管理端提交前重新核对实际会话并发送预期范围。服务端在读写审批或重放前检查账号、租户、小区与角色。真实 PostgreSQL 用例覆盖四类动作的范围不符拒绝及无状态、版本或幂等记录变更，也覆盖匹配会话的版本冲突、成功批准及省略请求头的兼容重放。
- 浏览器回归 17/17，新增会话在确认前或确认后切换、专用与普通 403、纯文本写入 401，以及 Runtime 缺失运行计数字段后的降级和恢复。前端保留有效快照前继续核对会话，结构不完整的响应不触发渲染异常。
- Java 定向 30/30，Web 单测 392/392。Web 类型检查、差异范围 ESLint、生产构建、OpenAPI 与生成 Client 一致性检查通过。完整门禁仍按合并流程执行。

## 审批读取与运营概览复验（2026-11-17）

- 审批列表、详情、动态、维修人员候选和写入后的刷新均绑定审批页预期会话。服务端在读取前验证会话范围。页面展示前再次核对实际会话，返回前台时暂时隐藏旧资料。会话变更或无法核验时清理旧数据和待提交意见。
- 浏览器回归 24/24。覆盖审批成功后切换账号、旧会话的迟到 200/404、身份服务不可用、返回前台重新核验，以及写请求返回 404 后收起详情和移除旧记录。运营概览覆盖 `facts: [null]`、无效动态时间、保留有效快照和正常响应恢复。
- Java 定向 38/38，覆盖真实 PostgreSQL 中的读范围拒绝、旧调用兼容、财务审批隔离、维修人员候选及原审批写入和幂等重放。范围不一致用例在修复前返回 200，修复后返回 403。
- Web 单测 392/392。类型检查、差异范围 ESLint、生产构建、OpenAPI 与生成 Client 一致性检查通过。完整门禁仍按合并流程执行。

## 简报会话与意见弹窗复验（2026-11-17）

- 管理端在导出前及触发下载前核对实际会话。服务端按预期会话校验账号、租户、小区和角色。请求范围不符时在采样和写审计前拒绝。省略请求头的现有调用继续沿用原权限。切出工作台会取消尚未触发的下载。
- 意见弹窗在重新核验会话时隐藏。同一会话核验后恢复草稿和输入焦点，范围变化后丢弃旧意见。
- 浏览器回归 30/30，覆盖导出前、确认后、下载前的会话切换、最后一次核验在途时切出页面，以及意见隐藏、恢复与丢弃。Java 定向 32/32，覆盖同角色换账号无采样、审计及附件，以及正常 CSV、审计归属和旧调用兼容。Web 单测 392/392，类型检查、差异范围 ESLint、生产构建、OpenAPI 与生成 Client 一致性检查通过。完整门禁仍按合并流程执行。

## 窗口失焦与意见草稿复验（2026-11-17）

- 窗口失焦即取消待下载的简报并隐藏审批数据和意见框。页面可见且重新聚焦后核验实际会话。同一会话恢复草稿与输入焦点，换账号丢弃旧草稿。核验期间按 Esc 保留草稿。
- 浏览器回归 33/33，新增覆盖可见窗口失焦时取消在途下载、重新聚焦检出账号变化，以及核验期间按 Esc 后同账号恢复并按原范围提交、换账号清空。Web 单测 392/392，类型检查、差异范围 ESLint 与生产构建通过。

## PR #79 完整门禁与提交前自检（2026-11-17）

- 在当前 P016 改动的隔离 WSL 快照 `f12b31f1bd58c55eddb624d0014d1dcd2c8f600f` 上运行完整 `npm run verify`，退出码 0。使用 Node 22、JDK 17 和隔离 PostgreSQL，Java 测试类使用独立 JVM。Java 1268/1268，无失败或跳过。Python 225/225，Web 392/392，小程序 38 项通过和 4 项既有跳过。前端构建、OpenAPI 和生成 Client 一致性均通过。完整日志位于本地 `temp/P016/pr79-revision-full-verify-linux.log`。
- 在 P016 工作树运行 `npm run verify:security`，退出码 0。OSV 未发现问题，Gitleaks 扫描 525 个提交无命中。未提交差异和 5 个新增文件分别经脱敏密钥扫描，均无命中。安全门禁日志位于本地 `temp/P016/review-current-verify-security.log`。
- 提交前用临时 Git 索引核对候选与已验证快照一致，范围为 27 个修改文件与 5 个新增文件。确认新增文件和复验记录的相对链接均有效。浏览器回归复跑 33/33，另有 2/2 时序用例通过，覆盖连续失焦后重新导出，以及审批草稿恢复后的 Esc 行为。日志位于本地 `temp/P016/pr79-precommit-e2e.log` 与 `temp/P016/pr79-precommit-probes.log`。
- 提交前补写本节证据，业务源码和回归测试与已验证快照一致。

## Picomatch 安全回补复验（2026-11-18）

- PR #79 的 `11ba66d` 远端统一验证通过，安全扫描在 npm 锁文件中的 picomatch 2.3.2 和 4.0.7 命中 `GHSA-fc5q-39xc-vjpf`。在隔离 WSL 用 CI 同版本的 OSV-Scanner 2.5.0 扫描原锁文件，复现两个版本的报告。证据见本地 `temp/P016/picomatch-baseline-native-osv.log`。
- npm 两条版本线尚无已发布修复版。采用有原始 SHA-512 来源的 [本地回补归档](../../../vendor/picomatch-compat/README.md)，在两份解析器中识别实际星号通配符并防止单分支重复组生成嵌套无界重复。安装仍使用 `picomatch` 模块路径。锁文件只更新对应的 12 条归档记录，归档和锁文件可逐字节重建。
- 原生 Node 22 下干净 `npm ci` 和构建兼容回归 10/10 通过。该回归覆盖 2.x、4.x、关闭普通递归限制、普通 glob 和字面星号，以及已安装归档来源。
- 在隔离 WSL 快照 `1f3e08626383780b692303f602415527834482f9` 执行 `npm run verify` 与 `npm run verify:security`，均退出 0。Java 1268/1268，Python 225/225，Web 392/392，小程序 38 项通过和 4 项既有跳过。类型检查、构建和契约检查通过。原配置下 OSV 扫描范围内无告警，Gitleaks 及本轮未提交差异的补充脱敏扫描无命中。
- 全量日志位于本地 `temp/P016/picomatch-fork-verify-linux.log` 和 `temp/P016/picomatch-fork-verify-security-linux.log`。本节证据在门禁完成后补写。
- 提交前自检确认范围为 8 个文件，锁文件只更新 12 条 picomatch 记录，两份回补归档的 SHA-512 与锁文件一致。源码、回归和归档内容与两项完整门禁通过时的快照逐项一致。WSL 快照把 5 个新增文件标为可执行，待提交树 `b96c890f166371007c0c920c555b98b3dde14f45` 使用普通文件模式。按该模式干净安装后，构建兼容复验 10/10 通过，见本地 `temp/P016/picomatch-precommit-compat.log`。
