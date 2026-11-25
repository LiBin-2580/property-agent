"""tool_client 与 API Contract 对齐的输入/输出模型（审查修订第 4 条）。

字段与 docs/06-api-contract.yaml 的四个工具端点一一对应。
不复制 Java 业务逻辑，只建模 HTTP 请求/响应。
"""

from __future__ import annotations

from enum import StrEnum

from pydantic import BaseModel, Field

# ==================== 工具输入模型 ====================


class AgentContextQueryRequest(BaseModel):
    """agentQueryContext 请求（L1 只读）。"""

    conversationId: str = Field(description="对话 ID（UUID）")
    currentMessageId: str | None = Field(
        default=None,
        description="本次触发消息 ID（从历史中排除）",
    )


class KnowledgeSearchRequest(BaseModel):
    """agentKnowledgeSearch 请求（L1 只读）。"""

    query: str = Field(min_length=1, max_length=200, description="搜索关键词")
    limit: int = Field(default=5, ge=1, le=10, description="返回结果数量")


class AgentReplySource(BaseModel):
    """来源引用（契约 AgentReplySource）。"""

    reference: str = Field(min_length=1, max_length=200, description="引用标识")
    title: str | None = Field(default=None, max_length=200, description="标题")
    snippet: str | None = Field(default=None, max_length=1000, description="片段")


class AgentReplyRequest(BaseModel):
    """agentReplyMessage 请求（L1 写，需幂等键）。"""

    conversationId: str = Field(description="对话 ID（UUID）")
    content: str = Field(min_length=1, max_length=4000, description="回复内容")
    kind: str = Field(description="回复类型：ANSWER | CLARIFY")
    followUpQuestions: list[str] = Field(default_factory=list, description="追问问题列表")
    sources: list[AgentReplySource] = Field(default_factory=list, description="来源引用")


class AgentCreateWorkItemRequest(BaseModel):
    """agentCreateWorkItem 请求（L3 写，需幂等键）。"""

    type: str = Field(description="工单类型（WorkItemType 枚举）")
    objectId: str | None = Field(default=None, description="关联对象 ID（可空）")
    summary: str = Field(min_length=1, max_length=2000, description="材料摘要")
    attachmentIds: list[str] = Field(default_factory=list, description="附件 ID 列表")


class AgentCollectionHandoffRequest(BaseModel):
    """客服 Run 向独立 Collection Run 交接。"""

    conversationId: str = Field(description="原始对话 ID（UUID）")
    messageId: str = Field(description="原始消息 ID（UUID）")


# ── M5 维修 Agent 工具输入模型 ──


class WorkOrderContextQueryRequest(BaseModel):
    """query-work-order-context 请求（L1 只读）。"""

    workOrderId: str = Field(description="工单 ID（UUID）")
    includeRepairImages: bool = False


class AgentCreateWorkOrderRequest(BaseModel):
    """create-work-order 请求（L1 写，需幂等键）。"""

    unitId: str = Field(description="房屋 ID（UUID）")
    description: str = Field(min_length=1, max_length=2000, description="报修描述")
    contactPhone: str = Field(min_length=1, max_length=20, description="联系电话")
    category: str | None = Field(default=None, max_length=64, description="分类类别")
    conversationId: str | None = Field(default=None, description="关联对话 ID（UUID）")
    messageId: str | None = Field(default=None, description="关联消息 ID（UUID）")


class AgentClassifyWorkOrderRequest(BaseModel):
    """classify-work-order 请求（L1 写，需幂等键）。"""

    workOrderId: str = Field(description="工单 ID（UUID）")
    category: str = Field(min_length=1, max_length=64, description="分类类别")
    riskLevel: str = Field(description="风险等级：NORMAL | EMERGENCY | L3_RISK")
    l3Reason: str | None = Field(default=None, max_length=500, description="L3 高风险原因")
    recommendedRepairerId: str | None = Field(default=None, description="推荐维修人员 ID（UUID）")
    recommendationReason: str | None = Field(default=None, max_length=500, description="推荐理由")
    confidence: float = Field(ge=0.0, le=1.0, description="置信度 0~1")
    targetVersion: str = Field(description="工单版本号（乐观锁）")


class AgentAutoAssignRequest(BaseModel):
    """auto-assign-work-order 请求（L1 写，需幂等键）。"""

    workOrderId: str = Field(description="工单 ID（UUID）")
    repairerId: str = Field(description="维修人员 ID（UUID）")
    reason: str = Field(min_length=1, max_length=500, description="派单理由")
    targetVersion: str = Field(description="工单版本号（乐观锁）")


