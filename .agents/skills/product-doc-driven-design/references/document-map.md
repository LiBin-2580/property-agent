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

## 按需依赖

这张表不是每次变更必须逐份经过的流水线。先定位用户目标和唯一事实来源，再按真实语义依赖读取或修改下游文档；复用未变化的事实。Product Design 与 Domain Model 在行为/状态同时变化时互相校准。只有实际新增或改变的页面操作、状态转换、API、数据结构或 Agent 行为才需要对应传播。

## 变更传播

- Bug 修复且符合原契约：实现与相关测试；无需改产品文档。
- 需求/业务规则变化：更新对应 PRD 或 Domain 唯一来源，并只同步实际改变的页面、接口、存储、Agent、质量验收与测试。
- 状态机变化：更新 Domain Model，并同步受影响的页面入口、API/Agent 操作和状态测试。
- 公开 API 变化：OpenAPI → 生成 Client → 实现 → 相关契约/行为测试；PRD、Domain、Quality、Traceability 仅在各自事实确实改变时更新。
- Migration 变化：新增 Migration 与必要的不变量/存量兼容说明、数据库验证；不重写不相关契约。
- Agent 边界变化：更新受影响的 Agent Spec 与工具/API 权限测试。
- Traceability 仅在需求、验收或测试覆盖映射改变时更新；CURRENT 仅在焦点、阻塞或下一步改变时更新；CHANGELOG 仅记已交付的用户可见变化。
- 重大技术选择按 ADR 维护；只有复杂实施或交接确有需要时再由 ExecPlan 承载。
