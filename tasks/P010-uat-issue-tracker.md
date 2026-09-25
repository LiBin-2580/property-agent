# P010 UAT 问题追踪表
> 状态：进行中 | 2026-09-25

**计划：** `docs/plans/active/P010-m10-uat-issue-fixes.md`
**来源：** M8 UAT 观察记录
**状态：** Active（P010-01～15 已完成代码、自动回归和完整门禁；自然样本人工复验/录屏/签字 Pending）
**创建日期：** 2026-09-09

| ID | 问题与复现 | 严重度 | 负责人 | 完成证据 |
|---|---|---:|---|---|
| P010-01 | 同一客服对话连续提问时，Agent 未读取 Java 权威消息历史，后续回答不记得前文 | P1 | 李彬 | query-context 返回有界近期消息；Prompt 捕获测试 + 跨对话/Tenant 隔离 + 真实连续两轮验证；2026-09-10 同一对话两轮真实回复通过 |
| P010-02 | 管理端工单详情缺少验收入口，无法完成 `PENDING_INSPECTION → CLOSED` | P1 | 曾旭辉 | 管理端可执行验收成功/失败；Java 与 Web 回归通过 |
| P010-03 | 知识库检索结果只返回给工具调用，未进入最终 LLM prompt | P1 | 李彬 | 测试断言回答 Prompt 含真实 articleId/title/snippet；sources 与检索结果一致；空检索转人工；自然语言整句检索回退与真实两轮 UAT 通过 |
| P010-04 | 业主账号详情未显示已绑定房屋 | P1 | 李彬 | API 返回 units；业主页面展示正确房屋，跨 Tenant 不泄露 |
| P010-05 | 前端对话来源展示与实际知识引用不一致 | P2 | 曾旭辉（前端）/李彬（Agent 数据） | 页面引用与 AgentReplySource 逐字段一致，无伪造来源 |
| P010-06 | 管理端和维修端缺少明确退出按钮 | P2 | 曾旭辉 | 两端点击退出后 Session 失效并回到登录页 |
| P010-07 | 前端缺少新建工单入口 | P2 | 曾旭辉 | 业主/客服按已确认权限进入新建工单；不新增未确认业务语义 |
| P010-08 | 双数据库（property_app / agent_runtime）启动、迁移和排障说明不足 | P2 | 李彬 | README、`.env.example`、启动脚本说明一致，命令可复现 |
| P010-09 | 390px 手机视口下管理端仍固定显示 220px 侧栏且无折叠入口，主内容被压缩到约 170px | P1 | 曾旭辉 | 767px 以下侧栏默认离屏，菜单可打开/关闭且跳转后自动关闭；Chrome/Edge 390×844 复测通过 |
| P010-10 | 审计详情抽屉固定 560px，390px 视口左侧 170px 超出屏幕并裁切字段 | P1 | 曾旭辉 | 抽屉使用 `min(560px, 100vw)`；390px 下边界 0/390、字段完整；Chrome/Edge 复测通过 |
| P010-11 | 缴费承诺已成功落库且 Run 成功，但原对话没有 Agent 确认气泡并保持“待处理” | P1 | 李彬（Agent/Java）/曾旭辉（UAT） | 来源对话可信房屋约束账单；`record-payment-promise` 同事务写确定性确认；失败无假确认；幂等不重复；ROLE-005 详情 API 可见 |
| P010-12 | `transitionDuePromises()` 已实现但生产每日扫描没有调用，到期后不会自动创建跟进 WorkItem | P1 | 李彬（Java）/曾旭辉（UAT） | `collection_daily_scan` 接入转换；真实入口两次扫描验证 `DUE`、followUpTaskId 及唯一 businessKey |
| P010-13 | 客服 Agent 转人工只创建 WorkItem，源对话仍为 OPEN 且管理端无明确提示，客服误判为 Agent 故障 | P1 | 曾旭辉（Java/前端） | CUSTOMER_SERVICE Run 可信绑定源对话；仅允许 L3_CASE/CONVERSATION 且 objectId 必填；WorkItem 与 `WAITING_STAFF` 同事务；门禁后并发接管/错绑零副作用；详情显示“Agent 已转人工”横幅 |
| P010-14 | “物业费怎么交”等短中文自然语言只共享 1 个原始三元组，无法命中已有缴纳方式文章 | P1 | 曾旭辉（Java） | 仅缴费方式查询与方式候选执行动作同义归一，仍满足 3 三元组、主题锚点和唯一领先；缴费记录/支付状态、跨主题与并列候选继续 fail closed |
| P010-15 | 真实 Payment 已使到期承诺 `FULFILLED`、跟进 WorkItem `DONE`，但 `WORK_ITEM_COMPLETED` 审计没有落库；直接调用 promiseService 的自动测试未覆盖真实 `BillPaidEvent BEFORE_COMMIT → 嵌套 OperationsEvent` 路径 | P1 | 李彬（Java）/曾旭辉（UAT） | 完成路径改为同事务直接追加审计；公开 `POST /payments` 成功/审计失败回滚集成回归及受影响 68/68、统一门禁全部通过；独立 Review Approved；下一次自然到期样本人工复验待补 |

