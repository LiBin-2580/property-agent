"""P018：RuntimeService 接线 RunQuotaTracker 与 8 秒单次尝试超时。"""

from __future__ import annotations

import asyncio
import json
from copy import deepcopy
from typing import Any
from unittest.mock import AsyncMock, MagicMock

import httpx
import pytest

from agents.customerservice.graph import build_customer_service_graph
from checkpoints.saver import CheckpointManager
from model_gateway.client import ModelGatewayClient, ModelGatewayError, StructuredGateway
from model_gateway.policy import RunQuotaTracker
from model_gateway.quota import (
    CUSTOMER_SERVICE_QUOTA,
    QuotaEnforcingGateway,
    estimate_input_tokens,
    run_quota_for,
)
from model_gateway.schemas import (
    ChatCompletionResponse,
    ErrorCategory,
    ModelMessage,
    StructuredRequest,
    UsageInfo,
)
from runtime.models import AgentRunCreateRequest, AgentRunState, AgentType
from runtime.service import RuntimeService
from tests.wiki_support import (
    answer_sufficient,
    classify_answer,
    context_result,
    initial_state,
    model_response,
    nav_matched,
    wiki_index_result,
    wiki_read_result,
    work_item_result,
)
from tool_client.tools import ToolExecutor


def _request(content: str = "问题") -> StructuredRequest:
    return StructuredRequest(
        messages=[ModelMessage(role="user", content=content)],
        prompt_version="test",
        schema_version="test",
    )


def _response(prompt_tokens: int = 10) -> ChatCompletionResponse:
    return ChatCompletionResponse(
        id="answer",
        model="deepseek-flash",
        content='{"ok":true}',
        usage=UsageInfo(prompt_tokens=prompt_tokens, completion_tokens=5),
    )


def _inner(*, prompt_tokens: int = 10) -> MagicMock:
    inner = MagicMock(spec=ModelGatewayClient)
    inner.chat_structured = AsyncMock(return_value=_response(prompt_tokens))
    return inner


def test_customer_service_quota_is_four_calls_and_16000_input_tokens() -> None:
    quota = run_quota_for("CUSTOMER_SERVICE")

    assert quota.model_call_limit == 4
    assert quota.input_token_limit == 16000
    assert quota is not CUSTOMER_SERVICE_QUOTA
    # P018 Phase 3 Q10：维修/追缴配额升至 calls=4 / input=12000，其余维持默认 3/8000。
    assert run_quota_for("WORK_ORDER").model_call_limit == 4
    assert run_quota_for("WORK_ORDER").input_token_limit == 12000
    assert run_quota_for("COLLECTION").model_call_limit == 4
    assert run_quota_for("COLLECTION").input_token_limit == 12000
    assert run_quota_for("UNKNOWN_AGENT").model_call_limit == 3
    assert run_quota_for("UNKNOWN_AGENT").input_token_limit == 8000


def test_input_token_estimate_matches_java_two_chars_per_token_budget() -> None:
    request = StructuredRequest(
        messages=[
            ModelMessage(role="system", content="a" * 100),
            ModelMessage(role="user", content="b" * 99),
        ],
        prompt_version="test",
        schema_version="test",
    )

    assert estimate_input_tokens(request) == 100  # ceil(199 / 2)


@pytest.mark.asyncio
async def test_fifth_model_call_is_rejected_before_reaching_the_provider() -> None:
    inner = _inner()
    tracker = RunQuotaTracker(quota=run_quota_for("CUSTOMER_SERVICE"))
    tracker.start()
    gateway = QuotaEnforcingGateway(inner, tracker)

    for _ in range(4):
        await gateway.chat_structured(_request(), agent_run_id="run", max_retries=0)

    with pytest.raises(ModelGatewayError) as error:
        await gateway.chat_structured(_request(), agent_run_id="run", max_retries=0)

    assert error.value.category is ErrorCategory.QUOTA_EXCEEDED
    assert inner.chat_structured.await_count == 4
    assert tracker.model_calls == 4


