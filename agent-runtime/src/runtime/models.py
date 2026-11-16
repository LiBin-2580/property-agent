"""Runtime API Pydantic 模型（字段与 OpenAPI v1.0.2 完全一致）。

审查修订第 7 条：逐项断言字段名、必填项、枚举、时间格式。
"""

from __future__ import annotations

from datetime import date, datetime
from enum import StrEnum
from uuid import UUID

from pydantic import AwareDatetime, BaseModel, ConfigDict, Field, field_validator

# ==================== 状态枚举 ====================


class AgentRunState(StrEnum):
    """Agent Run 状态（契约 AgentRunState）。"""

    QUEUED = "QUEUED"
    RUNNING = "RUNNING"
    WAITING_APPROVAL = "WAITING_APPROVAL"
    WAITING_HUMAN = "WAITING_HUMAN"
    SUCCEEDED = "SUCCEEDED"
    FAILED = "FAILED"
    CANCELLED = "CANCELLED"


class AgentType(StrEnum):
    """Agent 类型（契约 AgentRunCreateRequest.agentType）。"""

    CUSTOMER_SERVICE = "CUSTOMER_SERVICE"
    WORK_ORDER = "WORK_ORDER"
    COLLECTION = "COLLECTION"
    ORCHESTRATOR = "ORCHESTRATOR"


class ApprovalActionType(StrEnum):
    """审批动作类型（契约 ApprovalActionType）。"""

    WORK_ORDER_ASSIGNMENT = "WORK_ORDER_ASSIGNMENT"
    WORK_ORDER_PRIORITY_CHANGE = "WORK_ORDER_PRIORITY_CHANGE"
    COLLECTION_RESUME = "COLLECTION_RESUME"
    COLLECTION_LETTER_SEND = "COLLECTION_LETTER_SEND"


# ==================== 请求模型 ====================


class AgentRunCreateRequest(BaseModel):
    """submitAgentRun 请求体（契约 AgentRunCreateRequest）。

    required: [agentRunId, agentType, tenantId, communityId, payloadVersion, payload]
    """

    agentRunId: str = Field(description="稳定幂等标识（UUID）")
    agentType: AgentType
    tenantId: str = Field(description="租户 ID（UUID）")
    communityId: str = Field(description="小区 ID（UUID）")
    payloadVersion: str = Field(description="载荷版本")
    payload: dict[str, object] = Field(description="版本化 Run 载荷")
    correlationId: str | None = Field(default=None, description="关联 ID")


class AgentRunResumeRequest(BaseModel):
    """resumeAgentRun 请求体（契约 AgentRunResumeRequest）。

    required: [approvedRequestId, actionType, targetId, targetVersion]
    """

    approvedRequestId: str = Field(description="审批请求 ID（UUID）")
    actionType: ApprovalActionType
    targetId: str = Field(description="目标对象 ID（UUID）")
    targetVersion: str = Field(description="目标对象版本")


# ==================== 响应模型 ====================


class AgentRunResponse(BaseModel):
    """Agent Run 响应（契约 AgentRunResponse）。

    required: [id, agentType, status, createdAt]
    """

    id: str = Field(description="Run ID（UUID）")
    agentRunId: str | None = Field(default=None, description="稳定幂等标识")
    agentType: AgentType
    status: AgentRunState
    waitingFor: str | None = Field(default=None, description="等待审批/等待人工说明")
    currentSubgraph: str | None = Field(default=None, description="当前子图")
    createdAt: datetime
    updatedAt: datetime | None = Field(default=None)


class PageInfo(BaseModel):
    """分页信息（契约 PageInfo）。"""

    total: int = Field(ge=0)
    offset: int = Field(ge=0)
    limit: int = Field(ge=1)


class AgentRunPage(BaseModel):
    """Run 分页列表（契约 AgentRunPage = PageInfo + items）。"""

    total: int = Field(ge=0)
    offset: int = Field(ge=0)
    limit: int = Field(ge=1)
    items: list[AgentRunResponse] = Field(default_factory=list)


class RuntimeOperationsAgentType(StrEnum):
    CUSTOMER_SERVICE = "CUSTOMER_SERVICE"
    WORK_ORDER = "WORK_ORDER"
    COLLECTION = "COLLECTION"


class RuntimeOperationsSnapshotRequest(BaseModel):
    model_config = ConfigDict(extra="forbid")

    tenantId: UUID
    communityId: UUID
    agentTypes: list[RuntimeOperationsAgentType] = Field(min_length=1, max_length=3)
    failureWindowMinutes: int = Field(strict=True, ge=1, le=1440)
    runningAgeSeconds: int = Field(strict=True, ge=1, le=86400)

    @field_validator("agentTypes")
    @classmethod
    def unique_agent_types(
        cls, agent_types: list[RuntimeOperationsAgentType]
    ) -> list[RuntimeOperationsAgentType]:
        if len(set(agent_types)) != len(agent_types):
            raise ValueError("Agent types must be unique")
        return agent_types


class RuntimeOperationsActiveRuns(BaseModel):
    queued: int = Field(ge=0)
    running: int = Field(ge=0)
    waitingApproval: int = Field(ge=0)
    waitingHuman: int = Field(ge=0)


class RuntimeOperationsDailyRuns(BaseModel):
    date: date
    count: int = Field(ge=0)


class RuntimeOperationsSnapshot(BaseModel):
    observedAt: datetime
    agentTypes: list[RuntimeOperationsAgentType] = Field(min_length=1, max_length=3)
    activeRuns: RuntimeOperationsActiveRuns
    dailyRuns: list[RuntimeOperationsDailyRuns] = Field(min_length=7, max_length=7)
    recentFailures: int = Field(ge=0)
    longRunning: int = Field(ge=0)


class RuntimeRunStatusRequest(BaseModel):
    model_config = ConfigDict(extra="forbid")

    runId: UUID
    tenantId: UUID
    communityId: UUID
    agentType: AgentType


class RuntimeRunStatusSnapshot(BaseModel):
    model_config = ConfigDict(extra="forbid")

    status: AgentRunState
    createdAt: AwareDatetime
    updatedAt: AwareDatetime
    observedAt: AwareDatetime


# ==================== Problem Details ====================


class ProblemDetails(BaseModel):
    """RFC 9457 Problem Details（契约 ProblemDetails）。"""

    type: str = Field(default="about:blank")
    title: str
    status: int
    detail: str = ""
    code: str = Field(default="", description="稳定错误码")
    instance: str | None = Field(default=None)
