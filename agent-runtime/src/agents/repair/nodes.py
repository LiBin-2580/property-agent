"""维修 Agent 节点实现（AGENT-002）。

Agent Spec §7：查询上下文、模型分类/推荐、校验、三分支派单、finalize。
"""

from __future__ import annotations

import json
import logging
from functools import lru_cache
from pathlib import Path
from typing import Any

from agents.internal_wiki import lookup_internal_wiki
from agents.repair.schemas import AssignmentDecision, WorkOrderDecisionSchemaV1
from agents.repair.state import RepairState
from model_gateway.client import StructuredGateway
from tool_client.schemas import (
    AgentAutoAssignRequest,
    AgentClassifyWorkOrderRequest,
    AgentCreateWorkItemRequest,
    AgentRequestApprovalRequest,
    WorkOrderContextQueryRequest,
)
from tool_client.tools import ToolExecutor

logger = logging.getLogger("repair.nodes")

PROMPT_VERSION = "wo-v2"
SCHEMA_VERSION = "agent-output-schema-v1"
_MAX_DESCRIPTION_CHARS = 1000
_REPAIR_PROMPT_PATH = Path(__file__).parent / "prompts" / "wo-v2.txt"


@lru_cache(maxsize=2)
def _repair_system_prompt() -> str:
    return _REPAIR_PROMPT_PATH.read_text(encoding="utf-8")


async def normalize_input(state: RepairState) -> dict[str, Any]:
    """规范化输入：校验工单 ID。"""
    logger.info("normalize_input agent_run_id=%s", state.get("agent_run_id"))

    work_order_id = state.get("work_order_id", "")
    if not work_order_id:
        return {
            "last_error_code": "MISSING_WORK_ORDER_ID",
            "current_node": "normalize_input",
        }

    return {
        "state_version": 1,
        "current_node": "normalize_input",
        "current_subgraph": "repair",
        "model_call_count": 0,
        "prompt_version": PROMPT_VERSION,
        "schema_version": SCHEMA_VERSION,
        "context_status": "PENDING",
    }


async def query_work_order_context(
    state: RepairState,
    tool_executor: ToolExecutor,
) -> dict[str, Any]:
    """查询工单上下文（L1 只读）。

    Agent Spec §7.5 第一步：query-work-order-context。
    """
    logger.info("query_work_order_context work_order_id=%s", state.get("work_order_id"))

    agent_run_id = state.get("agent_run_id", "")
    request = WorkOrderContextQueryRequest(workOrderId=state.get("work_order_id", ""))
    result = await tool_executor.query_work_order_context(request, agent_run_id=agent_run_id)

    if result.outcome.value != "EXECUTED":
        return {
            "context_status": "FAILED",
            "last_tool_name": "query-work-order-context",
            "last_tool_outcome": result.outcome.value,
            "last_error_code": (result.error or {}).get("code") or "CONTEXT_QUERY_FAILED",
            "current_node": "query_work_order_context",
        }

    data: dict[str, Any] = result.result or {}
    work_order: dict[str, Any] = data.get("workOrder", {})

    return {
        "context_status": "SUCCESS",
        "work_order_status": work_order.get("status", ""),
        "work_order_risk_level": work_order.get("riskLevel", ""),
        "work_order_version": str(work_order.get("version", "0")),
        "work_order_no": work_order.get("no", ""),
        "work_order_description": work_order.get("description", ""),
        "valid_candidates": data.get("validCandidates", []),
        "rejected_repairer_ids": data.get("rejectedRepairerIds", []),
        "last_tool_name": "query-work-order-context",
        "last_tool_outcome": result.outcome.value,
        "tool_result_ref": str(result.requestId),
        "current_node": "query_work_order_context",
    }


async def lookup_repair_wiki(
    state: RepairState,
    model_gateway: StructuredGateway,
    tool_executor: ToolExecutor,
) -> dict[str, Any]:
    """P018 Phase 3：3.0 秒软超时单步检索 REPAIR 受众 Wiki，失败静默降级不阻断派单。"""
    query_parts = [
        str(state.get("work_order_no", "")),
        str(state.get("work_order_description", "")),
    ]
    query_text = " ".join(part for part in query_parts if part).strip() or "物业报修工单"
    lookup = await lookup_internal_wiki(
        audience="REPAIR",
        query_text=query_text,
        agent_run_id=state.get("agent_run_id", ""),
        model_gateway=model_gateway,
        tool_executor=tool_executor,
    )
    return {
        "wiki_context_pages": lookup.pages,
        "wiki_outcome": lookup.outcome,
        "wiki_page_ids": lookup.page_ids,
        "wiki_latency_ms": lookup.latency_ms,
        "model_call_count": state.get("model_call_count", 0) + (1 if lookup.model_called else 0),
        "current_node": "lookup_repair_wiki",
    }