class AgentRequestApprovalRequest(BaseModel):
    """request-approval 请求（L2 写，需幂等键）。"""

    actionType: str = Field(description="审批类型：WORK_ORDER_ASSIGNMENT")
    targetType: str = Field(description="目标类型")
    targetId: str = Field(description="目标 ID（UUID）")
    reason: str = Field(min_length=1, max_length=1000, description="申请理由")
    expectedSideEffects: str | None = Field(default=None, max_length=1000, description="预期副作用")
    previousRequestId: str | None = Field(default=None, description="退回关联的原请求 ID")
    targetVersion: str = Field(description="目标版本号（乐观锁）")
    payload: dict[str, object] | None = Field(default=None, description="动作载荷")


# ── M7 财务追缴 Agent 工具输入模型 ──


class AgentRecordPromiseRequest(BaseModel):
    """record-payment-promise 请求（L1 写，需幂等键）。"""

    conversationId: str = Field(description="来源对话 ID（UUID）")
    messageId: str = Field(description="来源消息 ID（UUID）")
    unitId: str | None = Field(default=None, description="房屋 ID（UUID）")
    billId: str = Field(description="账单 ID（UUID）")
    promisedDate: str = Field(description="承诺日期 YYYY-MM-DD")
    amount: str | None = Field(default=None, description="承诺金额")


class AgentPauseCollectionDisputeRequest(BaseModel):
    """pause-collection-dispute 请求（L1 写，需幂等键）。"""

    unitId: str = Field(description="房屋 ID（UUID）")
    reason: str = Field(min_length=5, max_length=500, description="争议原因")
    sourceMessageId: str | None = Field(default=None, description="来源消息 ID（UUID）")
    relatedWorkOrderId: str | None = Field(default=None, description="关联工单 ID（UUID）")


class AgentSuggestRecoveryRequest(BaseModel):
    """suggest-collection-recovery 请求（L1 写，需幂等键）。"""

    disputeId: str = Field(description="争议 ID（UUID）")
    comment: str = Field(min_length=1, max_length=500, description="恢复建议理由")


class AgentSendReminderRequest(BaseModel):
    """send-reminder 请求（L1 写，需幂等键）。"""

    collectionTaskId: str = Field(description="催缴任务 ID（UUID）")
    scheduledDay: int = Field(ge=1, le=30, description="催缴天数：1/7/15")
    templateId: str = Field(min_length=1, max_length=64, description="模板 ID")


class AgentListPromisesRequest(BaseModel):
    """listPaymentPromises 请求（L1 只读）。"""

    ownerAccountId: str | None = Field(default=None, description="业主账号 ID（UUID）")
    status: str | None = Field(default=None, description="承诺状态")
    offset: int = Field(default=0, ge=0)
    limit: int = Field(default=20, ge=1, le=100)


class AgentListDisputesRequest(BaseModel):
    """listServiceDisputes 请求（L1 只读）。"""

    status: str | None = Field(default=None, description="争议状态")
    offset: int = Field(default=0, ge=0)
    limit: int = Field(default=20, ge=1, le=100)


# ==================== 工具输出模型 ====================


class ToolOutcome(StrEnum):
    """工具执行结果枚举（契约 ToolOutcome）。"""

    EXECUTED = "EXECUTED"
    PENDING_APPROVAL = "PENDING_APPROVAL"
    WORK_ITEM_CREATED = "WORK_ITEM_CREATED"
    REJECTED = "REJECTED"
    NEEDS_HUMAN = "NEEDS_HUMAN"
    FAILED = "FAILED"


class ToolResult(BaseModel):
    """工具执行统一结果（契约 ToolResult）。"""

    requestId: str = Field(description="请求 ID（UUID）")
    outcome: ToolOutcome
    result: dict[str, object] | None = Field(
        default=None, description="执行结果（对象 ID、状态等）"
    )
    approvalRequestId: str | None = Field(default=None, description="审批请求 ID")
    workItemId: str | None = Field(default=None, description="工单 ID")
    error: dict[str, object] | None = Field(default=None, description="错误信息（code + message）")


# ==================== 工具风险级别 ====================


class ToolRiskLevel(StrEnum):
    """工具风险级别（Agent Spec §11）。"""

    L1_READ = "L1_READ"
    L1_WRITE = "L1_WRITE"
    L2 = "L2"
    L3 = "L3"
