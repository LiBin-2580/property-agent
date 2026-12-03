# TEST-UAT-001: M8 人工验收脚本

**计划：** P009-M8 Agent 治理、审计与运营看板
**验收人：** 纵向业务负责人
**日期：** 2026-09-07（API/Agent 链路）；2026-09-10（P010-01/03 客服连续对话补充及当前代码复测）；2026-09-12（自动收口）；2026-09-13（桌面浏览器人工 UAT 与缴费承诺）；2026-09-14（Review follow-up）
**环境：** 本地开发环境
**浏览器：** Chrome/Edge 最新稳定版

---

## 前置条件

- [x] 当前 Runtime 专项修复独立复审通过（见 `evidence/P010-runtime-boundary-fix.md`；此前 `881f9dd` Approved 不覆盖后续发现）。

- [x] 后端服务启动（`apps/server` Spring Boot）
- [x] 前端服务启动（`apps/web` Vite dev server）
- [x] 数据库已迁移至 V24.4
- [x] API Contract 已更新为 v1.1.6；本轮 Java/Runtime/Web 结果记录于 2026-09-13 验收节
- [x] Java API、Agent Runtime 与 Web 均通过健康检查
- [x] 已配置演示专用 Model Gateway；密钥仅位于本地环境变量，不写入仓库或截图
- [x] 使用固定虚构/脱敏演示数据，不使用真实业主数据
- [x] 测试账号与所需虚构业务数据已创建；账号仅记录脱敏用户名，不记录密码或私人联系方式

## 测试账号

| 角色 | 用户名 | 权限 |
|------|--------|------|
| ROLE-001 | seed-admin | 全域管理员 |
| ROLE-002 | uat-cs | 客服域 |
| ROLE-003 | uat-finance | 财务/催缴域 |
| ROLE-004 | uat-repair | 维修域 |
| ROLE-005 | 本地虚构业主账号（脱敏） | 业主端 |

验收数据至少包含：一套已绑定房屋的业主、一个进行中/可验收工单、一笔到期欠费、一个 ACTIVE 催缴任务、一个可创建争议的对话，以及可用于暂停/恢复和失败任务演示的对象。每项必须记录实际对象 ID，禁止使用真实个人信息。

---

## 步骤 1：管理端登录

- [ ] 访问 `/login`，使用 seed-admin 登录
- [ ] 确认跳转到 `/admin` 首页
- [ ] 确认显示 Dashboard 指标卡片（待办、超时工单、待审批等）
- [ ] 确认导航菜单包含所有授权入口

**预期：** 首页显示 6 项指标卡片 + 导航菜单

---

## 步骤 2：PAGE-HOME-001（管理端首页）

- [ ] 确认 Dashboard 指标卡片加载（可能部分显示 "-" 表示暂不可用）
- [ ] 确认不可用指标有警告提示
- [ ] 点击导航入口，确认各页面可正常跳转
- [ ] 确认 ROLE-001 可见所有导航入口

**预期：** Dashboard 正常展示，导航完整

---

## 步骤 3：PAGE-AGT-002（Agent 控制与失败任务）

### 控制项 Tab
- [ ] 确认控制项列表加载
- [ ] 点击"暂停 AGENT"，填写 scopeId 和原因，确认暂停成功
- [ ] 确认状态变为 PAUSED
- [ ] 点击"恢复"，确认恢复成功
- [ ] 确认 Idempotency-Key 重复请求不产生重复操作

### 失败任务 Tab
- [ ] 确认失败任务列表加载（如有数据）
- [ ] 确认状态标签颜色正确（FAILED=红、TAKEN_OVER=蓝、RETRY_SUBMITTED=黄、RECOVERED=绿）
- [ ] 确认可重试过滤器工作
- [ ] 对 FAILED 状态任务点击"接管"，确认接管成功
- [ ] 对可重试任务点击"重试"，确认重试提交成功

