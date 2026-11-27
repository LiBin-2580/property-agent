# Triage 状态标签映射

工程类 Skill 统一使用以下 5 个标准状态角色；本表将其映射到本仓库本地任务票 `Status:` 字段使用的实际取值。

| Skill 标准角色 | 本仓库实际取值 | 含义 |
| --- | --- | --- |
| `needs-triage` | `needs-triage` | 待负责人/维护者评估与分诊 |
| `needs-info` | `needs-info` | 信息不足，等待补充澄清 |
| `ready-for-agent` | `ready-for-agent` | 规格明确，可供 Agent 直接实施 |
| `ready-for-human` | `ready-for-human` | 需人工亲自处理或决策 |
| `wontfix` | `wontfix` | 明确不做，不再推进 |

当 Skill 要求应用某个状态角色（例如标为“Agent 就绪”）时，使用上表“本仓库实际取值”列的精确字符串。后续如需调整词汇，直接编辑本文件即可。
