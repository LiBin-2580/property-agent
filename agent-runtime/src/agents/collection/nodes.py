"""财务追缴 Agent 节点实现（AGENT-003）。

M7-6：10 个节点——normalize → query_context → model_identify → validate →
record_promise / pause_dispute / suggest_recovery / request_letter_approval /
create_human_work_item → finalize。
"""

from __future__ import annotations

import json
import logging
from pathlib import Path
from typing import Any

from agents.collection.routing import check_gate, validate_dispute, validate_promise
from agents.collection.schemas import CollectionOutputSchemaV1, DecisionType
from agents.collection.state import CollectionState
from model_gateway.client import ModelGatewayClient
from tool_client.tools import ToolExecutor

logger = logging.getLogger("collection.nodes")

PROMPT_VERSION = "col-v1"
SCHEMA_VERSION = "collection-output-schema-v1"


async def normalize_input(state: CollectionState) -> dict[str, Any]:
    """规范化输入：校验对话 ID。"""
    logger.info("normalize_input agent_run_id=%s", state.get("agent_run_id"))
    return {
        "state_version": 1,
        "current_node": "normalize_input",
        "current_subgraph": "collection",
        "model_call_count": 0,
        "prompt_version": PROMPT_VERSION,
        "schema_version": SCHEMA_VERSION,
        "context_status": "PENDING",
        "gate_blocked": False,
        "gate_reason": "",
    }


async def query_context(
    state: CollectionState,
    tool_executor: ToolExecutor,
) -> dict[str, Any]:
    """查询催缴上下文（L1 只读）。

    查询未缴账单、催缴任务、争议、承诺。
    """
    logger.info("query_context tenant_id=%s", state.get("tenant_id"))

    conversation_id = state.get("conversation_id", "")
    if not conversation_id:
        return {"context_status": "FAILED", "last_error_code": "MISSING_CONVERSATION_ID"}

    try:
        result = await tool_executor.execute(
            "query-context",
            {"conversationId": conversation_id},
        )
        context_data = json.loads(result) if isinstance(result, str) else result
        return {
            "context_status": "SUCCESS",
            "owner_account_id": context_data.get("ownerAccountId", ""),
            "unit_id": context_data.get("unitId", ""),
            "unpaid_bills": context_data.get("unpaidBills", []),
            "active_tasks": context_data.get("activeTasks", []),
            "disputes": context_data.get("disputes", []),
            "promises": context_data.get("promises", []),
            "current_node": "query_context",
        }
    except Exception as ex:
        logger.error("查询催缴上下文失败: %s", ex)
        return {"context_status": "FAILED", "last_error_code": "CONTEXT_QUERY_FAILED"}


async def model_identify(
    state: CollectionState,
    model_gateway: ModelGatewayClient,
) -> dict[str, Any]:
    """模型识别决策（L2 写，受门禁约束）。"""
    logger.info("model_identify model_call_count=%d", state.get("model_call_count", 0))

    prompt_path = Path(__file__).parent / "prompts" / "col-v1.txt"
    if prompt_path.exists():
        system_prompt = prompt_path.read_text(encoding="utf-8")
    else:
        system_prompt = "你是财务追缴助手。根据上下文判断最佳催缴动作。"

    context_summary = json.dumps({
        "unpaid_bills": state.get("unpaid_bills", []),
        "active_tasks": state.get("active_tasks", []),
        "disputes": state.get("disputes", []),
        "promises": state.get("promises", []),
    }, ensure_ascii=False)

    try:
        response = await model_gateway.call_structured(
            system_prompt=system_prompt,
            user_message=f"当前催缴上下文：\n{context_summary}\n\n请判断最佳催缴动作。",
            schema=CollectionOutputSchemaV1,
        )
        return {
            "decision_type": response.decisionType.value,
            "confidence": response.confidence,
            "reasoning": response.reasoning,
            "promised_date": response.promisedDate or "",
            "promised_amount": response.promisedAmount or "",
            "dispute_reason": response.disputeReason or "",
            "recovery_suggestion": response.recoverySuggestion or "",
            "current_node": "model_identify",
            "model_call_count": state.get("model_call_count", 0) + 1,
        }
    except Exception as ex:
        logger.error("模型识别失败: %s", ex)
        return {
            "decision_type": DecisionType.HUMAN_TASK.value,
            "confidence": 0.0,
            "reasoning": f"模型调用失败: {ex}",
            "current_node": "model_identify",
            "last_error_code": "MODEL_CALL_FAILED",
            "model_call_count": state.get("model_call_count", 0) + 1,
        }


def validate(state: CollectionState) -> dict[str, Any]:
    """校验决策（纯函数）。

    确定性门禁 + 参数校验。
    """
    # 门禁检查
    gate_result = check_gate(state)
    if gate_result.get("gate_blocked"):
        return {
            "gate_blocked": True,
            "gate_reason": gate_result.get("gate_reason", ""),
            "current_node": "validate",
        }

    # 按决策类型校验
    decision_type = state.get("decision_type", "")
    if decision_type == "RECORD_PROMISE":
        ok, reason = validate_promise(state)
        if not ok:
            return {"last_error_code": "INVALID_PROMISE", "current_node": "validate"}

    elif decision_type == "PAUSE_DISPUTE":
        ok, reason = validate_dispute(state)
        if not ok:
            return {"last_error_code": "INVALID_DISPUTE", "current_node": "validate"}

    return {"current_node": "validate"}


