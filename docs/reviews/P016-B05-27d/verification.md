# 27.d 实施与验证记录

日期：2026-10-18。分支：`codex/p016-b05-27d-batch-reminders`；基线：`4341ce0`。本轮不 Commit/Push/PR/Merge、不关闭 Phase 6、不进入 Phase 7。负责人功能/视觉验收仍待进行。

## 实现与复用

- 管理端财务显式选择最多100个已有催缴任务，支持跨页保留，不提供筛选结果全选；确认固定渠道与节点后异步受理，最近20批可恢复查询，逐项结果与安全重试可见。
- 四个公开API：`submitCollectionReminderBatch`、`listCollectionReminderBatches`、`getCollectionReminderBatch`、`retryCollectionReminderBatch`。OpenAPI v1.1.56及生成Client一致，控制器与服务层均要求ROLE-003。
- 新增 `CollectionReminderBatchService` 与 collection 内 `CollectionReminderBatchTaskHandler`，复用 workflow、公共提醒命令、账单公开查询、房屋锁、原审批与站内消息端口，不新增网络发送渠道。V33新增批次/项、双域复合外键、FORCE RLS和结果CHECK；不会修改既有任务数据。
- 执行时固定原最高到期节点，按项锁→账单行锁→房屋锁→任务重读串行；暂停/争议/结清等不发送。确定性模板与当前未缴金额在锁内刷新，成功消息、提醒、项结果和审计同事务。永久单项失败独立记录，数据库暂时失败交既有workflow恢复；重试新建关联父批，只复制失败/中断未处理项。
- 30天只创建或复用草稿及有效逐任务L2审批；任务版本先推进再建审批，人工来源记录真实财务账号，批准前不发催缴函。只向同双域、同业主及同房屋的既有对话创建站内消息；无匹配对话如实失败，不创建虚假送达事实。

主要文件：

- `apps/server/src/main/java/com/propertyagent/server/collection/application/CollectionReminderBatchService.java`
- `apps/server/src/main/java/com/propertyagent/server/collection/application/CollectionReminderBatchTaskHandler.java`
- `apps/server/src/main/java/com/propertyagent/server/collection/application/CollectionReminderTemplates.java`
- `apps/server/src/main/java/com/propertyagent/server/collection/controller/CollectionReminderBatchController.java`
- `apps/server/src/main/java/com/propertyagent/server/collection/dto/CollectionReminderBatchDtos.java`
- billing/approval/customerservice 的公开端口与必要实现，公共提醒命令与仓库、SecurityConfig。
- `apps/server/src/main/resources/db/migration/V33__collection_reminder_batches.sql`
- `apps/web/src/admin/collection/CollectionTasksPage.vue`、`CollectionReminderBatchPanel.vue`
- `docs/06-api-contract.yaml`、`packages/api-client/src/generated/*`及相应Active事实。

## 实际验证

