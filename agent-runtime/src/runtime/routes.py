"""Runtime 内部端点（步骤 5）。

审查修订第 7 条：Pydantic 入参/出参，serviceAuth 依赖，
路由层不创建客户端/数据库连接，全部通过 Depends/lifespan 注入。
"""

from __future__ import annotations

from fastapi import APIRouter, Depends, HTTPException, Query, Request, status
from fastapi.responses import JSONResponse

from runtime.models import (
    AgentRunCreateRequest,
    AgentRunPage,
    AgentRunResponse,
    AgentRunResumeRequest,
    AgentRunState,
    ProblemDetails,
    RuntimeOperationsSnapshot,
    RuntimeOperationsSnapshotRequest,
    RuntimeRunStatusRequest,
    RuntimeRunStatusSnapshot,
)
from runtime.service import RuntimeService, RuntimeServiceError

router = APIRouter(prefix="/internal/runtime", tags=["runtime"])


def _get_runtime_service(request: Request) -> RuntimeService:
    """从 app.state 获取 RuntimeService（lifespan 注入）。"""
    manager = getattr(request.app.state, "checkpoint_manager", None)
    if manager is None or not manager.is_ready():
        raise HTTPException(status_code=503, detail={"code": "CHECKPOINT_UNAVAILABLE"})
    svc: RuntimeService = request.app.state.runtime_service
    return svc


def _problem_response(exc: RuntimeServiceError) -> JSONResponse:
    """将 RuntimeServiceError 转为 RFC 9457 Problem Details。"""
    problem = ProblemDetails(
        title=exc.code,
        status=exc.status_code,
        detail=exc.message,
        code=exc.code,
    )
    return JSONResponse(
        status_code=exc.status_code,
        content=problem.model_dump(exclude_none=True),
    )


@router.post(
    "/ops/snapshot",
    operation_id="readRuntimeOperationsSnapshot",
    response_model=RuntimeOperationsSnapshot,
    summary="读取带签名作用域的 Runtime 运维快照",
)
def read_runtime_operations_snapshot(
    request: Request, body: RuntimeOperationsSnapshotRequest
) -> RuntimeOperationsSnapshot | JSONResponse:
    """The shared router authenticates the signed body before this storage read."""
    if request.headers.get("X-Service-Id") != "java-api":
        return _problem_response(RuntimeServiceError("FORBIDDEN", "Java caller required", 403))
    service = _get_runtime_service(request)
    try:
        return service.read_operations_snapshot(body)
    except RuntimeServiceError as exc:
        return _problem_response(exc)


@router.post(
    "/ops/run-status",
    operation_id="readRuntimeRunStatus",
    response_model=RuntimeRunStatusSnapshot,
    summary="读取指定作用域的 Runtime Run 状态",
)
def read_runtime_run_status(
    request: Request, body: RuntimeRunStatusRequest
) -> RuntimeRunStatusSnapshot | JSONResponse:
    """Check caller identity before reading the scoped Run metadata."""
    if request.headers.get("X-Service-Id") != "java-api":
        return _problem_response(RuntimeServiceError("FORBIDDEN", "Java caller required", 403))
    service = _get_runtime_service(request)
    try:
        return service.read_run_status(body)
    except RuntimeServiceError as exc:
        return _problem_response(exc)


@router.post(
    "/runs",
    response_model=AgentRunResponse,
    status_code=status.HTTP_202_ACCEPTED,
    summary="提交 Agent Run（Java → Runtime）",
)
async def submit_agent_run(
    request: Request,
    body: AgentRunCreateRequest,
    svc: RuntimeService = Depends(_get_runtime_service),
) -> AgentRunResponse | JSONResponse:
    """submitAgentRun：幂等 agent_run_id 去重返回同一 Run。"""
    try:
        agent_run_id_header = request.headers.get("X-Agent-Run-Id", "")
        idempotency_key = request.headers.get("Idempotency-Key", "")
        return await svc.submit(
            body,
            idempotency_key=idempotency_key,
            agent_run_id_header=agent_run_id_header,
        )
    except RuntimeServiceError as exc:
        return _problem_response(exc)


@router.get(
    "/runs",
    response_model=AgentRunPage,
    summary="Run 列表（Java → Runtime）",
)
async def list_agent_runs(
    svc: RuntimeService = Depends(_get_runtime_service),
    offset: int = Query(default=0, ge=0),
    limit: int = Query(default=20, ge=1, le=100),
    status_filter: AgentRunState | None = Query(default=None, alias="status"),
) -> AgentRunPage | JSONResponse:
    """listAgentRuns：分页和 status 过滤。"""
    try:
        return await svc.list_runs(offset=offset, limit=limit, status_filter=status_filter)
    except RuntimeServiceError as exc:
        return _problem_response(exc)


@router.get(
    "/runs/{run_id}",
    response_model=AgentRunResponse,
    summary="Run 详情",
)
async def get_agent_run(
    run_id: str,
    svc: RuntimeService = Depends(_get_runtime_service),
) -> AgentRunResponse | JSONResponse:
    """getAgentRun：存在返回 200，不存在 404。"""
    try:
        return await svc.get_run(run_id)
    except RuntimeServiceError as exc:
        return _problem_response(exc)


@router.post(
    "/runs/{run_id}/resume",
    response_model=AgentRunResponse,
    status_code=status.HTTP_202_ACCEPTED,
    summary="恢复暂停的 Run（Java → Runtime）",
)
async def resume_agent_run(
    run_id: str,
    body: AgentRunResumeRequest,
    svc: RuntimeService = Depends(_get_runtime_service),
) -> AgentRunResponse | JSONResponse:
    """resumeAgentRun：校验五项字段匹配后恢复。"""
    try:
        return await svc.resume(run_id, body)
    except RuntimeServiceError as exc:
        return _problem_response(exc)
