"""维修 Agent Subgraph 测试（TEST-AGENT-002）。

验证：导入、compile、invoke、三分支路由。
"""

from __future__ import annotations

import json
from types import SimpleNamespace
from unittest.mock import AsyncMock

import pytest

from agents.repair.graph import build_repair_graph
from agents.repair.nodes import classify_and_recommend
from agents.repair.routing import check_l3_risk, route_assignment_decision, validate_decision
from model_gateway.client import ModelGatewayClient
from model_gateway.schemas import InlineImage
from tool_client.schemas import ToolOutcome, ToolResult
from tool_client.tools import ToolExecutor


@pytest.fixture
def mock_tool_executor() -> ToolExecutor:
    """Mock ToolExecutor with default responses."""
    executor = AsyncMock(spec=ToolExecutor)

    # Default query_work_order_context response
    executor.query_work_order_context.return_value = ToolResult(
        requestId="test-req-1",
        outcome=ToolOutcome.EXECUTED,
        result={
            "workOrder": {
                "id": "wo-1",
                "no": "WO-20260829-000001",
                "status": "PENDING_ASSIGNMENT",
                "riskLevel": "NORMAL",
                "category": "",
                "version": 1,
                "description": "厨房水管漏水",
                "contactPhone": "13800000001",
                "assignedRepairerId": None,
                "expectedCompletionAt": None,
            },
            "validCandidates": [
                {"id": "repairer-1", "name": "张师傅"},
                {"id": "repairer-2", "name": "李师傅"},
            ],
            "rejectedRepairerIds": [],
        },
    )

    # Default classify_work_order response
    executor.classify_work_order.return_value = ToolResult(
        requestId="test-req-2",
        outcome=ToolOutcome.EXECUTED,
        result={"outcome": "EXECUTED", "workOrderId": "wo-1"},
    )

    # Default auto_assign response
    executor.auto_assign_work_order.return_value = ToolResult(
        requestId="test-req-3",
        outcome=ToolOutcome.EXECUTED,
        result={"outcome": "EXECUTED", "workOrderId": "wo-1"},
    )

    # Default request_approval response
    executor.request_approval.return_value = ToolResult(
        requestId="test-req-4",
        outcome=ToolOutcome.PENDING_APPROVAL,
        result={"approvalRequestId": "approval-1"},
    )

    # Default create_work_item response
    executor.create_work_item.return_value = ToolResult(
        requestId="test-req-5",
        outcome=ToolOutcome.WORK_ITEM_CREATED,
        result={"workItemId": "wi-1"},
    )

    return executor


@pytest.fixture
def mock_model_gateway() -> ModelGatewayClient:
    """Mock ModelGatewayClient."""
    gateway = AsyncMock(spec=ModelGatewayClient)
    return gateway


def test_imports():
    """验证所有维修子图组件可正确导入。"""
    from agents.repair.nodes import (
        auto_assign,
        classify_and_recommend,
        classify_work_order,
        create_human_task,
        finalize,
        normalize_input,
        query_work_order_context,
        request_approval,
        validate_decision_node,
    )
    assert normalize_input is not None
    assert query_work_order_context is not None
    assert classify_and_recommend is not None
    assert validate_decision_node is not None
    assert classify_work_order is not None
    assert auto_assign is not None
    assert request_approval is not None
    assert create_human_task is not None
    assert finalize is not None


def test_graph_compiles(mock_tool_executor, mock_model_gateway):
    """验证子图可以编译成功。"""
    graph = build_repair_graph(mock_model_gateway, mock_tool_executor)
    compiled = graph.compile()
    assert compiled is not None


def test_check_l3_risk_hit():
    """验证 L3 关键词匹配。"""
    is_l3, keyword = check_l3_risk("厨房燃气泄漏，需要紧急处理")
    assert is_l3 is True
    assert keyword == "燃气泄漏"


def test_check_l3_risk_no_hit():
    """验证普通工单不命中 L3。"""
    is_l3, keyword = check_l3_risk("厨房水管漏水")
    assert is_l3 is False
    assert keyword == ""


def test_check_l3_risk_all_keywords():
    """验证所有 L3 关键词都能命中。"""
    from agents.repair.routing import L3_KEYWORDS

    for kw in L3_KEYWORDS:
        is_l3, matched = check_l3_risk(f"工单描述包含{kw}场景")
        assert is_l3 is True, f"L3 关键词 '{kw}' 未命中"
        assert matched == kw


def test_validate_decision_l3_must_have_reason():
    """验证 L3_RISK 必须有 l3Reason。"""
    is_valid, reason = validate_decision(
        "水管", "L3_RISK", "HUMAN_TASK", None, None, 0.9, [], []
    )
    assert is_valid is False
    assert "l3Reason" in reason


def test_validate_decision_l3_must_be_human_task():
    """验证 L3_RISK 必须选择 HUMAN_TASK。"""
    is_valid, reason = validate_decision(
        "水管", "L3_RISK", "AUTO_ASSIGN", "燃气泄漏", "r1", 0.9,
        [{"id": "r1", "name": "张"}], []
    )
    assert is_valid is False
    assert "HUMAN_TASK" in reason


def test_validate_decision_emergency_no_auto_assign():
    """验证 EMERGENCY 不得自动派单。"""
    is_valid, reason = validate_decision(
        "水管", "EMERGENCY", "AUTO_ASSIGN", None, "r1", 0.9,
        [{"id": "r1", "name": "张"}], []
    )
    assert is_valid is False
    assert "EMERGENCY" in reason


