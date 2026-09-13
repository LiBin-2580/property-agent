"""Orchestrator 路由函数（纯函数，无 IO）。

P006-M4-4b 步骤 3：实现顶层路由逻辑，与 Spec §7 对齐。
"""

from __future__ import annotations

import logging

logger = logging.getLogger("orchestrator.routing")


def route_by_agent_type(state: dict[str, object]) -> str:
    """按 agentType 路由到对应 Subgraph。

    Spec §7.1：
    - CUSTOMER_SERVICE 进入客服 Subgraph
    - WORK_ORDER、COLLECTION 在 4b 不执行真实业务图，统一创建人工任务
    - ORCHESTRATOR 只有 payload 显式包含 targetAgentType=CUSTOMER_SERVICE 时才允许进入
    """
    agent_type = str(state.get("agent_type", ""))
    target_agent_type = str(state.get("target_agent_type", ""))

    logger.info(
        "route_by_agent_type agent_type=%s target_agent_type=%s",
        agent_type,
        target_agent_type,
    )

    if agent_type == "CUSTOMER_SERVICE":
        return "customer_service"
    elif agent_type == "WORK_ORDER":
        # M5 维修 Agent Subgraph（AGENT-002）
        return "work_order"
    elif agent_type == "ORCHESTRATOR":
        # 只有显式指定 CUSTOMER_SERVICE 时才进入
        if target_agent_type == "CUSTOMER_SERVICE":
            return "customer_service"
        else:
            return "create_recovery_work_item"
    elif agent_type == "COLLECTION":
        # M7 财务追缴 Agent Subgraph（AGENT-003）
        return "collection"
    else:
        # 未知 agentType，创建人工任务
        return "create_recovery_work_item"


def route_by_action_plan(state: dict[str, object]) -> str:
    """按 actionPlan 路由（客服 Subgraph 内部使用）。

    Spec §6.3：M4 阶段 ROUTE_TO_REPAIR/ROUTE_TO_COLLECTION 统一创建人工任务。
    """
    action_plan = str(state.get("action_plan", ""))
    writes_allowed = state.get("writes_allowed", False)

    logger.info(
        "route_by_action_plan action_plan=%s writes_allowed=%s",
        action_plan,
        writes_allowed,
    )

    if not writes_allowed:
        return "create_work_item"

    if action_plan == "ANSWER":
        return "knowledge_search"
    elif action_plan == "CLARIFY":
        return "compose_clarify"
    elif action_plan == "ROUTE_TO_REPAIR":
        # M5 维修 Subgraph
        return "create_work_item"
    elif action_plan == "ROUTE_TO_COLLECTION":
        # M7 财务追缴 Agent Subgraph
        return "route_to_collection"
    else:
        return "create_work_item"


def route_after_customer_service(state: dict[str, object]) -> str:
    """客服 Subgraph 完成后路由（Orchestrator 层）。

    Spec §7.1：ROUTE_TO_COLLECTION 时路由到财务追缴 Subgraph，
    其他情况直接结束。
    """
    action_plan = str(state.get("action_plan", ""))

    logger.info(
        "route_after_customer_service action_plan=%s",
        action_plan,
    )

    handoff_attempted = state.get("collection_handoff_attempted", False)
    if action_plan == "ROUTE_TO_COLLECTION" and not handoff_attempted:
        return "collection"
    else:
        return "end"
