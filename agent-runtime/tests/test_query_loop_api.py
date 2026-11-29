"""Signed background execution, real gateway wire and increments from the running graph."""

import asyncio
import json
import time
from pathlib import Path
from uuid import uuid4

import httpx
import pytest
from fastapi.testclient import TestClient

from agents.staffassistant.queryloop.catalog import ToolCatalog
from agents.staffassistant.queryloop.contracts import TurnInput
from main import create_app
from runtime.staff_query_loop import LoopRegistry, LoopUnavailable
from service_auth.signing import sign_headers
from service_auth.verifier import ServiceAuthVerifier

PATH = "/internal/runtime/staff-assistant/query-loop/turns"
SECRET = "signed-fixture-loop-channel"
PREVIOUS_SECRET = "previous-fixture-loop-channel"
PROFILE = "/internal/runtime/staff-assistant/deployment-profile"


def body(**extra):
    catalog = ToolCatalog.load()
    return {
        "turnId": str(uuid4()),
        "tenantId": str(uuid4()),
        "communityId": str(uuid4()),
        "actorId": str(uuid4()),
        "role": "ROLE-003",
        "question": "查三月账单并核对催缴",
        "modelId": "deepseek-flash",
        "modelConfigRevision": 1,
        "deploymentFingerprint": None,
        "catalogVersion": catalog.version,
        "catalogDigest": catalog.fingerprint,
        "asOfDate": "2026-04-20",
    } | extra


def send(client, method, path, body=None, caller="java-api", secret=SECRET):
    raw = b"" if body is None else json.dumps(body, ensure_ascii=False).encode()
    headers = sign_headers(method, path, raw, caller, secret)
    return client.request(
        method, path, content=raw, headers={**headers, "Content-Type": "application/json"}
    )


