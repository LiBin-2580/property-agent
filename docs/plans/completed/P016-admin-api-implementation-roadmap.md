---
title: 管理端 API 实施分批路线图
plan_id: P016
status: Archived
version: 0.9.116
owner: 项目负责人
reviewers:
  - 纵向业务负责人
created_at: 2026-09-28
last_updated: 2026-11-19
scope:
  - 基于已 Review 通过的 P015，将保留的 P014 API Candidate 按业务域和依赖关系规划实施批次与顺序
  - 标出分类、Ready 状态、跨批次依赖、影响范围与验证重点
  - 确定各 Batch 主 Spec 与独立 Spec 的建议边界；本路线图不创建任务 Spec
out_of_scope:
  - 修改业务代码、OpenAPI、生成 Client、数据库、产品规则或权限
  - 将 Candidate 纳入升级路线等同于业务细则已经确认或授权直接编码
governing_document: docs/PLANS.md
related_documents:
  - docs/plans/completed/P015-admin-api-gap-review.md
  - docs/plans/completed/P014-admin-prototype-layout-refinement.md
  - tasks/completed/P014-UI-12-admin-prototype-fidelity.md
  - docs/02-v1-prd.md
  - docs/03-product-design.md
  - docs/04-domain-model.md
  - docs/05-system-design.md
  - docs/06-api-contract.yaml
  - docs/07-ai-agent-spec.md
  - docs/08-quality-spec.md
  - docs/traceability-matrix.md
source_of_truth_for:
  - P014 API Candidate 的建议业务批次、批次依赖和全局实施波次
  - 各 Batch 主 Spec 与独立 Spec 的建议粒度
---

# 管理端 API 实施分批路线图

> **归档记录（2026-11-19）**：负责人确认本路线图收口并批准归档。B01～B05 已关闭，B06/B07 已随 PR #79 合入 main（merge `a311a98`），工程验证、独立审查与负责人验收见 `docs/reviews/P016-B06-B07/`。延期项不计交付：`08.c` 原 Run 续跑、Runtime 原始日志与完整快照、`13.b` 决策证据扩展等，以各 Batch 章节延期记录为准。未来重启延期范围须重新确认业务必要性与授权。

## 1. 目标与使用边界

将 P015 已完成并经负责人 Review 通过的 API Gap Review，转成按业务聚合度和依赖排序的实施路线图。负责人已确认全部 Candidate 均纳入产品升级路线并沿用本文件顺序。P015 是当前实现现状、分类和 Ready 判断的核查基线；本文件安排候选顺序和 Spec 粒度，不替代逐项业务规则、API 契约和编码就绪 Review。

后续子项按 §5 和 Level A/B/C 复用已有记录，只有实质性新设计或复杂交接需要时建立必要 Spec/计划；普通项可凭明确用户请求、Issue/PR 或已有主 Spec 实施，不逐项创建独立 Spec/Spec Review。适用的文档、Readiness、高风险 Review 和验证门槛仍保留。A/B/C/D 是 P015 历史缺口分类；D 项不新建 API，只作受影响回归基线。

## 2. 规划依据和约束

- 输入基线：`docs/plans/completed/P015-admin-api-gap-review.md` v1.2.1，负责人已确认本轮 Review 通过；32 个父 Candidate 拆为 75 个子能力：A=3、B=20、C=24、D=28。
- 当前 API Candidate 及编号来自 `tasks/completed/P014-UI-12-admin-prototype-fidelity.md`（P014 已于 2026-10-03 归档，候选清单随其归档）；不因出现在原型或本路线图中而获得产品授权。
- 页面和流程以 Active PRD / Product Design / Domain Model / AI Agent Spec / Quality Spec 为准；Java 为 `apps/server/src/main/java/com/propertyagent/server/` 下的模块化单体，前端位于 `apps/web/src/admin/`，Python Agent Runtime 的实际仓库路径是根目录 `agent-runtime/`。
- PostgreSQL 是现有业务事实源；`agent-runtime` Checkpoint 使用独立逻辑库。每一批所列“数据库”表示可能触及的既有实体或需要评估的结构影响，不预先承诺新增 Migration。
- P015 的源码证据为静态核查，不是运行时端点验证。路线图不把 operationId 或生成 Client 的存在当成 Java/Python 已运行可用。
- 一个 Batch 可含多类 Candidate，但内部顺序必须服从全局实施波次。D 项只作现状回归、不产生 API 实施；若 D 基线被列为某 Batch 的 Phase 门槛，仍须完成该 Phase 验收。Candidate 纳入路线不等于业务细则或代码实施已获确认；细则在 Batch Spec 中定义并 Review。

### 分类和风险口径

- **A**：契约、Client、服务端和 Active 流程已有，只缺管理端接线。
- **B**：已有契约或部分能力，但字段/查询不足，或契约与服务端实现不一致。
- **C**：P015 核查时 Active 文档/当前实现尚未定义该能力，或属于新的写操作、批处理、导入导出、策略、Agent/跨服务范围；全部纳入升级路线，细则在 Spec 阶段定义。
- **D**：已有能力满足本子项，无新增 API 实施。
- **低风险**：只复用既有 API/DTO 和权限，无新增关键语义；复用已有依据轻量实施和定向回归，不强制任务 Spec。
- **高风险**：触及权限、审计、金融/个人敏感数据、状态机、幂等并发、批处理、文件安全、策略或 Agent/跨服务边界。

## 3. 全局实施波次

批次是按领域划分的依赖包；实际启动时还须遵循下表的跨批次波次。某批次中的 C 项可能排在更后波次，不因与同域 A/B 项同批就提前。Batch Spec 可按既定顺序编写；Spec 阶段负责定义该 Phase 的业务细则、产品文档变更和验收。每个 Batch 的代码实施 Phase 严格串行：Phase N 的适用设计/Review、就绪、实施与验收门槛未完成，不启动 Phase N+1；已批准主 Spec 或有效记录覆盖的普通项不重复 Spec Review/阶段批准，授权覆盖后按顺序连续执行。同一 Phase 列出多个子项时也按行内明确写出的先后顺序逐项完成，不并行修改。P015 的 Not Ready 是现状 Gap Review 结果，不阻塞 Batch Spec 编写；若某项在其实施 Spec Review 时仍缺关键规则，只阻塞该项及真实依赖它的实施，不自动阻塞无依赖的其他 Batch。不同 Batch 可否并行由 §5 依赖图决定。

| 波次 | 工作内容 | P015 子能力范围 | 放行条件 |
|---|---|---|---|
| W0 既有能力接线 | 复用现有契约、Client 与服务端的低风险前端接线 | `01.b`、`02.c.1` | 核对既有页面字段、分页、角色范围和错误状态即可，不要求新的独立任务 Spec |
| W1 已实现能力基线与普通查询 | 对相关 D 项保持现状并做受影响页面回归；若页面只缺展示且已有 DTO，按 D 处理 | 所有 D 项；不产生新 API | 明确数据范围与当前分页/详情响应语义 |
| W2 查询扩展 | 增加经批准的查询字段、筛选、统计或聚合 | 所有 B 类读取子项；`27.b` 为契约/服务端不一致例外，按 W3 写操作处理 | 核对指标口径、字段来源、权限与分页；公开契约变化才更新 OpenAPI/Client，覆盖关系变化才更新追踪，不自动拆 Spec |
| W3 普通写操作 | 单笔、人工触发的已有/新业务写操作及其必要审计落库 | `22.a`、`02.c.2`（既有账号动作的审计记录缺口）、`27.b`（已有契约的后端实现缺口）、`06.b`、`23.b`、`27.c` | 核对 Active 规则、角色、状态、审计、幂等和并发；普通项复用已有设计，新增高风险语义完成必要设计/独立 Review 后按序实施；不借修复扩展 Candidate 范围 |
| W4 批量操作 | 批量通知、批量分派、批量提醒 | `20`、`22.b`、`27.d` | 明确全成/部分成功、幂等键、失败重试、限频/审批、审计和补偿 |
| W5 导入/导出 | 文件摄入及数据导出 | `10.c` 中经确认必须由服务端解析文件的部分、`17`、`18`、`19.b`、`21.b`、`28`、`30`、`31` | 在对应 Spec 中定义字段/模板、文件安全、角色裁剪、完整分页、敏感字段、失败报告、留痕、事务或部分成功语义 |
| W6 策略与状态机 | 变更状态或可调规则/策略的能力 | `03.c`、`08.d`、`15.c`、`16.d`、`25.b`、`26`、`29` | 在对应 Spec 定义产品规则、状态机、版本/回滚、审批、审计和权限，并先传播至 Active 文档；Spec Review 前不得实施 |
| W7 Agent / 跨模块与 Runtime 集成 | Runtime 详情/恢复、Conversation 与 WorkOrder/Collection 关联、跨模块事实归集 | `08.c`、`14.f`、`23.c`、`24.b`，及需 Runtime 的能力 | 明确 Java 中介、Tenant/角色裁剪、数据脱敏、模块/API 与事务边界；仅在真实调用 Runtime 时核对内部认证、幂等和降级 |
| W8 Dashboard 聚合 | 跨业务运营摘要、统一动态与健康度；在底层数据稳定后进行 | `01.c`；`01.a` 保持已实现 D 基线 | 相关业务指标来源、时间窗、去重、可见域、失败语义和质量指标全部稳定；不得反向制造底层业务字段 |

**顺序说明：**W0 只指无业务写副作用的既有能力接线。`22.a` 虽为 P015 的 A（契约、Client、Java 和产品流程已存在），但管理端尚未接入的是创建/分派写操作，因此仍按 W3 普通写操作排队，并复用已有主 Spec/设计核准表单字段、角色、状态、审计和并发；需要新增关键语义时补适用设计与 Review，不因写入口接线自动另建 Spec；这不是新增 API，也不改变其 A 分类。“字段映射预览”`10.c` 先作为导入查询/展示能力在 W2 澄清方案，若确认须文件解析/上传后返回则落入 W5；`10.b` 是普通批次历史/累计查询，只属于 W2。`21.b` 是文件导入，放 W5。`27.b` 虽在 P015 为 B，但实际是有契约、缺 Java 写端实现，因此不得归入 W0 接线。收费调整/策略等即便同属财务，也必须等 W6；Agent 相关工作不得因现成 Runtime operation 而绕过 W7。

**Batch 内部通用顺序：**具备相应子项时，依次推进既有接线 → 简单查询/基线 → 查询扩展 → 单笔普通/复杂写 → 批量操作 → 导入/导出 → 策略/状态机 → Agent/跨模块；跳过的类型不需要占空 Phase。各批次 Phase 表把该顺序落到具体 Candidate，并服从全局 W0～W8。单笔写操作即使 API 已存在，也按副作用与复杂度进入写 Phase；“API 已有”不等于“可并行随手接”。

## 4. 业务域批次

### Batch B01 — 工单查询与单笔操作

- **业务目标：** 在现有工单列表/详情能力之上，优先完成授权的单工单管理入口；指标扩展、批量分派与会话关联另按门槛推进。
- **包含 Candidate / 分类：** `12.a D`、`12.b B`、`13.a D`、`13.b B`、`22.a A`、`22.b C`、`32 D`。
- **Batch 内部 Phase（按序放行）：**

  | Phase | 子项 / 类别 | 工作与进入下一 Phase 的条件 | 全局波次 |
  |---|---|---|---|
  | 1 既有闭环与查询基线 | `32 D` 隔离环境手工验收及 `12.a D`、`13.a D` 列表/详情与角色回归 | W1 / 2026-09-28 已完成 |
  | 2 工单统计查询 | `12.b B`：最近 7 个 `Asia/Shanghai` 自然日（含今天）按 `createdAt` 统计；SLA 为查询时当前快照，沿用 FR-WO-011，覆盖待接单/处理中/待验收并排除终态；缺少必要计时事实排除于 overdue 并计入 incomplete；完整聚合失败显示 unavailable，空日为 0；不含“即将超时”。C01 Spec Review/Coding Readiness、实施及验证均完成 | W2 / 2026-09-28 已完成 |
  | 3 决策证据扩展 | 负责人确认当前 B01 不新增人员绩效、技能细项、规则日志或 Runtime 证据字段；`13.b` 保留在升级路线但延期，不计为已交付。延期处置记录已于 2026-09-28 完成（C02 已归档），关闭本 Batch Phase 3 门槛；若未来重新启动须重新确认业务必要性、权限、来源和隐私规则。Runtime 子范围如重启仍走 B06 Phase 4/W7，禁止浏览器直连 | W2；延期子范围不实施；Phase 3 已完成 |
  | 4 单笔普通写 | `22.a A` 创建/单条分派；依赖 B03 已有房屋/楼栋读取基线（`04.a D`），不等待 B03 的统计/导出；已实施并验证：Web 141/141、typecheck/lint/build、OpenAPI 与 Client 检查通过；ROLE-001 登录态只读冒烟通过；完整写操作浏览器验收待隔离数据环境 | W3 / 已完成 |
  | 5 批量写 | `22.b C`；异步 Worker、无完成 SLA、ADR-018 reason 生命周期及 ADR-019 批次专属最多 3 次人工 Retry 已确认；OpenAPI v1.1.17、V27/Client/实现完成；Phase 5.5 验收完成（2026-09-29），模块环按方案 Z 解除，Modulith 与全量门禁通过；负责人于 2026-09-29 确认关闭 B01，Spec 已归档 | W4 / 已完成 |

  Phase 严格串行：B01 Phase 1–5 全部完成，负责人于 2026-09-29 确认关闭，主 Spec 与 C03 Child Spec 已归档；13.b Candidate 仍延期且不计交付。22.a 自动化及构建验证通过；ROLE-001 登录态只读冒烟完成，完整写路径浏览器 E2E 与统计接口最新后端复验仍为既有遗留（负责人指示不做浏览器视觉验收，本轮未执行）。Phase 5（22.b）同步实现 P95 超过 1 秒目标，已按批准方案改为异步。Phase 5.1–5.5 验收完成（2026-09-29）：新增 RLS 跨租户/社区、租约过期重领与部分提交后中断恢复、24 小时清理边界与 FailedTask 长期保留、L2/L3 风险竞态测试，`WorkOrderIntegrationTest` 全类 40/40；真实进程登录态端到端在一次性隔离库验证 202 → COMPLETED、逐项 SUCCEEDED、无重复派单、审计关联与 payload 清理，隔离库与临时服务已清理，常驻演示库未写入。全量 `clean verify` 曾报 workorder↔workflow 模块环（`C03-BLK-MODULITH-001`），负责人批准方案 Z 后改为 `workorder.api` 声明任务平台端口、批量 TaskHandler 归 workflow，依赖恢复单向并同步 System Design §7.3（v1.1.9）；`MigrationTest` 计数修复为 31，Modulith 与全量门禁通过。`C03-BLK-RETRY-001` 与 `C03-BLK-MODULITH-001` 均已解除。B02 为路线图下一批，本轮不自动启动。
- **风险：** 低：沿用 `12.a/13.a` 现有查询并为既有实现做回归。中：`22.a` 新 UI 写入口，要求单笔授权、If-Match/并发和字段校验；`32` 的隔离环境手工验收已完成并归档。高：批量分派和跨 Conversation 链接。
- **Batch Spec / 实施状态：** B01 主 Spec 与 C03 Child Spec 已于 2026-09-29 关闭并归档；`12.b` C01 已完成；`13.b` 在 B01 延期且不计交付；`22.a` 完整写路径浏览器 E2E 与统计接口最新后端复验仍为负责人接受的既有遗留，不阻塞本次批次收口。`22.b` reason 生命周期及最多 3 次人工 Retry 已实现并通过边界、并发和隔离回归；Phase 5.5 RLS、中断恢复、24 小时物理清理、登录态端到端已验收，方案 Z 解环后 Modulith 与全量门禁通过。路线图下一批为 B02。
- **涉及页面：** `WorkOrderListPage.vue`、`WorkOrderDetailPage.vue`。
- **Java 模块：** `workorder`；需要审批协同时使用现有 `approval` 接口；既有审计走 `operations`。
- **Python 模块：** 默认无；若 `13.b` 的决策原始事实只能从 Runtime 获取，须在 W7 边界评审后再纳入 `agent-runtime/src/agents/repair/`，不允许浏览器直连。
- **领域实体：** WorkOrder、WorkOrderAssignment、WorkOrderEvent；必要时 ApprovalRequest、AuditEvent。
- **数据库：** 既有工单、指派、事件及 timeout settings。V25 创建批次/项表；V26 forward-only 调整保留期；新增 V27 为 FailedTask 增加批量专属人工 Retry 计数/上限字段。均禁止修改既有 Migration。
- **权限：** 管理端工单列表/详情、统计和写操作按现有 OpenAPI 限 ROLE-001/002；ROLE-004 仅访问个人维修端页面及维修 API，不进入管理端全量查询或聚合；不可因复用 API 扩大可操作角色。
- **状态机：** `STATE-WO-001`；重开仅保留 P016 已确定的 CLOSED 前端范围；批量分派逐工单校验状态/版本。
- **测试范围：** 工单列表筛选/分页/管理端与维修端角色隔离；单笔创建与指派成功、拒绝和重复提交；If-Match 冲突与状态冲突；重开按钮仅 CLOSED 且有申请；批量方案经 Spec Review 后逐单部分失败、重试与审计；SLA 指标的时间边界。B01 当前不实现 13.b 新增证据字段；12.b 不包含未获批的“即将超时”指标。

### Batch B02 — 身份、账号与运营审计

- **业务目标：** 复用身份和审计基础能力，补齐授权的本人工作项/登录查询接线；再按事实完整性扩展账号历史与审计分析。
- **包含 Candidate / 分类：** `01.b A`（个人 WorkItem 接线，早于跨域 Dashboard）、`02.a D`、`02.b D`、`02.c.1 A`、`02.c.2 B`、`03.a D`、`03.b B`、`03.c C`、`06.a D`、`06.b C`、`06.c D`、`06.d B`、`06.e B`、`20 C`、`30 C`。
- **Batch 内部 Phase（按序放行）：**

  | Phase | 子项 / 类别 | 工作与进入下一 Phase 的条件 | 全局波次 |
  |---|---|---|---|
  | 1 既有能力接线 | 先接 `01.b A` 本人 WorkItem，再接 `02.c.1 A` 账号登录记录；分别建立 Spec 并完成角色可见范围与审计域核对，不并行修改。`01.b` 按负责人确认的角色可见范围语义实施并于 2026-09-30 通过视觉验收（`95cd108`）；`02.c.1` 经授权实施完成并于同日验收通过（`839b58e`，账号行只读“登录记录” + 右侧面板账号上下文/加载/空态/失败重试/请求序号防串数据）。**Phase 1 已闭环** | W0 |
  | 2 现状回归基线 | 回归 `02.a/02.b/03.a/06.a/06.c D` 的账号、审计 DTO 和角色域，不重复建详情 API。**已完成（2026-09-30）**：身份/审计/业主账号与安全隔离既有用例合计 108/108，Web 185/185，无回归、未新增端点 | W1 |
  | 3 普通查询扩展 | 顺序仍为 `03.b` → `06.d` → `06.e`。C04、C07 均于 2026-10-02 完成负责人验收并关闭；C08 按当前 Active F001 不含微信授权登录/身份绑定的边界 Deferred，不建统计接口、不返回推算 0%。Phase 3 收口，转入 Phase 4 C03；Deferred 的 C08 不编码 | W2 |
  | 4 审计记录与账号普通写 | 先完成 `02.c.2 B` 既有账号动作的 AuditEvent 写入/脱敏；之后在 Spec 中定义 `06.b C` 的可编辑字段/角色/绑定约束并传播到 Active 文档，再按 W3 实施，不属于 W6 策略项。C03、C06 均完成实施、自动门禁和负责人功能验收并关闭 | W3 / 已完成 |
  | 5 批量通知 | `20 C`；C09 Child Spec Review 通过、Coding Ready；已完成 V28、公告 API/Worker、管理端和业主端页面。Java 全量 `clean verify` 786/786，Web 定向 4/4、typecheck/lint/build 与 OpenAPI 均通过；全量 Web 200/201，余一项既有导入结果页 Token 断言失败。负责人于 2026-10-03 确认功能/视觉验收通过 | W4 / 已完成，Phase 5 关闭 |
  | 6 审计导出 | `30 C`；规则已由负责人确认，Child Spec Review/Coding Readiness/实现/静态门禁、负责人功能/视觉验收与 TEST-OPS-005 自动化验证均通过；Phase 6 已关闭、C10 归档 | W5 / 已完成 |
  | 7 状态化异常处理 | `03.c C`；D1–D8 已确认并完成 Active 传播；zcode 完成 M1–M5 实施与自动验证；负责人确认视觉验收通过并指示归档；三条实现 Review 遗留已修复并重跑门禁（877/877）；2026-10-04 隔离环境真实 HTTP 验证 38 项通过 | W6 / 按负责人指示归档；自动门禁与隔离接口验证已收口 |

  查询扩展先于审计写入；账号编辑、通知、导出、异常闭环按既定 Phase 和 Spec 粒度处理。Phase 严格串行；Spec 可按序编写，只有未通过 Spec Review 的能力及其依赖实施被阻塞。
