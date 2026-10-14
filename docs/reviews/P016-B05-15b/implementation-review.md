# P016-B05 Phase 3 15.b 实施与独立 Review

日期：2026-10-14。分支：`codex/p016-b05-15b`。本轮获授权编码、测试与独立 Review；未 Commit、Push、创建 PR 或 Merge。

## 实施结果与边界

- 新增 `GET /api/v1/collection-tasks/{taskId}/reminder-records` / `queryCollectionReminderRecords`，按当前状态、提醒创建的上海自然日起止日（含两端）筛选及分页。列表、总数、当前 SENT/FAILED/RETRY 记录数共享谓词与 REPEATABLE_READ 快照，显式限制可信 Tenant/Community/task，并使用现有 FORCE RLS。
- Java、OpenAPI、生成 Client 与 Vue 接通；原 `/reminders` 数组接口保留。提醒阶段的 sequence/scheduledDay 与旧 stage 对齐；返回真实渠道、创建时间和发送时间。详情 GET 门禁与列表统一为 ROLE-001/003，越域目标与不存在目标均 404。
- 送达 `UNAVAILABLE`，页面显示“不可获取”。SENT 仅展示“记录为已发送”，计数不是历史发送次数；历史没有可靠 reminder-message 关系，无法独立核实消息创建，不推断送达或已读，不修改存量数据。
- 页面支持筛选、查询、重置、分页、空态、失败清空与重试；任务切换或关闭后旧响应不能回填，新任务从第一页查询。账单详情、欠费和逾期汇总复用 14.d。
- 人工沟通摘要没有可信任务关联，保留明确不可获取边界，留待 14.f。不新增发送/重试操作、策略、跨域沟通、Migration 或生产依赖。

## 独立 Review 与修复

`/root/review_15b` 先审契约，随后审真实 diff、关联写路径及新增行为测试。发现唯一 P2：既有 CollectionLetterSendExecutor 忽略空消息 UUID，仍可能把催缴函草稿标为 SENT，与“消息已创建”的强保证冲突。

按本轮“发现缺陷直接修复重测”授权，仅增加该执行器现有 SEND_FAILED 失败保护：消息 UUID 为空时抛异常，不写 SENT。真实 PostgreSQL 无对话回归验证草稿仍为 DRAFT_LETTER、sent_at 为空；既有非空消息成功路径保留。契约、页面及业务文档同时撤销对历史 SENT 的强保证，改为系统记录状态。

差量复审结论：**PASS，唯一 P2 已关闭，无剩余明确阻断项**。自动化与独立 Review 不替代负责人页面功能/视觉验收，也不代表合并门禁完成。

## 验证证据

| 检查 | 实际命令与结果 |
|---|---|
| Java 相关回归 | JDK 17，`mvn -f apps/server/pom.xml '-Dtest=CollectionIntegrationTest,CollectionSecurityIntegrationTest,BillingArrearsStatsIntegrationTest,ServiceDisputeApplicationServiceTest' test`：80/80，退出码 0 |
| P2 修复后真实 PG 回归 | 同环境 `mvn -f apps/server/pom.xml '-Dtest=CollectionIntegrationTest' test`：56/56，退出码 0；四类最新报告合计 **81 个不同测试**（56+12+12+1），均无失败、错误或跳过，复跑不重复累加 |
| Web 最终全量 | `npm.cmd run test:web --registry=https://registry.npmmirror.com`：49 文件、346/346，退出码 0；包含提醒查询模型行为测试 4 项 |
| 静态与构建 | Web typecheck、改动文件 ESLint 与生产 build 均通过；最终 `npm.cmd run lint:web --registry=https://registry.npmmirror.com` 退出码 0，16 个 warning 来自未修改的审计页面，无 error；`git diff --check` 通过 |
| 浏览器功能 | `npx.cmd --no-install playwright test --config=temp/P016-B05-15b/playwright.config.ts`：3/3，退出码 0；真实 Vue 组件、合成 API，覆盖发送/送达语义、筛选重置、失败重试/空态及关闭后迟到响应。隔离前端端口 5174，未访问共享业务库，不作为外部送达证据 |
| 契约 | OpenAPI lint 退出码 0，66 个既有 warning；生成 Client 后再次生成，逐文件 SHA256 完全一致。未暂存文件，因此没有把基于 Git 工作树差异的 `check:client` 命令声称为通过 |

首轮 Java 测试因新增测试排序断言及夹具单活跃社区约束失败，修正后通过；浏览器启动参数与任务入口定位首次配置不正确，调整为 workspace 直接启动及任务编号按钮后通过。未将失败记为 PASS。测试日志保存在 `temp/P016-B05-15b/`，测试数据库由 Testcontainers 清理；本轮前端测试服务器已退出，既有共享服务未停止。

