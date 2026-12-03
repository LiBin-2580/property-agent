---
title: 完整项目文档驱动体系落地计划
plan_id: P001
status: Active
version: 1.21.0
owner: 项目负责人
reviewers:
  - 纵向业务负责人
created_at: 2026-08-04
last_updated: 2026-08-07
scope:
  - 完整 V1 项目文档体系
  - Codex 工作规则
  - 需求追踪与编码就绪门禁
  - 文档维护和变更传播机制
out_of_scope:
  - 具体产品功能代码实现
  - V1 之后的版本升级设计
governing_document: docs/PLANS.md（将在本计划第一阶段建立）
---

# 落地完整项目文档驱动体系

本 ExecPlan 是持续维护的活文档。执行过程中必须同步维护“进度”“发现与意外”“决策日志”和“结果与复盘”。任何新会话应当能够仅凭当前工作区和本计划，理解为什么要做、已经完成什么、下一步是什么，以及如何验证结果。

## 1. 目标与最终结果

本计划的目标是在当前工作区建立一套面向完整 V1 产品交付的文档驱动开发体系。该体系不以 MVP 或快速原型为目标，也不通过合并或删减核心文档降低维护成本，而是优先保证产品需求、业务规则、交互设计、系统架构、API、Agent 行为、质量要求和实施进度能够被人类与 Codex 一致理解。

计划完成后应当达到以下可观察结果：

1. 项目拥有完整、职责清晰、状态可识别的固定文档和过程文档目录。
2. 每类事实只有一个权威来源，文档冲突时能够判断应该检查哪一份文档。
3. 完整 V1 的需求可以追踪到页面、领域规则、API、Agent、验收标准和测试案例。
4. Codex 在开始任务前能够根据任务类型读取正确的文档，不依赖聊天记忆自行补全高风险业务规则。
5. 文档未达到编码就绪条件时，核心业务实现不能启动。
6. 文档或需求变化后，可以沿固定传播路径更新受影响的设计、契约、测试和进度信息。

## 2. 当前工作区状态

执行计划创建时，工作区 `D:\Development\summer_holiday\项目二` 尚未形成正式项目结构，仅存在空的 `.claude/` 和 `temp/` 目录，也未检测到可用的 Git 仓库。

当前尚未提供具体产品的业务背景、用户角色、完整 V1 范围、技术栈和两名成员的职责。因此，第一阶段可以建立规则、模板和目录；产品内容进入 Active 状态前，必须通过正式的需求梳理补齐真实信息，不得由 AI 凭空生成项目事实。

## 3. 工作范围

本计划负责建立并逐步完成以下项目入口与协作文档：

- `AGENTS.md`
- `README.md`
- `CONTRIBUTING.md`
- `.env.example`
- `CHANGELOG.md`

本计划负责建立并逐步完成以下稳定项目文档：

- `docs/00-index.md`
- `docs/01-project-context.md`
- `docs/02-v1-prd.md`
- `docs/03-product-design.md`
- `docs/04-domain-model.md`
- `docs/05-system-design.md`
- `docs/06-api-contract.yaml`
- `docs/07-ai-agent-spec.md`
- `docs/08-quality-spec.md`
- `docs/09-delivery-plan.md`
- `docs/CURRENT.md`
- `docs/PLANS.md`
- `docs/traceability-matrix.md`

本计划负责建立以下过程文档目录和模板：

- `docs/features/`
- `docs/plans/active/`
- `docs/plans/completed/`
- `docs/decisions/`
- `.agents/skills/product-doc-driven-design/`

本计划不负责直接实现具体产品功能。完整 V1 文档通过编码就绪评审后，各里程碑和复杂功能应分别创建后续 ExecPlan 驱动代码实现。

## 4. 核心原则

### 4.1 完整 V1，而非 MVP

所有稳定项目文档必须覆盖计划正式交付的完整 V1，包括完整用户角色、业务闭环、页面与状态、领域规则、接口、Agent 能力、异常处理、质量要求和交付里程碑。未来升级内容可以记录，但不得替代当前 V1 的完整定义。

### 4.2 不删除核心文档

本计划保留已经确认的完整文档体系。不同文档可以引用同一个需求编号，但不得复制并分别维护同一事实。

### 4.3 按事实类型确定权威来源

- 产品定位与长期边界以 `docs/01-project-context.md` 为准。
- V1 范围、功能需求和产品验收目标以 `docs/02-v1-prd.md` 为准。
- 页面、用户流程和交互状态以 `docs/03-product-design.md` 为准。
- 实体、状态机和业务不变量以 `docs/04-domain-model.md` 为准。
- 架构、模块和工程约束以 `docs/05-system-design.md` 为准。
- HTTP API 字段和协议以 `docs/06-api-contract.yaml` 为准。
- Agent 行为、工具权限和降级机制以 `docs/07-ai-agent-spec.md` 为准。
- 质量门禁、测试和验收方法以 `docs/08-quality-spec.md` 为准。
- 里程碑和总体交付顺序以 `docs/09-delivery-plan.md` 为准。
- 当前项目进度以 `docs/CURRENT.md` 为准。
- 当前复杂任务的实施状态以活跃 ExecPlan 为准。
- 已完成并可交付的用户变化以 `CHANGELOG.md` 为准。
- 代码、测试和 Migration 描述当前实际实现；稳定文档描述经过确认的期望行为。二者冲突时必须报告，不得默认为任意一方正确。

### 4.4 文档状态控制

所有 Markdown 稳定文档必须包含统一元数据，至少记录：

- 标题；
- 状态；
- 版本；
- 负责人；
- Review 人；
- 最后更新时间；
- 最后复核时间；
- 权威事实范围；
- 关联文档。

文档状态只允许使用：`Draft`、`Review`、`Active`、`Superseded`、`Archived`。只有 `Active` 文档可以作为核心业务编码的正式依据。

### 4.5 全链路编号

体系必须支持并校验以下编号：

- `GOAL-xxx`：项目目标；
- `ROLE-xxx`：用户角色；
- `UC-xxx`：用户场景；
- `FR-xxx`：功能需求；
- `BR-xxx`：业务规则；
- `NFR-xxx`：非功能要求；
- `OOS-xxx`：明确不做；
- `FLOW-xxx`：用户流程；
- `PAGE-xxx`：页面；
- `ENTITY-xxx`：领域实体；
- `STATE-xxx`：业务状态；
- `API-xxx`：API；
- `AGENT-xxx`：Agent 能力；
- `AC-xxx`：验收标准；
- `TEST-xxx`：测试案例；
- `ADR-xxx`：决策记录。

## 5. 目标目录

最终目录至少应达到：

    project-root/
    ├── AGENTS.md
    ├── README.md
    ├── CONTRIBUTING.md
    ├── CHANGELOG.md
    ├── .env.example
    ├── docs/
    │   ├── 00-index.md
    │   ├── 01-project-context.md
    │   ├── 02-v1-prd.md
    │   ├── 03-product-design.md
    │   ├── 04-domain-model.md
    │   ├── 05-system-design.md
    │   ├── 06-api-contract.yaml
    │   ├── 07-ai-agent-spec.md
    │   ├── 08-quality-spec.md
    │   ├── 09-delivery-plan.md
    │   ├── CURRENT.md
    │   ├── PLANS.md
    │   ├── traceability-matrix.md
    │   ├── features/
    │   ├── plans/
    │   │   ├── active/
    │   │   └── completed/
    │   └── decisions/
    ├── .agents/
    │   └── skills/
    │       └── product-doc-driven-design/
    │           ├── SKILL.md
    │           └── references/
    ├── src/
    ├── tests/
    └── migrations/

