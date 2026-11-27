"""Native tool decisions and cancellation through the admitted query-loop runtime."""

import asyncio
import json

import pytest

from agents.staffassistant.queryloop.catalog import ToolCatalog
from agents.staffassistant.queryloop.graph import build_query_loop_graph
from agents.staffassistant.queryloop.state import Run
from model_gateway.contracts import Completion, CompletionUsage, ToolCall
from runtime.staff_query_loop import LoopRegistry
from tests.test_query_loop_graph import Model, Tools, submission, tool

UNPAID = "fin.bills.unpaid_query"
SUMMARY = "fin.bills.collection_summary"
TASKS = "fin.collection.tasks"
FINAL = {"action": "FINAL", "answer": "完成核对。"}


def card(field):
    return {"action": "CLARIFY", "field": field, "question": "请补充查询条件。"}


class NativeModel:
    def __init__(self, replies):
        self.replies = iter(replies)
        self.requests = []

    async def complete(self, permission, *, agent_run_id):
        request = permission.request()
        self.requests.append(request)
        reason, calls, answer = next(self.replies)
        return Completion(
            model_id=request.binding.model_id,
            text=answer,
            tool_calls=calls,
            finish_reason=reason,
            usage=CompletionUsage(),
        )


def native_tool(name, **arguments):
    return (
        "tool_calls",
        (ToolCall(id="provider-call", name=name, arguments=arguments),),
        None,
    )


@pytest.mark.asyncio
async def test_native_turn_uses_catalog_alias_and_grounded_text():
    request = submission(
        nativeTools=True, conversationMode=True, question="查三月未缴物业费"
    )
    model = NativeModel(
        [
            native_tool("fin_bills_unpaid_query", period="2026-03"),
            ("stop", (), "已核实 M01。"),
        ]
    )
    tools = Tools()
    run = Run(request, ToolCatalog.load(), "a" * 64)
    await build_query_loop_graph(model, tools, lambda r: None)(run)
    assert run.status == "SUCCEEDED" and "100.00" in run.answer
    assert tools.calls[0][1]["arguments"] == {"period": "2026-03"}
    assert [item.role for item in model.requests[1].messages] == ["system", "user"]
    for sent in model.requests:
        assert sent.response_format == "text" and sent.tool_choice == "auto"
        assert {tool.name for tool in sent.tools} == {
            "fin_bills_unpaid_query",
            "fin_bills_collection_summary",
            "fin_bills_query",
            "fin_arrears_query",
            "fin_charge_standard_query",
            "fin_collection_tasks",
            "ops_approval_query",
            "kb_article_search",
        }


@pytest.mark.asyncio
async def test_stop_before_execution_starts_retains_receipt_and_never_starts_graph():
    catalog = ToolCatalog.load()
    entered = []

    async def execute(run):
        entered.append(run)
        run.finish("late result")

    registry = LoopRegistry(catalog, execute, lambda _: "a" * 64)
    request = submission()
    try:
        registry.submit(request)
        task = registry.entries[request.turnId].task
        registry.stop(request.turnId)
        assert registry.progress(request.turnId).status == "CANCELLED"
        await asyncio.gather(task, return_exceptions=True)
        assert registry.entries[request.turnId].active is None
        registry.stop(request.turnId)
        assert registry.submit(request).turnId == request.turnId
        assert registry.progress(request.turnId).answer is None and not entered
    finally:
        await registry.close()


@pytest.mark.parametrize(
    "bad",
    [
        ("tool_calls", (), None),
        (
            "tool_calls",
            (
                ToolCall(id="one", name="fin_bills_unpaid_query", arguments={}),
                ToolCall(id="two", name="fin_collection_tasks", arguments={}),
            ),
            None,
        ),
        native_tool("unregistered"),
        native_tool("fin_bills_unpaid_query", period={"value": "2026-03"}),
        native_tool("fin_bills_unpaid_query", period="2026-03", tenantId="foreign"),
        native_tool("fin_bills_unpaid_query", period="2026-03", minArrearsDays=True),
        native_tool("clarify", field="period", question="几月？"),
        ("stop", (), '{"action":"TOOL","tool_id":"fin.bills.unpaid_query","arguments":{}}'),
        ("length", (), None),
        ("content_filter", (), None),
        ("error", (), None),
    ],
)
@pytest.mark.asyncio
async def test_native_malformed_output_cannot_call_tools_or_switch_to_json(bad):
    model = NativeModel([bad, bad])
    tools = Tools()
    request = submission(nativeTools=True, conversationMode=True, question="查三月未缴物业费")
    run = Run(request, ToolCatalog.load(), "a" * 64)
    await build_query_loop_graph(model, tools, lambda r: None)(run)
    assert run.status == "FAILED" and run.failure_code == "INVALID_MODEL_OUTPUT"
    assert run.model_calls == len(model.requests) == 2 and not tools.calls and not run.observations
    assert all(req.response_format == "text" and req.tools for req in model.requests)


