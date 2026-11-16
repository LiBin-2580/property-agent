"""Model schema failures must not disclose the invalid provider output."""

from __future__ import annotations

import json
from collections.abc import Awaitable, Callable
from typing import Any
from unittest.mock import AsyncMock

import httpx
import pytest

from agents.collection.nodes import create_human_work_item, model_identify, validate
from agents.collection.routing import route_decision
from agents.collection.state import CollectionState
from agents.customerservice.nodes import classify_intent, compose_answer, validate_decision_node
from agents.customerservice.state import CustomerServiceState
from agents.repair.nodes import classify_and_recommend
from model_gateway.client import ModelGatewayClient
from tool_client.schemas import ToolOutcome, ToolResult
from tool_client.tools import ToolExecutor

_PRIVATE_MODEL_VALUE = "synthetic-private-model-value"


def _provider_transport(content: dict[str, object]) -> httpx.MockTransport:
    return httpx.MockTransport(lambda request: httpx.Response(
        200, json={"choices": [{"message": {"content": json.dumps(content)}}]},
    ))


@pytest.mark.asyncio
@pytest.mark.parametrize(("classify", "field"), [
    pytest.param(classify_intent, "actionPlan", id="customer-service"),
    pytest.param(classify_and_recommend, "assignmentDecision", id="repair"),
    pytest.param(model_identify, "decisionType", id="collection"),
])
async def test_invalid_model_schema_does_not_log_field_value(
    classify: Callable[[dict[str, Any], ModelGatewayClient], Awaitable[dict[str, Any]]],
    field: str,
    caplog: pytest.LogCaptureFixture,
) -> None:
    transport = _provider_transport({field: _PRIVATE_MODEL_VALUE})
    async with httpx.AsyncClient(transport=transport, trust_env=False) as client:
        gateway = ModelGatewayClient(client, api_key="test-key")
        result = await classify({"agent_run_id": "test-run"}, gateway)

    assert result["last_error_code"] == "MODEL_CALL_FAILED"
    assert _PRIVATE_MODEL_VALUE not in caplog.text
    assert "error_type=ValidationError" in caplog.text


@pytest.mark.asyncio
async def test_invalid_customer_service_state_does_not_log_field_value(
    caplog: pytest.LogCaptureFixture,
) -> None:
    result = await validate_decision_node({"action_plan": _PRIVATE_MODEL_VALUE})

    assert result["last_error_code"] == "MODEL_OUTPUT_INVALID"
    assert _PRIVATE_MODEL_VALUE not in caplog.text
    assert "error_type=ValueError" in caplog.text


@pytest.mark.asyncio
async def test_answer_failure_logs_http_status_without_provider_body(
    caplog: pytest.LogCaptureFixture,
) -> None:
    state: CustomerServiceState = {
        "agent_run_id": "test-run",
        "knowledge_results": [
            {"articleId": "test-article", "title": "测试", "snippet": "测试正文"},
        ],
    }
    transport = httpx.MockTransport(
        lambda request: httpx.Response(422, text=_PRIVATE_MODEL_VALUE),
    )
    async with httpx.AsyncClient(transport=transport, trust_env=False) as client:
        result = await compose_answer(state, ModelGatewayClient(client, api_key="test-key"))

    assert result["action_plan"] == "ESCALATE"
    assert result["reply_content"] == ""
    assert _PRIVATE_MODEL_VALUE not in caplog.text
    assert "error_type=ModelGatewayError category=PROVIDER_ERROR status_code=422" in caplog.text


@pytest.mark.asyncio
async def test_collection_fallback_creates_human_item_with_safe_summary() -> None:
    state: CollectionState = {"agent_run_id": "test-run", "raw_message": "测试催缴问句"}
    async with httpx.AsyncClient(
        transport=_provider_transport({"decisionType": _PRIVATE_MODEL_VALUE}),
        trust_env=False,
    ) as client:
        state.update(await model_identify(state, ModelGatewayClient(client, api_key="test-key")))

    state.update(validate(state))
    assert route_decision(state) == "create_human_work_item"
    executor = AsyncMock(spec=ToolExecutor)
    executor.create_work_item.return_value = ToolResult(
        requestId="human-item", outcome=ToolOutcome.EXECUTED, result={"workItemId": "human-item"},
    )

    await create_human_work_item(state, executor)

    executor.create_work_item.assert_awaited_once()
    request = executor.create_work_item.await_args.args[0]
    assert _PRIVATE_MODEL_VALUE not in request.summary
    assert request.summary == "催缴 L3 人工任务: 模型调用失败，转人工处理"
    assert _PRIVATE_MODEL_VALUE not in state["reasoning"]
