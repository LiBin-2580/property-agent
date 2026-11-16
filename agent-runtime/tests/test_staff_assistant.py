"""Exercise the signed planner endpoint with controlled Model Gateway outputs."""

from __future__ import annotations

import json
from collections.abc import Iterator
from typing import Any
from unittest.mock import AsyncMock

import httpx
import pytest
from fastapi.testclient import TestClient

from main import create_app
from model_gateway.client import ModelGatewayClient, ModelGatewayError
from model_gateway.schemas import ChatCompletionResponse, ErrorCategory
from service_auth.signing import sign_headers
from service_auth.verifier import ServiceAuthVerifier

SECRET = "staff-planner-test-secret"
PATH = "/internal/runtime/staff-assistant/plan"
BODY: dict[str, Any] = {
    "traceId": "test-trace",
    "message": "这个月有几个人没交物业费？",
    "today": "2026-11-16",
    "tools": [
        {
            "name": "billing.arrears",
            "description": "查看未缴人数和逾期账单",
            "filters": {"month": "YYYY-MM", "minOverdueDays": "整数"},
        },
        {
            "name": "billing.follow-up",
            "description": "根据账单编号查催缴进度",
            "filters": {"billId": "UUID"},
        },
    ],
}


@pytest.fixture()
def planner() -> Iterator[tuple[TestClient, AsyncMock]]:
    app = create_app(auth_verifier=ServiceAuthVerifier(active_secret=SECRET))
    gateway = AsyncMock()
    app.state.model_gateway = gateway
    client = TestClient(app)
    yield client, gateway.chat_structured
    client.close()


def request_plan(
    client: TestClient, body: dict[str, Any] = BODY, caller: str | None = "java-api",
) -> Any:
    raw = json.dumps(body, ensure_ascii=False).encode()
    headers = sign_headers("POST", PATH, raw, caller, SECRET) if caller else {}
    return client.post(PATH, content=raw, headers={**headers, "Content-Type": "application/json"})


def completion(output: dict[str, Any]) -> ChatCompletionResponse:
    return ChatCompletionResponse(id="fixture", model="test", content=json.dumps(output))


@pytest.mark.asyncio
@pytest.mark.parametrize(
    "provider_body",
    [
        b"[]",
        b"false",
        b"null",
        b'{"choices":',
        b"[" * 5000 + b"0" + b"]" * 5000,
        json.dumps({
            "choices": [{"message": {"content": "[" * 5000 + "0" + "]" * 5000}}],
        }).encode(),
        json.dumps({
            "choices": [{"message": {"content": '{"status":"UNSUPPORTED"}' + " " * 9000}}],
        }).encode(),
    ],
    ids=[
        "array", "boolean", "null", "malformed", "deep-envelope", "deep-content",
        "oversized-content",
    ],
)
async def test_invalid_provider_envelope_returns_unavailable(
    provider_body: bytes, caplog: pytest.LogCaptureFixture,
) -> None:
    app = create_app(auth_verifier=ServiceAuthVerifier(active_secret=SECRET))
    raw = json.dumps(BODY, ensure_ascii=False).encode()
    headers = sign_headers("POST", PATH, raw, "java-api", SECRET)
    upstream = httpx.MockTransport(lambda _: httpx.Response(200, content=provider_body))
    transport = httpx.ASGITransport(app=app, raise_app_exceptions=False)
    async with (
        httpx.AsyncClient(transport=upstream) as provider,
        httpx.AsyncClient(transport=transport, base_url="http://fixture-runtime.invalid") as client,
    ):
        app.state.model_gateway = ModelGatewayClient(provider, api_key="synthetic-gateway-key")
        response = await client.post(
            PATH, content=raw, headers={**headers, "Content-Type": "application/json"},
        )

    assert response.status_code == 503
    assert response.json() == {"detail": {"code": "STAFF_ASSISTANT_PLANNER_UNAVAILABLE"}}
    assert "reason=INVALID_MODEL_OUTPUT" in caplog.text


@pytest.mark.parametrize("caller", [None, "agent-runtime"])
def test_non_java_callers_never_reach_model(
    planner: tuple[TestClient, AsyncMock], caller: str | None,
) -> None:
    client, model = planner
    assert request_plan(client, caller=caller).status_code == 401
    model.assert_not_awaited()


@pytest.mark.parametrize("caller,status,code", [
    (None, 401, "UNAUTHENTICATED"),
    ("agent-runtime", 401, "UNAUTHENTICATED"),
    ("java-api", 422, "INVALID_PLANNER_INPUT"),
])
def test_authentication_precedes_malformed_json(
    planner: tuple[TestClient, AsyncMock], caller: str | None, status: int, code: str,
) -> None:
    client, model = planner
    raw = b'{"message":"private-json-fixture"'
    headers = sign_headers("POST", PATH, raw, caller, SECRET) if caller else {}

    response = client.post(
        PATH, content=raw, headers={**headers, "Content-Type": "application/json"},
    )

    assert response.status_code == status
    assert response.json() == {"detail": {"code": code}}
    model.assert_not_awaited()


