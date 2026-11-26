"""P018：reply-message TOCTOU 409 转人工与接管/暂停不重复建单。"""

from __future__ import annotations

from unittest.mock import AsyncMock, MagicMock

import pytest

from agents.customerservice.graph import build_customer_service_graph
from agents.customerservice.routing import route_after_reply_message
from model_gateway.client import ModelGatewayClient
from tests.wiki_support import (
    SECTION_ID,
    answer_sufficient,
    classify_answer,
    context_result,
    initial_state,
    model_response,
    nav_matched,
    reply_result,
    wiki_index_result,
    wiki_read_result,
    work_item_result,
)
from tool_client.client import ToolClient
from tool_client.errors import ToolClientError, ToolErrorCode, map_http_error
from tool_client.registry import ToolRegistry
from tool_client.schemas import AgentReplyRequest, ToolOutcome, ToolResult
from tool_client.tools import ToolExecutor


def _executor(*, reply: ToolResult) -> MagicMock:
    executor = MagicMock(spec=ToolExecutor)
    executor.query_context = AsyncMock(return_value=context_result())
    executor.wiki_index = AsyncMock(return_value=wiki_index_result())
    executor.wiki_read_pages = AsyncMock(return_value=wiki_read_result())
    executor.reply_message = AsyncMock(return_value=reply)
    executor.create_work_item = AsyncMock(return_value=work_item_result())
    return executor


def _answered_gateway() -> MagicMock:
    gateway = MagicMock(spec=ModelGatewayClient)
    gateway.chat_structured = AsyncMock(side_effect=[
        model_response(classify_answer()),
        model_response(nav_matched()),
        model_response(answer_sufficient(used_section_ids=[SECTION_ID])),
    ])
    return gateway


async def _run(gateway: MagicMock, executor: MagicMock) -> dict[str, object]:
    return await build_customer_service_graph(gateway, executor).compile().ainvoke(
        initial_state()
    )


@pytest.mark.asyncio
async def test_knowledge_evidence_invalid_routes_answer_to_human_work_item() -> None:
    executor = _executor(reply=reply_result(
        outcome=ToolOutcome.REJECTED,
        error={
            "code": ToolErrorCode.KNOWLEDGE_EVIDENCE_INVALID.value,
            "message": "知识引用在发送前已失效",
        },
    ))

    result = await _run(_answered_gateway(), executor)

    executor.reply_message.assert_awaited_once()
    executor.create_work_item.assert_awaited_once()
    work_item = executor.create_work_item.await_args.args[0]
    # TOCTOU 拒绝不是知识缺口，不写 knowledge_gap_occurrence。
    assert work_item.knowledgeGapReason is None
    assert "TOCTOU" in work_item.summary
    assert result["current_node"] == "finalize"
    assert result["last_error_code"] == "KNOWLEDGE_EVIDENCE_INVALID"


@pytest.mark.asyncio
@pytest.mark.parametrize(
    "error_code",
    [ToolErrorCode.AGENT_PAUSED.value, ToolErrorCode.HUMAN_TAKEOVER.value],
)
async def test_agent_paused_or_human_takeover_never_creates_duplicate_work_item(
    error_code: str,
) -> None:
    executor = _executor(reply=reply_result(
        outcome=ToolOutcome.NEEDS_HUMAN,
        error={"code": error_code, "message": "对话已人工接管"},
    ))

    result = await _run(_answered_gateway(), executor)

    executor.reply_message.assert_awaited_once()
    executor.create_work_item.assert_not_awaited()
    assert result["current_node"] == "finalize"


@pytest.mark.asyncio
async def test_generic_answer_rejection_routes_to_human_work_item() -> None:
    executor = _executor(reply=reply_result(
        outcome=ToolOutcome.REJECTED,
        error={"code": "STATE_CONFLICT", "message": "对话已关闭"},
    ))

    await _run(_answered_gateway(), executor)

    executor.create_work_item.assert_awaited_once()
    assert executor.create_work_item.await_args.args[0].knowledgeGapReason is None


