"""Gateway environment defaults and provider credential boundaries."""

import httpx
import pytest

from model_gateway.client import ModelGatewayClient, ModelGatewayError
from model_gateway.schemas import ErrorCategory, ModelMessage, StructuredRequest
from model_gateway.settings import ModelGatewaySettings


@pytest.fixture(autouse=True)
def _clean_gateway_env(monkeypatch: pytest.MonkeyPatch) -> None:
    for setting in (
        "DEEPSEEK_API_KEY",
        "MODEL_GATEWAY_API_KEY",
        "MODEL_GATEWAY_BASE_URL",
        "MODEL_GATEWAY_MODEL",
    ):
        monkeypatch.delenv(setting, raising=False)


def test_gateway_requires_explicit_endpoint_and_model(
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    with pytest.raises(ValueError, match="MODEL_GATEWAY_BASE_URL"):
        ModelGatewaySettings.from_env()

    monkeypatch.setenv("MODEL_GATEWAY_BASE_URL", "https://api.deepseek.com")
    with pytest.raises(ValueError, match="MODEL_GATEWAY_MODEL"):
        ModelGatewaySettings.from_env()

    monkeypatch.setenv("MODEL_GATEWAY_MODEL", "deepseek-flash")
    settings = ModelGatewaySettings.from_env()
    assert settings.base_url == "https://api.deepseek.com"
    assert settings.model == "deepseek-flash"
    assert settings.api_key is None


@pytest.mark.parametrize("base_url", [
    "https://api.deepseek.com",
    "https://api.deepseek.com/v1/",
    "HTTPS://API.DEEPSEEK.COM/v1",
    "https://api.deepseek.com:443/v1",
    "HTTPS://API.DEEPSEEK.COM:443/v1",
    "https://api.deepseek.com/beta",
])
def test_official_endpoint_uses_provider_key(
    monkeypatch: pytest.MonkeyPatch, base_url: str,
) -> None:
    monkeypatch.setenv("MODEL_GATEWAY_BASE_URL", base_url)
    monkeypatch.setenv("MODEL_GATEWAY_MODEL", "deepseek-flash")
    monkeypatch.setenv("DEEPSEEK_API_KEY", "test-provider-key")
    monkeypatch.setenv("MODEL_GATEWAY_API_KEY", "test-generic-key")

    settings = ModelGatewaySettings.from_env()

    assert settings.base_url == base_url.rstrip("/")
    assert settings.api_key == "test-provider-key"
    assert "test-provider-key" not in repr(settings)


@pytest.mark.asyncio
@pytest.mark.parametrize("base_url", [
    None,
    "https://api.deepseek.com/v1/",
    "HTTPS://API.DEEPSEEK.COM/v1",
    "https://api.deepseek.com:443/v1",
    "HTTPS://API.DEEPSEEK.COM:443/v1",
    "https://api.deepseek.com/beta",
])
async def test_official_endpoint_never_sends_legacy_gateway_key(
    monkeypatch: pytest.MonkeyPatch, base_url: str | None,
) -> None:
    monkeypatch.setenv(
        "MODEL_GATEWAY_BASE_URL", base_url or "https://api.deepseek.com"
    )
    monkeypatch.setenv("MODEL_GATEWAY_MODEL", "deepseek-flash")
    if base_url is not None:
        monkeypatch.setenv("DEEPSEEK_API_KEY", " ")
    monkeypatch.setenv("MODEL_GATEWAY_API_KEY", "test-legacy-gateway-key")
    settings = ModelGatewaySettings.from_env()

    def reject_outbound(_: httpx.Request) -> httpx.Response:
        pytest.fail("A request was attempted without a DeepSeek API key")

    async with httpx.AsyncClient(transport=httpx.MockTransport(reject_outbound)) as client:
        gateway = ModelGatewayClient(
            client, base_url=settings.base_url, model=settings.model, api_key=settings.api_key,
        )
        with pytest.raises(ModelGatewayError) as failure:
            await gateway.chat_structured(
                StructuredRequest(messages=[ModelMessage(role="user", content="{}")]),
            )

    assert settings.api_key is None
    assert failure.value.category is ErrorCategory.AUTHENTICATION


@pytest.mark.parametrize("base_url", ["http://api.deepseek.com/v1", "https://api.deepseek.com:8443"])
def test_unsupported_official_origin_rejected(
    monkeypatch: pytest.MonkeyPatch, base_url: str,
) -> None:
    monkeypatch.setenv("MODEL_GATEWAY_BASE_URL", base_url)
    monkeypatch.setenv("MODEL_GATEWAY_MODEL", "deepseek-flash")
    monkeypatch.setenv("DEEPSEEK_API_KEY", "test-provider-key")
    monkeypatch.setenv("MODEL_GATEWAY_API_KEY", "test-legacy-gateway-key")

    with pytest.raises(ValueError, match="DeepSeek"):
        ModelGatewaySettings.from_env()


@pytest.mark.asyncio
@pytest.mark.parametrize("base_url", [
    "https://test-user@api.deepseek.com/v1",
    "https://test-user:test-password@api.deepseek.com/v1",
    "https://:test-password@other-gateway.invalid/v1",
    "https://api.deepseek.com@other-gateway.invalid",
])
async def test_endpoints_with_userinfo_never_send_credentials(
    monkeypatch: pytest.MonkeyPatch, base_url: str,
) -> None:
    monkeypatch.setenv("MODEL_GATEWAY_BASE_URL", base_url)
    monkeypatch.setenv("MODEL_GATEWAY_MODEL", "deepseek-flash")
    monkeypatch.setenv("DEEPSEEK_API_KEY", "test-provider-key")
    monkeypatch.setenv("MODEL_GATEWAY_API_KEY", "test-generic-key")
    with pytest.raises(ValueError, match="DeepSeek"):
        ModelGatewaySettings.from_env()

    def reject_outbound(request: httpx.Request) -> httpx.Response:
        scheme = request.headers.get("Authorization", "").partition(" ")[0]
        pytest.fail(f"An endpoint with userinfo attempted a request using {scheme} authentication")

    async with httpx.AsyncClient(transport=httpx.MockTransport(reject_outbound)) as client:
        with pytest.raises(ValueError, match="DeepSeek"):
            ModelGatewayClient(client, base_url=base_url, api_key="test-provider-key")


@pytest.mark.parametrize(
    "base_url",
    [
        "https://other-gateway.invalid/v1",
        "https://api.deepseek.com.other-gateway.invalid",
    ],
)
def test_custom_endpoint_only_uses_explicit_gateway_key(
    monkeypatch: pytest.MonkeyPatch, base_url: str,
) -> None:
    monkeypatch.setenv("MODEL_GATEWAY_BASE_URL", base_url)
    monkeypatch.setenv("MODEL_GATEWAY_MODEL", "deepseek-ai/DeepSeek-V3.2")
    monkeypatch.setenv("DEEPSEEK_API_KEY", "test-provider-key")

    settings = ModelGatewaySettings.from_env()
    assert settings.base_url == base_url
    assert settings.model == "deepseek-ai/DeepSeek-V3.2"
    assert settings.api_key is None

    monkeypatch.setenv("MODEL_GATEWAY_API_KEY", "test-generic-key")
    assert ModelGatewaySettings.from_env().api_key == "test-generic-key"


@pytest.mark.parametrize(("base_url", "model"), [
    ("https://token-plan-cn.xiaomimimo.com/v1", "deepseek-flash"),
    ("https://API.XIAOMIMIMO.COM./v1", "deepseek-flash"),
    ("https://mimo.mi.com", "deepseek-flash"),
    ("https://test.mimo.mi.com/v1", "deepseek-flash"),
    ("https://api.deepseek.com", "mimo-v2.5"),
    ("http://localhost:4000/v1", "xiaomi/mimo-v2.5"),
    ("https://proxy.example.com/v1", "another-provider-model"),
])
def test_retired_endpoint_or_non_deepseek_model_rejected_before_http(
    monkeypatch: pytest.MonkeyPatch, base_url: str, model: str,
) -> None:
    monkeypatch.setenv("MODEL_GATEWAY_BASE_URL", base_url)
    monkeypatch.setenv("MODEL_GATEWAY_MODEL", model)
    monkeypatch.setenv("MODEL_GATEWAY_API_KEY", "test-proxy-key")
    monkeypatch.setenv("DEEPSEEK_API_KEY", "test-provider-key")
    with pytest.raises(ValueError, match="DeepSeek"):
        ModelGatewaySettings.from_env()


def test_proxy_rejects_a_copied_official_key(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setenv("MODEL_GATEWAY_BASE_URL", "https://proxy.example.com/v1")
    monkeypatch.setenv("MODEL_GATEWAY_MODEL", "deepseek-flash")
    key = "test-only-duplicated-secret"
    monkeypatch.setenv("DEEPSEEK_API_KEY", key)
    monkeypatch.setenv("MODEL_GATEWAY_API_KEY", " " + key + " ")
    with pytest.raises(ValueError, match="distinct") as failed:
        ModelGatewaySettings.from_env()
    assert key not in str(failed.value)