def test_undecodable_body_returns_generic_parse_error(
    planner: tuple[TestClient, AsyncMock],
) -> None:
    client, model = planner
    raw = b'{"message":"\xff"}'
    headers = sign_headers("POST", PATH, raw, "java-api", SECRET)
    response = client.post(
        PATH, content=raw, headers={**headers, "Content-Type": "application/json"},
    )

    assert response.status_code == 400
    assert response.json() == {"detail": "There was an error parsing the body"}
    model.assert_not_awaited()


@pytest.mark.parametrize("body_override", [
    {"message": "private-query-fixture-" + "a" * 1000},
    {"previous": {"tool": "billing.arrears", "filters": {"month": ["private-filter-fixture"]}}},
])
def test_invalid_request_does_not_echo_plan_input(
    planner: tuple[TestClient, AsyncMock], body_override: dict[str, Any],
) -> None:
    client, model = planner
    response = request_plan(client, {**BODY, **body_override})

    assert response.status_code == 422
    assert response.json() == {"detail": {"code": "INVALID_PLANNER_INPUT"}}
    model.assert_not_awaited()


def test_valid_plan_keeps_typed_filters_and_passes_relevant_previous_query(
    planner: tuple[TestClient, AsyncMock],
) -> None:
    client, model = planner
    calls = [{"tool": "billing.arrears", "filters": {"month": "2026-11", "minOverdueDays": 15}}]
    model.return_value = completion({"status": "QUERY", "calls": calls})
    body = {
        **BODY,
        "message": "只看逾期15天以上",
        "previous": {"tool": "billing.arrears", "filters": {"month": "2026-11"}},
    }

    response = request_plan(client, body)

    assert response.status_code == 200
    assert response.json() == {"status": "QUERY", "calls": calls}
    model.assert_awaited_once()
    request = model.await_args.args[0]
    assert [message.role for message in request.messages] == ["system", "user"]
    assert json.loads(request.messages[1].content) == {
        "message": body["message"], "today": body["today"], "tools": body["tools"],
        "previous": body["previous"],
    }
    assert model.await_args.kwargs == {"agent_run_id": "test-trace", "max_retries": 0}


def test_previous_query_without_current_permission_is_not_sent_to_model(
    planner: tuple[TestClient, AsyncMock],
) -> None:
    client, model = planner
    model.return_value = completion({"status": "CLARIFY", "clarification": "RECORD"})
    body = {**BODY, "previous": {"tool": "unlisted", "filters": {"ref": "private-id"}}}

    response = request_plan(client, body)

    assert response.status_code == 200
    assert response.json()["status"] == "CLARIFY"
    assert "编号" in response.json()["message"]
    assert "private-id" not in model.await_args.args[0].messages[1].content


def test_two_declared_independent_calls_are_returned_in_order(
    planner: tuple[TestClient, AsyncMock],
) -> None:
    client, model = planner
    calls = [
        {"tool": "billing.arrears", "filters": {"month": "2026-11"}},
        {"tool": "billing.follow-up", "filters": {"billId": "fixture-id"}},
    ]
    model.return_value = completion({"status": "QUERY", "calls": calls})
    assert request_plan(client).json() == {"status": "QUERY", "calls": calls}


def test_empty_allowlist_does_not_call_provider(planner: tuple[TestClient, AsyncMock]) -> None:
    client, model = planner
    response = request_plan(client, {**BODY, "tools": []})
    assert response.status_code == 200
    assert response.json()["status"] == "UNSUPPORTED"
    model.assert_not_awaited()


@pytest.mark.parametrize("result", [
    {"status": "QUERY", "calls": [{"tool": "billing.mark-paid", "filters": {}}]},
    {"status": "QUERY", "calls": [{"tool": "billing.arrears", "filters": {"paid": True}}]},
    {"status": "QUERY", "calls": [{"tool": "billing.arrears", "filters": {"month": ["a"]}}]},
    {"status": "QUERY", "calls": [{"tool": "billing.arrears", "filters": {"minOverdueDays": 1.5}}]},
    {"status": "QUERY", "calls": [{"tool": "billing.arrears", "filters": {}}] * 3},
    {"status": "QUERY", "calls": [{"tool": "billing.arrears", "filters": {}}] * 2},
    {"status": "UNSUPPORTED", "calls": [{"tool": "billing.arrears", "filters": {}}]},
    {"status": "UNSUPPORTED", "message": "arbitrary model text"},
])
def test_invalid_model_plans_fail_closed(
    planner: tuple[TestClient, AsyncMock], result: dict[str, Any],
) -> None:
    client, model = planner
    model.return_value = completion(result)
    response = request_plan(client)
    assert response.status_code == 503
    assert response.json() == {"detail": {"code": "STAFF_ASSISTANT_PLANNER_UNAVAILABLE"}}


def test_provider_error_returns_generic_503_without_logging_payload(
    planner: tuple[TestClient, AsyncMock], caplog: pytest.LogCaptureFixture,
) -> None:
    client, model = planner
    model.side_effect = ModelGatewayError(
        ErrorCategory.PROVIDER_ERROR, "private provider error", status_code=401,
    )

    response = request_plan(client)

    assert response.status_code == 503
    assert "private provider error" not in response.text
    assert "private provider error" not in caplog.text
    assert BODY["message"] not in caplog.text
    assert "status_code=401" in caplog.text
