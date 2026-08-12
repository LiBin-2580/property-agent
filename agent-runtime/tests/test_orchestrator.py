"""Orchestrator 空图骨架测试（可构建、可按意图路由到占位 Subgraph）。"""

from orchestrator.graph import build_orchestrator_graph


def test_orchestrator_routes_to_customer_service() -> None:
    graph = build_orchestrator_graph()
    result = graph.invoke({"agent_run_id": "run-1", "intent": "customer_service"})
    assert result["next"] == "customer_service"
    assert result["agent_run_id"] == "run-1"


def test_orchestrator_routes_to_repair() -> None:
    graph = build_orchestrator_graph()
    result = graph.invoke({"agent_run_id": "run-2", "intent": "repair"})
    assert result["next"] == "repair"


def test_orchestrator_routes_to_collection() -> None:
    graph = build_orchestrator_graph()
    result = graph.invoke({"agent_run_id": "run-3", "intent": "collection"})
    assert result["next"] == "collection"


def test_orchestrator_unknown_intent_falls_back_to_customer_service() -> None:
    graph = build_orchestrator_graph()
    result = graph.invoke({"agent_run_id": "run-4", "intent": "unknown"})
    assert result["next"] == "customer_service"