## 6. 里程碑与实施顺序

### 里程碑 0：确认输入与初始化工作区

目标是获得能够编写真实项目文档的基础输入，并建立可追踪的版本环境。

需要完成：

1. 确认项目名称、一句话定位、目标用户、交付目标和完整 V1 边界。
2. 确认产品是否包含 Agent，以及 Agent 是否拥有写操作能力。
3. 确认前端、后端、数据库、部署和测试技术栈。
4. 确认两名成员的职责和共同 Review 范围。
5. 初始化 Git 仓库并记录初始状态。
6. 确认现有 `.claude/` 和 `temp/` 目录是否需要保留及其用途。

验收条件：关键输入有明确答案；未知内容被登记为待确认问题；Git 可以正常报告状态。

### 里程碑 1：建立项目治理基线

按顺序创建并填充：

1. `AGENTS.md`；
2. `CONTRIBUTING.md`；
3. `docs/PLANS.md`；
4. `docs/00-index.md`；
5. `docs/CURRENT.md`；
6. `README.md` 基础版；
7. `.env.example` 基础版；
8. `CHANGELOG.md` 初始结构；
9. 过程文档目录和模板。

`AGENTS.md` 必须定义任务路由、事实来源、编码就绪规则、禁止自行猜测的高风险领域、验证命令和文档更新规则。`PLANS.md` 必须定义 ExecPlan 的强制章节、进度维护和归档方式。

验收条件：新 Codex 会话能够从 `AGENTS.md` 找到正确文档；两名成员能按照 `CONTRIBUTING.md` 开展协作；ExecPlan 的创建和归档规则明确。

### 里程碑 2：完成产品定义

按顺序完成：

1. `docs/01-project-context.md`；
2. `docs/02-v1-prd.md`。

Project Context 必须覆盖产品定位、目标用户、问题、价值、项目目标、交付约束、长期方向、确认事实、工作假设和待确认问题。

V1 PRD 必须覆盖完整用户角色、所有 V1 用户场景、完整业务闭环、In Scope、Out of Scope、功能需求、业务规则、异常边界、非功能要求、成功指标、黄金演示路径和验收标准。

验收条件：V1 范围完整且不存在影响核心设计的未决问题；两名成员共同 Review；文档状态转为 `Active`。

### 里程碑 3：完成产品设计与领域设计

并行编写、交叉校准：

1. `docs/03-product-design.md`；
2. `docs/04-domain-model.md`。

Product Design 必须覆盖信息架构、导航、全部 V1 页面、主流程、异常流程、加载状态、空状态、错误状态、权限拒绝状态和状态相关操作。

Domain Model 必须覆盖术语、实体、字段、枚举、关系、聚合、数据所有权、状态机、转换条件、业务不变量、删除归档、历史审计和幂等规则。

验收条件：每个用户场景都有可执行流程；每个状态转换都有操作者、条件、下一状态和副作用；页面操作与领域状态机不存在冲突；文档状态转为 `Active`。

### 里程碑 4：完成系统与接口设计

按顺序完成：

1. `docs/05-system-design.md`；
2. `docs/06-api-contract.yaml`。

System Design 必须覆盖技术栈、系统边界、模块划分、依赖方向、鉴权、权限校验、数据访问、外部服务、错误处理、日志审计、缓存、存储、Migration、性能安全基线、测试边界和部署结构。

OpenAPI 必须覆盖完整 V1 计划内接口，包括权限、参数、请求体、响应、枚举、错误码、分页、排序、幂等和示例。

验收条件：模块职责没有明显重叠；API 能够通过 OpenAPI 校验；前后端可以根据契约独立实现；文档状态转为 `Active`。

### 里程碑 5：完成 Agent 规格

如果产品包含 Agent，完成 `docs/07-ai-agent-spec.md`。该文档必须覆盖目标、业务职责、禁止事项、触发条件、输入输出 Schema、工具、工具权限、人工确认、流程、超时、重试、低置信度处理、降级、安全、审计、固定 eval、效果指标、成本和时延。

还必须记录模型版本、Prompt 版本、工具 Schema 版本和模型升级回归要求。

验收条件：每个 Agent 写操作都有明确权限和人工确认策略；失败不会破坏业务不变量；固定 eval 可以重复运行；文档状态转为 `Active`。

### 里程碑 6：完成质量体系与需求追踪

按顺序完成：

1. `docs/08-quality-spec.md`；
2. `docs/traceability-matrix.md`。

Quality Spec 必须定义 Definition of Done、构建与静态检查、单元测试、集成测试、契约测试、状态机测试、权限测试、Migration 测试、Agent eval、异常降级测试、回归测试和人工验收。

Traceability Matrix 必须把每个 `FR` 映射到相关 `BR`、`PAGE/FLOW`、`ENTITY/STATE`、`API`、`AGENT`、`AC` 和 `TEST`。不涉及某类设计时必须显式写明“不适用”，不能留空让 AI 猜测。

验收条件：每个 V1 需求都有验收标准和测试责任；所有高风险业务规则均有测试映射；追踪矩阵不存在无法解释的缺口；文档状态转为 `Active`。

### 里程碑 7：完成交付计划与编码就绪评审

完成并激活 `docs/09-delivery-plan.md`，把完整 V1 按可独立验收的纵向业务增量拆分为里程碑。每个里程碑必须包括业务目标、前置依赖、范围、负责人、影响文件、API、Migration、交付物、自动检查、人工验收、回归范围和完成定义。

随后执行编码就绪评审：

1. 检查全部稳定文档的状态和 Review 记录；
2. 检查文档链接和编号唯一性；
3. 检查追踪矩阵覆盖率；
4. 检查页面操作、状态机、API 和 Agent 权限的一致性；
5. 检查全部阻塞问题是否关闭；
6. 为第一个交付里程碑创建独立 ExecPlan；
7. 更新 `docs/CURRENT.md`。

验收条件：完整 V1 的所有需求达到 `Ready`，或有明确批准的延期记录；不存在会影响数据库、状态机、权限、API 或 Agent 写操作的未决问题；第一个实现计划可以独立执行。

## 7. 编码就绪门禁

任一核心功能只有同时满足以下条件才能进入实现：

1. 关联 PRD 条目为 `Active`；
2. 用户流程和页面状态已定义；
3. 领域实体、业务规则和状态转换已定义；
4. 权限边界已定义；
5. API 契约已确定，或明确标记不涉及 API；
6. Agent 行为已确定，或明确标记不涉及 Agent；
7. 验收标准可观察；
8. 测试案例和回归范围已确定；
9. 追踪矩阵对应行状态为 `Ready`；
10. 复杂任务已经创建 ExecPlan；
11. 不存在未解决的阻塞级问题。

如果缺失信息会影响数据库结构、权限、状态机、外部接口或 Agent 写操作，Codex 必须停止核心实现并报告冲突。低风险展示细节可以采用明确记录的临时假设，但不得改变已确认业务含义。