@pytest.fixture()
def real_wire(monkeypatch, request, tmp_path):
    for key in (
        "HTTPS_PROXY",
        "https_proxy",
        "P017_MODEL_CATALOG_PATH",
        "P017_STAFF_TOOL_CATALOG_PATH",
        "P017_CHAT_ESTIMATE_CNY_PER_MTOKENS",
    ):
        monkeypatch.delenv(key, raising=False)
    monkeypatch.setenv("SERVICE_AUTH_KEY_ACTIVE", SECRET)
    monkeypatch.setenv("SERVICE_AUTH_KEY_PREVIOUS", PREVIOUS_SECRET)
    monkeypatch.setenv("P017_UNIFIED_GATEWAY_ENABLED", "true")
    monkeypatch.setenv("DEEPSEEK_API_KEY", "fixture-only")
    monkeypatch.setenv("MODEL_GATEWAY_BASE_URL", "https://api.deepseek.com")
    monkeypatch.setenv("JAVA_TOOL_API_BASE_URL", "http://isolated-java.invalid")
    monkeypatch.setenv("AGENT_RUNTIME_DATABASE_URL", "")
    model_requests = []
    tool_requests = []
    permission_requests = []
    java_verifier = ServiceAuthVerifier(active_secret=SECRET)
    scenario = getattr(request, "param", "")
    if scenario == "local_rate_limit":
        from model_gateway.policy import TokenBucket

        monkeypatch.setattr(TokenBucket, "acquire", lambda self: False)
    if scenario == "native_unsupported":
        source = Path(__file__).resolve().parents[2] / "config/model_catalog.json"
        catalog = json.loads(source.read_text(encoding="utf-8"))
        for model in catalog["models"]:
            model["supportsTools"] = False
        path = tmp_path / "json-only-models.json"
        path.write_text(json.dumps(catalog), encoding="utf-8")
        monkeypatch.setenv("P017_MODEL_CATALOG_PATH", str(path))
    if scenario == "summary_cost":
        monkeypatch.setenv(
            "P017_CHAT_ESTIMATE_CNY_PER_MTOKENS",
            '{"deepseek-flash":{"input":1.25,"output":3.5}}',
        )
    if scenario == "summary_bad_price":
        monkeypatch.setenv(
            "P017_CHAT_ESTIMATE_CNY_PER_MTOKENS",
            '{"deepseek-flash":{"input":1,"input":2,"output":3.5}}',
        )

    async def reply_after_cancellation():
        try:
            await asyncio.Event().wait()
        except asyncio.CancelledError:
            return

    async def provider(self, url, **kwargs):
        raw = kwargs["content"]
        payload = json.loads(raw)
        if url == "https://api.deepseek.com/chat/completions":
            native = scenario.startswith("native_")
            summary = payload["max_tokens"] == 800
            expected = (
                "deepseek-v4-pro"
                if scenario == "summary_cost" and not summary else "deepseek-flash"
            )
            assert payload["model"] == expected
            assert payload["response_format"] == {"type": "text" if native else "json_object"}
            if native:
                assert payload["tool_choice"] == "auto"
                assert all(t["type"] == "function" for t in payload["tools"])
                assert all(
                    t["function"]["parameters"]["additionalProperties"] is False
                    for t in payload["tools"]
                )
                assert [m["role"] for m in payload["messages"]] == ["system", "user"]
            else:
                assert "tools" not in payload and "tool_choice" not in payload
            assert len(permission_requests) == len(model_requests) + 1
            model_requests.append(payload)
            if summary:
                assert scenario.startswith("summary_") and payload["temperature"] == 0.1
                summary_reply = {"sourceIndexes": [0]}
                if scenario == "summary_invalid_output":
                    summary_reply["note"] = "private-provider-marker"
                return httpx.Response(200, json={
                    "choices": [{
                        "message": {"content": json.dumps(summary_reply)},
                        "finish_reason": "stop",
                    }],
                    "usage": {"prompt_tokens": 2, "completion_tokens": 2},
                })
            if scenario == "blocked_model":
                await reply_after_cancellation()
            if scenario == "blocked_next_model" and len(model_requests) == 2:
                await reply_after_cancellation()
            if scenario == "provider_limit":
                return httpx.Response(429, json={"error": "private-provider-marker"})
            if scenario == "malformed_first" and len(model_requests) == 1:
                return httpx.Response(
                    200,
                    json={
                        "choices": [
                            {
                                "message": {"content": "private-model-marker"},
                                "finish_reason": "stop",
                            }
                        ],
                        "usage": {"prompt_tokens": 27, "completion_tokens": 9},
                    },
                )
            details = json.loads(payload["messages"][1]["content"])
            if details.get("clarifyEnabled") and details["question"] == "帮我查未缴物业费":
                decision = {
                    "action": "CLARIFY",
                    "field": "period",
                    "question": "哪个月？",
                    "options": ["2026-03"],
                }
            elif details["completedSteps"] == 0:
                decision = {
                    "action": "TOOL",
                    "tool_id": "fin.bills.unpaid_query",
                    "arguments": {"period": "2026-03"},
                }
            else:
                decision = {"action": "FINAL", "answer": "M01 未收 100 元。"}
            message = {"role": "assistant", "content": json.dumps(decision, ensure_ascii=False)}
            finish_reason = "stop"
            if native and decision["action"] == "FINAL":
                message["content"] = decision["answer"]
            elif native:
                if decision["action"] == "CLARIFY":
                    name = "clarify"
                    arguments = json.dumps({k: v for k, v in decision.items() if k != "action"})
                else:
                    name = decision["tool_id"].replace(".", "_")
                    arguments = json.dumps(decision["arguments"])
                if scenario == "native_duplicate_args" and len(model_requests) == 1:
                    arguments = '{"period":"2026-03","period":"2026-04"}'
                message = {
                    "role": "assistant",
                    "content": None,
                    "tool_calls": [
                        {
                            "id": "discarded-provider-call-id",
                            "type": "function",
                            "function": {"name": name, "arguments": arguments},
                        }
                    ],
                }
                finish_reason = "tool_calls"
            output = {
                "choices": [
                    {
                        "message": message,
                        "finish_reason": finish_reason,
                    }
                ]
            }
            if scenario == "malformed_first" and details["completedSteps"] == 0:
                output["usage"] = {"prompt_tokens": 31, "completion_tokens": 11}
            if scenario.startswith("summary_") and details["completedSteps"] == 0:
                output["usage"] = {"prompt_tokens": 11, "completion_tokens": 9}
            return httpx.Response(200, json=output)
        path = url.split(".invalid", 1)[1]
        java_verifier.verify(
            method="POST",
            path=path,
            body=raw,
            headers={k.lower(): v for k, v in kwargs["headers"].items()},
        )
        assert kwargs["headers"]["X-Service-Id"] == "agent-runtime" and kwargs["timeout"] == 8.0
        if path == "/internal/agent-tools/staff-query-permission":
            assert set(payload) == {"turnId", "tenantId", "communityId", "actorId"}
            permission_requests.append(payload)
            return httpx.Response(200, json={"allowed": True})
        assert path == "/internal/agent-tools/staff-query/fin.bills.unpaid_query"
        tool_requests.append(payload)
        if scenario == "tool_limit":
            return httpx.Response(429, json={"code": "RATE_LIMITED"})
        if scenario == "blocked_tool":
            await reply_after_cancellation()
        return httpx.Response(
            200,
            json={
                "rows": 1,
                "data": {
                    "items": [{"billNo": "M01", "unpaidAmount": "100.00"}],
                    "unpaidResult": {
                        "people": 1,
                        "bills": 1,
                        "amount": "100.00",
                        "unassignedBills": 0,
                        "unassignedAmount": "0.00",
                        "billNos": ["M01"],
                        "readAt": "2026-04-20T02:00:00+00:00",
                    },
                },
            },
        )

    monkeypatch.setattr(httpx.AsyncClient, "post", provider)
    with TestClient(create_app()) as client:
        yield client, model_requests, tool_requests


