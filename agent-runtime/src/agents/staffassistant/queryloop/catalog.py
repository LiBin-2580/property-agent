"""Strict transport schemas for the installed read-only tool catalog."""

import hashlib
import os
import re
from collections.abc import Iterable
from dataclasses import dataclass
from pathlib import Path
from typing import Literal

from pydantic import ConfigDict, Field, JsonValue, model_validator

from agents.staffassistant.queryloop.contracts import (
    VERSION,
    Closed,
    Role,
    ToolId,
    canonical,
    strict_load,
)
from model_gateway.contracts import ToolSpec

_TOOL_PATHS = frozenset(
    {
        "fin.bills.unpaid_query",
        "fin.bills.collection_summary",
        "fin.bills.query",
        "fin.arrears.query",
        "fin.charge_standard.query",
        "fin.collection.tasks",
        "ops.audit.query",
        "ops.approval.query",
        "ops.audit_exception.query",
        "ops.dashboard.overview",
        "kb.article.search",
        "wo.work_order.overview",
        "cs.conversation.overview",
    }
)
_RESERVED = {"tenantid", "communityid", "actorid", "role", "turnid", "session", "scope", "stepno"}


class Property(Closed):
    model_config = ConfigDict(extra="forbid", frozen=True, strict=True)
    type: Literal["integer", "string", "array", "boolean"]
    pattern: str | None = None
    enum: list[str] | None = None
    minLength: int | None = None
    maxLength: int | None = None
    minimum: int | None = None
    maximum: int | None = None
    minItems: int | None = None
    maxItems: int | None = None
    uniqueItems: bool | None = None
    items: "Property | None" = None

    @model_validator(mode="after")
    def consistent(self) -> "Property":
        fields = self.model_fields_set - {"type"}
        permitted = {
            "integer": {"minimum", "maximum"},
            "string": {"minLength", "maxLength", "enum", "pattern"},
            "array": {"minItems", "maxItems", "uniqueItems", "items"},
            "boolean": set(),
        }
        if not fields <= permitted[self.type]:
            raise ValueError("Illegal property constraint")
        if any(getattr(self, k) is None for k in fields):
            raise ValueError("Null schema constraint")
        if self.pattern is not None:
            try:
                re.compile(self.pattern)
            except re.error as exc:
                raise ValueError("Invalid property pattern") from exc
        if self.enum is not None and (not self.enum or len(set(self.enum)) != len(self.enum)):
            raise ValueError("Invalid enumeration")
        if self.type == "array" and (
            self.items is None
            or self.items.type == "array"
            or self.maxItems is None
            or not 1 <= self.maxItems <= 20
        ):
            raise ValueError("Unbounded array")
        for lo, hi in (
            (self.minimum, self.maximum),
            (self.minItems, self.maxItems),
            (self.minLength, self.maxLength),
        ):
            if lo is not None and hi is not None and lo > hi:
                raise ValueError("Inverted bounds")
        return self

    def accepts(self, value: JsonValue) -> bool:
        if self.type == "boolean":
            return type(value) is bool
        if self.type == "integer":
            return (
                type(value) is int
                and (self.minimum is None or value >= self.minimum)
                and (self.maximum is None or value <= self.maximum)
            )
        if self.type == "string":
            return (
                isinstance(value, str)
                and bool(value.strip())
                and (self.minLength is None or len(value) >= self.minLength)
                and (self.maxLength is None or len(value) <= self.maxLength)
                and (self.pattern is None or re.fullmatch(self.pattern, value) is not None)
                and (self.enum is None or value in self.enum)
            )
        if not isinstance(value, list) or self.items is None:
            return False
        if not (self.minItems or 0) <= len(value) <= (self.maxItems or 0):
            return False
        if not all(self.items.accepts(item) for item in value):
            return False
        return not self.uniqueItems or len({canonical(item) for item in value}) == len(value)


