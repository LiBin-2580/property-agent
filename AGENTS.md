# AGENTS.md

## 1. 项目目标与技术边界

本仓库开发面向 200—500 户住宅小区、支持 3—8 人物业团队的物业 Agent，覆盖业主沟通、报修收集、维修派单和物业费追缴，持续交付完整 V1 产品，不以一次性演示原型为目标。

已确认的边界包括前后端分离、多租户逻辑底座、V1 单 Tenant 单小区，以及DeepSeek（默认 deepseek-flash）。当前技术栈已由 Active docs/05-system-design.md 与 ADR 确认：Vue 3 + TypeScript + Vite、uni-app 小程序、Java 17 + Spring Boot、PostgreSQL + RLS、MyBatis-Plus、Python Agent Runtime、npm workspaces 与 OpenAPI 生成 Client；验证体系包括 JUnit/Testcontainers、Vitest/Playwright 和 pytest/ruff/mypy。具体版本以 System Design、ADR、锁文件和 CI 为准，本文件不重复维护 patch 版本。不得擅自更换技术栈、包管理器、数据库或部署平台；模型调用必须经过统一 Model Gateway 和 Agent Orchestrator。

## 2. 任务启动与上下文读取

每项任务开始时：

1. 读取本文件。
2. 读取 docs/CURRENT.md 中当前任务、阻塞、下一步和相关活跃计划条目；历史验证记录按需查看，不默认加载全文。
3. 执行 git status --short --branch，识别并保护用户已有修改。
4. 按任务路由读取所需 Skill、ExecPlan、Spec、Active 文档和代码。

以下材料按需读取：

- 任务路由、文档权威关系、状态或负责人不明确时，读 docs/00-index.md。
- 继续复杂任务、CURRENT.md 明确要求或修改活跃计划范围时，读对应 ExecPlan。
- 只读与当前任务有关的 Active 文档和精确章节；不得无故完整加载全部 PRD、设计、契约和质量文档。

同一轮已读取且未变化的文件直接复用，不重复读 Skill、CURRENT 或权威文档。优先按文件名、标题和章节搜索。不得把其他聊天会话或记忆摘要当作项目事实；稳定文档与实现冲突时，停止扩大修改范围，记录冲突并请负责人决策。

## 3. 权威来源与 Skill 路由