def poll_until(client, key, condition):
    for _ in range(100):
        reply = send(client, "GET", f"{PATH}/{key}")
        assert reply.status_code == 200, reply.text
        if condition(reply.json()):
            return reply
        time.sleep(0.01)
    pytest.fail("Query loop did not reach the expected progress")


def terminal(client, key):
    return poll_until(client, key, lambda p: p["status"] != "RUNNING")


def test_signed_turn_real_model_and_tool_wire_deduplicate_and_release_only_the_financial_view(
    real_wire,
):
    client, wire, tools = real_wire
    preflight = send(
        client, "POST", PROFILE, {"modelId": "deepseek-flash", "purpose": "QUERY_LOOP"}
    )
    assert preflight.status_code == 200
    request = body(deploymentFingerprint=preflight.json()["deploymentFingerprint"])
    submitted = send(client, "POST", PATH, request)
    assert submitted.status_code == 202 and submitted.json() == {"turnId": request["turnId"]}
    finished = terminal(client, request["turnId"])
    assert finished.headers["cache-control"] == "no-store"
    progress = finished.json()
    assert "modelCallRecords" not in progress
    assert (
        progress["status"] == "SUCCEEDED"
        and progress["modelCalls"] == 2
        and progress["unpaidResult"]["amount"] == "100.00"
    )
    step = progress["steps"][0]
    assert set(step) == {"stepNo", "toolId", "argsDigest", "status", "durationMs", "promptVersion"}
    assert step["stepNo"] == 1 and step["promptVersion"] == "staff-query-loop-reason-v1"
    assert send(client, "POST", f"{PATH}/{request['turnId']}/stop").status_code == 204
    assert terminal(client, request["turnId"]).json() == progress
    assert send(client, "POST", PATH, request).status_code == 202
    assert send(client, "POST", PATH, {**request, "question": "替换输入"}).status_code == 409
    assert len(wire) == 2 and len(tools) == 1
    for key in ("actorId", "tenantId", "turnId", "communityId"):
        assert tools[0][key] == request[key]
        assert request[key] not in json.dumps(wire)
    assert request["question"] in wire[0]["messages"][1]["content"]
    assert "unpaidResult" not in wire[1]["messages"][1]["content"]
    assert "100.00" in wire[1]["messages"][1]["content"]


@pytest.mark.parametrize(
    ("real_wire", "expected_attempts"),
    [("native_ok", 2), ("native_duplicate_args", 3)],
    indirect=["real_wire"],
)
def test_native_signed_profile_and_provider_wire(real_wire, expected_attempts):
    client, wire, tools = real_wire
    base = {"modelId": "deepseek-flash", "purpose": "QUERY_LOOP"}
    json_profile = send(client, "POST", PROFILE, base)
    native_profile = send(client, "POST", PROFILE, base | {"nativeTools": True})
    assert json_profile.status_code == native_profile.status_code == 200
    assert native_profile.json() == json_profile.json()
    turn = body(
        nativeTools=True,
        modelCallAuditEnabled=True,
        deploymentFingerprint=native_profile.json()["deploymentFingerprint"],
    )
    assert send(client, "POST", PATH, turn).status_code == 202
    switched = send(client, "POST", PATH, turn | {"nativeTools": False})
    assert switched.status_code == 409 and switched.json()["code"] == "TURN_CONFLICT"
    result = terminal(client, turn["turnId"]).json()
    assert result["status"] == "SUCCEEDED" and result["modelCalls"] == expected_attempts
    assert len(wire) == expected_attempts and len(tools) == 1
    assert tools[0]["arguments"] == {"period": "2026-03"}
    assert set(wire[0]) == {
        "model", "max_tokens", "messages", "response_format", "temperature", "thinking",
        "tool_choice", "tools",
    }
    assert {t["function"]["name"] for t in wire[0]["tools"]} == {
        "fin_bills_unpaid_query",
        "fin_bills_collection_summary",
        "fin_bills_query",
        "fin_arrears_query",
        "fin_charge_standard_query",
        "fin_collection_tasks",
        "ops_approval_query",
        "kb_article_search",
    }
    assert "100.00" in wire[-1]["messages"][1]["content"]
    assert "discarded-provider-call-id" not in json.dumps(wire)
    records = result["modelCallRecords"]
    assert records[-2]["finishReason"] == "tool_calls" and records[-2]["decisionKind"] == "TOOL"
    assert records[-1]["finishReason"] == "stop" and records[-1]["decisionKind"] == "FINAL"
    if expected_attempts == 3:
        assert records[0]["invalidOutput"] is True
        assert json.loads(wire[1]["messages"][1]["content"])["correctPreviousDecision"] is True


