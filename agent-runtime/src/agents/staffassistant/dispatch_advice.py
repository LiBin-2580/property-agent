"""Choose one read action at a durable Java-owned work-order checkpoint."""

import json
from collections.abc import Awaitable, Callable
from typing import Literal, NotRequired, TypedDict, cast

from langgraph.graph import END, START, StateGraph

from model_gateway.catalog import STAFF_TOOL_OUTPUT_TOKENS
from model_gateway.client import ModelGatewayError
from model_gateway.contracts import (
    Completion,
    CompletionRequest,
    Message,
    ModelBinding,
    ToolCall,
    ToolSpec,
)
from model_gateway.gateway import ModelGateway
from model_gateway.schemas import ErrorCategory
from model_gateway.staff_templates import (
    CANDIDATES_DESCRIPTION,
    DISPATCH_QUESTION,
    QUERY_DESCRIPTION,
    ApprovedCompletion,
)

Phase = Literal["CHECK_PENDING", "SELECT_NEXT"]
Action = Literal["CHECK_PENDING", "LIST_CANDIDATES", "FINISH"]


class DecisionState(TypedDict):
    run_id: str
    binding: ModelBinding
    phase: Phase
    has_pending: bool | None
    permitted_action: NotRequired[Action]


class DecisionResult(TypedDict):
    action: Action


class _WorkingState(DecisionState, total=False):
    proposed: Action
    action: Action


def _tool(name: str, description: str) -> dict[str, object]:
    return {
        "name": name,
        "description": description,
        "parameters": {"type": "object", "properties": {}, "additionalProperties": False},
    }


def _semantic_permission(state: DecisionState, request: CompletionRequest) -> ApprovedCompletion:
    """Only this published question, its two reads and one confirmed business fact are public."""
    permission = (
        ApprovedCompletion(state["binding"], "DISPATCH_QUERY")
        if state["phase"] == "CHECK_PENDING"
        else ApprovedCompletion(state["binding"], "DISPATCH_NEXT", state["has_pending"])
    )
    if request != permission.request():
        raise ModelGatewayError(ErrorCategory.INVALID_REQUEST, "Unapproved dispatch projection")
    return permission


def _proposal(reply: Completion) -> Action:
    if reply.finish_reason == "tool_calls" and len(reply.tool_calls) == 1:
        call = reply.tool_calls[0]
        if not call.arguments and not reply.text:
            if call.name == "query_pending":
                return "CHECK_PENDING"
            if call.name == "list_candidates":
                return "LIST_CANDIDATES"
    if reply.finish_reason == "stop" and (reply.text or "").strip() == "FINISH":
        return "FINISH"
    raise ModelGatewayError(ErrorCategory.INVALID_MODEL_OUTPUT, "Invalid dispatch action")


def _confirm(state: _WorkingState) -> DecisionResult:
    """Only publish the proposed action if the current checkpoint permits it."""
    expected = state.get("permitted_action")
    if expected is None:
        # Frozen v1 compatibility for previously signed callers without an action grant.
        expected = (
            "CHECK_PENDING"
            if state["phase"] == "CHECK_PENDING"
            else ("LIST_CANDIDATES" if state["has_pending"] else "FINISH")
        )
    if state["proposed"] != expected:
        raise ModelGatewayError(ErrorCategory.INVALID_MODEL_OUTPUT, "Unconfirmed dispatch action")
    return {"action": expected}


def build_dispatch_advice(gateway: ModelGateway) -> Callable[[DecisionState], Awaitable[Action]]:
    """Java owns the checkpoint between these two model decisions and all business tool reads."""

    async def propose(
        state: DecisionState,
        messages: tuple[Message, ...],
        tools: tuple[ToolSpec, ...],
        choice: Literal["required", "auto"],
    ) -> dict[str, Action]:
        req = CompletionRequest(
            binding=state["binding"],
            messages=messages,
            tools=tools,
            tool_choice=choice,
            max_output_tokens=STAFF_TOOL_OUTPUT_TOKENS,
        )
        reply = await gateway.complete(
            _semantic_permission(state, req), agent_run_id=state["run_id"]
        )
        return {"proposed": _proposal(reply)}

    question = Message(role="user", content=DISPATCH_QUESTION)
    query = ToolSpec.model_validate(_tool("query_pending", QUERY_DESCRIPTION))
    candidates = ToolSpec.model_validate(_tool("list_candidates", CANDIDATES_DESCRIPTION))

    async def inspect_queue(state: DecisionState) -> dict[str, Action]:
        return await propose(state, (question,), (query,), "required")

    async def after_observation(state: DecisionState) -> dict[str, Action]:
        if state["has_pending"] is None:
            raise ModelGatewayError(ErrorCategory.INVALID_REQUEST, "Missing confirmed observation")
        history = Message(
            role="assistant",
            tool_calls=(ToolCall(id="pending_check", name="query_pending", arguments={}),),
        )
        observation = Message(
            role="tool",
            tool_call_id="pending_check",
            content=json.dumps(
                {"hasPendingAssignment": state["has_pending"]}, separators=(",", ":")
            ),
        )
        return await propose(state, (question, history, observation), (query, candidates), "auto")

    def phase(state: DecisionState) -> Phase:
        return state["phase"]

    graph = StateGraph(_WorkingState, input_schema=DecisionState, output_schema=DecisionResult)
    graph.add_node("inspect_queue", inspect_queue)
    graph.add_node("after_observation", after_observation)
    graph.add_node("confirm", _confirm)
    graph.add_conditional_edges(
        START, phase, {"CHECK_PENDING": "inspect_queue", "SELECT_NEXT": "after_observation"}
    )
    graph.add_edge("inspect_queue", "confirm")
    graph.add_edge("after_observation", "confirm")
    graph.add_edge("confirm", END)
    compiled = graph.compile()

    async def run(state: DecisionState) -> Action:
        result = cast(DecisionResult, await compiled.ainvoke(state))
        return result["action"]

    return run
