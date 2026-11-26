"""Replay the two decisions with real wire payloads and no property data or provider access."""

import json
from contextlib import contextmanager
from uuid import UUID

import pytest
from fastapi.testclient import TestClient

from main import create_app
from model_gateway.adapter import OpenAICompatibleAdapter
from model_gateway.catalog import ModelCatalog
from model_gateway.client import ModelGatewayClient, ModelGatewayError
from model_gateway.schemas import ErrorCategory
from service_auth.signing import sign_headers
from service_auth.verifier import ServiceAuthVerifier

PATH = "/internal/runtime/staff-assistant/dispatch-advice/decision"
SECRET = "test-isolated-advice-channel"
A, B = "deepseek-fixture-a", "deepseek-fixture-b"


def argument_call(name, args="{}"):
    return {
        "type": "function",
        "id": "provider-only-id",
        "function": {"name": name, "arguments": args},
    }


def choose(wire):
    seen = [m for m in wire["messages"] if m["role"] == "tool"]
    if not seen:
        return {"tool_calls": [argument_call("query_pending")]}, "tool_calls"
    if json.loads(seen[0]["content"]) == {"hasPendingAssignment": True}:
        return {"tool_calls": [argument_call("list_candidates")]}, "tool_calls"
    return {"content": "FINISH"}, "stop"


def post(client, body, *, caller="java-api", signed=True):
    raw = json.dumps(body).encode()
    headers = sign_headers("POST", PATH, raw, caller, SECRET) if signed else {}
    return client.post(PATH, content=raw, headers={**headers, "Content-Type": "application/json"})


def binding(model, version):
    return {"runId": str(UUID(int=version)), "modelId": model, "modelConfigRevision": version}


@contextmanager
def system(monkeypatch, reply=choose, enabled=True):
    sent = []

    async def complete(_self, raw):
        wire = json.loads(raw)
        sent.append(wire)
        message, reason = reply(wire)
        return {"choices": [{"message": message, "finish_reason": reason}]}

    monkeypatch.setattr(ModelGatewayClient, "_post", complete)
    monkeypatch.setenv("P017_DISPATCH_ADVICE_ENABLED", str(enabled).lower())
    monkeypatch.setenv("P017_UNIFIED_GATEWAY_ENABLED", "true")
    monkeypatch.setenv("DEEPSEEK_API_KEY", "test-fixture")
    monkeypatch.setenv("MODEL_GATEWAY_BASE_URL", "https://api.deepseek.com")
    monkeypatch.delenv("AGENT_RUNTIME_DATABASE_URL", raising=False)
    catalog = ModelCatalog.model_validate(
        {
            "defaultModel": A,
            "models": [
                {
                    "modelId": m,
                    "displayName": m,
                    "state": "ACTIVE",
                    "supportsTools": True,
                    "maxOutputTokens": 1024,
                }
                for m in (A, B)
            ],
        }
    )
    monkeypatch.setattr(ModelCatalog, "load", lambda: catalog)
    with TestClient(create_app(auth_verifier=ServiceAuthVerifier(active_secret=SECRET))) as client:
        yield client, sent


@pytest.mark.parametrize("pending,second", [(True, "LIST_CANDIDATES"), (False, "FINISH")])
def test_each_decision_uses_run_binding_and_only_boolean(monkeypatch, pending, second):
    with system(monkeypatch) as (client, sent):
        old, new = binding(A, 1), binding(B, 2)
        for b in (old, new):
            response = post(client, {**b, "phase": "CHECK_PENDING"})
            assert response.status_code == 200, response.text
            assert response.json() == {**b, "action": "CHECK_PENDING"}
        for b in (old, new):
            response = post(client, {**b, "phase": "SELECT_NEXT", "hasPendingAssignment": pending})
            assert response.status_code == 200, response.text
            assert response.json() == {**b, "action": second}
        assert [s["model"] for s in sent] == [A, B, A, B]
        assert sent[0]["messages"] == sent[1]["messages"]
        assert sent[2]["messages"] == sent[3]["messages"]
        assert not any(b["runId"] in json.dumps(sent) for b in (old, new))
        assert all("modelConfigRevision" not in s for s in sent)


@pytest.mark.parametrize(
    "extra",
    [
        {"phase": "CHECK_PENDING", "hasPendingAssignment": False},
        {"phase": "SELECT_NEXT"},
        {"phase": "SELECT_NEXT", "hasPendingAssignment": 1},
        {"phase": "SELECT_NEXT", "hasPendingAssignment": None},
        {"phase": "CHECK_PENDING", "messages": []},
    ],
)
def test_invalid_phase_or_data_has_no_egress(monkeypatch, extra):
    with system(monkeypatch) as (client, sent):
        assert post(client, {**binding(A, 1), **extra}).status_code == 422
        assert not sent


