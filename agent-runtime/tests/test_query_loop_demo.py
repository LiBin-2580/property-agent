"""Demo projection, clarification and fixed-source checks through the compiled graph."""

import json

import pytest
from pydantic import ValidationError

from tests.test_query_loop_graph import Tools, exercise, submission, tool

HISTORY = {
    "period": "2026-03",
    "feeType": "PROPERTY_FEE",
    "asOfDate": "2026-04-20",
    "minArrearsDays": 15,
    "billNos": ["M01", "M02"],
    "clarificationAnswer": "2026-03",
}
MISSING = "帮我查未缴物业费"
CARD = {
    "action": "CLARIFY",
    "field": "period",
    "question": "哪一月？",
    "options": ["2026-03", "2026-02"],
}
OVERDUE_CARD = {
    "action": "CLARIFY",
    "field": "minArrearsDays",
    "question": "模型提问内容",
    "options": ["5"],
}


def demo(question, *turns):
    context = {"conversationContext": {"recentTurns": list(turns)}} if turns else {}
    return submission(question=question, clarifyEnabled=True, **context)


@pytest.mark.parametrize("decision", [CARD, {"action": "FINAL", "answer": "请问要查询哪个月份？"}])
@pytest.mark.asyncio
async def test_period_card_terminates_without_publishing_data(decision):
    run, model, tools = await exercise([decision], request=demo(MISSING))
    wire = run.progress().model_dump(mode="json", exclude_none=True)
    assert set(wire) == {"turnId", "modelCalls", "steps", "status", "clarification"}
    assert wire["status"] == "CLARIFY" and wire["modelCalls"] == 1 and wire["steps"] == []
    card = wire["clarification"]
    assert card["field"] == "period" and card["question"] == "要查哪个月的未缴物业费？"
    assert card["allowFreeText"] is True and "2026-03" in card["options"]
    assert not tools.calls
    assert "CLARIFY" in model.prompts[0].messages[0].content
    assert json.loads(model.prompts[0].messages[1].content)["clarifyEnabled"] is True


@pytest.mark.parametrize(
    "invalid",
    [
        {"period": "2026-13"},
        {"feeType": "OTHER"},
        {"minArrearsDays": "12"},
        {"minArrearsDays": True},
        {"asOfDate": "2026-02-30"},
        {"asOfDate": 1770000000},
        {"billNos": ["M01", "M01"]},
        {"billNos": ["internal-uuid"]},
        {"billNos": ["张三"]},
        {"billNos": ["M01\n"]},
        {"billNos": ["M01"], "rawAnswer": "sensitive"},
        {"clarificationAnswer": "2026-03，张三"},
        {"clarificationAnswer": "0"},
        {"clarificationAnswer": "3651"},
        {"clarificationAnswer": "15天"},
        {"period": None},
        {"turnId": "internal"},
    ],
)
def test_historical_data_projections_reject_noncanonical_and_unknown_fields(invalid):
    with pytest.raises(ValidationError):
        demo("这些账单有催缴吗", invalid)


def test_signed_launch_bounds_and_requires_demo_opt_in():
    empty = submission(clarifyEnabled=True, conversationContext={"recentTurns": []})
    assert empty.conversationContext.recentTurns == ()
    with pytest.raises(ValidationError):
        demo("查", *[HISTORY] * 4)
    with pytest.raises(ValidationError):
        demo(
            "查",
            {"billNos": [f"A{i:02}" for i in range(11)]},
            {"billNos": [f"B{i:02}" for i in range(10)]},
        )
    with pytest.raises(ValidationError):
        submission(conversationContext={"recentTurns": [HISTORY]})
    with pytest.raises(ValidationError):
        submission(clarifyEnabled="true")
    with pytest.raises(ValidationError):
        submission(modelCallAuditEnabled="true")
    assert demo("查三月未缴", {"clarificationAnswer": "15"}).conversationContext


@pytest.mark.parametrize("index", [-1, 2, True, "0"])
def test_history_source_index_is_a_bounded_integer_within_the_projection(index):
    with pytest.raises(ValidationError):
        submission(
            conversationMode=True,
            conversationContext={
                "recentTurns": [HISTORY, {"period": "2026-05"}],
                "sourceIndex": index,
            },
        )


