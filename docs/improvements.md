---
title: 产品改进记录
status: Active
version: 1.0.0
owner: 李彬
last_updated: 2026-09-17
source_of_truth_for:
  - 已发现的产品体验问题
  - 改进方案与实施状态
  - 后续优化想法
---

# 产品改进记录

记录在开发、测试、UAT 过程中发现的产品体验问题和改进想法。每条记录包含问题描述、根因分析、方案和实施状态。

---

## IMP-001：Agent 转人工时前端无提示，客服误以为 Agent 故障

**发现日期**: 2026-09-14
**发现场景**: 本地开发调试
**严重程度**: 中（影响客服工作效率和信任度）

### 问题描述

业主发送模糊消息（如"嘿嘿嘿"、"你叫什么"）时，Agent 置信度低于 0.7 走 ESCALATE 路径，创建人工工单但不回复消息。管理端对话详情页没有任何提示，对话状态停留在"待处理"，客服看到一堆未回复消息会认为 Agent 坏了。

### 根因分析

Agent ESCALATE 路径的状态流转：

| 状态字段 | ESCALATE 路径 | ANSWER 路径 |
|---|---|---|
| conversation.status | **不变（OPEN）** | → WAITING_OWNER |
| conversation.processing_state | → RESULT（前端隐藏） | → RESULT（前端隐藏） |
| 消息气泡 | **无** | 有 AGENT 回复 |
| WorkItem | 已创建（但客服看不到） | 不创建 |

`create-work-item` 工具调用只创建了 WorkItem，没有更新 conversation.status。AgentRun 终态回写 processing_state=RESULT，前端在 RESULT 时隐藏标签，导致所有状态指示消失。

### 方案

**后端**：在 `AgentToolController.agentCreateWorkItem` 中，当 `request.type()` 为 `CONVERSATION` 时，调用 `ConversationProcessingStateUpdater.updateStatus()` 把对话状态从 OPEN 改为 WAITING_STAFF。

**前端**：在 `ConversationDetailPage.vue` 的对话头部下方增加条件横幅，当 `status=WAITING_STAFF && controlState=AGENT_ACTIVE && !isTakeover` 时显示：
- 标题："Agent 已转人工"
- 描述："Agent 无法置信地回答该问题，已自动创建人工任务。请人工处理后回复业主。"

**影响范围**：
- `ConversationProcessingStateUpdater` 接口 + 实现新增 `updateStatus` 方法
- `ConversationRepository` 接口 + 实现新增 `updateStatus` 方法
- `AgentToolController` 注入依赖并调用
- `ConversationDetailPage.vue` 增加横幅组件

**预期效果**：
- 对话列表页：状态从"待处理"变为"客服处理中"（已有标签，无需改动）
- 对话详情页：显示 info 横幅提示 Agent 已转人工
- 客服能明确区分"Agent 故障"和"Agent 转人工"

### 实施状态

- [ ] 后端：ConversationProcessingStateUpdater 新增 updateStatus
- [ ] 后端：ConversationRepository 新增 updateStatus
- [ ] 后端：AgentToolController 调用 updateStatus
- [ ] 后端：集成测试
- [ ] 前端：对话详情页横幅
- [ ] 端到端验证

---

## IMP-002：知识库搜索对中文短查询永远返回空，Agent 永远转人工

**发现日期**: 2026-09-14
**发现场景**: 本地开发调试 + 完整链路追踪
**严重程度**: 严重（Agent 咨询功能完全不可用，所有 CONSULTATION 意图均转人工）

### 问题描述

用户问"物业费怎么交"等常见业务问题，Agent 均不回复消息。审计页面显示 Agent Run 全部 SUCCEEDED，work_item 表显示每条消息都创建了 L3_CASE 人工工单，reason="知识库无可验证依据，转人工处理"。

知识库有 2 篇已发布文章（"物业费缴纳方式说明"、"缴费步骤处理流程"），但搜索永远返回空。

### 根因分析（完整链路追踪）

Agent 处理 "物业费怎么交" 的完整链路：

1. **classify_intent**：模型正确分类为 CONSULTATION，actionPlan=ANSWER ✓
2. **validate_decision**：校验通过，writes_allowed=true ✓
3. **route_action**：路由到 knowledge_search ✓
4. **knowledge_search**：调用 Java `/internal/agent-tools/knowledge-search`，query="物业费怎么交 + 对话历史"
5. **Java 搜索失败** → 返回空 → 自动升级 ESCALATE ✗
6. **create_work_item**：创建 L3_CASE 人工工单
7. **finalize**：Agent Run 设为 SUCCEEDED（图正常结束）

