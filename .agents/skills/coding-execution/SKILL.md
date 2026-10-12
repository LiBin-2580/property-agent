---
name: coding-execution
description: 在用户授权的范围内实施代码任务或执行 ExecPlan 步骤时使用。复用已有批准的 Spec/计划，按风险选择最低充分流程与验证；不自动提交或扩大授权。
---

# 编码执行管理

## 适用与边界

管理已授权代码变更的实施、验证和进度记录。先按仓库 AGENTS.md 的风险分级与 Git 规则判断流程；本 Skill 不为每项改动自动创建 Spec、重复审批、提交代码或扩大用户授权。

P015/P016 管理端 API Batch 必须同时遵守 admin-api-batch-workflow 中更具体的 Candidate、Child Spec、Phase 和批次门禁。

## 开始前

1. 复用本轮已完成的 AGENTS.md、CURRENT.md、Git 状态检查；只读取缺失或已变化的内容。
2. 定位现有 Active 文档、ExecPlan、已批准任务 Spec、测试和实现。CURRENT 已指向活跃计划时读取对应章节，不扫描无关计划。
3. 确认用户请求或已有记录授权覆盖当前实施范围。用户只要求分析、评审或编写 Spec 时，不据此开始代码实施；已有明确授权且范围未变时不重复请求。
4. 按 AGENTS.md 判断风险：
   - Level A：行为明确的低风险修复，复用已有依据，通常直接实施，不新建 Child Spec。
   - Level B：复用已批准且 Coding Ready 的 Spec/ExecPlan 与当前范围内的实施授权；缺哪道门补哪道，不重走已满足门槛。
   - Level C：保留完整设计、Coding Readiness、负责人独立 Review、明确实施授权及安全验证。
5. 事实、范围或实施授权仍不清楚时，暂停受影响部分，只询问缺失的决定；可独立完成的工作继续推进。

同一范围沿用已有 Spec 和计划。只有需求或实现边界改变、现有材料无法描述工作、或 PLANS.md 明确要求时才新建任务 Spec/ExecPlan。任务粒度以可独立实施、验证和 Review 为准；五个文件可作拆分提示，不是硬上限。

## 跨会话恢复

用户说「继续当前任务」「收尾当前任务」时：从 docs/CURRENT.md 顶部「状态速览」或「接手提示」定位当前任务 ID 与权威文件路径，然后重新检查 `git status --short --branch`、任务记录与授权现状，不依赖聊天记忆或旧摘要恢复状态。当前任务指针只含 ID 与权威文件路径，不复制任务状态和业务设计。收尾时按本 Skill「证据与文档」节判断是否达到完成标准，未经验证不得标记完成。

## 实施与验证

- 依照获批范围和 Active 文档实施。与权威事实冲突时停止相关变更并报告，不自行选边。
- 编码中先运行改动相关的定向检查。完成模块或 ExecPlan 里程碑时，运行其要求的模块/集成验证；合并前运行 Quality Spec、System Design 和 CI 要求的完整门禁及安全扫描。
- 不因一次定向失败反复跑全量套件；先定位失败并采用最小复现。记录真实命令、退出码、结果和未验证项，不能把未运行或失败写成 PASS。
- 保留独立代码 Review、权限/隔离/并发等高风险测试、真实 HTTP/性能验收等计划或 Quality Spec 明确要求的门禁。

页面验收按项目约定分工：自动化负责功能行为。不得仅为视觉巡检默认启动 Playwright、浏览器 Agent、自动截图或视觉识别；Quality Spec 明确要求的功能 E2E 仍须运行。需要负责人视觉验收时，提供启动方式、访问地址、必要账号说明和简洁检查清单；未经负责人确认不得报告视觉验收通过。

## 证据与文档

验证证据用于跨会话接手、复杂里程碑、高风险任务、审计要求或用户明确要求的场景，不要求每个轻量修复都创建独立 evidence 文件。阶段性失败也可以如实记录；只有验收标准全部达成才可标记完成。

tasks/ 与 evidence/ 是 .gitignore 中排除的本地工作材料，不是 PR 审核证据，不修改忽略规则或强制加入 Git。PR 审核以可审查的代码/文档 diff、实际验证命令与退出码、CI 结果和独立 Review 为依据。确需长期保留独立审查快照时，将精简的范围、diff/manifest 与验证摘要放在受跟踪的审查文档中；不要复制完整测试日志或重复 ExecPlan 已有内容。

仅在事实、范围、阻塞、下一步或里程碑实际变化时更新 ExecPlan 和 CURRENT.md。仅同步被本次语义变化影响的唯一事实来源、追踪项或 Quality 文档；只有满足 CHANGELOG.md 的交付条件时才记录用户可见变化。小步骤完成不触发机械式全套文档传播。

## Git 操作

遵守 CONTRIBUTING.md。除非用户明确授权，不执行 Commit、Push、创建 PR 或 Merge；Coding Ready 和验证通过均不自动授予这些权限。不得覆盖用户修改，或擅自 reset、clean、rebase、强制推送。

## 相关 Skill

- 产品规则、流程、契约或验收事实缺失/变化时，先使用 product-doc-driven-design。
- 任务级 Spec Review 仅在用户要求或正式门禁要求时使用 spec-review；已评审且未变化的 Spec 不重复审查。
- P015/P016 管理端 API 工作按 admin-api-batch-workflow 的阶段顺序执行。
- 复用本轮已读权威文档和 Skill 内容；Skill 同时适用不代表重复读取。

## 参考文件

- 任务级 Spec 模板：references/task-spec-template.md
- 验证证据模板：references/evidence-template.md
