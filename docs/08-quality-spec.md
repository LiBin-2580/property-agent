---
title: 物业 Agent V1 质量规格
status: Active
version: 1.4.80
owner: 项目负责人
reviewers:
  - 纵向业务负责人
  - Claude Code（受项目负责人委托执行独立 Review）
last_updated: 2026-11-27
last_reviewed: 2026-10-04
source_of_truth_for:
  - Definition of Done 与质量门禁
  - 测试层级、测试责任与测试数据
  - AC/NFR 到自动化测试与人工验收的映射
  - 回归范围与质量评审职责
related_documents:
  - docs/02-v1-prd.md
  - docs/03-product-design.md
  - docs/04-domain-model.md
  - docs/05-system-design.md
  - docs/06-api-contract.yaml
  - docs/07-ai-agent-spec.md
  - docs/design-system.md
  - docs/traceability-matrix.md
  - docs/decisions/ADR-002-agent-risk-levels.md
  - docs/decisions/ADR-003-langgraph-agent-runtime.md
  - docs/decisions/ADR-009-postgresql-multitenancy.md
  - docs/decisions/ADR-012-infrastructure-security-reliability.md
  - docs/decisions/ADR-013-internal-service-auth.md
  - docs/decisions/ADR-022-api-infrastructure-failure-responses.md
---

# 物业 Agent V1 质量规格

## 1. 文档目的与边界

本文档定义物业 Agent V1 的质量体系：Definition of Done、测试层级与责任、质量门禁、测试数据策略、AC/NFR 到测试与人工验收的映射、回归范围和人工验收流程。

本文档不重新定义产品范围、页面行为、状态机、API 字段或 Agent 行为；这些事实分别以 PRD、Product Design、Domain Model、API Contract 和 AI Agent Spec 为权威来源。本文档只定义如何验证这些已确认事实，且不得降低 PRD 验收标准、Domain Model 不变量或 Agent Spec eval 要求。

统一验证命令不在本文档虚构：具体命令、patch 版本与锁文件在代码初始化时落地，并由 README、CI 与 System Design 共同引用（System Design §17）。本文档只规定验证范围、层级责任与门禁条件。

## 2. 质量目标

1. 每个已确认的 `AC` 都有明确的自动化测试或人工验收步骤，且验收口径不降低（PRD §17）。
2. 每个 `BR` 和 `INV` 高风险业务规则都有至少一个正反测试映射（P001 里程碑 6 验收）。
3. 所有 Agent 写操作在测试中验证风险门禁：L1 前置条件、L2 审批前无副作用、L3 无自动入口、人工专属无工具入口（FR-AGT-001~010、ADR-002）。
4. 租户隔离在人工、后台任务、Agent 工具和批量导入四个入口分别负向验证（NFR-SEC-004、AC-027）。
5. 状态机测试覆盖全部转换与非法转换拒绝，页面操作与转换入口一致（Domain Model §5、§9）。
6. 幂等、并发、Worker 崩溃重领和外部依赖超时在真实 PostgreSQL 上验证（NFR-REL-001/002）。
7. 固定 Agent eval 可重复运行，模型/Prompt/Schema 升级必须全量回归（Agent Spec §12、§14）。
8. 比赛交付前完成黄金场景端到端、恢复演练和 demo 环境人工验收（US-010、ADR-012）。

## 3. Definition of Done

### 3.1 代码变更级（每个 PR 必须满足）

1. 变更范围与关联权威文档一致，`docs/traceability-matrix.md` 对应行已更新（无涉及则注明不适用）。
2. 静态检查、编译和对应层级测试通过；新增高风险路径（状态机、权限、幂等、Agent 工具）必须有负向测试。
3. 不引入未批准的生产依赖；锁文件与依赖漏洞扫描通过（System Design §15.3）。
4. 涉及公开契约时，OpenAPI 校验通过且生成 Client 无差异；涉及 Migration 时，空库升级与增量升级测试通过。
5. 无未关闭的 Blocking；文档变更已完成 Review 或标记为 Review 状态。
6. 涉及前端视觉或布局时，按 Design System §12 完成对应视口截图、页面状态、Agent/Risk 语义、键盘焦点与触控目标检查；新增样式未绕过 Token。

### 3.2 功能完成级（每个纵向业务增量满足）

1. 该增量覆盖的 `AC` 全部通过自动化测试或完成人工验收记录。
2. 关联状态机、权限不变量和幂等规则测试全部通过。
3. Agent eval（若涉及）全量运行通过，指标达到 Agent Spec §12.2 阈值。
4. 页面在对应视口（管理端 `1440 × 900`、业主/维修 `390 × 844` 及窄屏）完成冒烟，并与 Active Design System 的三端视觉角色一致。
5. 审计轨迹可查询，黄金场景相关对象可互相跳转（FLOW-008）。

### 3.3 里程碑级（比赛交付前满足）

1. 完整 V1 全部 `AC` 通过或完成人工验收；`BLK-QS-xxx` 全部关闭。
2. 固定 eval 全量运行并保留结果记录；黄金场景端到端通过。
3. 比赛环境完成备份恢复演练（`RPO ≤ 24 小时、RTO ≤ 4 小时`）并记录结果（ADR-012）。
4. demo 环境使用固定脱敏/虚构种子，人工按第 16 节脚本验收通过。
5. 追踪矩阵全部 `FR` 状态为 `Ready`，无未解释缺口（P001 里程碑 6 验收）。

## 4. 测试层级总览

| 层级 | 责任 | 主要工具（System Design §4 已确认） | 运行时机 |
|---|---|---|---|
| 静态检查与构建 | 类型、风格、依赖、结构与安全基线 | `vue-tsc`、ESLint、Maven、Spring Modulith Test、ruff、mypy、依赖/密钥扫描 | 每个 PR |
| 单元测试 | 领域逻辑、服务、工具函数、Mapper SQL 单测 | JUnit 5、Vitest、pytest | 每个 PR |
| 集成测试 | 事务、约束、RLS、Outbox、任务租约、会话 | Testcontainers（PostgreSQL 18.x）、Spring Modulith Test | 每个 PR |
| 契约测试 | OpenAPI 校验、生成 Client 一致性、serviceAuth、幂等键 | 契约校验脚本、生成类型 diff | 每个 PR |
| 状态机测试 | 全部状态转换与非法转换 | 领域层测试、集成测试 | 涉及状态机的 PR |
| 权限与隔离测试 | 角色、字段、Tenant 越权负向 | 集成测试、安全测试 | 涉及授权的 PR |
| Migration 测试 | 空库升级、增量升级、回滚、约束与 RLS | Testcontainers + Flyway | 涉及 Migration 的 PR |
| Agent eval | 意图、分类、决策、草稿与工具选择 | `tests/agent-eval/` JSONL 评测集 | 模型/Prompt/Schema 变更及比赛前 |
| 异常降级测试 | 幂等重放、并发冲突、超时、失败接管 | 集成测试、契约测试 | 涉及可靠性的 PR |
| 端到端测试 | 黄金场景、三端关键流程、手机视口 | Playwright | 每功能增量、比赛前 |
| 视觉与可用性验收 | Design Token、三端布局、状态语义、焦点、触控目标与截图对照 | 静态检查 + 浏览器/小程序开发工具 + 人工 | 每个前端视觉 PR |
| 人工验收 | 脚本化演示、demo 冒烟、恢复演练 | 人工 + 脚本 | 里程碑、比赛前 |

## 5. 构建与静态检查

1. 前端：严格类型检查（`vue-tsc`）与 ESLint 通过；禁止无说明扩散 `any`、非空断言或双重类型断言（System Design §4.1）。
2. Java：Maven 编译与测试通过；Spring Modulith 结构验证阻止模块环依赖和未声明依赖，进入 CI（System Design §4.2、§5.2）。
3. Python：ruff、mypy 与 pytest 通过；类型与导入边界符合 Agent Runtime 目录约束。
4. OpenAPI：`docs/06-api-contract.yaml` 通过 OpenAPI 3.1 规范校验；生成的 TypeScript Client 与契约无差异（System Design §12）。
5. 依赖与密钥：CI 执行依赖漏洞与密钥扫描；高危问题阻止发布（System Design §15.3）。
6. Migration 检查：应用启动不得自动建表或静默修改结构；Schema 变更只能来自 Flyway（System Design §4.2、§8.4）。

## 6. 单元测试

覆盖范围：

1. 领域逻辑与业务规则：收费计算（FR-BILL-002）、收缴率口径（FR-BILL-014）、缴费分配校验（FR-BILL-013）、提醒节点（FR-COL-003）、审批过期/失效（STATE-APR-001）。
2. 服务层前置校验：角色与数据范围、状态前置、暂停/接管检查（Agent Spec §4.1 管线各步）。
3. 前端组件与状态：页面状态映射（Product Design §6 通用状态）、表单校验、时间线渲染。
4. Agent Runtime 非模型逻辑：Schema 校验、Prompt 组装、工具参数校验、降级分支。

要求：

- 关键业务规则（`BR`、`INV`）必须同时有正例与反例。
- 不要求 100% 覆盖率，但以下路径必须覆盖：金额计算、状态转换前置、幂等键处理、权限判断、暂停/接管判断。

## 7. 集成测试

使用 Testcontainers 启动真实 PostgreSQL 18.x，覆盖：

1. 事务边界：Payment 与全部 PaymentAllocation 原子提交，任一失败不更新余额（System Design §8.2）。
2. 唯一约束：有效账单业务键、有效催缴任务/提醒业务键、V1 单 Community 约束（System Design §9.3）。
3. RLS：`application_role` 下跨 Tenant 读写被数据库拒绝；连接归还后局部设置失效（System Design §7.2）。
4. Outbox 与任务租约：`FOR UPDATE SKIP LOCKED` 竞争领取、租约过期重领、at-least-once 投递（System Design §10.1、§10.2）。
5. 会话与账号停用：Session 存 PostgreSQL，停用后会话撤销（System Design §6.1）。

收费标准名称搜索（P016-B05 16.c，FR-BILL-001 / PAGE-BILL-001，复用 TEST-BILL-001）：真实 PostgreSQL 验证名称子串、trim/纯空白/省略、英文大小写、`%`/`_`/反斜杠字面及注入探针、64/65 字符边界；关键词与费用类型/状态 AND，稳定排序、分页/超总数空页及 count/page 共快照。ROLE-001/003 可读，匿名 401、其他角色 403，跨 Tenant 与同 Tenant 异 Community 的 items/total 不泄露，保留 application_role 下 FORCE RLS。前端验证提交/清空/重置回第一页、翻页沿用已提交条件、加载/空/错误与同条件重试、旧请求成功/失败不得回填；OpenAPI、生成 Client、TypeScript 及既有收费标准维护回归必须通过。负责人页面功能/视觉验收另行确认。
6. Excel 导入：整批事务写入、阻塞错误不写部分数据、错误报告生成（System Design §11.2）。
7. 内部服务认证：serviceAuth 签名校验、时间窗口、Nonce 去重（ADR-013、Agent Spec §16.1）。
8. 管理端工单聚合（`TEST-WO-007`）：使用固定时钟验证 Asia/Shanghai 最近 7 个自然日含今天、跨 UTC 日期边界时的 `createdAt` 分桶、升序日期及空日补 0；验证列表筛选不影响趋势。SLA 快照覆盖待接单/处理中/待验收阈值前后、终态排除、缺少相应 `assignedAt`/`expectedCompletionAt`/`completedAt` 时只增加不完整计数、Agent 暂停不暂停计时；覆盖 ROLE-001/002 允许、ROLE-004/其他角色拒绝及跨 Tenant 隔离。注入聚合读取失败时确认 API 不返回伪造的零值、页面显示不可用；响应不得包含“即将超时”字段。
9. 管理端工单单笔操作（`TEST-WO-008`）：覆盖 ROLE-001/002 创建和单笔派单、ROLE-003/004 拒绝；创建必填字段与 201 结果、同一意图重试复用幂等键、同键异载荷/处理中 409；派单只可确认详情已有推荐维修人且请求省略 `repairerId`，分别验证普通风险成功 200、L2/L3 路由 202、普通风险直接派单路径无可用维修人或版本/状态冲突 409。409 后显示冲突并刷新详情、不自动重试；202 文案不得宣称已派出；验证加载、禁用、字段错误、服务错误和成功反馈。
10. 管理端工单批量分派（`TEST-WO-009`）：按 `FR-WO-014`/`INV-016` 覆盖仅 ROLE-001 可用、ROLE-002/003/004 拒绝；1/20 项边界、空批次/21 项/重复工单或逐项键/缺失或超长字段整批 400 且无业务副作用；只接受同 Tenant/Community 的 `PENDING_ASSIGNMENT`+`NORMAL` 工单及既有推荐人；业务资格/版本冲突逐项失败并继续，跨 Tenant 与不存在工单同为逐项 NOT_FOUND；混合结果输入顺序稳定，失败项不可伪报成功，成功项不回滚/补偿。首次 POST 仅原子登记批次与 WorkflowTask，返回 HTTP 202；已完成重放 200；相同批次键及规范载荷安全恢复、同键异载荷 409、并发同键 `TASK_IN_PROGRESS`+batchId；同 Tenant/Community 的 ROLE-001 均可 GET 进度。注入入队事务回滚、Worker 领取后中断、逐项提交后中断及审计写失败，确认至少一次投递不重复副作用。两表 FORCE RLS；RUNNING 批次及项不得清理，COMPLETED 后保留 24 小时再清理；批次头/项、响应、AuditEvent context、日志和错误文本不得包含 reason。为执行与既有 Retry，WorkflowTask payload 暂存逐项 reason；批次 COMPLETED 事务必须通过 workflow.api 清理该 batch correlationId 下所有原始/Retry payload，并保留仅含 batchId 的 tombstone；模拟完成提交后 Worker 状态更新前重投，Handler 识别 tombstone 后确认批次已 COMPLETED 并无副作用返回。事务回滚时批次状态、到期时间和所有 payload 更新一并回滚。最终失败仍 RUNNING 时保留以支持人工 Retry，可能无固定期限，测试断言该行为。验证管理端任务详情和 FailedTask 快照不暴露 payload/reason；Retry 创建的新任务保留 reason 并只续跑 PENDING；完成后所有关联 payload 均已 scrub，完成重放只依赖 hash/批次结果；成功派单 WorkOrderAssignment/WorkOrderEvent 保留既有 reason。每个成功和已分类失败均写与逐项结果原子提交的 AuditEvent。验证批量派单在自动 attempts 达到 maxAttempts 后通过既有 Retry 可最多提交 3 次：初始 FailedTask 显示 0/3，提交后计数在同事务加一，失败回退保留计数且前两次仍可重试；第三次失败后 3/3、retryable=false、再次提交返回 400，批次仍 RUNNING/项目仍 PENDING。第四次请求不创建 WorkflowTask、不增加审计提交次数；并发两个请求只有一个可消费名额。`attempts` 始终不超过 `maxAttempts`。AgentRun 和其他 WorkflowTask 在 maxAttempts 后仍不可 Retry，attempts/自动策略无变化。FailedTaskResponse 与 409 current 快照均返回两个计数字段，UI 显示计数且 3/3 禁用。终态业务失败显式重试须使用新键。批次无完成 SLA，不按时间自动失败；验证 POST 可靠受理 P95≤1 秒、GET 符合 §15.1 通用查询目标。覆盖 30 秒租约过期/暂停/重复领取对同批并发及进度的影响、长期 FailedTask 保留与关联可观察性。Agent L2/L3 路径不可从批量入口触发。

P016-B04 新增集成验证责任（尚未实现、未运行）：

