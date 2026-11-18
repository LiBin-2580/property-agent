"""Authenticated and scope-bound Run status response."""

from __future__ import annotations

import json
from datetime import UTC, datetime, timedelta
from unittest.mock import MagicMock

import psycopg
import pytest
from fastapi.testclient import TestClient

from checkpoints.operations import RuntimeRunStatusRow
from checkpoints.saver import CheckpointManager
from main import create_app
from runtime.service import RuntimeService
from service_auth.signing import sign_headers
from service_auth.verifier import ServiceAuthVerifier

PATH = "/internal/runtime/ops/run-status"
SECRET = "runtime-run-status-test"
REQUEST = {
    "runId": "00000000-0000-4000-8000-000000000002",
    "tenantId": "00000000-0000-4000-8000-000000000003",
    "communityId": "00000000-0000-4000-8000-000000000004",
    "agentType": "ORCHESTRATOR",
}
CREATED_AT = datetime(2026, 11, 16, 2, tzinfo=UTC)


@pytest.fixture()
def status_client() -> tuple[TestClient, MagicMock]:
    manager = MagicMock(spec=CheckpointManager)
    manager.list_run_metadata.return_value = []
    manager.is_ready.return_value = True
    manager.read_run_status.return_value = RuntimeRunStatusRow(
        status="RUNNING",
        created_at=CREATED_AT,
        updated_at=CREATED_AT + timedelta(minutes=1),
        observed_at=CREATED_AT + timedelta(minutes=2),
    )
    app = create_app(auth_verifier=ServiceAuthVerifier(active_secret=SECRET))
    app.state.checkpoint_manager = manager
    app.state.runtime_service = RuntimeService(manager)
    manager.reset_mock()
    return TestClient(app), manager


def _encode(body: dict[str, object]) -> bytes:
    return json.dumps(body).encode("utf-8")


def _headers(raw: bytes, *, service: str = "java-api") -> dict[str, str]:
    return {
        **sign_headers("POST", PATH, raw, service, SECRET),
        "Content-Type": "application/json",
    }


def test_run_status_only_exposes_status_and_timestamps(status_client) -> None:
    client, manager = status_client
    raw = _encode(REQUEST)
    response = client.post(PATH, content=raw, headers=_headers(raw))
    assert response.status_code == 200
    assert response.json() == {
        "status": "RUNNING",
        "createdAt": "2026-11-16T02:00:00Z",
        "updatedAt": "2026-11-16T02:01:00Z",
        "observedAt": "2026-11-16T02:02:00Z",
    }
    manager.read_run_status.assert_called_once_with(
        run_id=REQUEST["runId"],
        tenant_id=REQUEST["tenantId"],
        community_id=REQUEST["communityId"],
        agent_type=REQUEST["agentType"],
    )
    manager.load_run_metadata.assert_not_called()
    manager.list_run_metadata.assert_not_called()
    manager.save_run_metadata.assert_not_called()


def test_bad_signature_wrong_service_and_tampered_scope_cannot_read_storage(
    status_client,
) -> None:
    client, manager = status_client
    raw = _encode(REQUEST)
    replacement = _encode({**REQUEST, "communityId": REQUEST["tenantId"]})

    assert client.post(PATH, content=raw).status_code == 401
    assert client.post(
        PATH, content=raw, headers=_headers(raw, service="agent-runtime")
    ).status_code == 403
    assert client.post(PATH, content=replacement, headers=_headers(raw)).status_code == 401
    manager.is_ready.assert_not_called()
    manager.read_run_status.assert_not_called()


@pytest.mark.parametrize(
    "invalid",
    [
        {"runId": "not-an-id"},
        {"tenantId": None},
        {"communityId": "not-an-id"},
        {"agentType": "UNKNOWN"},
        {"includeLogs": True},
    ],
)
def test_bad_signed_request_is_rejected_before_storage(status_client, invalid) -> None:
    client, manager = status_client
    raw = _encode({**REQUEST, **invalid})
    assert client.post(PATH, content=raw, headers=_headers(raw)).status_code == 422
    manager.is_ready.assert_not_called()
    manager.read_run_status.assert_not_called()


def test_missing_or_out_of_scope_run_returns_uniform_not_found(status_client) -> None:
    client, manager = status_client
    manager.read_run_status.return_value = None
    raw = _encode(REQUEST)
    different_scope = _encode({**REQUEST, "agentType": "COLLECTION"})
    absent = client.post(PATH, content=raw, headers=_headers(raw))
    forbidden = client.post(PATH, content=different_scope, headers=_headers(different_scope))
    assert absent.status_code == forbidden.status_code == 404
    assert absent.json() == forbidden.json()
    assert absent.json()["code"] == "RUNTIME_RUN_NOT_FOUND"
    assert REQUEST["runId"] not in absent.text


@pytest.mark.parametrize(
    "failure",
    [psycopg.OperationalError("private connection details"), ValueError("private metadata")],
)
def test_storage_failure_is_sanitized_unavailable(status_client, failure) -> None:
    client, manager = status_client
    manager.read_run_status.side_effect = failure
    raw = _encode(REQUEST)
    response = client.post(PATH, content=raw, headers=_headers(raw))
    assert response.status_code == 503
    assert response.json()["code"] == "CHECKPOINT_UNAVAILABLE"
    assert str(failure) not in response.text
    assert "observedAt" not in response.json()


@pytest.mark.parametrize(
    ("state", "created_at"),
    [("PRIVATE_UNKNOWN", CREATED_AT), ("RUNNING", None), ("RUNNING", datetime(2026, 11, 16))],
)
def test_invalid_run_metadata_is_unavailable(status_client, state, created_at) -> None:
    client, manager = status_client
    manager.read_run_status.return_value = RuntimeRunStatusRow(
        status=state, created_at=created_at, updated_at=CREATED_AT, observed_at=CREATED_AT
    )
    raw = _encode(REQUEST)
    response = client.post(PATH, content=raw, headers=_headers(raw))
    assert response.status_code == 503
    assert response.json()["code"] == "CHECKPOINT_UNAVAILABLE"


def test_unready_storage_and_signature_replay_cannot_read_checkpoint(status_client) -> None:
    client, manager = status_client
    manager.is_ready.return_value = False
    raw = _encode(REQUEST)
    headers = _headers(raw)
    assert client.post(PATH, content=raw, headers=headers).status_code == 503
    assert client.post(PATH, content=raw, headers=headers).status_code == 401
    manager.read_run_status.assert_not_called()
