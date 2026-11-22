"""One native decision per approved, independent completion."""

from pydantic import ValidationError

from agents.staffassistant.queryloop.catalog import Tool
from agents.staffassistant.queryloop.contracts import (
    ClarifyDecision,
    FinalDecision,
    ToolDecision,
)
from model_gateway.contracts import Completion, ToolSpec

_CLARIFY_ARGS = frozenset({"field", "question", "options"})


def native_tools(tools: tuple[Tool, ...], *, clarify_enabled: bool) -> tuple[ToolSpec, ...]:
    specs = tuple(tool.native_spec() for tool in tools)
    if not clarify_enabled:
        return specs
    return (
        *specs,
        ToolSpec(
            name="clarify",
            description="仅在缺少、混淆账期或逾期天数下限时提出结构化问题。",
            parameters={
                "type": "object",
                "additionalProperties": False,
                "properties": {
                    "field": {"type": "string", "enum": ["period", "minArrearsDays"]},
                    "question": {"type": "string", "minLength": 1, "maxLength": 200},
                    "options": {
                        "type": "array",
                        "maxItems": 10,
                        "items": {"type": "string", "maxLength": 7},
                    },
                },
                "required": ["field", "question"],
            },
        ),
    )


def parse_native_decision(
    result: Completion, tools: tuple[Tool, ...], *, clarify_enabled: bool
) -> ToolDecision | FinalDecision | ClarifyDecision | None:
    try:
        if result.finish_reason == "stop" and not result.tool_calls:
            text = result.text
            if text is None or text.lstrip().startswith(("{", "[", "```")):
                return None
            text.encode("utf-8")
            return FinalDecision(action="FINAL", answer=text)
        if result.finish_reason != "tool_calls" or len(result.tool_calls) != 1:
            return None
        call = result.tool_calls[0]
        if call.name == "clarify":
            if not clarify_enabled or not call.arguments.keys() <= _CLARIFY_ARGS:
                return None
            return ClarifyDecision.model_validate(
                {"action": "CLARIFY", **call.arguments}, strict=True
            )
        for tool in tools:
            if tool.native_name == call.name and tool.accepts(call.arguments):
                return ToolDecision(action="TOOL", tool_id=tool.id, arguments=call.arguments)
    except (UnicodeError, ValidationError):
        return None
    return None
