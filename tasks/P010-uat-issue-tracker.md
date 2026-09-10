# P010 UAT 问题追踪表

**计划：** `docs/plans/active/P010-m10-uat-issue-fixes.md`
**来源：** M8 UAT 观察记录
**状态：** Active（P010-01/03 follow-up 最终独立 Review Approved，0 Blocking/P1/P2；当前代码连续两轮客服 UAT 已通过；完整 Java 仍有范围外 Worker 门禁阻塞，P010-02/04 与其他 P2 条目未完成）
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

## 执行门禁

1. P010 文档与本追踪表先完成 Review；未确认前不修改核心状态机、权限或数据库结构。
2. 先处理 P1：P010-01、02、03、04；P2 可并行但不得阻塞 P1 验证。
3. Agent 记忆（P010-01）和知识库传入 LLM（P010-03）属于高风险 Agent/状态链路，开始编码前通知项目负责人切换 `Sol High`。
4. 每个条目必须有最小回归测试；涉及 Agent/权限/数据的条目还要有真实链路或集成证据。
5. P1 全部通过后重新执行浏览器 UAT；UAT 通过后再录正式演示视频。
6. 未完成 UAT 前不得关闭 M8/P009，也不得把 P010 标记为完成。

## 状态

- [x] P010-01 客服 Agent 有界对话上下文（follow-up 最终复审 Approved；当前代码连续两轮 UAT 通过）
- [ ] P010-02 工单验收按钮
- [x] P010-03 知识库结果进入 LLM（follow-up 最终复审 Approved；当前代码连续两轮 UAT 通过）
- [ ] P010-04 业主房屋绑定展示
- [ ] P010-05 对话知识来源展示
- [ ] P010-06 管理端/维修端退出
- [ ] P010-07 新建工单入口
- [ ] P010-08 双数据库文档

## 真实 UAT 补充记录（2026-09-10）

- 同一虚构业主对话连续完成两轮：首轮咨询物业费收费标准和到期处理，次轮以“刚才咨询的是哪一项费用”验证上下文记忆。
- 两轮页面均显示 Agent 回复并进入“等待业主”，未回退“待处理”。
- Java 日志两轮均为 `query-context`、`knowledge-search`、`reply-message` `EXECUTED`，对应 AgentRun 均为 `SUCCEEDED`；无 `create-work-item`。
- 对话：`c8055c67-dd8b-4a8c-9b8b-fd9601e68126`；两次 AgentRun：`df8aa821-d92f-40da-83a6-fa54dad85258`、`17c0b349-8ae2-4358-b97e-de57c50bad9c`。
- 本次 UAT 是有效历史证据；后三轮 follow-up Review 共关闭 4 P1/3 P2 并最终 Approved。当前修复的二次 UAT 记录见下节；P010-02、P010-04 及其他 P2 条目仍未完成，P010、M8/P009 不得归档。

## 当前代码连续两轮 UAT（2026-09-10）

- 使用真实 Chromium 浏览器、同一业主账号和同一对话 `6d2d2f0b-da39-4585-9817-f5b7ac7a8c47`。
- 首轮与第二轮均显示客服 Agent `回答`，对话状态均为“等待业主”；第二轮回答识别并复述“物业费”，并说明从账单详情查看到期日。
- Java 工具审计：两轮均为 `query-context → knowledge-search → reply-message` 且 `EXECUTED`；AgentRun `ec213328-ec3d-4a13-9391-43dd19336e6e`、`fc7d3c86-172e-4127-ab5e-604e634aa41b` 均 `SUCCEEDED`；该对话 `failed_task=0`。
- UAT 前修复了 HTTPX 读取 Windows 系统代理导致本机 Java 502 的环境问题：未显式设置代理时 `trust_env=false`，显式代理仍可用。
