---
name: product-doc-driven-design
description: 需求、流程、业务规则、API、Agent 边界、验收或追踪事实缺失、冲突或变化时使用；只传播实际受影响的唯一事实来源，不机械全链更新。
---

# Claude Code 适配入口

本文件只负责让 Claude Code 发现项目级 Skill，不复制其规则。

执行任何相关任务前：

1. 完整读取 `../../../.agents/skills/product-doc-driven-design/SKILL.md`，并将其作为唯一 Skill 定义。
2. 相对路径以 `../../../.agents/skills/product-doc-driven-design/` 为基准解析。
3. 按原 Skill 要求读取相关引用文件并执行工作流，不得凭本适配文件补全项目事实。

无法读取规则源时停止对应执行并报告缺失路径，不使用旧副本替代。
