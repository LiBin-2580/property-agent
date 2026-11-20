"""A successful candidate check is evidence for one deployed model path."""

import json
import re
from contextlib import contextmanager
from pathlib import Path
from uuid import uuid4

import pytest
from fastapi.testclient import TestClient

from main import create_app
from model_gateway import deployment
from model_gateway.catalog import ModelCatalog
from model_gateway.client import ModelGatewayClient
from service_auth.signing import sign_headers
from service_auth.verifier import ServiceAuthVerifier

PREFIX = "/internal/runtime/staff-assistant"
PROFILE, CHECK, DECIDE = (
    PREFIX + tail for tail in ("/deployment-profile", "/model-check", "/dispatch-advice/decision")
)
MODEL = "deepseek-fixture"
SECRET = "test-deployment-auth"


def send(client, path, body, *, caller="java-api", secret=SECRET, signed=True):
    raw = json.dumps(body).encode()
    headers = sign_headers("POST", path, raw, caller, secret) if signed else {}
    return client.post(path, content=raw, headers={**headers, "Content-Type": "application/json"})


@contextmanager
def replica(
    monkeypatch,
    *,
    endpoint="https://model-a.example.invalid/v1",
    provider_key="synthetic-provider-one",
    secret=SECRET,
    previous="",
    official_key="",
    release="fixture-r1",
    tools=True,
    output_limit=512,
    state="ACTIVE",
    enabled=True,
    label="Fixture",
    other_model=False,
    proxy="",
):
    calls = []

    async def supplier(_self, raw):
        data = json.loads(raw)
        calls.append(data)
        if data.get("tools"):
            name = data["tools"][0]["function"]["name"]
            message = {
                "tool_calls": [
                    {
                        "id": "call-1",
                        "type": "function",
                        "function": {"name": name, "arguments": "{}"},
                    }
                ]
            }
            reason = "tool_calls"
        else:
            message, reason = {"content": "P017_OK"}, "stop"
        return {"choices": [{"message": message, "finish_reason": reason}]}

    with monkeypatch.context() as m:
        m.setenv("MODEL_GATEWAY_BASE_URL", endpoint)
        m.setenv("MODEL_GATEWAY_API_KEY", provider_key)
        m.setenv("DEEPSEEK_API_KEY", official_key)
        m.setenv("MODEL_GATEWAY_MODEL", MODEL)
        m.setenv("SERVICE_AUTH_KEY_ACTIVE", secret)
        m.setenv("SERVICE_AUTH_KEY_PREVIOUS", previous)
        m.setenv("P017_GATEWAY_RELEASE", release)
        m.setenv("P017_UNIFIED_GATEWAY_ENABLED", str(enabled).lower())
        m.setenv("P017_DISPATCH_ADVICE_ENABLED", "true")
        m.setenv("AGENT_RUNTIME_DATABASE_URL", "")
        m.delenv("https_proxy", raising=False)
        m.setenv("HTTPS_PROXY", proxy)
        entries = [
            {
                "modelId": MODEL,
                "displayName": label,
                "state": state,
                "supportsTools": tools,
                "maxOutputTokens": output_limit,
            }
        ]
        if other_model:
            entries.append({**entries[0], "modelId": "deepseek-other"})
        catalog = ModelCatalog.model_validate({"models": entries})
        m.setattr(ModelCatalog, "load", lambda: catalog)
        m.setattr(ModelGatewayClient, "_post", supplier)
        # Injection authenticates even the missing/placeholder-secret test. Deployment identity
        # must still come from the instance's real, trusted configuration.
        with TestClient(create_app(ServiceAuthVerifier(active_secret=SECRET))) as client:
            yield client, calls


def binding():
    return {"runId": str(uuid4()), "modelId": MODEL, "modelConfigRevision": 3}


def profile(client):
    response = send(client, PROFILE, {"modelId": MODEL})
    assert response.status_code == 200, response.text
    data = response.json()
    assert set(data) == {"modelId", "deploymentFingerprint"} and data["modelId"] == MODEL
    assert re.fullmatch(r"[0-9a-f]{64}", data["deploymentFingerprint"])
    return data["deploymentFingerprint"]