**Java 知识库搜索的两条路径都走不通：**

**路径 1 - LIKE 搜索**：`LIKE '%物业费怎么交%'` 在 title 和 content 中查找子串。文章内容是"物业费可通过以下方式缴纳"，不包含"物业费怎么交"这个完整子串 → 返回空。

**路径 2 - N-gram 回退**（LIKE 无结果时触发）：
- 归一化：小写 + 去除非字母数字字符
- 生成字符级三元组（trigram）
- 要求至少 3 个共享三元组（`MIN_SHARED_NGRAMS = 3`）

```
Query "物业费怎么交" 归一化 → {物业费, 业费怎, 费怎么, 怎么交}（4 个三元组）
Article "物业费缴纳方式说明" → {物业费, 业费缴, 费缴纳, 缴纳方, 纳方式, 方式说, 式说明}（7 个三元组）
重叠: 仅 {"物业费"}（1 个）
阈值要求: ≥ 3 个
结果: 不通过！
```

中文短查询（5 个字）和文章标题（8 个字）只共享 1 个三元组，远低于阈值 3。

**额外加剧因素**：`_knowledge_query` 函数（nodes.py:382）会把对话历史拼入检索词。46 条消息的对话中，query 变成 "物业费怎么交 嘿嘿嘿 你是谁 你叫什么..."，进一步稀释三元组匹配。

### 修复方案

**P0 - 降低 n-gram 阈值**（最小改动，立即生效）：

文件 `apps/server/src/main/java/com/propertyagent/server/knowledge/application/KnowledgeSearchServiceImpl.java`

第 29 行：`MIN_SHARED_NGRAMS = 3` → 改为 `MIN_SHARED_NGRAMS = 1`

理由：当查询包含领域锚点词（如"物业费"）且文章也包含该词时，1 个共享三元组已经足够表明主题相关。`sharesDomainAnchor` 已提供了业务主题过滤，不需要再用三元组数量做二次过滤。

**P1 - 优化 `_knowledge_query` 检索词构造**：

文件 `agent-runtime/src/agents/customerservice/nodes.py`

`_knowledge_query` 函数当前拼入对话历史（最多 200 字符），导致检索词被无关消息污染。改为只用当前消息，不拼历史。追问场景的指代词问题（"刚才"、"它"）应在 prompt 层面让模型自行展开，而不是在检索词里拼历史。

**P2 - 优化 n-gram 回退策略**（可选，后续评估）：

- 当唯一领先候选的分数 >= 2 时就返回（当前要求唯一领先且 >= 3）
- 对包含领域锚点词的查询，直接返回包含该锚点的所有候选（按分数排序取 Top-1）

### 实施状态

- [ ] P0：降低 MIN_SHARED_NGRAMS 为 1
- [ ] P1：优化 _knowledge_query 只用当前消息
- [ ] P2：优化 n-gram 回退策略（待评估）
- [ ] 验证：发"物业费怎么交"应收到 Agent 回复气泡

---

## 后续优化想法

以下为已识别但尚未详细规划的改进点，待后续评估优先级和方案：

### 体验优化

- **Agent 回复质量**：当前 eval live P/R = 0.692/0.667 未达 0.90 阈值，需持续优化 prompt 和知识库内容
- **业主端底部导航**：`OwnerLayout.vue` 底部 tab 只有"首页、报修、账单、我的"，没有"对话"入口，业主只能从首页卡片进入对话
- **PAUSED 状态前端映射缺失**：`ConversationControlState` 类型包含 PAUSED，但列表页 `CONTROL_TEXT` 映射未覆盖，会原样显示英文

### 功能增强

- **Agent 转人工原因展示**：当前 create_work_item 的 summary 包含 escalation_reason，但前端不展示。可在横幅中显示具体原因（如"置信度不足"、"涉及敏感话题"）
- **对话列表增加 processingState 列**：当前列表页不显示 processingState，客服需要点进详情才知道 Agent 处理状态
- **批量操作**：对话列表页支持批量标记已解决、批量归还等操作
- **知识库搜索增强**：LIKE 搜索对自然语言查询无效（用户问"物业费怎么交"但文章写"物业费可通过以下方式缴纳"），考虑引入中文分词或向量检索替代字符级三元组

