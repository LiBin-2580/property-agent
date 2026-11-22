"""Frozen summary, authority, trace, and model-binding cases for P017 Phase 3."""

import asyncio
import json
from dataclasses import replace

import httpx
import pytest
from pydantic import ValidationError

from agents.staffassistant.queryloop.catalog import ToolCatalog
from agents.staffassistant.queryloop.graph import build_query_loop_graph
from agents.staffassistant.queryloop.pricing import token_prices
from agents.staffassistant.queryloop.state import Run
from model_gateway import adapter
from model_gateway.catalog import ModelCatalog
from model_gateway.client import ModelGatewayClient, ModelGatewayError
from model_gateway.contracts import Completion, CompletionUsage
from model_gateway.gateway import ModelGateway
from model_gateway.schemas import ErrorCategory
from model_gateway.staff_templates import ApprovedCompletion
from runtime.staff_query_loop import LoopRegistry, LoopUnavailable
from tests.test_query_loop_graph import Tools, submission, tool

RECENT = [
    {"period": "2026-01", "billNos": ["M01"], "feeType": "PROPERTY_FEE"},
    {"period": "2026-02", "billNos": ["N01"], "minArrearsDays": 15},
    {"period": "2026-03", "billNos": ["N02"], "clarificationAnswer": "2026-03"},
]
UNPAID = tool("fin.bills.unpaid_query", {"period": "2026-03"})
FINAL = {"action": "FINAL", "answer": "已完成核对。"}


class SummaryGateway:
    def __init__(self, summary_reply, foreground):
        self.summary_reply = summary_reply
        self.foreground = iter(foreground)
        self.requests = []

    async def complete(self, permission, *, agent_run_id):
        request = permission.request()
        self.requests.append((permission.template, request))
        summary = permission.template == "QUERY_LOOP_SUMMARY"
        reply = self.summary_reply if summary else next(self.foreground)
        if isinstance(reply, Exception):
            raise reply
        return Completion(
            model_id=request.binding.model_id,
            text=reply if isinstance(reply, str) else json.dumps(reply, ensure_ascii=False),
            tool_calls=(),
            finish_reason="stop",
            usage=CompletionUsage(),
        )


def conversation(**changes):
    return submission(**({
        "conversationMode": True,
        "clarifyEnabled": True,
        "question": "查三月未缴物业费",
        "conversationContext": {"recentTurns": RECENT},
    } | changes))


async def run_turn(turn, summary_reply, foreground=(UNPAID, FINAL), tools=None):
    gateway = SummaryGateway(summary_reply, foreground)
    tools = tools or Tools()
    run = Run(turn, ToolCatalog.load(), "a" * 64)
    await build_query_loop_graph(gateway, tools, lambda _: None)(run)
    return run, gateway, tools


@pytest.mark.asyncio
async def test_summary_only_sends_admitted_history_then_injects_selected_filters_with_recent_two():
    turn = conversation(summaryEnabled=True, toolTraceHints=[
        {"toolId": "fin.collection.tasks", "status": "OK"}
    ])
    run, gateway, tools = await run_turn(turn, {"sourceIndexes": [0]})
    assert run.status == "SUCCEEDED" and len(tools.calls) == 1 and run.model_calls == 3
    assert run.progress().summarySourceIndexes == (0,)
    (template, request), (_, first), _ = gateway.requests
    assert template == "QUERY_LOOP_SUMMARY"
    assert request.binding == turn.binding and request.temperature == 0.1
    assert request.max_output_tokens == 800 and request.response_format == "json_object"
    assert not request.tools and json.loads(request.messages[1].content) == {"recentTurns": RECENT}
    user = json.loads(first.messages[1].content)
    assert user["conversationContext"] == {
        "recentTurns": RECENT[1:],
        "summary": [{"period": "2026-01", "feeType": "PROPERTY_FEE"}],
    }
    assert user["toolTraceHints"] == [{"toolId": "fin.collection.tasks", "status": "OK"}]


@pytest.mark.asyncio
async def test_reused_summary_is_not_regenerated_or_returned_as_new():
    turn = conversation(summaryEnabled=True, summarySourceIndexes=[0])
    run, gateway, _ = await run_turn(turn, None)
    assert run.status == "SUCCEEDED" and run.model_calls == 2
    assert run.progress().summarySourceIndexes is None
    assert [t for t, _ in gateway.requests] == ["QUERY_LOOP", "QUERY_LOOP"]
    assert json.loads(gateway.requests[0][1].messages[1].content)["conversationContext"]["summary"]


