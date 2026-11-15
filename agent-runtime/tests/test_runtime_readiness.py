from unittest.mock import Mock

from fastapi.testclient import TestClient

from main import create_app
from service_auth.signing import sign_headers
from service_auth.verifier import ServiceAuthVerifier

AUTH_SECRET = "readiness-test-secret"
RUNS_PATH = "/internal/runtime/runs"


def _runtime_headers() -> dict[str, str]:
    return sign_headers("GET", RUNS_PATH, b"", "java-api", AUTH_SECRET)


def test_dead_saver_connection_is_not_hidden_by_successful_storage_probe(monkeypatch):
    import threading

    from checkpoints.config import CheckpointConfig
    from checkpoints.saver import CheckpointManager

    manager = CheckpointManager(CheckpointConfig(
        dsn="postgresql://agent_role:fake@localhost/agent_runtime",
    ))
    saver = Mock()
    saver.conn.closed = False  # libpq hasn't consumed the server termination yet
    saver.lock = threading.Lock()
    saver.conn.cursor.side_effect = ConnectionError("connection was terminated")
    manager._saver = saver
    monkeypatch.setattr(manager, "_verify_storage", lambda: None)
    assert manager.is_ready() is False
    assert not saver.lock.locked()


def test_setup_failure_keeps_readiness_unavailable(monkeypatch):
    from checkpoints.saver import CheckpointManager
    monkeypatch.setenv(
        "AGENT_RUNTIME_DATABASE_URL", "postgresql://agent_role:fake@localhost/agent_runtime"
    )
    def fail_setup(self):
        raise PermissionError("private-database-details")
    monkeypatch.setattr(CheckpointManager, "setup", fail_setup)
    with TestClient(
        create_app(auth_verifier=ServiceAuthVerifier(active_secret=AUTH_SECRET)),
        raise_server_exceptions=False,
    ) as client:
        response = client.get("/healthz")
        assert response.status_code == 503
        assert "private-database-details" not in response.text
        assert client.get(RUNS_PATH, headers=_runtime_headers()).status_code == 503
        assert client.get("/livez").status_code == 200


def test_uninitialized_runtime_is_not_ready_and_rejects_runs():
    app = create_app(auth_verifier=ServiceAuthVerifier(active_secret=AUTH_SECRET))
    client = TestClient(app, raise_server_exceptions=False)
    assert client.get('/healthz').status_code == 503
    assert client.get(RUNS_PATH, headers=_runtime_headers()).status_code == 503


def test_readiness_tracks_dependency_failure_without_disclosing_details():
    app = create_app()
    manager = Mock()
    manager.is_ready.return_value = True
    app.state.checkpoint_manager = manager
    client = TestClient(app)
    assert client.get('/healthz').status_code == 200
    manager.is_ready.return_value = False
    response = client.get('/healthz')
    assert response.status_code == 503
    assert response.json()['status'] == 'unavailable'
    assert client.get('/livez').status_code == 200
