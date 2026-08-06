---
title: 物业 Agent 项目说明与运行入口
status: Active
version: 0.4.0
owner: 李彬
reviewers:
  - 曾旭辉
last_updated: 2026-08-06
last_reviewed: 2026-08-05
source_of_truth_for:
  - 项目安装与运行入口
  - 开发环境和常用命令入口
related_documents:
  - AGENTS.md
  - docs/00-index.md
  - docs/01-project-context.md
  - docs/05-system-design.md
---

# 物业 Agent

面向 200—500 户住宅小区的 AI 物业运营系统，通过多个 Agent 自动处理低风险重复工作，并协助物业人员审批或接管高风险业务，帮助 3—8 人的物业团队稳定完成业主沟通、报修信息收集、维修派单和物业费追缴。

GitHub 私有仓库：`git@github.com:LiBin-2580/property-agent.git`。

## 项目目标

- 2026 年 9 月 5 日前完成比赛项目交付和演示。
- 比赛结束后继续完善，作为商务推广和产品化基础。
- 当前建设完整 V1，不以一次性演示原型为目标。

## 已确认架构边界

- 采用前后端分离架构。
- 采用多租户逻辑底座。
- V1 每个 Tenant 只开放一个有效小区，不提供多小区管理界面。
- 产品通过 Web 页面使用，不开发独立 App 或小程序。
- 大模型使用小米 `mimo-v2.5` 托管 API。
- Agent 动作采用 `L1 自动执行 / L2 人工审批 / L3 人工处理` 的风险分级；未完成分级的写操作不得自动执行。
- 具体前端框架、后端框架、数据库、ORM、包管理器、测试框架和部署平台在 `docs/05-system-design.md` 阶段评审确认。

## 当前状态

项目治理基线和 GitHub 双人协作入口已经建立；Project Context 已 Active，V1 PRD 正在 Review。后续产品与工程文档尚未完成，因此核心业务编码仍处于 `Not Ready`。

当前活跃计划：`docs/plans/active/P001-full-project-documentation-system.md`。

## 技术栈

已确认：

- 前后端分离；
- Web 产品；
- 小米 `mimo-v2.5`；
- OpenAI-compatible 模型接入方式；
- 模型调用必须经过统一 Model Gateway 和 Agent Orchestrator。

待 System Design 阶段确认：

- 前端框架；
- 后端框架；
- 数据库与 ORM；
- 包管理器；
- 异步任务和文件存储；
- 测试框架；
- 部署平台和统一验证命令。

## 安装、启动与验证

产品代码尚未初始化。具体技术栈确认后，本节必须补充安装依赖、初始化数据库、启动开发环境、类型检查、Lint、测试、Build 和统一验证命令。

在此之前不得虚构或固化具体命令。

## 环境变量

以 `.env.example` 为环境变量契约。真实密钥、Token、账号和生产数据不得提交到仓库。

当前已确定的小米 MiMo 变量：

- `MIMO_API_KEY`
- `MIMO_BASE_URL`
- `MIMO_MODEL`

## 项目负责人

- 产品负责人、技术负责人、最终验收和合并决策：李彬。
- 纵向业务功能实现、核心 PR Review 和回归验证：曾旭辉。
- V1 范围、状态机、权限、API、数据库关键结构、Agent 权限和完成定义必须共同确认。

## 文档入口

- Codex 工作规则：`AGENTS.md`
- 项目文档地图：`docs/00-index.md`
- 当前项目状态：`docs/CURRENT.md`
- 活跃执行计划：`docs/plans/active/`
- ExecPlan 规范：`docs/PLANS.md`
- 重大决策：`docs/decisions/`
