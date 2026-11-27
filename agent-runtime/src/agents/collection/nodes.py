"""财务追缴 Agent 节点实现（AGENT-003）。

M7-6：10 个节点——normalize → query_context → model_identify → validate →
record_promise / pause_dispute / suggest_recovery / request_letter_approval /
create_human_work_item → finalize。
"""

from __future__ import annotations

import json
import logging
import re
from datetime import date
from decimal import Decimal, InvalidOperation
from functools import lru_cache
from pathlib import Path
from typing import Any, cast

from agents.collection.routing import (
    check_gate,
    check_writes_allowed_during_pause,
    validate_dispute,
    validate_promise,
)
from agents.collection.schemas import CollectionOutputSchemaV1, DecisionType
from agents.collection.state import CollectionState
from agents.internal_wiki import lookup_internal_wiki
from model_gateway.client import StructuredGateway
from model_gateway.schemas import ModelMessage, StructuredRequest
from tool_client.schemas import (
    AgentContextQueryRequest,
    AgentCreateWorkItemRequest,
    AgentPauseCollectionDisputeRequest,
    AgentRecordPromiseRequest,
    AgentRequestApprovalRequest,
    AgentSuggestRecoveryRequest,
)
from tool_client.tools import ToolExecutor

logger = logging.getLogger("collection.nodes")

PROMPT_VERSION = "col-v2"
SCHEMA_VERSION = "collection-output-schema-v1"


def _normalize_promised_date(value: str, raw_message: str) -> str:
    """Ground the selected promise date in the real message and return ISO."""
    pattern = r"(\d{4})\s*(?:-|/|年)\s*(\d{1,2})\s*(?:-|/|月)\s*(\d{1,2})\s*日?"

    def extract_dates(text: str) -> list[tuple[str, int]]:
        dates: list[tuple[str, int]] = []
        for match in re.finditer(pattern, text):
            try:
                normalized = date(*(int(part) for part in match.groups())).isoformat()
            except ValueError:
                continue
            if normalized not in {item[0] for item in dates}:
                dates.append((normalized, match.start()))
        return dates

    raw_entries = extract_dates(raw_message)
    raw_dates = [item[0] for item in raw_entries]
    model_entries = extract_dates(value)
    selected = model_entries[0][0] if model_entries else ""
    if len(raw_entries) == 1:
        raw_date, start = raw_entries[0]
        if selected == raw_date:
            return raw_date
        prefix = raw_message[max(0, start - 12):start]
        if re.search(r"(?:承诺|保证|答应|约定|将在|会在).{0,4}$", prefix):
            return raw_date
        return ""
    if raw_entries:
        return selected if selected in raw_dates else ""
    return selected


def _normalize_promised_amount(value: str, raw_message: str) -> str:
    """Ground the selected positive amount in values explicitly followed by 元."""
    raw_matches = re.findall(
        r"(?<!\d)(\d+(?:\.\d{1,2})?)\s*元",
        raw_message.replace(",", ""),
    )

    def positive_decimal(candidate: str) -> Decimal | None:
        normalized = candidate.strip().removesuffix("元")
        if not re.fullmatch(r"\d+(?:\.\d{1,2})?", normalized):
            return None
        try:
            amount = Decimal(normalized)
        except InvalidOperation:
            return None
        return amount if amount > 0 else None

    raw_amounts: list[Decimal] = []
    for candidate in raw_matches:
        amount = positive_decimal(candidate)
        if amount is not None and amount not in raw_amounts:
            raw_amounts.append(amount)
    selected = positive_decimal(value)
    if len(raw_amounts) == 1:
        return format(raw_amounts[0], "f")
    if raw_amounts:
        return format(selected, "f") if selected in raw_amounts else ""
    return format(selected, "f") if selected is not None else ""