@pytest.mark.asyncio
async def test_input_budget_blocks_the_next_model_call() -> None:
    inner = _inner(prompt_tokens=9000)
    tracker = RunQuotaTracker(quota=run_quota_for("CUSTOMER_SERVICE"))
    tracker.start()
    gateway = QuotaEnforcingGateway(inner, tracker)

    await gateway.chat_structured(_request(), agent_run_id="run")
    await gateway.chat_structured(_request(), agent_run_id="run")
    assert tracker.input_tokens_used == 18000

    with pytest.raises(ModelGatewayError) as error:
        await gateway.chat_structured(_request(), agent_run_id="run")

    assert error.value.category is ErrorCategory.QUOTA_EXCEEDED
    assert inner.chat_structured.await_count == 2


@pytest.mark.asyncio
async def test_quota_gateway_forwards_retry_and_timeout_policy() -> None:
    inner = _inner()
    tracker = RunQuotaTracker(quota=run_quota_for("CUSTOMER_SERVICE"))
    tracker.start()
    gateway = QuotaEnforcingGateway(inner, tracker)

    await gateway.chat_structured(
        _request(), agent_run_id="run-quota", max_retries=0, attempt_timeout=8.0,
    )

    inner.chat_structured.assert_awaited_once_with(
        _request(), agent_run_id="run-quota", max_retries=0, attempt_timeout=8.0,
    )


@pytest.mark.asyncio
async def test_attempt_timeout_bounds_a_single_http_attempt() -> None:
    async def slow_response(_request: httpx.Request) -> httpx.Response:
        await asyncio.sleep(0.2)
        return httpx.Response(200, json={
            "id": "slow",
            "model": "deepseek-flash",
            "choices": [{"message": {"content": '{"ok":true}'}, "finish_reason": "stop"}],
        })

    client = ModelGatewayClient(
        httpx.AsyncClient(transport=httpx.MockTransport(slow_response)),
        base_url="https://api.deepseek.com",
        api_key="offline-fixture",
        model="deepseek-flash",
    )

    with pytest.raises(ModelGatewayError) as error:
        await client.chat_structured(_request(), attempt_timeout=0.01, max_retries=0)

    assert error.value.category is ErrorCategory.TIMEOUT


@pytest.mark.asyncio
async def test_invalid_attempt_timeout_is_rejected_before_http() -> None:
    async def handler(_request: httpx.Request) -> httpx.Response:
        raise AssertionError("不得发起 HTTP 请求")

    client = ModelGatewayClient(
        httpx.AsyncClient(transport=httpx.MockTransport(handler)),
        base_url="https://api.deepseek.com",
        api_key="offline-fixture",
        model="deepseek-flash",
    )

    with pytest.raises(ValueError, match="attempt_timeout"):
        await client.chat_structured(_request(), attempt_timeout=0)


@pytest.mark.asyncio
async def test_quota_exhaustion_mid_run_degrades_customer_service_to_human() -> None:
    """意图调用成功但目录导航被配额拦截时，客服 Run 转人工而不是继续调用。"""
    inner = MagicMock(spec=ModelGatewayClient)
    inner.chat_structured = AsyncMock(side_effect=[
        model_response(classify_answer()),
        model_response(nav_matched()),
        model_response(answer_sufficient()),
    ])
    tracker = RunQuotaTracker(quota=run_quota_for("CUSTOMER_SERVICE"))
    tracker.quota.model_call_limit = 1
    tracker.start()
    gateway: StructuredGateway = QuotaEnforcingGateway(inner, tracker)

    executor = MagicMock(spec=ToolExecutor)
    executor.query_context = AsyncMock(return_value=context_result())
    executor.wiki_index = AsyncMock(return_value=wiki_index_result())
    executor.wiki_read_pages = AsyncMock(return_value=wiki_read_result())
    executor.reply_message = AsyncMock()
    executor.create_work_item = AsyncMock(return_value=work_item_result())

    result = await build_customer_service_graph(gateway, executor).compile().ainvoke(
        initial_state()
    )

    assert inner.chat_structured.await_count == 1
    executor.reply_message.assert_not_awaited()
    executor.create_work_item.assert_awaited_once()
    assert executor.create_work_item.await_args.args[0].knowledgeGapReason == "NO_MATCH"
    assert result["current_node"] == "finalize"


