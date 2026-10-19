# 27.d-S1 实施与验证记录

日期：2026-10-18。范围：系统催缴通知会话自动创建（方案 A）。本文只记录真实执行的命令与结果；未执行项明确标注。

## 环境

- Windows / Git Bash；JDK 17（`JAVA_HOME=D:/JAVA/JDK_17`）；Docker 29.3.0（Testcontainers 可用）。
- PostgreSQL 18.4 Testcontainers；应用角色 `application_role`，迁移角色 `postgres`。
- 验证开始时工作区基于 `codex/p016-b05-27d-batch-reminders`；当时 27.d 与 S1 均为未提交修改。

## 定向自动化

| 检查 | 命令 | 结果 |
|---|---|---|
| 批量催缴集成（含 S1 新增 6 例） | `mvnw -Dtest=CollectionReminderBatchIntegrationTest test` | **37/37 通过** |
| 催缴回归 | `mvnw -Dtest=CollectionIntegrationTest test` | **70/70 通过** |
| 客服回归 | `mvnw -Dtest=ConversationIntegrationTest test` | **51/51 通过** |
| V33→V34 增量迁移 | `mvnw -Dtest=CollectionReminderBatchMigrationTest test` | **4/4 通过**（增量执行 V33+V34） |
| V34 专项 | `mvnw -Dtest=CollectionNotificationConversationMigrationTest test` | **5/5 通过**（含新增 `approval_id` 索引断言复跑） |
| 全量 MigrationTest | `mvnw -Dtest=MigrationTest test` | **12/12 通过**（38 个迁移、V11 回滚演练） |

S1 新增集成用例覆盖：无会话创建专用会话、WAITING_OWNER 复用、RESOLVED 重激活与审计、OPEN 与 WAITING_STAFF 保守跳过、扫描不写入专用会话且不翻转状态、同业主其他房屋不误用、不同任务并发只建一个会话且两条 SYSTEM 消息、SYSTEM 消息不产生 AgentRun、业主回复 OPEN+WAITING_HUMAN、客服回复 WAITING_OWNER+RESULT、同 businessKey 重放返回同一 messageId、严格路径异常整体回滚（无孤立会话/消息/提醒）、批量来源 D30 审批后建会话、扫描来源不建会话。

## 完整门禁

| 检查 | 命令 | 结果 |
|---|---|---|
| 前端类型检查 | `npm run typecheck:web` | 通过 |
| 前端 Lint | `npm run lint:web` | 0 errors；16 warnings 均位于既有 `AuditEventPage.vue` / `AuditExceptionCasesPage.vue` |
| 前端构建 | `npm run build:web` | 通过（首轮曾遇既有 Windows `vue-tsc` 瞬时失败，单独复跑通过；最终复跑 `built in 7.02s`） |
| 前端单元测试 | `npm run test:web` | **52 文件 / 360 通过**（修复既有 escalation-banner 源断言后复跑） |
| 小程序类型检查 | `npm run typecheck:miniapp` | 通过 |
| 小程序单元测试 | `npm run test:miniapp` | **38 通过 / 4 项既有跳过** |
| 小程序构建 | `npm run build:miniapp` | `DONE Build complete.` |
| OpenAPI 校验 | `CI=1 npm run check:openapi` | valid；64 项既有 warning |
| Client 一致性 | `npm run generate:client` 连续两次 + SHA-256 对比 | 两次摘要一致（`8c1858…4078`），生成确定性通过；`check:client` 在脏工作区因 `git diff --exit-code` 机制必败，未作为本工作区门禁结论 |
| Java 全量 | `mvnw verify` | **1117/1117 通过，BUILD SUCCESS**（9m00s；Surefire 关闭钩子延迟 30s 属既有 Windows 进程清理现象，测试 0 失败/0 错误） |
| Python | `uv run ruff check .` / `uv run mypy src` / `uv run pytest` | ruff/mypy 通过；**130 passed** |
| 安全扫描 | `npm run verify:security`（PATH 指向 `temp/P016-B05-27c/bin`） | **PASS**：OSV `No issues found`（仅 ADR-017 限时例外过滤 2 项）；Gitleaks 494 commits，`no leaks found` |
| 空白检查 | `git diff --check` | 通过 |

