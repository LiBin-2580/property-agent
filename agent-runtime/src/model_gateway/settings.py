"""Model Gateway provider and credentials resolved from the runtime environment."""

from __future__ import annotations

import os
from dataclasses import dataclass, field

import httpx

from model_gateway.schemas import DEFAULT_MODEL

DEFAULT_BASE_URL = "https://api.deepseek.com"


@dataclass(frozen=True, slots=True)
class ModelGatewaySettings:
    base_url: str
    api_key: str | None = field(repr=False)
    model: str

    @classmethod
    def from_env(cls) -> ModelGatewaySettings:
        base_url = (os.environ.get("MODEL_GATEWAY_BASE_URL", "").strip() or DEFAULT_BASE_URL)
        base_url = base_url.rstrip("/")
        model = os.environ.get("MODEL_GATEWAY_MODEL", "").strip() or DEFAULT_MODEL
        try:
            endpoint = httpx.URL(base_url)
        except httpx.InvalidURL:
            return cls(base_url=base_url, api_key=None, model=model)

        if endpoint.username or endpoint.password:
            return cls(base_url=base_url, api_key=None, model=model)

        api_key = None
        if endpoint.host.rstrip(".") == "api.deepseek.com":
            if endpoint.scheme == "https" and endpoint.port in (None, 443):
                api_key = os.environ.get("DEEPSEEK_API_KEY", "").strip() or None
        elif endpoint.scheme in ("http", "https") and endpoint.host:
            api_key = os.environ.get("MODEL_GATEWAY_API_KEY", "").strip() or None
        return cls(base_url=base_url, api_key=api_key, model=model)
