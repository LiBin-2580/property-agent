---
title: M9 演示环境与 Agent 可观察性改进计划
status: Active
version: 1.0.7
owner: 纵向业务负责人
reviewers:
  - 项目负责人
last_updated: 2026-09-19
source_of_truth_for:
  - IMP-003 至 IMP-006 的实施范围
  - IMP-007 Agent 终态最终刷新修复
  - 演示环境重置安全性
  - 维修 Agent 决策展示
  - Agent 控制选择器与对话状态说明
related_documents:
  - docs/improvements.md
  - docs/03-product-design.md
  - docs/06-api-contract.yaml
  - docs/08-quality-spec.md
  - docs/traceability-matrix.md
  - docs/CURRENT.md
---

# M9 演示环境与 Agent 可观察性改进计划

## 1 目标与最终结果

交付可安全重复执行的本地演示环境重置脚本；在管理端工单详情展示维修 Agent 的分类、置信度、风险原因、推荐人员和推荐理由；将 Agent 暂停范围由 UUID 手输改为按权限加载的对象选择；为对话业务状态增加可理解的说明。同步校准 IMP-001/002 已完成状态，并把 IMP-006 明确为后续产品增强，不在本轮扩大 Agent 自动执行范围。

## 2 当前工作区状态

- 分支：`feat/m9-capacity-performance-delivery`，基线 `b29ec70`。
- M8/P010 已经由 PR #40 合入 `main`。
- `scripts/reset-demo.sh` 会直接破坏性清库，但缺少显式确认、事务失败即停、完整表清理、Agent Runtime 启停与 Windows 入口。
- WorkOrder 领域对象已有维修 Agent 决策字段，但 `WorkOrderDetailResponse` 与管理端详情未暴露。

## 3 工作范围

### 包含

1. 修复 `seed-demo.sql` 与重置入口，增加事务、显式确认、完整运行单元与就绪检查；提供 PowerShell 和 Bash 入口。
2. 扩展 `WorkOrderDetailResponse` 只读字段并更新 OpenAPI、生成 Client、Java 映射、管理端决策卡片和回归测试。
3. Agent 控制暂停弹窗按 scopeType 和当前角色加载选择项，不再手输 UUID。
4. 对话列表增加业务状态说明，并补 `PAUSED` 防御性映射。
5. 更新 `docs/improvements.md`：IMP-001/002 标记已完成；IMP-003/004/005 随实现更新；IMP-006 改为后续增强并保留既有 L1/L2/L3 边界。
6. 更新 Product Design、API Contract、Quality Spec、Traceability、CURRENT 与 CHANGELOG。

### 不包含

- 不实现 IMP-006 提议的 12 项新追缴能力。
- 不改变恢复催缴和催缴函的 L2 审批规则。
- 不新增 Migration，不改变工单状态机或 Agent 工具风险等级。
- 不在自动化测试中执行破坏性演示清库。

## 4 关键约束和权威事实来源

- `docs/02-v1-prd.md`：恢复催缴必须由 ROLE-003 进行 L2 审批，不能自动恢复。
- `docs/03-product-design.md`：PAGE-WO-002、PAGE-AGT-002、PAGE-CS-001 的页面与角色边界。
- `docs/04-domain-model.md`：WorkOrder 已包含 Agent 分类与推荐字段。
- `docs/06-api-contract.yaml`：WorkOrderDetailResponse 为详情只读契约。
- `docs/07-ai-agent-spec.md`：三类 Agent、L1/L2/L3 和工具边界不变。
- `docs/08-quality-spec.md`：契约、权限、状态与 UI 回归门禁。

## 5 受影响文件