## 独立 Review

- 首次独立审查：Blocking 0、Major 2、Minor 8，结论 FAIL。
  - Major 1：通知会话 `FOR UPDATE` 与消息外键 `KEY SHARE` 锁顺序反转，可能死锁。
  - Major 2：`EXISTING_ONLY` 路径会把 AGENT 消息写入专用通知会话并翻转人工待处理状态。
- 修复：`FOR NO KEY UPDATE`；`findLatestIdByCommunityOwnerAndUnit` 排除 `COLLECTION_REMINDER`；客服/业主 UI 对系统通知显示“系统通知”；`completeSending`/`update` 返回值校验；V34 补 `approval_id` 部分索引；补 6 个集成用例。
- 差量复审结论见 [实施 Review](implementation-review.md)。

## 第二轮修复与验证（2026-10-19）

### 定向自动化

| 检查 | 命令 | 结果 |
|---|---|---|
| 批量催缴集成（含本轮新增 12 例） | `mvnw -Dtest=CollectionReminderBatchIntegrationTest test` | **49/49 通过** |
| 真实 HTTP 首次建会话 | `mvnw -Dtest=CollectionReminderBatchHttpIntegrationTest test` | **1/1 通过** |
| 样本 SQL 安全与重复执行 | `mvnw -Dtest=CollectionNotificationSampleSqlIntegrationTest test` | **1/1 通过**（连续执行脚本两次） |
| 催缴回归 | `mvnw -Dtest=CollectionIntegrationTest test` | **70/70 通过** |
| 客服回归 | `mvnw -Dtest=ConversationIntegrationTest test` | **51/51 通过** |
| 催缴安全 | `mvnw -Dtest=CollectionSecurityIntegrationTest test` | **23/23 通过** |
| V33→V34 增量迁移 | `mvnw -Dtest=CollectionReminderBatchMigrationTest test` | **4/4 通过** |
| V34 专项 | `mvnw -Dtest=CollectionNotificationConversationMigrationTest test` | **5/5 通过** |
| 全量 MigrationTest | `mvnw -Dtest=MigrationTest test` | **12/12 通过** |

定向合计 **216/216 通过**。新增用例覆盖：

- 首次自动创建专用会话（真实 HTTP + 后台 Worker，0 → 1）；
- 已有会话复用、RESOLVED 重激活、OPEN/WAITING_STAFF 保守跳过；
- 解绑先提交拒绝、通知持锁时解绑等待、停用/跨社区/跨租户拒绝、批量路径解绑后跳过且不写消息；
- 业主回复与通知双向并发：通知先完成时业主回复等待且不丢消息，业主回复先提交时 Worker 跳过；
- D30 缴清、冲销、部分缴清、争议先提交均拒绝；审批持账单锁时支付更新等待；发送失败回滚无孤立会话/消息；扫描来源仍只复用普通客服会话；
- 样本 SQL 连续执行两次后非 S1 账单/任务/批次/提醒/审批/缴费/会话/消息行数不变，空批次保留，`message_immutable` 触发器保留。

### 真实 HTTP 首次建会话

`CollectionReminderBatchHttpIntegrationTest` 使用随机端口真实 HTTP 服务、独立 Cookie/Session、XSRF Token 和 `app.background-dispatchers.scheduling-enabled=true` 的后台 Worker：

1. 管理员 SQL 准备隔离业主/房屋/账单/任务，确认专用会话数为 0；
2. ROLE-003 真实登录并提交批量催缴（202）；
3. 轮询批次至 `COMPLETED`，断言 `SENT` 与真实 `messageId`；
4. 断言专用会话 0 → 1、`source=COLLECTION_REMINDER`、`WAITING_OWNER + RESULT`、SYSTEM + OWNER_WEB 消息；
5. 业主真实登录可读取该会话与 SYSTEM 消息；
6. 第二次批量复用同一会话；业主回复后 `OPEN + WAITING_HUMAN`；第三次批量 `SKIPPED/HUMAN_FOLLOWUP_PENDING`；无 AgentRun。

