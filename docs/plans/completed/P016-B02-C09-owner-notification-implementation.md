---
title: P016-B02-C09 业主站内公告批次实施
status: Archived
version: 0.3.0
owner: 项目负责人
last_updated: 2026-10-03
source_of_truth_for:
  - C09 实施顺序与验证状态
related_documents:
  - docs/plans/completed/P016-admin-api-implementation-roadmap.md
  - tasks/completed/P016-B02-C09-batch-owner-notification.md
  - docs/CURRENT.md
---

# P016-B02-C09 业主站内公告批次实施

## 目标与结果

ROLE-001 可预览、确认并查询物业服务站内公告批次；ROLE-005 只能读取本人已入箱公告。实现范围、失败语义和验收以已获负责人 Review 的 C09 Child Spec、FR-OPS-008、BR-030/031、AC-042 和 TEST-OPS-004 为准。编码、自动验证及负责人于 2026-10-03 完成的功能/视觉验收已通过，C09 Phase 5 关闭；B02 继续打开。

## 当前工作区与权威事实

2026-10-03 开始时分支为 `codex/admin-api-implementation`，已有 10 份 C09 文档/OpenAPI 未提交改动，均为上一轮设计工作，不覆盖。已有最大整数 Migration 为 V27，V28 为本计划预留。OpenAPI v1.1.23 包含四个 C09 operation。Active PRD、Product Design、Domain Model、System Design、Quality 和 Traceability 已建立对应事实。用户明确回复“review通过，直接执行”。

## 范围、文件与边界

按 Child Spec 的文件清单实施 V28、operations/identity.api/property.api/workflow/SecurityConfig、生成 Client、管理端/业主端页面及测试。只做 Web 站内服务公告；不接短信、微信、Agent、Conversation 或催缴，不添加生产依赖，不更改已有 Migration。具体新增类以仓库现状命名，模块跨界仅经公开 api。

## 里程碑与进度

- [x] 2026-10-03：负责人通过完整 Child Spec Review 并授权执行；已核对 Active 文档、追踪、P016 Phase 门槛、无 Agent 工具和 V28 空闲。
- [x] 2026-10-03：V28 表/约束/RLS 已建立；`MigrationTest` 12/12，空库和增量迁移至 V28 通过。
- [x] 生成 Client、Java 业务/Worker/API/权限实现与定向测试；预览只读、ROLE-002 拒绝、创建幂等重放和受理审计均经 PostgreSQL/RLS 登录态集成验证。
- [x] 管理端与业主端页面接线及状态用例完成；Web typecheck/lint/build 与 C09 专项 4/4 通过。
- [x] Java 全量 `clean verify` 786/786；V28 Migration、Modulith、Worker 终态恢复和 OwnerPortal 登录态回归均包含在内；OpenAPI 校验和 Client 确定性检查通过。
- [x] 2026-10-03：负责人确认功能与视觉验收通过；C09 专项 Web 4/4 通过。全量 Web 仍为 200/201，唯一失败是未修改的 OwnerImportResultPage 旧 Token 断言，详见 evidence。

## 编码门禁

Ready：Active PRD/流程/状态/权限/API/验收/测试/追踪均齐全；C09 Child Spec 负责人 Review 通过；P016 Phase 4 已验收关闭；本计划已建立；无未解决 Blocking。取消本期不提供，受阻后另批恢复。真实试点隐私流程属于上线门槛，不阻止当前演示阶段编码。

## 验证与人工验收

运行 Migration/Modulith/公告集成/Worker 恢复和角色隔离测试，生成 Client 确定性检查、Web 测试及静态门禁，再运行仓库统一 `npm run verify`。人工从 ROLE-001 预览与确认，到 Worker 入箱、ROLE-005 本人查看及管理员结果页，检查 403/409/429、部分失败和受阻。记录通过与未通过项目，不以自动门禁代替负责人验收。

## 风险、恢复与决策

高风险为并发重复受理、租约重领重复入箱、审计失败导致假终态及敏感正文外泄；数据库唯一约束、单项幂等和终态事务作最终保护。遇现有实现与 Active 文档冲突，仅停止对应子项并记录。新增 Migration 只向前修正，不改旧脚本。负责人于 2026-10-03 通过完整 C09 Spec Review 并授权直接执行。

## 发现与结果

2026-10-03：首次 `ModulithStructureTest` 发现 `identity → operations → identity` 及 `identity → operations → property → identity` 模块环。负责人确认后，将账号/受众只读端口迁至 `operations.api`，由 identity/property 各自实现，并同步 System Design §10.6 v1.1.14 与 Child Spec；复测结构测试通过。之后完成功能、生成 Client、管理端/业主端接线与行为覆盖。Java 全量 `clean verify` 786/786、0 failure/error/skip，BUILD SUCCESS。Web 全量测试为 200/201：C09 专项 4/4 通过，唯一失败是既有 `visual-design-system.spec.ts` 对导入结果页旧 Token 的断言，与 C09 变更无关；负责人负责浏览器功能/视觉验收。

自动验证和编码实施已完成；负责人于 2026-10-03 确认功能/视觉验收通过。C09 Phase 5 关闭，B02 继续打开，下一项按 P016 顺序转入 Phase 6 C10 审计导出 Spec 解阻。