async def record_promise(
    state: CollectionState,
    tool_executor: ToolExecutor,
) -> dict[str, Any]:
    """记录缴费承诺（L2 写）。"""
    logger.info("record_promise promised_date=%s", state.get("promised_date"))

    try:
        result = await tool_executor.execute(
            "record-payment-promise",
            {
                "promisedDate": state.get("promised_date", ""),
                "amount": state.get("promised_amount", ""),
                "billId": state.get("unpaid_bills", [{}])[0].get("billId", "") if state.get("unpaid_bills") else "",
            },
        )
        return {
            "last_tool_name": "record-payment-promise",
            "last_tool_outcome": "SUCCESS",
            "tool_result_ref": str(result),
            "current_node": "record_promise",
        }
    except Exception as ex:
        logger.error("记录承诺失败: %s", ex)
        return {
            "last_tool_name": "record-payment-promise",
            "last_tool_outcome": "FAILED",
            "last_error_code": "TOOL_FAILED",
            "current_node": "record_promise",
        }


async def pause_dispute(
    state: CollectionState,
    tool_executor: ToolExecutor,
) -> dict[str, Any]:
    """创建服务争议并暂停催缴（L2 写）。"""
    logger.info("pause_dispute unit_id=%s reason=%s", state.get("unit_id"), state.get("dispute_reason"))

    try:
        result = await tool_executor.execute(
            "pause-collection-dispute",
            {
                "unitId": state.get("unit_id", ""),
                "reason": state.get("dispute_reason", ""),
                "relatedWorkOrderId": state.get("work_order_id", ""),
            },
        )
        return {
            "last_tool_name": "pause-collection-dispute",
            "last_tool_outcome": "SUCCESS",
            "tool_result_ref": str(result),
            "current_node": "pause_dispute",
        }
    except Exception as ex:
        logger.error("创建争议失败: %s", ex)
        return {
            "last_tool_name": "pause-collection-dispute",
            "last_tool_outcome": "FAILED",
            "last_error_code": "TOOL_FAILED",
            "current_node": "pause_dispute",
        }


async def suggest_recovery(
    state: CollectionState,
    tool_executor: ToolExecutor,
) -> dict[str, Any]:
    """建议恢复催缴（L2 写，创建审批）。"""
    logger.info("suggest_recovery suggestion=%s", state.get("recovery_suggestion"))

    try:
        result = await tool_executor.execute(
            "suggest-collection-recovery",
            {
                "suggestion": state.get("recovery_suggestion", ""),
            },
        )
        return {
            "last_tool_name": "suggest-collection-recovery",
            "last_tool_outcome": "SUCCESS",
            "tool_result_ref": str(result),
            "current_node": "suggest_recovery",
        }
    except Exception as ex:
        logger.error("建议恢复失败: %s", ex)
        return {
            "last_tool_name": "suggest-collection-recovery",
            "last_tool_outcome": "FAILED",
            "last_error_code": "TOOL_FAILED",
            "current_node": "suggest_recovery",
        }


async def request_letter_approval(
    state: CollectionState,
    tool_executor: ToolExecutor,
) -> dict[str, Any]:
    """请求催缴函审批（L2，DAY_30）。"""
    logger.info("request_letter_approval")

    try:
        result = await tool_executor.execute(
            "request-approval",
            {
                "actionType": "COLLECTION_LETTER_SEND",
                "targetId": state.get("active_tasks", [{}])[0].get("taskId", "") if state.get("active_tasks") else "",
            },
        )
        return {
            "last_tool_name": "request-approval",
            "last_tool_outcome": "SUCCESS",
            "tool_result_ref": str(result),
            "current_node": "request_letter_approval",
        }
    except Exception as ex:
        logger.error("请求催缴函审批失败: %s", ex)
        return {
            "last_tool_name": "request-approval",
            "last_tool_outcome": "FAILED",
            "last_error_code": "TOOL_FAILED",
            "current_node": "request_letter_approval",
        }


async def create_human_work_item(
    state: CollectionState,
    tool_executor: ToolExecutor,
) -> dict[str, Any]:
    """创建人工任务（L3 降级）。"""
    logger.info("create_human_work_item gate_reason=%s", state.get("gate_reason", ""))

    try:
        result = await tool_executor.execute(
            "create-work-item",
            {
                "type": "COLLECTION_L3",
                "summary": f"催缴 L3 人工任务: {state.get('gate_reason', state.get('reasoning', ''))}",
            },
        )
        return {
            "last_tool_name": "create-work-item",
            "last_tool_outcome": "SUCCESS",
            "tool_result_ref": str(result),
            "work_item_id": str(result),
            "current_node": "create_human_work_item",
        }
    except Exception as ex:
        logger.error("创建人工任务失败: %s", ex)
        return {
            "last_tool_name": "create-work-item",
            "last_tool_outcome": "FAILED",
            "last_error_code": "TOOL_FAILED",
            "current_node": "create_human_work_item",
        }


def finalize(state: CollectionState) -> dict[str, Any]:
    """终止节点：记录最终状态。"""
    logger.info(
        "finalize decision_type=%s gate_blocked=%s",
        state.get("decision_type"),
        state.get("gate_blocked"),
    )
    return {"current_node": "finalize"}
