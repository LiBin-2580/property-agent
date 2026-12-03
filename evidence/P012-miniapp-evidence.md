# P012 微信小程序验证证据

## P012-1 Session + CSRF 认证 PoC

- 日期：2026-09-20
- 验收人：纵向业务负责人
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

## P012-5 维修工单

- 日期：2026-09-21
- 待接单样本：`WO-20260301-001`，通过正式派单 API 分配给 `demo-repair`。
- 首次人工走查：列表、详情和接单通过，工单由“待接单”进入“处理中”；记录进度选图后上传失败。
- 失败截图：`screenshots/P012-5-repair-progress-upload-failure-20260921.png`。
- 诊断过程：小程序先增加 `uni.compressImage` 归一和真实错误提示，复验仍返回 500，截图见 `screenshots/P012-5-repair-progress-multipart-limit-before-20260921.png`。进一步取证确认原图约 7.1 MiB、微信压缩后约 3.8 MiB；业务契约允许 10 MiB，但 Spring 未配置 multipart 时默认单文件仅 1 MiB，请求在进入控制器前被拒并由全局兜底误报为 500。
- 最终修复：`spring.servlet.multipart.max-file-size=10MB`、`max-request-size=91MB`，业务层继续校验单文件 10 MiB、最多 9 张、MIME 和文件头；超限统一映射为 `400 INVALID_FILE`。使用微信生成的同一张 3.8 MiB JPG 真实 multipart 上传已返回 201。
- 2026-09-21 14:22 微信人工复验通过：上传处理图片后保存进度，再上传完工图片并提交完工，页面进入“待验收”，不再显示进度/完工操作按钮。
- 通过截图：[P012-5 维修完工待验收](screenshots/P012-5-repair-completed-awaiting-inspection-20260921.png)。SHA-256：`A16CBE216FE2AD9E9236D1FA5DAEEAA72F0DFC049ED1BE76B90928991DA63E0E`。
- 后台只读核对：工单 ID `aaaaaaaa-5000-0000-0000-000000000001`，状态 `PENDING_INSPECTION`，版本 `3`；14:22:14 上传 3,788,064 字节 JPEG，14:22:15 写入 `PROGRESS_RECORDED`（内容 `9`）；14:22:47 上传 3,249,636 字节 JPEG 并写入 `COMPLETED / IN_PROGRESS → PENDING_INSPECTION`（摘要 `6`）。总附件数为 4，其中 2 张来自此前诊断上传、2 张来自本次微信人工操作。
- 验收范围：列表/详情、接单、处理图片、进度保存、完工图片和提交完工主链路通过；“待验收”不等于物业已验收关闭。拒单、版本冲突提示的微信人工抽查也已通过，见下方补证。
- 验证口径：此前完整 Java 734/734 在 multipart 上限和异常映射修复前运行；2026-09-21 最终代码已完成 Java 740/740（0 failure/error/skip），真实 HTTP 10 MiB 成功、10 MiB + 1 byte 正确拒绝且无副作用。
- 拒单/冲突补证：实际页面处理函数回归、Testcontainers 安全/状态/并发测试、真实 API 抽查均通过；独立本地样本 `WO-20260921-000007` 最终回到待派单且原维修账号无法访问，原因已留存。详细发现、修复、命令和结果见 [最终 Review 记录](P012-5-final-review-20260921.md)。平台自动化仍因工具问题未完成，后续改由用户真实点击复验。
- 微信人工版本冲突通过：`WO-20260921-000008` / `e0ad1a3d-fe2c-48ac-be34-9fee91d302e3` 在页面保留版本 1、后台版本 2 时拒单返回 409，展示“工单状态已变化，已刷新”并关闭旧表单、加载新时间。截图见 [人工版本冲突通过](screenshots/P012-5-wechat-manual-version-conflict-20260921.png)；后台只读核对仍为版本 2 / 待接单，无拒单记录或原因，未产生错误副作用。
- 微信人工正常拒单通过：用户再次提交后返回列表，截图见 [正常拒单返回列表](screenshots/P012-5-wechat-manual-reject-return-list-20260921.png)。后台只读核对版本 3 / 待派单、分配人员为空，恰有一条拒单记录，原因“该类型需重新派单，UAT拒单验证”完整保留；原维修账号全部 5 条列表中无此工单，旧详情返回 404。主链路待验收工单未变化。P012-5 维修工单验收收口，P012-6 交付检查未由本轮替代。

## P012-6b 交付收口复核（2026-09-27）

- 正式微信 MP4 尚未提供或归档；当前证据仍只有截图、API/数据库核对和人工 UAT。搜索仓库及登记 worktree 未发现 P012/小程序录屏文件，因此尚无文件名、实际路径、时长、日期或 SHA-256 可登记。
- PR #43 已于 2026-09-22 以 `bccdce5` 合入 main，`npm run verify` 与 `verify:security` check 成功；但 GitHub formal reviews 查询返回 0 条 review、0 条 `APPROVED`、无 requested reviewer。项目文档中的 Review 通过记录需维护者确认，不能由自动测试或自 Review 替代。
- PR #49 head `751b65b` 的统一验证与安全检查成功，并于 2026-10-02 由项目负责人以 `8358a092` 合入 main；2026-10-03 项目负责人在 PR Conversation 明确确认 Review 通过并同意 ADR-017 转 `Active`。Review 补证完成，普通评论不伪写为 GitHub formal `APPROVED` review。
- PR #50 首次统一验证成功，但安全扫描因新公告 `braces@3.0.3 / GHSA-vfj7-8cjw-p6xm` 失败；该包只由 DCloud 构建链传递引入且当前无修复版本。确切 GHSA ID 的限时例外已提议，ADR-017 v1.1.0 重新进入 Review，详见 [braces 安全 Review 记录](P013-braces-security-review-20261003.md)。
- 微信开发者工具人工点击和录屏仍是外部待办；不能用 Web 回退、静态截图或伪造数据替代。详细阻塞与七段操作见 [P012-6b 状态复核](P012-6b-status-20260927.md)。P012-6b 保持未完成，P013 保持 Active。
