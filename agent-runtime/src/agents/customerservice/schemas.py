"""客服 Agent 输出 Schema（agent-output-schema-v1）。

P006-M4-4b 步骤 1：定义模型结构化输出 Schema，与 Spec §5.2 对齐。
"""

from __future__ import annotations

from enum import StrEnum

from pydantic import BaseModel, Field


class IntentType(StrEnum):
    """意图类型枚举。"""

    CONSULTATION = "CONSULTATION"
    REPAIR = "REPAIR"
    COMPLAINT = "COMPLAINT"
    PAYMENT = "PAYMENT"
    OTHER = "OTHER"


class ActionPlan(StrEnum):
    """动作计划枚举。"""

    ANSWER = "ANSWER"
    CLARIFY = "CLARIFY"
    ESCALATE = "ESCALATE"
    ROUTE_TO_REPAIR = "ROUTE_TO_REPAIR"
    ROUTE_TO_COLLECTION = "ROUTE_TO_COLLECTION"


class Intent(BaseModel):
    """单个意图。"""

    type: IntentType = Field(description="意图类型")
    confidence: float = Field(ge=0.0, le=1.0, description="置信度 0~1")
    evidence: str = Field(description="模型判断依据摘要")
    relatedUnitId: str | None = Field(default=None, description="关联房屋/对象引用")


class AgentOutputSchemaV1(BaseModel):
    """agent-output-schema-v1：模型结构化输出 Schema。

    与 Spec §5.2 对齐：intents 保留全部识别结果，actionPlan 为顶层动作。
    """

    intents: list[Intent] = Field(description="意图列表，保留全部识别结果")
    clarificationQuestions: list[str] = Field(
        default_factory=list, description="追问问题列表（仅 CLARIFY 时有值）"
    )
    actionPlan: ActionPlan = Field(description="动作计划")