- **Batch Spec / Review 状态（2026-10-04）：** C01/C02 已交付；C03/C04/C06/C07/C09/C10 经负责人验收关闭，C08 Deferred。C05 于 2026-10-04 完成独立 Review 并正式关闭：三条实现 Review 遗留已修复并重跑门禁（877/877）；隔离环境真实 HTTP 验证 38 项全部通过，环境已清理、常驻演示库零写入（证据见 `evidence/P016-B02-C05-evidence.md`）。负责人视觉验收已通过；功能页面验收未单独记录。B02 整体已于 2026-10-13 经核验并按负责人明确指令关闭；C08 Deferred 不计交付，C05 页面功能验收未单独记录的限制保留。
- **风险：** C05 归档时的三项实现 Review 遗留（409 后原因输入丢失、读拒绝审计口径、If-Match 错误优先级）已于 2026-10-03 全部修复并重跑门禁；隔离接口验证已于 2026-10-04 完成。既有 V29/RLS、事务审计、模块依赖和隐私风险恢复步骤见归档 ExecPlan。
- **Batch Spec 状态：** `03.b` C04 与 `06.d` C07 已关闭，`06.e` C08 Deferred；Phase 4 的 C03/C06 已关闭。Phase 5 C09 已完成并由负责人验收关闭，实施记录归档于 `docs/plans/completed/P016-B02-C09-owner-notification-implementation.md`；Phase 6 C10 已完成实施、负责人功能/视觉验收与 TEST-OPS-005 自动化验证，Phase 6 关闭。`03.c` C05 已经独立 Review 并正式关闭，Phase 7 完成；B02 已关闭（2026-10-13），上述延期项和验收限制保留。
- **涉及页面：** `AdminHome.vue`、`AccountList.vue` / 内部账号页、`OwnerAccountsPage.vue`、`AuditEventPage.vue`。
- **Java 模块：** `identity`、`operations`；通知发送服务/Worker 的实际边界需依据获批方案再映射，不预设新模块。
- **Python 模块：** 当前无必需修改；若通知只通过已有 Agent/Runtime 通道，则须重新评估其边界，不能把 Agent 工具当管理端授权。
- **领域实体：** InternalAccount、OwnerAccount、RoleAssignment、AuditEvent、WorkItem；通知与收件状态实体由 B02 Spec 定义。
- **数据库：** 现有 identity、role assignment、audit_event、work_item。账号变更审计可评估复用 append-only AuditEvent；异常闭环、通知回执或新增账号统计事实若需新字段/表，须先审 schema 和 migration 必要性。
- **权限：** 内部账号/审计主要 ROLE-001；业主账号按 ROLE-001/002 页面和 API 字段域；C09 仅 ROLE-001 发起/查询批次，ROLE-005 仅本人收件，受众为同社区 ACTIVE 且有有效房屋绑定的账号；C10 导出仅 ROLE-001 且绑定可信 Tenant/Community。
- **状态机：** 账号 ACTIVE/停用及绑定不变量 INV-015；AuditEvent 只追加；若做 `03.c` 必须新评审异常处理状态，不得改写审计事实。
- **测试范围：** 按 accountId 的登录事件过滤、Tenant/角色越权、context 脱敏、账号停用/编辑不破坏绑定、审计追加失败语义、统计窗口边界、通知同意/退订/限频/部分失败、导出范围与操作留痕。

### Batch B03 — 社区台账、联系人与 Excel 导入

- **业务目标：** 先巩固社区/房屋和联系人现有数据，再补齐获准的导入历史与固定模板映射预检；沿用通用 Import Wizard，禁止造一套联系人专属导入。
- **包含 Candidate / 分类：** `04.a D`、`04.b B`、`05.a D`、`05.b B`、`10.a D`、`10.b B`、`10.c B`、`18 C`、`19.a D`、`19.b C`。
- **Batch 内部 Phase（按序放行）：**

  | Phase | 子项 / 类别 | 工作与进入下一 Phase 的条件 | 全局波次 |
  |---|---|---|---|
  | 1 既有台账与导入基线 | 回归 `04.a/05.a/10.a/19.a D` 的列表、房屋关联、模板和通用 Import Wizard；只复用，不建联系人专属导入 | W1 |
  | 2 普通历史查询 | `10.b B`：仅 ROLE-001 查询可信 Tenant/Community 仍保留批次的白名单元数据和六状态全量计数；默认 20、最大 100，按 createdAt/id 倒序稳定分页；不新增保留策略 | W2 |
  | 3 查询与映射扩展 | `04.b B`、`05.b B` 按负责人指示 Deferred，不计交付、不阻塞后续；`10.c` 固定 V1 模板映射预检的 Spec Review 与正式 Coding Readiness 已通过 | W2 |
  | 4 文件处理及导出 | `10.c` 服务端预检已实施、自动验证及负责人功能/视觉验收完成；`18 C` 与 `19.b C` 均按负责人指示 Deferred，不计交付、不实施。未来若重启导出，必须分别重新获得 V1 授权并完成 Active 文档与 Coding Readiness | W5 |

  Phase 严格串行；Batch Spec 可按序编写。10.c 预检只返回固定列匹配状态、不创建批次或写业务数据；正式上传须在对象存储/建批次前重复校验结构。Coding Readiness、Phase 4 编码与自动验证、负责人隔离环境功能/视觉验收均已完成；10.c Child Spec 与 ExecPlan 已归档。
- **风险：** 低：复用 `04.a/05.a/10.a/19.a`。中：只读批次历史与服务端文件预检需守住 ROLE-001、字段/文件不落日志及 Tenant 边界；容器请求期临时缓冲必须在成功/失败后清理。未批准入住/联系人字段、未授权批量导出、错误导入造成批次部分写入仍是边界。
- **Batch Spec / 实施状态（2026-10-04）：** P015 分类保持 Gap Review 快照：`04.b/05.b/10.b/10.c=B Not Ready`、`18/19.b=C Not Ready`。负责人决定 `04.b/05.b/18/19.b` Deferred，不计交付；10.b Phase 1 回归（28/28 + 分页 total 探针 3/3）及 Phase 2 实施、自动验证均已完成，负责人已通过隔离环境功能/视觉验收并收口 Phase 2（证据 `evidence/P016-B03-10b-evidence.md`）。10.c Spec/方案与 ADR-020 已获批；负责人验收后正式完成 Phase 3 Coding Readiness，按当前 Active 文档 PRD v1.1.24、Product Design v1.1.25、Domain v1.1.12、System v1.1.19、OpenAPI v1.1.32、Quality v1.4.31、Traceability v1.1.29 交叉核对，内容/阶段 Blocking=0，Coding Ready=是。Phase 4 已获负责人单独授权：编码、自动验证与负责人隔离环境功能/视觉验收均已完成（固定模板 `ImportTemplateValidator`、`previewImportMapping` 仅 ROLE-001、正式上传前置复验、前端预检门禁；Java 全量 890/890、前端定向 10/10、typecheck/lint/build、小程序与 Python 通过、OpenAPI 通过，证据 `evidence/P016-B03-10c-evidence.md`）；10.c Child Spec 与 ExecPlan 已归档。首次手验遇旧 Java 进程返回 405，重启后负责人复验通过；本轮只补状态收口，未重跑门禁。**B03 Batch 状态：已关闭（2026-10-07）**——10.b/10.c/04.b 已交付并验收；05.b/18/19.b Deferred、不计交付，Spec 留根目录；04.b ExecPlan 已归档；遗留 API 韧性事项登记 `tasks/P016-API-RES-api-resilience.md`。2026-10-05 负责人同意恢复并批准 04.b 中"台账最近编辑时间"窄范围方案（六项决策按 Child Spec 推荐落定）：已传播 PRD（FR-ADM-013/AC-052，现为 v1.1.29）与 Product Design PAGE-ADM-002（现为 v1.1.30）；经首轮 Spec Review（六条意见修订）、复审（no-op/乐观锁规则补齐）与负责人短复核，**Spec Review 通过、Design Ready 达成**；契约经负责人按 API 契约规范确认（`GET /api/v1/community/last-edit`/`getCommunityLastEdit`）并冻结进 OpenAPI，Client/Quality（TEST-PROP-001/SEC-014/CON-006/UAT-004）/Traceability 已同步，Coding Readiness=Ready；负责人单独授权编码后实施与自动验证于 2026-10-07 完成（Java 全量 897/897、Web 定向 4/4、typecheck/lint/build 通过，证据 `evidence/P016-B03-04b-evidence.md`），实施后经负责人代码核查退回一轮并修正（no-op 响应版本同步、并发验证去 RLS 假阳性、补跨 Tenant 负向断言、新增服务层测试 4 项），Java 全量 902/902；同日负责人委托 agent 完成隔离环境真实 HTTP 验证（步骤 1/2/3/5 通过；停库约 60 秒服务端返回真实 500、错误体为 Tomcat HTML 非 Problem Details——全局异常处理缺口已登记 API 韧性任务），并于浏览器手动确认页面通过（不可用态/重试/恢复显示），**TEST-UAT-004 完整通过，04.b 已完成并计交付**；入住率/分类统计继续 Deferred。
- **涉及页面：** `CommunityLedgerPage.vue`、`OwnerContactPage.vue`、`ContactList.vue`、`ImportWizardPage.vue`。
- **Java 模块：** `property`、`importjob`，以及联系人与业主账号绑定时的 `identity`；文件访问按现有对象存储/上传服务边界。
- **Python 模块：** 无。
- **领域实体：** Community、Building、PropertyUnit、OwnerContact、OwnerContactUnit、OwnerAccount、PropertyOwnerBinding、ImportBatch。
- **数据库：** 既有 Property Ledger 与 ImportBatch/Error 表。04.b/05.b Deferred，不加字段；10.b/10.c 复用既有实体和状态，预检不创建批次或持久化文件；18/19.b Deferred。
- **权限：** 台账/联系人既有 API 按 ROLE-001/002 字段域；通用导入、导入历史、映射预检限 ROLE-001；18/19.b Deferred，不开放导出权限。
- **状态机：** 导入沿用 `STATE-IMP-001` 上传—校验—确认/失败；必须保持确认事务整批原子写入、幂等和错误报告；不得把户主绑定等同入住。
- **测试范围：** Phase 1 回归既有模板、重复联系人多房屋复用、INV-015、整批失败回滚和确认幂等；TEST-IMP-003 覆盖历史列表角色/Tenant/分页/计数/字段白名单及服务端预检模板结构、文件限制和零副作用。Deferred Candidate 不实施、不纳入测试。

### Batch B04 — 客服会话与知识库

- **业务目标：** 保持既有会话/消息与知识发布闭环，按授权补查询字段；任何员工发起会话、文件导入或转工单都要先明确主体、关联和安全边界。
- **包含 Candidate / 分类：** `07.a D`、`07.b B`、`11.a D`、`11.b B`、`21.a D`、`21.b C`、`23.a D`、`23.b C`、`23.c C`。
- **Batch 内部 Phase（按序放行）：**

  | Phase | 子项 / 类别 | 工作与进入下一 Phase 的条件 | 全局波次 |
  |---|---|---|---|
  | 1 既有交互基线 | 回归 `07.a/11.a/21.a/23.a D` 的会话、文章创建/发布与客服消息；不重复已有 CRUD/接线 | W1 |
| 2 会话查询扩展 | `07.b B` 首响中位数/样本数、上海 `statDate` cohort、跨日回复回填与零样本语义（D14/D17/D21）已确认；Intent 主题按 D22 暂缓并单项 unavailable。统计契约及 D25/D26 已传播至当前 OpenAPI v1.1.39：ROLE-002 覆盖当前可信范围客服域全量，PAUSED 按客服 Agent/Owner/Conversation 适用 AgentControl scope 的有效暂停筛选，会话行保留底层 `controlState` 并返回 `agentPaused`。M2 技术方向 Review 有条件通过；07.b 契约/Spec Review 于 2026-10-07 通过。负责人已确认 TEST-PERF-001 的 2,000 Conversation/20,000 Message、目标 cohort 500、比例分母与 AgentControl scope 重叠（测试基准，不代表产品容量），并批准 ADR-021 的 07.b 专用只读组合 Mapper 例外。编码前证据已取证审查通过（evidence/P016-B04-07b-evidence.md）；B04 正式 Review、Phase 1 验收、Coding Readiness 经负责人拍板通过后，同日授权 Phase 2 编码；**07.b 已收口归档（2026-10-08）**：M4/M5 完成（k6 P95 27.73～43.55ms、真实 HTTP 七场景、独立 Review 14/15 修复、全量 923/923），M6 负责人豁免页面视觉验收（HTTP 证据替代、豁免如实记录） | W2 |
| 3 知识检索扩展 | `11.b B` **已收口归档（2026-10-09）**：搜索/分类/状态组合/稳定分页/安全错误/001热门unavailable 交付；M1～M5 实施、Review 两缺陷修复、Java 948/948、真实HTTP 23/23、P95≤570ms、负责人视觉/功能验收通过；热门operation/命中率/遥测/回填Deferred（原分析未实现） | W2 |
| 4 普通写入口 | `23.b C` **已收口归档（2026-10-10）**：M1～M5 全部通过，M4 独立 Review（V1 单社区清理边界与 Mapper 修复复核）/完整门禁 PASS、M5 负责人功能/视觉验收 PASS；M4 实测全量 verify Java 981/981、Web 287/287、Python 130/130、小程序 38 通过、Playwright 5/5、安全扫描 PASS、隔离真实 HTTP/RLS、默认 60 秒调度墙钟 SLA 通过；PR #56 已合入 main（merge `3932957`），ExecPlan 归档至 completed/；不得提前实施 21.b/23.c | W3 |
| 5 文件导入 | `21.b C` **M0～M5 已完成并通过（2026-10-12 负责人功能/视觉验收 PASS）**：最小 PoC（17 用例）实测解析限制/强杀/堆上限/ZIP 双限/崩溃残留并证实同步可行（合规样本 0.5～1.7 秒）；PDFBox 3.0.8 + POI 5.4.0、子进程参数、`knowledge_import_credential`+`knowledge_article_source` 两张表、claim/完成/补偿事务边界定稿于 System Design §11.3；OpenAPI v1.1.45 上传契约；Child Spec/Quality/Traceability/Domain Model 已同步，ExecPlan 已建。M4 独立 Review 与安全门禁 PASS；M5 负责人功能/视觉验收 PASS。V30 仅用于隔离环境，公开生产上传另行安全评审；PR #58 已合并 main（merge `f63c260`）；计划归档至 completed/ | W5 |
  | 6 跨域关联 | 23.c C：D1～D5、M1～M5及负责人功能/视觉验收、M4完整验证、独立代码Review均完成；PR #60 已合并 `main`（merge `c44994f`） | W7 |

  Phase 顺序和真实跨 Phase 依赖保持不变；`23.c` 不得先于 Phase 4 和 B01 `22.a` 前置核实。已批准主 Spec 覆盖的低风险/常规子项不因 Phase 切换重复建 Spec 或申请人工确认；各 Candidate 仍须满足其适用的权威文档、风险和放行门槛。
- **Batch Spec / 当前状态（2026-10-12）：** 07.b、11.b、23.b、21.b 已交付；23.c D1～D5、M1～M5、负责人功能/视觉验收、M4 完整验证和独立代码 Review 均通过，PR #60 已合并 `main`（merge `c44994f`）。B04 已于 2026-10-13 经核验并按负责人明确指令关闭；Intent/热门分析/命中率/遥测/回填 Deferred 不计交付。
- **当前 Blocking：** 23.c 无未完成门禁。B04 批次收口已获负责人明确授权并完成；公开生产知识上传继续要求独立安全评审，不沿用可信演示验收。V31 及业务安全边界保持既有记录。
- **风险：** 低：已接线的 `23.a` 与文章创建/发布 `21.a`。中：只读查询/检索扩展。高：消息隐私、文件投毒/误发布、员工代业主开会话、来源会话转工单时的跨实体信任与事务。
- **已确认事实与延期事项：** `07.b`、`11.b`、`21.b`、`23.b` 的历史设计和交付事实按各自记录保留；`21.b` 可信演示版不集成扫描，公开生产上传另行安全评审。`23.c` 已完成设计、实施、完整验证、独立 Review、负责人功能/视觉验收，并随 PR #60 合入 `main`；无待办契约事实。其他 Candidate 的延期/授权状态仍按对应 Batch 和批准记录执行。
- **涉及页面：** `ConversationListPage.vue`、客服详情页、`KnowledgeBasePage.vue`；交互规则见 Active PAGE-CS-001/002、PAGE-KB-001 与 FLOW-011～013。
- **Java 模块：** `customerservice`、`knowledge`；07.b 仅按 ADR-021 使用 `customerservice` 专用只读组合 Mapper；转工单需经公开模块 API 依赖 `workorder`，不得跨模块引用内部 Repository/DTO 或将 07.b 例外扩用。
- **Python 模块：** B04 不新增检索命中遥测或 Runtime 写入路径；员工会话创建和关联关系由 Java 作为可信业务边界。
- **领域实体：** Conversation、Message、Intent、KnowledgeArticle、KnowledgeDocumentSource、ConversationWorkOrderSource；实体为概念来源，具体物理表/字段尚待 Review。
- **数据库：** 既有 conversation/message/intent/knowledge_article。B04 暂不增加 Intent 写入和检索遥测；知识来源/导入批次、conversation-workorder link 与 D24 原始请求指纹载体当前不能假定已有，确认需要后再决定是否 Migration。
- **权限：** ROLE-001/002 客服数据范围；文章管理 ROLE-001；消息内容和 Agent 上下文仅按最小必要字段返回。
- **状态机：** `STATE-CS-001`、`STATE-KB-001`；消息只追加；知识内容只有 PUBLISHED 可供 Agent 自动回答；转工单不得绕过 WorkOrder 状态机。
- **测试范围：** Quality 已分配 TEST-CS-002～004、TEST-KB-002～003、TEST-SEC-013、TEST-REL-004；跨日回填、Intent unavailable、引用覆盖门槛、D18 指纹、幂等作用域及文件解析限制/事务模型列入验收范围（21.b 解析与同步预算已按 System Design §11.3 冻结）。07.b 相关 Phase 1 定向 Java 57/57、Web 12/12 已通过；新能力尚未实施，Phase 1 负责人验收仍待完成。

#### B04 Phase 6 最小执行计划（复用本ExecPlan，D1～D5设计授权）

本节补齐PLANS §3要求，不另建重复ExecPlan或Child Spec；具体实现文件/锁和测试唯一引用[23.c Child Spec](../../../tasks/completed/P016-B04-23c-conversation-to-work-order.md)。

1. **元数据/目标**：P016-B04 Phase6 / 23.c；人工转单且可持久回源，单源至多一工单，错误顺序按Child §4.3。任务已交付。
2. **现场**：2026-10-12 PR #60 已合并 `main`，合并提交 `c44994f`；不以旧分支快照替代当前 Git 状态。
3. **范围/排除**：仅23.c；复用B01人工创建核心、23.b资格/幂等结构，禁止Agent私有入口/自动派单/历史推断回填，不修无关Agent实现，不动其他Phase。
4. **权威/文件**：PRD BR-038/AC-051、Domain INV-021、PAGE-CS-002、System §8.4、OpenAPI v1.1.46、Quality TEST-CS-004/SEC-013/REL-004与Child §7精确文件表。
5. **Migration占用**：实施前复核最大版本V30，新增V31；最新JAR已在一次性PostgreSQL 18.4空库成功应用到V31并完成HTTP验证。未对项目持久数据库执行Migration；合并前若基线变化须重新核查占号。
6. **M0门禁**：D1～D5已确认并传播，定向独立Spec Review/负责人批准与Coding Readiness通过，负责人已明确授权实施；M0完成。
7. **M1～M3顺序**：OpenAPI/生成Client→V31来源表约束/RLS→公开人工建单端口及Backend事务/锁/幂等/审计/清理→Controller/详情→Frontend已完成；具体变更引用Child §7～§8。
8. **定向验证**：真实PostgreSQL的Migration/双域RLS、双连接并发、资格竞争、故障注入回滚、清理隔离及D1/D2输入组合已执行；各类通过证据见M4记录与Child测试矩阵。
9. **M4/M5及合并**：全量 `npm run verify`、`npm run verify:security`、最新 JAR 隔离真实 HTTP、真实 PostgreSQL 回归、独立代码 Review 与负责人功能/视觉验收均通过；PR #60 已合入 `main`（`c44994f`）。
10. **人工验收**：负责人已确认选人工源、建单/回源、刷新重试、冲突与权限拒绝的功能/视觉验收通过。
11. **传播**：本轮批准事实已传播，Client正式生成留M1；进度/Blocking变化才同步父计划/CURRENT/追踪，交付后才CHANGELOG。D5仅Child单文件跟踪，其他tasks/evidence仍本地材料。
12. **风险/恢复**：来源候选键/FK/RLS增量与快照敏感性、资格竞争/共享表作用域/事件链回滚是重点；Migration正式应用前按环境要求备份，失败停阶段并修forward-only，不reset/删库/删业务记录。事务异常整笔回滚，未知结果保持原Key/载荷，禁止失败事务内继续写。
13. **进度/发现**：[x] D1～D5设计确认/定向修订；[x] 独立定向复审/负责人Spec Review；[x] Coding Ready/实施授权；[x] M1～M5与全部验收门禁；[x] PR #60 合并 `main`。M4 Review 中发现并修复 V31 对历史错域 Message 的全表外键风险及两个清理任务异常串扰，差量复核通过。
14. **决策日志**：2026-10-12负责人确认D1原始字段/省略null边界、D2唯一分支与历史例外、D3管理回源、D4端口/来源/锁/事务/清理、D5Child单文件跟踪；不扩大Agent门禁。
15. **结果/复盘**：23.c 已完成 M1～M5、负责人验收和 PR #60 合并；Batch B04 是否整体关闭仍按其余批次事项单独决定。
16. **修订记录**：2026-10-12补本节最小执行门禁/占用与批准事实；2026-10-12追加M4验证和M5验收；按 PR #60 合并事实完成状态同步，未新增重复计划。

### Batch B05 — 账单、收费标准与催缴

#### Phase 7 28 实施记录（2026-11-14）

- 负责人 2026-11-14 确认 28 规则包（敏感字段/筛选/权限/形态/审计，推荐方案全选）并授权连续实施。设计记录 `tasks/P016-B05-28-collection-export.md`（本地）；实施与独立 Review 详见 [实施Review](../../reviews/P016-B05-28/implementation-review.md)。
- 实施：OpenAPI v1.1.57 新增 `exportCollectionTasks`（POST /api/v1/collection-tasks/export，x-roles ROLE-003）并再生成 Client；后端 `CollectionTaskExportService`/`CollectionTaskCsvEncoder`/`exportRows`（有界查询 10001、可信双域、FORCE RLS、`maskPhone` 行内脱敏、审计先行零字节、`@Transactional(readOnly, REPEATABLE_READ)`）；前端催缴面板导出入口（仅 ROLE-003、非 Blob 不下载）。无新 Migration；ADR-023 扩展节与 System Design §5.2 已登记（负责人验收确认后生效）。
- 验证：TEST-COL-28 单元 8/8 + 集成 21/21（真实 PostgreSQL + 真实审计）、TEST-WEB-28 10/10、催缴模块回归 143/143、全量 `npm run verify`（Java 1160/1160、Web 370/370）ALL CHECKS PASSED、`verify:security` PASSED（web vite→7.3.7、移除 miniapp 未使用 vue-i18n 真修复；DCloud 工具链限时例外续签 2026-12-31，负责人已在验收清单确认「忽略」）。
- 独立差量 Review：首轮 0B/3M/3m（M-1 排序断言缺失、M-2 审计域文本不一致、M-3 ADR-023 扩展登记缺失；m-1/m-2/m-3 测试补强）全部修复，复跑通过。
- 状态：**已关闭**。负责人 2026-11-15 直接确认功能/视觉验收通过，并一并确认两项治理项（ADR-023 2026-11-14 扩展节生效、vite 6.4.3 两条限时例外接受至 2026-12-31），记录见 [验收清单](../../reviews/P016-B05-28/page-acceptance-checklist.md)；经 PR #76 合并 main。`31 C` 的后续状态见下方 Phase 7～9 连续实施记录。