@pytest.mark.parametrize("real_wire", ["native_clarify"], indirect=True)
def test_native_structured_card_is_an_enabled_tool_and_never_calls_java_business_api(real_wire):
    client, wire, tools = real_wire
    profile = send(
        client, "POST", PROFILE,
        {"modelId": "deepseek-flash", "purpose": "QUERY_LOOP", "nativeTools": True},
    )
    turn = body(
        nativeTools=True,
        clarifyEnabled=True,
        question="帮我查未缴物业费",
        deploymentFingerprint=profile.json()["deploymentFingerprint"],
    )
    assert send(client, "POST", PATH, turn).status_code == 202
    result = terminal(client, turn["turnId"]).json()
    assert result["status"] == "CLARIFY" and result["clarification"]["field"] == "period"
    assert len(wire) == 1 and not tools and not result["steps"]
    assert any(t["function"]["name"] == "clarify" for t in wire[0]["tools"])


@pytest.mark.parametrize("real_wire", ["native_unsupported"], indirect=True)
def test_native_capability_is_checked_before_provisioning_while_json_stays_available(real_wire):
    client, wire, tools = real_wire
    base = {"modelId": "deepseek-flash", "purpose": "QUERY_LOOP"}
    json_profile = send(client, "POST", PROFILE, base)
    assert json_profile.status_code == 200
    denied = send(client, "POST", PROFILE, base | {"nativeTools": True})
    assert denied.status_code == 403 and denied.json() == {"code": "POLICY_DENIED"}
    turn = body(
        nativeTools=True,
        deploymentFingerprint=json_profile.json()["deploymentFingerprint"],
    )
    assert send(client, "POST", PATH, turn).status_code == 403
    assert not wire and not tools


@pytest.mark.parametrize(
    ("real_wire", "blocked_business_read"), [("blocked_model", False), ("blocked_tool", True)],
    indirect=["real_wire"],
)
def test_signed_stop_is_idempotent_and_discards_late_external_completion(
    real_wire, blocked_business_read
):
    client, wire, tools = real_wire
    profile = send(client, "POST", PROFILE, {"modelId": "deepseek-flash", "purpose": "QUERY_LOOP"})
    turn = body(
        modelCallAuditEnabled=True, deploymentFingerprint=profile.json()["deploymentFingerprint"],
    )
    assert send(client, "POST", PATH, turn).status_code == 202
    key = turn["turnId"]
    provider = poll_until(
        client, key, lambda p: bool(p.get("activeTool")) if blocked_business_read else bool(wire)
    ).json()
    assert provider["status"] == "RUNNING"
    if blocked_business_read:
        assert provider["activeTool"] == {"stepNo": 1, "toolId": "fin.bills.unpaid_query"}
    else:
        assert "activeTool" not in provider
    stop_path = f"{PATH}/{key}/stop"
    assert client.post(stop_path).status_code == 401
    assert send(client, "POST", stop_path, caller="agent-runtime").status_code == 403
    assert send(client, "POST", stop_path, {}).status_code == 422
    for _ in range(2):
        receipt = send(client, "POST", stop_path)
        assert receipt.status_code == 204 and receipt.content == b""
    assert send(client, "POST", PATH, turn).status_code == 202
    response = terminal(client, key)
    stopped = response.json()
    assert stopped["status"] == "CANCELLED" and stopped["steps"] == []
    assert not ({"activeTool", "unpaidResult", "answer", "failureCode"} & stopped.keys())
    assert len(wire) == 1 and len(tools) == int(blocked_business_read)
    assert "x-p017-progress-signature" in response.headers
    unknown = send(client, "POST", f"{PATH}/{uuid4()}/stop")
    assert unknown.status_code == 404 and unknown.json() == {"code": "TURN_NOT_FOUND"}


@pytest.mark.parametrize("real_wire", ["blocked_next_model"], indirect=True)
def test_stop_keeps_already_completed_steps_without_publishing_late_answer(real_wire):
    client, wire, tools = real_wire
    profile = send(client, "POST", PROFILE, {"modelId": "deepseek-flash", "purpose": "QUERY_LOOP"})
    turn = body(
        modelCallAuditEnabled=True, deploymentFingerprint=profile.json()["deploymentFingerprint"],
    )
    assert send(client, "POST", PATH, turn).status_code == 202
    key = turn["turnId"]
    before = poll_until(
        client,
        key,
        lambda p: (
            len(wire) == 2
            and len(p.get("steps", [])) >= 1
            and len(p.get("modelCallRecords", [])) >= 1
        ),
    ).json()
    assert len(before["steps"]) == len(before["modelCallRecords"]) == 1
    assert send(client, "POST", f"{PATH}/{key}/stop").status_code == 204
    result = terminal(client, key).json()
    assert result["status"] == "CANCELLED" and result["steps"] == before["steps"]
    assert len(wire) == 2 and len(tools) == 1
    assert "answer" not in result and "unpaidResult" not in result


