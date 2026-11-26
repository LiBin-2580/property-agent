"""One in-process operation and its bounded public/read-only progress."""

import time
from dataclasses import dataclass, field

from agents.staffassistant.queryloop.catalog import ToolCatalog
from agents.staffassistant.queryloop.contracts import (
    MAX_MODEL_CALLS,
    ActiveTool,
    Clarification,
    ClarificationField,
    ModelCallRecord,
    Observation,
    Progress,
    TurnInput,
    TurnStatus,
    UnpaidResult,
)
from agents.staffassistant.queryloop.facts import observed_facts


@dataclass
class Run:
    request: TurnInput
    catalog: ToolCatalog
    profile: str
    observations: list[Observation] = field(default_factory=list)
    model_calls: int = 0
    model_call_records: list[ModelCallRecord] = field(default_factory=list)
    consecutive_failures: int = 0
    failed_actions: set[tuple[str, str]] = field(default_factory=set)
    status: TurnStatus = "RUNNING"
    answer: str | None = None
    failure_code: str | None = None
    unpaid: UnpaidResult | None = None
    clarification: Clarification | None = None
    active_tool: ActiveTool | None = None
    started_at: float = field(default_factory=time.monotonic)
    summary_source_indexes: tuple[int, ...] | None = None

    @property
    def running(self) -> bool:
        return self.status == "RUNNING"

    @property
    def model_call_limit(self) -> int:
        return min(MAX_MODEL_CALLS, 2 * self.catalog.max_steps + 2)

    @property
    def summary_indexes(self) -> tuple[int, ...] | None:
        if self.summary_source_indexes is not None:
            return self.summary_source_indexes
        return self.request.summarySourceIndexes

    def started_offset(self, started: float | None) -> int | None:
        if started is None or not self.request.audit_model_calls:
            return None
        offset = round((started - self.started_at) * 1000)
        return offset if 0 <= offset <= 120000 else None

    def fail(self, code: str, message: str) -> None:
        if self.status == "CANCELLED":
            return
        self.status = "FAILED"
        self.failure_code = code
        self.answer = message

    def finish(self, answer: str) -> None:
        if self.status == "CANCELLED":
            return
        self.status = "SUCCEEDED"
        self.answer = answer

    def clarify(self, field: ClarificationField, options: list[str]) -> None:
        if self.status == "CANCELLED":
            return
        question = {
            "period": "要查哪个月的未缴物业费？",
            "minArrearsDays": "要查至少逾期多少天的未缴物业费？",
        }[field]
        self.status = "CLARIFY"
        self.clarification = Clarification(
            field=field, question=question, options=options, allowFreeText=True
        )

    def cancel(self) -> bool:
        if not self.running:
            return False
        self.status = "CANCELLED"
        self.active_tool = None
        return True

    def limited(self, reason: str) -> str:
        prefix = reason + "，未完成的查询仍待确认。\n"
        facts = observed_facts(
            self.observations, (t.id for t in self.catalog.for_roles(self.request.effective_roles))
        )
        return prefix + facts.summarize(2000 - len(prefix))

    def progress(self) -> Progress:
        return Progress(
            turnId=self.request.turnId,
            status=self.status,
            steps=tuple(o.step for o in self.observations),
            modelCalls=self.model_calls,
            answer=self.answer,
            failureCode=self.failure_code,
            unpaidResult=self.unpaid if self.status == "SUCCEEDED" else None,
            clarification=self.clarification if self.status == "CLARIFY" else None,
            modelCallRecords=tuple(self.model_call_records) or None,
            activeTool=self.active_tool if self.status == "RUNNING" else None,
            summarySourceIndexes=self.summary_source_indexes
            if self.status in ("SUCCEEDED", "CLARIFY")
            else None,
        )
