"""One in-process operation and its bounded public/read-only progress."""

from dataclasses import dataclass, field

from agents.staffassistant.queryloop.catalog import ToolCatalog
from agents.staffassistant.queryloop.contracts import (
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
    consecutive_failures: int = 0
    failed_actions: set[tuple[str, str]] = field(default_factory=set)
    status: TurnStatus = "RUNNING"
    answer: str | None = None
    failure_code: str | None = None
    unpaid: UnpaidResult | None = None

    def fail(self, code: str, message: str) -> None:
        self.status = "FAILED"
        self.failure_code = code
        self.answer = message

    def finish(self, answer: str) -> None:
        self.status = "SUCCEEDED"
        self.answer = answer

    def limited(self, reason: str) -> str:
        prefix = reason + "，未完成的查询仍待确认。\n"
        facts = observed_facts(
            self.observations, (t.id for t in self.catalog.for_role(self.request.role))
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
        )
