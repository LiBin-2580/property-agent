# P016 B05 Phase 6 27.d 独立 Code Review

日期：2026-10-18。基于工作区真实已跟踪 diff、新增未跟踪 Java/SQL/Vue/E2E/集成测试文件及关联调用链审查；未采用实现方完成报告代替源码核查。审查人身份为独立 Agent，不冒充负责人或人工验收人。仅维护本报告，未修改实现。

## 首次发现

### CR-01 Major / P1：未发送节点重试会发送部分缴费前的旧欠费金额

**位置**：`CollectionReminderBatchService.processOne` 温和提醒 prepare/claim 路径；`CollectionReminderCommandServiceImpl.prepareReminder` 第 76–88 行。

批量处理锁定当前账单并用当前 unpaidAmount 生成文案，但公共 prepareReminder 对 PENDING/RETRY 直接返回原 ID，对 FAILED 只转 RETRY，不更新原 content。claimAndSend 随后发送 reminder.content。因此欠费 1000 时因无对话失败，之后部分缴费至剩余 500 并补齐对话，再用本轮失败项重试，消息仍催缴 1000。最终资格复查没有保证发出的金额与当前账单一致。

**建议**：在持有账单/房屋锁时，安全刷新仍未发送节点的确定性模板与正文，再执行公共发送；不得改写 SENT/SKIPPED/进行中节点。补真实 PostgreSQL「首次无会话失败→部分缴费→恢复对话→retry」测试，同时断言消息正文为当前余额、节点仍最多一次成功。

### CR-02 Minor / P2：旧详情响应能覆盖新受理或重试的批次结果

**位置**：`CollectionReminderBatchPanel.vue` 第 102–118 行及 retryBatch 新批结果赋值。

openBatch GET 使用 detailRequest 防止另一 GET 的迟到响应，但 handleAccepted 和 retryBatch 接受新批次时没有使该计数失效。先点击旧批次（GET 延迟），再受理新批或重试，页面先展示新批结果，随后旧 GET 仍满足计数条件并覆盖 detail，可能重新轮询旧批、将失败项重试入口指向旧批。

**建议**：新批结果受理时统一替换详情，并使此前详情 GET 与轮询失效；新增真实 Vue 功能回归，延迟旧 GET，在新批受理后释放它，断言仍显示新批。

## 已核查的关键路径

- 批次受理与审计/workflow 同事务；规范化 taskIds、持久化同域同 actor 幂等、相同 key 重放与异请求冲突。
- 新项事务按项锁→账单行锁→房屋事务锁→任务锁，锁内核对状态、余额、责任人/房屋、争议与固定最高节点；复用公共 prepare/claim 和节点唯一约束，无新增独立发送系统。
- D30 先推进任务版本后建审批，新增 STAFF 来源，复用审批须同域/版本/PENDING/未过期；不由批量直接发送。扫描相应窄修复保持同事务回滚。
- 精确双域/业主/房屋对话路由；消息、提醒、task 阶段、项结果和审计同事务。运行错误回滚后独立记 FAILED；基础设施错误保留 PENDING 交 workflow 恢复。
- V33 新表 FORCE RLS 与双域 WITH CHECK、父批/任务/批项复合 FK、结果状态约束；迁移不修改既有任务。
- Controller/SecurityConfig 与 Service 双重 ROLE-003；查询与 retry 显式双域。OpenAPI、生成 Client、DTO 和四个路由一致。
- Vue 跨页明确选择、100 上限、确认、受理/失败状态、未知提交结果同 key 原快照重试、角色/Scope/卸载失效处理和窄屏样式。

## 验证证据和边界

本 Reviewer 未重新执行全量测试、安全扫描或浏览器验收，避免与主任务正在运行的验证争用。已直接读取当前 Surefire XML：`CollectionReminderBatchIntegrationTest` 21 tests、0 failures/errors/skips；`CollectionReminderBatchMigrationTest` 4 tests、0 failures/errors/skips。它们是当前文件系统中的真实报告，不代表修复 CR-01 后已重新验证。

已读现有新增测试源码：包括最高节点阈值、暂停/争议/结清、缴清/取消行锁等待、同批双 Worker、扫描并发、审批后实际发送、拒绝/过期不复活、审计回滚、部分失败和 PENDING 接续。可补不同批同任务并发且 message count=1，以及真正 INTERRUPTED 的固定 stage retry，强化高风险自动化证据。Vue API 合成数据不证明 PostgreSQL/RLS 或真实渠道送达。