@pytest.mark.parametrize(
    "capacity,threshold,expected_limits", [(3, 1, [800, 1024, 1024]), (2, 5, [1024, 1024])]
)
@pytest.mark.asyncio
async def test_optional_summary_cannot_trip_foreground_circuit_or_spend_foreground_tokens(
    capacity, threshold, expected_limits
):
    physical = []
    windows = []
    foreground = iter((UNPAID, FINAL))

    async def provider(request):
        payload = json.loads(request.content)
        physical.append(payload["max_tokens"])
        if payload["max_tokens"] == 800:
            text = "malformed"
        else:
            windows.append(json.loads(payload["messages"][1]["content"])["conversationContext"])
            text = json.dumps(next(foreground))
        return httpx.Response(
            200, json={"choices": [{"message": {"content": text}, "finish_reason": "stop"}]}
        )

    async with httpx.AsyncClient(transport=httpx.MockTransport(provider)) as transport:
        gateway = ModelGateway(
            ModelGatewayClient(
                transport, api_key="fixture", rate_limit_capacity=capacity, rate_limit_refill=0,
                circuit_failure_threshold=threshold,
            ),
            ModelCatalog.load(),
        )
        run = Run(conversation(summaryEnabled=True), ToolCatalog.load(), "a" * 64)
        tools = Tools()
        await build_query_loop_graph(gateway, tools, lambda _: None)(run)
    assert physical == expected_limits and len(tools.calls) == 1
    assert windows == [{"recentTurns": RECENT[1:]}] * 2
    assert run.status == "SUCCEEDED" and run.progress().summarySourceIndexes is None
    assert [record.purpose for record in run.model_call_records] == (
        ["SUMMARY", None, None] if capacity == 3 else [None, None]
    )


@pytest.mark.asyncio
async def test_wall_clock_summary_timeout_still_allows_tool_and_final(monkeypatch):
    monkeypatch.setattr(adapter, "_SUMMARY_ATTEMPT_TIMEOUT_SECONDS", 0.01)
    foreground = iter((UNPAID, FINAL))
    timed_out = asyncio.Event()

    async def provider(request):
        payload = json.loads(request.content)
        if payload["max_tokens"] == 800:
            try:
                await asyncio.Event().wait()
            finally:
                timed_out.set()
        assert timed_out.is_set()
        content = json.dumps(next(foreground))
        return httpx.Response(
            200, json={"choices": [{"message": {"content": content}, "finish_reason": "stop"}]}
        )

    async with httpx.AsyncClient(transport=httpx.MockTransport(provider)) as transport:
        gateway = ModelGateway(
            ModelGatewayClient(transport, api_key="fixture", circuit_failure_threshold=1),
            ModelCatalog.load(),
        )
        run = Run(conversation(summaryEnabled=True), ToolCatalog.load(), "a" * 64)
        tools = Tools()
        await asyncio.wait_for(build_query_loop_graph(gateway, tools, lambda _: None)(run), 2)
    assert run.status == "SUCCEEDED" and timed_out.is_set() and len(tools.calls) == 1
    assert run.progress().summarySourceIndexes is None
    summary = run.model_call_records[0]
    assert summary.purpose == "SUMMARY" and summary.finishReason is None
    assert [r.decisionKind for r in run.model_call_records[1:]] == ["TOOL", "FINAL"]


@pytest.mark.asyncio
async def test_auxiliary_flash_cannot_bypass_open_foreground_pro_circuit():
    requests = []
    request = conversation(
        summaryEnabled=True, modelId="deepseek-v4-pro",
        summaryModelConfigRevision=9, summaryDeploymentFingerprint="b" * 64,
    )

    async def provider(post):
        requests.append(json.loads(post.content))
        return httpx.Response(503)

    async with httpx.AsyncClient(transport=httpx.MockTransport(provider)) as transport:
        gateway = ModelGateway(
            ModelGatewayClient(transport, api_key="fixture", circuit_failure_threshold=1),
            ModelCatalog.load(),
        )
        with pytest.raises(ModelGatewayError) as failure:
            await gateway.complete(
                ApprovedCompletion(request.binding, "MODEL_CHECK"), agent_run_id="fixture"
            )
        assert failure.value.category == ErrorCategory.PROVIDER_ERROR
        run = Run(request, ToolCatalog.load(), "a" * 64)
        tools = Tools()
        await build_query_loop_graph(gateway, tools, lambda _: None)(run)
    assert len(requests) == 1 and requests[0]["model"] == "deepseek-v4-pro"
    assert run.failure_code == "CIRCUIT_OPEN" and not run.model_call_records and not tools.calls