本节为实施期定向证据。合并前实测的全项目门禁见下节；本轮不声称外部消息实际送达已验证，历史 14.b/14.d 的通过不计作本轮证据。

## 合并前门禁实测（2026-10-14）

按负责人交付收尾授权在本地执行，全量门禁通过：

| 门禁 | 命令 | 结果 |
|---|---|---|
| 完整统一验证 | `npm.cmd run verify`（`JAVA_HOME`=JDK 17） | 退出码 0，`ALL CHECKS PASSED` |
| 依赖漏洞扫描 | `osv-scanner` v2.5.0（`verify:security`） | 退出码 0，790 包无新增漏洞；仅 ADR-017 限时例外（2026-10-31 到期）被过滤 |
| 密钥扫描 | `gitleaks` v8.30.1（`verify:security`） | 退出码 0，487 commits 无泄漏 |
| OpenAPI 一致性 | `check:openapi`（verify 内，TEST-CON-001） | 通过 |
| 生成 Client 一致性 | `check:client`（verify 内，TEST-CON-002） | 通过 |
| 受影响回归（全量） | Web / 小程序 / Python / Java | Web 49 文件 **346/346**；小程序 38 通过、4 项既有跳过；Python **130/130**；Java `mvnw verify` **1043/1043**（失败/错误/跳过均 0） |

- typecheck、ESLint、`vite build`、小程序构建、ruff、mypy 均在 verify 内通过；`git diff --check` 通过。
- 扫描工具为本地临时安装（`temp/`），未新增生产依赖、未放宽任何规则。
- 差异复审（聚焦）：未新增 `@Disabled` 或跳过用例、无调试输出；改动仅限 `collection` 模块、契约与生成 Client、受影响文档及 `e2e/`。应用代码最后修改 11:34、实施期独立 Review 11:37，此后仅文档变更，故本轮无新增实质代码需要复审。
- 远端 CI、PR 与合并状态以 P016 Roadmap 和 PR 记录为准；**Merge 需负责人进一步确认**。

## 负责人页面验收（2026-10-14）

### 验收结论

| 项 | 结果 |
|---|---|
| 验收日期 | 2026-10-14 |
| 验收人 | 项目负责人 |
| 页面功能验收 | **PASS** |
| 页面视觉验收 | **PASS** |
| 本阶段已实现范围 | **验收通过** |

负责人确认：收费管理 → 催缴管理（`/admin/collection`）、催缴任务详情 → 提醒记录，以及关联账单信息与欠费清单的必要回归均已核对；提醒记录能够正常加载和展示，状态、日期筛选、计数及“送达不可获取”等业务语义符合本阶段设计；此前接口加载失败的问题已排除。

边界确认：**人工沟通摘要**依赖后续 `14.f` 的可信关联，不计入当前可实现范围；**真实消息送达与已读**缺少可靠回执，不宣称已实现，`SENT` 仅表示系统记录状态。

### 发现的非阻断性优化项

页面时间格式、渠道枚举等属体验改进，登记为后续优化，不扩大本次开发范围、不在本轮实施。

### 验收环境与步骤（已执行）

依照 [README 本地启动](../../../README.md#本地启动) 启动当前分支后端及前端；已有旧后端需由负责人确认重启以加载新代码，不重导数据库或删除数据卷。前端可用 `npm.cmd run dev:web`，默认访问 `http://localhost:5173/admin/collection`。使用现有演示经理 `seed-admin`（ROLE-001）或财务 `demo-finance`（ROLE-003）；占位口令按既有 [14.d 清单](../P016-B05-14d/page-acceptance-checklist.md#启动与访问)，不在此重复维护。

1. 打开真实任务的“提醒记录”，确认阶段、渠道、时间、系统发送状态及“送达不可获取”说明；历史 SENT 的说明不得解释成真实消息创建或已读证明。
2. 组合状态与创建日期，查询、重置；检查匹配集计数、空结果和错误重试，账单金额及欠费清单仍正常。
3. 快速切换或关闭详情，确认旧结果不回填；窄屏、键盘焦点与筛选控件可用，无布局遮挡。
4. 客服/维修/业主账号不得取得任务详情或提醒查询数据；原财务跳过入口与权限保持。

当前可实现切片的编码、自动化、独立 Review 与负责人页面验收均已完成，**15.b 当前实施范围交付就绪**（合并门禁见下节）。人工沟通摘要仍缺可信关联，不计作交付、不标完成。下一候选是 B05 Phase 4 `16.c`（收费标准关键词搜索），仅记录，未实施。
