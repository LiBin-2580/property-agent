---
title: B05 14.d 催缴任务筛选专用只读组合查询边界
decision_id: ADR-023
status: Active
date: 2026-10-13
owners:
  - 项目负责人
reviewers:
  - Codex（独立差量代码 Review）
  - 项目负责人
related_documents:
  - docs/05-system-design.md
  - docs/02-v1-prd.md
  - docs/06-api-contract.yaml
  - docs/plans/completed/P016-admin-api-implementation-roadmap.md
---

# ADR-023 B05 14.d 催缴任务筛选专用只读组合查询边界

## 状态

Active。负责人于 2026-10-13 确认方案 1 的 14.d 窄范围只读 SQL 例外。ADR-021 仍仅授权 07.b；本决定独立限定 14.d。

## 问题

14.d 的任务列表需按账单号或房屋编号做字面关键词筛选，并保证筛选后的 `total`、`items` 和稳定分页一致。`collection_task` 只保存账单与房屋 ID；账单号归 `billing.bill`，房屋编号归 `property.property_unit`。现有模块公开查询端口不能将两个关键词谓词下推到任务集合，先分页后过滤会错报总数并漏项，无界 ID 搬运或逐项 N+1 也不适合运营列表。

## 方案

1. **已选：14.d 专用只读 SQL 例外。** `collection` 拥有任务列表查询代码，仅在专用 Repository 中读取 `collection_task`、`bill.no`、`property_unit.name`，不引用其他模块内部 Java 类型、不写来源表。count/page 共用参数化谓词，使用可信 Tenant/Community 显式约束和既有 FORCE RLS；关键词 `%`、`_` 与转义字符按字面处理。两次查询使用同一 DataSource 的只读 `REPEATABLE_READ` 快照。仅覆盖 14.d 的任务列表，不扩展至 15.b 或其他 Candidate，不新增 Migration、索引、View、数据库角色及生产依赖。
2. **备选：模块公开 API 与读模型。** 设计由 `billing`/`property` 发布可下推的查询协议，或增加专门读模型及同步/索引机制；须另评估数据新鲜度、事务快照、RLS、Schema 迁移和分页聚合正确性，实施范围大于本轮 14.d。

## 决定与验证

批准方案 1，并在 System Design §5.2 登记只适用于 14.d 的例外。独立 Review 已检查当前 SQL 的共谓词、只读事务、参数化和双域 RLS。实施验证须证明角色、跨 Tenant/Community 隔离、完整分页与适用的查询计划；负责人页面验收、完整门禁和合并授权仍独立保留。若后续需扩展来源表、候选项、写操作或 Schema，须重新决策。

## 2026-11-14 扩展：28 催缴数据导出（按本 ADR「须重新决策」条款重新登记）

负责人于 2026-11-14 确认 28 规则包（催缴数据导出 CSV：任务 + 关联账单/房屋/业主 + 提醒状态汇总，手机号脱敏），`exportRows` 按同一例外形态扩展只读组合查询面：

- **来源表扩展**：在 `collection_task`、`bill.no` 基础上新增只读 `bill.fee_type/unpaid_amount/due_date`（同一 billing 表内的导出白名单列）与 `owner_account.phone`、`owner_contact.name`（identity/property 表，LEFT JOIN，经任务的 `owner_account_id` 外键可达）。
- **不变的边界**：仅 SELECT；显式绑定可信 Tenant/Community 与既有 FORCE RLS；`REPEATABLE_READ` 只读快照且 `set_config` 与查询同事务；参数化、无新增 Migration/索引/View/数据库角色/生产依赖；不引用其他模块内部 Java 类型。
- **脱敏边界**：`owner_phone` 在行映射内即脱敏（`maskPhone`），未脱敏手机号不进入应用层与审计摘要。
- **决策记录**：技术方案经独立差量 Code Review（2026-11-14，docs/reviews/P016-B05-28/）检查与 C10 导出先例同强度；业务内容由负责人 2026-11-14 规则包批准（FR-COL-015/AC-056）。**本扩展与最终合并以负责人在 [28 验收清单](../reviews/P016-B05-28/page-acceptance-checklist.md) 中对 ADR 扩展的确认收口。**
