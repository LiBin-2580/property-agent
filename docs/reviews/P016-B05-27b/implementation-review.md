# 27.b 实施、自动化与独立 Review

日期：2026-10-16。基线 `origin/main 7996cbe`，独立分支 `codex/p016-b05-27b-skip-reminder`，启动工作区干净。用户授权终点为编码/自动化/独立 Review 完成待负责人验收；不 Commit、Push、PR、Merge，不关闭 Phase 5，不启动 27.c/27.d。

**最终结论：编码完成，待负责人验收。Coding Readiness、独立设计及实现 Review 均 PASS，Blocking/Major/Minor=0；Java94/94、Web351/351、浏览器功能7/7。**

## Readiness 与实现

[独立设计 Review](design-review.md) PASS，Blocking/Major=0；Planner Coding Readiness 通过。实现复用既有状态、V21 SKIPPED/skip_reason/唯一约束/FORCE RLS，无 Migration 或新增生产依赖。

- 新增 `POST /collection-tasks/{taskId}/reminders/{reminderId}/skip`，精确 ROLE-003 写权限，Service 再校验身份；显式事务双域上下文，任务/提醒关联与双域过滤。
- 仅 ACTIVE/PAUSED 任务、PENDING/DRAFT_LETTER 提醒允许跳过；终态及重复请求409，不覆盖原因；空白/超长原因400，码点计数与 ECMAScript trim 一致。未知/错配/跨域对象404；CSRF 仍按原安全链先校验，缺 CSRF 可先403，匿名带合法 CSRF 为401。
- 同一房屋事务锁、锁后重读、完整条件 UPDATE；草稿对应 PENDING LETTER_SEND 审批精确 INVALIDATED；提醒、审批与成功审计同事务，审计失败全部回滚。跳过不发消息、不解除争议暂停、不改账单。
- 草稿生成同锁且条件迁移，不能恢复 SKIPPED；扫描将 SKIPPED 当已处置节点推进；FAILED→RETRY 改条件迁移，不能以旧实体覆盖并发结果。
- Vue 保留角色/状态入口，规范原因、确认成功响应、重复禁用、错误/冲突反馈和刷新。请求代次守卫贯穿列表刷新；抽屉 close 动画开始即失效旧请求，避免迟到写响应重新打开旧详情。

## 实际修改文件

以下均相对仓库根目录；本地 `tasks/P016-B05-27b-skip-reminder.md` 为被忽略的实施清单，不更改其跟踪规则。

| 范围 | 文件 |
|---|---|
| Java 路由/业务 | `apps/server/src/main/java/com/propertyagent/server/collection/controller/CollectionTaskController.java`；`collection/application/CollectionReminderSkipService.java`（新增）；`collection/application/CollectionReminderCommandServiceImpl.java`；`collection/application/CollectionDailyScanServiceImpl.java`；`collection/dto/CollectionDtos.java` |
| Java 存储/权限/审批 | 同一 Java 根目录的 `collection/repository/CollectionReminderRepository.java`、`CollectionReminderRepositoryImpl.java`；`config/SecurityConfig.java`；`approval/api/ApprovalRequestService.java`；`approval/application/ApprovalRequestApplicationService.java` |
| Java 测试 | `apps/server/src/test/java/com/propertyagent/server/collection/CollectionIntegrationTest.java`、`CollectionSecurityIntegrationTest.java` |
| Vue/行为测试 | `apps/web/src/admin/collection/CollectionTasksPage.vue`、`collectionReminders.ts`、`collectionReminders.spec.ts`；`apps/web/src/__tests__/collection-write-safety.spec.ts`；`e2e/collection-reminder-skip.spec.ts`（新增） |
| 契约/生成 | `docs/06-api-contract.yaml`；`packages/api-client/src/generated/sdk.gen.ts`、`types.gen.ts` |
| 依据/进度/验收 | `docs/03-product-design.md`、`04-domain-model.md`、`08-quality-spec.md`、`CURRENT.md`；`docs/plans/completed/P016-admin-api-implementation-roadmap.md`；本目录设计/实施 Review 与验收清单 |

## 自动化证据

所有数据库测试使用 PostgreSQL 18.4 Testcontainers 隔离库，非 H2、非演示库；报告逐类核对失败/错误/跳过为0。重复定向执行不累计成额外测试数。

| 检查 | 实际命令/结果 |
|---|---|
| 最新 Java 统一回归（含 Review 修复） | `apps/server`，JDK17；`./mvnw.cmd -o -Dtest=CollectionIntegrationTest,CollectionSecurityIntegrationTest,ApprovalIntegrationTest,ModulithStructureTest test`，退出0，65+15+13+1=**94/94**，2026-10-16 14:54 BUILD SUCCESS |
| 安全矩阵 | 已包含上行15项；此前独立 `./mvnw.cmd -o -Dtest=CollectionSecurityIntegrationTest test` 同为15/15，不重复累加 |
| Web 全量 Vitest | `npm.cmd run test:web --registry=https://registry.npmmirror.com`，退出0，50文件 **351/351** |
| Web 静态/构建 | Worker 执行 Web workspace 的 `typecheck`、`lint`、`build`，均退出0；ESLint 仅16条既有其他页面 warning，构建保留既有警告 |
| 真实 Vue 功能交互 | `npx.cmd --no-install --registry=https://registry.npmmirror.com playwright test e2e/collection-reminder-skip.spec.ts e2e/collection-reminder-records.spec.ts --workers=1 --reporter=list --output=temp/P016-B05-27b/playwright-results`，退出0，**7/7**；明确合成API，只证明页面/生成Client交互，不代替数据库或人工视觉验收 |
| 契约 | `npm.cmd run check:openapi --registry=https://registry.npmmirror.com` 退出0，64条既有 warning；Client 两次 `generate:client` 均退出0，全部生成文件 SHA256 一致（未提交的预期差异不能用干净 HEAD 的 diff 判定失败） |
| 差异检查 | `git diff --check` 退出0 |

