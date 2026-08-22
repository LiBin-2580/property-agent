"""Orchestrator 顶层图。

P006-M4-4b 步骤 3：按 Spec §7 接线客服 Subgraph 和 M4 人工降级路由。
"""

from __future__ import annotations

import logging
from typing import Any

from langgraph.graph import END, START, StateGraph

from agents.customerservice.graph import build_customer_service_graph
from agents.customerservice.state import CustomerServiceState
from model_gateway.client import ModelGatewayClient
from orchestrator.routing import route_by_agent_type
from orchestrator.state import OrchestratorState
from tool_client.tools import ToolExecutor

logger = logging.getLogger("orchestrator.graph")


async def create_recovery_work_item(state: OrchestratorState) -> dict[str, object]:
    """创建 AGENT_RECOVERY 人工任务。

    Spec §7.1：未知 agentType、未知 actionPlan 和未来 Subgraph 名称统一创建人工任务。
    """
    logger.info("create_recovery_work_item agent_run_id=%s", state.get("agent_run_id"))

    # 这里只是占位，实际实现在 RuntimeService 中
    return {
        "last_error_code": "UNSUPPORTED_AGENT_TYPE",
        "escalation_reason": f"M4 阶段不支持 {state.get('agent_type', '')} 类型",
    }


def build_orchestrator_graph(
    model_gateway: ModelGatewayClient,
    tool_executor: ToolExecutor,
) -> StateGraph[OrchestratorState]:
    """构建顶层 Orchestrator 图。

    Spec §7.1：
    - CUSTOMER_SERVICE 进入客服 Subgraph
    - WORK_ORDER、COLLECTION 在 4b 不执行真实业务图，统一创建人工任务
    - ORCHESTRATOR 只有 payload 显式包含 targetAgentType=CUSTOMER_SERVICE 时才允许进入
    """
    graph: StateGraph[OrchestratorState] = StateGraph(OrchestratorState)

    # 添加节点
    cs_subgraph = _build_customer_service_subgraph(model_gateway, tool_executor)
    graph.add_node("customer_service", cs_subgraph)
    graph.add_node("create_recovery_work_item", create_recovery_work_item)

    # 条件边：按 agentType 路由
    graph.add_conditional_edges(
        START,
        route_by_agent_type,
        {
            "customer_service": "customer_service",
            "create_recovery_work_item": "create_recovery_work_item",
        },
    )

    # 固定边：customer_service → END
    graph.add_edge("customer_service", END)

    # 固定边：create_recovery_work_item → END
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

        # 构建客服 Subgraph
        cs_graph = build_customer_service_graph(model_gateway, tool_executor)
        compiled_cs_graph = cs_graph.compile()

        # 转换状态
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

        # 执行客服 Subgraph
        result = await compiled_cs_graph.ainvoke(cs_state)

        # 返回结果
        return {
            "current_subgraph": "customer_service",
            "current_node": result.get("current_node", ""),
            "state_version": result.get("state_version", 0),
            "last_error_code": result.get("last_error_code", ""),
            "escalation_reason": result.get("escalation_reason", ""),
        }

    return customer_service_node