### 技术债

- **Agent Run 卡死 QUEUED**：数据库中存在 9/3 的 QUEUED 状态 Run（11 天未处理），Dispatcher 的 `claimForDispatch` 没有超时清理机制，需要增加死信或超时标记
- **前端状态映射三处重复**：STATUS_TEXT/STATUS_TAG 在 ConversationDetailPage、ConversationListPage、OwnerConversationsPage 三处重复定义，应抽取为共享 composable

---

## IMP-003：Agent 控制页面暂停功能需要手动输入 UUID，演示体验差

**发现日期**: 2026-09-17
**发现场景**: 演示环境准备
**严重程度**: 中（影响演示体验，但功能本身正常）

### 问题描述

Agent 控制页面（PAGE-AGT-002）的暂停功能需要手动输入 scopeId（UUID），用户体验差：

| scopeType | 需要输入 | 用户不知道该填什么 |
|-----------|---------|-------------------|
| AGENT | 预置 UUID | 需要知道客服/维修/催缴 Agent 的固定 UUID |
| OWNER | 业主账号 ID | 需要查数据库获取业主 UUID |
| CONVERSATION | 对话 ID | 需要查数据库获取对话 UUID |
| COLLECTION | 催缴任务 ID | 需要查数据库获取任务 UUID |

演示时需要提前记住这些 UUID，容易出错。

### 根因分析

后端 API 设计为通用的 scopeType + scopeId 模式，支持多种暂停范围。前端直接暴露了 UUID 输入框，没有提供用户友好的选择方式。

### 优化方案

将输入框改成**下拉选择**，根据 scopeType 动态加载对应列表：

| scopeType | 数据来源 | 下拉显示 |
|-----------|---------|---------|
| AGENT | 预置常量（3 个固定值） | 客服 Agent / 维修 Agent / 催缴 Agent |
| OWNER | `GET /api/v1/owner-accounts` | 业主姓名 + 手机号 |
| CONVERSATION | `GET /api/v1/conversations` | 对话 ID(截断) + 业主姓名 |
| COLLECTION | `GET /api/v1/collection-tasks` | 任务 ID(截断) + 业主姓名 |

### 实施状态

- [ ] 前端：修改 AgentControlPage.vue 暂停对话框
- [ ] 前端：添加业主、对话、催缴任务列表数据和加载函数
- [ ] 前端：根据 scopeType 动态切换下拉选择
- [ ] 验证：各类型暂停功能正常

---

## IMP-004：对话列表业务状态转换条件不清晰，用户不知道何时显示什么状态

**发现日期**: 2026-09-17
**发现场景**: 演示环境准备
**严重程度**: 中（功能正常，但用户理解成本高）

### 问题描述

对话列表页面显示的业务状态（待处理/等待业主/客服处理中/已解决）转换条件不直观，用户不知道什么操作会触发状态变化。

### 状态转换规则（当前实现）

| 状态 | 中文 | 触发条件 |
|------|------|----------|
| `OPEN` | 待处理 | ① 新建对话时默认状态；② 业主发送新消息时回到此状态 |
| `WAITING_OWNER` | 等待业主 | Agent 回答了业主问题（reply_kind=ANSWER）后，等待业主下一步操作 |
| `WAITING_STAFF` | 客服处理中 | Agent 无法回答/需要澄清（reply_kind=CLARIFY）后，等待人工介入 |
| `RESOLVED` | 已解决 | 对话已解决（人工标记或系统自动） |

关键转换代码 `MessageSendService.java:211`：
```java
status = (reply_kind == ANSWER) ? WAITING_OWNER : WAITING_STAFF
```

**新消息回归规则**：`WAITING_*` 或 `RESOLVED` 状态下收到新消息，自动回到 `OPEN`。

### 优化方案

1. **前端增加状态说明**：在对话列表页或详情页增加状态图例/tooltip，说明各状态含义和转换条件
2. **状态变更时间线**：在对话详情页展示状态变更历史，让用户看到状态是如何变化的
3. **文档补充**：在产品设计文档中明确记录状态机转换规则

### 实施状态

- [ ] 前端：对话列表页增加状态说明 tooltip
- [ ] 文档：补充状态转换规则到产品设计文档

---

## IMP-005：维修 Agent 决策过程不可见，与人工派单无区别

