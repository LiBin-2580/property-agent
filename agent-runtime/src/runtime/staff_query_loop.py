"""Signed, process-local async runs for the staff query loop. Java owns durable receipts."""

import asyncio
import logging
from collections.abc import Awaitable, Callable
from dataclasses import dataclass
from uuid import UUID

from fastapi import APIRouter, FastAPI, Request
from fastapi.responses import JSONResponse, Response

from agents.staffassistant.queryloop.catalog import ToolCatalog
from agents.staffassistant.queryloop.contracts import (
    OUTPUT_TOKENS,
    Progress,
    Receipt,
    TurnInput,
    digest,
)
from agents.staffassistant.queryloop.state import Run
from model_gateway.client import ModelGatewayError
from model_gateway.deployment import require_profile
from model_gateway.gateway import ModelGateway
from service_auth.verifier import ServiceAuthVerifier, VerifiedServiceRequest

router = APIRouter(prefix="/internal/runtime/staff-assistant/query-loop", tags=["runtime"])
logger = logging.getLogger("staff.queryloop")
_MAX_ACTIVE = 16
_MAX_RETAINED = 1024
_RETENTION_SECONDS = 600
_EXECUTION_SECONDS = 115


@dataclass
class Entry:
    signature: str
    active: Run | None
    terminal: Progress | None = None
    task: asyncio.Task[None] | None = None
    expiry: asyncio.TimerHandle | None = None


class LoopUnavailable(Exception):
    def __init__(self, status: int, code: str) -> None:
        self.status = status
        self.code = code


class LoopRegistry:
    def __init__(
        self,
        catalog: ToolCatalog,
        execute: Callable[[Run], Awaitable[None]],
        preflight: Callable[[TurnInput], str],
    ):
        self.catalog = catalog
        self.execute = execute
        self.preflight = preflight
        self.entries: dict[UUID, Entry] = {}

    def submit(self, request: TurnInput) -> Receipt:
        key = request.turnId
        signature = digest(request.model_dump(mode="json", exclude_none=True))
        existing = self.entries.get(key)
        if existing:
            if existing.signature != signature:
                raise LoopUnavailable(409, "TURN_CONFLICT")
            return Receipt(turnId=key)
        if (
            request.catalogVersion != self.catalog.version
            or request.catalogDigest != self.catalog.fingerprint
        ):
            raise LoopUnavailable(409, "CATALOG_CHANGED")
        allowed = self.catalog.for_roles(request.effective_roles)
        if not allowed:
            raise LoopUnavailable(403, "NO_AVAILABLE_TOOLS")
        tool_ids = {entry.id for entry in allowed}
        if any(hint.toolId not in tool_ids for hint in request.toolTraceHints):
            raise LoopUnavailable(422, "VALIDATION_FAILED")
        if (
            len(self.entries) >= _MAX_RETAINED
            or sum(e.active is not None for e in self.entries.values()) >= _MAX_ACTIVE
        ):
            raise LoopUnavailable(429, "QUERY_LOOP_CAPACITY")
        profile = self.preflight(request)
        run = Run(request, self.catalog, profile)
        entry = Entry(signature, run)
        self.entries[key] = entry
        entry.task = asyncio.create_task(self._execute(run), name="staff-query-loop")
        entry.task.add_done_callback(lambda _: self._settle(key, entry, run))
        return Receipt(turnId=key)

    async def _execute(self, run: Run) -> None:
        try:
            async with asyncio.timeout(_EXECUTION_SECONDS):
                await self.execute(run)
        except TimeoutError:
            run.fail("TURN_TIMEOUT", "查询超时，部分结果尚未确认。")
        except asyncio.CancelledError:
            run.fail("RESULT_UNKNOWN", "查询服务已停止，本轮结果尚未确认。")
            raise
        except Exception as exc:
            # No payload, user prompt, model answer, raw exception text or SQL in application logs.
            logger.error(
                "query_loop_aborted turn=%s type=%s", run.request.turnId, type(exc).__name__
            )
            run.fail("QUERY_LOOP_FAILED", "本轮查询中断，结果尚未确认。")

    def _settle(self, key: UUID, entry: Entry, run: Run) -> None:
        # A task cancelled before its first schedule never enters its coroutine body.
        if run.status == "RUNNING":
            run.fail("QUERY_LOOP_FAILED", "本轮未能确认结果。")
        entry.terminal = run.progress()
        entry.active = None
        entry.task = None
        if self.entries.get(key) is entry:
            entry.expiry = asyncio.get_running_loop().call_later(
                _RETENTION_SECONDS, self.entries.pop, key, None
            )

    def stop(self, key: UUID) -> None:
        entry = self.entries.get(key)
        if entry is None:
            raise LoopUnavailable(404, "TURN_NOT_FOUND")
        if entry.active is not None and entry.active.cancel() and entry.task is not None:
            entry.task.cancel()

    def progress(self, key: UUID) -> Progress:
        entry = self.entries.get(key)
        if entry is None:
            raise LoopUnavailable(404, "TURN_NOT_FOUND")
        if entry.active is not None:
            return entry.active.progress()
        assert entry.terminal is not None
        return entry.terminal

    async def close(self) -> None:
        pending = []
        for entry in self.entries.values():
            if entry.expiry is not None:
                entry.expiry.cancel()
            if entry.task is not None:
                entry.task.cancel()
                pending.append(entry.task)
        self.entries.clear()
        if pending:
            await asyncio.gather(*pending, return_exceptions=True)