@pytest.mark.parametrize(
    ("real_wire", "separate", "valid_summary"),
    [
        ("summary_cost", True, True),
        ("summary_bad_price", False, True),
        ("summary_invalid_output", False, False),
    ],
    indirect=["real_wire"],
)
def test_summary_provider_wire_signed_offsets_and_estimates(real_wire, separate, valid_summary):
    client, wire, tools = real_wire
    flash = send(client, "POST", PROFILE, {"modelId": "deepseek-flash", "purpose": "QUERY_LOOP"})
    assert flash.status_code == 200
    flash_fingerprint = flash.json()["deploymentFingerprint"]
    main_id = "deepseek-v4-pro" if separate else "deepseek-flash"
    main = send(client, "POST", PROFILE, {"modelId": main_id, "purpose": "QUERY_LOOP"})
    assert main.status_code == 200
    recent = [{"period": "2026-01"}, {"period": "2026-02"}, {"period": "2026-03"}]
    turn = body(
        modelId=main_id,
        question="查三月未缴物业费",
        deploymentFingerprint=main.json()["deploymentFingerprint"],
        conversationMode=True,
        summaryEnabled=True,
        conversationContext={"recentTurns": recent},
        toolTraceHints=[{"toolId": "fin.collection.tasks", "status": "OK"}],
    )
    if separate:
        turn |= {
            "summaryModelConfigRevision": 9,
            "summaryDeploymentFingerprint": flash_fingerprint,
        }
    assert send(client, "POST", PATH, turn).status_code == 202
    response = terminal(client, turn["turnId"])
    progress = response.json()
    assert "X-P017-Progress-Signature" in response.headers
    assert progress["status"] == "SUCCEEDED" and len(wire) == progress["modelCalls"] == 3
    assert len(tools) == 1 and "private-provider-marker" not in response.text
    assert [req["model"] for req in wire] == ["deepseek-flash", main_id, main_id]
    assert json.loads(wire[0]["messages"][1]["content"]) == {"recentTurns": recent}
    main_projection = json.loads(wire[1]["messages"][1]["content"])
    assert main_projection["toolTraceHints"] == [{"toolId": "fin.collection.tasks", "status": "OK"}]
    if valid_summary:
        assert progress["summarySourceIndexes"] == [0]
        assert main_projection["conversationContext"] == {
            "recentTurns": recent[1:], "summary": recent[:1]
        }
    else:
        assert "summarySourceIndexes" not in progress
        assert main_projection["conversationContext"] == {"recentTurns": recent[1:]}
    summary, query, final = progress["modelCallRecords"]
    assert [summary["callNo"], query["callNo"], final["callNo"]] == [1, 2, 3]
    assert summary["purpose"] == "SUMMARY"
    assert summary["promptVersion"] == "staff-query-loop-summary-v1"
    assert summary["modelId"] == "deepseek-flash" and summary["invalidOutput"] is not valid_summary
    assert not ({"stepNo", "decisionKind"} & summary.keys())
    assert "purpose" not in query and query["decisionKind"] == "TOOL" and query["stepNo"] == 1
    assert final["decisionKind"] == "FINAL" and "estimatedCostMicrosCny" not in final
    assert 0 <= summary["startedOffsetMs"] <= query["startedOffsetMs"]
    assert query["startedOffsetMs"] <= progress["steps"][0]["startedOffsetMs"]
    assert progress["steps"][0]["startedOffsetMs"] <= final["startedOffsetMs"] <= 120_000
    assert summary["inputTokens"] == summary["outputTokens"] == 2
    if separate:
        assert summary["estimatedCostMicrosCny"] == 10
    else:
        assert "estimatedCostMicrosCny" not in summary
    assert "estimatedCostMicrosCny" not in query