| 命令/范围 | 结果与证据属性 |
|---|---|
| Java 17：`mvnw.cmd -DskipTests compile` | PASS；初轮DTO计数类型漏改曾失败，定位修复后通过 |
| Java 17：`mvnw.cmd "-Dtest=CollectionReminderBatchIntegrationTest" test` | PASS，28/28，真实PostgreSQL 18.4 Testcontainers，非H2或Mock数据库 |
| `CollectionReminderBatchMigrationTest` | PASS，4/4，真实PG验证V32→V33保留旧数据、复合FK、结果约束、应用角色双域RLS |
| `CollectionSecurityIntegrationTest`组合定向 | PASS；最终完整 verify 为 23/23，覆盖角色、双域、输入边界与跨域隐藏 |
| 最终Web补丁后 `npm run typecheck:web`、`npm run lint:web`、`npm run build:web`、`npm run test:web` | 全部PASS，51文件357/357；ESLint 0 errors、16条既有格式warning |
| `./node_modules/.bin/playwright.cmd test e2e/collection-reminder-batch.spec.ts e2e/collection-reminder-skip.spec.ts e2e/collection-reminder-records.spec.ts e2e/collection-task-create.spec.ts --workers=2` | PASS，23/23（27.d新增9项、既有相关14项）；真实Vue浏览器交互，API为明确的合成数据。接手轮删除E2E死代码后重跑，`temp/P016-B05-27d/e2e-verify-2.log` 记录 23 passed (21.2s)。 |
| 最终 `npm run verify`（verify-7.log，2026-10-18 19:50） | PASS，退出码 0，ALL CHECKS PASSED：Java 1103/1103（0 failure/error/skip，迁移至 V33）、Web 51 文件 357/357、小程序 38 通过/4 项既有跳过、Python 130/130、OpenAPI 与生成 Client 一致性通过。此前 verify-3 的 `StaffConversationIdempotencyRetentionIntegrationTest` 测试辅助并发竞态、verify-6 的既有 Windows 临时目录清理竞争均为与本轮无关的偶发失败；重跑通过，未修改无关测试。 |
| `npm run verify:security` | PASS，OSV扫描790包无新增问题，保留ADR-017精确且至2026-10-31到期的既有例外；Gitleaks扫描494个提交无泄漏。接手轮最终重跑同样通过（`verify-security-5.log`）。 |
| Gitleaks补充工作区扫描 | 本轮50个变更文件（含未跟踪新文件）PASS，无命中；不只扫描已提交历史。最终重跑见 `gitleaks-changed-files-5.log`。 |
| `git diff --check` | PASS（交付前最终执行，退出码 0） |

完整verify使用临时 `GIT_INDEX_FILE=temp/P016-B05-27d/client-baseline.index` 保存本轮预期生成Client，再由仓库原始check脚本重新生成并比较；真实暂存区不变，不为验证创建提交。它验证当前契约与当前预期生成结果一致，不把相对HEAD的已授权Client增量误判为漂移。未改验证脚本、断言规则或退出码。

最终CR-02 loading补丁发生在完整verify的Web阶段之后，因此执行者在该补丁后另外重新通过全部Web类型/Lint/构建/Vitest及23项E2E；完整verify中的Java/Python/小程序验证不受这两行Web状态修复影响。

## 失败定位与修复（未跳过或降低断言）

- 首轮完整verify停在旧Vue源码接线断言：分页由v-model改为显式页码/事件处理，以修复加载时清零总数导致回第1页。测试按真实接线更新，并新增核对handler先赋页码再加载；原空态/错误/重试断言保留，真实跨页E2E通过。
- PostgreSQL测试初轮发现fixture清消息却保留幂等记录，导致拿到被fixture删掉的历史消息ID；清理测试幂等记录后，保留“返回ID必须对应真实message行”的强断言。另修复测试引用不存在的message.business_key、DAY0整数拆箱以及过期样本违反created_at约束的问题。
- 跨域HTTP测试最初尝试通过V1固定种子双域登录入口登录另一Tenant，返回401符合登录边界。改为Spring Security测试认证注入可信其他双域，继续通过完整HTTP过滤器、服务与真实数据库验证404/RLS；ROLE-003和其他角色测试仍使用真实登录会话。
- 手机截图最初截到侧栏转场中间帧；增加侧栏完全移出视口和按钮不被遮挡的断言，并稳定有限CSS转场截帧，没有隐藏侧栏造图或修改公共布局。
- 补充扫描全部server源码命中一个本轮未修改的既有合成测试幂等键（OwnerPortalIntegrationTest:309），核对HEAD相同且非凭据。未修改无关测试或扫描白名单；项目正式安全门禁与本轮变更文件扫描均通过。

### 接手轮（2026-10-18）完整门禁失败定位

接手时 `temp/P016-B05-27d/verify.log` 记录 1099 个 Java 测试中 3 failures + 3 errors。逐项定位如下，未跳过测试、未删除断言、未降低门禁：