@pytest.mark.parametrize(
    "invalid",
    [
        '{"sourceIndexes":[0],"answer":"private-provider-marker"}',
        '{"sourceIndexes":[0],"sourceIndexes":[2]}',
        {"sourceIndexes": [0, 0]},
        {"sourceIndexes": [3]},
        {"sourceIndexes": [-1]},
        {"sourceIndexes": [0, 1, 2, 2]},
        {"sourceIndexes": ["0"]},
        {"sourceIndexes": [True]},
        {"sourceIndexes": [{"index": 0}]},
        {"sourceIndexes": "0"},
        {"sourceIndexes": [0.0]},
        ModelGatewayError(ErrorCategory.TIMEOUT, "private-provider-marker"),
        ModelGatewayError(ErrorCategory.RATE_LIMITED, "private-provider-marker"),
    ],
)
@pytest.mark.asyncio
async def test_unsafe_or_unavailable_summary_falls_back_to_the_admitted_window(invalid):
    run, gateway, tools = await run_turn(conversation(summaryEnabled=True), invalid)
    assert run.status == "SUCCEEDED" and run.progress().summarySourceIndexes is None
    assert run.model_calls == 3 and len(tools.calls) == 1
    assert [kind for kind, _ in gateway.requests] == [
        "QUERY_LOOP_SUMMARY", "QUERY_LOOP", "QUERY_LOOP",
    ]
    for _, request in gateway.requests[1:]:
        projection = json.loads(request.messages[1].content)["conversationContext"]
        assert projection == {"recentTurns": RECENT[1:]}
        assert "private-provider-marker" not in request.messages[1].content


@pytest.mark.parametrize("when", [1, 2])
@pytest.mark.asyncio
async def test_summary_and_foreground_independently_require_current_authority(when):
    class Revoked(Tools):
        def __init__(self):
            super().__init__()
            self.checks = 0

        async def call(self, method, path, body, *, agent_run_id):
            assert path.endswith("staff-query-permission")
            self.checks += 1
            return {"allowed": self.checks < when}

    run, gateway, tools = await run_turn(
        conversation(summaryEnabled=True), {"sourceIndexes": [0]}, tools=Revoked()
    )
    assert run.failure_code == "ACCESS_CHANGED" and len(gateway.requests) == when - 1
    assert run.progress().summarySourceIndexes is None and not tools.calls


@pytest.mark.parametrize("with_summary_binding", [False, True])
@pytest.mark.asyncio
async def test_pro_main_stays_bound_to_pro_and_flash_requires_separate_permission(
    with_summary_binding
):
    extra = (
        {"summaryModelConfigRevision": 9, "summaryDeploymentFingerprint": "b" * 64}
        if with_summary_binding else {}
    )
    turn = conversation(
        summaryEnabled=True, modelId="deepseek-v4-pro", modelConfigRevision=11, **extra
    )
    run, gateway, _ = await run_turn(turn, {"sourceIndexes": [0]})
    assert run.status == "SUCCEEDED"
    observed = [
        (kind, r.binding.model_id, r.binding.config_revision) for kind, r in gateway.requests
    ]
    expected = [("QUERY_LOOP", "deepseek-v4-pro", 11)] * 2
    if with_summary_binding:
        expected.insert(0, ("QUERY_LOOP_SUMMARY", "deepseek-flash", 9))
    else:
        foreground = json.loads(gateway.requests[0][1].messages[1].content)
        assert foreground["conversationContext"] == {"recentTurns": RECENT[1:]}
    assert observed == expected


@pytest.mark.parametrize("selection", [{"sourceIndexes": [2]}, {"sourceIndexes": [3]}])
@pytest.mark.asyncio
async def test_summary_cannot_cut_the_authorized_fixed_source_or_egress_its_marker(selection):
    turn = conversation(
        summaryEnabled=True,
        question="这些账单有催缴吗",
        conversationContext={"sourceIndex": 0, "recentTurns": RECENT},
    )
    run, gateway, tools = await run_turn(
        turn, selection, (tool("fin.collection.tasks", {"billNos": ["N02"]}), FINAL)
    )
    assert run.status == "SUCCEEDED" and tools.calls[0][1]["arguments"] == {"billNos": ["M01"]}
    for _, request in gateway.requests:
        assert "sourceIndex" not in request.messages[1].content
    foreground = json.loads(gateway.requests[1][1].messages[1].content)
    assert foreground["conversationContext"] == {"recentTurns": RECENT}


