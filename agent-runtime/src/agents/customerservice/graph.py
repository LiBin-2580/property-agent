"""客服 Agent Subgraph 图定义。

P006-M4-4b 步骤 2：构建客服 Subgraph，按 Spec §6.1 节点顺序组装。
P018：咨询分支升级为受控两步式 LLM Wiki 导航，`reply_message` 之后按
发送结果条件路由（TOCTOU 409 转人工，接管/暂停不重复建单）。
"""

from __future__ import annotations

import logging

from langgraph.graph import END, StateGraph

from agents.customerservice.nodes import (
    classify_intent,
    compose_clarify,
    create_work_item,
    create_work_order_from_conversation,
    finalize,
    handoff_collection,
    normalize_input,
    query_context,
    reply_message,
    validate_decision_node,
)
from agents.customerservice.routing import route_action, route_after_reply_message
from agents.customerservice.state import CustomerServiceState
from agents.customerservice.wiki import compose_answer, wiki_navigate
from model_gateway.client import StructuredGateway
from tool_client.tools import ToolExecutor

logger = logging.getLogger("customerservice.graph")


def build_customer_service_graph(
    model_gateway: StructuredGateway,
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

    async def _wiki_navigate(state: CustomerServiceState) -> dict[str, object]:
        return await wiki_navigate(state, model_gateway, tool_executor)

    async def _compose_answer(state: CustomerServiceState) -> dict[str, object]:
        return await compose_answer(state, model_gateway, tool_executor)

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
    graph.add_node("wiki_navigate", _wiki_navigate)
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
            "wiki_navigate": "wiki_navigate",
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

    # Step 1 目录无命中/超时/非法 pageId 时带缺口原因转人工；
    # 命中后 Step 2 在同一节点内读取真实章节并作答（章节正文不进入 State）。
    graph.add_conditional_edges(
        "wiki_navigate",
        lambda state: (
            "compose_answer"
            if state.get("wiki_candidate_page_ids")
            else "create_work_item"
        ),
        {
            "compose_answer": "compose_answer",
            "create_work_item": "create_work_item",
        },
    )

    # 依据不足或引用非法时空回复内容，直接转人工。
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

    # P018 条件边：发送成功/接管暂停进 finalize；TOCTOU 409 等拒绝转人工。
    graph.add_conditional_edges(
        "reply_message",
        route_after_reply_message,
        {
            "finalize": "finalize",
            "create_work_item": "create_work_item",
        },
    )

    # 固定边：create_work_item → finalize
    graph.add_edge("create_work_item", "finalize")

    # 固定边：create_work_order → finalize
    graph.add_edge("create_work_order", "finalize")

    # 固定边：finalize → END
    graph.add_edge("finalize", END)

    return graph