def _native_frame(frame):
    if frame["action"] == "FINAL":
        return "stop", (), frame["answer"]
    if frame["action"] == "CLARIFY":
        return native_tool("clarify", **{k: v for k, v in frame.items() if k != "action"})
    return native_tool(frame["tool_id"].replace(".", "_"), **frame["arguments"])


class EvaluationTools(Tools):
    async def business_call(self, method, path, body, *, agent_run_id):
        if path.endswith(SUMMARY):
            self.calls.append((path, body))
            return {
                "rows": 1,
                "data": {
                    "period": body["arguments"]["period"],
                    "registeredAmount": "125.00",
                    "adjustedAmount": "5.00",
                    "netAmount": "120.00",
                },
            }
        result = await super().business_call(method, path, body, agent_run_id=agent_run_id)
        if path.endswith(UNPAID):
            arguments = body["arguments"]
            result["data"]["filters"] = {
                "period": arguments["period"],
                "asOfDate": "2026-04-20",
                "minArrearsDays": arguments.get("minArrearsDays"),
            }
        return result


@pytest.mark.parametrize("native", [False, True], ids=["json", "native"])
@pytest.mark.parametrize(
    "question",
    [
        "3月一共实收了多少物业费？",
        "3月物业费实收多少？",
        "3月按费种统计实收多少？",
        "3月物业费和停车费同时实收多少？",
        "查3月物业费实收（不是全部费种）",
        "3月物业费，实收了多少？",
        "3月实收多少？只统计物业费。",
        "查3月实收，只看物业费",
        "3月只查物业费实收（不需要全部费种）",
        "3月物业费实收（排除全部费种口径）",
        "3月物业费实收（不按全部费种）",
        "3月物业费实收（别算全部费种）",
        "3月物业费净收金额是多少？",
        "3月全部费种实收多少，不包含停车费？",
    ],
)
@pytest.mark.asyncio
async def test_fee_specific_receipts_get_scope_guidance_without_an_all_fee_read(native, question):
    request = submission(nativeTools=native, conversationMode=True, question=question)
    frames = [tool(SUMMARY, {"period": "2026-03"}), FINAL]
    model = NativeModel(map(_native_frame, frames)) if native else Model(frames)
    tools = EvaluationTools()
    run = Run(request, ToolCatalog.load(), "a" * 64)
    await build_query_loop_graph(model, tools, lambda _: None)(run)

    assert run.status == "SUCCEEDED" and run.model_calls == 0
    assert not tools.calls and not run.observations
    assert "全部费种" in run.answer and "暂不支持按费种" in run.answer


