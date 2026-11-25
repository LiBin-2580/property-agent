"""Closed wire types between Java, the registered LangGraph, and DeepSeek."""

import hashlib
import json
import re
from datetime import date
from typing import Annotated, Any, Literal
from uuid import UUID

from pydantic import (
    AfterValidator,
    BaseModel,
    ConfigDict,
    Field,
    JsonValue,
    ValidationError,
    field_validator,
    model_validator,
)

from model_gateway.contracts import FinishReason, ModelBinding, ModelId, Revision
from model_gateway.deployment import DeploymentFingerprint
from model_gateway.schemas import DEFAULT_MODEL

VERSION = "staff-query-tools-v4"
PROMPT_VERSION = "staff-query-loop-reason-v1"
DEMO_PROMPT_VERSION = "staff-query-loop-reason-v2"
SUMMARY_PROMPT_VERSION = "staff-query-loop-summary-v1"
OUTPUT_TOKENS = 1024
SUMMARY_OUTPUT_TOKENS = 800
MAX_MODEL_CALLS = 14
MAX_ESTIMATED_COST_MICROS_CNY = 10_000_000_000
Role = Literal["ROLE-001", "ROLE-002", "ROLE-003"]
StepStatus = Literal["OK", "TOOL_ERROR", "REJECTED"]
TurnStatus = Literal["RUNNING", "SUCCEEDED", "FAILED", "CLARIFY", "CANCELLED"]
Period = Annotated[str, Field(pattern=r"^[1-9][0-9]{3}-(0[1-9]|1[0-2])$")]
ClarificationField = Literal["period", "minArrearsDays"]
DecisionKind = Literal["TOOL", "FINAL", "CLARIFY"]
_PERIOD = re.compile(r"[1-9][0-9]{3}-(?:0[1-9]|1[0-2])")
_ARREARS_DAYS = re.compile(r"[1-9][0-9]{0,3}")
DemoBillNo = Annotated[str, Field(pattern=r"^[A-Z][0-9]{2}$", max_length=3)]
ToolId = Annotated[str, Field(pattern=r"^[a-z][a-z0-9_.-]{0,63}$", max_length=64)]
StartedOffset = Annotated[int, Field(strict=True, ge=0, le=120000)]
SourceIndex = Annotated[int, Field(strict=True, ge=0, le=2)]


def _unique_indexes(values: tuple[int, ...]) -> tuple[int, ...]:
    if len(values) != len(set(values)):
        raise ValueError("Duplicate summary source index")
    return values


SummaryIndexes = Annotated[tuple[SourceIndex, ...], Field(max_length=3), AfterValidator(
    _unique_indexes
)]


class Closed(BaseModel):
    model_config = ConfigDict(extra="forbid", frozen=True, allow_inf_nan=False)


def valid_clarification_value(field: ClarificationField, value: str) -> bool:
    if field == "period":
        return _PERIOD.fullmatch(value) is not None
    return _ARREARS_DAYS.fullmatch(value) is not None and int(value) <= 3650


class SourceFilters(Closed):
    period: str = Field(pattern=r"^[1-9][0-9]{3}-(0[1-9]|1[0-2])$")
    asOfDate: date
    feeType: Literal["PROPERTY_FEE"]
    minArrearsDays: int | None = Field(None, strict=True, ge=0, le=3650)


class HistoricalTurn(Closed):
    period: Period | None = None
    feeType: Literal["PROPERTY_FEE"] | None = None
    asOfDate: str | None = Field(None, pattern=r"^[1-9][0-9]{3}-[0-9]{2}-[0-9]{2}$")
    minArrearsDays: int | None = Field(None, strict=True, ge=0, le=3650)
    billNos: tuple[DemoBillNo, ...] | None = Field(None, max_length=20)
    clarificationAnswer: str | None = Field(None, max_length=7)

    @model_validator(mode="after")
    def normalized(self) -> "HistoricalTurn":
        if not self.model_fields_set or any(
            getattr(self, k) is None for k in self.model_fields_set
        ):
            raise ValueError("Empty history field")
        if self.asOfDate is not None:
            date.fromisoformat(self.asOfDate)
        if self.billNos is not None and len(set(self.billNos)) != len(self.billNos):
            raise ValueError("Duplicate historical bill number")
        if self.clarificationAnswer is not None and not any(
            valid_clarification_value(field, self.clarificationAnswer)
            for field in ("period", "minArrearsDays")
        ):
            raise ValueError("Invalid historical clarification answer")
        return self


class ConversationContext(Closed):
    recentTurns: tuple[HistoricalTurn, ...] = Field(max_length=3)
    sourceIndex: SourceIndex | None = None

    @model_validator(mode="after")
    def bounded(self) -> "ConversationContext":
        size = len(canonical(self.model_dump(mode="json", exclude_none=True)))
        if size > 2000 or sum(len(t.billNos or ()) for t in self.recentTurns) > 20:
            raise ValueError("Conversation projection exceeds its budget")
        if self.sourceIndex is not None and self.sourceIndex >= len(self.recentTurns):
            raise ValueError("Selected history source must be present in the projection")
        return self