- `scripts/reset-demo.sh`、`scripts/reset-demo.ps1`、`scripts/seed-demo.sql`
- `apps/server/.../workorder/dto/WorkOrderDtos.java`
- `apps/server/.../workorder/application/WorkOrderApplicationService.java`
- `apps/server/src/test/.../workorder/WorkOrderIntegrationTest.java`
- `docs/06-api-contract.yaml`、`packages/api-client/src/generated/*`
- `apps/web/src/admin/workorders/WorkOrderDetailPage.vue`
- `apps/web/src/admin/agent/AgentControlPage.vue`
- `apps/web/src/admin/customerservice/ConversationListPage.vue`
- `apps/web/src/__tests__/*`
- 相关 Active 文档、`docs/improvements.md`、`docs/CURRENT.md`、`CHANGELOG.md`

## 6 里程碑与实施顺序

1. 演示重置安全：先补失败静态测试，再修 SQL/Bash 并增加 PowerShell 入口。
2. 维修 Agent 决策：先补 Java 详情响应失败测试，更新契约与实现，再补前端决策卡片测试。
3. 演示体验：实现 Agent scope 动态选择与对话状态说明，并补前端测试。
4. 文档收口：校准 IMP 状态，明确 IMP-006 仅为后续增强，传播 CURRENT/CHANGELOG/追踪矩阵。
5. 验证：目标测试 → OpenAPI/Client → Web typecheck/lint/build/test → Java 目标测试 → 完整统一门禁。

## 7 编码就绪门禁

编码就绪：Ready。

已确认：角色、对象范围、状态机、风险等级、只读字段来源、API 入口和测试责任均有 Active 文档；本轮无 Migration、无新 Agent 写操作、无新权限。

Blocking：无。

Assumption：Agent scope 的三个 UUID 使用已冻结 `AgentScopeConstants`；对象下拉只加载当前角色本来就能读取的列表接口，加载失败时不退回任意 UUID 输入。

## 8 变更传播规则

- 页面交互先更新 Product Design。
- 维修决策字段先更新 OpenAPI，再生成 Client 并修改实现。
- 测试责任更新 Quality Spec 与 Traceability。
- 实施状态更新 improvements、CURRENT、CHANGELOG 与本计划。

## 9 验证与人工验收

- 演示脚本：静态测试验证显式确认、单事务、`ON_ERROR_STOP`、完整表清理、Agent Runtime 就绪和 PowerShell 入口；人工仅在演示库执行一次。
- 工单详情：分类后 GET 详情可见全部决策字段；未分类字段为 null；业主端不新增内部字段。
- Agent 控制：ROLE-001 可选择三类 Agent、业主、对话和催缴任务；ROLE-002 仅对话；ROLE-003 仅催缴；不再出现可编辑 UUID 输入。
- 对话状态：页面可查看四种业务状态的含义和新消息回到 OPEN 的规则。
- 完整门禁以仓库根 `npm run verify` 为准。

## 10 风险与恢复方式

- 重置脚本为破坏性操作，必须显式确认并固定数据库名/容器名；失败以单事务回滚。
- API 字段为只读可选字段，回滚时可同时还原 OpenAPI、DTO、Assembler 和前端卡片。
- UI 下拉依赖列表接口；加载失败保持按钮不可提交并显示错误，不开放手输旁路。

## 11 进度

- [x] 2026-09-19：完成代码与文档审计，确认 IMP-003/004/005，识别 IMP-001/002 状态过期与 IMP-006 范围冲突。
- [x] 演示重置脚本、双平台入口与静态回归测试。
- [x] 维修 Agent 决策详情契约、实现、页面与测试代码。
- [x] Agent scope 选择器、对话状态说明与前端回归。
- [x] IMP-001/002/003/004/006 状态与 Active 文档传播。
- [x] Docker 环境补证：破坏性重置实跑、新增 Java Testcontainers 用例与三服务健康检查。
- [x] 首轮独立 Review 三项问题修复：执行路径事实化、对象分页/搜索、行为测试。
- [x] 后续 Review 边界修复：最新决策顺序、拒单重决策、业主时间线脱敏。
- [x] 最终独立 Review Approved，Blocking/P1/P2 为零。
- [x] 管理端决策卡片截图归档：`evidence/P011-M9-agent-decision-card-20260919.png`。
- [x] IMP-007：终态前最终加载、失败/异常重试与四类定时器行为回归。
- [x] IMP-007 最终独立 Review Approved，Blocking/P1/P2 为零。

