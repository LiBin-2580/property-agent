"""Local, zero-provider readiness snapshot for the configured staff model.

The snapshot only reads deployment configuration already loaded by the Runtime:
no supplier request, no token use, and no API key or full gateway URL leaves the
process.  ``/readyz`` combines it with the live Checkpoint storage probe.
"""

from __future__ import annotations

import re
from collections.abc import Mapping
from datetime import UTC, datetime
from typing import Literal

import httpx
from pydantic import BaseModel, ConfigDict, Field

from model_gateway.catalog import ModelCatalog
from model_gateway.settings import ModelGatewaySettings

MISSING_BASE_URL = "MISSING_BASE_URL"
MISSING_MODEL = "MISSING_MODEL"
INVALID_MODEL_CONFIGURATION = "INVALID_MODEL_CONFIGURATION"
CATALOG_UNAVAILABLE = "CATALOG_UNAVAILABLE"
MODEL_NOT_IN_CATALOG = "MODEL_NOT_IN_CATALOG"
MODEL_REVOKED = "MODEL_REVOKED"
MODEL_NOT_ACTIVE = "MODEL_NOT_ACTIVE"
MISSING_API_KEY = "MISSING_API_KEY"
MISSING_DEPLOYMENT_KEY = "MISSING_DEPLOYMENT_KEY"
PROFILE_UNAVAILABLE = "PROFILE_UNAVAILABLE"

_FAILURE_CODE = re.compile(r"^[A-Z][A-Z0-9_]{0,63}$")
_MODEL = re.compile(r"^[A-Za-z0-9._-]{1,80}$")
_HOST = re.compile(r"^[A-Za-z0-9.:-]{1,253}$")


class ReadinessModel(BaseModel):
    model_config = ConfigDict(extra="forbid", frozen=True)
    configuredModel: str | None = None
    catalogMatch: bool = False
    state: Literal["ACTIVE", "DRAINING", "REVOKED"] | None = None
    supportsTools: bool = False
    maxOutputTokens: int | None = None
    deploymentFingerprint: str | None = Field(default=None, pattern=r"^[a-f0-9]{64}$")
    keyConfigured: bool = False
    gatewayHost: str | None = None
    gatewayEnabled: bool = True
    failureCode: str | None = Field(default=None, pattern=_FAILURE_CODE.pattern)


class ModelReadiness(BaseModel):
    model_config = ConfigDict(extra="forbid", frozen=True)
    status: Literal["ok", "degraded"]
    model: ReadinessModel
    checkedAt: datetime


def build_model_readiness(
    *,
    settings: ModelGatewaySettings | None,
    configured_model: str | None,
    settings_failure: str | None,
    catalog: ModelCatalog | None,
    catalog_failure: str | None,
    unified_gateway_enabled: bool,
    deployment_key_configured: bool,
    key_configured: bool,
    profiles: Mapping[str, str],
    checked_at: datetime | None = None,
) -> ModelReadiness:
    """Classify local model readiness without contacting the provider.

    Failure precedence follows the order an operator can act on: missing process
    configuration, unusable catalog, unusable model, missing credentials, missing
    deployment identity, then a missing profile.
    """
    checked_at = checked_at or datetime.now(UTC)
    if not unified_gateway_enabled:
        # An intentional rollback disables the staff assistant; it must not stop the
        # Runtime, Java or the local stack from starting.
        return ModelReadiness(
            status="ok",
            model=ReadinessModel(
                configuredModel=_configured_model(configured_model),
                keyConfigured=key_configured,
                gatewayHost=_gateway_host(settings),
                gatewayEnabled=False,
            ),
            checkedAt=checked_at,
        )
    entry = catalog.find(configured_model) if catalog and configured_model else None
    failure = settings_failure
    if failure is None and catalog is None:
        failure = catalog_failure or CATALOG_UNAVAILABLE
    if failure is None and configured_model is None:
        failure = MISSING_MODEL
    if failure is None and entry is None:
        failure = MODEL_NOT_IN_CATALOG
    if failure is None and entry is not None and entry.state == "REVOKED":
        failure = MODEL_REVOKED
    if failure is None and entry is not None and entry.state != "ACTIVE":
        failure = MODEL_NOT_ACTIVE
    if failure is None and (settings is None or settings.api_key is None):
        failure = MISSING_API_KEY
    if failure is None and not deployment_key_configured:
        failure = MISSING_DEPLOYMENT_KEY
    fingerprint = profiles.get(configured_model) if configured_model else None
    if failure is None and fingerprint is None:
        failure = PROFILE_UNAVAILABLE

    return ModelReadiness(
        status="ok" if failure is None else "degraded",
        model=ReadinessModel(
            configuredModel=_configured_model(configured_model),
            catalogMatch=entry is not None,
            state=entry.state if entry is not None else None,
            supportsTools=entry.supportsTools if entry is not None else False,
            maxOutputTokens=entry.maxOutputTokens if entry is not None else None,
            deploymentFingerprint=fingerprint,
            keyConfigured=key_configured,
            gatewayHost=_gateway_host(settings),
            gatewayEnabled=True,
            failureCode=failure,
        ),
        checkedAt=checked_at,
    )


def _configured_model(value: str | None) -> str | None:
    return value if value and _MODEL.fullmatch(value) else None


def _gateway_host(settings: ModelGatewaySettings | None) -> str | None:
    if settings is None:
        return None
    try:
        # ModelGatewaySettings validated the URL; keep only the host for the UI.
        host = httpx.URL(settings.base_url).host or None
        return host if host and _HOST.fullmatch(host) else None
    except (httpx.InvalidURL, ValueError):
        return None