#### Phase 6 27.d 启动与实施边界（2026-10-18）

- 负责人已明确授权业务规则核查 → 必要设计 → Spec Review → Coding Readiness → 前后端编码 → 自动化验证 → 独立 Code Review → 修复 → 人工验收交付，同一范围内连续推进；不执行 Commit/Push/PR/Merge、不提前关闭 Phase 6、不进入 Phase 7。
- 启动证据：`git fetch origin` 成功；`main=origin/main=4341ce0`，包含 27.c 的 PR #70 merge `29f1955` 及 Phase 5 关闭记录 PR #71；工作区干净。从 origin/main 创建 `codex/p016-b05-27d-batch-reminders`。
- 已核查复用点：`CollectionDailyScanServiceImpl` 的 1/7/15/30 节点、`CollectionReminderCommandServiceImpl` 的 prepare/claim/send、`CollectionUnitLockService` 房屋事务锁、`CollectionLetterSendExecutor` 与逐任务 L2 审批、`CollectionNotificationAdapter` 的 OWNER_WEB 站内消息，以及现有 workflow 异步批次范式。消息 ID 非空才可记录发送成功，不代表送达或已读。
- **负责人已确认产品决定**：本轮两组选项均选择推荐方案，解除P015 27.d人工批量推送语义缺口：① 仅 ROLE-003 勾选已有任务，跨页保留明确 ID，无筛选全选；每任务每批只处理最高已到期节点，沿用既有节点防重，不额外补发、不提前发送，暂停/争议/结清/终态逐项跳过；② 仅 OWNER_WEB 与既有模板，1/7/15 天确认后发送、30 天仅创建或复用草稿及逐任务 L2 审批。不增加渠道、自定义内容或额外催缴次数。
- 实施与交付记录：最小设计位于本地 `tasks/P016-B05-27d-batch-reminders.md`；Active PRD/Domain/Product Design/System Design/Quality/Traceability已同步，V33已登记占用；OpenAPI v1.1.56四个批量operation及Client已生成，契约校验通过（64项既有warning）。独立Spec Review差量PASS，Coding Ready（见 [设计Review](../../reviews/P016-B05-27d/design-review.md)）。最终 `npm run verify`（Java 1103/1103、Web 357/357、小程序 38 通过/4 项既有跳过、Python 130/130、迁移至 V33）、`verify:security`、`git diff --check` 与相关 E2E 23/23 通过；独立差量 Review 发现并关闭跨任务 businessKey 节点复用 Major（M-01）及其 D30 延伸，Blocking/Major=0。负责人于2026-10-19确认功能/视觉验收通过，验收记录见 [验收清单](../../reviews/P016-B05-27d/page-acceptance-checklist.md)。已按负责人选择重建基线并分两笔本地提交：27.d 基线 `eef2fb2`，27.d-S1 独立作为第二笔；不Push/PR/Merge、不关闭Phase 6、不进入Phase 7。验证证据见 [实施与验证记录](../../reviews/P016-B05-27d/verification.md) 与 [实施Review](../../reviews/P016-B05-27d/implementation-review.md)。

#### Phase 6 27.d-S1 系统催缴通知会话（2026-10-18）

- 负责人选择方案 A 并采纳 5 个 Blocking 与 8 个 Major：批量路径在无会话时自动创建 `source=COLLECTION_REMINDER` 专用会话；每日扫描与 Agent Tool 保持 `EXISTING_ONLY`；已结案专用会话允许重激活；D30 仅 STAFF 且批次项 `approval_id` 匹配时允许自动创建；SYSTEM 消息不冒充 AGENT，系统通知会话不参与 Agent 自动化。
- 设计：最小 Spec 位于本地 `tasks/P016-B05-27d-S1-collection-notification-conversation.md`；V34 增加 conversation 来源列/CHECK/部分唯一索引与 `approval_request.requester_type`；customerservice 新增 `CollectionNotificationConversationService` 与 `ConversationAutomationEligibility` 公开端口；collection 新增 `SendPolicy` 与 `SystemNotificationOrigin`，批量严格路径异常回滚后独立记 FAILED。
- 实现：V34；Conversation 领域/仓储来源字段；系统通知端口（advisory lock + JDBC 行锁 + 复用/重激活/创建 + SYSTEM 消息 + 稳定幂等键）；Owner/Staff 创建来源；Agent 双层门禁；D30 来源判定；OpenAPI 三个对话响应增加 `source` 并重新生成 Client；客服列表/详情与业主对话展示来源及 SYSTEM 消息。
- 验证：真实 PostgreSQL 批量集成 49/49（含首次建会话、解绑/停用资格、业主回复双向并发、D30 缴清/冲销/部分缴清/争议/锁等待/回滚）、真实 HTTP 首次建会话 1/1、样本 SQL 安全与重复执行 1/1、催缴回归 70/70、客服回归 51/51、安全 23/23、V33→V34 增量迁移 4/4、V34 专项 5/5、全量 MigrationTest 12/12；完整 `mvnw verify` 1131/1131、Web 52 文件 360/360、小程序 38 通过/4 项既有跳过、Python 130/130、OpenAPI 校验通过、Client 临时索引一致性检查通过；`npm run verify:security` PASS（OSV 无新发现、Gitleaks 494 commits 无泄漏）；`git diff --check` 通过。独立 Review 首轮 Blocking 0/Major 2/Minor 8，修复锁顺序与 EXISTING_ONLY 穿透后差量复审 PASS；第二轮独立审查 Blocking 1/Major 3，修复验收 SQL 越界删除、首次建会话 HTTP 证据、绑定并发与 D30 账单并发后，差量复审 PASS（Blocking 0/Major 0）。证据见 [实施与验证记录](../../reviews/P016-B05-27d-S1/verification.md) 与 [实施Review](../../reviews/P016-B05-27d-S1/implementation-review.md)。
- 状态：编码、完整门禁与独立 Review 完成；负责人于2026-10-19确认功能/视觉验收通过（[验收清单](../../reviews/P016-B05-27d-S1/page-acceptance-checklist.md)）。权威样本脚本位于受跟踪的 `scripts/s1-manual-test-setup.sql`，`temp/P016-B05-27d-S1/manual-test-setup.sql` 仅为 `\ir` 入口。按负责人选择，S1作为独立第二笔本地提交；不Push/PR/Merge、不关闭Phase 6、不进入Phase 7。

#### Phase 6 关闭记录（2026-11-14）

27.d 与 27.d-S1 的实施、完整自动化门禁、独立差量 Review（第二轮 Blocking/Major=0）与负责人功能/视觉验收（2026-10-19 PASS）均已完成；交付按负责人选择分两笔本地提交（27.d 基线 `eef2fb2`、27.d-S1 `7d44ec2`），经 PR #72 合并 main（merge `e5006cd`）。原「不关闭 Phase 6、不进入 Phase 7」约束随合并解除，**B05 Phase 6 正式关闭**。B05 Batch 尚未整体完成：Phase 7 的 `28`（催缴数据导出）与 `31`（费率模板导入）、Phase 8 的 `15.c/16.d/29`（策略与费率调整）、Phase 9 的 `14.f`（人工沟通关联）未启动，各子项业务规则待负责人确认后按序实施。CHANGELOG 已补记 27.d 与 27.d-S1 的交付变化。

#### Phase 7～9 连续实施记录（2026-11-15，负责人授权「一次做完再验收」）

负责人 2026-11-15 确认 `31`/`15.c+29`/`16.d`/`14.f` 四项统一规则包（推荐方案全选）并授权连续实施、最后统一验收。四项按 Phase 顺序在同一授权内完成；规则确认后无需逐项再授权。

- **`31` 收费标准批量导入（FR-BILL-016/AC-057）**：V35 `charge_standard_import_batch`（JSONB 内联行/错误）；两段式（上传同步校验 READY/INVALID → 确认整批原子写入 charge_standard），审计 `CHARGE_STANDARDS_IMPORTED` 与确认同事务，幂等（Idempotency-Key）+ If-Match；拒绝批内重复与既有 ACTIVE 同 `name+feeType` 冲突（不静默改价）；`effectiveFrom ≥ 当日` 不回算历史；500 行/2 MiB 上限；ROLE-003 上传/确认、ROLE-001 只读报告。前端收费标准页导入弹窗（报告/错误明细/确认门禁）。TEST-BILL-31 集成 11/11 + 解析器单元 10/10、TEST-WEB-31 7/7。
- **`15.c/29` 催缴策略（FR-COL-016/AC-058）**：V36 `collection_strategy`（community 级单行配置，`uq_collection_strategy_community`）；仅既有 1/7/15/30 节点 enabled+channel（OWNER_WEB），无配置行按 SYSTEM_DEFAULT 全启用；修改即时生效 + `COLLECTION_STRATEGY_UPDATED` 审计 + If-Match 乐观锁（首行 version=1）；不建版本历史、不走审批。每日扫描与人工批量在节点触达前检查策略：停用节点不触达、不推进 `currentStage`，批量逐项 `SKIPPED(NODE_DISABLED)`。前端催缴管理策略面板（ROLE-001/003 查看、ROLE-003 编辑）。**固定模板（2026-11-16 已确认收口）**：原规则包提及模板选择，当前 Active FR-COL-016 和实现均规定模板由 CollectionReminderTemplates 内置生成，财务配置节点启停和触达渠道。TEST-COL-29 集成 5/5、TEST-WEB-29 5/5。
- **`16.d` 费率调整申请（FR-BILL-017/AC-059）**：V37 `charge_standard_adjustment` + `charge_standard_history` + V19 两约束扩展（`ck_approval_action`/`ck_approval_role003` 增加 `CHARGE_STANDARD_ADJUSTMENT`）。完整小工作流：ROLE-003 发起（新价≠当前、`effectiveFrom ≥ 当日`、同标准单 PENDING）→ STATE-APR-001 审批（requires_role003，24h 过期）→ `ChargeStandardAdjustmentExecutor` 原子生效（旧行 `effective_to` 收口、新行继承名称/费类型/周期与原结束日期、history 追加、`CHARGE_STANDARD_ADJUSTED` 审计）；拒绝/退回/撤回/过期/失效由 `ChargeStandardAdjustmentTerminalListener` 同步 REJECTED/EXPIRED，零标准变化；不做回滚。历史账单不回算（`findApplicableStandard` 按生效区间匹配既有语义）。前端调价弹窗 + 申请记录 + 生效历史。修订后 TEST-BILL-16D 集成 9/9、TEST-WEB-16D 4/4。
- **`14.f` 人工沟通摘要（FR-COL-004/AC-060）**：customerservice 新增 `CommunicationSummaryQueryService` 受控只读端口（无新表/Migration）；催缴详情 `CollectionTaskResponse.communicationSummary`：通知专用会话全量计数/最近方向 + 同 owner+unit 普通会话任务窗口内（近 30 天约束）计数/最近时间；摘要级（计数/时间/方向），不含正文；普通会话明确非任务专属、不建绑定表；无绑定业主摘要 null（防御语义，collection_task.owner_account_id NOT NULL，实际恒有业主）。前端详情沟通概要卡。TEST-COL-14F 集成 2/2、TEST-WEB-14F 4/4。
- **合并与收口**：全量 `npm run verify`、`verify:security` 和独立差量 Review 已通过。PR #78 于 2026-11-15 合入 `main`（merge `0d333a5`）。2026-11-16 用户明确确认按现有催缴模板和调价审批口径收口，采纳隔离环境工程验收证据，无需等待额外审核。Phase 7～9 四项与 B05 整体关闭。验收证据、治理口径和确认来源见 [统一验收清单](../../reviews/P016-B05-31-29-16d-14f/page-acceptance-checklist.md)。

#### Phase 5 27.c 实施与验收记录（2026-10-16 实施，2026-10-18 合并关闭）

合并补记：交付分支 `codex/p016-b05-27c-manual-collection-task` 经本地完整门禁（`npm run verify` ALL CHECKS PASSED、`verify:security` 通过、27.c E2E 7/7）与远端 CI 后，通过 PR #70 合并至 main（merge `29f1955`，2026-10-18）。远端 CI：统一验证 12m38s SUCCESS、安全扫描 23s SUCCESS。27.c 子项关闭，**B05 Phase 5 正式关闭**（27.b 与 27.c 均已完成）；B05 Batch 尚未整体完成，Phase 6 的 `27.d` 未启动。下文为实施阶段证据。

负责人本轮明确授权 27.c 从 Readiness、必要业务设计/Spec Review 连续执行至前后端编码、自动化验证与独立 Review；终点为编码完成、自动化通过、独立 Review PASS，待负责人最终验收，不 Commit/Push/PR/Merge，不关闭 Phase 5，不启动 27.d。工作区启动干净，刷新 origin/main 后从 `87d4a33`（PR #69 已合并）创建独立分支 `codex/p016-b05-27c-manual-collection-task`。

- **业务决策（前置缺口）**：核对确认 Active 文档此前只规定 Agent 每日扫描创建（FR-COL-001），未授权人工创建，P015 记为 Not Ready。负责人 2026-10-16 确认：仅 ROLE-003；以已逾期欠费账单为对象、来源 MANUAL；已有 ACTIVE/PAUSED 任务返回 409；房屋存在未关闭争议则初始 PAUSED(DISPUTE)。未答项按与 Active 文档一致的保守方案执行。
- **就绪与设计**：Level C；复用 FR-COL-001/002/006、STATE-COL-001、ROLE-003 资金写权限、V21 与 `uq_collection_task_active`、既有扫描/房屋锁/幂等表。独立设计与 Spec Review 六维 PASS，Blocking/Major=0，Coding Ready。证据见 [设计 Review](../../reviews/P016-B05-27c/design-review.md)；本地实施清单位于 tasks/P016-B05-27c-manual-collection-task.md。
- **传播**：PRD FR-COL-001 增补与 AC-054、Domain STATE-COL-001 与权限矩阵、Product Design PAGE-COL-001 27.c、OpenAPI（`createCollectionTask`/`CollectionTaskCreateRequest`/`CollectionTaskSource`、`CollectionTaskResponse.source`）、Quality（TEST-COL-27C/TEST-SEC-27C）、Traceability；登记 IMP-008 记录两处既有契约/序列化不一致。
- **实现**：Migration V32 增加 `collection_task.source`（默认 SCAN、CHECK、既有行回填）；Java 新增 `CollectionTaskCreationService` 与 `CollectionIdempotencyRepository`，Controller POST + SecurityConfig 精确 ROLE-003，billing 读端口记录改名 `BillInfo` 并补不限状态 `findBill` 以区分 404/409；Vue 提供面板标题处“新建催缴任务”页面级入口（弹窗内按房屋筛选/分页选择可催缴账单、支持重新选择）与欠费清单行内快捷入口，并展示任务来源、处理幂等与冲突。人工创建只建任务留档，不发送提醒、不生成草稿、不触发审批。
- **验证与 Review**：Java 全量 `mvnw verify` 1066/1066（BUILD SUCCESS）、催缴定向 88/88、迁移 36 个全通过；Web 51 文件 357/357、小程序 38 通过/4 项既有跳过、真实 Vue 功能 7/7、typecheck/lint/build、OpenAPI 与 Client 一致性通过；`npm run verify` 输出 `ALL CHECKS PASSED`、`verify:security` 通过（osv-scanner 790 包无新增漏洞、仅 ADR-017 限时例外；gitleaks 492 commits 无泄漏）。独立实现 Review 报 Blocking 0 / Major 1 / Minor 7，Major（欠费清单 `collectionStatus/disputeStatus` 恒 null 致设计承诺不可达）与全部 Minor 已处置，差量复审 PASS。首轮 verify 的 Python ruff 步骤曾以 Windows `0xC0000142` 瞬时失败、补齐页面级入口后 `vite build` 曾遇既有 `components.d.ts` Windows `UNKNOWN`，单独复跑与后续完整 verify 均通过。实际文件、命令、失败恢复与限制见 [实施 Review](../../reviews/P016-B05-27c/implementation-review.md)，验收步骤见 [验收清单](../../reviews/P016-B05-27c/page-acceptance-checklist.md)。
- **状态**：编码、自动化与独立 Review 完成；负责人于 2026-10-18 确认功能/视觉验收 PASS；已通过 PR #70 合并至 main（merge `29f1955`），27.c 关闭，**B05 Phase 5 正式关闭**。B05 Batch 尚未整体完成，不启动 27.d。

#### Phase 5 27.b 实施与验收记录（2026-10-16 实施，2026-10-16 合并）

合并补记：交付分支 `codex/p016-b05-27b-skip-reminder` 经本地完整合并门禁与远端 CI 后，通过 PR #69 合并至 main（merge `87d4a33`，2026-10-16）。27.b 子项关闭；**Phase 5 仍保持打开**，因为 27.c 尚未完成。下文为实施阶段证据。

负责人明确授权 27.b 从 Readiness、必要设计/Spec Review 连续执行至编码、自动化与独立实现 Review；负责人于 2026-10-16 确认人工功能/视觉验收通过，随后授权继续下一步合并前门禁及 Git 交付。不实施 27.c/27.d，不提前关闭 Phase 5。工作区启动干净，刷新 origin/main 后从 `7996cbe` 创建独立分支 `codex/p016-b05-27b-skip-reminder`。

- **就绪与设计**：Level C；复用 FR-COL-003/007/009、STATE-COL-001/STATE-APR-001、INV-014、AI Agent Spec §8.4、V21 约束和既有前端入口。仅补必要并发/事务设计，独立 Spec Review 六维 PASS，Blocking/Major=0，Coding Ready。证据见 [设计 Review](../../reviews/P016-B05-27b/design-review.md)；本地实施清单位于 tasks/P016-B05-27b-skip-reminder.md。
- **边界**：ROLE-003 对同任务、同双域 ACTIVE/PAUSED 任务的 PENDING/DRAFT_LETTER 提醒跳过；其他状态及重复请求409，不覆盖首次原因。房屋事务锁与完整条件 UPDATE 保护发送/审批竞争；草稿对应待发送审批精确失效，状态与成功审计原子提交；扫描/草稿不得恢复 SKIPPED。无 Migration、金额、恢复暂停或新发送能力。
- **交付状态**：负责人已确认 27.b 人工功能/视觉验收通过；完整 `npm run verify`（Java 1058/1058、Web351/351、小程序38项、Python130项）、`npm run verify:security`（OSV 无新发现、Gitleaks 490 个提交无命中）及 PR #69 首轮远端 CI 均通过。功能提交为 `4e977f1`，PR #69 已合并至 main（merge `87d4a33`，2026-10-16）。完整 verify 首轮有一个无关的文档导入子进程清理用例偶发失败，单测重跑通过，第二轮全量 verify 通过。编码阶段真实 PostgreSQL 四类回归94/94（催缴65、安全15、审批13、模块结构1）、真实Vue合成API功能7/7及生成Client一致性均通过。独立实现Review差量复审PASS（Blocking/Major/Minor=0）。实际文件、命令、失败恢复与限制见 [实施Review](../../reviews/P016-B05-27b/implementation-review.md)，验收结论见 [验收清单](../../reviews/P016-B05-27b/page-acceptance-checklist.md)。Phase 5 保持打开，下一步为 27.c；不启动 27.d。

- **当前授权与状态（2026-10-16）：** B02/B04 已按批准范围关闭。B05 Phase 1 七项 D 既有能力回归已完成：Java 99/99、Web 53/53，失败/错误/跳过均为 0。Phase 2 的 14.b 已实施、验证并由负责人验收，通过 PR #61 合并至 main；Phase 2 完成。14.d 已通过 PR #63 合并。15.b 当前切片编码、自动化、独立 Review 与负责人页面功能/视觉验收（PASS）均已完成，并通过 PR #66 合并至 main（`97a686f`）。Phase 4 的 16.c 已完成编码、局部验证、独立 Review、负责人页面功能/视觉验收（PASS）与交付收尾，通过 PR #67 合并至 main（merge `dda1948`，2026-10-16），**Phase 4 正式关闭**；B05 Batch 尚未整体完成。Phase 5 的 `27.b` 已完成编码、自动化、独立 Review、负责人功能/视觉验收及本地完整合并门禁，并通过 PR #69 合并至 main（merge `87d4a33`，2026-10-16），子项关闭；`27.c` 已完成规则确认、Active 传播、V32、Java/Vue 实现、自动化（`npm run verify` ALL CHECKS PASSED、`verify:security` 通过）与独立 Review（差量复审 PASS，Blocking/Major=0），负责人于 2026-10-18 确认功能/视觉验收 PASS，并已通过 PR #70 合并至 main（merge `29f1955`，2026-10-18）；27.c 关闭，**B05 Phase 5 正式关闭**；B05 Batch 尚未整体完成，Phase 6 的 `27.d` 为下一待启动任务，未获授权前不设计、不编码。
- **B02/B04 交付复核：** 已刷新 origin/main，业务源码与 main 一致；PR #60（merge `c44994f`）为 MERGED，统一验证与安全扫描 SUCCESS。复用 Child/ExecPlan、独立 Review 与负责人验收；B02 C05 功能页面验收未单独记录、B04 07.b 视觉豁免、全部 Deferred 和公开生产上传前提如实保留。此次收口不替代其他批次或 M9 门禁，不重新运行 B02/B04 全量业务测试。

#### Phase 4 16.c 实施记录（2026-10-14 实施，2026-10-16 合并关闭）

合并补记：负责人 2026-10-16 确认页面功能/视觉验收 PASS 并授权交付收尾；交付分支 `codex/p016-b05-16c-charge-standard-search`（基线 `97a686f`）经完整合并前门禁与远端 CI 后，通过 PR #67 合并至 main（merge `dda1948`），Phase 4 关闭。下文为实施阶段证据。

负责人明确授权仅 16.c 的编码、局部验证、独立 Review 与交页面验收。已核实 15.b PR #66 为 MERGED（merge `97a686f`），独立分支 `codex/p016-b05-16c-charge-standard-search` 从更新后的 main 创建；实施阶段不 Commit/Push/PR/Merge，不实施 16.d 或 27.b/27.c。