class Parameters(Closed):
    type: Literal["object"]
    additionalProperties: Literal[False]
    properties: dict[str, Property]
    required: list[str]

    @model_validator(mode="after")
    def keys(self) -> "Parameters":
        if len(self.properties) > 20 or any(
            not re.fullmatch(r"[A-Za-z][A-Za-z0-9_]{0,63}", k)
            or k.lower().replace("_", "") in _RESERVED
            for k in self.properties
        ):
            raise ValueError("Unsafe tool arguments")
        if (
            len(set(self.required)) != len(self.required)
            or not set(self.required) <= self.properties.keys()
        ):
            raise ValueError("Unknown required property")
        return self

    def accepts(self, args: dict[str, JsonValue]) -> bool:
        return set(self.required) <= args.keys() <= self.properties.keys() and all(
            self.properties[k].accepts(value) for k, value in args.items()
        )


class CatalogEntry(Closed):
    toolId: ToolId
    description: str = Field(min_length=1, max_length=1000)
    roles: tuple[Role, ...] = Field(min_length=1, max_length=3)
    parameters: Parameters


class _File(Closed):
    version: Literal["staff-query-tools-v7"]
    maxToolSteps: int = Field(strict=True, ge=1, le=6)
    tools: tuple[CatalogEntry, ...] = Field(min_length=1, max_length=16)


@dataclass(frozen=True, slots=True)
class Tool:
    id: str
    roles: tuple[Role, ...]
    specification: str  # Deeply immutable, canonical catalog projection.

    @property
    def native_name(self) -> str:
        return self.id.replace(".", "_")

    def native_spec(self) -> ToolSpec:
        spec = strict_load(self.specification)
        return ToolSpec(
            name=self.native_name, description=spec["description"], parameters=spec["parameters"]
        )

    def accepts(self, arguments: dict[str, JsonValue]) -> bool:
        return Parameters.model_validate(strict_load(self.specification)["parameters"]).accepts(
            arguments
        )


@dataclass(frozen=True, slots=True)
class ToolCatalog:
    version: str
    fingerprint: str
    max_steps: int
    tools: tuple[Tool, ...]

    def for_role(self, role: Role) -> tuple[Tool, ...]:
        return tuple(t for t in self.tools if role in t.roles)

    def for_roles(self, roles: Iterable[Role]) -> tuple[Tool, ...]:
        admitted = set(roles)
        return tuple(t for t in self.tools if any(role in admitted for role in t.roles))

    @classmethod
    def from_json(cls, raw: str | bytes) -> "ToolCatalog":
        if len(raw) > 65536:
            raise ValueError("Oversized tool catalog")
        source = raw.decode("utf-8-sig") if isinstance(raw, bytes) else raw.removeprefix("\ufeff")
        fingerprint = hashlib.sha256(source.replace("\r\n", "\n").encode("utf8")).hexdigest()
        value = _File.model_validate(strict_load(source))
        if {t.toolId for t in value.tools} != _TOOL_PATHS:
            raise ValueError("Query catalog must match the registered read endpoints")
        entries = []
        for t in value.tools:
            if len(set(t.roles)) != len(t.roles):
                raise ValueError("Duplicate tool roles")
            spec = t.model_dump(mode="json", exclude_none=True, exclude={"roles"})
            entries.append(Tool(t.toolId, t.roles, canonical(spec)))
        aliases = {entry.native_name for entry in entries}
        if len(aliases) != len(entries) or "clarify" in aliases:
            raise ValueError("Colliding native tool aliases")
        return cls(VERSION, fingerprint, value.maxToolSteps, tuple(entries))

    @classmethod
    def load(cls) -> "ToolCatalog":
        default = Path(__file__).resolve().parents[5] / "config/staff_tool_catalog.json"
        path = Path(os.environ.get("P017_STAFF_TOOL_CATALOG_PATH", "").strip() or default)
        return cls.from_json(path.read_bytes())
