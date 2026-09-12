"""健康检查端点测试。"""

from unittest.mock import Mock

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