def _select_promise_bill(
    bills: list[dict[str, object]],
    raw_message: str,
    promised_amount: str,
) -> str:
    """Resolve one unpaid bill from explicit source facts; never guess among peers."""
    eligible: list[dict[str, object]] = []
    for bill in bills:
        bill_id = str(bill.get("billId", ""))
        status = str(bill.get("status", ""))
        if not bill_id or status in {"PAID", "CANCELLED"}:
            continue
        unpaid_raw = bill.get("unpaidAmount")
        if unpaid_raw is not None:
            try:
                if Decimal(str(unpaid_raw)) <= 0:
                    continue
            except InvalidOperation:
                continue
        eligible.append(bill)

    normalized_message = raw_message.upper()
    explicit = [
        bill for bill in eligible
        if str(bill.get("billNo", ""))
        and re.search(
            rf"(?<![A-Z0-9-]){re.escape(str(bill.get('billNo', '')).upper())}(?![A-Z0-9-])",
            normalized_message,
        )
    ]
    if len(explicit) == 1:
        return str(explicit[0]["billId"])
    if "BILL-" in normalized_message:
        return ""
    if len(eligible) == 1:
        return str(eligible[0]["billId"])

    try:
        selected_amount = Decimal(promised_amount)
    except InvalidOperation:
        return ""
    amount_matches = []
    for bill in eligible:
        try:
            if Decimal(str(bill.get("unpaidAmount", ""))) == selected_amount:
                amount_matches.append(bill)
        except InvalidOperation:
            continue
    return str(amount_matches[0]["billId"]) if len(amount_matches) == 1 else ""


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
        request = AgentContextQueryRequest(
            conversationId=conversation_id,
            currentMessageId=state.get("message_id") or None,
        )
        result = await tool_executor.query_context(
            request,
            agent_run_id=state.get("agent_run_id", ""),
        )

        if result.outcome.value != "EXECUTED":
            return {
                "context_status": "FAILED",
                "last_error_code": (
                    result.error.get("code", "CONTEXT_QUERY_FAILED")
                    if result.error else "CONTEXT_QUERY_FAILED"
                ),
            }

        context_data = result.result or {}
        owner_raw = context_data.get("owner", {})
        owner = owner_raw if isinstance(owner_raw, dict) else {}
        # 仅用查询结果填充，不覆盖已有值（如 orchestrator 传入的 unit_id）
        owner_id = owner.get("accountId", "") or state.get("owner_account_id", "")
        unit_id = context_data.get("unitId", "") or state.get("unit_id", "")
        return {
            "context_status": "SUCCESS",
            "owner_account_id": owner_id,
            "unit_id": str(unit_id),
            "unpaid_bills": context_data.get("bills", []) or state.get("unpaid_bills", []),
            "active_tasks": context_data.get("activeTasks", []) or state.get("active_tasks", []),
            "disputes": context_data.get("disputes", []) or state.get("disputes", []),
            "promises": context_data.get("promises", []) or state.get("promises", []),
            "current_node": "query_context",
        }
    except Exception as ex:
        logger.error("查询催缴上下文失败: %s", ex)
        return {"context_status": "FAILED", "last_error_code": "CONTEXT_QUERY_FAILED"}


_COLLECTION_PROMPT_PATH = Path(__file__).parent / "prompts" / "col-v2.txt"


@lru_cache(maxsize=2)
def _collection_system_prompt() -> str:
    if _COLLECTION_PROMPT_PATH.exists():
        return _COLLECTION_PROMPT_PATH.read_text(encoding="utf-8")
    return "你是财务追缴助手。根据上下文判断最佳催缴动作。"


async def lookup_collection_wiki(
    state: CollectionState,
    model_gateway: StructuredGateway,
    tool_executor: ToolExecutor,
) -> dict[str, Any]:
    """P018 Phase 3：3.0 秒软超时单步检索 COLLECTION 受众 Wiki，失败静默降级不阻断催缴。"""
    if state.get("context_status") != "SUCCESS":
        return {
            "wiki_context_pages": [],
            "wiki_outcome": "SKIPPED_ERROR",
            "wiki_page_ids": [],
            "wiki_latency_ms": 0,
            "current_node": "lookup_collection_wiki",
        }

    raw_message = str(state.get("raw_message", "")).strip() or "物业费催缴异议与恢复指引"
    lookup = await lookup_internal_wiki(
        audience="COLLECTION",
        query_text=raw_message,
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
        "current_node": "lookup_collection_wiki",
    }