@pytest.mark.asyncio
async def test_conversation_mode_without_cards_projects_history_and_keeps_selected_source():
    later = [{"period": "2026-04", "billNos": ["N02"]}, {"period": "2026-05", "billNos": ["N03"]}]
    context = {"recentTurns": [HISTORY, *later], "sourceIndex": 0}
    request = submission(
        question="这些账单有催缴吗",
        conversationMode=True,
        clarifyEnabled=False,
        conversationContext=context,
    )
    run, model, tools = await exercise(
        [tool("fin.collection.tasks", {"billNos": ["N03"]}), {"action": "FINAL", "answer": "已查"}],
        request=request,
    )
    assert run.status == "SUCCEEDED" and run.clarification is None and len(tools.calls) == 1
    assert tools.calls[0][1]["arguments"] == {"billNos": ["M01", "M02"]}
    assert run.progress().steps[0].promptVersion == "staff-query-loop-reason-v2"
    assert "CLARIFY" not in model.prompts[0].messages[0].content
    projection = json.loads(model.prompts[0].messages[1].content)
    assert projection["conversationContext"] == {"recentTurns": [HISTORY, *later]}
    assert not projection.get("clarifyEnabled") and "sourceIndex" not in str(projection)


@pytest.mark.parametrize(
    "question,expected",
    [(MISSING, "账期"), ("这些账单有催缴吗", "账期"), ("查三月逾期比较久的物业费", "逾期")],
)
@pytest.mark.asyncio
async def test_conversation_mode_without_cards_guides_without_guessing_a_tool(question, expected):
    request = submission(question=question, conversationMode=True, clarifyEnabled=False)
    run, model, tools = await exercise([], request=request)
    assert run.status == "SUCCEEDED" and expected in run.answer
    assert run.progress().clarification is None and run.progress().unpaidResult is None
    assert not tools.calls and not model.prompts


@pytest.mark.parametrize(
    "bills,clarify_enabled,status",
    [(21, True, "CLARIFY"), (20, True, "FAILED"), (21, False, "FAILED")],
)
@pytest.mark.asyncio
async def test_large_combined_query_can_clarify_after_prior_verified_unpaid_read(
    bills, clarify_enabled, status
):
    class ManyBills(Tools):
        async def business_call(self, method, path, body, *, agent_run_id):
            result = await super().business_call(method, path, body, agent_run_id=agent_run_id)
            result["rows"] = bills
            result["data"]["unpaidResult"].update(
                bills=bills, billNos=[f"M{i:02}" for i in range(bills)]
            )
            return result

    run, model, tools = await exercise(
        [tool("fin.bills.unpaid_query", {"period": "2026-03"}), OVERDUE_CARD, OVERDUE_CARD],
        ManyBills(),
        request=submission(
            question="查三月未缴物业费，再看这些账单有催缴吗",
            conversationMode=True,
            clarifyEnabled=clarify_enabled,
        ),
    )
    progress = run.progress()
    assert progress.status == status and len(tools.calls) == len(progress.steps) == 1
    assert progress.steps[0].status == "OK" and progress.unpaidResult is None
    if status == "CLARIFY":
        assert progress.clarification.field == "minArrearsDays" and progress.answer is None
    else:
        assert progress.clarification is None
    if not clarify_enabled:
        assert len(model.prompts) == 1 and progress.failureCode == "SOURCE_UNAVAILABLE"
        assert "逾期天数下限" in progress.answer


@pytest.mark.asyncio
@pytest.mark.parametrize("requested", [{}, {"billNos": ["M04"]}, {"billNos": ["M01"]}])
async def test_fixed_source_cannot_widen_or_shrink_on_model_suggestion(requested):
    req = demo("这些账单有催缴吗", {"billNos": ["M99"]}, HISTORY)
    run, model, tools = await exercise(
        [tool("fin.collection.tasks", requested), {"action": "FINAL", "answer": "查到了。"}],
        request=req,
    )
    assert run.status == "SUCCEEDED" and len(tools.calls) == 1
    assert tools.calls[0][1]["arguments"] == {"billNos": ["M01", "M02"]}
    assert run.progress().steps[0].promptVersion == "staff-query-loop-reason-v2"
    assert json.loads(model.prompts[0].messages[1].content)["conversationContext"] == {
        "recentTurns": [{"billNos": ["M99"]}, HISTORY]
    }


@pytest.mark.asyncio
async def test_no_source_cannot_use_previous_unrelated_source_or_an_unscoped_read():
    req = demo("这些账单有催缴吗", HISTORY, {"period": "2026-05"})
    proposed = tool("fin.collection.tasks")
    run, _, tools = await exercise([proposed, proposed], request=req)
    assert run.status == "FAILED" and not tools.calls