**预期：** 控制项和失败任务功能正常

---

## 步骤 4：PAGE-AUDIT-001（审计查询）

- [ ] 确认审计事件列表加载
- [ ] 使用业务域筛选，确认结果正确
- [ ] 使用时间范围筛选，确认结果正确
- [ ] 使用操作者类型筛选，确认结果正确
- [ ] 点击某行，确认详情抽屉打开
- [ ] 确认详情包含所有字段（ID、时间、业务域、操作者、动作、风险等级、对象、结果、关联 ID、上下文）
- [ ] 确认对象跳转链接可点击
- [ ] 确认 context 显示为脱敏摘要

**预期：** 审计查询功能完整，详情展示正确

---

## 步骤 5：业主端 PAGE-OWN-001

- [ ] 退出管理端，访问 `/owner/login`
- [ ] 使用业主账号登录
- [ ] 确认显示房屋摘要
- [ ] 确认显示准确的欠费、进行中报修、新消息数量
- [ ] 客服或 Agent 发送消息后新消息数量增加；业主打开对话后数量清零
- [ ] 确认显示账单、报修、消息快捷入口
- [ ] 确认不暴露内部失败任务、审计、模型错误或 Prompt
- [ ] 点击各入口，确认跳转正常

**预期：** 业主端功能正常，不暴露内部信息

---

## 步骤 6：跨页面跳转

- [ ] 从审计详情跳转到对话详情
- [ ] 从审计详情跳转到工单详情
- [ ] 从审计详情跳转到 Agent 控制页
- [ ] 确认跳转后页面正常加载

**预期：** 对象跳转功能正常

---

## 步骤 7：错误场景

- [ ] 访问不存在的对象 ID，确认返回 404
- [ ] 使用 ROLE-002 访问 BILLING 域审计，确认返回空结果
- [ ] 使用 ROLE-004 访问管理端，确认可访问审计查询
- [ ] 使用 ROLE-005 访问管理端，确认被重定向

**预期：** 权限控制正确，错误提示友好

---

## 步骤 8：移动端布局

- [x] 以 390×844 手机视口检查 Chrome 与 Edge
- [x] 确认 14 个关键页面均无页面级横向滚动
- [x] 确认管理端导航在手机宽度下默认收起，可打开/关闭，并在菜单跳转后自动关闭
- [x] 确认管理端工单、审计表格可在自身容器内横向滚动

**预期：** 移动端布局正常。**实际：首次发现 P010-09/10，修复后复测通过。**

---

## 步骤 9：US-010 黄金场景十步人工验收

本节必须在同一个 Tenant/Community 和同一组虚构业务对象上连续执行。每一步记录对象 ID、关键状态、页面截图编号和 correlationId；不得通过直接修改数据库推进业务状态。

1. [ ] 业主在消息页发送“家中漏水且因服务问题暂不缴费”等组合诉求；页面在 10 秒内显示处理中、回复、等待审批、降级或失败之一。
2. [ ] 确认 Customer Service AgentRun 创建并处理，对话保留业主消息、Agent 回复和来源依据。
3. [ ] 确认漏水诉求通过真实 Agent Tool 创建并分类 WorkOrder，普通风险可自动派单，高风险不得自动执行。
4. [ ] 确认同一业主存在到期欠费及 ACTIVE CollectionTask，金额和责任房屋正确。
5. [ ] 创建服务争议并关联对话/工单，确认催缴进入 PAUSED，页面展示暂停原因与关联对象。
6. [ ] 在暂停期间尝试发送催缴，确认被阻止且不产生提醒、副作用或幂等残留。
7. [ ] ROLE-004 通过维修端接单、完工；ROLE-001/002 通过真实验收入口关闭工单，时间线完整。
8. [ ] 工单关闭后争议进入 SERVICE_RESOLVED；Collection Agent 只提出恢复建议并创建审批，催缴仍为 PAUSED。
9. [ ] ROLE-003 查看审批快照并批准，确认争议关闭、催缴恢复 ACTIVE；无 ROLE-003 的账号操作必须被拒绝且无副作用。
10. [ ] 业主提交缴费承诺，确认承诺对象及后续 WorkItem 创建；重复请求不创建重复对象。

