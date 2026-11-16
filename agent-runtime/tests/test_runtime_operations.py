"""Runtime operations snapshot contract and authenticated scope."""

from __future__ import annotations

import json
from datetime import UTC, date, datetime
from unittest.mock import MagicMock

import psycopg
import pytest
from fastapi.testclient import TestClient

from checkpoints.operations import RuntimeOperationsCounts
from checkpoints.saver import CheckpointManager
from main import create_app
from runtime.models import AgentRunState
from runtime.service import RuntimeService
from service_auth.signing import sign_headers
from service_auth.verifier import ServiceAuthVerifier

PATH = "/internal/runtime/ops/snapshot"
SECRET = "runtime-operations-test"
REQUEST = {
    "tenantId": "00000000-0000-4000-8000-000000000003",
    "communityId": "00000000-0000-4000-8000-000000000004",
    "agentTypes": ["COLLECTION", "CUSTOMER_SERVICE"],
    "failureWindowMinutes": 15,
    "runningAgeSeconds": 60,
}


@pytest.fixture()
def operations_client() -> tuple[TestClient, MagicMock]:
    manager = MagicMock(spec=CheckpointManager)
    manager.list_run_metadata.return_value = []
    manager.is_ready.return_value = True
    manager.read_operations_counts.return_value = RuntimeOperationsCounts(
        observed_at=datetime(2026, 11, 15, 16, 30, tzinfo=UTC),
        today=date(2026, 11, 16),
        daily_counts=[0, 1, 0, 0, 0, 2, 3],
        queued=2,
        running=1,
        waiting_approval=1,
        waiting_human=3,
        recent_failures=2,
        long_running=1,
        invalid_records=0,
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


def test_operations_response_only_exposes_aggregate_fields(operations_client) -> None:
    client, manager = operations_client
    raw = _encode(REQUEST)
    response = client.post(PATH, content=raw, headers=_headers(raw))
    assert response.status_code == 200
    assert response.json() == {
        "observedAt": "2026-11-15T16:30:00Z",
        "agentTypes": ["COLLECTION", "CUSTOMER_SERVICE"],
        "activeRuns": {"queued": 2, "running": 1, "waitingApproval": 1, "waitingHuman": 3},
        "dailyRuns": [
            {"date": "2026-11-10", "count": 0},
            {"date": "2026-11-11", "count": 1},
            {"date": "2026-11-12", "count": 0},
            {"date": "2026-11-13", "count": 0},
            {"date": "2026-11-14", "count": 0},
            {"date": "2026-11-15", "count": 2},
            {"date": "2026-11-16", "count": 3},
        ],
        "recentFailures": 2,
        "longRunning": 1,
    }
    manager.read_operations_counts.assert_called_once_with(
        tenant_id=REQUEST["tenantId"],
        community_id=REQUEST["communityId"],
        agent_types=REQUEST["agentTypes"],
        known_states=[status.value for status in AgentRunState],
        failure_window_minutes=15,
        running_age_seconds=60,
    )
    manager.list_run_metadata.assert_not_called()
    manager.save_run_metadata.assert_not_called()


def test_unauthenticated_wrong_caller_and_tampered_scope_never_read_storage(
    operations_client,
) -> None:
    client, manager = operations_client
    raw = _encode(REQUEST)
    replacement = _encode({**REQUEST, "communityId": REQUEST["tenantId"]})

    assert client.post(PATH, content=raw).status_code == 401
    assert client.post(
        PATH, content=raw, headers=_headers(raw, service="agent-runtime")
    ).status_code == 403
    assert client.post(PATH, content=replacement, headers=_headers(raw)).status_code == 401
    manager.is_ready.assert_not_called()
    manager.read_operations_counts.assert_not_called()


@pytest.mark.parametrize(
    "invalid",
    [
        {"tenantId": "not-an-id"},
        {"agentTypes": []},
        {"agentTypes": ["COLLECTION", "COLLECTION"]},
        {"agentTypes": ["ORCHESTRATOR"]},
        {"failureWindowMinutes": 0},
        {"failureWindowMinutes": "15"},
        {"runningAgeSeconds": 86401},
        {"unknown": True},
    ],
)
def test_invalid_operations_scope_never_read_storage(operations_client, invalid) -> None:
    client, manager = operations_client
    raw = _encode({**REQUEST, **invalid})
    assert client.post(PATH, content=raw, headers=_headers(raw)).status_code == 422
    manager.is_ready.assert_not_called()
    manager.read_operations_counts.assert_not_called()


@pytest.mark.parametrize(
    "failure", [psycopg.OperationalError("private-db-detail"), ValueError("bad-metadata")]
)
def test_storage_failure_never_fabricates_counts(operations_client, failure) -> None:
    client, manager = operations_client
    manager.read_operations_counts.side_effect = failure
    raw = _encode(REQUEST)
    response = client.post(PATH, content=raw, headers=_headers(raw))
    assert response.status_code == 503
    assert response.json()["code"] == "CHECKPOINT_UNAVAILABLE"
    assert "activeRuns" not in response.json()
    assert str(failure) not in response.text


def test_unavailable_checkpoint_and_replayed_request(operations_client) -> None:
    client, manager = operations_client
    manager.is_ready.return_value = False
    raw = _encode(REQUEST)
    headers = _headers(raw)
    assert client.post(PATH, content=raw, headers=headers).status_code == 503
    assert client.post(PATH, content=raw, headers=headers).status_code == 401
    manager.read_operations_counts.assert_not_called()
