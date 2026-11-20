"""Deployment-owned model capabilities shared with Java admission and settings."""

import json
import os
from pathlib import Path
from typing import Literal

from pydantic import BaseModel, ConfigDict, Field, field_validator, model_validator

from model_gateway.contracts import ModelId

STAFF_MODEL_CHECK_TOKENS = 16
STAFF_TOOL_OUTPUT_TOKENS = 128


class ModelEntry(BaseModel):
    model_config = ConfigDict(extra="forbid", frozen=True)
    modelId: ModelId
    displayName: str = Field(min_length=1)
    state: Literal["ACTIVE", "DRAINING", "REVOKED"]
    supportsTools: bool = Field(strict=True)
    maxOutputTokens: int = Field(strict=True, ge=1, le=2147483647)

    @field_validator("displayName")
    @classmethod
    def valid_display_name(cls, name: str) -> str:
        # Java's catalog uses String.length() in UTF-16 code units.
        if not name.strip() or len(name.encode("utf-16-le")) > 160:
            raise ValueError("Invalid model display name")
        return name


class ModelCatalog(BaseModel):
    model_config = ConfigDict(extra="forbid", frozen=True)
    # Older deployment files declare this ID; accepted turns always carry their own binding.
    defaultModel: ModelId | None = None
    models: tuple[ModelEntry, ...] = Field(min_length=1, max_length=50)

    @model_validator(mode="after")
    def consistent_ids(self) -> "ModelCatalog":
        ids = {entry.modelId for entry in self.models}
        if len(ids) != len(self.models) or (
            "defaultModel" in self.model_fields_set and self.defaultModel not in ids
        ):
            raise ValueError("expected unique models and a registered default")
        return self

    def find(self, model_id: str) -> ModelEntry | None:
        return next((entry for entry in self.models if entry.modelId == model_id), None)

    @classmethod
    def load(cls) -> "ModelCatalog":
        default = Path(__file__).resolve().parents[3] / "config" / "model_catalog.json"
        configured = os.environ.get("P017_MODEL_CATALOG_PATH", "")
        path = Path(configured) if configured.strip() else default
        return cls.model_validate(json.loads(path.read_bytes(), object_pairs_hook=_unique_keys))


def _unique_keys(pairs: list[tuple[str, object]]) -> dict[str, object]:
    parsed: dict[str, object] = {}
    for key, value in pairs:
        if key in parsed:
            raise ValueError("Duplicate model catalog field")
        parsed[key] = value
    return parsed