async def classify_and_recommend(
    state: RepairState,
    model_gateway: StructuredGateway,
) -> dict[str, Any]:
    """调用模型进行分类和推荐（wo-v2 Prompt，修复 description 透传并隔离注入 REPAIR Wiki）。"""
    logger.info("classify_and_recommend work_order_id=%s", state.get("work_order_id"))

    system_prompt = _repair_system_prompt()

    user_payload = json.dumps(
        {
            "workOrderNo": state.get("work_order_no", ""),
            "description": str(state.get("work_order_description", ""))[:_MAX_DESCRIPTION_CHARS],
            "status": state.get("work_order_status", ""),
            "validCandidates": state.get("valid_candidates", []),
            "rejectedRepairerIds": state.get("rejected_repairer_ids", []),
            "wikiReferencePages": state.get("wiki_context_pages", []),
        },
        ensure_ascii=False,
    )

    try:
        from model_gateway.schemas import ModelMessage, StructuredRequest

        request = StructuredRequest(
            messages=[
                ModelMessage(role="system", content=system_prompt),
                ModelMessage(role="user", content=user_payload),
            ],
            prompt_version=PROMPT_VERSION,
            schema_version=SCHEMA_VERSION,
        )

        response = await model_gateway.chat_structured(
            request,
            agent_run_id=state.get("agent_run_id", ""),
        )

        parsed = json.loads(response.content)
        output = WorkOrderDecisionSchemaV1(**parsed)

        return {
            "category": output.category,
            "risk_level": output.riskLevel.value,
            "l3_reason": output.l3Reason or "",
            "recommended_repairer_id": output.recommendedRepairerId or "",
            "recommendation_reason": output.recommendationReason,
            "assignment_decision": output.assignmentDecision.value,
            "confidence": output.confidence,
            "model_call_count": state.get("model_call_count", 0) + 1,
            "current_node": "classify_and_recommend",
        }

    except Exception as ex:
        logger.warning("classify_and_recommend_failed error=%s", ex)
        return {
            "last_error_code": "MODEL_CALL_FAILED",
            "current_node": "classify_and_recommend",
        }


async def validate_decision_node(state: RepairState) -> dict[str, Any]:
    """校验模型输出决策。

    Agent Spec §7.5：校验 L3 清单、派单条件、推荐人员有效性。
    L3 安全网：对工单描述执行 check_l3_risk 确定性关键词匹配，
    命中时强制覆盖 assignmentDecision=HUMAN_TASK、riskLevel=L3_RISK。
    """
    logger.info("validate_decision agent_run_id=%s", state.get("agent_run_id"))

    from agents.repair.routing import check_l3_risk, validate_decision

    category = state.get("category", "")
    risk_level = state.get("risk_level", "")
    assignment_decision = state.get("assignment_decision", "")
    l3_reason = state.get("l3_reason") or None
    recommended_id = state.get("recommended_repairer_id") or None
    confidence = state.get("confidence", 0.0)
    candidates = state.get("valid_candidates", [])
    rejected = state.get("rejected_repairer_ids", [])

    # L3 安全网：对工单描述执行确定性关键词匹配
    description = state.get("work_order_description", "")
    is_l3, matched_keyword = check_l3_risk(description)
    if is_l3:
        logger.warning(
            "l3_safety_net_hit keyword=%s work_order_id=%s",
            matched_keyword,
            state.get("work_order_id"),
        )
        risk_level = "L3_RISK"
        assignment_decision = "HUMAN_TASK"
        if not l3_reason:
            l3_reason = f"L3 安全网命中关键词: {matched_keyword}"

    is_valid, error_reason = validate_decision(
        category, risk_level, assignment_decision,
        l3_reason, recommended_id, confidence,
        candidates, rejected,
    )

    if not is_valid:
        logger.warning("validate_decision_failed reason=%s", error_reason)
        # L3 → HUMAN_TASK；其他 → REQUEST_APPROVAL
        safe_decision = (
            AssignmentDecision.HUMAN_TASK
            if risk_level == "L3_RISK"
            else AssignmentDecision.REQUEST_APPROVAL
        )
        return {
            "last_error_code": "DECISION_VALIDATION_FAILED",
            "assignment_decision": safe_decision,
            "risk_level": risk_level,
            "l3_reason": l3_reason,
            "current_node": "validate_decision",
        }

    return {
        "current_node": "validate_decision",
        "risk_level": risk_level,
        "assignment_decision": assignment_decision,
        "l3_reason": l3_reason,
    }


