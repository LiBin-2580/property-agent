# P016-B04-23.c 定向复审准备材料
> 状态：设计定向复审、M4验证、独立代码Review及M5负责人功能/视觉验收均已通过；等待PR Review/CI与合并 | 2026-10-12

- 基线：branch codex/p016-b04-23c-conversation-to-work-order，HEAD b755509。负责人本轮仅授权D1～D5设计/契约传播及单文件Git例外，不授权业务编码、Migration执行或提交/推送/合并。
- 上轮独立Review：Changes Required；端口/关系/99字符/单事务方向成立。此文件是定向复审入口和范围记录，不是独立Reviewer通过报告，也不复制Child全文。
- 入口：[Child Spec](../../tasks/completed/P016-B04-23c-conversation-to-work-order.md)、[父ExecPlan Phase6](../plans/completed/P016-admin-api-implementation-roadmap.md)、[OpenAPI](../06-api-contract.yaml)。

## 定向问题与修复证据

| 上轮问题 | 修复 | 独立复审应核查 |
|---|---|---|
| Major 1 三处顺序冲突 | Child §4.3唯一B0～B8表；§5/§8及PRD/Domain/API/Quality均引用 | 当前访问门禁先行；同Key异载荷优先；新/过期Key先状态、后来源指纹、最后当前资格；六项D2组合是否有唯一结果 |
| Major 2 缺省/null混同 | category仍optional/nonnullable，缺省内部null、显式JSON null400、空串独立；无Backend trim | allOf继承B01约束与未来输入presence校验；hash与落库同值，不改变B01输入范围 |
| Minor 1 Agent取证错误 | 仅Child历史取证文字纠正，不修改Agent实现 | 禁止Agent私有入口仍成立；不把旧注释当createdByType事实 |
| Non-blocking 清理隔离 | 保留23.c99字符/合格envelope条件及23.b91字符不误删用例 | 24h/60秒/5分钟目标均为设计批准，运行SLA未验证；来源永久hash不清理 |
| D3 回源兼容 | 管理详情source可选object/null；客服workOrderSources可选数组，条目必含workOrderId/no/sourceMessageId | 正常升级GET返回null/[]；旧响应/23.b快照缺字段兼容；relatedObjects与同一授权来源集合一致；Owner/Repair不变 |
| D4 技术/计划 | 沿用已成立端口/关系/事务设计，父Roadmap补PLANS最小执行章节，核查最大V30后登记V31设计占用 | FK能保证归属/发送方，可变资格须持锁；同步Task与BEFORE_COMMIT Run回滚；实施前版本重查；本轮无代码/Migration |
| D5 追踪例外 | .gitignore仅放行这一份Child，正常add不force | ls-files确认Child已跟踪，其他tasks/evidence仍被忽略；本轮无提交 |

## 当前Readiness

D1～D5业务决定已确认并传播，Design Ready=是；负责人已批准Coding Ready并授权编码。M1～M3已实施。M4全量验证、固定版本安全扫描、最新JAR隔离HTTP、真实PostgreSQL并发/权限/回滚/清理回归及独立代码Review均通过。M5负责人功能/视觉验收待完成；PR CI/合并门禁尚未运行。

## 复审范围

- .gitignore
- tasks/completed/P016-B04-23c-conversation-to-work-order.md
- tasks/P016-B04-customer-service-knowledge.md
- docs/02-v1-prd.md
- docs/03-product-design.md
- docs/04-domain-model.md
- docs/05-system-design.md
- docs/06-api-contract.yaml
- docs/08-quality-spec.md
- docs/traceability-matrix.md
- docs/plans/completed/P016-admin-api-implementation-roadmap.md
- docs/CURRENT.md
- docs/00-index.md

B04主Spec本轮允许同步但仍是ignored本地材料，D5不将它一起加入Git；其本轮变更仅限23.c状态/Phase入口/决策记录。当前文档/契约检查结果在本轮完成后补于下节；正式Client产物尚未重生成，不宣称check:client通过。

## 静态检查结果

