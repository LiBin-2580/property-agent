# P018 Phase 1 Level C 独立实现 Review 汇总

- 日期：2026-11-27
- 分支：`codex/p018-llm-wiki`
- 审查范围：P018 Phase 1 Ticket 01～07 的真实代码 diff（`main...HEAD` + 本轮未提交变更）与关联调用路径
- 审查方式：两名独立只读 Reviewer 分轴并行，互不复用结论：
  - 后端/Runtime 轴：[implementation-review-backend.md](implementation-review-backend.md)
  - Web/评测轴：[implementation-review-web-eval.md](implementation-review-web-eval.md)
- **最终结论：PASS（Blocking 0 / Major 0 / Minor 0）**
- 重要边界：本结论仅覆盖代码与自动化证据，**不包含**真实模型检索评测、Phase 1 验收或负责人手工闭环验收。

## 1. 首轮结论与处置

首轮两轴合计 **Blocking 0 / Major 4 / Minor 15**，均已完成处置并经差量复审关闭：

| 轴 | 首轮 | 处置后 |
|---|---|---|
| 后端/Runtime | 0 Blocking / 2 Major / 6 Minor | PASS（0/0/0） |
| Web/评测 | 0 Blocking / 2 Major / 9 Minor | PASS（0/0/0） |

### 后端/Runtime 主要修复

1. **缺口写入阻断 L3 转人工**：源消息缺失/非法时不再抛业务异常穿越事务代理；新增非事务 `findSourceMessageId` 返回 `Optional`，记录器降级日志；新增“缺 `messageId` 仍成功建单/转人工且零缺口”集成测试。
2. **“回答忠实度”恒真**：指标改为“引用落地 + 回答正文数字 token 可在被引用章节回溯”，并补“凭空金额判失败”测试；文档明确它不替代语义正确性评审。
3. **非经理可见内部修订版元数据**：列表/详情对 ROLE-002/003 不再下发 `workingVersionId/workingVersionStatus`，新增隔离集成测试。
4. **创建接口可绕过 I9**：`createKnowledgeArticle` 增加 `confirmOwnerExposure`，含 OWNER 受众未确认返回 `409 OWNER_EXPOSURE_CONFIRMATION_REQUIRED`；OpenAPI v1.1.97 与 Client 同步。
5. **无答案识别混入基础设施失败**：评测排除 `last_error_code` 非空的工具/模型失败。
6. **丢弃/退回无审计**：补 `knowledge_article_event`（DISCARDED）与含原因的 `AuditEvent`。
7. **DISABLED 摘要来源**：仅取 `PUBLISHED/SUPERSEDED` 最近修订版，停用时被置 REJECTED 的并发草稿不得混入列表或详情。

### Web/评测主要修复

1. **编辑已发布/停用页覆盖工作草稿**：存在 DRAFT 工作修订版时从只读 `getKnowledgeWorkingRevision` 回填全部字段（含分类），加载失败不打开编辑器。
2. **受众确认后不带 `confirmOwnerExposure`**：确认门禁拆为 `broadened` 与 `requiresConfirmation`，请求体始终按“是否扩大”带标志；补行为测试。
3. **安全门禁缺少行为测试**：新增 `knowledgeEditor.ts` 纯函数与 4 组 Vitest 行为用例（校验、确认门禁、发布可见性、工作草稿数据源）；不新增依赖。
4. **未知枚举/内部码回显**：未知 PII/动态事实与冲突原因改安全兜底文案。
5. **外发设置失败态、审核卸载迟到响应、创建路径受众更新、DISABLED 回填、指标口径与数据集说明**：逐项修复并记录。

## 2. 已接受 Minor（可追踪）

- **策展模型观测缺作业关联键**：`model_config_revision` 仍为 NULL；`model_id`/`prompt_version` 已随作业行落库，Python 侧仍有模型调用观测。不影响 DSL、发布正确性或审计可读性，作为 Phase 2/运维观测改进项保留（CURRENT Ticket 05/07 已记录）。
- **缺口写入仍与建单同事务**：确定性失败已消除；数据库级异常理论上仍可回滚整个建单，后续可评估 `REQUIRES_NEW` 或事件化。
- **忠实度数字子串校验**：千分位/百分比/中文数字等格式化差异可能保守误报，真实 live 结果需人工抽查。
- **`useKnowledgeSearch` 无卸载级 dispose**：仅写组件 refs，无可见影响。
- **`.gitleaks.toml` 历史假密钥条目**：路径限定到 `454b16e` 的历史测试文件；当前树不存在该文件，属失效但无害配置。

## 3. 未执行 / 不能由本 Review 替代的证据

1. **真实模型检索评测未执行**：本机缺 `MODEL_GATEWAY_BASE_URL/MODEL` 与 `DEEPSEEK_API_KEY`，live 命令按设计退出 2。ADR-024 的 `Recall@3 ≥ 90%`、`Precision@1 ≥ 85%` 仍待负责人环境验证；mock 结果仅为离线启发式基线，不得作为模型质量或门槛 PASS。
2. **数据集口径**：107 题由实施期人工编写，覆盖真实小区主题与口语表达，但不是真实业主日志；作为 Spec §10 门槛证据前需负责人确认或补充真实样本。
3. **负责人手工闭环与视觉验收**：按 [page-acceptance-checklist.md](page-acceptance-checklist.md) 执行，未签收前 Phase 1 保持待验收。
4. **全量工程门禁**：见 `docs/CURRENT.md` 的 Ticket 07 记录；Review 结论不等于 CI/安全扫描或人工验收通过。

## 4. 结论

- 代码层：**PASS（Blocking 0 / Major 0 / Minor 0）**，两轴独立报告保留首轮、差量复审与最终确认记录，可追溯。
- 交付层：Ticket 07 的“真实模型 Recall@3/Precision@1”与“负责人手工闭环”仍是未关闭项，Phase 1 不得据此标记整体完成。