`temp/P016-B05-27d-S1/api-test.py` 同步增加场景 0，并按 `[HTTP]`、`[SQL-SETUP]`、`[SQL-ASSERT]` 分层输出证据；脚本使用每次运行唯一的 Idempotency-Key，可在同一演示库重复执行。

### 样本 SQL 安全证明

权威脚本为受跟踪的 `scripts/s1-manual-test-setup.sql`；`temp/P016-B05-27d-S1/manual-test-setup.sql` 仅保留 `\ir` 入口。`CollectionNotificationSampleSqlIntegrationTest` 在隔离 Testcontainers PostgreSQL 中：

- 加载真实 Migration 与 `scripts/seed-demo.sql`；
- 插入普通会话/不可变消息/空批次作为“非 S1 数据哨兵”；
- 连续执行样本脚本两次；
- 断言非 S1 账单、任务、批次、提醒、审批、缴费、会话、消息行数完全不变；空批次与 `message_immutable` 触发器保留；S1 测试数据稳定产出。

脚本不使用 `TRUNCATE`、`CASCADE` 或无界 `DELETE`；所有删除同时受 tenant + community + `S1-TEST-%` 命名空间约束。演示房屋存在 OPEN 争议时脚本直接中止，不删除真实争议。

### 完整门禁

| 检查 | 结果 |
|---|---|
| `npm run verify` | **ALL CHECKS PASSED**（最终复跑；Java 1131/1131、Web 52 文件 360/360、小程序 38 通过/4 项既有跳过、Python 130/130、OpenAPI 与 Client 一致性通过） |
| `npm run verify:security` | **PASS**：OSV `No issues found`（ADR-017 限时例外 2 项仍在有效期）；Gitleaks 494 commits，`no leaks found` |
| `git diff --check` | 通过 |

说明：完整门禁期间出现过两类非业务失败并均已处置：

- 既有 `DocumentImportParserProcessTest` 的 Windows 临时目录清理偶发失败，单独复跑通过；
- D30 新增校验最初对扫描来源同样生效，导致 4 个既有 `CollectionIntegrationTest` 用例使用任意草稿文案时回归；将校验限定为 27.d 批量来源后，4 个用例复跑 **4/4 通过**，批量集成保持 **49/49 通过**。

最终完整 `npm run verify` 为 **ALL CHECKS PASSED**（Java 1131/1131、Web 360/360、小程序 38 通过/4 项既有跳过、Python 130/130、OpenAPI 与 Client 一致性通过）。`verify:security` 最终复跑仍为 **PASS**。



## 未验证 / 已知限制

- 本次自动化验证未替代真实浏览器人工功能/视觉验收；负责人于 2026-10-19 已按 [验收清单](page-acceptance-checklist.md) 确认功能与视觉验收通过。
- 未验证真实外部渠道送达（系统通知仅 OWNER_WEB 站内消息）。
- D30 批次项在审批通过/失效后仍停留 `AWAITING_APPROVAL`：属 27.d 既有生命周期，本轮未扩展，记录为已知限制。
- 每日扫描/Agent 的 `EXISTING_ONLY` 路径保持既有语义，不锁账单；本轮只收口批量与 D30 审批发送，未改变扫描/Agent 的 SendPolicy 隔离。
- 跨任务遗留 `DRAFT_LETTER` + 旧 PENDING 审批的生命周期、`interrupt` 时已在途 item 的终态、`RESOLVED` 会话幂等重放不追加新消息、D30 复用提醒的 template_id/channel 元数据刷新，均为既有或低概率限制，未在本轮扩展。
- `createLetterDraftAndApprove` 在 SENT/SKIPPED 防御分支返回 reminderId 的契约不一致保留；批次状态机已前置拦截，当前不可达。
- `check:client` 在脏工作区使用临时 Git 索引方法执行（仅暂存生成 Client，验证后恢复未暂存）；未降低 OpenAPI/Client 一致性要求。
- 后续状态（2026-10-19）：负责人已确认 27.d 与 S1 功能/视觉验收通过，并按独立提交交付：27.d 基线 `eef2fb2`，S1 独立第二笔提交；Phase 6 保持打开。