def test_validate_decision_auto_assign_needs_repairer():
    """验证 AUTO_ASSIGN 必须有推荐人员。"""
    is_valid, reason = validate_decision(
        "水管", "NORMAL", "AUTO_ASSIGN", None, None, 0.9, [], []
    )
    assert is_valid is False
    assert "推荐维修人员" in reason


def test_validate_decision_auto_assign_valid():
    """验证有效 AUTO_ASSIGN 通过校验。"""
    is_valid, reason = validate_decision(
        "水管", "NORMAL", "AUTO_ASSIGN", None, "r1", 0.9,
        [{"id": "r1", "name": "张"}], []
    )
    assert is_valid is True
    assert reason == ""


def test_route_auto_assign():
    """验证 AUTO_ASSIGN 路由。"""
    result = route_assignment_decision({"assignment_decision": "AUTO_ASSIGN"})
    assert result == "auto_assign"


def test_route_request_approval():
    """验证 REQUEST_APPROVAL 路由。"""
    result = route_assignment_decision({"assignment_decision": "REQUEST_APPROVAL"})
    assert result == "request_approval"


def test_route_human_task():
    """验证 HUMAN_TASK 路由。"""
    result = route_assignment_decision({"assignment_decision": "HUMAN_TASK"})
    assert result == "create_human_task"


def test_route_error_goes_finalize():
    """验证有错误时路由到 finalize。"""
    result = route_assignment_decision({
        "assignment_decision": "AUTO_ASSIGN",
        "last_error_code": "SOME_ERROR",
    })
    assert result == "finalize"


def test_route_unknown_goes_finalize():
    """验证未知决策路由到 finalize。"""
    result = route_assignment_decision({"assignment_decision": ""})
    assert result == "finalize"


@pytest.mark.asyncio
async def test_normalize_input_with_work_order_id():
    """验证 normalize_input 有工单 ID 时正常返回。"""
    from agents.repair.nodes import normalize_input

    result = await normalize_input({"work_order_id": "wo-1", "agent_run_id": "ar-1"})
    assert result["state_version"] == 1
    assert result["context_status"] == "PENDING"
    assert "last_error_code" not in result


@pytest.mark.asyncio
async def test_normalize_input_without_work_order_id():
    """验证 normalize_input 无工单 ID 时返回错误。"""
    from agents.repair.nodes import normalize_input

    result = await normalize_input({"work_order_id": "", "agent_run_id": "ar-1"})
    assert result["last_error_code"] == "MISSING_WORK_ORDER_ID"


@pytest.mark.asyncio
async def test_query_work_order_context_success(mock_tool_executor):
    """验证 query_work_order_context 成功路径。"""
    from agents.repair.nodes import query_work_order_context

    result = await query_work_order_context(
        {"work_order_id": "wo-1", "agent_run_id": "ar-1"},
        mock_tool_executor,
    )
    assert result["context_status"] == "SUCCESS"
    assert result["work_order_status"] == "PENDING_ASSIGNMENT"
    assert result["work_order_version"] == "1"
    assert result["work_order_description"] == "厨房水管漏水"


@pytest.mark.asyncio
async def test_query_work_order_context_failure(mock_tool_executor):
    """验证 query_work_order_context 失败路径。"""
    from agents.repair.nodes import query_work_order_context

    mock_tool_executor.query_work_order_context.return_value = ToolResult(
        requestId="test-req-fail",
        outcome=ToolOutcome.FAILED,
        error={"code": "NOT_FOUND", "message": "工单不存在"},
    )
    result = await query_work_order_context(
        {"work_order_id": "wo-missing", "agent_run_id": "ar-1"},
        mock_tool_executor,
    )
    assert result["context_status"] == "FAILED"
    assert result["last_error_code"] == "NOT_FOUND"


@pytest.mark.asyncio
async def test_finalize():
    """验证 finalize 节点。"""
    from agents.repair.nodes import finalize

    result = await finalize({
        "state_version": 1,
        "agent_run_id": "ar-1",
        "last_tool_outcome": "EXECUTED",
    })
    assert result["current_node"] == "finalize"
    assert result["state_version"] == 2


@pytest.mark.asyncio
@pytest.mark.parametrize("vision_fails", [False, True])
async def test_repair_photo_conflict_or_single_text_fallback(
    mock_model_gateway: AsyncMock, vision_fails: bool,
):
    image = InlineImage(media_type="image/jpeg", base64_data="/9j/2Q==")
    reply = SimpleNamespace(content=json.dumps({
        "category": "PLUMBING", "riskLevel": "NORMAL",
        "recommendedRepairerId": "r1", "recommendationReason": "synthetic private output",
        "assignmentDecision": "AUTO_ASSIGN", "confidence": 0.95, "evidenceConflict": True,
    }))
    mock_model_gateway.chat_structured.side_effect = (
        [TimeoutError("image unavailable"), reply] if vision_fails else [reply]
    )

    result = await classify_and_recommend({
        "work_order_description": "张三 13800000001 厨房水管漏水",
        "valid_candidates": [{"id": "r1", "primarySkill": "PLUMBING"}],
    }, mock_model_gateway, (image,))

    first = mock_model_gateway.chat_structured.await_args_list[0].args[0]
    assert first.images == (image,)
    assert "水管" in first.messages[-1].content and "漏水" in first.messages[-1].content
    assert "张三" not in first.messages[-1].content
    assert "13800000001" not in first.messages[-1].content
    if vision_fails:
        assert mock_model_gateway.chat_structured.await_count == 2
        assert mock_model_gateway.chat_structured.await_args.args[0].images == ()
    else:
        assert result["assignment_decision"] == "REQUEST_APPROVAL"
        assert result["confidence"] < 0.85
        assert "synthetic private output" not in result["recommendation_reason"]
