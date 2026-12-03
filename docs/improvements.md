---
title: 产品改进记录
status: Active
version: 1.2.1
owner: 项目负责人
last_updated: 2026-10-16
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

- [x] 后端：ConversationProcessingStateUpdater 新增 markWaitingStaff
- [x] 后端：ConversationRepository 幂等更新 WAITING_STAFF
- [x] 后端：AgentToolController 在会话升级时调用状态更新
- [x] 后端：Agent Tool E2E 集成测试
- [x] 前端：对话详情页“Agent 已转人工”横幅
- [x] 端到端验证：真实 MiMo 链路与管理端页面截图

**完成记录**：2026-09-15 由 `a5c0218 fix(agent): harden escalation and knowledge retrieval` 完成并随 PR #40 合入 main。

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

### 实际修复方案

没有把 `MIN_SHARED_NGRAMS` 从 3 降为 1。为避免短查询修复造成跨主题误命中，实际方案保留阈值并增加四层约束：

1. 缴费动作同义归一，将“怎么交”“如何支付”“缴纳”等表达统一后再生成 trigram。
2. 领域锚点过滤，跨主题停车收费等候选不得进入结果。
3. 细分意图证据校验，缴费记录或支付状态问题不得误命中缴纳方式文章。
4. 唯一领先候选约束，并列候选 fail closed；回退最多返回一个候选。

Agent 查询仍保留有界近期历史以支持“刚才”“它”等指代场景，总长度受 UTF-16 200 单元限制；历史 Prompt 注入和候选正文均有独立边界测试。

### 实施状态

- [x] 缴费问法同义归一与领域锚点过滤
- [x] 缴费方式/记录/状态 facet 负向约束
- [x] 唯一候选与并列候选 fail closed
- [x] Java 单元、真实 PostgreSQL/RLS 集成和 Python eval 回归
- [x] 真实 MiMo 验证：“物业费怎么交”返回带来源 Agent 回复

**完成记录**：2026-09-15 由 `a5c0218 fix(agent): harden escalation and knowledge retrieval` 完成并随 PR #40 合入 main。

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

- [x] 前端：AgentControlPage.vue 暂停对话框改为对象下拉
- [x] 前端：按既有读取权限分页加载业主、对话、催缴任务；业主/对话支持远程搜索，第 101 条以后仍可达
- [x] 前端：根据 scopeType 动态切换选项，AGENT 使用冻结常量
- [x] 自动验证：无 UUID 手输旁路、角色范围保持不变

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

- [x] 前端：对话列表页增加状态说明 popover
- [x] 前端：PAUSED 未知控制态防御性映射
- [x] 文档：补充状态转换规则到产品设计文档
- [ ] 后续增强：详情页状态变更历史（不属于本轮 Bug 修复）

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

- [x] OpenAPI/Java：内部 WorkOrderDetailResponse 返回 Agent 分类与推荐字段
- [x] 前端：工单详情页增加 Agent 决策卡片，按最新审批/派单/拒单事实显示决策记录
- [x] 演示：种子工单包含 Agent 分类、置信度和推荐依据
- [x] 文档：更新录屏脚本，加入 Agent 决策展示
- [x] Docker 集成补证：内部详情可见决策字段且业主详情保持隔离，目标用例 1/1 通过
- [x] Review 修复：推荐人员不再被误报为 L1；Agent L2 请求追加 APPROVAL_REQUESTED 时间线并由页面按事实展示
- [x] Review 复核：旧审批不覆盖后续 L1，拒单后等待重新决策；业主时间线不暴露分类、内部理由或审批 ID
- [x] 人工证据：管理端决策卡片页面截图已归档至 `evidence/P011-M9-agent-decision-card-20260919.png`

---

## IMP-006：财务追缴 Agent 后续价值增强候选

**发现日期**: 2026-09-17
**发现场景**: 演示环境准备
**类型**: 后续产品增强（非当前实现 Bug）

### 问题描述

