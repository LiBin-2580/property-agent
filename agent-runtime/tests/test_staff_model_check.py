"""Signed Java admission is the only HTTP caller of the fixed gateway check."""

import json

import httpx
import pytest
from fastapi.testclient import TestClient

from agents.staffassistant.dispatch_advice import build_dispatch_advice
from main import create_app
from model_gateway.adapter import verify_approved_wire
from model_gateway.catalog import ModelCatalog
from model_gateway.client import ModelGatewayClient
from model_gateway.contracts import ModelBinding
from model_gateway.gateway import ModelGateway
from model_gateway.schemas import ModelMessage, StructuredRequest
from runtime.staff_model_check import probe_template
from service_auth.signing import sign_headers
from service_auth.verifier import ServiceAuthVerifier

PATH = "/internal/runtime/staff-assistant/model-check"
BODY = {
    "runId": "00000000-0000-4000-8000-000000000011",
    "modelId": "deepseek-fixture-a",
    "modelConfigRevision": 1,
}
SECRET = "test-staff-signed-channel"


@pytest.mark.parametrize("operation", ["MODEL_CHECK", "CANDIDATE_CHECK", "DISPATCH_ADVICE"])
@pytest.mark.parametrize(
    "upstream,expected",
    [
        ("lost_reply", "RESULT_UNKNOWN"),
        ("timeout", "RESULT_UNKNOWN"),
        (503, "PROVIDER_ERROR"),
        (401, "PROVIDER_AUTH"),
        (429, "RATE_LIMITED"),
    ],
)
@pytest.mark.asyncio
async def test_staff_operations_classify_actual_transport_once(operation, upstream, expected):
    attempts = []

    def provider(request):
        attempts.append(request.content)
        if upstream == "lost_reply":
            raise httpx.ReadError("lost the response", request=request)
        if upstream == "timeout":
            raise httpx.ReadTimeout("timed out", request=request)
        return httpx.Response(upstream, content=b"private upstream body")

    cfg = ModelCatalog.model_validate(
        {
            "models": [
                {
                    "modelId": BODY["modelId"],
                    "displayName": "fixture",
                    "state": "ACTIVE",
                    "supportsTools": True,
                    "maxOutputTokens": 128,
                }
            ]
        }
    )
    app = create_app(auth_verifier=ServiceAuthVerifier(active_secret=SECRET))
    async with httpx.AsyncClient(transport=httpx.MockTransport(provider)) as transport:
        app.state.staff_gateway = ModelGateway(ModelGatewayClient(transport, api_key="test"), cfg)
        app.state.staff_dispatch_advice_enabled = True
        app.state.staff_dispatch_advice = build_dispatch_advice(app.state.staff_gateway)
        client = TestClient(app)
        if operation == "DISPATCH_ADVICE":
            path = "/internal/runtime/staff-assistant/dispatch-advice/decision"
            raw = json.dumps({**BODY, "phase": "CHECK_PENDING"}).encode()
            headers = sign_headers("POST", path, raw, "java-api", SECRET)
            reply = client.post(
                path, content=raw, headers={**headers, "Content-Type": "application/json"}
            )
        else:
            reply = call(client, {**BODY, "purpose": operation})
    assert reply.status_code == 503 and reply.json() == {"code": expected}
    assert len(attempts) == 1


@pytest.mark.parametrize(
    "enabled,expected_type", [("true", ModelGateway), ("false", ModelGatewayClient)]
)
def test_legacy_graph_binding_survives_gateway_rollback(monkeypatch, enabled, expected_type):
    bodies = []

    async def post(_self, wire):
        bodies.append(json.loads(wire))
        return {"choices": [{"message": {"content": "{}"}}], "id": "legacy"}

    monkeypatch.setattr(ModelGatewayClient, "_post", post)
    monkeypatch.setenv("MODEL_GATEWAY_MODEL", "deepseek-ai/deepseek-flash")
    monkeypatch.setenv("MODEL_GATEWAY_BASE_URL", "https://api.deepseek.com")
    monkeypatch.setenv("DEEPSEEK_API_KEY", "fixture-only")
    monkeypatch.setenv("P017_UNIFIED_GATEWAY_ENABLED", enabled)
    monkeypatch.delenv("AGENT_RUNTIME_DATABASE_URL", raising=False)
    with TestClient(create_app(auth_verifier=ServiceAuthVerifier(active_secret=SECRET))) as client:
        gw = client.app.state.model_gateway
        assert type(gw) is expected_type
        query = StructuredRequest(messages=[ModelMessage(role="user", content="fixture")])
        result = client.portal.call(gw.chat_structured, query)
        assert result.content == "{}" and result.id == "legacy"
    assert bodies[0]["model"] == "deepseek-ai/deepseek-flash"