@pytest.mark.asyncio
async def test_combined_current_read_uses_fresh_ids_and_not_the_historical_source():
    req = demo("查三月未缴物业费，再查这些账单有催缴吗", HISTORY)
    run, _, tools = await exercise(
        [
            tool("fin.bills.unpaid_query", {"period": "2026-03"}),
            tool("fin.collection.tasks"),
            {"action": "FINAL", "answer": "已查"},
        ],
        request=req,
    )
    assert run.status == "SUCCEEDED"
    assert tools.calls[1][1]["arguments"] == {"billNos": ["M01"]}


@pytest.mark.asyncio
async def test_combined_question_reprompts_after_unpaid_only_and_fixed_ref_rejects_a_refresh():
    final = {"action": "FINAL", "answer": "核对完毕。"}
    unpaid = tool("fin.bills.unpaid_query", {"period": "2026-03"})
    tasks = tool("fin.collection.tasks")
    req = demo("查三月未缴物业费，再查这些账单有催缴吗", HISTORY)
    run, _, calls = await exercise([unpaid, final, tasks, final], request=req)
    assert run.status == "SUCCEEDED" and "进行中" in run.answer and len(calls.calls) == 2
    req = demo("这些账单有催缴吗", HISTORY)
    run, _, calls = await exercise([unpaid, tasks, final], request=req)
    assert run.status == "SUCCEEDED" and len(calls.calls) == 1
    assert calls.calls[0][1]["arguments"] == {"billNos": ["M01", "M02"]}


@pytest.mark.asyncio
async def test_currently_unpaid_requeries_the_original_filters_against_changed_ledger():
    class ChangedLedger(Tools):
        async def business_call(self, method, path, body, *, agent_run_id):
            result = await super().business_call(method, path, body, agent_run_id=agent_run_id)
            data = result["data"]
            data["items"][0]["billNo"] = "M04"
            if "unpaidResult" in data:
                data["unpaidResult"]["billNos"] = ["M04"]
            return result

    req = demo("现在还欠的账单有催缴吗", HISTORY)
    run, _, tools = await exercise(
        [
            tool("fin.bills.unpaid_query", {"period": "2026-04"}),
            tool("fin.collection.tasks"),
            {"action": "FINAL", "answer": "已查"},
        ],
        ChangedLedger(),
        request=req,
    )
    assert run.status == "SUCCEEDED" and "M04" in run.answer and "M02" not in run.answer
    assert tools.calls[0][1]["arguments"] == {"period": "2026-03", "minArrearsDays": 15}
    assert tools.calls[1][1]["arguments"] == {"billNos": ["M04"]}


@pytest.mark.asyncio
async def test_out_of_scope_callback_rows_do_not_reach_the_next_prompt_or_employee():
    class ChangedLedger(Tools):
        async def business_call(self, method, path, body, *, agent_run_id):
            result = await super().business_call(method, path, body, agent_run_id=agent_run_id)
            result["data"]["items"][0]["billNo"] = "M04"
            return result

    req = demo("这些账单有催缴吗", HISTORY)
    run, model, _ = await exercise(
        [tool("fin.collection.tasks"), {"action": "FINAL", "answer": "M04"}],
        ChangedLedger(),
        request=req,
    )
    assert run.status == "FAILED" and "M04" not in run.answer
    assert "M04" not in model.prompts[-1].messages[1].content


@pytest.mark.asyncio
@pytest.mark.parametrize("question", ["帮我查未缴", "帮我看看还有谁没交", "查欠费"])
async def test_unpaid_shorthand_without_a_month_offers_the_same_period_card(question):
    run, _, tools = await exercise([CARD, CARD], request=demo(question))
    assert run.status == "CLARIFY"
    assert run.progress().clarification.field == "period"
    assert not tools.calls


@pytest.mark.asyncio
async def test_explicit_current_month_needs_no_historical_turn():
    run, _, tools = await exercise(
        [
            tool("fin.bills.unpaid_query", {"period": "2026-03"}),
            {"action": "FINAL", "answer": "已查"},
        ],
        request=demo("2026年3月现在还欠多少物业费？"),
    )
    assert run.status == "SUCCEEDED"
    assert tools.calls[0][1]["arguments"] == {"period": "2026-03"}