**首次结论：需修复 CR-01 后差量复审；Blocking 0，Major 1，Minor 1。** 主任务完整 verify/security 与负责人功能/视觉验收结论单独记录，不能用本报告替代。

## 同日差量复审：后端

**CR-01 已关闭。** 已核对实际新增 `refreshRetryableReminder/refreshRetryableContent` 与 Batch 调用：在当前项账单/房屋/任务锁内，按可信双域、任务、提醒 ID 和原状态条件刷新 PENDING/FAILED/RETRY 模板/正文，SENT/SKIPPED/DRAFT/SENDING 不会被改写；然后仍走原 prepare/claim 链路。公共 prepare 的既有空参数语义、扫描/Agent 调用不受此独立刷新入口改变。条件刷新冲突抛错使整项回滚。

已直接重新读取最新 Surefire XML：`CollectionReminderBatchIntegrationTest` **24 tests，0 failures/errors/skips**。新增真实 PostgreSQL 测试源码明确断言原提醒失败→部分缴费至 500→恢复对话→retry，原 reminderId 复用，提醒和实际 message 正文含 500.00 且不含 1000.00；补不同批同任务并发消息数为 1、INTERRUPTED retry 固定原 stage 且排除已成功/待审批/跳过项、D30 requester 为持久化财务账号。该证据关闭 CR-01 及先前提出的重点覆盖缺口。

CR-02 前端差量与本轮完整验证仍待单独确认；当前未关闭 Blocking/Major 为 0。

## 同日差量复审：前端及最终审查结论

**CR-02 已关闭。** 已核对真实组件代码：提交成功和 retry 新批受理均使旧 detailRequest 失效、清除旧轮询及 detailBusy；retry 在异步刷新历史后再次核对 scopeGeneration 与详情请求序号。轮询 watcher 改为观察当前 detail 对象，并捕获批次 ID，覆盖 RUNNING→RUNNING 切换新批时继续轮询的情况。已读新增三个真实 Vue E2E 的实际断言：旧 GET 迟到不覆盖提交新 ID、不覆盖 retry 子批 ID、新 RUNNING 批继续轮询；前两项还断言刷新按钮不残留 loading 且可实际操作。

本 Reviewer 未重跑 Web/E2E 命令，执行结果由主任务验证记录独立归档。上述差量检查没有发现新增明确缺陷；`git diff --check` 本轮执行通过。

**最终独立 Code Review：PASS；CR-01、CR-02 均已关闭，Blocking 0、Major 0、Minor 0。** 此结论只覆盖实际已审代码与修复，不代替完整 verify/security 门禁、真实外部渠道验证、负责人功能/视觉验收或 Phase 6 关闭。该次审查完成时仍待负责人验收，且当时未获 Commit/Push/PR/Merge 授权；负责人后于 2026-10-19 确认验收通过，Git 交付记录见当前 Roadmap。

## 接手修复轮差量 Review（2026-10-18）

原开发会话额度耗尽后，接手者在同一工作区继续完成失败测试修复、完整门禁和交付记录。交付前对当前真实 diff 重新做了一次独立差量审查，重点覆盖 V33/回滚、收件房屋、消息 ID、重试防重、审计/RLS/事务和既有催缴回归。

### 新发现 M-01 Major：跨任务 businessKey 节点复用不一致

**位置**：`CollectionReminderBatchService.processOne` 原按 `taskId+stage` 查旧提醒，而公共 `prepareReminder` 先按 `businessKey`（bill+stage）查找。

**可达场景**：缴费冲销/更正可把账单从 `PAID` 退回 `CONFIRMED_UNPAID`（`BillingApplicationService` 调整路径）；`BillingEventListener` 只把旧任务置 `COMPLETED/CANCELLED`，保留提醒。每日扫描随后可为同一账单重建任务，节点 businessKey 不变。此时批次会把已 `SENT/SKIPPED` 的旧节点误记为 `FAILED/MESSAGE_NOT_CREATED`；若旧节点为 `FAILED/PENDING`，还可能发送旧欠费金额正文。

**修复**：`processOne` 改为与每日扫描一致，先按可信 `tenant + businessKey` 查节点提醒（找不到再回落 `taskId+stage`）；刷新正文时使用提醒自身所属 task 作为条件；D30 成功后也按 businessKey 回查 reminderId。新增真实 PostgreSQL 回归：