class ToolTraceHint(Closed):
    toolId: ToolId
    status: StepStatus


class TurnInput(Closed):
    turnId: UUID
    tenantId: UUID
    communityId: UUID
    actorId: UUID
    role: Role
    roles: tuple[Role, ...] = Field(default=(), max_length=3)
    lastToolId: ToolId | None = None
    question: str = Field(min_length=1, max_length=300)
    modelId: ModelId
    modelConfigRevision: Revision
    deploymentFingerprint: DeploymentFingerprint | None
    catalogVersion: str = Field(min_length=1, max_length=64)
    catalogDigest: str = Field(pattern=r"^[a-f0-9]{64}$")
    asOfDate: date
    sourceFilters: SourceFilters | None = None
    conversationMode: bool = Field(default=False, strict=True)
    clarifyEnabled: bool = Field(default=False, strict=True)
    modelCallAuditEnabled: bool = Field(default=False, strict=True)
    nativeTools: bool = Field(default=False, strict=True)
    conversationContext: ConversationContext | None = None
    summaryEnabled: bool = Field(default=False, strict=True)
    summaryModelConfigRevision: Revision | None = None
    summaryDeploymentFingerprint: DeploymentFingerprint | None = None
    summarySourceIndexes: SummaryIndexes | None = None
    toolTraceHints: tuple[ToolTraceHint, ...] = Field(default=(), max_length=6)

    @model_validator(mode="after")
    def demo_context(self) -> "TurnInput":
        if self.conversationContext is not None and not self.demo_mode:
            raise ValueError("Historical context requires conversation admission")
        if (self.summaryEnabled or self.toolTraceHints) and (
            self.conversationContext is None or not self.conversationContext.recentTurns
        ):
            raise ValueError("Summary and trace hints require admitted historical context")
        if self.summaryModelConfigRevision is not None or self.summaryDeploymentFingerprint:
            if (
                not self.summaryEnabled
                or self.modelId == DEFAULT_MODEL
                or self.summaryModelConfigRevision is None
                or self.summaryDeploymentFingerprint is None
            ):
                raise ValueError("Invalid separate summary binding")
        if self.summarySourceIndexes is not None and (
            not self.summaryEnabled
            or self.conversationContext is None
            or any(
                i >= len(self.conversationContext.recentTurns) for i in self.summarySourceIndexes
            )
        ):
            raise ValueError("Summary sources must reference admitted context")
        return self

    @property
    def demo_mode(self) -> bool:
        return self.conversationMode or self.clarifyEnabled

    @property
    def effective_roles(self) -> tuple[Role, ...]:
        return self.roles or (self.role,)

    @model_validator(mode="after")
    def admitted_roles(self) -> "TurnInput":
        if self.roles and (
            len(set(self.roles)) != len(self.roles) or self.role not in self.roles
        ):
            raise ValueError("Invalid admitted role union")
        return self

    @property
    def prompt_version(self) -> str:
        return DEMO_PROMPT_VERSION if self.demo_mode else PROMPT_VERSION

    @field_validator("question")
    @classmethod
    def nonblank(cls, value: str) -> str:
        if not value.strip() or any(0xD800 <= ord(ch) <= 0xDFFF for ch in value):
            raise ValueError("Invalid question")
        return value

    @property
    def binding(self) -> ModelBinding:
        return ModelBinding(model_id=self.modelId, config_revision=self.modelConfigRevision)

    @property
    def summary_binding(self) -> ModelBinding | None:
        if not self.summaryEnabled:
            return None
        if self.modelId == DEFAULT_MODEL:
            return self.binding
        if self.summaryModelConfigRevision is None:
            return None
        return ModelBinding(model_id=DEFAULT_MODEL, config_revision=self.summaryModelConfigRevision)

    @property
    def audit_model_calls(self) -> bool:
        return self.modelCallAuditEnabled or self.summaryEnabled


class Receipt(Closed):
    turnId: UUID


class ToolDecision(Closed):
    action: Literal["TOOL"]
    tool_id: ToolId
    arguments: dict[str, JsonValue]


class FinalDecision(Closed):
    action: Literal["FINAL"]
    answer: str = Field(min_length=1, max_length=2000)

    @field_validator("answer")
    @classmethod
    def nonblank(cls, value: str) -> str:
        if not value.strip():
            raise ValueError("Empty answer")
        return value.strip()


