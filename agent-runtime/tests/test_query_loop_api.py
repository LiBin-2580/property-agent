"""Signed background execution, real gateway wire and increments from the running graph."""

import asyncio
import json
import time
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


def send(client, method, path, body=None, caller="java-api"):
    raw = b"" if body is None else json.dumps(body, ensure_ascii=False).encode()
    headers = sign_headers(method, path, raw, caller, SECRET)
    return client.request(
        method, path, content=raw, headers={**headers, "Content-Type": "application/json"}
    )


@pytest.fixture()
def real_wire(monkeypatch):
    for key in (
        "HTTPS_PROXY",
        "https_proxy",
        "P017_MODEL_CATALOG_PATH",
        "P017_STAFF_TOOL_CATALOG_PATH",
    ):
        monkeypatch.delenv(key, raising=False)
    monkeypatch.setenv("SERVICE_AUTH_KEY_ACTIVE", SECRET)
    monkeypatch.setenv("P017_UNIFIED_GATEWAY_ENABLED", "true")
    monkeypatch.setenv("DEEPSEEK_API_KEY", "fixture-only")
    monkeypatch.setenv("MODEL_GATEWAY_BASE_URL", "https://api.deepseek.com")
    monkeypatch.setenv("JAVA_TOOL_API_BASE_URL", "http://isolated-java.invalid")
    monkeypatch.setenv("AGENT_RUNTIME_DATABASE_URL", "")
    model_requests = []
    tool_requests = []
    permission_requests = []
    java_verifier = ServiceAuthVerifier(active_secret=SECRET)

    async def provider(self, url, **kwargs):
        raw = kwargs["content"]
        payload = json.loads(raw)
        if url == "https://api.deepseek.com/chat/completions":
            assert payload["model"] == "deepseek-flash" and payload["response_format"] == {
                "type": "json_object"
            }
            assert len(permission_requests) == len(model_requests) + 1
            model_requests.append(payload)
            details = json.loads(payload["messages"][1]["content"])
            if details["completedSteps"] == 0:
                decision = {
                    "action": "TOOL",
                    "tool_id": "fin.bills.unpaid_query",
                    "arguments": {"period": "2026-03"},
                }
            else:
                decision = {"action": "FINAL", "answer": "M01 未收 100 元。"}
            return httpx.Response(
                200,
                json={
                    "choices": [
                        {
                            "message": {
                                "role": "assistant",
                                "content": json.dumps(decision, ensure_ascii=False),
                            },
                            "finish_reason": "stop",
                        }
                    ]
                },
            )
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


def terminal(client, key):
    for _ in range(100):
        reply = send(client, "GET", f"{PATH}/{key}")
        assert reply.status_code == 200, reply.text
        if reply.json()["status"] != "RUNNING":
            return reply
        time.sleep(0.01)
    pytest.fail("Query loop did not reach its terminal state")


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
    assert (
        progress["status"] == "SUCCEEDED"
        and progress["modelCalls"] == 2
        and progress["unpaidResult"]["amount"] == "100.00"
    )
    step = progress["steps"][0]
    assert set(step) == {"stepNo", "toolId", "argsDigest", "status", "durationMs", "promptVersion"}
    assert step["stepNo"] == 1 and step["promptVersion"] == "staff-query-loop-reason-v1"
    assert send(client, "POST", PATH, request).status_code == 202
    assert send(client, "POST", PATH, {**request, "question": "替换输入"}).status_code == 409
    assert len(wire) == 2 and len(tools) == 1
    for key in ("actorId", "tenantId", "turnId", "communityId"):
        assert tools[0][key] == request[key]
        assert request[key] not in json.dumps(wire)
    assert request["question"] in wire[0]["messages"][1]["content"]
    assert "unpaidResult" not in wire[1]["messages"][1]["content"]
    assert "100.00" in wire[1]["messages"][1]["content"]


def test_role_catalog_deployment_and_signature_fail_before_egress(real_wire):
    client, wire, tools = real_wire
    request = body()
    assert client.post(PATH, json=request).status_code == 401
    assert send(client, "POST", PATH, request, caller="agent-runtime").status_code == 403
    assert (
        send(client, "GET", PATH + "/" + request["turnId"], caller="agent-runtime").status_code
        == 403
    )
    assert send(client, "POST", PATH, {**request, "role": "ROLE-002"}).status_code == 403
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
    from pathlib import Path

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