- `completedTaskNodeIsNotResentWhenSameBillGetsANewTask`：旧任务 `SENT`、同账单新任务再批量 → `SKIPPED/NODE_ALREADY_PROCESSED`，消息仍 1 条。
- `failedReminderFromCompletedTaskIsRefreshedForNewTaskBeforeSending`：旧任务 `FAILED`、部分缴费至 500、同账单新任务再批量 → 复用原 reminderId，提醒与消息正文为 500.00，不出现 1000.00。
- `conversationForAnotherUnitOfSameOwnerIsNotUsed`：同业主另一房屋有对话、本房屋无对话 → `FAILED/MESSAGE_NOT_CREATED`，不误用其他房屋对话。

### M-01 延伸：D30 跨任务草稿审批不可执行（同轮关闭）

复核 M-01 时发现同一根因的 D30 分支：旧任务 stage=30 的提醒为 `FAILED/RETRY/PENDING` 时，新批次会复用该节点并为其创建新审批，但 `CollectionLetterSendExecutor` 只按当前任务 `taskId+stage` 找草稿，导致审批永远无法执行。修复：执行器在 `taskId+stage` 未命中时按同一 `bill+stage` businessKey 回落查找 `DRAFT_LETTER`；正常单任务路径仍走原精确查询。新增 `failedD30DraftFromCompletedTaskRemainsApprovableByNewTask`：旧任务草稿节点失败并终态、同账单新任务再批量 → 新审批可批准并实际发送，提醒保持唯一。批量集成 28/28、CollectionIntegrationTest 70/70 通过。

### 其他 Minor 处置

- 主 `MigrationTest` 补 V33 两表存在、FORCE RLS、批项唯一索引与任务复合 FK 断言。
- V33 结果 CHECK 收紧：`SENT` 必须有 stage/提醒/消息且无审批；`AWAITING_APPROVAL` 仅 stage=30 且无消息；`PENDING` 不得提前写入结果。
- 前端补 `ITEM_CONSTRAINT_FAILED` 原因码文案。
- 删除 E2E 中引用未声明变量的重复 `holdBatchDetail` 死代码。
- 未处置但记录：`CollectionLetterSendExecutor` 既有异常文本拼接（不在本轮 diff）；通用 FailedTask 重试对 `INTERRUPTED` 批次为空操作，正确入口是批次页“安全重试”。

**差量结论：M-01 已关闭；Blocking 0、Major 0；Minor 已处置或记录。** 完整 verify/security 与负责人人工验收结论单独记录，不因本 PASS 自动关闭 Phase 6。

## M-01 修复后的独立差量复审（2026-10-18）

独立 Reviewer 对 M-01/D30 修复及新增回归做只读复审，结论 **Blocking 0、Major 0，可进入负责人功能/视觉人工验收**。复审提出的 7 个 Minor 处置如下：

- m-01（businessKey 优先可能忽略当前任务自己的非模板键终态提醒）：已改为同时读取当前任务 `taskId+stage` 与 businessKey 提醒；当前任务为 `SENT/SKIPPED/SENDING/DRAFT_LETTER` 时优先按终态/进行中处理。
- m-02（跨任务 `DRAFT_LETTER` + 旧审批 PENDING 时新任务保守跳过）：符合“不自动复活已拒绝/过期审批”的既有产品规则，保留并记录，不改变语义。
- m-03（V33 新 CHECK 缺少直接迁移断言）：`CollectionReminderBatchMigrationTest` 补 SENT+approval、SENT 缺 stage、AWAITING+message、PENDING+reminder 四个定向 `23514` 断言。
- m-04（执行器 `execute` 未复查账单）：已改为 `billInfo` 为空直接 `STATE_CONFLICT`，再查草稿。
- m-05（测试强度）：跨任务 1/7/15 与 D30 用例补“消息不含旧金额”断言；D30 用例改为旧草稿 1000、部分缴费 500 后批准，断言消息为 500 且不含 1000。
- m-06（每日扫描 1/7/15 失败提醒不刷新正文）：既有问题，非本差量引入；记录为后续独立修复，不阻塞 27.d 人工验收。
- m-07（执行器异常文本拼接）：既有问题，记录为后续独立修复。

**复审结论：Blocking 0、Major 0；可进入负责人功能/视觉人工验收。** 最终完整 verify/security 结果见 [verification.md](verification.md)。
