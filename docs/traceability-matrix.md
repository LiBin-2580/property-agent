---
title: 物业 Agent V1 需求追踪矩阵
status: Active
version: 1.1.75
owner: 项目负责人
reviewers:
  - 纵向业务负责人
  - Claude Code（受项目负责人委托执行独立 Review）
last_updated: 2026-11-27
last_reviewed: 2026-10-03
source_of_truth_for:
  - V1 需求到设计、API、Agent、验收和测试的映射
  - 需求覆盖缺口与编码就绪逐行状态
related_documents:
  - docs/02-v1-prd.md
  - docs/03-product-design.md
  - docs/04-domain-model.md
  - docs/05-system-design.md
  - docs/06-api-contract.yaml
  - docs/07-ai-agent-spec.md
  - docs/08-quality-spec.md
---

# 物业 Agent V1 需求追踪矩阵

## 1. 文档目的与规则

本文档建立 V1 PRD 每个功能需求（`FR`）到业务规则（`BR`）、页面与流程（`PAGE`/`FLOW`）、实体与状态机（`ENTITY`/`STATE`）、API（operationId）、Agent（`AGENT` 与工具）、验收标准（`AC`）和测试责任（`TEST`）的双向追踪，同时覆盖 `US`、`NFR` 与 `GOAL` 的追踪。测试责任编号以 `docs/08-quality-spec.md` §19—21 为唯一来源。

填写规则：

1. 每行每个映射列必须填写：有映射写编号，无映射显式写“不适用”，不得留空。
2. `AC` 列允许一个 `AC` 覆盖多个 `FR`；未找到直接对应 `AC` 的 `FR` 必须写明“人工验收覆盖”或引用最相关的 `AC` 并在备注说明。
3. 行状态 `Ready` 表示：该 `FR` 的 `BR`、`PAGE/FLOW`、`ENTITY/STATE`、`API`、`AGENT`、`AC`、`TEST` 映射完整，且关联稳定文档均为 `Active`。本文档转为 `Active` 时（2026-08-07）逐行更新为 `Ready`；后续需求或文档变化时，受影响行状态由变更传播流程重新评估。
4. `API` 列使用 `docs/06-api-contract.yaml` 的 operationId；`AGENT` 列使用 `docs/07-ai-agent-spec.md` 的 Subgraph 编号与工具名。
5. FR-CS-012 按负责人2026-10-08批准范围分段交付：搜索切片已于2026-10-09实施并经负责人验收计交付；原热门operation/命中率/遥测/历史回填Deferred且未实现，不计交付。不增加FR编号或计数。

## 2. 覆盖统计

| 项 | 数量 | 说明 |
|---|---|---|
| 功能需求 `FR` | 93 | ADM 13、CS 15、WO 14、BILL 14、COL 11、AGT 10、OPS 10、MP 6 |
| 验收标准 `AC` | 52 | 全部映射到 `TEST` 或人工验收（Quality Spec §19） |
| 非功能要求 `NFR` | 14 | 全部映射到 `TEST` 或人工验收（Quality Spec §20） |
| 用户场景 `US` | 10 | 含黄金场景 US-010 |
| 页面 `PAGE` | 24 | 流程 `FLOW` 11 条 |
| 实体 `ENTITY` | 33 | 状态机 `STATE` 10 个、不变量 `INV` 23 条 |
| API 操作 | 156 | 138 个路径；含 B04 员工建会话/人工转工单及 B03 导入历史/映射预检/台账最近编辑时间 |
| Agent | 3 个 Subgraph | 工具 12 个 + 人工专属 4 类 |

## 3. 功能需求追踪矩阵

### 3.1 账号、角色与基础台账（FR-ADM-001~012）

| FR | BR | PAGE/FLOW | ENTITY/STATE | API | AGENT | AC | TEST | 状态 |
|---|---|---|---|---|---|---|---|---|
| FR-ADM-001 | BR-001、BR-005 | PAGE-AUTH-001、PAGE-ADM-001、FLOW-001 | ENTITY-IDN-001、ENTITY-IDN-003、ENTITY-OPS-002、STATE-APR-001（停用会话） | internalLogin、internalLogout、internalMe、changeOwnPassword、disableInternalAccount、enableInternalAccount、resetInternalPassword、updateInternalAccount | 不适用 | AC-002、AC-003（停用后会话）、AC-040 | TEST-IDN-001、TEST-IDN-005 | Ready |
| FR-ADM-002 | BR-001、BR-004 | PAGE-ADM-001、FLOW-001 | ENTITY-IDN-001、ENTITY-IDN-003、ENTITY-OPS-002 | createInternalAccount、updateInternalAccount、getInternalAccount、listInternalAccounts | 不适用 | AC-002、AC-040 | TEST-IDN-001、TEST-IDN-005 | Ready |
| FR-ADM-003 | BR-006、INV-002 | PAGE-ADM-002 | ENTITY-TEN-001、ENTITY-COM-001 | getCommunity、updateCommunity | 不适用 | AC-003 | TEST-SEC-001~003 | Ready |
| FR-ADM-004 | BR-006 | PAGE-ADM-002 | ENTITY-PROP-001、ENTITY-PROP-002 | createBuilding、updateBuilding、listBuildings、createUnit、updateUnit、listUnits | 不适用 | AC-001（房屋台账数据） | TEST-IMP-001 | Ready |
| FR-ADM-005 | BR-001、BR-002 | PAGE-ADM-002、PAGE-ADM-003 | ENTITY-PROP-003、ENTITY-PROP-004 | createOwnerContact、updateOwnerContact、listOwnerContacts、createBinding、updateBinding、terminateBinding、listUnitBindings | 不适用 | AC-028 | TEST-SEC-009 | Ready |
| FR-ADM-006 | BR-007、BR-029、INV-015 | PAGE-AUTH-002、PAGE-ADM-005 | ENTITY-IDN-002、ENTITY-OPS-002（手机号更新审计） | createOwnerAccount、updateOwnerAccount、disableOwnerAccount、enableOwnerAccount、resetOwnerPassword、ownerLogin | 不适用 | AC-005、AC-041 | TEST-SEC-005、TEST-IDN-006 | Ready |
| FR-ADM-007 | BR-001 | PAGE-ADM-004、FLOW-002 | ENTITY-IMP-001、STATE-IMP-001 | downloadImportTemplate、previewImportMapping、uploadImport、getImportBatch、listImportErrors、downloadImportErrorReport | 不适用 | AC-001、AC-046 | TEST-IMP-001、TEST-IMP-002、TEST-IMP-003 | Ready |
| FR-ADM-008 | BR-001 | PAGE-ADM-004、FLOW-002 | ENTITY-IMP-001、STATE-IMP-001 | uploadImport、revalidateImport、confirmImport、getImportBatch | 不适用 | AC-001 | TEST-IMP-002 | Ready |
| FR-ADM-009 | BR-001 | PAGE-ADM-004、FLOW-002 | ENTITY-IMP-001、STATE-IMP-001 | listImportErrors、downloadImportErrorReport、revalidateImport | 不适用 | AC-001 | TEST-IMP-002 | Ready |
| FR-ADM-010 | BR-002、BR-023、INV-003 | PAGE-ADM-003 | ENTITY-PROP-004 | createBinding、updateBinding、terminateBinding、listUnitBindings | 不适用 | AC-028 | TEST-SEC-009 | Ready |
| FR-ADM-011 | BR-001、FR-ADM-006 | PAGE-ADM-005 | ENTITY-IDN-002（只读聚合，不新增实体/状态） | getOwnerAccountStatistics | 不适用 | AC-039 | TEST-IDN-004 | Ready |
| FR-ADM-012 | BR-001 | PAGE-ADM-004、FLOW-002 | ENTITY-IMP-001、STATE-IMP-001（只读历史/计数，不新增实体/状态） | listImportBatches | 不适用 | AC-045 | TEST-IMP-003 | Ready |
| FR-ADM-013 | BR-006 | PAGE-ADM-002 | ENTITY-COM-001、ENTITY-PROP-001/002（只读聚合，不新增实体/状态） | getCommunityLastEdit | 不适用 | AC-052（新增/实际变化计入，无变化与非台账活动排除） | TEST-PROP-001、TEST-SEC-014、TEST-CON-006、TEST-UAT-004 | Ready |

### 3.2 知识库与客服沟通（FR-CS-001~015）

