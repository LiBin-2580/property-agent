# P012 微信小程序验证证据

## P012-1 Session + CSRF 认证 PoC

- 日期：2026-09-20
- 验收人：曾旭辉
- 环境：微信开发者工具 Stable 2.01.2510280、`touristappid`、本地 Java API `http://127.0.0.1:8080`
- 配置：本地演示勾选“不校验合法域名、web-view（业务域名）、TLS 版本以及 HTTPS 证书”；该配置不用于正式发布。

### 业主身份

1. 使用演示业主账号登录，页面显示“业主登录成功：张三，绑定房屋 1 套”。
2. 点击“验证会话”，页面显示“Session 有效：张三，13900001111”。
3. 点击“验证 CSRF 退出”，页面显示“退出成功：本地 Cookie jar 已清空”。

证据：

- `screenshots/P012-1-owner-login-20260920.png`
- `screenshots/P012-1-owner-session-20260920.png`
- `screenshots/P012-1-owner-logout-20260920.png`

### 维修身份

1. 使用演示维修账号登录，页面显示“维修登录成功：演示维修（ROLE-004）”。
2. 点击“验证会话”，页面显示“Session 有效：演示维修，ROLE-004 已确认”。
3. 点击“验证 CSRF 退出”，页面显示“退出成功：本地 Cookie jar 已清空”。

证据：

- `screenshots/P012-1-repair-login-20260920.png`
- `screenshots/P012-1-repair-session-20260920.png`
- `screenshots/P012-1-repair-logout-20260920.png`

## 结论

微信小程序运行时能够通过受限内存 Cookie jar 复用现有服务端 `SESSION + XSRF-TOKEN`，业主与维修 Principal 保持分区，状态修改请求可携带 CSRF Header。`BLK-P012-003` 关闭，允许进入 P012-2 基础 UI 与导航。

## P012-2 / P012-3 人工复验

- P012-2：业主/维修首页与分区导航通过；业主退出入口移出微信胶囊安全区后复验通过。
- P012-3：账单列表与详情、报修列表/创建/附件/详情通过。首次取消申请因 Java 缺失契约端点返回 404；补齐端点与 `canCancel` 后，用户于 2026-09-20 确认取消申请成功。旧种子工单无时间线时改为显示“暂无处理记录”。
- Java 回归：`WorkOrderIntegrationTest` 21/21 通过。

## P012-4 业主物业对话

- 日期：2026-09-20
- 环境：微信开发者工具 Stable 2.01.2510280，本地 Java API + Agent Runtime。
- 普通回答：业主发送“物业费怎么交”后，页面显示业主消息、客服 Agent 回答、“回答”标记与“引用依据”；对话状态收口为“等待业主”，页面不再持续显示处理中。
- 截图：`screenshots/P012-4-owner-agent-answer-20260920.png`。
- 结论：普通问题的提交、Agent 回答、终态最终刷新和引用展示通过；低置信度转人工仍待复验。
- 转人工首次走查：“嘿嘿嘿”触发后，数据库与 API 确认对话为 `WAITING_STAFF + AGENT_ACTIVE + RESULT`，Agent Run 为 `SUCCEEDED`，关联 `L3_CASE` WorkItem 为 `PENDING`；小程序顶部已显示“客服处理中”，但因只依赖 processingState 显示横幅，`RESULT` 终态下漏掉“Agent 已转人工”说明。
- 失败截图：`screenshots/P012-4-escalation-missing-banner-before-20260920.png`。增加 `WAITING_STAFF + AGENT_ACTIVE + RESULT` 的回归与横幅映射后，清理微信编译缓存并重新加载，页面显示“Agent 已转人工，物业人员将继续处理”。
- 通过截图：`screenshots/P012-4-owner-agent-escalation-20260920.png`。
- P012-4 结论：普通回答、引用依据、终态最终刷新、低置信度转人工及明确提示全部通过。