@pytest.mark.asyncio
async def test_input_budget_exhaustion_mid_run_degrades_customer_service_to_human() -> None:
    """意图调用消耗 9000 输入 token 后，超大目录预检超 16000 预算即转人工。"""
    from model_gateway.schemas import ChatCompletionResponse, UsageInfo
    from tests.wiki_support import page_index_item

    inner = MagicMock(spec=ModelGatewayClient)
    inner.chat_structured = AsyncMock(return_value=ChatCompletionResponse(
        id="classify", model="deepseek-flash",
        content=json.dumps(classify_answer(), ensure_ascii=False),
        usage=UsageInfo(prompt_tokens=9000, completion_tokens=50),
    ))
    tracker = RunQuotaTracker(quota=run_quota_for("CUSTOMER_SERVICE"))
    tracker.start()
    gateway: StructuredGateway = QuotaEnforcingGateway(inner, tracker)

    huge_catalog = [page_index_item(summary="制度摘要" * 5000)]
    executor = MagicMock(spec=ToolExecutor)
    executor.query_context = AsyncMock(return_value=context_result())
    executor.wiki_index = AsyncMock(return_value=wiki_index_result(pages=huge_catalog))
    executor.wiki_read_pages = AsyncMock(return_value=wiki_read_result())
    executor.reply_message = AsyncMock()
    executor.create_work_item = AsyncMock(return_value=work_item_result())

    result = await build_customer_service_graph(gateway, executor).compile().ainvoke(
        initial_state()
    )

    # 导航调用在发往供应商前被输入预算拦截，未产生第 2 次模型调用。
    assert inner.chat_structured.await_count == 1
    assert tracker.input_tokens_used == 9000
    executor.wiki_read_pages.assert_not_awaited()
    executor.reply_message.assert_not_awaited()
    executor.create_work_item.assert_awaited_once()
    assert executor.create_work_item.await_args.args[0].knowledgeGapReason == "NO_MATCH"
    assert result["current_node"] == "finalize"


@pytest.mark.asyncio
async def test_runtime_service_wires_quota_gateway_with_customer_service_limits(
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    manager = MagicMock(spec=CheckpointManager)
    rows: dict[str, Any] = {}
    manager.list_run_metadata.side_effect = lambda: list(deepcopy(rows).values())
    manager.load_run_metadata.side_effect = lambda run_id: deepcopy(rows.get(run_id))
    manager.save_run_metadata.side_effect = lambda run_id, metadata: rows.update({
        run_id: deepcopy(metadata),
    })

    captured: dict[str, object] = {}

    def capture_graph(gateway: object, executor: object) -> MagicMock:
        captured["gateway"] = gateway
        graph = MagicMock()
        graph.compile.return_value.ainvoke = AsyncMock(return_value={})
        return graph

    monkeypatch.setattr("orchestrator.graph.build_orchestrator_graph", capture_graph)
    inner = _inner()
    service = RuntimeService(
        manager,
        model_gateway=inner,
        tool_executor=MagicMock(spec=ToolExecutor),
    )
    request = AgentRunCreateRequest(
        agentRunId="00000000-0000-0000-0000-000000000001",
        agentType=AgentType.CUSTOMER_SERVICE,
        tenantId="00000000-0000-0000-0000-000000000002",
        communityId="00000000-0000-0000-0000-000000000003",
        payloadVersion="agent-run-v1",
        payload={"conversationId": "00000000-0000-0000-0000-000000000004"},
    )

    await service.submit(
        request,
        idempotency_key="submit-key",
        agent_run_id_header=request.agentRunId,
    )
    await service._tasks[request.agentRunId]

    gateway = captured["gateway"]
    assert isinstance(gateway, QuotaEnforcingGateway)
    assert gateway.tracker.quota.model_call_limit == 4
    assert gateway.tracker.quota.input_token_limit == 16000
    assert (await service.get_run(request.agentRunId)).status == AgentRunState.SUCCEEDED
