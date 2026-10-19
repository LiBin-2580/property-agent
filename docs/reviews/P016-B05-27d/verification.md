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
| Java 17：`mvnw.cmd "-Dtest=CollectionReminderBatchIntegrationTest" test` | PASS，24/24，真实PostgreSQL 18.4 Testcontainers，非H2或Mock数据库 |
| `CollectionReminderBatchMigrationTest` | PASS，4/4，真实PG验证V32→V33保留旧数据、复合FK、结果约束、应用角色双域RLS |
| `CollectionSecurityIntegrationTest`组合定向 | 22/22 PASS；之后新增输入边界用例由最终完整verify覆盖，未在此预记结果 |
| 最终Web补丁后 `npm run typecheck:web`、`npm run lint:web`、`npm run build:web`、`npm run test:web` | 全部PASS，51文件357/357；ESLint 0 errors、16条既有格式warning |
| `npx playwright test e2e/collection-reminder-batch.spec.ts e2e/collection-reminder-skip.spec.ts e2e/collection-reminder-records.spec.ts e2e/collection-task-create.spec.ts --project=chromium --workers=1` | PASS，23/23（27.d新增9项、既有相关14项）；真实Vue浏览器交互，API为明确的合成数据 |
| `npm run verify` | 最终全套运行中，完成后补实际结果 |
| `npm run verify:security` | PASS，OSV扫描790包无新增问题，保留ADR-017精确且至2026-10-31到期的既有例外；Gitleaks扫描494个提交无泄漏 |
| Gitleaks补充工作区扫描 | 本轮46个变更文件（含未跟踪新文件）PASS，无命中；不只扫描已提交历史 |
| `git diff --check` | 阶段性PASS；交付前再检查 |

完整verify使用临时 `GIT_INDEX_FILE=temp/P016-B05-27d/client-baseline.index` 保存本轮预期生成Client，再由仓库原始check脚本重新生成并比较；真实暂存区不变，不为验证创建提交。它验证当前契约与当前预期生成结果一致，不把相对HEAD的已授权Client增量误判为漂移。未改验证脚本、断言规则或退出码。

最终CR-02 loading补丁发生在完整verify的Web阶段之后，因此执行者在该补丁后另外重新通过全部Web类型/Lint/构建/Vitest及23项E2E；完整verify中的Java/Python/小程序验证不受这两行Web状态修复影响。

## 失败定位与修复（未跳过或降低断言）

- 首轮完整verify停在旧Vue源码接线断言：分页由v-model改为显式页码/事件处理，以修复加载时清零总数导致回第1页。测试按真实接线更新，并新增核对handler先赋页码再加载；原空态/错误/重试断言保留，真实跨页E2E通过。
- PostgreSQL测试初轮发现fixture清消息却保留幂等记录，导致拿到被fixture删掉的历史消息ID；清理测试幂等记录后，保留“返回ID必须对应真实message行”的强断言。另修复测试引用不存在的message.business_key、DAY0整数拆箱以及过期样本违反created_at约束的问题。
- 跨域HTTP测试最初尝试通过V1固定种子双域登录入口登录另一Tenant，返回401符合登录边界。改为Spring Security测试认证注入可信其他双域，继续通过完整HTTP过滤器、服务与真实数据库验证404/RLS；ROLE-003和其他角色测试仍使用真实登录会话。
- 手机截图最初截到侧栏转场中间帧；增加侧栏完全移出视口和按钮不被遮挡的断言，并稳定有限CSS转场截帧，没有隐藏侧栏造图或修改公共布局。
- 补充扫描全部server源码命中一个本轮未修改的既有合成测试幂等键（OwnerPortalIntegrationTest:309），核对HEAD相同且非凭据。未修改无关测试或扫描白名单；项目正式安全门禁与本轮变更文件扫描均通过。

原始日志和截图在 `temp/P016-B05-27d/`，Surefire在工具默认target目录，Playwright报告在 `temp/e2e/`。不将整段日志或凭据复制进长期文档。

## Review、运行依赖与验收边界

[独立设计Review](design-review.md)及Coding Readiness已通过；[独立实现Review](implementation-review.md)首次发现旧余额正文Major和迟到GET Minor，均已修复，差量PASS，Blocking/Major/Minor=0。审查是独立Agent技术证据，未冒充负责人或曾旭辉签字。

无需新增生产依赖、模型调用或渠道凭据；需要既有PostgreSQL/应用角色、V33迁移、后台Worker及匹配房屋的业主对话。本轮数据库写入发生于一次性Testcontainers，不向共享演示库插入样本，不停止既有用户服务。Testcontainers按既有机制清理；本地临时日志/安全工具保留供复核。

OWNER_WEB测试验证同库站内消息创建与事务，不能证明业主收到或已读；没有短信、微信等新增外部通道验证。本轮未执行远端CI或Git交付，视觉截图和浏览器自动化不替代负责人验收。启动与实际检查步骤见[负责人功能/视觉验收清单](page-acceptance-checklist.md)。
