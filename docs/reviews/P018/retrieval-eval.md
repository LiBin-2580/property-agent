# P018 Phase 1 Wiki 检索评测记录

- 任务：P018 Phase 1 Ticket 07（≥100 条检索评测基线）
- 日期：2026-11-27
- 数据集：`tests/agent_eval/wiki_retrieval/`
- 评测入口：`python -m agent_eval.wiki_retrieval`（实现见 `tests/agent_eval/wiki_retrieval/harness.py`）
- 结论：**107 题真实模型（`deepseek-flash`）Live 评测已执行并通过全部 4 项数值门槛**（Recall@3 `1.000`、Precision@1 `0.957`、无答案识别率 `1.000`、回答忠实度 `1.000`、回答率 `1.000`、执行异常 `0`，退出码 `0`）；**负责人（李彬）已于 2026-11-27 确认认可该 107 题数据集口径与 Live 评测结果作为 ADR-024 Phase 1 门槛证据**。

## 1. 数据集

| 项 | 数量 | 说明 |
|---|---|---|
| Wiki 页面 | 30 | 覆盖缴费标准、停车管理、装修审批、门禁办理、报修流程、宠物与快递、消防安全、公共环境、物业服务 |
| 章节 | 77 | 每页 2～3 个 H2 章节，含真实可引用的制度正文 |
| 标注问题 | 107 | 92 条可回答 + 15 条无答案 |
| 口语/同义表达 | 全量穿插 | 如“电瓶车放楼道”“刷脸进小区”“狗叫扰民”“飞线充电” |
| 跨主题 hard-negative | 15+ | 停车费/车位租赁、门禁卡办理/挂失、装修申请/装修垃圾、消防通道/违规停车 |
| 无答案 | 15 | 10 条域外（NO_MATCH）+ 5 条域内无条款（INSUFFICIENT） |
| 多页可接受 | 9 | 记录 `acceptablePageIds`，Recall@3 接受任一合理页；Precision@1 仍严格要求首选页（保守口径） |

数据为静态 JSON/JSONL，可直接审查；`FixtureToolExecutor` 镜像 Java `wiki-index` / `wiki-read-pages` 契约，不依赖数据库或 Java 服务。

**标注口径（必须如实告知负责人）**：问题与期望页由实施期人工编写，覆盖真实小区常见主题、口语同义表达与跨主题 hard-negative，但**不是**来自真实业主日志或业务方逐条标注。它可用于版本间回归与门槛候选，不能单独等同于 Spec §10 的“真实小区标注问题集”；真实模型结果作为 ADR-024 决策证据前，需负责人确认标注口径或补充真实样本。

## 2. 指标定义

评测复用生产节点 `wiki_navigate` + `compose_answer` 与真实 Prompt/Schema：

- **Recall@3**：可回答题中，期望页（或 `acceptablePageIds` 任一页）出现在本轮 0～3 个候选页内的比例；门槛 `≥ 90%`。
- **Precision@1**：可回答题中，候选页首位等于 `expectedPageId` 的比例；门槛 `≥ 85%`。
- **无答案识别率**：无答案题中，最终 `knowledge_gap_reason` 为 `NO_MATCH`/`INSUFFICIENT`、未产出引用回复、且没有工具/模型基础设施错误码（`last_error_code` 为空）的比例；门槛 `100%`。工具失败或超时导致的转人工不得计为“正确识别无答案”。
- **回答忠实度**：已产出引用回复中满足以下两项的比例：① 全部 `sectionId` 属于本次真实下发章节且 `snippet` 为对应章节原文子串；② 回答正文中的每个业务数字 token（金额/期限/比例/电话等，排除行首 Markdown 有序列表序号如 `1. ` / `2、`）都能在被引用章节原文中找到。门槛 `100%`。该指标验证“引用落地 + 数字不凭空编造”的确定性底线，不覆盖纯语义改写或政策推理正确性，不等同于人工语义评分。

## 3. 离线基线（mock，非模型质量）

命令（仓库根目录）：

```bash
cd tests
PYTHONPATH=../agent-runtime/src ../agent-runtime/.venv/Scripts/python.exe \
  -m agent_eval.wiki_retrieval --gateway mock \
  --json-report ../temp/p018-t07/wiki-retrieval-mock.json
```

结果（`temp/p018-t07/wiki-retrieval-mock.json`）：