## 执行门禁

1. P010 文档与本追踪表先完成 Review；未确认前不修改核心状态机、权限或数据库结构。
2. 先处理 P1：P010-01、02、03、04；P2 可并行但不得阻塞 P1 验证。
3. Agent 记忆（P010-01）和知识库传入 LLM（P010-03）属于高风险 Agent/状态链路，开始编码前通知项目负责人切换 `Sol High`。
4. 每个条目必须有最小回归测试；涉及 Agent/权限/数据的条目还要有真实链路或集成证据。
5. P1 全部通过后重新执行浏览器 UAT；UAT 通过后再录正式演示视频。
6. 未完成 UAT 前不得关闭 M8/P009，也不得把 P010 标记为完成。

## 状态

- [x] P010-01 客服 Agent 有界对话上下文（follow-up 最终复审 Approved；当前代码连续两轮 UAT 通过）
- [x] P010-02 工单验收按钮（API、角色权限、通过/退回、409 和重复操作自动验证通过；人工页面待验）
- [x] P010-03 知识库结果进入 LLM（follow-up 最终复审 Approved；当前代码连续两轮 UAT 通过）
- [x] P010-04 业主房屋绑定展示（API 数据与跨 Tenant 隔离自动验证通过；人工页面待验）
- [x] P010-05 对话知识来源展示（逐字段自动证据通过；人工视觉待验）
- [x] P010-06 管理端/维修端退出（成功时 Session 失效并返回登录页；失败时保留认证状态并提示重试，防止旧 Session 被路由守卫恢复；人工点击待验）
- [x] P010-07 新建工单入口（现有入口与提交自动测试通过；人工页面待验）
- [x] P010-08 双数据库文档与权限（Checkpoint DDL/授权使用 migration_role，Runtime DML 使用 agent_role；跨业务库连接拒绝已实查）
- [x] P010-09 管理端移动导航折叠/抽屉化（Chrome/Edge 390×844 各 5/5 通过）
- [x] P010-10 审计详情抽屉移动宽度约束（390px 边界 `left=0/right=390`）
- [x] P010-11 缴费承诺成功后的原对话确定性确认（承诺/消息原子性、幂等、负向和 ROLE-005 可见性已验证）
- [x] P010-12 缴费承诺到期生产接线（daily scan 真实入口、失败重试语义、DUE/WorkItem 防重已验证）
- [x] P010-13 Agent 转人工状态与管理端提示（Java E2E、来源/接管负向、幂等及 Edge 管理端横幅验证通过）
- [x] P010-14 短中文知识检索（Java 单元与真实 PostgreSQL 集成、真实 MiMo Agent 回答及 Edge 业主端验证通过）
- [x] P010-15 真实缴费完成 WorkItem 后审计缺失（原始失败证据保留；代码、公开 Payment 原子回归、统一门禁和独立 Review 已通过；下一次自然到期样本人工复验单独 Pending）

## 真实 UAT 补充记录（2026-09-10）

- 同一虚构业主对话连续完成两轮：首轮咨询物业费收费标准和到期处理，次轮以“刚才咨询的是哪一项费用”验证上下文记忆。
- 两轮页面均显示 Agent 回复并进入“等待业主”，未回退“待处理”。
- Java 日志两轮均为 `query-context`、`knowledge-search`、`reply-message` `EXECUTED`，对应 AgentRun 均为 `SUCCEEDED`；无 `create-work-item`。
- 对话：`c8055c67-dd8b-4a8c-9b8b-fd9601e68126`；两次 AgentRun：`df8aa821-d92f-40da-83a6-fa54dad85258`、`17c0b349-8ae2-4358-b97e-de57c50bad9c`。
- 本次 UAT 是有效历史证据；后三轮 follow-up Review 共关闭 4 P1/3 P2 并最终 Approved。该日尚未完成的 P010-02/04 与 P2 条目已在 2026-09-12 完成自动收口，人工 UAT 仍未完成，P010、M8/P009 不得归档。