- OpenAPI v1.1.46：npm.cmd run check:openapi --registry=https://registry.npmmirror.com，退出0；68条warning。原契约在相同本地Redocly下也退出0且68条warning，无新增数量；x-doc/info版本一致。
- Schema静态断言10/10：category省略/显式null/空串/字面量null、源必填、nullable source及来源summary必填；6个Owner/Repair工单Schema与原契约完全相同，两个新增详情字段optional。此检查不证明Backend已拒绝null或完成回源。
- 使用当前项目配置与本地openapi-ts 0.99.0在系统临时目录分别生成修订前/后Client，最终命令均退出0；类型差异仅ConversationWorkOrderSourceSummary、WorkOrderConversationSource、ConversationDetailResponse、WorkOrderDetailResponse，无删除export。首次相对input命令退出1（被识别为注册表简写），改绝对路径后恢复，不记录为首轮PASS。
- 正式packages/api-client产物未修改，未运行会写正式产物的check:client，不宣称其通过。正式生成/确定性及受影响客户端验证留获授权实施M1。
- 本轮修改/回归清单22处既有Java/Web路径存在；新增文档链接未断。父Batch的4处已归档旧链接在本轮前已断，保持不扩大修复，复审使用当前Child/父Roadmap入口。
- D5执行普通git add仅Child；git ls-files成功，Child的check-ignore -q --no-index退出1（未忽略），父Batch退出0（仍忽略）；tasks下无其他新可追踪文件，evidence保持忽略。其他文档未暂存，未Commit/Push/Merge。
- git diff --check及git diff --cached --check退出0；apps/packages业务/正式Client无工作区或暂存diff。无Java/Vue/Python实现写入、Migration文件/数据库操作或业务功能测试。

## 本地材料可追溯摘要

父Batch本轮仍被忽略，仅同步23.c状态、Phase行和决策记录。其原状态为2026-10-09待解阻，现状态为23.c设计Ready/编码待复审；23.c Candidate/Phase行已指向批准D1～D5和现有Child，其他Candidate不扩范围。复审不依赖旧Batch链接，权威规则以Active文档及受跟踪Child为准。

## M4 实施与独立代码Review证据（2026-10-12）

- `npm run verify --registry=https://registry.npmmirror.com` 通过：Maven 全量 1026/1026、Python 130/130，Web/小程序检查及生成 Client 验证通过；OpenAPI 有 68 条既有 warning。真实索引未因临时 Client 比较而改动。
- 定向真实 PostgreSQL 测试通过：`ConversationIntegrationTest` 51/51、`StaffConversationIdempotencyRetentionIntegrationTest` 9/9、`ConversationWorkOrderSourceMigrationTest` 1/1、`StaffConversationIdempotencyRetentionSchedulerTest` 1/1。覆盖双连接并发、资格竞争、权限/双域、审计/来源/工单/同步副作用回滚、V31历史错域消息升级兼容以及23.b/23.c清理隔离。
- 最新 JAR 在一次性 PostgreSQL 18.4 隔离库完成真实 HTTP：登录200；首次转单201；同键同载荷201且 `Idempotency-Replayed=true`；同键异载荷409 `IDEMPOTENCY_CONFLICT`；新键同来源异四字段409 `DUPLICATE_KEY`；无会话访问401；管理工单详情和客服会话详情200且 source、workOrderSources、relatedObjects 一致。数据库核对仅1条工单、1条来源关系。隔离容器与 JAR 已停止，项目持久容器未停止。
- 独立代码Review曾指出 V31 对全量历史 Message 添加复合外键会阻断已有错域历史行升级，以及23.b清理异常会跳过23.c；已移除历史全表约束，来源新行仍受双域复合外键约束，并拆分清理异常隔离。复审代理确认两项关闭，未发现其他M4代码阻塞。
- 固定版本工具在项目外临时目录安装并确认可执行（osv-scanner 2.5.0、Gitleaks 8.30.1）后，`npm run verify:security` 通过：OSV Scanner 显示 `No issues found`；Gitleaks 扫描完整 Git 历史的 478 个提交、约 14.21 MB，显示 `no leaks found`。运行使用当前 Windows 工作区和正式门禁脚本，未修改扫描配置或业务文件。Node 输出一条 `DEP0190` 弃用警告，但命令退出码为 0。
- `git diff --check` 通过；未执行 Migration到用户数据库、commit、push或merge。负责人M5功能/视觉验收仍待完成。

## M5收口（2026-10-12）

负责人确认交付页面无问题，M5功能/视觉验收通过。关联来源转单及本轮并入的工单详情人工派单修复均按定向自动化证据交付；M1～M4独立代码Review与验证结论如上。PR Review与CI由GitHub跟踪，未通过前不合并。