@pytest.mark.parametrize("real_wire", ["summary_cost"], indirect=True)
def test_background_flash_mismatch_cannot_send_or_switch_main_pro(real_wire):
    client, wire, tools = real_wire
    main = send(client, "POST", PROFILE, {"modelId": "deepseek-v4-pro", "purpose": "QUERY_LOOP"})
    assert main.status_code == 200
    recent = [{"period": "2026-01"}, {"period": "2026-02"}, {"period": "2026-03"}]
    turn = body(
        modelId="deepseek-v4-pro",
        question="查三月未缴物业费",
        deploymentFingerprint=main.json()["deploymentFingerprint"],
        conversationMode=True,
        summaryEnabled=True,
        conversationContext={"recentTurns": recent},
        summaryModelConfigRevision=9,
        summaryDeploymentFingerprint="0" * 64,
    )
    assert send(client, "POST", PATH, turn).status_code == 202
    result = terminal(client, turn["turnId"]).json()
    assert result["status"] == "SUCCEEDED" and len(wire) == result["modelCalls"] == 2
    assert len(tools) == 1 and {req["model"] for req in wire} == {"deepseek-v4-pro"}
    assert json.loads(wire[0]["messages"][1]["content"])["conversationContext"] == {
        "recentTurns": recent[1:]
    }
    assert "summarySourceIndexes" not in result


def test_progress_signature_uses_exact_body_verified_nonce_and_current_rotation_key(real_wire):
    client, _, _ = real_wire
    profile = send(client, "POST", PROFILE, {"modelId": "deepseek-flash", "purpose": "QUERY_LOOP"})
    request = body(deploymentFingerprint=profile.json()["deploymentFingerprint"])
    assert send(client, "POST", PATH, request).status_code == 202
    terminal(client, request["turnId"])
    path = f"{PATH}/{request['turnId']}"
    response = send(client, "GET", path, secret=PREVIOUS_SECRET)
    assert response.status_code == 200 and "M01" in response.text
    poll = response.request.headers

    def signature(raw, secret=SECRET, nonce=poll["X-Nonce"]):
        return sign_headers(
            "RESPONSE", path, raw, "agent-runtime", secret,
            timestamp=int(poll["X-Timestamp"]), nonce=nonce,
        )["Authorization"]

    actual = response.headers["X-P017-Progress-Signature"]
    assert actual == signature(response.content)
    assert actual != signature(response.content, PREVIOUS_SECRET)
    assert actual != signature(response.content + b" ")
    assert actual != signature(response.content, nonce=str(uuid4()))
    missing = send(client, "GET", f"{PATH}/{uuid4()}")
    assert missing.status_code == 404 and "X-P017-Progress-Signature" not in missing.headers


@pytest.mark.parametrize("real_wire", ["malformed_first"], indirect=True)
def test_audit_records_actual_reported_usage_and_only_safe_decision_metadata(real_wire):
    client, wire, tools = real_wire
    profile = send(client, "POST", PROFILE, {"modelId": "deepseek-flash", "purpose": "QUERY_LOOP"})
    request = body(
        modelCallAuditEnabled=True,
        deploymentFingerprint=profile.json()["deploymentFingerprint"],
    )
    assert send(client, "POST", PATH, request).status_code == 202
    response = terminal(client, request["turnId"])
    result = response.json()
    records = result["modelCallRecords"]
    assert result["status"] == "SUCCEEDED" and len(records) == len(wire) == 3
    assert len(tools) == 1 and "private-model-marker" not in response.text
    for n, record in enumerate(records, start=1):
        assert record.pop("callNo") == n and record.pop("latencyMs") >= 0
        assert 0 <= record.pop("startedOffsetMs") <= 120_000
        assert record.pop("modelId") == request["modelId"]
        assert record.pop("promptVersion") == result["steps"][0]["promptVersion"]
        assert record.pop("finishReason") == "stop"
    assert records == [
        {"invalidOutput": True, "inputTokens": 27, "outputTokens": 9},
        {
            "invalidOutput": False, "inputTokens": 31, "outputTokens": 11,
            "decisionKind": "TOOL", "stepNo": 1,
        },
        {"invalidOutput": False, "decisionKind": "FINAL"},
    ]


@pytest.mark.parametrize(
    ("real_wire", "expected_tool_calls"),
    [("provider_limit", 0), ("tool_limit", 1)],
    indirect=["real_wire"],
)
def test_rate_limit_stops_next_model_and_tool_attempt(real_wire, expected_tool_calls):
    client, wire, tools = real_wire
    profile = send(client, "POST", PROFILE, {"modelId": "deepseek-flash", "purpose": "QUERY_LOOP"})
    turn = body(
        modelCallAuditEnabled=True,
        deploymentFingerprint=profile.json()["deploymentFingerprint"],
    )
    assert send(client, "POST", PATH, turn).status_code == 202
    response = terminal(client, turn["turnId"])
    result = response.json()
    assert result["status"] == "FAILED" and result["failureCode"] == "RATE_LIMITED"
    assert result["modelCalls"] == len(wire) == len(result["modelCallRecords"]) == 1
    assert len(tools) == len(result["steps"]) == expected_tool_calls
    record = result["modelCallRecords"][0]
    assert record["invalidOutput"] is False
    if expected_tool_calls:
        assert record["stepNo"] == 1
        assert result["steps"][0]["status"] == "TOOL_ERROR"
    else:
        assert "decisionKind" not in record
        assert "inputTokens" not in record and "finishReason" not in record
        assert "private-provider-marker" not in response.text