@pytest.mark.parametrize(
    "tool,args,reason,count,expected",
    [
        ("verify_candidate", "{}", "tool_calls", 1, 200),
        ("verify_candidate", '{"extra":1}', "tool_calls", 1, 502),
        ("unknown", "{}", "tool_calls", 1, 502),
        ("verify_candidate", "{}", "tool_calls", 2, 502),
        ("verify_candidate", "{}", "stop", 0, 502),
    ],
)
def test_candidate_uses_one_fixed_tool_probe(monkeypatch, tool, args, reason, count, expected):
    sent = []

    async def post(_self, raw):
        sent.append(json.loads(raw))
        calls = [
            {
                "id": str(i),
                "type": "function",
                "function": {
                    "name": tool,
                    "arguments": args,
                },
            }
            for i in range(count)
        ]
        message = {"tool_calls": calls} if calls else {"content": "P017_OK"}
        return {"choices": [{"message": message, "finish_reason": reason}]}

    monkeypatch.setattr(ModelGatewayClient, "_post", post)
    monkeypatch.setenv("MODEL_GATEWAY_BASE_URL", "https://api.deepseek.com")
    monkeypatch.setenv("DEEPSEEK_API_KEY", "fixture-only")
    monkeypatch.setenv("P017_UNIFIED_GATEWAY_ENABLED", "true")
    monkeypatch.setenv("P017_DISPATCH_ADVICE_ENABLED", "false")
    monkeypatch.delenv("AGENT_RUNTIME_DATABASE_URL", raising=False)
    monkeypatch.setattr(
        ModelCatalog,
        "load",
        lambda: ModelCatalog.model_validate(
            {
                "models": [
                    {
                        "modelId": BODY["modelId"],
                        "displayName": "fixture",
                        "state": "ACTIVE",
                        "supportsTools": True,
                        "maxOutputTokens": 128,
                    }
                ]
            }
        ),
    )
    with TestClient(create_app(auth_verifier=ServiceAuthVerifier(active_secret=SECRET))) as client:
        result = call(client, {**BODY, "purpose": "CANDIDATE_CHECK"})
    assert result.status_code == expected, result.text
    assert result.json() == (
        {**BODY, "status": "SUCCEEDED"} if expected == 200 else {"code": "INVALID_MODEL_OUTPUT"}
    )
    assert len(sent) == 1
    assert sent[0]["max_tokens"] == 128 and sent[0]["tool_choice"] == "required"
    (spec,) = sent[0]["tools"]
    assert spec["function"]["name"] == "verify_candidate"
    assert spec["function"]["parameters"] == {
        "type": "object",
        "properties": {},
        "additionalProperties": False,
    }
    assert BODY["runId"] not in json.dumps(sent) and "modelConfigRevision" not in sent[0]


def call(client, body=BODY, caller="java-api", authenticated=True):
    raw = json.dumps(body).encode()
    headers = sign_headers("POST", PATH, raw, caller, SECRET) if authenticated else {}
    return client.post(PATH, content=raw, headers={**headers, "Content-Type": "application/json"})


@pytest.mark.asyncio
async def test_check_one_authorized_body_on_wire():
    sent = []

    def provider(request):
        sent.append(json.loads(request.content))
        return httpx.Response(
            200, json={"choices": [{"message": {"content": "P017_OK"}, "finish_reason": "stop"}]}
        )

    app = create_app(auth_verifier=ServiceAuthVerifier(active_secret=SECRET))
    async with httpx.AsyncClient(transport=httpx.MockTransport(provider)) as http:
        catalog = ModelCatalog.model_validate(
            {
                "defaultModel": BODY["modelId"],
                "models": [
                    {
                        "modelId": BODY["modelId"],
                        "displayName": "Fixture",
                        "state": "DRAINING",
                        "supportsTools": True,
                        "maxOutputTokens": 128,
                    }
                ],
            }
        )
        app.state.staff_gateway = ModelGateway(ModelGatewayClient(http, api_key="test"), catalog)
        client = TestClient(app)
        assert call(client, authenticated=False).status_code == 401
        assert call(client, caller="agent-runtime").status_code == 403
        assert call(client, {**BODY, "messages": ["do not send"]}).status_code == 422
        assert call(client, {**BODY, "modelConfigRevision": True}).status_code == 422
        assert call(client, {**BODY, "modelId": "deepseek-unknown"}).status_code >= 400
        assert sent == []
        assert call(client).json() == {**BODY, "status": "SUCCEEDED"}
        assert len(sent) == 1 and sent[0]["model"] == BODY["modelId"]
        assert BODY["runId"] not in json.dumps(sent[0])
        assert "modelConfigRevision" not in sent[0] and "tools" not in sent[0]
        app.state.staff_gateway = None
        assert call(client).status_code == 503
        assert len(sent) == 1