async def model_identify(
    state: CollectionState,
    model_gateway: StructuredGateway,
) -> dict[str, Any]:
    """模型识别决策（L2 写，受门禁约束；P018 Phase 3 注入只读 COLLECTION Wiki 指引）。"""
    logger.info("model_identify model_call_count=%d", state.get("model_call_count", 0))

    system_prompt = _collection_system_prompt()

    context_summary = json.dumps({
        "current_message": state.get("raw_message", ""),
        "unpaid_bills": state.get("unpaid_bills", []),
        "active_tasks": state.get("active_tasks", []),
        "disputes": state.get("disputes", []),
        "promises": state.get("promises", []),
        "wiki_reference_pages": state.get("wiki_context_pages", []),
    }, ensure_ascii=False)

    try:
        request = StructuredRequest(
            messages=[
                ModelMessage(role="system", content=system_prompt),
                ModelMessage(
                    role="user",
                    content=f"当前催缴上下文：\n{context_summary}"
                    f"\n\n请判断最佳催缴动作。",
                ),
            ],
            prompt_version=PROMPT_VERSION,
            schema_version=SCHEMA_VERSION,
        )

        response = await model_gateway.chat_structured(
            request,
            agent_run_id=state.get("agent_run_id", ""),
        )

        parsed = json.loads(response.content)
        output = CollectionOutputSchemaV1(**parsed)
        raw_message = str(state.get("raw_message", ""))

        return {
            "decision_type": output.decisionType.value,
            "confidence": output.confidence,
            "reasoning": output.reasoning,
            "promised_date": _normalize_promised_date(output.promisedDate or "", raw_message),
            "promised_amount": _normalize_promised_amount(output.promisedAmount or "", raw_message),
            "dispute_reason": output.disputeReason or "",
            "recovery_suggestion": output.recoverySuggestion or "",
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

    确定性门禁 + 暂停期间写工具检查 + 参数校验。
    """
    state_dict = cast(dict[str, object], state)

    # 门禁检查
    gate_result = check_gate(state_dict)
    if gate_result.get("gate_blocked"):
        return {
            "gate_blocked": True,
            "gate_reason": gate_result.get("gate_reason", ""),
            "current_node": "validate",
        }

    # 暂停期间写工具门禁：OPEN/RECOVERY_PENDING 争议存在时拒绝写操作
    if not check_writes_allowed_during_pause(state_dict):
        decision_type = str(state.get("decision_type", ""))
        # create-work-item 和 suggest_recovery（恢复建议）允许在暂停期间执行
        if decision_type not in ("CREATE_WORK_ITEM", "SUGGEST_RECOVERY"):
            logger.warning("暂停期间拒绝写操作 decision_type=%s", decision_type)
            return {
                "gate_blocked": True,
                "gate_reason": "争议暂停期间不允许写操作",
                "current_node": "validate",
            }

    # 按决策类型校验
    decision_type = str(state.get("decision_type", ""))
    if decision_type == "RECORD_PROMISE":
        ok, reason = validate_promise(state_dict)
        if not ok:
            return {"last_error_code": "INVALID_PROMISE", "current_node": "validate"}

    elif decision_type == "PAUSE_DISPUTE":
        ok, reason = validate_dispute(state_dict)
        if not ok:
            return {"last_error_code": "INVALID_DISPUTE", "current_node": "validate"}

    return {"current_node": "validate"}


async def record_promise(
    state: CollectionState,
    tool_executor: ToolExecutor,
) -> dict[str, Any]:
    """记录缴费承诺（L1 写）。"""
    logger.info("record_promise promised_date=%s", state.get("promised_date"))

    try:
        bills: list[dict[str, object]] = state.get("unpaid_bills", [])
        bill_id = _select_promise_bill(
            bills,
            str(state.get("raw_message", "")),
            str(state.get("promised_amount", "")),
        )
        if not bill_id:
            return {
                "last_tool_name": "record-payment-promise",
                "last_tool_outcome": "FAILED",
                "last_error_code": "BILL_SELECTION_AMBIGUOUS",
                "current_node": "record_promise",
            }
        request = AgentRecordPromiseRequest(
            conversationId=str(state.get("conversation_id", "")),
            messageId=str(state.get("message_id", "")),
            unitId=str(state.get("unit_id", "")) or None,
            billId=bill_id,
            promisedDate=str(state.get("promised_date", "")),
            amount=str(state.get("promised_amount", "")) or None,
        )
        result = await tool_executor.record_promise(
            request,
            agent_run_id=state.get("agent_run_id", ""),
        )
        succeeded = result.outcome.value == "EXECUTED"
        error_code = (
            str(result.error.get("code", "TOOL_FAILED"))
            if result.error else "TOOL_FAILED"
        )
        return {
            "last_tool_name": "record-payment-promise",
            "last_tool_outcome": result.outcome.value,
            "last_error_code": "" if succeeded else error_code,
            "tool_result_ref": str(result.requestId),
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
    """创建服务争议并暂停催缴（L1 写）。"""
    logger.info(
        "pause_dispute unit_id=%s reason=%s",
        state.get("unit_id"), state.get("dispute_reason"),
    )

    try:
        request = AgentPauseCollectionDisputeRequest(
            unitId=str(state.get("unit_id", "")),
            reason=str(state.get("dispute_reason", "")),
            relatedWorkOrderId=str(state.get("work_order_id", "")) or None,
            sourceMessageId=None,
        )
        result = await tool_executor.pause_collection_dispute(
            request,
            agent_run_id=state.get("agent_run_id", ""),
        )
        return {
            "last_tool_name": "pause-collection-dispute",
            "last_tool_outcome": result.outcome.value,
            "tool_result_ref": str(result.requestId),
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

    # 从 state 中提取争议列表，获取真实的 disputeId
    disputes: list[dict[str, object]] = state.get("disputes", [])
    if not disputes:
        logger.error("未找到关联的服务争议，无法建议恢复")
        return {
            "last_tool_name": "suggest-collection-recovery",
            "last_tool_outcome": "FAILED",
            "last_error_code": "NO_DISPUTE_FOUND",
            "error": "no_dispute_found",
            "error_message": "未找到关联的服务争议，无法建议恢复",
            "current_node": "suggest_recovery",
        }

    dispute = disputes[0]
    dispute_id = str(dispute.get("disputeId") or dispute.get("id") or "")
    if not dispute_id:
        logger.error("争议数据缺少 ID 字段")
        return {
            "last_tool_name": "suggest-collection-recovery",
            "last_tool_outcome": "FAILED",
            "last_error_code": "INVALID_DISPUTE",
            "error": "invalid_dispute",
            "error_message": "争议数据缺少 ID 字段",
            "current_node": "suggest_recovery",
        }

    try:
        request = AgentSuggestRecoveryRequest(
            disputeId=dispute_id,
            comment=state.get("recovery_suggestion", ""),
        )
        result = await tool_executor.suggest_collection_recovery(
            request,
            agent_run_id=state.get("agent_run_id", ""),
        )
        return {
            "last_tool_name": "suggest-collection-recovery",
            "last_tool_outcome": result.outcome.value,
            "tool_result_ref": str(result.requestId),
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
        tasks: list[dict[str, object]] = state.get("active_tasks", [])
        target_id = str(tasks[0].get("taskId", "")) if tasks else ""
        request = AgentRequestApprovalRequest(
            actionType="COLLECTION_LETTER_SEND",
            targetType="collectionTask",
            targetId=target_id,
            reason="催缴函发送审批",
            expectedSideEffects=None,
            previousRequestId=None,
            targetVersion="0",
        )
        result = await tool_executor.request_approval(
            request,
            agent_run_id=state.get("agent_run_id", ""),
        )
        return {
            "last_tool_name": "request-approval",
            "last_tool_outcome": result.outcome.value,
            "tool_result_ref": str(result.requestId),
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
        request = AgentCreateWorkItemRequest(
            type="COLLECTION",
            summary=f"催缴 L3 人工任务: {state.get('gate_reason', state.get('reasoning', ''))}",
        )
        result = await tool_executor.create_work_item(
            request,
            agent_run_id=state.get("agent_run_id", ""),
        )
        return {
            "last_tool_name": "create-work-item",
            "last_tool_outcome": result.outcome.value,
            "tool_result_ref": str(result.requestId),
            "work_item_id": str(result.result.get("workItemId", "")) if result.result else "",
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
