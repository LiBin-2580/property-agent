"""健康检查端点测试。"""

from fastapi.testclient import TestClient

from main import APP_VERSION, SERVICE_ID, create_app


def test_healthz_returns_service_info() -> None:
    client = TestClient(create_app())
    resp = client.get("/healthz")
    assert resp.status_code == 200
    body = resp.json()
    assert body["service"] == SERVICE_ID
    assert body["version"] == APP_VERSION
    assert body["status"] == "ok"