## 8. 变更传播规则

需求变化必须依次检查：

    V1 PRD
    → Product Design / Domain Model
    → System Design / API / Agent Spec
    → Quality Spec
    → Traceability Matrix
    → Delivery Plan / ExecPlan
    → 代码和测试
    → CURRENT / CHANGELOG

状态机变化必须检查 Product Design、API、Agent 权限和状态机测试。API 变化必须先更新 OpenAPI，再更新生成类型、实现和契约测试。重大技术或业务选择必须创建 Decision，并同步更新受影响的稳定设计文档。

## 9. 验证方案

文档体系建立后至少执行以下验证：

1. 检查目标目录和必需文件是否存在；
2. 检查所有稳定 Markdown 是否包含统一元数据；
3. 检查文档状态是否只使用允许值；
4. 检查内部文件链接是否有效；
5. 检查需求编号是否唯一；
6. 检查追踪矩阵中所有 `FR` 是否关联至少一个 `AC` 和 `TEST`；
7. 检查 OpenAPI 是否能够通过规范校验；
8. 检查 `AGENTS.md` 中的命令是否与 README 和项目脚本一致；
9. 模拟一个全新 Codex 会话，验证它能找到当前里程碑、相关事实来源和允许修改范围；
10. 模拟一次需求变化，验证受影响文档能够沿变更传播规则被识别。

后续应将能够自动化的检查收敛为单一验证命令，例如 `npm run verify`、`make verify` 或与最终技术栈匹配的等价命令。技术栈确定前，本计划不虚构具体命令。

## 10. 风险与应对

### 风险一：大量模板存在，但内容长期为空

应对方式：文档只有在核心内容完整、完成 Review 且通过依赖检查后才能转为 `Active`。空模板不得被视为编码依据。

### 风险二：同一事实在多份文档中被重复维护

应对方式：`00-index.md` 明确每份文档的权威事实范围；其他文档只通过编号和路径引用，不重新定义。

### 风险三：AI 为了继续任务自行填补关键业务规则

应对方式：`AGENTS.md` 明确高风险阻塞条件；追踪矩阵中空白必须标记为“未定义”或“不适用”；数据库、权限、状态机、外部接口和 Agent 写操作不得依靠未确认假设。

### 风险四：文档完成后迅速落后于代码

应对方式：完成定义包含文档同步；PR Review 检查文档影响；自动化检查覆盖 OpenAPI、编号、链接和追踪矩阵；`CURRENT.md` 记录最后验证的提交。

### 风险五：为了完整而提前设计 V1 之外的升级内容

应对方式：完整覆盖正式交付的 V1；升级设想进入 Future Backlog 或 Out of Scope，不作为当前实现约束。

## 11. 进度

