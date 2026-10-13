# Review 材料目录

只有独立保存价值的审查结论、必要快照、diff 或精简验证摘要放在这里；普通任务用代码、测试结果、CI 和 PR Diff 即可，不默认新增 Review 报告。

新增同一任务的多份材料放在 `docs/reviews/<任务 ID>/`，例如 `docs/reviews/P016-B04-23c/`。文件名直接表达用途，如 `design-review.md`、`implementation-review.md`、`evidence-manifest.json`。只有材料较多或需要跨会话交接时才增加 `index.md`，列出入口和来源；不为单文件机械建目录或索引。

已有根目录中的历史材料保留原路径和链接，不批量迁移。历史快照标明日期、来源版本或 Git commit，只作追溯；当前结论在对应任务/计划维护，不并行维护多份状态副本。

完整运行日志、临时截图和测试报告保存在 `temp/<任务 ID>/`，按根 [README](../../README.md#目录与产物) 的约定归组。不要复制整段日志、真实账号、Token 或敏感业务数据。`tasks/`、`evidence/` 及已跟踪文件沿用既有 Git 规则，不因目录整理执行批量删除或取消跟踪。

审查和合并门禁以 [CONTRIBUTING](../../CONTRIBUTING.md)、[Quality Spec](../08-quality-spec.md) 与任务计划为准。本目录的文件数量不产生额外门禁。
