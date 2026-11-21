"""Closed wire types between Java, the registered LangGraph, and DeepSeek."""

import hashlib
import json
import re
from datetime import date
from typing import Annotated, Any, Literal
from uuid import UUID

from pydantic import BaseModel, ConfigDict, Field, JsonValue, ValidationError, field_validator

from model_gateway.contracts import ModelBinding, ModelId, Revision
from model_gateway.deployment import DeploymentFingerprint

VERSION = "staff-query-tools-v1"
PROMPT_VERSION = "staff-query-loop-reason-v1"
OUTPUT_TOKENS = 1024
Role = Literal["ROLE-001", "ROLE-002", "ROLE-003"]
StepStatus = Literal["OK", "TOOL_ERROR", "REJECTED"]
TurnStatus = Literal["RUNNING", "SUCCEEDED", "FAILED"]
ToolId = Annotated[str, Field(pattern=r"^[a-z][a-z0-9_.-]{0,63}$", max_length=64)]


class Closed(BaseModel):
    model_config = ConfigDict(extra="forbid", frozen=True, allow_inf_nan=False)


class SourceFilters(Closed):
    period: str = Field(pattern=r"^[1-9][0-9]{3}-(0[1-9]|1[0-2])$")
    asOfDate: date
    feeType: Literal["PROPERTY_FEE"]
    minArrearsDays: int | None = Field(None, strict=True, ge=0, le=3650)


class TurnInput(Closed):
    turnId: UUID
    tenantId: UUID
    communityId: UUID
    actorId: UUID
    role: Role
    question: str = Field(min_length=1, max_length=300)
    modelId: ModelId
    modelConfigRevision: Revision
    deploymentFingerprint: DeploymentFingerprint | None
    catalogVersion: str = Field(min_length=1, max_length=64)
    catalogDigest: str = Field(pattern=r"^[a-f0-9]{64}$")
    asOfDate: date
    sourceFilters: SourceFilters | None = None

    @field_validator("question")
    @classmethod
    def nonblank(cls, value: str) -> str:
        if not value.strip() or any(0xD800 <= ord(ch) <= 0xDFFF for ch in value):
            raise ValueError("Invalid question")
        return value

    @property
    def binding(self) -> ModelBinding:
        return ModelBinding(model_id=self.modelId, config_revision=self.modelConfigRevision)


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


def parse_decision(raw: str | None) -> ToolDecision | FinalDecision | None:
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


class Progress(Receipt):
    status: TurnStatus
    steps: tuple[TraceStep, ...]
    modelCalls: int
    answer: str | None = None
    failureCode: str | None = None
    unpaidResult: UnpaidResult | None = None