@pytest.mark.parametrize("real_wire", ["local_rate_limit"], indirect=True)
def test_local_gateway_limit_does_not_create_a_physical_attempt_record(real_wire):
    client, wire, tools = real_wire
    profile = send(client, "POST", PROFILE, {"modelId": "deepseek-flash", "purpose": "QUERY_LOOP"})
    turn = body(
        modelCallAuditEnabled=True,
        deploymentFingerprint=profile.json()["deploymentFingerprint"],
    )
    assert send(client, "POST", PATH, turn).status_code == 202
    result = terminal(client, turn["turnId"]).json()
    assert result["failureCode"] == "RATE_LIMITED" and "modelCallRecords" not in result
    assert not wire and not tools


def test_role_catalog_deployment_and_signature_fail_before_egress(real_wire):
    client, wire, tools = real_wire
    request = body()
    assert client.post(PATH, json=request).status_code == 401
    assert send(client, "POST", PATH, request, caller="agent-runtime").status_code == 403
    assert (
        send(client, "GET", PATH + "/" + request["turnId"], caller="agent-runtime").status_code
        == 403
    )
    assert send(client, "POST", PATH, {**request, "roles": ["ROLE-002"]}).status_code == 422
    assert (
        send(client, "POST", PATH, {**request, "roles": ["ROLE-003", "ROLE-004"]}).status_code
        == 422
    )
    assert send(client, "POST", PATH, {**request, "catalogDigest": "0" * 64}).status_code == 409
    assert send(client, "POST", PATH, {**request, "catalogVersion": "old"}).status_code == 409
    assert (
        send(client, "POST", PATH, {**request, "deploymentFingerprint": "0" * 64}).status_code
        == 409
    )
    assert send(client, "POST", PATH, {**request, "tenant": "forged"}).status_code == 422
    assert send(client, "GET", PATH + "/" + request["turnId"]).status_code == 404
    assert (
        client.post(
            "/internal/runtime/staff-assistant/finance-intent", json={"question": "hello"}
        ).status_code
        == 404
    )
    assert wire == [] and tools == []


@pytest.mark.parametrize("audit_enabled", [False, True])
def test_signed_demo_projects_only_admitted_history_and_returns_typed_progress(
    real_wire, audit_enabled
):
    client, wire, tools = real_wire
    profile = send(client, "POST", PROFILE, {"modelId": "deepseek-flash", "purpose": "QUERY_LOOP"})
    source = {"period": "2026-03", "feeType": "PROPERTY_FEE", "billNos": ["M01"]}
    request = body(
        clarifyEnabled=True,
        **({"modelCallAuditEnabled": True} if audit_enabled else {}),
        question="帮我查未缴物业费",
        deploymentFingerprint=profile.json()["deploymentFingerprint"],
        conversationContext={"recentTurns": [source]},
    )
    for invalid in (
        source | {"rawQuestion": "synthetic-private-marker"},
        source | {"billNos": ["private-unit-marker"]},
    ):
        bad = request | {"conversationContext": {"recentTurns": [invalid]}}
        assert send(client, "POST", PATH, bad).status_code == 422
    assert not wire and not tools
    assert send(client, "POST", PATH, request).status_code == 202
    progress = terminal(client, request["turnId"]).json()
    fields = {"turnId", "status", "steps", "modelCalls", "clarification"}
    if audit_enabled:
        fields.add("modelCallRecords")
        [record] = progress["modelCallRecords"]
        assert record["decisionKind"] == "CLARIFY"
        assert record["promptVersion"] == "staff-query-loop-reason-v2"
        assert "stepNo" not in record and not record["invalidOutput"]
    assert set(progress) == fields
    assert progress["status"] == "CLARIFY" and progress["steps"] == []
    assert progress["clarification"] == {
        "field": "period",
        "question": "要查哪个月的未缴物业费？",
        "options": ["2026-03"],
        "allowFreeText": True,
    }
    assert len(wire) == 1 and not tools
    user = json.loads(wire[0]["messages"][1]["content"])
    assert user["conversationContext"] == {"recentTurns": [source]}
    assert user["clarifyEnabled"] and "M01" not in wire[0]["messages"][0]["content"]
    for private in [
        "marker",
        *(request[key] for key in ("tenantId", "communityId", "actorId", "turnId")),
    ]:
        assert private not in json.dumps(wire)