| FR | BR | PAGE/FLOW | ENTITY/STATE | API | AGENT | AC | TEST | 状态 |
|---|---|---|---|---|---|---|---|---|
| FR-CS-001 | BR-008 | PAGE-KB-001 | ENTITY-KB-001、STATE-KB-001 | createKnowledgeArticle、updateKnowledgeArticle、publishKnowledgeArticle、disableKnowledgeArticle、getKnowledgeArticle、listKnowledgeArticles | 不适用（发布为人工操作；检索为 AGENT-001） | AC-007（无依据拒答依据） | TEST-KB-001 | Ready |
| FR-CS-002 | BR-001、BR-002 | PAGE-OWN-003、PAGE-CS-001、FLOW-003 | ENTITY-CS-001、ENTITY-CS-002、STATE-CS-001 | createOwnerConversation、createOwnerMessage、createStaffMessage、listOwnerConversations、listConversations、getConversation | 不适用（补录为人工） | AC-005、AC-006 | TEST-CS-001 | Ready |
| FR-CS-003 | BR-009 | PAGE-CS-002、FLOW-003 | ENTITY-CS-003、ENTITY-CS-001 | agentQueryContext、agentReplyMessage | AGENT-001（意图识别）；query-context、reply-message | AC-006 | TEST-AGENT-001 | Ready |
| FR-CS-004 | BR-009 | PAGE-CS-002、FLOW-003 | ENTITY-CS-002、ENTITY-CS-003 | agentReplyMessage | AGENT-001（追问）；reply-message | AC-006 | TEST-AGENT-001 | Ready |
| FR-CS-005 | BR-008、BR-009 | PAGE-CS-002、FLOW-003 | ENTITY-KB-001、ENTITY-CS-002 | agentReadWikiIndex、agentReadWikiPages、agentReplyMessage | AGENT-001（回答）；wiki-index、wiki-read-pages、reply-message | AC-007 | TEST-AGENT-002、KnowledgeWikiToolIntegrationTest、KnowledgeSearchServiceImplTest、KnowledgeArticleIntegrationTest | Ready |
| FR-CS-006 | BR-001、BR-002 | PAGE-CS-002 | ENTITY-BILL-002、ENTITY-WO-001 | agentQueryContext、getCustomerServiceBillSummary | AGENT-001（业务查询）；query-context | AC-031 | TEST-SEC-010 | Ready |
| FR-CS-007 | BR-009 | PAGE-CS-002、FLOW-003 | ENTITY-OPS-001、STATE-CS-001 | agentCreateWorkItem | AGENT-001（转人工）；create-work-item | AC-007 | TEST-AGENT-002、AgentToolE2EIntegrationTest、conversation-escalation-banner.spec.ts | Ready |
| FR-CS-008 | BR-009、INV-006 | PAGE-CS-002、FLOW-003 | ENTITY-AGT-002、STATE-CS-001 | takeoverConversation、releaseConversation | AGENT-001（接管期间只读建议） | AC-008 | TEST-CS-001、TEST-SM-003、AgentControlIntegrationTest | Ready |
| FR-CS-009 | BR-001 | PAGE-CS-002、PAGE-OWN-003 | ENTITY-CS-002 | createOwnerMessage、createStaffMessage、getConversation | 不适用（消息为不可变事实） | AC-006（原消息保留） | TEST-CS-001 | Ready |
| FR-CS-010 | BR-023、INV-004 | PAGE-CS-002 | ENTITY-BILL-002 | getCustomerServiceBillSummary | AGENT-001（摘要查询）；query-context | AC-031 | TEST-SEC-010 | Ready |
| FR-CS-011 | BR-034 | PAGE-CS-001 | ENTITY-CS-001～003、STATE-CS-001、ENTITY-AGT-002 | listConversations/getConversationStatistics（OpenAPI v1.1.39；ROLE-001 当前可信 Tenant/Community 全域，ROLE-002 同范围客服域全量、不按个人指派；status/controlState/keyword 一致筛选；PAUSED 按适用客服 Agent/Owner/Conversation scope 的有效 AgentControl 事实筛选，Conversation 列表/详情项保留底层 controlState 并返回 agentPaused，统计响应只返回聚合值）；统计不分页；唯一 asOf 下状态取同一一致性快照可见当前事实，事件需快照可见且 createdAt <= asOf；历史 statDate 只选 cohort、不回放历史状态；Intent 按 D22 单独 unavailable | 不适用（只读聚合；无个人排名） | AC-047（cohort/跨日回填、asOf 边界与历史状态限制；授权与 PAUSED overlay，D25/D26；Intent 暂缓，D22） | TEST-CS-002 | Ready（2026-10-08 已实施收口：M5 全量 923/923、k6 P95 全过、M6 豁免视觉验收） |
| FR-CS-012 | BR-035、INV-023 | PAGE-KB-001 | 当前ENTITY-KB-001/STATE-KB-001；未来分析ENTITY-CS-002关联/覆盖/时态仍缺 | listKnowledgeArticles（keyword/category/status、稳定分页/共快照、安全错误）；原热门operation/命中率/遥测/回填Deferred，无分析operation | AGENT-001仅作PUBLISHED回归，不改策略或读checkpoint补事实 | AC-048当前搜索/查询状态、仅001热门unavailable；原分析另审不计交付 | TEST-KB-002（未来统计用例另审） | 搜索切片已交付（2026-10-09 实施+负责人验收通过）；原热门operation/命中率/遥测/历史回填Deferred未实现，另审不计交付 |
| FR-CS-013 | BR-036 | PAGE-KB-001、FLOW-011 | ENTITY-KB-001/002/003、STATE-KB-001 | importKnowledgeDocument（OpenAPI v1.1.45：同步 multipart 导入、Idempotency-Key 重放/冲突/处理中/待补偿 409、稳定问题码、不回显原文与文件名；解析限制与两张表持久模型见 System Design §11.3 定稿） | AGENT-001（仅人工发布后可检索） | AC-049（导入幂等边界 B04-D19） | TEST-KB-003、TEST-SEC-013、TEST-REL-004 | 已交付并验收（M0～M5 PASS，含负责人功能/视觉验收；V30 仅用于隔离演示库；公开生产上传另行安全评审） |
| FR-CS-014 | BR-037、INV-020 | PAGE-CS-001、FLOW-012 | ENTITY-CS-001/002、ENTITY-IDN-002、ENTITY-PROP-004、STATE-CS-001 | createStaffConversation | 明确禁止初建触发 Agent Run | AC-050（幂等保留期统一 24 小时，B04-D20；历史结果重放与初始化控制事实，B04-D30/D31；四字段初态、小程序文案与快照清理，B04-D32～D36） | TEST-CS-003、TEST-SEC-013、TEST-REL-004 | Ready |
| FR-CS-015 | BR-038、INV-021 | PAGE-CS-002、FLOW-013 | ENTITY-CS-001/002/004、ENTITY-WO-001、STATE-CS-001/WO-001 | createWorkOrderFromConversation | 人工专属，不调用 Agent 私有 API | AC-051（仅 OWNER/STAFF 人工消息；同 Key 异载荷 IDEMPOTENCY_CONFLICT，新 Key 下按 B01 规范化四字段及原始指纹比较 DUPLICATE_KEY，B04-D18/D24） | TEST-CS-004、TEST-SEC-013、TEST-REL-004 | Ready |

### 3.3 报修工单（FR-WO-001~012）

| FR | BR | PAGE/FLOW | ENTITY/STATE | API | AGENT | AC | TEST | 状态 |
|---|---|---|---|---|---|---|---|---|
| FR-WO-001 | BR-002、BR-010 | PAGE-OWN-004、PAGE-WO-001、FLOW-004 | ENTITY-WO-001 | createOwnerWorkOrder、createWorkOrder、agentCreateWorkOrder | AGENT-002（创建后决策）；create-work-order | AC-009（信息完整前提） | TEST-WO-001 | Ready |
| FR-WO-002 | BR-001 | PAGE-OWN-004、PAGE-WO-002 | ENTITY-WO-001 | uploadOwnerWorkOrderAttachments、uploadWorkOrderAttachments、downloadFile | 不适用 | AC-009（材料完整前提） | TEST-WO-001 | Ready |
| FR-WO-003 | BR-009、BR-010 | PAGE-WO-002、FLOW-004 | ENTITY-WO-003 | agentQueryContext | AGENT-002（分类与风险）；query-context | AC-009、AC-010 | TEST-AGENT-003 | Ready |
| FR-WO-004 | BR-010、INV-012 | PAGE-WO-002、FLOW-004 | ENTITY-WO-001、STATE-WO-001 | getWorkOrder、listWorkOrders、cancelWorkOrder、rejectWorkOrder、submitOwnerFeedback | 不适用（状态机为系统行为） | AC-011、AC-012 | TEST-SM-004 | Ready |
| FR-WO-005 | BR-010、INV-011 | PAGE-WO-002、FLOW-004 | ENTITY-WO-001、STATE-WO-001 | agentAutoAssign、assignWorkOrder、listWorkOrderRepairerCandidates | AGENT-002（L1 自动派单）；auto-assign-work-order | AC-009 | TEST-WO-001、TEST-WO-003、TEST-WO-008、TEST-AGENT-003 | Ready |
| FR-WO-006 | BR-010、BR-019 | PAGE-WO-002、FLOW-004 | ENTITY-WO-001、ENTITY-WO-003、STATE-WO-001 | agentCreateWorkItem、agentRequestApproval、createWorkOrder、assignWorkOrder | AGENT-002（L3 转人工 / L2 审批）；create-work-item、request-approval；L2 请求写入 APPROVAL_REQUESTED 时间线 | AC-010、AC-032 | TEST-WO-002、TEST-WO-005、TEST-WO-008、TEST-AGENT-003 | Ready |
| FR-WO-007 | BR-003、BR-011 | PAGE-WO-003、FLOW-004 | ENTITY-WO-001、ENTITY-WO-002、STATE-WO-001 | acceptWorkOrder、rejectAssignment、addRepairProgress、completeWorkOrder、setExpectedCompletion | 不适用（维修人员人工操作） | AC-004、AC-011 | TEST-WO-003 | Ready |
| FR-WO-008 | BR-011 | PAGE-WO-002、FLOW-004 | ENTITY-WO-001、STATE-WO-001 | inspectWorkOrder | 不适用（客服/经理人工验收） | AC-011 | TEST-WO-003、TEST-SM-004 | Ready |
| FR-WO-009 | BR-012、INV-012 | PAGE-OWN-004、PAGE-WO-002 | ENTITY-WO-001、STATE-WO-001 | submitOwnerFeedback、confirmWorkOrderReopen | 不适用（业主反馈+物业确认） | AC-012 | TEST-WO-004 | Ready |
| FR-WO-010 | BR-011 | PAGE-WO-002 | ENTITY-WO-001、STATE-WO-001 | inspectWorkOrder | 不适用 | 人工验收覆盖（无独立 AC） | TEST-UAT-001 | Ready |
| FR-WO-011 | BR-001 | PAGE-WO-002、PAGE-HOME-001 | ENTITY-WO-001、ENTITY-OPS-001 | getWorkOrderTimeoutSettings、updateWorkOrderTimeoutSettings | 不适用（Java Worker 确定性任务） | AC-033 | TEST-WO-006 | Ready |
| FR-WO-012 | BR-001 | PAGE-WO-002、FLOW-008 | ENTITY-WO-003 | getWorkOrder（内部详情含 Agent 分类与推荐字段）、getAuditEvent | AGENT-002（决策事件入时间线） | AC-024（时间线端到端） | TEST-WO-001、TEST-E2E-001 | Ready |
| FR-WO-013 | BR-027 | PAGE-WO-001 | ENTITY-WO-001、STATE-WO-001 | getWorkOrderStatistics | 不适用（确定性统计，无 Agent） | AC-036 | TEST-WO-007 | Ready |
| FR-WO-014 | BR-028、INV-016 | PAGE-WO-001、FLOW-004 | ENTITY-WO-001～005、ENTITY-OPS-002/003、STATE-WO-001、STATE-WO-BATCH-001、STATE-FT-001 | batchAssignWorkOrders、getWorkOrderAssignmentBatch、FailedTaskResponse.manualRetryCount/manualRetryLimit、retryFailedTask | 不适用（仅人工 ROLE-001 发起，复用单笔服务端风险门禁） | AC-037 | TEST-WO-009 | Ready |

### 3.4 账单与缴费（FR-BILL-001~014）

| FR | BR | PAGE/FLOW | ENTITY/STATE | API | AGENT | AC | TEST | 状态 |
|---|---|---|---|---|---|---|---|---|
| FR-BILL-001 | BR-022 | PAGE-BILL-001（含 16.c 名称搜索） | ENTITY-BILL-001 | createChargeStandard、updateChargeStandard、disableChargeStandard、listChargeStandards | 不适用（人工专属维护；Agent 只读校验建议） | AC-013 | TEST-BILL-001（含名称字面搜索、组合分页与隔离；页面人工验收另计） | Ready |
| FR-BILL-002 | BR-022 | PAGE-BILL-001、PAGE-BILL-002 | ENTITY-BILL-001、ENTITY-BILL-002 | previewBills | 不适用 | AC-013 | TEST-BILL-001 | Ready |
| FR-BILL-003 | BR-022 | PAGE-BILL-001 | ENTITY-BILL-001 | previewBills | 不适用 | AC-013 | TEST-BILL-001 | Ready |
| FR-BILL-004 | BR-001 | PAGE-BILL-002、FLOW-005 | ENTITY-BILL-002、STATE-BILL-001 | previewBills | 不适用（人工预览；Agent 无确认工具） | AC-013 | TEST-BILL-001 | Ready |
| FR-BILL-005 | BR-001、INV-008 | PAGE-BILL-002、FLOW-005 | ENTITY-BILL-002、STATE-BILL-001 | previewBills、generateBills | 不适用 | AC-014 | TEST-BILL-002 | Ready |
| FR-BILL-006 | BR-023 | PAGE-BILL-003、PAGE-OWN-002 | ENTITY-BILL-002、STATE-BILL-001 | getBill、listBills、getOwnerBill、listOwnerBills | 不适用（查询展示；Agent 可读摘要） | AC-013、AC-028 | TEST-BILL-001、TEST-SEC-009 | Ready |
| FR-BILL-007 | BR-023、INV-004、INV-005 | PAGE-OWN-002、PAGE-BILL-003、PAGE-CS-002 | ENTITY-BILL-002 | getOwnerBill、listOwnerBills、getCustomerServiceBillSummary | AGENT-001（摘要只读）；query-context | AC-028、AC-031、AC-004 | TEST-SEC-009、TEST-SEC-010、TEST-SEC-004 | Ready |
| FR-BILL-008 | BR-004、INV-004 | PAGE-BILL-003、FLOW-005 | ENTITY-BILL-003、ENTITY-BILL-004 | registerPayment | 不适用（人工专属；Agent 无缴费工具） | AC-015 | TEST-BILL-003 | Ready |
| FR-BILL-009 | BR-004、BR-015 | 不适用（无 Agent 入口） | ENTITY-BILL-003 | 不适用（负向：无对应工具端点） | 人工专属（无工具）；负向验证工具集合 | AC-015 | TEST-BILL-003、TEST-CON-005 | Ready |
| FR-BILL-010 | BR-014、INV-009 | PAGE-BILL-003、FLOW-005 | ENTITY-BILL-005、STATE-BILL-001 | createPaymentAdjustment、getPayment | 不适用（人工专属） | AC-016 | TEST-BILL-004 | Ready |
| FR-BILL-011 | BR-026 | PAGE-COL-001、PAGE-HOME-001 | ENTITY-BILL-002 | listArrears、getCollectionRateStats | 不适用（确定性统计） | AC-034 | TEST-BILL-006 | Ready |
| FR-BILL-012 | BR-024 | PAGE-BILL-003、FLOW-005 | ENTITY-BILL-003、ENTITY-BILL-004 | registerPayment | 不适用（人工专属） | AC-029 | TEST-BILL-005 | Ready |
| FR-BILL-013 | BR-024、INV-009 | PAGE-BILL-003、FLOW-005 | ENTITY-BILL-004、STATE-BILL-001 | registerPayment | 不适用（人工专属） | AC-029 | TEST-BILL-005 | Ready |
| FR-BILL-014 | BR-026 | PAGE-COL-001 | ENTITY-BILL-002、STATE-BILL-001 | getCollectionRateStats | 不适用（确定性统计） | AC-034 | TEST-BILL-006 | Ready |