async def classify_work_order(
    state: RepairState,
    tool_executor: ToolExecutor,
) -> dict[str, Any]:
    """调用 classify-work-order 工具（L1 写，分类与派单拆开）。

    Agent Spec §7.5：先分类记录，再决定派单。
    """
    logger.info("classify_work_order work_order_id=%s", state.get("work_order_id"))

    agent_run_id = state.get("agent_run_id", "")
    request = AgentClassifyWorkOrderRequest(
        workOrderId=state.get("work_order_id", ""),
        category=state.get("category", ""),
        riskLevel=state.get("risk_level", ""),
        l3Reason=state.get("l3_reason") or None,
        recommendedRepairerId=state.get("recommended_repairer_id") or None,
        recommendationReason=state.get("recommendation_reason", ""),
        confidence=state.get("confidence", 0.0),
        targetVersion=state.get("work_order_version", "0"),
    )

    result = await tool_executor.classify_work_order(request, agent_run_id=agent_run_id)

    next_version = state.get("work_order_version", "0")
    if result.outcome.value == "EXECUTED":
        next_version = str(int(next_version) + 1)

    return {
        "work_order_version": next_version,
        "last_tool_name": "classify-work-order",
        "last_tool_outcome": result.outcome.value,
        "tool_result_ref": str(result.requestId),
        "last_error_code": result.error.get("code", "") if result.error else "",
        "current_node": "classify_work_order",
    }


async def auto_assign(
    state: RepairState,
    tool_executor: ToolExecutor,
) -> dict[str, Any]:
    """调用 auto-assign-work-order 工具（L1 写，自动派单）。

    Agent Spec §7.5：NORMAL + 唯一匹配 + 推荐一致时自动派单。
    """
    logger.info("auto_assign work_order_id=%s repairer=%s",
                state.get("work_order_id"), state.get("recommended_repairer_id"))

    agent_run_id = state.get("agent_run_id", "")
    request = AgentAutoAssignRequest(
        workOrderId=state.get("work_order_id", ""),
        repairerId=state.get("recommended_repairer_id", ""),
        reason=state.get("recommendation_reason", ""),
        targetVersion=state.get("work_order_version", "0"),
    )

    result = await tool_executor.auto_assign_work_order(request, agent_run_id=agent_run_id)

    return {
        "last_tool_name": "auto-assign-work-order",
        "last_tool_outcome": result.outcome.value,
        "tool_result_ref": str(result.requestId),
        "last_error_code": result.error.get("code", "") if result.error else "",
        "current_node": "auto_assign",
    }


async def request_approval(
    state: RepairState,
    tool_executor: ToolExecutor,
) -> dict[str, Any]:
    """调用 request-approval 工具（L2 写，创建审批请求）。

    Agent Spec §7.5：EMERGENCY / 多候选冲突 / 无人可派 / 低置信度时创建审批。
    """
    logger.info("request_approval work_order_id=%s", state.get("work_order_id"))

    agent_run_id = state.get("agent_run_id", "")
    request = AgentRequestApprovalRequest(
        actionType="WORK_ORDER_ASSIGNMENT",
        targetType="workOrder",
        targetId=state.get("work_order_id", ""),
        reason=state.get("recommendation_reason", "维修 Agent 派单审批"),
        expectedSideEffects=None,
        previousRequestId=None,
        targetVersion=state.get("work_order_version", "0"),
        payload=None,
    )

    result = await tool_executor.request_approval(request, agent_run_id=agent_run_id)

    approval_id = None
    if result.result:
        approval_id = result.result.get("approvalRequestId")

    return {
        "last_tool_name": "request-approval",
        "last_tool_outcome": result.outcome.value,
        "tool_result_ref": str(result.requestId),
        "approval_request_id": approval_id or "",
        "last_error_code": result.error.get("code", "") if result.error else "",
        "current_node": "request_approval",
    }


async def create_human_task(
    state: RepairState,
    tool_executor: ToolExecutor,
) -> dict[str, Any]:
    """调用 create-work-item 工具（L3，L3 高风险转人工）。

    Agent Spec §7.4：L3 只创建人工任务，不自动派单。
    """
    logger.info("create_human_task work_order_id=%s l3_reason=%s",
                state.get("work_order_id"), state.get("l3_reason"))

    agent_run_id = state.get("agent_run_id", "")
    summary = (
        f"L3 高风险报修: {state.get('l3_reason', '')} | "
        f"工单: {state.get('work_order_no', '')} | "
        f"分类: {state.get('category', '')}"
    )

    request = AgentCreateWorkItemRequest(
        type="L3_CASE",
        objectId=state.get("work_order_id", ""),
        summary=summary,
    )

    result = await tool_executor.create_work_item(request, agent_run_id=agent_run_id)

    work_item_id = None
    if result.result:
        work_item_id = result.result.get("workItemId")

    return {
        "last_tool_name": "create-work-item",
        "last_tool_outcome": result.outcome.value,
        "tool_result_ref": str(result.requestId),
        "work_item_id": work_item_id or "",
        "current_node": "create_human_task",
    }


async def finalize(state: RepairState) -> dict[str, Any]:
    """写入最小 Checkpoint 摘要。"""
    logger.info("finalize agent_run_id=%s decision=%s outcome=%s",
                state.get("agent_run_id"), state.get("assignment_decision"),
                state.get("last_tool_outcome"))

    return {
        "current_node": "finalize",
        "state_version": state.get("state_version", 0) + 1,
    }
