"""Strictly select from authorized context without persisting generated text."""

from dataclasses import dataclass

from pydantic import ValidationError

from agents.staffassistant.queryloop.contracts import (
    SUMMARY_OUTPUT_TOKENS,
    Closed,
    ConversationContext,
    SummaryIndexes,
    TurnInput,
    canonical,
    strict_load,
)
from model_gateway.contracts import Completion, CompletionRequest, Message, ModelBinding

_ISSUER = object()
_PROMPT = """输入只有已获准的近期结构化查询条件，按时间由早到晚排列。
将仍值得保留的条件按零起始下标选出。输出只包含 JSON 对象 {"sourceIndexes":[0]}；
只能引用实际给出的条件，不重复下标，不输出任何正文或增加字段。"""


@dataclass(frozen=True, slots=True, init=False)
class SummaryGrant:
    binding: ModelBinding
    foreground_model_id: str
    projection: str

    def __init__(self, issuer: object, turn: TurnInput) -> None:
        binding = turn.summary_binding
        context = turn.conversationContext
        if issuer is not _ISSUER or binding is None or context is None or not context.recentTurns:
            raise ValueError("Summary requires admitted historical context and binding")
        checked = ConversationContext.model_validate(
            context.model_dump(mode="json", exclude_none=True)
        )
        projection = checked.model_dump(mode="json", exclude_none=True, exclude={"sourceIndex"})
        object.__setattr__(self, "binding", binding)
        object.__setattr__(self, "foreground_model_id", turn.modelId)
        object.__setattr__(self, "projection", canonical(projection))

    def request(self, binding: ModelBinding) -> CompletionRequest:
        if binding != self.binding:
            raise ValueError("Summary binding mismatch")
        return CompletionRequest(
            binding=binding,
            messages=(
                Message(role="system", content=_PROMPT),
                Message(role="user", content=self.projection),
            ),
            response_format="json_object",
            temperature=0.1,
            max_output_tokens=SUMMARY_OUTPUT_TOKENS,
        )


def summary_grant(turn: TurnInput) -> SummaryGrant:
    return SummaryGrant(_ISSUER, turn)


class _Selection(Closed):
    sourceIndexes: SummaryIndexes


def summary_selection(result: Completion, count: int) -> tuple[int, ...] | None:
    text = result.text
    if result.finish_reason != "stop" or result.tool_calls or text is None or len(text) > 1000:
        return None
    try:
        indexes = _Selection.model_validate(strict_load(text)).sourceIndexes
    except (ValueError, ValidationError, RecursionError):
        return None
    if any(index >= count for index in indexes):
        return None
    return tuple(sorted(indexes))


def model_history(
    context: ConversationContext, indexes: tuple[int, ...] | None, *, summary_enabled: bool,
) -> dict[str, object]:
    """Keep fresh context and the explicitly selected source whole; compact older filters."""
    checked = ConversationContext.model_validate(context.model_dump(mode="json", exclude_none=True))
    if not summary_enabled:
        return checked.model_dump(mode="json", exclude_none=True, exclude={"sourceIndex"})
    # An older candidate admitted for summary stays out of the default foreground window.
    indexes = indexes or ()
    if any(not 0 <= i < len(checked.recentTurns) for i in indexes):
        raise ValueError("Unadmitted summary index")
    retained = set(range(max(0, len(checked.recentTurns) - 2), len(checked.recentTurns)))
    if checked.sourceIndex is not None:
        retained.add(checked.sourceIndex)
    recent = [
        checked.recentTurns[i].model_dump(mode="json", exclude_none=True)
        for i in sorted(retained)
    ]
    selected = [
        checked.recentTurns[i].model_dump(mode="json", exclude_none=True, exclude={"billNos"})
        for i in sorted(set(indexes) - retained)
    ]
    compact: dict[str, object] = {"recentTurns": recent}
    if filters := [row for row in selected if row]:
        summarized = compact | {"summary": filters}
        if len(canonical(summarized)) <= 2000:
            return summarized
    return compact