**发现日期**: 2026-09-17
**发现场景**: 演示环境准备
**严重程度**: 高（Agent 价值无法体现，与无 Agent 无区别）

### 问题描述

维修 Agent 在后端有完整的决策能力（分类、风险判定、人员推荐、派单决策），但：
1. **前端没有展示 Agent 的决策过程**：工单详情页只显示 `riskLevel`，不显示推荐理由、置信度等
2. **演示数据是预置的**：没有触发 Agent 自动处理，无法体现 Agent 价值
3. **用户感知**：经理仍然手动派单，看不到 Agent 做了什么

### Agent 决策能力（后端已实现）

| 字段 | 说明 | 前端是否展示 |
|------|------|-------------|
| `category` | Agent 分类结果（漏水/电路/门锁等） | ❌ 不展示 |
| `risk_level` | 风险判定（NORMAL/EMERGENCY/L3_RISK） | ✅ 展示 |
| `recommendation_reason` | 推荐维修人员的理由 | ❌ 不展示 |
| `classification_confidence` | 分类置信度（0-1） | ❌ 不展示 |
| `recommended_repairer_id` | 推荐的维修人员 | ❌ 不展示 |
| `l3_reason` | L3 高风险原因 | ❌ 不展示 |

### 优化方案

1. **工单详情页增加 Agent 决策卡片**：
   - 分类结果 + 置信度
   - 风险判定 + 理由（L3 时）
   - 推荐维修人员 + 推荐理由
   - 派单决策（自动/审批/人工）

2. **演示数据补充**：
   - 创建一个触发 Agent 处理的演示流程
   - 展示 Agent 自动分类和派单的过程

3. **录屏脚本更新**：
   - 增加 Agent 自动处理的演示环节

### 实施状态

- [ ] 前端：工单详情页增加 Agent 决策卡片
- [ ] 演示：创建触发 Agent 处理的演示数据
- [ ] 文档：更新录屏脚本，加入 Agent 自动处理演示

---

## IMP-006：财务追缴 Agent 功能太少，没有体现 Agent 价值和效率提升

**发现日期**: 2026-09-17
**发现场景**: 演示环境准备
**严重程度**: 高（Agent 价值无法体现，与规则引擎无区别）

### 问题描述

当前财务追缴 Agent 只有 4 个基础功能，且都需要人工确认，没有自动化和效率提升：

| 功能 | 需要 Agent？ | 效率提升？ |
|------|-------------|-----------|
| 识别缴费承诺 | ❌ 正则就能做 | 无 |
| 识别服务争议 | ❌ 关键词就能做 | 无 |
| 生成催缴函草稿 | ❌ 模板就能做 | 无 |
| 提出恢复建议 | ❌ 规则就能做 | 无 |

### 优化方案：扩展到 12 个功能

| 类别 | 功能 | 价值 |
|------|------|------|
| **识别** | 1. 识别缴费承诺 | 记录承诺，暂停催缴 |
| | 2. 识别服务争议 | 暂停争议房屋催缴 |
| | 3. 识别欠费原因 | 区分忘记/争议/经济困难 |
| **决策** | 4. 智能催缴时机 | 根据业主行为选择最佳时间 |
| | 5. 催缴话术优化 | 根据业主类型调整话术 |
| | 6. 催缴优先级排序 | 按金额/逾期/风险排序 |
| | 7. 催缴策略推荐 | 推荐最佳催缴方式 |
| **执行** | 8. 自动发送提醒 | 不用人工确认 |
| | 9. 自动跟进承诺 | 承诺到期自动跟进 |
| | 10. 自动暂停/恢复 | 识别争议后自动暂停 |
| **分析** | 11. 催缴效果分析 | 分析哪种方式有效 |
| | 12. 欠费趋势预测 | 预测哪些业主可能欠费 |

### 预期效果

| 维度 | 当前 | 优化后 |
|------|------|--------|
| 功能数量 | 4 个 | 12 个 |
| 自动化程度 | 低（需人工确认） | 高（自动执行） |
| 智能程度 | 低（关键词匹配） | 高（上下文理解） |
| 效率提升 | 无 | 显著 |

### 实施状态

- [ ] 产品：补充财务追缴 Agent 功能需求到 PRD
- [ ] 后端：实现新增功能
- [ ] 前端：展示 Agent 决策过程和结果
- [ ] 验证：演示全链路自动化流程