当前财务追缴 Agent 已完成缴费承诺、服务争议暂停、恢复建议、模板提醒、催缴函审批和 L3 人工升级，并由每日扫描与承诺到期任务提供自动跟进。现阶段的主要问题是决策依据和业务价值展示不足，而不是四项能力均需人工确认。

| 已有能力 | Agent/规则分工 | 当前价值边界 |
|----------|----------------|--------------|
| 识别并记录缴费承诺 | Agent 从对话提取账单号、日期和金额；Java 校验房屋、余额、幂等并原子落库 | 减少人工转录，但不绕过可信业务校验 |
| 识别服务争议并暂停催缴 | Agent 识别语义；Java 执行房屋范围和状态门禁 | 可自动暂停以避免误催，不允许自动恢复 |
| 发送节点提醒 | Worker 决定节点，Agent/模板生成受控话术 | 适合确定性自动执行，实际效果仍待运营数据评估 |
| 催缴函与恢复建议 | Agent 生成草稿或建议，ROLE-003 完成 L2 审批 | 提供决策辅助，不替代财务责任人 |

### 后续候选方向（需独立产品评审）

| 类别 | 功能 | 价值 |
|------|------|------|
| **识别** | 1. 识别缴费承诺 | 记录承诺，暂停催缴 |
| | 2. 识别服务争议 | 暂停争议房屋催缴 |
| | 3. 识别欠费原因 | 区分忘记/争议/经济困难 |
| **决策** | 4. 智能催缴时机 | 根据业主行为选择最佳时间 |
| | 5. 催缴话术优化 | 根据业主类型调整话术 |
| | 6. 催缴优先级排序 | 按金额/逾期/风险排序 |
| | 7. 催缴策略推荐 | 推荐最佳催缴方式 |
| **执行** | 8. 自动发送低风险提醒 | 仅限已冻结 L1 节点和模板边界 |
| | 9. 自动跟进承诺 | 承诺到期自动跟进 |
| | 10. 自动暂停/辅助恢复 | 争议可自动暂停；恢复继续走 L2 审批 |
| **分析** | 11. 催缴效果分析 | 分析哪种方式有效 |
| | 12. 欠费趋势预测 | 预测哪些业主可能欠费 |

### 假设效果（尚未验证）

| 评估维度 | 当前基线 | 后续验证目标 |
|----------|----------|--------------|
| 能力覆盖 | 承诺、争议、节点提醒、催缴函/恢复建议 | 从候选方向中按真实频次选择最小增量，不预设全部实现 |
| 自动化边界 | L1 提醒/暂停可自动执行；恢复与催缴函为 L2 | 权限边界保持不变，先评估误触发率与人工节省时间 |
| 决策方式 | 结构化提取 + 确定性规则/门禁 | 评估上下文话术、优先级和时机是否优于规则基线 |
| 效率效果 | 尚无真实运营数据 | 以处理时长、人工触点、投诉/误催率等数据验证，不先写结论 |

### 实施状态

- [x] 范围校准：本项不作为当前 Bug 修复，不改变既有 L1/L2/L3 权限
- [x] 安全边界：服务争议只允许自动暂停，恢复催缴和催缴函发送继续要求 ROLE-003 L2 审批
- [ ] 后续建立独立 Feature Spec，使用真实试点数据评估优先级、话术效果和误操作风险
- [ ] 未经 PRD、Agent Spec、Quality Spec 与负责人确认，不进入实现

---

## IMP-007：Agent 进入终态时轮询提前停止，最后回复可能不显示

**发现日期**: 2026-09-19
**发现场景**: 项目负责人本地联调
**严重程度**: 高（后端已有回复但业主端和管理端可能永久缺少最后一条 Agent 气泡）

### 问题描述

业主或客服发送消息后，公共 `useProcessingPolling` 每 2 秒刷新详情。旧实现先读取本地 `processingState`，发现非 `PROCESSING` 就停止并返回，因此状态在两次 tick 之间变为 `RESULT` 时不会执行最后一次详情加载。