| 指标 | 结果 | 门槛 | 判定 |
|---|---|---|---|
| Recall@3 | 0.772 | ≥ 0.900 | 不适用（基线） |
| Precision@1 | 0.652 | ≥ 0.850 | 不适用（基线） |
| 无答案识别率 | 0.867 | 1.000 | 不适用（基线） |
| 回答忠实度 | 1.000 | 1.000 | 引用落地 + 数字可回溯 |
| 回答率 | 0.609 | — | — |
| 执行异常 | 0 | 0 | 通过 |

说明：

- 该模式使用确定性字符 n-gram 启发式网关，**不代表 DeepSeek 的检索质量**，不套用 ADR-024 门槛，也不作为零向量库决策依据。
- 忠实度 1.000 说明系统引用由真实下发章节组装，且基线回答中的数字均可回溯到被引用章节；指标管线与证据落地校验有效。
- 基线未达门槛属预期：启发式无法理解口语语义，正说明该数据集没有被词面规则“做穿”。

## 4. 真实模型评测（2026-11-27 已执行，`deepseek-flash`）

命令（仓库根目录，本地 `.env` 注入 `MODEL_GATEWAY_BASE_URL=https://api.deepseek.com`、`MODEL_GATEWAY_MODEL=deepseek-flash`、`DEEPSEEK_API_KEY`）：

```bash
cd tests
PYTHONPATH=../agent-runtime/src ../agent-runtime/.venv/Scripts/python.exe \
  -m agent_eval.wiki_retrieval --gateway live \
  --json-report ../temp/p018-t07/wiki-retrieval-live.json
```

首轮排查与定向修正（2026-11-27）：

1. 首轮 Live 实测 Recall@3 `1.000`、Precision@1 `0.957`、无答案识别率 `1.000`、回答率 `0.924`、忠实度 `0.965`（0 异常）。
2. 定位到两类可复现问题并完成定向修正：
   - **生产 Prompt 与严格契约修复**：`deepseek-flash` 偶发将 `evidenceSufficiency` 拼成 `evidenceSufficient`，且多页作答时偶发把超出 5 章节上限的延伸信息写入正文导致引用漏列；已更新 `cs-answer-v2.txt` 显式强调严格键名与“仅写列入 `usedSectionIds` 的 1～5 个直接相关章节”，同时 `wiki.py` 保持只认 `evidenceSufficiency` 并将缺字段/非法枚举归为 `INVALID_MODEL_OUTPUT` 转人工（不再误记 `knowledge_gap`）。
   - **评测行首编号误报修复**：`harness.py` 的 `_faithful()` 排除行首 Markdown 有序列表编号（`1. ` / `2、`），业务正文内数字仍 100% 严格回溯引用原文，并在报告中记录每例 `faithful` 与 `missingNumbers`。

最终重跑结果（`temp/p018-t07/wiki-retrieval-live.json`，退出码 `0`）：

| 指标 | 结果 | 门槛 | 判定 |
|---|---|---|---|
| Recall@3 | **1.000**（92/92） | ≥ 0.900 | **达标** |
| Precision@1 | **0.957**（88/92） | ≥ 0.850 | **达标** |
| 无答案识别率 | **1.000**（15/15） | = 1.000 | **达标** |
| 回答忠实度 | **1.000**（92/92） | = 1.000 | **达标** |
| 回答率 | **1.000**（92/92） | — | — |
| 执行异常 | **0** | 0 | **通过** |

说明与签收记录：

- 4 项量化指标在当前 107 题数据集上全部通过，证明受控两步式 LLM Wiki 目录导航在 `deepseek-flash` 上具备高召回、高首命中与零数字编造表现；
- 负责人（李彬）已于 2026-11-27 确认认可本 107 题数据集口径并签收 ADR-024 Phase 1 检索门槛证据，同时确认完成 [page-acceptance-checklist.md](page-acceptance-checklist.md) 手工闭环与视觉验收。

## 5. 测试与回归

- `agent-runtime/tests/test_wiki_retrieval_eval.py`：4/4 通过
  - 数据集覆盖、引用完整性与唯一 ID；
  - Recall/Precision/无答案/忠实度指标计算边界；
  - 全量 107 例离线运行（0 异常、忠实度 1.0、基线 Recall ≥ 0.70 防数据集回归）；
  - live 模式缺少配置时 fail closed（退出码 2）。
- 新代码 `ruff check` / `ruff format --check` 通过。

## 6. 复跑与维护

- 新增/修改页面后需同步更新 `questions.jsonl` 的 `expectedPageId` / `expectedSectionId` / `acceptablePageIds`；
- 词面硬负例与无答案题不得为了提升基线分数而删除；
- 真实模型结果写入 `temp/`，长期结论只在本文件与 CURRENT 维护，避免多份状态副本。
