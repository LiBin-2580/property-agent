---
title: 当前项目状态
status: Active
version: 1.131.223
owner: 李彬
reviewers:
  - 曾旭辉
last_updated: 2026-11-24
last_reviewed: 2026-10-04
source_of_truth_for:
  - 当前焦点、阻塞和下一步
  - 活跃任务入口
related_documents:
  - docs/00-index.md
  - docs/plans/completed/P016-admin-api-implementation-roadmap.md
  - docs/plans/completed/P012-trusted-ai-visual-system-migration.md
  - docs/plans/completed/P013-owner-repair-miniapp.md
---

# 当前项目状态

本文件只维护当前焦点、未关闭事项和任务入口。Candidate、阶段验收、授权和验证细节维护在对应计划；2026-10-12 整理前快照已于 2026-11-19 删除，历史日志经 Git 历史追溯，不在此重复同步。

## 状态速览

- **当前焦点：[P017 统一模型网关](plans/active/P017-unified-model-gateway.md)**。P012/P013/P015/P016 已于 2026-11-19 经负责人确认收口归档，项目文档清洗（索引同步、引用更新、废弃文档与脚本清理、入口文档一致性修正）已完成。最近一次交付为 P016 PR #79 合并至 main（merge `a311a98`，2026-11-18）：B07 `01.a` 看板基线、`17` 简报导出、`01.c` 运营概览按 2026-11-16 确认范围交付。工程门禁见 [B06/B07 工程验证](reviews/P016-B06-B07/verification.md)，远端 CI（run 44262936288）双绿；独立实现审查见 [implementation-review.md](reviews/P016-B06-B07/implementation-review.md)，负责人 2026-11-18 视觉验收通过见 [验收清单](reviews/P016-B06-B07/page-acceptance-checklist.md)。
- **前置交付**：P016 B05 Phase 5 的 `27.c` 人工新建催缴任务已完成 Coding Readiness、Active 文档传播（PRD FR-COL-001 增补与 AC-054、Domain STATE-COL-001、Product Design PAGE-COL-001、OpenAPI、Quality、Traceability）、Migration V32、Java API、Vue 页面、自动化验证、独立 Review（1 Major + 7 Minor 全部处置，差量复审 PASS，Blocking/Major=0）与负责人 2026-10-18 功能/视觉验收（PASS）。合并前 `npm run verify`（Java 1066/1066、Web 51 文件 357/357、小程序 38 通过/4 项既有跳过、Python 130/130、迁移至 V32）、`verify:security` 与 27.c E2E 7/7 通过；PR #70 经远端 CI（统一验证 12m38s、安全扫描 23s）后已合并至 main（merge `29f1955`）。**27.c 已关闭，B05 Phase 5 正式关闭**；Phase 6 已于 2026-11-14 正式关闭（27.d/27.d-S1 经 PR #72 合并），详见上项。证据见 [P016 Roadmap](plans/completed/P016-admin-api-implementation-roadmap.md)、[27.c 实施 Review](reviews/P016-B05-27c/implementation-review.md) 与 [验收清单](reviews/P016-B05-27c/page-acceptance-checklist.md)。上一子项 `27.b` 已通过 PR #69 合并（merge `87d4a33`）；16.c 已合并且 Phase 4 已关闭；15.b 人工沟通摘要由 14.f 的摘要级方案承接。
- **业务进度**：M1～M7 及 P009/P010/P011、P014 已归档；P016 B01～B05 已关闭，B06/B07 已随 PR #79 合入 `main`（`a311a98`）。B05 Phase 7～9 四项经 PR #78 合入 `main`（`0d333a5`），2026-11-16 依据工程验收证据及用户确认按现有模板与调价审批口径收口，见 [统一验收清单](reviews/P016-B05-31-29-16d-14f/page-acceptance-checklist.md)。B02/B04 于 2026-10-13 经核验并按负责人本轮指令收口；Deferred 不计交付，C05 页面功能验收未单独记录的限制保留。
- **B06 已按确认范围随 PR #79 合入 main**。已完成 Runtime 运维概览及阈值告警（`08.b`）、审批筛选与动态（`09.b`）、只读策略及审批规则（`08.d/25.b/26`）、按任务权限查看 Runtime 状态及时间戳（`24.b`）。`08.c` 原 Run 续跑延期，保留既有失败任务重试。Runtime 原始日志及完整快照留至后续范围。见 [P016 Roadmap](plans/completed/P016-admin-api-implementation-roadmap.md#batch-b06--agent-运维与-l2-审批)。
- **P017 模型配置就绪 Phase 1（2026-11-23）**：按 Spec A 仅实施 P0，新增 Runtime `/readyz`（本地预检、零供应商调用）、Java 只读聚合端点和模型设置页只读卡片；Phase 2（catalog purposes/pricing/digest）与 Phase 3 未实施。自动化与未执行项见 [P017 计划](plans/active/P017-unified-model-gateway.md)。负责人手工验收、真实 DeepSeek 调用和完整 `npm run verify` 尚未执行。
- **P017-T05 工作对话运营只读查询（2026-11-24）**：依据 Active [T05 Spec](plans/active/P017-T05-ops-readonly-query-spec.md) v0.2.1 实施完成并收口。新增 `ops.audit.query`（仅 ROLE-001）与 `ops.approval.query`（ROLE-001/003）两个 L1 只读工具，实现 D8 显式角色操作者传递、可见性等价（复用既有查询服务）、白名单裁剪（排除姓名/对象/表单）与原子目录升级（`staff-query-tools-v2`）。独立代码 Review 通过，F-01/F-02/F-03 已关闭，并完成 Modulith 边界治理（声明 `StaffAuditQueryPort` 与 `StaffApprovalQueryPort`）；收紧审批时间窗校验（倒置与超限统一 422，单边自动闭合至 31 天）；扩充固定 Eval（审计/审批各 4 条）与 Golden 等价集成测试。历史与目录边界：历史抽屉读取放行当前 v2 目录与合法 v1 兼容摘要（`2e9a862fa7521a06c9e1fb102c3513c68f6e8bb8966da5a59a2dc79f89961d59`，源自基线 `0c3600c`/`e58eb98`）；未知或构造目录摘要严格排除出列表与轮次（详情返回 404）；模型上下文、追加提问与工具分发强隔离于当前 v2 目录（旧 v1 无法继续提问，403/404 fail-closed）。验证证据：Java 真实隔离库 `FinanceChatIntegrationTest` 全类 54/54 PASS（含未知摘要排除回归、v1 抽屉只读与等价校验）；定向单测 21/21 PASS（Modulith 无架构违规、控制器与目录单测全绿）；Python 全量 700 通过、3 跳过；OpenAPI 与 Client 同步；Playwright 查询循环专项 3/3 通过。隔离 WSL 的 `npm run verify` 与 `npm run verify:security` 均通过（验证树 `17b224e`，Java 1411 项通过）；待负责人确认的实际环境：MAN-01～MAN-06 手工验收待项。
- **当前阻塞与下一步**：见下两节；P012/P013/P015/P016 已于 2026-11-19 经负责人确认收口归档，遗留项延期、不计交付。
- **负责人**：李彬负责产品/架构/最终验收；曾旭辉负责纵向功能及独立 Review。具体任务归属见现有计划。