黄金场景最终核对：

- [ ] conversation、work_order、service_dispute、collection_task、approval_request、payment_promise、work_item 均可从页面追溯。
- [ ] WORK_ORDER 与 COLLECTION Tool 审计使用同一真实 correlationId：________________。
- [ ] 审计能区分 OWNER/STAFF/AGENT/SYSTEM，context 不含密码、Token、Authorization、Prompt 或模型内部错误。
- [ ] 暂停、审批、恢复、承诺和维修状态均符合页面与领域状态机。
- [ ] 跨 Tenant/随机 UUID 响应不泄露对象是否存在。

**预期：** 十步全部通过，关键对象和审计链可以在 UI 中连续展示。

---

## 步骤 10：真实 MiMo 与降级记录

- [ ] 使用演示专用真实 Model Gateway 执行一次普通客服问答，记录 AgentRun ID、模型版本、结果和响应时间。
- [ ] 执行一次漏水分类/建议，确认模型只提出允许范围内的动作，Java Tool Pipeline 仍是可信执行边界。
- [ ] 临时使用无效模型凭证或受控 mock 故障执行一次降级，确认页面显示等待人工/失败任务，不暴露密钥或堆栈。
- [ ] 恢复正常配置后确认系统可以继续处理，不遗留 RUNNING 幂等记录。

如果真实网关因外部网络或额度不可用，必须记录实际错误、时间和证据，结果标记为“阻塞”，不得用 Mock Gateway 冒充真实 MiMo 通过。

---

## 步骤 11：验收证据

- [ ] 记录 Java API、Agent Runtime、Web 的版本/SHA 与启动时间。
- [ ] 记录使用的浏览器及准确版本（Chrome、Edge，至少当前稳定版各一次）。
- [ ] 保存步骤 1～10 的截图/录屏索引，确保画面不包含密钥、真实手机号或其他敏感数据。
- [ ] 记录所有失败步骤的 ProblemDetails code、对象 ID、correlationId 和复现步骤。
- [ ] 验收结束后确认 `git status --short` clean，演示数据不会进入正式 Migration。

---

## 验收结论

### 2026-09-07 API/Agent 链路执行记录

- Java `clean verify` 671/671、Runtime 91/91、Web 92/92；契约、Client、类型、lint（0 error）和 build 通过。
- 真实模型客服问答、知识检索与消息写回通过。
- 普通报修创建、L3 高风险转人工、维修派单审批、接单/完工/验收通过。
- 争议暂停、非法提前恢复 409、工单关闭自动 SERVICE_RESOLVED、恢复建议、ROLE-003 审批及催缴恢复通过。
- 浏览器页面、移动布局、Chrome/Edge 兼容性、截图/录屏及缴费承诺步骤尚未人工执行；总体结论不得标记通过。

### 2026-09-10 P010-01/03 客服连续对话补充

- [x] 同一虚构业主、同一对话连续完成两轮真实客服咨询。
- [x] 首轮物业费收费标准问题得到 Agent 回复并进入“等待业主”。
- [x] 次轮以“刚才咨询的是哪一项费用”验证有界上下文，得到引用上一轮主题的 Agent 回复并进入“等待业主”。
- [x] 两轮 Java 日志均为 `query-context → knowledge-search → reply-message` `EXECUTED`，AgentRun 均 `SUCCEEDED`，无 `create-work-item`。
- 对话 ID：`c8055c67-dd8b-4a8c-9b8b-fd9601e68126`；AgentRun：`df8aa821-d92f-40da-83a6-fa54dad85258`、`17c0b349-8ae2-4358-b97e-de57c50bad9c`。
- 本补充只覆盖客服上下文与知识检索；不改变其余页面、权限、移动端、兼容性和录屏待验收状态。
- 后续三轮独立 follow-up Review 共关闭 4 P1/3 P2 并最终 Approved；本节历史记录保留作为基线，当前代码复测见下一节。

