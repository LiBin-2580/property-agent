"""Exercise HMAC authentication on all four production Runtime endpoints."""

from __future__ import annotations

import json
from copy import deepcopy
from unittest.mock import MagicMock

import pytest
from fastapi.testclient import TestClient

from checkpoints.saver import CheckpointManager
from main import create_app
from runtime.service import RuntimeService
from service_auth.signing import sign_headers
from service_auth.verifier import ServiceAuthVerifier

SECRET = "runtime-auth-test-secret"
RUN_ID = "00000000-0000-4000-8000-000000000001"
NEW_RUN_ID = "00000000-0000-4000-8000-000000000002"
BASE_PATH = "/internal/runtime/runs"
CREATE_BODY = {
    "agentRunId": NEW_RUN_ID, "agentType": "CUSTOMER_SERVICE",
    "tenantId": "00000000-0000-4000-8000-000000000003",
    "communityId": "00000000-0000-4000-8000-000000000004",
    "payloadVersion": "agent-run-v1", "payload": {"content": "物业费如何缴纳？"},
}
RESUME_BODY = {
    "approvedRequestId": "00000000-0000-4000-8000-000000000005",
    "actionType": "WORK_ORDER_ASSIGNMENT",
    "targetId": "00000000-0000-4000-8000-000000000006", "targetVersion": "1",
}
ENDPOINTS = [
    ("POST", BASE_PATH, CREATE_BODY, 202),
    ("GET", BASE_PATH, None, 200),
    ("GET", f"{BASE_PATH}/{RUN_ID}", None, 200),
    ("POST", f"{BASE_PATH}/{RUN_ID}/resume", RESUME_BODY, 409),
]


@pytest.fixture()
def runtime_client() -> tuple[TestClient, MagicMock, RuntimeService]:
    manager = MagicMock(spec=CheckpointManager)
    manager.is_ready.return_value = True
    manager.list_run_metadata.return_value = [{
        "agent_run_id": RUN_ID, "thread_id": RUN_ID, "agent_type": "WORK_ORDER",
        "tenant_id": CREATE_BODY["tenantId"], "community_id": CREATE_BODY["communityId"],
        "status": "WAITING_APPROVAL", "payload_hash": "fixture-hash",
        "created_at": "2026-11-05T00:00:00+00:00",
        "updated_at": "2026-11-05T00:00:00+00:00",
    }]
    manager.load_run_metadata.return_value = None
    service = RuntimeService(manager)
    app = create_app(auth_verifier=ServiceAuthVerifier(active_secret=SECRET))
    app.state.checkpoint_manager = manager
    app.state.runtime_service = service
    manager.reset_mock()
    return TestClient(app), manager, service


def _body_bytes(body: dict | None) -> bytes:
    return b"" if body is None else json.dumps(body, ensure_ascii=False).encode("utf-8")


def _headers(method: str, path: str, body: bytes, secret: str = SECRET) -> dict[str, str]:
    headers = sign_headers(method, path, body, "java-api", secret)
    headers.update({"X-Agent-Run-Id": NEW_RUN_ID, "Idempotency-Key": NEW_RUN_ID})
    headers["Content-Type"] = "application/json"
    return headers


@pytest.mark.parametrize("method,path,body,expected", ENDPOINTS)
@pytest.mark.parametrize("authentication", ["missing", "invalid"])
def test_every_runtime_endpoint_rejects_unauthenticated_requests_before_storage(
    runtime_client, method, path, body, expected, authentication,
) -> None:
    client, manager, service = runtime_client
    raw = _body_bytes(body)
    headers = _headers(method, path, raw, "wrong-secret") if authentication == "invalid" else {}

    response = client.request(method, path, content=raw, headers=headers)

    assert response.status_code == 401
    assert response.json()["detail"]["code"] == "UNAUTHENTICATED"
    assert SECRET not in response.text
    manager.is_ready.assert_not_called()
    manager.load_run_metadata.assert_not_called()
    manager.save_run_metadata.assert_not_called()
    assert set(service._runs) == {RUN_ID}
    assert service._tasks == {}


@pytest.mark.parametrize("method,path,body,expected", ENDPOINTS)
def test_signed_runtime_requests_reach_existing_business_behavior(
    runtime_client, method, path, body, expected,
) -> None:
    client, manager, service = runtime_client
    raw = _body_bytes(body)

    response = client.request(method, path, content=raw, headers=_headers(method, path, raw))

    assert response.status_code == expected
    manager.is_ready.assert_called_once_with()
    if path == BASE_PATH and method == "POST":
        assert response.json()["agentRunId"] == NEW_RUN_ID
        assert response.json()["status"] == "QUEUED"
        manager.save_run_metadata.assert_called_once()
    else:
        manager.save_run_metadata.assert_not_called()
    if path.endswith("/resume"):
        assert response.json()["code"] == "STATE_CONFLICT"
        assert service._runs[RUN_ID].status.value == "WAITING_APPROVAL"


@pytest.mark.parametrize("method,path,body,expected", ENDPOINTS)
def test_nonce_replay_is_rejected_without_duplicate_writes(
    runtime_client, method, path, body, expected,
) -> None:
    client, manager, _ = runtime_client
    raw = _body_bytes(body)
    headers = _headers(method, path, raw)
    assert client.request(method, path, content=raw, headers=headers).status_code == expected
    writes = manager.save_run_metadata.call_count

    replay = client.request(method, path, content=raw, headers=headers)

    assert replay.status_code == 401
    assert replay.json()["detail"]["code"] == "UNAUTHENTICATED"
    assert manager.save_run_metadata.call_count == writes


@pytest.mark.parametrize("method,path,body,expected", [ENDPOINTS[0], ENDPOINTS[3]])
def test_tampered_json_body_is_rejected_before_business_execution(
    runtime_client, method, path, body, expected,
) -> None:
    client, manager, _ = runtime_client
    raw = _body_bytes(body)
    tampered = deepcopy(body)
    tampered["payloadVersion" if path == BASE_PATH else "targetVersion"] = "tampered"

    response = client.request(
        method, path, content=_body_bytes(tampered), headers=_headers(method, path, raw),
    )

    assert response.status_code == 401
    manager.save_run_metadata.assert_not_called()
    manager.is_ready.assert_not_called()


def test_runtime_and_internal_health_share_the_nonce_replay_store(runtime_client) -> None:
    client, manager, _ = runtime_client
    headers = sign_headers("GET", "/internal/healthz", b"", "java-api", SECRET)
    assert client.get("/internal/healthz", headers=headers).status_code == 200
    reused_nonce = sign_headers(
        "GET", BASE_PATH, b"", "java-api", SECRET, nonce=headers["X-Nonce"],
    )
    assert client.get(BASE_PATH, headers=reused_nonce).status_code == 401
    manager.is_ready.assert_not_called()


def test_public_health_stays_public_and_authenticated_readiness_stays_503(runtime_client) -> None:
    client, manager, _ = runtime_client
    manager.is_ready.return_value = False
    assert client.get("/livez").status_code == 200
    assert client.get("/healthz").status_code == 503
    assert client.get(BASE_PATH).status_code == 401
    response = client.get(BASE_PATH, headers=_headers("GET", BASE_PATH, b""))
    assert response.status_code == 503
    manager.save_run_metadata.assert_not_called()