- **范围与就绪**：Level B 只读查询扩展，复用本计划和既有收费标准业务/角色/Schema，不新建重复 Child Spec。P015 的名称搜索目标与本轮完整数据集授权明确；分页列表不能用前端当前页过滤代替服务端搜索。FR-BILL-001、PAGE-BILL-001、OpenAPI、Quality 与追踪已做必要传播，无未决业务/安全范围。
- **实现**：既有 listChargeStandards 增加 keyword，仅名称字面子串、忽略英文大小写、去首尾空白/空白不筛选；64 字符原始限制，反斜杠/%/_ 参数化转义；feeType/status AND，可信双域及 FORCE RLS，count/page 共过滤与只读 REPEATABLE_READ 快照，稳定排序。Vue 经生成 Client 提交、清空/重置、分页、错误重试与空态；草稿不影响已提交分页/失败重试，迟到响应和卸载防回填。
- **验证/Review**：真实 PostgreSQL 18.4 的收费标准、安全和账单回归 37/37，失败/错误/跳过均 0；Web 349/349、真实 Vue 组件合成 API 浏览器 5/5、typecheck/lint/build、OpenAPI 与重生成 SHA256 一致性、diff check 均通过。独立 Review 唯一 P2 的 Unicode 空白差异已修复，受影响 PostgreSQL 11/11 回归，差量复审关闭 P2、最终 PASS；不重复累加测试数。失败恢复与实际命令见 [实施 Review](../../reviews/P016-B05-16c/implementation-review.md)。
- **交付结果**：负责人页面功能/视觉验收 PASS（2026-10-16），无新增待修复项；完整合并前门禁通过——`npm run verify` 退出码 0（Web 49 文件 349/349、小程序 38 通过/4 项既有跳过、Java `mvnw verify` 1046/1046、Python 130/130、OpenAPI 与生成 Client 一致性通过），`verify:security` 退出码 0（osv-scanner v2.5.0 无新增漏洞、仅 ADR-017 限时例外；gitleaks v8.30.1 489 commits 无泄漏），`git diff --check` 无空白错误。首轮全量 verify 中 knowledge 模块 `DocumentImportParserProcessTest` 出现 1 次既有 flaky（fork JVM 清理，与本次改动无关），单独复跑 4/4 通过后 Java 全量重跑全绿；工具为 `temp/` 本地临时安装，未新增生产依赖或放宽规则。远端 CI `统一验证`（12m19s）与 `安全扫描`（30s）均 SUCCESS。本轮无 Migration/费率生效/审批/金额/历史账单变化，16.d、27.b/27.c 未实施。

#### Phase 3 15.b 实施记录（2026-10-14）

合并补记：负责人已确认合并；远端 PR #66 于 2026-10-14 为 MERGED，merge `97a686f`。下文为 15.b 实施及交付收尾时证据；本轮 16.c 已从该 main 基线开始。

负责人本轮明确授权 15.b 编码、前后端接线、验证和独立 Review，不授权 Commit/Push/PR/Merge 或后续 Candidate。2026-10-14 负责人确认页面功能/视觉验收 PASS（登记见 [15.b Review](../../reviews/P016-B05-15b/implementation-review.md)），并授权本轮交付收尾：质量验证、Commit、Push、创建 PR 与 CI，不含 Merge。14.b/14.d 已合并的实现直接复用。本项按既有规则下的只读查询扩展实施：复用 FR-COL-004、ROLE-001/003、V21 的提醒状态和可信双域；对既有详情读取门禁与社区隔离一并进行负向回归，不改变写权限、状态转换或数据库结构，不机械新增 Child Spec。

- **事实与边界**：CollectionReminderCommandServiceImpl 仅据站内消息 UUID 更新 SENT，未存储可靠送达回执或 reminder-message 关系。送达固定 `UNAVAILABLE`，不提供送达率；按当前状态统计 SENT/FAILED/RETRY 记录数量，不宣称历史尝试次数。人工沟通摘要缺少可信任务关联，留待 14.f；不按业主最近对话拼接。账单详情、欠费/逾期统计复用 14.d，不新跨域 JOIN。
- **契约与就绪**：新增 `queryCollectionReminderRecords`（任务内状态、提醒创建上海自然日起止日、分页、完整匹配集计数），保留原 `listReminders` 数组；补齐七种既有状态及真实渠道/创建时间/不可获取送达语义。初步独立契约 Review（`/root/review_15b`）通过，Blocking=0；本项实现依据及授权明确，继续编码，不等待新的阶段批准。
- **验证与收口**：当前切片编码、自动化与独立实现 Review 已完成；四个受影响 Java 类的最新报告合计 81 个不同测试全通过，Web 346/346、浏览器功能 3/3、typecheck/lint/build、OpenAPI 与生成 Client 再生成一致性、diff check 通过。唯一 P2 的催缴函空消息误标已修复并经真实 PostgreSQL 与差量复审关闭。精简证据与负责人检查步骤见 [15.b Review](../../reviews/P016-B05-15b/implementation-review.md)。负责人页面功能/视觉验收已于 2026-10-14 **PASS**，当前实施范围交付就绪。交付收尾实测：完整 `npm run verify` 退出码 0（Web 49 文件 346/346、小程序 38 通过/4 项既有跳过、Python 130/130、Java `mvnw verify` 1043/1043、OpenAPI 与生成 Client 一致性通过），`verify:security` 退出码 0（osv-scanner v2.5.0 无新增漏洞、仅 ADR-017 限时例外；gitleaks v8.30.1 487 commits 无泄漏）；工具为本地临时安装，未新增生产依赖或放宽规则。人工沟通摘要不计交付；远端 CI/PR 与合并状态以 PR 记录为准，Merge 需负责人进一步确认。下一候选是 Phase 4 的 16.c，未实施。
- **独立 Review 修正范围**：Reviewer 发现既有 CollectionLetterSendExecutor 忽略空消息 UUID 仍标 SENT，导致查询无法保证历史 SENT 等于消息创建成功。按负责人“发现缺陷直接修复重测”的本轮授权，窄范围增加空消息返回的 SEND_FAILED 保护，不新增状态、审批、发送或重试能力，不进入 27.b；同时将契约与页面改为“系统记录为已发送，历史消息创建未独立核实”，不猜测或批量修改存量数据。修复后单独回归并差量复审。

#### Phase 3 14.d 实施记录（2026-10-13）

负责人确认：不用新风险等级；按既有第 1/7/15/30 天节点展示四个逾期阶段，`dueDate` 对查询时上海自然日计天数；任务日期按 `createdAt` 上海自然日含两端；关键词去首尾空白后仅对账单号与房屋编号做大小写不敏感字面包含。Active FR-BILL-015、PAGE-COL-001、AC-053、OpenAPI、生成 Client、Java 与 Vue 已按此同步。经独立 Review 指出的页面旧请求回填、缺失筛选控件、Unicode 空白和任务列表角色门禁已修复；跨模块只读查询经负责人另行批准 ADR-023，例外仅限 14.d。

- 定向验证：真实 PostgreSQL 18.4 Testcontainers，`BillingArrearsStatsIntegrationTest`、`BillingSecurityIntegrationTest`、`CollectionIntegrationTest`、`CollectionSecurityIntegrationTest` 共 96/96（本次复跑，含 `ANALYZE` 后的 EXPLAIN 用例）；Web 筛选、页面筛选状态与既有写保护 10/10；OpenAPI、Client 再生成确定性、Web typecheck/build、`git diff --check` 通过。
- 本地完整 `npm.cmd run verify`（20:12:22，退出码 0）：Web 47 文件 338/338，小程序 38 通过/4 项既有跳过，OpenAPI 与生成 Client 一致性通过，Java `mvnw verify` 82 类 1039/1039（失败/错误/跳过均 0），Python 130/130，typecheck/lint/build/ruff/mypy 全通过。Client 一致性检查仅暂存确认过的三份生成文件，检查后已取消暂存；首次因工作树未提交差异触发 `check:client`、第二次 Vite 写 `components.d.ts` 遇一次 Windows `UNKNOWN`，单独构建及最终统一门禁均通过。`verify:security` 已用本地临时安装的锁定版 `osv-scanner` v2.5.0 与 `gitleaks` v8.30.1 执行通过（osv-scanner 790 包无新增漏洞、仅保留 ADR-017 限时例外；gitleaks 483 commits 无泄漏；退出码 0）；工具只放在 `temp/`，未新增生产依赖、未放宽规则。ADR-023 查询计划/耗时证据见 `docs/reviews/P016-B05-14d/query-plan-evidence.md`：500 条模拟任务筛选 total=500、第一页 20 条，三表 `ANALYZE` 后 `EXPLAIN (ANALYZE, BUFFERS)` 的 count 0.637ms / page 0.628ms（Hash Join + Seq Scan，RLS 以 One-Time Filter 生效）；未 ANALYZE 的 stale 统计下退化为嵌套循环约 28～30ms，如实记为计划形状观察而非功能缺陷。单次合成数据不能等同生产性能基准。负责人已于 2026-10-13 完成页面功能/视觉验收（清单见 `docs/reviews/P016-B05-14d/page-acceptance-checklist.md`）；已通过 PR #63 合并至 main（merge `7bafabe`），远端 CI 的 `npm run verify`（10m17s）与 `verify:security`（37s）均 SUCCESS。不得据此关闭整个 Phase 3 或启动 15.b。独立 Review 摘要见 `docs/reviews/P016-B05-14d/implementation-review.md`。

#### Phase 1 定向回归记录（2026-10-13）

按表内顺序核对 P015 Candidate → 当前 OpenAPI/生成 Client → Java Controller/DTO → 页面 → 既有测试；复用现有方法，无新增契约。测试共享夹具以模块批量执行，Candidate 核查顺序不变。

| Candidate | 现有能力与核查重点 | 回归依据 |
|---|---|---|
| 14.a | 账单、缴费、欠费和收缴率基础读取；金额字符串、付款调整、账单状态、经理与财务写权限、业主字段脱敏 | BillingIntegrationTest、BillingSecurityIntegrationTest、BillingArrearsStatsIntegrationTest；BillsPage/CollectionTasksPage |
| 14.c | listCollectionTasks 的 status/unitId、分页与单社区范围；不新增 community 同义筛选 | CollectionIntegrationTest、CollectionSecurityIntegrationTest |
| 14.e | getCollectionTask 的 reminders/promises/disputes 及真实提醒状态；系统提醒不代表人工消息送达 | CollectionIntegrationTest 的详情嵌套实体与提醒查询、失败/争议场景 |
| 15.a | 催缴任务详情及既有关联集合；不存在返回 404、角色与双域拒绝 | CollectionIntegrationTest、CollectionSecurityIntegrationTest；CollectionTasksPage |
| 16.a | 收费标准列表及既有维护；版本冲突、经理不得取得财务新增/修改权 | BillingChargeStandardIntegrationTest、BillingSecurityIntegrationTest；ChargeStandardPage |
| 16.b | feeType/status 分类过滤及分页；不新增搜索或改变计费生效语义 | BillingChargeStandardIntegrationTest.listChargeStandards_filtersByFeeTypeAndStatus |
| 27.a | 催缴任务/提醒读取与数据域裁剪、争议暂停；不补单笔发送或批量发送能力 | CollectionIntegrationTest、CollectionSecurityIntegrationTest |

- Web：`npm.cmd run test --workspace @property-agent/web --registry=https://registry.npmmirror.com -- src/__tests__/billing-logic.spec.ts src/__tests__/billing-page-safety.spec.ts src/__tests__/billing-standard-generation-safety.spec.ts src/__tests__/bill-summary.spec.ts src/__tests__/collection-write-safety.spec.ts`，退出码 0，5 文件 53/53 通过。
- Java：JDK 17，隔离 PostgreSQL 18.4/Testcontainers，执行 `./mvnw.cmd -o -Dtest=BillingIntegrationTest,BillingSecurityIntegrationTest,BillingChargeStandardIntegrationTest,BillingArrearsStatsIntegrationTest,CollectionIntegrationTest,CollectionSecurityIntegrationTest test`；退出码 0，六个测试类 99/99，Failures=0、Errors=0、Skipped=0，BUILD SUCCESS（15:17:55，耗时 1 分 47 秒）；已逐类核对本轮 Surefire XML。日志 `temp/P016-B05/phase1/java-regression.log`（本地临时产物，已清理）。Docker 不可用时不得把跳过写作通过；本轮已启动 Docker Desktop，未停止既有服务或操作演示库。
- 范围限制：上述为现有自动化集成测试（真实 PostgreSQL、MockMvc 请求）与 Web 定向测试，不是部署 JAR 的真实 HTTP/性能测试，也不代表负责人页面视觉验收、B05 全批关闭或 Phase 2 放行。


- **业务目标：** 先让财务查询和详情复用稳定，再处理统计/筛选扩展；单次提醒操作实现缺口、批量触达、导出与策略必须分阶段推进。
- **包含 Candidate / 分类：** `14.a D`、`14.b B`、`14.c D`、`14.d B`、`14.e D`、`14.f C`、`15.a D`、`15.b B`、`15.c C`、`16.a D`、`16.b D`、`16.c B`、`16.d C`、`27.a D`、`27.b B`、`27.c C`、`27.d C`、`28 C`、`29 C`、`31 C`。
- **Batch 内部 Phase（按序放行）：**

  | Phase | 子项 / 类别 | 工作与进入下一 Phase 的条件 | 全局波次 |
  |---|---|---|---|
  | 1 既有账务与催缴基线 | 依次回归 `14.a`、`14.c`、`14.e`、`15.a`、`16.a`、`16.b`、`27.a D` 的 DTO、金额/状态、角色域和现有提醒关系；**已完成（2026-10-13）**：隔离 PostgreSQL 99/99、Web 53/53，无新增 API | W1 |
  | 2 账单趋势查询 | `14.b B` 已按负责人确认的月度窗口、收款金额及渠道口径实施；自动验证、独立 Review 与负责人功能/视觉验收通过；PR #61 已合并，Phase 2 完成 | W2 |
  | 3 风险与送达查询 | `14.d B` 已通过 PR #63 合并；`15.b B` 当前提醒查询切片的编码、自动化、独立 Review 与负责人页面验收均完成，通过 PR #66 合并；送达不可获取，人工沟通摘要缺少可信关联，留待 14.f，不提前实施 | W2 |
  | 4 普通列表筛选 | `16.c B` 采用服务端名称搜索与分页一致性，已完成编码、局部验证、独立 Review、负责人页面功能/视觉验收（PASS）与合并前门禁，通过 PR #67 合并至 main（merge `dda1948`），**Phase 4 关闭** | W2 |
  | 5 单笔普通写 | `27.b B` 已完成编码、自动化、独立 Review、负责人功能/视觉验收（PASS）与合并前门禁，通过 PR #69 合并至 main（merge `87d4a33`，2026-10-16），子项关闭。`27.c C` 已完成负责人规则确认、Active 文档传播、Migration V32、Java/Vue 实现、自动化验证、独立 Review（差量复审 PASS，Blocking/Major=0）与负责人 2026-10-18 功能/视觉验收（PASS），通过 PR #70 合并至 main（merge `29f1955`，2026-10-18），子项关闭，**Phase 5 关闭**；B05 Batch 未整体完成 | W3 |
  | 6 批量触达 | `27.d C` 与追加项 `27.d-S1` 已完成实施、完整门禁、独立差量 Review（Blocking/Major=0）与负责人 2026-10-19 功能/视觉验收，经 PR #72 合并 main（merge `e5006cd`），**Phase 6 关闭** | W4 |
  | 7 文件导入/导出 | `28 C` 催缴数据导出已关闭（PR #76，负责人 2026-11-15 验收 PASS）。`31 C` 收费标准批量导入已按负责人 2026-11-15 确认规则包完成实施、V35、TEST-BILL-31/TEST-WEB-31 与全量门禁；见「Phase 7～9 连续实施记录」 | W5 |
  | 8 策略/状态变化 | `15.c/29 C` 催缴策略节点参数配置与 `16.d C` 费率调整申请已按负责人 2026-11-15 确认规则包完成实施（V36/V37、STATE-APR-001 复用、history 追加、不做回滚）、TEST-COL-29/TEST-BILL-16D/TEST-WEB-29/TEST-WEB-16D 与全量门禁；见「Phase 7～9 连续实施记录」 | W6 |
  | 9 跨域沟通 | `14.f C` 已按负责人确认的摘要级规则实施：customerservice 受控只读端口 + CollectionTaskResponse.communicationSummary，不建绑定表、不含正文；TEST-COL-14F/TEST-WEB-14F；见「Phase 7～9 连续实施记录」 | W7 |

  不因同属财务而合并单笔提醒、批量触达、费率文件和策略权限。Phase 严格串行；Batch Spec 按顺序编写，未通过 Spec Review 的能力及其真实依赖不得进入代码实施。
- **风险：** 低：复用现有 Bill/Collection 查询与详情。中：趋势/筛选/收费标准名称搜索。高：金额/支付渠道口径、催缴状态写入、提醒重复触达、争议中暂停、策略修改、收费费率批量导入导致账单错误、敏感财务数据导出。
- **业务口径与收口：** `14.d` 沿用第 1/7/15/30 天催缴节点、上海自然日账期及既有筛选口径（FR-BILL-015、PAGE-COL-001、AC-053）。`15.b` 的通知送达仍为不可获取，人工沟通部分已由 `14.f` 以计数、时间和方向的摘要级方案承接。Phase 7～9 四项按该节收口记录关闭，催缴固定模板与调价审批边界沿用 Active PRD。
- **涉及页面：** `BillsPage.vue`、`CollectionTasksPage.vue`、催缴详情页、`ChargeStandardPage.vue`。
- **Java 模块：** `billing`、`collection`、`approval`；与对话消息归集时通过受控模块 API 依赖 `customerservice`；既有业务审计走 `operations`。
- **Python 模块：** `agent-runtime/src/agents/collection/` 仅限已批准的 Agent 规则/发送流程核查；管理端不得直调 Agent Tool 或复用 Agent 发送权限。
- **领域实体：** ChargeStandard、Bill、Payment、PaymentAllocation、PaymentAdjustment、CollectionTask、Reminder、PaymentPromise、ServiceDispute、ApprovalRequest。
- **数据库：** 既有 billing / collection / dispute / promise / approval 表及事件；新提醒状态/策略、沟通关联、批次或送达回执需要先确认是否可由现有事实表达，禁止先加表。
- **权限：** 金融写操作 ROLE-003 与 BR-004；ROLE-001 仅按 Active 规则查看/管理允许的操作；催缴对象、主要缴费责任人及 Tenant 范围由服务端校验。
- **状态机：** `STATE-BILL-001`、`STATE-COL-001`、`STATE-PROM-001`、`STATE-DSP-001`、`STATE-APR-001`；争议期间暂停、每节点单次有效提醒、缴款与承诺并发及账单不可覆盖规则不得改变。
- **测试范围：** 金额/账期边界、收缴率分母/分子、ROLE-003 正反向授权、争议期间禁止发送、提醒幂等与重复点击、skip 状态校验和审计、部分成功补偿、付款/承诺并发、费率生效不回算历史、导出字段/分页/留痕。

### Batch B06 — Agent 运维与 L2 审批

**执行状态（2026-11-18）：** B06 已按确认范围随 PR #79 合入 `main`（merge `a311a98`）。Phase 1～3 完成既有入口基线、运维概览、审批筛选与动态、只读策略及审批规则。Phase 4 的 `24.b` 完成授权 Runtime 状态与时间戳读取。`08.c` 原 Run 续跑、Runtime 原始日志和完整快照延期，失败任务继续使用现有重试。见 [B06 工程验证](../../reviews/P016-B06-B07/verification.md#b06)、[独立实现审查](../../reviews/P016-B06-B07/implementation-review.md) 与 [负责人验收清单](../../reviews/P016-B06-B07/page-acceptance-checklist.md)。

- **业务目标：** 保持现有 Agent 控制、失败任务和审批闭环；先评估安全可见的只读指标，再考虑需额外授权的 Runtime 操作与策略能力。
- **包含 Candidate / 分类：** `08.a D`、`08.b B`、`08.c C`、`08.d C`、`09.a D`、`09.b B`、`24.a D`、`24.b C`、`25.a D`、`25.b C`、`26 C`。
- **Batch 内部 Phase（按序放行）：**

  | Phase | 子项 / 类别 | 工作与进入下一 Phase 的条件 | 全局波次 |
  |---|---|---|---|
  | 1 既有运维与审批基线 | **已完成（2026-11-16）**。`08.a/09.a/24.a/25.a D` 的控制、失败任务、审批、角色域及 409 冲突语义通过真实 PostgreSQL Java 149/149、Web 31/31、隔离环境 HTTP 角色矩阵 15/15 | W1 |
  | 2 Agent 运维查询扩展 | `08.b B` 已实现 Runtime 当前记录状态、七个上海自然日趋势和可配置页面阈值告警。Java 85/85、Python 210/210、Web 31/31，隔离环境浏览器 4/4。`09.b B` 已按既有可见范围实现上海提交日期筛选、全匹配集风险汇总及审批详情动态。真实 PostgreSQL Java 48/48、Web 390/390、浏览器模拟响应 5/5 | W2 |
  | 3 策略和审批状态模型 | **已通过本地验证**。`08.d/25.b` 按确认范围提供只读规则视图，沿用既有 AgentControl 暂停/恢复授权和控制入口；`26` 展示 FR-AGT-003～005 和 STATE-APR-001 的审批规则。Web 390/390，浏览器模拟响应 4/4 | W6 |
  | 4 Runtime 代理能力 | **按确认范围通过本地自检**。`08.c` 同 Run 恢复延期，保留现有失败任务重试。`24.b` 仅有权读取状态和时间戳。Runtime 225/225（含真实 PostgreSQL 16.15），Java 定向 14/14，真实 HTTP 4/4、Web 390/390、浏览器模拟 4/4。Docker 恢复后完整门禁通过，`DashboardAndTaskIntegrationTest` 33/33 | W7 |

  Phase 严格串行；前一 Phase 的统计或页面回归不构成策略/Runtime 写操作授权。所有 Runtime 相关子项是最后的隔离实施阶段。
