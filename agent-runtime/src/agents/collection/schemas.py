"""财务追缴 Agent 输出 Schema（AGENT-003）。

M7-6：模型结构化输出 Schema，与 Agent Spec 对齐。
"""

from __future__ import annotations

from enum import StrEnum

from pydantic import BaseModel, Field


class DecisionType(StrEnum):
    """决策类型枚举。"""

    RECORD_PROMISE = "RECORD_PROMISE"
    PAUSE_DISPUTE = "PAUSE_DISPUTE"
    SUGGEST_RECOVERY = "SUGGEST_RECOVERY"
    REQUEST_LETTER = "REQUEST_LETTER"
    HUMAN_TASK = "HUMAN_TASK"


class CollectionOutputSchemaV1(BaseModel):
    """Agent 输出 Schema（collection-output-schema-v1）。"""

    decisionType: DecisionType = Field(description="决策类型")
    confidence: float = Field(ge=0.0, le=1.0, description="置信度 0~1")
    reasoning: str = Field(description="决策理由摘要")
    promisedDate: str | None = Field(default=None, description="承诺日期（RECORD_PROMISE 时必填）")
    promisedAmount: str | None = Field(
        default=None,
        description="承诺金额（RECORD_PROMISE 时可选）",
    )
    disputeReason: str | None = Field(
        default=None,
        description="争议原因（PAUSE_DISPUTE 时必填）",
    )
    recoverySuggestion: str | None = Field(
        default=None,
        description="恢复建议（SUGGEST_RECOVERY 时）",
    )
