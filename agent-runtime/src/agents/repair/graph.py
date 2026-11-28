"""维修 Agent Subgraph 图定义（AGENT-002）。

Agent Spec §7：查询上下文 → 模型分类/推荐 → 校验 → 分类记录 → 三分支派单 → finalize。
"""

from __future__ import annotations

import logging

from langgraph.graph import END, StateGraph

from agents.repair.nodes import (
    auto_assign,
    classify_and_recommend,
    classify_work_order,
    create_human_task,
    finalize,
    lookup_repair_wiki,
    normalize_input,
    query_work_order_context,
    read_repair_images,
    request_approval,
    validate_decision_node,
)
from agents.repair.routing import route_after_context, route_assignment_decision
from agents.repair.state import RepairState
from model_gateway.client import StructuredGateway
from tool_client.tools import ToolExecutor

logger = logging.getLogger("repair.graph")


def build_repair_graph(
    model_gateway: StructuredGateway,
    tool_executor: ToolExecutor,
) -> StateGraph[RepairState]:
    """构建维修 Subgraph。

    Agent Spec §7.5：固定主流程如下，条件分支通过 add_conditional_edges 表达。
    """
    graph: StateGraph[RepairState] = StateGraph(RepairState)

    # 节点注册（async 节点用 async def 包装）
    graph.add_node("normalize_input", normalize_input)

    async def _query_context(state: RepairState) -> dict[str, object]:
        return await query_work_order_context(state, tool_executor)

    async def _lookup_repair_wiki(state: RepairState) -> dict[str, object]:
        return await lookup_repair_wiki(state, model_gateway, tool_executor)

    async def _classify_and_recommend(state: RepairState) -> dict[str, object]:
        images = (
            await read_repair_images(state, tool_executor)
            if getattr(model_gateway, "repair_vision_enabled", False) is True else ()
        )
        return await classify_and_recommend(state, model_gateway, images)

    async def _classify_work_order(state: RepairState) -> dict[str, object]:
        return await classify_work_order(state, tool_executor)

    async def _auto_assign(state: RepairState) -> dict[str, object]:
        return await auto_assign(state, tool_executor)

    async def _request_approval(state: RepairState) -> dict[str, object]:
        return await request_approval(state, tool_executor)

    async def _create_human_task(state: RepairState) -> dict[str, object]:
        return await create_human_task(state, tool_executor)

    graph.add_node("query_work_order_context", _query_context)
    graph.add_node("lookup_repair_wiki", _lookup_repair_wiki)
    graph.add_node("classify_and_recommend", _classify_and_recommend)
    graph.add_node("validate_decision", validate_decision_node)
    graph.add_node("classify_work_order", _classify_work_order)
    graph.add_node("auto_assign", _auto_assign)
    graph.add_node("request_approval", _request_approval)
    graph.add_node("create_human_task", _create_human_task)
    graph.add_node("finalize", finalize)

    # 入口
    graph.set_entry_point("normalize_input")

    # 固定边：normalize_input → query_work_order_context
    graph.add_edge("normalize_input", "query_work_order_context")

    # 上下文失败直接结束；成功先经 3.0s 软超时 Wiki 检索再分类，禁止跳过上下文猜测。
    graph.add_conditional_edges(
        "query_work_order_context",
        route_after_context,
        {
            "classify_and_recommend": "lookup_repair_wiki",
            "finalize": "finalize",
        },
    )

    # 固定边：lookup_repair_wiki → classify_and_recommend（软降级永不阻断）
    graph.add_edge("lookup_repair_wiki", "classify_and_recommend")

    # 固定边：classify_and_recommend → validate_decision
    graph.add_edge("classify_and_recommend", "validate_decision")

    graph.add_conditional_edges(
        "validate_decision",
        lambda state: "finalize" if state.get("last_error_code") == "MODEL_CALL_FAILED"
        else "classify_work_order",
        {"classify_work_order": "classify_work_order", "finalize": "finalize"},
    )

    # 条件边：classify_work_order → route_assignment_decision（再决定派单）
    graph.add_conditional_edges(
        "classify_work_order",
        route_assignment_decision,
        {
            "auto_assign": "auto_assign",
            "request_approval": "request_approval",
            "create_human_task": "create_human_task",
            "finalize": "finalize",
        },
    )

    # The Java gate may reject an assignment after the candidate's load changed.
    graph.add_conditional_edges(
        "auto_assign",
        lambda state: "request_approval" if state.get("last_error_code") == "STATE_CONFLICT"
        else "finalize",
        {"request_approval": "request_approval", "finalize": "finalize"},
    )
    graph.add_edge("request_approval", "finalize")
    graph.add_edge("create_human_task", "finalize")

    # 固定边：finalize → END
    graph.add_edge("finalize", END)

    return graph
