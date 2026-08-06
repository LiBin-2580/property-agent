---
title: 项目文档地图
status: Active
version: 0.7.0
owner: 李彬
reviewers:
  - 曾旭辉
last_updated: 2026-08-06
last_reviewed: 2026-08-05
source_of_truth_for:
  - 文档清单
  - 文档状态
  - 文档负责人
  - 文档权威范围和阅读顺序
related_documents:
  - AGENTS.md
  - docs/CURRENT.md
---

# 项目文档地图

## 状态说明

- `Draft`：正在编写，不能驱动核心实现。
- `Review`：等待共同确认，不能作为最终事实。
- `Active`：已经确认，可以驱动实现。
- `Superseded`：已被其他文档替代。
- `Archived`：仅保留历史。
- `Not Created`：计划内文档尚未创建。

## 项目入口与治理

| 文档 | 作用 | 状态 | 负责人 |
|---|---|---|---|
| `AGENTS.md` | Codex 工作规则、任务路由和完成门禁 | Active | 李彬 |
| `README.md` | 项目说明、安装、运行和文档入口 | Active | 李彬 |
| `CONTRIBUTING.md` | 双人协作、分支、PR 和 Review 规则 | Active | 李彬 |
| `.env.example` | 环境变量契约 | Active | 李彬 |
| `CHANGELOG.md` | 已交付用户可见变化 | Active | 李彬 |
| `docs/PLANS.md` | ExecPlan 创建和维护规范 | Active | 李彬 |
| `docs/CURRENT.md` | 当前里程碑、任务、阻塞和下一步 | Active | 当前任务负责人 |

## 稳定产品与工程文档

| 文档 | 权威范围 | 状态 | 负责人 |
|---|---|---|---|
| `docs/01-project-context.md` | 产品定位、用户、问题、长期边界和约束 | Active | 李彬 |
| `docs/02-v1-prd.md` | 完整 V1 范围、需求和产品验收目标 | Review | 李彬 |
| `docs/03-product-design.md` | 页面、流程、交互和页面状态 | Not Created | 李彬 |
| `docs/04-domain-model.md` | 实体、状态机和业务不变量 | Not Created | 李彬 |
| `docs/05-system-design.md` | 架构、模块、依赖和工程约束 | Not Created | 李彬 |
| `docs/06-api-contract.yaml` | HTTP API 字段和协议 | Not Created | 李彬 |
| `docs/07-ai-agent-spec.md` | Agent 行为、工具权限、降级和评测 | Not Created | 李彬 |
| `docs/08-quality-spec.md` | 测试、质量门禁和验收方法 | Not Created | 李彬 |
| `docs/09-delivery-plan.md` | 完整 V1 里程碑和交付顺序 | Not Created | 李彬 |
| `docs/traceability-matrix.md` | 需求到设计、API、验收和测试的映射 | Not Created | 李彬 |

## 过程文档

| 路径 | 作用 | 使用规则 |
|---|---|---|
| `docs/features/` | 新增或调整功能的 Feature Spec | 排期后、实现前创建 |
| `docs/plans/active/` | 当前复杂任务 ExecPlan | 按 `docs/PLANS.md` 维护 |
| `docs/plans/completed/` | 已完成 ExecPlan | 完成验收后归档 |
| `docs/decisions/` | 重大产品和技术决策 | 决策确定时立即创建 |

## 当前活跃计划

- `docs/plans/active/P001-full-project-documentation-system.md`

## 当前关键决策

- `docs/decisions/ADR-001-multitenant-foundation.md`：采用多租户逻辑底座，V1 单 Tenant 单小区；物理数据库隔离方式延后到 System Design 确认。
- `docs/decisions/ADR-002-agent-risk-levels.md`：采用 L1 自动执行、L2 人工审批、L3 人工处理的 Agent 风险分级；具体动作等级延后到正式业务与 Agent 设计共同确认。

## 基础阅读顺序

1. `AGENTS.md`
2. `docs/CURRENT.md`
3. 检查 Git 状态
4. 涉及文档状态、权威范围或陌生任务时读取本文件
5. 继续复杂任务、修改计划范围或 `docs/CURRENT.md` 明确要求时读取活跃 ExecPlan
6. 按任务类型读取相关 Active 文档
