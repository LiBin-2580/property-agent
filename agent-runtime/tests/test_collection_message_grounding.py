"""Collection Agent handoff context must preserve the triggering message and task IDs."""

from __future__ import annotations

from unittest.mock import AsyncMock, MagicMock

import pytest

from agents.collection.nodes import (
    _normalize_promised_amount,
    _normalize_promised_date,
    _select_promise_bill,
    model_identify,
    query_context,
    record_promise,
)
from agents.collection.routing import check_gate
from model_gateway.client import ModelGatewayClient
from model_gateway.schemas import ChatCompletionResponse
from tool_client.schemas import ToolOutcome, ToolResult
from tool_client.tools import ToolExecutor


@pytest.mark.asyncio
async def test_collection_uses_trigger_message_active_task_and_source_message() -> None:
    executor = MagicMock(spec=ToolExecutor)
    executor.query_context = AsyncMock(return_value=ToolResult(
        requestId="context-1",
        outcome=ToolOutcome.EXECUTED,
        result={
            "owner": {"accountId": "owner-1"},
            "unitId": "unit-1",
            "bills": [
                {
                    "billId": "bill-old",
                    "billNo": "BILL-20260906-000001",
                    "unpaidAmount": "88.00",
                    "status": "CONFIRMED_UNPAID",
                },
                {
                    "billId": "bill-1",
                    "billNo": "BILL-20260913-000002",
                    "unpaidAmount": "221.25",
                    "status": "CONFIRMED_UNPAID",
                },
            ],
            "activeTasks": [{"taskId": "task-1", "status": "ACTIVE"}],
            "disputes": [],
            "promises": [],
        },
    ))
    executor.record_promise = AsyncMock(return_value=ToolResult(
        requestId="promise-1",
        outcome=ToolOutcome.EXECUTED,
        result={"promiseId": "promise-1"},
    ))
    model = MagicMock(spec=ModelGatewayClient)
    model.chat_structured = AsyncMock(return_value=ChatCompletionResponse(
        id="model-1",
        model="mock-model",
        content=(
            '{"decisionType":"RECORD_PROMISE","confidence":0.99,'
            '"reasoning":"明确承诺","promisedDate":"2026年9月21日",'
            '"promisedAmount":"20260913"}'
        ),
    ))

    state = {
        "agent_run_id": "collection-run-1",
        "conversation_id": "conversation-1",
        "message_id": "message-1",
        "raw_message": (
            "针对账单BILL-20260913-000002，我承诺在2026年9月20日前缴纳物业费221.25元"
        ),
    }
    context = await query_context(state, executor)  # type: ignore[arg-type]
    assert context["active_tasks"] == [{"taskId": "task-1", "status": "ACTIVE"}]

    decision = await model_identify({**state, **context}, model)  # type: ignore[arg-type]
    prompt = model.chat_structured.await_args.args[0].messages[1].content
    assert state["raw_message"] in prompt

    await record_promise({**state, **context, **decision}, executor)  # type: ignore[arg-type]
    request = executor.record_promise.await_args.args[0]
    assert request.conversationId == "conversation-1"
    assert request.messageId == "message-1"
    assert request.unitId == "unit-1"
    assert request.billId == "bill-1"
    assert request.promisedDate == "2026-09-20"
    assert request.amount == "221.25"


@pytest.mark.asyncio
async def test_record_promise_surfaces_structured_tool_rejection() -> None:
    executor = MagicMock(spec=ToolExecutor)
    executor.record_promise = AsyncMock(return_value=ToolResult(
        requestId="promise-rejected",
        outcome=ToolOutcome.REJECTED,
        error={"code": "STATE_CONFLICT", "message": "对话已人工接管"},
    ))

    result = await record_promise({
        "agent_run_id": "collection-run-rejected",
        "conversation_id": "conversation-1",
        "message_id": "message-1",
        "unit_id": "unit-1",
        "unpaid_bills": [{"billId": "bill-1"}],
        "promised_date": "2026-09-20",
        "promised_amount": "221.25",
    }, executor)  # type: ignore[arg-type]

    assert result["last_tool_outcome"] == "REJECTED"
    assert result["last_error_code"] == "STATE_CONFLICT"


@pytest.mark.asyncio
async def test_record_promise_fails_closed_when_explicit_bill_cannot_be_bound() -> None:
    executor = MagicMock(spec=ToolExecutor)
    executor.record_promise = AsyncMock()

    result = await record_promise({
        "agent_run_id": "collection-run-ambiguous",
        "conversation_id": "conversation-1",
        "message_id": "message-1",
        "unit_id": "unit-1",
        "raw_message": "针对账单BILL-20990101-999999，我承诺缴费100元",
        "unpaid_bills": [
            {"billId": "bill-1", "billNo": "BILL-1", "unpaidAmount": "100"},
            {"billId": "bill-2", "billNo": "BILL-2", "unpaidAmount": "100"},
        ],
        "promised_date": "2099-01-20",
        "promised_amount": "100",
    }, executor)  # type: ignore[arg-type]

    assert result["last_error_code"] == "BILL_SELECTION_AMBIGUOUS"
    executor.record_promise.assert_not_awaited()


def test_promise_fields_disambiguate_multiple_facts_against_raw_message() -> None:
    raw_message = (
        "账单在2026年9月15日到期，当前欠费221.25元；"
        "我承诺在2026年9月20日前先缴100元。"
    )

    assert _normalize_promised_date("2026-09-20", raw_message) == "2026-09-20"
    assert _normalize_promised_amount("100", raw_message) == "100"
    assert _normalize_promised_date("2026-09-30", raw_message) == ""
    assert _normalize_promised_amount("88", raw_message) == ""


def test_single_bill_due_date_is_not_mistaken_for_relative_promise_date() -> None:
    raw_message = "账单在2026年9月15日到期，我承诺下周缴费。"

    assert _normalize_promised_date("2026-09-20", raw_message) == ""


def test_paid_bill_is_never_selected_even_when_explicitly_referenced() -> None:
    bills = [
        {"billId": "paid", "billNo": "BILL-PAID", "status": "PAID"},
        {
            "billId": "unpaid",
            "billNo": "BILL-UNPAID",
            "status": "CONFIRMED_UNPAID",
            "unpaidAmount": "100",
        },
    ]

    assert _select_promise_bill(bills, "针对BILL-PAID承诺缴费", "100") == ""


def test_gate_uses_real_message_instead_of_hallucinated_reasoning() -> None:
    clean_promise = {
        "raw_message": "我承诺在2026年9月20日前缴纳物业费221.25元",
        "reasoning": "模型错误提到了法律，但用户没有",
        "dispute_reason": "",
    }
    assert check_gate(clean_promise)["gate_blocked"] is False

    real_legal_message = {
        "raw_message": "如果继续催缴，我会找律师起诉",
        "reasoning": "普通消息",
        "dispute_reason": "",
    }
    assert check_gate(real_legal_message)["gate_blocked"] is True