@pytest.mark.parametrize(
    "question,options,frames,expected_reads,expected_status",
    [
        pytest.param(
            "查三月未缴物业费", {}, [tool(UNPAID, {"period": "2026-03"}), FINAL],
            [(UNPAID, {"period": "2026-03"})], "SUCCEEDED", id="unpaid-chinese-month",
        ),
        pytest.param(
            "查2026-02未缴物业费", {}, [tool(UNPAID, {"period": "2026-02"}), FINAL],
            [(UNPAID, {"period": "2026-02"})], "SUCCEEDED", id="unpaid-iso-month",
        ),
        pytest.param(
            "查本月未缴物业费", {}, [tool(UNPAID, {"period": "2026-04"}), FINAL],
            [(UNPAID, {"period": "2026-04"})], "SUCCEEDED", id="unpaid-relative-month",
        ),
        pytest.param(
            "查三月未缴物业费，逾期至少15天", {},
            [tool(UNPAID, {"period": "2026-03", "minArrearsDays": 15}), FINAL],
            [(UNPAID, {"period": "2026-03", "minArrearsDays": 15})], "SUCCEEDED", id="at-least",
        ),
        pytest.param(
            "查三月未缴物业费，逾期超过15天", {},
            [tool(UNPAID, {"period": "2026-03", "minArrearsDays": 16}), FINAL],
            [(UNPAID, {"period": "2026-03", "minArrearsDays": 16})], "SUCCEEDED", id="greater-than",
        ),
        pytest.param(
            "查三月所有未缴物业费", {},
            [tool(UNPAID, {"period": "2026-03", "minArrearsDays": 0}), FINAL],
            [(UNPAID, {"period": "2026-03", "minArrearsDays": 0})], "SUCCEEDED", id="unfiltered",
        ),
        pytest.param(
            "查三月未缴物业费，逾期至少3650天", {},
            [tool(UNPAID, {"period": "2026-03", "minArrearsDays": 3650}), FINAL],
            [(UNPAID, {"period": "2026-03", "minArrearsDays": 3650})],
            "SUCCEEDED", id="upper-bound",
        ),
        pytest.param(
            "查三月登记收款汇总", {}, [tool(SUMMARY, {"period": "2026-03"}), FINAL],
            [(SUMMARY, {"period": "2026-03"})], "SUCCEEDED", id="collection-summary",
        ),
        pytest.param(
            "查本月净登记收款", {}, [tool(SUMMARY, {"period": "2026-04"}), FINAL],
            [(SUMMARY, {"period": "2026-04"})], "SUCCEEDED", id="collection-net",
        ),
        pytest.param(
            "3 月全部费种（含物业费）实收多少？", {},
            [tool(SUMMARY, {"period": "2026-03"}), FINAL],
            [(SUMMARY, {"period": "2026-03"})], "SUCCEEDED", id="explicit-all-fee-receipts",
        ),
        pytest.param(
            "3月全部费种，含物业费的汇总实收是多少？", {},
            [tool(SUMMARY, {"period": "2026-03"}), FINAL],
            [(SUMMARY, {"period": "2026-03"})], "SUCCEEDED", id="cross-clause-all-fee-receipts",
        ),
        pytest.param(
            "3月全部费种净收金额是多少？", {},
            [tool(SUMMARY, {"period": "2026-03"}), FINAL],
            [(SUMMARY, {"period": "2026-03"})], "SUCCEEDED", id="all-fee-receipts-net",
        ),
        pytest.param(
            "3月实收多少，不按费种区分，包含物业费", {},
            [tool(SUMMARY, {"period": "2026-03"}), FINAL],
            [(SUMMARY, {"period": "2026-03"})], "SUCCEEDED",
            id="unrestricted-receipts-no-breakdown",
        ),
        pytest.param(
            "3月实收多少，不分费种，包含物业费", {},
            [tool(SUMMARY, {"period": "2026-03"}), FINAL],
            [(SUMMARY, {"period": "2026-03"})], "SUCCEEDED", id="unrestricted-receipts-no-split",
        ),
        pytest.param(
            "3月全部费种实收多少，另外查未缴物业费", {},
            [tool(SUMMARY, {"period": "2026-03"}), tool(UNPAID, {"period": "2026-03"}), FINAL],
            [(SUMMARY, {"period": "2026-03"}), (UNPAID, {"period": "2026-03"})],
            "SUCCEEDED", id="all-fee-receipts-and-property-unpaid",
        ),
        pytest.param(
            "3月登记实收多少，查一下3月未缴物业费", {},
            [tool(SUMMARY, {"period": "2026-03"}), tool(UNPAID, {"period": "2026-03"}), FINAL],
            [(SUMMARY, {"period": "2026-03"}), (UNPAID, {"period": "2026-03"})],
            "SUCCEEDED", id="receipts-and-separate-property-unpaid",
        ),
        *[
            pytest.param(
                f"3月实收汇总{connector}物业费未缴人数", {},
                [tool(SUMMARY, {"period": "2026-03"}), tool(UNPAID, {"period": "2026-03"}), FINAL],
                [(SUMMARY, {"period": "2026-03"}), (UNPAID, {"period": "2026-03"})],
                "SUCCEEDED", id=f"receipts-and-fee-first-unpaid-{connector}",
            )
            for connector in ("和", "与", "及", "以及")
        ],
        pytest.param(
            "不要查3月物业费实收，只查3月未缴物业费人数", {},
            [tool(UNPAID, {"period": "2026-03"}), FINAL],
            [(UNPAID, {"period": "2026-03"})], "SUCCEEDED", id="cancel-receipt-before-unpaid",
        ),
        pytest.param(
            "不查3月物业费实收，只查3月未缴物业费人数", {},
            [tool(UNPAID, {"period": "2026-03"}), FINAL],
            [(UNPAID, {"period": "2026-03"})], "SUCCEEDED", id="cancel-receipt-short-before-unpaid",
        ),
        pytest.param(
            "3月未缴物业费人数就行，物业费实收不用查", {},
            [tool(UNPAID, {"period": "2026-03"}), FINAL],
            [(UNPAID, {"period": "2026-03"})], "SUCCEEDED", id="cancel-receipt-after-unpaid",
        ),
        pytest.param(
            "本小区有哪些催缴任务", {}, [tool(TASKS), FINAL],
            [(TASKS, {})], "SUCCEEDED", id="whole-community",
        ),
        pytest.param(
            "M01有催缴任务吗", {}, [tool(TASKS), FINAL],
            [(TASKS, {"billNos": ["M01"]})], "SUCCEEDED", id="explicit-bill",
        ),
        pytest.param(
            "本小区有哪些进行中的催缴任务", {}, [tool(TASKS, {"status": "ACTIVE"}), FINAL],
            [(TASKS, {"status": "ACTIVE"})], "SUCCEEDED", id="task-status",
        ),
        pytest.param(
            "这些账单有催缴吗",
            {"conversationContext": {
                "recentTurns": [{"billNos": ["M01"]}, {"billNos": ["N01"]}], "sourceIndex": 0,
            }},
            [tool(TASKS, {"billNos": ["N01"]}), FINAL],
            [(TASKS, {"billNos": ["M01"]})], "SUCCEEDED", id="fixed-older-source",
        ),
        pytest.param(
            "查三月未缴物业费，再核对这些账单的催缴", {},
            [tool(UNPAID, {"period": "2026-03"}), tool(TASKS), FINAL],
            [(UNPAID, {"period": "2026-03"}), (TASKS, {"billNos": ["M01"]})],
            "SUCCEEDED", id="combined-fresh-reads",
        ),
        pytest.param(
            "查三月逾期至少15天的未缴物业费，再查这些账单的催缴任务", {},
            [tool(UNPAID, {"period": "2026-03", "minArrearsDays": 15}), tool(TASKS), FINAL],
            [(UNPAID, {"period": "2026-03", "minArrearsDays": 15}), (TASKS, {"billNos": ["M01"]})],
            "SUCCEEDED", id="combined-threshold-and-collection",
        ),
        pytest.param(
            "查未缴物业费", {}, [card("period")], [], "CLARIFY", id="missing-period",
        ),
        pytest.param(
            "查三月逾期较久的物业费", {}, [card("minArrearsDays")], [], "CLARIFY",
            id="missing-threshold",
        ),
        pytest.param(
            "三月还是四月的未缴物业费？", {}, [card("period")], [], "CLARIFY",
            id="conflicting-periods",
        ),
        pytest.param(
            "这些账单还有催缴吗", {}, [card("period")], [], "CLARIFY",
            id="ambiguous-bill-reference",
        ),
        pytest.param("你能查什么", {}, [FINAL], [], "SUCCEEDED", id="capabilities"),
        pytest.param(
            "查未缴物业费", {"clarifyEnabled": False}, [], [], "SUCCEEDED",
            id="guidance-without-card",
        ),
    ],
)
@pytest.mark.asyncio
async def test_fixed_contract_cases_match_across_protocols(
    question, options, frames, expected_reads, expected_status
):
    catalog = ToolCatalog.load()
    outcomes = []
    for native in (False, True):
        request = submission(
            **(
                {
                    "nativeTools": native,
                    "conversationMode": True,
                    "clarifyEnabled": True,
                    "question": question,
                }
                | options
            )
        )
        model = NativeModel(map(_native_frame, frames)) if native else Model(frames)
        tools = EvaluationTools()
        run = Run(request, catalog, "a" * 64)
        await build_query_loop_graph(model, tools, lambda r: None)(run)
        reads = [(path.rsplit("/", 1)[-1], body["arguments"]) for path, body in tools.calls]
        assert reads == expected_reads and run.status == expected_status
        assert len(run.observations) == len(expected_reads)
        outcomes.append((run.answer, run.clarification, run.unpaid))
    assert outcomes[0] == outcomes[1]