### 2026-09-10 当前代码复测（P010-01/03）

- [x] 使用真实 Chromium 浏览器，同一业主账号在同一对话连续发送两轮咨询。
- [x] 对话 ID：`6d2d2f0b-da39-4585-9817-f5b7ac7a8c47`。
- [x] 首轮 Agent 回复物业费收费标准、账单周期/到期日并进入“等待业主”。
- [x] 次轮追问“刚才咨询的是哪一项费用、在哪里查看到期日”，Agent 正确回答“物业费”并说明查看账单详情，仍为“等待业主”。
- [x] AgentRun：`ec213328-ec3d-4a13-9391-43dd19336e6e`、`fc7d3c86-172e-4127-ab5e-604e634aa41b`，均 `SUCCEEDED`。
- [x] Java 审计两轮均为 `query-context → knowledge-search → reply-message`，全部 `EXECUTED`；该对话 `failed_task=0`。
- [x] 环境修复：Runtime 无显式代理时禁用 HTTPX `trust_env`，避免 Windows 系统代理将本机 Java 请求转成 502。

| 项目 | 结果 |
|------|------|
| 管理端首页 | Pending（人工） |
| Agent 控制与失败任务 | Pending（人工） |
| 审计查询 | Pending（人工） |
| 业主端 | Pending（人工） |
| 跨页面跳转 | Pending（人工） |
| 错误场景 | Pending（人工） |
| 移动端布局 | Pending（人工） |
| US-010 黄金场景十步 | API/Agent 步骤 1～9 已验证；步骤 10 待人工 |
| 真实 MiMo 与降级 | 当前代码连续两轮 MiMo 通过；其他降级路径待验收 |
| Chrome/Edge 兼容性 | Pending（人工） |
| **总体结论** | P010-01/03 当前代码复测通过；M8 其余浏览器人工 UAT、兼容性、缴费承诺及录屏仍待完成 |

### 2026-09-12 P010 自动收口

- [x] 代码提交 `e71b628` 完成 P010-02 工单验收、P010-04 业主房屋绑定、P010-06 两端退出和 P010-08 双数据库/启动首轮修复；后续 Review 修复见 P010 §16。
- [x] P010-05 知识来源逐字段数据链与 P010-07 新建工单入口通过既有实现和自动测试复核。
- [x] Java `clean verify` 693/693；P010 Java 专项与 Review follow-up 批量查询测试通过。
- [x] Python 113/113、ruff、mypy；Web 95/95、typecheck、lint、build；OpenAPI 与 Client 一致性沿用未改契约基线。
- [x] Java API、Agent Runtime、PostgreSQL 健康；property_app Flyway 24.4、agent_runtime checkpoints 表实查通过。
- [ ] 本节未执行人工浏览器点击、移动端、Chrome/Edge、缴费承诺、真实降级、录屏或签字，不能据此判定总体 UAT 通过。

负责人回来后的最小人工清单：

1. 管理端确认首页、工单验收通过/退回、Agent 控制/失败任务、审计筛选和对象跳转。
2. 业主端确认首页房屋绑定、知识来源展开、新建工单；管理端与维修端分别点击退出。
3. 用受限角色验证 403/404/重定向；确认无跨 Tenant 数据泄露。
4. 分别用 Chrome、Edge 检查桌面端，再以手机宽度检查布局。
5. 完成 US-010 第 10 步缴费承诺、真实降级恢复、录屏索引和负责人签字。

