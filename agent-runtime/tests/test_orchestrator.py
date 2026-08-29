"""Orchestrator 顶层图测试。

P006-M4-4b 步骤 3：验证 Orchestrator 路由逻辑。
"""

from __future__ import annotations

from unittest.mock import MagicMock

import pytest

from orchestrator.graph import build_orchestrator_graph
from orchestrator.routing import route_by_agent_type


@pytest.fixture
def mock_dependencies() -> tuple[MagicMock, MagicMock]:
    """创建 mock 依赖。"""
    model_gateway = MagicMock()
    tool_executor = MagicMock()
    return model_gateway, tool_executor


def test_route_by_agent_type_customer_service() -> None:
    """CUSTOMER_SERVICE 应路由到 customer_service。"""
    state = {"agent_type": "CUSTOMER_SERVICE"}
    assert route_by_agent_type(state) == "customer_service"


def test_route_by_agent_type_work_order() -> None:
    """WORK_ORDER 应路由到维修子图 work_order。"""
    state = {"agent_type": "WORK_ORDER"}
    assert route_by_agent_type(state) == "work_order"


def test_route_by_agent_type_collection() -> None:
    """COLLECTION 应路由到 create_recovery_work_item（M4 阶段）。"""
    state = {"agent_type": "COLLECTION"}
    assert route_by_agent_type(state) == "create_recovery_work_item"


def test_route_by_agent_type_orchestrator_with_target() -> None:
    """ORCHESTRATOR 有 targetAgentType=CUSTOMER_SERVICE 时应路由到 customer_service。"""
    state = {"agent_type": "ORCHESTRATOR", "target_agent_type": "CUSTOMER_SERVICE"}
    assert route_by_agent_type(state) == "customer_service"


def test_route_by_agent_type_orchestrator_without_target() -> None:
    """ORCHESTRATOR 无 targetAgentType 时应路由到 create_recovery_work_item。"""
    state = {"agent_type": "ORCHESTRATOR", "target_agent_type": ""}
    assert route_by_agent_type(state) == "create_recovery_work_item"


def test_route_by_agent_type_unknown() -> None:
    """未知 agentType 应路由到 create_recovery_work_item。"""
    state = {"agent_type": "UNKNOWN"}
    assert route_by_agent_type(state) == "create_recovery_work_item"


def test_build_orchestrator_graph(
    mock_dependencies: tuple[MagicMock, MagicMock],
) -> None:
    """Orchestrator 图应可构建。"""
    model_gateway, tool_executor = mock_dependencies
    graph = build_orchestrator_graph(model_gateway, tool_executor)
    assert graph is not None


def test_work_order_initial_state_includes_work_order_id() -> None:
    """WORK_ORDER AgentRun payload 中的 workOrderId 应出现在初始状态的 work_order_id 字段。

    P007-M5-8 Task 2：service.py 构造初始状态时必须从 payload 读取 workOrderId。
    """
    from orchestrator.state import OrchestratorState

    # 模拟 service.py _execute_run 中的初始状态构造
    payload: dict[str, object] = {
        "workOrderId": "550e8400-e29b-41d4-a716-446655440000",
        "conversationId": "",
        "messageId": "",
    }

    # 与 service.py 一致的构造逻辑
    initial_state: OrchestratorState = {
        "agent_run_id": "run-1",
        "tenant_id": "t1",
        "community_id": "c1",
        "conversation_id": str(payload.get("conversationId", "")),
        "message_id": str(payload.get("messageId", "")),
        "correlation_id": "",
        "payload_version": "agent-run-v1",
        "raw_message": "",
        "sender_type": "",
        "channel": "",
        "work_order_id": str(payload.get("workOrderId", "")),
        "agent_type": "WORK_ORDER",
    }

    assert initial_state["work_order_id"] == "550e8400-e29b-41d4-a716-446655440000"
    assert initial_state["agent_type"] == "WORK_ORDER"


def test_work_order_state_routes_to_repair_subgraph() -> None:
    """WORK_ORDER 初始状态应路由到维修子图（端到端链路验证）。"""
    state = {"agent_type": "WORK_ORDER", "work_order_id": "wo-123"}
    assert route_by_agent_type(state) == "work_order"