def test_rolling_replicas_do_not_spend_one_anothers_proofs(monkeypatch):
    body = binding()
    with replica(monkeypatch) as (first, first_calls):
        a = profile(first)
        assert first_calls == []
        candidate = send(
            first, CHECK, {**body, "purpose": "CANDIDATE_CHECK", "captureDeployment": True}
        )
        assert candidate.status_code == 200
        assert candidate.json() == {**body, "status": "SUCCEEDED", "deploymentFingerprint": a}
        assert len(first_calls) == 1 and a not in json.dumps(first_calls)
        with replica(monkeypatch, provider_key="synthetic-provider-two") as (second, second_calls):
            assert profile(second) != a
            for path, extra in [
                (CHECK, {}),
                (CHECK, {"purpose": "CANDIDATE_CHECK"}),
                (DECIDE, {"phase": "CHECK_PENDING", "permittedAction": "CHECK_PENDING"}),
            ]:
                denied = send(second, path, {**body, **extra, "expectedDeploymentFingerprint": a})
                assert denied.status_code == 409 and denied.json() == {
                    "code": "DEPLOYMENT_CHANGED"
                }, denied.text
            assert second_calls == []
            recheck = send(
                second, CHECK, {**body, "purpose": "CANDIDATE_CHECK", "captureDeployment": True}
            )
            assert recheck.json()["deploymentFingerprint"] == profile(second)
            assert len(second_calls) == 1
        # A's binding remains valid even after using the distinct replica.
        run = send(first, CHECK, {**body, "expectedDeploymentFingerprint": a})
        assert run.status_code == 200 and run.json() == {**body, "status": "SUCCEEDED"}
        assert len(first_calls) == 2


@pytest.mark.parametrize(
    "difference",
    [
        {"endpoint": "https://model-b.example.invalid/v1"},
        {"release": "fixture-r2"},
        {"tools": False},
        {"output_limit": 513},
        {"secret": "test-deployment-auth-rotated"},
    ],
)
def test_effective_model_configuration_changes_the_profile(monkeypatch, difference):
    with replica(monkeypatch) as (one, _):
        first = profile(one)
    with replica(monkeypatch, **difference) as (two, calls):
        assert profile(two) != first and not calls


def test_drain_ui_name_and_other_models_keep_the_admitted_model_compatible(monkeypatch):
    with replica(monkeypatch, release="") as (one, _):
        first = profile(one)
    with replica(
        monkeypatch,
        release="",
        state="DRAINING",
        label="Renamed",
        other_model=True,
        endpoint="https://MODEL-a.example.invalid:443/v1/",
    ) as (two, calls):
        assert profile(two) == first
        assert (
            send(two, CHECK, {**binding(), "expectedDeploymentFingerprint": first}).status_code
            == 200
        )
        assert len(calls) == 1


def test_release_tag_does_not_hide_a_changed_candidate_or_business_template(monkeypatch, tmp_path):
    src = Path(deployment.__file__).resolve().parents[1]
    for rel in [
        "model_gateway/adapter.py",
        "model_gateway/catalog.py",
        "model_gateway/client.py",
        "model_gateway/contracts.py",
        "model_gateway/staff_templates.py",
        "model_gateway/gateway.py",
        "runtime/staff_model_check.py",
        "runtime/staff_dispatch_advice.py",
        "agents/staffassistant/dispatch_advice.py",
    ]:
        target = tmp_path / rel
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_bytes((src / rel).read_bytes().replace(b"\r\n", b"\n"))
    monkeypatch.setattr(deployment, "__file__", str(tmp_path / "model_gateway/deployment.py"))

    def deployed():
        with replica(monkeypatch, release="same-release-tag") as (client, _):
            return profile(client)

    original = deployed()
    adapter = tmp_path / "model_gateway/adapter.py"
    adapter.write_bytes(adapter.read_bytes().replace(b"\n", b"\r\n"))
    (tmp_path / "model_gateway/observability.py").write_text("log_label = 'revised'\n")
    assert deployed() == original
    original_source = adapter.read_bytes()
    adapter.write_bytes(b"# documentation edit only\n\n" + original_source)
    assert deployed() == original
    adapter.write_bytes(original_source)
    for rel, old, new in [
        (
            "model_gateway/staff_templates.py",
            b"Call verify_candidate",
            b"Please call verify_candidate",
        ),
        (
            "model_gateway/staff_templates.py",
            b"Check whether any work orders",
            b"Determine whether any work orders",
        ),
        ("model_gateway/adapter.py", b'"type": "disabled"', b'"type": "enabled"'),
    ]:
        changed = tmp_path / rel
        before = changed.read_bytes()
        assert old in before
        changed.write_bytes(before.replace(old, new))
        assert deployed() != original, rel
        changed.write_bytes(before)