- **风险：** 低：现有控制和失败任务列表/重试/审批列表。中：角色裁剪后的运行/审批统计。高：Run 恢复、prompt/context/快照暴露、策略变更及规则权威源、L2 审批状态和 Agent 自动化行为。
- **本轮口径：** `08.b/09.b` 按既有域权限实现只读观测和筛选；`08.d/25.b/26` 展示现行策略及规则，暂停、恢复和审批操作沿用既有入口；`24.b` 仅提供授权运行状态和时间戳。`08.c` 原 Run 续跑及完整 Runtime 材料等待后续授权与规则确认。
- **涉及页面：** `AgentControlPage.vue`、`ApprovalQueuePage.vue` / 审批详情。
- **Java 模块：** `agentbridge`、`operations`（FailedTask/WorkItem/AuditEvent）、`approval`；运行读取 API 必须由 Java 管理权限层中介。
- **Python 模块：** `agent-runtime/src/runtime/` 和 `checkpoints/` 提供经 Java 鉴权转发的内部只读查询，Checkpoint 存储不对管理端直接开放。
- **领域实体：** AgentControl、AgentRun、FailedTask、ApprovalRequest、WorkItem、AuditEvent。
- **数据库：** Java property_app 的 agent_run/control、failed_task、approval_request、audit_event；Python `agent_runtime` Checkpoint。Runtime 原始上下文和审计当前不可假设能安全导出到 Web。
- **权限：** ROLE-001/002/003 按业务域裁剪；ROLE-004 无管理端 Agent 操作；审批财务域遵守 ROLE-003，不从经理身份自动扩权。
- **状态机：** `STATE-APR-001`、`STATE-FT-001`、AgentControl ACTIVE↔PAUSED；W6 若改规则或策略需新状态/版本不变量，经 Active 文档确认。
- **测试范围：** 失败任务接管/重试幂等与 If-Match、三类 409、审批过期/失效、角色域负向测试、敏感上下文脱敏、Runtime 不可用降级、Run 恢复不能绕过业务暂停/审批、跨服务认证与审计。

### Batch B07 — Dashboard 与跨业务运营聚合

**执行状态（2026-11-18）：B07 已按确认范围随 PR #79 合入 `main`（merge `a311a98`）。** `01.a`、`17`、`01.c` 按序完成。原提交通过实际 Java/PostgreSQL、浏览器验证、独立复核与 WSL Linux 完整门禁。验证明细见 [B07 工程验证](../../reviews/P016-B06-B07/verification.md#b07)。PR #79 审查修订、独立实现审查与负责人视觉验收分别见 [implementation-review.md](../../reviews/P016-B06-B07/implementation-review.md) 与 [page-acceptance-checklist.md](../../reviews/P016-B06-B07/page-acceptance-checklist.md)。

- **业务目标：** 在工单、账号/审计、客服、财务、催缴、Agent 等相关领域数据和查询边界稳定后，才补统一 Dashboard 指标/动态；保留现有摘要 DTO，避免在 Dashboard 重复造事实。
- **包含 Candidate / 分类：** `01.a D`、`01.c B`、`17 C`。
- **拆分归属说明：** `01.b A` 已归入 B02 的运营待办接线；`30 C` 审计导出归 B02 审计域，按 W5 导出波次执行。
- **Batch 内部 Phase（按序放行）：**

  | Phase | 子项 / 类别 | 工作与进入下一 Phase 的条件 | 全局波次 |
  |---|---|---|---|
  | 1 现有摘要基线 | **已关闭**。`01.a D` 沿用既有 DashboardSummary 及角色裁剪。修正工作台不可用状态和审批入口。复用 09.b 已通过的相关 PostgreSQL 验证 30 项，Web 定向 15/15、浏览器模拟 2/2、生产构建通过 | W1 |
  | 2 简报导出 | **已关闭**。`17 C` CSV 按当前账号权限汇总，上海生成时间，先审计后返回。Java 9 项、Web 392 项、浏览器模拟 3 项通过。隔离 PostgreSQL 上四类账号与看板对照通过，注入审批查询失败后仅审批项标记不可用，5 条导出审计已入库 | W5 |
  | 3 跨域聚合 | **已关闭**。`01.c B` 依据现有可见指标提供健康状态及事实摘要，并展示上海当日最近 12 条授权业务审计事件。Java 定向 13 项、Web 392 项、浏览器模拟 6 项、隔离 PostgreSQL 真实 HTTP 6 组通过，覆盖角色/RLS、日界、稳定排序、超时和独立降级。真实浏览器验证了经理登录、工作台动态和 CSV 下载 | W8 |

  `17` 不依赖 `01.c` 的 Dashboard 聚合接口；Phase 严格串行，Phase 3 必须等待 Phase 2 完成以及所有被聚合的相关业务域稳定，不能仅因单个 Batch 完成就启动。