| 项目 | 2026-09-12 状态 |
|------|-----------------|
| 管理端首页 | 自动门禁通过；人工待验 |
| Agent 控制与失败任务 | 自动门禁通过；人工待验 |
| 工单验收与业主房屋绑定 | API/权限/隔离自动验证通过；人工页面待验 |
| 审计查询与对象跳转 | 既有自动验证通过；人工待验 |
| 业主首页、知识来源、新建工单 | 自动验证通过；人工待验 |
| 权限错误 | 自动安全测试通过；人工提示与跳转待验 |
| 移动端、Chrome/Edge | Pending |
| 缴费承诺、真实降级 | Pending |
| 录屏、签字 | Pending |
| **总体结论** | **自动部分完成；人工 UAT 未完成，M8/P009/P010 保持 Active** |

### 2026-09-12 独立 Review follow-up 自动证据

- [x] `881f9dd` 修复 Checkpoint 最小权限：agent_role DML=true、Schema CREATE=false、连接 property_app 被拒绝；Runtime 活跃连接为 agent_role。
- [x] 注销接口失败时保留认证状态并提示重试，避免旧 HttpOnly Session 经路由守卫恢复后造成“假退出”。
- [x] OwnerAccount 列表改为整页批量读取绑定，新增测试验证不再逐账号查询。
- [x] Delivery Plan、P010 canonical 编号、UAT 前置勾选和 P009 页面状态已同步修正。
- [x] 代码 follow-up 独立复审 Approved（0 Blocking/P1/P2）。
- [x] 文档 follow-up 独立复审 Approved（0 Blocking/P1/P2）。
- [ ] 人工浏览器 UAT、录屏和签字仍未执行。

### 2026-09-13 桌面浏览器人工 UAT 与缴费承诺

- [x] 管理端首页、Agent 暂停/恢复、失败任务接管/重试、审计筛选/详情及对象跳转均由验收人逐页确认。
- [x] 业主账号房屋绑定、业主首页摘要、知识来源展开、新建报修、维修接单/处理/完工、管理端验收关闭均通过真实页面完成。
- [x] 管理端与维修端注销均成功返回登录页；ROLE-002/004/005 的审计域裁剪、页面访问与重定向符合预期；随机 UUID 显示统一不存在提示。
- [x] Chrome 与 Edge 桌面端完成知识引用及主要页面检查；真实 MiMo 正常路径、无效凭证失败任务与恢复路径均有页面/审计证据。
- [x] 缴费承诺最终通过真实消息和 Agent Tool 落库。账单 `BILL-20260913-000003`，PaymentPromise `dbacdb0c-89db-4599-8d3d-8021d53f3d90`，承诺日期 `2026-10-20`，金额 `221.25`；父 CUSTOMER_SERVICE Run `2a88540c-bd96-42e6-896c-dccbfd421154`、子 COLLECTION Run `68cd6008-8527-4a6b-aa29-1df0e7fa02c3` 均 `SUCCEEDED`。
- [ ] 该承诺当前为 `RECORDED` 且尚未到期；到期创建跟进 WorkItem 已有自动测试覆盖，本轮未通过改时钟或直改数据库冒充人工到期验证。
- [x] UAT 中发现并修复：治理表格操作列遮挡、审计筛选框宽度、客服到催缴的可信身份交接、催缴当前消息 grounding、日期/金额规范化及承诺金额上限校验。回归证据见 `evidence/P009-M8-evidence.md`。
- [x] Review follow-up 自动门禁：Java 受影响专项 101/101、最终完整 714/714；Runtime 133/133 + ruff/mypy；Web 98/98 + typecheck/lint/build；OpenAPI v1.1.6 与生成 Client 一致。
- [ ] 移动端布局人工检查按验收人决定暂记 Pending。
- [ ] 正式录屏索引与验收人签字 Pending；因此本次不把 P009/P010 或总体 UAT 标记完成。