@pytest.mark.asyncio
async def test_concurrent_progress_isolated_duplicate_busy_registry_and_shutdown(monkeypatch):
    import runtime.staff_query_loop as mod
    from agents.staffassistant.queryloop.contracts import Observation, TraceStep

    begin = asyncio.Event()
    finish = asyncio.Event()
    calls = []

    async def graph(run):
        calls.append(run.request.turnId)
        run.model_calls = 1
        run.observations.append(
            Observation(
                step=TraceStep(
                    stepNo=1,
                    toolId="fin.collection.tasks",
                    status="OK",
                    durationMs=1,
                    argsDigest="0" * 64,
                ),
                rows=0,
                payload='{"total":0}',
            )
        )
        begin.set()
        await finish.wait()
        run.finish("本轮已结束。")

    catalog = ToolCatalog.load()
    registry = LoopRegistry(catalog, graph, lambda r: "a" * 64)
    one = TurnInput.model_validate(body())
    two = TurnInput.model_validate(body(role="ROLE-001"))
    try:
        registry.submit(one)
        await asyncio.wait_for(begin.wait(), 2)
        assert (
            registry.progress(one.turnId).status == "RUNNING"
            and len(registry.progress(one.turnId).steps) == 1
        )
        registry.submit(one)
        monkeypatch.setattr(mod, "_MAX_ACTIVE", 1)
        with pytest.raises(LoopUnavailable) as busy:
            registry.submit(two)
        assert busy.value.status == 429 and calls == [one.turnId]
        monkeypatch.setattr(mod, "_MAX_ACTIVE", 2)
        registry.submit(two)
        assert (
            registry.progress(two.turnId).steps == ()
            and registry.progress(two.turnId).modelCalls == 0
        )
        tasks = [e.task for e in registry.entries.values()]
        monkeypatch.setattr(mod, "_RETENTION_SECONDS", 0.01)
        finish.set()
        await asyncio.gather(*tasks)
        assert set(calls) == {one.turnId, two.turnId} and all(
            e.active is None for e in registry.entries.values()
        )
        await asyncio.sleep(0.025)
        assert not registry.entries
    finally:
        await registry.close()


def test_catalog_rejects_schema_drift_or_unsupported_constraints():
    path = Path(__file__).resolve().parents[2] / "config" / "staff_tool_catalog.json"
    raw = path.read_bytes()
    catalog = ToolCatalog.from_json(raw)
    assert (
        ToolCatalog.from_json(
            b"\xef\xbb\xbf" + raw.replace(b"\r\n", b"\n").replace(b"\n", b"\r\n")
        ).fingerprint
        == catalog.fingerprint
    )
    for variant in ["duplicateID", "scope", "unknownKeyword", "write", "invalidPattern"]:
        data = json.loads(raw)
        t = data["tools"][0]
        if variant == "duplicateID":
            t["toolId"] = data["tools"][1]["toolId"]
        elif variant == "scope":
            t["parameters"]["properties"]["tenant_id"] = {"type": "string"}
        elif variant == "unknownKeyword":
            t["parameters"]["properties"]["period"]["unknown"] = True
        elif variant == "invalidPattern":
            t["parameters"]["properties"]["period"]["pattern"] = "("
        else:
            t["toolId"] = "fin.write"
        with pytest.raises(ValueError):
            ToolCatalog.from_json(json.dumps(data))


@pytest.mark.asyncio
async def test_background_timeout_is_a_terminal_readable_failure_and_idempotent(monkeypatch):
    import runtime.staff_query_loop as mod

    calls = []

    async def graph(run):
        calls.append(run.request.turnId)
        await asyncio.Event().wait()

    monkeypatch.setattr(mod, "_EXECUTION_SECONDS", 0.01)
    registry = LoopRegistry(ToolCatalog.load(), graph, lambda _: "a" * 64)
    req = TurnInput.model_validate(body())
    try:
        registry.submit(req)
        await asyncio.wait_for(registry.entries[req.turnId].task, 1)
        out = registry.progress(req.turnId)
        assert out.status == "FAILED" and out.failureCode == "TURN_TIMEOUT"
        registry.submit(req)
        assert calls == [req.turnId]
    finally:
        await registry.close()


def test_bad_catalog_refuses_new_turns_without_taking_down_runtime(monkeypatch, tmp_path):
    sample = body()
    path = tmp_path / "invalid.json"
    path.write_text('{"tools":[]}', encoding="utf8")
    monkeypatch.setenv("P017_STAFF_TOOL_CATALOG_PATH", str(path))
    monkeypatch.setenv("SERVICE_AUTH_KEY_ACTIVE", SECRET)
    monkeypatch.setenv("AGENT_RUNTIME_DATABASE_URL", "")
    monkeypatch.setenv("P017_UNIFIED_GATEWAY_ENABLED", "true")
    with TestClient(create_app()) as client:
        assert client.get("/livez").status_code == 200
        refused = send(client, "POST", PATH, sample)
        assert refused.status_code == 503 and refused.json() == {"code": "QUERY_LOOP_UNAVAILABLE"}
