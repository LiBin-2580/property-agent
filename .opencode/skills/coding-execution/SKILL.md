---
name: coding-execution
description: 在用户授权范围内实施代码任务或 ExecPlan，复用已有依据，按 Level A/B/C 选择必要流程和验证；不自动建 Spec、重复审批或提交。
---

# 编码执行兼容入口

用于当前工具发现已授权编码任务的执行 Skill。执行前必须完整读取 [唯一规则源](../../../.agents/skills/coding-execution/SKILL.md)，按该文件工作；本入口不包含另一套开发流程。

规则源路径以本入口所在目录解析。后续 references 相对路径以 `.agents/skills/coding-execution/` 为基准；无法读取规则源时停止对应执行并报告缺失路径，请负责人恢复入口，不自行套用旧规则或猜测流程。
