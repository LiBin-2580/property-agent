"""Orchestrator 顶层图（占位骨架）。

ADR-003 / System Design §13.2：一次 Agent Run 由顶层 Orchestrator 管理，
按意图路由到三个业务 Subgraph。M1 只建空图骨架；意图识别、L2 interrupt、
Checkpoint 持久化在 M4 起落地。
"""

from __future__ import annotations

from typing import TypedDict

from langgraph.graph import END, START, StateGraph
from langgraph.graph.state import CompiledStateGraph

from agents.builders import (
    build_collection_graph,
    build_customer_service_graph,
    build_repair_graph,
)

SUBGRAPH_CUSTOMER_SERVICE = "customer_service"
SUBGRAPH_REPAIR = "repair"
SUBGRAPH_COLLECTION = "collection"


class OrchestratorState(TypedDict):
    """一次 Agent Run 的顶层状态（M1 最小字段；M4 按 Agent Spec §5 扩展）。"""

    agent_run_id: str
    intent: str
    next: str


def _route(state: OrchestratorState) -> dict[str, str]:
    """按意图分发到对应 Subgraph；未知意图走客服兜底（M1 占位，M4 实现降级路由）。"""
    intent = state["intent"]
    if intent == "repair":
        return {"next": SUBGRAPH_REPAIR}
    if intent == "collection":
        return {"next": SUBGRAPH_COLLECTION}
    return {"next": SUBGRAPH_CUSTOMER_SERVICE}


type GraphT = CompiledStateGraph[OrchestratorState, None, OrchestratorState, OrchestratorState]


def build_orchestrator_graph() -> GraphT:
    """构建顶层 Orchestrator 图：start → route → Subgraph → END。"""
    builder = StateGraph(OrchestratorState)
    builder.add_node("route", _route)
    builder.add_node(SUBGRAPH_CUSTOMER_SERVICE, build_customer_service_graph())
    builder.add_node(SUBGRAPH_REPAIR, build_repair_graph())
    builder.add_node(SUBGRAPH_COLLECTION, build_collection_graph())
    builder.add_edge(START, "route")
    builder.add_conditional_edges(
        "route",
        lambda state: state["next"],
        {
            SUBGRAPH_CUSTOMER_SERVICE: SUBGRAPH_CUSTOMER_SERVICE,
            SUBGRAPH_REPAIR: SUBGRAPH_REPAIR,
            SUBGRAPH_COLLECTION: SUBGRAPH_COLLECTION,
        },
    )
    builder.add_edge(SUBGRAPH_CUSTOMER_SERVICE, END)
    builder.add_edge(SUBGRAPH_REPAIR, END)
    builder.add_edge(SUBGRAPH_COLLECTION, END)
    return builder.compile(name="orchestrator")
