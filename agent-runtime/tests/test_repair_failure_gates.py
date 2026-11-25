"""维修子图上下文失败关闭的完整图回归。"""

from __future__ import annotations

import json
from types import SimpleNamespace
from unittest.mock import AsyncMock

import pytest

from agents.repair.graph import build_repair_graph
from model_gateway.client import ModelGatewayClient
from tool_client.schemas import ToolOutcome, ToolResult
from tool_client.tools import ToolExecutor


@pytest.fixture
def dependencies() -> tuple[AsyncMock, AsyncMock]:
    gateway = AsyncMock(spec=ModelGatewayClient)
    gateway.chat_structured.return_value = SimpleNamespace(content=json.dumps({
        "category": "PLUMBING",
        "riskLevel": "NORMAL",
        "recommendationReason": "候选不唯一，交由人工审批",
        "assignmentDecision": "REQUEST_APPROVAL",
        "confidence": 0.8,
    }))
    executor = AsyncMock(spec=ToolExecutor)
    executor.classify_work_order.return_value = ToolResult(
        requestId="classify-result",
        outcome=ToolOutcome.EXECUTED,
        result={},
    )
    executor.request_approval.return_value = ToolResult(
        requestId="approval-result",
        outcome=ToolOutcome.PENDING_APPROVAL,
        result={"approvalRequestId": "approval-id"},
    )
    return gateway, executor


@pytest.mark.asyncio
@pytest.mark.parametrize("error_code", ["SERVICE_UNAVAILABLE", "NOT_FOUND", "FORBIDDEN", None])
async def test_repair_graph_context_failure_blocks_model_and_writes(
    dependencies: tuple[AsyncMock, AsyncMock],
    error_code: str | None,
) -> None:
    gateway, executor = dependencies
    executor.query_work_order_context.return_value = ToolResult(
        requestId="context-failure",
        outcome=ToolOutcome.FAILED,
        error={"code": error_code, "message": "模拟读取失败"} if error_code else None,
    )

    result = await build_repair_graph(gateway, executor).compile().ainvoke({
        "agent_run_id": "run-id",
        "work_order_id": "work-order-id",
    })

    executor.query_work_order_context.assert_awaited_once()
    gateway.chat_structured.assert_not_awaited()
    executor.classify_work_order.assert_not_awaited()
    executor.auto_assign_work_order.assert_not_awaited()
    executor.request_approval.assert_not_awaited()
    executor.create_work_item.assert_not_awaited()
    assert result["context_status"] == "FAILED"
    assert result["last_error_code"] == (error_code or "CONTEXT_QUERY_FAILED")
    assert result["model_call_count"] == 0
    assert result["current_node"] == "finalize"


@pytest.mark.asyncio
async def test_repair_graph_context_success_continues_to_approval(
    dependencies: tuple[AsyncMock, AsyncMock],
) -> None:
    gateway, executor = dependencies
    executor.query_work_order_context.return_value = ToolResult(
        requestId="context-success",
        outcome=ToolOutcome.EXECUTED,
        result={
            "workOrder": {
                "status": "PENDING_ASSIGNMENT",
                "version": 3,
                "description": "厨房水管漏水",
            },
            "validCandidates": [],
        },
    )

    result = await build_repair_graph(gateway, executor).compile().ainvoke({
        "agent_run_id": "run-id",
        "work_order_id": "work-order-id",
    })

    gateway.chat_structured.assert_awaited_once()
    executor.classify_work_order.assert_awaited_once()
    executor.request_approval.assert_awaited_once()
    executor.auto_assign_work_order.assert_not_awaited()
    executor.create_work_item.assert_not_awaited()
    assert result["context_status"] == "SUCCESS"
    assert result["last_error_code"] == ""
    assert result["approval_request_id"] == "approval-id"


@pytest.mark.asyncio
@pytest.mark.parametrize("risk", ["NORMAL", "L3_RISK"])
async def test_model_unavailable_preserves_trusted_risk(
    dependencies: tuple[AsyncMock, AsyncMock], risk: str,
) -> None:
    gateway, executor = dependencies
    gateway.chat_structured.side_effect = TimeoutError("synthetic model unavailable")
    executor.query_work_order_context.return_value = ToolResult(
        requestId="context", outcome=ToolOutcome.EXECUTED, result={
            "workOrder": {"status": "PENDING_ASSIGNMENT", "riskLevel": risk, "version": 3},
            "validCandidates": [],
        },
    )
    executor.create_work_item.return_value = ToolResult(
        requestId="l3", outcome=ToolOutcome.WORK_ITEM_CREATED, result={"workItemId": "l3-item"},
    )

    result = await build_repair_graph(gateway, executor).compile().ainvoke({
        "agent_run_id": "run-id", "work_order_id": "work-order-id",
    })

    if risk == "L3_RISK":
        assert result["risk_level"] == "L3_RISK"
        assert result["work_item_id"] == "l3-item"
        executor.classify_work_order.assert_awaited_once()
        executor.create_work_item.assert_awaited_once()
    else:
        assert result["last_error_code"] == "MODEL_CALL_FAILED"
        executor.classify_work_order.assert_not_awaited()
        executor.create_work_item.assert_not_awaited()
    executor.request_approval.assert_not_awaited()
    executor.auto_assign_work_order.assert_not_awaited()
