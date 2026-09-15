"""客服 Agent Subgraph 图定义。

P006-M4-4b 步骤 2：构建客服 Subgraph，按 Spec §6.1 节点顺序组装。
"""

from __future__ import annotations

import logging

from langgraph.graph import END, StateGraph

from agents.customerservice.nodes import (
    classify_intent,
    compose_answer,
    compose_clarify,
    create_work_item,
    create_work_order_from_conversation,
    finalize,
    handoff_collection,
    knowledge_search,
    normalize_input,
    query_context,
    reply_message,
    validate_decision_node,
)
from agents.customerservice.routing import route_action
from agents.customerservice.state import CustomerServiceState
from model_gateway.client import ModelGatewayClient
from tool_client.tools import ToolExecutor

logger = logging.getLogger("customerservice.graph")


def build_customer_service_graph(
    model_gateway: ModelGatewayClient,
    tool_executor: ToolExecutor,
) -> StateGraph[CustomerServiceState]:
    """构建客服 Subgraph。

    Spec §6.1：固定主流程如下，条件分支只能通过 add_conditional_edges 表达。
    """
    graph: StateGraph[CustomerServiceState] = StateGraph(CustomerServiceState)

    # 添加节点（async 节点必须用 async def 包装，不能用 lambda——lambda 不是 async 的，
    # LangGraph ainvoke 时不会自动 await coroutine，会报 INVALID_GRAPH_NODE_RETURN_VALUE）
    graph.add_node("normalize_input", normalize_input)

    async def _query_context(state: CustomerServiceState) -> dict[str, object]:
        return await query_context(state, tool_executor)

    async def _classify_intent(state: CustomerServiceState) -> dict[str, object]:
        return await classify_intent(state, model_gateway)

    async def _knowledge_search(state: CustomerServiceState) -> dict[str, object]:
        return await knowledge_search(state, tool_executor)

    async def _compose_answer(state: CustomerServiceState) -> dict[str, object]:
        return await compose_answer(state, model_gateway)

    async def _reply_message(state: CustomerServiceState) -> dict[str, object]:
        return await reply_message(state, tool_executor)

    async def _create_work_item(state: CustomerServiceState) -> dict[str, object]:
        return await create_work_item(state, tool_executor)

    async def _handoff_collection(state: CustomerServiceState) -> dict[str, object]:
        return await handoff_collection(state, tool_executor)

    async def _create_work_order(state: CustomerServiceState) -> dict[str, object]:
        return await create_work_order_from_conversation(state, tool_executor)

    graph.add_node("query_context", _query_context)
    graph.add_node("classify_intent", _classify_intent)
    graph.add_node("validate_decision", validate_decision_node)
    graph.add_node("knowledge_search", _knowledge_search)
    graph.add_node("compose_answer", _compose_answer)
    graph.add_node("compose_clarify", compose_clarify)
    graph.add_node("reply_message", _reply_message)
    graph.add_node("create_work_item", _create_work_item)
    graph.add_node("handoff_collection", _handoff_collection)
    graph.add_node("create_work_order", _create_work_order)
    graph.add_node("finalize", finalize)

    # 设置入口
    graph.set_entry_point("normalize_input")

    # 固定边：normalize_input → query_context
    graph.add_edge("normalize_input", "query_context")

    # 上下文是后续决策的可信前置；读取失败时 fail closed 并转人工。
    graph.add_conditional_edges(
        "query_context",
        lambda state: "classify_intent"
        if state.get("context_status") == "SUCCESS"
        else "create_work_item",
        {
            "classify_intent": "classify_intent",
            "create_work_item": "create_work_item",
        },
    )

    # 固定边：classify_intent → validate_decision
    graph.add_edge("classify_intent", "validate_decision")

    # 条件边：validate_decision → route_action
    graph.add_conditional_edges(
        "validate_decision",
        route_action,
        {
            "knowledge_search": "knowledge_search",
            "compose_clarify": "compose_clarify",
            "create_work_item": "create_work_item",
            "create_work_order": "create_work_order",
            "handoff_collection": "handoff_collection",
            "finalize": "finalize",
        },
    )

    graph.add_conditional_edges(
        "handoff_collection",
        lambda state: (
            "finalize"
            if state.get("collection_handoff_completed")
            else "create_work_item"
        ),
        {
            "finalize": "finalize",
            "create_work_item": "create_work_item",
        },
    )

    # 知识为空/失败时必须转人工，不得进入回答模型或发送伪来源。
    graph.add_conditional_edges(
        "knowledge_search",
        lambda state: "compose_answer" if state.get("knowledge_results") else "create_work_item",
        {
            "compose_answer": "compose_answer",
            "create_work_item": "create_work_item",
        },
    )

    graph.add_conditional_edges(
        "compose_answer",
        lambda state: "reply_message" if state.get("reply_content") else "create_work_item",
        {
            "reply_message": "reply_message",
            "create_work_item": "create_work_item",
        },
    )

    # 固定边：compose_clarify → reply_message
    graph.add_edge("compose_clarify", "reply_message")

    # 固定边：reply_message → finalize
    graph.add_edge("reply_message", "finalize")

    # 固定边：create_work_item → finalize
    graph.add_edge("create_work_item", "finalize")

    # 固定边：create_work_order → finalize
    graph.add_edge("create_work_order", "finalize")

    # 固定边：finalize → END
    graph.add_edge("finalize", END)

    return graph