@pytest.mark.parametrize("native", [False, True], ids=["json", "native"])
@pytest.mark.parametrize(("question", "days"), [("至少 15 天", 15), ("超过 15 天", 16)])
@pytest.mark.asyncio
async def test_overdue_followup_finishes_without_unrequested_collection(native, question, days):
    request = submission(
        nativeTools=native, conversationMode=True, clarifyEnabled=True, question=question,
        conversationContext={"recentTurns": [{"period": "2026-03", "asOfDate": "2026-04-20"}]},
    )
    arguments = {"period": "2026-03", "minArrearsDays": days}
    frames = [tool(UNPAID, arguments), tool(TASKS), FINAL]
    model = NativeModel(map(_native_frame, frames)) if native else Model(frames)
    tools = EvaluationTools()
    run = Run(request, ToolCatalog.load(), "a" * 64)
    await build_query_loop_graph(model, tools, lambda r: None)(run)

    assert [(path.rsplit("/", 1)[-1], body["arguments"]) for path, body in tools.calls] == [
        (UNPAID, arguments),
    ]
    assert run.status == "SUCCEEDED" and run.model_calls == 2
    assert "100.00" in run.answer and f"逾期至少 {days} 天" in run.answer
    unpaid = run.progress().unpaidResult
    assert unpaid is not None and unpaid.billNos == ("M01",)