## 12 发现与意外

- IMP-005 不是单纯前端缺失：领域字段没有进入 WorkOrderDetailResponse，需要跨 OpenAPI、Java 和 Web 修复。
- IMP-006 中“自动恢复催缴”违反 Active PRD 的 L2 财务审批规则，不能作为 Bug 修复直接实现。
- 旧 `docs/improvements.md` 中 IMP-001/002 勾选状态与 M8 已合入代码不一致。

## 13 决策日志

- 2026-09-19：IMP-006 仅保留为后续增强；本轮只改善现有能力的可观察性，不扩大自动执行权限。
- 2026-09-19：维修 Agent 决策数据只在内部工单详情暴露，不扩展业主端 DTO。

## 14 结果与复盘

实现结果：Web 增至 21 个测试文件、119 项测试，IMP-007 新增 4 项定时器回归；typecheck、ESLint（0 error）和生产构建通过。OpenAPI v1.1.8 有效，生成 Client 前后哈希稳定并包含新增字段；PowerShell 重置入口通过语法解析，Bash 通过 `bash -n`，脚本行为回归 6/6；Python Ruff、mypy、pytest 130/130 通过。Docker 启动后的 Java 全量首轮共 732 项：其余 731 项通过，新增用例因测试夹具直接传 `Instant` 导致 JDBC 无法推断类型；改用 `Timestamp` 后目标用例通过。连续 Review 后，Agent L2 请求写入 `APPROVAL_REQUESTED`，页面按最新分类/审批/派单/拒单事实展示，业主时间线完成内部决策脱敏；暂停对象改为分页/远程搜索并增加第 101 条回归。受影响 AgentToolE2E/WorkOrder 两类 Java 集成测试 56/56、新增维修/治理 Web 行为测试 7/7 通过。IMP-007 将公共轮询改为先加载后停，并在最终刷新失败/异常时继续重试；最终独立 Review 未发现 Blocking/P1/P2。演示重置脚本完整退出：10 个业主、20 张账单、5 个工单，Agent/Audit 状态归零，种子维修决策置信度 0.9300，Java/Runtime/Web 健康为 `UP/ok/200`。管理端决策卡片截图已归档至 `evidence/P011-M9-agent-decision-card-20260919.png`。

复盘：Git worktree 会向父目录解析 `node_modules`，若不在当前 worktree 建立 `@property-agent/api-client` 链接，类型检查会误读主工作区旧生成文件；本轮已用当前工作树链接完成验证，该链接仅为本地忽略文件，不进入提交。

## 15 修订记录

- 2026-09-19：创建 Active v1.0.0，冻结五项实施顺序与边界。
- 2026-09-19：v1.0.1 完成实现、前端/OpenAPI/Java 编译门禁和文档传播；Docker 实跑补证 Pending。
- 2026-09-19：v1.0.2 完成 Docker 实跑、维修决策 DTO 隔离集成验证；修复 Vite 仅监听 IPv6 localhost 时 Web 探针误判超时，人工截图与独立 Review Pending。
- 2026-09-19：v1.0.3 修复首轮 Review 的三项问题；L2 决策时间线、对象第 101 条分页与前端行为回归通过，进入第二轮 Review。
- 2026-09-19：v1.0.4 继续修复历史决策顺序、拒单状态和业主时间线泄露；最终独立 Review Approved，自动门禁无新增 Blocking/P1/P2。
- 2026-09-19：v1.0.5 归档管理端 Agent 决策卡片截图，P011 代码、自动验证、环境补证、Review 与人工证据全部完成。
- 2026-09-19：v1.0.6 修复 IMP-007 Agent 终态轮询漏拉回复，并补失败/异常重试与独立 Review。
- 2026-09-19：v1.0.7 完成 IMP-007 全量 Web 门禁与最终独立 Review，结论 Approved。