def test_profile_is_signed_java_only_and_rejects_unspecified_inputs(monkeypatch):
    with replica(monkeypatch) as (client, calls):
        assert send(client, PROFILE, {"modelId": MODEL}, signed=False).status_code == 401
        assert send(client, PROFILE, {"modelId": MODEL}, caller="agent-runtime").status_code == 403
        assert send(client, PROFILE, {"modelId": MODEL, "endpoint": "x"}).status_code == 422
        assert send(client, PROFILE, {"modelId": "deepseek-unregistered"}).status_code == 503
        assert send(client, CHECK, {**binding(), "captureDeployment": True}).status_code == 422
        assert (
            send(client, CHECK, {**binding(), "expectedDeploymentFingerprint": "bad"}).status_code
            == 422
        )
        assert not calls


def test_separate_proof_secret_and_runtime_versions(monkeypatch):
    monkeypatch.setenv("P017_DEPLOYMENT_PROOF_KEY", "14" * 32)
    assert deployment.deployment_key("sign-a", "") == deployment.deployment_key("sign-b", "sign-a")
    assert deployment.deployment_key("sign-b", "dev-placeholder-key") is None
    with replica(monkeypatch) as (client, calls):
        before = profile(client)
        assert not calls
    versions = deployment._runtime_versions()
    monkeypatch.setattr(
        deployment, "_runtime_versions", lambda: [*versions, "changed-adapter-dependency"]
    )
    with replica(monkeypatch) as (client, calls):
        assert profile(client) != before
        assert not calls
    monkeypatch.setenv("P017_DEPLOYMENT_PROOF_KEY", "bad")
    assert deployment.deployment_key("sign-b", "") is None


def test_advice_profile_respects_current_external_permission(monkeypatch):
    with replica(monkeypatch) as (client, calls):
        expected = profile(client)
        granted = send(client, PROFILE, {"modelId": MODEL, "purpose": "DISPATCH_ADVICE"})
        assert granted.json() == {"modelId": MODEL, "deploymentFingerprint": expected}
        assert send(client, PROFILE, {"modelId": MODEL, "purpose": None}).status_code == 422
        client.app.state.staff_dispatch_advice_enabled = False
        blocked = send(client, PROFILE, {"modelId": MODEL, "purpose": "DISPATCH_ADVICE"})
        assert blocked.status_code == 403 and blocked.json() == {"code": "POLICY_DENIED"}
        assert profile(client) == expected
        assert not calls


@pytest.mark.parametrize("capability", [{"tools": False}, {"output_limit": 16}])
def test_drain_profile_cannot_redirect_advice_to_a_more_permissive_old_instance(
    monkeypatch, capability
):
    with replica(monkeypatch, **capability) as (client, calls):
        assert profile(client)
        denied = send(client, PROFILE, {"modelId": MODEL, "purpose": "DISPATCH_ADVICE"})
        assert denied.status_code == 403 and denied.json() == {"code": "POLICY_DENIED"}
        assert calls == []


def test_only_the_credential_selected_by_the_effective_endpoint_changes_the_profile(monkeypatch):
    def deployed(official, custom):
        with replica(
            monkeypatch,
            endpoint="https://api.deepseek.com",
            official_key=official,
            provider_key=custom,
        ) as (client, _):
            return profile(client)

    first = deployed("synthetic-official-one", "unused-fixture-a")
    assert deployed("synthetic-official-one", "unused-fixture-b") == first
    assert deployed("synthetic-official-two", "unused-fixture-b") != first


def test_only_the_proxy_used_for_this_endpoint_changes_its_profile(monkeypatch):
    def deployed(endpoint, proxy):
        with replica(monkeypatch, endpoint=endpoint, proxy=proxy) as (client, _):
            return profile(client)

    upstream = "https://provider.example.invalid"
    first = "http://proxy-a.example.invalid"
    second = "http://proxy-b.example.invalid"
    assert deployed(upstream, first) != deployed(upstream, second)
    assert deployed(upstream, first) == deployed(upstream, "http://PROXY-a.example.invalid:80/")
    assert deployed(upstream, first) != deployed(
        upstream, "http://user:fixture@proxy-a.example.invalid"
    )
    assert deployed("http://provider.example.invalid", first) == deployed(
        "http://provider.example.invalid", second
    )


@pytest.mark.parametrize(
    "settings",
    [
        {"enabled": False},
        {"provider_key": ""},
        {"secret": "dev-placeholder-key"},
        {"previous": "dev-placeholder-key"},
        {"secret": ""},
    ],
)
def test_profile_cannot_be_issued_without_a_trusted_deployment(monkeypatch, settings):
    with replica(monkeypatch, **settings) as (client, calls):
        for path, body in [
            (PROFILE, {"modelId": MODEL}),
            (CHECK, {**binding(), "purpose": "CANDIDATE_CHECK", "captureDeployment": True}),
        ]:
            rejected = send(client, path, body)
            assert rejected.status_code == 503 and not calls
