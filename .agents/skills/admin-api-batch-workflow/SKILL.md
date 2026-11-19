---
name: admin-api-batch-workflow
description: 管理端 API Candidate、P015/P016 Batch/Phase、必要设计与收口时使用。文档/Review 请求停在指定阶段；开发授权内按 Level A/B/C 复用依据连续实施，不机械建 Spec 或重复批准，不自动进入未授权批次。
---

# 管理端 API Batch 工作流

本 Skill 管理 P015/P016 的 Candidate、必要设计、Review、实施与批次收口；这些不是每个普通子项必须完整经过的流水线。文档/Review 请求停在指定阶段，开发授权内按适用门槛连续执行。P016 规定批次、波次、Phase 顺序与真实依赖，本 Skill 不重排路线图。

## 入口与协作

1. 按 AGENTS.md 完成启动与 Git 状态检查；复用本轮已读内容，不重复读取。再读 docs/plans/completed/P015-admin-api-gap-review.md 与 docs/plans/completed/P016-admin-api-implementation-roadmap.md 中目标 Batch、Candidate、Phase 和必要门槛章节；文档职责不清时读 docs/00-index.md。
2. 用 product-doc-driven-design 核对本 Candidate 实际相关的 Active 文档；涉及 Agent 再读 AI Agent Spec。按 document-map.md 传播真实变化。仅在首次实现或范围/事实变化时执行 Coding Readiness；同一未变化范围复用有效结论。
3. 读取目标前后端代码、生成 Client、测试和必要的 Migration，逐项核实服务端端点、权限、状态、字段、页面接线与运行验证证据。P015 是静态核查基线，不把旧结论或 operationId 存在当成现时可用证明。
4. 写 tasks/*.md 时沿用现有任务，不重复建档。若任务目录提供维护说明则遵循；否则遵循本 Skill 的任务模板和状态规则，不为满足被忽略路径而新建说明或改忽略规则；负责人已明确批准的单个 tasks/ 文件跟踪例外（如为独立 Spec Review 保留受跟踪快照）按批准范围执行，只放行该文件、不扩大到其他文件。进入编码阶段使用 coding-execution；用户要求审批 Spec 或正式门禁要求时使用 spec-review。

## 阶段连续性与默认路径

用户明确授权开发本 Candidate 后，Spec、独立 Review、Coding Readiness 与编码属于同一次授权内可连续完成的阶段，不要求每完成一个阶段就停下来等待新的用户指令。默认路径是：复用已有有效设计与审批证据 → 检查现有门禁 → 满足即直接实施。

- 已有且未变化的设计结论、负责人审批、独立 Review、Coding Readiness 和 Active 文档证据直接引用，不重复执行，也不重复请求同一范围的批准。
- 高风险任务保留首次必要的独立 Spec Review；评审提出修改后的复核采用差量模式，只核对未关闭问题和受影响章节，不重跑完整审查（见 spec-review）。
- 不存在真实 Blocking 时，不得因普通文档细节、非阻塞建议、措辞优化或属于实施期的测试尚未运行而反复阻断编码。
- 仍然停止的唯一情形：出现真实 Blocking（业务含义、权限、安全、数据库约束或外部契约未定）、需要负责人决定，或请求超出已授权范围。P016 的 Phase 顺序和批次门禁不变。

## 三层就绪状态

| 状态 | 含义 | 允许的动作 |
|---|---|---|
| Gap Ready | 缺口值得继续设计，属于 P015 的核查结论 | 编写 Batch / Child Spec |
| Design Ready | 业务规则、权限、状态、异常及验收已在权威文档确认 | 需要独立设计 Review 时进入 Review；普通项复用已有依据 |
| Coding Ready | 关联事实为 Active、对应 Level 检查无 Blocking、适用的 Review 门槛满足；普通项不要求新增独立 Spec | 核对实施授权后按对应 Phase 实施 |

按需要记录 Candidate 状态、证据、未满足条件和真实依赖；低风险/常规项可在主 Spec 中合并记录共同的 Review/Ready/授权依据，不复制逐项三层表格。P015 `Not Ready` 的真实依赖未解时，不进入依赖它的实施范围；不得以整批“Ready”掩盖实际阻塞，也不得自行补定业务规则来凑 Ready。

## 流程档位（按实际风险判断，缺口类别不等于风险等级）

P015 的 A/B/C/D 是缺口性质分类（D=已有能力回归、A=既有能力接线、B/C=缺口深度），不是执行风险等级。每个子 Candidate 进入 Spec 阶段时按实际影响确定执行档位并在主 Spec 记录一次；触碰权限/租户隔离、Migration、状态机、资金语义、并发/幂等/补偿、文件导入与敏感数据、Agent 写操作、审批边界或关键外部副作用任一项即高档，存疑从高，档位争议由负责人在 Batch Review 时确认。

| 档位 | 典型能力 | Spec 要求 | Review | 验证 |
|---|---|---|---|---|
| 低风险接线 | 复用既有契约、权限与状态语义的只读查询、DTO 字段展示、列表筛选、页面接线 | 用户请求或现有任务记录说明目标、影响、已有依据和可观察验收，不要求独立 Spec | 复用适用 Review，不单独 Spec Review | 开发中定向验证；Phase 收口跑受影响模块测试 |
| 常规扩展 | 业务口径已确认的普通查询扩展、既有状态机内的普通字段写入、简单聚合统计 | 在用户请求、Issue/PR、主 Spec 或现有计划中记录目标、实际影响、验收；仅展开相关权限、错误和测试 | 已批准主 Spec 可统一覆盖；仅在正式门禁要求或关键事实变化时评审 | 定向验证与相关回归 |
| 高风险 | 权限/RLS、Migration、状态机、事务并发/幂等、资金、敏感数据、Agent 写入等 | 必须明确业务不变量、安全/数据边界、失败和恢复、测试验收；当现有主 Spec/Active 文档不足以表达独立复杂决策或实施交接时，才建精简 Child Spec | 保留必要的独立设计 Review、Coding Readiness、负责人决策和独立代码 Review；范围/事实未变化的证据复用 | 真实隔离/负向/失败与并发验证，以及现有 CI 合并门禁 |

三层就绪状态按档位记录：低风险与常规项可在主 Spec 中合并记录 Gap Review 证据、Batch 设计、负责人 Review、Active 文档核对、Coding Readiness 检查和实施授权范围，不为每个接线项重复三层表格或审批。Batch 主 Spec Review 只覆盖其 Spec Review，不自动代表 Coding Readiness、Active 文档门槛或实施授权已满足；已有且未变化的 Review、就绪检查和授权证据直接引用，不重复执行。高风险项逐项三层记录不变。

## 一、编写 Batch 主 Spec

目标 Batch 进入 Spec 阶段时，以 `references/batch-spec-template.md` 创建一份主 Spec。先重新核对每个子 Candidate 的分类、当前实现、既有任务、跨批依赖和 P016 波次；D 项只写回归基线，已有任务仅写链接及剩余验收。

按“已有能力接线 → 查询 → API 扩展 → 普通写操作 → 复杂写操作”分析工作类型；**最终 Phase 名称、顺序、真实依赖和明确放行门槛以 P016 目标 Batch 的现有 Phase 表为准**，不得重排或跳过。门槛逐项适用：低风险/常规项由已批准主 Spec 覆盖时，不因 Phase 切换重复新建 Spec、Review 或请求负责人确认；高风险项保留其真实门禁。同 Phase 按 P016 顺序实施，跨批次只等待真实依赖。

简单接线、查询条件、DTO 字段、详情增强、简单聚合统计和已有组件复用，在业务口径已确认且不改变高风险语义时纳入主 Spec。涉及新状态机、批量、幂等/并发、跨服务、Schema、导入导出、Agent/审批/权限或复杂资金、事务、审计时，先在现有主 Spec 中核对权威设计和真实依赖；仅当出现尚未解决的关键设计问题、复杂边界无法由主 Spec 清楚承载或确需跨会话交接时，才为该范围建立 Child Spec。任何档位都不得猜测未定的业务/安全事实。调用已有 API 也要检查实际副作用，不能凭“已有端点”判简单。

主 Spec 公共部分至少覆盖：目标、范围、Out of Scope、Candidate 对应关系、Phase 顺序及门槛、各子项档位、Child Spec 链接和 Blocker。子 Candidate 内容按流程档位分层，不要求每个子项复制同一套完整设计表格：

- 低风险接线项：四问（修改什么/为什么/依赖什么已有能力/怎样确认完成）+ 契约与权限影响面；整组低风险项可共用一段说明，声明复用的既有契约、权限与状态语义，无需逐项填写「状态机/并发/幂等：不适用」式表格。
- 常规扩展项：展开实际涉及的影响面（OpenAPI/Backend/Frontend/Database、权限、错误状态、测试、验收标准），无关维度直接省略，不虚构设计。
- 高风险项：复用主 Spec 或既有独立设计，只补本次受影响的安全/数据/失败/恢复与验收；确需新 Child Spec 时主 Spec 引用链接，不复制设计。

对实际相关项写清既有事实、计划变化或待决问题；无关项省略，不把待确认写成已批准设计。验收采用输入、操作、可观察结果。

确有必要的新 Child Spec 使用 `references/child-spec-template.md`，只展开本项实际涉及的 Actor/权限、状态、批量/部分失败、幂等/事务/并发、错误/审计/重试、Agent、数据/契约和测试；无关项跳过。规则缺失时写待决问题、权威落点和解阻条件，不猜答案。

完成本次实际需要的任务记录后，检查 Candidate 覆盖、Phase 顺序和依赖。若用户仅要求编写 Spec，到此为止；若用户已明确授权开发本 Candidate，则在授权范围内连续完成必要的设计 Review、Coding Readiness、实施和验证，不因阶段切换要求新指令。低风险/常规项不得被旧 Candidate 分类或模板机械升级；Coding Ready 仍不等于实施授权。编写 Spec 的请求本身不授权修改业务代码。

## 二、负责人 Review

同一 Spec、事实和授权范围未变化且有效时，引用已有 Review/Ready 结论，不重复请求同一审批。进入新的 Phase 时仍满足 P016 为该 Phase 明确规定的门槛；范围或高风险语义改变时只重审受影响部分。评审提出修改后，复核采用差量模式（见 spec-review）：只核对上轮未关闭的问题（必须修改项与 Blocking）和受影响章节，不重跑完整六维审查。Coding Ready 与明确实施授权保持分开。


正式门禁要求或用户要求 Spec Review 时才使用 `spec-review`。按风险对实际设计记录审查：已批准主 Spec 可覆盖普通项；独立 Child Spec 仅审查确需拆分的高风险设计。Major/Blocking 或影响关键事实的意见才阻断；Minor/措辞/非阻塞建议采用差量记录，不触发整份重审。Coding Readiness 与授权仍分别判断，既有有效证据复用。发现业务、契约、状态、权限或代码与稳定文档冲突时，暂停受影响范围并交负责人决定。

## 三、执行已批准的 Batch

用户明确授权开发或要求执行后，按 Level A/B/C 检查当前子项的适用门槛；规则明确的普通项可复用用户请求/Issue/PR 或已有主 Spec 直接实施，不要求新的独立 Spec/Spec Review。高风险项必须满足必要设计、独立 Review 和对应 Readiness。使用 `coding-execution`，按 P016 Phase 顺序连续完成授权范围，普通子项之间不索取新的阶段指令。真实 Not Ready 只阻塞该项及依赖它的实施，不跳过 Phase 真实依赖。

契约变化按“产品事实 → OpenAPI → 生成 Client → Backend → Frontend → Test”执行；数据库结构先完成权威规则与 Migration 设计。前端不能手写请求绕过生成 Client，不能先改代码后补契约，也不能自行扩角色、字段或原型功能。

每完成一个子项，按档位执行检查：高风险项检查 Git diff、相关单元/集成测试、前端 typecheck/lint/必要 build、角色与 Tenant 范围、loading/empty/error/disabled、成功反馈、冲突处理；低风险与常规项执行改动相关的定向验证与既有回归，不为单项重复全量检查。更新任务 Spec 进度，按影响同步权威文档与测试/追踪，不把未跑的验证写成通过。

文档传播只跟随真实语义变化：业务规则变化才动对应 PRD/Domain；公开契约变化同步 OpenAPI、生成 Client、实现和相关测试，Quality/Traceability 仅在验收方法或覆盖关系变化时更新；批次焦点、阻塞或下一步变化才动 P016/CURRENT。仅完成编码步骤且事实未变化时，按需更新现有任务进度，不机械刷新全套文件。

当前 Batch 验证后，列出已完成/未完成 Candidate、Blocker、修改文件、OpenAPI/数据库变化、测试和回归结果、剩余风险及人工验收步骤；批次状态、阻塞或下一步变化时同步 Batch Spec、P016 与 CURRENT。达到交付条件才更新 CHANGELOG。完成当前 Batch 后停止，不自动进入下一批。

## B01 边界示例

B01 的既有顺序是闭环/查询基线、统计、决策证据、单笔写和批量写；历史 Child Spec 与批准记录优先复用。具体状态和真实依赖查 P016，不用本示例强制某个编号新建 Child Spec；本轮已读且未变化的材料不重复读取。