- [x] 2026-08-04：确认采用完整项目文档体系，不以 MVP 或精简文档为目标。
- [x] 2026-08-04：确认保留稳定文档、控制文档和按需过程文档。
- [x] 2026-08-04：确定增加统一元数据、全链路编号、需求追踪矩阵和编码就绪门禁。
- [x] 2026-08-04：创建本落地 ExecPlan。
- [x] 2026-08-04：开始执行里程碑 0，并在工作区初始化 Git 仓库；默认分支为 `main`，当前尚无提交。
- [x] 2026-08-04：确认 `.claude/` 和 `temp/` 当前均为空目录；在用途得到确认前予以保留，不擅自删除。
- [x] 2026-08-05：确认产品暂定名为“物业 Agent”，2026 年 9 月 5 日用于比赛交付，之后继续用于商务推广。
- [x] 2026-08-05：确认 Web 产品、前后端分离、小米 `mimo-v2.5`；具体技术栈明确延后到 System Design 阶段决策。
- [x] 2026-08-05：确认采用多租户逻辑底座并限制 V1 为单 Tenant 单小区，形成 `ADR-001`。
- [x] 2026-08-05：确认项目负责人承担产品与技术总体责任，纵向业务负责人独立负责纵向业务功能、核心 Review 和回归验证。
- [x] 2026-08-05：确认采用 Feature Branch、禁止直推 `main`、代码 PR 需另一人 Review 的推荐 Git/PR 规则。
- [ ] 创建完整目标目录；Git 初始化、治理目录和过程文档目录已经完成，产品代码目录将在技术栈确认后建立。
- [x] 2026-08-04：创建 `AGENTS.md`、`docs/PLANS.md`、`docs/00-index.md` 和 `docs/CURRENT.md`。
- [x] 2026-08-04：创建 README、协作规范、环境变量契约和 Changelog 基础版；需要项目负责人确认的字段保持 Draft。
- [x] 2026-08-04：创建 Feature Spec、ExecPlan 和 Decision 模板。
- [x] 2026-08-04：按照 skill-creator 规范创建并验证项目级 `product-doc-driven-design` Skill。
- [x] 2026-08-05：完成里程碑 1：项目治理基线。
- [x] 2026-08-05：在 `AGENTS.md` 中加入 GitHub 成熟方案检索与复用规则，要求评估适配性、许可证、安全和维护状态，并记录来源与验证结果。
- [x] 2026-08-05：精简 `AGENTS.md`，保留硬规则和任务路由，将完整门禁、文档职责和变更传播细则下沉到现有权威文件，并把活跃 ExecPlan 调整为按需读取。
- [x] 2026-08-05：完成 Agent 路由审计，将压缩后的分组路由改为逐项权威来源映射，并补充跨类型任务、未知任务和项目级 Skill 的兜底路由。
- [x] 2026-08-05：进入里程碑 2，依据现有 Active 材料创建 `docs/01-project-context.md` Draft，登记目标、边界、假设、Blocking 和 Review 条件。
- [x] 2026-08-05：找到并读取 `temp/物业Agent产品Idea文档.md` 定稿 v2.0，将问题空间、核心闭环、产品边界和 L1/L2/L3 人机协作方向纳入 Project Context Draft。
- [x] 2026-08-05：项目负责人确认 L1/L2/L3 Agent 风险分级，创建并激活 `ADR-002`，同步统一 `AGENTS.md`、`README.md` 和 Project Context 表述。
- [x] 2026-08-06：确认直接用户、业务参与方式、痛点优先级、黄金场景、比赛成功结果和商业数字处理规则，将 Project Context v0.4.0 推进到 Review。
- [x] 2026-08-06：Codex 受项目负责人委托完成 Project Context 独立 Review，修正显式假设的使用边界，确认无 Blocking 并转为 Active v1.0.0。
- [x] 2026-08-06：项目负责人接受业主入口、账单、报修、催缴、客服、权限、数据和容量八项推荐方案，创建 V1 PRD Draft v0.1.0。
- [x] 2026-08-06：项目负责人确认 `BLK-PRD-001` 至 `BLK-PRD-008` 的推荐方案，完成需求与验收传播，V1 PRD 进入 Review v0.2.0。
- [x] 2026-08-06：创建 GitHub 私有仓库 `旧仓库/property-agent`，配置 SSH `origin`，建立仓库级 `.gitignore`；`其他维护者` 已接受邀请并获得 `write` 权限。
- [x] 2026-08-06：V1 PRD 独立 Review 完成；修正三处非争议一致性问题，项目负责人确认财务领域 L2 动作仅允许 `ROLE-003` 审批，关闭 `BLK-PRD-009`，PRD 转为 Active v1.0.0。
- [x] 完成里程碑 2：产品定义。
- [x] 2026-08-06：创建 Product Design 与 Domain Model，项目负责人确认工单终止、正式账单取消和 L2 审批生命周期规则；关闭三组对应 Blocking，完成交叉校准与独立 Review，两份文档转为 Active v1.0.0。
- [x] 完成里程碑 3：产品与领域设计。
- [x] 2026-08-06：创建 System Design Draft v0.1.0，完成技术栈、模块边界、认证授权、RLS 租户隔离、事务幂等、异步任务、文件、Model Gateway、测试和部署推荐方案，登记 `BLK-SYS-001` 至 `BLK-SYS-008`。
- [x] 2026-08-06：项目负责人确认独立多 Agent Runtime；创建并激活 `ADR-003`，System Design 修订为 Draft v0.2.0，关闭 `BLK-SYS-002`，补充 LangGraph Subgraph、Java Tool API、Outbox + HTTP 通信和消息中间件延后边界。
- [x] 2026-08-06：项目负责人确认 JDK 17 与 Python 3.13.14，创建并激活 `ADR-004`；System Design 修订为 Draft v0.3.0，补充 Redis 候选用途、V1 替代方案和后续引入触发条件。
- [x] 2026-08-06：项目负责人确认 V1 不引入 Redis，创建并激活 `ADR-005`；System Design 修订为 Draft v0.4.0，Redis 不再属于 `BLK-SYS-009` 的待确认项。
- [x] 2026-08-06：项目负责人确认一个 Vue 项目承载物业管理、维修和业主三个 Web 路由分区，创建并激活 `ADR-006`；System Design 修订为 Draft v0.5.0。
- [x] 2026-08-06：项目负责人确认 Vue 3 TypeScript 前端技术栈以支持 AI Coding，创建并激活 `ADR-007`；System Design 修订为 Draft v0.6.0。
- [x] 2026-08-06：项目负责人确认 Spring Boot 模块化 Java 后端栈，创建并激活 `ADR-008`；System Design 修订为 Draft v0.7.0。
- [x] 2026-08-06：项目负责人确认 PostgreSQL 18.x 与共享 Schema RLS 租户隔离，创建并激活 `ADR-009`；System Design 修订为 Draft v0.8.0，关闭 `BLK-SYS-003`。
- [x] 2026-08-06：项目负责人确认 Outbox、幂等内部 HTTP 与 V1 不引入 RabbitMQ/Kafka，创建并激活 `ADR-010`；System Design 修订为 Draft v0.9.0，关闭 `BLK-SYS-009`。
- [x] 2026-08-06：项目负责人确认比赛部署、文件限制、RPO/RTO 与服务端 Session 方案，创建并激活 `ADR-012`；关闭全部 System Design Blocking，完成交叉校准并进入 Review v0.12.0。
- [x] 2026-08-06：opencode 受项目负责人委托完成 System Design 独立 Review，未发现新增 Blocking，顺手修正技术栈表标注与架构图任务表归属表述，文档转为 Active v1.0.0；里程碑 4 剩余 OpenAPI 契约编写。
- [x] 2026-08-07：创建 `docs/06-api-contract.yaml` Draft v0.1.0：覆盖管理端、维修端、业主端、后台任务管理入口与内部 Agent 工具/Runtime 共 123 个路径、140 个操作；73 个 FR 全部显式引用，OpenAPI 3.1 规范校验通过；登记 `BLK-API-001` 至 `BLK-API-003` 与五项展示级假设。
- [x] 2026-08-07：创建 `docs/07-ai-agent-spec.md` Draft v0.1.0：定义统一模型约束、工具执行管线与 L1/L2/L3 风险门禁、超时重试低置信度降级、客服/维修/财务追缴三个 Subgraph 规格、Orchestrator 顶层路由与 US-010 黄金场景流转、工具权限总表、固定 eval 清单与效果指标、成本时延基线、模型/Prompt/Schema 版本管理；提出内部服务认证方案（HMAC + 时间戳 + Nonce）与催缴函草稿承载方案（DAY_30 提醒记录 `DRAFT_LETTER`）以解决 `BLK-API-002` 与 `BLK-API-003`；契约同步补充 `DRAFT_LETTER` 枚举。
- [x] 2026-08-07：项目负责人确认 `BLK-AGT-002` 至 `BLK-AGT-005` 四项方案：服务间认证 HMAC 方案（创建并激活 `ADR-013`）、催缴函草稿承载方案、效果指标与成本时延基线、`send-reminder` 双入口语义；契约升级 v0.2.0 冻结 `serviceAuth` 描述与催缴函审批载荷，关闭 `BLK-API-002/003`（登记 x-resolved）并通过 OpenAPI 校验；AI Agent Spec 升级 Review v0.2.0。
- [x] 2026-08-07：opencode 受项目负责人委托完成 AI Agent Spec 独立 Review，逐项校准 PRD、Domain Model、System Design、ADR-002/003/013 及 API Contract，未发现新增 Blocking；关闭 `BLK-AGT-001`，`docs/07-ai-agent-spec.md` 转为 Active v1.0.0；里程碑 5 完成。
- [x] 2026-08-07：opencode 受项目负责人委托完成 API Contract 独立 Review，逐项校准 Active PRD、Domain Model、System Design、Agent Spec、ADR-002/003/013，确认权限、状态机、幂等、serviceAuth 全部一致，展示级假设 API-ASM-001~005 已确认；关闭 `BLK-API-001`，`docs/06-api-contract.yaml` 转为 Active v1.0.0；里程碑 4 完成。
- [x] 完成里程碑 4：系统与接口设计。
- [x] 完成里程碑 5：Agent 规格。
- [x] 2026-08-07：创建 `docs/08-quality-spec.md` Draft v0.1.0：DoD 三级（变更/功能/里程碑）、测试层级与 CI 门禁、九个状态机测试、权限与租户隔离测试、Migration 测试、Agent eval 门禁、异常降级测试、端到端与黄金场景、性能容量、人工验收流程、AC/NFR 到 TEST 映射与测试编号体系；登记 `BLK-QS-001` 至 `BLK-QS-003`（其中 QS-002/003 为实现门禁）。
- [x] 2026-08-07：创建 `docs/traceability-matrix.md` Draft v0.1.0：73 个 `FR` 全部映射 `BR`、`PAGE/FLOW`、`ENTITY/STATE`、`API`、`AGENT`、`AC`、`TEST`，覆盖 10 个 `US` 与 14 个 `NFR`，全部“不适用”显式声明；登记 `BLK-TM-001` 至 `BLK-TM-003`。
- [x] 2026-08-07：项目负责人确认 `BLK-TM-002`（三个无独立 AC 的 FR 采用人工验收与端到端抽查覆盖）；Claude Code 受项目负责人委托完成 Quality Spec 与 Traceability Matrix 独立 Review，未发现新增 Blocking；关闭 `BLK-QS-001`、`BLK-TM-001`、`BLK-TM-003`，矩阵 87 行状态更新为 `Ready`，两份文档转为 Active v1.0.0。
- [x] 完成里程碑 6：质量体系与需求追踪。
- [x] 2026-08-07：创建 `docs/09-delivery-plan.md` Draft v0.1.0（M1—M9 纵向业务增量拆分，含业务目标、前置依赖、范围、负责人、影响文件、API、Migration、交付物、自动检查、人工验收、回归范围与完成定义），登记 `BLK-DEL-001` 至 `BLK-DEL-003`。
- [x] 2026-08-07：项目负责人确认里程碑拆分、按业务纵向链路分工（项目负责人：基础与账单+催缴链路及 Agent 底座；纵向业务负责人：客服+报修链路）与 4 周排期，关闭 `BLK-DEL-002`；Delivery Plan 推进到 Review v0.2.0。
- [x] 2026-08-07：opencode 受项目负责人委托完成 Delivery Plan 独立 Review：73 FR/35 AC/10 US 全覆盖、状态机归属正确、API tag 与 TEST 编号引用有效、无 Blocking；修正 7 处一致性级问题并同步修正 Quality Spec §19/§21 与 Traceability Matrix 两处源头编号（两份文档 bump v1.0.1）；关闭 `BLK-DEL-001`，`docs/09-delivery-plan.md` 转为 Active v1.0.0。
- [x] 2026-08-07：完成编码就绪评审（里程碑 7 步骤 1—5）：全部稳定文档 Active 且 Review 记录完整、文档链接与编号唯一、追踪矩阵 87 行 `Ready`、页面/状态机/API/Agent 权限一致、无未关闭的阻塞级问题（仅剩实现门禁 `BLK-QS-002/003`、`BLK-DEL-003`）。
- [x] 2026-08-07：创建首个实现 ExecPlan `P002-m1-engineering-foundation.md`（M1 工程底座，P002-M1-1 至 P002-M1-6），更新 `docs/CURRENT.md` 与 `docs/00-index.md`。
- [x] 2026-08-07：Claude Code 独立 Review 里程碑 7 全部文档变更（Delivery Plan v1.0.0、Quality Spec/矩阵 v1.0.1、CURRENT v1.22.0、00-index v1.19.0、P001 v1.20.0、P002）：73 FR/35 AC/10 US 全覆盖、九个状态机归属正确、TEST 编号引用有效、v1.0.1 修正彻底、进度表述一致、元数据合规、无未传播变更；结论为通过，无 Blocking、无一致性级问题。
- [x] 完成里程碑 7：交付计划和编码就绪评审。
- [x] 为第一个产品实现里程碑创建独立 ExecPlan（P002，M1 工程底座）。

