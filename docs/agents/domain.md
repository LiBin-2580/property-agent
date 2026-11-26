# 领域文档约定（Domain Docs）

说明工程类 Skill 在探索代码库、拆票、编码与代码审查时如何消费本仓库的领域与架构决策文档。

## 探索前必读

- **`docs/04-domain-model.md`**（以及若未来新增根目录 `GLOSSARY.md`）：规范领域术语、核心实体、业务状态机与不变量。
- **`docs/decisions/`**：阅读涉及当前改造区域的架构决策记录（`ADR-xxx-*.md`）。

若可选文件（如根目录 `GLOSSARY.md`）不存在，**静默继续即可**，不要反复提示缺失或强行创建。不要另建平行的 `docs/adr/` 目录；所有新 ADR 统一按 `docs/decisions/_TEMPLATE.md` 写入 `docs/decisions/`。

## 目录结构

本仓库为单上下文布局，直接复用既有权威路径：

```text
/
├── docs/
│   ├── 04-domain-model.md       ← 规范领域术语、实体与状态机
│   └── decisions/
│       ├── ADR-001-*.md
│       └── ...
└── apps/
```

## 严格沿用规范领域术语

在任务票标题、设计建议、测试命名与代码评审中提及领域概念时，必须使用 `docs/04-domain-model.md` 与对应 Active 规格中确立的规范术语（例如 P018 统一使用：**知识页 / 内容修订版（Revision）/ 章节（Section）/ 乐观锁版本（Lock Version）**），避免混用歧义简称。

## 显式标注 ADR 冲突

如果任何方案、拆票或实现建议与既有 Active ADR 存在冲突，不得静默覆盖，必须明确标出原因供负责人决策，例如：

> _与 ADR-024（LLM 原生 Wiki 底座与受控两步目录检索）冲突，建议重新评估的原因是……_
