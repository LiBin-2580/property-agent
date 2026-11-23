"""Local model readiness and /readyz contract tests."""

from __future__ import annotations

import json
import re
from pathlib import Path
from unittest.mock import Mock

import pytest
from fastapi.testclient import TestClient

from main import create_app

FINGERPRINT = re.compile(r"^[a-f0-9]{64}$")


@pytest.fixture
def model_env(monkeypatch: pytest.MonkeyPatch) -> pytest.MonkeyPatch:
    monkeypatch.setenv("MODEL_GATEWAY_BASE_URL", "https://api.deepseek.com")
    monkeypatch.setenv("MODEL_GATEWAY_MODEL", "deepseek-flash")
    monkeypatch.setenv("DEEPSEEK_API_KEY", "fixture-key-not-for-output")
    monkeypatch.setenv("SERVICE_AUTH_KEY_ACTIVE", "fixture-service-key")
    monkeypatch.setenv("P017_UNIFIED_GATEWAY_ENABLED", "true")
    monkeypatch.delenv("MODEL_GATEWAY_API_KEY", raising=False)
    monkeypatch.delenv("AGENT_RUNTIME_DATABASE_URL", raising=False)
    monkeypatch.delenv("P017_MODEL_CATALOG_PATH", raising=False)
    return monkeypatch


def checkpoint(ready: bool) -> Mock:
    return Mock(is_ready=Mock(return_value=ready))


def test_readyz_reports_ok_without_contacting_provider(
    model_env: pytest.MonkeyPatch,
) -> None:
    model_env.setattr(
        "model_gateway.client.ModelGatewayClient._post",
        lambda *args, **kwargs: (_ for _ in ()).throw(AssertionError("provider called")),
    )
    with TestClient(create_app()) as client:
        client.app.state.checkpoint_manager = checkpoint(True)
        response = client.get("/readyz")

    assert response.status_code == 200
    body = response.json()
    assert body["status"] == "ok"
    assert body["checkpoint"] == "ok"
    assert body["model"]["configuredModel"] == "deepseek-flash"
    assert body["model"]["catalogMatch"] is True
    assert body["model"]["state"] == "ACTIVE"
    assert body["model"]["supportsTools"] is True
    assert body["model"]["maxOutputTokens"] == 8192
    assert FINGERPRINT.fullmatch(body["model"]["deploymentFingerprint"])
    assert body["model"]["keyConfigured"] is True
    assert body["model"]["gatewayHost"] == "api.deepseek.com"
    assert body["model"]["gatewayEnabled"] is True
    assert body["model"]["failureCode"] is None
    assert "fixture-key-not-for-output" not in response.text


def test_livez_stays_available_when_model_configuration_is_missing(
    model_env: pytest.MonkeyPatch,
) -> None:
    model_env.delenv("MODEL_GATEWAY_BASE_URL")
    with TestClient(create_app()) as client:
        client.app.state.checkpoint_manager = checkpoint(True)
        live = client.get("/livez")
        ready = client.get("/readyz")

    assert live.status_code == 200
    assert ready.status_code == 503
    assert ready.json()["model"]["failureCode"] == "MISSING_BASE_URL"


def test_readyz_degrades_when_api_key_is_missing(model_env: pytest.MonkeyPatch) -> None:
    model_env.delenv("DEEPSEEK_API_KEY")
    with TestClient(create_app()) as client:
        client.app.state.checkpoint_manager = checkpoint(True)
        response = client.get("/readyz")

    assert response.status_code == 503
    body = response.json()
    assert body["status"] == "degraded"
    assert body["model"]["keyConfigured"] is False
    assert body["model"]["failureCode"] == "MISSING_API_KEY"


def test_readyz_degrades_when_deployment_identity_is_not_configured(
    model_env: pytest.MonkeyPatch,
) -> None:
    model_env.setenv("SERVICE_AUTH_KEY_ACTIVE", "dev-placeholder-key")
    with TestClient(create_app()) as client:
        client.app.state.checkpoint_manager = checkpoint(True)
        response = client.get("/readyz")

    assert response.status_code == 503
    body = response.json()
    assert body["model"]["keyConfigured"] is True
    assert body["model"]["deploymentFingerprint"] is None
    assert body["model"]["failureCode"] == "MISSING_DEPLOYMENT_KEY"


def test_readyz_degrades_when_configured_model_is_not_in_catalog(
    model_env: pytest.MonkeyPatch, tmp_path: Path
) -> None:
    catalog = tmp_path / "model_catalog.json"
    catalog.write_text(
        json.dumps(
            {
                "models": [
                    {
                        "modelId": "deepseek-other",
                        "displayName": "Other",
                        "state": "ACTIVE",
                        "supportsTools": True,
                        "maxOutputTokens": 8192,
                    }
                ]
            }
        ),
        encoding="utf8",
    )
    model_env.setenv("P017_MODEL_CATALOG_PATH", str(catalog))
    with TestClient(create_app()) as client:
        client.app.state.checkpoint_manager = checkpoint(True)
        response = client.get("/readyz")

    assert response.status_code == 503
    body = response.json()
    assert body["model"]["catalogMatch"] is False
    assert body["model"]["failureCode"] == "MODEL_NOT_IN_CATALOG"


def test_readyz_degrades_when_configured_model_is_revoked(
    model_env: pytest.MonkeyPatch, tmp_path: Path
) -> None:
    catalog = tmp_path / "model_catalog.json"
    catalog.write_text(
        json.dumps(
            {
                "models": [
                    {
                        "modelId": "deepseek-flash",
                        "displayName": "Flash",
                        "state": "REVOKED",
                        "supportsTools": True,
                        "maxOutputTokens": 8192,
                    }
                ]
            }
        ),
        encoding="utf8",
    )
    model_env.setenv("P017_MODEL_CATALOG_PATH", str(catalog))
    with TestClient(create_app()) as client:
        client.app.state.checkpoint_manager = checkpoint(True)
        response = client.get("/readyz")

    assert response.status_code == 503
    body = response.json()
    assert body["model"]["catalogMatch"] is True
    assert body["model"]["state"] == "REVOKED"
    assert body["model"]["failureCode"] == "MODEL_REVOKED"


def test_readyz_degrades_when_checkpoint_storage_is_unavailable(
    model_env: pytest.MonkeyPatch,
) -> None:
    with TestClient(create_app()) as client:
        client.app.state.checkpoint_manager = checkpoint(False)
        response = client.get("/readyz")
        health = client.get("/healthz")

    assert response.status_code == 503
    body = response.json()
    assert body["checkpoint"] == "unavailable"
    assert body["model"]["failureCode"] is None
    assert health.status_code == 503


def test_readyz_stays_ready_when_unified_gateway_is_intentionally_disabled(
    model_env: pytest.MonkeyPatch,
) -> None:
    model_env.setenv("P017_UNIFIED_GATEWAY_ENABLED", "false")
    with TestClient(create_app()) as client:
        client.app.state.checkpoint_manager = checkpoint(True)
        response = client.get("/readyz")

    assert response.status_code == 200
    body = response.json()
    assert body["status"] == "ok"
    assert body["model"]["gatewayEnabled"] is False
    assert body["model"]["failureCode"] is None


def test_healthz_keeps_checkpoint_only_semantics(model_env: pytest.MonkeyPatch) -> None:
    model_env.delenv("DEEPSEEK_API_KEY")
    with TestClient(create_app()) as client:
        client.app.state.checkpoint_manager = checkpoint(True)
        health = client.get("/healthz")
        ready = client.get("/readyz")

    assert health.status_code == 200
    assert ready.status_code == 503
