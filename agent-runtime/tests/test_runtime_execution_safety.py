"""Runtime 幂等标识和执行总时限的无外部依赖回归。"""

from __future__ import annotations

import asyncio
from contextlib import suppress
from copy import deepcopy
from unittest.mock import AsyncMock, MagicMock

import pytest

from checkpoints.saver import CheckpointManager
from model_gateway.client import ModelGatewayClient
from runtime.models import AgentRunCreateRequest, AgentRunState, AgentType
from runtime.service import RuntimeService
from tool_client.schemas import ToolOutcome, ToolResult
from tool_client.tools import ToolExecutor


@pytest.fixture
def checkpoint_manager() -> MagicMock:
    manager = MagicMock(spec=CheckpointManager)
    rows = {}
    manager.list_run_metadata.side_effect = lambda: list(deepcopy(rows).values())
    manager.load_run_metadata.side_effect = lambda run_id: deepcopy(rows.get(run_id))
    manager.save_run_metadata.side_effect = lambda run_id, metadata: rows.update({
        run_id: deepcopy(metadata),
    })
    return manager


@pytest.fixture
def request_payload() -> AgentRunCreateRequest:
    return AgentRunCreateRequest(
        agentRunId="00000000-0000-0000-0000-000000000001",
        agentType=AgentType.CUSTOMER_SERVICE,
        tenantId="00000000-0000-0000-0000-000000000002",
        communityId="00000000-0000-0000-0000-000000000003",
        payloadVersion="agent-run-v1",
        payload={},
    )


@pytest.mark.asyncio
async def test_submit_keeps_response_id_stable_after_checkpoint_recovery(
    checkpoint_manager: MagicMock,
    request_payload: AgentRunCreateRequest,
) -> None:
    original = RuntimeService(checkpoint_manager)
    submitted = await original.submit(
        request_payload,
        idempotency_key="submit-key",
        agent_run_id_header=request_payload.agentRunId,
    )

    restarted = RuntimeService(checkpoint_manager)
    recovered = await restarted.get_run(request_payload.agentRunId)
    replayed = await restarted.submit(
        request_payload,
        idempotency_key="submit-key",
        agent_run_id_header=request_payload.agentRunId,
    )

    assert submitted.id == recovered.id == replayed.id
    assert submitted.agentRunId == recovered.agentRunId == replayed.agentRunId
    assert submitted.createdAt == recovered.createdAt == replayed.createdAt


@pytest.mark.asyncio
async def test_run_timeout_cancels_graph_persists_failed_and_clears_task(
    checkpoint_manager: MagicMock,
    request_payload: AgentRunCreateRequest,
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    cancelled = asyncio.Event()
    graph = MagicMock()

    async def wait_forever(_state: object) -> dict[str, object]:
        try:
            await asyncio.Event().wait()
        finally:
            cancelled.set()
        return {}

    graph.compile.return_value.ainvoke = wait_forever
    monkeypatch.setattr("orchestrator.graph.build_orchestrator_graph", lambda *_args: graph)
    service = RuntimeService(
        checkpoint_manager,
        model_gateway=MagicMock(spec=ModelGatewayClient),
        tool_executor=MagicMock(spec=ToolExecutor),
    )
    service._run_timeout_seconds = 0.01

    await service.submit(
        request_payload,
        idempotency_key="submit-key",
        agent_run_id_header=request_payload.agentRunId,
    )
    task = service._tasks[request_payload.agentRunId]
    try:
        await asyncio.wait_for(asyncio.shield(task), timeout=1)
        assert cancelled.is_set()
        assert not task.cancelled()
        assert (await service.get_run(request_payload.agentRunId)).status == AgentRunState.FAILED
        metadata = checkpoint_manager.load_run_metadata(request_payload.agentRunId)
        assert metadata["status"] == "FAILED"
        assert request_payload.agentRunId not in service._tasks
    finally:
        if not task.done():
            task.cancel()
            with suppress(asyncio.CancelledError):
                await task


@pytest.mark.asyncio
async def test_run_within_budget_persists_success_and_keeps_response_id(
    checkpoint_manager: MagicMock,
    request_payload: AgentRunCreateRequest,
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    graph = MagicMock()
    graph.compile.return_value.ainvoke = AsyncMock(return_value={})
    monkeypatch.setattr("orchestrator.graph.build_orchestrator_graph", lambda *_args: graph)
    service = RuntimeService(
        checkpoint_manager,
        model_gateway=MagicMock(spec=ModelGatewayClient),
        tool_executor=MagicMock(spec=ToolExecutor),
    )

    submitted = await service.submit(
        request_payload,
        idempotency_key="submit-key",
        agent_run_id_header=request_payload.agentRunId,
    )
    await service._tasks[request_payload.agentRunId]

    recovered = await RuntimeService(checkpoint_manager).get_run(request_payload.agentRunId)
    assert recovered.id == submitted.id
    assert recovered.status == AgentRunState.SUCCEEDED
    assert checkpoint_manager.load_run_metadata(request_payload.agentRunId)["status"] == "SUCCEEDED"
    assert request_payload.agentRunId not in service._tasks


@pytest.mark.asyncio
async def test_repair_context_failure_persists_failed_without_model_or_business_writes(
    checkpoint_manager: MagicMock,
    request_payload: AgentRunCreateRequest,
) -> None:
    gateway = AsyncMock(spec=ModelGatewayClient)
    executor = AsyncMock(spec=ToolExecutor)
    executor.query_work_order_context.return_value = ToolResult(
        requestId="context-failure",
        outcome=ToolOutcome.FAILED,
        error={"code": "SERVICE_UNAVAILABLE", "message": "模拟读取失败"},
    )
    service = RuntimeService(checkpoint_manager, gateway, executor)
    repair_request = request_payload.model_copy(update={
        "agentType": AgentType.WORK_ORDER,
        "payload": {"workOrderId": "work-order-id"},
    })

    await service.submit(
        repair_request,
        idempotency_key="submit-key",
        agent_run_id_header=repair_request.agentRunId,
    )
    await service._tasks[repair_request.agentRunId]

    gateway.chat_structured.assert_not_awaited()
    executor.classify_work_order.assert_not_awaited()
    executor.auto_assign_work_order.assert_not_awaited()
    executor.request_approval.assert_not_awaited()
    assert (await service.get_run(repair_request.agentRunId)).status == AgentRunState.FAILED
    metadata = checkpoint_manager.load_run_metadata(repair_request.agentRunId)
    assert metadata["status"] == "FAILED"
    assert repair_request.agentRunId not in service._tasks
