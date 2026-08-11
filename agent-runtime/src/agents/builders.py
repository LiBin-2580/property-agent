"""三个业务 Agent Subgraph 构建器（占位骨架）。

ADR-003：客服、维修、财务追缴作为同一 Agent Runtime 内的 Subgraph。
M1 只注册名称与空节点（noop），M4 起按 Agent Spec §6-8 填充真实行为。
"""

from __future__ import annotations

from typing import TypedDict

from langgraph.graph import END, START, StateGraph
from langgraph.graph.state import CompiledStateGraph


class AgentState(TypedDict):
    """Subgraph 最小共享状态（M1 占位；M4 按 Agent Spec §5 版本化 Graph State 扩展）。"""

    agent_run_id: str


def _build_placeholder(name: str) -> CompiledStateGraph[AgentState, None, AgentState, AgentState]:
    """构建占位 Subgraph：单 noop 节点，原样返回状态。"""
    builder = StateGraph(AgentState)
    builder.add_node("noop", lambda state: state)
    builder.add_edge(START, "noop")
    builder.add_edge("noop", END)
    return builder.compile(name=name)


def build_customer_service_graph() -> CompiledStateGraph[AgentState, None, AgentState, AgentState]:
    """客服 Agent Subgraph（AGENT-001，M4 实现）。"""
    return _build_placeholder("customer_service")


def build_repair_graph() -> CompiledStateGraph[AgentState, None, AgentState, AgentState]:
    """维修 Agent Subgraph（AGENT-002，M5 实现）。"""
    return _build_placeholder("repair")


def build_collection_graph() -> CompiledStateGraph[AgentState, None, AgentState, AgentState]:
    """财务追缴 Agent Subgraph（AGENT-003，M6/M7 实现）。"""
    return _build_placeholder("collection")
