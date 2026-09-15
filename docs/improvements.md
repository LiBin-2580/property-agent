---
title: 产品改进记录
status: Active
version: 1.0.0
owner: 李彬
last_updated: 2026-09-14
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
