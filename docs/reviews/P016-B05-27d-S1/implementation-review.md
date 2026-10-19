# 27.d-S1 独立 Code Review

日期：2026-10-18。基于真实未提交 diff、新增文件及关联调用链审查；审查人为独立 Agent，不冒充负责人或人工验收人。仅维护本报告，未修改实现。

## 首次审查

**结论：FAIL（Blocking 0、Major 2、Minor 8）。**

### M-01 Major：通知会话 `FOR UPDATE` 与消息外键 `KEY SHARE` 锁顺序反转

**位置**：`CollectionNotificationConversationServiceImpl.lockConversation`；`MessageSendService.send` / `sendAgentReply`。

**场景**：通知路径先 `SELECT ... FOR UPDATE` 锁 conversation 再插 message；业主/客服回复路径先插 message（外键校验对 conversation 加 `KEY SHARE`）再更新 conversation。两条路径加锁顺序相反，存在 PostgreSQL 40P01 死锁窗口。

**修复**：改为 `SELECT ... FOR NO KEY UPDATE`（与 `KEY SHARE` 兼容，仍串行化会话更新），并在代码注释中固化原因。

### M-02 Major：`EXISTING_ONLY` 路径穿透专用通知会话

**位置**：`ConversationRepositoryImpl.findLatestIdByCommunityOwnerAndUnit`。

**场景**：批量创建专用会话后，每日扫描、Agent Tool、扫描来源 D30 仍通过 `EXISTING_ONLY → sendOwnerReminder → sendAgentReply` 选中该会话，写入 AGENT 消息并把 OPEN/WAITING_HUMAN 翻转为 WAITING_OWNER，违反 INV-024 与保守跳过语义。

**修复**：查询排除 `source='COLLECTION_REMINDER'`；扫描/Agent 只复用普通客服会话，没有普通会话时按旧语义失败。新增 `scanDoesNotRouteIntoSystemNoticeConversationOrFlipItsHumanState` 真实 PostgreSQL 回归。

### Minor 处置

| 编号 | 问题 | 处置 |
|---|---|---|
| m-01 | 通知会话 control_state 显示“自动处理” | 客服列表/详情对 `COLLECTION_REMINDER` 显示“系统通知”；详情隐藏接管/归还按钮与 Agent 接管横幅 |
| m-02 | 客服回复后 processing_state 仍 WAITING_HUMAN | 按发送方区分：OWNER→WAITING_HUMAN，其他→RESULT |
| m-03 | D30 批次项审批后停留 AWAITING_APPROVAL | 判定为 27.d 既有生命周期，本轮不扩展；记录为已知限制，`AWAITING_APPROVAL` 为批次项终态、审批结果以审批单为准 |
| m-04 | 批次面板缺 HUMAN_FOLLOWUP_PENDING 文案 | 增加“业主会话待人工处理，本轮未发送；处理后可安全重试” |
| m-05 | `completeSending` / `update` 返回值被忽略 | 新增 `completeOrFail`，返回值非 1 抛异常回滚；D30 执行器同样校验 |
| m-06 | `approval_id` 无索引 | V34 增加部分索引 `idx_collection_reminder_batch_item_approval` |
| m-07 | origin 未校验双域归属 | 在 `SystemNotificationOrigin` javadoc 明确信任边界（调用方须同事务证明归属）；不跨模块查表 |
| m-08 | 高风险测试缺口 | 新增 6 个真实 PostgreSQL 用例：WAITING_STAFF 跳过、扫描不穿透、SYSTEM 不产生 AgentRun、不同任务并发单会话双消息、同 businessKey 重放、客服回复后状态 |

## 差量复审

**结论：PASS（Blocking 0、Major 0、Minor 4）。** 两个 Major 均关闭；未发现新的 Blocking/Major。

差量复审新增 Minor 及处置：

- 列表右侧“最近会话”摘要仍显示“自动处理”：已按来源显示“系统通知”。
- 详情页接管/归还按钮与 Agent 文案对系统通知会话不准确：已隐藏按钮与相关横幅。
- 缺少“业主回复与通知并发”的真实 PostgreSQL 用例：保留为残余测试缺口；锁语义已由 `FOR NO KEY UPDATE` 保证，后续补并发回归。
- V34 新索引无迁移断言：已在 `CollectionNotificationConversationMigrationTest` 增加索引存在断言并复跑 5/5。

## 边界

- 本 Review 未执行完整 `mvnw verify`、安全扫描或浏览器验收；这些证据见 [实施与验证记录](verification.md)。
- 不替代负责人功能/视觉验收；不授予 Commit/Push/PR/Merge 权限。

## 第二轮独立审查（2026-10-19）

**结论：NEEDS CHANGES（Blocking 1、Major 3，另有 1 项遗留并发测试缺口）。**

### Blocking-01：验收 SQL 无界删除与误删演示业务数据

**位置**：`temp/P016-B05-27d-S1/manual-test-setup.sql`。

**根因**：`DELETE FROM collection_reminder_batch b WHERE NOT EXISTS (...)` 会删除库中所有空批次；脚本还按 `BILL-202603-004` 删除正常演示账单派生的任务、提醒和审批。