## 12. 发现与意外

- 发现：当前工作区尚未形成正式项目结构，也没有可用 Git 仓库。
  证据：执行计划创建前检查工作区，仅发现空的 `.claude/` 和 `temp/` 目录；`git status` 返回“not a git repository”。2026-08-04 已执行 `git init`，当前为无提交的 `main` 分支。
- 发现：当前没有足够的真实业务输入来把产品类文档直接写成 Active。
  影响：可以先建立治理规则和模板，但 Project Context、PRD、领域模型等必须通过后续需求梳理填充真实内容。
- 发现：Git 初始化时出现无法访问用户级全局 ignore 文件 `C:\Users\LB\.config\git\ignore` 的权限警告。
  影响：Git 仓库已成功初始化，当前状态检查可用；后续建立仓库级 `.gitignore`，不依赖该用户级文件。
- 发现：skill-creator 的元数据生成脚本在 Windows 默认 GBK 环境下无法读取包含中文的 UTF-8 `SKILL.md`。
  证据：首次生成报告 `UnicodeDecodeError`；改用 Python `-X utf8` 后成功创建 `agents/openai.yaml`，`quick_validate.py` 验证通过。
- 历史发现：工作区最初未发现计划中引用的物业 Agent Idea 原始文档；随后已在 `temp/物业Agent产品Idea文档.md` 找到定稿 v2.0，并于 2026-08-06 完成关键确认。
  当前影响：该阻塞已经解除，Project Context 已通过独立 Review 并转为 Active。
- 历史发现：`AGENTS.md` 曾将 Agent 定位为“协助”，`README.md` 曾将其描述为“自动完成”。
  当前影响：项目负责人已采用 L1/L2/L3 风险分级统一两种表述，该冲突已经解除；具体动作分级仍由 PRD、Domain Model 和 Agent Spec 确认。
- 发现：Idea 定稿 v2.0 明确提出 `L1 自动执行 / L2 人工审批 / L3 人工处理`，可以统一“自动完成”和“协助处理”两种表述。
  影响：产品可采用按风险分级的人机协作定位，但具体动作分级仍须项目负责人确认并在后续 Agent Spec 中逐项定义。
- 发现：Idea 中包含行业规模、人力占比、收缴率、效率提升和商业收益等数字，但未附来源或试点基线。
  影响：这些数字只能作为待验证商业假设，不能直接成为 Active 项目事实、验收指标或对外承诺。
- 发现：联网核验未找到 Idea 中市场规模、人力占比、人员缺口、收缴率、生存红线和行业毛利率等数字的可靠、同口径且足够新的原始依据；国家层面现行行政法规的官方名称仍为《物业管理条例》。
  影响：相关数字和“法规已经更名”的表述不纳入项目事实；《民法典》中物业信息公开、合理催缴和禁止断水断电催费的规定作为后续业务与合规设计边界。
- 发现：成熟物业管理系统通常把房屋/联系人、工单、账单与缴费作为相互关联但职责独立的模块；通用工单系统也会区分待处理、处理中、等待反馈和已解决等阶段。
  影响：V1 PRD 采用独立业务边界和关联时间线，但不复制外部实现；本项目的风险分级、催缴和多 Agent 规则仍以 Active 项目事实为准。
- 发现：V1 PRD 的 `FR-AGT-005` 允许经理审批全部 L2 动作，但恢复催缴相关的 `FR-COL-008`、风险基线、`BR-017`、`AC-020` 和黄金场景均要求财务批准。
  当前影响：项目负责人已确认财务领域 L2 动作仅允许 `ROLE-003` 审批，冲突已在 PRD 和 Domain Model 中关闭；后续 API 授权不得降低该边界。
- 发现：Active PRD 已定义工单支持取消/驳回、账单存在取消统计口径、L2 审批会过期或退回，但没有确定这些动作的完整操作者、前置状态和后续处理。
  当前影响：项目负责人已确认三组规则，Product Design 与 Domain Model 已关闭对应 Blocking、完成交叉校准并转为 Active。
- 发现：V1 验收容量和双人交付周期不需要微服务、独立消息队列或强制缓存；账单取消等规则反而要求可靠的跨模块单事务。
  影响：System Design 采用模块化单体，同一后端制品以 API/Worker 两种角色运行，以 PostgreSQL 承载事务、会话和持久化任务；架构选择已确认，精确依赖和锁文件下沉到代码初始化门禁。
- 发现：MiMo 官方文档已明确 `mimo-v2.5` 支持 OpenAI-compatible Chat Completions、函数调用和 JSON mode，但项目尚未使用真实密钥验证图片输入、超时、限流和错误响应。
  影响：System Design 固定 Model Gateway、结构化输出校验和人工降级边界；真实密钥联调保留为 Agent 实现门禁，不再阻塞架构文档激活。