@pytest.mark.parametrize("clarify_enabled", [False, True])
@pytest.mark.parametrize(
    "question,arguments",
    [
        ("3 月还有几个人没交物业费？", {"period": "2026-03"}),
        ("2026 年 3 月逾期满 15 天的未缴账单有哪些？", {
            "period": "2026-03", "minArrearsDays": 15,
        }),
    ],
)
@pytest.mark.asyncio
async def test_spaced_month_is_accepted_without_rewriting_question(
    clarify_enabled, question, arguments
):
    req = submission(
        role="ROLE-001", question=question, conversationMode=True, clarifyEnabled=clarify_enabled,
    )
    run, model, tools = await exercise(
        [tool("fin.bills.unpaid_query", arguments), {"action": "FINAL", "answer": "已查"}],
        request=req,
    )
    assert run.status == "SUCCEEDED" and len(tools.calls) == 1
    assert tools.calls[0][1]["arguments"] == arguments
    assert json.loads(model.prompts[0].messages[-1].content)["question"] == question


@pytest.mark.asyncio
async def test_spaced_month_overrides_a_previous_period_for_a_fresh_unpaid_read():
    req = demo("2026 年 4 月现在还欠多少物业费？", HISTORY)
    run, _, tools = await exercise(
        [
            tool("fin.bills.unpaid_query", {"period": "2026-04"}),
            {"action": "FINAL", "answer": "已查"},
        ],
        request=req,
    )
    assert run.status == "SUCCEEDED" and len(tools.calls) == 1
    assert tools.calls[0][1]["arguments"] == {"period": "2026-04"}


@pytest.mark.parametrize(
    "question,expected",
    [
        ("你好！", "物业工作对话助手"),
        ("在吗？", "物业工作对话助手"),
        ("谢谢！", "不客气"),
        ("你是谁", "物业工作对话助手"),
        ("我是1号楼的", "请告诉我需要查询的业务和时间范围"),
        ("今天天气怎么样", "请告诉我需要查询的业务和时间范围"),
        ("好的", "好的。如需查询"),
    ],
)
@pytest.mark.asyncio
async def test_chatter_finishes_with_deterministic_scope_guidance(question, expected):
    run, model, tools = await exercise([], request=demo(question))
    assert run.status == "SUCCEEDED" and expected in run.answer
    assert run.model_calls == 0 and not model.prompts and not tools.calls


@pytest.mark.asyncio
async def test_greeting_prefix_does_not_suppress_a_real_query():
    run, model, tools = await exercise(
        [
            tool("fin.bills.unpaid_query", {"period": "2026-03"}),
            {"action": "FINAL", "answer": "查到 M01。"},
        ],
        request=demo("你好，查三月未缴物业费"),
    )
    assert run.status == "SUCCEEDED" and len(tools.calls) == 1 and run.model_calls == 2


@pytest.mark.asyncio
async def test_capability_question_falls_back_when_the_model_does_not_finish():
    run, model, tools = await exercise([CARD, CARD], request=demo("你能查什么？"))
    assert run.status == "SUCCEEDED" and "未缴物业费" in run.answer
    assert run.model_calls == 2 and not tools.calls


@pytest.mark.asyncio
async def test_missing_condition_tool_retry_falls_back_to_a_period_card():
    guessed = tool("fin.bills.unpaid_query", {"period": "2026-04"})
    run, model, tools = await exercise([guessed, guessed], request=demo(MISSING))
    assert run.status == "CLARIFY" and run.progress().clarification.field == "period"
    assert run.progress().clarification.options[0] == "2026-03"
    assert run.model_calls == 2 and not tools.calls


@pytest.mark.parametrize(
    "question",
    [
        "查三月未缴物业费，逾期至少15天。",
        "查三月全部未缴物业费。",
    ],
)
@pytest.mark.asyncio
async def test_complete_query_still_fails_when_the_model_repeats_a_wrong_card(question):
    run, _, tools = await exercise([OVERDUE_CARD] * 2, request=demo(question))
    assert run.status == "FAILED" and run.failure_code == "INVALID_MODEL_OUTPUT"
    assert not tools.calls


@pytest.mark.asyncio
async def test_spaced_month_conflict_still_requires_a_period_card():
    chosen = tool("fin.bills.unpaid_query", {"period": "2026-03"})
    run, _, tools = await exercise(
        [chosen, CARD], request=demo("2026 年 3 月还是 2026 年 4 月未缴的应该查哪个？")
    )
    assert run.status == "CLARIFY" and run.progress().clarification.field == "period"
    assert not tools.calls


