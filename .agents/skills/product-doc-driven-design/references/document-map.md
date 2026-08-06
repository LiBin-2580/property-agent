# 文档职责与依赖

## 权威文档

| 事实类型 | 权威来源 |
|---|---|
| 产品背景与长期边界 | `docs/01-project-context.md` |
| 完整 V1 范围和产品验收目标 | `docs/02-v1-prd.md` |
| 页面、用户流程和交互状态 | `docs/03-product-design.md` |
| 实体、状态机和业务不变量 | `docs/04-domain-model.md` |
| 架构、模块和工程约束 | `docs/05-system-design.md` |
| HTTP API 字段和协议 | `docs/06-api-contract.yaml` |
| Agent 行为、工具权限和降级 | `docs/07-ai-agent-spec.md` |
| 测试、质量和验收方法 | `docs/08-quality-spec.md` |
| 交付里程碑和总体顺序 | `docs/09-delivery-plan.md` |
| 需求覆盖情况 | `docs/traceability-matrix.md` |
| 当前项目进度 | `docs/CURRENT.md` |
| 当前复杂任务实施状态 | `docs/plans/active/*.md` |
| 重大决策原因 | `docs/decisions/*.md` |
| 已交付用户变化 | `CHANGELOG.md` |

## 完成依赖

    Project Context
    → V1 PRD
    → Product Design + Domain Model
    → System Design
    → API Contract
    → AI Agent Spec
    → Quality Spec
    → Traceability Matrix
    → Delivery Plan
    → Feature Spec / ExecPlan
    → 代码、测试和 Migration
    → CURRENT / CHANGELOG

Product Design 和 Domain Model 可以并行，但必须互相校准。页面操作必须符合状态机，状态转换必须存在页面、API、后台任务或 Agent 入口。

## 变更传播

- 需求变化：PRD → Product Design / Domain Model → System Design / API / Agent → Quality → Traceability → Plan → Code。
- 状态机变化：Domain Model → Product Design → API → Agent → Tests。
- API 变化：PRD 或 Feature Spec → Domain Model → OpenAPI → 生成类型或 Mock → 实现 → 契约测试。
- 重大技术选择：Decision → System Design → ExecPlan → Code。