- 发现：API Contract 编写时确认服务间认证（Header/签名格式、时间窗口、重放防护）与催缴函草稿资源形态属于 Agent Spec 与契约交叉区域，已登记为 `BLK-API-002` 与 `BLK-API-003`，不自行冻结。
  影响：契约 Draft 已通过规范校验，但转 Active 前需项目负责人 Review 与 Agent Spec 交叉校准。
- 发现：Delivery Plan 独立 Review 时发现 `TEST-AGENT-004`（承诺争议与催缴函草稿）被误引到报修链路（Quality Spec §19 AC-032、矩阵 FR-WO-006/US-004 行），而财务追缴里程碑漏引；同时 Quality Spec §21 契约测试索引遗漏 `TEST-CON-005`。
  影响：已同步修正 Quality Spec 与 Traceability Matrix（bump v1.0.1），Delivery Plan M5/M7 的 eval 引用一并纠正；后续任何文档引用 TEST 编号必须以 Quality Spec §21 为唯一来源复核。
- 发现：交付计划负责人分工初稿建议按模块拆分，项目负责人反馈后改为按业务纵向链路分工（纵向业务负责人：客服+报修；项目负责人：基础+账单+催缴+Agent 底座），更符合 CONTRIBUTING.md 纵向模块原则。
  影响：M3—M5 归属纵向业务负责人，M2/M6/M7 与 Agent 底座归属项目负责人；并行窗口（M6∥M3—M5）保持不变。
- 发现：Agent Spec 编写时确认催缴函草稿可承载于 CollectionTask 的 DAY_30 提醒记录（ReminderStatus 新增 `DRAFT_LETTER`），无需新增领域实体或公开端点；服务间认证采用 `X-Service-Id + X-Timestamp + X-Nonce + HMAC-SHA256` 推荐方案（±5 分钟窗口、Nonce 去重、双密钥轮换）。
  影响：契约已同步补充枚举并重新通过校验；两项方案均登记为 `BLK-AGT-002`、`BLK-AGT-003` 等待项目负责人确认，确认前不冻结。
- 发现：2026-08-07 项目负责人确认 `BLK-AGT-002` 至 `BLK-AGT-005` 全部四项方案；HMAC 服务间认证形成 `ADR-013`，催缴函草稿承载与指标基线冻结进契约与 Agent Spec。
  影响：`BLK-API-002/003` 与 `BLK-AGT-002~005` 全部关闭；契约 v0.2.0 与 Agent Spec v0.2.0（Review）交叉校准完成，等待独立 Review 后转 Active。
- 发现：模板提醒存在 Java Worker 默认执行与 Agent `send-reminder` 兜底入口的双入口语义，同一幂等服务防重。
  影响：已登记 `BLK-AGT-005` 等待项目负责人确认双入口语义。
- 发现：单纯在 Java Worker 内自研 Orchestrator 无法直接获得多 Agent Subgraph、持久化 Checkpoint 和 L2 人工中断恢复能力；LangChain4j Agentic 官方仍标记为 experimental。
  影响：项目负责人确认使用独立 Python LangGraph Runtime；Java 保留可信业务执行权，Agent Runtime 不直接访问业务表。
- 发现：Spring Boot 4.1 官方最低支持 Java 17；Python 3.13.14 是 2026 年 6 月 10 日发布的正式维护版本。
  影响：项目负责人指定的 JDK 17 与 Python 3.13.14 版本基线成立；Python Agent 依赖仍须通过安装和最小运行 Spike 验证。

## 13. 决策日志

- 决策：保留完整文档体系，不以减少文档数量作为当前优化目标。
  理由：项目目标是交付完整 V1，并通过详细文档约束 AI Coding，而不是快速验证 MVP。
  日期：2026-08-04。
- 决策：增加独立的 `docs/traceability-matrix.md`。
  理由：需要用可检查的映射证明需求已覆盖设计、接口、验收和测试，降低遗漏风险。
  日期：2026-08-04。
- 决策：文档只有达到 `Active` 才能驱动核心业务编码。
  理由：创建了文件不代表事实已经完整或经过双方确认。
  日期：2026-08-04。
- 决策：按事实类型确定权威来源，不建立跨类型的单一全局优先级。
  理由：产品范围、状态机、API 和当前实现属于不同事实类别，不能由同一文档全局压过其他文档。
  日期：2026-08-04。
- 决策：本计划只负责把项目推进到完整 V1 文档编码就绪，不直接实现产品功能。
  理由：具体代码实施需要在产品事实确认后，由交付里程碑和独立 ExecPlan 驱动。
  日期：2026-08-04。
- 决策：采用多租户逻辑底座，V1 限制为单 Tenant 单小区。
  理由：保留比赛后商务化和客户隔离基础，同时不扩大 V1 多小区功能范围；具体物理数据库隔离方式延后到 System Design 决策。
  日期：2026-08-05。
- 决策：采用前后端分离，但具体技术框架延后到 System Design 阶段确认。
  理由：当前只需要固定系统边界，避免在需求、领域和质量要求尚未完整前过早锁定实现技术。
  日期：2026-08-05。
- 决策：产品大模型使用小米 `mimo-v2.5`，通过统一 Model Gateway 接入。
  理由：产品需要结构化输出、Tool Calling 和多模态理解，同时必须保持业务模块与模型供应商解耦。
  日期：2026-08-05。
- 决策：遇到仓库内无法直接解决的技术、架构或业务设计难题时，主动检索并借鉴 GitHub 成熟方案，但不得以外部实现替代本项目需求事实或绕过技术门禁。
  理由：减少重复造轮子，同时通过适配性、许可证、安全、溯源和验证要求控制盲目复用风险。
  日期：2026-08-05。
- 决策：`AGENTS.md` 只保留全局硬规则和路由入口，`docs/00-index.md`、活跃 ExecPlan 及相关设计文档改为按任务需要读取。
  理由：降低简单任务的固定上下文负担和重复规则冲突风险，同时保留复杂任务的完整治理门禁。
  日期：2026-08-05。
- 决策：Agent 动作采用 `L1 自动执行 / L2 人工审批 / L3 人工处理` 的风险分级，未完成分级的写操作不得自动执行。
  理由：同时保留低风险自动化价值和高风险人工责任，统一“自动完成”与“协助处理”的产品定位。
  日期：2026-08-05。
- 决策：公开行业事实只有在具有可追溯来源、明确口径和数据日期时才进入正式材料；效率与商业收益数字在取得试点基线前只作为目标假设，不进入 V1 硬性验收。
  理由：避免把未经验证的市场宣传数字误写成项目事实或交付承诺。
  日期：2026-08-06。
- 决策：业主只能申请取消工单；处理前由客服或经理确认，处理后仅经理可取消；派单前无效、重复或非服务范围报修可由客服或经理驳回，终止后不可重开。
  理由：避免业主操作直接破坏已开始的维修流程，同时保留处理明显无效报修的入口和完整审计。
  日期：2026-08-06。
- 决策：仅 `ROLE-003` 可取消没有任何缴费相关记录的未缴正式账单；取消同步终止催缴并使相关待审批失效。
  理由：保护账务历史和统计口径，避免通过取消绕过更正轨迹或继续执行失效催缴动作。
  日期：2026-08-06。
