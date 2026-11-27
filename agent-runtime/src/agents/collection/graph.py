"""财务追缴 Agent Subgraph 图定义（AGENT-003）。

M7-6：10 个节点，确定性门禁，条件路由。
"""

from __future__ import annotations

import logging

from langgraph.graph import END, StateGraph

from agents.collection.nodes import (
    create_human_work_item,
    finalize,
    lookup_collection_wiki,
    model_identify,
    normalize_input,
    pause_dispute,
    query_context,
    record_promise,
    request_letter_approval,
    suggest_recovery,
    validate,
)
from agents.collection.routing import route_decision
from agents.collection.state import CollectionState
from model_gateway.client import StructuredGateway
from tool_client.tools import ToolExecutor

logger = logging.getLogger("collection.graph")


def build_collection_graph(
    model_gateway: StructuredGateway,
    tool_executor: ToolExecutor,
) -> StateGraph[CollectionState]:
    """构建财务追缴 Subgraph。"""
    graph: StateGraph[CollectionState] = StateGraph(CollectionState)

    # 节点注册
    graph.add_node("normalize_input", normalize_input)

    async def _query_context(state: CollectionState) -> dict[str, object]:
        return await query_context(state, tool_executor)

    async def _lookup_collection_wiki(state: CollectionState) -> dict[str, object]:
        return await lookup_collection_wiki(state, model_gateway, tool_executor)

    async def _model_identify(state: CollectionState) -> dict[str, object]:
        return await model_identify(state, model_gateway)

    async def _record_promise(state: CollectionState) -> dict[str, object]:
        return await record_promise(state, tool_executor)

    async def _pause_dispute(state: CollectionState) -> dict[str, object]:
        return await pause_dispute(state, tool_executor)

    async def _suggest_recovery(state: CollectionState) -> dict[str, object]:
        return await suggest_recovery(state, tool_executor)

    async def _request_letter_approval(state: CollectionState) -> dict[str, object]:
        return await request_letter_approval(state, tool_executor)

    async def _create_human_work_item(state: CollectionState) -> dict[str, object]:
        return await create_human_work_item(state, tool_executor)

    graph.add_node("query_context", _query_context)
    graph.add_node("lookup_collection_wiki", _lookup_collection_wiki)
    graph.add_node("model_identify", _model_identify)
    graph.add_node("validate", validate)
    graph.add_node("record_promise", _record_promise)
    graph.add_node("pause_dispute", _pause_dispute)
    graph.add_node("suggest_recovery", _suggest_recovery)
    graph.add_node("request_letter_approval", _request_letter_approval)
    graph.add_node("create_human_work_item", _create_human_work_item)
    graph.add_node("finalize", finalize)

    # 入口
    graph.set_entry_point("normalize_input")

    # 固定边：normalize_input → query_context → lookup_collection_wiki → model_identify
    graph.add_edge("normalize_input", "query_context")
    graph.add_edge("query_context", "lookup_collection_wiki")
    graph.add_edge("lookup_collection_wiki", "model_identify")

    # 固定边：model_identify → validate
    graph.add_edge("model_identify", "validate")

    # 条件边：validate → route_decision（门禁 + 决策路由）
    graph.add_conditional_edges(
        "validate",
        route_decision,
        {
            "record_promise": "record_promise",
            "pause_dispute": "pause_dispute",
            "suggest_recovery": "suggest_recovery",
            "request_letter_approval": "request_letter_approval",
            "create_human_work_item": "create_human_work_item",
        },
    )

    # 固定边：所有动作节点 → finalize
    graph.add_edge("record_promise", "finalize")
    graph.add_edge("pause_dispute", "finalize")
    graph.add_edge("suggest_recovery", "finalize")
    graph.add_edge("request_letter_approval", "finalize")
    graph.add_edge("create_human_work_item", "finalize")

    # 固定边：finalize → END
    graph.add_edge("finalize", END)

    return graph