## 当前阻塞

| 未关闭事项 | 影响与入口 |
|---|---|
| 自然到期样本与人工签字 | 下一次真实到期样本缴清后复验唯一 WORK_ITEM_COMPLETED、PENDING → DONE，补录屏索引与负责人签字；见 [P010 结果](plans/completed/P010-m10-uat-issue-fixes.md) |
| 真实模型质量与M9 | 当前及后续统一使用 DeepSeek，默认 `deepseek-flash`。已有 Flash/Pro 对照记录，历史固定 eval 仍有失败；保留cs-v1，cs-v2候选因意图退化未采用。真实检索、完整持久恢复及图片/容量/恢复演练仍未完成，见[本轮验证](reviews/P013-upgrade-20261105/verification.md) |
| 知识上传公开生产前提 | 21.b 已完成可信演示验收；公开生产上传仍需扫描、安全隔离与目标容量评审，仅约束公开生产范围；见 [21.b](plans/completed/P016-B04-21b-knowledge-document-import.md) |
| P017-T05 实际环境手工验收 | 待负责人在目标环境按 MAN-01～MAN-06 清单验证正向审计/审批查询、敏感域拦截、越权防御、v1抽屉回看与拒绝追问、拒绝模型写操作 |

P012/P013 相关未关闭事项（三端收口范围、正式微信录屏、ADR-017 维护方案采用、PR #73 升级候选）已于 2026-11-19 经负责人确认按延期收口，不计交付，详见各计划头部归档记录；ADR-017 保持 Review。重启须新建任务并重新确认授权。

## 下一步

1. P012/P013/P015/P016 已归档；延期项（三端范围、正式录屏、ADR-017 采用、PR #73 候选、`08.c` 原 Run 续跑、Runtime 原始日志与完整快照等）不计交付，重启须新建任务并重新确认授权。
2. 自然到期样本具备后补人工复验、录屏索引和签字；人工证据完成后安排 M9 容量、性能、eval、恢复演练与交付包。
3. [T04.1 三期实施](plans/active/p017-t041-full-delivery.md)在独立本地工作树交付。合成数据授权与原设计见 [T04.1 Spec](plans/active/P017-T04.1-chat-optimization-spec.md)。逐期验证、独立复核和最终门禁按实施计划记录。
4. 模型配置就绪 Phase 1 待负责人手工验收（模型设置页只读卡片与启动脚本降级提示）；确认后再评估 Phase 2（catalog purposes/pricing/digest）。
5. [P017-T05 运营只读查询](plans/active/P017-T05-ops-readonly-query-spec.md)：本地完整门禁与 Level C 独立代码 Review 已通过，待负责人完成目标环境手工验收（MAN-01～MAN-06）。

## 活跃计划

[P017 统一模型网关](plans/active/P017-unified-model-gateway.md) · [T04 员工查询循环](plans/active/P017-T04-staff-query-loop.md) · [T04.1 三期实施](plans/active/p017-t041-full-delivery.md) · [T05 运营只读查询](plans/active/P017-T05-ops-readonly-query-spec.md)。T03 财务聊天和 T02 选单为继承基线，验证记录见网关计划。基线的同终点派单、制度对照、任务回执、风险评测与三小区滚动已通过本地完整门禁。真人试用与目标环境验收以实际证据为准。

## 接手提示

1. 读取 AGENTS.md、本文件并检查 `git status --short --branch`；保住现有工作区修改。
2. 根据用户目标读取对应归档计划、代码/测试/契约与必要权威章节，复用未变化的 Review、Readiness 和授权；不从历史快照恢复当前任务状态。
3. 要查历史验证、阶段授权或已关闭阻塞时，看相关计划、PR/CI 与 Git 历史（2026-10-12 CURRENT 快照已删除，可从历史提交找回）；Git 状态以实时查询为准。
4. 本地日志、截图和一次性测试产物按 [README 目录约定](../README.md#目录与产物)保存；有长期审查价值的材料按 [Review 目录约定](reviews/README.md)留存。