- **风险：** 低：现有 `01.a` 摘要保持不变。高：跨域角色数据泄漏、指标重复/口径漂移、AI 摘要把推断展示成事实、导出越权。
- **本轮口径：** `17` 导出与 `01.c` 聚合的角色范围、时间窗口和降级以 [OpenAPI](../../06-api-contract.yaml) 与 [产品设计](../../03-product-design.md) 为准。实际工程验证见 [B07 工程验证](../../reviews/P016-B06-B07/verification.md#b07)。
- **涉及页面：** `AdminHome.vue`。
- **Java 模块：** `operations` 的 Dashboard 查询及各业务模块的只读公共 Query Port；不得直接依赖其他模块内部 Repository。
- **摘要依据：** 健康状态按有权查询的超时工单、服务争议和暂停范围计数推导；事实摘要直接使用看板查询的可见计数。
- **领域实体：** WorkItem、AuditEvent，以及经底层业务批次确认的只读投影；不新增“健康度”业务实体假定。
- **数据库：** 仅评估已有业务表/事件的只读聚合；若需要物化快照/新动态事实，另行评审 schema、留存和一致性，当前没有 Migration 授权。
- **权限：** ROLE-001～004 各自只能看到授权业务域；前端合并不能替代服务端逐域过滤，AI 摘要不得绕过相同过滤。
- **状态机：** 不改变任何业务状态机；若 Dashboard 展示“处理状态”，必须读取各域既有状态，不创建跨域影子状态。
- **测试范围：** 角色/租户组合可见矩阵、聚合分母及时间边界、来源事件去重、空域/服务失败时显示语义、分页排序稳定性、摘要事实引用与降级、导出与 Dashboard 当前筛选一致性。

## 5. Batch 主 Spec 与独立 Spec 划分

本节按业务能力的实际风险和设计复杂度决定记录粒度。Candidate 分类、API/文件数量、Migration 存在与否都不单独触发新 Spec；已批准主 Batch Spec、现有 Child Spec/ExecPlan、Issue 和未变化的 Review/Readiness 证据优先复用。单个 API 增字段或普通查询扩展不自动进行完整六维审批。

### 判定规则

- 每个 Batch 按既定顺序进入 Spec 阶段时建立一份主 Batch Spec，负责该 Batch 的 Phase 顺序、前置条件、共同影响面、验收总览，以及可合并的普通查询/低风险接线；已存在或正在执行的任务不追溯补建，主 Spec 只引用其结果/剩余验收。需要独立 Spec 的子项只在主 Spec 中登记依赖和链接，不重复复制实现细节。
- 判断单位是**最小业务能力/子 Candidate**，不是父 Candidate 编号。一个 Candidate 可拆成“普通字段展示留在主 Spec、复杂统计或跨服务部分独立 Spec”。独立 Spec 也可覆盖一组紧密耦合的复杂能力；不要求每个 API 单独建文件。
- 以下能力提示需要先核对设计和风险，不代表自动拆 Spec：新增/改变状态机、数据库不变量、跨服务边界、批量写、文件导入导出、Agent/审批/权限、幂等并发、部分成功、金额结算、复杂事务/审计/统计或外部副作用。只有出现尚未解决且会改变业务/安全/数据边界的关键设计问题，或现有主 Spec 无法清楚承载复杂多步实施/交接时，才拆出最小必要 Child Spec/ExecPlan；门禁要求的独立 Review 与真实验证仍按风险保留。
- “调用既有 API”本身不自动触发独立 Spec。复用已确认契约、权限、状态机和并发语义的接线/查询可轻量实施；新增或改变这些语义时补必要的设计和安全验证，是否拆分按现有记录能否承载决定。
- 每个 Batch 主 Spec 在该 Batch 按路线顺序进入 Spec 阶段时创建；已存在或进行中的任务不追溯补建。D 项只作为主 Spec 的回归清单，不单独建 Spec；已存在任务级 Spec 的能力沿用原文件，不重复建档。

### 各 Batch 的 Spec 粒度决定

| Batch | 主 Batch Spec 可纳入的范围 | 可能需要独立设计记录的能力（按实际问题判断） | 已有任务 / 无需新 Spec |
|---|---|---|---|
| B01 工单 | `12.a/13.a D` 仅作回归基线；普通列表字段可纳入主 Spec。`22.a` 复用现有请求、权限及 If-Match 语义时可纳入；若改变并发/状态处理须补适用设计与安全验证 | `12.b` 复杂 SLA/超时统计口径；`13.b` 人员绩效/决策证据统计或 Runtime 子范围；`22.b` 批量分派（部分成功、逐项审计、重试） | `32` 已有 `tasks/completed/P016-API-01-work-order-reopen-confirmation.md`，Phase 1 隔离手验已完成并归档；不重建 Spec。`12.a/13.a` 为 D，不单独建 Spec |
| B02 身份/审计 | `01.b`、`02.c.1` 两个既有只读能力接线，可依 Phase 顺序纳入一份主 Spec | `03.b` 异常统计；`02.c.2` 复杂审计写入/脱敏；`03.c` 新异常状态闭环；`06.b` 业主账号编辑及绑定不变量；`06.d/06.e` 注册/微信身份统计；`20` 批量通知；`30` 审计导出 | `02.a/02.b/03.a/06.a/06.c` 为 D，仅回归，不单独建 Spec |
| B03 台账/联系人/导入 | D 项只回归；普通展示/查询按 Phase 纳入主 Spec | `04.b/05.b` 新字段、DB 或复杂完整率统计；`10.b` 历史批次分页/累计统计；`10.c` 文件读取/解析或上传；`18/19.b` 台账及联系人复杂导出（个人数据/跨页/审计） | `04.a/05.a/10.a/19.a` 为 D，复用现有台账和通用 Import Wizard，不另建导入 Spec |
| B04 客服/知识库 | `07.a/11.a/21.a/23.a D` 仅回归；普通列表字段/筛选可纳入主 Spec | `07.b/11.b` 复杂客服或知识命中统计/隐私字段；`23.b` 新员工会话流程及主体/房屋校验；`21.b` 文件导入/受限解析/草稿审核；`23.c` 跨 Conversation/WorkOrder 事务、幂等和审计 | D 项仅回归，不另建 Spec |
| B05 财务/催缴 | 普通列表筛选可按 Phase 纳入主 Spec；其他 D 仅回归 | `14.b/14.d/15.b` 复杂财务、风险、送达统计口径；`27.b` 催缴状态写入、并发/幂等和审计；`27.c` 新建催缴任务；`27.d` 批量提醒；`28` 催缴复杂导出；`31` 费率批量导入/导出；`15.c/16.d/29` 策略、版本/审批及金额影响；`14.f` 客服/催缴跨域沟通关联 | `14.a/c/e/15.a/16.a/b/27.a` 为 D，仅回归，不另建 Spec |
| B06 Agent/审批 | `08.a/09.a/24.a/25.a D` 仅回归；不涉及敏感上下文的普通只读字段扩展可纳入主 Spec | `08.b/09.b` 复杂统计/风险裁剪；`08.c` Runtime Run 恢复；`08.d/25.b` 策略及审批模型；`24.b` Runtime 日志/快照代理；`26` 动态审批规则读取或静态规则来源确认 | `26` 若确认 Active 文档静态展示即可满足需求，可复用文档、不新建 API；其他 D 项仅回归 |
| B07 Dashboard | `01.a D` 仅作现状回归；若是已存在 DTO 的普通展示调整，可纳入主 Spec | `01.c` 跨域聚合/复杂统计/AI 摘要；`17` 跨域简报复杂导出、权限裁剪和审计 | `01.a` 不单独建 Spec；`01.b` 属 B02 主 Spec，不在此重复 |

**顺序与边界：** 按路线图保留真实 Candidate/Phase 顺序和依赖；Batch 主 Spec 可覆盖常规子项，已有 Issue/任务/ExecPlan 也可承载其范围。只有业务语义、权限/数据边界或实施依赖存在实质性新决策，或需要独立复杂交接时才拆 Child Spec/ExecPlan。P015 Ready 描述 Gap Review 时的能力，不代替适用的就绪检查或授权。API-32 的 If-Match/409 并发处理继续沿用原任务，不重做。

**风险分档执行：** P015 的 A/B/C/D 是缺口性质分类，不是执行风险等级。高风险语义要求必要的设计、授权、隔离/负向/并发验证、独立 Review 与完整合并门禁；但不自动要求重复建一份独立 Spec。先复用 Batch 主 Spec、Active 文档、既有 Review/Readiness 和授权，只有出现实质性新设计问题或需要独立交接时才拆 Child Spec。普通接线/扩展可由 Batch 主 Spec 覆盖，无须逐项六维 Review；Minor/措辞/非阻塞建议不重新开启完整审查。D 类只做受影响回归，不为回归机械建任务。本规则保留 Candidate 顺序、波次、真实依赖和高风险门禁。

## 6. 依赖总览与可并行范围

```mermaid
flowchart TD
  B01["B01 工单"]
  B02["B02 身份 / 运营审计"]
  B03["B03 台账 / 联系人 / 导入"]
  B04["B04 客服 / 知识库"]
  B05["B05 账单 / 催缴"]
  B06["B06 Agent / 审批"]
  B07["B07 Dashboard"]
  B03 -->|现有房屋读取基线| B01
  B02 -->|现有业主账号与绑定基线| B03
  B01 -->|转工单来源| B04
  B03 -->|联系人与绑定基线| B04
  B03 --> B05
  B04 -->|人工沟通关联待定义| B05
  B01 -->|13.b 若需 Runtime 数据| B06
  B02 --> B06
  B04 --> B06
  B05 --> B06
  B01 --> B07
  B02 --> B07
  B03 --> B07
  B04 --> B07
  B05 --> B07
  B06 --> B07
```

- A 接线 `01.b`、`02.c.1` 可按各自 Phase 写小型任务 Spec，无需等待后续统计/策略细则；它们可与其他域的现有能力回归并行。
- B01/B02 的基础查询、B03 的通用导入、B04/B05/B06 已有 D 基线可由不同域独立盘点；写操作和跨域链接按路线顺序在对应 Spec 定义并 Review 后推进。
- `23.c` 至少依赖 B02 的 WorkOrder 单笔创建边界和 B04 的 Conversation 发起人/房屋/来源事实；`14.f` 依赖 B04/B05 共同确认 Conversation 与 CollectionTask 关系。`13.b` 若含 Runtime 才能提供的证据字段，仅该子范围依赖 B06 Phase 4/W7，不阻塞其余已批准 Java 事实范围。
- `20` 依赖 B02 的受众/账号状态筛选；通知同意、渠道和失败恢复在自己的 Batch Spec 中定义，不与账号 CRUD 合并处理。
- B07 的 Spec 可按路线图顺序编写；Dashboard 代码实施必须等待其所汇总底层批次的数据源、字段权限、时间窗和统计验收稳定。底层事实不稳定时，只阻塞依赖该事实的聚合实施，不阻塞无关 Batch Spec。
- 各 Batch 的 Phase 严格约束该业务域内部的交付顺序；不同 Batch 仅在 Mermaid 和 Phase 表明确写出的基线/业务依赖处等待，其余可独立推进。Mermaid 中指向 B01/B03/B04 的“基线”边只表示复用既有 D 类读能力（例如选房所需房屋列表），不要求先完成该批次所有统计扩展或导出；新实施任务的阻塞依赖仍以各 Batch 条目为准。

## 7. Gap Review 现状与 Batch Spec 定义事项

本节逐项对照 P015 v1.2.2 及 Active PRD、Product Design、Domain Model、Agent Spec 和 API 契约。**P015 的分类与 Ready 状态保留为现状 Gap Review 结论；负责人已确认 P016 中全部 Candidate 都是产品升级路线的一部分，且执行顺序沿用本路线图。** P015 的 Not Ready 不代表不做、冻结或需要重新决定功能范围，而表示当前能力/契约/服务实现与目标功能之间仍有缺口，或实现细节尚未定义。Batch Spec 可按既定顺序编写，并在对应 Spec 中补业务规则、影响文档、接口/数据设计与验收；Spec Review 和编码就绪门禁通过前，不开始该能力的代码实施。

### 7.1 可按现有 Active 需求进入技术任务拆解

以下项目不需要另造产品行为，但仍是 P015 Not Ready，必须先有任务级 Spec / 技术核实 / Review，不能直接接线或编码。

| 子 Candidate | 已确认依据 | 尚未完成的技术门槛 | 下一步 |
|---|---|---|---|
| `02.c.2` 内部账号变更审计 | FR-OPS-001/002、ENTITY-OPS-002；负责人于 2026-10-02 确认成功动作、权限拒绝、脱敏和事务口径；现有 `listAuditEvents` 与 append-only AuditEvent 可复用 | 成功 create/update/角色变化/实际 enable-disable/admin reset/本人改密写 `IDENTITY`；权限拒绝写 `SECURITY/REJECTED`；成功与审计同事务，拒绝用独立事务；账号页现有“权限变更记录”占位需接通 | C03 Child Spec、PAGE-ADM-001、TEST-IDN-005 已更新；复用 `listAuditEvents` 查询动作历史，不新增 API；完成负责人 Spec Review、正式 Coding Readiness 后实施 |
| `10.c` 导入字段映射结果/预览 | FR-ADM-007 明确要求字段映射结果、逐行校验和导入预览；负责人本轮采纳 Java 服务端固定 V1 模板预检建议 | 只接受 `.xlsx`、≤10 MiB、PK 文件头、`v1` 与八个精确列头及顺序；预检只返回固定列匹配状态，不回传行值、不持久化、不建 ImportBatch/WorkflowTask/Error、不写审计或台账；正式上传再次校验结构 | 已新增 `previewImportMapping`、`ImportMappingPreviewResponse`、AC-046/TEST-IMP-003；按 OpenAPI → Client → Backend → Frontend 实施，预检无副作用且不支持任意映射 |
| `27.b` 跳过单次计划提醒 | FR-COL-003 已授权 ROLE-003 对单个未发送计划提醒执行跳过；P015 已确认 OpenAPI/Client 有契约，Java Controller/Service 缺实现 | 契约与 Java 路由/服务实现一致；验证允许跳过的提醒状态、争议暂停约束、并发/重复请求结果、审计事实及错误响应 | 建独立服务端实现任务，严格实现既有契约和状态机；服务端验证并通过 Spec Review 后，才安排管理端接线。不扩大为批量提醒，也不新加状态 |

### 7.2 复杂升级能力：在对应 Batch Spec 中定义实施规则

以下 Candidate 已纳入产品升级路线。它们涉及新状态、写操作、跨服务、批量、文件或敏感数据，故需在对应 Batch Spec 中写清业务流程、角色权限、数据/状态影响、失败与审计处理；复杂能力按 §5 拆为独立 Spec。这里的清单是 Spec 定义范围，不是冻结清单。

| 子 Candidate | Batch Spec 需要定义的内容 | 实施边界 |
|---|---|---|
| `03.c` 审计事件处理状态 | 处理实体/状态机、责任角色、处理与通知流程、审计关系 | AuditEvent 继续只追加；若需处理闭环，定义独立业务状态，不修改历史事件 |
| `06.b` 业主账号资料编辑 | 已由负责人批准：仅编辑登录手机号；ROLE-001/002；不改变联系人/房屋绑定/缴费责任人；沿用乐观更新 409、不加 If-Match；旧手机号 Session 撤销与脱敏成功审计同事务 | 不得破坏 INV-015；实施按 C06 Child Spec、AC-041 和 TEST-IDN-006 验收 |
| `08.c` Runtime Run 恢复 | 可恢复的业务对象与 Run 状态、触发前置、操作者权限、原因、审批、冲突及审计 | 内部 `resumeAgentRun` 不能直接暴露；明确管理端受控入口及 Java/Runtime 信任边界 |
| `08.d`、`25.b` Agent 策略配置 | 策略实体/字段、校验、版本、生效/回滚、审批、角色和跨 Runtime 同步 | 按独立 Spec 处理，不从 Agent 风险分级推导策略字段或默认权限 |
| `14.f` 对话与催缴沟通关联 | Conversation—CollectionTask 关系、可见角色、引用消息、脱敏/保留及跨模块一致性 | 按独立 Spec；不得默认复制完整对话内容到财务域 |
| `17`、`18`、`19.b`、`28` 报告/台账/联系人/催缴导出 | 用途、字段、筛选一致性、全量分页、角色范围、脱敏、留存和导出审计 | 逐 Candidate 定义；读取权限不自动映射成文件导出字段范围。`30` 已由 C10 BR-032 单独定义 |
| `20` 业主账号批量通知 | 渠道、模板、受众筛选、同意/退订、频控、发送状态、失败重试和审计 | 批量写操作独立 Spec，明确重复发送和部分失败处理 |
| `21.b` 知识文档文件导入 | 文件类型/限制、受限解析、来源追踪、草稿审核、去重和失败恢复 | 与台账 Excel 导入区分；按独立文件导入 Spec |
| `22.b` 工单批量分派 | 批量权限、逐单状态/版本校验、全成/部分成功、幂等、重试、补偿和审计 | 单工单分派稳定后按独立批量写 Spec 实施 |
| `23.b` 员工新建客服会话 | 发起主体、业主/房屋绑定、起始消息、来源、可见范围和审计 | 定义员工入口，不能冒用业主端创建能力 |
| `23.c` 会话转工单并关联来源 | 来源关联、主体授权、跨 Conversation/WorkOrder 事务、幂等和失败恢复 | 前置客服/工单入口完成后实施；不得直接借用 Agent 内部可信字段 |
| `24.b` 管理端 Runtime 日志/快照读取 | 角色字段范围、上下文脱敏、Java 代理契约、分页/留存及 Runtime 故障语义 | 内部 Runtime API 不直连浏览器；按跨服务读取 Spec |
| `27.c` 人工新建催缴任务、`27.d` 批量提醒 | 任务来源/去重/状态；批量提醒受众、渠道、频控、审批、幂等、部分失败和争议暂停 | 分别定义；遵守既有 Collection 状态机和暂停/风险规则 |
| `15.c`、`29` 催缴策略查看/管理 | 策略实体/来源、适用范围、版本、生效/审批/回滚、角色及审计 | 与既有固定提醒规则的关系须写明；按独立策略 Spec 处理 |
| `31` 收费标准批量导入/导出 | 模板、预览/校验、原子或部分成功、费率版本、账单影响、回滚、权限和审计 | 财务高风险独立 Spec；区分费率导入与已有批量账单生成 |

### 7.3 其他 Candidate 在 Batch Spec 中补齐的口径

以下升级方向已进入路线图，具体口径按既定顺序写入各自 Batch Spec，并按 `document-map.md` 更新对应唯一事实源。原型只说明能力方向，不足以直接作为统计公式或业务规则。若定义中发现需要新增/扩展 API、数据库、权限或状态机，应在 Spec Review 中说明并完成文档传播。

| 子 Candidate | 必须明确的最小事实 | 目标事实源 / 注意事项 |
|---|---|---|
| `01.c` Dashboard 健康度/AI 摘要/动态 | 指标定义、数据源、统计窗口、角色裁剪、排序/分页、失败降级，以及 AI 内容引用事实的规则 | PRD/Product Design/Agent Spec；与 FR-OPS-006 现有摘要区分并说明扩展 |
| `03.b` 审计趋势/异常账号 | 趋势维度/时间窗；“异常账号”可检验规则、数据范围、误报处理和角色可见范围 | PRD/Domain/Quality；FR-OPS-001～003 未定义异常检测 |
| `04.b` 台账分类/入住率/最近更新 | 户型分类定义；入住的权威事实与计算口径；“最近更新”的事件来源/时间字段 | PRD/Product Design/Domain；不能把业主与房屋绑定等同入住 |
| `05.b` 联系人关系/紧急程度/完整率 | 字段含义/必填条件、完整率分母、查看/编辑角色 | PRD/Domain/权限；涉及敏感家庭关系信息和可能的 DB 字段 |
| `06.d` 最近注册/本周新增 | 注册以账号创建为准；导入计入；Asia/Shanghai 自然周；汇总权限 ROLE-001/002 | 负责人授权采用 `OwnerAccount.createdAt`；手工与导入都计，停用不扣回，统计 `[周一 00:00, asOf)`，只返回 Tenant/Community 汇总 |
| `06.e` 微信绑定率 | 当前范围延期：未授权微信登录/身份绑定，不生成绑定率 | F001 明确不含微信授权登录；当前无可信身份关系事实。房屋/联系人绑定不得替代。未来身份绑定需求批准后重开 C08 |
| `07.b` 客服会话统计 | 今日量时间边界/时区、响应时长起止事件、待接入定义、来源/主题/客服归属事实和隐私范围 | PRD/Product Design/Quality；不能用当前分页计数冒充总量 |
| `08.b` Agent 运营统计 | 运行统计窗口/分母、告警条件与去重、策略概览含义、Java/Runtime 事实源和角色域 | Agent Spec/PRD/System Design；不得将 Runtime 状态推演成运营结论 |
| `09.b` 审批风险/日期/动态 | 可用风险枚举、日期范围/时区、事件列表字段/分页、财务与其他审批域的角色裁剪 | PRD/Domain/Quality；不得引入新审批状态或把任意高风险等同审批风险 |
| `10.b` 导入历史/累计指标 | 已冻结为仅 ROLE-001 查当前可信 Tenant/Community 仍保留批次的白名单元数据与六状态全量计数；分页默认 20、最大 100，固定 createdAt/id 倒序；不设时间窗、不新增清理策略、不返回文件名/任务/行数据 | 已传播 PRD FR-ADM-012/AC-045、PAGE-ADM-004/FLOW-002、OpenAPI `listImportBatches`、Quality TEST-IMP-003 与 Traceability；Client 已于 `613e4d2` 基于 OpenAPI 1.1.28 生成，服务端聚合与页面接线待 Phase 2 实施门槛通过后开展 |
| `11.b` 搜索/分类当前切片；原热门分析Deferred | B01～03已于2026-10-08批准并传播；搜索契约/安全排序快照与TEST-KB-002冻结，来源覆盖/时态留未来分析Review | PRD BR-035、OpenAPI listKnowledgeArticles、11.b Child与ExecPlan（Active v0.3.0）；负责人2026-10-08 Coding Readiness READY并授权Java/Vue编码，Phase 3 实施中 |
| `12.b` 工单 SLA 统计 | 已定义最近 7 个 `Asia/Shanghai` 自然日（含今天）、按 createdAt 分桶且不受列表筛选影响；SLA 使用一次请求的当前状态快照与 FR-WO-011 阈值；缺失必要计时事实排除并单独计数，完整聚合失败不可用，空日返回 0；不展示“即将超时” | 已传播 PRD/Product Design/System Design/OpenAPI/Quality/Traceability；不改 Domain 状态机；进入编码前完成 C01 Spec Review、Phase 1 和 Coding Readiness |
| `13.b` 员工绩效/技能匹配/规则日志 | 负责人决定当前 B01 不新增字段并延期、不计交付；若未来重启，再定义业务必要性、字段白名单、公平/隐私边界和证据来源 | 保留为升级路线 Candidate；PRD/Domain/Agent Spec Review 前不编码，Runtime 子范围重启后仍按 W7 |
| `14.b` 账单趋势 | 入账/收款/退款/押金分别采用什么统计事实源、统计时间窗及金额口径 | PRD/Domain/Quality；必须与 Billing 一致 |
| `14.d` 欠费风险/日期筛选 | 风险等级的定义、逾期基准日及日期/关键字筛选字段 | PRD/Domain/Quality；不得从欠费天数自行推导风险等级 |
| `15.b` 提醒状态/逾期摘要 | 2026-10-14 当前切片已确认使用 collection_reminder 当前状态与创建时间；SENT 仅系统记录为已发送，历史消息创建未独立核实，送达 UNAVAILABLE；FAILED/RETRY 当前记录计数，非历史次数；逾期复用 14.d。人工沟通关联及脱敏留待 14.f | FR-COL-004、PAGE-COL-001、Domain、queryCollectionReminderRecords；不得按渠道或最近对话推断送达/沟通事实 |
| `16.c` 费率关键字搜索 | 2026-10-14 授权服务端全量名称字面子串查询；trim/空白不筛选、大小写不敏感、特殊字符字面，组合筛选与分页同快照 | FR-BILL-001、PAGE-BILL-001、listChargeStandards、TEST-BILL-001；复用既有接口/Schema/角色及 FORCE RLS，不改计费规则 |
| `16.d` 费率版本/变更流程 | 历史版本/调价申请、生效时点、既有账单影响、审批和回滚 | PRD/Domain；必须明确金额状态变化和历史账单边界 |
| `26` 审批规则查看 | 唯一权威规则源；规则静态/动态、版本及生效读取需求 | PRD/Domain；若最终是 Active 文档静态展示则可复用文档，不因此重复建 API |

### 7.4 Spec 阶段与实施门槛

- 全部 Candidate 已纳入产品升级路线和既定执行顺序；本路线图已进入按 Batch 编写任务 Spec 的阶段。
- `02.c.2`、`10.c`、`27.b` 有既存需求依据或契约事实，应在对应 Spec 中先做差异核验；这不阻塞 Batch Spec 编写。
- 其他产品规则、字段、权限、状态和 API/数据库变化由对应 Batch Spec 定义，并按 `document-map.md` 更新唯一事实源。Spec Review 未通过或编码就绪检查仍有 Blocking 时，不实施该能力。
- P015 的 Ready/Not Ready 与 A/B/C/D 分类保持为 Gap Review 时的现状核查结果；本轮不重写 P015，不把 Not Ready 等同于“不做”，也不代表代码已经获批。
- Batch Spec 仍按 §3、§4、§5 的既定顺序和真实依赖编写；Not Ready 不再作为路线图或 Spec 编写阶段的总闸。

## 8. Roadmap Review 与实施门禁

- [x] 2026-09-28：以 P015 v1.2.1 作为已 Review 基线，将 32 个父 Candidate/75 个子能力按领域分组，核对当前模块和页面路径。
- [x] 2026-09-28：将 D 作为现状回归基线，按 A/B/C/D 给出批次归属和 Not Ready 条件；明确 B07 Dashboard 依赖底层业务数据稳定。
- [x] 2026-09-28：独立 Review 补齐 `02.c.2` 账号审计写入在 W3 的全局波次归属，明确 W1 的 D 项是回归基线而不是批次前置编码工作。
- [x] 2026-09-28：复核 P015 的 75 个子能力映射无遗漏、无重复；修正 `10.b` 波次冲突、既有房屋/业主账号基线依赖和 API-32 手工验收边界。
- [x] 2026-09-28：明确 `22.a` 虽为 A 类既有能力，但因前端接入的是有写副作用的创建/分派操作，按 W3 排序而非 W0 无副作用接线。
- [x] 2026-09-28：复核内部 Phase，明确同 Phase 子项按行内顺序逐项执行；修正 `13.b` Runtime 依赖不得导致 W2/W3/W7 顺序死锁，Runtime 子范围经负责人延期后单独进入 W7。
- [x] 2026-09-28：按独立 Spec 触发条件逐 Batch 判定主 Spec 可纳入范围、独立 Spec 子项及既有 D/Spec；只更新路线图，没有创建任务 Spec。
- [x] 2026-09-28：逐项处置 Not Ready 子 Candidate 并保留 P015 原分类和 Ready 状态（v0.4.0；该版本的“冻结候选”处置已由 v0.5.0 修订）。
- [x] 2026-09-28 负责人 Review：项目负责人确认 Batch 边界、全局波次与跨批次依赖；后续 v0.5.0 确认全部 Candidate 纳入产品升级路线，按既定顺序进入 Batch Spec 阶段；代码仍须独立 Spec Review 和编码就绪门禁。
- [ ] 后续实施：按既定顺序为各 Batch 建立主 Spec，并为复杂子能力建立独立 Spec；Spec Review 及编码就绪检查通过前不修改代码/API/DB。
- [x] 2026-10-11：按负责人流程减负要求修订 §5——新增风险分档执行规则：低风险接线/常规扩展由 Batch 主 Spec Review 统一覆盖，不逐项独立 Spec Review；A/B/C/D 缺口类别明确不等于执行风险等级。Candidate 顺序、波次与既有授权边界不变。
- [x] 2026-10-12：澄清低风险/常规子项可合并记录就绪证据，但 Active 文档、Coding Readiness 与实施授权仍分别满足，Batch Review 不自动替代（v0.9.80）。

### 决策日志

- 2026-09-28：分批首要依据为业务聚合与实体/模块/权限接近度，Candidate 编号仅用于追踪；把跨业务 Dashboard 放最后。
- 2026-09-28：P015 的 A/B/C/D 与 Ready 状态作为 Gap Review 现状结论保留；负责人确认 Candidate 升级范围，业务规则在对应 Batch Spec 定义。
- 2026-09-28：区分业务域 Batch 与全局 W0～W8 实施波次，避免批量/导入导出/策略/Agent 能力因为同域归组而提前。
- 2026-09-28：负责人确认路线图的 Batch 边界、全局波次与跨批次依赖；状态转为 Active，仅可作为后续任务拆分依据，具体实施仍须独立 Spec Review 和编码就绪门禁。

## 9. 本阶段完成定义与修订记录

- 完成定义：32 个父 Candidate 的 75 个子能力均映射到业务 Batch（复合父项可按子能力分批）；子能力分类与 Not Ready 状态可追溯到 P015；每批均记录严格串行的内部 Phase、进入门槛、跨批次依赖、风险、页面、Java/Python、实体、数据库、权限、状态机及测试范围；总体顺序为“既有接线→简单查询/基线→查询扩展→单笔普通/复杂写→批量→导入导出→策略/状态机→Agent/跨模块与 Runtime 集成→Dashboard”。
- 本阶段只创建/更新规划文档与索引进度，不修改代码、OpenAPI、Client 或数据库；不运行代码测试。
- 2026-09-28：建立 P016 Review v0.1.0，完成 P015 Candidate 的业务域批次、跨批次依赖、全局实施波次及 Not Ready 门槛初稿。
- 2026-09-28：Review 修正 W2/W5 对 `10.b` 的重叠、补充 WorkOrder 对既有 PropertyUnit 查询的依赖，并区分跨 Java 模块与 Java-Python Runtime 边界；修正 API-32 真实环境手工验收仍待完成的表述（v0.1.1）。
- 2026-09-28：补充 `22.a` A 分类与 W3 普通写波次的差异依据，避免把复用现有 API 与低风险无副作用接线混为一谈（v0.1.2）。
- 2026-09-28：负责人确认本路线图 Review 通过，更新为 Active；未改变 Candidate 分类/Ready 状态，也未授权直接编码（v0.1.3）。
- 2026-09-28：按负责人要求将每个业务 Batch 的内部执行顺序拆成串行 Phase，明确前置门槛、Not Ready 阻塞边界及对应全局波次；修正 `06.b` 属 W3 普通写、不是 W6 策略项（v0.2.0）。
- 2026-09-28：独立 Review 补充 Phase 行内串行规则和 B01 `13.b` Runtime 条件依赖，避免子项并行歧义及全局波次冲突（v0.2.1）。
- 2026-09-28：按负责人提出的复杂度触发条件，确定七个 Batch 主 Spec 与独立 Spec 的边界；只记录粒度决定，本轮不创建任何 Spec 文件（v0.3.0）。
- 2026-09-28：将原主题式 Not Ready 汇总拆成候选级处置与最小解阻条件（v0.4.0）。
- 2026-09-28：负责人确认全部 Candidate 属于产品升级路线，执行顺序不变；Not Ready 不阻塞 Batch Spec 编写，细则在对应 Spec 中定义并 Review（v0.5.0）。
- 2026-09-28：负责人接受 B01 Review 建议：12.b 的每日新建趋势按 createdAt、SLA 超时采用当前状态快照且不展示未定阈值的“即将超时”；13.b 新证据字段延期、不计为交付；管理端工单页面限 ROLE-001/002，ROLE-004 仅走个人维修端。更新 B01 门槛和权限边界，Candidate 总路线顺序不变（v0.5.1）。
- 2026-09-28：解决 B01 C01 统计口径 blocker：固定 7 个上海自然日、缺失计时事实单独计数、整项失败不可用及空日为零；完成 Active 文档传播并保持 Phase 1 执行门槛（v0.5.2）。
- 2026-09-28：API-32 已在克隆隔离库完成人工验收并清理，12.a/13.a 回归完成；C01 通过 Spec Review/Coding Readiness，B01 进入 Phase 2。当前只实施 C01，路线顺序与 Candidate 范围不变（v0.5.3）。
- 2026-09-28：C01 Phase 2 按 OpenAPI → Client → Backend → Frontend → Test 顺序完成；工单集成 29/29、Web 136/136、typecheck/lint/build 与契约/Client 检查通过，无 Migration。B01 后续 Phase 未启动（v0.5.4）。
- 2026-09-28：负责人接受 B01 22.a 的推荐维修人确认交互及创建 409 契约修正；Product Design/OpenAPI/Client/Quality/Traceability 与主 Spec 已同步，22.a Spec Review/Coding Readiness Ready，仅放行 Phase 4（v0.5.7）。
- 2026-09-28：完成 B01 Phase 4（22.a）单笔创建/派单 UI；Web 141/141、typecheck/lint/build、OpenAPI/生成 Client 一致性检查通过，无 Backend/Migration 变化；补做 ROLE-001 登录态只读冒烟，列表、详情和写入弹窗可见；不提交演示库写请求。统计接口 400 来自启动早于当前控制器编译时间的后端进程，需最新进程复验；完整写路径浏览器验收未完成；负责人确认 22.b 六项业务规则并传播 Active 文档；C03 技术/体验方案已具体化并提交负责人 Review，尚未批准（v0.6.1）。
- 2026-09-28：负责人批准 C03 六项技术/体验决定；同步 PRD、Product Design、Domain Model、System Design、OpenAPI（新增 `batchAssignWorkOrders`/`getWorkOrderAssignmentBatch`）、Quality Spec、Traceability 和 Batch/Child Spec；Design Ready，Coding Ready 等待负责人完整 Spec Review（v0.6.2）。
- 2026-09-28：负责人通过 C03 完整 Spec Review 并授权执行；C03 Coding Ready，B01 Phase 5 进入实施；按全局 Migration 纪律分配 V25（v0.6.3）。
- 2026-09-29：负责人确认 RUNNING 批次/项不清理、COMPLETED 后保留 24 小时；更新 P016-B01-C03、PRD、Product Design、Domain Model、System Design、OpenAPI、Quality Spec 和 Traceability。异步最终失败状态/恢复界面及批次完成 SLA 仍待负责人 Review；不改业务代码、不关闭 Batch、不进入下一批（v0.6.7）。
- 2026-09-29：负责人确认并接受 ADR-018 reason 生命周期：WorkflowTask payload 暂存逐项 reason，批次完成事务清除所有关联原始/Retry payload；未完成任务可无固定期限保留；批次数据、响应、日志、错误和 AuditEvent context 不暴露 reason，既有 Assignment/Event 继续保存。PRD、Product Design、Domain Model、System Design、OpenAPI、Quality、Traceability 已传播；Client 同步；C03 Spec Review/Coding Readiness Ready，开始 Phase 5.2（v0.7.1）。
- 2026-09-29：负责人确认仅批量派单可在自动上限后通过既有 Retry 再提交 3 次，次数独立于自动 attempts；其他任务保持原策略。同步 ADR-019、Active 需求/设计/领域/系统/契约/质量/追踪及 C03 Spec Review；`C03-BLK-RETRY-001` 决策层面关闭。Phase 5.3/5.4 实施与 5.5 验收仍进行中（v0.7.3）。
- 2026-09-29：完成 V27、FailedTask 批次专属人工计数、API/Client 字段、白名单门禁、前端次数反馈及并发 If-Match 验证；Java 受影响集成回归 62/62、并发边界专项通过，Web 143/143、typecheck/lint/build 与 OpenAPI lint 通过。Phase 5.5 尚余 RLS、真实进程中断恢复、24 小时物理清理和登录态端到端验证；Batch 保持进行中（v0.7.4）。
- 2026-09-29：完成 B01 Phase 5.5 功能验收：`WorkOrderIntegrationTest` 新增 RLS 跨 Tenant/Community（数据库级读写 + 接口级 404 隐藏）、租约过期重领恢复、部分提交后中断恢复（无重复副作用与 payload 清理）、24 小时清理边界与 FailedTask 长期保留、L2/L3 风险竞态五项用例，全类 40/40 通过；在一次性隔离库与隔离进程（API 18080）上完成真实会话登录态端到端：202 → 轮询 COMPLETED、3 项 SUCCEEDED、工单转 PENDING_ACCEPTANCE、同键重放 200、每单仅 1 条派单记录、3 条审计关联、payload tombstone 且不含 reason。负责人指示不做浏览器视觉验收；隔离库、临时前端配置与验证脚本已清理，常驻演示库未写入。`MigrationTest` 迁移计数修复为 31 并复跑 12/12（v0.7.5）。
- 2026-09-29：全量 `clean verify` 发现 workorder↔workflow 模块环（C03-BLK-MODULITH-001）；负责人批准方案 Z——`workorder.api` 新增 `BatchAssignmentTaskPort`（入队/payload 清理，workflow 实现）与 `BatchAssignmentExecutionPort`（状态/续跑，workorder 实现），批量 TaskHandler 归 `workflow` 模块，依赖恢复 workflow → workorder.api 单向；System Design §7.3 与修订记录同步（v1.1.9），Modulith 与全量门禁通过。负责人于 2026-09-29 确认关闭 B01，主 Spec/C03 Child Spec 归档；路线图下一批为 B02（v0.7.7）。
- 2026-09-30：创建 P016-B02 主 Batch Spec、C01～C10 Child Spec 并完成作者自查 Review；发现 C01 本人待办与当前 WorkItem 服务端角色过滤语义冲突，C01 及 C03～C10 保持 Not Ready，C02 可提交负责人 Review。同步 `docs/CURRENT.md` 与 `docs/00-index.md`，不改变 Candidate/Phase 规则、不修改业务代码（v0.7.8）。
- 2026-09-30：负责人确认 FR-OPS-004“我的待办”采用角色可见范围语义（方案 B：ROLE-001 全域、ROLE-002 客服域、ROLE-003 计费与催缴域、ROLE-004 工单域，多角色并集，不按个人指派过滤；页面保留“我的待办”文案），关闭 `C01-BLK-001`。同步 PRD v1.1.10、Product Design v1.1.13、Quality Spec v1.4.15（新增 TEST-OPS-002）与 Traceability v1.1.13；`WorkItemQueryService` 统一为可见域并集，`AdminHome.vue` 新增“我的待办”面板并补前端测试；C01 实施完成待负责人验收，其余 Candidate 状态不变（v0.7.9）。
- 2026-09-30：负责人接受 C01 功能与自动化验收证据，视觉验收保留为负责人手工步骤；负责人确认 C02 行级“登录记录”入口与右侧面板交互，已同步 PAGE-ADM-001（Product Design v1.1.14）。C02 Spec Review Ready / Design Ready；实施仍需等 C01 视觉验收及单独执行授权，未修改业务代码（v0.8.1）。
- 2026-09-30：负责人通过 C01 视觉验收并授权 C02 编码。C02 按已确认交互实施：`AccountList.vue` 账号行新增只读“登录记录”，按 `objectType=internal_account`/`objectId` + `LOGIN_SUCCEEDED`/`SUCCESS` 查询最近 4 条，右侧面板展示账号上下文与加载/空态/失败重试，请求序号防串数据；`AuditEventQueryIntegrationTest` 补 objectType/objectId 组合筛选断言（28/28）；新增前端测试 `account-list-login-history.spec.ts`；未改生产 API/Backend/DB。C02 待负责人验收（v0.8.2）。
- 2026-09-30：负责人验收通过 C02（`839b58e`）。B02 Phase 1 两项（C01、C02）均验收闭环；下一步按 P016 顺序进入 **Phase 2 现状回归基线**（`02.a/02.b/03.a/06.a/06.c` D 项，只验证既有身份/审计 DTO、角色域与 Tenant 隔离，不新增端点），C03～C10 保持 Not Ready（v0.8.3）。
- 2026-09-30：执行 B02 Phase 2 现状回归：`IdentityIntegrationTest` 10/10、`OwnerPortalIntegrationTest` 18/18、`OwnerAccountApplicationServiceTest` 1/1、`AuditIntegrationTest` 34/34、`AuditEventQueryIntegrationTest` 28/28、`AuditEventConcurrencyIntegrationTest` 2/2、`SecurityIsolationIntegrationTest` 15/15，合计 108/108；前端 Web 185/185。身份/审计 DTO、角色域与 Tenant 隔离无回归，未新增端点；**Phase 2 完成**。后续 Phase 3（`03.b/06.d/06.e` 查询扩展）与 C03～C10 仍待产品规则确认，保持 Not Ready（v0.8.4）。
- 2026-09-30：负责人接受 `03.b` 推荐统计口径并要求先推进 Phase 3；新增 FR-OPS-007/AC-038、PAGE-AUDIT-001 统计交互、`getAuditEventStatistics` 契约与 TEST-OPS-003。C04 作者六维 Spec Review 通过、Design Ready，待负责人 Review；无编码或测试执行。C07 注册事实/窗口及 C08 微信身份源/分母仍待确认，Phase 3 未完成，后续项不进入编码（v0.8.5）。
- 2026-09-30：对 C07 `06.d`、C08 `06.e` Child Spec 完成预备作者六维 Review，均为 Not Ready；核实 `OwnerAccount.createdAt`/V6 非空默认时间事实、导入确认创建账号路径，以及 F001 排除微信授权登录。未接受作者推荐为产品规则，也未越过仍待负责人 Review 的 C04；只同步当前阻塞，不改路线顺序、不编码（v0.8.6）。
- 2026-09-30：按负责人要求修订 C04 Review 发现：月趋势明确以 `[六个月上海月窗口起点, asOf)` 统计并按 occurredAt 上海月份归桶，补齐统计 DTO/Repository/Mapper/生成 Client 与集成/UI 测试候选文件；C07 验收改为与确定样本期望计数比对，不暗示返回账号明细。同步 PRD、Product Design、OpenAPI、Quality、Traceability、索引和 CURRENT；C04 仍待负责人 Review，未编码（v0.8.7）。
- 2026-09-30：负责人批准 C04 作者 Review。负责人授权采用 C07 推荐的账号创建/导入/停用/上海自然周/ROLE-001/002 汇总口径，新增 FR-ADM-011/AC-039/`getOwnerAccountStatistics`/TEST-IDN-004；C07 Design Ready，但按 Phase 顺序仍须等 C04 实施验收。C08 依据当前 F001 不含微信授权登录/绑定，明确延期且不阻塞无依赖 Phase Spec 准备，不建接口、不报 0%；未来身份绑定产品获批后重开（v0.8.8）。
- 2026-09-30：负责人同意开始 C04；完成 coding-readiness 核查并通过，创建 C04 实施 ExecPlan，进入 Phase 3 第一项实施。C07 仍等待 C04 验收；C08 维持 Deferred（v0.8.9）。
- 2026-09-30：C04 统计契约、生成 Client、Operations 聚合端点、审计页接线和自动化测试已实现；Java/Web/OpenAPI/前端静态门禁完成，等待负责人功能与视觉验收。C07 保持 Design Ready 且等待 C04 验收；C08 维持 Deferred，不进入下一 Candidate（v0.9.0）。
- 2026-10-02：负责人确认 C04 验收通过；关闭 C04 Child Spec 与实施 ExecPlan，Phase 3 下一项为 C07 单项 Coding Ready 核查及负责人 Spec Review。未授权 C07 编码，B02 其他 Not Ready 项状态不变（v0.9.1）。
- 2026-10-02：完成 C07 技术就绪核查与独立六维 Review；核实 `SecurityConfig` 的 GET 通配规则包含 ROLE-003，将统计精确角色 matcher 前置与 403 覆盖写入 Spec/TEST-IDN-004；建立 Review 状态实施计划（v0.9.2）。负责人随后通过 C07 Spec Review 并明确授权编码；C07 Coding Ready，Client/Backend/Web 实现和定向验证进行中，B02 仍未关闭（v0.9.3）。
- 2026-10-02：C07 实现完成；全量 Java `clean verify` 771/771、0 failure/error/skip，最终差异 Review 及最后微调后的 Java 定向/Web 全量验证通过。C07 待负责人功能/视觉验收，B02 未关闭且 C08 Deferred（v0.9.4）。
- 2026-10-02：负责人确认 C07 功能/视觉验收通过；C07 与 Phase 3 已收口并归档，C08 保持 Deferred；B02 下一项为 Phase 4 C03 Spec 解阻，尚不进入编码（v0.9.5）。
- 2026-10-02：负责人接受 C03 推荐的成功动作/权限拒绝范围、context 脱敏白名单及失败事务语义；同步 PRD、Product Design、Domain Model、System Design、OpenAPI、Quality、Traceability 和 C03 Child Spec，补全既有账号页权限历史占位的接线范围；作者六维 Review 通过并提交负责人 Spec Review。随后负责人明确通过 C03 Review；完成正式 Coding Readiness，C03 Coding Ready 并启动 Phase 4 实施，B02 未关闭（v0.9.7）。
- 2026-10-02：C03 内部账号审计及账号历史面板实施完成。首次 `clean verify` 暴露 Spring Session JDBC 默认 `REQUIRES_NEW` 导致撤销会话无法随账号/审计事务回滚；按 AC-040 将 C03 内部账号会话撤销改为调用方事务内 JDBC 删除，owner-account 既有路径保持不变。修复后 Java `clean verify` 776/776、Web 194/194，typecheck/lint/build 通过；C03 待负责人功能验收，Phase 4 未关闭、C06 暂不推进，B02 未关闭（v0.9.8）。
- 2026-10-02：负责人确认 C03 功能验收通过并关闭；Phase 4 下一项转为 C06 解阻。复核发现 Active PRD 未授权编辑，OpenAPI PUT 描述与实际只更新手机号的 Backend、角色标注与 SecurityConfig、version/If-Match 及审计语义仍需确认。C06 保持 Not Ready，先请求负责人确认规则；B02 未关闭（v0.9.9）。
- 2026-10-02：负责人批准 C06 最小编辑规则；Active 文档传播到 PRD/页面/领域/系统设计/OpenAPI/Quality/Traceability，新增 AC-041/BR-029 与 TEST-IDN-006。C06 Child Spec 六维 Review 无阻断项，Coding Readiness Ready；尚未授权启动业务代码实施，B02 保持打开（v0.9.10）。
- 2026-10-02：负责人授权启动 C06 coding。完成手机号编辑 Web 表单、Backend 乐观更新后事务内旧 Session 撤销与脱敏成功审计，并覆盖角色、校验、重复/同值、并发与 Session/Audit 故障回滚。`npm run verify` 全部通过：Java 782/782、Python 130/130、Web 197/197，miniapp 36 通过/4 跳过，OpenAPI 校验、Client、typecheck/lint/build 通过。C06 等待负责人功能/视觉验收，Phase 4 暂不放行、B02 未关闭（v0.9.11）。
- 2026-10-02：负责人确认 C06 功能/视觉验收通过，C06 Child Spec 更新为已完成并归档至 `tasks/completed/`，Phase 4 关闭。按 P016 顺序推进 Phase 5 C09；核对发现 Active PRD/System Design 已确认 V1 仅 Web 站内消息，但用途/内容、Actor/受众、通知偏好/同意依据、批次失败/重试和审计留存未定。C09 保持 Not Ready，不改业务代码；准备负责人决策项（v0.9.12）。
- 2026-10-02：负责人对 C09 默认规则包回复“继续”；新增 FR-OPS-008/BR-030/031、STATE-NOT-001/INV-017、四个 OpenAPI operation、AC-042/TEST-OPS-004，覆盖站内服务公告、ROLE-001、有效绑定受众、预览/异步逐项入箱、限频/重试/中断、审计和演示阶段保留。C09 作者六维 Review 无新增 Blocking、Design Ready；完成版 Spec 待负责人 Review，尚未 Coding Ready/实施，B02 保持打开（v0.9.13）。
- 2026-10-03：负责人明确通过 C09 完成版 Child Spec Review 并授权执行，后确认 `operations.api` 声明账号/受众只读端口、identity/property 分别实现。同步 System Design §10.6 v1.1.14 后 Modulith 结构验证通过；完成 V28、Client、后端 API/Worker、双端页面和测试。Java 全量 `clean verify` 786/786，Web 定向 4/4、typecheck/lint/build、OpenAPI 与 `check:client` 通过；全量 Web 200/201，唯一失败为既有 OwnerImportResultPage Token 断言。负责人随后确认功能/视觉验收通过，关闭 C09 与 Phase 5；Phase 6 下一项 C10，导出规则仍待确认，B02 保持打开（v0.9.15）。
- 2026-10-03：负责人确认 C10 完整建议规则包；新增 FR-OPS-009/BR-032/INV-018/AC-043、PAGE-AUDIT-001 交互、POST `exportAuditEvents`、TEST-OPS-005 与追踪映射；创建 C10 Child Spec 和实施 ExecPlan。作者六维 Review 无 Blocking、规则级 Readiness 通过；当前等待负责人完整 Spec Review/编码授权，不改业务代码（v0.9.16）。
- 2026-10-03：负责人通过 C10 Child Spec Review 并授权编码。正式六维 Review 将 count/select 竞态改为单条 `LIMIT 10001` 有界查询；完成 OpenAPI/Client、ROLE-001 后端 CSV 与操作审计、管理端下载入口。Java 编译、Web typecheck/lint/build、OpenAPI 与 Client 确定性检查通过；本轮未新增/运行测试，负责人功能/视觉验收待完成，Phase 6 未关闭（v0.9.17）。
- 2026-10-03：负责人确认 C10 功能/视觉验收通过（v0.9.18）。
- 2026-10-03：C10 TEST-OPS-005 自动化验证全量通过——新增 CSV 编码器 11 项、导出集成 37 项（权限/角色、Tenant 与 Community 隔离、时间边界与 `asOf`、10,000/10,001 上限、CSV 安全、操作审计与审计失败零文件字节、响应头与无留存）与前端导出 19 项；后端全量 `clean verify` 834/834（786 基线 + 48），0 failure/error/skip，前端 typecheck/lint/build 通过。Phase 6 关闭，C10 实施计划与 Child Spec 归档；下一步 Phase 7 C05，B02 保持打开（v0.9.19）。
- 2026-10-03：负责人确认 C05 D1–D8 建议方案；完成 PRD/Design/Domain/System/OpenAPI/Quality/Traceability 传播、C05 六维 Review 与 Coding Readiness；登记 Migration V29，创建 C05 实施 ExecPlan。C05 现为 Coding Ready，等待负责人另行指派编码；未修改业务代码、未运行实现测试（v0.9.20）。
- 2026-10-03：C05 M1–M5 实施及自动化验证已完成；负责人确认视觉验收通过并指示直接收口归档。按负责人指示关闭 Phase 7 并归档 C05 Child Spec/ExecPlan。独立实现 Review 的 Major 遗留（409 后输入清空、已认证非 ROLE-001 读拒绝审计规则与 Active 文档/实现不一致）及一项 If-Match 错误优先级问题未修复，明确延期；功能验收未单独记录。B02 整体保持打开，等待遗留处置与批次收口（v0.9.21）。
- 2026-10-03：B03 主 Spec 与 6 份 Child Spec 按 Spec Review 报告修订：拆分 P015 分类/结论与 Gap Ready；补充导出未获授权时的 Deferred/不计交付分支；更新 C05 依赖基线描述；明确测试编号按 Quality §21 分配、Quality §19 维护 AC/TEST 映射并在规则确认后细化条件式验收。六个 Candidate 保持 Not Ready，未改变产品规则。同步 `docs/CURRENT.md` 与 `docs/00-index.md`；C05 隔离接口验证 JDK 8/17 阻塞另行如实记录（v0.9.22）。
- 2026-10-03：负责人采纳 B03 保守建议：04.b/05.b/18/19.b Deferred、不计交付；10.b/10.c 规则传播到 Active 文档，新增 FR-ADM-012/AC-045/046、TEST-IMP-003 与两项 OpenAPI operation。七份 Spec 状态修正为合法 `待确认`；10.b/10.c Design Ready，最终负责人 Review 与独立 ExecPlan 前不进入 Coding Ready（v0.9.23）。
- 2026-10-03：继续 B03 就绪审查，补齐 OpenAPI 1.1.27 的修订历史；将固定排序从契约中移除 sort 参数，并明确历史页/映射预检数组边界（OpenAPI v1.1.28）。静态源码核查补录 SecurityConfig matcher、正式上传结构复验缺口、SAX 忽略额外列，以及 multipart threshold 默认落临时目录的技术冲突。建立 10.b/10.c 独立 Review 状态 ExecPlan；Coding Ready 仍待负责人 Review/授权、Phase 门槛和 10.c 临时文件语义决策（v0.9.24）。
- 2026-10-04：负责人批准 ADR-020 请求期容器临时缓冲边界并 Review 10.b/10.c 方案；同步 PRD/System Design/OpenAPI/Quality。10.b 达 Coding Ready，Phase 2 仍待 Phase 1 回归与单独授权；10.c 正式 Coding Readiness 仍按 P016 等 Phase 2 验收后放行。新增 ADR-020；路线图更新至 v0.9.25。
- 2026-10-04：C05 遗留收口——三条实现 Review 遗留已修复（v0.9.21 后）并补完隔离环境真实 HTTP 验证：JDK 17 启动真实 JAR（877/877 产物）连接一次性克隆库，七个 operation 的 38 项场景全部通过；隔离环境已清理，常驻演示库零写入。独立 Review 未发现未解决的 Blocking/Major，负责人确认 C05 正式关闭；功能页面验收未单独记录。B02 整体保持打开待批次收口（v0.9.27）。
- 2026-10-04：B03 Phase 1 D 项回归完成——定向 `PropertyLedgerIntegrationTest` 6/6、`ImportIntegrationTest` 7/7、`SecurityIsolationIntegrationTest` 15/15，合计 28/28 通过（JDK 17 进程级环境 + Testcontainers 一次性库，常驻演示库零写入）；台账/联系人列表分页 total 无直接断言的既有缺口如实记录。未改任何代码、契约、Client 或测试；Phase 2 实施仍待负责人单独编码授权（v0.9.27）。
- 2026-10-04：B03 Phase 1 分页 total 缺口以临时探针隔离核验通过（3/3，total 全量语义、翻页不变、探针即删）；负责人同日授权 10.b Phase 2 编码（仅限 10.b），实施进行中；10.c/Deferred 项不在授权内（v0.9.28）。
- 2026-10-04：B03 10.b 实施与自动验证完成——`GET /api/v1/imports` 仅 ROLE-001（白名单元数据 + 全量六状态计数 + REPEATABLE READ 同快照 + 分页越界 400），Import Wizard 最近导入区域四态接线；Java 全量 882/882（新增后端 5 项）、前端 import-history 8/8、typecheck/lint/build、miniapp、Python 130/130、OpenAPI 校验通过；Client 按 1.1.29 重生成（SHA-256 确定性）。根 verify 前端步骤 1 项既有失败（OwnerAccountsPage 旧 Token，C09 提交引入）如实记录。未动 10.c/Deferred 项、Migration 或导入状态机；负责人隔离环境验收后放行 10.c Phase 3（v0.9.29）。
- 2026-10-04：B04-D01～D13 传播至 PRD v1.1.22、Product Design v1.1.24、Domain Model v1.1.11、System Design v1.1.19、OpenAPI v1.1.30、Agent Spec v1.3.8、Quality v1.4.29、Traceability v1.1.27；新增员工新建会话和会话转工单契约。独立六维 Spec Review 已记录⚠️；首响公式、关键词语义、来源消息类型需负责人决策，技术 Blocking 与 Phase 1 基线仍待完成，未编码（v0.9.31）。
- 2026-10-04：负责人确认 B04-D14～D16：首响用中位数并返回样本数；关键词搜标题/正文、去首尾空白后大小写不敏感字面匹配、空白词不筛选且查询词不存储/记录/回显；转工单来源仅 OWNER/STAFF 人工消息。传播至 PRD v1.1.24、Product Design v1.1.25、Domain Model v1.1.12、OpenAPI v1.1.32、Quality v1.4.31、Traceability v1.1.29 与主/子 Spec。三项业务决策关闭，技术事实、负责人正式 Review 和 Phase 1 基线继续阻塞；五个新增 Candidate 均未 Coding Ready、未编码（v0.9.32）。
- 2026-10-04：负责人依独立 Review 建议确认 B04-D17～D20（首响样本当日归属与零样本语义、同来源消息内容冲突 409、文件导入幂等边界、幂等记录统一 24 小时保留期）并完成六项技术事实只读取证；B04 主 Spec 的 Review 结论/风险/进度与 Phase 表、CURRENT.md 同步：D01～D20 已传播，三项实质门槛（Intent 写入、检索分母、扫描能力）与 23.c 端口/来源载体、D15 的 Nginx 访问日志为未解除的技术阻塞；负责人正式 Review 与 Phase 1 基线仍待完成，五个 Candidate 均未 Coding Ready（v0.9.34）。
- 2026-10-04：B03 10.c Phase 4 编码与自动验证完成——新增 `ImportTemplateValidator` 共享固定模板结构校验与 `POST /api/v1/imports/mapping-preview`（仅 ROLE-001，匿名 401/其他内部角色 403），正式上传在对象存储/ImportBatch/WorkflowTask 之前复用同一校验（不支持 → 400 `UNSUPPORTED_TEMPLATE` 且零新增）；前端先预检、仅 `supported=true` 可上传，展示固定 8 列映射与问题码、请求序号防乱序；`ImportFileService` 文件名日志与错误详情收紧为不含文件名。Java 全量 890/890（新增 7 项）、前端定向 10/10、typecheck/lint/build、小程序与 Python 通过、OpenAPI 通过；根 verify 前端单测步骤命中范围外既有旧 Token 失败，其余逐项补跑。Client 现场按「HEAD OpenAPI + 分页缺陷 1 行」还原以避免带入未同步的 B04 契约。**负责人隔离环境功能/视觉验收待完成，10.c 未收口归档**（v0.9.35）。
- 2026-10-04：按负责人指示将 B04-D21～D24 与暂缓项传播到 Active 文档、主/子 Spec：07.b 增上海 `statDate` 与跨日回填、Intent 主题 unavailable；11.b 暂缓命中率且不新增遥测、热门统计依赖引用覆盖；23.c 明确 B01 规范化四字段和首次关联原始指纹；补充幂等语义域映射与 D15 脱敏 Nginx access log。B04-CURRENT/阻塞项同步；负责人正式 Review、Phase 1 与各 Candidate Coding Readiness 仍待完成（v0.9.36）。
- 2026-10-04：负责人确认 B03 10.c 管理端预检成功并通过功能/视觉验收；记录旧 Java 进程导致的 405 及重启后的恢复结果，10.c Child Spec 与 ExecPlan 归档。`04.b/05.b/18/19.b` 继续 Deferred、不计交付；B03 Batch 保持打开。本轮未重跑自动门禁（v0.9.37）。
- 2026-10-04：为 B04 Phase 2 的 07.b 创建独立 ExecPlan；Child Spec 增加 `GET /conversations/statistics` 与响应字段提案，待负责人确认后写入 Active OpenAPI。同步 Phase 2、B04 当前状态及待解阻描述；未授权编码，未运行测试（v0.9.38）。
- 2026-10-05：按负责人指示将 B03 Batch 状态标为“部分完成”：10.b/10.c 与既有 Phase 1 基线已完成，04.b/05.b/18/19.b 仍 Deferred、不计交付；未将 Deferred 项标为已交付（v0.9.39）。
- 2026-10-05：负责人确认 07.b 独立统计接口与字段集，`getConversationStatistics`/`ConversationStatisticsResponse` 冻结进 OpenAPI v1.1.35（含 `openCount` 谓词、计数维度正交、`sourceCounts` 全枚举键三个契约细节），Client 生成并验证确定性；Phase 2 表、Batch 状态与 Blocking 描述同步。契约 Review、B04 正式 Review、Phase 1 基线与 Phase 2 单独授权仍待完成，未编码（v0.9.40）。
- 2026-10-05：负责人同意恢复 B03 04.b 中"台账最近编辑时间"窄范围设计（入住率/分类统计维持 Deferred）。04.b Child Spec 完成只读事实核查——台账三表 `updated_at` 由应用层显式维护（手工 CRUD 全覆盖、导入 upsert 在字段实际变化时刷新、无自动触发器、无其他写路径），时间源为应用时钟 `Instant.now()`，展示时区沿用 System Design 既有 `Asia/Shanghai` 语义；剩余编辑口径、需求落点、接口形态/角色为待负责人决策项，无代码类阻塞。04.b 保持 Not Ready、不计交付；未改 OpenAPI、Client、代码或测试，未运行门禁（v0.9.41）。
- 2026-10-05：07.b 独立 Review 发现 ROLE-002 范围和 PAUSED 筛选两处契约/实现冲突；Phase 1 定向 Java 57/57、Web 12/12 通过，负责人验收仍待完成。按负责人要求只写 D15 Nginx 脱敏配置与验证方案，未改配置；07.b 单快照/性能设计、B04 正式 Review 与 Coding Readiness 继续阻塞（v0.9.42）。
- 2026-10-05：负责人按 04.b Child Spec 推荐批准六项决策并传播：PRD v1.1.27 新增 `FR-ADM-013`/`AC-052`（编辑范围限台账三表新增与实际字段变化、手工与导入均计入、无变化重复导入不计入、ROLE-001/002、不做编辑历史/操作者追踪）；Product Design v1.1.28 新增 PAGE-ADM-002 台账最近编辑时间段落；04.b Child Spec 重写为已批准版，达 **Design Ready**。待 Spec Review、OpenAPI/Quality/Traceability 实施前同步与单独编码授权；未改 OpenAPI、Client、代码或测试，未运行门禁（v0.9.43）。
- 2026-10-05：负责人确认 B04-D25/D26：ROLE-002 可见当前可信 Tenant/Community 内客服域全部会话、不按个人指派过滤；PAUSED 按客服 Agent、Owner、Conversation 任一适用 AgentControl scope 的有效暂停事实筛选，列表项返回底层状态及 `agentPaused`。传播至 PRD v1.1.29、Product Design v1.1.30、Domain Model v1.1.14、OpenAPI v1.1.36、Quality v1.4.35、Traceability v1.1.33、主/子 Spec 和 07.b ExecPlan；生成 Client 已同步，OpenAPI 检查通过、连续生成 SHA-256 一致。旧语义冲突关闭，Phase 1 负责人验收、批量暂停公开端口/单快照性能 Review、D15 配置/日志、正式 Review 与 Coding Readiness 仍待完成，未改 Nginx/业务实现/Migration/测试（v0.9.44）。
- 2026-10-05：04.b 首次 Spec Review 结论"修改后可继续 Review、未批准 Coding Ready"；六条意见同日修订落实：PRD v1.1.29（FR-ADM-013 明确手工相同值提交不计入、AC-052 改逐条写入时间措辞并补手工小区/楼栋更新与 no-op 断言）、Product Design v1.1.30（口径句同步）、04.b Child Spec 重写（补手工 updateCommunity/updateBuilding/updateUnit 无条件刷时间与批准语义的差距及实施改造点、实施文件清单含写路径改造与测试回归范围、放行顺序按 coding-readiness.md 修正为复审→契约/Quality/Traceability 同步并 Review→Coding Readiness→单独授权、副作用核查确认 `updatedAt` 零读消费者/零 SQL 依赖/零契约暴露/零测试断言）。04.b 待复审，不计交付；未改 OpenAPI、Client、代码或测试，未运行门禁（v0.9.45）。
- 2026-10-05：负责人批准 D15 Nginx 脱敏配置实施；锁定镜像 `nginx -t`/`nginx -T` 通过，临时容器同时发送 query 与 Referer 探针，access log 样例不含二者。D15 门槛关闭，其他 07.b/B04 Review、Phase 1 验收和查询设计门槛保持开放（v0.9.46）。
- 2026-10-05：04.b 复审"建议通过、Coding Ready 尚未达到"；遗留 ⚠️ 已按指示补为可验收规则——`updateUnit` no-op 不刷 `updatedAt` 但仍执行携带版本条件的 UPDATE，并发下与实际修改路径一致返回 409 `VERSION_CONFLICT`（完全跳过 UPDATE 会失去版本检测点，否决；契约请求不含 version，服务端读-改-写模式），community/building 无乐观锁列 no-op 跳过更新；测试补 no-op 并发 409 断言与实际修改并发 409 回归。下一步：负责人短复核 → OpenAPI/Client 与 Quality/Traceability 同步并 Review → Coding Readiness → 单独编码授权。04.b 不计交付；未改代码/契约/测试，未运行门禁（v0.9.47）。
- 2026-10-05：负责人短复核通过，04.b **Spec Review 状态同步为通过、Design Ready 达成**；仍未 Coding Ready。Child Spec 附契约提案（推荐 `GET /api/v1/community/last-edit`、`getCommunityLastEdit`、`CommunityLastEditResponse{lastEditedAt}` 单字段，tag community、ROLE-001/002），待负责人确认后写入 OpenAPI；之后 OpenAPI/Client 与 Quality/Traceability 同步 AC-052 并 Review → Coding Readiness → 单独编码授权。B03 继续部分完成；本轮只同步状态，未改 OpenAPI/Client/代码/测试，未运行门禁（v0.9.48）。
- 2026-10-07：负责人要求按 API 契约规范定名；采用 `GET /api/v1/community/last-edit` / `getCommunityLastEdit`，OpenAPI v1.1.37、生成 Client、Quality v1.4.36 与 Traceability v1.1.35 已同步 AC-052。Client 连续两次生成哈希一致；Redocly 显示 OpenAPI 有效及 69 条既有 warning，但进程输出后以 Node/Windows assertion 返回 exit 1，契约门禁需复验退出状态。B03 04.b 完成 Coding Readiness 核查后再决定是否 Coding Ready；编码仍需单独授权（v0.9.49）。
- 2026-10-07：OpenAPI 使用 `npm run check:openapi -- --format json` 复验通过（0 errors、69 条既有 warning），Client 连续两次生成 SHA-256 一致；已建立 `P016-B03-04b-ledger-last-edit.md` ExecPlan，PRD/页面/API/Quality/Traceability 与实施范围一致、无未解决 Blocking，04.b **Coding Ready**。Batch 仍部分完成；编码等待负责人单独授权（v0.9.50）。
- 2026-10-07：按负责人建议将 B04 07.b M2 批量暂停查询端口、只读 `REPEATABLE_READ` 同快照/唯一 `asOf` 与性能基准验收方向整理进 Child Spec/ExecPlan；同步 Phase 2、Batch 状态及 Blocking。技术方案仍待独立 Review、查询计划/性能实测，Phase 1 负责人验收与 B04 正式 Review 未完成，07.b 未 Coding Ready、未授权编码（v0.9.51）。
- 2026-10-07：负责人单独授权 04.b 编码（仅限 04.b）。实施完成：`getCommunityLastEdit` 聚合端点（单条 SQL UNION ALL 取三表 MAX(updated_at)，显式 Tenant/Community 条件）、SecurityConfig 精确 matcher ROLE-001/002、三方法 no-op（unit 以仅含 id+version 的干净实体保留 `@Version` 条件 UPDATE 与 409；community/building 同值跳过写入）、台账页"最近更新"卡片四态与 Asia/Shanghai 展示。验证：`PropertyLedgerIntegrationTest` 12/12（新增 6）、`SecurityIsolationIntegrationTest` 18/18（新增 1）、**Java 全量 897/897 BUILD SUCCESS**、Web 定向 4/4、全量 253/254（唯一失败为既有 P012 旧 Token 断言）、typecheck/lint 0 error/build 通过；证据 `evidence/P016-B03-04b-evidence.md`。未新增 Migration/依赖/审计/Agent 工具；导入 upsert 未改代码。**待负责人隔离环境验收 TEST-UAT-004，验收前 04.b 不计交付、B03 保持部分完成**；未提交推送（v0.9.52）。
- 2026-10-07：按负责人同意的 07.b M2 Review 建议同步状态：技术方向有条件通过；将快照/asOf 事件边界与禁止无界暂停 ID 物化写入实现约束；负责人确认可复现负载配置、精确查询形状及 SQL/EXPLAIN 证据仍是编码前门槛；k6 P95≤1 秒移至授权实施后的 M5。同步标明 07.b 契约/Spec Review、B04 正式 Review、Phase 1 负责人验收未完成，仍未 Coding Ready/授权编码（v0.9.53）。
- 2026-10-07：负责人代码核查退回 04.b 交付：①no-op 成功响应回传滞后 version（主代码已修复并双向断言）；②并发机制测试未设 RLS 上下文，0 行可能是 RLS 拒绝假阳性（重写为事务内 set_config + 双连接确定性验证，READ COMMITTED 与应用一致）；③缺 last-edit 跨 Tenant 负向断言（补 2031 哨兵测试）；④文档残留"待复审/待确认"过期措辞（已改带日期历史记录）。新建 `PropertyLedgerApplicationServiceTest` 4 项。修正后定向 35/35、**Java 全量 902/902 BUILD SUCCESS**（897 基线 + 新增 5）；前端未改动沿用首轮 Web 记录。隔离环境验收仍待负责人，未提交推送（v0.9.53）。
- 2026-10-07：负责人复核修正 04.b 隔离环境验证口径——首轮把停库后客户端等待超时计为通过不成立（无 HTTP 响应 ≠ 服务端失败响应，且页面挂起时不进不可用态）；补充专项验证：停库约 60 秒后服务端返回真实 HTTP 500（失败响应存在），但错误体为 Tomcat 默认 HTML 非 Problem Details JSON，属全局异常处理对基础设施异常的覆盖缺口（影响所有 API，已登记 API 韧性父任务 `tasks/P016-API-RES-api-resilience.md` 与两个 Child Spec，调查/修复待负责人决策）；前端 `getCommunityLastEdit()` 无请求超时（挂起期间停留 loading），登记待决策。2026-10-07 负责人浏览器手动确认页面通过——TEST-UAT-004 完整通过，04.b 已完成并计交付。两项全局缺口（基础设施异常错误体格式、前端请求无统一超时）另行登记待决策；B03 剩余 05.b/18/19.b Deferred、不计交付，批次整体关闭待负责人决策。
- 2026-10-07：同步 07.b 契约/Spec Review 已通过状态，更新 Phase 2、Batch 状态与当前 Blocking；保留编码前查询/负载/SQL-EXPLAIN/事务-RLS、B04 正式 Review、Phase 1 负责人验收与 Coding Readiness 门槛。B03 完成状态保持原记录（v0.9.55）。
- 2026-10-07：更正 07.b 负载状态：负责人同意的是无脱敏代表性数据时采用测试用合成数据路径，2,000/20,000 等具体数值尚未获确认；将 cohort 规模、比例分母及 AgentControl scope 数量/重叠列为待决。同步 Active 文档版本引用，07.b 仍 Not Ready（v0.9.56）。
- 2026-10-07：负责人按推荐方案确认 07.b 测试用合成负载具体数值与分母；同步 Roadmap 当前状态，明确跨模块数据库查询所有权仍待决，SQL/EXPLAIN、事务/RLS、B04 正式 Review、Phase 1 验收仍阻塞 Coding Readiness（v0.9.57）。
- 2026-10-07：负责人批准 ADR-021，为 B04 07.b 设定 `customerservice` 专用只读组合 Mapper 例外；System Design §5.2 与编码约定 §2.2 已同步。Roadmap 中 07.b 当前状态与阻塞改为精确 pause/keyword 查询形状、SQL/EXPLAIN、事务/RLS/唯一 `asOf` 证据及其余负责人门槛；不代表 Coding Ready 或授权编码（v0.9.58）。
- 2026-10-07：04.b 隔离环境验收完整通过并计交付后，按负责人指示将两项全局缺口立项为 **P016-API-RES API 韧性**父任务（`tasks/P016-API-RES-api-resilience.md`）：Child 01 基础设施错误响应统一（调查型——先取证异常类型/调用栈/过滤器位置，根因未取证前不定方案；Spring Session JDBC 仅是候选）+ Child 02 前端单请求超时（限 PAGE-ADM-002，`AbortSignal.timeout` 方案，15 秒为设计预期非实测指标，优先级高于全局超时策略）。两个 Child Spec 均为待确认，待 Spec Review 与负责人单独授权编码；未修改任何代码（v0.9.55）。
- 2026-10-07：B03 批次关闭归档（负责人指示）：10.b/10.c/04.b 均已交付并验收；05.b/18/19.b 维持 Deferred、Spec 留根目录；04.b ExecPlan 归档 `docs/plans/completed/`；遗留 API 韧性事项见 `tasks/P016-API-RES-api-resilience.md`。B03 相关工作单独提交入库，B04 并行改动不混入（v0.9.56）。
- 2026-10-07：负责人拍板通过 07.b 三道门槛（B04 正式 Review、Phase 1 负责人验收、完整 Coding Readiness）；编码前查询形状/EXPLAIN/事务/RLS/asOf 证据已取证审查通过（evidence/P016-B04-07b-evidence.md）。07.b Coding Ready=是，待 Phase 2 单独编码授权；其余 Candidate 门槛不变（v0.9.59）。
- 2026-10-07：P016-API-RES 按负责人授权推进：Child 01 在一次性隔离 PostgreSQL 上完成真实 HTTP 取证，确认 JDBC `SessionRepositoryFilter` 在 REQUEST 与 `/error` ERROR dispatch 两次取 session 连接均超时、响应异常出口仍未提交，约 60 秒后 Tomcat 返回 HTML；未实施修复，候选方案与 500/503 状态码待负责人选择。Child 02 限 `PAGE-ADM-002` 的 per-request 15 秒超时已实现，定向 5/5、typecheck/lint/build 通过；负责人视觉/页面验收待办。父任务继续进行中，证据见两份 `evidence/P016-API-RES-*`（v0.9.60）。
- 2026-10-07：负责人授权 07.b Phase 2 编码；M4 实施完成（ADR-021 只读组合 Mapper、统计/列表/详情接线、Web 全量统计卡片）并完成自动验证：Java 全量 910/910、统计定向 8/8、回归 42/42、Web 统计 8/8、check:openapi 与 Client 确定性通过；首轮全量受并行构建干扰后重跑全绿。待 M5 独立实现 Review（含 k6 P95）与 M6 负责人隔离环境验收（v0.9.61）。
- 2026-10-08：P016-API-RES API 韧性父任务关闭归档。Child 01 完成数据库连接故障 503 Problem Details（REQUEST/ERROR Filter + MVC）、OpenAPI 169 operations/Client 同步、隔离 PostgreSQL 真实 HTTP 503 与恢复重试验证；Child 02 的 PAGE-ADM-002 15 秒单请求超时经负责人页面/视觉验收通过。Java 全量 verify 923/923；Web 既有 253/254 失败（OwnerImportResultPage 旧 Token 断言），typecheck/lint/build 通过，详见 CURRENT/evidence；父、子 Spec 移入 tasks/completed（v0.9.65）。
- 2026-10-08：07.b M5 完成：k6 P95 五场景 27.73～43.55ms（17,530 请求全部 200）、真实 HTTP 七场景通过；独立实现 Review 三项必须改与七项建议中 14 项修复（前端 statDate/来源分布、asOf 证据、测试时间炸弹、列表 keyword 下推、枚举 400 等），escapeLike 收敛登记遗留；全量 verify 923/923、Web 265/266（既有旧 Token 断言除外）。待 M6 负责人隔离环境验收（v0.9.63）。
- 2026-10-08：07.b 收口归档：M6 负责人豁免页面视觉验收（P013/P014 先例，真实 HTTP 七场景与全量自动化替代，豁免如实记录）；ExecPlan/Child Spec 移入 completed/；遗留 escapeLike 收敛技术债与新增 UI 渲染核验（可重开）。B04 其余 Candidate 门槛不变（v0.9.64）。
- 2026-10-08：传播11.b负责人B01～B03批准设计：Phase3搜索优先，category精确输入/本页建议，共谓词/稳定分页/只读REPEATABLE_READ/安全错误；热门operation等Deferred，搜索未实施、Coding Ready未批准（v0.9.66）。
- 2026-10-08：11.b 独立Review与M0技术收口完成（查询取证/错误日志方案/负载基准冻结，evidence/P016-B04-11b-m0-technical-evidence.md）；负责人M0技术Review PASS、Coding Readiness READY并正式授权Java/Vue编码（限搜索切片），Phase 3 按M1～M5串行实施中（v0.9.67）。
- 2026-10-09：23.b D30/D31 经负责人批准并传播：幂等历史结果重放授权顺序与人工接管初始化控制事实；Child Spec 修订 v0.2.0（writer 9 项清单、物理键/指纹/claim/重放、FOR SHARE 锁序、消费者 8 项核对、并发矩阵 C1～C12），六维 Review 重跑通过，独立 Draft ExecPlan 建立；剩余独立 Review 与实施期并发实测（v0.9.68）。

- 2026-10-09：23.b独立Review Changes Required后的定向修订，不推翻D30/D31，不改其他Phase；初始化消费与清理SLA方案仍待负责人再次审核，Coding Ready=Not Ready/未授权编码（v0.9.69）。
- 2026-10-09：23.b 二轮独立 Review"设计方案附文档同步条件通过"：D32～D36 五项确认批准并传播（四字段初态、小程序文案、清理方案/5 分钟边界、91 字符/隔离/C9）；Child v0.4.0/Review v0.4.0/ExecPlan v0.3.0，FR-CS-014 转 Ready、BLK-TM-B04-004 关闭；Design Ready=是、Coding Ready=是、实施授权=无（v0.9.70）。
- 2026-10-09：负责人正式授权 P016-B04 Phase 4 仅限 23.b 实施，依据 Child/Review v0.4.0、ExecPlan v0.3.0、B04-D07/D08/D20/D30～D36；M1、M2 均已完成。M2 完成 OpenAPI 检查与 Client 确定性生成，落地 identity/property 资格持锁端口、91 字符幂等与 24 小时重放、原子事务创建/审计/envelope 清理，定向 Testcontainers PostgreSQL 与 codec 测试通过；`check:client` 因预期的未提交契约生成差异退出 1，详见实现证据 manifest。M3 已完成：Web/小程序定向测试 8/8，真实 PostgreSQL 18.4 65/65，C1～C12/I1～I5/R1～R6 已验证；R5 使用加速测试调度，默认 60 秒调度墙钟 SLA、双域 RLS、真实 HTTP、全量门禁与独立 Review 留 M4。未新增 Migration，未实施 21.b/23.c（v0.9.74）。

- 2026-10-09：23.b M3 完成并登记真实 PostgreSQL/前端定向证据：前端测试 8/8，PostgreSQL 18.4 五类客服套件 65/65，C1～C12/I1～I5/R1～R6 通过；M4 默认调度墙钟 SLA、双域 RLS、真实 HTTP、全量门禁与独立 Review 待执行；不提前实施 21.b/23.c（v0.9.74）。
- 2026-10-10：23.b M4/M5 收口——M4 全量门禁（Java 981/981、Web 287/287、Python 130/130、小程序 38 通过、Playwright 5/5、verify:security PASS）、隔离真实 HTTP/RLS、默认 60 秒调度墙钟 SLA 通过；独立代码 Review 复核 V1 单社区清理边界与 Mapper 修复结论 PASS；M5 负责人功能/视觉验收 PASS；23.b 实施与验收完成，按负责人授权执行最终 Git 交付（Commit/Push/PR，不 Merge、不归档），21.b/23.c 门槛与状态不变（v0.9.75）。
- 2026-10-10：23.b 归档——PR #56 合入 main（merge `3932957`、功能提交 `cdc0501`），ExecPlan 移至 docs/plans/completed/（Archived v1.0.0）并登记 M4/M5 PASS、复盘与剩余风险；CURRENT/00-index/CHANGELOG 同步；21.b/23.c 授权状态不变（v0.9.76）。

- 2026-10-11：新增 B04-D37 演示范围决定，21.b 不集成恶意软件扫描，仅 ROLE-001 可信文件，公开生产上传另行安全评审；同步子进程解析、持久凭据及清理模型为建议，待参数/契约/依赖/数据模型 Review 与 Coding Readiness。未授权业务实施或 23.c。（v0.9.77，补记）
- 2026-10-11：21.b 实施前收口——最小 PoC（隔离 `temp/poc-21b/`，17 用例两轮一致）验证解析限制/强杀/堆上限/ZIP 双限/崩溃残留并实测同步性能；冻结解析栈（PDFBox 3.0.8 + commons-logging 1.3.5 + POI 5.4.0）、子进程参数、两张表持久模型与事务边界（System Design §11.3 v1.1.30）、OpenAPI v1.1.43 上传契约；Domain Model v1.1.20 新增 ENTITY-KB-003、Quality v1.4.47 与 Traceability 同步、Child Spec 更新、ExecPlan 建立（docs/plans/completed/P016-B04-21b-knowledge-document-import.md）。Design Ready=是（待负责人确认）、Coding Ready=否（待实施授权，独立实现 Review 归 M4）；未实施编码/Migration/依赖（v0.9.78）。
- 2026-10-12：21.b M0～M5 PASS，负责人完成隔离环境功能/视觉验收；公开生产上传仍需单独安全评审；本地 Commit 获授权执行，Push/PR/Merge 未执行。（v0.9.79）
- 2026-10-12：澄清低风险/常规子项的 Batch Review、Active 文档、Coding Readiness 与实施授权边界，保持既有 Candidate 顺序、波次和高风险门禁（v0.9.80）。

- 2026-10-12：23.c D1～D5设计确认/定向修订/Active传播和现有Phase6最小执行计划准备；Design Ready=是、Coding Ready待独立复审，未授权编码。

- 2026-10-12：23.c M4安全门禁补验通过：本机临时目录使用 osv-scanner 2.5.0、Gitleaks 8.30.1 运行正式 `npm run verify:security`，OSV 无未豁免发现，Gitleaks 检查478个提交/约14.21 MB且无泄漏；M4本地验证完成，M5负责人验收及后续PR CI/合并门禁待完成，未提交/推送/合并（v0.9.84）。

- 2026-10-12：23.c M5负责人确认功能/视觉验收通过，人工派单详情闭环一并完成；Child Spec归档至tasks/completed。PR #60经Review与CI后已合并main（merge `c44994f`），Phase 6 本项完成；B04整体状态另行决定（v0.9.86）。


## B05 Phase 2 — 14.b 执行记录（2026-10-13）

- 用户明确授权仅 14.b 实施、验证及必要独立代码 Review；不含 Commit/Push/PR/Merge、14.d/15.b 或 B02/B04 收口资料修改。独立 worktree 基于远端 main c44994f，分支 codex/p016-b05-14b-billing-trend。
- 交付文档以主工作区最新 CURRENT/Roadmap 结构为基线，B02/B04 收口状态与 Phase 1 证据保留；CURRENT 引用的 2026-10-12 快照及 Review 目录说明已原样复制到分支并核对 SHA-256。B02、B04 Roadmap 段与主工作区逐节一致；原主工作区 38 条未提交变更未修改。
- Phase 1：2026-10-13 15:17:55 的真实 PostgreSQL Java 99/99、此前 Web 53/53。执行工作区 HEAD 27e51cf 与 main c44994f 的业务源码/Client 完全一致，原工作区这些路径无未提交差异；日志未附独立源码哈希，版本适用性通过当前 Git 差异核实，复用基线，不重复 Phase 1。
- 负责人本轮确认：上海自然月、默认最近六个月、可选范围最多十二个月，空月补零；按 paidAt/method 分组，原始登记金额及扣除冲销/更正的当前净额并列；收缴率独立汇总，退款/押金不进 V1。
- 实施：复用 Billing DTO/Service/Repository，新增有界 getBillTrend 聚合，无 Migration、新依赖或写权限变更；单只读 REPEATABLE READ、可信双域/RLS、先合计调整再聚合 Payment，避免多分配倍增。页面独立月份过滤，不随账单列表过滤。
- 实施与自动验证已完成：JDK 17/真实 PostgreSQL 18.4 的账务模块 73/73（0 failure/error/skip）、Web 全量 336/336、定向 55/55、typecheck/lint/build、OpenAPI 与 Client 两次生成一致、diff check 均通过。负责人明确授权独立子 Agent `/root/review_14b` 只读代码审查，结论 PASS，无实现阻断项；非阻断的 asOf 后调整覆盖建议已补强，差量复核 PASS、受影响 PostgreSQL 测试类 11/11 通过（不与原 73 项重复相加）。负责人于 2026-10-13 确认隔离环境功能/视觉验收通过，无待修复项。历史失败与恢复、实际命令及审查限制详见 docs/reviews/P016-B05-14b/implementation-review.md。14.d/15.b 未授权、未实施。
- 2026-10-13：PR #61 合并至 main（merge `7bcc36a`）；GitHub CI 的 `npm run verify` 与 `verify:security` 均 SUCCESS，B05 Phase 2 的 14.b 完成。14.d/15.b 未授权、未实施。