def test_advice_requires_enabled_environment_and_signed_java_caller(monkeypatch):
    body = {**binding(A, 1), "phase": "CHECK_PENDING"}
    with system(monkeypatch, enabled=False) as (client, sent):
        denied = post(client, body)
        assert denied.status_code == 403 and denied.json() == {"code": "POLICY_DENIED"}
        assert not sent
    with system(monkeypatch) as (client, sent):
        assert post(client, body, signed=False).status_code == 401
        assert post(client, body, caller="agent-runtime").status_code == 403
        assert not sent


@pytest.mark.parametrize(
    "pending,message,reason",
    [
        (True, {"content": "FINISH"}, "stop"),
        (False, {"tool_calls": [argument_call("list_candidates")]}, "tool_calls"),
        (True, {"tool_calls": [argument_call("list_candidates", '{"x":1}')]}, "tool_calls"),
        (True, {"tool_calls": [argument_call("assign_order")]}, "tool_calls"),
        (True, {"content": "employee name"}, "stop"),
        (
            True,
            {"tool_calls": [argument_call("list_candidates"), argument_call("list_candidates")]},
            "tool_calls",
        ),
    ],
)
def test_unapproved_choice_fails_closed_without_repeating(monkeypatch, pending, message, reason):
    with system(monkeypatch, lambda _: (message, reason)) as (client, sent):
        result = post(
            client, {**binding(A, 1), "phase": "SELECT_NEXT", "hasPendingAssignment": pending}
        )
        assert result.status_code == 502
        assert result.json() == {"code": "INVALID_MODEL_OUTPUT"}
        assert len(sent) == 1


def test_exact_egress_guard_rejects_late_fields_before_transport(monkeypatch):
    original = OpenAICompatibleAdapter._payload

    def mutate(prompt, model):
        return {**original(prompt, model), "tenantName": "field outside approved template"}

    monkeypatch.setattr(OpenAICompatibleAdapter, "_payload", staticmethod(mutate))
    with system(monkeypatch) as (client, sent):
        reply = post(
            client, {**binding(A, 1), "phase": "SELECT_NEXT", "hasPendingAssignment": True}
        )
        assert reply.status_code == 503 and reply.json() == {"code": "INVALID_REQUEST"}
        assert sent == []


def test_java_action_permit_is_enforced_and_never_sent_to_the_supplier(monkeypatch):
    with system(monkeypatch, lambda _: ({"content": "FINISH"}, "stop")) as (client, sent):
        task = {
            **binding(A, 1),
            "phase": "SELECT_NEXT",
            "hasPendingAssignment": False,
            "permittedAction": "FINISH",
        }
        assert post(client, task).status_code == 200
        # The model still makes its own proposal; an inconsistent signed grant cannot execute.
        denied = post(client, {**task, "permittedAction": "LIST_CANDIDATES"})
        assert denied.status_code == 502
        assert len(sent) == 2
        assert sent[0] == sent[1]
        assert "permittedAction" not in json.dumps(sent)


def test_observation_widened_before_permission_never_reaches_the_gateway(monkeypatch):
    from agents.staffassistant import dispatch_advice as module

    original = module.CompletionRequest

    def wider(**kwargs):
        request = original(**kwargs)
        first, history, observation = request.messages
        widened = observation.model_copy(
            update={"content": '{"hasPendingAssignment":true,"unexpectedFixtureField":"local"}'}
        )
        return request.model_copy(update={"messages": (first, history, widened)})

    monkeypatch.setattr(module, "CompletionRequest", wider)
    with system(monkeypatch) as (client, sent):
        reply = post(
            client, {**binding(A, 1), "phase": "SELECT_NEXT", "hasPendingAssignment": True}
        )
        assert sent == []
        assert reply.status_code == 503


@pytest.mark.parametrize(
    "category,status,code",
    [
        (ErrorCategory.PROVIDER_ERROR, 401, "PROVIDER_AUTH"),
        (ErrorCategory.PROVIDER_ERROR, 403, "PROVIDER_AUTH"),
        (ErrorCategory.RATE_LIMITED, 429, "RATE_LIMITED"),
        (ErrorCategory.PROVIDER_ERROR, None, "RESULT_UNKNOWN"),
        (ErrorCategory.TIMEOUT, None, "RESULT_UNKNOWN"),
    ],
)
def test_model_failure_uses_safe_category_and_one_attempt(monkeypatch, category, status, code):
    def fail(_):
        raise ModelGatewayError(
            category, "private upstream detail", status_code=status, retryable=True
        )

    with system(monkeypatch, fail) as (client, sent):
        reply = post(client, {**binding(A, 1), "phase": "CHECK_PENDING"})
        assert reply.status_code == 503 and reply.json() == {"code": code}
        assert len(sent) == 1
