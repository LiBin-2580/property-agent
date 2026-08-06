# Claude Code 项目入口

@AGENTS.md

`AGENTS.md` 是本仓库所有 Coding Agent 共用的项目规则。文件中出现的“Codex”同样适用于 Claude Code；本文件只做 Claude Code 适配，不复制业务事实，也不建立第二套权威来源。

## 每次任务的启动顺序

1. 完整遵守已导入的 `AGENTS.md`。
2. 读取 `docs/CURRENT.md`，确认当前里程碑、阻塞和活跃计划。
3. 执行 `git status --short`，识别并保护用户已有修改。
4. 涉及文档状态、权威范围或陌生任务时，读取 `docs/00-index.md`。
5. 按 `AGENTS.md` 的任务路由读取相关 Active 文档；需要继续复杂任务时，再读取 `docs/CURRENT.md` 指向的 ExecPlan。

不要把聊天记录、旧会话摘要或本文件当作项目事实。事实冲突时，以 `AGENTS.md` 指定的权威来源和当前代码、测试、Migration 为准；稳定文档与实现冲突时停止扩大修改范围，并请项目负责人决策。

## 项目级 Skill

涉及需求、流程、业务规则、状态机、API、Agent 边界、验收、追踪、交付文档或编码就绪度时，必须使用 `product-doc-driven-design`：

1. 先完整读取 `.agents/skills/product-doc-driven-design/SKILL.md`。
2. 按该 Skill 的要求读取其 `references/` 下的相关文件。
3. 遵循唯一事实来源、变更传播、Review 状态和 Coding Readiness 门禁。

Claude Code 的可发现入口位于 `.claude/skills/product-doc-driven-design/SKILL.md`，实际规则仍以 `.agents/skills/product-doc-driven-design/` 为唯一维护位置。

## 交流与产出

- 使用简体中文交流，称呼用户为“彬哥”；表达直接、具体，避免空话。
- 常见专业术语可保留英文；不常见术语首次出现时给出简短中文解释。
- 代码注释和 Git 提交信息使用中文，必要的专业术语保留英文。
- 未经明确要求，不提交、不推送、不创建 PR，也不覆盖或清理现有改动。
- 完成前说明已验证内容、未验证内容、遗留风险和必要的人工验收步骤。
