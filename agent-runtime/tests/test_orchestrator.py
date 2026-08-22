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
    """WORK_ORDER 应路由到 create_recovery_work_item（M4 阶段）。"""
    state = {"agent_type": "WORK_ORDER"}
    assert route_by_agent_type(state) == "create_recovery_work_item"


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