- 决策：L2 审批默认 24 小时过期，对象变化立即失效；发起人可撤回待审批请求；退回后创建关联的新请求。
  理由：避免基于陈旧业务快照执行副作用，并保留完整的审批版本和审计链。
  日期：2026-08-06。
- 决策：采用独立 Python LangGraph Runtime 承载客服、维修和财务追缴三个 Agent Subgraph；Java 模块化业务系统通过内部 Tool API 保留权限、状态机、事务和风险门禁。
  理由：获得显式状态图、持久化 Checkpoint、Human-in-the-loop 和崩溃恢复，同时避免把三个 Agent 过早拆成微服务或让 Agent 直接控制业务数据库。
  日期：2026-08-06；详见 `ADR-003`。
- 决策：V1 Java 业务系统使用 JDK 17，Python Agent Runtime 使用 Python 3.13.14。
  理由：采用项目负责人指定且经官方兼容信息验证的稳定运行时基线，统一开发、CI 和部署环境。
  日期：2026-08-06；详见 `ADR-004`。
- 决策：V1 不引入 Redis。
  理由：当前 Session、任务、并发控制和 Agent Checkpoint 均可由关系数据库承担，避免在两人团队和比赛交付期增加无实测必要性的有状态基础设施。
  日期：2026-08-06；详见 `ADR-005`。
- 决策：V1 使用一个 Vue 项目承载物业管理、维修和业主三个 Web 端分区。
  理由：共享基础设施和 API 契约以控制两人团队的重复成本，同时通过独立路由、布局、账号边界和服务端授权保证端间隔离。
  日期：2026-08-06；详见 `ADR-006`。
- 决策：前端采用 Vue 3 + TypeScript + Vite、Vue Router、Pinia、Element Plus 和 npm。
  理由：严格类型与 OpenAPI 生成 Client 可以降低多端契约漂移，并提高 AI Coding 生成、修改和重构代码时的一致性。
  日期：2026-08-06；详见 `ADR-007`。
- 决策：Java 后端采用 Spring Boot 4.1.x、Maven Wrapper、Spring Modulith 2.1.x、MyBatis-Plus 3.5.x 和 Flyway；`ADR-011` 替代原 `ADR-008` 数据访问选择。
  理由：与 JDK 17 和模块化单体边界兼容，为常规 CRUD 减少样板，同时保留复杂 SQL、PostgreSQL RLS、结构校验和数据库版本化的显式控制。
  日期：2026-08-06；详见 `ADR-011`。
- 决策：V1 使用 PostgreSQL 18.x；单实例分离业务库与 Agent Checkpoint 库，业务库使用共享 Schema、显式 Tenant/Community、应用授权与 `FORCE RLS`。
  理由：用原生行级隔离、`SKIP LOCKED` 和 LangGraph PostgreSQL Checkpointer 在一套数据库技术内满足租户安全、任务领取和 Agent 恢复。
  日期：2026-08-06；详见 `ADR-009`。
- 决策：V1 使用 PostgreSQL Outbox、数据库租约、至少一次投递和幂等内部 HTTPS/REST，不引入 RabbitMQ/Kafka。
  理由：以业务事务原子保存任务意图，通过租约、重试和幂等处理网络失败，在当前两个服务边界下避免不必要的 Broker 运维。
  日期：2026-08-06；详见 `ADR-010`。
- 决策：比赛环境采用单机 Linux VM + Docker Compose + Nginx，文件进入私有 S3-compatible 对象存储；认证使用同源服务端 Session + PostgreSQL + HttpOnly Cookie + CSRF；执行既定文件上限及 `RPO ≤ 24 小时、RTO ≤ 4 小时` 恢复基线。
  理由：以可验证的安全、文件和恢复边界支撑比赛交付，同时避免把云厂商配置或未经证明的高可用复杂度固化为 V1 架构。
  日期：2026-08-06；详见 `ADR-012`。

## 14. 结果与复盘

当前已经完成里程碑 1 项目治理基线，建立了文档入口、协作规则、ExecPlan 规范、索引、状态文档、过程模板和项目级 Skill，并确认了项目名称、交付目标、成员职责、Git/PR 规则、前后端分离、多租户逻辑底座和模型供应商。

项目仍处于"未达到核心编码就绪"状态。Project Context、V1 PRD、Product Design、Domain Model、System Design、API Contract、AI Agent Spec、Quality Spec 与 Traceability Matrix 均已完成独立 Review 并转为 Active v1.0.0；里程碑 4 至里程碑 6 均已完成，下一步进入里程碑 7（Delivery Plan 与编码就绪评审）。

里程碑 7 已完成：Delivery Plan 转 Active v1.0.0（M1—M9 纵向业务增量），编码就绪评审通过（无未关闭阻塞级问题），首个实现 ExecPlan P002（M1 工程底座）已创建。本 P001 计划的功能性目标（完整 V1 文档驱动体系 + 编码就绪）已经达成；后续 P001 仅维护进度与复盘，产品实施由 P002 及后续 ExecPlan 驱动，P001 在 M1 验收后可归档。

## 15. 修订记录