| 项目 | 2026-09-13 状态 |
|------|-----------------|
| 管理端、业主端、维修端桌面页面 | 通过 |
| Agent 控制、失败任务、审计及对象跳转 | 通过 |
| 工单闭环与缴费承诺登记 | 通过；承诺到期跟进未到期，沿用自动验证 |
| 权限错误与统一不存在提示 | 通过 |
| Chrome/Edge 桌面兼容性 | 通过 |
| 移动端布局 | Pending（验收人明确暂记） |
| 录屏、签字 | Pending |
| **总体结论** | **桌面浏览器与缴费承诺通过；总体 UAT 仍 Pending** |

### 2026-09-14 移动端人工 UAT

- [x] Chrome 与 Edge 均以 390×844 视口登录 ROLE-001、ROLE-004、ROLE-005，并检查登录页及管理端/维修端/业主端共 14 个关键页面；14/14 的文档根节点均为 `clientWidth=390`、`scrollWidth=390`，无页面级横向滚动或 5xx/页面脚本错误。
- [x] 业主端：首页、报修、账单、对话列表均正常；底部导航可进入报修与账单；新建报修弹窗宽 359px（左右各约 16px）；账单详情抽屉宽 351px；对话可进入详情且输入区可见。
- [x] 维修端：首页可进入“我的维修工单”；详情弹窗宽 359px；长详情容器 `844/1079px`，可滚动 235px 到底部。
- [x] 管理端工单和审计表格保持容器内独立滚动：工单 `clientWidth=156/scrollWidth=890`、审计 `397/1250`，均可实际设置 `scrollLeft=120`。
- [ ] 管理端导航失败：390px 视口仍固定显示 220px 侧栏且没有折叠/抽屉入口，主内容只剩约 170px；首页卡片、筛选项和表格被严重挤压。登记 `P010-09`。
- [ ] 审计详情抽屉失败：固定宽 560px，在 390px 视口中的边界为 `left=-170/right=390`，左侧字段被裁切。登记 `P010-10`。
- 测试环境准备：既有脱敏 UAT 业主账号密码与记录不一致，使用 seed-admin 仅重置该虚构账号测试密码后继续；未提交报修、消息、缴费或状态变更。
- 原始报告和截图保存在本机 `C:\Temp\property-agent-mobile-uat\`；未发现密钥、Token、真实个人数据或后端异常。

| 项目 | 2026-09-14 状态 |
|------|-----------------|
| 业主端移动布局与交互 | 通过 |
| 维修端移动布局与交互 | 通过 |
| 管理端表格独立滚动 | 通过 |
| 管理端折叠导航 | **失败（P010-09）** |
| 管理端审计详情抽屉 | **失败（P010-10）** |
| Chrome/Edge 移动兼容性 | 结果一致 |
| **总体结论** | **移动端 UAT 未通过；待修复 P010-09/10 后复测** |

### 2026-09-14 移动端修复复测

- [x] P010-09：767px 以下管理端侧栏改为离屏导航；390px 视口默认边界 `left=-220/right=0`，点击“菜单”后为 `0/220`，点击“关闭”或选择“审计查询”后恢复 `-220/0`。
- [x] P010-10：审计详情抽屉改为 `min(560px, 100vw)`；390px 视口实测边界 `left=0/right=390/width=390`，字段和关闭入口完整可见。
- [x] Chrome 与 Edge 各执行 5 项真实浏览器检查，均 5/5 通过；文档根节点 `clientWidth=390/scrollWidth=390`，管理端主内容宽 374px，审计表格仍可独立滚动至 `scrollLeft=120`，无页面脚本错误或 5xx。
- [x] 1440×900 桌面回归：侧栏仍为 220px、移动菜单按钮隐藏、审计详情抽屉仍为 560px。
- [x] Web 全量 101/101、typecheck、lint（0 error/43 个存量 warning）和 build 通过。

| 项目 | 修复复测状态 |
|------|--------------|
| 管理端折叠导航（P010-09） | 通过 |
| 管理端审计详情抽屉（P010-10） | 通过 |
| Chrome/Edge 390×844 | 各 5/5 通过 |
| 桌面布局回归 | 通过 |
| **移动端最终结论** | **通过** |

### 2026-09-14 P010-11 缴费承诺确认复核

- [x] 新普通咨询从 OWNER 消息到 AGENT 回复耗时约 7 秒，证明当前客服回复、轮询与气泡展示链正常。
- [x] 旧承诺对话实查 5 条承诺消息均无 AGENT 消息，确认问题不是“接口已有消息但前端漏显示”。
- [x] `record-payment-promise` 修复后自动验证来源对话可信房屋约束账单，同租户跨房屋返回防枚举 404 且零承诺/零确认；承诺与确定性确认同事务成功；确认失败整体回滚；业务拒绝无假确认；幂等重放不重复。
- [x] ROLE-005 公开详情 API 返回包含账单号、日期和金额的确认消息，并显示 WAITING_OWNER。
- [x] 未取消旧承诺或直改数据库；通过公开管理 API 新建 `SMOKE-1789372672` 房屋、绑定及账单 `BILL-20260914-000004`，业主发送明确承诺后约 11 秒收到确定性确认，状态为 `RESULT / WAITING_OWNER`。Chrome 390×844 DOM 可见性通过，截图：[`screenshots/P010-11-payment-promise-confirmation-20260914.png`](screenshots/P010-11-payment-promise-confirmation-20260914.png)。临时财务账号已停用，业务记录保留审计轨迹。

### 2026-09-14 P010-12 缴费承诺到期接线复核

- [x] 自动验证从生产 `collection_daily_scan` 入口触发 `RECORDED → DUE` 并回写 followUpTaskId。
- [x] 连续执行两次扫描只产生一个稳定 businessKey 的 `COLLECTION` WorkItem。
- [x] 顺序扫描及强制缴费并发均通过：最终承诺 `FULFILLED`、关联 WorkItem `DONE`，并留存 `WORK_ITEM_COMPLETED` 审计。
- [x] Collection 51/51、受影响 65/65；完整门禁 Java 718/718、Python 130/130、Web 101/101 及 OpenAPI/Client/静态/构建全绿。
- [x] 真实日期到期前基线已准备：通过公开 API 创建独立房屋、正式账单和当日承诺，未改系统时钟或直接写业务数据。

| 对象 | 到期前基线 |
|---|---|
| 房屋 | `SMOKE-DUE-1789379722` / `083bff41-784f-498a-bd8c-435c017825da` |
| 账单 | `BILL-20260914-000005` / `0c40ea4d-ce21-42dd-b8fc-f915599cc7b3` |
| 承诺 | `f9c3fc1f-ce61-475d-9ff9-701aa6fb45c0`，日期 `2026-09-14`，金额 `25.00`，状态 `RECORDED` |
| 对话 | `72543b9d-7a00-44ad-a434-287e2c514d99`，`RESULT / WAITING_OWNER`，OWNER/AGENT 各 1 条 |
| 到期待办 | `followUpTaskId=NULL`，稳定 business key 对应 WorkItem 数量 `0` |
| 账单基线 | `CONFIRMED_UNPAID`，未缴 `25.00` |
| 每日扫描任务 | `fdabd2d3-7214-440a-ba7c-c24f5cf7b1e7`，`PENDING`，`2026-09-15 09:00 Asia/Shanghai` 可执行 |
| 截图 | [`screenshots/P010-12-before-due-20260914.png`](screenshots/P010-12-before-due-20260914.png) |
| 截图 SHA-256 | `84CC496867E68D7ADA2EAA1B4909DE3CF50C7D797C53751258428D246B00CFFB` |

- [x] 2026-09-15 09:00 后已执行真实日期人工复核，未改系统时钟或直接更新业务表。

| 实测阶段 | 真实结果 |
|---|---|
| 到期扫描 | Java 启动后生产 Worker 于 `2026-09-15 10:08:00 Asia/Shanghai` 领取既有每日扫描任务并置为 `SUCCEEDED` |
| 承诺到期 | `f9c3fc1f-ce61-475d-9ff9-701aa6fb45c0`：`RECORDED → DUE`，`followUpTaskId=b8495d11-d9a0-4d15-a737-ef12de259226` |
| 到期待办 | `b8495d11-d9a0-4d15-a737-ef12de259226`：`COLLECTION / PENDING`，稳定 business key 唯一 |
| 创建审计 | `WORK_ITEM_CREATED / SUCCESS / → PENDING`，事件 `f286964b-d621-4094-af18-e8f25b6d652a` |
| 正常缴费 | 通过公开 `POST /payments` 登记 `25.00`，Payment `7ba74183-e248-464a-b7e4-a11ebecc0bcf`，目标账单未缴变为 `0.00`、状态 `PAID` |
| 缴费联动 | 承诺进入 `FULFILLED`（version 3），关联 WorkItem 进入 `DONE`；公开 API 与数据库一致 |
| 完成审计 | **失败**：按 WorkItem ID 查询 `WORK_ITEM_COMPLETED` 返回 0 条；日志虽记录 `work_item_completed`，但审计表与管理端均无事件 |

- [x] 第一阶段 `DUE + PENDING + WORK_ITEM_CREATED` 通过。
- [x] 第二阶段业务状态 `FULFILLED + DONE` 通过。
- [ ] 第二阶段 `WORK_ITEM_COMPLETED` 审计未通过，登记 `P010-15`；真实日期总体复核保持失败，修复后需重新验证审计写入。

| 截图 | SHA-256 |
|---|---|
| [`screenshots/P010-12-due-work-item-created-20260915.png`](screenshots/P010-12-due-work-item-created-20260915.png) | `6FFE91BA87189BEFF09D076452B32CB3CD6F7559F33EE40E8DBB12C107A7DB34` |
| [`screenshots/P010-12-paid-fulfilled-done-20260915.png`](screenshots/P010-12-paid-fulfilled-done-20260915.png) | `0A9425162FA64A68B6EB3BF71569BC2B3729AF3B12E96DA50BEE0AD3E67E2A48` |
| [`screenshots/P010-12-missing-work-item-completed-audit-20260915.png`](screenshots/P010-12-missing-work-item-completed-audit-20260915.png) | `1322E65336145B8009EEFFB07547D1276DDB8224521551D550E647811A95ECF2` |

### 2026-09-15 P010-15 修复复核

- [x] 公开 `POST /payments` 集成测试先复现 `PAID + FULFILLED + DONE` 但完成审计为 0。
- [x] WorkItem 完成路径改为在当前事务内直接追加 `WORK_ITEM_COMPLETED`，避免 `BEFORE_COMMIT` 监听器中的嵌套事件丢失。
- [x] 修复后公开 Payment 正向断言唯一 `WORK_ITEM_COMPLETED / PENDING → DONE`；反向强制审计失败时，账单、Payment、承诺和 WorkItem 全部回滚。
- [x] 受影响回归 68/68：Billing Payment 10、Collection 51、WorkItem 单元 3、WorkItem PostgreSQL 4。
- [x] 统一 `npm run verify` 全绿：Java 731/731、Python 130/130、Web 102/102，OpenAPI/Client、typecheck、Lint、build 均通过。
- [x] 独立 Review Approved：无代码 Blocking/P1/P2；唯一 P2 文档缺口已由 Quality Spec v1.3.10 补齐公开 Payment 入口及审计失败整事务回滚要求。
- [ ] 原真实样本已终态，缺失历史事件不追补；当前无第二个 `DUE + 未缴 + PENDING` 样本。下一次自然到期样本缴清后，需在管理端人工确认唯一完成审计并补截图。

**验收人签名：** ________________
**日期：** ________________