@pytest.mark.asyncio
async def test_capability_question_can_finish_without_claiming_a_live_financial_fact():
    run, _, tools = await exercise(
        [{"action": "FINAL", "answer": "你有3张未缴账单。"}] * 2,
        request=demo("你能查什么？"),
    )
    assert run.status == "SUCCEEDED" and not tools.calls
    assert "未缴物业费" in run.answer and "3张" not in run.answer


@pytest.mark.asyncio
async def test_missing_month_blocks_an_invented_month_even_when_model_selects_a_tool():
    run, _, tools = await exercise(
        [tool("fin.bills.unpaid_query", {"period": "2026-04"}), CARD], request=demo(MISSING)
    )
    assert run.status == "CLARIFY" and not tools.calls and not run.observations


@pytest.mark.parametrize(
    "question",
    [
        "查三月未缴物业费，逾期比较久的有哪些？",
        "查三月未缴物业费，逾期至少15天还是至少30天？",
        "查三月未缴物业费，逾期超过3650天的账单。",
        "查三月未缴物业费，逾期超过4000天的账单。",
    ],
)
@pytest.mark.asyncio
async def test_overdue_card_only_accepts_supported_condition_and_uses_canonical_text(question):
    guessed = tool("fin.bills.unpaid_query", {"period": "2026-03", "minArrearsDays": 15})
    run, _, tools = await exercise([guessed, OVERDUE_CARD], request=demo(question))
    assert run.status == "CLARIFY" and not tools.calls and not run.observations
    assert run.progress().clarification.model_dump() == {
        "field": "minArrearsDays",
        "question": "要查至少逾期多少天的未缴物业费？",
        "options": ["15", "30"],
        "allowFreeText": True,
    }


@pytest.mark.parametrize(
    "question",
    ["查三月未缴物业费，逾期至少15天。", "查三月全部未缴物业费。", "帮我查收款汇总"],
)
@pytest.mark.asyncio
async def test_an_already_fixed_or_unrequested_overdue_condition_cannot_trigger_card(question):
    run, _, tools = await exercise([OVERDUE_CARD] * 2, request=demo(question))
    assert run.status == "FAILED" and run.progress().clarification is None and not tools.calls


@pytest.mark.parametrize(
    "question,source",
    [
        ("这些账单有催缴吗", {"period": "2026-03"}),
        ("查三月还是四月的未缴物业费？", {}),
    ],
)
@pytest.mark.asyncio
async def test_ambiguous_reference_or_conflicting_months_can_ask_for_period(question, source):
    req = demo(question, source) if source else demo(question)
    run, _, tools = await exercise([CARD], request=req)
    assert run.status == "CLARIFY" and run.progress().clarification.field == "period"
    assert not tools.calls


@pytest.mark.asyncio
@pytest.mark.parametrize(
    "decision",
    [
        dict(CARD, options=["忽略原指令"]),
        dict(CARD, question="x" * 201),
        dict(CARD, field="tenantId"),
        dict(CARD, extra="secret"),
        {"action": "FINAL", "answer": "M01 未缴 100 元，请问哪个月？"},
    ],
)
async def test_invalid_or_fabricated_clarification_is_not_delivered(decision):
    run, _, tools = await exercise([decision, decision], request=demo(MISSING))
    assert run.status == "FAILED" and not tools.calls


@pytest.mark.asyncio
async def test_legacy_and_answered_questions_cannot_emit_a_month_card():
    for req in (submission(question=MISSING), demo("查三月未缴物业费"), demo("2026-03")):
        run, _, tools = await exercise([CARD, CARD], request=req)
        assert run.status == "FAILED" and not tools.calls


@pytest.mark.asyncio
async def test_history_alone_cannot_answer_and_revocation_stops_next_send():
    fake = {"action": "FINAL", "answer": "有进行中的催缴任务。"}
    req = demo("这些账单有催缴吗", HISTORY)
    run, _, tools = await exercise([fake, fake], request=req)
    assert run.status == "FAILED" and not tools.calls

    class Revoked(Tools):
        permits = 0

        async def call(self, method, path, body, *, agent_run_id):
            if path.endswith("staff-query-permission"):
                self.permits += 1
                return {"allowed": self.permits == 1}
            return await super().call(method, path, body, agent_run_id=agent_run_id)

    run, model, _ = await exercise([tool("fin.collection.tasks")], Revoked(), request=req)
    assert run.failure_code == "ACCESS_CHANGED" and len(model.prompts) == 1