### 修复方案

- 每个轮询 tick 先完成详情加载，再按加载后的状态决定停止。
- `doLoad` 返回是否真实完成刷新；并发 tick 不重复请求，也不能据旧状态停止新轮询。
- 管理端加载失败显式返回 false；请求返回 false 或抛出异常时保留轮询，下一周期继续尝试，避免瞬时网络失败再次漏消息。
- 页面重新可见时的异步刷新显式吸收已由页面处理的异常，避免未处理 Promise rejection。

### 实施状态

- [x] 公共 composable 改为“先加载、后判终态”
- [x] 管理端加载函数区分成功与失败
- [x] 业主端与管理端继续共用同一修复
- [x] 回归覆盖：tick 间终态、加载后终态、返回失败重试、抛异常重试

---

## IMP-008：催缴相关契约与后端序列化的两处既有不一致

**发现日期**: 2026-10-16
**发现场景**: P016-B05-27.c 人工新建催缴任务的独立 Review（只读审查发现，非本任务引入）
**严重程度**: 低（不影响当前功能；消费方若按契约类型使用会出错）

### 问题描述

1. `docs/06-api-contract.yaml` 的 `ArrearsItemResponse.collectionStatus`/`disputeStatus` 声明为不可空的 enum 引用，但 `BillingApplicationService.listArrears` 恒返回 `null`（M6 遗留，M7 未接线）。27.c 因此不依赖该字段，重复任务判定改由后端 409 承担；契约与实现的不一致仍在。
2. `CollectionTaskResponse.version` 在契约中为 `type: string`，而 Java 为 `long`（序列化为 number），生成 Client 类型随之标为 string。属既有偏差，27.c 的 POST 复用同一 schema 后被一并继承。

### 修复方案（未实施）

- 将 `ArrearsItemResponse.collectionStatus`/`disputeStatus` 标为可空（`[<ref>, "null"]`）或按实际能力移除；若要恢复欠费清单的行内任务状态提示，需先在 billing 侧通过受控端口接线（不得形成 billing → collection 的反向依赖）。
- 将 `CollectionTaskResponse.version` 改为 `integer`，并核查生成 Client 类型变更对其他页面的影响后再改。

### 实施状态

- [ ] 待排期；本轮仅登记，不扩大 27.c 范围

---

## IMP-009：picomatch 本地回补的上游公告可见性与语义收窄

**发现日期**: 2026-11-18
**发现场景**: P016 PR #79 独立实现审查（只读审查发现，非本任务引入）
**严重程度**: 中（不阻塞合并；影响长期安全维护与极端 glob 语义）

### 问题描述

1. `GHSA-fc5q-39xc-vjpf` 尚无上游修复版，仓库把 picomatch 2.3.2 与 4.0.7 回补为 `@property-agent/picomatch-compat` 并以 `file:` 安装。OSV 按包名与版本匹配公告，`verify:security` 从此看不到上游 picomatch 的新公告。
2. 回补把含星号通配符的单分支重复 extglob 改为字面量回退或安全改写；`+(draft*)` 一类合法模式的匹配语义被收窄。当前行为回归只覆盖两条版本线、普通 glob、字面星号与关闭递归限制。

### 修复方案

- 跟踪上游 [PR #237](https://github.com/micromatch/picomatch/pull/237) 与 [PR #246](https://github.com/micromatch/picomatch/pull/246)；发布修复版后分别迁回 2.x/4.x 依赖线，删除 vendor 回补，复跑 `npm run test:build-compat` 与完整门禁。
- 迁回前把上游公告纳入定期人工复核，或在安全脚本中按 `upstreamName`/`upstreamVersion` 额外查询 OSV。
- 若实际依赖树出现单分支含星号的重复 extglob 合法模式，评估改为限定递归深度而非字面量回退。

### 实施状态

- [ ] 待上游发布修复版后迁回并复跑门禁
- [ ] 补充上游公告的定期复核机制