**修复**：
- 重写为 `tenant + community + S1-TEST-% 命名空间 + 测试房屋` 四重约束；空批次、混合批次与非 S1 批次均不在清理集合内。
- 批次只删除“全部批次项都属于 S1 测试任务”的集合，并跳过仍被其他批次引用的父批次。
- 删除前后对非 S1 账单/任务/批次/提醒/审批/会话/消息做行数快照断言，任一变化即整体回滚。
- 不再触碰 `BILL-202603-004`；D30 使用独立 `S1-TEST-D30-*` 账单和任务。
- 不删除 conversation/message，不修改 `message_immutable` 触发器；脚本保留不可变历史消息。
- 首次建会话场景改为固定测试业主 + 每次运行新建房屋，保证“专用会话 0 → 1”可重复验证。
- 新增 `CollectionNotificationSampleSqlIntegrationTest`：在隔离 Testcontainers PostgreSQL 中连续执行脚本两次，断言非 S1 数据、空批次、普通会话/消息与不可变触发器均保留。

### Major-01：首次自动创建会话缺少真实 HTTP 证据

**位置**：`temp/P016-B05-27d-S1/api-test.py`。

**根因**：原场景 A 在开始前就要求已存在 `COLLECTION_REMINDER` 会话，只能证明复用，不能证明首次创建。

**修复**：
- 新增场景 0：隔离业主/新房屋、SQL 断言原有专用会话为 0、真实 ROLE-003 Session + XSRF 提交批量、等待 Worker、验证 SENT/messageId、会话 0→1、`source=COLLECTION_REMINDER`、`WAITING_OWNER + RESULT`、SYSTEM + OWNER_WEB 消息、业主端可读、无 AgentRun。
- 证据标签区分 `[HTTP]`、`[SQL-SETUP]`、`[SQL-ASSERT]`，不把管理员 SQL 步骤描述为纯 HTTP 验收。
- 新增 `CollectionReminderBatchHttpIntegrationTest`：随机端口真实 HTTP、独立 Cookie/Session、XSRF、后台 Worker，覆盖首次创建、复用、业主回复待人工、后续批量保守跳过与无 AgentRun。

### Major-02：业主房屋绑定并发资格漏洞

**位置**：`CollectionNotificationConversationServiceImpl.sendSystemNotification`。

**根因**：仅用无锁 `OwnerUnitQueryService.listBoundUnits` 判断绑定，查询后解绑/停用事务可继续提交，Worker 仍可能向原业主写入催缴通知。

**修复**：
- 复用 `StaffConversationOwnerEligibilityPort.lockActiveOwner`（ACTIVE 业主 FOR SHARE）与 `StaffConversationPropertyEligibilityPort.lockCurrentOwnerBinding`（双域房屋 FOR SHARE + 当前绑定 FOR SHARE），在同一事务内持有到消息写入提交。
- 固定锁顺序：owner → property_unit → binding → notice advisory → conversation FOR NO KEY UPDATE → message。
- 已失效、停用、跨社区、跨租户绑定均拒绝；新增真实 PostgreSQL 用例：解绑先提交拒绝、通知持锁时解绑等待、批量路径跳过且不写消息。

### Major-03：D30 审批发送与账单状态并发

**位置**：`CollectionLetterSendExecutor.validate/execute`。

**根因**：发送前使用普通账单查询，缴费登记、冲销、账单状态变化和争议创建可并发穿透，导致已结清/已冲销账单仍发送催缴函。

**修复**：
- 发送事务内按批量 Worker 相同顺序加锁：`bill FOR UPDATE` → collection unit advisory → `collection_task FOR UPDATE`。
- 持锁后重新校验：任务 ACTIVE、任务版本匹配、账单与任务房屋/业主一致、账单仍为 `CONFIRMED_UNPAID/PARTIALLY_PAID` 且未缴余额 > 0、无未关闭争议、DRAFT_LETTER 草稿存在。
- 不先写 SYSTEM 消息再校验；失败整体回滚，不产生孤立会话/消息或虚假 SENT。
- 保持批量来源 `AUTO_CREATE` 与扫描来源 `EXISTING_ONLY` 的隔离，不绕过 D30 L2 审批。
- 新增用例：缴清先提交、冲销先提交、争议先提交均拒绝；审批持账单锁时支付更新等待；发送失败回滚；扫描来源仍只复用普通客服会话。

### 遗留并发测试缺口

**问题**：业主回复系统通知会话与 Worker 追加 SYSTEM 消息并发缺少可控 PostgreSQL 测试。

**修复**：
- `MessageSendService.send` 与 `sendAgentReply` 对 `COLLECTION_REMINDER` 会话先 `FOR NO KEY UPDATE` 锁定并重读最新版本，避免消息插入后因版本冲突整体回滚而丢失业主消息；该锁与消息外键 `KEY SHARE` 兼容，不形成锁顺序反转。
- 新增双向并发用例：通知持锁时业主回复等待，最终 `OPEN + WAITING_HUMAN`、两条 SYSTEM 消息且业主消息不丢失；业主回复先提交时 Worker 返回 `HUMAN_FOLLOWUP_PENDING` 且不翻转状态；两种顺序均无 AgentRun。

