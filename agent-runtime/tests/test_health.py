"""健康检查端点测试。"""

from unittest.mock import Mock

import pytest
from fastapi.testclient import TestClient

from main import APP_VERSION, SERVICE_ID, create_app


def test_healthz_returns_service_info() -> None:
    app = create_app()
    app.state.checkpoint_manager = Mock(is_ready=Mock(return_value=True))
    client = TestClient(app)
    resp = client.get("/healthz")
    assert resp.status_code == 200
    body = resp.json()
    assert body["service"] == SERVICE_ID
    assert body["version"] == APP_VERSION
    assert body["status"] == "ok"


def test_runtime_liveness_does_not_require_model_key(monkeypatch: pytest.MonkeyPatch) -> None:
    for setting in (
        "DEEPSEEK_API_KEY", "MODEL_GATEWAY_API_KEY", "MODEL_GATEWAY_BASE_URL",
        "MODEL_GATEWAY_MODEL", "AGENT_RUNTIME_DATABASE_URL",
    ):
        monkeypatch.delenv(setting, raising=False)

    with TestClient(create_app()) as client:
        response = client.get("/livez")

    assert response.status_code == 200
    assert response.json()["status"] == "ok"
