# Claude Code 项目入口

@AGENTS.md

AGENTS.md 是所有 Coding Agent 共用的项目规则和事实路由。本文件只保留 Claude Code 的发现入口与交流适配，不重复启动顺序、质量门禁或产品事实。

## Skill 发现

Claude Code 的 product-doc-driven-design 入口位于 .claude/skills/product-doc-driven-design/SKILL.md；实际维护的唯一规则来源是 .agents/skills/product-doc-driven-design/。其他任务依照 AGENTS.md 的 Skill 路由使用对应项目级 Skill，不在本文件复制流程。

## 交流与产出

- 使用简体中文交流；称呼负责人为“彬哥”。常见专业术语可保留英文，必要时首次出现补充简短解释。
- 代码注释和 Git 提交信息使用简体中文。
- 遵循 AGENTS.md 的授权、工作区保护、验证与 Review 规则。完成说明需区分已验证、未验证、遗留风险和负责人手工验收。

## Agent skills

### Issue tracker

使用本地 Markdown 任务票（位于 `.scratch/<feature-slug>/`）。详见 `docs/agents/issue-tracker.md`。

### Triage labels

沿用 5 个默认标准状态标签（`needs-triage`、`needs-info`、`ready-for-agent`、`ready-for-human`、`wontfix`）。详见 `docs/agents/triage-labels.md`。

### Domain docs

单上下文布局，直接映射到本仓库既有的 `docs/04-domain-model.md` 与 `docs/decisions/`。详见 `docs/agents/domain.md`。