@pytest.mark.asyncio
async def test_answer_transport_failure_routes_to_human_work_item() -> None:
    executor = _executor(reply=reply_result(
        outcome=ToolOutcome.FAILED,
        error={"code": "SERVICE_UNAVAILABLE", "message": "Java Tool API 请求超时"},
    ))

    await _run(_answered_gateway(), executor)

    executor.create_work_item.assert_awaited_once()


@pytest.mark.asyncio
async def test_clarify_rejection_does_not_create_work_item() -> None:
    gateway = MagicMock(spec=ModelGatewayClient)
    gateway.chat_structured = AsyncMock(return_value=model_response({
        "intents": [{
            "type": "REPAIR",
            "confidence": 0.9,
            "evidence": "门锁打不开但没说位置",
            "relatedUnitId": None,
        }],
        "clarificationQuestions": ["请提供具体门的位置。"],
        "actionPlan": "CLARIFY",
    }))
    executor = _executor(reply=reply_result(
        outcome=ToolOutcome.REJECTED,
        error={"code": "STATE_CONFLICT", "message": "对话已暂停"},
    ))

    result = await _run(gateway, executor)

    executor.reply_message.assert_awaited_once()
    assert executor.reply_message.await_args.args[0].kind == "CLARIFY"
    executor.create_work_item.assert_not_awaited()
    assert result["current_node"] == "finalize"


def test_route_after_reply_message_matrix() -> None:
    assert route_after_reply_message({
        "last_tool_outcome": "EXECUTED", "reply_kind": "ANSWER",
    }) == "finalize"
    assert route_after_reply_message({
        "last_tool_outcome": "SKIPPED", "reply_kind": "ANSWER",
    }) == "finalize"
    assert route_after_reply_message({
        "last_tool_outcome": "NEEDS_HUMAN", "reply_kind": "ANSWER",
    }) == "finalize"
    assert route_after_reply_message({
        "last_tool_outcome": "REJECTED", "reply_kind": "ANSWER",
        "last_error_code": "KNOWLEDGE_EVIDENCE_INVALID",
    }) == "create_work_item"
    # 即使未来执行器把控制态拒绝降级为 REJECTED，也不重复建单。
    assert route_after_reply_message({
        "last_tool_outcome": "REJECTED", "reply_kind": "ANSWER",
        "last_error_code": "HUMAN_TAKEOVER",
    }) == "finalize"
    assert route_after_reply_message({
        "last_tool_outcome": "REJECTED", "reply_kind": "CLARIFY",
    }) == "finalize"


@pytest.mark.asyncio
async def test_reply_message_node_skips_without_writing_when_paused() -> None:
    from agents.customerservice.nodes import reply_message

    executor = _executor(reply=reply_result())
    result = await reply_message(
        {
            "agent_run_id": "agent-run-1",
            "conversation_id": "conversation-1",
            "writes_allowed": False,
            "reply_kind": "ANSWER",
            "reply_content": "不应发送",
        },
        executor,
    )

    executor.reply_message.assert_not_awaited()
    assert result["last_tool_outcome"] == "SKIPPED"
    assert route_after_reply_message(result) == "finalize"


def test_http_409_problem_code_maps_to_knowledge_evidence_invalid() -> None:
    error = map_http_error(409, "知识引用已失效", "KNOWLEDGE_EVIDENCE_INVALID")
    assert error.code is ToolErrorCode.KNOWLEDGE_EVIDENCE_INVALID
    assert error.status_code == 409


def test_http_409_control_rejections_are_not_knowledge_evidence_errors() -> None:
    paused = map_http_error(409, "对话已暂停，Agent 写操作被拒绝", "STATE_CONFLICT")
    takeover = map_http_error(409, "对话已人工接管", "STATE_CONFLICT")
    reworded_takeover = map_http_error(409, "该对话已被接管", "STATE_CONFLICT")
    generic = map_http_error(409, "对话已关闭", "STATE_CONFLICT")

    assert paused.code is ToolErrorCode.AGENT_PAUSED
    assert takeover.code is ToolErrorCode.HUMAN_TAKEOVER
    assert reworded_takeover.code is ToolErrorCode.HUMAN_TAKEOVER
    assert generic.code is ToolErrorCode.STATE_CONFLICT