### 3.5 智能追缴（FR-COL-001~011）

| FR | BR | PAGE/FLOW | ENTITY/STATE | API | AGENT | AC | TEST | 状态 |
|---|---|---|---|---|---|---|---|---|
| FR-COL-001 | BR-001、INV-011 | PAGE-COL-001、FLOW-006 | ENTITY-COL-001、STATE-COL-001 | listCollectionTasks、getCollectionTask、createCollectionTask | AGENT-003（扫描为 Java Worker；任务维护为系统行为；27.c 人工创建为 ROLE-003） | AC-017、AC-054 | TEST-COL-001、TEST-COL-27C | Ready |
| FR-COL-002 | BR-001、INV-008 | PAGE-COL-001 | ENTITY-COL-001、STATE-COL-001 | listCollectionTasks、listReminders | 不适用（确定性防重） | AC-017、AC-030 | TEST-COL-001、TEST-COL-007 | Ready |
| FR-COL-003 | BR-016、INV-010 | PAGE-COL-001、PAGE-OWN-003、FLOW-006 | ENTITY-COL-001、STATE-COL-001 | agentSendReminder、skipReminder、listReminders | AGENT-003（L1 兜底发送）；send-reminder（默认 Worker 执行，双入口） | AC-017、AC-030 | TEST-COL-007 | Ready |
| FR-COL-004 | BR-001 | PAGE-COL-001 | ENTITY-COL-001 | listReminders、getCollectionTask、queryCollectionReminderRecords | 不适用 | AC-017、AC-030 | TEST-COL-007、TEST-COL-15B | Ready |
| FR-COL-005 | BR-015 | PAGE-COL-001、PAGE-OWN-003、FLOW-006 | ENTITY-COL-002、STATE-PROM-001 | agentRecordPromise、listPaymentPromises、listOwnerPaymentPromises | AGENT-003（L1 承诺记录 + 原对话确定性确认）；record-payment-promise | AC-018 | TEST-COL-002、TEST-COL-008、TEST-SM-007 | Ready（P010-15 公开 Payment 原子成功/回滚回归通过；自然样本人工复验 Pending） |
| FR-COL-006 | BR-025、INV-010 | PAGE-COL-001、FLOW-006 | ENTITY-COL-003、STATE-DSP-001 | agentPauseDispute、listServiceDisputes、getServiceDispute | AGENT-003（L1 争议暂停）；pause-collection-dispute | AC-019、AC-035 | TEST-COL-003、TEST-COL-008、TEST-SM-008 | Ready |
| FR-COL-007 | BR-016、INV-010 | PAGE-COL-001 | ENTITY-COL-003、STATE-DSP-001 | getServiceDispute、listReminders | AGENT-003（暂停期间写工具拒绝） | AC-019 | TEST-COL-003 | Ready |
| FR-COL-008 | BR-017、INV-004 | PAGE-COL-001、PAGE-AGT-001、FLOW-006 | ENTITY-COL-003、STATE-DSP-001、STATE-APR-001 | agentSuggestRecovery、requestCollectionRecovery、approveApprovalRequest | AGENT-003（L1 建议）；suggest-collection-recovery；审批仅 ROLE-003 | AC-020 | TEST-COL-004、TEST-SM-008 | Ready |
| FR-COL-009 | BR-017、INV-004 | PAGE-AGT-001、PAGE-COL-001、FLOW-006 | ENTITY-COL-001、STATE-APR-001 | agentRequestApproval、listReminders、approveApprovalRequest | AGENT-003（L2 草稿与审批）；request-approval（COLLECTION_LETTER_SEND，仅 ROLE-003） | AC-021、AC-030 | TEST-COL-005、TEST-COL-007 | Ready |
| FR-COL-010 | BR-019 | PAGE-AGT-002、PAGE-COL-001 | ENTITY-OPS-001 | agentCreateWorkItem | AGENT-003（L3 转人工）；create-work-item | AC-022 | TEST-COL-006 | Ready |
| FR-COL-011 | BR-001 | PAGE-COL-001、PAGE-OWN-003、FLOW-008 | ENTITY-COL-001、ENTITY-CS-003 | getCollectionTask、getAuditEvent | AGENT-003（关联上下文） | AC-024 | TEST-E2E-001 | Ready |

### 3.6 Agent 治理与跨 Agent 协作（FR-AGT-001~010）

| FR | BR | PAGE/FLOW | ENTITY/STATE | API | AGENT | AC | TEST | 状态 |
|---|---|---|---|---|---|---|---|---|
| FR-AGT-001 | BR-020、INV-007 | PAGE-AGT-001、PAGE-AGT-002 | ENTITY-AGT-001 | agentRequestApproval、agentAutoAssign（工具集全表） | AGENT-001~003（工具风险等级表） | AC-023 | TEST-CON-005、TEST-AGT-001、TEST-AGENT-005 | Ready |
| FR-AGT-002 | BR-020、INV-011 | PAGE-AGT-002、FLOW-007 | ENTITY-AGT-002 | 全部 L1 工具端点 | AGENT-001~003（L1 门禁） | AC-009、AC-017 | TEST-AGT-001 | Ready |
| FR-AGT-003 | BR-018、INV-007 | PAGE-AGT-001、FLOW-007 | ENTITY-AGT-001、STATE-APR-001 | agentRequestApproval、getApprovalRequest、listApprovalRequests（提交日期/风险筛选及同范围汇总）、getApprovalActivity（授权创建及终态动态） | AGENT-002、AGENT-003（L2 工具） | AC-021、AC-023 | TEST-COL-005、TEST-SM-009、`ApprovalIntegrationTest` | Ready |
| FR-AGT-004 | BR-019、INV-007 | PAGE-AGT-002、FLOW-007 | ENTITY-OPS-001 | agentCreateWorkItem | 全部（L3 工具） | AC-022、AC-032 | TEST-COL-006、TEST-WO-005 | Ready |
| FR-AGT-005 | BR-017、BR-018、INV-004 | PAGE-AGT-001、FLOW-007 | ENTITY-AGT-001、STATE-APR-001 | approveApprovalRequest、rejectApprovalRequest、returnApprovalRequest、withdrawApprovalRequest | 审批为人工操作（Agent 不得冒充） | AC-020、AC-021 | TEST-COL-004、TEST-COL-005、TEST-SM-009 | Ready |
| FR-AGT-006 | BR-001 | PAGE-AGT-002、FLOW-007 | ENTITY-AGT-002 | pauseAgentControl（scopeType+scopeId 幂等 upsert + Idempotency-Key）、resumeAgentControl（scopeType+scopeId + If-Match）、listAgentControls、getAgentRuntimeOverview（角色裁剪、七日趋势及阈值告警） | 不适用（人工治理操作） | AC-008（对话暂停）、AC-019（催缴暂停） | TEST-AGT-001（并发 upsert/幂等/If-Match）、`AgentControlIntegrationTest`、`AgentControlManagementIntegrationTest`、`AgentRuntimeOverviewServiceTest`、`test_runtime_operations.py`、`test_operations_snapshot_postgres.py` | Ready |
| FR-AGT-007 | BR-009、INV-006 | PAGE-CS-002、PAGE-AGT-002 | ENTITY-AGT-002、STATE-CS-001 | takeoverConversation、releaseConversation、pauseAgentControl | AGENT-001~003（接管期间写工具拒绝） | AC-008 | TEST-CS-001、TEST-SM-003、AgentControlIntegrationTest | Ready |
| FR-AGT-008 | BR-020、INV-011 | FLOW-008 | ENTITY-CS-003、ENTITY-WO-001、ENTITY-COL-003 | submitAgentRun、getAgentRun、listAgentRuns、resumeAgentRun、agentHandoffCollection | Orchestrator（AGENT-001~003 共享上下文）；handoff-collection | AC-024 | TEST-E2E-001、TEST-SEC-008 | Ready |
| FR-AGT-009 | BR-020、NFR-REL-002 | PAGE-AGT-002、FLOW-007 | ENTITY-OPS-001、ENTITY-OPS-003、STATE-FT-001 | listFailedTasks、takeoverFailedTask（Idempotency-Key + If-Match → FailedTaskConflictProblem 409）、retryFailedTask（Idempotency-Key + If-Match → FailedTaskRetryResponse 202 / FailedTaskConflictProblem 409）；businessDomain 角色裁剪；来源 SPI（AGENT_RUN/WORKFLOW_TASK 仅公开端口）；business key 冻结 | 全部（降级路径） | AC-023 | TEST-AGT-001（四态转换/并发幂等/businessDomain 角色裁剪）、TEST-REL-002（失败→接管/重试/冲突/跨域越权）、TEST-SM-010（FailedTask 状态机） | Ready |
| FR-AGT-010 | BR-020、NFR-REL-001 | PAGE-AGT-002 | ENTITY-AGT-001、ENTITY-COL-001 | 全部写工具（幂等键） | 全部（幂等语义） | AC-023 | TEST-REL-001 | Ready |

### 3.7 审计、通知与运营看板（FR-OPS-001~010）