def checked_profile(
    app: FastAPI, model: str, expected: str | None = None, *, native_tools: bool = False,
    output_tokens: int = OUTPUT_TOKENS, require_active: bool = False,
) -> str:
    if not app.state.staff_service_auth_configured or app.state.staff_query_loop is None:
        raise LoopUnavailable(503, "MODEL_UNAVAILABLE")
    gateway: ModelGateway | None = app.state.staff_gateway
    if gateway is None:
        raise LoopUnavailable(503, "MODEL_UNAVAILABLE")
    try:
        gateway.check_capabilities(
            model, tools=native_tools, output_tokens=output_tokens, require_active=require_active
        )
    except ModelGatewayError as exc:
        raise LoopUnavailable(403, "POLICY_DENIED") from exc
    return require_profile(app.state.staff_deployments, model, expected)


def _access(request: Request) -> LoopRegistry:
    verified: VerifiedServiceRequest | None = getattr(
        request.state, "verified_service_request", None
    )
    if verified is None or verified.service_id != "java-api":
        raise LoopUnavailable(403, "FORBIDDEN")
    registry: LoopRegistry | None = request.app.state.staff_query_loop
    if not request.app.state.staff_service_auth_configured or registry is None:
        raise LoopUnavailable(503, "QUERY_LOOP_UNAVAILABLE")
    return registry


def unavailable(exc: LoopUnavailable) -> JSONResponse:
    return JSONResponse(
        {"code": exc.code}, status_code=exc.status, headers={"Cache-Control": "no-store"}
    )


@router.post("/turns", operation_id="submitStaffQueryLoop", response_model=Receipt, status_code=202)
async def submit(request: Request, body: TurnInput) -> Receipt | JSONResponse:
    try:
        return _access(request).submit(body)
    except LoopUnavailable as exc:
        return unavailable(exc)


@router.post("/turns/{turnId}/stop", operation_id="stopStaffQueryLoop", status_code=204)
async def stop(request: Request, turnId: UUID) -> Response:
    try:
        registry = _access(request)
        if await request.body():
            raise LoopUnavailable(422, "VALIDATION_FAILED")
        registry.stop(turnId)
        return Response(status_code=204, headers={"Cache-Control": "no-store"})
    except LoopUnavailable as exc:
        return unavailable(exc)


@router.get(
    "/turns/{turnId}",
    operation_id="getStaffQueryLoopProgress",
    response_model=Progress,
    response_model_exclude_none=True,
)
async def progress(request: Request, turnId: UUID) -> JSONResponse:
    try:
        data = _access(request).progress(turnId)
        response = JSONResponse(
            data.model_dump(mode="json", exclude_none=True), headers={"Cache-Control": "no-store"}
        )
        verifier: ServiceAuthVerifier = request.app.state.service_auth_verifier
        response.headers["X-P017-Progress-Signature"] = verifier.sign_response(
            request.state.verified_service_request, request.url.path, bytes(response.body)
        )
        return response
    except LoopUnavailable as exc:
        return unavailable(exc)
