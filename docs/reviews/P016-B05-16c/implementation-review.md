# P016-B05 Phase 4 16.c 实施与独立 Review

日期：2026-10-14。实施授权仅限收费标准名称关键词搜索、代码、局部验证、独立 Review 与页面待验收；不含 Commit、Push、PR、Merge 或后续任务。基线已实时核实：15.b [PR #66](https://github.com/LiBin-2580/property-agent/pull/66) 为 MERGED，merge `97a686f3fe19b5c16408e15a52724d1fe72a845a`；本次独立分支 `codex/p016-b05-16c-charge-standard-search` 从更新后的 `origin/main` 创建，开始时工作区干净。

## 实际范围与依据

复用 B05 Roadmap 及既有 FR-BILL-001～003、PAGE-BILL-001、ROLE-001/003 和 V16 的收费标准 Schema/FORCE RLS。16.c 为已有规则下的普通只读查询扩展（Level B），主计划与本轮授权足以承载，不新建重复 Child Spec。P015 明确 Candidate 为名称关键词搜索，当前列表已有服务端分页，前端当前页过滤无法满足完整数据集搜索，故扩展既有 `listChargeStandards` 的可选 `keyword`。

搜索仅匹配 `name`：原始输入最多 64 字符，去首尾空白后空串/纯空白不筛选，忽略英文大小写的字面子串匹配；反斜杠、`%`、`_` 参数化转义，不作为通配符。名称与 feeType/status 及可信 Tenant/Community 全部取 AND，过滤先于分页；count/page 共享构造及只读 REPEATABLE_READ 快照，排序为 effective_from DESC、created_at DESC、id DESC。双域条件显式进入 SQL，同时保留既有 FORCE RLS 与 SecurityConfig 权限；请求不能指定另一个数据域。

页面经生成 Client 查询，提交/清空/重置回第一页；未提交草稿不影响翻页，失败重试复用失败条件。加载清除旧列表并展示“加载中”，失败展示“不可用”及重试，空结果有明确空态；序号和卸载保护丢弃迟到成功/错误。加载期间卸载分页器，避免暂时清零 total 导致 Element Plus 自动退回第一页。财务编辑、经理停用等既有写动作保留。

没有 Migration、收费计算、金额、生效、审批、历史账单、16.d、27.b/27.c 或 Agent 动作变更。

## 修改文件

- Backend：`apps/server/src/main/java/com/propertyagent/server/billing/controller/BillingController.java`、`application/BillingApplicationService.java`、`repository/BillingRepository.java`（后两项在同一 billing 目录）。
- PostgreSQL 回归：`apps/server/src/test/java/com/propertyagent/server/billing/BillingChargeStandardIntegrationTest.java`、`BillingSecurityIntegrationTest.java`。
- Web：`apps/web/src/admin/billing/ChargeStandardPage.vue`、`chargeStandardSearch.ts`；`apps/web/src/__tests__/charge-standard-search.spec.ts`；`e2e/charge-standard-search.spec.ts`。
- 契约生成：`docs/06-api-contract.yaml`、`packages/api-client/src/generated/sdk.gen.ts`、`types.gen.ts`。
- 必要事实与进度：`docs/02-v1-prd.md`、`03-product-design.md`、`08-quality-spec.md`、`traceability-matrix.md`、`CURRENT.md`、`plans/completed/P016-admin-api-implementation-roadmap.md`；本 Review 与 [页面验收清单](page-acceptance-checklist.md)。

## 验证证据

一次性产物统一保存在 `temp/P016-B05-16c/`；不将历史 15.b 的通过计作本轮验证。

| 验证 | 实际命令及结果 |
|---|---|
| Java / 真实 PostgreSQL 18.4 | JDK 17，工作目录 apps/server：`mvnw.cmd -o -Dtest=BillingChargeStandardIntegrationTest,BillingSecurityIntegrationTest,BillingIntegrationTest test`；2026-10-14 13:44:25 退出码 0、BUILD SUCCESS；11+20+6=**37/37**，failure/error/skip 均 0；`java-final.log` |
| Review 修复后 PostgreSQL 回归 | 同环境 `mvnw.cmd -o -Dtest=BillingChargeStandardIntegrationTest test`，2026-10-14 13:48:48 退出码 0，**11/11**，failure/error/skip 均 0；`java-review-regression.log`。包含 U+3000/U+00A0 纯空白及 U+3000/U+00A0/FEFF 包围有效词；不与原 37 项重复相加 |
| Web 全量 | `npm.cmd run test:web --registry=https://registry.npmmirror.com`，50 文件、**349/349**，退出码 0；新增状态模型 3 项包含其中；`web-full-test.log` |
| 真实 Vue 组件浏览器功能 | `npx.cmd --no-install --registry=https://registry.npmmirror.com playwright test --config=temp/P016-B05-16c/playwright.config.ts`，**5/5**，退出码 0；`browser-regression.log`。使用合成 API，验证真实组件及 Client 接线；SQL/授权另由 PostgreSQL 验证，不声称是完整真实后端浏览器验收 |
| 静态与构建 | Web typecheck、lint、build 退出码 0；lint 16 个既有 warning 来自未修改的审计页，无 error |
| OpenAPI | 原生 `node node_modules/@redocly/cli/bin/cli.js lint docs/06-api-contract.yaml` 退出码 0，65 个既有 warning；`openapi-final.log` |
| Client | 正式生成后再次 `npm.cmd run generate:client --registry=https://registry.npmmirror.com` 退出码 0，生成目录所有文件 SHA256 完全一致；`client-generation.log`。`check:client` 自带 git diff 因预期未提交改动退出 1，未暂存文件，不把该命令记作 PASS |
| Diff | `git diff --check` 通过；未修改既有用户工作、忽略规则或无关生成声明文件 |

PostgreSQL 用例覆盖中文/英文名称、大小写、空串/纯空白/省略、字面 `%`/`_`/反斜杠、注入探针、64/65 长度、AND 组合、跨页/超 total 空页，以及 count/page 之间独立连接提交新行仍保持同一快照（数据库两行，响应 count/items 为 1/1）。权限覆盖经理/财务允许，匿名 401、客服/维修/业主拒绝；异 Tenant 同名不泄漏，同 Tenant 异 Community 的 items/total 不泄漏，使用真实 application_role/FORCE RLS。

首轮失败及恢复均如实保留：测试 helper JSON 未转义反斜杠，以及第二个 ACTIVE 小区违反现有唯一约束；第二轮新增 `@Size` 被现有全局处理映成 500、固定异社区 UUID 的重复主键。现已用 Service 的本项长度校验返回 400，异社区在专用用例中随机创建且 INACTIVE；没有更改全局异常处理或单小区规则。两次失败日志分别为 `java-first-attempt.log`、`java-targeted-rerun.log`。

首轮浏览器执行同时遇 Client 再生成引起的 Vite HMR 干扰；稳定重跑明确复现分页回跳，修复后 5/5 通过。首轮 npm 启动 OpenAPI lint 虽完成验证，但 Node Windows 管道关闭断言使退出码非零；原生 CLI 复跑退出码 0，未修改 Node 环境或项目配置。

## 独立 Review

独立只读 Reviewer：`/root/review_16c`，审查本轮真实 diff 及查询、安全、前端状态调用链，独立读取实际测试产物，不重复运行整套验证。

首轮 REQUEST CHANGES，唯一 P2：后端 `String.trim()` 不清除全角空格等 Unicode 空白，而页面 JavaScript trim 会清除，直接 API 行为不符合“纯空白不筛选”。已改为双端匹配 ASCII 空白、Unicode 分隔符与 FEFF 的归一化，原始长度校验仍在前，内部字符保留。U+3000/U+00A0/FEFF 的真实 PostgreSQL 差量回归 11/11 通过；Reviewer 独立核对修复、新断言及最新报告，**P2 CLOSED，最终独立实现 Review PASS**。其余参数化、隔离、角色、共快照、排序、分页/重试快照、旧响应与卸载保护无明确问题。差量复审仅针对修复及受影响证据，不重复完整审查。

## 交付状态

编码、局部验证、独立实现 Review：**已完成**。负责人页面功能/视觉验收：**PASS（2026-10-16 负责人确认，无新增待修复项）**，登记见 [页面清单](page-acceptance-checklist.md)。交付收尾已完成：提交 `7f63957`，[PR #67](https://github.com/LiBin-2580/property-agent/pull/67) 于 2026-10-16 合并至 main，merge `dda1948392f665f5202b0b11b441f57229b54941`，Phase 4 关闭。

合并前门禁实测：`npm run verify` 退出码 0（Web 49 文件 349/349、小程序 38 通过/4 项既有跳过、Java `mvnw verify` 1046/1046 失败/错误/跳过均 0、Python 130/130、OpenAPI 校验与生成 Client 一致性通过），`verify:security` 退出码 0（osv-scanner v2.5.0 无新增漏洞、仅 ADR-017 限时例外；gitleaks v8.30.1 489 commits 无泄漏），`git diff --check` 无空白错误；远端 CI 的 `统一验证`（12m19s）与 `安全扫描`（30s）均 SUCCESS。首轮全量 verify 中 knowledge 模块 `DocumentImportParserProcessTest`（fork JVM 清理，与本次改动无关）出现 1 次既有 flaky，单独复跑 4/4 通过后 Java 全量重跑全绿，未修改该测试。`check:client` 在干净工作区通过；生成目录重生成后 16 个文件 SHA256 完全一致。扫描工具为 `temp/` 本地临时安装的锁定版本，未新增生产依赖或放宽规则。本轮未修改已通过验证的业务代码、断言或依赖；Testcontainers 测试实例与浏览器测试前端已退出，既有开发容器及服务未停止，不使用共享业务库做测试写入。