| FR | BR | PAGE/FLOW | ENTITY/STATE | API | AGENT | AC | TEST | 状态 |
|---|---|---|---|---|---|---|---|---|
| FR-OPS-001 | BR-001、INV-009 | PAGE-AUDIT-001 | ENTITY-OPS-002 | getAuditEvent、listAuditEvents（businessDomain/actorType/action/result/correlationId 过滤） | 全部（每次模型与工具调用写审计） | AC-003（安全事件）、AC-024、AC-040 | TEST-SEC-001~003（跨 Tenant）、TEST-REL-003（correlationId 关联）、TEST-E2E-001、TEST-IDN-005 | Ready |
| FR-OPS-002 | BR-001、INV-009 | PAGE-AUDIT-001 | ENTITY-OPS-002 | listAuditEvents、getAuditEvent（只追加，无 UPDATE/DELETE） | 全部 | AC-003、AC-040 | TEST-SEC-001~003（不可修改/删除负向）、TEST-REL-003、TEST-IDN-005 | Ready |
| FR-OPS-003 | BR-001 | PAGE-AUDIT-001 | ENTITY-OPS-002 | listAuditEvents（角色域裁剪：ROLE-001 全域、ROLE-002 客服域、ROLE-003 财务域、ROLE-004 维修域、多角色并集；SECURITY 域 ROLE-001 全量/其他仅本人） | 不适用 | AC-024 | TEST-SEC-006~008（角色域）、TEST-E2E-001 | Ready |
| FR-OPS-004 | BR-001 | PAGE-HOME-001、PAGE-AGT-002 | ENTITY-OPS-001 | listMyWorkItems、getTask、getTaskRuntimeStatus（授权 Agent Run 的状态与时间戳） | 不适用 | 人工验收覆盖（无独立 AC） | TEST-OPS-002、TEST-UAT-001、`DashboardAndTaskIntegrationTest`、`TaskRuntimeStatusSecurityTest`、`AgentRunRuntimeStatusPortTest`、`test_runtime_run_status.py` | Ready |
| FR-OPS-005 | BR-001、BR-002、BR-030 | PAGE-OWN-003、PAGE-OWN-001、FLOW-009 | ENTITY-CS-002、ENTITY-COL-001、ENTITY-OPS-005 | listOwnerConversations、listReminders、listOwnerWorkOrders、listOwnerNotices、ownerMe | AGENT-001（回答）；reply-message（站内公告不调用 Agent） | AC-005、AC-030、AC-042 | TEST-SEC-005、TEST-COL-007、TEST-OPS-004 | Ready |
| FR-OPS-006 | BR-001 | PAGE-HOME-001 | ENTITY-OPS-001、ENTITY-OPS-002、ENTITY-AGT-002 | `getDashboardSummary`（同账号待审批队列、既有角色范围、Decimal 字符串和查询失败降级）；`exportDashboardBriefing`（授权指标、上海时间、不可用，审计 `DASHBOARD_BRIEFING_EXPORTED`）；`getDashboardOperations`（健康状态、事实摘要、上海当日授权动态） | 不适用 | 人工验收覆盖（无独立 AC） | TEST-UAT-001、TEST-OPS-001、`DashboardRlsFailureTest`、`DashboardBriefingExportTest`、`DashboardOperationsTest`、B07 真实 HTTP 与浏览器验证 | Ready |
| FR-OPS-007 | BR-001、INV-009 | PAGE-AUDIT-001 | ENTITY-OPS-002（只读聚合，不新增实体/状态） | getAuditEventStatistics（ROLE-001；按 `[asOf 所在上海自然月及前五个月中最早月份的首日 00:00, asOf)` 统计六个月趋势；30×24 小时疑似异常登录账号去重数；可信 Tenant/Community；共同 asOf） | 不适用 | AC-038 | TEST-OPS-003（覆盖窗口起点、asOf 等值排除与自然月归属） | Ready |
| FR-OPS-008 | BR-030、BR-031、INV-017 | PAGE-ADM-006、PAGE-OWN-003、FLOW-009 | ENTITY-OPS-002/004/005、STATE-NOT-001 | previewOwnerNotificationBatch、createOwnerNotificationBatch、getOwnerNotificationBatch、listOwnerNotices | 不适用（人工 ROLE-001 发起，Java Worker 执行，不调用 Agent） | AC-042 | TEST-OPS-004 | Ready（实现、定向自动验证及负责人功能/视觉验收通过；全量 Web 另有既有无关断言失败） |
| FR-OPS-009 | BR-032、INV-018 | PAGE-AUDIT-001 | ENTITY-OPS-002（只读导出，不新增实体/状态） | exportAuditEvents（POST；ROLE-001；可信 Tenant/Community；完整匹配集最多 10,000 行；CSV 白名单） | 不适用 | AC-043 | TEST-OPS-005 | Ready（规则和设计闭环；负责人完整 Child Spec Review 与 Coding Readiness 放行前不编码） |
| FR-OPS-010 | BR-033、INV-019 | PAGE-AUDIT-001、PAGE-AUDIT-002、FLOW-010 | ENTITY-OPS-006、ENTITY-OPS-002、STATE-EXC-001 | listAuditExceptionCases、getAuditExceptionCase、createAuditExceptionCase、claimAuditExceptionCase、reassignAuditExceptionCase、closeAuditExceptionCase、reopenAuditExceptionCase | 不适用（纯人工 ROLE-001 操作，无 Agent/Worker 写入） | AC-044 | TEST-SM-011、TEST-OPS-006 | Ready（需求与实现映射完整；C05 按负责人指示归档，视觉验收通过；实现 Review 遗留见归档 Child Spec/ExecPlan） |

### 3.8 P013 微信小程序渠道（FR-MP-001~006）

| FR | BR | PAGE/FLOW | ENTITY/STATE | API | AGENT | AC | TEST | 状态 |
|---|---|---|---|---|---|---|---|---|
| FR-MP-001 | BR-001、BR-002 | FLOW-MP-001 | 不新增 | ownerLogin、internalLogin、ownerMe、internalMe、ownerLogout、internalLogout | 不适用 | AC-MP-001、AC-MP-006 | TEST-MP-001、TEST-MP-006 | Ready |
| FR-MP-002 | BR-002 | PAGE-MP-OWN-001、FLOW-MP-001 | 不新增 | ownerMe、getOwnerSummary | 不适用 | AC-MP-001 | TEST-MP-001 | Ready |
| FR-MP-003 | BR-023、INV-004、INV-005 | PAGE-MP-OWN-002 | ENTITY-BILL-002、STATE-BILL-001 | listOwnerBills、getOwnerBill | 不适用 | AC-MP-002 | TEST-MP-002 | Ready |
| FR-MP-004 | BR-001、BR-002、BR-009～012 | PAGE-MP-OWN-003～005、FLOW-003、FLOW-004 | ENTITY-WO-001、ENTITY-CS-001～003、STATE-WO-001、STATE-CS-001 | 复用业主工单/对话既有 operationId | AGENT-001/002 的既有结果只读展示 | AC-MP-003、AC-MP-004 | TEST-MP-003、TEST-MP-004 | Ready |
| FR-MP-005 | BR-003、BR-011 | PAGE-MP-REP-001～003、FLOW-004 | ENTITY-WO-001～002、STATE-WO-001 | 复用维修工单既有 operationId | AGENT-002 的既有结果只读展示 | AC-MP-005 | TEST-MP-005 | Ready |
| FR-MP-006 | 不适用（渠道视觉） | 全部 PAGE-MP | 不适用 | 不适用 | 不适用 | AC-MP-007 | TEST-MP-007 | Ready |

## 4. 用户场景追踪矩阵

| US | 覆盖的 FR | 验收 | 测试 |
|---|---|---|---|
| US-001 初始化物业组织与基础台账 | FR-ADM-001~010 | AC-001、AC-002 | TEST-IMP-001、TEST-IMP-002、TEST-IDN-001 |
| US-002 业主登录与自助查询 | FR-ADM-006、FR-BILL-006/007、FR-OPS-005 | AC-005、AC-028 | TEST-SEC-005、TEST-SEC-009 |
| US-003 业主消息与客服接管 | FR-CS-001~010 | AC-006、AC-007、AC-008、AC-031 | TEST-AGENT-001、TEST-AGENT-002、TEST-CS-001、TEST-SEC-010 |
| US-004 报修工单闭环 | FR-WO-001~014 | AC-004、AC-009~012、AC-032、AC-033、AC-036~037 | TEST-WO-001~009、TEST-SM-004、TEST-AGENT-003 |
| US-005 账单生成与查询 | FR-BILL-001~007、FR-BILL-014 | AC-013、AC-014、AC-034 | TEST-BILL-001、TEST-BILL-002、TEST-BILL-006 |
| US-006 人工登记缴费与更正 | FR-BILL-008~010、FR-BILL-012/013 | AC-015、AC-016、AC-029 | TEST-BILL-003~005 |
| US-007 欠费提醒、承诺和服务争议 | FR-COL-001~011 | AC-017~022、AC-030、AC-035 | TEST-COL-001~008、TEST-SM-007、TEST-SM-008 |
| US-008 Agent 审批、暂停与人工接管 | FR-AGT-001~010 | AC-020、AC-021、AC-022、AC-023 | TEST-AGT-001、TEST-SM-009、TEST-REL-001/002 |
| US-009 查询审计轨迹 | FR-OPS-001~003 | AC-003、AC-024 | TEST-REL-003、TEST-E2E-001 |
| US-010 黄金演示场景 | FR-AGT-008、FR-CS-003、FR-WO-006、FR-COL-006/008/005 等 | AC-024 | TEST-E2E-001、TEST-UAT-001 |

## 5. 非功能要求追踪矩阵

| NFR | 映射到 | TEST | 状态 |
|---|---|---|---|
| NFR-PERF-001 | System Design §2.1、§15.1；PRD AC-025 | TEST-PERF-001 | Ready |
| NFR-PERF-002 | PRD AC-025 | TEST-PERF-001 | Ready |
| NFR-PERF-003 | PRD AC-026；Agent Spec §13；PAGE-CS-001/002 终态前最终刷新 | TEST-PERF-002、processing-polling.spec.ts | Ready |
| NFR-SEC-001 | Domain Model INV-001；System Design §6.2、§7.2；PRD AC-003/027 | TEST-SEC-001~008 | Ready |
| NFR-SEC-002 | System Design §14.1；Agent Spec §15 | TEST-SEC-011 | Ready |
| NFR-SEC-003 | System Design §6.1；ADR-012 | TEST-SEC-012 | Ready |
| NFR-SEC-004 | PRD AC-003/027；System Design §7.2 | TEST-SEC-001~008、TEST-CON-004 | Ready |
| NFR-REL-001 | System Design §9.1、§10.2；Domain Model §7 | TEST-REL-001 | Ready |
| NFR-REL-002 | System Design §7.4、§10.2、§12、§15.2；Agent Spec §5.4；ADR-022 | TEST-REL-002、TEST-AGT-001、TEST-REL-005、test_checkpoints.py | Ready |
| NFR-REL-003 | System Design §14.1；Domain Model §7 | TEST-REL-003 | Ready |
| NFR-UX-001 | System Design §3.3 | TEST-E2E-002 | Ready |
| NFR-UX-002 | System Design §3.3 | TEST-E2E-003 | Ready |
| NFR-UX-003 | System Design §4；Quality Spec §16.1 | TEST-UAT-001 | Ready |
| NFR-UX-004 | Product Design §6；Agent Spec §5.4 | TEST-E2E-001 | Ready |

## 6. 缺口与说明

