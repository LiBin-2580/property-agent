"""serviceAuth 契约测试（TEST-CON-004，ADR-013 验证条件 1）。

覆盖：合法签名 200；过期时间戳、重复 Nonce、错误密钥、篡改 Body、篡改 PATH、
缺头 → 401 UNAUTHENTICATED；每次失败写安全审计；双密钥轮换宽限期语义。
"""

import logging

import pytest
from fastapi.testclient import TestClient

from main import SERVICE_ID, create_app
from service_auth.nonce_store import NonceStore
from service_auth.signing import sign_headers
from service_auth.verifier import ServiceAuthVerifier

ACTIVE_SECRET = "active-secret-2026"
PREVIOUS_SECRET = "previous-secret-2026"
INTERNAL_PATH = "/internal/healthz"


@pytest.fixture()
def client() -> TestClient:
    store = NonceStore()
    verifier = ServiceAuthVerifier(
        active_secret=ACTIVE_SECRET,
        previous_secret=PREVIOUS_SECRET,
        nonce_store=store,
    )
    return TestClient(create_app(auth_verifier=verifier))


def _valid_headers(**overrides: str) -> dict[str, str]:
    headers = sign_headers("GET", INTERNAL_PATH, b"", SERVICE_ID, ACTIVE_SECRET)
    headers.update(overrides)
    return headers


def test_valid_signature_returns_200(client: TestClient) -> None:
    resp = client.get(INTERNAL_PATH, headers=_valid_headers())
    assert resp.status_code == 200
    assert resp.json()["service"] == SERVICE_ID


def test_missing_headers_returns_401(client: TestClient) -> None:
    resp = client.get(INTERNAL_PATH)
    assert resp.status_code == 401
    assert resp.json()["detail"]["code"] == "UNAUTHENTICATED"


def test_expired_timestamp_returns_401(client: TestClient) -> None:
    old = sign_headers(
        "GET", INTERNAL_PATH, b"", SERVICE_ID, ACTIVE_SECRET, timestamp=1_600_000_000
    )
    resp = client.get(INTERNAL_PATH, headers=old)
    assert resp.status_code == 401
    assert resp.json()["detail"]["code"] == "UNAUTHENTICATED"


def test_future_timestamp_returns_401(client: TestClient) -> None:
    future = sign_headers(
        "GET",
        INTERNAL_PATH,
        b"",
        SERVICE_ID,
        ACTIVE_SECRET,
        timestamp=4_000_000_000,
    )
    resp = client.get(INTERNAL_PATH, headers=future)
    assert resp.status_code == 401


def test_duplicate_nonce_returns_401(client: TestClient) -> None:
    fixed_nonce = "11111111-2222-3333-4444-555555555555"
    first = sign_headers("GET", INTERNAL_PATH, b"", SERVICE_ID, ACTIVE_SECRET, nonce=fixed_nonce)
    assert client.get(INTERNAL_PATH, headers=first).status_code == 200
    repeat = sign_headers("GET", INTERNAL_PATH, b"", SERVICE_ID, ACTIVE_SECRET, nonce=fixed_nonce)
    resp = client.get(INTERNAL_PATH, headers=repeat)
    assert resp.status_code == 401
    assert resp.json()["detail"]["code"] == "UNAUTHENTICATED"


def test_wrong_secret_returns_401(client: TestClient) -> None:
    headers = sign_headers("GET", INTERNAL_PATH, b"", SERVICE_ID, "wrong-secret")
    resp = client.get(INTERNAL_PATH, headers=headers)
    assert resp.status_code == 401


def test_tampered_body_returns_401(client: TestClient) -> None:
    headers = sign_headers("GET", INTERNAL_PATH, b"original", SERVICE_ID, ACTIVE_SECRET)
    resp = client.request("GET", INTERNAL_PATH, content=b"tampered", headers=headers)
    assert resp.status_code == 401


def test_tampered_path_returns_401(client: TestClient) -> None:
    headers = sign_headers("GET", "/internal/other", b"", SERVICE_ID, ACTIVE_SECRET)
    resp = client.get(INTERNAL_PATH, headers=headers)
    assert resp.status_code == 401


def test_previous_secret_accepted_within_grace_period(client: TestClient) -> None:
    headers = sign_headers("GET", INTERNAL_PATH, b"", SERVICE_ID, PREVIOUS_SECRET)
    resp = client.get(INTERNAL_PATH, headers=headers)
    assert resp.status_code == 200


def test_unprotected_healthz_needs_no_auth(client: TestClient) -> None:
    resp = client.get("/healthz")
    assert resp.status_code == 503  # unauthenticated readiness, no initialized storage


def test_failures_write_security_audit_log(
    client: TestClient, caplog: pytest.LogCaptureFixture
) -> None:
    with caplog.at_level(logging.WARNING, logger="security.audit"):
        client.get(INTERNAL_PATH)
        client.get(INTERNAL_PATH, headers=_valid_headers(Authorization="forged"))
    messages = [r.getMessage() for r in caplog.records]
    assert any("service_auth_rejected" in m and "missing" not in m for m in messages)
    assert len([m for m in messages if "service_auth_rejected" in m]) >= 1
    for m in messages:
        assert ACTIVE_SECRET not in m and "active-secret" not in m