class Clarification(Closed):
    field: ClarificationField
    question: str = Field(min_length=1, max_length=200)
    options: list[Annotated[str, Field(max_length=7)]] = Field(default_factory=list, max_length=10)
    allowFreeText: bool = Field(default=True, strict=True)

    @field_validator("question")
    @classmethod
    def nonblank(cls, question: str) -> str:
        if not question.strip():
            raise ValueError("Empty clarification question")
        return question

    @model_validator(mode="after")
    def canonical_options(self) -> "Clarification":
        if any(not valid_clarification_value(self.field, option) for option in self.options):
            raise ValueError("Invalid clarification option")
        return self


class ClarifyDecision(Clarification):
    action: Literal["CLARIFY"]


def unique_keys(pairs: list[tuple[str, Any]]) -> dict[str, Any]:
    result: dict[str, Any] = {}
    for key, value in pairs:
        if key in result:
            raise ValueError("Duplicate JSON field")
        result[key] = value
    return result


def strict_load(raw: str | bytes) -> Any:
    def invalid_constant(_: str) -> None:
        raise ValueError("Non-finite JSON")

    return json.loads(raw, object_pairs_hook=unique_keys, parse_constant=invalid_constant)


def canonical(value: object) -> str:
    return json.dumps(
        value, ensure_ascii=False, sort_keys=True, separators=(",", ":"), allow_nan=False
    )


def digest(value: object) -> str:
    return hashlib.sha256(canonical(value).encode()).hexdigest()


def parse_decision(
    raw: str | None, *, clarify_enabled: bool = False
) -> ToolDecision | FinalDecision | ClarifyDecision | None:
    if not raw or len(raw) > 12000:
        return None
    try:
        data = strict_load(raw)
        if not isinstance(data, dict):
            return None
        # Reject unpaired Unicode surrogates and infinities before any later serialization.
        canonical(data).encode("utf8")
        if data.get("action") == "TOOL":
            return ToolDecision.model_validate(data, strict=True)
        if clarify_enabled and data.get("action") == "CLARIFY":
            return ClarifyDecision.model_validate(data, strict=True)
        return FinalDecision.model_validate(data, strict=True)
    except (ValueError, ValidationError, RecursionError):
        return None


class TraceStep(Closed):
    stepNo: int
    toolId: str
    argsDigest: str
    status: StepStatus
    durationMs: int
    promptVersion: str = PROMPT_VERSION
    startedOffsetMs: StartedOffset | None = None


class Observation(Closed):
    step: TraceStep
    rows: int
    payload: str  # bounded JSON observation, never returned as part of a public progress trace


class UnpaidResult(Closed):
    people: int = Field(strict=True, ge=0)
    bills: int = Field(strict=True, ge=0)
    amount: str = Field(max_length=40, pattern=r"^[0-9]+(?:\.[0-9]+)?$")
    unassignedBills: int = Field(strict=True, ge=0)
    unassignedAmount: str = Field(max_length=40, pattern=r"^[0-9]+(?:\.[0-9]+)?$")
    billNos: tuple[Annotated[str, Field(max_length=32)], ...] = Field(max_length=100)
    readAt: str = Field(max_length=64)

    @field_validator("readAt")
    @classmethod
    def timestamp(cls, value: str) -> str:
        from datetime import datetime

        if (
            not re.search(r"(?:Z|[+-]\d\d:\d\d)$", value)
            or datetime.fromisoformat(value).tzinfo is None
        ):
            raise ValueError("Timestamp requires an offset")
        return value


class ModelCallRecord(Closed):
    callNo: int = Field(strict=True, ge=1, le=MAX_MODEL_CALLS)
    stepNo: int | None = Field(default=None, strict=True, ge=1, le=6)
    modelId: ModelId
    promptVersion: str = Field(
        pattern=r"^staff-query-loop-(?:reason|summary)-v[1-9][0-9]*$", max_length=64
    )
    inputTokens: int | None = Field(default=None, strict=True, ge=0, le=2147483647)
    outputTokens: int | None = Field(default=None, strict=True, ge=0, le=2147483647)
    latencyMs: int = Field(strict=True, ge=0)
    finishReason: FinishReason | None = None
    decisionKind: DecisionKind | None = None
    invalidOutput: bool = Field(strict=True)
    startedOffsetMs: StartedOffset | None = None
    purpose: Literal["SUMMARY"] | None = None
    estimatedCostMicrosCny: int | None = Field(
        default=None, strict=True, ge=0, le=MAX_ESTIMATED_COST_MICROS_CNY
    )


class ActiveTool(Closed):
    stepNo: int = Field(strict=True, ge=1, le=6)
    toolId: ToolId


class Progress(Receipt):
    status: TurnStatus
    steps: tuple[TraceStep, ...]
    modelCalls: int
    answer: str | None = None
    failureCode: str | None = None
    unpaidResult: UnpaidResult | None = None
    clarification: Clarification | None = None
    modelCallRecords: tuple[ModelCallRecord, ...] | None = Field(None, max_length=MAX_MODEL_CALLS)
    activeTool: ActiveTool | None = None
    summarySourceIndexes: SummaryIndexes | None = None