1. `FR-WO-010`（未获业主反馈关闭）、`FR-OPS-004`（待办）、`FR-OPS-006`（看板）没有独立 `AC`。项目负责人已确认（2026-08-07，关闭 `BLK-TM-002`）：采用黄金场景人工验收与端到端抽查覆盖，不补充独立 `AC`；对应 `TEST-UAT-001` 与 `TEST-E2E-001` 必须覆盖这三项的可观察行为。
2. `FR-ADM-004`（基础台账维护）由 `AC-001`（导入）与人工维护共同覆盖，未设独立 `AC`；如需单独验收请指出。
3. 全部 35 个 `AC` 均已在 `docs/08-quality-spec.md` §19 映射到 `TEST` 或人工验收；本矩阵与 Quality Spec 的 `TEST` 编号双向一致。
4. API 侧覆盖：新增 `agentHandoffCollection` 已映射到 `FR-AGT-008`；`agent-runtime` 内部端点（submitAgentRun、resumeAgentRun、getAgentRun 等）同样映射到该需求。操作总数以 Active OpenAPI 为准，不在矩阵复制易漂移计数。
5. 不存在无 `BR`、无 `AC` 或无 `TEST` 映射的 `FR` 行；所有"不适用"均为显式声明。
6. **Checkpoint 追踪（M4-4a）**：PostgresSaver Checkpoint 持久化（langgraph-checkpoint-postgres + psycopg）映射到 `NFR-REL-002`（失败降级）和 `FR-AGT-008`（Runtime 端点），测试由 `test_checkpoints.py` 覆盖（幂等 setup、空图往返、恢复、重复 invoke）。Checkpoint 丢失降级策略在 Quality Spec §13 第 9 条定义。

## 7. Blocking 与假设

### 7.1 Blocking

| 编号 | 问题 | 状态 |
|---|---|---|
| `BLK-TM-001`（Closed） | 本文件 Draft 需要项目负责人 Review 与独立 Review 后转 Active | 独立 Review 已完成（2026-08-07，Claude Code 受项目负责人委托执行），未发现新增 Blocking，文档转为 Active |
| `BLK-TM-002`（Closed） | `FR-WO-010`、`FR-OPS-004`、`FR-OPS-006` 无独立 `AC` | 项目负责人已确认（2026-08-07）：采用人工验收与端到端抽查覆盖，不补充独立 `AC`，已更新第 6 节说明 |
| `BLK-TM-003`（Closed） | 转 `Active` 时需逐行把状态从 `Not Ready` 更新为 `Ready`，并复核 `TEST` 编号与 Quality Spec 一致 | 已执行（2026-08-07）：87 行状态更新为 `Ready`；`TEST` 编号双向一致性由独立 Review 复核通过 |
| `BLK-TM-B04-001`（Closed） | 07.b 全部编码前门槛已闭合：查询形状冻结与合成基准 EXPLAIN/事务/RLS/唯一 `asOf` 证据审查通过（evidence/P016-B04-07b-evidence.md）、B04 正式 Review、Phase 1 负责人验收与 Coding Readiness 经负责人拍板通过（2026-10-07）；Intent 按 D22 暂缓且不阻断；D15 已验证 | FR-CS-011 已转 Ready；实施待 Phase 2 单独编码授权；k6 P95≤1 秒属于实施后的 M5 |
| `BLK-TM-B04-002`（当前搜索切片Closed；分析Deferred，2026-10-08） | B01批准搜索优先，B02分类精确输入/本页建议，B03查询/错误/排序/快照冻结；保留message.sources最终回复关联、覆盖和文章时态缺口 | 搜索切片设计映射Ready≠已实施或Coding Ready；原分析需求Deferred，未来单独来源事实/契约Review，不发布部分排行 |
| `BLK-TM-B04-003`（Closed，2026-10-12） | 21.b 受限导入实现、M0～M5 验收及负责人功能/视觉确认完成；隔离演示验证草稿/来源/幂等/对象存储和发布后 Agent 检索 | FR-CS-013 已交付；可信演示版未集成恶意软件扫描，公开生产上传另行安全评审 |
| `BLK-TM-B04-004`（Closed，2026-10-09） | 23.b 编码前设计门槛已闭合：D30～D36 全部经负责人批准（重放授权顺序、初始化控制事实、四字段初态、小程序文案、清理方案与 5 分钟边界、91 字符/隔离/C9 方向）；二轮独立 Review"设计方案附文档同步条件通过"且文档同步完成 | FR-CS-014 已转 Ready；实施待单独编码授权；C8/C9/R1～R6 运行结果属于实施阶段验收（B04-D36 不得预标通过），对应 M4/M5 证据 |
| `BLK-TM-B04-005`（Open，仅复审/Readiness） | D1～D4已批准并传播，B01/23.b前置已核实；23.c端口/来源/幂等/事务设计明确，Major 1/2定向修订完成待独立复审 | FR-CS-015设计映射Ready；负责人Spec Review与Coding Readiness完成前仍Not Ready，未授权编码；运行证据留实施门禁 |

### 7.2 假设

1. 本文档转为 `Active` 时全部行状态为 `Ready`（2026-08-07，关闭 `BLK-TM-003`）；后续需求或文档变化时，受影响行状态由变更传播流程重新评估。
2. `AGENT` 列中标注"不适用"表示该 `FR` 不存在 Agent 行为边界；标注"人工专属"表示存在明确的 Agent 禁止边界（如缴费写操作）。
3. 后续任何需求变化必须按 P001 §8 变更传播规则同步本矩阵对应行。

## 8. Review 与转为 Active 的条件

- [x] 项目负责人确认 `BLK-TM-002`（2026-08-07）：三个无独立 `AC` 的 `FR` 采用人工验收与端到端抽查覆盖，不补充独立 `AC`。
- [x] 独立 Review 检查全部 `FR`、`AC`、`NFR` 编号与 PRD 一致，`PAGE/FLOW`、`ENTITY/STATE`、`API`、`AGENT`、`TEST` 引用有效。
- [x] 与 `docs/08-quality-spec.md` 完成交叉校准（`TEST` 编号双向一致）。
- [x] 关闭 `BLK-TM-001`，文档转为 `Active`，逐行更新状态为 `Ready`。

## 8.1 独立 Review 结果

2026 年 8 月 7 日，Claude Code 受项目负责人委托执行独立 Review，检查范围包括：73 个 `FR` 全覆盖且编号一致、35 个 `AC` 与 14 个 `NFR` 三处一致、矩阵引用的 51 个 `TEST` 编号全部在 Quality Spec 定义、API operationId 与 `ENTITY/STATE`/`AGENT`/工具名引用有效、全部"不适用"均为显式声明、Blocking 状态合理、元数据合规。未发现新增 Blocking 或非争议一致性问题，本文档满足转为 `Active` 的条件。

## P017 员工助手网关

型号候选验证与显式启用 → getAssistantModelSetting / createAssistantModelTurn / getAssistantModelTurn / updateAssistantModelSetting → executeAssistantModelCheck。只读派单建议 → getDispatchAdviceContext / createDispatchAdviceTurn / getDispatchAdviceTurn → decideDispatchAdviceStep。验收覆盖两步工具决策、绑定、恢复、读写权限、前端结果与安全失败提示；定向与全量证据记录在 P017 活跃计划。

直接查询由 getCurrentDispatchQueue 提供。候选提升关联 getAssistantDeploymentProfile 与发送端绑定。规则/AI/原页面重放见 tests/dispatch_benchmark，第二个语义消费者与型号评测见 tests/agent_eval/README-staff.md。

T02 从聊天选择账单 → listStaffFinancePayers / listStaffFinancePayerBills / resolveStaffFinanceBill / getBill；数据库筛选见 BillingArrearsStatsIntegrationTest，身份与引用见 FinanceChatIntegrationTest、FinanceDrilldownRefsTest，页面见 p017-finance-drilldown.spec.ts。

T04 FR-AGT-011 / AGENT-005 / AC-056～060 → submitStaffFinanceChatTurn、getStaffFinanceChatTurn、submitStaffQueryLoop、getStaffQueryLoopProgress、每次发送前再授权以及三种签名只读工具。Python queryloop 测试、Java 轮次/目录/业务服务测试及 p017-query-loop.spec.ts 覆盖。

T05 FR-AGT-012 / AGENT-005 / AC-061 → 目录 `staff-query-tools-v2` 新增 `ops.audit.query`、`ops.approval.query` 两个只读工具，内部端点 `readStaffLoopAudit`/`readStaffLoopApproval`；复用 `AuditEventQueryService`/`ApprovalRequestApplicationService` 既有 SQL，D8 显式 roles/operatorId。测试映射 TEST-AGT-005（Python test_query_loop_ops）、TEST-AGT-006（Java StaffToolCatalogTest/StaffFinanceToolControllerTest/FinanceChatIntegrationTest）、TEST-WEB-AGT（Playwright 工作对话审计正向用例；审批与写动作拒绝由 TEST-AGT-005/006 覆盖）。
T06 FR-AGT-013 / AGENT-005 / AC-062 → 目录 `staff-query-tools-v3` 新增 `ops.audit_exception.query`，内部端点 `readStaffLoopAuditException`；新增 `StaffAuditExceptionQueryPort` 显式 roles/operatorId，复用 `AuditExceptionCaseServiceImpl` 与既有 Mapper SQL（`excludeSecurity` 条件），排除 SECURITY 源事件。测试映射 TEST-AGT-007（Python test_query_loop_ops_exception）、TEST-AGT-008（Java StaffToolCatalogTest/StaffFinanceToolControllerTest/FinanceChatIntegrationTest 真实库等价）。
T08 FR-AGT-014 / AGENT-005 / AC-063 → 目录 `staff-query-tools-v4` 新增 `wo.work_order.overview`、`cs.conversation.overview`（ROLE-001/002），内部端点 `readStaffLoopWorkOrderOverview`/`readStaffLoopConversationOverview`；新增 `StaffWorkOrderQueryPort`/`StaffConversationStatsPort`，复用 `WorkOrderApplicationService`/`ConversationApplicationService` 白名单投影；Migration V48 `loop_roles` 与 `LoopTurnAuthority`/`StaffQueryHistory`/Runtime `TurnInput.roles` 实现多角色并集。测试映射 TEST-AGT-009（Python 多角色并集/工单步骤）、TEST-AGT-010（Java 目录/控制器/真实库 integration）、TEST-WEB-AGT（Playwright 客服工单/会话能力）。

T09 FR-AGT-015 / AGENT-005 / AC-064 → 目录 `staff-query-tools-v5`（T10 同批最终 v6）新增 `fin.bills.query`、`fin.arrears.query`、`fin.charge_standard.query`（ROLE-001/003），内部端点 `readStaffLoopBills`/`readStaffLoopArrears`/`readStaffLoopChargeStandards`；新增 `StaffBillingQueryPort` 显式 roles/operatorId，复用 `BillingApplicationService.listBills/listArrears/listChargeStandards` 与 `ChargeStandardAdjustmentService.listHistory`，固定 20 条、账期成对 ≤31 天、历史前 10 标准。测试映射 TEST-AGT-011（Python test_query_loop_p3_p4/test_p3_p4_eval）、TEST-AGT-012（Java StaffToolCatalogTest/StaffFinanceToolControllerTest/FinanceChatIntegrationTest 真实库等价）。
T10 FR-AGT-016 / AGENT-005 / AC-065 → 目录 `staff-query-tools-v6` 新增 `ops.dashboard.overview`、`kb.article.search`（仅 ROLE-001），内部端点 `readStaffLoopDashboardOverview`/`readStaffLoopKnowledgeSearch`；新增 `StaffDashboardQueryPort`，`DashboardQueryService`/`DashboardOperationsService` 增加显式 roles 重载，知识复用 `KnowledgeSearchService.searchPublished`；看板 null 指标不补 0，知识仅 PUBLISHED 摘要。测试映射 TEST-AGT-013（Python test_query_loop_p3_p4/test_p3_p4_eval）、TEST-AGT-014（Java 目录/控制器/真实库 integration）。
历史 T03 工作对话 → submitStaffFinanceChatTurn、getStaffFinanceChatContext、getStaffFinanceChatTurn、findStaffFinanceChatReceipt、interpretStaffFinanceChat；验收由 FinanceChat HTTP 测试、BillingArrearsStatsIntegrationTest、test_staff_finance_intent.py 及 p017-finance-chat.spec.ts 覆盖。