## 当前代码连续两轮 UAT（2026-09-10）

- 使用真实 Chromium 浏览器、同一业主账号和同一对话 `6d2d2f0b-da39-4585-9817-f5b7ac7a8c47`。
- 首轮与第二轮均显示客服 Agent `回答`，对话状态均为“等待业主”；第二轮回答识别并复述“物业费”，并说明从账单详情查看到期日。
- Java 工具审计：两轮均为 `query-context → knowledge-search → reply-message` 且 `EXECUTED`；AgentRun `ec213328-ec3d-4a13-9391-43dd19336e6e`、`fc7d3c86-172e-4127-ab5e-604e634aa41b` 均 `SUCCEEDED`；该对话 `failed_task=0`。
- UAT 前修复了 HTTPX 读取 Windows 系统代理导致本机 Java 502 的环境问题：未显式设置代理时 `trust_env=false`，显式代理仍可用。

## 自动收口补充（2026-09-12）

- `e71b628` 完成 P010-02/04/06 代码与测试，并收口 P010-08 启动配置；P010-05/07 的既有实现和测试复核通过。
- 自动门禁：Java 692/692、Python 111/111、Web 95/95；P010 Java 专项 37/37、Web 专项 9/9；OpenAPI/Client/typecheck/lint/build 通过。
- 复核此前完整 Java 的 3 项 Worker 失败：当前 `clean verify` 全绿，故不再构成当前阻塞；历史记录保留。
- 本表勾选表示“代码与自动验证完成”，不代表人工 UAT 完成。P010 继续 Active，等待 TEST-UAT-001 页面、兼容性、缴费承诺、录屏和签字。

## 独立 Review follow-up（2026-09-12）

- 首轮 Review：0 Blocking、3 P1、4 P2，结论 Not Approved。
- `881f9dd` 已修复 Checkpoint 最小权限、注销失败旧 Session 恢复、OwnerAccount N+1，并完成四项文档一致性修正。
- 当前门禁：Java 693/693、Python 113/113、Web 95/95；真实数据库角色隔离通过。
- 代码与文档 follow-up 独立复审均 Approved（0 Blocking/P1/P2）；人工 UAT 未完成，因此本计划仍为 Active。

## Runtime 后续专项（2026-09-12）

2 P1/1 P2 已实施修复：独立初始化进程/服务环境过滤、真实 Checkpoint 就绪及 503 拒绝、启动脚本 HTTP/JSON 门禁。此修复独立复审已 Approved，不能沿用 `881f9dd` 的 Approved。验证证据见 `evidence/P010-runtime-boundary-fix.md`。

## 桌面浏览器 UAT follow-up（2026-09-13）

- P010-02/04/05/06/07 已由验收人在真实管理端、业主端和维修端逐页确认；Chrome/Edge 桌面兼容性通过。
- Agent 控制、失败任务、审计对象跳转、角色权限与不存在对象提示通过；真实无效模型凭证产生失败任务，恢复后可重试成功。
- 缴费承诺 UAT 暴露客服 Run 越权承载 Collection 写操作及金额误取账单号的问题。已增加 CUSTOMER_SERVICE → COLLECTION 的可信父子 Run 交接、原始消息 grounding、金额/日期规范化及 Java 未缴余额上限校验。
- 最终 PaymentPromise `dbacdb0c-89db-4599-8d3d-8021d53f3d90` 正确关联 `BILL-20260913-000003`，金额 `221.25`、日期 `2026-10-20`；父子 Run 均成功。
- 承诺当前为 `RECORDED`，到期 WorkItem 尚未到触发日期；移动端人工检查、承诺到期人工跟进、正式录屏与签字仍 Pending，P009/P010 继续 Active。

## UAT follow-up Review（2026-09-14）

