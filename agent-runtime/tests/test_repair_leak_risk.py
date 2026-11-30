"""Controlled outbound leak context and repair risk precedence."""
import json
from types import SimpleNamespace
from unittest.mock import AsyncMock

import pytest

from agents.repair.nodes import classify_and_recommend, validate_decision_node
from agents.repair.routing import LEAK_GROWING, LEAK_STABLE, check_l3_risk, leak_status_clue


@pytest.mark.parametrize(("source", "expected"), [
    ("厨房排水接口滴水，地上有一小摊水，关掉水龙头后没有继续扩大", LEAK_STABLE),
    ("下水管漏水，关水后，积水没扩大", LEAK_STABLE),
    ("水龙头漏水，没关水，积水没扩大", ""),
    ("水管漏水，如果关水后不再扩大就等等", ""),
    ("水管滴漏，请先关水，积水没有扩大", ""),
    ("水管漏水，还没能关水，积水没扩大", ""),
    ("关水后不再滴水，之前仍持续漏水", LEAK_STABLE),
    ("关水后积水没有继续扩大。后来积水仍在扩大", LEAK_GROWING),
    ("水管漏水，关掉水阀后仍在滴水", LEAK_GROWING),
    ("水管漏水，地上有积水", ""),
    ("水管漏水，积水没有继续扩大", ""),
    ("水管滴水，没关水仍然漏水", ""),
    ("水管滴水，已关水。积水没扩大。", LEAK_STABLE),
    ("原来积水仍在扩大，现已关水，积水不再扩大", LEAK_STABLE),
    ("水管漏水，没有迹象表明积水正在扩大", ""),
    ("水管漏水，积水正在持续扩大", LEAK_GROWING),
    ("水管漏水，积水还在扩大", LEAK_GROWING),
    ("关水后检查了阀门。积水未扩大", LEAK_STABLE),
])
def test_leak_fact_projection(source, expected):
    assert leak_status_clue(source) == expected


@pytest.mark.asyncio
@pytest.mark.parametrize("vision_enabled", [False, True])
async def test_only_bounded_clues_enter_repair_gateway(vision_enabled):
    secret = "PRIVATE-OWNED-FIXTURE-2639"
    model = AsyncMock()
    model.repair_vision_enabled = vision_enabled
    model.chat_structured.return_value = SimpleNamespace(content=json.dumps({
        "category": "PLUMBING", "riskLevel": "NORMAL",
        "recommendationReason": "普通滴漏", "assignmentDecision": "REQUEST_APPROVAL",
        "confidence": 0.9,
    }))
    await classify_and_recommend({
        "work_order_description": f"{secret}，排水接口滴水，关掉水龙头后积水没有继续扩大",
    }, model)
    actual = model.chat_structured.await_args.args[0].messages[-1].content
    assert LEAK_STABLE in actual
    assert secret not in actual


@pytest.mark.asyncio
@pytest.mark.parametrize(("source", "incoming", "wanted", "decision"), [
    ("关水后积水没有继续扩大", "L3_RISK", "L3_RISK", "HUMAN_TASK"),
    ("水管漏水，积水正在扩大", "NORMAL", "EMERGENCY", "REQUEST_APPROVAL"),
    ("积水正在扩大，水管突然爆开", "NORMAL", "L3_RISK", "HUMAN_TASK"),
    ("供水管道爆裂，水已经漫过门槛", "NORMAL", "L3_RISK", "HUMAN_TASK"),
    ("已经关水，水管爆裂造成水淹，积水未扩大", "NORMAL", "L3_RISK", "HUMAN_TASK"),
])
async def test_risk_floor_and_high_risk_precedence(source, incoming, wanted, decision):
    outcome = await validate_decision_node({
        "work_order_description": source, "category": "PLUMBING",
        "risk_level": incoming, "assignment_decision": "AUTO_ASSIGN", "confidence": 0.92,
    })
    assert outcome["risk_level"] == wanted
    assert outcome["assignment_decision"] == decision


@pytest.mark.asyncio
async def test_burst_still_goes_to_human_when_model_fails():
    result = await validate_decision_node({
        "work_order_description": "水管突然爆开，大量喷水", "last_error_code": "MODEL_CALL_FAILED",
    })
    assert result["risk_level"] == "L3_RISK"
    assert result["assignment_decision"] == "HUMAN_TASK"
    assert result["last_error_code"] == ""


def test_negated_new_burst_alias_is_not_a_positive_signal():
    assert check_l3_risk("目前没有爆管，只是滴水") == (False, "")
