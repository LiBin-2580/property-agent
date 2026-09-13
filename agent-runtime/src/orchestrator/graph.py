"""Orchestrator 顶层图。

P006-M4-4b 步骤 3：按 Spec §7 接线客服 Subgraph 和 M4 人工降级路由。
M5 新增维修 Subgraph（AGENT-002）。
"""

from __future__ import annotations

import logging
from typing import Any

from langgraph.graph import END, START, StateGraph

from agents.collection.graph import build_collection_graph
from agents.collection.state import CollectionState
from agents.customerservice.graph import build_customer_service_graph
from agents.customerservice.state import CustomerServiceState
from agents.repair.graph import build_repair_graph
from agents.repair.state import RepairState
from model_gateway.client import ModelGatewayClient
from orchestrator.routing import route_after_customer_service, route_by_agent_type
from orchestrator.state import OrchestratorState
from tool_client.tools import ToolExecutor

logger = logging.getLogger("orchestrator.graph")


async def create_recovery_work_item(state: OrchestratorState) -> dict[str, object]:
    """创建 AGENT_RECOVERY 人工任务。

    Spec §7.1：未知 agentType、未知 actionPlan 和未来 Subgraph 名称统一创建人工任务。
    """
    logger.info("create_recovery_work_item agent_run_id=%s", state.get("agent_run_id"))

    return {
        "last_error_code": "UNSUPPORTED_AGENT_TYPE",
        "escalation_reason": f"不支持 {state.get('agent_type', '')} 类型",
    }


def build_orchestrator_graph(
    model_gateway: ModelGatewayClient,
    tool_executor: ToolExecutor,
) -> StateGraph[OrchestratorState]:
    """构建顶层 Orchestrator 图。

    Spec §7.1：
    - CUSTOMER_SERVICE 进入客服 Subgraph
    - WORK_ORDER 进入维修 Subgraph（M5 AGENT-002）
    - COLLECTION 在 M7 实现
    - ORCHESTRATOR 只有 payload 显式包含 targetAgentType=CUSTOMER_SERVICE 时才允许进入
    """
    graph: StateGraph[OrchestratorState] = StateGraph(OrchestratorState)

    # 添加节点
    cs_subgraph = _build_customer_service_subgraph(model_gateway, tool_executor)
    wo_subgraph = _build_repair_subgraph(model_gateway, tool_executor)
    col_subgraph = _build_collection_subgraph(model_gateway, tool_executor)
    graph.add_node("customer_service", cs_subgraph)
    graph.add_node("work_order", wo_subgraph)
    graph.add_node("collection", col_subgraph)
    graph.add_node("create_recovery_work_item", create_recovery_work_item)

    # 条件边：按 agentType 路由
    graph.add_conditional_edges(
        START,
        route_by_agent_type,
        {
            "customer_service": "customer_service",
            "work_order": "work_order",
            "collection": "collection",
            "create_recovery_work_item": "create_recovery_work_item",
        },
    )

    # 条件边：客服完成后，ROUTE_TO_COLLECTION 路由到催缴 Subgraph
    graph.add_conditional_edges(
        "customer_service",
        route_after_customer_service,
        {
            "collection": "collection",
            "end": END,
        },
    )
    graph.add_edge("work_order", END)
    graph.add_edge("collection", END)
    graph.add_edge("create_recovery_work_item", END)

    return graph


def _build_customer_service_subgraph(
    model_gateway: ModelGatewayClient,
    tool_executor: ToolExecutor,
) -> Any:
    """构建客服 Subgraph 包装函数。"""

    async def customer_service_node(state: OrchestratorState) -> dict[str, object]:
        """客服 Subgraph 节点。"""
        logger.info("customer_service_node agent_run_id=%s", state.get("agent_run_id"))

        cs_graph = build_customer_service_graph(model_gateway, tool_executor)
        compiled_cs_graph = cs_graph.compile()

        cs_state: CustomerServiceState = {
            "agent_run_id": state.get("agent_run_id", ""),
            "tenant_id": state.get("tenant_id", ""),
            "community_id": state.get("community_id", ""),
            "conversation_id": state.get("conversation_id", ""),
            "message_id": state.get("message_id", ""),
            "correlation_id": state.get("correlation_id", ""),
            "payload_version": state.get("payload_version", "agent-run-v1"),
            "raw_message": state.get("raw_message", ""),
            "sender_type": state.get("sender_type", ""),
            "channel": state.get("channel", ""),
        }

        result = await compiled_cs_graph.ainvoke(cs_state)

        return {
            "current_subgraph": "customer_service",
            "current_node": result.get("current_node", ""),
            "state_version": result.get("state_version", 0),
            "last_error_code": result.get("last_error_code", ""),
            "escalation_reason": result.get("escalation_reason", ""),
            "action_plan": result.get("action_plan", ""),
            "collection_handoff_attempted": result.get("collection_handoff_attempted", False),
            "collection_handoff_completed": result.get("collection_handoff_completed", False),
        }

    return customer_service_node


def _build_repair_subgraph(
    model_gateway: ModelGatewayClient,
    tool_executor: ToolExecutor,
) -> Any:
    """构建维修 Subgraph 包装函数（M5 AGENT-002）。"""

    async def work_order_node(state: OrchestratorState) -> dict[str, object]:
        """维修 Subgraph 节点。"""
        logger.info("work_order_node agent_run_id=%s work_order_id=%s",
                     state.get("agent_run_id"), state.get("work_order_id"))

        repair_graph = build_repair_graph(model_gateway, tool_executor)
        compiled_repair_graph = repair_graph.compile()

        repair_state: RepairState = {
            "agent_run_id": state.get("agent_run_id", ""),
            "tenant_id": state.get("tenant_id", ""),
            "community_id": state.get("community_id", ""),
            "work_order_id": state.get("work_order_id", ""),
            "correlation_id": state.get("correlation_id", ""),
            "payload_version": state.get("payload_version", "agent-run-v1"),
        }

        result = await compiled_repair_graph.ainvoke(repair_state)

        return {
            "current_subgraph": "repair",
            "current_node": result.get("current_node", ""),
            "state_version": result.get("state_version", 0),
            "last_error_code": result.get("last_error_code", ""),
        }

    return work_order_node


def _build_collection_subgraph(
    model_gateway: ModelGatewayClient,
    tool_executor: ToolExecutor,
) -> Any:
    """构建财务追缴 Subgraph 包装函数（M7 AGENT-003）。"""

    async def collection_node(state: OrchestratorState) -> dict[str, object]:
        """财务追缴 Subgraph 节点。"""
        logger.info("collection_node agent_run_id=%s", state.get("agent_run_id"))

        col_graph = build_collection_graph(model_gateway, tool_executor)
        compiled_col_graph = col_graph.compile()

        col_state: CollectionState = {
            "agent_run_id": state.get("agent_run_id", ""),
            "tenant_id": state.get("tenant_id", ""),
            "community_id": state.get("community_id", ""),
            "conversation_id": state.get("conversation_id", ""),
            "message_id": state.get("message_id", ""),
            "raw_message": state.get("raw_message", ""),
            "correlation_id": state.get("correlation_id", ""),
            "payload_version": state.get("payload_version", "agent-run-v1"),
            "owner_account_id": state.get("owner_account_id", ""),
            "unit_id": state.get("unit_id", ""),
        }

        result = await compiled_col_graph.ainvoke(col_state)

        return {
            "current_subgraph": "collection",
            "current_node": result.get("current_node", ""),
            "state_version": result.get("state_version", 0),
            "last_error_code": result.get("last_error_code", ""),
        }

    return collection_node