@pytest.mark.asyncio
async def test_ordinary_non_summary_turn_still_sends_the_original_three_source_window():
    run, gateway, _ = await run_turn(conversation(), None)
    assert run.status == "SUCCEEDED"
    data = json.loads(gateway.requests[0][1].messages[1].content)
    assert data["conversationContext"] == {"recentTurns": RECENT}


@pytest.mark.asyncio
async def test_summary_does_not_consume_the_last_two_available_foreground_attempts():
    request = conversation(summaryEnabled=True)
    run = Run(request, ToolCatalog.load(), "a" * 64)
    run.model_calls = run.model_call_limit - 2
    gateway = SummaryGateway({"sourceIndexes": [0]}, (UNPAID, FINAL))
    tools = Tools()
    await build_query_loop_graph(gateway, tools, lambda _: None)(run)
    assert run.status == "SUCCEEDED" and len(tools.calls) == 1
    assert run.model_calls == run.model_call_limit
    assert [template for template, _ in gateway.requests] == ["QUERY_LOOP", "QUERY_LOOP"]


@pytest.mark.parametrize(
    "invalid",
    [
        {"summaryEnabled": True, "conversationContext": None},
        {"summarySourceIndexes": [0]},
        {"summaryEnabled": True, "summarySourceIndexes": [1, 1]},
        {
            "summaryEnabled": True, "summarySourceIndexes": [1],
            "conversationContext": {"recentTurns": [RECENT[0]]},
        },
        {"summaryEnabled": True, "summaryModelConfigRevision": 1},
        {
            "conversationContext": None,
            "toolTraceHints": [{"toolId": "fin.collection.tasks", "status": "OK"}],
        },
        {"toolTraceHints": [{"toolId": "fin.collection.tasks", "status": "RUNNING"}]},
        {"toolTraceHints": [{"toolId": "fin.collection.tasks", "status": "OK", "details": {}}]},
        {"toolTraceHints": [{"toolId": "fin.collection.tasks", "status": "OK", "argsDigest": "x"}]},
        {"toolTraceHints": [{"toolId": "fin.collection.tasks", "status": "OK"}] * 7},
    ],
)
def test_summary_and_trace_are_closed_and_bounded(invalid):
    with pytest.raises(ValidationError):
        conversation(**invalid)


def test_trace_cannot_claim_an_unregistered_or_role_forbidden_tool():
    catalog = ToolCatalog.load()
    catalog = replace(catalog, tools=tuple(
        replace(entry, roles=("ROLE-001",)) if entry.id == "fin.collection.tasks" else entry
        for entry in catalog.tools
    ))
    checked = []

    async def forbidden(_turn):
        pytest.fail("An invalid trace reached background execution")

    registry = LoopRegistry(catalog, forbidden, lambda turn: checked.append(turn))
    for tool_id in ("fin.collection.tasks", "unregistered"):
        turn = conversation(toolTraceHints=[{"toolId": tool_id, "status": "OK"}])
        with pytest.raises(LoopUnavailable) as exc:
            registry.submit(turn)
        assert exc.value.status == 422
    assert not checked and not registry.entries


@pytest.mark.parametrize(
    "raw",
    [
        '{"deepseek-flash":{"input":"1","output":2}}',
        '{"deepseek-flash":{"input":true,"output":2}}',
        '{"deepseek-flash":{"input":-1,"output":2}}',
        '{"deepseek-flash":{"input":NaN,"output":2}}',
        '{"deepseek-flash":{"input":1,"input":2,"output":2}}',
        '{"deepseek-flash":{"input":1}}',
        '{"deepseek-unregistered":{"input":1,"output":2}}',
    ],
)
def test_token_rates_reject_invalid_configuration(raw):
    with pytest.raises(ValueError):
        token_prices(raw, {"deepseek-flash"})


def test_token_estimate_uses_actual_counts_and_omits_unbounded_values():
    assert token_prices("", {"deepseek-flash"}) == {}
    [price] = token_prices(
        '{"deepseek-flash":{"input":1.25,"output":3.5}}', {"deepseek-flash"}
    ).values()
    assert price.estimate_micros(2, 2) == 10
    assert price.estimate_micros(None, 2) is None
    assert price.estimate_micros(2, None) is None
    assert price.estimate_micros(0, 0) == 0
    assert price.estimate_micros(10_000_000_000, 2) is None
