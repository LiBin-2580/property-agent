"""Opaque identity of the effective local deployment used for a staff model call."""

import ast
import hashlib
import hmac
import json
import os
import re
import ssl
import sys
from collections.abc import Mapping
from importlib.metadata import PackageNotFoundError, version
from pathlib import Path
from typing import Annotated

import httpx
from pydantic import Field

from model_gateway.catalog import ModelCatalog
from model_gateway.settings import ModelGatewaySettings, validated_endpoint

DeploymentFingerprint = Annotated[
    str, Field(pattern=r"^[a-f0-9]{64}$", min_length=64, max_length=64)
]


class DeploymentUnavailable(Exception):
    """The instance cannot establish a trusted deployment identity."""


class DeploymentChanged(Exception):
    """A supplied proof refers to a different effective deployment."""


def deployment_key(active: str, previous: str) -> bytes | None:
    if not active.strip() or "dev-placeholder-key" in (active.strip(), previous.strip()):
        return None
    configured = os.environ.get("P017_DEPLOYMENT_PROOF_KEY", "")
    if configured:
        if not re.fullmatch(r"[0-9a-fA-F]{64}", configured):
            return None
        key = bytes.fromhex(configured)
    else:
        key = active.encode()
    return hmac.digest(key, b"property-agent/staff-model/deployment-profile/v2", "sha256")


def _runtime_versions() -> list[str]:
    packages = (
        "httpx",
        "httpcore",
        "h11",
        "certifi",
        "anyio",
        "pydantic",
        "pydantic-core",
        "langgraph",
        "langchain-core",
    )
    try:
        return [
            sys.implementation.name,
            ".".join(map(str, sys.version_info[:3])),
            ssl.OPENSSL_VERSION,
            *(name + "=" + version(name) for name in packages),
        ]
    except PackageNotFoundError as exc:
        raise ValueError("Cannot identify gateway runtime dependencies") from exc


_PROFILE_SOURCES = (
    "model_gateway/adapter.py",
    "model_gateway/catalog.py",
    "model_gateway/client.py",
    "model_gateway/contracts.py",
    "model_gateway/staff_templates.py",
    "model_gateway/gateway.py",
    "runtime/staff_model_check.py",
    "runtime/staff_dispatch_advice.py",
    "agents/staffassistant/dispatch_advice.py",
    "runtime/staff_query_loop.py",
    "agents/staffassistant/queryloop/contracts.py",
    "agents/staffassistant/queryloop/catalog.py",
    "agents/staffassistant/queryloop/prompt.py",
    "agents/staffassistant/queryloop/nodes.py",
    "agents/staffassistant/queryloop/facts.py",
    "agents/staffassistant/queryloop/graph.py",
    "agents/staffassistant/queryloop/state.py",
)


def _release() -> tuple[str, str]:
    # An operator-supplied release is an additional identity, not a replacement for the
    # actual wire protocol and the templates installed on this instance.
    configured = os.environ.get("P017_GATEWAY_RELEASE", "").strip()
    src = Path(__file__).resolve().parents[1]
    digest = hashlib.sha256()
    digest.update(json.dumps(_runtime_versions(), separators=(",", ":")).encode())
    for name in _PROFILE_SOURCES:
        # Ignore whitespace and comments while preserving executable statements and literals.
        try:
            syntax = ast.parse((src / name).read_text(encoding="utf8"), filename=name)
        except SyntaxError as exc:
            raise ValueError("Cannot identify gateway protocol source") from exc
        digest.update(
            name.encode() + b"\0" + ast.dump(syntax, include_attributes=False).encode() + b"\0"
        )
    return (configured, digest.hexdigest())


def build_profiles(
    settings: ModelGatewaySettings,
    catalog: ModelCatalog,
    key: bytes | None,
    https_proxy: httpx.Proxy | None,
) -> dict[str, str]:
    if not settings.api_key or key is None:
        return {}
    endpoint = validated_endpoint(settings.base_url, settings.model)
    # Pass the same parsed proxy as the actual HTTPX mount. Local HTTP backends bypass it.
    route = None
    if endpoint.scheme == "https" and https_proxy is not None:
        route = (str(https_proxy.url).rstrip("/"), https_proxy.auth)
    release = _release()
    profiles = {}
    for entry in catalog.models:
        if entry.state == "REVOKED":
            continue
        # New nominations and draining do not change the route for an admitted run.
        material = json.dumps(
            [
                release,
                str(endpoint).rstrip("/"),
                route,
                settings.api_key,
                entry.modelId,
                entry.supportsTools,
                entry.maxOutputTokens,
            ],
            ensure_ascii=False,
            separators=(",", ":"),
            allow_nan=False,
        ).encode()
        profiles[entry.modelId] = hmac.digest(key, material, "sha256").hex()
    return profiles


def require_profile(profiles: Mapping[str, str], model_id: str, expected: str | None = None) -> str:
    current = profiles.get(model_id)
    if current is None:
        raise DeploymentUnavailable
    if expected is not None and not hmac.compare_digest(current, expected):
        raise DeploymentChanged
    return current
