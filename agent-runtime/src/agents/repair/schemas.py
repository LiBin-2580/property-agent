"""维修 Agent 输出 Schema（agent-output-schema-v1 work-order-decision）。

Agent Spec §7.6：分类、风险判定、推荐维修人员、派单决策。
"""

from __future__ import annotations

from enum import StrEnum

from pydantic import BaseModel, Field


class RiskLevel(StrEnum):
    """风险等级枚举（Agent Spec §7.4/§7.5）。"""

    NORMAL = "NORMAL"
    EMERGENCY = "EMERGENCY"
    L3_RISK = "L3_RISK"


class AssignmentDecision(StrEnum):
    """派单决策枚举（Agent Spec §7.5）。"""

    AUTO_ASSIGN = "AUTO_ASSIGN"
    REQUEST_APPROVAL = "REQUEST_APPROVAL"
    HUMAN_TASK = "HUMAN_TASK"


class WorkOrderDecisionSchemaV1(BaseModel):
    """agent-output-schema-v1 work-order-decision：维修 Agent 结构化输出。

    与 Agent Spec §7.6 对齐。
    """

    category: str = Field(min_length=1, max_length=64, description="工单分类类别")
    riskLevel: RiskLevel = Field(description="风险等级")
    l3Reason: str | None = Field(default=None, max_length=500, description="L3_RISK 时必填的原因")
    recommendedRepairerId: str | None = Field(default=None, description="推荐维修人员 ID（UUID）")
    recommendationReason: str = Field(max_length=500, description="推荐理由")
    assignmentDecision: AssignmentDecision = Field(description="派单决策")
    confidence: float = Field(ge=0.0, le=1.0, description="置信度 0~1")
    evidenceConflict: bool | None = Field(default=None, strict=True)
