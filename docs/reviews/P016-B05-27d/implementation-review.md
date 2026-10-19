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

**最终独立 Code Review：PASS；CR-01、CR-02 均已关闭，Blocking 0、Major 0、Minor 0。** 此结论只覆盖实际已审代码与修复，不代替完整 verify/security 门禁、真实外部渠道验证、负责人功能/视觉验收或 Phase 6 关闭。本轮终点仍为待负责人验收，不授予 Commit/Push/PR/Merge 权限。