@pytest.mark.asyncio
@pytest.mark.parametrize(
    ("code", "expected"),
    [
        (ToolErrorCode.KNOWLEDGE_EVIDENCE_INVALID, ToolOutcome.REJECTED),
        (ToolErrorCode.AGENT_PAUSED, ToolOutcome.NEEDS_HUMAN),
        (ToolErrorCode.HUMAN_TAKEOVER, ToolOutcome.NEEDS_HUMAN),
        (ToolErrorCode.STATE_CONFLICT, ToolOutcome.REJECTED),
    ],
)
async def test_tool_executor_maps_control_rejections_to_stable_outcomes(
    code: ToolErrorCode, expected: ToolOutcome,
) -> None:
    client = MagicMock(spec=ToolClient)
    client.call = AsyncMock(side_effect=ToolClientError(code, "rejected", status_code=409))
    executor = ToolExecutor(client, ToolRegistry())

    result = await executor.reply_message(
        AgentReplyRequest(
            conversationId="conversation-1",
            content="回答",
            kind="ANSWER",
        ),
        agent_run_id="agent-run-1",
    )

    assert result.outcome is expected
    assert result.error is not None
    assert result.error["code"] == code.value


class _FakeToolApi:
    """按端点返回 P018 契约载荷；reply-message 模拟 Java 409 ProblemDetail。"""

    def __init__(self) -> None:
        self.calls: list[str] = []
        self.bodies: dict[str, object] = {}

    async def call(
        self, _method: str, path: str, body: object, **_kwargs: object,
    ) -> dict[str, object]:
        self.calls.append(path)
        self.bodies[path.rsplit("/", 1)[-1]] = body
        if path.endswith("/query-context"):
            return {
                "conversation": {"id": "conversation-1", "status": "OPEN",
                                 "controlState": "AGENT_ACTIVE"},
                "recentMessages": [],
            }
        if path.endswith("/wiki-index"):
            return wiki_index_result().result or {}
        if path.endswith("/wiki-read-pages"):
            return wiki_read_result().result or {}
        if path.endswith("/reply-message"):
            raise ToolClientError(
                ToolErrorCode.KNOWLEDGE_EVIDENCE_INVALID,
                "知识引用在发送前已失效",
                status_code=409,
            )
        if path.endswith("/create-work-item"):
            return {"outcome": "WORK_ITEM_CREATED", "result": {"workItemId": "wi-1"}}
        raise AssertionError(f"未预期端点: {path}")


@pytest.mark.asyncio
async def test_real_tool_layer_409_from_java_drives_graph_to_work_item() -> None:
    """从 ToolExecutor/HTTP 409 一直到图条件边：不发送消息、创建人工待办。"""
    api = _FakeToolApi()
    client = MagicMock(spec=ToolClient)
    client.call = api.call
    executor = ToolExecutor(client, ToolRegistry())

    result = await build_customer_service_graph(
        _answered_gateway(), executor,
    ).compile().ainvoke(initial_state())

    assert any(path.endswith("/reply-message") for path in api.calls)
    assert any(path.endswith("/create-work-item") for path in api.calls)

    # Java 契约：wiki-index 只发送 mode（FLAT 不带 category）；
    # reply-message 必须携带 TOCTOU 复核锚点 sectionId 与系统截取 snippet。
    assert api.bodies["wiki-index"] == {"mode": "FLAT"}
    reply_body = api.bodies["reply-message"]
    assert isinstance(reply_body, dict)
    sources = reply_body["sources"]
    assert isinstance(sources, list) and len(sources) == 1
    assert sources[0]["sectionId"] == SECTION_ID
    assert sources[0]["versionId"]
    assert sources[0]["anchor"] == "section-1"
    assert sources[0]["headingPath"] == ["物业费缴纳说明", "缴费时间"]
    assert sources[0]["reference"].startswith("knowledge:")
    work_item_body = api.bodies["create-work-item"]
    assert isinstance(work_item_body, dict)
    assert work_item_body["knowledgeGapReason"] is None
    assert result["last_error_code"] == "KNOWLEDGE_EVIDENCE_INVALID"
    assert result["knowledge_gap_reason"] == ""
    assert result["current_node"] == "finalize"