@pytest.mark.parametrize(
    "state,reply,expected_calls,expected_status",
    [
        ("REVOKED", "ok", 0, 503),
        ("ACTIVE", "timeout", 1, 503),
        ("ACTIVE", "wrong marker", 1, 502),
        ("DRAINING", "ok", 1, 200),
    ],
)
def test_inflight_revocation_or_failure_never_falls_back(
    state,
    reply,
    expected_calls,
    expected_status,
    monkeypatch,
    tmp_path,
    caplog,
):
    import logging

    caplog.set_level(logging.INFO, logger="model_gateway.observability")
    catalog_file = tmp_path / "catalog.json"
    catalog_file.write_text(
        json.dumps(
            {
                "defaultModel": BODY["modelId"],
                "models": [
                    {
                        "modelId": BODY["modelId"],
                        "displayName": "fixture",
                        "state": state,
                        "supportsTools": True,
                        "maxOutputTokens": 128,
                    }
                ],
            }
        )
    )
    monkeypatch.setenv("P017_MODEL_CATALOG_PATH", str(catalog_file))
    monkeypatch.setenv("P017_UNIFIED_GATEWAY_ENABLED", "true")
    monkeypatch.setenv("DEEPSEEK_API_KEY", "fixture-only")
    monkeypatch.setenv("MODEL_GATEWAY_BASE_URL", "https://api.deepseek.com")
    monkeypatch.delenv("AGENT_RUNTIME_DATABASE_URL", raising=False)
    captured = []

    async def post(self, content):
        from model_gateway.client import ModelGatewayError
        from model_gateway.schemas import ErrorCategory

        captured.append(content)
        if reply == "timeout":
            raise ModelGatewayError(ErrorCategory.TIMEOUT, "fixture timeout", retryable=True)
        text = "P017_OK" if reply == "ok" else reply
        return {"choices": [{"message": {"content": text}, "finish_reason": "stop"}]}

    monkeypatch.setattr(ModelGatewayClient, "_post", post)
    with TestClient(create_app(auth_verifier=ServiceAuthVerifier(active_secret=SECRET))) as client:
        assert call(client).status_code == expected_status
    assert len(captured) == expected_calls
    for raw in captured:
        grant = probe_template(
            ModelBinding(model_id=BODY["modelId"], config_revision=1), candidate=False
        )
        verify_approved_wire(raw, grant)
        # Even a semantically identical JSON payload is a different physical permit.
        from model_gateway.client import ModelGatewayError

        with pytest.raises(ModelGatewayError):
            verify_approved_wire(raw + b" ", grant)
    if reply == "timeout":
        (record,) = [r for r in caplog.records if r.msg == "model_call_observation"]
        assert record.model == BODY["modelId"] and record.model_config_revision == 1


@pytest.mark.parametrize(
    "flag,key,previous",
    [
        ("false", SECRET, ""),
        ("invalid", SECRET, ""),
        ("true", "dev-placeholder-key", ""),
        ("true", SECRET, "dev-placeholder-key"),
    ],
)
def test_feature_off_or_placeholder_key_has_no_outbound(flag, key, previous, monkeypatch):
    monkeypatch.setenv("P017_UNIFIED_GATEWAY_ENABLED", flag)
    monkeypatch.setenv("SERVICE_AUTH_KEY_ACTIVE", key)
    monkeypatch.setenv("SERVICE_AUTH_KEY_PREVIOUS", previous)
    monkeypatch.delenv("AGENT_RUNTIME_DATABASE_URL", raising=False)

    async def forbidden(self, content):
        pytest.fail("model transport was called")

    monkeypatch.setattr(ModelGatewayClient, "_post", forbidden)
    with TestClient(create_app()) as client:
        raw = json.dumps(BODY).encode()
        headers = sign_headers("POST", PATH, raw, "java-api", key)
        result = client.post(
            PATH, content=raw, headers={**headers, "Content-Type": "application/json"}
        )
    assert result.status_code == 503