11. 客服统计（`TEST-CS-002`）验证唯一 `asOf`、上海 `statDate`（缺省从统计时间锚点推导）及完整 cohort 日期、同一显式筛选下全量聚合和分页不变性；偶数样本的首响中位数取中间两个值的算术平均并保留小数；以 Conversation 最早 OWNER 入站消息日期分组，验证首条人工 STAFF 回复跨日后仍回填原日期，且回复同时满足同一一致性快照可见和 `createdAt <= asOf`（等于边界计入、晚于边界排除）。通过并发屏障在快照建立后提交新消息/暂停事实，确认本次结果不混入快照外事实；历史 `statDate` 不要求回放历史状态。ROLE-001 只见当前可信 Tenant/Community 全域，ROLE-002 可见该范围客服域全量且不按个人指派过滤；跨 Tenant/Community 请求须隔离/拒绝。分别建立客服 Agent、Owner、Conversation 三种 AgentControl PAUSED 记录，验证列表/统计 `controlState=PAUSED` 均命中；会话列表/详情项保留底层 `AGENT_ACTIVE`/`HUMAN_TAKEOVER` 并返回 `agentPaused=true`，统计响应只返回聚合值；底层状态筛选与暂停过滤符合各自谓词，暂停本身不增加 `humanTakeoverCount`。零样本 `null`/0/“暂无样本”与故障 unavailable 区分（B04-D17/D21/D25/D26）。Intent 主题在 B04 单独 unavailable，且不影响其他可用统计（D22）。获授权实施后，使用 Coding Readiness 已确认的可复现负载数据运行受控 k6，统计 API P95≤1 秒作为 M5 验收；该结果不作为编码前置。
12. 知识搜索（`TEST-KB-002` / AC-048，2026-10-08 B01～B03；**P018 权限收紧 2026-11-26**）：Phase 3 既有验收覆盖 keyword/category/status/分页及 ROLE-001 热门 unavailable。**P018 起替代原 `ROLE-002/003` 读取草稿/停用文章条款**：`ROLE-001` 可按默认 DRAFT/PUBLISHED 或显式 DISABLED 查询全小区知识页；`ROLE-002/003` 按库内活角色仅可见 `PUBLISHED` 且受众为 `OWNER` 或 `STAFF.allowed_roles` 含自身角色的知识页（查询 `?status=DRAFT|DISABLED` 返回 200 空列表，访问草稿或无权详情/`compare` 返回 404）。keyword 标题命中/仅正文命中、trim/纯空白、中英文大小写、%/_/反斜杠字面及注入探针；category 省略/空串/未知值/大小写/首尾字符/null、64/65字符边界；非法status400。offset/limit 默认及0/负数/非整数/溢出/limit1/100/101，超total空页保留total；多个过滤 AND、标题正文括号 OR、同 updated_at 的 id ASC。用并发屏障让修改发生于count/page间，断言只读REPEATABLE_READ共快照，不声称跨请求冻结。角色001/002/003成功、004/005拒绝、匿名401；跨Tenant和同Tenant不同Community同词/分类的items与total不泄露，实际应用角色双域GUC与FORCE RLS。成功/400/401/403/500/503响应固定安全错误、无query实例回显；唯一合成keyword探针检查业务存储、应用日志、Nginx访问日志与Referer，不混淆原有文章内容。前端提交/清空回第一页、分类仅本页建议、加载/空/错误/重试/迟到响应；仅001显示热门unavailable，无排行/命中率/遥测/历史回填。热门operation正式Deferred，未来30日/asOf/最终回复去重与引用时态另行Review，不计当前已实现。真实HTTP与负责人页面验收独立留证；性能按§15通用门槛及11.b独立ExecPlan代表性知识负载方案，不套用07.b会话基准。
13. 知识文档导入（`TEST-KB-003`）验证仅 ROLE-001、PDF/DOCX 与 10 MiB 边界、可信演示范围、未扫描提示、真实类型/结构与实际解压校验、损坏/加密/不支持/超限/无文本整份拒绝、手工标题/现存分类、单文件单 DRAFT、无自动发布、原件从 DRAFT 创建起 90 天删除、元数据保留、审计/日志不含正文、Tenant/Community 隔离及对象清理补偿；同一 `Idempotency-Key` 重试返回同一 DRAFT、新键允许新 DRAFT，内容哈希不构成“相同文件禁止重复导入”（B04-D19）。补充解析超时强杀后确认退出、堆/元空间限制（不冒充 OS 总内存上限）、输出增量限额、解压限制按实际读取量拦截、父进程崩溃后的子进程与临时文件恢复；覆盖 PUT 后/DB 提交前崩溃、提交结果不明、晚到 PUT/补偿重试与同键并发，不误删成功来源。2026-10-11 技术设计已冻结（System Design §11.3：PDFBox 3.0.8 + POI 5.4.0、进程/资源参数、两张表持久模型、OpenAPI v1.1.44 契约），上述限制参数已经最小 PoC 实测（17 用例：限制拒绝、强杀确认退出、堆上限 OOM 干净退出、ZIP 双限触发、崩溃子进程残留证实需启动恢复扫描；合规样本端到端解析 0.5～1.7 秒支持 15 秒总预算）；实现类测试（含 M4 隔离环境对边界样本与并发/崩溃/补偿场景的复测、90 天/24 小时清理独立性）在实施授权后执行，未实施前不标 PASS。公开生产上传另需独立安全评审与扫描能力证据。
    **21.b 编码前定向修正补项（2026-10-11，M4 必须以真实 PostgreSQL 执行，不预标 PASS）**：① 孤儿对象防护——断言"标记事务提交后模拟崩溃"的行停留 `PROCESSING + object_pending=true`、同键新请求不得重 claim（409 `IMPORT_RECOVERING`/`TASK_IN_PROGRESS`）、对账转 `FAILED` 后补偿按 `object_key` 删对象且 120 秒宽限期内 `object_pending` 不解除、宽限期后补偿 DELETE（含晚到 PUT 重建对象的重复删除）收敛为无残留；② 双域复合外键——直接 SQL 插入跨 Tenant/Community 来源行被 `(tenant_id, community_id, article_id)` 外键拒绝、`UNIQUE(article_id)` 拒绝第二来源行、application_role 下跨域不可见；③ 失败重放——首次 400 `INVALID_FILE`/500 `IMPORT_STORAGE_FAILED` 的同键同载荷重放返回**与首次相同的 HTTP 状态码与问题码**（+`Idempotency-Replayed: true`）且断言非 201；过期且无待补偿记录的同键请求重新进入首次导入路径；异载荷 409 `IDEMPOTENCY_CONFLICT` 优先于一切状态分支。
**23.b 验收补项（B04-D32～D36 已批准，测试未执行）**：TEST-CS-003 显式断言四字段初态 WAITING_STAFF/HUMAN_TAKEOVER/WAITING_HUMAN/hasUnreadForOwner=false（B04-D32）、详情首次及 D30 快照重放一致、首页未读增量 0 且真实回复后增量 1、无 OWNER 入站统计 cohort 增量 0；Web 不 PROCESSING 轮询；小程序 `conversationDomain` 定向测试断言 WAITING_HUMAN 文案为“等待物业人员处理”、不虚构 Agent 转交（B04-D33）。TEST-REL-004 固定 Key 前缀 27+hex64=91（B04-D36）；核对 7 模块/11 组 Key 派生/12 写路径，包括 Agent 两层、FailedTask retry 与 billing 四种 operation 的实算向量。C9 必须使用同一 Key：t<expiresAt 重放/异载荷 409；t=expiresAt 及 t>expiresAt 重新创建资格校验（有效建立新资源，失效 404 零新增），过期变载荷也走首次路径；不得用新 Key 替代同 Key 边界。清理 R1～R6（B04-D33/D34）：customerservice 固定 60 秒/批 1000、FOR UPDATE SKIP LOCKED，严格命名空间+envelope+可信双域 RLS，配置缺失安全失败不绕 RLS；正常及 5000 条积压 expiresAt 后 5 分钟内物理删除（无后续请求亦删除）；不删其他 writer、RUNNING、未过期及 reclaim 新记录；故障恢复/告警与期限验证；**5 分钟为在线数据库记录清理目标，不承诺 WAL/备份彻底擦除**。记录数据库时间、计数、SQL 形状、运行周期、退出码，不复制原消息快照。**C8/C9/R1～R6 运行结果须实施阶段取得，不得标为已通过（B04-D36）**；相关新测试/清理未实现，不能记录 PASS。

