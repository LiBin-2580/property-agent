"""Model Gateway provider and credentials resolved from the runtime environment."""

from __future__ import annotations

import os
import re
from dataclasses import dataclass, field

import httpx

_DEEPSEEK_MODEL = re.compile(r"(?:deepseek(?:-ai)?/)?deepseek-[a-z0-9][a-z0-9._-]*", re.I)
_RETIRED_DOMAINS = ("xiaomimimo.com", "mimo.xiaomi.com", "mimo.mi.com")


def validated_endpoint(base_url: str, model: str) -> httpx.URL:
    """Reject stale provider overrides before selecting credentials or starting an HTTP call."""
    if _DEEPSEEK_MODEL.fullmatch(model) is None:
        raise ValueError("MODEL_GATEWAY_MODEL must be a DeepSeek model ID")
    try:
        endpoint = httpx.URL(base_url)
    except httpx.InvalidURL:
        raise ValueError("Invalid DeepSeek gateway URL") from None
    host = endpoint.host.rstrip(".").lower()
    if any(host == retired or host.endswith("." + retired) for retired in _RETIRED_DOMAINS):
        raise ValueError("Retired provider endpoint: configure the DeepSeek gateway instead")
    if (not host or endpoint.scheme not in {"https", "http"} or endpoint.userinfo
            or endpoint.query or endpoint.fragment):
        raise ValueError("Invalid DeepSeek gateway URL")
    if host == "api.deepseek.com" and (
        endpoint.scheme != "https" or endpoint.port not in (None, 443)
    ):
        raise ValueError("The official DeepSeek endpoint requires HTTPS on port 443")
    return endpoint


@dataclass(frozen=True, slots=True)
class ModelGatewaySettings:
    base_url: str
    api_key: str | None = field(repr=False)
    model: str

    @classmethod
    def from_env(cls) -> ModelGatewaySettings:
        base_url = os.environ.get("MODEL_GATEWAY_BASE_URL", "").strip()
        if not base_url:
            raise ValueError("MODEL_GATEWAY_BASE_URL must be configured")
        base_url = base_url.rstrip("/")
        model = os.environ.get("MODEL_GATEWAY_MODEL", "").strip()
        if not model:
            raise ValueError("MODEL_GATEWAY_MODEL must be configured")
        endpoint = validated_endpoint(base_url, model)
        official_key = os.environ.get("DEEPSEEK_API_KEY", "").strip() or None
        if endpoint.host.rstrip(".").lower() == "api.deepseek.com":
            api_key = official_key
        else:
            api_key = os.environ.get("MODEL_GATEWAY_API_KEY", "").strip() or None
            if api_key and api_key == official_key:
                raise ValueError("Custom gateway requires a distinct MODEL_GATEWAY_API_KEY")
        return cls(base_url=base_url, api_key=api_key, model=model)