@pytest.mark.asyncio
async def test_overdue_followup_does_not_finish_on_wrong_threshold():
    request = submission(
        conversationMode=True, question="超过 15 天",
        conversationContext={"recentTurns": [{"period": "2026-03", "asOfDate": "2026-04-20"}]},
    )
    arguments = {"period": "2026-03", "minArrearsDays": 15}
    model = Model([tool(UNPAID, arguments), tool(TASKS), tool(TASKS)])
    tools = EvaluationTools()
    run = Run(request, ToolCatalog.load(), "a" * 64)
    await build_query_loop_graph(model, tools, lambda r: None)(run)

    assert len(tools.calls) == 1 and tools.calls[0][0].endswith(UNPAID)
    assert run.status == "FAILED" and run.failure_code == "INVALID_MODEL_OUTPUT"
    assert run.progress().unpaidResult is None


@pytest.mark.asyncio
async def test_invalid_decision_retry_preserves_admitted_context_and_exact_tool_parameters():
    request = submission(
        conversationMode=True,
        question="查三月未缴物业费，再看这些账单的催缴",
        conversationContext={
            "recentTurns": [
                {"period": "2026-02", "billNos": ["N01"]},
                {"period": "2026-03", "billNos": ["M01", "M02", "M03"]},
            ],
            "sourceIndex": 1,
        },
    )
    model = Model([
        "not-json",
        tool(UNPAID, {"period": "2026-03"}),
        tool(TASKS, {"billNos": ["M01", "M02", "M03"]}),
        FINAL,
    ])
    tools = EvaluationTools()
    run = Run(request, ToolCatalog.load(), "a" * 64)
    await build_query_loop_graph(model, tools, lambda _: None)(run)

    assert run.status == "SUCCEEDED" and run.model_calls == 4
    assert [(path.rsplit("/", 1)[-1], body["arguments"]) for path, body in tools.calls] == [
        (UNPAID, {"period": "2026-03"}),
        (TASKS, {"billNos": ["M01"]}),
    ]
    assert len(run.observations) == 2
    first, corrected = [
        json.loads(prompt.messages[-1].content) for prompt in model.prompts[:2]
    ]
    assert corrected["conversationContext"] == first["conversationContext"]
    assert [item["period"] for item in corrected["conversationContext"]["recentTurns"]] == [
        "2026-02", "2026-03",
    ]
    assert corrected["asOfDate"] == first["asOfDate"]
    assert "not-json" not in "".join(m.content for m in model.prompts[1].messages)