- 2026-08-04：创建初版计划。根据已确认方向，采用完整 V1 文档驱动体系，加入追踪矩阵、状态管理和编码就绪门禁。
- 2026-08-05：写入项目负责人确认的产品入口、租户边界、成员职责、Git/PR、前后端分离和 MiMo 模型决策，完成里程碑 1。
- 2026-08-05：补充 GitHub 成熟方案检索与复用规则，明确复用边界、风险评估、来源记录和落地验证要求。
- 2026-08-05：精简 Agent 治理入口，采用最小固定读取加按需文档路由，减少上下文负担和重复规则。
- 2026-08-05：强化按需路由的确定性，为每类项目事实明确唯一入口和跨类型任务兜底规则。
- 2026-08-05：启动里程碑 2，创建 Project Context Draft，并登记原始材料缺失与 Agent 自动化程度冲突。
- 2026-08-05：纳入 Idea 定稿 v2.0，形成 Project Context v0.2.0，并提出 L1/L2/L3 混合定位供项目负责人确认。
- 2026-08-05：确认 L1/L2/L3 混合定位，形成 `ADR-002` 并传播到项目入口、Project Context、当前状态和计划。
- 2026-08-06：完成 Project Context 关键确认和外部事实核验，将文档推进到 Review，等待共同复核。
- 2026-08-06：Codex 受项目负责人委托完成 Project Context 独立 Review，确认无 Blocking，将其激活为 v1.0.0，并进入完整 V1 PRD 编写阶段。
- 2026-08-06：依据已确认的八项推荐方案创建 V1 PRD Draft v0.1.0，完成编号化主体内容并登记八项业务 Blocking。
- 2026-08-06：确认并关闭 V1 PRD 八项业务 Blocking，将决策传播到具体需求、规则和验收，文档推进到 Review v0.2.0。
- 2026-08-06：建立 GitHub 私有远程仓库和纵向业务负责人协作权限；完成首次提交前敏感文件扫描，并明确空仓库初始化后所有修改通过分支和 PR 协作。
- 2026-08-06：启动 V1 PRD 独立 Review，修正三处非争议一致性问题，登记财务领域 L2 审批角色冲突 `BLK-PRD-009`，同步更新计划与当前状态。
- 2026-08-06：项目负责人确认财务领域 L2 动作仅允许 `ROLE-003` 审批；关闭 `BLK-PRD-009`，完成 PRD 独立 Review 与里程碑 2，进入产品设计和领域设计阶段。
- 2026-08-06：创建 Product Design 与 Domain Model Draft v0.1.0，建立页面、流程、实体、状态机、权限不变量及入口映射，登记工单、账单和审批三组 Review Blocking。
- 2026-08-06：项目负责人确认三组状态机规则；完成 Product Design 与 Domain Model 交叉校准和独立 Review，两份文档转为 Active v1.0.0，里程碑 3 完成。
- 2026-08-06：创建 System Design Draft v0.1.0，形成完整技术推荐方案和八项 Blocking，更新文档地图与当前状态，进入项目负责人技术决策阶段。
- 2026-08-06：确认独立 Python LangGraph 多 Agent Runtime，创建 ADR-003 并修订 System Design、README、索引、当前状态和计划；数据库、前端语言和服务通信等其余技术选择继续评审。
- 2026-08-06：确认 JDK 17 与 Python 3.13.14，创建 ADR-004；补充 Redis 适用性评估，保持通信与中间件方案为待确认 Blocking。
- 2026-08-06：确认 V1 不引入 Redis，创建 ADR-005；System Design 升级为 Draft v0.4.0，通信 Blocking 继续保留 Outbox + HTTP 与 RabbitMQ/Kafka 取舍。
- 2026-08-06：确认一个 Vue 项目内的物业管理、维修和业主三个 Web 端分区，创建 ADR-006；System Design 升级为 Draft v0.5.0，补充多端代码、身份、授权与同步边界。
- 2026-08-06：确认 Vue 3 TypeScript 前端栈，创建 ADR-007；System Design 升级为 Draft v0.6.0，补充严格类型、OpenAPI Client 和 AI Coding 约束。
- 2026-08-06：确认 Spring Boot 模块化 Java 后端栈，创建 ADR-008；System Design 升级为 Draft v0.7.0，补充模块检查、JPA/显式 SQL 与 Flyway 约束。
- 2026-08-06：确认 PostgreSQL 18.x 与共享 Schema RLS 租户隔离，创建 ADR-009；System Design 升级为 Draft v0.8.0，关闭 `BLK-SYS-003`。
- 2026-08-06：确认 Outbox、at-least-once、幂等内部 HTTP 和 V1 不引入 RabbitMQ/Kafka，创建 ADR-010；System Design 升级为 Draft v0.9.0，关闭 `BLK-SYS-009`。
- 2026-08-06：项目负责人将数据访问方案由 JPA/Hibernate 调整为 MyBatis-Plus，创建 ADR-011 并替代 ADR-008；System Design 升级为 Draft v0.10.0，MyBatis-Plus 与 Spring Boot 4.1.x 的精确兼容组合继续纳入 `BLK-SYS-001` 验证。
- 2026-08-06：项目负责人明确当前只确定系统架构；将精确 patch、锁文件、真实数据库测试与 MiMo 联调从架构 Blocking 下沉为实现门禁，关闭 `BLK-SYS-001`、`BLK-SYS-007`，System Design 升级为 Draft v0.11.0。
- 2026-08-06：项目负责人确认其余四项 System Design 推荐方案；创建 ADR-012，关闭 `BLK-SYS-004`、`BLK-SYS-005`、`BLK-SYS-006`、`BLK-SYS-008`，完成交叉校准并将 System Design 推进到 Review v0.12.0。
- 2026-08-06：opencode 受项目负责人委托完成 System Design 独立 Review，确认无新增 Blocking 并转为 Active v1.0.0，里程碑 4 进入 OpenAPI 契约编写。
- 2026-08-07：创建 OpenAPI 契约 Draft v0.1.0（123 路径、140 操作、73 个 FR 全部显式引用、规范校验通过），登记 BLK-API-001 至 BLK-API-003 与五项展示级假设，等待项目负责人 Review。
- 2026-08-07：创建 AI Agent Spec Draft v0.1.0，建立统一运行时策略、三个 Subgraph 规格、工具权限总表、固定 eval 与版本管理；提出内部服务认证与催缴函草稿承载方案解决 BLK-API-002/003（待项目负责人确认），契约补充 DRAFT_LETTER 枚举，登记 BLK-AGT-001 至 BLK-AGT-005。
- 2026-08-07：项目负责人确认 BLK-AGT-002 至 BLK-AGT-005 四项方案；创建并激活 ADR-013；契约升级 v0.2.0 冻结 serviceAuth HMAC 方案与催缴函审批载荷，关闭 BLK-API-002/003 并登记 x-resolved，OpenAPI 校验通过；AI Agent Spec 升级 Review v0.2.0。
- 2026-08-07：opencode 受项目负责人委托完成 AI Agent Spec 独立 Review，逐项校准 PRD、Domain Model、System Design、ADR-002/003/013 及 API Contract，未发现新增 Blocking；关闭 BLK-AGT-001，docs/07-ai-agent-spec.md 转为 Active v1.0.0；里程碑 5 完成。
- 2026-08-07：opencode 受项目负责人委托完成 API Contract 独立 Review，逐项校准 Active PRD、Domain Model、System Design、Agent Spec、ADR-002/003/013，确认权限、状态机、幂等、serviceAuth 全部一致，展示级假设 API-ASM-001~005 已确认；关闭 BLK-API-001，docs/06-api-contract.yaml 转为 Active v1.0.0；里程碑 4 完成。
- 2026-08-07：创建 Quality Spec Draft v0.1.0（DoD、测试层级、门禁、AC/NFR 到 TEST 映射、人工验收与 TEST 编号体系，登记 BLK-QS-001~003）与 Traceability Matrix Draft v0.1.0（73 个 FR 双向追踪，登记 BLK-TM-001~003），进入里程碑 6 Review 阶段。
- 2026-08-07：项目负责人确认 BLK-TM-002（人工验收覆盖）；Claude Code 受项目负责人委托完成独立 Review，未发现新增 Blocking；关闭 BLK-QS-001、BLK-TM-001、BLK-TM-003，Quality Spec 与 Traceability Matrix 转为 Active v1.0.0，里程碑 6 完成。
- 2026-08-07：创建 Delivery Plan Draft v0.1.0（M1—M9 纵向业务增量拆分），登记 BLK-DEL-001 至 BLK-DEL-003。
- 2026-08-07：项目负责人确认里程碑拆分、按业务纵向链路分工与 4 周排期，关闭 BLK-DEL-002，Delivery Plan 推进到 Review v0.2.0。
- 2026-08-07：opencode 受项目负责人委托完成 Delivery Plan 独立 Review，无 Blocking；修正 7 处一致性级问题，同步修正 Quality Spec/矩阵源头编号（v1.0.1），关闭 BLK-DEL-001，Delivery Plan 转为 Active v1.0.0。
- 2026-08-07：完成编码就绪评审与 P002（M1 工程底座）ExecPlan 创建，里程碑 7 完成，进入 M1 实施阶段。
- 2026-08-07：Claude Code 独立 Review 里程碑 7 全部文档变更，结论通过（无 Blocking、无一致性级问题），确认项目具备进入 M1 实施条件。