日志保存在 `temp/P016-B05-27b/`，Java 原始 XML 为 `apps/server/target/surefire-reports/`，精简计数在 `temp/P016-B05-27b/java-final-counts.json`。

已覆盖：财务成功及其余角色/匿名拒绝；跨 Tenant/Community/task/未知对象安全404与 application_role RLS；非法原因、允许/拒绝状态、重复409与并发仅一次成功；跳过和发送/审批的锁竞争；草稿审批失效及其他目标/动作不变；审计异常提醒/审批status及version回滚；暂停不恢复；扫描不重发；原查询/发送/审批回归；前端取消/原因/成功/失败/409刷新/重复禁用/关闭迟到响应。

### 测试过程中失败与修复

- 匿名 POST 无 CSRF 先403；修正测试夹具分别验证合法 CSRF 下401和缺 CSRF 下403，没有放宽保护。
- 安全夹具第二个 ACTIVE 社区违反现有唯一约束；将隔离夹具社区设为 INACTIVE 后15/15通过，未改约束。
- 既有审计记录影响绝对条数；改按提醒+action的初始基线核对新增数量。发送并发测试误用单线程池导致第二请求排队；改两线程并保留真实锁等待断言，随后矩阵及完整模块回归通过。
- 初次浏览器测试使用了错误的中文按钮名（组件既有 OK/Cancel），错误响应合成夹具缺 Problem.type；修正夹具。浏览器还发现真实抽屉关闭动画竞态，实施修复后7/7通过。
- Web 全量首次350/351，唯一为旧源码正则不适配新刷新函数；更新接线断言，保留可执行组合函数与浏览器行为验证，最终351/351。
- Review 补测首轮一项合法参数用错 task/reminder 关联返回404；改为同任务提醒后保留1字符成功、错配404及500/501边界断言，差量6/6通过。
- Review 后四类统一回归初次93/94，并发跳过用例仍使用绝对审计条数；按相同提醒/action 的基线严格验证+1，保留一200一409。单例复验后最终统一94/94；中间一次停在 Ryuk 启动的验证由执行者主动终止，未记 PASS，没有同时运行两份 Maven 共享报告。

## 独立实现 Review

首轮 Reviewer `implementation_review_27b` 只读核查真实 diff 及发送/审批/审计/隔离相关路径，结论暂不 PASS：Blocking=0、Major=1、Minor=1。尚未发现明确的 Blocking/Major 生产代码缺陷，但以下验证要求不允许用已通过的其他测试代替：

- **Major**：跳过先于普通发送、审批先于跳过有串行检查而缺对应真实并发；缺直接草稿生成 SKIPPED 重入回归；通知端口 never/times(1)、非法参数/终态任务和成功审计字段断言不足。
- **Minor**：终态 task 的状态检查早于 reminder 关联验证，错配对象可能409而非契约404。

已交回 Worker 修复；**差量复审最终 PASS，Blocking=0、Major=0、Minor=0，首轮问题全部关闭。** Reviewer 核对最新真实代码、日志及 XML，没有重新执行或虚报测试。

| 原问题 | 修复与复核 |
|---|---|
| Major：并发/发送次数 | skip 先持 unit 锁，claim 并发等待，提交后 claim=null，通知端口 never；真实审批路由先持锁，skip 并发等待，审批成功后 skip409，端口 times(1)；skip 胜审批补端口 never |
| Major：草稿防复活 | 草稿生成与 skip 两事务竞争；直接对 SKIPPED 重入，原状态/原因不变，不重建审批 |
| Major：参数/审计矩阵 | 补空/缺/Unicode空白原因、非法UUID/缺body、终态任务和成功审计actor/object/from/to/result断言；最新四类94/94通过 |
| Minor：404优先级 | SkipService 锁后先核对 reminder 关联存在，再判断任务状态，终态task+错配对象统一404 |

Reviewer 另核实审计 L2 为既有人工操作风险元数据（OwnerNotificationApplicationService 同样使用），新事件明确 STAFF/COLLECTION_REMINDER_SKIPPED，没有虚构审批决定或绕过审批。编码与适用自动化、独立 Review 均完成，结论为**编码完成，待负责人验收**。

## 下一任务与限制

负责人按 [页面验收清单](page-acceptance-checklist.md) 完成功能/视觉验收，再单独授权 Git 交付。完整 `npm run verify`、`verify:security` 和远端 CI 属于后续合并门禁，本轮未运行，不记 PASS。无新增例外；已有 ADR-017 限时例外不由本任务解除。真实部署进程 HTTP/性能未另测，MockMvc+真实PostgreSQL 与合成API浏览器的证明边界如上。

本轮临时 Testcontainers 数据库和 Playwright 管理的 Vite 已退出；结束检查仅见原有 `property-agent-db`/`property-agent-minio`，未停止或写入这些常驻服务。