- 首轮 Not Approved（5 P1/2 P2），覆盖对话门禁、Run 来源绑定、账单-房屋一致性、Tool 拒绝终态、多账单选择、日期/金额消歧和文档传播。
- 全部问题以先失败后通过的回归关闭；Java 101/101 专项、最终 714/714，Runtime 133/133，Web 98/98，OpenAPI/Client 与构建门禁通过。
- 最终 Review：Approved，0 Blocking/P1/P2；人工遗留项不变。

## 移动端人工 UAT（2026-09-14）

- Chrome/Edge 390×844 视口覆盖 ROLE-001/004/005 登录及 14 个关键页面，均无页面根节点横向溢出、5xx 或脚本错误。
- 业主端底部导航、新建报修弹窗、账单抽屉、对话详情通过；维修端列表和长详情弹窗通过；管理端表格可在自身容器内横向滚动。
- 管理端整体未通过：固定 220px 侧栏无折叠入口（P010-09）；审计详情固定 560px，左侧 170px 被裁切（P010-10）。
- 本轮只登记问题，未修改页面实现；修复后必须以同一 390×844 场景复测。

## 移动端修复复测（2026-09-14）

- `AdminLayout.vue` 在 Element Plus `xs` 范围使用离屏侧栏，提供明确“菜单/关闭”入口，遮罩和菜单选择均可关闭；桌面 220px 侧栏保持不变。
- `AuditEventPage.vue` 抽屉宽度约束为 `min(560px, 100vw)`；手机端完整显示，桌面仍为 560px。
- 回归测试先失败后通过；Web 全量 101/101、typecheck、lint（0 error/43 个存量 warning）、build 全绿。
- Chrome/Edge 390×844 各 5/5 通过，1440×900 桌面布局回归通过，无 5xx 或页面脚本错误。P010-09/10 关闭。

## 缴费承诺确定性确认（2026-09-14）

- 真实数据复核：普通物业费咨询在 7 秒内产生 Agent 回复；旧承诺对话 `de745265-dd80-4681-80c4-4e785b12fe2b` 的 5 条承诺消息无 AGENT 消息，确认缺口在后端副作用而非前端气泡。
- P010-11 修复：`record-payment-promise` 先读取来源对话可信房屋并约束目标账单，再由 Java ToolPipeline 在同一事务写承诺与确定性确认消息；确认内容取可信 billNo、日期和非空金额，不调用模型。
- 回归先失败后通过：同租户跨房屋从 200 错误放行变为防枚举 404 且零承诺/零确认；成功路径新增 1 条消息、同幂等键不重复；确认写入 503 时承诺回滚；金额超限不写确认；ROLE-005 详情 API 返回确认消息并把对话置为 WAITING_OWNER。
- 受影响完整回归：Collection 49/49；Agent Tool E2E + Collection Security 通过；仓库完整门禁 Java 716/716、Python 130/130、Web 101/101，OpenAPI/Client、ruff、mypy、typecheck、lint（0 error/43 个存量 warning）和 build 全绿。
- 真实冒烟：公开 API 新建独立 SMOKE 房屋/账单并由业主发送明确承诺，约 11 秒后产生唯一 Agent 确认；详情 API 为 `RESULT / WAITING_OWNER`，Chrome 390×844 页面文本可见并留存截图，临时财务账号已停用。
- P010-11 页面补证已使用独立 SMOKE 房屋/账单完成，原承诺未取消且未直改数据库。

## 缴费承诺到期生产接线（2026-09-14）

- P010-12 红灯：通过真实 `dailyScanService.handle()` 扫描昨天到期的 `RECORDED` 承诺，扫描返回成功但承诺仍为 `RECORDED`，证明生产未接线。
- 修复：每日催缴扫描先执行 `transitionDuePromises()`；失败传播给 WorkflowTask 重试，再继续既有账单提醒扫描。
- 绿灯：同一测试执行两次扫描后承诺为 `DUE`、`followUpTaskId` 非空、稳定 businessKey 仅 1 条 WorkItem。
- Review follow-up：强制交错到期扫描与缴费，红灯复现缴费越过扫描并遗留错误待办；修复后缴费等待承诺行锁，最终承诺 `FULFILLED`、WorkItem `DONE`、`WORK_ITEM_COMPLETED` 审计存在。Collection 51/51、受影响 65/65，完整门禁 Java 718/718、Python 130/130、Web 101/101 全绿。