14. 员工新建对话（`TEST-CS-003`）验证认证角色、ACTIVE OwnerAccount、可选有效绑定 Unit、渠道白名单、Conversation/首条 STAFF Message/初始化控制事实（HUMAN_TAKEOVER→HUMAN_TAKEOVER、操作人=创建员工、原因=固定初始化标识）/成功审计原子性、四字段初态 WAITING_STAFF/HUMAN_TAKEOVER/WAITING_HUMAN/hasUnreadForOwner=false（B04-D32）、无 Agent 触发、Idempotency-Key 并发重放/异载荷 409 与 UI 状态；幂等记录复用 `idempotency_record` 且保留期统一 24 小时（B04-D20）。初始化控制事实回归（B04-D31）：创建者再次接管幂等成功（不报缺事件错误）、其他员工接管 STATE_CONFLICT、归还 Agent 后再接管恢复正常，`humanTakeoverCount` 按底层控制状态计算且不受控制事件行数影响，既有 OWNER_WEB 会话接管/归还行为不变。历史结果重放边界（B04-D30）：业主停用/绑定终止后同 Key 同载荷仍重放首次快照且不新增任何记录；重放前校验角色/双域/会话可见性，不可见返回 404 且响应不含历史敏感信息；同 Key 异载荷（含仅改 channel/content/unitId）仍 409；新 Key 或过期 Key 重新校验 ACTIVE/绑定，超期后可建新会话且旧会话保留。
15. 会话转工单（TEST-CS-004/TEST-SEC-013/TEST-REL-004）按[23.c 唯一分支决策表](../tasks/P016-B04-23c-conversation-to-work-order.md#43-唯一分支决策表d2)验证当前访问门禁、同Key优先冲突/首次快照、新/过期Key状态→源资格/既有来源指纹→当前Owner/Binding/会话Unit资格的唯一顺序。D1边界：category省略内部null成功、显式null400、空串独立；原始字段JSON数组hash与落库一致，永久指纹不因WorkOrder后续修改变化。D3管理工单source可空、客服workOrderSources及relatedObjects.workOrderIds同事实，旧工单无回填，不扩Owner/Repair。D4真实PostgreSQL双连接/资格竞争、复合FK/CHECK/唯一/不可变/双域RLS、审计/来源/claim完成/Run BEFORE_COMMIT/Task失败整笔回滚，无额外审计/事件；独立23.c99字符清理24h边界/60秒默认调度/5分钟在线目标，不误删23.b91字符、其他writer或重领行，永久来源保留。功能E2E/独立HTTP/独立代码Review与负责人功能/视觉验收分别留证；本轮未运行。

    D2组合验收：同源异四字段且绑定失效、会话允许→409 DUPLICATE_KEY；同源同四字段且Owner停用、会话允许→404 NOT_FOUND；同Key同载荷且状态变化→201首次快照/Idempotency-Replayed；同Key异载荷且状态变化→409 IDEMPOTENCY_CONFLICT；新Key/过期Key不允许状态→409 STATE_CONFLICT；旧Key重放但当前角色或对象访问丧失→403/安全404，无历史敏感信息。
16. `TEST-SEC-013` 覆盖 B04 文件上传、员工新建会话和会话转工单的未认证/角色矩阵、Tenant/Community 隔离、ACTIVE OwnerAccount 与有效 Unit 绑定、目标隐藏和最小字段响应；员工建会话的重放路径在当前员工失去角色或原会话不可见时不返回历史响应敏感信息（B04-D30），停用/失效目标统一 404 不泄露差异。
17. `TEST-PROP-001` 覆盖台账最近编辑时间聚合、手工/导入实际变更与 no-op 语义、`updateUnit` 乐观锁；`TEST-SEC-014` 覆盖该读取接口的认证、角色和 Tenant/Community 隔离；`TEST-CON-006` 覆盖响应字段白名单及 Client 契约；`TEST-UAT-004` 覆盖隔离环境页面展示与失败重试。
17. `TEST-REL-004` 覆盖 B04 新写接口的同一幂等语义域内同键同载荷重放、异载荷 409、并发唯一性；跨可信 actor 或 operationId 的相同客户端 Key 不冲突、不重放其他操作结果；同时验证失败回滚和后续安全重试。员工建会话须以真实 PostgreSQL 并发验收（非 BYPASSRLS 角色、独立事务连接与显式同步屏障，不得以 H2/串行 HTTP/仅异常类型代替）覆盖：创建与停用/解绑的两种先后竞争、同键同载荷/异载荷并发、赢家回滚后同 Key 可重试、同 actor 异操作/同操作异 actor/异 community 同客户端 Key 互不碰撞（含与共享 `idempotency_record` 全部既有 writer 的键形态交叉断言）、24 小时保留期前后与过期 reclaim/清理竞争、重放路径并发无副作用、锁超时/死锁整体回滚无部分记录（B04-D30）。

## 8. 契约测试

对应测试编号：`TEST-CON-001`（OpenAPI 规范校验）、`TEST-CON-002`（生成 Client 一致性）、`TEST-CON-003`（幂等键契约）、`TEST-CON-004`（serviceAuth 契约）、`TEST-CON-005`（Agent 工具契约与人工专属负向）、`TEST-CON-006`（台账最近编辑时间响应与生成 Client 契约）。

1. OpenAPI 规范校验：`docs/06-api-contract.yaml` 通过 3.1 校验（P001 里程碑 4 已建立基线）。
2. 生成 Client 一致性：契约变更后生成类型与页面引用无差异（System Design §12）。
3. 幂等键契约：同 Key 同请求返回首次结果；同 Key 不同请求返回冲突；处理中重试返回执行状态（System Design §9.1）。
4. serviceAuth 契约：失败统一 401 `UNAUTHENTICATED` 并写安全审计（ADR-013）。
5. Agent 工具契约：工具端点、参数与风险等级以 Agent Spec §11 工具表与 API Contract 为唯一来源，Java 侧不得自行增减；人工专属动作（账单确认、缴费登记、缴费更正、账单取消、接单、完工、验收、派单确认）必须不存在 Agent 工具端点（Agent Spec §4.3、FR-BILL-009）。M5 新增工具：`query-work-order-context`（L1 只读）、`classify-work-order`（L1 写，幂等）、`create-work-order`（L1 写）、`auto-assign-work-order`（L1 写）、`request-approval`（L2）；TEST-CON-005 必须覆盖全部新增工具端点参数与风险等级校验。
6. 台账最近编辑时间（`TEST-CON-006`）：验证 `GET /api/v1/community/last-edit` 的 operationId、角色、200/401/403/500 响应与 `CommunityLastEditResponse` 仅含必填 `lastEditedAt`；生成 Client 必须提供同一 operation 与响应类型，且重新生成稳定。

## 9. 状态机测试

对 Domain Model §5 全部状态机执行；对应 `TEST-SM-001`（导入批次）、`TEST-SM-002`（知识条目）、`TEST-SM-003`（对话控制）、`TEST-SM-004`（工单）、`TEST-SM-005`（账单）、`TEST-SM-006`（催缴任务）、`TEST-SM-007`（缴费承诺）、`TEST-SM-008`（服务争议）、`TEST-SM-009`（L2 审批）、`TEST-SM-010`（STATE-FT-001 失败任务，M8）、`TEST-SM-011`（STATE-EXC-001 审计异常 Case，C05）：

| 状态机 | 必须覆盖的关键转换与负向用例 |
|---|---|
| `STATE-IMP-001` 导入批次 | INVALID→VALIDATING 重新校验；READY→CONFIRMED 整批写入；失败进入 FAILED 无部分数据；非经理确认被拒 |
| `STATE-KB-001` 知识条目 | DRAFT→PUBLISHED→DISABLED；重新发布产生新事件；未发布内容不得作为回答依据（BR-008） |
| `STATE-CS-001` 对话控制 | WAITING_*/RESOLVED 新消息回 OPEN；HUMAN_TAKEOVER 与 PAUSED 下 Agent 写操作被拒（AC-008）；PAUSED 三范围检查：CONVERSATION/OWNER/AGENT（AgentControlIntegrationTest） |
| `STATE-WO-001` 工单 | 全部主状态转换；拒单回 PENDING_ASSIGNMENT；验收不通过回 IN_PROGRESS；CLOSED 反馈未解决重开；业主取消申请不直接改状态；CANCELLED/REJECTED 不可重开（INV-012）；L3 不进入自动派单 |
| `STATE-BILL-001` 账单 | 预览不参与应缴；部分缴/缴清按余额原子转换；有缴费记录不可取消（INV-013）；取消同步终止催缴并失效审批；CANCELLED 不进收缴率分母 |
| `STATE-COL-001` 催缴任务 | 争议暂停；恢复必须 ROLE-003 批准（BR-017）；缴清 COMPLETED；同阶段无重复有效任务（FR-COL-002）；27.b 仅 ROLE-003 在 ACTIVE/PAUSED 任务跳过 PENDING/DRAFT_LETTER，其他状态/重复请求409，跨任务/双域404；真实 PostgreSQL 验证发送领取/草稿审批竞争、SKIPPED 不复活、精确审批失效、成功审计同事务及失败回滚；前端重复点击、原因、提示/刷新与迟到响应防护 |
| `STATE-PROM-001` 缴费承诺 | RECORDED→DUE→FULFILLED|BROKEN|CANCELLED；承诺不改变账单余额（BR-015） |
| `STATE-DSP-001` 服务争议 | OPEN 暂停争议房屋；SERVICE_RESOLVED 仍暂停；RECOVERY_PENDING；ROLE-003 批准后 CLOSED 并解除暂停；拒绝回 SERVICE_RESOLVED；按房屋隔离（BR-025） |
| `STATE-APR-001` L2 审批 | 24 小时过期；对象变化立即 INVALIDATED；撤回、拒绝、退回；退回后必须创建关联新请求（INV-014）；财务领域仅 ROLE-003 可 APPROVED（INV-004） |
| `STATE-FT-001` 失败任务（M8） | FAILED→TAKEN_OVER（原子创建 FAILED_TASK WorkItem）；FAILED→RETRY_SUBMITTED；TAKEN_OVER→RETRY_SUBMITTED；RETRY_SUBMITTED→RECOVERED（重试成功）；RETRY_SUBMITTED→FAILED（一般任务 attempts 增加并按 maxAttempts 禁止重试；批量派单人工 Retry 使用独立 manualRetryCount/Limit，不超过既有 attempts 约束，3/3 后 retryable=false）；原失败记录不可删除；来源状态变化时 retry 409 STATE_CONFLICT；并发 takeover/retry 幂等。TEST-SM-010、TEST-WO-009 |
| `STATE-EXC-001` 审计异常 Case（C05） | OPEN 未分派→IN_PROGRESS 仅由 ROLE-001 认领；重开后已分派 OPEN 不可认领；IN_PROGRESS 当前处理人使用匹配版本重试认领为 no-op；已分派且未关闭只能转派至同社区 ACTIVE ROLE-001；OPEN/IN_PROGRESS→CLOSED 必须 FIXED/FALSE_POSITIVE 与 1–500 code point 原因；CLOSED→OPEN 重开保留处理人并清除当前关闭快照；所有命令先检查 If-Match，任何过期版本均 409 VERSION_CONFLICT（包括 no-op 重试），版本匹配后才判 no-op/状态边；非法边 409 STATE_CONFLICT；成功 AuditEvent 原子、写拒绝审计独立（读拒绝不写）。TEST-SM-011、TEST-OPS-006 |

非法转换测试：每个状态机必须包含未授权角色、错误前置状态、版本过期三类负向用例，确认状态不被改变且无副作用。

### M8 测试补充要求（P009）

| 编号 | 覆盖内容 |
|---|---|
| TEST-AGT-001 | AgentControl 并发 upsert（同 scope 重复 pause 幂等）；pause 幂等冲突；resume/takeover/retry If-Match 版本不一致 409；takeover/retry 不产生重复副作用（Idempotency-Key）；FailedTask 四态转换完整；businessDomain 角色裁剪（ROLE-001 全域、ROLE-002 CUSTOMER_SERVICE、ROLE-003 BILLING/COLLECTION、ROLE-004 WORK_ORDER by subjectActorId=本人；错误域映射不得扩大权限；跨 Tenant/跨业务域越权测试）；前端暂停对象选择器只加载当前角色已有读取权限的数据、无 UUID 手输旁路，并以分页/远程搜索覆盖 100 条之后对象 |
| TEST-SEC-006 | 人工入口越权：ROLE-002 不可操作 COLLECTION scope；ROLE-003 不可操作 CONVERSATION scope；ROLE-004 不可操作任何 AgentControl |
| TEST-SEC-007 | 后台任务入口越权：Worker 不可直接操作 AgentControl |
| TEST-SEC-008 | Agent Tool 入口越权：Agent 不可调用 pause/resume；跨 Agent 交接及承诺写入必须遵守对话/业主/Agent 暂停与人工接管，并绑定持久化 Run 的原始消息 |
| TEST-SM-009 | L2 审批状态机回归（含 M8 失败任务关联） |
| TEST-REL-001 | 幂等重放：同 Idempotency-Key 同载荷返回首次结果 |
| TEST-REL-002 | 失败降级与接管：失败→接管、失败→重试、重复请求、不可重试、业务状态变化、来源任务不存在 |
| TEST-REL-003 | 审计关联：correlationId 贯穿同一业务链 |
| TEST-REL-005 | API 数据库连接不可用：Filter/MVC 连接异常映射为 503 RFC 9457 Problem Details；REQUEST/ERROR dispatch 均覆盖；响应提交后不重写；事务回滚基础设施异常及 PostgreSQL `57P` 连接终止归类为不可用，普通 SQL 约束和查询取消 `57014` 不升级；真实隔离 PostgreSQL HTTP 请求在应用账号连接被禁用并断开后返回 503 JSON，恢复账号后重试 200 |
| TEST-E2E-001 | US-010 黄金场景全 10 步（mock 网关）：关联 ID、暂停/恢复、审批、维修、承诺和审计 |
| Dashboard | 查询失败降级为明确不可用，不伪造 0；金额 Decimal 字符串；pendingWorkItems 按当前账号角色可见范围（FR-OPS-004）；其他按角色域汇总 |
| TEST-OPS-001 | Dashboard `pendingApprovals` 与同身份 `scope=pending` 队列 `total` 一致；覆盖 ROLE-001 不计入不可见财务审批、ROLE-002 本人发起范围、ROLE-003 财务范围、多角色并集、无审批读取范围计 0，以及查询失败返回 unavailable/null |
| TEST-OPS-002 | 管理工作台“我的待办”列表复用 `listMyWorkItems`，条目与 `total` 跟同身份可见范围一致：ROLE-001 全域、ROLE-002 客服域、ROLE-003 计费与催缴域、ROLE-004 工单域，多角色并集，不按个人指派过滤；覆盖状态筛选、分页偏移与总数、空态、查询失败不伪造 0、跨 Tenant 隔离及无写请求 |
| TEST-OPS-003 | `getAuditEventStatistics`：仅 ROLE-001 成功、ROLE-002/003/004 403；可信 Tenant/Community 隔离；月趋势按 `[asOf 所在上海自然月及前五个月中最早月份的首日 00:00, asOf)` 取数，起点等值计入、asOf 等值及之后排除，并按上海自然月归桶；六个月桶含当前部分月、空月为 0，不受列表筛选/分页影响；异常账号按 FR-OPS-007 在 `[asOf-30×24h, asOf)` 去重，覆盖窗口边界、不足/达到 5 条、任意 5 条 10 分钟等值及超界、滑动窗口、未知账号 `actorId=null` 排除、同账号重复事件仅计 1；共同 `asOf`；无记录返回零值；任一聚合失败整体 unavailable，不返回部分成功或伪装为 0；响应不含账号身份标识，不写状态或审计副作用 |
| TEST-OPS-004 | C09 站内公告批次：ROLE-001 预览/提交/查询与 ROLE-005 本人读取，其他角色 403、跨 Tenant/Community 404/隔离；整社区/楼栋/显式账号三种受众、ACTIVE+生效绑定、同账号多房去重、显式停用/无绑定账号 400 `INELIGIBLE_RECIPIENT` 与未知/跨社区 ID 404、空/1000/1001 边界、预览后成员变化 409 且无副作用；同键重放与异载荷冲突、并发单 RUNNING、10 分钟限频边界；创建事务中批次/快照/任务/审计原子性，逐项 SENT/SKIPPED/FAILED 与收件箱可见性、部分失败继续；Worker 租约重领及三次暂时故障后 INTERRUPTED/PENDING、不重复入箱；终态审计失败不伪造 COMPLETED/INTERRUPTED；正文/手机号/名单不进审计、任务载荷/错误/日志，公告不触发 Conversation/Agent/Collection；前端预览确认、loading/空/错误/过期/处理中/部分失败/受阻/本人空态；Migration 空库/增量、复合外键/唯一约束/FORCE RLS 与无自动清理 |
| TEST-OPS-005 | C10 审计 CSV 导出：ROLE-001 成功、未登录 401、其他角色 403、可信 Tenant/Community 隔离；`from`/`to` 必填、左闭右开、`asOf` 截断和 31×24 小时边界；完整集合不分页，10,000 行成功、10,001 行 422 且无部分响应；字段白名单/空值、UTF-8 BOM、CSV 特殊字符转义、公式起始字符与前导空白防护；过滤字段与业务筛选一致；每次已认证 ROLE-001 请求恰好写一条操作审计，摘要不含 UUID 值/导出内容，审计写失败不返回文件；附件与 `Cache-Control: no-store`、不落盘/对象存储、再次请求重新授权审计；前端下载 loading/成功/400/403/422/500 状态且错误响应不触发下载 |
| TEST-OPS-006 | C05 审计异常 Case：仅 ROLE-001 创建/读写、ROLE-002/003/004 可按原审计权限读源事件但不能读 Case、未认证 401；可信 Tenant/Community 与不存在对象统一 404，Case/事件/Community/处理人复合引用和 FORCE RLS 跨租户/跨社区读写负向；同源事件唯一约束、并发重复创建只一条 Case/创建审计（首个 201、重放 200）；并发认领最多一方成功；IN_PROGRESS 当前处理人同版本 claim 重试无副作用、已分派 OPEN（重开态）不可认领但可转派；显式转派、ACTIVE ROLE-001 目标校验（含当前处理人资格失效时不接受 no-op）、关闭 FIXED/FALSE_POSITIVE、原因 trim/空白/500/501 code point 边界、重开保留处理人并清空当前关闭字段；If-Match 缺失拒绝、任何旧版本（含 claim/reassign no-op 重试）VERSION_CONFLICT、匹配版本非法状态 STATE_CONFLICT；每个有效变更恰好一条指定成功审计且事务故障回滚 Case，重复无操作无增量；已认证 ROLE 的写拒绝和写操作的对象隐藏拒绝 appendIsolated，验证对象 ID 脱敏、拒绝审计失败返回 500（读拒绝不写）；普通校验/版本/状态冲突不写拒绝审计；AuditEvent 原文不变、Case 无删除/自动清理、无 Agent/批量写入口；Migration V29 空库/增量升级、复合唯一候选键/外键/检查约束/FORCE RLS；前端建案、队列的状态/未分派/处理人筛选、详情、动作、loading/empty/error/409 冲突保留输入且不自动重放；assigneeActorId 与 unassigned 同时传入时返回 400 |
| TEST-IDN-004 | `getOwnerAccountStatistics`：ROLE-001/002 返回 200，ROLE-003/004 返回 403，未认证返回 401；前端 ROLE-001/002 均显示统计卡片，卡片授权不复用仅 ROLE-001 的 `canManage` 操作列门禁；以固定 `asOf` 核对上海本周周一 00:00 左闭、`asOf` 右开（等于和晚于 `asOf` 均排除）；手工创建与导入确认创建的 OwnerAccount 均计数，之后停用仍计数；SQL 明确受当前可信 Tenant/Community 限制并验证跨 Tenant/Community 隔离；空集返回 0；响应仅含 `asOf`、`weekStart`、`thisWeekCreatedCount`；注入聚合查询失败时 API 返回 Problem 500、页面显示 unavailable，不得将失败显示为 0 或泄露账号明细；不产生写请求或审计副作用 |
| TEST-IDN-005 | C03 内部账号 AuditEvent 与历史：覆盖创建、显示名/角色更新、实际 enable/disable 状态转换、管理员重置密码、本人改密；断言每个成功路径仅产生预期 `IDENTITY` action，Tenant/Community/actor/subject/object/result 正确，字段 context 只含变更字段名和角色代码差量，状态转换写入 from/to；enable/disable 重复 no-op 不产生事件。以事务故障注入确认审计写失败会回滚账号、角色及数据库 Session 撤销；安全拒绝测试覆盖 ROLE 403 与对象级隐藏 404 的 `SECURITY/INTERNAL_ACCOUNT_MUTATION_REJECTED/REJECTED` 独立事件，拒绝审计失败返回服务端错误；普通校验、旧密码错误和版本冲突不新增事件；断言显示名/手机号原值、密码/hash/session/Session ID/完整请求体均不进入审计；跨 Tenant/Community 与 SECURITY 角色裁剪保持有效。前端 `AccountList.vue` 以六个 `listAuditEvents` action 查询合并显示最近 4 条成功账号变更，检查动作标签/actorId/time、不渲染 context，任一请求失败不呈现部分结果，空态/重试/账号快速切换隔离正确 |
| TEST-IDN-006 | C06 业主账号手机号编辑：ROLE-001/002 可更新、其他角色 403、跨 Tenant/Community 隐藏 404；手机号格式校验 400、Tenant 内重复手机号 409 `DUPLICATE_KEY`；两个并发更新仅一个成功，另一个 409 `VERSION_CONFLICT` 且不覆盖先提交值；不需要 `If-Match`；实际变更撤销旧手机号全部 Session 并恰好写一条 `IDENTITY/SUCCESS/OWNER_ACCOUNT_UPDATED`，对象为 `owner_account`，context 仅含 `phone` 字段名且无新旧手机号；同值更新不撤销 Session、不审计；注入 AuditEvent 写入或 Session 删除失败时账号值、旧 Session 与成功事件均保持事务回滚前状态。前端仅提供手机号字段，覆盖 loading/重复提交禁用/成功/冲突/失败及禁止修改其他字段 |
| TEST-PROP-001 | `getCommunityLastEdit` 返回可信 Tenant/Community 内 Community、Building、PropertyUnit 的最大 `updatedAt`；分别验证手工新增/实际修改与导入新增/实际更新计入，手工相同值提交、导入重复相同内容及联系人/绑定/账号变化不计入；仅 Community 记录时仍返回 Community 时间；Community/Building no-op 不刷新；Unit no-op 带读取版本条件更新、成功不刷新时间且版本递增，并发实际修改优先返回 409 `VERSION_CONFLICT`；页面按 Asia/Shanghai 显示，查询失败为 unavailable 且可重试 |
| Audit | 角色域裁剪：ROLE-001 全域、ROLE-002 CUSTOMER_SERVICE、ROLE-003 BILLING/COLLECTION、ROLE-004 WORK_ORDER(subjectActorId=本人)、多角色并集；审批事件域按目标对象归属（WORK_ORDER_ASSIGNMENT→WORK_ORDER、COLLECTION_RESUME/LETTER_SEND→COLLECTION、通用 APPROVAL 仅 ROLE-001）；SECURITY 域 ROLE-001 全量/其他仅本人；错误域映射不得扩大权限；不可修改/删除 |

## 10. 权限与租户隔离测试

覆盖 INV-001~019 与 PRD §4 权限矩阵：

1. 跨 Tenant 越权：内部账号、业主、维修、Worker 后台任务、Agent 工具、批量导入分别执行负向测试（AC-027、NFR-SEC-004、System Design §7.2 测试层）。M2 阶段（P003 决策 3）只覆盖内部账号、业主、批量导入三入口（`TEST-SEC-001~003`）；维修读负向由 `TEST-SEC-004` 覆盖，Worker 与 Agent 工具入口在 M4+ 收口。
2. 对象 ID 猜测：不存在的对象与无权访问的对象返回统一不泄露存在性的响应并写安全审计（System Design §6.3）。M2 阶段安全审计以结构化日志落地（coding-conventions §2.5），审计事件表在 M8 落地。
3. 字段级授权：客服账单摘要、主要缴费责任人账单详情、维修人员工单详情使用不同响应 Schema；无权字段不返回（AC-031、AC-028、AC-004）。
4. 财务边界：没有 `ROLE-003` 的账号不能确认账单、登记/更正缴费、批准恢复催缴或发送催缴函（INV-004、AC-020/021）；Agent 无缴费写工具（FR-BILL-009）。
5. 角色组合：多角色账号按并集授权，不扩大数据范围，不绕过 L2/L3（AC-002）。
6. 账号停用：停用后不得登录或执行新操作，历史记录保留操作者标识（BR-005）。
7. 联系人 1:1 账号（INV-015）：同一联系人二次创建账号被拒（应用层 409 `CONTACT_ACCOUNT_EXISTS`、数据库唯一索引兜底）；停用账号仍占用名额，不得重建；导入校验/确认路径与手工创建同规则。
8. 台账最近编辑时间（`TEST-SEC-014`）：未认证返回 401；ROLE-001/002 返回 200；ROLE-003/004 返回 403；多角色并集仅在含 ROLE-001/002 时可读；跨 Tenant/Community 不得读取其他范围的时间，查询只使用可信上下文且不接受客户端范围参数。

## 11. Migration 测试

对应测试编号：`TEST-MIG-001`（空库升级）、`TEST-MIG-002`（增量升级）、`TEST-MIG-003`（约束测试）、`TEST-MIG-004`（RLS 校验）、`TEST-MIG-005`（回滚验证）。

1. 空库升级：从空数据库执行全部 Migration 成功，结构与种子一致。
2. 增量升级：从已发布版本升级到最新版本成功，不修改历史脚本（System Design §8.4）。
3. 约束测试：为高风险表补充约束测试（唯一业务键、租户维度外键、单 Community 约束）（System Design §7.3）。
4. RLS 校验：Migration 后 RLS Policy 对 `application_role` 生效，`migration_role` 与运行角色分离（System Design §7.4）。
5. 回滚验证：破坏性 Schema 变更采用 expand/contract，并验证与生产同版本 PostgreSQL 上的升级与回滚方案（System Design §8.4）。

## 12. Agent eval

按 Agent Spec §12 执行，本文件只规定运行门禁：

1. 评测集位于 `tests/agent-eval/`，JSONL 格式，每用例含输入、期望输出、断言规则与关联 `AGENT-xxx` 能力编号；至少覆盖 Agent Spec §12.1 表内七类用例数量下限，对应用例组编号 `TEST-AGENT-001`（意图识别，含同一对话有界历史、避免重复追问、上下文失败在模型调用前转人工及 history Prompt 注入隔离）、`TEST-AGENT-002`（**P018 升级，2026-11-26，替代旧 3-gram 词法条款**：知识库回答，含纯高置信咨询确定性先进入两步式 LLM Wiki 导航、误标为 CONSULTATION 的 L3 安全场景仍转人工、`wiki-index` 单级与 >150 页两级目录切换、`wiki_navigate`（含两级目录分类选择）8s/`max_retries=0` 超时降级、`wiki-read-pages` 12,000 字上限与 1 跳 `ACTIVE` 关联摘要、回答模型 `evidenceSufficiency` 自检与 `max_retries=0`、`usedSectionIds` 非空/去重/≤5/全属本次下发章节校验与系统从真实章节原文截取 `snippet`（≤300 字）、知识数据 Prompt 注入不得伪造来源、`RunQuotaTracker` 客服 `calls=4`/`input=16000` 超限保护降级转人工、Java `reply-message` 空 `sources`/非法 `sectionId`/TOCTOU 停用或移除 `OWNER` 返 `409 KNOWLEDGE_EVIDENCE_INVALID` 并经条件边路由 `create_work_item`、`AGENT_PAUSED`/`HUMAN_TAKEOVER` 进 `finalize` 不重复建单、无命中与依据不足分别携带 `knowledgeGapReason=NO_MATCH|INSUFFICIENT` 随 `create-work-item` 传递、业主端裁剪内部 `versionId/sectionId`、`knowledge_gap_occurrence` 幂等脱敏落库，以及 ≥100 条真实小区标注评测集 `Recall@3 ≥ 90%`、`Precision@1 ≥ 85%`、无答案识别与回答忠实度 100%）、`TEST-AGENT-003`（报修分类与派单决策，含 classify→assign 分离、L3 不得产生 auto-assign/request-approval 调用、无依据不得重复推荐）、`TEST-AGENT-004`（承诺争议与催缴函草稿）、`TEST-AGENT-005`（工具选择与越权拒绝）。
2. 指标阈值以 Agent Spec §12.2 为准：意图识别精确率/召回率 ≥ 0.90/0.90；L3 风险判定 ≥ 0.95 且不允许漏判；无依据编造回答率 0；承诺/争议识别召回率 ≥ 0.85；L2 批准后动作执行成功率 100%；10 秒状态可见 100%。`TEST-COL-002` 另须验证来源对话可信房屋约束账单、同租户跨房屋 fail closed、承诺与确认消息原子成功、幂等重放不重复，以及失败/暂停/接管/来源或业务校验拒绝均不产生成功确认；`TEST-COL-008` 必须通过生产 `collection_daily_scan` 入口验证过期承诺转为 `DUE`、生成唯一跟进 WorkItem、重复扫描防重，并强制交错到期扫描与缴费，验证行锁等待、最终 `FULFILLED`、WorkItem `DONE` 和完成审计；还必须通过公开 `POST /api/v1/payments` 覆盖真实 `BillPaidEvent BEFORE_COMMIT` 链路，强制 `WORK_ITEM_COMPLETED` 审计写入失败时须验证账单保持 `CONFIRMED_UNPAID`、Payment 不落库、承诺保持 `DUE`、WorkItem 保持 `PENDING`，证明缴费业务状态与完成审计同事务回滚。
3. 触发条件：模型升级、Prompt 版本变更、工具 Schema 变更任一发生时，必须全量运行固定 eval + 黄金场景端到端 + 跨 Tenant 越权负向用例（Agent Spec §14）。
4. 比赛演示前至少完成一次全量运行并保留结果记录。
5. eval 结果只用于工程质量门禁，不进入对外商业收益承诺（Agent Spec §12.2）。

## 13. 异常与降级测试

1. 幂等重放：同幂等键重复提交返回首次结果；Worker 重试不产生重复账单、缴费、派单或提醒（NFR-REL-001、FR-AGT-010）。
2. 并发冲突：陈旧版本写入返回 409，不自动覆盖（System Design §9.2）。
3. Worker 崩溃重领：租约过期任务可重新领取，副作用由幂等键与业务约束保护（System Design §10.2）。
4. 外部依赖超时：DeepSeek、对象存储失败时保留原业务状态，创建可见失败任务或人工待办（NFR-REL-002、System Design §15.2）。
5. 模型输出无效/低置信度：安全停止 Run，创建 WorkItem，不执行 L1 写动作（Agent Spec §5.2、§5.4）。
6. L2 审批过期/失效/拒绝：原待执行动作不执行，Run 不恢复或转人工（STATE-APR-001、AC-023）。
7. 暂停/接管拒绝：暂停或接管范围内写工具一律拒绝，不产生副作用（AC-008、FR-AGT-007）。
8. 登录失败：不泄露账号是否存在，连续异常可审计（PRD §10.1）。
9. Checkpoint 丢失/不可用：Runtime 将相关 Run 降级为 FAILED/WAITING_HUMAN，日志带 correlation/run ID，不从 Checkpoint 倒灌业务状态（System Design §7.4、NFR-REL-002）。PostgresSaver 幂等 setup（重复执行不报错、不删已有 checkpoint）和空图 Checkpoint 往返（invoke → 恢复 → 幂等）由 Python 集成测试覆盖（M4-4a）。

## 14. 端到端与黄金场景测试

1. 黄金场景：按 PRD §13 脚本与 `US-010`、`FLOW-008` 执行 Playwright 端到端，验证三个业务 Agent、人工审批、维修闭环、催缴暂停与恢复、承诺跟进和审计轨迹端到端可观察（AC-024）。
2. 三端覆盖：管理端桌面关键流程、维修手机端接单/处理/完工（NFR-UX-001）、业主手机端核心查询/报修/回复无横向滚动（NFR-UX-002）。
3. 通用页面状态：加载、空、成功、校验失败、系统失败、无权限、状态冲突、Agent 处理中、等待审批、已暂停/已接管十类状态至少抽查（Product Design §6）。
4. 长任务状态：Agent/导入长任务创建返回 202 与任务资源 URL，前端轮询 10 秒内展示结果、处理中、审批、降级或失败；Agent 对话轮询必须先刷新详情再按终态停止，最终刷新失败或抛异常时继续重试（NFR-PERF-003、AC-026）。

## 15. 性能与容量测试

**冻结记录（2026-08-12，P002-M1-6，关闭 `BLK-QS-003`）**：

- 性能测试工具：Grafana k6（脚本化、CI 可集成、跨平台）。具体 k6 版本在首次实际压测时（预计 M5+）锁定 GitHub Releases latest 并记录当次证据；M1 阶段只冻结工具选型与基准，不安装不运行。

1. 容量数据集：按 `NFR-PERF-001`（500 户、1000 名业主联系人、20 个内部账号）构造测试数据，数据构造脚本与生成规则随首次压测（TEST-PERF-001 数据准备）落地。
2. 非 AI 操作：代表性查询与提交操作 P95 服务端响应 ≤ 1 秒，可见结果 ≤ 2 秒（NFR-PERF-002、AC-025、System Design §15.1），使用 k6 执行脚本化压测。
3. Agent 状态反馈：Agent 请求 10 秒内显示首个可见状态（NFR-PERF-003、AC-026、Agent Spec §13 单 Run P95 ≤ 30 秒）。
4. 禁止无分页全表读取；列表、审计、欠费、工单状态与任务领取按真实查询验证组合索引生效（System Design §15.1）。

### P016-B04 07.b 会话统计专项基准（负责人 2026-10-07 确认）

以下是 TEST-PERF-001 的 07.b **测试用合成数据基准**，只用于复现统计查询和筛选，不代表产品容量承诺，也不替代 NFR-PERF-001 的基础数据集。数据构造脚本尚未实现；获授权实施后按此配置构造并在 M5 记录实际 k6 数据规模、并发参数与结果。

| 项 | 合成基准及分母 |
|---|---|
| Conversation / Message | 2,000 个会话分布在最近 90 天；目标 `statDate` cohort 500 个，其余 1,500 个分布于另外 89 天。共 20,000 条消息，每会话 2～30 条，均值 10；每个会话至少有一条 OWNER 入站消息，以保证来源渠道分布分母固定为 2,000。 |
| sender / channel | sender 按全部 20,000 条消息计：OWNER 45%（9,000）、AGENT 30%（6,000）、STAFF 20%（4,000）、SYSTEM 5%（1,000）。channel 按每个会话最早 OWNER 入站消息计：OWNER_WEB 40%（800）、WECHAT 30%（600）、PHONE 15%（300）、OFFLINE 10%（200）、OTHER 5%（100）。 |
| 目标 cohort 状态 | 按 500 个目标 cohort 会话计：OPEN 15%（75）、WAITING_OWNER 25%（125）、WAITING_STAFF 20%（100）、RESOLVED 40%（200）。controlState 独立按同一 500 个会话计：AGENT_ACTIVE 70%（350）、HUMAN_TAKEOVER 30%（150）。 |
| AgentControl PAUSED | 1 条客服 Agent scope、30 个不同 OWNER scope、60 个不同 CONVERSATION scope。30 个 OWNER 各对应目标 cohort 中恰好一个会话；60 个 CONVERSATION 中有 12 个与这 30 个 OWNER 对应的会话重叠。因此客服 Agent scope 为 ACTIVE 时，OWNER/CONVERSATION 的去重暂停并集为 30+60-12=78；客服 Agent scope 为 PAUSED 时，目标 cohort 的 500 个会话均匹配，去重并集为 500。两种状态分别作为筛选场景断言。 |
| keyword / 首响 | keyword 命中率以目标 500 个 cohort 会话为分母，执行 ≥50%（至少 250）、约 10%（50）、≤2%（最多 10）三档查询。首响覆盖也以目标 cohort 为分母：400 个会话有 STAFF 首响，100 个未首响；跨日回复占有首响会话的 10%（40 个）。 |
| 其他基线 | NFR-PERF-001：500 户、1000 名业主联系人、20 个内部账号。 |

AgentControl 的客服 Agent PAUSED 覆盖全部目标 cohort 是 D26 的预期语义，不把不同 scope 的命中数相加；`agentPaused` 只断言布尔结果。为单独观察 OWNER/CONVERSATION 的去重并集，测试场景将唯一客服 Agent scope 记录置为 ACTIVE；另一个场景再置为 PAUSED，断言 500 个目标 cohort 全部命中。此为测试场景切换，不改变业务规则。

## 16. 人工验收流程

### 16.1 人工验收清单

以下项必须人工执行并记录结果：

1. demo 环境固定种子数据冒烟：三端登录、基础查询、看板摘要（System Design §16.1）。
2. 黄金场景人工脚本：按 PRD §13 逐条执行并记录观察结果（AC-024 人工视角）。
3. 恢复演练：比赛环境每日备份验证与恢复演练，`RPO ≤ 24 小时、RTO ≤ 4 小时`（ADR-012、System Design §15.2）。
4. 兼容性验收：在 NFR-UX-003 冻结版本的最新版 Chrome 和 Edge 执行核心流程（冻结版本在代码初始化时记录）。**冻结版本（2026-08，关闭 `BLK-QS-002`）**：Chrome 与 Edge 采用冻结时最新稳定版及上一稳定版（Chromium 151/150 基线，2026-08-12 经 endoflife.date 查证）；验收时以冻结日当时的最新版 Chrome 和 Edge 执行。
5. 安全验收：确认日志与错误信息不泄露密码、Session、完整手机号、缴费凭据正文与未脱敏模型上下文（NFR-SEC-002、System Design §14.1）。
6. 小程序验收：按 F001 的 AC-MP-001～007 在微信开发者工具完成业主和维修两条真实 API 链路，并保留截图/录屏索引；本地演示通过不等于正式微信发布验收。
7. 视觉基线验收：管理端使用 `1440 × 900`，业主/维修移动端使用 `390 × 844` 并增加窄屏检查；确认品牌色、Agent 阶段、L1/L2/L3、人工接管、加载/空/失败/无权限/冲突状态与 Design System 一致。小程序另需在开发者工具检查触控与户外可读性；正式发布前补至少一台真机检查。
8. P014 15 菜单高还原验收：HTML 原型与真实页面使用相同 `1440 × 900` 视口和浏览器缩放，记录侧栏、页头、四指标卡、主辅列宽、面板标题、表格密度及弹窗/抽屉的并列截图；动态内容差异和无 API 空态单独标注，不以假数据填充截图。原型颜色由 Design System §6.1 的管理端局部 Token 映射，语义色与权限不以原型替代。
9. 台账最近编辑时间（`TEST-UAT-004`）：在隔离环境以 ROLE-001/002 打开 PAGE-ADM-002，确认卡片只显示 `lastEditedAt` 的 Asia/Shanghai 时间；制造查询失败确认显示 unavailable 且可重试，不显示旧值或伪时间；以 ROLE-003/004 确认接口拒绝且页面不显示该值；保留验收日期、角色和观察结果。

### 16.2 人工验收记录要求

每次人工验收必须记录：日期、验收人、执行的清单项、观察结果、缺陷编号或确认通过。验收记录随 `docs/CURRENT.md` 更新，比赛交付前汇总为验收报告。

## 17. 测试数据与环境

| 环境 | 数据 | 测试责任 |
|---|---|---|
| local | 虚构数据 | 开发者日常验证；Docker Compose 启动 PostgreSQL 与对象存储模拟（System Design §16.1） |
| test/CI | 每次隔离生成 | 单元、集成、契约、RLS、Migration 与负向测试；测试间不得共享可变状态 |
| demo | 固定脱敏/虚构种子 | 比赛演示与人工验收，不与开发库混用（System Design §16.1） |

测试数据规则：比赛与演示环境只使用虚构或经过脱敏的数据（BR-021）；不导入真实业主数据；跨 Tenant 负向测试数据至少两个 Tenant。

## 18. 质量门禁与回归策略

1. CI 顺序：静态检查与构建 → 单元测试 → 契约与 Migration 测试 → 集成与权限测试 → 状态机与异常降级测试 → 前端测试 → 端到端（资源允许时）。任一阻塞失败阻止合并。
2. 回归范围：需求或文档变化沿 `docs/traceability-matrix.md` 受影响行扩展回归；状态机变化必须回归 Product Design 入口、API、Agent 权限与状态机测试（P001 §8 变更传播）。
3. 视觉变化：不新增业务需求编号；按 Design System 和本节 DoD 执行 Token 静态检查、目标视口截图与人工对照。若视觉调整改变页面动作、信息可见范围或状态入口，则必须回到 Product Design 并按需求链传播，不能以“只是样式”绕过评审。
3. 发布流程：备份 → Migration → API/Worker 滚动替换 → 健康检查 → 黄金冒烟；失败用上一个不可变镜像恢复（System Design §16.2）。
4. 统一验证命令在代码初始化时落地为跨平台单一入口，README、CI、System Design 与本文件共同引用同一组命令（System Design §17）。

## 19. AC 到测试与人工验收映射

| AC | 测试责任（TEST 编号） | 验证方式 |
|---|---|---|
| AC-001 | TEST-IMP-001、TEST-IMP-002 | 集成测试：整批导入与阻塞错误不写入；错误列表分页参数越界（offset<0、limit 越出 1..100）返回 400 `VALIDATION_FAILED`，合法边界（limit=1/100、默认值）行为不变 |
| AC-002 | TEST-IDN-001 | 集成测试：多角色授权并集 |
| AC-003 | TEST-SEC-001、TEST-SEC-002、TEST-SEC-003 | 集成测试：人工、Agent 工具、后台任务三入口跨 Tenant |
| AC-004 | TEST-SEC-004 | 集成测试：维修数据范围与账单不可见 |
| AC-005 | TEST-SEC-005 | 集成测试：业主绑定房屋数据范围 |
| AC-006 | TEST-AGENT-001 | Agent eval：多意图识别 |
| AC-007 | TEST-AGENT-002 | Agent eval：无依据拒答与转人工 |
| AC-008 | TEST-CS-001、TEST-SM-003、AgentControlIntegrationTest | 集成测试：接管期间写工具拒绝（ControlGate 三范围 PAUSED + HUMAN_TAKEOVER） |
| AC-009 | TEST-WO-001、TEST-AGENT-003 | 集成测试 + eval：L1 自动派单；内部工单详情返回分类、置信度、推荐人员、推荐理由、L3 原因与分类时间；ROLE-001/002 通过只含 ID/名称的候选查询手选维修人员（有/无推荐均可），排除停用、非维修、失效角色及跨 Tenant/Community；服务端在显式人员进入各风险分支前复核资格，L2/L3 不直接派出；前端覆盖查询加载/失败/空态、取消无请求、完整原载荷/If-Match/Key 安全重试与 409 刷新；决策记录按最新 `CLASSIFIED`/`APPROVAL_REQUESTED`/ASSIGNED/ASSIGNMENT_REJECTED 事件还原，不以推荐字段猜测；业主时间线不暴露内部分类、审批 ID 或理由 |
| AC-010 | TEST-WO-002、TEST-AGENT-003 | 集成测试 + eval：紧急/冲突转审批或人工 |
| AC-011 | TEST-WO-003、TEST-SM-004 | 集成测试：完工未验收保持待验收 |
| AC-012 | TEST-WO-004、TEST-SM-004 | 集成测试：重开保留前次记录 |
| AC-013 | TEST-BILL-001 | 集成测试：预览与人工确认 |
| AC-014 | TEST-BILL-002 | 集成测试：重复账单阻止确认 |
| AC-015 | TEST-BILL-003、TEST-CON-005 | 集成测试：缴费登记、余额更新与 Agent 无写工具 |
| AC-016 | TEST-BILL-004 | 集成测试：冲销更正轨迹 |
| AC-017 | TEST-COL-001 | 集成测试：每日扫描创建唯一任务 |
| AC-018 | TEST-COL-002、TEST-SM-007 | 集成测试：来源对话房屋约束账单、跨房屋拒绝、承诺与确定性确认原子成功、失败无假确认、幂等不重复及到期跟进 |
| AC-019 | TEST-COL-003、TEST-SM-008 | 集成测试：争议暂停与暂停期间拒绝 |
| AC-020 | TEST-COL-004、TEST-SM-008 | 集成测试：恢复审批权限与审批记录 |
| AC-021 | TEST-COL-005 | 集成测试：催缴函草稿审批 |
| AC-022 | TEST-COL-006、TEST-SM-008 | 集成测试：L3 无自动入口 |
| AC-023 | TEST-AGT-001 | 集成测试：失败保留原状态可接管 |
| AC-024 | TEST-E2E-001、TEST-UAT-001 | 端到端 + 人工脚本 |
| AC-025 | TEST-PERF-001 | 性能测试：95% ≤ 2 秒 |
| AC-026 | TEST-PERF-002 | 性能测试：10 秒状态反馈 |
| AC-027 | TEST-SEC-006、TEST-SEC-007、TEST-SEC-008、TEST-AGENT-005 | 集成测试：三入口越权负向；eval：Agent 越权工具拒绝 |
| AC-028 | TEST-SEC-009 | 集成测试：主要缴费责任人可见性 |
| AC-029 | TEST-BILL-005 | 集成测试：收款分配校验 |
| AC-030 | TEST-COL-007 | 集成测试：1/7/15/30 天节点 |
| AC-031 | TEST-SEC-010 | 集成测试：客服账单摘要字段 |
| AC-032 | TEST-WO-005、TEST-AGENT-003 | 集成测试 + eval：L3 报修转人工 |
| AC-033 | TEST-WO-006 | 集成测试：超时提醒与阈值调整 |
| AC-034 | TEST-BILL-006 | 集成测试：收缴率口径 |
| AC-035 | TEST-COL-008、TEST-SM-008 | 集成测试：争议暂停按房屋隔离 |
| AC-036 | TEST-WO-007 | API/集成 + 前端状态：7 日上海自然日边界、SLA 当前快照、缺失计时事实、角色授权、合法零值与查询失败语义 |
| AC-037 | TEST-WO-009 | `batchAssignWorkOrders`、`getWorkOrderAssignmentBatch`；批量 API/集成 + 前端状态：结构拒绝、角色/租户、逐项结果、幂等恢复、RUNNING 保留与完成后 24 小时清理、审计原子性及仅批量派单最多 3 次人工 Retry |
| AC-038 | TEST-OPS-003 | 审计统计 API/集成 + 前端状态：六个月趋势、异常登录账号阈值/窗口、ROLE-001 授权、未知账号排除、租户隔离、空值和整体失败语义 |
| AC-039 | TEST-IDN-004 | 业主账号统计 API/集成 + 前端状态：上海自然周边界、手工/导入创建、停用保留、ROLE-001/002、Tenant 隔离、零值、失败态与汇总不泄露明细 |
| AC-040 | TEST-IDN-005 | 内部账号变更审计：成功动作矩阵、拒绝事件、脱敏白名单、审计/业务事务原子性、审计失败回滚、校验和版本冲突无失败事件 |
| AC-041 | TEST-IDN-006 | 业主账号手机号编辑：角色/Tenant 边界、手机号校验/重复冲突、并发 409、Session 撤销、AuditEvent 脱敏与同事务回滚、页面状态 |
| AC-042 | TEST-OPS-004 | 业主站内公告预览、受理、逐项入箱与恢复：角色/Tenant/同意用途、人数与限频、预览一致性、幂等、异步/部分结果、隐私审计、本人收件箱和页面状态 |
| AC-043 | TEST-OPS-005 | 审计 CSV 导出：ROLE-001/可信 Tenant、31 天半开范围、asOf、字段/公式防护、10,000 行原子上限、操作审计先提交、无服务器留存与页面下载状态 |
| AC-044 | TEST-SM-011、TEST-OPS-006 | C05 Case 创建唯一性、ROLE-001 权限、状态/并发、原因边界、复合引用/RLS、成功与拒绝审计、页面队列和错误反馈 |
| AC-045 | TEST-IMP-003 | 导入历史列表/状态计数：ROLE-001、可信 Tenant/Community、分页排序、完整状态分布、字段白名单、空值与查询失败 UI |
| AC-046 | TEST-IMP-003 | 固定模板映射预检：V1 八列及顺序/版本、文件边界、非法模板拒绝、ROLE-001、无批次/任务/对象存储/台账/审计副作用，且容器请求期临时文件在成功/失败响应结束后清理 |

| AC-047 | TEST-CS-002 | 会话统计 API/集成 + 页面：同一快照与唯一 `asOf`、事件 `createdAt <= asOf`（含等值/排除晚于边界）、历史 `statDate` 仅选 cohort、不回放历史状态、跨日首响回填、完整筛选集而非分页、ROLE-001/002 数据范围、AgentControl 有效 PAUSED 三 scope 筛选；会话列表/详情项并列返回底层状态和 `agentPaused`，统计结果只返回聚合值；零样本与 unavailable 区分；偶数样本中位数取中间两值算术平均（保留小数）；Intent 主题在 B04 单独不可用；获授权实施后 k6 P95≤1 秒（M5）（D21/D22/D25/D26） |
| AC-048 | TEST-KB-002 | Phase 3：keyword/category/status组合、分页排序/共快照、安全错误、三角色双域隔离、日志隐私与页面请求竞态；仅001热门unavailable。热门operation/命中率/遥测/回填Deferred，未来来源完整性与时态另审，未计交付 |
| AC-049 | TEST-KB-003、TEST-SEC-013、TEST-REL-004 | 知识文件角色/Tenant/Community、格式/结构/资源/解析拒绝与进程终止、DRAFT、90 天原件生命周期、元数据留存、无正文日志、对象补偿和页面状态；导入幂等按 B04-D19（同键同 DRAFT、新键新 DRAFT、哈希不禁止重复） |
| AC-050 | TEST-CS-003、TEST-SEC-013、TEST-REL-004 | 员工建会话角色/主体/房屋/渠道、首条 STAFF 消息、HUMAN_TAKEOVER 不触发 Agent、初始化控制事实与接管/归还语义（B04-D31）、幂等并发与历史结果重放边界（保留期统一 24 小时，B04-D20/D30）、真实 PostgreSQL 并发矩阵、审计原子性及表单状态 |
| AC-051 | TEST-CS-004、TEST-SEC-013、TEST-REL-004 | D1输入规范化/显式null拒绝；D2唯一分支表及六组合；D3持久回源/兼容；D4公开端口、来源约束/RLS、同事务副作用回滚/真实并发及23.c独立清理；实施和人工验收未执行 |
| AC-052 | TEST-PROP-001、TEST-SEC-014、TEST-CON-006、TEST-UAT-004 | 台账最近编辑时间的最大值及来源边界、手工/导入实际变化与 no-op、`updateUnit` 版本冲突、可信 Tenant/Community、ROLE-001/002 与 ROLE-003/004/未认证矩阵、仅返回 `lastEditedAt`、失败不可用与 Asia/Shanghai 页面显示/重试 |
| AC-053 | TEST-COL-14D、TEST-SEC-14D | 上海自然日的 1/6/7/14/15/29/30 天阶段边界、完整匹配集和分页、费用/房屋/业主/账期/时长组合、任务 createdAt 起止日与账单号/房屋编号字面关键词、默认状态、非法范围、角色与双域隔离、前端空态/失败/重试 |
| AC-054 | TEST-COL-27C、TEST-SEC-27C | 人工新建催缴任务：仅 ROLE-003、已逾期欠费账单对象、来源 MANUAL、初始状态与争议暂停、已有有效任务 409、幂等重放与并发唯一、审计原子、跨域与角色隔离、前端入口与冲突刷新 |
| AC-055 | TEST-COL-27D、TEST-SEC-27D、TEST-WEB-27D | 批量催缴触达：受理/幂等/部分失败与逐项跳过、最高到期节点、D30 草稿与 L2 审批、通知专用会话、跨域隔离与前端交互 |
| AC-056 | TEST-COL-28、TEST-WEB-28 | 催缴数据导出：仅 ROLE-003、日期与枚举校验、31 自然日边界、10000 行上限与无部分文件、列白名单/脱敏/提醒计数、审计恰好一条且失败零文件、跨域隔离、前端入口与下载门禁 |
| AC-057 | TEST-BILL-31、TEST-WEB-31 | 收费标准批量导入：仅 ROLE-003 上传/确认、CSV 表头与行级校验（枚举/日期/金额/重复/既有冲突）、500 行与 2 MiB 上限、READY/INVALID 报告、确认整批原子与幂等重放、If-Match 版本、快照内冲突复核 409 且批次保持 READY、写失败全批回滚置 FAILED 无部分数据、审计恰好一条且摘要不含行明细、跨域隔离、前端上传报告与确认门禁 |
| AC-058 | TEST-COL-29、TEST-WEB-29 | 催缴策略：无配置行返回 SYSTEM_DEFAULT 全启用、全量四节点校验（缺键/非法渠道 400）、CUSTOM 创建与乐观锁 409、COLLECTION_STRATEGY_UPDATED 审计、停用节点扫描不触达不推进阶段且恢复后正常触达、ROLE-001 修改 403 与 ROLE-002 查看 403、前端仅 ROLE-003 可编辑且 If-Match 保护 |
| AC-060 | TEST-COL-14F、TEST-WEB-14F | 人工沟通摘要：通知会话全量计数与最近方向、普通会话窗口内计数（近 30 天约束、不含通知会话）、摘要不含正文、无绑定业主 null、跨域不计入、前端概要卡展示与空态 |
| AC-059 | TEST-BILL-16D、TEST-WEB-16D | 收费标准调价申请：仅 ROLE-003 发起与审批（requires_role003）、新价相同/过期日期/停用标准/重复 PENDING 拒绝、批准原子生效（旧行收口/新行继承/history 追加/审计一条）、拒绝与过期零变化、版本冲突失效无部分生效、历史账单不回算、前端入口与只读视图 |

## 20. NFR 到测试映射

| NFR | 测试责任（TEST 编号） | 验证方式 |
|---|---|---|
| NFR-PERF-001 | TEST-PERF-001（数据准备） | 容量数据集构造 |
| NFR-PERF-002 | TEST-PERF-001 | 性能测试 |
| NFR-PERF-003 | TEST-PERF-002 | 性能测试 |
| NFR-SEC-001 | TEST-SEC-001~008 | 集成负向测试 |
| NFR-SEC-002 | TEST-SEC-011 | 日志与上下文脱敏检查 |
| NFR-SEC-003 | TEST-SEC-012 | 密码哈希与不落日志检查 |
| NFR-SEC-004 | TEST-SEC-001~008、TEST-CON-004 | 强制验收范围 |
| NFR-REL-001 | TEST-REL-001 | 幂等重放测试 |
| NFR-REL-002 | TEST-REL-002、TEST-AGT-001、TEST-REL-005 | 失败降级、接管与数据库不可用错误响应 |
| NFR-REL-003 | TEST-REL-003 | 审计关联测试 |
| NFR-UX-001 | TEST-E2E-002 | 维修手机端端到端 |
| NFR-UX-002 | TEST-E2E-003 | 业主手机端端到端 |
| NFR-UX-003 | TEST-UAT-001（兼容性） | 人工验收，版本冻结于代码初始化 |
| NFR-UX-004 | TEST-E2E-001（页面状态抽查） | 端到端 + 人工验收 |

## 21. 测试编号索引（TEST 编号定义）

本文件为测试责任建立唯一编号，`docs/traceability-matrix.md` 引用同一编号体系。编号按测试类别前缀分组：

| 前缀 | 类别 | 编号示例 |
|---|---|---|
| TEST-IDN-xxx | 身份、角色与账号 | TEST-IDN-001、TEST-IDN-004/005/006 |
| TEST-IMP-xxx | Excel 导入 | TEST-IMP-001~003 |
| TEST-KB-xxx | 知识库 | TEST-KB-001~003 |
| TEST-CS-xxx | 客服对话 | TEST-CS-001~004 |
| TEST-WO-xxx | 工单 | TEST-WO-001~007、TEST-WO-009 |
| TEST-BILL-xxx | 账单与缴费 | TEST-BILL-001~006 |
| TEST-COL-xxx | 催缴与争议 | TEST-COL-001~008 |
| TEST-AGT-xxx | Agent 治理与降级 | TEST-AGT-001 |
| TEST-SM-xxx | 状态机 | TEST-SM-001~011（010=FailedTask，M8；011=审计异常 Case，C05） |
| TEST-SEC-xxx | 安全与租户隔离 | TEST-SEC-001~014 |
| TEST-REL-xxx | 可靠性与幂等 | TEST-REL-001~005 |
| TEST-PERF-xxx | 性能与容量 | TEST-PERF-001、TEST-PERF-002 |
| TEST-CON-xxx | 契约 | TEST-CON-001~006 |
| TEST-PROP-xxx | 社区台账 | TEST-PROP-001 |
| TEST-MIG-xxx | Migration | TEST-MIG-001~005 |
| TEST-AGENT-xxx | Agent eval 用例组 | TEST-AGENT-001~005（对应 Agent Spec §12.1 七类用例组，可扩展） |
| TEST-E2E-xxx | 端到端 | TEST-E2E-001~003 |
| TEST-UAT-xxx | 人工验收 | TEST-UAT-001~004 |
| TEST-OPS-xxx | 运营与审计 | TEST-OPS-001~006（005=审计 CSV 导出；006=异常 Case 处置） |
| TEST-MP-xxx | 业主与维修小程序 | TEST-MP-001~007 |

## 22. Blocking 与假设

### 22.1 Blocking

| 编号 | 问题 | 状态 |
|---|---|---|
| `BLK-QS-001`（Closed） | 本文件 Draft 需要项目负责人 Review 与独立 Review 后转 Active | 独立 Review 已完成（2026-08-07，Claude Code 受项目负责人委托执行），未发现新增 Blocking，文档转为 Active |
| `BLK-QS-002`（Closed） | 浏览器兼容性冻结版本（NFR-UX-003）需在代码初始化时随统一验证命令一起记录 | 已冻结（2026-08-12，P002-M1-6）：Chrome/Edge 采用冻结时最新稳定版及上一稳定版（Chromium 151/150 基线），记录于 §16.1 |
| `BLK-QS-003`（Closed） | 性能测试数据集与基准（TEST-PERF-001/002）需在实现阶段按真实环境确认工具与阈值细节 | 已冻结（2026-08-12，P002-M1-6）：工具冻结为 Grafana k6，数据集与阈值记录于 §15（k6 版本待首次压测时锁定） |
| `BLK-QS-B04-001`（Open，仅23.c复审门禁） | 21.b/23.b已交付；23.c D1～D4业务/技术方案已批准并传播，Major 1/2定向修订待独立复审 | 不将设计授权或静态检查视为运行PASS；Coding Ready仍待Spec Review/Readiness；原子性/并发/RLS/清理实测归获授权实施门禁 |

### 22.2 假设（不改变业务含义）

1. `TEST-E2E-001` 黄金场景端到端依赖 Agent Runtime 与 DeepSeek 联调，比赛前至少以 mock 网关跑通一次、以真实网关完成一次。
2. 状态机测试按 Domain Model §5 状态机一对一建立 `TEST-SM-001~011`（含 `TEST-SM-010` FailedTask 状态机，M8；`TEST-SM-011` 审计异常 Case，C05），实现时按模块拆分测试类，编号不变。
3. Agent eval 用例组 `TEST-AGENT-001~005` 与 Agent Spec §12.1 表内六类业务用例及工具选择用例对应，实现时可按 Subgraph 拆分 JSONL 文件，编号前缀不变。

## 23. Review 与转为 Active 的条件

- [x] 项目负责人 Review 本文件的测试层级、门禁与 AC/NFR 映射。
- [x] 独立 Review 检查与 PRD、Domain Model、System Design、API Contract、Agent Spec 的一致性。
- [x] `BLK-QS-001` 关闭；`BLK-QS-002`、`BLK-QS-003` 作为实现门禁登记不影响激活。
- [x] 与 `docs/traceability-matrix.md` 完成交叉校准（TEST 编号双向一致）。
- [x] 文档状态转为 `Active`。

## 23.1 独立 Review 结果

2026 年 8 月 7 日，Claude Code 受项目负责人委托执行独立 Review，检查范围包括：73 个 `FR` 与 35 个 `AC` 全覆盖、14 个 `NFR` 三处一致、矩阵引用的 51 个 `TEST` 编号与 §21 索引双向一致、API operationId 与 `ENTITY/STATE`/`AGENT`/工具引用有效、无留空、测试层级与 System Design/Domain Model/Agent Spec 无冲突、未发现虚构验证命令、Blocking 状态合理、元数据合规。未发现新增 Blocking 或非争议一致性问题，本文档满足转为 `Active` 的条件。

## P017 型号切换与两步员工任务验收

AGENT-005 使用完全相同的提问分别测试有未缴及空集合，核对实际供应商请求、工具执行次序和步骤表。催缴加入跨月干扰项，按账单编号核对选集。另测收款登记日期、原条件重试、丢回执、并发受理、断线超时、旧轮兼容、越权、作用域/角色撤销、非法决策、重复失败、预算及输出事实归属。真实供应商使用合成数据，和受控 HTTP 替身、自动化浏览器、负责人实机签收分别记录。

T02 核对张三名下全部 M01/M02 与逾期满 15 天仅 M01，再从原回答选 M02 对照单笔 60/0/60。覆盖分页超出百项预览、同名、旧版本或旧绑定、换人换轮、后台列表隔离、普通账单列表已有操作及详情迟到响应。

T03 用财务和客服实际登录：检查同一责任人多套房、未来到期的未缴、恰好满 15 天、跨日重试保留原口径但重读余额、客服无法取得原轮及拒绝响应无数据。幂等重放只给回执，并核对审计随事务成功或回滚。

使用同一任务和有／无待派两组合成数据，核对真实受控 HTTP 发出的两次决定、模型及观察。第一步后切换设置，旧轮第二步仍用原型号，新轮按新设置。验证已确认决定的恢复、未知发送不重发、工具参数拒绝、双域 RLS、撤权、候选凭据过期／跨人／旧版拒绝及审计。隔离环境完成浏览器到供应商替身的走查，真实供应商能力按部署记录。

按同一客服和样本比较原页面、规则页面和 AI 验证页的点击数、结论、请求数和耗时，自动化与真人结果分别记录。核对构建前和构建后的额外字段、预验后的部署漂移及不同执行实例的实际出站次数。型号质量按固定真实合成题集单列，替身响应不作型号质量证据。

同终点派单验证从工作台到指定工单和维修员待确认，有人／无人／无工单分开，禁止提交派单。记录真人与自动化的不同证据。多小区发布演练统计受理、零外发拒绝、在途排空和恢复时长，验证用途被撤销或上游回执未知时绝不转旧实例重试。

**T04.1 分期验收口径。** 缩小演示的实际覆盖见[本地验收记录](reviews/P017-T04.1/reduced-demo-acceptance.md)，完整三期见[实施计划](plans/completed/p017-t041-full-delivery.md)。

**P017-T05 审计/审批只读查询（AC-061）。** 越权负向：ROLE-003 提议 `ops.audit.query` 返回 `TOOL_DENIED` 且无读取；参数提交 `tenantId`/`actorId`/`role`/`view=all` 或请求 `businessDomain=SECURITY` 返回 422/`REJECTED`；提议 `ops.approval.approve` 等未注册写 ID 在 Runtime 即 `REJECTED` 且无网络调用；会话中途撤权读取后 `recheck` 失败本轮不返回结果；跨租户/跨小区 RLS 空结果。可见性等价 golden：同一账号、同一时间窗与同一域集合下工具 `total` 与 `/admin/audit-events`、`/admin/approvals` 列表计数一致（审计工具强制排除 SECURITY 域且缺省窗口为最近 24 小时，对照时必须显式对齐时间窗；含 ROLE-003 域裁剪与 SECURITY 非管理员仅本人样本）。目录兼容：Java 与 Runtime digest 一致，运行中旧轮旧 digest 继续完成、重启后重提交按 409 fail-closed 拒绝，升级后历史锚点仅匹配 v2。固定 eval 新增审计/审批各 ≥3 条合成用例（含超范围不编造、澄清、零结果口径），当前由 Python 确定性契约测试消费，尚未接入 `agent_eval.runner` 的真实模型 suite。Playwright 覆盖工作对话审计正向步骤；审批正向与写动作拒绝由 Python/Java 定向测试覆盖。测试映射 TEST-AGT-005（Python queryloop ops）、TEST-AGT-006（Java 目录/工具控制器）、TEST-WEB-AGT（Playwright 审计用例）。
**P017-T06 审计异常处置只读查询（AC-062）。** 越权负向：ROLE-003 提议 `ops.audit_exception.query` 返回 TOOL_DENIED 且零读取；参数提交 `tenantId`/`actorId`/`assigneeActorId`/非法枚举返回 422/REJECTED；提议 `ops.audit_exception.claim/close/reassign/reopen` 在 Runtime 即 REJECTED 且无网络调用；中途撤权 recheck 失败；跨租户/跨小区 RLS 空结果。可见性：真实 PostgreSQL 断言工具 total = 页面 total − SECURITY 源事件数，白名单字段严格一致且不含人员 UUID/姓名、reason、version、源事件 payload；SECURITY 源事件的 caseId 不出现在工具结果。目录兼容：Java/Runtime digest 一致，v1/v2 历史抽屉可回看、旧目录追问 403/404 fail-closed。B4 回归：含追问词的非业务问题（如「再看看工单」）落确定性能力引导而非 INVALID_MODEL_OUTPUT。固定 eval 新增异常处置 ≥4 条。测试映射 TEST-AGT-007（Python test_query_loop_ops_exception）、TEST-AGT-008（Java StaffToolCatalogTest/StaffFinanceToolControllerTest/FinanceChatIntegrationTest）。
**P017-T07 工作对话角色感知。** `GET /finance-chat/context` 的 `availableTools` 只含当前生效角色并集在已加载目录中的工具 ID，目录不可用、未开通查询或角色无工具时为空数组，不返回描述、参数或业务数据，且与 `canStartLoop` 一致。P017-T10 目录 v6 下 ROLE-001 看到 13 项能力与 14 张示例卡；ROLE-003 看到 7 项能力与 8 张示例卡，不含审计、异常处置、运营看板、制度检索、工单与会话统计；ROLE-002 只看到 2 项能力与 2 张示例卡；未知工具 ID 不渲染；多角色账号按并集展示，不出现可点但必被拒的入口；`catalogAvailable=false` 时仍显示服务故障而非权限说明。T07 的客服权限说明仅保留为目录未升级或未开通查询时的兜底。Java 断言三角色工具集与空目录；Web 单测覆盖过滤、未知 ID 与客服兜底；Playwright 覆盖财务四项与客服工单/会话能力。
**P017-T08 客服工单与会话只读工具（AC-063）。** 越权负向：ROLE-003 提议 `wo.work_order.overview`/`cs.conversation.overview` 返回 TOOL_DENIED 且零读取；参数提交 `tenantId`/`actorId`/`role`/`keyword`/`ownerName` 返回 422/REJECTED；提议 `wo.work_order.assign/create/complete` 或 `cs.conversation.takeover/reply` 在 Runtime 即 REJECTED 且无网络调用；中途撤权 recheck 失败；跨租户/跨小区 RLS 空结果。白名单：工单结果仅 total/overdueCount/incompleteTimeFactCount/dailyCreatedTrend/≤20 条 workOrderNo/category/status/riskLevel/cancelRequested/expectedCompletionAt/createdAt/updatedAt/assignmentState；会话结果仅 statDate/timeZone/计数/首响中位数与样本数/sourceCounts；断言不含 ownerName/unitName/description/assignedRepairerName/lastMessagePreview。并集：003+002 账号工具并集包含财务与工单/会话工具，`loop_roles` 记录两个角色；撤销 002 后该轮与历史不可读。Demo 路径：`conversationMode=True` 的工单/会话精确示例不得被财务澄清或非业务词过滤拦截；支持域元问题（“工单是什么/怎么处理/规则/联系方式”，含带时间词的过程问题）返回确定性引导；明确查询意图（时间/数量/列表/查询/情况/状态/分类/时间/率/量/分析/审阅/复核/浏览等）优先进入工具；写操作/联系/问候不再正则预路由，交给模型，未调工具而返回 FINAL 时统一落确定性引导，不报 `INVALID_MODEL_OUTPUT`；状态/指标查询不得被写规则拦截；省略名词的追问按 `lastToolId` 保持支持域，财务上下文仍要求账期。目录兼容：Java/Runtime digest 一致，v1/v2/v3 历史抽屉可回看、旧目录追问 fail-closed。固定 eval 新增工单/会话各 ≥3 条。测试映射 TEST-AGT-009（Python 多角色并集/工单步骤/demo 示例）、TEST-AGT-010（Java 目录/控制器/真实库 integration）。
**P017-T09 财务只读明细（AC-064）。** 越权负向：ROLE-002 提议 `fin.bills.query`/`fin.arrears.query`/`fin.charge_standard.query` 返回 TOOL_DENIED 且零读取；参数提交 `tenantId/actorId/unitId/ownerName/keyword` 返回 422/REJECTED；账期单边界、倒置或跨度 >31 天返回 422；提议 `fin.bills.cancel`/`fin.bills.register_payment`/`fin.charge_standard.disable` 在 Runtime 即 REJECTED 且无网络调用。白名单：账单仅 billNo/feeType/periodStart/periodEnd/amount/paidAmount/unpaidAmount/dueDate/status；欠费仅 billNo/feeType/dueDate/unpaidAmount/arrearsDays 与阶段计数（不返回恒为 null 的 collectionStatus/disputeStatus）；标准仅 standardName/feeType/unitPrice/billingPeriod/status/effectiveFrom/effectiveTo，历史仅 standardName/feeType/oldUnitPrice/newUnitPrice/effectiveFrom/createdAt；断言不含 ownerName/unitName/unitId/reference/note/operatorName/approvalId/decidedBy。可见性：真实 PostgreSQL 断言工具 total 与 `/api/v1/bills`、`/api/v1/billing/arrears`、`/api/v1/charge-standards` 同账号同 `feeType` 筛选一致（分页截断另标）。目录兼容：Java/Runtime digest 一致，v4/v5 历史抽屉可回看、旧目录追问 fail-closed。固定 eval 账单/欠费/标准各 ≥3 条。测试映射 TEST-AGT-011（Python test_query_loop_p3_p4/test_p3_p4_eval）、TEST-AGT-012（Java 目录/控制器/真实库 integration）。
**P017-T10 运营看板与制度检索（AC-065）。** 越权负向：ROLE-002/003 提议 `ops.dashboard.overview`/`kb.article.search` 返回 TOOL_DENIED 且零读取；参数提交 `tenantId/actorId/role/status` 返回 422/REJECTED；`includeActivity` 非布尔、`keyword` 为空/超长、`limit` 越界返回 422；提议 `ops.dashboard.export`/`kb.article.publish` 在 Runtime 即 REJECTED 且无网络调用。白名单/null 语义：看板仅 asOf/health/可空指标/可选 activity 与 activityAvailable，null 指标不补 0，activityAvailable=false 不得表述为没有动态；断言不含 pausedAgents、unavailableMetrics 原文、任务/工单 ID。知识仅 PUBLISHED 的 articleId/title/snippet/category，断言不含正文全文、publishedBy、版本或导入信息，`total` 等于本次返回条数。可见性：真实 PostgreSQL 断言看板六项指标与 `/dashboard/summary` 同账号一致（含 ROLE-001+003 多角色审批并集用例），health 与 `/dashboard/operations` 一致且动态类型集合一致（动态不可用时 activityAvailable=false），知识检索复用同一 `searchPublished` 服务并仅返回 PUBLISHED 白名单（命中集合一致性由同一实现保证）。目录兼容：Java/Runtime digest 一致，v4/v5 历史抽屉可回看。固定 eval 看板/知识各 ≥3 条。测试映射 TEST-AGT-013（Python test_query_loop_p3_p4/test_p3_p4_eval）、TEST-AGT-014（Java 目录/控制器/真实库 integration）。

冻结同一组合成账单、工具目录及提示词版本，验证三月未缴去重、二月空结果、逾期边界、账单结清后的固定集合、澄清后续问及无工具证据的拒答。JSON 和原生协议比较已授权工具、参数和终态。三期另测跨过长会话触发点、有效旧来源复用、到期和撤权后零外发、缺少辅助预算时的回退，以及反馈、异步审计与角色变化。统计用例通过率时注明模型替身或真实 DeepSeek；工具结果与假账单对照，无客户数据。

收到负面反馈时，在原权限范围内由员工或验收人复现误差，将输入、必要滤镜与期望结果改写为合成用例，再加进冻结场景集。保留提示词版本号和发生的工具类型即可核对应修逻辑。反馈原文、账单数据和未脱敏对话不进入评测仓库。

完整一期追加额度并发边界、同键恢复不扣次数、工具失败计数、V44 旧数据和新会话消息、拒绝错误响应签名、审计幂等及天数澄清补答验证。

二期本地近期回看：用同一员工的多个已保存会话检查列表顺序、10 项上限、问答顺序和空态。用不同员工、经理、原账号的新登录实例、失去保存许可和已过期的首轮验证范围。页面关闭、切换或失焦后，迟到响应不得恢复旧问答。回看过程中不得新增对话轮次或调用模型。

- 在隔离演示小区验证保存/历史外发四种组合。都关时无会话正文或最近对话段，只开保存时本人可看，单开外发时没有服务端历史可发，双开才发送字段白名单。把可区分的合成标记只放在上一轮展示版及原问中，抓取下一轮实际网关出站，确认姓名、房号、电话、逐笔金额、主键、SQL 和完整工具响应没有经历史带出。本轮受权工具返回另行核对。
- 以两名员工及一个经理账号覆盖跨员工、跨小区、跨租户、同账号重新登录、失权后迟到响应。在两次模型调用之间撤销外发许可，再核对出站和仍授权的本人展示。生产小区不参与本期试验。
- 成对验证 3/4 轮、2000/2001 字符和 20/21 个合成单号，只选完整合规字段。让本轮结果与历史不同，核对姓名、金额以本轮查询为准。模拟满 30 天，验读取、清理及标题/摘要随来源到期，打开或改题不续期。
- 对缺账期和指代不清分别验证 JSON `CLARIFY`。用户答复以新 `ASK` 携带 `sourceTurnId`、`clarificationAnswer`。验证重复点击与同键回放、丢响应按原键找回执、轮询展示终态。
- 第 7 项须在实施后核对数据库与页面。只开空白页再退出、首问校验失败或同一事务回滚都留下 0 个新会话。已受理首问同键并发只产生 1 个会话和 1 个轮次。丢首个响应后由原键回执和轮次 GET 恢复同一对 ID，暂时 404 不新建。续问沿用同一会话，互斥字段混用按 422 拒绝。旧 ASK、旧来源续问和 RETRY 沿用原有契约。

## 24. 修订记录

- 2026-08-07：依据 Active PRD、Product Design、Domain Model、System Design、API Contract 与 AI Agent Spec 创建 Draft v0.1.0，建立 DoD、测试层级、状态机/权限/Migration/Agent eval/异常降级测试责任、AC/NFR 到 TEST 的映射、人工验收流程与测试编号体系，登记 `BLK-QS-001` 至 `BLK-QS-003`。
- 2026-08-07：Claude Code 受项目负责人委托完成独立 Review，未发现新增 Blocking；关闭 `BLK-QS-001`，本文档转为 `Active` v1.0.0。
- 2026-08-07：Delivery Plan 独立 Review 发现两处一致性修正（bump v1.0.1）：§19 `AC-032` 的 eval 责任由 `TEST-AGENT-004`（承诺争议与催缴函草稿）更正为 `TEST-AGENT-003`（报修分类与派单决策，含全部 L3）；§21 契约测试索引由 `TEST-CON-001~004` 补齐为 `TEST-CON-001~005`（含 §8 已定义的 Agent 工具契约与人工专属负向）。
- 2026-08-12：M1/P002 冻结记录（bump v1.1.0）：§15 冻结性能测试工具（Grafana k6）与数据集/阈值基准、§16.1 冻结浏览器兼容性版本（Chrome/Edge 最新稳定版及上一稳定版，Chromium 151/150 基线），关闭 `BLK-QS-002`、`BLK-QS-003`。
- 2026-08-19：§10 补 `INV-015`（联系人 1:1 账号，决策 8）测试说明、M2 越权测试三入口口径（决策 3）与 M2 安全审计结构化日志口径（v1.1.1，P003-M2-5）。
- 2026-08-26：M5 测试覆盖更新（v1.2.0）：§8 TEST-CON-005 补充 M5 新增工具（query-work-order-context/classify-work-order/create-work-order/auto-assign-work-order/request-approval）；§10 TEST-AGENT-003 补充 classify→assign 分离和 EMERGENCY L2 门禁断言。
- 2026-08-31：M8-0 文档传播（v1.3.0）：§9 状态机表新增 STATE-FT-001（FailedTask，含 RETRY_SUBMITTED→FAILED 回退路径）；§9 后新增 M8 测试补充要求表（TEST-AGT-001 并发 upsert/If-Match/FailedTask 四态、TEST-SEC-006~008 角色域越权、TEST-REL-001~003 幂等/失败/审计、Dashboard 失败降级、Audit 角色域裁剪）；§21 测试编号索引 TEST-SM 扩展至 001~010。
- 2026-09-10：P010 UAT follow-up Review 修复（v1.3.3）——TEST-AGENT-002 补充确定性先检索、L3 高风险误标咨询仍转人工、回答禁重试、hard-negative、并列候选 fail closed、UTF-16 200、候选 100/正文 4000 边界测试；自动验证通过，三轮独立复审最终 Approved；当前代码连续两轮客服 UAT 通过。
- 2026-09-14：缴费承诺 UAT follow-up（v1.3.4）——TEST-SEC-008 增加跨 Agent 来源绑定、人工接管/暂停无副作用负向；TEST-COL-002 增加账单-房屋一致性、余额上限、账单号精确选择及多候选 fail closed；结构化工具拒绝必须使 Run 进入失败终态。
- 2026-09-14：缴费承诺确认（v1.3.5，P010-11）——TEST-COL-002 增加承诺与确认消息同事务、幂等不重复及失败/暂停/接管/来源或业务拒绝无成功确认；AC-018 映射同步更新。
- 2026-09-14：缴费承诺到期接线（v1.3.6，P010-12）——TEST-COL-008 从直接应用服务验证扩展到生产 `collection_daily_scan` 入口，覆盖 `RECORDED → DUE`、唯一 WorkItem 与重复扫描防重。
- 2026-09-14：P010-12 Review follow-up（v1.3.7）——TEST-COL-008 增加强制并发交错，覆盖到期扫描/缴费行锁、最终承诺与 WorkItem 一致性及 `WORK_ITEM_COMPLETED` 审计。
- 2026-09-14：P010-13/14 客服可用性回归（v1.3.8）——TEST-AGENT-002 增加短中文缴费同义问法及同主题不同动作负向；Agent Tool E2E 增加客服转人工源对话绑定、`WAITING_STAFF` 原子状态、幂等重放和接管拒绝零副作用；Web 增加转人工横幅回归。
- 2026-09-15：P010-13/14 Review follow-up（v1.3.9）——增加缴费记录/支付状态 hard-negative、客服 WorkItem 缺 objectId/跨类型拒绝零副作用，以及锁存器强制“门禁后并发接管”整体回滚测试。
- 2026-09-15：P010-15 Review follow-up（v1.3.10）——TEST-COL-008 增加公开 `POST /api/v1/payments` 的真实 `BillPaidEvent BEFORE_COMMIT` 链路，并要求完成审计写入失败时账单、Payment、承诺和 WorkItem 同事务回滚。
- 2026-09-19：P011 演示体验门禁（v1.3.11）——TEST-AGT-001 增加暂停对象选择器无 UUID 旁路，AC-009 增加内部维修 Agent 决策详情与页面可观察性验证。
- 2026-09-19：P011 独立 Review 修复（v1.3.12）——新增暂停对象第 101 条分页/搜索行为回归、维修推荐不得误报 L1、最新决策/拒单顺序、L2 `APPROVAL_REQUESTED` 时间线及业主时间线脱敏集成回归。
- 2026-09-19：IMP-007（v1.3.13）——新增 processing polling 四类定时器回归：tick 间终态仍最终加载、加载后终态停止、显式失败继续、异常继续且无未处理 rejection。
- 2026-09-21：三端视觉质量门禁（v1.4.0）——新增 Design Token、管理端 `1440 × 900`、移动端 `390 × 844`/窄屏、Agent/Risk 语义、键盘焦点、触控目标与小程序真机检查要求；纯视觉变更不新增 FR，但改变页面行为时必须按需求链传播。
- 2026-09-25：新增 TEST-OPS-001，验证 Dashboard 待审批汇总严格等于同账号待审批队列可见总数并覆盖单角色、多角色、无权限与查询失败语义（v1.4.1，P013-8a）。
- 2026-09-25：管理端 15 菜单同屏原型对照与缺 API 空态记录（v1.4.2，P014-UI-12）；视觉几何与业务数据验收分开记录。
- 2026-09-22：增加小程序认证、业主/维修链路、Web 回归及视觉验收 TEST-MP-001～007（v1.4.3，F001/P013）。
- 2026-09-28：增加 TEST-WO-007，覆盖管理端工单 7 日趋势、当前 SLA 快照、角色/租户边界及查询失败状态（v1.4.4，P016-B01）。
- 2026-09-28：增加 TEST-WO-008，覆盖管理端单笔创建/派单的角色、幂等、推荐人、L1/L2/L3 响应与冲突反馈（v1.4.5，P016-B01-22.a）。
- 2026-09-28：经负责人确认新增 TEST-WO-009 业务验收范围，覆盖批量分派逐项隔离、权限、上限、版本、幂等与审计（v1.4.6，P016-B01-22.b）。
- 2026-09-28：负责人批准 C03 六项技术/体验决定，TEST-WO-009 冻结请求校验、HTTP/恢复、进度授权、表/RLS/保留、两连接竞争、P95 及失败审计写入故障断言（v1.4.7，P016-B01-C03）。
- 2026-09-28：负责人选择异步 Worker 方向，更新 TEST-WO-009 的受理/恢复验证提案；Worker 最终失败恢复和完成 SLA 未确认，本文转 Review，不授权编码（v1.4.8，P016-B01-C03 性能复审）。
- 2026-09-29：按负责人确认更新 TEST-WO-009 清理边界：RUNNING 不清理，COMPLETED 后保留 24 小时；增加失败 Worker 长期待恢复的数据保留/监控验收。其余异步恢复交互与完成 SLA 仍待 Review（v1.4.9，P016-B01-C03）。
- 2026-09-29：负责人确认 FailedTask 关联恢复闭环与无完成 SLA；更新 TEST-WO-009 异步 Worker、租约、恢复、性能断言，独立 Review 通过并转 Active（v1.4.10，P016-B01-C03）。
- 2026-09-29：负责人接受 reason 暂存例外及未完成批次无固定期限保留后果；TEST-WO-009 增加 WorkflowTask/Retry payload 生命周期、完成时清除、接口/日志/审计脱敏及既有派单记录保留断言（v1.4.11，P016-B01-C03）。
- 2026-09-29：TEST-WO-009 增加批次完成与 payload tombstone 原子提交/回滚、提交后重投幂等断言。实现复验登记 C03-BLK-RETRY-001；负责人确认仅批量派单可额外人工 Retry 3 次后，新增限额、并发、审计和其他任务类型隔离验证（v1.4.13，P016-B01-C03 / ADR-019）。
- 2026-09-29：B01 Phase 5.5 验收完成：RLS 跨 Tenant/Community（数据库级读写 + 接口级 404 隐藏）、租约过期重领与部分提交后中断恢复（无重复副作用、payload tombstone）、24 小时清理边界与长期 FailedTask 保留、L2/L3 风险竞态无审批/工作项副作用五项集成用例通过（`WorkOrderIntegrationTest` 全类 40/40）；真实进程登录态端到端在一次性隔离库验证 202 → COMPLETED、逐项成功、审计关联与 payload 清理。TEST-WO-009 断言均有验收证据。同轮全量 `clean verify` 曾报 workorder↔workflow 模块环（C03-BLK-MODULITH-001），负责人批准方案 Z（`workorder.api` 声明批量任务端口、批量 TaskHandler 归 workflow）解环后，Modulith 结构验证与全量门禁通过（v1.4.14，P016-B01-C03）。
- 2026-09-30：负责人确认 FR-OPS-004“我的待办”为角色可见范围语义（ROLE-001 全域/002 客服/003 计费与催缴/004 工单，多角色并集，不按个人指派）；修正 Dashboard 指标口径并新增 TEST-OPS-002 覆盖工作台待办列表的范围、分页、空态、失败与跨租户（v1.4.15，P016-B02-C01）。
- 2026-09-30：负责人确认 P016-B02-C04 审计统计规则；新增 TEST-OPS-003，覆盖六个上海自然月趋势、30×24 小时登录异常账号规则、ROLE-001 限制、未知账号排除、租户隔离及整体失败语义（v1.4.16）。
- 2026-09-30：TEST-OPS-003 补充月趋势 `[月窗口起点, asOf)` 的左闭右开边界样本，断言窗口起点计入、asOf 等值及之后排除，并明确上海月桶归属和异常统计同一 asOf（v1.4.17，P016-B02-C04 Review 修订）。
- 2026-09-30：新增 TEST-IDN-004，覆盖 C07 本周 OwnerAccount.createdAt 汇总、手工/导入来源、停用账号、上海周边界、ROLE-001/002、Tenant 隔离、零值/失败态及不返回账号明细（v1.4.18，P016-B02-C07）。
- 2026-10-02：补全 TEST-IDN-004 可执行断言：明确当前统计端点的角色矩阵（含 ROLE-003 通配路由风险）、认证失败、Tenant/Community 隔离、asOf 前后边界、只读副作用与页面不可用态（v1.4.19，P016-B02-C07 Coding Ready 核查）。
- 2026-10-02：负责人接受 P016-B02-C03 内部账号审计建议；新增 TEST-IDN-005/AC-040 覆盖账号变更动作、审计原子性/拒绝独立审计、脱敏、角色隔离和失败语义，并覆盖 AccountList 操作历史面板（v1.4.20）。
- 2026-10-02：按负责人批准的 C06 规则新增 TEST-IDN-006/AC-041，覆盖业主账号手机号编辑的角色、租户、并发、Session、审计脱敏/原子性和前端状态（v1.4.21）。
- 2026-10-02：按负责人继续推进的 C09 规则新增 TEST-OPS-004/AC-042，覆盖站内服务公告的受众预览、异步逐项入箱、限频、失败恢复、隐私审计和本人可见性（v1.4.22）。

- 2026-10-03：负责人确认 C10 导出规则；新增 TEST-OPS-005/AC-043，覆盖权限/租户、范围/上限、CSV 安全、操作审计先提交与无服务器留存（v1.4.23）。
- 2026-10-03：按负责人确认的 C05 规则新增 TEST-SM-011/TEST-OPS-006，并将状态机索引更新至 001~011；补齐 Case 队列未分派筛选、重开后已分派 OPEN 可转派、已分派 OPEN 禁止认领、If-Match 先于 no-op 及转派目标资格失效时不接受 no-op 的断言（v1.4.24）。
- 2026-10-03：TEST-SM-011/TEST-OPS-006 明确拒绝审计仅限写拒绝、Case 读取被拒不写拒绝事件，与 PRD BR-033 口径统一（v1.4.25）。
- 2026-10-03：新增 TEST-IMP-003，映射 AC-045/046，覆盖 ROLE-001 历史列表分页/全量状态计数/字段白名单与固定模板预检的文件边界、模板错配及零持久化副作用（v1.4.26）。
- 2026-10-04：按 ADR-020 将 TEST-IMP-003 的 AC-046 验收细化为：Multipart 容器临时缓冲仅限请求期，成功与失败响应结束后均无残留文件（v1.4.27）。
- 2026-10-04：P016-B03-DEFECT 修复 `listImportErrors` 分页越界 500→400，TEST-IMP-002 质量说明补错误列表分页越界断言（offset<0、limit 越出 1..100 返回 400 `VALIDATION_FAILED`，合法边界不变），不新增 TEST 编号；OpenAPI 同步补登该操作 400 响应（v1.4.28）。
- 2026-10-04：传播 P016-B04 AC-047～051，分配 TEST-CS-002～004、TEST-KB-002～003、TEST-SEC-013、TEST-REL-004，并记录 Intent/检索来源、扫描能力、关键词语义、幂等存储及跨模块事务仍未解阻；未分配 TEST-MIG-006、未新增或运行测试（v1.4.29）。
- 2026-10-04：独立 Spec Review 增加 TEST-CS-004 的来源消息发送方资格断言，并将其列为负责人决策门槛；测试编号/实现仍待 Phase 放行（v1.4.30）。
- 2026-10-04：负责人确认首响中位数/样本数、标题/正文关键词匹配语义及转单来源消息类型；TEST-CS-002、TEST-KB-002、TEST-CS-004 和 AC 映射同步更新。仍未新增或运行测试（v1.4.31）。
- 2026-10-04：修正 AC-047/AC-048 行末残留的已决事项表述（原“首响公式……待解阻”“关键词匹配字段/规则待解阻”与已确认的 B04-D14/D15 及 §11/§12 TEST 定义矛盾）；改为“首响中位数与样本数按 B04-D14 确认”“关键词标题/正文与大小写不敏感字面子串规则按 B04-D15 确认”，仅保留 Intent 有效统计状态与引用覆盖/检索分母两项待核实技术事实（v1.4.32）。
- 2026-10-04：负责人依独立 Review 建议确认 B04-D17～D20 并同步质量说明：TEST-CS-002 补首响样本当日归属与零样本 null/0 语义（D17）；TEST-KB-003 与 AC-049 补导入幂等边界（D19）；TEST-CS-003 与 AC-050 补幂等记录统一 24 小时保留期（D20）；TEST-CS-004 与 AC-051 补同一来源消息内容冲突 409 断言（D18）。未新增 TEST 编号、未运行测试（v1.4.33）。
- 2026-10-04：按负责人指示落实 B04-D21～D24：TEST-CS-002 覆盖 `statDate` 与跨日首响回填、Intent 单项 unavailable；TEST-KB-002 覆盖命中率暂缓及关键词日志隐私；TEST-CS-004 固化 D18 的四字段原始请求指纹比较，TEST-REL-004 覆盖 operation/actor 幂等隔离。未新增或运行测试（v1.4.34）。
- 2026-10-05：负责人确认 B04-D25/D26；TEST-CS-002 与 AC-047 增加 ROLE-002 客服域全量范围、无个人指派过滤、三种有效 AgentControl PAUSED scope、会话列表/详情项暂停标记与底层状态并存断言，以及统计响应只返回聚合值的契约断言（v1.4.35）。
- 2026-10-07：传播 P016-B03-04.b：新增 TEST-PROP-001、TEST-SEC-014、TEST-CON-006、TEST-UAT-004 并映射 AC-052，覆盖最近编辑时间聚合/no-op/乐观锁、认证角色与隔离、响应/Client 契约及隔离环境页面验收（v1.4.36）。
- 2026-10-07：按 07.b M2 Review 修订 TEST-CS-002/AC-047：补同一快照并发边界、事件 `createdAt <= asOf` 等值/晚于断言和历史 cohort 不回放状态；明确统计 API k6 P95≤1 秒为获授权实施后的 M5 验收，不是编码前置（v1.4.37）。
- 2026-10-07：按负责人确认补充 TEST-PERF-001 的 P016-B04 07.b 测试用合成负载基准：2,000 Conversation/20,000 Message、目标 500 cohort、明确 sender/channel/state/keyword/首响分母及 AgentControl scope 重叠；标注为测试基准而非产品容量承诺，数据构造脚本仍待授权实施（v1.4.39）。
- 2026-10-08：按 ADR-022 新增 TEST-REL-005，覆盖 Filter/MVC 数据库连接故障统一 503 Problem Details、REQUEST/ERROR dispatch、普通 SQL 错误与已提交响应边界，以及隔离 PostgreSQL 连接不可用/恢复的真实 HTTP 流程（v1.4.40）；本次将验收机制写准为应用账号连接故障注入，版本升至 v1.4.41。
- 2026-10-08：完整套件故障注入发现 JDBC 回滚异常会以 `TransactionSystemException` 覆盖连接终止原因；TEST-REL-005 增加事务系统异常/SQLState 57P 分类及 `57014` 排除断言。全量 Java verify 923/923（v1.4.42）。
- 2026-10-08：传播11.b负责人B01～B03批准设计：Phase3搜索优先，category精确输入/本页建议，共谓词/稳定分页/只读REPEATABLE_READ/安全错误；热门operation等Deferred，搜索未实施、Coding Ready未批准（v1.4.43）。
- 2026-10-09：传播 B04-D30/D31（23.b）：TEST-CS-003 补初始化控制事实回归（创建者再接管/他人冲突/归还/统计口径）与历史结果重放边界；TEST-SEC-013 补重放路径敏感信息防护与 404 隐藏；TEST-REL-004 补真实 PostgreSQL 并发矩阵（创建与停用/解绑竞争、幂等并发、赢家回滚、writer 键交叉、24h 边界、重放无副作用、死锁回滚）；AC-050 映射同步。未新增 TEST 编号、未运行测试（v1.4.44）。

- 2026-10-09：23.b Changes Required补91字符与完整writer口径、I1～I5初始化消费、同Key C9、R1～R6物理清理/恢复/隔离/期限验收；不标记任何新增测试通过（v1.4.45）。
- 2026-10-09：负责人二轮 Review 确认 B04-D32～D36：23.b 验收补项转已批准（四字段初态、miniapp"等待物业人员处理"定向测试、清理 R1～R6 含 5 分钟在线 DB 目标≠WAL/备份擦除、可信双域配置缺失安全失败）；C8/C9/R1～R6 运行结果须实施阶段取得不得预标通过。未新增 TEST 编号、未运行测试（v1.4.46）。
- 2026-10-11：TEST-KB-003 补 2026-10-11 技术设计冻结事实（System Design §11.3 解析栈/资源参数/两张表持久模型、OpenAPI v1.1.43 契约）与最小 PoC 实测结论（限制拒绝、强杀、堆上限、ZIP 双限、崩溃残留、合规样本 0.5～1.7 秒）；实现类测试在实施授权后执行，未实施不标 PASS。未新增 TEST 编号（v1.4.47）。
- 2026-10-11：TEST-KB-003 补编码前定向修正三项验收断言（孤儿对象防护：标记后崩溃不重 claim/补偿 120 秒宽限期收敛；双域复合外键：跨域 SQL 拒绝与 1:1 唯一；失败重放：返回首次错误状态码非 201、过期重 claim、异载荷 409 优先），契约引用更新 OpenAPI v1.1.44。未新增 TEST 编号（v1.4.48）。

- 2026-10-12：按负责人23.c D1～D4设计决策定向传播：规范化/历史重放唯一分支、持久回源及端口/来源/事务/清理；两项Major修订待独立复审，未授权业务编码或运行验证。
- 2026-11-20：v1.4.61，补充两步切型、候选预验和未知回执的验收口径。
- 2026-11-20：v1.4.62，登记员工规则查询、语义许可及部署绑定的本轮变更。
- 2026-11-20：v1.4.63，补齐 P017 同终点验收、制度对照、回执恢复与滚动发布的本轮口径。
- 2026-11-22：v1.4.67，登记一期双许可、字段投影、本人读权与期限、澄清和回执的待执行用例。
- 2026-11-22：v1.4.68，登记首问原子受理、并发回放、恢复原会话和新旧协议兼容验收。
- 2026-11-22：v1.4.69，登记本地近期历史回看的权限、顺序、期限和只读验证。
- 2026-11-24：v1.4.70，登记 P017-T05 审计/审批只读查询（AC-061）的越权负向、可见性等价 golden、目录兼容与固定 eval 验收。
- 2026-11-24：v1.4.71，按独立实施审查 Minor 修正 T05 验收措辞——等价对照限定同一时间窗与域集合（审计默认 24 小时、排除 SECURITY），如实说明 Playwright 仅覆盖审计正向步骤、固定 eval 尚未接入真实模型 suite。
- 2026-11-24：v1.4.72，登记 P017-T06 审计异常处置只读查询（AC-062）的越权负向、SECURITY 排除与计数口径、目录兼容及 B4 兜底回归。
- 2026-11-25：v1.4.73，登记 P017-T07 工作对话角色感知：`availableTools` 与三角色可见集合、客服权限说明、未知 ID 容错及目录不可用区分。
- 2026-11-25：v1.4.74，登记 P017-T08 客服工单/会话只读工具（AC-063）：白名单、越权、多角色并集与撤销、目录 v4 兼容。
- 2026-11-25：v1.4.75，登记 P017-T09/T10 财务明细、运营看板与制度检索（AC-064/065）的白名单、越权、null 语义、知识 PUBLISHED 与目录 v6 兼容；同步 T07 能力数量。

## TEST-BILL-14B：账单趋势定向验收

- 覆盖默认六个月、自选 1/12 个月、缺少一端/非法月份/逆序/13 个月拒绝，按上海月份跨 UTC 边界归桶，右边界排除，空月及五渠道补零。
- 用真实 PostgreSQL 18.4 验证小数精度、一笔多分配/多调整不放大、跨期调整归原收款、原始/调整/净额对账及既有收缴率不同口径。
- ROLE-001/003 成功，未登录 401、ROLE-002/004/005 拒绝；跨 Tenant/Community 及连续请求不泄露。复用隔离 Testcontainers，不访问演示/共享业务库。
- 前端验证默认月份、范围校验、金额精度、渠道零分母、loading/empty/error/retry 和旧请求结果抑制；执行 typecheck/lint/build 与受影响回归。负责人手工视觉验收单独记录，不由自动化代替。
- 合并前仍需适用的完整 verify、verify:security、CI 和独立代码 Review；定向检查不替代合并门禁。

## TEST-COL-14D：欠费运营筛选与逾期阶段定向验收

- 真实 PostgreSQL 校验 dueDate 到查询时上海自然日的逾期天数，以及第 1/6/7/14/15/29/30 天阶段边界；已缴、取消、未到期和零余额不计入。列表、total、四阶段计数使用同一完整筛选集与一致性快照，分页不改变计数；最少/最多天数非法组合返回 400。
- 催缴任务按 createdAt 上海自然日含两端过滤，账单号/房屋编号关键词 trim、大小写不敏感、%/_/转义符按字面匹配，空白等于不筛选；total 与 items 同谓词、createdAt/id 稳定分页、状态与房屋可组合。不得按业主姓名搜索或把逾期阶段称作 Agent 风险等级。
- TEST-SEC-14D 覆盖 ROLE-001/003、未认证及无权角色、跨 Tenant/Community 的列表和聚合隔离。前端验证筛选参数、重置、分页、加载/空/失败/重试和旧请求抑制。负责人页面视觉验收单独记录；合并前仍需完整质量门禁、CI 和独立代码 Review。

## TEST-COL-15B：任务提醒记录查询与事实语义

- 真实 PostgreSQL 验证七种既有状态、全部/单状态过滤、上海创建日起止日含两端及右边界排除、空记录、分页、稳定排序和完整匹配集 SENT/FAILED/RETRY 计数；状态、倒置日期、非法分页拒绝。节点失败后重试成功覆盖原记录，不计历史尝试次数。
- SENT/FAILED/RETRY 均不得被解释成已送达；历史 SENT 没有消息关联，不保证实际消息创建，界面明确它是系统记录状态。真实存储没有可靠回执时返回 UNAVAILABLE。Mock 通知成功不作为外部送达证据。催缴函发送返回空消息 ID 时须用真实 PostgreSQL 验证发送失败、草稿不变及 sentAt 为空，既有非空消息 ID 成功路径保留。兼容旧提醒数组接口，详情及查询的阶段字段与生成 Client 一致。
- ROLE-001/003 允许，未认证及 ROLE-002/004/005 拒绝；跨 Tenant、同 Tenant 不同 Community 的任务与随机不存在任务均不得泄露记录或计数，使用 application_role 与 FORCE RLS 的隔离测试。
- 前端行为测试覆盖参数、筛选、重置、分页、加载/空/错误/重试、真实状态标签、详情切换与关闭后的旧响应抑制；执行受影响模块回归、typecheck/lint/build、OpenAPI 与生成 Client 一致性。负责人页面功能/视觉验收与独立代码 Review 分别记录，合并前仍须完整 verify、verify:security 及 CI。人工沟通关联依赖 14.f，不以虚构数据补验收。

- 2026-10-12：开发治理效率修订（v1.4.51）：明确开发/功能/PR 三阶段验证，追踪与人工验收按实际影响触发；关闭23.c质量阻塞并同步已完成验收；保留 CI 全量门禁及高风险隔离、并发、安全验证。
- 2026-10-13：收口旧规则（v1.4.52）：E2E 按关键流程/专项/里程碑触发，普通增量只验证受影响范围；保留 Agent 专项、真实数据库安全验证与 CI 完整门禁。
- 2026-10-13：增加 14.d 的 TEST-COL-14D/TEST-SEC-14D（v1.4.53）：逾期阶段边界、完整匹配集、双域隔离与页面筛选状态。

## TEST-COL-27C：人工新建催缴任务定向验收

- 真实 PostgreSQL 验证仅 ROLE-003 可对当前可信 Tenant/Community 内、状态未缴或部分缴费、未缴余额大于零、到期日早于上海当日且有主要缴费责任人的账单创建任务；成功返回 201 且 `source=MANUAL`，扫描生成任务 `source=SCAN`。账单不存在或跨域返回 404；未逾期、零余额、状态不可催缴或无主要缴费责任人返回 409 BILL_NOT_COLLECTIBLE 且不新增任务。
- 同一账单已存在 ACTIVE 或 PAUSED 任务时返回 409 STATE_CONFLICT 且任务数不变；`uq_collection_task_active` 部分唯一索引作为并发兜底。房屋存在未关闭服务争议时新任务初始 PAUSED（`pausedReason=DISPUTE`），争议关闭后仍需 ROLE-003 批准恢复；人工创建不得绕过争议暂停。
- 幂等：同 Idempotency-Key 同载荷重放首次结果且不重复创建，同键异载荷 409 IDEMPOTENCY_CONFLICT，缺失/超长键 400；同键并发由主键冲突阻塞后走重放，TASK_IN_PROGRESS 分支在同步事务下不可达，仅作防御保留。成功创建与 `COLLECTION_TASK_CREATED` 审计同事务原子提交，审计 `context` 含 billId 与 source 且不含业主个人信息；审计写入失败须整体回滚（无任务、无审计、无幂等残留），同键重试可成功。
- 并发：两个不同键请求同一账单最多一个成功、另一个 409，任务数与成功审计各 1；创建复用 `CollectionUnitLockService` 房屋事务锁（测试断言实际调用）并以 `uq_collection_task_active` 部分唯一索引兜底，与每日扫描、争议暂停、提醒跳过按同一锁串行。
- TEST-SEC-27C 覆盖 ROLE-001/002/004/005 与未认证拒绝、跨 Tenant/Community 404、application_role + FORCE RLS 下不可读写他域行。前端验证入口仅 ROLE-003 可见、欠费清单行内入口、重复提交禁用与稳定幂等键、409 提示并刷新、成功刷新列表。负责人页面功能/视觉验收与独立代码 Review 分别记录；合并前仍须完整 verify、verify:security 及 CI。

- 2026-10-16：增加 27.c 的 TEST-COL-27C/TEST-SEC-27C（v1.4.57）：人工建任务对象/来源/初态、去重与幂等、并发唯一、审计原子、角色与双域隔离、前端入口与冲突刷新。

## P016 B05 27.d 验证增量（2026-10-18）

- TEST-COL-27D：真实PostgreSQL验证受理/规范幂等/重复ID/空及100/101边界、未知对象整批无副作用、最高到期节点与日期变化、逐项部分失败/无对话、暂停/争议/结清、D30审批不发送且不复活拒绝/过期审批、并发批次及扫描防重、中断重领、retry只处理失败/中断未处理且固定原节点、成功与审计原子回滚。
- TEST-SEC-27D：401/403、ROLE-003服务层独立鉴权、跨Tenant/Community对象与批次404、V33复合外键及CHECK、应用角色FORCE RLS读写隔离、日志/审计/响应无正文及原始异常。空库及从V32增量升级验证。
- TEST-WEB-27D：真实Vue功能（可模拟API，必须明确）覆盖角色、跨页选择/清空/确认、重复提交防护、网络不明同key、部分结果/失败安全重试、刷新和卸载迟到响应、窄屏与键盘交互；负责人另做功能/视觉验收。
- 完整npm run verify、npm run verify:security、git diff --check及独立Code Review无Blocking/Major后才交付人工验收。以上不是外部渠道送达验证；不以Mock声称真实消息已送达，不提前关闭Phase 6。

## P016 B05 27.d-S1 验证增量（2026-10-18）

- TEST-COL-27DS1：真实PostgreSQL验证无会话时创建COLLECTION_REMINDER专用会话、WAITING_OWNER复用、RESOLVED重激活与审计、OPEN/WAITING_STAFF返回HUMAN_FOLLOWUP_PENDING且不写消息、同业主不同房屋不误用会话、并发批次只建一个专用会话、批量来源D30审批后建会话而扫描来源不建、严格路径异常整体回滚且无孤立会话/虚假SENT。
- TEST-AGENT-27DS1：SYSTEM消息与系统通知会话中的OWNER回复均不产生AgentRun；普通客服/业主消息登记行为不变。
- TEST-SEC-27DS1：V34来源CHECK与专用唯一索引、approval_request.requester_type默认值与CHECK、应用角色FORCE RLS跨社区不可读写、空库及V33增量升级。
- TEST-WEB-27DS1：客服列表/详情与业主对话展示COLLECTION_REMINDER来源及SYSTEM消息标识；负责人另做功能/视觉验收。
- 完整npm run verify、npm run verify:security、git diff --check及独立Code Review无Blocking/Major后才交付人工验收；不提前关闭Phase 6。

## P016 B05 28 验证增量（2026-11-14）

- TEST-COL-28：真实PostgreSQL验证角色矩阵（仅ROLE-003导出，ROLE-001/002 403、未认证401）、可信双域隔离、日期与status/stage枚举校验400、31自然日边界（31日成功/32日400）、10000行成功与10001行422无部分CSV、列白名单/手机号脱敏/提醒计数正确/稳定排序、每次请求恰好一条审计且摘要不含筛选UUID与行内容、审计写失败500零文件字节、响应头（attachment/no-store）与无留存、空结果仅表头。
- TEST-WEB-28：催缴任务面板导出入口仅ROLE-003可见、复用当前筛选、日期必填与31天范围校验、加载防重、非Blob错误响应不触发下载、成功Blob下载。
- TEST-BILL-31：真实PostgreSQL覆盖上传即校验（合法READY、非法逐行错误含行号/字段/错误码、批内重复保留首条、既有ACTIVE冲突、过期生效日期拒绝、>500行400、>2MiB 413、空文件400）、上传零写入、确认整批原子写入与审计恰好一条（摘要仅fileName/createdRows）、幂等同键重放不重复写入且异载荷409、If-Match版本409/正确200、确认时快照新冲突409且批次保持READY、写入失败全批回滚置FAILED无部分数据无审计、ROLE-001/002上传与确认403。
- TEST-WEB-31：收费标准页导入入口仅ROLE-003可见、上传后按READY/INVALID/CONFIRMED/FAILED区分展示、仅READY可确认、加载防重、确认携带幂等键与If-Match、版本冲突后关闭弹窗刷新、错误明细含行号/字段/原因/建议。
- TEST-COL-29：真实PostgreSQL覆盖无配置行SYSTEM_DEFAULT全启用、PUT全量四节点创建CUSTOM与审计恰一条、缺节点键/非法渠道400且不落行、旧版本409与新版本200推进、真实扫描停用节点不创建提醒不推进currentStage且恢复启用后正常触达推进、ROLE-001修改403、ROLE-002查看403。
- TEST-WEB-29：策略入口对催缴角色开放查看、仅ROLE-003可见保存按钮与可操作开关、保存携带If-Match、共用loading守卫、版本冲突重载配置、全量四节点提交渠道固定OWNER_WEB。
- TEST-BILL-16D：真实PostgreSQL覆盖调价申请创建（PENDING+审批请求生成、approval_id 回填）、同价400、过期生效日期400、停用标准400/404、重复PENDING 409、ROLE-001发起403、审批批准后原子生效（旧行收口至生效日前一天、新行ACTIVE继承名称/费类型/周期与原结束日期、history恰一条、审计恰一条、申请APPROVED含decidedBy/decidedAt）、ROLE-003审批通过、拒绝仅终止申请零标准变化、审批版本冲突（标准并发更新）致审批失效申请EXPIRED且无部分生效、生效历史查询含新旧两代。
- TEST-WEB-16D：调价入口仅ROLE-003可见、弹窗展示当前单价且校验新价/生效日期、提交防重、重复申请提示、申请列表与生效历史只读视图含状态与审批链接、版本冲突刷新提示、生效不回算历史账单的固定说明。
- TEST-COL-14F：真实PostgreSQL覆盖催缴通知专用会话与普通会话混合样本（窗口内/窗口外消息）、摘要计数与最近方向正确、普通会话计数不含通知会话与窗口外消息、无绑定业主null、无会话零计数、跨Tenant/Community不计入。
- TEST-WEB-14F：详情沟通概要卡展示通知会话计数/最近沟通/方向、同期沟通标注"非任务专属"、零计数空态如实、无正文入口。
- 完整npm run verify、npm run verify:security、git diff --check及独立Code Review无Blocking/Major后才交负责人人工验收。

## P018 LLM Wiki 验证增量（2026-11-26，Phase 1 分批执行中）

- `TEST-KB-004`（Wiki 状态机、不变量 I1～I9 与隔离）：真实 PostgreSQL（`application_role` + FORCE RLS）验证全双域复合外键/唯一索引、I1/I2 部分唯一索引、I3 `CHECK`、I7 `BEFORE UPDATE` 不可变触发器、编辑已发布页不中断旧发布版且不递增 `Lock Version`（保护 `compare` 不误报 409）、`DISABLED` 无草稿重发自动克隆最新 `SUPERSEDED`、停用自动拒绝并发草稿、`discardWorkingRevision` 拒丢弃未发布页唯一草稿、`ROLE-002/003` 活角色过滤与空列表/`404`、受众扩大至 `OWNER` 二次确认与差量审计、以及旧 `/internal/agent-tools/knowledge-search` 下线无旁路。
- `TEST-KB-005`（V30 1:N 单一清理与外发/策展护栏）：验证 `AC-049`/`TEST-KB-003` 向后兼容、存量 `knowledge_article_source` 回填、90 天清理单一归口 `knowledge_source_document` 并同事务将 `extracted_text` 置 `NULL`、`source_archived` 派生正确；`knowledge_outbound_setting` 默认关闭，作业创建与 Worker 派发双点返 `403 EXTERNAL_SEND_DISABLED`；Java Worker 90s 续约、分块失败整体 `FAILED` 零孤儿草稿、`CONFLICT_SKIPPED` 保护人工草稿、未核验引用服务端 `409 UNVERIFIED_CITATION` 及三条解阻路径审计、`KNOWLEDGE_CURATION` 独立限流/熔断/模板不波及在线通道与 P017 `deployment_proof`。
- `TEST-AGENT-002`（P018 扩充）：按 §12.1 覆盖客服两步式 LLM Wiki 导航、`RunQuotaTracker` 接线、`reply-message` TOCTOU `409 KNOWLEDGE_EVIDENCE_INVALID` → `create_work_item`、强类型 `AgentReplySource` 业主端裁剪、`knowledge_gap_occurrence` 交错重试真幂等与 PII 脱敏/200 上限/90 天归档，以及 ≥100 条评测集 `Recall@3 ≥ 90%`、`Precision@1 ≥ 85%`、忠实度 100%。评测集与 harness 固定在 `tests/agent_eval/wiki_retrieval/`（30 页/107 题），运行与结果口径见 [P018 检索评测记录](reviews/P018/retrieval-eval.md)；mock 基线不得作为模型质量或门槛 PASS 证据。
- 2026-11-26：v1.4.76，P018 Phase 0 传播——更新 `TEST-KB-002` 与 `TEST-AGENT-002` 替代条款，新增 `TEST-KB-004`/`TEST-KB-005` 验收口径（仅更新测试规格，未运行）。
- 2026-11-26：v1.4.77，P018 Phase 1 Ticket 03 实施——`TEST-AGENT-002` 主条款补齐 `usedSectionIds` 边界、系统截取 `snippet`（≤300 字）、客服 `RunQuotaTracker` `calls=4`/`input=16000` 超限降级、`AGENT_PAUSED`/`HUMAN_TAKEOVER` 不重复建单与 `knowledgeGapReason` 传递口径；Python 单测已按新口径通过（见 CURRENT P018 条目）。
- `TEST-KB-006`（P018 Phase 2 树、修订版回滚与双向链接）：真实 PostgreSQL（`application_role` + FORCE RLS）验证 `GET /knowledge/tree` 500 上限与 `ROLE-002/003` 活角色过滤及隐藏 `workingVersionStatus`；回滚仅允许 `SUPERSEDED` 目标（含 `DISABLED` 重发）、保留当前 `audiences/slug/page_type`、90 天归档历史引用不二次阻断、存在活跃草稿返 `409 WORKING_REVISION_EXISTS`、记录 `AuditEvent`；双向链接 `ROLE-002/003` 隐藏无权/草稿对端存在性、`SUPERSEDES`/`PREREQUISITE` 成环返 `409 LINK_CYCLE_CONFLICT`、`PROPOSED` 拒绝置 `REJECTED`、`ACTIVE` 删除物理清除、手动重建激活旧 `REJECTED` 行。
- `TEST-KB-007`（P018 Phase 2 缺口复发、`GAP_TO_FAQ` 与手工闭环）：真实 PostgreSQL 验证 `V52`（`knowledge_curation_job_gap` FORCE RLS + `source_gap_id` 双域外键）；`RESOLVED`/`ARCHIVED` 缺口复发受 200 上限保护自动重开 `OPEN`，`IGNORED` 保持静默且支持手动恢复；`GAP_TO_FAQ` 缺经理要点 400、外发关闭 403、1 作业最多落 1 篇 FAQ 提案，批准发布同事务将关联 `OPEN` 缺口置 `RESOLVED` 并回填 `resolved_article_id`（退回保持 `OPEN`）；手工 `sourceGapId` 草稿发布同事务自动 `RESOLVED`。
- `TEST-KB-008`（P018 Phase 2 检索调试沙盒零副作用与隔离）：验证仅 `ROLE-001` 可调用（`002/003` 403）、`OWNER` 视角完整两步 Dry-Run（含单级与 `CATEGORIES_REQUIRED` 两级目录、`NO_MATCH`/`INSUFFICIENT`/只读证据复核诊断）、执行前后 `conversation`/`message`/`work_item`/`knowledge_gap`/`knowledge_gap_occurrence`/`agent_run` 行数零变化且恰新增 1 条 `AuditEvent`、5 次/分钟与 50 次/日限流 429、Python 沙盒复用独立故障域且 P017 `deployment_proof` 回归通过。
- `TEST-KB-009`（P018 Phase 2 前端一致预览、Diff 与 Playwright 工作台 E2E）：Java 与 Web Vitest 共享 Golden Fixture 断言 `SectionSplitter` 100% 一致；纯 TS 段落级 LCS Diff 与零 `v-html` 防 XSS 单测全绿；Playwright 工作台 E2E 覆盖左侧树切换与筛选、实时章节预览、双向链接增删审批、修订版 Diff 与回滚、缺口转 FAQ、沙盒 Dry-Run 与 `ROLE-002/003` 权限隔离。
- 2026-11-27：v1.4.78，P018 Phase 1 Ticket 07——登记 Wiki 检索评测集/harness 路径（30 页、107 题、`Recall@3`/`Precision@1`/无答案识别/忠实度）并明确 mock 基线不得作为模型质量证据；真实模型评测待具备模型网关配置的环境执行。
- 2026-11-27：v1.4.79，P018 Phase 2 设计收敛传播——新增 `TEST-KB-006`～`TEST-KB-009`（树/回滚/链接、缺口复发与 `GAP_TO_FAQ`、沙盒零副作用、Java/TS Golden 与工作台 Playwright E2E 验收口径，均待实施后执行）。
- `TEST-KB-010`（P018 Phase 3 员工助手 `kb.article.search` 升级与 `staff-query-tools-v7`）：真实 PostgreSQL 验证 `ROLE-001/002/003` 按库内活角色 `WikiScope` 检索已发布修订版与章节（命中 `title/summary/aliases/headings/section` 并返回 `pageType/revisionNo/sectionHeading/sectionAnchor`、不含正文全文与草稿/无权页）；`internal_wiki_outbound_enabled=false` 时自动降级仅查 `OWNER` 并返回 `internalWikiExcluded=true` 与规范提示；`V1`～`V6` 历史抽屉兼容与 `deployment_proof` 校验通过。
- `TEST-KB-011`（P018 Phase 3 维修/追缴单步轻量 Wiki 接入、软降级与红线）：验证 `ToolWhitelist` 扩至 `WORK_ORDER`/`COLLECTION` 且服务端按 `agentType` 推导 `{REPAIR}`/`{COLLECTION}` 零跨受众泄漏；外发关闭返 `200 + skippedReason: INTERNAL_WIKI_OUTBOUND_DISABLED` 且无失败告警；服务端强制 2 页/4,000 字与 `FLAT` 超限 `BUDGET_EXCEEDED`；Python `RunQuota(calls=4/input=12000)` + 主决策预留安全垫 + 3.0s 硬墙钟软超时（超时/空目录/报错/超额静默降级并记 `wikiOutcome`）；维修修复 `description=""` 传参且 L3 清单与自动派单 8 条件不可被 Wiki 覆盖；追缴保留 D30 确定性模板、`record-payment-promise` 确定性回执、L2 审批与零减免承诺；不向 `knowledge_gap` 写维修/追缴未命中。
- `TEST-KB-012`（P018 Phase 3 多受众检索调试沙盒与文案对齐）：验证仅 `ROLE-001` 可调用、`OWNER` 向后兼容、`STAFF`/`REPAIR`/`COLLECTION` 在外发关闭时返 `403 EXTERNAL_SEND_DISABLED`、开启后按生产真实检索链路演练（`STAFF` `simulateRole=ROLE-002/003` 活角色隔离、`REPAIR`/`COLLECTION` 无客服试答、物理零业务表写入与限流审计）；验证 `KnowledgeBasePage.vue` 内部外发开关说明文案更新与 `StaffFinanceChatPage` 对 `ROLE-002/003` 暴露「制度检索」。
- `TEST-KB-013`（P018 Phase 3 多 Agent Eval 与全量门禁）：新增员工助手、维修与追缴固定 Eval 套件（CI 确定性 mock 全绿 + 1 次真实 `deepseek-flash` 端到端冒烟记录）；全量 `npm run verify`、`npm run verify:security`、Level C 双轴独立代码 Review PASS 与负责人端到端验收 PASS。
- 2026-11-27：v1.4.80，P018 Phase 3 设计收敛传播——新增 `TEST-KB-010`～`TEST-KB-013`（员工助手 `v7`、维修/追缴 3.0s 软降级与 L3/L2 红线、多受众沙盒与多 Agent Eval 验收口径，均待实施授权后执行）。