制度对照 → listKnowledgeComparisonOptions / comparePublishedKnowledgeArticles。受理响应丢失 → findAssistantModelTurnReceipt / findDispatchAdviceReceipt，仅本人读原回执。错误代价与工具选择按 tests/agent_eval 中两项任务分别验证。

**T04.1 分期映射。** 缩小演示的执行证据见[本地验收记录](reviews/P017-T04.1/reduced-demo-acceptance.md)。 沿用 FR-AGT-011 / AGENT-005。1a 本人保存对应领域模型三域 RLS 和来源 TTL，用跨人/跨租户、经理及到期用例验收。1b 历史外发对应系统双许可与 Agent 白名单，用四种范围组合、3 轮/2000 字符、敏感标记的模型出站捕获验收。3 轮询及补答关联 `getStaffFinanceChatContext`、`submitStaffFinanceChatTurn`、`findStaffFinanceChatReceipt`、`getStaffFinanceChatTurn`，验缺账期及指代不明、补答新轮与同键回执。7 关联同一提交、回执和轮次读取操作，用空白页退出、原子受理、并发/丢包与旧客户端对照验收。[决策来源](plans/completed/P017-T04.1-chat-optimization-spec.md#19-决策记录) · [验收要求](08-quality-spec.md#p017-型号切换与两步员工任务验收)

T04.1 本人近期回看沿用 FR-AGT-011。通过 `listStaffFinanceChatConversations` 和 `getStaffFinanceChatConversationTurns` 验证已授权员工的历史展示、跨人 404、保存开关、旧登录和过期限制。

T04.1 三期沿用 FR-AGT-011 和 AGENT-005。`renameStaffFinanceChatConversation`、`deleteStaffFinanceChatConversation` 验证本人管理和来源清理。`streamStaffFinanceChatTurn`、`stopStaffFinanceChatTurn` 验证同轮重连、取消终态和原授权。`getStaffFinanceChatTrace`、`submitStaffFinanceChatFeedback` 验证当前登录、本人终态、留存期限和反馈隔离。摘要、轨迹提示、路由和用量以 Java/PostgreSQL、签名 Runtime 和真实浏览器用例交叉验证，逐期证据见[三期实施计划](plans/completed/p017-t041-full-delivery.md)。

一期完整扩展沿用 FR-AGT-011 / AGENT-005，受理 429 关联 `submitStaffFinanceChatTurn`，模型调用审计关联 `getStaffQueryLoopProgress`，期限、授权和并发边界在隔离 PostgreSQL 联调及浏览器回归中验证。

## 9. 修订记录

- 2026-08-07：依据 Active PRD、Product Design、Domain Model、System Design、API Contract、AI Agent Spec 与 Quality Spec Draft 创建 Draft v0.1.0，建立 73 个 `FR`、10 个 `US`、14 个 `NFR` 的完整追踪，登记 `BLK-TM-001` 至 `BLK-TM-003`。
- 2026-08-07：项目负责人确认 `BLK-TM-002` 采用人工验收覆盖；Claude Code 受项目负责人委托完成独立 Review，未发现新增 Blocking；关闭 `BLK-TM-001` 与 `BLK-TM-003`，87 行状态更新为 `Ready`，本文档转为 `Active` v1.0.0。
- 2026-08-07：Delivery Plan 独立 Review 发现两处 eval 责任错配（bump v1.0.1）：`FR-WO-006` 行与 `US-004` 行的 `TEST-AGENT-004` 更正/移除，L3 报修判定责任统一为 `TEST-AGENT-003`，与 Quality Spec §19 `AC-032` 同步修正。
- 2026-08-18：`FR-ADM-006` 行 `PAGE/FLOW` 列补 `PAGE-ADM-005`（业主账号管理，P003-M2-5a）；§2 覆盖统计页面 23→24（v1.0.2）。
- 2026-08-19：`FR-ADM-006` 行 `BR` 列补 `INV-015`（一个联系人最多一个业主账号，含停用；决策 8 彻底强制，P003-M2-5 第 6 步，v1.0.3）。
- 2026-08-26：`FR-WO-009` 行 `API` 列补 `confirmWorkOrderReopen`（M5 重开流程变更，v1.0.6）。
- 2026-09-03：`FR-AGT-009` 行 `API` 列补 `FailedTaskConflictProblem`（VERSION_CONFLICT 409 返回 current FailedTaskResponse）、来源 SPI 冻结、business key 冻结（v1.0.7，P009-M8-3a）。
- 2026-09-14：`FR-AGT-008` 补 `agentHandoffCollection` 与 `handoff-collection`，并映射跨 Agent 来源/暂停门禁负向 `TEST-SEC-008`；删除易漂移 API 总数副本（v1.0.8）。
- 2026-09-14：`FR-COL-005` 补原对话确定性确认，仍复用 `record-payment-promise` 与 TEST-COL-002，不新增 API/TEST 编号（v1.0.9，P010-11）。
- 2026-09-14：`FR-COL-005` 到期跟进补齐生产 `collection_daily_scan` 接线，复用既有 STATE-PROM-001、WorkItem 与 TEST-COL-008，不新增 API 或数据结构（v1.0.10，P010-12）。
- 2026-09-14：P010-12 Review follow-up 增加到期扫描/缴费并发一致性、WorkItem 自动 `DONE` 与审计，仍复用 STATE-PROM-001、ENTITY-OPS-001 和 TEST-COL-008（v1.0.11）。
- 2026-09-14：P010-13/14 为 `FR-CS-005/007` 补短中文检索、转人工可信绑定/状态原子性和管理端横幅自动回归映射（v1.0.12）。
- 2026-09-15：P010-13/14 Review follow-up 为既有测试映射补缴费子意图 hard-negative、客服 WorkItem 参数/类型白名单和门禁后并发接管回滚覆盖（v1.0.13）。
- 2026-09-15：真实日期复核发现 P010-15，`FR-COL-005` 因真实 Payment 路径缺 `WORK_ITEM_COMPLETED` 审计改为 Blocked，修复并复测前不得恢复 Ready（v1.0.14）。
- 2026-09-15：P010-15 将 WorkItem 完成审计改为同事务直接追加，公开 Payment 成功路径与审计失败整体回滚回归通过，`FR-COL-005` 恢复 Ready；下一次自然到期样本人工复验作为 UAT 证据继续跟踪（v1.0.15）。
- 2026-09-19：P011 将 `FR-WO-012` 映射到内部工单详情的 Agent 分类/推荐字段及 `TEST-WO-001`，保持业主 DTO 隔离（v1.0.16）。
- 2026-09-19：P011 独立 Review 将 `FR-WO-006` 的 L2 请求映射到 `ENTITY-WO-003 APPROVAL_REQUESTED` 持久化事件，避免前端猜测执行路径（v1.0.17）。
- 2026-09-19：IMP-007 将 `NFR-PERF-003` 补充映射到终态前最终详情刷新与 `processing-polling.spec.ts`（v1.0.18）。
- 2026-09-25：`FR-OPS-006` 增加 TEST-OPS-001 映射，明确 Dashboard 待审批数与当前账号待审批队列 total 一致（v1.0.19，P013-8a）。
- 2026-09-22：新增 FR-MP-001～006 对应的小程序页面、既有 API、AC 和 TEST 追踪行（v1.1.0，F001/P013）。
- 2026-09-27：合并小程序渠道追踪行与待审批看板权限映射（v1.1.1）。
- 2026-09-28：增加 FR-WO-013 / AC-036 的 `getWorkOrderStatistics`、TEST-WO-007 映射，并更新覆盖统计（v1.1.2，P016-B01）。
- 2026-09-28：FR-WO-005/006 增加管理端单笔派单及审批/人工处理 UI/API 测试追踪；补充 TEST-WO-008（v1.1.3，P016-B01-22.a）。
- 2026-09-28：经负责人确认新增 FR-WO-014/AC-037/TEST-WO-009 追踪行；批量 API operationId 待 C03 契约 Review，Candidate 不标 Ready（v1.1.4，P016-B01-22.b）。
- 2026-09-28：负责人批准 C03 六项技术/体验决定，映射新增批量派单/进度查询 operationId、批次实体与状态机，并更新覆盖统计；Coding 尚待最终 Spec Review（v1.1.5）。
- 2026-09-28：C03 负责人 Review 后，FR-WO-014 已有 Active 需求/领域/契约/测试映射，追踪状态改为 Ready；Phase 5 实施性能阻塞记录在 P016/C03，不混入需求映射就绪状态（v1.1.6）。
- 2026-09-28：负责人选择转异步 Worker 后，FR-WO-014 HTTP 受理/后台任务失败语义进入 Review；Traceability 行不再标 Ready，待 Worker 恢复方案确认后复审（v1.1.7，P016-B01-C03 性能复审）。
- 2026-09-29：负责人确认批次 RUNNING 期间不清理、COMPLETED 后保留 24 小时；追踪行仍为 Review，等待异步最终失败恢复/页面反馈及完成 SLA 复审（v1.1.8，P016-B01-C03）。
- 2026-09-29：负责人确认 Worker 最终失败通过 FailedTask/correlationId 与既有 Retry 恢复、批次无完成 SLA；FR-WO-014 需求/设计/API/测试映射齐全，行状态 Ready，矩阵独立 Review 通过并转 Active（v1.1.9，P016-B01-C03）。
- 2026-09-29：负责人接受 reason 暂存于 WorkflowTask payload 并在批次完成后清除、未完成批次可能无固定期限保留；更新 FR-WO-014 的规则/测试证据映射，需求链保持 Ready（v1.1.10，P016-B01-C03）。
- 2026-09-29：负责人批准批量派单自动上限后最多 3 次人工 Retry；FR-WO-014 增加 FailedTask 独立计数字段与类型隔离追踪，映射 TEST-WO-009、ADR-019（v1.1.11，P016-B01-C03）。
- 2026-09-29：B01 Phase 5.5 验收完成，FR-WO-014 的 TEST-WO-009 断言（RLS、租约过期与部分提交后中断恢复、24 小时清理边界、登录态端到端、无重复副作用与 payload 清理）均有验收证据；AC-037 行保持 Ready。同轮全量 `clean verify` 曾报 workorder↔workflow 模块环（C03-BLK-MODULITH-001），按方案 Z 解环后 Modulith 与全量门禁通过（v1.1.12，P016-B01-C03）。
- 2026-09-30：负责人确认 FR-OPS-004“我的待办”为角色可见范围语义并关闭 C01-BLK-001（ROLE-001 全域/002 客服/003 计费与催缴/004 工单，多角色并集，不按个人指派）；FR-OPS-004 增加 TEST-OPS-002 映射并在映射中登记管理端 AdminHome 接线，保持 Ready（v1.1.13，P016-B02-C01）。
- 2026-09-30：负责人确认 P016-B02-C04 审计统计规则；新增 FR-OPS-007、AC-038、`getAuditEventStatistics` 与 TEST-OPS-003 映射。C04 达 Design Ready，尚未编码或验收；C07/C08 仍待各自规则确认（v1.1.14）。
- 2026-09-30：FR-OPS-007 追踪补充月趋势与共同 `asOf` 的左闭右开窗口 `[月窗口起点, asOf)`，关联 AC-038/TEST-OPS-003 的起点计入、asOf 等值排除及上海自然月归属断言（v1.1.15，P016-B02-C04 Review 修订）。
- 2026-09-30：负责人授权采用 C07 创建事实与本周口径；新增 FR-ADM-011/AC-039、`getOwnerAccountStatistics`、TEST-IDN-004 映射。C08 依据当前 F001 不含微信授权登录/绑定的范围决定延期，不建立推算统计或返回 0%（v1.1.16，P016-B02-C07/C08）。
- 2026-10-02：C04 `FR-OPS-007/AC-038` 按 TEST-OPS-003 完成 API、审计页与自动化验证，Java `clean verify` 766/766、Web 188/188；负责人确认验收通过。需求追踪行仍标 Ready（表示需求/契约/测试映射齐全），实施与验收状态同步记录在 P016/CURRENT（v1.1.17）。
- 2026-10-02：负责人接受 C03 内部账号审计动作、脱敏和事务建议；FR-ADM-001/002 与 FR-OPS-001/002 增加 AC-040/TEST-IDN-005 映射，覆盖成功与拒绝审计及回滚语义（v1.1.18）。
- 2026-10-02：负责人批准 C06 业主账号手机号编辑规则；FR-ADM-006 增加 BR-029、AC-041、updateOwnerAccount 与 TEST-IDN-006 映射，覆盖角色/Tenant、并发、Session 撤销和审计原子性（v1.1.19）。
- 2026-10-02：C09 站内公告规则传播，新增 FR-OPS-008、BR-030/031、INV-017、STATE-NOT-001、AC-042 与 TEST-OPS-004 映射；FR-OPS-005 加入本人公告列表。Ready 仅表示设计闭环，实施状态以 P016/CURRENT 为准（v1.1.20）。
- 2026-10-03：C09 编码与自动化验证完成，负责人确认功能/视觉验收通过；FR-OPS-008 保持 Ready。全量 Web 的既有无关断言失败仍记录于 C09 evidence（v1.1.22）。
- 2026-10-03：负责人确认 C10 审计导出规则；新增 FR-OPS-009、BR-032、INV-018、PAGE-AUDIT-001、exportAuditEvents、AC-043 与 TEST-OPS-005 追踪映射。设计映射 Ready；实施状态仍受 Child Spec Review/Coding Readiness 门槛控制（v1.1.23）。
- 2026-10-03：负责人确认 C05 八项方案；新增 FR-OPS-010 到 BR-033、INV-019、PAGE-AUDIT-001/002、FLOW-010、ENTITY-OPS-006、STATE-EXC-001、7 个 Case API operationId、AC-044 与 TEST-SM-011/TEST-OPS-006 的完整追踪行。完成 Coding Readiness；实现等待负责人另行指派（v1.1.24）。
- 2026-10-03：更新 FR-OPS-010 的实施状态：C05 已实施，负责人确认视觉验收通过并指示归档；实现 Review 遗留延期，细节见归档 Child Spec/ExecPlan。追踪映射仍完整（v1.1.25）。
- 2026-10-03：新增 FR-ADM-012 导入历史追踪行，并将 FR-ADM-007 扩展到 `previewImportMapping`；映射 AC-045/046 与 TEST-IMP-003。覆盖统计同步增加 1 个 FR、2 个 AC 和 2 个 OpenAPI operation（v1.1.26）。
- 2026-10-07：按 P016-B03-04.b 已批准契约新增 `getCommunityLastEdit`，将 FR-ADM-013/AC-052 映射到 TEST-PROP-001、TEST-SEC-014、TEST-CON-006、TEST-UAT-004；覆盖统计增加 1 个 FR、1 个 AC、1 个 API operation（v1.1.35）。
- 2026-10-07：按 07.b M2 Review 更新 FR-CS-011/AC-047 与 `BLK-TM-B04-001`：asOf 明确为同一快照可见状态与 `createdAt <= asOf` 事件上界，历史 statDate 不回放历史状态；编码前查询形状/负载配置/SQL-EXPLAIN 仍待确认；k6 P95≤1 秒归授权实施后的 M5（v1.1.36）。
- 2026-10-07：登记 07.b 契约/Spec Review 六维通过；更新 `BLK-TM-B04-001` 解阻条件，移除已完成的 07.b Review，保留编码前技术证据、B04 正式 Review 与 Phase 1 负责人验收（v1.1.37）。
- 2026-10-07：同步 OpenAPI v1.1.39 的偶数样本中位数规则；记录测试用合成负载路径已选，但具体数值、目标 cohort、比例分母与 AgentControl 重叠仍待负责人确认，`BLK-TM-B04-001` 保持 Open（v1.1.38）。
- 2026-10-07：负责人按推荐方案确认 07.b 测试用合成负载的规模、cohort、比例分母与 AgentControl 重叠；更新 `BLK-TM-B04-001`，将负载确认移出 blocker，新增跨模块只读查询所有权、pause/keyword 查询形状及 SQL/EXPLAIN/事务/RLS 证据门槛（v1.1.39）。
- 2026-10-07：负责人批准 ADR-021 的 07.b 专用只读组合查询边界；将 `BLK-TM-B04-001` 中“查询所有权待决”更新为已决，并保留精确 SQL/EXPLAIN、事务/RLS/唯一 `asOf`、B04 正式 Review 与 Phase 1 负责人验收门槛（v1.1.40）。
- 2026-10-08：NFR-REL-002 增补 ADR-022 与 TEST-REL-005，追踪数据库连接故障在 Filter/MVC 层统一返回 503 Problem Details（v1.1.42）。
- 2026-10-04：传播 P016-B04 FR-CS-011～015 与 AC-047～051，新增 5 条 Not Ready 追踪行、B04 blocker 和 TEST-CS/KB/SEC/REL 映射；OpenAPI 当前仅覆盖 category、员工建会话和会话转工单，其余统计/上传契约待证据及 Review（v1.1.27）。
- 2026-10-04：独立 Spec Review 将 23.c 来源消息发送方资格加入 `BLK-TM-B04-005`，FR-CS-015 继续保持 Not Ready（v1.1.28）。
- 2026-10-04：负责人确认 B04-D14～D16：首响采用中位数并返回样本数；知识关键词搜标题/正文、去首尾空白后大小写不敏感字面匹配，空白词视为无过滤且不存储/记录/回显；转工单来源仅接受 OWNER/STAFF 人工消息。更新 AC 映射；移除算法/关键词/发送方类型决策阻塞，保留数据覆盖与技术设计阻塞（v1.1.29）。
- 2026-10-04：负责人依独立 Review 建议确认 B04-D17～D20 并同步追踪：FR-CS-011/013/014/015 的 AC 描述补首响样本归属与零样本语义、导入幂等边界、幂等保留期 24 小时、同来源内容冲突 409；五条 B04 Blocker 解阻条件写入只读取证结论（Intent 无写入路径、检索分母缺 Java 事实、无扫描实现、授权可组合证明、公开端口与来源载体缺失）（v1.1.30）。
- 2026-10-04：按负责人指示落实 B04-D21～D24：FR-CS-011/012/015 与 AC-047/048/051 补跨日统计、Intent/命中率暂缓、D18 原始指纹比较；BLK-TM-B04-001/002 改为统计/分析契约及来源覆盖门槛，不再把暂缓指标的数据采集列作本批硬阻塞（v1.1.31）。
- 2026-10-05：负责人确认 07.b 独立统计接口与字段集，`getConversationStatistics` 契约冻结进 OpenAPI v1.1.35；FR-CS-011 行 API 列更新并保持 Not Ready（待契约 Review），BLK-TM-B04-001 解阻条件改为完成契约 Review（v1.1.32）。
- 2026-10-05：负责人确认 B04-D25/D26 并同步 FR-CS-011 追踪：ROLE-002 访问当前可信范围客服域全量而非个人指派；PAUSED 按适用 AgentControl scope 作为 overlay 筛选；会话列表/详情项保留底层状态并返回 `agentPaused`，统计响应只含聚合值。OpenAPI 升至 v1.1.36；FR-CS-011 仍 Not Ready，等待契约 Review、Phase 1 验收与技术门槛（v1.1.33）。
- 2026-10-05：负责人批准 D15 Nginx 脱敏配置实施；锁定镜像 `nginx -t`/`nginx -T` 通过，临时容器同时发送 query 与 Referer 探针，access log 样例不含二者。更新 `BLK-TM-B04-001`：移除已解除的 D15 验证条件，保留契约 Review、单快照/性能设计和 Phase 1 负责人验收；FR-CS-011 仍 Not Ready（v1.1.34）。
- 2026-10-07：负责人拍板通过 07.b 三道门槛（B04 正式 Review、Phase 1 负责人验收、完整 Coding Readiness）；FR-CS-011 转 Ready、BLK-TM-B04-001 关闭；实施待 Phase 2 单独编码授权（v1.1.41）。
- 2026-10-08：07.b 收口归档（M6 负责人豁免页面视觉验收、真实 HTTP 证据替代）；FR-CS-011 行补实施收口事实（v1.1.43）。
- 2026-10-08：传播11.b负责人B01～B03批准设计：Phase3搜索优先，category精确输入/本页建议，共谓词/稳定分页/只读REPEATABLE_READ/安全错误；热门operation等Deferred，搜索未实施、Coding Ready未批准（v1.1.44）。
- 2026-10-09：传播 B04-D30/D31（23.b）：FR-CS-014 行补历史结果重放与初始化控制事实引用；BLK-TM-B04-004 更新为产品语义已解除、剩余实现门槛（锁序实测、writer 键交叉、快照清理）（v1.1.45）。

- 2026-10-09：23.b负责人Changes Required定向修订，BLK-TM-B04-004持续Open，不自行转Ready；补初始化消费/具体快照清理/同Key边界及证据追溯（v1.1.46）。
- 2026-10-09：负责人二轮 Review 确认 B04-D32～D36 并完成文档同步：FR-CS-014 转 Ready，BLK-TM-B04-004 关闭（设计门槛闭合；C8/C9/R1～R6 运行结果归实施期验收，不得预标通过）（v1.1.47）。

- 2026-10-12：23.c负责人D1～D4规则/契约/质量映射已传播，FR-CS-015设计Ready；BLK-TM-B04-005缩为定向复审/Readiness门禁，不宣称实现或Coding Ready。
- 2026-11-20：v1.1.59，建立 P017 设置、预验证、员工任务与内部决策的验收对应关系。
- 2026-11-20：v1.1.60，登记员工规则查询、语义许可及部署绑定的本轮变更。
- 2026-11-20：v1.1.61，补齐 P017 同终点验收、制度对照、回执恢复与滚动发布的本轮口径。
- 2026-11-22：v1.1.65，关联一期三项决定、现有操作与待执行的验收场景。
- 2026-11-22：v1.1.66，关联第 7 项首问协议与既有操作及恢复验收。
- 2026-11-22：v1.1.67，关联本人近期回看的列表和问答接口及权限回归。
- 2026-11-24：v1.1.68，P017-T05 新增 FR-AGT-012/AC-061 映射到 ops.audit.query/ops.approval.query 工具与内部端点及测试。
- 2026-11-24：v1.1.69，按独立实施审查修正 T05 测试映射口径——Playwright 仅覆盖审计正向，审批与写动作拒绝由 Python/Java 测试覆盖，并补真实 PostgreSQL 集成测试。
- 2026-11-24：v1.1.70，P017-T06 新增 FR-AGT-013/AC-062 映射到 ops.audit_exception.query、内部端点与测试。
- 2026-11-25：v1.1.71，P017-T08 新增 FR-AGT-014/AC-063 映射到工单/会话只读工具、V48 `loop_roles` 并集与测试。
- 2026-11-25：v1.1.72，P017-T09/T10 新增 FR-AGT-015/016、AC-064/065 映射到财务明细、看板与制度检索只读工具及测试。
- 2026-11-26：v1.1.73，P018 Phase 0 传播——新增 `FR-KB-001`～`004`、`AC-066`～`068` 到 `PAGE-KB-001`、`ENTITY-KB-001`～`010`、`STATE-KB-001`、OpenAPI v1.1.90、`ADR-024/025` 与 `TEST-KB-004/005`/`TEST-AGENT-002` 的完整追踪映射（Coding Ready，待 Phase 1 实施授权）。
- 2026-11-26：v1.1.74，P018 Phase 1 Ticket 03 实施——`FR-CS-005` 主表 API/Agent 列由 `agentKnowledgeSearch`/`knowledge-search` 更新为 `agentReadWikiIndex`/`agentReadWikiPages`/`wiki-index`/`wiki-read-pages`，测试列补 `KnowledgeWikiToolIntegrationTest`（`TEST-AGENT-002` 口径不变）。

## P016 B05 14.b 增量追踪（2026-10-13）

FR-BILL-011/014、BR-026、AC-034 → PAGE-BILL 14.b → Billing 的 Payment/PaymentAdjustment 聚合与同快照账期汇总 → getBillTrend / BillTrendResponse → TEST-BILL-14B。负责人已确认上海月度窗口、当前净额与独立收缴率口径；实现/测试/独立 Review 状态以 P016 Roadmap B05 Phase 2 为准。退款/押金不在 V1，14.d 另见下节，15.b 未启动。

## P016 B05 14.d 增量追踪（2026-10-13）

FR-BILL-011/015、AC-053 → PAGE-COL-001 → Bill.dueDate/未缴余额与 CollectionTask.createdAt 的可信双域只读查询（任务关键词跨模块只读边界见 ADR-023）→ listArrears（asOfDate/stageCounts）及 listCollectionTasks（createdFrom/createdTo/keyword）→ TEST-COL-14D、TEST-SEC-14D。负责人已确认用既有催缴节点展示逾期阶段，不新增风险等级；逾期按上海自然日，任务日期取 createdAt，关键词仅账单号/房屋编号。实施、验证与独立 Review 状态以 P016 Roadmap B05 Phase 3 为准；15.b 不在本次范围。


## P016 B05 27.c 增量追踪（2026-10-16）

FR-COL-001 增补、FR-COL-002、AC-054 → PAGE-COL-001 27.c → CollectionTask（新增 source=SCAN/MANUAL、既有状态机 STATE-COL-001 与 uq_collection_task_active 去重约束）→ createCollectionTask（仅 ROLE-003，Idempotency-Key）→ TEST-COL-27C、TEST-SEC-27C。负责人已确认仅 ROLE-003、以已逾期欠费账单为对象、来源 MANUAL、已有有效任务 409、有未关闭争议则初始 PAUSED(DISPUTE)。实现/测试/独立 Review 状态以 P016 Roadmap B05 Phase 5 为准；不扩展 27.d 批量提醒、催缴策略或 Agent 写操作。

## P016 B05 27.d 增量追踪（2026-10-18）

FR-COL-012/013/014、FR-COL-002/006/007/009、AC-055 → PAGE-COL-001 27.d → 既有STATE-COL-001/STATE-APR-001与V33批次/项 → submitCollectionReminderBatch/listCollectionReminderBatches/getCollectionReminderBatch/retryCollectionReminderBatch → TEST-COL-27D、TEST-SEC-27D、TEST-WEB-27D。仅ROLE-003，OWNER_WEB既有模板，最高到期节点、跨入口防重、争议暂停、D30只建草稿与逐任务L2审批、部分失败安全重试。状态以P016 Roadmap Phase 6为准；未获负责人验收前不标正式完成。

## P016 B05 28 增量追踪（2026-11-14）

FR-COL-015、AC-056 → PAGE-COL-001 28 → 既有collection_task/bill/property_unit/owner_account/owner_contact与collection_reminder只读组合（无新表/Migration） → exportCollectionTasks → TEST-COL-28、TEST-WEB-28。仅ROLE-003，CSV列白名单与手机号脱敏，10000行上限与31上海自然日窗口，审计先行无部分文件，服务端不留存。状态以P016 Roadmap Phase 7为准。

## P016 B05 31 增量追踪（2026-11-15）

FR-BILL-016、AC-057 → PAGE-BILL-001 31 → ENTITY-BILL-001 与新增 STATE-BILL-IMP-001（V35 charge_standard_import_batch） → importChargeStandards/getChargeStandardImportBatch/confirmChargeStandardImport → TEST-BILL-31、TEST-WEB-31。仅ROLE-003上传/确认（ROLE-001可读报告），CSV两段式导入（上传同步校验、确认整批原子），500行/2MiB上限，重复与既有ACTIVE冲突拒绝不静默改价，effectiveFrom≥当日不回算历史，确认同事务CHARGE_STANDARDS_IMPORTED审计，幂等重放与If-Match。状态以P016 Roadmap Phase 7为准。

## P016 B05 15.c/29 增量追踪（2026-11-15）

FR-COL-016、AC-058 → PAGE-COL-001 15.c/29 → 新增 ENTITY-COL-004 CollectionStrategy（V36，community 级单行配置，无状态机） → getCollectionStrategy/updateCollectionStrategy → TEST-COL-29、TEST-WEB-29。查看ROLE-001/003、修改仅ROLE-003；节点参数只覆盖既有1/7/15/30天节点（enabled+channel=OWNER_WEB），无配置行按SYSTEM_DEFAULT全启用运行；停用节点扫描不触达不推进、批量逐项SKIPPED(NODE_DISABLED)；修改即时生效并同事务COLLECTION_STRATEGY_UPDATED审计；不做版本历史不走审批，If-Match乐观锁（首行version=1）。模板选择未纳入：模板内容由代码内置生成，无可选模板注册表（规则包偏差，待负责人验收确认）。状态以P016 Roadmap Phase 8为准。

## P016 B05 14.f 增量追踪（2026-11-15）

FR-COL-004（14.f）、AC-060 → PAGE-COL-001 14.f → customerservice 新增 CommunicationSummaryQueryService 受控只读端口（无新表/Migration，conversation/message 既有事实聚合）与 CollectionTaskResponse.communicationSummary → getCollectionTask → TEST-COL-14F、TEST-WEB-14F。摘要级（计数/最近时间/方向，无正文）；通知专用会话全量、普通会话按 owner+unit 任务窗口内计数（近30天约束）且明确非任务专属、不建绑定表；无绑定业主 null。状态以P016 Roadmap Phase 9为准。

## P016 B05 16.d 增量追踪（2026-11-15）

FR-BILL-017、AC-059 → PAGE-BILL-001 16.d → 新增 ENTITY-BILL-006/007（V37 charge_standard_adjustment + charge_standard_history）与 STATE-BILL-ADJ-001 → createChargeStandardAdjustment/listChargeStandardAdjustments/getChargeStandardAdjustment/getChargeStandardHistory + 复用 STATE-APR-001（CHARGE_STANDARD_ADJUSTMENT 审批，requires_role003） → TEST-BILL-16D、TEST-WEB-16D。发起仅ROLE-003、审批仅ROLE-003（24h过期）；同价/过期日期/停用标准/重复PENDING拒绝；批准原子生效（旧行收口、新行继承、history追加、CHARGE_STANDARD_ADJUSTED审计）；拒绝/过期零变化；不做回滚（反向=再申请）；历史账单不回算（账单生成按生效区间匹配既有语义）。状态以P016 Roadmap Phase 8为准。

## P018 LLM Wiki 增量追踪（2026-11-26，Phase 0 Coding Ready）

- `FR-KB-001`、`FR-CS-001`（升级）、`AC-048`（权限收紧）、`AC-066` → `PAGE-KB-001` → `ENTITY-KB-001/004/005/006/007`、`STATE-KB-001`（I1～I9）→ `listKnowledgeArticles`/`getKnowledgeArticle`/`updateKnowledgeArticle`/`publishKnowledgeArticle`/`disableKnowledgeArticle`/`editKnowledgeReviewRevision`/`discardKnowledgeWorkingRevision`/`approveKnowledgeWorkingRevision`/`updateKnowledgeArticleAudiences`（OpenAPI v1.1.90）→ `TEST-KB-002`、`TEST-KB-004`、`TEST-SM-002`（`ADR-025`）。
- `FR-KB-002`、`AC-049`（1:N 演进）、`AC-067` → `PAGE-KB-001` → `ENTITY-KB-002/003/008/009`（V30 单一清理归口、`knowledge_outbound_setting`）→ `importKnowledgeDocument`/`uploadKnowledgeCurationSource`/`getKnowledgeOutboundSettings`/`updateKnowledgeOutboundSettings`/`createKnowledgeCurationJob`/`getKnowledgeCurationJob`/`curateKnowledgeChunk`（OpenAPI v1.1.90）→ `TEST-KB-003`、`TEST-KB-005`（`ADR-025`）。
- `FR-KB-003`、`FR-CS-005`（升级）、`AC-007`、`AC-068` → `PAGE-CS-002`、`FLOW-003` → `ENTITY-KB-001/004/005/007/010`、`AGENT-001` 两步式 LLM Wiki 导航与 3 层防幻觉门禁 → `agentReadWikiIndex`/`agentReadWikiPages`/`agentReplyMessage`（TOCTOU 409 + 强类型 `AgentReplySource` 业主裁剪）/`agentCreateWorkItem(knowledgeGapReason)`（OpenAPI v1.1.90，下线旧 `agentKnowledgeSearch`）→ `TEST-AGENT-002`（`ADR-024`）。
- `FR-KB-004` → Phase 3 多 Agent Wiki 扩展（[P018 Phase 3 Spec](plans/completed/P018-phase3-multi-agent-spec.md) Active v1.0.0，2026-11-27 Coding Ready 待实施授权；零 DB Migration）：员工助手升级 `kb.article.search`（目录 `staff-query-tools-v7`，开放 `ROLE-001/002/003` + 活角色隔离 + 外发关闭降级 `OWNER`）、维修（`AGENT-002`）与追缴（`AGENT-003`）接入单步 3.0s 软超时轻量 Wiki 导航（2 页/4,000 字、`200 skippedReason`、`calls=4/input=12000`、严守 L3/L2 红线）、检索调试沙盒扩展多受众生产同构演练 → `TEST-KB-010`～`TEST-KB-013`（`ADR-024` Phase 3 局部增补）。批量维护作业 `REORGANIZE`/`REFRESH_DIFF` 拆至后续批次；向量层经 107 题实测不立项。