| 事实类型 | 权威来源 |
|---|---|
| 文档状态、职责和依赖 | docs/00-index.md |
| 产品背景与长期边界 | docs/01-project-context.md |
| V1 范围和产品验收目标 | docs/02-v1-prd.md |
| 页面、用户流程和交互状态 | docs/03-product-design.md |
| 实体、状态机、权限和业务规则 | docs/04-domain-model.md |
| 架构、模块、依赖、存储和部署 | docs/05-system-design.md |
| HTTP API 字段和协议 | docs/06-api-contract.yaml |
| Agent 行为、模型、工具权限和降级 | docs/07-ai-agent-spec.md |
| 测试、质量门禁和人工验收 | docs/08-quality-spec.md |
| 编码约定与视觉基线 | docs/coding-conventions.md、docs/design-system.md |
| 里程碑和交付顺序 | docs/09-delivery-plan.md |
| 需求覆盖 | docs/traceability-matrix.md |
| 当前进度 | docs/CURRENT.md |
| 当前复杂任务状态 | CURRENT.md 指向的活跃 ExecPlan（存在时）|
| 历史决策原因 | docs/decisions/*.md |
| 当前实现 | 代码、自动化测试和 Migration |
| 已交付用户可见变化 | CHANGELOG.md |

| 任务 | Skill |
|---|---|
| 需求、流程、业务规则、契约、验收、追踪或交付文档的变更 | product-doc-driven-design |
| 管理端 API Candidate、Batch、Child Spec、Phase 和收口（P015/P016 已归档，规则供后续批次复用） | admin-api-batch-workflow |

只加载当前任务需要的 Skill，按依赖顺序使用并复用已读材料。多个 Skill 同时适用不代表重复读取同一文档。Skill 路由不得跳过 Coding Readiness、独立 Review、明确实施授权或更严格的专用门禁。

### 常用指令路由

涉及日常开发指令时按第 5 节风险分级路由，不为指令本身新增审批流程：

- **简单修改（按钮、样式、明确小 Bug、字段展示）：** 按 Level A 直接定位代码、读局部上下文、修改、定向验证；默认不新建 Spec、ExecPlan 或 ADR。发现权限、状态机、契约等高风险影响时升级 Level C。
- **普通功能开发：** 按 Level B。只读真正涉及的规范章节与既有 Spec，不无条件全量加载 PRD、Domain Model、System Design、API Contract 与 Quality Spec；完成后更新受影响文档。
- **复杂或高风险任务：** 按 Level C，严格遵守 docs/PLANS.md、Quality Spec 与既有门禁。
- **问题排查：** 先分析报错与复现条件、当前代码、相关测试、Git 历史和已有相似问题；普通问题在原任务记录结果，有长期复用价值才进 `docs/improvements.md`，重大架构或长期规则变化才建 ADR。禁止为每个小 Bug 写知识文档。

| 用户指令 | 行为 |
|---|---|
| 查看项目进度 | 读 CURRENT「状态速览」「当前阻塞」「下一步」与活跃计划并汇报 |
| 安排今天的开发任务 | 基于未完成事项、依赖和阻塞提出建议并关联文件；不擅自改变优先级和负责人 |
| 开始任务 Pxxx | 先 `git status --short --branch` 保护现场，再按风险分级读最小上下文 |
| 继续当前任务 | 从 CURRENT「状态速览」或「接手提示」定位任务 ID 与权威文件，重查 Git 状态与授权后续做，不依赖聊天记忆 |
| 收尾当前任务 | 按验证证据判断完成标准，更新权威任务记录与必要的 CURRENT 下一步；未经验证不得标完成 |
| 记录技术经验 | 先确认无同类记录；有复用价值才进 `docs/improvements.md` 并关联代码、测试与 ADR |

## 4. 文档状态与编码就绪

稳定文档状态只使用 Draft、Review、Active、Superseded、Archived。只有 Active 文档可以驱动核心业务编码。缺失、未创建或非 Active 的文档不得当作已确认事实。

核心业务功能首次进入实现前，按 .agents/skills/product-doc-driven-design/references/coding-readiness.md 对本次实际涉及的需求、流程、领域规则、权限、API、Agent、验收、测试、追踪和计划事实做最小核查；不要求无关维度填表或全量加载。高风险新语义须完成对应 Coding Readiness；范围与事实未变化时复用有效结论。纯文案、治理规则、Level A 和规则已明确的 Level B 增量不机械重走完整检查。

Coding Ready 代表设计和门禁就绪，不等于实施授权，也不授予 Commit、Push、建 PR 或 Merge 权限。授权必须来自用户明确请求或覆盖当前范围的记录。涉及数据库结构、权限、状态机、外部 API 或 Agent 写操作的关键事实不完整时，不得猜测开工；低风险实现细节可采用保守方案并记录，只有缺口会改变业务含义、授权范围或风险时才等待负责人决定。

Coding Readiness 自查、负责人审批和独立 Review 是三份不同证据，分别记录、分别复用，不能互相替代：自查由执行者完成，不等于负责人审批，也不等于独立 Review。同一 Spec、事实和授权范围未变化时，已有且有效的审批、独立 Review 和就绪结论直接引用，不重复执行，也不重复请求同一范围的批准。评审提出修改后只复核未关闭问题和受影响章节（差量复审），不因普通文档细节、措辞建议或属于实施期的测试尚未运行而发起新一轮完整评审。

Agent 动作采用 L1 自动执行 / L2 人工审批 / L3 人工处理分级。具体动作归属必须在 PRD、Domain Model 和 AI Agent Spec 中共同确认；未完成分级的写操作不得进入 L1。

## 5. 按风险选择执行流程

风险分级只决定所需流程，不替代 Active 文档、docs/PLANS.md、Quality Spec、CONTRIBUTING.md 或专用 Skill 中更严格的要求。管理端 API 批次（P015/P016 已归档，后续批次同理）始终遵守 admin-api-batch-workflow 的 Candidate、Phase 和批次门禁；其中 A/B/C/D 是缺口性质分类，不等于本节风险等级，执行档位只按实际影响判断（见 admin-api-batch-workflow 流程档位）。

用户明确授权开发某项任务后，默认路径是：检查现有门禁证据 → 满足即直接实施。设计、独立 Review、Coding Readiness 和编码是同一次授权内可连续完成的阶段，不要求每完成一个阶段就停下等待新的用户指令。已有且未变化的设计、审批和就绪证据直接复用。只有出现真实 Blocking（业务含义、权限、安全、数据库约束或外部契约未定）、需要负责人决定，或请求超出已授权范围时才停止；不得因非阻塞文档细节、措辞建议或属于实施期验证的测试尚未运行而反复阻断编码。已归档批次（P016）的 Phase 顺序与高风险门禁结论保留可追溯，后续批次沿用同等门禁。

### Level A：轻量修复

适用于行为明确、范围局部，且不改变 API、数据库、权限/租户隔离、状态机、事务/并发/幂等、资金语义、外部副作用或 Agent 写权限的 Bug、文案和样式修正。

- 复用现有 Active 依据和测试；除非 docs/PLANS.md 或用户要求，通常不新建 Child Spec 或 ExecPlan。
- 用户明确要求修复且验收清楚时直接实施，不重复请求同一授权。遇到业务含义缺口时，只询问该项。
- 运行改动相关的定向检查并如实记录；不为每个小改动重复跑全量套件或传播无关文档。

### Level B：常规功能

适用于已有业务规则下的普通 API、查询、筛选、字段扩展和常规功能。先核对现有契约、权限、实现和可复用任务记录；在用户请求、Issue、PR 描述、既有 Batch Spec 或 ExecPlan 中留下足以说明目标、影响和验收的记录即可。仅在公开 API 契约变化时更新 OpenAPI 并生成 Client。

- 复用获批 Spec、设计结论、Coding Readiness 和当前范围内有效的实施授权；不重复建 Spec 或请求已取得的同一审批。管理端批次（如已归档的 P015/P016）的低风险接线与常规扩展可由已批准的 Batch 主 Spec 覆盖，不强制另建 Child Spec 或重复 Spec Review。
- 复用未变化且仍有效的设计、Spec、Review、Coding Readiness、授权和验证证据；一个明确任务的用户授权允许在范围内连续设计、实施、验证和修复，不按阶段重复索取确认。
- 不因接口/文件/代码行数、耗时或某类 Candidate 自动新建 Child Spec/ExecPlan 或完整六维 Spec Review。只有权威事实缺失会改变业务含义/安全边界，或需要独立复杂设计、长周期协作/跨会话交接时，才创建最小必要的文档。
- 按受影响模块做定向验证；只在风险、里程碑、阻塞、范围或下一步变化时更新既有计划与 CURRENT。

### Level C：高风险变更

包括认证/授权、Tenant/Community 隔离与 RLS、Migration/Schema、状态机、事务/并发/幂等、账单资金、外部 API/数据导出、敏感数据/密钥/安全机制、Agent 自动写操作和审批边界。

- 保留完整权威需求与契约、首次且确有需要的精简设计记录、Coding Readiness、负责人独立 Review 和明确实施授权。已有且未变化的证据直接复用；同一任务授权范围内连续完成必要阶段。
- 覆盖相关安全、隔离、失败、并发和回归测试；不得因风险分级或节省 Token 跳过 Active Quality Spec 要求。
- 合并前执行适用的完整验证、安全扫描、必需 CI 和独立代码 Review；真实 HTTP、性能或人工验收按计划和质量规范执行。

### 多智能体协作与调度（Planner / Explorer / Worker / Reviewer）

本项目默认采用「Sol 主智能体（Planner）分析设计 → Luna 子智能体（Explorer/Worker）探索与编码 → 自动化测试 → Sol 按风险审查 → Sol 最终验收」的分工。角色定义在 `.codex/agents/`（本地配置：`.codex/` 被 Git 忽略、不随仓库分发，目录缺失时回退 Codex 内置角色），模型与推理强度以 agent 文件为准；子智能体默认走全局 `[agents]` 的 `gpt-6-luna` / medium。

| 角色 | 模型 | 推理强度 | 职责 | 硬约束 |
|---|---|---|---|---|
| Planner（主智能体） | gpt-6.1-sol | medium；复杂架构、疑难 Bug、重要技术决策可升 high | 理解需求、判断风险等级、决定是否探索、定方案、拆任务、协调执行、最终验收 | 以技术决策为主，不预先产出大量最终代码再让 Worker 重写 |
| explorer | gpt-6-luna | medium | 定位代码、梳理调用链、查配置与接口、按需查 Spec/ADR | 只读；不扫无关目录；不返回大段源码；不做架构决策 |
| worker | gpt-6-luna | 默认 medium；复杂实现由 Planner 在 spawn 时指定 high | 按实施契约编码、跑定向编译与测试、报告结果与阻塞 | 不改接口契约/表结构/核心业务规则；遇设计冲突暂停并回报 |
| reviewer | gpt-6.1-sol | medium | 独立审查真实 diff 与关联调用路径 | 默认只读；只看真实变更；只报有明确依据的问题 |

`explorer`、`worker` 与 Codex 内置同名角色重名，按官方规则自定义定义优先（覆盖内置）；`reviewer` 为新增角色。删除对应文件即可回退到内置行为。

调度约束：子智能体并发上限 2（`agents.max_concurrent_threads_per_session`）；默认单 worker 串行；仅当任务相互独立、文件边界清晰且有实际收益时才并行；禁止多个 Agent 同时修改同一文件；禁止无必要地递归派发；Planner 统一验收，不重复重做 Worker 已完成的确定性工作。

按第 5 节风险等级派发：

- **Level A：** Planner 直接完成，不派发子智能体、不启动独立 Review，只做最小定向验证。
- **Level B：** Planner 按需用 explorer 定位上下文，给出简洁实施契约后交 worker 编码并跑定向测试，Planner 复核结果并验收；默认不启动独立 reviewer。
- **Level C：** explorer 先探索 → Planner 核对关键代码并制定方案 → 拆分任务交 worker（复杂实现可指定 high）→ 完成编译、相关测试与必要集成验证 → reviewer 独立审查高风险变更 → 问题交回 worker 修复 → Planner 最终验收。高风险不以节省额度为由跳过必要验证。

实施契约：Planner 派发给 worker 时必须写明目标、允许修改的范围、技术要求、不可变更项、验收标准、测试要求、升级条件。契约要简洁、具体、可执行；不要求逐行伪代码，也不为每个小任务新建 Spec；仅在复杂设计需长期保留、涉及重要接口契约或跨任务协作时按既有规范更新 Spec。

失败升级：第一次失败由 worker 读实际错误、在原契约约束内修复并重新验证；第二次仍失败即停止重复尝试，汇总失败现象、已尝试方案和关键证据交回 Planner，由其决定修正设计、补充探索、调整边界或改派。涉及数据破坏、安全问题或核心设计冲突时立即上报，不等第二次。

质量门禁与上下文：worker 完成编码后按技术栈执行受影响范围内的定向检查（Java 编译与相关单元/集成测试；Vue/TS 的 ESLint、类型检查、相关组件测试与必要构建；数据库迁移与关键 SQL 校验），门禁范围见第 7 节；不因小改动反复跑全项目套件，高风险改动必须补必要回归；未执行的测试不得报告为通过，测试失败必须说明原因与后续处理。上下文控制见第 2 节：复用已读上下文，explorer 只探索本任务相关文件，Planner 只复核关键证据，不默认加载全部 Spec 或扫描整仓库，不让多个 Agent 重复探索同一范围。

Review 分级：低风险由 worker 自检加必要自动化检查，不启动独立 reviewer；中风险由 Planner 复核关键 diff 与测试结果，有疑点才升级为独立审查；高风险必须由 reviewer 独立审查真实代码与关联调用路径，修复后验证对应问题及必要回归。避免对相同代码在没有新证据时重复审查。

## 6. ExecPlan 与文档传播

ExecPlan 创建和维护遵循 docs/PLANS.md。一小时内、单模块、行为清楚且低风险的修复可以不建计划；达到 PLANS.md 的复杂度、风险或交接条件时必须创建或维护 ExecPlan。同一范围不重复新建 ExecPlan 或任务 Spec。

唯一事实来源按 .agents/skills/product-doc-driven-design/references/document-map.md 维护：需求先改 PRD，API 先改 OpenAPI，数据结构通过 Migration 实施，重大选择创建 Decision。只同步实际受影响的文档。进度、范围、阻塞或下一步发生变化时更新 ExecPlan/CURRENT；达到交付条件的用户可见变化才更新 CHANGELOG。小步骤完成不触发机械式全套文档传播。

## 7. 验证与人工验收

docs/08-quality-spec.md、docs/design-system.md、docs/05-system-design.md 和 CI 是验收范围的权威来源。开发中先跑最低充分的定向检查；不默认跑全项目矩阵或为普通页面修改启动 Docker。测试确需数据库/外部依赖时才使用隔离 PostgreSQL/Testcontainers 或对应服务，不复用会污染其他任务的共享测试环境。功能完成、里程碑和合并阶段按质量规范执行适用门禁；现有 CI 的完整 verify 与 verify:security 仍是合并门禁。修复 CI 失败时先定向定位，不因每次小修复机械重跑整套本地门禁。

项目默认采用自动化功能验证加负责人手工视觉验收：

- Coding Agent 不默认启动 Playwright、浏览器 Agent、自动截图或视觉识别来巡检页面布局。
- Quality Spec 明确要求的功能 E2E（包括 Playwright）仍须执行；视觉 PR 仍须满足 Quality Spec 和 Design System 的截图、布局、状态语义、焦点及触控检查要求。
- 仅当验收映射或关键用户交互/业务风险要求负责人确认时安排人工验收；普通后端 API 不安排视觉验收。需要负责人手工验收时，提供启动方式、访问地址、必要测试账号说明和简洁检查清单。自动化通过不能代替已要求的人工验收；没有负责人确认就标为待验收。
- 验证失败时先定位并做最小复现。可以记录阶段性失败和恢复状态，但不得写成 PASS 或完成；说明实际命令、退出码和未验证项。

## 8. 环境与 Git 保护

- 新增一次性日志、截图、报告和临时脚本统一保存在 `temp/<任务 ID>/`；工具编译产物沿用既有默认目录。独立保存的 Review 按 `docs/reviews/README.md` 归组；既有历史路径不批量迁移，目录整理不取消已有文件的 Git 跟踪。
- 不修改与当前任务无关的模块，不覆盖用户已有修改，不擅自更换技术栈或添加未经批准的生产依赖。
- 不删除 .claude/、temp/ 或用途未确认的目录；不把密钥、Token、真实账号或生产数据写入仓库。
- 不擅自停止用户已有服务，也不在共享或生产数据库上做破坏性验证；优先使用一次性隔离环境。
- 遵守 CONTRIBUTING.md 的分支、PR 和 Review 规则。除非用户明确授权，不 Commit、Push、创建 PR 或 Merge；不擅自 reset、clean、rebase 或强制推送。
- tasks/ 与 evidence/ 默认是本地材料，不修改忽略规则或强制加入 PR。负责人已明确批准的单个 tasks/ 文件跟踪例外（例如为独立 Spec Review 保留受跟踪快照）按批准范围执行：只放行该文件、不扩大到其他文件、不改变既有忽略规则、不 force add。PR 审核以 diff、实际验证命令和结果、CI 状态及独立 Review 为依据；需要长期保留审查快照时，优先使用受跟踪的 docs/reviews/ 材料记录范围、diff/manifest 和必要摘要，不复制整段日志。

## 9. 外部方案检索

先查项目 Active 文档、代码、测试、Migration 和现有证据。仅当这些材料不足以解决真实技术/架构难题，或用户明确要求时，再检索 GitHub 和官方资料。复用前评估项目兼容性、许可证、维护状态、安全风险和版本兼容性；外部方案不能替代业务事实，未经批准不得增加生产依赖。

## 10. 完成说明

按任务类型完成适用检查；不适用的流程不机械执行：

1. 运行 Quality Spec/计划要求的定向、模块、里程碑或合并门禁。
2. 代码变更验证用户可观察行为；文档变更核对内容、路径和引用。
3. 只更新实际受影响的唯一事实来源，以及需要变更的追踪、ExecPlan、CURRENT 或 CHANGELOG。
4. 说明已验证、未验证、失败项、遗留风险和负责人手工验收步骤。