| 失败 | 根因 | 修复/结论 |
|---|---|---|
| `MigrationTest.emptyDatabaseMigratesSuccessfully` | V33 新增后迁移数由 36 变为 37，断言未同步 | 更新为 37 与 V1~V33 说明；未修改已发布 Migration 凑数 |
| `MigrationTest.v11BillTableExpandContractRollback` | V33 `fk_collection_reminder_batch_item_task` 依赖 `collection_task`，回滚演练直接 DROP 父表 | 按 FK 依赖先 DROP `collection_reminder_batch_item`、`collection_reminder_batch`，再 DROP `collection_task`；保留原展开/收缩与历史数据断言，未用无差别 CASCADE |
| `CollectionIntegrationTest.reminderRetry_...` / `letterSendExecutor_draftToSent` | 全量运行在 17:50 启动，测试源码 fixture 于 17:55:43 才补上对话 `unit_id`；Maven 已用旧编译类运行，新精确同房屋匹配查不到旧样本对话 | 当前源码 fixture 已含 `unit_id`；单独与完整类复跑 70/70 通过。未放宽生产匹配，也未伪造消息 ID |
| `DocumentImportParserProcessTest` 2 项 | Windows 上子进程以临时目录为 cwd，进程终止后句柄释放滞后，`@TempDir`/目录删除报“另一个程序正在使用此文件”；全量高负载下偶发 | 该类单跑连续 5 次 4/4 通过；verify-2/4/5/7 全量同套件通过，verify-6 在高负载下再次偶发同一断言；重跑通过。保留断言，记录为既有 Windows 清理竞争，非 27.d 回归 |
| `StaffConversationIdempotencyRetentionIntegrationTest.r6_...`（verify-3） | 测试辅助 `ListAppender.list` 被调度线程追加时测试线程流式读取，`ConcurrentModificationException`；与 27.d 无关，verify-2 同套件通过 | 未修改无关测试；重跑完整门禁确认，最终结果见上文「实际验证」 |

接手轮还完成了独立差量 Review 的 M-01 修复（跨任务 businessKey 节点复用）及同根因的 D30 执行器回落；新增 4 个真实 PostgreSQL 回归，批量集成最终 28/28。详见 [实施Review](implementation-review.md)。

原始日志和截图在 `temp/P016-B05-27d/`，Surefire在工具默认target目录，Playwright HTML报告在 `temp/e2e/report/`，`temp/e2e/results/`的旧失败附件不能当成最终成功证据；最终23/23成功以执行工具控制台记录为准。接手轮日志为 `verify-2.log`（首轮全绿）、`verify-3.log`（既有测试辅助并发 flake）、`verify-4.log`、`verify-5.log`、`verify-6.log`（既有文档导入清理 flake）、`verify-7.log`（最终全绿）、`verify-security-5.log` 与 `e2e-verify-2.log`。不将整段日志或凭据复制进长期文档。

## Review、运行依赖与验收边界

[独立设计Review](design-review.md)及Coding Readiness已通过；[独立实现Review](implementation-review.md)首次发现旧余额正文Major和迟到GET Minor，均已修复，差量PASS。接手轮重新执行独立差量Review，发现并关闭跨任务 businessKey 节点复用 Major（M-01）及其 D30 执行器延伸，处置/记录若干 Minor；修复后独立复审确认 Blocking 0、Major 0，可进入负责人人工验收。审查是独立Agent技术证据，未冒充负责人或纵向业务负责人签字。

无需新增生产依赖、模型调用或渠道凭据；需要既有PostgreSQL/应用角色、V33迁移、后台Worker及匹配房屋的业主对话。本轮数据库写入发生于一次性Testcontainers，不向共享演示库插入样本，不停止既有用户服务。Testcontainers按既有机制清理；本地临时日志/安全工具保留供复核。

OWNER_WEB测试验证同库站内消息创建与事务，不能证明业主收到或已读；没有短信、微信等新增外部通道验证。本轮未执行远端CI或Git交付，视觉截图和浏览器自动化不替代负责人验收。启动与实际检查步骤见[负责人功能/视觉验收清单](page-acceptance-checklist.md)。

## 后续验收与交付状态（2026-10-19）

负责人已确认 27.d 与 27.d-S1 功能/视觉验收通过，分别记录于各自验收清单。两项已拆成独立本地提交：27.d 基线 `eef2fb2`，27.d-S1 独立第二笔提交。本记录中的“未执行远端 CI 或 Git 交付”描述的是本地验证完成时的状态；PR 创建后的 CI 结果以 GitHub 为准。Phase 6 保持打开。