## 第二轮差量复审

**结论：PASS（Blocking 0、Major 0）。** 独立 Reviewer 确认上一轮 Blocking-01、Major-01、Major-02、Major-03 与业主回复并发缺口均已实质关闭，未发现新的 Blocking/Major。

差量复审新增 Major 与处置：

| 编号 | 问题 | 处置 |
|---|---|---|
| M-01 | 样本 SQL 测试依赖被 gitignore 的 `temp/` 文件，干净检出 CI 必失败 | 权威脚本迁移到受跟踪的 `scripts/s1-manual-test-setup.sql`；测试改为复制该路径；`temp/` 仅保留 `\ir` 便捷入口 |
| M-02 | `api-test.py` 场景 0 按业主统计全部通知会话，第二次运行会因历史房屋会话 FAIL | 改为断言本次 `new_conv` 出现在业主列表并按该会话校验 SYSTEM 消息；A3 同样按 `conv_id` 精确匹配 |

Minor 处置：

| 编号 | 问题 | 处置 |
|---|---|---|
| m-01 | 样本 SQL 未清理 S1 账单的缴费/冲销/争议 | 增加 `payment_adjustment`/`payment_allocation`/仅测试缴费的受控清理与 S1-NEW 房屋争议清理；演示房屋存在 OPEN 争议时中止而非删除 |
| m-02 | `createLetterDraftAndApprove` 在 SENT/SKIPPED 防御分支返回 reminderId | 保留：批次状态机前置拦截，当前不可达；记录为已知限制 |
| m-03 | D30 未复核 30 天节点、部分缴清后仍可能发送旧金额 | 对 27.d 批量来源（STAFF + 批次项 approval_id 匹配）在发送事务内重算 30 天节点，并校验 businessKey 与草稿金额文案；不一致返回 STATE_CONFLICT；新增部分缴清用例。扫描来源保持既有语义 |
| m-04 | 每日扫描/Agent 的 EXISTING_ONLY 路径未锁账单 | 保留：属既有扫描语义，本轮明确不改变 SendPolicy 隔离；记录为已知限制 |
| m-05 | 跨任务遗留 DRAFT_LETTER + 旧 PENDING 审批可能卡住新任务 | 保留：27.d 既有生命周期，记录为已知限制 |
| m-06 | `interrupt` 后已在途 item 仍可能提交 SENT | 保留：不会重复发送；记录为已知限制 |
| m-07 | `collection_reminder_batch` 未映射到催缴审计域 | 已补齐 WorkerDispatcher / WorkflowTaskSourceHandler / WorkflowTaskQueryPort 映射 |
| m-08 | `ExistingBatchException` 未捕获 | 保留：advisory lock 下不可达；记录为已知限制 |
| m-09 | api-test 计数失败后仍索引，可能以 IndexError 掩盖失败 | 已增加 `if systems` / `if current` 守卫 |
| m-10 | HTTP 测试 `assertNotNull(NullNode)` 偏弱 | 已改为 `isTextual()` + UUID 解析 |
| m-11 | 验证/Review 文档计数未更新 | 本轮已更新 verification、Review、CURRENT、Roadmap 与验收清单 |
| m-12 | RESOLVED + 幂等重放会重激活但不发新消息 | 保留：正常业务难以触发；记录为已知限制 |
| m-13 | `CollectionLetterSendExecutor.validate` 未声明事务要求 | 已加 `@Transactional(propagation = MANDATORY)` |
| m-14 | D30 复用提醒时未刷新 template_id/channel | 保留：内容已按账单重新校验；模板元数据陈旧记录为已知限制 |

### 第三轮差量复审（D30 校验回归）

独立 Reviewer 对第二轮修复做差量复审时发现：新增的 D30 节点/businessKey/文案校验对扫描来源同样生效，导致 4 个既有 `CollectionIntegrationTest` 用例使用任意草稿文案时被拒绝（`letterSendExecutor_draftToSent`、`letterSendExecutor_withoutOwnerConversationKeepsDraftUnsent`、`approveLetterSendHoldsUnitLockAndConcurrentSkipConflictsAfterSingleSend`、`skipAndSendSerializeInBothOrders`）。

处置：将三项强化校验限定为 **27.d 批量来源**（STAFF 发起且批次项 `approval_id` 匹配）；扫描来源保持既有语义。复跑：

- 4 个既有执行器用例 **4/4 通过**；
- `CollectionReminderBatchIntegrationTest` **49/49 通过**（含部分缴清拒绝）；
- 完整 `npm run verify` 最终复跑全绿。

独立差量复审（当前树）确认：`batchSourced` 门控覆盖 validate/execute 两条路径，扫描来源（SYSTEM/AGENT/历史默认）恢复既有语义，批量来源正常发送/部分缴清/缴清/冲销/争议语义均保持；未发现新的 Blocking/Major。审查指出 `Validated.bill` 删除属行为中性，已补跑 53/53 定向测试与最终 Java 全量门禁。

**最终结论：PASS（Blocking 0、Major 0）。**
